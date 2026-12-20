package io.legado.app.help.quality

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.model.ProbeOptions
import io.legado.app.model.QualityCheckSession
import io.legado.app.model.SourceQualityChecker
import io.legado.app.model.SourceQualityReport
import io.legado.app.model.SourceQualityScorer
import io.legado.app.model.SourceQualitySession
import io.legado.app.ui.book.source.manage.SourceQualityReportActivity
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.putPrefLong
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.systemservices.notificationManager

/**
 * R30.3 定时体检执行器：由 [io.legado.app.service.AutoTaskService] 每轮调用 [runIfDue]。
 *
 * - 开关与周期判定全部走纯函数 [QualityAutoCheckPolicy]（关闭/未到期零请求）；
 * - 体检只对已启用书源；自动禁用仅对 FAILED 且低分生效（可关）；
 * - 结果写入历史摘要（QualityHistoryStore 书源槽）并发送一条汇总通知。
 */
object QualityAutoCheckRunner {

    private const val LOG_TAG = QualityCheckSession.LOG_TAG

    /** 防止并发轮次重复跑同一周期体检 */
    private val runMutex = Mutex()

    fun isEnabled(context: Context): Boolean =
        context.getPrefBoolean(PreferKey.qualityAutoCheck, false)

    /** 供自动任务轮询/闹钟计算的下一次到期时刻（关闭返回 null） */
    fun nextDueAt(context: Context, now: Long): Long? =
        QualityAutoCheckPolicy.nextDueAt(
            enabled = isEnabled(context),
            lastRunAt = lastRunAt(context),
            now = now
        )

    /** 供闹钟注册用的下一次触发时刻（已到期则推迟 [QualityAutoCheckPolicy.DUE_RETRY_MILLIS]） */
    fun nextAlarmAt(context: Context, now: Long): Long? =
        QualityAutoCheckPolicy.nextAlarmAt(
            enabled = isEnabled(context),
            lastRunAt = lastRunAt(context),
            now = now
        )

    suspend fun runIfDue(context: Context) {
        val now = System.currentTimeMillis()
        if (!QualityAutoCheckPolicy.isDue(isEnabled(context), lastRunAt(context), now)) return
        runMutex.withLock {
            val lockedNow = System.currentTimeMillis()
            if (!QualityAutoCheckPolicy.isDue(isEnabled(context), lastRunAt(context), lockedNow)) return
            runWeeklyCheck(context, lockedNow)
        }
    }

    private fun lastRunAt(context: Context): Long =
        context.getPrefLong(PreferKey.qualityAutoCheckLastAt, 0L)

    private suspend fun runWeeklyCheck(context: Context, startedAt: Long) {
        AppLog.putDebugWithTag(
            LOG_TAG,
            "定时体检开始: 范围=已启用书源 周期=每周",
            level = AppLog.Level.INFO
        )
        val autoDisable = context.getPrefBoolean(PreferKey.qualityAutoCheckAutoDisable, false)
        val sources = appDb.bookSourceDao.search("").filter { it.enabled }
        val session = SourceQualitySession(ProbeOptions())
        val reports: List<Pair<BookSource, SourceQualityReport>> = coroutineScope {
            sources.map { source ->
                async { source to SourceQualityChecker.checkBookSource(source, session) }
            }.awaitAll()
        }
        var usable = 0
        var suspect = 0
        var failed = 0
        var untested = 0
        var autoDisabled = 0
        reports.forEach { (source, report) ->
            val state = SourceQualityScorer.toUserState(report)
            when (state) {
                SourceQualityScorer.UserState.USABLE -> usable++
                SourceQualityScorer.UserState.SUSPECT -> suspect++
                SourceQualityScorer.UserState.FAILED -> failed++
                SourceQualityScorer.UserState.UNTESTED -> untested++
            }
            if (QualityAutoCheckPolicy.shouldAutoDisable(autoDisable, state, report.score)) {
                appDb.bookSourceDao.enable(source.bookSourceUrl, false)
                autoDisabled++
            }
        }
        val summary = QualityHistory.summarize(
            timestamp = startedAt,
            usable = usable,
            suspect = suspect,
            failed = failed,
            untested = untested
        )
        kotlin.runCatching {
            QualityHistoryStore.record(QualityCheckSession.TAG_BOOK, summary)
        }.onFailure { e ->
            AppLog.putDebugWithTag(
                LOG_TAG,
                "定时体检摘要写入失败: ${e.javaClass.simpleName}",
                level = AppLog.Level.WARN
            )
        }
        context.putPrefLong(PreferKey.qualityAutoCheckLastAt, startedAt)
        notifySummary(context, summary.total, usable, failed, autoDisabled)
        AppLog.putDebugWithTag(
            LOG_TAG,
            "定时体检完成: total=${summary.total} usable=$usable suspect=$suspect " +
                "failed=$failed untested=$untested autoDisabled=$autoDisabled",
            level = AppLog.Level.INFO
        )
    }

    private fun notifySummary(
        context: Context,
        total: Int,
        usable: Int,
        failed: Int,
        disabled: Int
    ) {
        kotlin.runCatching {
            val text = context.getString(
                R.string.quality_auto_check_notify_text,
                total,
                usable,
                failed,
                disabled
            )
            val intent = Intent(context, SourceQualityReportActivity::class.java).apply {
                putExtra("type", QualityCheckSession.TAG_BOOK)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getActivity(
                context,
                NotificationId.QualityAutoCheck,
                intent,
                flags
            )
            val notification = NotificationCompat.Builder(context, AppConst.channelIdAutoTask)
                .setSmallIcon(R.drawable.ic_web_service_noti)
                .setContentTitle(context.getString(R.string.quality_auto_check_notify_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            notificationManager.notify(NotificationId.QualityAutoCheck, notification)
        }.onFailure { e ->
            AppLog.putDebugWithTag(
                LOG_TAG,
                "定时体检通知发送失败: ${e.javaClass.simpleName}",
                level = AppLog.Level.WARN
            )
        }
    }
}

package io.legado.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.Configuration as WorkConfiguration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.PreferKey
import io.legado.app.model.AutoTask
import io.legado.app.model.AutoTaskRule
import io.legado.app.utils.CronSchedule
import io.legado.app.utils.getPrefBoolean
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * W2-3.2.4：自动任务闹钟的**补偿调度**（B2/D10 收口项）。
 *
 * 背景：API 35+ 的自动任务走「shortService + AlarmManager 精确闹钟」；闹钟本身会被以下情况清掉
 * 而 `AutoTaskBootReceiver` 覆盖不到（它只处理重启/时区/改时间/覆盖安装）：系统省电策略清理、
 * OEM 后台管理、用户「强行停止」后再次打开。被清掉后规则**静默不再触发**。
 *
 * 方案（按设计 KEEP）：WorkManager 周期任务（系统下限 15 分钟）→ 重算下一次触发时刻 → 直接
 * **重新注册同一条闹钟**。注意这里**不能**启动 `AutoTaskService`：后台 Worker 拉起前台服务在
 * Android 12+ 会被拒；而闹钟触发时的前台服务启动是系统豁免的。
 *
 * 约束：
 * - 仅 API 35+ 生效（低版本走前台服务轮询，不需要闹钟补偿）；
 * - 仅在用户开启自动任务服务时注册，避免无谓唤醒；
 * - 幂等：重复注册用 `KEEP`；重算时刻 = 「从现在起的下一次」，不会把已存在的闹钟往后推。
 */

/** 自动任务是否处于「闹钟模式」（与 [AutoTaskService] 判定同源）。 */
internal fun useAutoTaskAlarmMode(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

/**
 * 纯函数：按启用规则算出**下一次**应该触发闹钟的绝对时刻（无启用规则/无有效 cron 返回 null）。
 *
 * 与 `AutoTaskService.computeNextAlarmAt` 同源（后者已改为委托本函数），保证补偿与正常排程一致。
 */
object AutoTaskNextAlarm {

    /**
     * @param extraNextAt R30.3：非规则类到期时刻（如定时体检的 nextDueAt）参与取最早；
     *   不传时与改造前行为完全一致（仅规则）。
     */
    fun nextAt(
        rules: List<AutoTaskRule>,
        fromTime: Long,
        extraNextAt: Long? = null
    ): Long? {
        val enabled = rules.filter { it.enable }
        var nextRunAt: Long? = extraNextAt
        enabled.forEach { task ->
            val cron = task.cron?.trim().orEmpty()
            if (cron.isBlank()) return@forEach
            val schedule = CronSchedule.parse(cron) ?: return@forEach
            val next = schedule.nextTimeAfter(fromTime) ?: return@forEach
            val current = nextRunAt
            nextRunAt = if (current == null) next else minOf(current, next)
        }
        return nextRunAt
    }
}

/** 闹钟的注册/取消/补偿（与 `AutoTaskService` 共用同一个 PendingIntent 身份）。 */
object AutoTaskAlarmSchedule {

    /** 与 `AutoTaskService` 历史值保持一致：改这里会让旧闹钟 cancel 不掉（双闹钟）。 */
    const val ALARM_REQUEST_CODE = 100108

    fun pendingIntent(context: Context): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, AutoTaskService::class.java).apply {
                action = IntentAction.refreshSchedule
            },
            flags
        )
    }

    /** @return 是否成功注册（低版本/无 AlarmManager/异常均返回 false） */
    fun schedule(context: Context, triggerAt: Long): Boolean {
        if (!useAutoTaskAlarmMode()) return false
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = triggerAt.coerceAtLeast(System.currentTimeMillis() + 1000L)
        return kotlin.runCatching {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMs,
                    pendingIntent(context)
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMs,
                    pendingIntent(context)
                )
            }
            AppLog.put(
                "AutoTask next run at " +
                    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(triggerAtMs))
            )
            true
        }.getOrElse { error ->
            AppLog.put("AutoTask schedule alarm failed", error)
            false
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(pendingIntent(context))
    }

    /**
     * 补偿入口：重算下一次触发并注册闹钟。
     *
     * @return 注册成功时的触发时刻；不适合补偿（低版本/未开启服务/无启用规则）返回 null
     */
    fun repair(context: Context): Long? {
        if (!useAutoTaskAlarmMode()) return null
        if (!context.getPrefBoolean(PreferKey.autoTaskService)) return null
        val now = System.currentTimeMillis()
        // R30.3：定时体检到期时刻与规则任务一起参与「下一次闹钟」计算
        val next = AutoTaskNextAlarm.nextAt(
            AutoTask.getRules(),
            now,
            extraNextAt = io.legado.app.help.quality.QualityAutoCheckRunner.nextAlarmAt(context, now)
        )
            ?: run {
                // 没有启用规则：把历史闹钟清掉，避免残留触发空轮
                cancel(context)
                return null
            }
        return if (schedule(context, next)) next else null
    }
}

/**
 * 补偿 Worker：每次只做「重算 + 重新注册闹钟」，不启动服务、不改规则数据。
 *
 * 失败一律 `Result.success()`：补偿是尽力而为，失败下个周期再试；用 `retry` 会叠加重试退避，
 * 反而放大后台唤醒。
 */
class AutoTaskAlarmRepairWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        kotlin.runCatching { AutoTaskAlarmSchedule.repair(applicationContext) }
            .onFailure { AppLog.put("自动任务闹钟补偿执行失败", it) }
        return Result.success()
    }
}

/**
 * W2-3.2.4：WorkManager 的按需初始化配置（`App` 实现 `Configuration.Provider` 时委托本对象）。
 *
 * 为什么单独放这里：Manifest 已移除 `androidx.startup` 的自动初始化（否则两个短路子进程会各自
 * 建 WorkManager 库）；配置只在主进程首次 `getInstance` 时使用，`App` 里只保留一行委托，
 * 避免 `App.kt` 继续膨胀。
 */
object AutoTaskWorkManagerConfig {

    fun build(debuggable: Boolean): WorkConfiguration =
        WorkConfiguration.Builder()
            .setMinimumLoggingLevel(
                if (debuggable) android.util.Log.INFO else android.util.Log.ERROR
            )
            .build()
}

/** 周期任务的注册器（幂等；`KEEP` 保证不因每次冷启动而重置周期）。 */
object AutoTaskAlarmRepairScheduler {
    const val UNIQUE_WORK_NAME = "auto_task_alarm_repair"

    /** WorkManager 周期任务下限：15 分钟。 */
    const val INTERVAL_MINUTES = 15L

    /** 停止自动任务时撤销补偿 Worker（否则私有周期任务继续每 15 分钟空转唤醒）。 */
    fun cancel(context: Context) {
        kotlin.runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }.onFailure {
            AppLog.put("自动任务闹钟补偿取消失败", it)
        }
    }

    fun ensureScheduled(context: Context) {
        if (!useAutoTaskAlarmMode()) return
        // 未开启自动任务服务时不注册（开启时 start/refresh 会再调一次）
        if (!context.getPrefBoolean(PreferKey.autoTaskService)) return
        kotlin.runCatching {
            val request = PeriodicWorkRequest.Builder(
                AutoTaskAlarmRepairWorker::class.java,
                INTERVAL_MINUTES,
                TimeUnit.MINUTES
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }.onFailure {
            AppLog.put("自动任务闹钟补偿注册失败", it)
        }
    }
}

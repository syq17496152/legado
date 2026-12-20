package io.legado.app.service.kernel

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.help.cache.RssResultCache
import io.legado.app.help.config.AppConfig
import io.legado.app.help.notification.DndWindow
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.help.notification.NotificationGate
import io.legado.app.help.source.sortUrls
import io.legado.app.model.rss.Rss
import io.legado.app.service.RssUpdateNotifier
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import splitties.init.appCtx
import java.util.Calendar

/**
 * R24.5-R24.9 订阅定时刷新内核：到期的 `enabled && updateInterval>0` 源按间隔拉取首页，
 * 新文章入库 + 更新 `lastRefreshTime`；汇总通知（同源 24h 去重 / 应用开关 / 免打扰仅订阅）+
 * 文章保留策略（最近 N 条可配 / 已读旧文章按天清理，未读不动）。
 *
 * 约束：
 * - 关闭（updateInterval=0 或源禁用）⇒ 不产生任何网络请求；
 * - 并发上限 [RssUpdatePolicy.MAX_CONCURRENCY]（信号量），单源超时 60s；
 * - 单源失败不拖垮其它源，也不弹错误骚扰（只记 AppLog），由 Worker 返回 retry 做指数退避。
 */
object RssUpdateKernel {

    data class SourceOutcome(
        val sourceUrl: String,
        val success: Boolean,
        val newArticles: Int,
        val savedNotifyFlag: Boolean,
        val error: String? = null,
    )

    data class UpdateSummary(
        val dueCount: Int,
        val refreshedCount: Int,
        val newArticleCount: Int,
        val notifiedSourceCount: Int,
        val failedCount: Int,
    )

    /**
     * 后台刷新入口（Worker 调用）。
     *
     * @param nowMs 当前时间（测试可注入）；DND 判定使用设备本地时区分钟。
     */
    suspend fun runDueSources(nowMs: Long = System.currentTimeMillis()): UpdateSummary = withContext(IO) {
        val sources = appDb.rssSourceDao.all
        val due = sources.filter {
            RssUpdatePolicy.isDue(it.enabled, it.updateInterval, it.lastRefreshTime, nowMs)
        }
        if (due.isEmpty()) {
            return@withContext UpdateSummary(0, 0, 0, 0, 0)
        }
        val semaphore = Semaphore(RssUpdatePolicy.MAX_CONCURRENCY)
        val outcomes = coroutineScope {
            due.map { source ->
                async { semaphore.withPermit { refreshSourceOnce(source) } }
            }.awaitAll()
        }
        val successOutcomes = outcomes.filter { it.success }
        val newTotal = successOutcomes.sumOf { it.newArticles }
        var notifiedSources = 0

        // 汇总通知：仅 notifyNew=true 且有新增的源；同源 24h 去重；应用开关 + 免打扰（仅订阅提醒）
        val candidates = due.zip(outcomes).mapNotNull { (source, outcome) ->
            if (outcome.success && outcome.newArticles > 0 && source.notifyNew) {
                RssNotifyDedupe.Candidate(source.sourceUrl, outcome.newArticles, source.lastNotifyTime)
            } else {
                null
            }
        }
        val gateOpen = NotificationGate.shouldNotifyNow(
            category = NotificationCategory.RSS_UPDATE,
            categoryEnabled = AppConfig.notifyRssUpdateEnabled,
            nowMinuteOfDay = localMinuteOfDay(),
            dnd = DndWindow(AppConfig.dndEnabled, AppConfig.dndStartMinute, AppConfig.dndEndMinute),
            silentUntilMs = AppConfig.notifyRssSilentUntil,
            nowMs = System.currentTimeMillis(),
        )
        if (gateOpen) {
            val nowNotify = System.currentTimeMillis()
            val notifyDue = RssNotifyDedupe.selectDue(candidates, nowNotify)
            if (notifyDue.isNotEmpty()) {
                val (sourceCount, articleCount) = RssNotifyDedupe.summarize(notifyDue)
                val singleSourceUrl = notifyDue.singleOrNull()?.sourceUrl
                if (RssUpdateNotifier.notifySummary(appCtx, sourceCount, articleCount, singleSourceUrl)) {
                    notifyDue.forEach { candidate ->
                        appDb.rssSourceDao.updateLastNotifyTime(candidate.sourceUrl, nowNotify)
                    }
                    notifiedSources = sourceCount
                }
            }
        } else if (candidates.isNotEmpty()) {
            AppLog.putDebugWithTag(
                AppLog.TAG_RSS,
                "订阅刷新有新增但门控关闭（应用开关或免打扰）：skip notify sources=${candidates.size}",
                level = AppLog.Level.INFO,
            )
        }

        val failedCount = outcomes.count { !it.success }
        AppLog.putDebugWithTag(
            AppLog.TAG_RSS,
            "订阅定时刷新完成: due=${due.size} ok=${successOutcomes.size} fail=$failedCount new=$newTotal notifiedSources=$notifiedSources",
            level = AppLog.Level.INFO,
        )
        UpdateSummary(
            dueCount = due.size,
            refreshedCount = successOutcomes.size,
            newArticleCount = newTotal,
            notifiedSourceCount = notifiedSources,
            failedCount = failedCount,
        )
    }

    /**
     * 单 URL 网页源是否跳过定时刷新：sourceUrl 本身即网页入口，没有文章列表可抓，
     * 跳过可避免把网页 HTML 当 RSS/Atom 解析（XmlPullParserException）计入失败重试。
     */
    internal fun shouldSkipRefresh(source: RssSource): Boolean = source.singleUrl

    /** 刷新单个源（首页）：只刷新默认分类（第一条 sortUrls 项），新文章按 order 倒序入库。 */
    private suspend fun refreshSourceOnce(source: RssSource): SourceOutcome {
        if (shouldSkipRefresh(source)) {
            AppLog.putDebugWithTag(
                AppLog.TAG_RSS,
                "单URL源跳过定时刷新 sourceHash=${source.sourceUrl.hashCode()}",
                level = AppLog.Level.INFO,
            )
            return SourceOutcome(
                sourceUrl = source.sourceUrl,
                success = true,
                newArticles = 0,
                savedNotifyFlag = source.notifyNew,
            )
        }
        return kotlin.runCatching {
            withTimeout(RssUpdatePolicy.PER_SOURCE_TIMEOUT_MS) {
                val entry = kotlin.runCatching { source.sortUrls().firstOrNull() }.getOrNull()
                    ?: Pair("", source.sourceUrl)
                // 后台刷新必须拿到最新网络结果，绕过结果级短缓存
                RssResultCache.invalidateSource(source.sourceUrl)
                val articles = Rss.getArticlesAwait(entry.first, entry.second, source, 1).first
                val now = System.currentTimeMillis()
                val newOnes = ArrayList<RssArticle>()
                articles.forEach { article ->
                    val exists = kotlin.runCatching {
                        appDb.rssArticleDao.exists(article.origin, article.link, article.sort)
                    }.getOrDefault(false)
                    if (!exists) {
                        newOnes += article
                    }
                }
                if (newOnes.isNotEmpty()) {
                    var order = now
                    newOnes.forEach { it.order = order-- }
                    appDb.rssArticleDao.append(*newOnes.toTypedArray())
                }
                appDb.rssSourceDao.updateLastRefreshTime(source.sourceUrl, now)
                applyRetention(source.sourceUrl, now)
                SourceOutcome(
                    sourceUrl = source.sourceUrl,
                    success = true,
                    newArticles = newOnes.size,
                    savedNotifyFlag = source.notifyNew,
                )
            }
        }.getOrElse { e ->
            AppLog.put("订阅定时刷新失败 sourceHash=${source.sourceUrl.hashCode()}: ${e.localizedMessage}", e)
            SourceOutcome(
                sourceUrl = source.sourceUrl,
                success = false,
                newArticles = 0,
                savedNotifyFlag = source.notifyNew,
                error = e.localizedMessage,
            )
        }
    }

    /**
     * R24.9：按源执行保留策略（最近 N 条可配，默认 200；已读旧文章按天清理，默认 90 天）。
     *
     * 未读文章永远保留（`RssRetentionPolicy` 只选已读）；删除逐条走主键三元组，不影响其它源。
     */
    private suspend fun applyRetention(origin: String, nowMs: Long) {
        val keepCount = AppConfig.rssKeepCount
        val readMaxAgeDays = AppConfig.rssReadMaxAgeDays
        if (keepCount <= 0 && readMaxAgeDays <= 0) return
        val rows = appDb.rssArticleDao.retentionRows(origin).map {
            RssRetentionPolicy.Row(
                link = it.link,
                sort = it.sort,
                read = it.read,
                orderValue = it.orderValue,
            )
        }
        val toDelete = RssRetentionPolicy.selectToDelete(rows, keepCount, nowMs, readMaxAgeDays)
        if (toDelete.isEmpty()) return
        var removed = 0
        toDelete.forEach { row ->
            removed += appDb.rssArticleDao.deleteArticleKey(origin, row.link, row.sort)
        }
        AppLog.putDebugWithTag(
            AppLog.TAG_RSS,
            "订阅保留清理: originHash=${origin.hashCode()} selected=${toDelete.size} removed=$removed keep=$keepCount maxAgeDays=$readMaxAgeDays",
            level = AppLog.Level.INFO,
        )
    }

    private fun localMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
}

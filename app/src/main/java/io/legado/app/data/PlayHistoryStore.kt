package io.legado.app.data

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.PlayHistory
import io.legado.app.model.VideoPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AD-04: 播放历史持久化 Helper（跨会话进度恢复）
 *
 * 接口：
 * - save(articleUrl, videoUrl, position, duration): 异步保存播放进度
 * - load(articleUrl, videoUrl): 同步查询播放历史（需在 IO 线程调用）
 * - clear(articleUrl, videoUrl): 异步清除指定记录
 *
 * 安全性：
 * - save/clear 使用 runCatching 包裹，失败仅 AppLog.put 记录，不影响主播放链路
 * - load 返回 null 时不影响主播放链路
 * - 读取 VideoPlay.playerHistoryEnabled 配置，关闭时不保存
 */
object PlayHistoryStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 上次清理时间（进程内节流，见 [PlayHistoryRetention.PRUNE_INTERVAL_MS]）。 */
    private var lastPruneAt = 0L

    /**
     * 异步保存播放进度
     *
     * @param articleUrl 文章链接（无文章时传空字符串）
     * @param videoUrl 视频 URL
     * @param position 当前播放位置（毫秒）
     * @param duration 视频总时长（毫秒）
     * @param rssSourceId RSS 源 ID（可选）
     */
    fun save(
        articleUrl: String,
        videoUrl: String,
        position: Long,
        duration: Long,
        rssSourceId: String = ""
    ) {
        if (!VideoPlay.playerHistoryEnabled) return
        if (videoUrl.isBlank()) return

        scope.launch {
            kotlin.runCatching {
                pruneIfDue()
                val history = PlayHistory(
                    articleUrl = articleUrl,
                    videoUrl = videoUrl,
                    position = position,
                    duration = duration,
                    lastPlayTime = System.currentTimeMillis(),
                    rssSourceId = rssSourceId
                )
                appDb.playHistoryDao.insert(history)
            }.onFailure { e ->
                AppLog.put("PlayHistoryStore: save failed, error=${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * 同步查询播放历史（需在 IO 线程调用）
     *
     * @param articleUrl 文章链接（无文章时传空字符串）
     * @param videoUrl 视频 URL
     * @return PlayHistory? 无记录或关闭历史功能时返回 null
     */
    suspend fun load(articleUrl: String, videoUrl: String): PlayHistory? =
        withContext(Dispatchers.IO) {
            if (!VideoPlay.playerHistoryEnabled) return@withContext null
            if (videoUrl.isBlank()) return@withContext null

            kotlin.runCatching {
                appDb.playHistoryDao.get(articleUrl, videoUrl)
            }.onFailure { e ->
                AppLog.put("PlayHistoryStore: load failed, error=${e.javaClass.simpleName}")
            }.getOrNull()
        }

    /**
     * F183（2026-09-21）：查询某文章下**已看过**的集原始 URL 集合，供选集列表渲染「已看」态。
     *
     * 与 [load]/[save] 同口径：历史功能关闭或入参为空时返回空集（= 不标已看，不改变既有视觉）；
     * 查询失败按 runCatching 兜底返回空集，不影响播放链路。
     *
     * @param articleUrl 文章链接
     */
    suspend fun watchedVideoUrls(articleUrl: String): Set<String> =
        withContext(Dispatchers.IO) {
            if (!VideoPlay.playerHistoryEnabled) return@withContext emptySet()
            if (articleUrl.isBlank()) return@withContext emptySet()

            kotlin.runCatching {
                appDb.playHistoryDao.getWatchedVideoUrls(articleUrl).toSet()
            }.onFailure { e ->
                AppLog.put("PlayHistoryStore: watched list failed, error=${e.javaClass.simpleName}")
            }.getOrDefault(emptySet())
        }

    /**
     * 按保留期清理过期历史（同进程节流）。
     *
     * 说明：只挂在 save 链路上 —— 不播放就不会产生新行，也就没有清理压力；
     * 首次 save 必然清理一次，之后每 [PlayHistoryRetention.PRUNE_INTERVAL_MS] 至多一次。
     */
    @Synchronized
    private fun pruneIfDue() {
        val now = System.currentTimeMillis()
        if (!PlayHistoryRetention.shouldPrune(now, lastPruneAt)) return
        lastPruneAt = now
        appDb.playHistoryDao.deleteBefore(PlayHistoryRetention.cutoff(now))
    }

    /**
     * 异步清除指定播放历史
     */
    fun clear(articleUrl: String, videoUrl: String) {
        scope.launch {
            kotlin.runCatching {
                appDb.playHistoryDao.delete(articleUrl, videoUrl)
            }.onFailure { e ->
                AppLog.put("PlayHistoryStore: clear failed, error=${e.javaClass.simpleName}")
            }
        }
    }
}

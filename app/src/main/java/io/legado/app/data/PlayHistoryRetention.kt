package io.legado.app.data

/**
 * 播放历史保留策略（纯函数，便于 JVM 单测）。
 *
 * 视频直链常带轮换 token，同一集每次播放可能落一条新 (articleUrl, videoUrl)；
 * 历史表原本无任何清理 ⇒ 长期使用持续累积，且失效 URL 的「已看」标记会失真。
 * 约定：保留 [RETENTION_MS]（30 天），清理动作按 [PRUNE_INTERVAL_MS] 节流（避免每次 save 都删表）。
 */
internal object PlayHistoryRetention {

    /** 历史保留期：30 天。 */
    const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000

    /** 清理节流间隔：同一进程内最多每 6 小时清理一次。 */
    const val PRUNE_INTERVAL_MS = 6L * 60 * 60 * 1000

    /** 早于该时间戳的记录应删除。 */
    fun cutoff(now: Long): Long = now - RETENTION_MS

    /** 是否到清理时机（进程内首次调用必然为 true）。 */
    fun shouldPrune(now: Long, lastPruneAt: Long): Boolean {
        return lastPruneAt <= 0L || now - lastPruneAt >= PRUNE_INTERVAL_MS
    }
}

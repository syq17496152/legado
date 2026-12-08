package io.legado.app.help.gsyVideo

/**
 * CT-08：弹幕预取范围策略（纯函数）。
 *
 * 只决定「要不要预取、预取哪几集」；真正的网络与解析由调用方（默认关闭的开关）执行。
 * 约束：并发上限 1（播放器前台优先），默认只预取后 1 集，不跨越剧集边界。
 */
object DanmakuPrefetchPolicy {

    /** 预取并发上限（同时只有一个预取任务） */
    const val MAX_CONCURRENT = 1

    /** 默认向后预取集数 */
    const val PREFETCH_AHEAD = 1

    /**
     * @param currentIndex 当前集下标（0 基）
     * @param total 总集数
     * @param ahead 向后预取集数
     * @return 需要预取的下标区间；无可用目标返回 null（已是最后一集 / 集数非法）
     */
    fun plan(currentIndex: Int, total: Int, ahead: Int = PREFETCH_AHEAD): IntRange? {
        if (total <= 0 || currentIndex < 0 || currentIndex >= total) return null
        if (ahead <= 0) return null
        val from = currentIndex + 1
        val to = minOf(currentIndex + ahead, total - 1)
        if (from > to) return null
        return from..to
    }
}

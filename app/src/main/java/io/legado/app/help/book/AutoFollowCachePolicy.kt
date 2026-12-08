package io.legado.app.help.book

import kotlin.math.min

/**
 * W4-5.3（E3 / R-NS-23）：自动追更缓存策略（纯逻辑，JVM 可测）。
 *
 * 目标：书架更新到新章后，把**新章**补进正文缓存，让「追更」的书离线也能续读。
 * 与既有 `MainViewModel.addDownload`（围绕当前阅读位置预下载）互补：
 * - 条件：在线文本 + 读过（或本就有缓存）+ 更新前确实有缓存目录；
 * - 范围：只取 `[旧总章数, 新总章数-1]`，绝不回补历史章节；
 * - 上限：单轮 ≤ [MAX_PER_ROUND] 章，且受当日剩余额度 [DAILY_LIMIT] 约束。
 */
object AutoFollowCachePolicy {

    /** 单轮最多追更章节数（防某本书一次放出几百章时打爆网络与磁盘）。 */
    const val MAX_PER_ROUND = 10

    /** 每日追更缓存总章数上限（跨书累计）。 */
    const val DAILY_LIMIT = 200

    /** 落点：闭区间章节索引。 */
    data class Plan(val startIndex: Int, val endIndex: Int) {
        val count: Int
            get() = endIndex - startIndex + 1
    }

    /**
     * @param isOnlineText 是否在线文本（音频/视频/图片/本地书的「正文」不是章节正文）
     * @param hasRead      是否读过（阅读进度 > 0，或本就有缓存）
     * @param hasCachedBefore 更新前是否已有正文缓存目录内容
     * @param oldTotal     更新前的总章数
     * @param newTotal     更新后的总章数
     * @param dailyBudgetLeft 当日剩余额度
     * @return null = 不追更
     */
    fun plan(
        isOnlineText: Boolean,
        hasRead: Boolean,
        hasCachedBefore: Boolean,
        oldTotal: Int,
        newTotal: Int,
        dailyBudgetLeft: Int
    ): Plan? {
        if (!isOnlineText || !hasRead || !hasCachedBefore) return null
        if (oldTotal < 0 || newTotal <= oldTotal) return null
        val start = oldTotal
        val end = newTotal - 1
        val allowed = min(min(end - start + 1, MAX_PER_ROUND), dailyBudgetLeft)
        if (allowed <= 0) return null
        return Plan(start, start + allowed - 1)
    }

    /** 当日剩余额度（跨天自动重置）。 */
    fun quotaLeft(storedDate: String, today: String, usedToday: Int, limit: Int = DAILY_LIMIT): Int {
        val used = if (storedDate == today) usedToday else 0
        return (limit - used).coerceAtLeast(0)
    }
}

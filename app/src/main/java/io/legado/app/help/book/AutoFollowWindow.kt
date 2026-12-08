package io.legado.app.help.book

/**
 * CT-15：自动追更窗口（纯逻辑，JVM 可测）。
 *
 * 在 [AutoFollowCachePolicy] 给出「本轮追更范围」之后，再做两道收敛：
 * 1. **时效**：只追最近 [MAX_AGE_HOURS] 小时内有过更新的书（更旧的更新不打扰）
 * 2. **就近**：一次放出很多章时，只补最近的 [RECENT_CHAPTERS] 章（更早的等用户读到再说）
 *
 * 说明：
 * - `updatedAtMs <= 0`（来源未提供时间）不按过期拒绝，避免误伤；
 * - 手动下载不经过本窗口，也不消耗追更额度（见 `AutoFollowCacheBudget` 只在自动路径记账）。
 */
object AutoFollowWindow {

    /** 一次追更最多覆盖「最近 N 章」 */
    const val RECENT_CHAPTERS = 5

    /** 超过该小时数的更新不再自动追更 */
    const val MAX_AGE_HOURS = 72L

    /**
     * @param plan 原始追更范围（来自 `AutoFollowCachePolicy.plan`）
     * @param updatedAtMs 最近更新时间（毫秒）；<=0 视为未知
     * @param nowMs 当前时间（毫秒）
     * @return null = 窗口外，本轮不追更
     */
    fun apply(
        plan: AutoFollowCachePolicy.Plan,
        updatedAtMs: Long,
        nowMs: Long,
        recentChapters: Int = RECENT_CHAPTERS,
        maxAgeHours: Long = MAX_AGE_HOURS
    ): AutoFollowCachePolicy.Plan? {
        if (updatedAtMs > 0 && maxAgeHours > 0) {
            val ageMs = nowMs - updatedAtMs
            if (ageMs > maxAgeHours * 3_600_000L) return null
        }
        if (recentChapters <= 0) return null
        val start = maxOf(plan.startIndex, plan.endIndex - recentChapters + 1)
        if (start > plan.endIndex) return null
        return AutoFollowCachePolicy.Plan(start, plan.endIndex)
    }
}

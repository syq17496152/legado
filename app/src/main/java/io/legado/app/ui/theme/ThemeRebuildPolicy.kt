package io.legado.app.ui.theme

/**
 * R-22：主题重建的「第三层防抖」判定（纯函数，单测锁定）。
 *
 * 现有两层：`ThemeSync.bump()` 重组 + `EventBus.RECREATE` 重建页面。
 * 但连续调色（拖动透明度/取色盘）会连发 RECREATE，导致页面反复闪重建；
 * 且同一次交互内多次请求没有收敛窗口。
 *
 * 口径：请求合并窗口 [DEBOUNCE_MS]，真正投递重建事件的最小间隔 [COOLDOWN_MS]。
 */
object ThemeRebuildPolicy {

    /** 合并窗口：窗口内的连续请求只保留最后一次。 */
    const val DEBOUNCE_MS = 400L

    /** 冷却：两次真正重建之间的最小间隔。 */
    const val COOLDOWN_MS = 2_000L

    /** 是否处于合并窗口内（应重置定时器而不是立即投递）。 */
    fun withinDebounce(lastRequestAt: Long, now: Long): Boolean =
        now - lastRequestAt < DEBOUNCE_MS

    /** 是否允许真正投递重建事件（冷却未过则不投递，改为重排）。 */
    fun canDispatch(lastDispatchAt: Long, now: Long): Boolean =
        now - lastDispatchAt >= COOLDOWN_MS

    /**
     * 计算下一次投递的延迟（decoration-center-20261204 5.1）。
     *
     * 口径：`max(合并窗口剩余, 冷却剩余)`，两者都取 0 下界。
     *
     * 为什么不是「命中冷却就丢弃」：连续调色时冷却内的请求若被丢弃，
     * 用户最后一次操作可能永远不生效（饥饿）。重排到冷却结束再投递一次，
     * 既保证最终状态生效，又保证相邻两次真正重建间隔 ≥ [COOLDOWN_MS]。
     */
    fun resolveDelay(lastRequestAt: Long, lastDispatchAt: Long, now: Long): Long {
        val debounceLeft = (lastRequestAt + DEBOUNCE_MS - now).coerceAtLeast(0)
        val cooldownLeft = (lastDispatchAt + COOLDOWN_MS - now).coerceAtLeast(0)
        return maxOf(debounceLeft, cooldownLeft)
    }
}

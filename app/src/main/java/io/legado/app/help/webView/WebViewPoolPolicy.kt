package io.legado.app.help.webView

/**
 * NF-07 O3：WebView 池策略常量与纯函数（便于 JVM 单测锁定口径）。
 *
 * 设计依据：docs/specs/forks-adoption-and-bugfix/nf07-o2-o3-design.md §2.2
 * - C1 销毁延后：视图销毁后 3 分钟再回收（此前立即销毁 ⇒ 返回即冷建）
 * - C2 参数调整：限定域池上限 2 → 3，空闲 30s → 180s
 * - C4 内存闸门：MODERATE/LOW 时限定域池上限降为 2；CRITICAL 由全局覆盖归零
 */
internal object WebViewPoolPolicy {

    /** C2：限定域（DISCOVERY/RSS）缓存上限 */
    const val SCOPED_MAX = 3

    /** C2：限定域空闲超时 */
    const val SCOPED_IDLE_MS: Long = 180 * 1000L

    /** C1：视图销毁后的延后回收时长 */
    const val SCOPED_DESTROY_DELAY_MS: Long = 180 * 1000L

    /** C4：内存承压时限定域池上限 */
    const val SCOPED_PRESSURE_MAX = 2

    /**
     * 实际可用上限：
     * - 全局覆盖（CRITICAL=0）对所有域生效；
     * - 限定域覆盖只在 DISCOVERY/RSS 生效（不影响 GLOBAL 池容量）；
     * - 覆盖值不得高于域自身配置（防止「覆盖放大」）。
     */
    fun effectiveMax(
        base: Int,
        isScoped: Boolean,
        globalOverride: Int?,
        scopedOverride: Int?
    ): Int {
        globalOverride?.let { return minOf(it, base) }
        if (isScoped) {
            scopedOverride?.let { return minOf(it, base) }
        }
        return base
    }

    /**
     * 闲置实例的回收超时（按 `Stack` 遍历下标换算）。
     *
     * 缺陷（2026-12-04）：`idlePool` 是 `Stack`，下标 0 = **最早 push**（最旧），
     * `pop()`（实际复用）取的是 **末尾**（最近释放、最热）。原实现把长超时给了 `index == 0`
     * ⇒ 最旧实例被保留 30 分钟、最热的实例 5 分钟就被销毁，与「保留一个热实例供返回复用」
     * 的设计意图相反（用户 5~30 分钟内返回必然冷建）。
     *
     * 口径：长超时只给**队尾**（最近释放的实例）；池中仅剩一个时它自然就是队尾，
     * 等价「最后一个闲置 30 分钟」。
     */
    fun idleTimeoutFor(index: Int, size: Int, idleMs: Long, lastIdleMs: Long): Long =
        if (index == size - 1) lastIdleMs else idleMs
}

package io.legado.app.help.perf

/**
 * R20.1 冷启动分阶段打点 —— **release 变体空实现**（与 `src/debug/` 同名对象成对，
 * 按变体拆 sourceSet，见 debug 版 KDoc）。
 */
object StartupTrace {

    /** release 不量测：恒返回 -1。 */
    fun sinceProcessStartMs(): Long = -1L

    /** release 无打点：空实现。 */
    fun mark(name: String) {
        // no-op
    }

    /** release 无打点：空实现。 */
    fun begin(section: String) {
        // no-op
    }

    /** release 无打点：空实现。 */
    fun end(section: String) {
        // no-op
    }
}

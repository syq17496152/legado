package io.legado.app.help.book

/**
 * CT-05：阅读进度落盘合并器（纯 JVM，可注入时钟/调度，便于单测）。
 *
 * 语义：**尾延迟**（trailing）——请求后等窗口结束才写；窗口内的重复请求只保留一次，
 * 写盘时由调用方读取「当前最新」字段，因此中间翻了多少页都只写一次。
 *
 * 与「立即写」的边界：
 * - 切章/切书/全量更新必须 [requestImmediate]（不留在窗口里，避免进度回退）
 * - 离页必须 [flush]（把窗口内未决的进度补写）
 */
class ProgressSaveCoalescer(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val scheduleAt: (delayMs: Long, task: () -> Unit) -> Unit = { _, _ -> },
    private val write: () -> Unit
) {

    companion object {
        const val DEFAULT_WINDOW_MS = 800L
    }

    private var pending = false
    private var scheduled = false

    /** 请求一次延迟写（同一窗口只排一次） */
    @Synchronized
    fun request() {
        pending = true
        if (scheduled) return
        scheduled = true
        scheduleAt(windowMs) { flush() }
    }

    /** 立即写并取消未决窗口（切章/切书/全量更新） */
    @Synchronized
    fun requestImmediate() {
        pending = false
        scheduled = false
        write()
    }

    /** 窗口结束或离页：有未决才写 */
    @Synchronized
    fun flush() {
        scheduled = false
        if (!pending) return
        pending = false
        write()
    }

    fun hasPending(): Boolean = pending
}

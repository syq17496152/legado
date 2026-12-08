package io.legado.app.help.process

/**
 * CT-07：同步捕获合并器（纯 JVM，可注入时钟/调度）。
 *
 * 用途：把「按 key 覆盖式写入」类任务（备份/统计/缓存写）合并成一次批量执行，
 * 避免高频提交造成重复扫描。**不接显式保存/同步主链路**（设计红线）。
 *
 * 语义：
 * - 同 key 后提交覆盖先提交（只保留最后一次）
 * - 首次提交后 `idleMs` 或距首次 `deadlineMs` 先到者触发一次批量执行
 * - [flush] 立即执行未决任务
 */
class CoalescedWork(
    private val idleMs: Long = DEFAULT_IDLE_MS,
    private val deadlineMs: Long = DEFAULT_DEADLINE_MS,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val scheduleAt: (delayMs: Long, task: () -> Unit) -> Unit = { _, _ -> },
    private val runAll: (Collection<() -> Unit>) -> Unit
) {

    companion object {
        const val DEFAULT_IDLE_MS = 300L
        const val DEFAULT_DEADLINE_MS = 2_000L
        private const val NEVER = Long.MIN_VALUE
    }

    private val pending = LinkedHashMap<String, () -> Unit>()
    private var firstSubmitAt = NEVER
    private var scheduled = false

    /** 已执行批次数（供日志/断言观测） */
    var runCount: Int = 0
        private set

    fun submit(key: String, task: () -> Unit) {
        pending[key] = task
        val t = now()
        if (firstSubmitAt == NEVER) firstSubmitAt = t
        val deadlineLeft = deadlineMs - (t - firstSubmitAt)
        if (deadlineLeft <= 0) {
            fire()
            return
        }
        if (!scheduled) {
            scheduled = true
            scheduleAt(minOf(idleMs, deadlineLeft)) { fire() }
        }
    }

    fun flush() {
        fire()
    }

    fun pendingCount(): Int = pending.size

    private fun fire() {
        scheduled = false
        firstSubmitAt = NEVER
        if (pending.isEmpty()) return
        val tasks = pending.values.toList()
        pending.clear()
        runCount++
        runAll(tasks)
    }
}

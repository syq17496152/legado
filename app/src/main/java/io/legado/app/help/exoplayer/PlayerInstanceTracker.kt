package io.legado.app.help.exoplayer

import java.util.concurrent.atomic.AtomicInteger

/**
 * CT-F-06 / C-02：播放器实例活跃计数（**只观测、不改行为**）。
 *
 * 为什么需要：实例池关闭后仍可能出现「同一时刻 2+ 实例」，或退出播放页后 active ≠ 0（spare 泄漏）。
 * 用最小打点（AtomicInteger + identityHashCode）把这类问题变成可断言日志，避免靠猜。
 *
 * 线程安全：全部是原子操作，无 I/O、无锁；release 版也可保留（开销可忽略）。
 * 入参类型为 [Any]（而非 ExoPlayer）：计数与 tag 只依赖 identityHashCode，
 * 这样 JVM 单测可注入假对象验证状态机；生产调用点传 ExoPlayer 不受影响。
 */
internal object PlayerInstanceTracker {

    private val active = AtomicInteger(0)

    /** 构建（或从池/预建拿到的）实例计入活跃；返回自增序号（仅用于日志区分） */
    fun onBuild(player: Any): Int = active.incrementAndGet()

    /** 释放实例；返回扣减后的活跃数（可能为 0 或负值，由报告侧判定） */
    fun onRelease(player: Any): Int = active.decrementAndGet()

    fun activeCount(): Int = active.get()

    /** `ins=<6位hex>`：identityHashCode 低 24 位，足够区分同进程 3~5 个实例 */
    fun tagOf(player: Any): String {
        val ins = System.identityHashCode(player) and 0xFFFFFF
        return "ins=" + Integer.toHexString(ins).padStart(6, '0')
    }

    /** 单测复位（活跃数归零） */
    fun resetForTest() {
        active.set(0)
    }
}

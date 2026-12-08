package io.legado.app.help.gsyVideo

/**
 * CT-03：播放器音量档位落盘合并器（纯 JVM，可注入时钟与调度，便于单测）。
 *
 * 为什么需要：GSY 手势拖动音量时每帧都会回调 `setVolume`，若每次直接写
 * SharedPreferences 会在主线程产生高频磁盘写入。这里采用
 * 「leading 立即写 + 窗口内合并 + 窗口末尾补写最终值」：
 * 首帧就有档位，同时保证最后一次拖动结果不丢。
 *
 * - 低于 [MIN_PERSIST_VOLUME] 的取值视为「静音手势」，不覆盖记忆档位
 * - 线程安全：`setVolume` 可能来自触摸回调与播放器线程，统一加锁
 */
class VolumeWriteCoalescer(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val scheduleAt: (delayMs: Long, task: () -> Unit) -> Unit = { _, _ -> },
    private val persist: (Float) -> Unit
) {

    companion object {
        const val DEFAULT_WINDOW_MS = 400L
        const val MIN_PERSIST_VOLUME = 0.05f
        private const val NEVER = Long.MIN_VALUE
    }

    private var latest = 0f
    private var lastWriteAt = NEVER
    private var scheduled = false
    private var dirty = false

    /**
     * 提交一次音量变化。
     * @return true 表示本次已立即落盘（leading edge），false 表示已合并到窗口末尾
     */
    @Synchronized
    fun submit(volume: Float): Boolean {
        val v = volume.coerceIn(0f, 1f)
        if (v < MIN_PERSIST_VOLUME) return false
        latest = v
        dirty = true
        val t = now()
        if (lastWriteAt == NEVER || t - lastWriteAt >= windowMs) {
            write(t)
            return true
        }
        if (!scheduled) {
            scheduled = true
            scheduleAt(windowMs - (t - lastWriteAt)) { flush() }
        }
        return false
    }

    /** 窗口末尾或退出播放页时调用：把未落盘的最终档位写下去 */
    @Synchronized
    fun flush() {
        scheduled = false
        if (dirty) write(now())
    }

    private fun write(t: Long) {
        dirty = false
        lastWriteAt = t
        persist(latest)
    }
}

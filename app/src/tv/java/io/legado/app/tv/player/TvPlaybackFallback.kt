package io.legado.app.tv.player

/** 播放失败降级阶梯（Phase 6.3）：硬解 → 软解 → 降低分辨率 → 换线路。 */
enum class TvPlaybackStrategy {
    HARDWARE,
    SOFTWARE,
    LOWER_RESOLUTION,
}

data class TvPlaybackAttempt(
    val lineIndex: Int,
    val strategy: TvPlaybackStrategy
)

/**
 * 播放降级状态机（纯 Kotlin，便于单测）。
 *
 * 失败时按 [STEPS] 逐步降级；当前线路穷尽后切下一条线路并回到硬解；
 * 全部线路耗尽返回 null（由 UI 展示错误页 + 重试入口）。
 */
class TvPlaybackFallback(lineCount: Int) {

    private val lines = lineCount.coerceAtLeast(1)
    private var lineIndex = 0
    private var stepIndex = 0

    fun current(): TvPlaybackAttempt = TvPlaybackAttempt(lineIndex, STEPS[stepIndex])

    /** 记录一次失败并返回下一次尝试；无更多组合返回 null。 */
    fun onFailure(): TvPlaybackAttempt? {
        if (stepIndex < STEPS.lastIndex) {
            stepIndex++
            return current()
        }
        if (lineIndex < lines - 1) {
            lineIndex++
            stepIndex = 0
            return current()
        }
        return null
    }

    fun reset() {
        lineIndex = 0
        stepIndex = 0
    }

    companion object {
        val STEPS = listOf(
            TvPlaybackStrategy.HARDWARE,
            TvPlaybackStrategy.SOFTWARE,
            TvPlaybackStrategy.LOWER_RESOLUTION
        )
    }
}

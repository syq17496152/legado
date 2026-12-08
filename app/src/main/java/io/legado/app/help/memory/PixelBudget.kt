package io.legado.app.help.memory

import io.legado.app.help.MemoryPressure
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 图片解码像素预算（纯函数，JVM 可测）。
 *
 * 目标（OOM 审计 v6.6 O1/O9）：
 * - 不再只按单边宽度算 `inSampleSize`；按“视图尺寸 + 可用堆”给出总像素上限；
 * - 压力时临时降采样，压力解除后由调用方重新按高档解码（本对象不持有状态）；
 * - 小图不放大；可见边不低于 viewport 的 [VIEWPORT_FLOOR_SCALE]，避免糊成马赛克。
 */
object PixelBudget {

    /** 回滚开关：false 时返回“按视图尺寸、不额外降采样”的旧行为。 */
    @Volatile
    var enabled: Boolean = true

    const val VIEWPORT_FLOOR_SCALE = 0.7f

    /** 单张图最多占用可用堆的比例（再除以 4 字节/像素得到像素数）。 */
    private const val AVAILABLE_RATIO = 0.10f

    data class Target(
        val width: Int,
        val height: Int,
        val inSampleSize: Int
    )

    /**
     * @param srcWidth 源图宽（bounds）
     * @param srcHeight 源图高（bounds）
     * @param viewportWidth 实际显示宽（像素）
     * @param viewportHeight 实际显示高（像素）
     * @param available 当前可用堆（字节）
     * @param level 压力档
     */
    fun clamp(
        srcWidth: Int,
        srcHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        available: Long,
        level: MemoryPressure.PressureLevel
    ): Target {
        if (srcWidth <= 0 || srcHeight <= 0) {
            return Target(max(1, viewportWidth), max(1, viewportHeight), 1)
        }
        if (!enabled || viewportWidth <= 0 || viewportHeight <= 0) {
            return Target(srcWidth, srcHeight, 1)
        }
        val scale = when (level) {
            MemoryPressure.PressureLevel.LOW -> 0.85f
            MemoryPressure.PressureLevel.CRITICAL -> VIEWPORT_FLOOR_SCALE
            else -> 1f
        }
        val maxPixels = ((available.coerceAtLeast(0L) * AVAILABLE_RATIO) / 4f)
            .toLong()
            .coerceAtLeast(256L * 1024L)

        val desiredW = min(srcWidth, max(1, ceil(viewportWidth * scale).toInt()))
        val desiredH = min(srcHeight, max(1, ceil(viewportHeight * scale).toInt()))

        var sample = max(
            1,
            max(ceil(srcWidth.toDouble() / desiredW).toInt(), ceil(srcHeight.toDouble() / desiredH).toInt())
        )
        while (pixels(srcWidth, srcHeight, sample) > maxPixels && sample < MAX_SAMPLE) {
            sample *= 2
        }
        // 可见边下限优先于像素上限：以视口短边为基准（图片按比例缩放，长边不会比短边更糊）。
        val floorEdge = max(1, (min(viewportWidth, viewportHeight) * VIEWPORT_FLOOR_SCALE).toInt())
        while (sample > 1 && (srcWidth / sample < floorEdge || srcHeight / sample < floorEdge)) {
            sample /= 2
        }
        val outW = max(1, srcWidth / sample)
        val outH = max(1, srcHeight / sample)
        return Target(outW, outH, sample)
    }

    private const val MAX_SAMPLE = 64

    private fun pixels(width: Int, height: Int, sample: Int): Long {
        val s = sample.coerceAtLeast(1).toLong()
        return (width / s) * (height / s)
    }
}

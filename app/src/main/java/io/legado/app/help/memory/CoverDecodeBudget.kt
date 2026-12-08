package io.legado.app.help.memory

import io.legado.app.help.MemoryPressure

/**
 * 封面/头图像素预算（OOM v6.6 O14）。
 *
 * 高清封面原实现 `SIZE_ORIGINAL + ARGB_8888`，源图 1000px+ 时单张可达 6MB 且随分辨率上不封顶；
 * 这里按“屏幕宽 × 2（密度余量）× 压力档”给出目标像素，宽裕时接近原图，压力时临时降到 50%。
 */
object CoverDecodeBudget {

    @Volatile
    var enabled: Boolean = true

    fun scale(level: MemoryPressure.PressureLevel): Float = when (level) {
        MemoryPressure.PressureLevel.LOW -> 0.75f
        MemoryPressure.PressureLevel.CRITICAL -> 0.5f
        else -> 1f
    }

    /** 目标边长（px）：屏幕宽 × 2 × 压力档，至少 64px。 */
    fun targetPixels(screenWidthPx: Int, level: MemoryPressure.PressureLevel): Int {
        val base = screenWidthPx.coerceAtLeast(1)
        return (base * 2 * scale(level)).toInt().coerceAtLeast(64)
    }

    /** 危急档用 RGB_565 省一半内存；压力解除后回到 ARGB_8888。 */
    fun useRgb565(level: MemoryPressure.PressureLevel): Boolean =
        enabled && level == MemoryPressure.PressureLevel.CRITICAL
}

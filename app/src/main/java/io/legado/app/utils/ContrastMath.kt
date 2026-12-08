package io.legado.app.utils

/**
 * 纯数学对比度工具（无 Android 依赖，可单测）。
 *
 * 背景（U60 / ui-ux-audit-20261206）：原 `contrastOnColor` 用「亮度 ≥ 0.5 取黑」的固定阈值，
 * 对浅强调色（如 `#FF8A65` L≈0.35）会误判为暗底而选白字，实测对比度仅 2.31（<3.0）。
 * 正确做法是直接比较黑/白两种前景的 **WCAG 对比度**，取比值更大者。
 */
object ContrastMath {

    const val BLACK: Int = 0xFF000000.toInt()
    const val WHITE: Int = 0xFFFFFFFF.toInt()

    /** WCAG 2.x 相对亮度（sRGB 分量先线性化）。 */
    fun relativeLuminance(argb: Int): Double {
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** WCAG 对比度（1.0 ~ 21.0）。 */
    fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** 在黑色/白色中选择与背景对比度更高的前景色。 */
    fun bestForeground(background: Int): Int =
        if (contrastRatio(WHITE, background) >= contrastRatio(BLACK, background)) WHITE else BLACK

    private fun channel(value: Int): Double {
        val c = value / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun Double.pow(exp: Double): Double = Math.pow(this, exp)
}

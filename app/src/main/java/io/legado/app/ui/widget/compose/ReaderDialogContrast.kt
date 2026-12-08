package io.legado.app.ui.widget.compose

/**
 * 阅读页浮层的文字色对比兜底（纯函数，无 Android 依赖 ⇒ JVM 可测）。
 *
 * 背景：阅读页可独立设置背景与文字色（`ReadBookConfig`），与 App 全局夜间标志
 * （`AppConfig.isNightTheme`）并不总是同步。若浮层直接套用「全局夜间 ⇒ 浅色字」，
 * 在浅色背景上会出现「白底浅灰字」。
 *
 * 这里按 **WCAG 相对亮度** 判断背景明暗，并校验首选文字的对比度：
 * 低于 3.0 时改用与背景相反方向的墨色兜底。
 */
object ReaderDialogContrast {

    /** 正文最小对比度（WCAG AA 对大字号的阈值，适合弹框正文）。 */
    const val MIN_CONTRAST = 3.0f

    private const val DARK_INK = 0xFF1F1F1F.toInt()
    private const val LIGHT_INK = 0xFFF2F2F2.toInt()

    fun isDark(background: Int): Boolean = relativeLuminance(background) < 0.5f

    /**
     * 返回在 [background] 上可读的文字色。
     * [preferred] 对比度足够时保留（尊重用户自定义正文色），否则回落黑/白墨色。
     */
    fun readableText(
        background: Int,
        preferred: Int,
        darkInk: Int = DARK_INK,
        lightInk: Int = LIGHT_INK
    ): Int {
        val fallback = if (isDark(background)) lightInk else darkInk
        return if (contrastRatio(background, preferred) >= MIN_CONTRAST) preferred else fallback
    }

    fun contrastRatio(a: Int, b: Int): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    fun relativeLuminance(color: Int): Float {
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    private fun channel(value: Int): Float {
        val s = value / 255f
        return if (s <= 0.03928f) s / 12.92f else Math.pow(((s + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    }
}

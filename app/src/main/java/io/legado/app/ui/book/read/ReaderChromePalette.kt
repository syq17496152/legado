package io.legado.app.ui.book.read

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * CT-F-04：阅读页 chrome（菜单 / 页眉页脚 / 底部进度条）调色板。
 *
 * 全部从**传入的阅读背景色 + 主题 primary** 派生，不新增任何硬编码 hex；
 * `ink` 只有「对比度兜底端点」是纯黑/纯白（WCAG 阈值：普通 ≥4.5、墨水屏 ≥7）。
 */
data class ReaderChromePalette(
    val barSurface: Color,
    val hoverSurface: Color,
    val ink: Color,
    val inkMuted: Color,
    val accent: Color,
    val divider: Color,
    val effectiveContrast: Float
) {

    companion object {

        private const val BAR_TINT = 0.06f
        private const val HOVER_TINT = 0.08f
        private const val MUTED_ALPHA = 0.62f
        private const val DIVIDER_ALPHA = 0.10f
        private const val MIN_CONTRAST = 4.5f
        private const val MIN_CONTRAST_EINK = 7f

        /**
         * @param background 阅读页背景色（或背景图均值色）
         * @param isDark 当前是否暗色
         * @param isEInk 墨水屏（无悬停反馈）
         * @param isOled OLED 纯黑（背景压成纯黑）
         * @param primary 主题色
         */
        fun of(
            background: Color,
            isDark: Boolean,
            isEInk: Boolean,
            isOled: Boolean,
            primary: Color
        ): ReaderChromePalette {
            val base = if (isOled) Color.Black else background
            val barSurface = lerp(base, primary, BAR_TINT)
            val threshold = if (isEInk) MIN_CONTRAST_EINK else MIN_CONTRAST
            // 亮背景取深墨、暗背景取浅墨；再按阈值兜底（黑/白两端取满足者）
            val preferred = if (isDark || isOled || relativeLuminance(base) < 0.5f) {
                Color.White
            } else {
                Color.Black
            }
            val ink = pickInk(barSurface, preferred, threshold)
            val hover = if (isEInk) barSurface else lerp(barSurface, ink, HOVER_TINT)
            return ReaderChromePalette(
                barSurface = barSurface,
                hoverSurface = hover,
                ink = ink,
                inkMuted = ink.copy(alpha = MUTED_ALPHA),
                accent = primary,
                divider = ink.copy(alpha = DIVIDER_ALPHA),
                effectiveContrast = contrastRatio(barSurface, ink)
            )
        }

        private fun pickInk(surface: Color, preferred: Color, threshold: Float): Color {
            if (contrastRatio(surface, preferred) >= threshold) return preferred
            val black = contrastRatio(surface, Color.Black)
            val white = contrastRatio(surface, Color.White)
            return when {
                black >= threshold && black >= white -> Color.Black
                white >= threshold -> Color.White
                // 两端都不达标（极端中灰）：取较大者，不降低标准
                else -> if (black >= white) Color.Black else Color.White
            }
        }

        /** WCAG 相对亮度 */
        internal fun relativeLuminance(color: Color): Float =
            0.2126f * linear(color.red) + 0.7152f * linear(color.green) + 0.0722f * linear(color.blue)

        private fun linear(c: Float): Float =
            if (c <= 0.03928f) c / 12.92f
            else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

        /** WCAG 对比度（1..21） */
        internal fun contrastRatio(a: Color, b: Color): Float {
            val la = relativeLuminance(a)
            val lb = relativeLuminance(b)
            return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
        }
    }
}

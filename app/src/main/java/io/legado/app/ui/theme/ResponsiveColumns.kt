package io.legado.app.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * CT-F-08：响应式列数（纯函数，零 UI 依赖）。
 *
 * 规则：窄屏恒 1 列；宽屏（≥600dp）默认 2 列，但**字体放大到 1.3 以上**时退回 1 列——
 * 大字号下两列会把文字挤成竖排/截断（历史截图问题）。
 */
object ResponsiveColumns {

    /** 平板/宽屏阈值（M3 里 medium width 的起点） */
    val TABLET_MIN_WIDTH: Dp = 600.dp

    /** 两列允许的最大字体缩放（严格大于该值即退回单列） */
    const val MAX_FONT_SCALE_FOR_TWO = 1.3f

    fun columns(maxWidth: Dp, fontScale: Float): Int {
        if (maxWidth < TABLET_MIN_WIDTH) return 1
        if (fontScale > MAX_FONT_SCALE_FOR_TWO) return 1
        return 2
    }
}

package io.legado.app.ui.widget.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 二期 R14：Tab **唯一一套**外观的规格单源。
 *
 * 背景：全仓 Tab 曾有 4 类实现（Material TabLayout / M3 TabRow / 自绘 11 处 / 筛选 Chip 6 处），
 * 指示器 4 种、高度 5 档、字号 3 档、圆角 4 档。用户 2026-12-14 裁定「必须归一成一套」。
 *
 * 口径：所有 Tab/Chip/分段**共用**本规格，只允许两个行为参数（多选 / 是否滚动），
 * 不允许任何外观变体。新增门禁 G-87 守门（禁止再直用 TabLayout/TabRow/自定义 chip 样式）。
 */
object AppTabSpec {

    /** 唯一高度（含视觉与热区高度，触控热区另加 padding 保证 ≥48dp）。 */
    val Height: Dp = 36.dp

    /** 胶囊圆角 = 高度的一半。 */
    val CornerRadius: Dp = 18.dp

    /** 唯一字号。 */
    val FontSize: TextUnit = 13.sp

    /** 项间距。 */
    val ItemGap: Dp = 8.dp

    /** 单个 Tab 的水平内距。 */
    val HorizontalPadding: Dp = 12.dp

    /** 选中态：实心强调色底，不透明。 */
    const val SELECTED_BG_ALPHA: Float = 1f

    /** 未选中态：透明底 + 次要文字。 */
    const val UNSELECTED_BG_ALPHA: Float = 0f

    /** 触控热区下限（无障碍要求）。 */
    val MinTouchTarget: Dp = 48.dp

    /**
     * 是否为合法选中下标（越界时回落 0，空列表返回 -1）。
     * 纯函数，供 Compose 与 View 两侧共用。
     */
    fun safeSelectedIndex(index: Int, itemCount: Int): Int = when {
        itemCount <= 0 -> -1
        index < 0 -> 0
        index >= itemCount -> itemCount - 1
        else -> index
    }

    /**
     * 视觉高度换算为热区后的外框高度：视觉 36dp + 上下各 6dp = 48dp。
     */
    val TouchPaddingVertical: Dp = (MinTouchTarget - Height) / 2
}

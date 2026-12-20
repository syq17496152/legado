package io.legado.app.ui.widget.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import io.legado.app.help.config.AppConfig

/**
 * M3 · 卡片顶部柔和高光（`ui-standards/material.md` §五）。
 *
 * 为什么用「顶部垂直渐变」而不是描边：描边会把卡片切出硬边（AD-03 已禁），
 * 高光是**独立白色通道**（AD-10：禁止用文字色/主题色充当高光），靠亮度差表达"玻璃边缘"。
 * 渐变高度取卡片高度的 42%（太高会显脏，太低看不出边缘）。
 *
 * 墨水屏：高光整体关闭（material §六「模糊/阴影全关，层级只靠描边与字重」）。
 */
object AppEdgeHighlightSpec {

    /** 日间高光强度（material §五：白 α6%）。 */
    const val DAY_ALPHA = 0.06f

    /** 夜间高光强度（白 α4%）。 */
    const val NIGHT_ALPHA = 0.04f

    /** 渐变高度占比（0 → 42% 高度）。 */
    const val HEIGHT_FRACTION = 0.42f

    /** 当前主题下的高光强度；墨水屏为 0（不画）。 */
    fun alpha(isNight: Boolean, isEInk: Boolean): Float = when {
        isEInk -> 0f
        isNight -> NIGHT_ALPHA
        else -> DAY_ALPHA
    }

    /** 渐变高度（px）；高度非法时返回 0（调用方按"不画"处理）。 */
    fun heightPx(cardHeightPx: Float): Float =
        if (cardHeightPx <= 0f) 0f else cardHeightPx * HEIGHT_FRACTION
}

/**
 * 在元素**顶部**叠加一层柔和高光（画在内容之下、背景之上）。
 *
 * @param isNight 夜色主题（α 4%，日间 6%）
 * @param enabled 是否启用（调用方可传 `!AppConfig.isEInkMode`，也可直接用默认值）
 * @param shape 元素轮廓（如圆角搜索框）；非空时高光按该轮廓裁剪，
 *   避免直角的顶部高光矩形溢出到圆角之外，形成一块可见的直角遮罩层。
 */
fun Modifier.appEdgeHighlight(
    isNight: Boolean = AppConfig.isNightTheme,
    enabled: Boolean = !AppConfig.isEInkMode,
    shape: Shape? = null,
): Modifier {
    if (!enabled) return this
    val alpha = AppEdgeHighlightSpec.alpha(isNight, isEInk = false)
    if (alpha <= 0f) return this
    val color = Color.White.copy(alpha = alpha)
    return drawBehind {
        val h = AppEdgeHighlightSpec.heightPx(size.height)
        if (h <= 0f) return@drawBehind
        val brush = Brush.verticalGradient(
            colors = listOf(color, Color.Transparent),
            startY = 0f,
            endY = h
        )
        if (shape == null) {
            drawRect(brush = brush, size = Size(size.width, h))
        } else {
            val path = Path()
            path.addOutline(shape.createOutline(size, layoutDirection, this))
            clipPath(path) {
                drawRect(brush = brush, size = Size(size.width, h))
            }
        }
    }
}

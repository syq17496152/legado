package io.legado.app.help.eink

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * CT-F-03：墨水屏视觉降级参数（纯逻辑，零 UI 依赖）。
 *
 * 与 CT-12 的 [EinkRefreshController] 职责不同：那边调厂商 EPD 全刷；这里只描述**视觉**降级
 * （关动画/关涟漪/去阴影/加粗分隔线/提高最低对比度）。
 */
data class EinkVisual(
    val animationsEnabled: Boolean,
    val rippleEnabled: Boolean,
    val elevation: Dp,
    val dividerWidth: Dp,
    val minContrastRatio: Float
)

object EinkVisualPolicy {

    /** 常态（与改前一致）：动画/涟漪保留、卡片阴影 2dp、1dp 分隔线、WCAG AA 4.5 */
    private val NORMAL = EinkVisual(
        animationsEnabled = true,
        rippleEnabled = true,
        elevation = 2.dp,
        dividerWidth = 1.dp,
        minContrastRatio = 4.5f
    )

    /** 墨水屏：无动画无涟漪无阴影，分隔线保持 1dp（太细会丢线），对比度按 AAA 7.0 */
    private val EINK = EinkVisual(
        animationsEnabled = false,
        rippleEnabled = false,
        elevation = 0.dp,
        dividerWidth = 1.dp,
        minContrastRatio = 7f
    )

    fun of(isEInk: Boolean): EinkVisual = if (isEInk) EINK else NORMAL
}

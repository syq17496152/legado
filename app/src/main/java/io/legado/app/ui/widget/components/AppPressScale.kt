package io.legado.app.ui.widget.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import io.legado.app.ui.theme.LocalEinkVisual

/**
 * 按压缩放（P2 4.10 · HyperOS T1）。
 *
 * 为什么用缩放而不是水波：卡片/菜单行面积大，水波涟漪在深色主题下几乎不可见；
 * 0.96 缩放提供「按下有回弹」的物理反馈，且对布局零影响（graphicsLayer 只改绘制）。
 *
 * E-Ink 降级：`LocalEinkVisual.current.animationsEnabled=false` 时缩放恒为 1（避免残影）。
 *
 * 使用：`Modifier.appPressScale(pressed = interactionSource.collectIsPressedAsState().value)`
 * —— 需由调用方提供 pressed 状态（不隐式创建 interaction，避免与既有 clickable 双源）。
 */
object AppPressScale {

    /** 按下缩放比例（0.96 与 HyperOS 卡片按压量一致） */
    const val PRESSED = 0.96f

    /**
     * 纯函数：给定按下与动画开关，返回缩放值。
     *
     * 抽成纯函数是为了可 JVM 断言（Compose Modifier 本身无法在纯 JVM 观测）。
     */
    fun scale(pressed: Boolean, animationsEnabled: Boolean): Float =
        if (pressed && animationsEnabled) PRESSED else 1f
}

@Composable
fun Modifier.appPressScale(pressed: Boolean): Modifier {
    val animationsEnabled = LocalEinkVisual.current.animationsEnabled
    val target = AppPressScale.scale(pressed, animationsEnabled)
    val scale by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = AppMotion.ms(AppMotion.PRESS_MS, animationsEnabled)),
        label = "appPressScale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

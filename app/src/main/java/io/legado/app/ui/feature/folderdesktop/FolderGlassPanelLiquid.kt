package io.legado.app.ui.feature.folderdesktop

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.ui.widget.LiquidGlassSampleRegistry
import io.legado.app.ui.widget.StableLiquidGlassView
import io.legado.app.utils.dpToPx

/**
 * 展开面板液态玻璃（Android 13+ 可选）。
 *
 * 采样源 = 主界面壁纸层（[LiquidGlassSampleRegistry]）：
 * Compose 内的玻璃不能采样自身/祖先，而壁纸层与底栏玻璃同级、不含页面内容，跨层采样安全。
 * 低于 13、源不可用或开关关闭时本组件直接不渲染，由调用方的静态磨砂兜底。
 */
@Composable
fun FolderGlassPanelLiquid(
    state: FolderGlassUiState,
    tintColor: Color,
    modifier: Modifier = Modifier,
) {
    val enabled = canUseFolderPanelLiquidGlass(
        enabled = state.spec.enabled,
        panelLiquid = state.spec.panelLiquid,
        sdkInt = Build.VERSION.SDK_INT,
        hasSampleSource = LiquidGlassSampleRegistry.source() != null,
    )
    if (!enabled) return
    val level = state.spec.safeLevel
    AndroidView(
        modifier = modifier,
        factory = { context ->
            StableLiquidGlassView(context).apply {
                isClickable = false
                isFocusable = false
            }
        },
        update = { view ->
            val source = LiquidGlassSampleRegistry.source()
            if (source == null) return@AndroidView
            view.bind(source)
            // 与底栏 glass 档同源参数，仅按面板体量收敛折射高度
            view.setCornerRadius(0f)
            view.setBlurRadius((12f + level / 100f * 18f).dpToPx())
            view.setTintAlpha(0.02f + level / 100f * 0.05f)
            view.setTintColorRed(tintColor.red)
            view.setTintColorGreen(tintColor.green)
            view.setTintColorBlue(tintColor.blue)
            view.setDispersion((0.20f + level / 100f * 0.24f).coerceAtMost(0.48f))
            view.setRefractionHeight((22f + level / 100f * 12f).dpToPx())
            view.setRefractionOffset((42f + level / 100f * 24f).dpToPx())
            view.setPixelSafePillEnabled(false)
            view.setDraggableEnabled(false)
            view.setElasticEnabled(false)
            view.setTouchEffectEnabled(false)
            view.invalidate()
        },
        onRelease = { view -> view.bind(null) },
    )
}

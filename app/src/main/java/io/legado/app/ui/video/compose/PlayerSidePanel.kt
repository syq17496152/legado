package io.legado.app.ui.video.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.compose.AppUiTokens

/**
 * CT-F-06：播放器右侧面板（选集/设置同族容器）。
 *
 * 宽度 = 屏宽 1/3，夹在 [240dp, 420dp]：窄屏不挤占视频主体，宽屏不出现过宽空白。
 * 动画 200ms easeOutCubic（`CubicBezier(0.33,1,0.68,1)` 即 easeOutCubic 标准曲线）。
 */
fun sidePanelWidth(screenWidth: Dp): Dp = (screenWidth / 3).coerceIn(240.dp, 420.dp)

const val PlayerSidePanelTag = "player_side_panel"
const val PlayerSidePanelTitleTag = "player_side_panel_title"

fun playerSidePanelRowTag(label: String): String = "player_side_panel_row_$label"

private val EaseOutCubic = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)
private const val PANEL_ANIM_MS = 200

@Composable
fun PlayerSidePanel(
    visible: Boolean,
    title: String,
    onDismiss: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = AppUiTokens.dialogStyle()
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(PANEL_ANIM_MS, easing = EaseOutCubic)) { it } +
            fadeIn(tween(PANEL_ANIM_MS)),
        exit = slideOutHorizontally(tween(PANEL_ANIM_MS, easing = EaseOutCubic)) { it } +
            fadeOut(tween(PANEL_ANIM_MS))
    ) {
        Box(Modifier.fillMaxSize().testTag(PlayerSidePanelTag)) {
            // 遮罩（主题 scrim，非硬编码黑）
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(onClick = onDismiss)
            )
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(sidePanelWidth(screenWidth))
                    .fillMaxHeight()
                    .background(palette.surface)
                    .statusBarsPadding()
                    .padding(vertical = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f).testTag(PlayerSidePanelTitleTag),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.primaryText
                    )
                    trailing?.invoke()
                }
                content()
            }
        }
    }
}

/**
 * 面板内单行：图标 24dp、行高 ≥48dp、可选值文本与右箭头。
 */
@Composable
fun PlayerSidePanelRow(
    icon: ImageVector,
    label: String,
    value: String? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val palette = AppUiTokens.dialogStyle()
    val baseModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
    val rowModifier = if (onClick != null) baseModifier.clickable(onClick = onClick) else baseModifier
    Row(
        modifier = rowModifier
            .testTag(playerSidePanelRowTag(label))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.secondaryText,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = palette.primaryText
        )
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.secondaryText
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = palette.secondaryText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

package io.legado.app.ui.feature.folderdesktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.lib.theme.UiCorner
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import kotlin.math.roundToInt

/** 长按气泡菜单项：label 为展示文案，[danger] 用告警色，[onClick] 点击后执行（宿主负责弹确认等）。 */
data class FolderBubbleAction(
    val label: String,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 长按操作气泡（对齐 Launcher/MIUI 桌面）：
 *
 * - 在**长按时刻**立即出现，纯 Compose 覆盖层（不是 Dialog/Popup），不抢窗口焦点；
 * - 手指继续移动超过 touchSlop 时由宿主收起，进入拖拽；
 * - 不移动直接松手则气泡保留，用户点击条目执行操作；
 * - 点击气泡外部空白处收起。
 *
 * 取色/形状单源（AD-05）：与 `ModernActionPopup` / `AppDropdownMenu` 同族走
 * `rememberAppDialogStyle()`（ThemeStore 链），换装扮主题或日夜后即时变化；
 * 宽度收窄到 140dp（落在 ModernActionPopup 124~244dp 区间内），行高 40dp。
 */
@Composable
fun FolderActionBubble(
    actions: List<FolderBubbleAction>,
    anchor: IntOffset,
    itemSize: IntSize,
    onDismiss: () -> Unit,
    /** 底部不可用高度（底栏高度 px）：气泡不得进入该区域，否则会被底栏挡住点不到 */
    bottomInsetPx: Int = 0,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    val dialogStyle = rememberAppDialogStyle()
    // 仅当主题确实设置了面板边框色才画描边（与 ModernActionPopup/AppDropdownMenu 判据一致）
    val hasPanelBorder = UiCorner.panelBorderColor(LocalContext.current) != null
    val panelShape = RoundedCornerShape(dialogStyle.panelRadius)
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    var bubbleSize by remember { mutableStateOf(IntSize.Zero) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val bubbleWidth = 140.dp
        val bubbleWidthPx = with(density) { bubbleWidth.toPx() }.roundToInt()
        val edge = with(density) { 8.dp.toPx() }.roundToInt()
        val gap = with(density) { 8.dp.toPx() }.roundToInt()
        val maxWPx = with(density) { maxWidth.toPx() }.roundToInt()
        // 可用高度刨掉底栏：底栏后绘制，落在其下会被挡住
        val maxHPx = (with(density) { maxHeight.toPx() }.roundToInt() - bottomInsetPx)
            .coerceAtLeast(edge)

        // 点击空白关闭：只承接新的一次点击，不干扰长按当次手指（命中路径在按下时已确定）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = interaction, indication = null) { onDismiss() }
        )

        val x = (anchor.x + itemSize.width / 2 - bubbleWidthPx / 2)
            .coerceIn(edge, (maxWPx - bubbleWidthPx - edge).coerceAtLeast(edge))
        val below = anchor.y + itemSize.height + gap
        val above = anchor.y - bubbleSize.height - gap
        val rawY = if (bubbleSize.height > 0 && below + bubbleSize.height > maxHPx) above else below
        val y = rawY.coerceIn(edge, (maxHPx - bubbleSize.height - edge).coerceAtLeast(edge))

        Column(
            modifier = Modifier
                .onSizeChanged { bubbleSize = it }
                .offset { IntOffset(x, y) }
                .width(bubbleWidth)
                .clip(panelShape)
                .background(dialogStyle.surface)
                .then(
                    if (hasPanelBorder) Modifier.border(1.dp, dialogStyle.stroke, panelShape)
                    else Modifier
                )
                .padding(vertical = 4.dp),
        ) {
            actions.forEach { action ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clickable(interactionSource = interaction, indication = null) {
                            onDismiss()
                            action.onClick()
                        }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = action.label,
                        color = if (action.danger) dialogStyle.accent else dialogStyle.primaryText,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

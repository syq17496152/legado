package io.legado.app.ui.widget.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.lib.theme.UiCorner
import io.legado.app.ui.widget.compose.LegadoMiuixChoiceRow
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette

/**
 * 顶栏/条目「更多」下拉菜单（替代页面私有 PopupMenu，§7 第 6 步门禁）。
 *
 * H8（2026-08-27）：复用 [MenuAction] 数据驱动；保留 M3 [DropdownMenu] 定位/滚动/点外关闭能力，
 * 面板与条目渲染层改为 `rememberAppDialogStyle()` 取色——调用点签名零改动（44 文件 59 调用点）。
 *
 * H16（2026-08-28）：六项差异对齐 ModernActionPopup 视觉语言（用户实锤"菜单不符"主因）——
 * ①条目行组件统一 [LegadoMiuixChoiceRow]（选中 accent 14% 底/actionRadius 圆角/可撑高）
 * ②面板+条目字体 bodyFontFamily ③面板海拔 tonal 0dp + 阴影 6dp（P1 2026-12-12 由 0dp 调整，
 * 与 AppElevation.dropdown 同档：弹层必须浮起，否则与页面同平面）
 * ④主题设置面板描边时补条件 1dp 边框（对齐 UiCorner.panelBorderColor 口径）
 * ⑤面板宽度 124~244dp 策略（同 ModernActionPopup MIN/MAX）
 * ⑥行高 48dp minHeight + 内边距 8/2dp（P1 2026-12-12 由 42dp + 5/1dp 调整，对齐 48dp 行高基线）。
 */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    actions: List<MenuAction>,
    modifier: Modifier = Modifier
) {
    val style = rememberAppDialogStyle()
    val palette = style.toMiuixPalette()
    // 仅当主题确实设置了面板边框色才画边框；无边框主题不显描边线（同 ModernActionPopup）
    val hasPanelBorder = UiCorner.panelBorderColor(LocalContext.current) != null
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.widthIn(min = 124.dp, max = 244.dp),
        shape = RoundedCornerShape(style.panelRadius),
        containerColor = style.surface,
        tonalElevation = 0.dp,
        // P1 弹层层级（2026-12-12）：0 → 6dp，与 AppElevation.dropdown 同档（描边仍按需）
        shadowElevation = 6.dp,
        border = if (hasPanelBorder) BorderStroke(1.dp, style.stroke) else null
    ) {
        actions.forEach { action ->
            if (action.header) {
                Text(
                    text = action.title,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = style.bodyFontFamily),
                    color = action.tint ?: style.secondaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            } else {
                LegadoMiuixChoiceRow(
                    text = action.title,
                    selected = action.checked == true,
                    palette = palette,
                    // 2026-09-22：补齐 MenuAction.enabled 透传（原实现忽略该字段）。顶栏动作分级后，
                    // 「大字段绑定期禁用」类动作会落到溢出菜单里，若不透传则禁用态失效、可误触。
                    enabled = action.enabled,
                    onClick = {
                        onDismiss()
                        action.onClick()
                    },
                    // P1 节奏统一（2026-12-12）：横向 5→8dp、纵向 1→2dp、行高 42→48dp
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    minHeight = 48.dp,
                    compact = true,
                    showSelectedMark = action.checked != null,
                    leadingIcon = action.icon,
                    // 顶栏包 §1.2（2026-09-25）：补 iconRes 透传。MenuAction 是双源模型
                    // （icon 与 iconRes 二选一），原实现只传 icon ⇒ **iconRes-only 动作在溢出菜单里静默无图标**
                    // （顶栏一级路径 AppManagementScaffold 已正确，缺口只在溢出路径）。
                    leadingIconRes = action.iconRes,
                    tint = action.tint,
                    textAlign = TextAlign.Start
                )
            }
        }
    }
}

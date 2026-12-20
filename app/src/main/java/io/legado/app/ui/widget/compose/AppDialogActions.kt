package io.legado.app.ui.widget.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 弹框动作区（P1 3.10 · 依据 `ui-standards/component-pixel-spec.md` D1）。
 *
 * 改前：各弹框自己在 `actions` 里塞右对齐文字按钮（`TextButton`），宽度随文案长短变化，
 * 同一 App 的两按钮弹框「确定/取消」宽度不齐，且小文案按钮热区偏小（不到 44dp 高）。
 *
 * 现口径：动作区为**底部按钮组** —— 横向等宽（各 `weight(1f)`）、统一 44dp 高、
 * 主按钮强调色填充 + onAccent 文字，次按钮次级面底 + 主文字色；上方由 `AppDialogFrame` 画内缩分隔线。
 *
 * 迁移方式：调用点把 `TextButton { … }` 换成 `AppDialogActionButton(text, primary) { … }`，
 * 外层用 [AppDialogActions] 包住（自动等宽 + 间距 10dp）。
 */
@Composable
fun AppDialogActions(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * 动作区按钮（等宽成员，必须在 [AppDialogActions] 的 RowScope 内使用）。
 *
 * @param text 按钮文案
 * @param primary 主操作（强调色填充）；false 为次操作（次级面底）
 * @param style 弹框风格（提供 accent/onAccent/fieldSurface/primaryText/actionRadius）
 * @param enabled 禁用态（主按钮降透明度，仍不可点）
 */
@Composable
fun RowScope.AppDialogActionButton(
    text: String,
    primary: Boolean,
    style: AppDialogStyle,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(style.actionRadius)
    val background = if (primary) {
        style.accent.copy(alpha = if (enabled) 1f else 0.38f)
    } else {
        style.fieldSurface
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .height(44.dp)
            .clip(shape)
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (primary) style.onAccent else style.primaryText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

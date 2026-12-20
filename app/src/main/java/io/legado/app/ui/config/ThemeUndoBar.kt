package io.legado.app.ui.config

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.rememberAppManagementPalette

/**
 * R27.6 应用后 5 分钟撤销条（顶部 Snackbar 样式）：消息 + 「撤销」动作。
 * 倒计时由宿主控制（到 5 分钟自动隐藏）。
 */
@Composable
internal fun ThemeUndoBar(
    visible: Boolean,
    message: String,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val palette = rememberAppManagementPalette()
    LegadoMiuixCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        color = palette.miuix.surface,
        contentColor = palette.miuix.primaryText,
        cornerRadius = palette.miuix.panelRadius ?: 16.dp,
        insidePadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                color = palette.miuix.primaryText,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            LegadoMiuixActionButton(
                text = actionText,
                palette = palette.miuix,
                onClick = onAction,
                primary = true,
                minHeight = 36.dp
            )
        }
    }
}

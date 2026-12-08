package io.legado.app.ui.video.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.AppUiTokens

/**
 * CT-F-06：播放器选项弹层（倍速/清晰度等单选）。
 *
 * 不用 `ModalBottomSheet` 的原因：它自带 Dialog 窗口，单测（Robolectric）取节点困难，
 * 且宿主是沉浸式播放页、需要与视频层同窗口叠放。这里用同窗口遮罩 + 底部面板实现，
 * 主题面/圆角/遮罩分别走 `AppUiTokens.dialogStyle()` / `AppShapes.SheetTop` / `colorScheme.scrim`。
 */
data class OptionItem(val id: String, val label: String)

const val OptionSheetTitleTag = "option_sheet_title"

fun optionSheetRowTag(id: String): String = "option_sheet_row_$id"

fun optionSheetCheckTag(id: String): String = "option_sheet_check_$id"

@Composable
fun OptionSheet(
    title: String,
    items: List<OptionItem>,
    selectedId: String?,
    onSelect: (OptionItem) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = AppUiTokens.dialogStyle()
    Box(Modifier.fillMaxSize()) {
        // 遮罩（主题 scrim，非硬编码黑）
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                .clickable(onClick = onDismiss)
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(palette.surface, AppShapes.SheetTop)
                .navigationBarsPadding()
        ) {
            // 拖拽柄 36×4
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .background(palette.secondaryText.copy(alpha = 0.4f), AppShapes.Capsule)
            )
            Text(
                text = title,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(OptionSheetTitleTag),
                style = MaterialTheme.typography.titleMedium,
                color = palette.primaryText
            )
            items.forEach { item ->
                val selected = item.id == selectedId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onSelect(item) }
                        .testTag(optionSheetRowTag(item.id))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.label,
                        modifier = Modifier.weight(1f),
                        color = if (selected) palette.accent else palette.primaryText,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag(optionSheetCheckTag(item.id))
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

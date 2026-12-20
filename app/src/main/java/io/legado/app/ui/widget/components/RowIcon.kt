package io.legado.app.ui.widget.components

import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 统一**40dp** 图标块（P2 4.7 · HyperOS G3：图标块 40dp、内部图标 22dp）。
 *
 * 改前为 24dp 容器 + 16dp 图标：图标在设置行里显得碎、且与 40dp 卡片内边距不成比例；
 * 40dp 容器 + 22dp 图标与 `iconography.md` 的 22dp 图标档一致（底栏同为 22dp）。
 * 圆角沿用 `AppShapes.IconContainer`（12dp = 面板 20 - 内边距 8，同心口径）。
 */
@Composable
fun RowIcon(
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .background(containerColor, AppShapes.IconContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
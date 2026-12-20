package io.legado.app.ui.widget.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.compose.AppPageSpacing
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * 卡片容器（含 extra 插槽，MoRealm SettingsCard 思路）：标题行（可带 extra 动作）+ 内容。
 *
 * 容器绘制与「我的」页 `SettingsSectionCard` 完全同源：统一走 `appSettingPanelBackground`
 * （纯色填充 + 卡片壁纸 + 描边 + 面板圆角），确保主题配置了界面卡片壁纸后本组件同样生效。
 */
@Composable
fun SettingsCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    extraSlot: @Composable (RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = rememberAppSettingPalette()
    val cornerRadius = with(LocalDensity.current) { palette.panelRadiusPx.toDp() }
    // P0 2.6：绘制统一委托 LegadoMiuixCard（壁纸/描边/圆角单源），本组件只保留标题行排版
    LegadoMiuixCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AppPageSpacing.Page, vertical = 4.dp),
        color = Color(palette.row),
        contentColor = palette.primaryText,
        cornerRadius = cornerRadius,
        elevationDp = 0.dp,
        drawPanelImage = true,
        borderColor = palette.border?.let { Color(it) }
    ) {
        if (title != null || extraSlot != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (title != null) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.accent,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (extraSlot != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    extraSlot()
                }
            }
        }
        content()
    }
}

package io.legado.app.ui.widget.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.widget.AppTagNavSpec
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * R16 / tasks 16.6：**小药丸轨**（分类导航 / 筛选）的 Compose 侧唯一实现。
 *
 * 与 View 侧 [io.legado.app.ui.widget.RoundedTagBarView] 共用同一套几何单源 [AppTagNavSpec]
 * （30dp 项 / 12dp 圆角 × 全局圆角缩放 / 14sp / 12dp 内距），区别只在容器能力：
 * View 侧还负责顶栏「栏底 + 溢出渐隐 + 长按 + 徽标」，Compose 侧只画行内筛选/分类 chip。
 *
 * 与**大药丸轨** [AppTabRow] / `AppFilterChip`（36dp/18dp/13sp，管理页子页 Tab 与「选择」语义）严格分轨：
 * 筛选一律走这里，选择一律走 `AppFilterChip`，跨轨即违反 G-87。
 *
 * 触控：视觉高度 30dp，但用 [minimumInteractiveComponentSize] 把热区扩到 48dp（不改变视觉与布局）。
 */
@Composable
fun AppTagNavRow(
    items: List<String>,
    selectedIndices: Set<Int>,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    enabled: Boolean = true,
) {
    val gap = AppTagNavSpec.ITEM_GAP_DP.dp
    Row(
        modifier = modifier
            .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, label ->
            AppTagNavChip(
                text = label,
                selected = index in selectedIndices,
                onClick = { onSelected(index) },
                enabled = enabled,
            )
        }
    }
}

/**
 * 小药丸 chip 的唯一绘制实现（**仅限筛选 / 分类语义**）。
 *
 * 选中态 = 强调色实心 + 反色文字；未选中态 = 透明底 + 主文字色。与 `RoundedTagBarView` 同口径
 * （选中底走 accent，未选中字走 primaryText），保证 View / Compose 两侧观感不分叉。
 */
@Composable
fun AppTagNavChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = rememberAppSettingPalette()
    val context = LocalContext.current
    val density = LocalDensity.current
    val itemHeight = with(density) { AppTagNavSpec.itemMinHeightPx(context).toDp() }
    val itemRadius = with(density) { AppTagNavSpec.itemRadiusPx(context).toDp() }
    val horizontalPadding = with(density) { AppTagNavSpec.itemPaddingHorizontalPx(context).toDp() }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(itemHeight)
            // 圆角取自 AppTagNavSpec.itemRadiusPx（已含全局圆角缩放）⇒ 直接构造，避免经 AppShapes 二次缩放
            .clip(RoundedCornerShape(itemRadius))
            .background(if (selected) palette.accent else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> palette.secondaryText.copy(alpha = 0.5f)
                selected -> contrastOn(palette.accent)
                else -> palette.primaryText
            },
            fontSize = AppTagNavSpec.ITEM_TEXT_SIZE_SP.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

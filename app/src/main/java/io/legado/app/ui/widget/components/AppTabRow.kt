package io.legado.app.ui.widget.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.ui.widget.compose.appEdgeHighlight
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * R14：全站 **唯一一套** Tab — 胶囊单选行（Compose 侧）。
 *
 * 背景：此前 Tab 有 4 类实现、指示器 4 种、高度 5 档。用户 2026-12-14 裁定归一成一套，
 * 故本组件是唯一入口；尺寸/圆角/字号/间距全部来自 [AppTabSpec]，**不接受任何外观参数**。
 *
 * 交互契约：只依赖「标签列表 + 选中下标 + 回调」三件套，与业务解耦
 * （View 侧 `AppTabStrip` 提供同构契约，便于平替 `TabLayout`）。
 *
 * @param items 标签文本
 * @param selectedIndex 选中下标（越界由 [AppTabSpec.safeSelectedIndex] 兜底）
 * @param onSelected 点击回调（多选/单选语义由调用方决定，组件不区分外观）
 * @param scrollable 是否横向滚动（行为参数，不改变外观）
 */
@Composable
fun AppTabRow(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    val safeIndex = AppTabSpec.safeSelectedIndex(selectedIndex, items.size)
    Row(
        modifier = modifier
            .heightIn(min = AppTabSpec.MinTouchTarget)
            .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
            .padding(vertical = AppTabSpec.TouchPaddingVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTabSpec.ItemGap),
    ) {
        items.forEachIndexed { index, label ->
            AppTabPill(
                text = label,
                selected = index == safeIndex,
                onClick = { onSelected(index) },
            )
        }
    }
}

/**
 * 胶囊 Tab 的**唯一绘制实现**。
 *
 * `AppTabRow`（多标签行）与 `AppFilterChip`（单枚可切换 chip）都调用它 ——
 * 这样「Tab」与「筛选 chip」在视觉上不可能再分叉（R14 归一的核心诉求）。
 */
@Composable
internal fun AppTabPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    // R25.7：可选中语义（Tab / 筛选 chip 各自角色），TalkBack 可读出「已选中」
    role: Role = Role.Tab,
) {
    val palette = rememberAppSettingPalette()
    val selectedBg = palette.accent.copy(alpha = AppTabSpec.SELECTED_BG_ALPHA)
    Box(
        modifier = modifier
            .height(AppTabSpec.Height)
            .clip(AppShapes.Capsule)
            .background(if (selected) selectedBg else Color.Transparent.copy(alpha = AppTabSpec.UNSELECTED_BG_ALPHA))
            // R6.2（M3 高光扩展）：胶囊选中态叠加顶部柔和高光，与卡片/输入框同配方
            .appEdgeHighlight()
            // R25.7：可选中语义（selected + role），TalkBack 可读出「已选中 Tab / 已勾选」与状态
            .selectable(selected = selected, role = role, onClick = onClick)
            .padding(horizontal = AppTabSpec.HorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) {
                contrastOn(palette.accent)
            } else {
                palette.primaryText.copy(alpha = 0.66f)
            },
            fontSize = AppTabSpec.FontSize,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

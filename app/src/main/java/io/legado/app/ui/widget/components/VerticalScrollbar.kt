package io.legado.app.ui.widget.components

import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** 轨道节点测试锚点（JVM 侧断言「轨道宽度恒为 4dp」的结构契约） */
const val VerticalScrollbarTrackTag = "vertical_scrollbar_track"

/**
 * 垂直滚动条指示（追随内容手势/位置，适配 LazyListState / LazyGridState）
 */
@Composable
fun VerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier
) {
    val firstVisible = listState.firstVisibleItemIndex
    val totalItems = listState.layoutInfo.totalItemsCount
    val offsetFraction = if (totalItems > 0)
        firstVisible.toFloat() / totalItems.coerceAtLeast(1)
    else 0f

    InternalScrollbar(
        offsetFraction = offsetFraction,
        modifier = modifier
    )
}

/**
 * LazyGrid 版本（firstVisibleRow 等同列表索引语义）。
 */
@Composable
fun VerticalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    val firstVisibleRow = gridState.firstVisibleItemIndex
    val totalItems = gridState.layoutInfo.totalItemsCount
    val offsetFraction = if (totalItems > 0)
        firstVisibleRow.toFloat() / totalItems.coerceAtLeast(1)
    else 0f

    InternalScrollbar(
        offsetFraction = offsetFraction,
        modifier = modifier
    )
}

@Composable
private fun InternalScrollbar(
    offsetFraction: Float,
    modifier: Modifier = Modifier
) {
    val shouldShow by remember(offsetFraction) {
        derivedStateOf { offsetFraction > 0f }
    }
    if (!shouldShow) return

    // R28（2026-09-23）：滚动条轨道/滑块改走面 token（原取 M3 派生键 surface / outline）
    // 轨道 = 次级表面（tabBackgroundColor）；滑块 = 分隔线色（dividerColor，可见且不抢视觉）
    val themeUi = io.legado.app.lib.theme.rememberThemeUiPalette()
    val trackColor = androidx.compose.ui.graphics.Color(themeUi.tabBackgroundColor)
    val thumbColor = androidx.compose.ui.graphics.Color(themeUi.dividerColor)
    // thumb 高度比例：offsetFraction 越大（滚动越靠后），指示块越高，近似表达位置
    val thumbFraction = (0.2f + offsetFraction.coerceIn(0f, 1f) * 0.3f).coerceIn(0.15f, 0.5f)

    // 外层只承接调用方的定位修饰符，轨道放在独立的内层节点上并恒定 4dp。
    // 真机铁证（2026-11-18 下载管理页）：调用方曾传 Modifier.fillMaxSize()，外层 fill 会把轨道
    // 节点撑满整个列表区域，track 背景随之铺满 ⇒ 上滑（firstVisibleItemIndex>0）后列表内容被整片遮住。
    // 分层后即使调用方再误传尺寸修饰符，也只会撑大透明外层，不会遮住内容。
    Box(modifier = modifier, contentAlignment = Alignment.CenterEnd) {
        Box(
            modifier = Modifier
                .testTag(VerticalScrollbarTrackTag)
                .width(4.dp)
                .fillMaxHeight()
                .padding(vertical = 4.dp)
                .background(trackColor, AppShapes.Tiny),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight(thumbFraction)
                    .background(thumbColor, AppShapes.Tiny)
            )
        }
    }
}

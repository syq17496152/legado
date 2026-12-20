package io.legado.app.ui.main.readrecord

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.legado.app.lib.theme.UiCorner
import io.legado.app.service.kernel.ReadHeatmapCell
import kotlin.math.ceil
import kotlin.math.min

/** 热力图 cells 颜色强度档位（>0 时；0 返回 null 由调用方取空 cell 色）。 */
internal fun heatmapCellFraction(readTime: Long, maxReadTime: Long): Float? {
    if (readTime <= 0L) return null
    val ratio = (readTime.toFloat() / maxReadTime.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    return when {
        ratio >= 0.85f -> 0.92f
        ratio >= 0.65f -> 0.78f
        ratio >= 0.4f -> 0.6f
        else -> 0.36f
    }
}

/** 单个热力图 cell 颜色（纯函数，空数据/无记录走低对比 accent tint）。 */
internal fun heatmapCellColor(
    cardColor: Color,
    accentColor: Color,
    readTime: Long,
    maxReadTime: Long
): Color {
    val fraction = heatmapCellFraction(readTime, maxReadTime) ?: 0.08f
    return lerp(cardColor, accentColor, fraction)
}

/**
 * 阅读热力图（纯 Compose Canvas）：7 行 × 最近 16 周（112 天）。
 * 取色全部由调用方传入 palette 的卡片面与 accent 派生，不硬编码颜色。
 */
@Composable
fun ReadRecordHeatmap(
    cells: List<ReadHeatmapCell>,
    cardColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val cellGap = with(LocalDensity.current) { 4.dp.toPx() }
    val minCellSize = with(LocalDensity.current) { 8.dp.toPx() }
    val cornerRadius = with(LocalDensity.current) { 4.dp.toPx() * UiCorner.scale() }
    val colors = remember(cells, cardColor, accentColor) {
        val maxReadTime = cells.maxOfOrNull { it.readTime }?.coerceAtLeast(1L) ?: 1L
        cells.map { heatmapCellColor(cardColor, accentColor, it.readTime, maxReadTime) }
    }
    Canvas(modifier = modifier.fillMaxWidth().height(120.dp)) {
        if (cells.isEmpty()) return@Canvas
        val columns = ceil(cells.size / 7f).toInt().coerceAtLeast(1)
        val availableWidth = size.width
        val availableHeight = size.height
        if (availableWidth <= 0f || availableHeight <= 0f) return@Canvas
        val cellSizeByWidth = (availableWidth - cellGap * (columns - 1)) / columns
        val cellSizeByHeight = (availableHeight - cellGap * 6) / 7f
        val cellSize = min(cellSizeByWidth, cellSizeByHeight).coerceAtLeast(minCellSize)
        val contentWidth = cellSize * columns + cellGap * (columns - 1)
        val contentHeight = cellSize * 7 + cellGap * 6
        val startX = (availableWidth - contentWidth) / 2f
        val startY = (availableHeight - contentHeight) / 2f
        cells.forEachIndexed { index, _ ->
            val column = index / 7
            val row = index % 7
            val left = startX + column * (cellSize + cellGap)
            val top = startY + row * (cellSize + cellGap)
            drawRoundRect(
                color = colors.getOrElse(index) { cardColor },
                topLeft = Offset(left, top),
                size = Size(cellSize, cellSize),
                cornerRadius = CornerRadius(cornerRadius, cornerRadius)
            )
        }
    }
}

package io.legado.app.ui.log

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 日志管理纯展示逻辑（从 LogManageScreen 拆出，避免单文件超行数上限 G-38）：
 * 行背景决策、关键词高亮、时间与体积格式化。
 */

/** 高亮匹配上限：超长日志 + 高频关键词时避免逐字符扫全篇（单行展示下超出部分本就不可见） */
private const val MAX_HIGHLIGHT_HITS = 20

/**
 * 日志/文件卡片选中叠加背景单一口径（Screen 与单测共用）：
 * 选中态统一 accent 12% 叠加在卡片壁纸之上；有壁纸且未选中时透明（不遮挡壁纸）；
 * 无壁纸时回退 rowColor，保持既有行条观感。
 */
internal fun logRowBackground(
    selected: Boolean,
    accent: Color,
    rowColor: Color,
    panelHasWallpaper: Boolean
): Color = when {
    selected -> accent.copy(alpha = 0.12f)
    panelHasWallpaper -> Color.Transparent
    else -> rowColor
}

private val logTimeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
private val logTimeFormatWithYear = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

/**
 * F190：把命中关键词包进 accent 高亮段（与计数器同一口径：不区分大小写的子串匹配）。
 * 未开启搜索（keyword 为空）时直接返回原文，零开销。
 */
internal fun buildHighlightedMessage(
    message: String,
    keyword: String,
    highlightColor: Color
): AnnotatedString {
    if (keyword.isBlank()) return AnnotatedString(message)
    return buildAnnotatedString {
        var start = 0
        var hits = 0
        while (hits < MAX_HIGHLIGHT_HITS) {
            val index = message.indexOf(keyword, start, ignoreCase = true)
            if (index < 0) break
            append(message.substring(start, index))
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold)) {
                append(message.substring(index, index + keyword.length))
            }
            start = index + keyword.length
            hits++
        }
        append(message.substring(start))
    }
}

/**
 * F192：日志时间补年份 —— 同年日志保持 `MM-dd HH:mm:ss` 紧凑写法，**跨年**才升位为 `yyyy-MM-dd HH:mm:ss`，
 * 避免「去年 12-31 与今年 01-01」在列表里无法区分。
 */
internal fun formatLogTime(time: Long): String {
    val date = Date(time)
    val entryYear = Calendar.getInstance().apply { this.time = date }.get(Calendar.YEAR)
    val currentYear = Calendar.getInstance().get(Calendar.YEAR)
    return if (entryYear == currentYear) {
        logTimeFormat.format(date)
    } else {
        logTimeFormatWithYear.format(date)
    }
}

internal fun formatSize(bytes: Long): String = when {
    bytes >= 1 shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576f)
    bytes >= 1 shl 10 -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}

/**
 * 多选底栏「全选/清空」语义（当前可见范围内）：
 * 可见项已全部选中 → 返回空（清空）；否则全选当前可见项。
 * `same` 供应用日志按对象引用（`===`）判定，避免 data class equals 误判重复内容日志。
 */
internal fun <T> toggleSelectAll(
    visible: List<T>,
    selected: List<T>,
    same: (T, T) -> Boolean = { a, b -> a == b }
): List<T> = if (visible.isNotEmpty() && visible.all { v -> selected.any { same(v, it) } }) {
    emptyList()
} else {
    visible
}

/**
 * 多选底栏「反选」语义（当前可见范围内）：
 * 返回可见项中未被选中的集合（已选但被筛选隐藏的条目不在可见范围内，不参与反选）。
 */
internal fun <T> invertVisibleSelection(
    visible: List<T>,
    selected: List<T>,
    same: (T, T) -> Boolean = { a, b -> a == b }
): List<T> = visible.filter { v -> selected.none { same(v, it) } }

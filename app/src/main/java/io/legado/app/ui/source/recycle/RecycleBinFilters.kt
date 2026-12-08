package io.legado.app.ui.source.recycle

import io.legado.app.help.source.SourceRecycleBinHelp

/**
 * 回收站过滤/排序/计数纯函数（无 Android 依赖，便于行为单测）。
 */
object RecycleBinFilters {

    /** UI 展示使用的类型顺序：全部(null) + 7 类。 */
    val typeOrder: List<String?> = listOf(
        null,
        SourceRecycleBinHelp.TYPE_BOOK_SOURCE,
        SourceRecycleBinHelp.TYPE_RSS_SOURCE,
        SourceRecycleBinHelp.TYPE_REPLACE_RULE,
        SourceRecycleBinHelp.TYPE_TXT_TOC_RULE,
        SourceRecycleBinHelp.TYPE_DICT_RULE,
        SourceRecycleBinHelp.TYPE_HIGHLIGHT_RULE,
        SourceRecycleBinHelp.TYPE_HTTP_TTS
    )

    /** 按类型 + 关键字（名称/键/类型，忽略大小写）过滤。query 空白视为不过滤。 */
    fun filter(
        items: List<RecycleBinDisplayItem>,
        type: String?,
        query: String
    ): List<RecycleBinDisplayItem> {
        val q = query.trim()
        return items.filter { item ->
            val typeOk = type == null || item.type == type
            val queryOk = q.isEmpty() ||
                item.name.contains(q, ignoreCase = true) ||
                item.key.contains(q, ignoreCase = true) ||
                item.type.contains(q, ignoreCase = true)
            typeOk && queryOk
        }
    }

    /** 按删除时间排序；asc=true 为「旧→新」，false 为「新→旧」。 */
    fun sort(items: List<RecycleBinDisplayItem>, asc: Boolean): List<RecycleBinDisplayItem> {
        return if (asc) items.sortedBy { it.deletedAt } else items.sortedByDescending { it.deletedAt }
    }

    /** 各类型条目数。 */
    fun countByType(items: List<RecycleBinDisplayItem>): Map<String, Int> {
        return items.groupingBy { it.type }.eachCount()
    }
}

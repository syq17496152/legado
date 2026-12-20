package io.legado.app.ui.main.rss

import io.legado.app.data.entities.RssSource

/**
 * R18.4 订阅源本地过滤（纯函数，无 Android 依赖）：源名 / 分组，大小写不敏感包含。
 *
 * 只看内存 List，不查库；150ms 防抖由 RssFragment 负责。
 */
object RssSourceLocalFilter {

    fun matches(source: RssSource, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return source.sourceName.contains(q, ignoreCase = true) ||
            (source.sourceGroup?.contains(q, ignoreCase = true) == true)
    }

    /** 空查询原样返回（不复制 List） */
    fun filter(sources: List<RssSource>, query: String): List<RssSource> {
        if (query.isBlank()) return sources
        return sources.filter { matches(it, query) }
    }
}

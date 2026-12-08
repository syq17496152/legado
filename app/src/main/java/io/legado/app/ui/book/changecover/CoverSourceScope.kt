package io.legado.app.ui.book.changecover

import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.utils.splitNotBlank

/**
 * NF-03 纯函数内核：换封面的**源范围筛选**。
 *
 * 为什么需要：换封面会把全部启用源都搜一遍，源多时结果里混着大量无关站点；
 * 用户往往只想在"自己那几个分组"里找图。本内核只做两件事：
 * ①从源列表派生可选分组；②按分组过滤待搜源与已缓存结果。
 *
 * 注意：筛选只影响**候选集**，不改动任何已落库的封面记录。
 */
object CoverSourceScope {

    /** 空串 = 全部（不筛选；UI 上表现为"全部" chip） */
    const val ALL = ""

    fun groups(parts: List<BookSourcePart>): List<String> =
        parts.asSequence()
            .flatMap { part ->
                part.bookSourceGroup
                    ?.splitNotBlank(AppPattern.splitGroupRegex)
                    ?.asSequence()
                    ?: emptySequence()
            }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .toList()

    fun filterByGroup(parts: List<BookSourcePart>, group: String): List<BookSourcePart> {
        if (group == ALL) return parts
        return parts.filter { part ->
            part.bookSourceGroup
                ?.splitNotBlank(AppPattern.splitGroupRegex)
                ?.any { it.trim() == group } == true
        }
    }

    /**
     * 已缓存的历史结果按同一范围过滤（[SearchBook.origin] 即源 URL）。
     * 源已被删除时其历史结果也会被排除 —— 与"只在当前启用源范围内挑图"语义一致。
     */
    fun filterResults(
        results: List<SearchBook>,
        parts: List<BookSourcePart>,
        group: String
    ): List<SearchBook> {
        if (group == ALL) return results
        val allowedOrigins = filterByGroup(parts, group).map { it.bookSourceUrl }.toSet()
        return results.filter { it.origin in allowedOrigins }
    }
}

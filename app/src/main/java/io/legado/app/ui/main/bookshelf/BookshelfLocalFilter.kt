package io.legado.app.ui.main.bookshelf

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup

/**
 * R18.3 书架本地过滤（纯函数，无 Android 依赖）：书名 / 作者 / 分组名，大小写不敏感包含。
 *
 * 分组匹配按 `Book.group` 位掩码与 `BookGroup.groupId` 求交（同一本书可属多个分组）；
 * 只看内存 List，不查库，满足「≥2000 本不卡顿 + 150ms 防抖」约束。
 */
object BookshelfLocalFilter {

    fun matches(book: Book, query: String, groups: List<BookGroup>): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (book.name.contains(q, ignoreCase = true)) return true
        if (book.author.contains(q, ignoreCase = true)) return true
        return groups.any { group ->
            group.groupId > 0L &&
                (book.group and group.groupId) != 0L &&
                group.groupName.contains(q, ignoreCase = true)
        }
    }

    /** 空查询原样返回（不复制 List） */
    fun filter(books: List<Book>, query: String, groups: List<BookGroup>): List<Book> {
        if (query.isBlank()) return books
        return books.filter { matches(it, query, groups) }
    }
}

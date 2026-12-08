package io.legado.app.ui.main.bookshelf

import io.legado.app.data.entities.Book

/**
 * CT-19：书架切换布局（列表/网格/紧凑网格…）时**保持既有顺序**。
 *
 * 为什么单独立一条策略：书架顺序由用户的 `customOrder`/`latestChapterTime` 等排序规则决定，
 * 布局切换只是视图形态变化，**不得**因布局不同重排（历史上出现过切网格后顺序错乱）。
 * 本函数刻意「原样返回」，作为契约单源——将来若要按布局做特殊处理，必须改这里并可被单测拦住。
 */
object BookshelfOrderPolicy {

    /**
     * @param layout 书架布局枚举值（0..6），当前仅作留痕，不影响顺序
     * @return 与入参**逐项同序**的新列表（入参为空返回空列表，不抛）
     */
    fun keepOrderOnLayoutChange(books: List<Book>, layout: Int): List<Book> {
        if (books.isEmpty()) return emptyList()
        return books.toList()
    }
}

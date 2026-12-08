package io.legado.app.help.book

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSearchFts

/**
 * N-09：书架搜索索引维护。
 *
 * - 增量：`BookDao.insert/update/delete` 在**同一 Room 事务**内调用 [index]/[remove]；
 * - 全量：升级/首次时索引为空而书库非空则 [rebuildFromBooks]；[ensureIndexed] 在应用启动 IO 线程调用。
 */
object BookSearchIndexer {

    /** 查询表达式（供搜索入口把原始关键词转成 MATCH）。 */
    fun tokenizeQuery(key: String?): String = BookSearchTokenizer.toMatchQuery(key)

    /** 在当前线程同步维护单本索引（须在 Room 事务内调用以与 Book 写入保持一致）。 */
    fun index(book: Book) {
        appDb.bookSearchFtsDao.deleteByBookUrl(book.bookUrl)
        appDb.bookSearchFtsDao.insert(toRow(book))
    }

    /** 笔记（书签）按「书名+作者」归属到书，纳入全文索引。 */
    private fun noteTextOf(book: Book): String = runCatching {
        appDb.bookmarkDao.getByBook(book.name, book.author)
    }.getOrNull().orEmpty().joinToString(" ") { it.content }

    private fun toRow(book: Book): BookSearchFts = BookSearchFts(
        bookUrl = book.bookUrl,
        bookName = BookSearchTokenizer.tokenize(book.name),
        author = BookSearchTokenizer.tokenize(book.author),
        noteText = BookSearchTokenizer.tokenize(noteTextOf(book)),
        pinyin = "",
    )

    /** 书签变更后按「书名+作者」重新索引对应书籍（书签本身无 bookUrl）。 */
    fun reindexByBookIdentity(bookName: String, bookAuthor: String) {
        appDb.bookDao.getBook(bookName, bookAuthor)?.let { index(it) }
    }

    fun remove(bookUrl: String) {
        appDb.bookSearchFtsDao.deleteByBookUrl(bookUrl)
    }

    /**
     * 全量重建：分批批量写入。
     *
     * 缺陷背景：原实现逐本 `index()`（每本一次 delete + 一次 insert 事务），升级首启数千本 =
     * 数千次写事务占住 Room 单写连接，首屏交互发涩。改为每批 [REBUILD_BATCH] 本一次批量插入。
     */
    fun rebuildFromBooks() {
        appDb.bookSearchFtsDao.clear()
        appDb.bookDao.all.chunked(REBUILD_BATCH).forEach { chunk ->
            appDb.bookSearchFtsDao.insertAll(chunk.map { toRow(it) })
        }
    }

    private const val REBUILD_BATCH = 200

    /** 应用启动（IO 线程）调用：索引与书库数量不一致时全量重建（覆盖升级场景）。 */
    fun ensureIndexed() {
        if (appDb.bookSearchFtsDao.count != appDb.bookDao.allBookCount) {
            rebuildFromBooks()
        }
    }
}

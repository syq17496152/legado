package io.legado.app.service.kernel

import io.legado.app.data.appDb
import io.legado.app.help.book.BookHelp
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** 跨书搜索的三个域（R-SRV-01）。 */
enum class SearchDomain { BOOKSHELF, TOC, CONTENT }

/**
 * 跨书全局搜索（R-SRV-01 · 6.4b）。
 *
 * 三分域刻意**分开返回、不合并排序**：书 / 章 / 正文片段语义不同，强行统一排序只会让用户困惑。
 *
 * 正文域**默认零联网**：只扫 `BookHelp.getChapterCacheFile(...)` 已存在的缓存文件，未缓存的章节
 * 计入 `uncachedSkipped` 而不触发网络 —— 1000 本书 × 数千章全量联网等于对书源站发起海量请求。
 *
 * 不引入 FTS：正文不落 DB（在缓存文件里），建索引需要双写且随换源/净化失效，维护成本高于收益。
 */
object SearchKernel {

    /**
     * 书架命中预览流（供 UI 经 Kernel 取数据，G-77 禁 UI 直连 DAO）。
     * 入参为已切分并加前缀星号的 FTS MATCH 表达式（见 BookSearchIndexer.tokenizeQuery）。
     */
    fun flowBookshelfDisplayInfos(
        match: String
    ): kotlinx.coroutines.flow.Flow<List<io.legado.app.data.dao.BookDisplayInfo>> =
        appDb.bookDao.flowSearchDisplayInfos(match)

    /** 全局结果上限（三域各自不超过）。 */
    const val MAX_RESULTS = 200

    const val DEFAULT_MAX_BOOKS = 50
    const val DEFAULT_MAX_CHAPTERS_PER_BOOK = 50
    const val MAX_CONTENT_HITS_PER_BOOK = 20

    private const val SNIPPET_LENGTH = 120

    /**
     * 解析 scope：逗号/竖线/空格分隔，缺省 = 全部三域；未知域名忽略，全未知则回落全部。
     */
    fun parseDomains(scope: String?): Set<SearchDomain> {
        val tokens = scope.orEmpty()
            .split(',', '|', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return SearchDomain.entries.toSet()
        val mapped = tokens.mapNotNull {
            when (it) {
                "bookshelf", "book", "books", "shelf" -> SearchDomain.BOOKSHELF
                "toc", "chapter", "chapters", "catalog" -> SearchDomain.TOC
                "content", "body", "text" -> SearchDomain.CONTENT
                else -> null
            }
        }.toSet()
        return mapped.ifEmpty { SearchDomain.entries.toSet() }
    }

    suspend fun searchGlobal(
        key: String,
        scope: String?,
        maxBooks: Int = DEFAULT_MAX_BOOKS,
        maxChaptersPerBook: Int = DEFAULT_MAX_CHAPTERS_PER_BOOK,
    ): Map<String, Any?> {
        require(key.isNotBlank()) { "搜索关键词不能为空" }
        val domains = parseDomains(scope)

        // N-09：书架命中走 FTS（关键词需切分为 MATCH 表达式）；索引在应用启动时已回填
        val bookMatch = io.legado.app.help.book.BookSearchIndexer.tokenizeQuery(key)
        val bookshelfHits = if (SearchDomain.BOOKSHELF in domains && bookMatch.isNotBlank()) {
            withContext(IO) { appDb.bookDao.flowSearchDisplayInfos(bookMatch, MAX_RESULTS).first() }
                .map { mapOf("bookUrl" to it.bookUrl, "name" to it.name, "author" to it.author) }
        } else {
            emptyList()
        }

        val tocHits = if (SearchDomain.TOC in domains) {
            withContext(IO) { appDb.bookChapterDao.searchAll(key, MAX_RESULTS) }
                .map {
                    mapOf(
                        "bookUrl" to it.bookUrl,
                        "chapterIndex" to it.index,
                        "chapterName" to it.title,
                    )
                }
        } else {
            emptyList()
        }

        val contentHits = ArrayList<Map<String, Any?>>()
        var uncachedSkipped = 0
        if (SearchDomain.CONTENT in domains) {
            val books = withContext(IO) { appDb.bookDao.flowRoot().first() }
                .take(maxBooks.coerceIn(1, MAX_RESULTS))
            for (book in books) {
                currentCoroutineContext().ensureActive()
                val chapters = withContext(IO) { appDb.bookChapterDao.getChapterList(book.bookUrl) }
                    .filter { !it.isVolume }
                    .take(maxChaptersPerBook.coerceIn(1, 500))
                var hitsInBook = 0
                for (chapter in chapters) {
                    if (hitsInBook >= MAX_CONTENT_HITS_PER_BOOK || contentHits.size >= MAX_RESULTS) break
                    currentCoroutineContext().ensureActive()
                    val cacheFile = BookHelp.getChapterCacheFile(book, chapter, "nb")
                    if (!cacheFile.isFile) {
                        // 未缓存章节默认不联网：只计数，由用户显式触发「继续搜索」
                        uncachedSkipped++
                        continue
                    }
                    val text = kotlin.runCatching { cacheFile.readText() }.getOrNull() ?: continue
                    val at = text.indexOf(key, ignoreCase = true)
                    if (at < 0) continue
                    val start = (at - SNIPPET_LENGTH / 2).coerceAtLeast(0)
                    val end = (start + SNIPPET_LENGTH).coerceAtMost(text.length)
                    contentHits.add(
                        mapOf(
                            "bookUrl" to book.bookUrl,
                            "bookName" to book.name,
                            "chapterIndex" to chapter.index,
                            "chapterName" to chapter.title,
                            "snippet" to text.substring(start, end),
                            "cached" to true,
                        )
                    )
                    hitsInBook++
                }
            }
        }

        return mapOf(
            "key" to key,
            "domains" to domains.map { it.name },
            "bookshelfHits" to bookshelfHits,
            "tocHits" to tocHits,
            "contentHits" to contentHits,
            "stats" to mapOf(
                "bookshelfCount" to bookshelfHits.size,
                "tocCount" to tocHits.size,
                "contentCount" to contentHits.size,
                "uncachedSkipped" to uncachedSkipped,
                "truncated" to (contentHits.size >= MAX_RESULTS),
            ),
        )
    }
}

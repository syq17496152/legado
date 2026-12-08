package io.legado.app.model.manga

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.log.DiagEvent
import io.legado.app.help.manga.MangaChapterAligner
import io.legado.app.help.manga.MangaFillPolicy
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * M-01：漫画跨源补齐（缺图/缺章时从其它源取同章图片）。
 *
 * 链路：候选源发现（历史搜索结果优先，其次同组源现场搜索）→ 目录 → 章节标题对齐
 * → 取正文（**不落当前源缓存**，只返回文本给上游解析）→ 失败冷却。
 *
 * 安全/成本约束：
 * - 单次总超时 [MangaFillPolicy.TOTAL_TIMEOUT_MS]，最多 [MangaFillPolicy.MAX_CANDIDATES] 个候选；
 * - 同一章失败后 [MangaFillPolicy.FAIL_COOLDOWN_MS] 内不再探测（避免翻页反复打网络）；
 * - 日志只记录源指纹与章节序号（不落源名称/URL/标题）。
 */
object MangaSourceFiller {

    /** 现场搜索时最多探测的同组源数量（控制流量） */
    private const val MAX_SEARCH_SOURCES = 3

    /** key = bookUrl#chapterIndex → 上次失败时间戳 */
    private val failAt = ConcurrentHashMap<String, Long>()

    /**
     * 尝试补齐某章内容。
     *
     * @return 候选源解析出的正文（可直接交给 `BookHelp.flowImages` 解析成图片列表）；
     *         全部失败返回 null，调用方保持原有的"加载失败"提示。
     */
    suspend fun fill(book: Book, chapter: BookChapter, enabled: Boolean): String? {
        if (!enabled) return null
        val key = "${book.bookUrl}#${chapter.index}"
        if (MangaFillPolicy.inCooldown(failAt[key] ?: 0L)) return null
        val candidates = collectCandidates(book, chapter)
        if (candidates.isEmpty()) {
            failAt[key] = System.currentTimeMillis()
            return null
        }
        val picked = MangaFillPolicy.selectCandidates(
            candidates = candidates.map {
                // originOrder 越大越优先（与 SearchBook.compareTo 同口径）
                MangaFillPolicy.Candidate(origin = it.origin, bookUrl = it.bookUrl, score = it.originOrder)
            },
            currentOrigin = book.origin
        )
        val byUrl = candidates.associateBy { it.bookUrl }
        for (candidate in picked) {
            val searchBook = byUrl[candidate.bookUrl] ?: continue
            val content = withTimeoutOrNull(MangaFillPolicy.TOTAL_TIMEOUT_MS) {
                kotlin.runCatching { fetchFrom(searchBook, chapter.title) }
                    .onFailure {
                        AppLog.putDebugWithTag(
                            TAG,
                            "跨源补齐失败：${DiagEvent.hash8(searchBook.origin)}",
                            it,
                            level = AppLog.Level.WARN
                        )
                    }
                    .getOrNull()
            }
            if (!content.isNullOrBlank()) {
                AppLog.putDebugWithTag(
                    TAG,
                    "跨源补齐命中：${DiagEvent.hash8(searchBook.origin)} idx=${chapter.index}",
                    level = AppLog.Level.INFO
                )
                return content
            }
        }
        failAt[key] = System.currentTimeMillis()
        return null
    }

    /** 供测试/诊断：清空失败冷却表 */
    fun clearCooldown() = failAt.clear()

    /**
     * 候选源发现。
     *
     * 1. 历史搜索结果（用户搜索/换源时已落库）优先 —— 零网络成本且书名作者已匹配；
     * 2. 无历史时，取当前源同组的其它启用源现场搜索（限 [MAX_SEARCH_SOURCES] 个）。
     */
    private suspend fun collectCandidates(book: Book, chapter: BookChapter): List<SearchBook> {
        val fromHistory = kotlin.runCatching {
            appDb.searchBookDao.getEnableHasCover(book.name, book.author)
        }.getOrDefault(emptyList())
        if (fromHistory.isNotEmpty()) return fromHistory

        val group = kotlin.runCatching {
            appDb.bookSourceDao.getBookSource(book.origin)?.bookSourceGroup
        }.getOrNull()
        if (group.isNullOrBlank()) return emptyList()
        val sources = kotlin.runCatching {
            appDb.bookSourceDao.groupSearch(group)
                .filter { it.enabled && it.bookSourceUrl != book.origin }
                .take(MAX_SEARCH_SOURCES)
        }.getOrDefault(emptyList())
        val results = ArrayList<SearchBook>()
        for (source in sources) {
            if (results.size >= MangaFillPolicy.MAX_CANDIDATES) break
            val found = kotlin.runCatching {
                WebBook.searchBookAwait(source, book.name)
            }.getOrDefault(emptyList())
            val matched = found.firstOrNull {
                it.name == book.name && (book.author.isBlank() || it.author == book.author)
            }
            if (matched != null) {
                // 现场搜索结果落库，后续换源/补齐可直接复用（不额外发起网络）
                kotlin.runCatching { appDb.searchBookDao.insert(matched) }
                results.add(matched)
            }
        }
        return results
    }

    /** 在候选源内对齐章节并取正文（needSave=false：不写入当前书的章节缓存） */
    private suspend fun fetchFrom(searchBook: SearchBook, chapterTitle: String): String? {
        val source = appDb.bookSourceDao.getBookSource(searchBook.origin) ?: return null
        val remoteBook = searchBook.toBook()
        val chapters = WebBook.getChapterListAwait(source, remoteBook).getOrNull() ?: return null
        if (chapters.isEmpty()) return null
        val index = MangaChapterAligner.matchIndex(chapterTitle, chapters.map { it.title }) ?: return null
        val remoteChapter = chapters[index]
        return WebBook.getContentAwait(source, remoteBook, remoteChapter, needSave = false)
    }

    private const val TAG = "MangaSourceFill"
}

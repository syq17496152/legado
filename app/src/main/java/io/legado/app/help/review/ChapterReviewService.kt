package io.legado.app.help.review

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.jsSource.JsSourceBook
import io.legado.app.model.jsSource.JsSourceFunctionProbe
import io.legado.app.model.jsSource.isJsSource
import kotlinx.coroutines.currentCoroutineContext
import org.json.JSONArray

/**
 * CT-11：章节段评取数（复用书源 `ReviewRule`）。
 *
 * 链路：`reviewUrl` → `AnalyzeUrl` 取页面/接口 → `AnalyzeRule` 按
 * `avatarRule/contentRule/postTimeRule` 逐列解析 → 对齐成条目列表。
 *
 * 约束：
 * - 源未配置 `reviewUrl` ⇒ 抛可读异常（界面提示「该书源未提供段评」），不发请求；
 * - 结果按 (bookUrl, chapterIndex) 做内存 LRU，切页/翻页不重复请求；
 * - 只做展示所需字段，不落库（`BookChapterReview` 表不写）。
 */
object ChapterReviewService {

    data class Item(
        val avatar: String = "",
        val content: String = "",
        val postTime: String = ""
    )

    private const val CACHE_CAPACITY = 32

    /** (bookUrl#chapterIndex) → 条目；accessOrder=true 实现 LRU */
    private val cache = object : LinkedHashMap<String, List<Item>>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Item>>?): Boolean =
            size > CACHE_CAPACITY
    }

    fun cacheKey(bookUrl: String, chapterIndex: Int): String = "$bookUrl#$chapterIndex"

    /**
     * 该源是否具备段评能力（决定入口是否展示）。
     *
     * 两条判据（js-rss-source AD-10）：
     * 1. 声明式：`ruleReview.reviewUrl` 非空（直读，避免 getReviewRule() 懒建对象）；
     * 2. JS 单文件源：脚本顶层实现了 `getReviews`（AST 静态探测，不执行脚本）。
     */
    fun hasReviewRule(bookSource: BookSource?): Boolean {
        if (bookSource == null) return false
        if (!bookSource.ruleReview?.reviewUrl.isNullOrBlank()) return true
        return bookSource.isJsSource() && JsSourceFunctionProbe.hasFunction(bookSource, "getReviews")
    }

    fun cached(bookUrl: String, chapterIndex: Int): List<Item>? =
        synchronized(cache) { cache[cacheKey(bookUrl, chapterIndex)] }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    /**
     * 解析三列并按下标对齐。
     * 内容为空的行丢弃（头像/时间缺失时保留空串，交由 UI 兜底）。
     */
    fun parseItems(contents: List<String>, avatars: List<String>, times: List<String>): List<Item> {
        return contents.mapIndexedNotNull { index, content ->
            val text = content.trim()
            if (text.isEmpty()) {
                null
            } else {
                Item(
                    avatar = avatars.getOrNull(index)?.trim().orEmpty(),
                    content = text,
                    postTime = times.getOrNull(index)?.trim().orEmpty()
                )
            }
        }
    }

    suspend fun load(
        book: Book,
        bookSource: BookSource,
        chapter: BookChapter,
        force: Boolean = false
    ): List<Item> {
        val key = cacheKey(book.bookUrl, chapter.index)
        if (!force) {
            synchronized(cache) { cache[key] }?.let { return it }
        }
        // JS 单文件书源：段评由 getReviews 契约承载（AD-10），不依赖 ruleReview
        if (bookSource.isJsSource()) {
            val json = JsSourceBook.getReviewsAwait(bookSource, book, chapter)
            val items = parseJsReviewItems(json)
            synchronized(cache) { cache[key] = items }
            return items
        }
        val rule = bookSource.ruleReview
            ?: throw NoStackTraceException("该书源未提供段评")
        val reviewUrl = rule.reviewUrl?.takeIf { it.isNotBlank() }
            ?: throw NoStackTraceException("该书源未提供段评")

        val analyzeUrl = AnalyzeUrl(
            mUrl = reviewUrl,
            baseUrl = chapter.url,
            source = bookSource,
            ruleData = chapter,
            coroutineContext = currentCoroutineContext()
        )
        val body = analyzeUrl.getStrResponseAwait().body.orEmpty()
        val analyzeRule = AnalyzeRule(chapter, bookSource)
        analyzeRule.setContent(body, chapter.url)
        analyzeRule.setBaseUrl(chapter.url)
        analyzeRule.setCoroutineContext(currentCoroutineContext())

        val contents = rule.contentRule?.let { analyzeRule.getStringList(it) } ?: emptyList()
        val avatars = rule.avatarRule?.let { analyzeRule.getStringList(it) } ?: emptyList()
        val times = rule.postTimeRule?.let { analyzeRule.getStringList(it) } ?: emptyList()
        val items = parseItems(contents, avatars, times)
        synchronized(cache) { cache[key] = items }
        return items
    }

    /**
     * 解析 JS `getReviews` 返回值：`[{avatar?, content, postTime?}]`。
     * 纯函数，供 JVM 单测覆盖；内容为空的行丢弃（与 [parseItems] 同口径）。
     */
    internal fun parseJsReviewItems(json: String?): List<Item> {
        val body = json?.trim().orEmpty()
        if (!body.startsWith("[")) return emptyList()
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
        val result = ArrayList<Item>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val content = obj.optString("content").trim()
            if (content.isEmpty()) continue
            result.add(
                Item(
                    avatar = obj.optString("avatar").trim(),
                    content = content,
                    postTime = obj.optString("postTime").ifBlank { obj.optString("post_time") }.trim(),
                )
            )
        }
        return result
    }
}

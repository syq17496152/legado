package io.legado.app.model.webBook

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.TocLoginWallPolicy
import io.legado.app.help.book.VideoBookChapterHelper
import io.legado.app.help.book.addType
import io.legado.app.help.book.removeAllBookType
import io.legado.app.help.cache.ExploreResultCache
import io.legado.app.help.cache.ListResultCacheKeys
import io.legado.app.help.cache.ListResultCachePolicy
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.log.DiagEvent
import io.legado.app.help.source.SourceNetworkClient
import io.legado.app.help.source.getBookType
import io.legado.app.help.source.isVideoSource
import io.legado.app.help.video.MacCmsNormalizer
import io.legado.app.help.webView.WebViewPool
import io.legado.app.model.Debug
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.RuleData
import io.legado.app.model.jsSource.JsSourceBook
import io.legado.app.model.jsSource.isJsSource
import io.legado.app.ui.main.explore.ExploreAdapter.Companion.exploreInfoMapList
import io.legado.app.help.coroutine.SingleFlightResultLoader
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

@Suppress("MemberVisibilityCanBePrivate")
object WebBook {

    /**
     * 目录加载结果快照：book 用 copy() 隔离，防止跟随者读到主任务加载过程中的半初始化状态
     */
    private data class ChapterListResult(
        val book: Book,
        val chapters: List<BookChapter>
    )

    /**
     * 在飞目录加载任务表：按 key 去重，同 key 并发进入时跟随者复用主任务结果
     */
    private val chapterListLoader = SingleFlightResultLoader<String, ChapterListResult>()

    /**
     * 搜索
     */
    fun searchBook(
        scope: CoroutineScope,
        bookSource: BookSource,
        key: String,
        page: Int? = 1,
        context: CoroutineContext = Dispatchers.IO,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        executeContext: CoroutineContext = Dispatchers.Main,
    ): Coroutine<ArrayList<SearchBook>> {
        return Coroutine.async(scope, context, start = start, executeContext = executeContext) {
            searchBookAwait(bookSource, key, page)
        }
    }

    suspend fun searchBookAwait(
        bookSource: BookSource,
        key: String,
        page: Int? = 1,
        filter: ((name: String, author: String, kind: String?) -> Boolean)? = null,
        shouldBreak: ((size: Int) -> Boolean)? = null
    ): ArrayList<SearchBook> {
        // NB-12c（S1）：单源搜索收口事件（源指纹只取 hash8，不落 URL/源名称）
        val traceId = DiagEvent.newTraceId()
        val startMs = System.currentTimeMillis()
        val sourceHash = DiagEvent.hash8(bookSource.bookSourceUrl)
        // JS 单文件书源：前置分流到脚本引擎，未命中则走原声明式链路（老源零回归）
        if (bookSource.isJsSource()) {
            val jsResult = JsSourceBook.searchAwait(bookSource, key, page, filter)
            logSearchDone(traceId, startMs, page, jsResult.size, sourceHash, js = true)
            return jsResult
        }
        val searchUrl = bookSource.searchUrl
        if (searchUrl.isNullOrBlank()) {
            throw NoStackTraceException("搜索url不能为空")
        }
        val ruleData = RuleData()
        AppLog.putDebugWithTag(AppLog.TAG_WEB_BOOK, "搜索开始 page=$page keyLen=${key.length}", level = AppLog.Level.INFO)
        val analyzeUrl = AnalyzeUrl(
            mUrl = searchUrl,
            key = key,
            page = page,
            baseUrl = bookSource.bookSourceUrl,
            source = bookSource,
            ruleData = ruleData,
            coroutineContext = currentCoroutineContext()
        )
        // M6 SourceNetworkClient 统一网络请求 + 登录检测 + 重定向检测 + lastHost 回填
        val res = SourceNetworkClient.requestWithLoginCheck(
            analyzeUrl = analyzeUrl,
            source = bookSource,
            checkJs = bookSource.loginCheckJs
        )
        val books = BookList.analyzeBookList(
            bookSource = bookSource,
            ruleData = ruleData,
            analyzeUrl = analyzeUrl,
            baseUrl = res.url,
            body = res.body,
            isSearch = true,
            isRedirect = res.raw.priorResponse?.isRedirect == true,
            filter = filter,
            shouldBreak = shouldBreak
        )
        logSearchDone(traceId, startMs, page, books.size, sourceHash, js = false)
        return books
    }

    /** NB-12c（S1）：单源搜索收口（条数为 0 / 来源 hash 可聚合出「哪个源不出结果」） */
    private fun logSearchDone(
        traceId: String,
        startMs: Long,
        page: Int?,
        count: Int,
        sourceHash: String,
        js: Boolean
    ) {
        AppLog.putEvent(
            scene = "search",
            step = "search_source_end",
            traceId = traceId,
            elapsedMs = System.currentTimeMillis() - startMs,
            extras = WebBookDiag.searchExtras(page, count, sourceHash, js)
        )
    }

    /**
     * 发现
     */
    fun exploreBook(
        scope: CoroutineScope,
        bookSource: BookSource,
        url: String,
        page: Int? = 1,
        context: CoroutineContext = Dispatchers.IO,
        webViewPoolScope: WebViewPool.Scope = WebViewPool.Scope.GLOBAL,
        shouldBreak: ((size: Int) -> Boolean)? = null,
        traceId: String? = null
    ): Coroutine<List<SearchBook>> {
        return Coroutine.async(scope, context) {
            exploreBookAwait(bookSource, url, page, webViewPoolScope, shouldBreak, traceId)
        }
    }

    suspend fun exploreBookAwait(
        bookSource: BookSource,
        url: String,
        page: Int? = 1,
        webViewPoolScope: WebViewPool.Scope = WebViewPool.Scope.GLOBAL,
        shouldBreak: ((size: Int) -> Boolean)? = null,
        traceId: String? = null,
    ): ArrayList<SearchBook> {
        // NF-07 O2：结果级短缓存（默认开；含登录配置且无 cookieEpoch 的源直接绕过）
        val hasLoginConfig =
            !bookSource.loginUrl.isNullOrBlank() || !bookSource.loginCheckJs.isNullOrBlank()
        if (!ExploreResultCache.enabled || !ListResultCachePolicy.shouldCache(hasLoginConfig, null)) {
            return exploreBookAwaitInternal(
                bookSource, url, page, webViewPoolScope, shouldBreak, traceId
            )
        }
        val cacheKey = ListResultCacheKeys.explore(
            sourceUrl = bookSource.bookSourceUrl,
            requestUrl = url,
            page = page ?: 1,
            webView = url.contains("webview", ignoreCase = true),
            ruleVersion = bookSource.lastUpdateTime,
            cookieEpoch = null
        )
        return ExploreResultCache.getOrLoad(cacheKey, bookSource.bookSourceUrl) {
            exploreBookAwaitInternal(
                bookSource, url, page, webViewPoolScope, shouldBreak, traceId
            )
        }
    }

    private suspend fun exploreBookAwaitInternal(
        bookSource: BookSource,
        url: String,
        page: Int? = 1,
        webViewPoolScope: WebViewPool.Scope = WebViewPool.Scope.GLOBAL,
        shouldBreak: ((size: Int) -> Boolean)? = null,
        traceId: String? = null,
    ): ArrayList<SearchBook> {
        // NB-12a（G-3）：traceId 由用户动作入口（分类点击/上滑）传入，保证同一次操作各段可归并
        val trace = traceId ?: DiagEvent.newTraceId()
        val startMs = System.currentTimeMillis()
        // JS 单文件书源：前置分流（发现页 URL 由脚本 explore 处理）
        if (bookSource.isJsSource()) {
            val jsResult = JsSourceBook.exploreAwait(bookSource, url, page)
            logExploreDone(trace, startMs, page, jsResult.size, webViewPoolScope, js = true)
            return jsResult
        }
        val ruleData = RuleData()
        AppLog.putDebugWithTag(AppLog.TAG_WEB_BOOK, "发现页请求开始 page=$page", level = AppLog.Level.INFO)
        val sourceUrl = bookSource.bookSourceUrl
        val exploreInfoMap = exploreInfoMapList[sourceUrl]
        val analyzeUrl = AnalyzeUrl(
            mUrl = url,
            page = page,
            baseUrl = sourceUrl,
            source = bookSource,
            ruleData = ruleData,
            coroutineContext = currentCoroutineContext(),
            infoMap = exploreInfoMap,
            webViewPoolScope = webViewPoolScope
        )
        // M6 SourceNetworkClient 统一网络请求 + 登录检测 + 重定向检测 + lastHost 回填
        val res = SourceNetworkClient.requestWithLoginCheck(
            analyzeUrl = analyzeUrl,
            source = bookSource,
            checkJs = bookSource.loginCheckJs
        )
        val books = BookList.analyzeBookList(
            bookSource = bookSource,
            ruleData = ruleData,
            analyzeUrl = analyzeUrl,
            baseUrl = res.url,
            body = res.body,
            isSearch = false,
            shouldBreak = shouldBreak
        )
        logExploreDone(trace, startMs, page, books.size, webViewPoolScope, js = false)
        return books
    }

    /** NB-12a（S2）：发现/分类段收口事件（列表条数为 0 是最常见的「规则失效」信号） */
    private fun logExploreDone(
        traceId: String,
        startMs: Long,
        page: Int?,
        count: Int,
        poolScope: WebViewPool.Scope,
        js: Boolean
    ) {
        AppLog.putEvent(
            scene = "explore",
            step = "explore_done",
            traceId = traceId,
            elapsedMs = System.currentTimeMillis() - startMs,
            extras = WebBookDiag.exploreExtras(page, count, poolScope.name, js)
        )
    }

    /**
     * 书籍信息
     */
    fun getBookInfo(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        context: CoroutineContext = Dispatchers.IO,
        canReName: Boolean = true,
    ): Coroutine<Book> {
        return Coroutine.async(scope, context) {
            getBookInfoAwait(bookSource, book, canReName)
        }
    }

    suspend fun getBookInfoAwait(
        bookSource: BookSource,
        book: Book,
        canReName: Boolean = true,
    ): Book {
        // JS 单文件书源：详情由 getBookInfo 脚本产出（未定义时沿用搜索字段）
        if (bookSource.isJsSource()) {
            return JsSourceBook.getBookInfoAwait(bookSource, book, canReName)
        }
        AppLog.putDebugWithTag(AppLog.TAG_WEB_BOOK, "获取书籍信息开始", level = AppLog.Level.INFO)
        book.removeAllBookType()
        book.addType(bookSource.getBookType())
        if (!book.infoHtml.isNullOrEmpty()) {
            BookInfo.analyzeBookInfo(
                bookSource = bookSource,
                book = book,
                baseUrl = book.bookUrl,
                redirectUrl = book.bookUrl,
                body = book.infoHtml,
                canReName = canReName
            )
        } else {
            val analyzeUrl = AnalyzeUrl(
                mUrl = book.bookUrl,
                baseUrl = bookSource.bookSourceUrl,
                source = bookSource,
                ruleData = book,
                coroutineContext = currentCoroutineContext()
            )
            // M6 SourceNetworkClient 统一网络请求 + 登录检测 + 重定向检测 + lastHost 回填
            val res = SourceNetworkClient.requestWithLoginCheck(
                analyzeUrl = analyzeUrl,
                source = bookSource,
                checkJs = bookSource.loginCheckJs
            )
            BookInfo.analyzeBookInfo(
                bookSource = bookSource,
                book = book,
                baseUrl = book.bookUrl,
                redirectUrl = res.url,
                body = res.body,
                canReName = canReName
            )
        }
        return book
    }

    /**
     * 目录
     */
    fun getChapterList(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        runPerJs: Boolean = false,
        context: CoroutineContext = Dispatchers.IO,
        isFromBookInfo : Boolean = false
    ): Coroutine<List<BookChapter>> {
        return Coroutine.async(scope, context) {
            getChapterListAwait(bookSource, book, runPerJs,isFromBookInfo).getOrThrow()
        }
    }

    suspend fun runPreUpdateJs(bookSource: BookSource, book: Book, isFromBookInfo : Boolean = false): Result<Unit> {
        return kotlin.runCatching {
            val preUpdateJs = bookSource.ruleToc?.preUpdateJs
            if (!preUpdateJs.isNullOrBlank()) {
                AnalyzeRule(book, bookSource, true, isFromBookInfo)
                    .setCoroutineContext(currentCoroutineContext())
                    .evalJS(preUpdateJs)
            }
        }.onFailure {
            currentCoroutineContext().ensureActive()
            AppLog.put("执行preUpdateJs规则失败 书源:${bookSource.bookSourceName}", it)
        }
    }

    suspend fun getChapterListAwait(
        bookSource: BookSource,
        book: Book,
        runPerJs: Boolean = false,
        isFromBookInfo : Boolean = false
    ): Result<List<BookChapter>> {
        // JS 单文件书源：目录由 getChapters 脚本产出，跳过声明式去重/视频分流
        if (bookSource.isJsSource()) {
            return JsSourceBook.getChapterListAwait(bookSource, book)
        }
        val key = chapterListLoadKey(bookSource, book, runPerJs)
        // R-AS26-02：同 key 去重 + 终态清理 + 复用已死任务重试，统一由 SingleFlightResultLoader 承担
        // （原实现在成功路径才 remove，发起方取消后死任务永久驻留，后续同 key 必抛 Job was cancelled）
        return chapterListLoader.load(
            key = key,
            onJoin = { applyChapterListBookState(book, it.book) }
        ) {
            loadChapterListAwait(bookSource, book, runPerJs, isFromBookInfo)
        }.map { it.chapters }
    }

    /**
     * 目录加载体（同 key 去重后的唯一执行体）
     */
    private suspend fun loadChapterListAwait(
        bookSource: BookSource,
        book: Book,
        runPerJs: Boolean = false,
        isFromBookInfo : Boolean = false
    ): Result<ChapterListResult> {
        AppLog.putDebugWithTag(AppLog.TAG_WEB_BOOK, "获取目录开始", level = AppLog.Level.INFO)
        // NB-12a（S4）：目录段收敛事件（章节数/耗时/失败码/缓存命中来源）
        val traceId = DiagEvent.newTraceId()
        val startMs = System.currentTimeMillis()
        // S4 缓存命中判据：与下方解析分支同源（tocHtml 复用）⇒ 先算好，分支与外层事件共用
        val tocFromCache = book.bookUrl == book.tocUrl && !book.tocHtml.isNullOrEmpty()
        book.removeAllBookType()
        book.addType(bookSource.getBookType())
        val result = kotlin.runCatching {
            if (runPerJs) {
                runPreUpdateJs(bookSource, book, isFromBookInfo).getOrThrow()
            }
            // video-booksource-multiroute：视频书源目录分流（严格隔离分支，文本书源/订阅源路径零改动）
            // L0 零规则（MacCMS 自动规范化直产卷章）/ L1 规则写法（注入双结构后走既有解析）/
            // L2 CSS·XPath·正则 / L3 JS（非 MacCMS body 原样返回，走既有解析路径不受影响）
            // video-source-dual-track AD-02：判定改调统一 helper（静态源类型 OR 运行时 book.type），
            // 与其余判定点同构。注意上方 L300-301 刚用 getBookType() 重置过 book.type，
            // 故对 bookSourceType=0 的自定义源此处当前仍走静态侧（行为等价，意图是语义对齐、
            // 消除静态判定残留，防止未来上游时序调整后此处漏判）。
            if (bookSource.isVideoSource(book.type)) {
                val videoChapters = videoBookChapterListAwait(bookSource, book)
                if (videoChapters != null) {
                    return@runCatching ChapterListResult(book.copy(), videoChapters)
                }
                // videoBookChapterListAwait 返回 null：无 tocUrl 等基础数据缺失，交回通用路径报错
            }
            val chapters = if (tocFromCache) {
                BookChapterList.analyzeChapterList(
                    bookSource = bookSource,
                    book = book,
                    baseUrl = book.tocUrl,
                    redirectUrl = book.tocUrl,
                    body = book.tocHtml,
                    isFromBookInfo = isFromBookInfo
                )
            } else {
                val analyzeUrl = AnalyzeUrl(
                    mUrl = book.tocUrl,
                    baseUrl = book.bookUrl,
                    source = bookSource,
                    ruleData = book,
                    coroutineContext = currentCoroutineContext()
                )
                // M6 SourceNetworkClient 统一网络请求 + 登录检测 + 重定向检测 + lastHost 回填
                val res = SourceNetworkClient.requestWithLoginCheck(
                    analyzeUrl = analyzeUrl,
                    source = bookSource,
                    checkJs = bookSource.loginCheckJs
                )
                // NB-05a：登录墙拦截真实站点时通常返回 200/401 的登录页 ⇒ 目录解析为空而非网络异常，
                // 交由策略守卫补判响应特征（否则会误报「目录列表为空」，用户永远看不到登录入口）
                TocLoginWallPolicy.guardEmptyToc(res) {
                    BookChapterList.analyzeChapterList(
                        bookSource = bookSource,
                        book = book,
                        baseUrl = book.tocUrl,
                        redirectUrl = res.url,
                        body = res.body,
                        isFromBookInfo = isFromBookInfo
                    )
                }
            }
            ChapterListResult(book.copy(), chapters)
        }.onFailure {
            currentCoroutineContext().ensureActive()
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        result.onSuccess {
            AppLog.putEvent(
                scene = "toc",
                step = "toc_done",
                traceId = traceId,
                elapsedMs = elapsedMs,
                extras = WebBookDiag.tocExtras(
                    it.chapters.size,
                    runPerJs,
                    isFromBookInfo,
                    cache = if (tocFromCache) "tocHtml" else "net"
                )
            )
        }.onFailure {
            AppLog.putErrorEnvelope(
                scene = "toc",
                step = "toc_done",
                code = DiagEvent.codeOf(it),
                hint = it.message,
                traceId = traceId,
                elapsedMs = elapsedMs,
                throwable = it
            )
        }
        return result
    }

    /**
     * video-booksource-multiroute：视频书源目录加载（L0/L1/L2/L3 分流）
     *
     * 1. 请求 tocUrl 得 body（tocHtml 缓存逻辑与通用路径一致）
     * 2. MacCmsNormalizer 规范化（非 MacCMS body 原样返回）
     * 3. MacCMS 且 chapterList 规则为空 → L0：Helper 直产卷章
     * 4. 其他 → 既有 analyzeChapterList（L1 消费注入的 $.chapters[*]；L2/L3 原样走既有解析）
     *
     * @return 卷章列表；book.tocUrl 为空返回 null（交回通用路径自然报错）
     */
    private suspend fun videoBookChapterListAwait(
        bookSource: BookSource,
        book: Book
    ): List<BookChapter>? {
        if (book.tocUrl.isNullOrBlank()) return null
        val body: String = if (book.bookUrl == book.tocUrl && !book.tocHtml.isNullOrEmpty()) {
            book.tocHtml!!
        } else {
            val analyzeUrl = AnalyzeUrl(
                mUrl = book.tocUrl,
                baseUrl = book.bookUrl,
                source = bookSource,
                ruleData = book,
                coroutineContext = currentCoroutineContext()
            )
            // M6 SourceNetworkClient 统一网络请求 + 登录检测（与通用路径同款）
            SourceNetworkClient.requestWithLoginCheck(
                analyzeUrl = analyzeUrl,
                source = bookSource,
                checkJs = bookSource.loginCheckJs
            ).body.orEmpty()
        }
        val normalized = MacCmsNormalizer.normalize(body)
        val isMacCms = normalized != body
        // 诊断埋点（VideoRoutesDiag）：目录来源 + MacCMS 规范化注入数量对照
        // 解决 logs9 分析猜测①（episodes vs chapterCount 之谜）与猜测②（L0 是否被跳过）
        val useCache = book.bookUrl == book.tocUrl && !book.tocHtml.isNullOrEmpty()
        if (isMacCms) {
            val normJson = kotlin.runCatching { JSONObject(normalized) }.getOrNull()
            AppLog.put(
                "VideoRoutesDiag videoChapterList: useCache=$useCache, isMacCms=true, " +
                    "routesInjected=${normJson?.optJSONArray(MacCmsNormalizer.KEY_ROUTES)?.length() ?: -1}, " +
                    "chaptersInjected=${normJson?.optJSONArray(MacCmsNormalizer.KEY_CHAPTERS)?.length() ?: -1}"
            )
        } else {
            AppLog.put("VideoRoutesDiag videoChapterList: useCache=$useCache, isMacCms=false")
        }
        // video-booksource-multiline-l0-preload AD-01：视频书源 MacCMS 规范化成功（注入 routes）即优先 L0 直产，
        // 不再要求 chapterList 规则为空（logs9 铁证：规则非空时 L1 只解析出 1 项，多线路端到端丢失）。
        // buildFromMacCms 失败（routes 缺失/解析异常）返回 null 时自动回退 L1。
        if (isMacCms) {
            val l0Start = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
            val chapters = VideoBookChapterHelper.buildFromMacCms(normalized.orEmpty(), book, book.tocUrl)
            if (chapters != null) {
                // 缓存规范化 body，覆盖安装/重进复用（与通用路径 tocHtml 语义一致）
                book.tocHtml = normalized
                AppLog.put(
                    "VideoRoutesDiag L0直产: volumes=${chapters.count { it.isVolume }}, " +
                        "chapters=${chapters.size}, loadMs=${TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) - l0Start}"
                )
                return chapters
            }
            AppLog.put("VideoRoutesDiag L0直产失败回退L1: buildFromMacCms=null")
        }
        // L1 规则写法 / L2 HTML 站 / L3 JS：走既有解析（MacCMS 时传注入双结构后的 body）
        val l1Chapters = BookChapterList.analyzeChapterList(
            bookSource = bookSource,
            book = book,
            baseUrl = book.tocUrl,
            redirectUrl = book.tocUrl,
            body = normalized ?: body,
            isFromBookInfo = false
        )
        AppLog.put(
            "VideoRoutesDiag L1 analyze: chapters=${l1Chapters.size}, volumes=${l1Chapters.count { it.isVolume }}"
        )
        return l1Chapters
    }

    /**
     * 目录加载去重键：四因素，不含 isFromBookInfo（跟随者直接复用主任务结果）
     */
    private fun chapterListLoadKey(
        bookSource: BookSource,
        book: Book,
        runPerJs: Boolean
    ): String {
        return listOf(
            bookSource.bookSourceUrl,
            book.bookUrl,
            book.tocUrl,
            runPerJs
        ).joinToString("\n")
    }

    /**
     * 跟随者回填主任务解析后的书籍状态，保证与主任务实际解析用的 book 一致
     */
    private fun applyChapterListBookState(target: Book, source: Book) {
        target.bookUrl = source.bookUrl
        target.tocUrl = source.tocUrl
        target.origin = source.origin
        target.originName = source.originName
        target.name = source.name
        target.author = source.author
        target.kind = source.kind
        target.coverUrl = source.coverUrl
        target.intro = source.intro
        target.charset = source.charset
        target.type = source.type
        target.latestChapterTitle = source.latestChapterTitle
        target.latestChapterTime = source.latestChapterTime
        target.lastCheckTime = source.lastCheckTime
        target.lastCheckCount = source.lastCheckCount
        target.totalChapterNum = source.totalChapterNum
        target.wordCount = source.wordCount
        target.originOrder = source.originOrder
        target.variable = source.variable
        target.syncTime = source.syncTime
        target.infoHtml = source.infoHtml
        target.tocHtml = source.tocHtml
        target.downloadUrls = source.downloadUrls
    }

    /**
     * 章节内容
     */
    fun getContent(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        nextChapterUrl: String? = null,
        needSave: Boolean = true,
        context: CoroutineContext = Dispatchers.IO,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        executeContext: CoroutineContext = Dispatchers.Main,
        semaphore: Semaphore? = null,
    ): Coroutine<String> {
        return Coroutine.async(
            scope,
            context,
            start = start,
            executeContext = executeContext,
            semaphore = semaphore
        ) {
            getContentAwait(bookSource, book, bookChapter, nextChapterUrl, needSave)
        }
    }

    suspend fun getContentAwait(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        nextChapterUrl: String? = null,
        needSave: Boolean = true
    ): String {
        // NB-12a（S5）：正文段起止 + 字数 + 失败原因码（只记规模与耗时，不记正文内容）
        val traceId = DiagEvent.newTraceId()
        val startMs = System.currentTimeMillis()
        return try {
            val content = getContentInternalAwait(bookSource, book, bookChapter, nextChapterUrl, needSave)
            AppLog.putEvent(
                scene = "content",
                step = "content_done",
                traceId = traceId,
                elapsedMs = System.currentTimeMillis() - startMs,
                extras = WebBookDiag.contentExtras(
                    words = content.length,
                    index = bookChapter.index,
                    save = needSave,
                    js = bookSource.isJsSource()
                )
            )
            // 源相对路径兼容：仅视频书源需要补全直链（小说/漫画正文一律原样返回，零影响）
            if (bookSource.isVideoSource(book.type)) {
                NetworkUtils.resolveMediaUrl(bookChapter.getAbsoluteURL(), content)
            } else {
                content
            }
        } catch (e: Exception) {
            AppLog.putErrorEnvelope(
                scene = "content",
                step = "content_done",
                code = DiagEvent.codeOf(e),
                hint = "index=${bookChapter.index}",
                traceId = traceId,
                elapsedMs = System.currentTimeMillis() - startMs,
                throwable = e
            )
            throw e
        }
    }

    private suspend fun getContentInternalAwait(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        nextChapterUrl: String? = null,
        needSave: Boolean = true
    ): String {
        // JS 单文件书源：正文由 getContent 脚本产出（无声明式正文规则）
        if (bookSource.isJsSource()) {
            return JsSourceBook.getContentAwait(bookSource, book, bookChapter, nextChapterUrl, needSave)
        }
        AppLog.putDebugWithTag(AppLog.TAG_WEB_BOOK, "获取正文开始", level = AppLog.Level.INFO)
        val contentRule = bookSource.getContentRule()
        if (contentRule.content.isNullOrEmpty()) {
            Debug.log(bookSource.bookSourceUrl, "⇒正文规则为空,使用章节链接:${bookChapter.url}")
            return bookChapter.url
        }
        if (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title)) {
            Debug.log(bookSource.bookSourceUrl, "⇒一级目录正文不解析规则")
            return bookChapter.tag ?: ""
        }
        return if (bookChapter.url == book.bookUrl && !book.tocHtml.isNullOrEmpty()) {
            BookContent.analyzeContent(
                bookSource = bookSource,
                book = book,
                bookChapter = bookChapter,
                baseUrl = bookChapter.getAbsoluteURL(),
                redirectUrl = bookChapter.getAbsoluteURL(),
                body = book.tocHtml,
                nextChapterUrl = nextChapterUrl,
                needSave = needSave
            )
        } else {
            val analyzeUrl = AnalyzeUrl(
                mUrl = bookChapter.getAbsoluteURL(),
                baseUrl = book.tocUrl,
                source = bookSource,
                ruleData = book,
                chapter = bookChapter,
                coroutineContext = currentCoroutineContext()
            )
            // M6 SourceNetworkClient 统一网络请求 + 登录检测 + 重定向检测 + lastHost 回填
            // 仅此处传入 jsStr/sourceRegex（contentRule.webJs/sourceRegex）
            val res = SourceNetworkClient.requestWithLoginCheck(
                analyzeUrl = analyzeUrl,
                source = bookSource,
                checkJs = bookSource.loginCheckJs,
                jsStr = contentRule.webJs,
                sourceRegex = contentRule.sourceRegex
            )
            BookContent.analyzeContent(
                bookSource = bookSource,
                book = book,
                bookChapter = bookChapter,
                baseUrl = bookChapter.getAbsoluteURL(),
                redirectUrl = res.url,
                body = res.body,
                nextChapterUrl = nextChapterUrl,
                needSave = needSave
            )
        }
    }

    /**
     * 精准搜索
     */
    fun preciseSearch(
        scope: CoroutineScope,
        bookSourceParts: List<BookSourcePart>,
        name: String,
        author: String,
        context: CoroutineContext = Dispatchers.IO,
        semaphore: Semaphore? = null,
    ): Coroutine<Pair<Book, BookSource>> {
        return Coroutine.async(scope, context, semaphore = semaphore) {
            for (s in bookSourceParts) {
                val source = s.getBookSource() ?: continue
                val book = preciseSearchAwait(source, name, author).getOrNull()
                if (book != null) {
                    return@async Pair(book, source)
                }
            }
            throw NoStackTraceException("没有搜索到<$name>$author")
        }
    }

    suspend fun preciseSearchAwait(
        bookSource: BookSource,
        name: String,
        author: String,
    ): Result<Book> {
        return kotlin.runCatching {
            currentCoroutineContext().ensureActive()
            searchBookAwait(
                bookSource, name,
                filter = { fName, fAuthor, _ -> fName == name && fAuthor == author },
                shouldBreak = { it > 0 }
            ).firstOrNull()?.let { searchBook ->
                currentCoroutineContext().ensureActive()
                return@runCatching searchBook.toBook()
            }
            throw NoStackTraceException("未搜索到 $name($author) 书籍")
        }.onFailure {
            currentCoroutineContext().ensureActive()
        }
    }

}
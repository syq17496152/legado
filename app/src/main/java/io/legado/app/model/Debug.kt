package io.legado.app.model

import android.annotation.SuppressLint
import android.util.Log
import io.legado.app.BuildConfig
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.data.entities.*
import io.legado.app.help.book.isWebFile
import io.legado.app.help.coroutine.CompositeCoroutine
import io.legado.app.help.source.sortUrls
import io.legado.app.help.ui.DebugRssDecision
import io.legado.app.help.ui.DebugSummary
import io.legado.app.model.rss.Rss
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.kernel.SourceStepTracer
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.*

object Debug {
    var callback: Callback? = null
    private var debugSource: String? = null

    /** T1-20：当前调试会话的持有者（通常是发起调试的 WebSocket）。null 表示无会话。 */
    private var sessionOwner: Any? = null

    private val tasks: CompositeCoroutine = CompositeCoroutine()
    val debugMessageMap = HashMap<String, String>()
    private val debugTimeMap = HashMap<String, Long>()
    var isChecking: Boolean = false

    /** 调试会话是否仍在进行（startDebug 置 true；终态 1000/-1 或 cancelDebug 置 false）。 */
    private var debugRunning: Boolean = false

    /** 当前调试阶段（复用 `SourceStepTracer.STEP_*`，日志事件在写入时快照此值）。 */
    private var stage: String? = null

    /** 调试会话单条消息上限：远大于普通 2000，覆盖完整 HTML/JSON 列表响应。 */
    private const val DEBUG_MESSAGE_MAX_CHARS = 256 * 1024

    /** 普通日志单条上限（logcat 仍用此值，防刷爆）。 */
    private const val NORMAL_MESSAGE_MAX_CHARS = 2000

    /** 会话缓冲总字符预算（4MB），超限淘汰最旧，防连续大响应 OOM。 */
    private const val SESSION_CHAR_BUDGET = 4 * 1024 * 1024

    /** 结构化事件流总字符预算（4MB），超限淘汰最旧但至少保留末条。 */
    private const val EVENT_CHAR_BUDGET = 4 * 1024 * 1024

    /**
     * log-compliance-cleanup 批次E：调试会话缓冲（业务侧第四通道，不并入 AppLog——用户裁决口径）。
     * 痛点：调试日志此前仅存于 UI 内存列表，Activity 关闭即丢、release 包 logcat 也被 DEBUG 守卫拦截，
     * 用户真机调试书源失败后无法提供日志给 AI/他人分析（只能截图）。
     * 方案：Debug.log 单点同步写入环形缓冲（上限 500 行，超限淘汰最旧），供调试页一键复制/分享。
     */
    private const val MAX_SESSION_LINES = 500
    private val sessionLines = ArrayDeque<String>(64)

    @SuppressLint("ConstantLocale")
    private val debugTimeFormat = SimpleDateFormat("[mm:ss.SSS]", Locale.getDefault())
    private var startTime: Long = System.currentTimeMillis()

    /** 取当前会话调试日志全文（含时间戳，最旧在前；会话结束/新会话开始时清空）。
     *  @Synchronized 与 log()/cancelDebug() 同锁（this）：ArrayDeque 遍历中并发 addLast/clear 会 CME */
    @Synchronized
    fun getSessionLogs(): String = sessionLines.joinToString("\n")

    /** 「清空日志」：仅清文本缓冲，不影响进行中的调试任务（与 clearEvents 配套） */
    @Synchronized
    fun clearSessionLogs() {
        sessionLines.clear()
    }

    /**
     * debug-page-redesign AD-01：结构化事件流（对标 MD3阅读）。
     * kind 复用既有 state 码：1 过程 / -1 错误 / 1000 完成 / 10 搜索(列表)响应 / 20 详情(内容)响应 /
     * 30 目录响应 / 40 正文响应——产生点：BookList/BookInfo/BookChapterList/BookContent/RssParserByRule/Rss。
     * UI 侧 collectAsState 消费；callback/isChecking 校验链保持原语义不动（AD-01 决策：不全量 Session 化）。
     */
    data class DebugEvent(
        val kind: Int,
        val message: String,
        val timestamp: Long = System.currentTimeMillis(),
        val elapsedMillis: Long = timestamp - startTime,
        /** 阶段（`SourceStepTracer.STEP_*`）；旧事件/非调试链日志可为 null。 */
        val stage: String? = null,
        /** AD-19：人读摘要（默认 null 兼容旧 UI/导出；普通 [log] 填入 message）。 */
        val summary: String? = null,
        /** AD-19：全文载荷（默认 null；仅 [logStructured] 携带，供卡片「查看全文」/单条复制）。 */
        val payload: String? = null,
    )

    private const val MAX_EVENT_ENTRIES = 1000
    private val _events = MutableStateFlow<List<DebugEvent>>(emptyList())
    val events: StateFlow<List<DebugEvent>> = _events.asStateFlow()

    /** 新调试会话开始前清空事件流（UI 侧调用；@Synchronized 防与 log() 并发丢条目/竞态） */
    @Synchronized
    fun clearEvents() {
        _events.value = emptyList()
    }

    /** 当前是否正在调试指定书源（单文件 JS 源据此决定是否输出初始化耗时摘要） */
    @Synchronized
    fun isDebugging(sourceUrl: String): Boolean {
        return callback != null && debugSource == sourceUrl
    }

    /**
     * 是否处于该源的**进行中**调试会话（快速模式门控）。
     *
     * 与 [isDebugging] 的区别：[isDebugging] 依赖旧 `callback`（Compose 调试页已不设置 ⇒ 恒 false）；
     * 本方法用 `debugRunning + debugSource` 判定，供解析链在调试时收敛并发/翻页/条目。
     * 终态（1000/-1）与 [cancelDebug] 会把 `debugRunning` 置 false ⇒ 调试结束后的试播/正常播放不被误伤。
     */
    @Synchronized
    fun isDebugSessionFor(sourceUrl: String?): Boolean {
        return debugRunning && sourceUrl != null && debugSource == sourceUrl
    }

    /** 仅在调试开始时由本类内部切换阶段（`internal` 供 [DebugVideoBridge] 推进探针阶段）。 */
    @Synchronized
    internal fun updateStage(value: String?) {
        stage = value
    }

    @Synchronized
    fun log(
        sourceUrl: String?,
        msg: String = "",
        print: Boolean = true,
        isHtml: Boolean = false,
        showTime: Boolean = true,
        state: Int = 1
    ) {
        // 调试会话：UI/事件流放宽到 256K；logcat 仍按 2000 截断（防刷爆）
        val isSession = debugRunning && sourceUrl != null && debugSource == sourceUrl
        val normalMsg = AppLog.truncateSafely(msg, NORMAL_MESSAGE_MAX_CHARS)
        val uiMsg = if (isSession) {
            AppLog.truncateSafely(msg, DEBUG_MESSAGE_MAX_CHARS)
        } else {
            normalMsg
        }
        // 批次E：logcat 守卫放宽——recordLog 开启时 release 包也输出（调试是用户主动行为，
        // 会话短暂不构成噪音；AI 可 adb logcat -s sourceDebug 从用户真机采集）
        if (BuildConfig.BUILD_DEBUG || AppLog.recordLogEnabled()) {
            Log.d("sourceDebug", normalMsg)
        }
        // 批次E：会话缓冲同步写入（不受 callback 过滤影响，全量留痕）
        var bufferMsg = if (isHtml) HtmlFormatter.format(uiMsg) else uiMsg
        if (showTime) {
            val time = debugTimeFormat.format(Date(System.currentTimeMillis() - startTime))
            bufferMsg = "$time $bufferMsg"
        }
        sessionLines.addLast(bufferMsg)
        trimSessionLines()
        // debug-page-redesign AD-01：同步发射结构化事件（log() 已 @Synchronized，追加无竞态）
        appendEvent(
            DebugEvent(
                kind = state,
                message = bufferMsg,
                stage = stage,
                // AD-19：普通日志无结构化摘要时，摘要回落到消息本身（兼容旧 UI）
                summary = bufferMsg,
            )
        )
        //调试信息始终要执行
        callback?.let {
            if ((debugSource != sourceUrl || !print)) return@let
            var printMsg = uiMsg
            if (isHtml) {
                printMsg = HtmlFormatter.format(uiMsg)
            }
            if (showTime) {
                val time = debugTimeFormat.format(Date(System.currentTimeMillis() - startTime))
                printMsg = "$time $printMsg"
            }
            it.printLog(state, printMsg)
        }
        if (isChecking && sourceUrl != null && uiMsg.length < 30) {
            var printMsg = uiMsg
            if (isHtml) {
                printMsg = HtmlFormatter.format(uiMsg)
            }
            if (showTime && debugTimeMap[sourceUrl] != null) {
                val time =
                    debugTimeFormat.format(Date(System.currentTimeMillis() - debugTimeMap[sourceUrl]!!))
                printMsg = printMsg.replace(AppPattern.debugMessageSymbolRegex, "")

                debugMessageMap[sourceUrl] = "$time $printMsg"
            }
        }
        // 终态：先按会话上限写入上面的事件，再关闭快速模式（保证完成/失败那条本身也不被 2000 截断）
        if (state == 1000 || state == -1) {
            debugRunning = false
        }
    }

    /** 会话缓冲：500 行 + 4MB 字符预算，超限淘汰最旧。 */
    private fun trimSessionLines() {
        if (sessionLines.isEmpty()) return
        var totalChars = sessionLines.sumOf { it.length }
        while ((sessionLines.size > MAX_SESSION_LINES || totalChars > SESSION_CHAR_BUDGET) &&
            sessionLines.isNotEmpty()
        ) {
            totalChars -= sessionLines.removeFirst().length
        }
    }

    /** 事件流：1000 条 + 4MB 字符预算，超限淘汰最旧，但至少保留末条。 */
    private fun appendEvent(event: DebugEvent) {
        val list = _events.value.toMutableList()
        list.add(event)
        var totalChars = list.sumOf { eventCharCount(it) }
        while ((list.size > MAX_EVENT_ENTRIES || totalChars > EVENT_CHAR_BUDGET) && list.size > 1) {
            totalChars -= eventCharCount(list.removeAt(0))
        }
        _events.value = list
    }

    /** AD-19：事件占用字符数 = message + summary + payload（payload 为大响应原文主占用）。 */
    private fun eventCharCount(e: DebugEvent): Int =
        e.message.length + (e.summary?.length ?: 0) + (e.payload?.length ?: 0)

    @Synchronized
    fun log(msg: String?) {
        log(debugSource, msg ?: "", true)
    }

    /**
     * AD-19：结构化日志（摘要 + 全文分层，人读优先）。
     *
     * - **logcat 与会话文本缓冲只写 [summary]**：避免大 HTML/JSON 刷屏，也使 logcat 侧
     *   不泄露响应原文（原文仍保留在事件流 [DebugEvent.payload]，仅本机可见）；
     * - **事件流同时携带 [payload]**（原文），供卡片「查看全文」与单条复制；
     * - 调用方用 `help/ui/DebugSummary` 生成 summary，避免两端口径漂移。
     *
     * @param kind 复用既有 state 码（10/20/30/40 响应类，-1 错误，1000 完成，1 过程）
     * @param summary 人读摘要（一行结论）
     * @param payload 全文原文（可为 null；大响应正文放这里）
     */
    @Synchronized
    fun logStructured(
        sourceUrl: String?,
        kind: Int,
        summary: String,
        payload: String? = null,
    ) {
        // logcat：只写摘要（防刷屏 / 防敏感原文外泄到系统日志）
        if (BuildConfig.BUILD_DEBUG || AppLog.recordLogEnabled()) {
            Log.d("sourceDebug", AppLog.truncateSafely(summary, NORMAL_MESSAGE_MAX_CHARS))
        }
        // 会话缓冲：只写带时间戳的摘要行（供导出/分享，人读优先）
        val time = debugTimeFormat.format(Date(System.currentTimeMillis() - startTime))
        val line = "$time $summary"
        sessionLines.addLast(line)
        trimSessionLines()
        appendEvent(
            DebugEvent(
                kind = kind,
                message = line,
                stage = stage,
                summary = summary,
                payload = payload,
            )
        )
        if (kind == 1000 || kind == -1) {
            debugRunning = false
        }
    }

    @Synchronized
    fun cancelDebug(destroy: Boolean = false) {
        tasks.clear()
        // 调试会话结束：快速模式立即失效（避免试播/正常播放命中「只取首页首条」）
        debugRunning = false
        stage = null
        sessionOwner = null
        // 批次E：会话结束（新调试开始或页面销毁）时清空缓冲，避免跨会话串日志（同锁防与 log()/getSessionLogs 并发）
        sessionLines.clear()

        if (destroy) {
            debugSource = null
            callback = null
        }
    }

    /**
     * T1-20：仅当 [owner] 就是当前会话持有者时才结束会话。
     *
     * 修复前每个 WebSocket 的 onClose/onException 都直接调用 [cancelDebug]，一条连接关闭就会把
     * 另一条连接正在进行的调试（debugSource / callback / 日志缓冲）一起清空。
     */
    @Synchronized
    fun cancelDebugIfOwner(owner: Any?, destroy: Boolean = false) {
        if (DebugSessionOwner.shouldCancel(sessionOwner, owner)) {
            cancelDebug(destroy)
        }
    }

    /**
     * 临时切换调试上下文执行代码块（archive ParagraphRuleProcessor 依赖）
     * 执行结束后恢复原 debugSource/callback/startTime
     */
    suspend fun <T> withDebugSource(sourceUrl: String?, callback: Callback?, block: suspend () -> T): T {
        val oldSource = debugSource
        val oldCallback = this.callback
        debugSource = sourceUrl
        this.callback = callback
        startTime = System.currentTimeMillis()
        return try {
            block()
        } finally {
            debugSource = oldSource
            this.callback = oldCallback
        }
    }

    fun startChecking(source: BookSource) {
        isChecking = true
        debugTimeMap[source.bookSourceUrl] = System.currentTimeMillis()
        debugMessageMap[source.bookSourceUrl] = "${debugTimeFormat.format(Date(0))} 开始校验"
    }

    fun finishChecking() {
        isChecking = false
    }

    fun getRespondTime(sourceUrl: String): Long {
        return debugTimeMap[sourceUrl] ?: CheckSource.timeout
    }

    fun updateFinalMessage(sourceUrl: String, state: String) {
        if (debugTimeMap[sourceUrl] != null && debugMessageMap[sourceUrl] != null) {
            val spendingTime = System.currentTimeMillis() - debugTimeMap[sourceUrl]!!
            debugTimeMap[sourceUrl] =
                if (state == "校验成功") spendingTime else CheckSource.timeout + spendingTime
            val printTime = debugTimeFormat.format(Date(spendingTime))
            debugMessageMap[sourceUrl] = "$printTime $state"
        }
    }

    suspend fun startDebug(
        scope: CoroutineScope,
        rssSource: RssSource,
        owner: Any? = scope
    ) {
        cancelDebug()
        debugSource = rssSource.sourceUrl
        sessionOwner = owner
        debugRunning = true
        stage = SourceStepTracer.STEP_RSS
        startTime = System.currentTimeMillis()
        log(debugSource, "︾开始解析")
        DebugFastMode.logFastMode(debugSource)
        val sort = rssSource.sortUrls().first()
        Rss.getArticles(scope, sort.first, sort.second, rssSource, 1)
            .onSuccess {
                if (it.first.isEmpty()) {
                    log(debugSource, "⇒列表页解析成功，为空")
                    log(debugSource, "︽解析完成", state = 1000)
                } else {
                    log(debugSource, "︽列表页解析完成")
                    continueRssToContent(scope, rssSource, it.first)
                }
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
    }

    fun startDebug(
        scope: CoroutineScope,
        rssSource: RssSource,
        key: String,
        owner: Any? = scope
    ) {
        cancelDebug()
        debugSource = rssSource.sourceUrl
        sessionOwner = owner
        debugRunning = true
        stage = SourceStepTracer.STEP_RSS
        startTime = System.currentTimeMillis()
        DebugFastMode.logFastMode(debugSource)
        when {
            // WS-H / AD-16：登录态摘要目标（魔法前缀 @@login，与 ++/--/:: 同边界）
            key.startsWith("@@login") -> {
                DebugVideoBridge.emitLoginSummary(debugSource, rssSource)
                log(debugSource, "︽登录态检查完成", state = 1000)
            }

            // WS-H / AD-16/18：强制内容页 + 视频探针（魔法前缀 @video:{url}，最高优先以免与 :: 冲突）
            key.startsWith("@video:") -> {
                val url = key.removePrefix("@video:")
                val rssArticle = RssArticle()
                rssArticle.origin = rssSource.sourceUrl
                rssArticle.link = url
                log(debugSource, "⇒开始访问内容页（视频探针）:$url")
                rssContentDebug(scope, rssArticle, rssSource.ruleContent.orEmpty(), rssSource, forceVideoProbe = true)
            }

            key.contains("::") -> {
                val name = key.substringBefore("::")
                val url = key.substringAfter("::")
                log(debugSource, "⇒开始访问分类页:$url")
                log(debugSource, "︾开始解析分类页")
                sortDebug(scope, rssSource, name, url)
            }

            key.isAbsUrl() -> {
                // AD-17：提供了内容页 URL ⇒ 无论描述规则是否存在都进入内容页调试
                val ruleContent = rssSource.ruleContent
                val rssArticle = RssArticle()
                rssArticle.origin = rssSource.sourceUrl
                rssArticle.link = key
                log(debugSource, "⇒开始访问内容页:$key")
                if (ruleContent.isNullOrEmpty()) {
                    log(debugSource, "⇒内容规则为空，抓取整页后继续")
                }
                rssContentDebug(scope, rssArticle, ruleContent.orEmpty(), rssSource)
            }

            else -> {
                val searchUrl = rssSource.searchUrl
                if (searchUrl.isNullOrEmpty()) {
                    log(debugSource, "⇒搜索URL为空", state = -1)
                    return
                }
                log(debugSource, "⇒开始搜索关键字:$key")
                log(debugSource, "︾开始解析搜索页")
                sortDebug(scope, rssSource, "搜索", searchUrl, key)
            }
        }
    }

    private fun sortDebug(scope: CoroutineScope, rssSource: RssSource, name: String, url: String, key: String? = null) {
        updateStage(SourceStepTracer.STEP_RSS)
        Rss.getArticles(scope, name, url, rssSource, 1, key)
            .onSuccess {
                if (it.first.isEmpty()) {
                    log(debugSource, "⇒列表页解析成功，为空")
                    log(debugSource, "︽解析完成", state = 1000)
                } else {
                    log(debugSource, "︽列表页解析完成")
                    continueRssToContent(scope, rssSource, it.first)
                }
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
    }

    /**
     * AD-17：列表解析成功后进入内容页调试（三态决策，由 [DebugRssDecision] 单源）。
     *
     * 描述规则不再阻断内容页调试；只要拿到 article 就继续，便于看到内容/视频取流。
     */
    private fun continueRssToContent(
        scope: CoroutineScope,
        rssSource: RssSource,
        articles: List<RssArticle>,
    ) {
        val decision = DebugRssDecision.resolve(
            ruleArticlesBlank = rssSource.ruleArticles.isNullOrBlank(),
            hasAbsUrl = false,
            listCount = articles.size,
            hasDescriptionRule = !rssSource.ruleDescription.isNullOrBlank(),
        )
        log(debugSource, decision.message, showTime = false)
        when (decision.mode) {
            DebugRssDecision.Mode.LIST_EMPTY,
            DebugRssDecision.Mode.NEED_CONTENT_URL -> {
                log(debugSource, "︽解析完成", state = 1000)
            }
            DebugRssDecision.Mode.ENTER_CONTENT -> {
                val article = articles.firstOrNull() ?: run {
                    log(debugSource, "︽解析完成", state = 1000)
                    return
                }
                val ruleContent = rssSource.ruleContent
                if (ruleContent.isNullOrEmpty()) {
                    log(debugSource, "⇒内容规则为空，抓取整页后继续")
                }
                rssContentDebug(scope, article, ruleContent.orEmpty(), rssSource)
            }
        }
    }

    private fun rssContentDebug(
        scope: CoroutineScope,
        rssArticle: RssArticle,
        ruleContent: String,
        rssSource: RssSource,
        forceVideoProbe: Boolean = false,
    ) {
        updateStage(SourceStepTracer.STEP_CONTENT)
        log(debugSource, "︾开始解析内容页")
        Rss.getContent(scope, rssArticle, ruleContent, rssSource)
            .onSuccess { content ->
                // AD-19：内容响应改为「摘要 + 全文」分层（logcat 只写摘要，原文进 payload）
                logStructured(debugSource, 20, DebugSummary.contentResponse(content), payload = content)
                // WS-H / AD-18：视频订阅源（或强制 @video 目标）取流探针
                if (forceVideoProbe || rssSource.type == 2) {
                    DebugVideoBridge.runRssVideoProbe(debugSource, rssSource, rssArticle, content)
                }
                log(debugSource, "︽内容页解析完成", state = 1000)
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
    }

    fun startDebug(
        scope: CoroutineScope,
        bookSource: BookSource,
        key: String,
        owner: Any? = scope
    ) {
        cancelDebug()
        debugSource = bookSource.bookSourceUrl
        sessionOwner = owner
        debugRunning = true
        stage = SourceStepTracer.STEP_SOURCE
        startTime = System.currentTimeMillis()
        DebugFastMode.logFastMode(debugSource)
        when {
            // WS-H / AD-16：登录态摘要目标（魔法前缀 @@login）
            key.startsWith("@@login") -> {
                DebugVideoBridge.emitLoginSummary(debugSource, bookSource)
                log(debugSource, "︽登录态检查完成", state = 1000)
            }

            // WS-H / AD-16/18：强制内容页 + 视频探针（魔法前缀 @video:{url}）
            key.startsWith("@video:") -> {
                val url = key.removePrefix("@video:")
                val book = buildVideoProbeBook(bookSource.bookSourceUrl)
                log(debugSource, "⇒开始访正文页（视频探针）:$url")
                val chapter = BookChapter()
                chapter.title = "调试"
                chapter.url = url
                contentDebug(scope, bookSource, book, chapter, null, forceVideoProbe = true)
            }

            key.isAbsUrl() -> {
                val book = Book()
                book.origin = bookSource.bookSourceUrl
                book.bookUrl = key
                log(debugSource, "⇒开始访问详情页:$key")
                infoDebug(scope, bookSource, book)
            }

            key.contains("::") -> {
                val url = key.substringAfter("::")
                log(debugSource, "⇒开始访问发现页:$url")
                exploreDebug(scope, bookSource, url)
            }

            key.startsWith("++") -> {
                val url = key.substring(2)
                val book = Book()
                book.origin = bookSource.bookSourceUrl
                book.tocUrl = url
                log(debugSource, "⇒开始访目录页:$url")
                tocDebug(scope, bookSource, book)
            }

            key.startsWith("--") -> {
                val url = key.substring(2)
                val book = Book()
                book.origin = bookSource.bookSourceUrl
                log(debugSource, "⇒开始访正文页:$url")
                val chapter = BookChapter()
                chapter.title = "调试"
                chapter.url = url
                contentDebug(scope, bookSource, book, chapter, null)
            }

            else -> {
                log(debugSource, "⇒开始搜索关键字:$key")
                searchDebug(scope, bookSource, key)
            }
        }
    }

    private fun exploreDebug(scope: CoroutineScope, bookSource: BookSource, url: String) {
        updateStage(SourceStepTracer.STEP_EXPLORE)
        log(debugSource, "︾开始解析发现页")
        val explore = WebBook.exploreBook(scope, bookSource, url, 1)
            .onSuccess { exploreBooks ->
                if (exploreBooks.isNotEmpty()) {
                    log(debugSource, "︽发现页解析完成")
                    log(debugSource, showTime = false)
                    infoDebug(scope, bookSource, exploreBooks[0].toBook())
                } else {
                    log(debugSource, "︽未获取到书籍", state = -1)
                }
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
        tasks.add(explore)
    }

    private fun searchDebug(scope: CoroutineScope, bookSource: BookSource, key: String) {
        updateStage(SourceStepTracer.STEP_SEARCH)
        log(debugSource, "︾开始解析搜索页")
        val search = WebBook.searchBook(scope, bookSource, key, 1)
            .onSuccess { searchBooks ->
                if (searchBooks.isNotEmpty()) {
                    log(debugSource, "︽搜索页解析完成")
                    log(debugSource, showTime = false)
                    infoDebug(scope, bookSource, searchBooks[0].toBook())
                } else {
                    log(debugSource, "︽未获取到书籍", state = -1)
                }
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
        tasks.add(search)
    }

    private fun infoDebug(scope: CoroutineScope, bookSource: BookSource, book: Book) {
        if (book.tocUrl.isNotBlank()) {
            log(debugSource, "≡已获取目录链接,跳过详情页")
            log(debugSource, showTime = false)
            tocDebug(scope, bookSource, book)
            return
        }
        updateStage(SourceStepTracer.STEP_INFO)
        log(debugSource, "︾开始解析详情页")
        val info = WebBook.getBookInfo(scope, bookSource, book)
            .onSuccess {
                log(debugSource, "︽详情页解析完成")
                log(debugSource, showTime = false)
                if (!book.isWebFile) {
                    tocDebug(scope, bookSource, book)
                } else {
                    log(debugSource, "≡文件类书源跳过解析目录", state = 1000)
                }
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
        tasks.add(info)
    }

    private fun tocDebug(scope: CoroutineScope, bookSource: BookSource, book: Book) {
        updateStage(SourceStepTracer.STEP_TOC)
        log(debugSource, "︾开始解析目录页")
        val chapterList = WebBook.getChapterList(scope, bookSource, book)
            .onSuccess { chapters ->
                log(debugSource, "︽目录页解析完成")
                log(debugSource, showTime = false)
                val toc = chapters.filter { !(it.isVolume && it.url.startsWith(it.title)) }
                if (toc.isEmpty()) {
                    log(debugSource, "≡没有正文章节")
                    return@onSuccess
                }
                val nextChapterUrl = toc.getOrNull(1)?.url ?: toc.first().url
                contentDebug(scope, bookSource, book, toc.first(), nextChapterUrl, tocChapters = chapters)
            }
            .onError {
                log(debugSource, it.stackTraceStr, state = -1)
            }
        tasks.add(chapterList)
    }

    private fun contentDebug(
        scope: CoroutineScope,
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        nextChapterUrl: String?,
        tocChapters: List<BookChapter> = emptyList(),
        forceVideoProbe: Boolean = false,
    ) {
        updateStage(SourceStepTracer.STEP_CONTENT)
        log(debugSource, "︾开始解析正文页")
        val content = WebBook.getContent(
            scope = scope,
            bookSource = bookSource,
            book = book,
            bookChapter = bookChapter,
            nextChapterUrl = nextChapterUrl,
            needSave = false
        ).onSuccess { contentText ->
            val text = contentText as? String
            // WS-H / AD-18：视频源（或强制 @video 目标）在正文后跑取流探针
            if (forceVideoProbe || bookSource.bookSourceType == BookSourceType.video) {
                DebugVideoBridge.runBookVideoProbe(
                    debugSource, bookSource, book, bookChapter, text, tocChapters
                )
            }
            // 视频类源显式化取流结论（AD-02 / A-2）：三种结果可读，不再统一显示「解析完成」。
            // 浏览器模式从源变量读取（与线上播放判定同一来源），避免调试结论与线上行为不一致。
            val conclusion = DebugVideoConclusion.of(
                sourceType = bookSource.bookSourceType,
                contentText = text,
                browserMode = readBrowserPlayMode(bookSource),
            )
            if (bookSource.bookSourceType == BookSourceType.video) {
                log(debugSource, "≡取流结论：${conclusion.message}")
            }
            log(debugSource, "︽正文页解析完成", state = 1000)
        }.onError {
            log(debugSource, it.stackTraceStr, state = -1)
        }
        tasks.add(content)
    }

    /**
     * 一键跑全链（AD-02 / A-4）：search/explore → 详情 → 目录 → 正文 串跑，任一步失败即停止并给可读原因。
     *
     * 与逐链调试共用同一批 `xxxDebug` 实现（`tasks` 统一取消），因此不会出现两套行为。
     */
    fun startDebugFullChain(scope: CoroutineScope, bookSource: BookSource, key: String) {
        // 复用既有分发：search/explore 成功后会依次进入 info → toc → content
        startDebug(scope, bookSource, key)
    }

    /**
     * 读取源的「内置浏览器播放」开关（源持久化变量 `playmode=browser`）。
     *
     * 与源脚本内 `sourceVar("playmode")` 同一数据源（`BaseSource.getVariable()`），
     * 因此调试页的取流结论与线上播放路径判定一致。
     */
    private fun readBrowserPlayMode(bookSource: BookSource): Boolean {
        val raw = runCatching { bookSource.getVariable() }.getOrDefault("")
        return raw.split(';', '\n', '&').any {
            it.trim().replace(" ", "") == "playmode=browser"
        }
    }

    interface Callback {
        fun printLog(state: Int, msg: String)
    }
}

/**
 * WS-H / AD-18：视频探针（`@video:` 目标）使用的临时书。
 *
 * 必须标记为视频类型：否则 `WebBook` 会把纯 HTML（无可见文本）按富文本格式化清空，
 * 导致 HTML 分支永远拿不到页面源码（真机实证：页面源码 length=156，但正文被清成空串，
 * 最终误报「内容为空」）。抽成纯函数便于 JVM 单测直接断言类型位。
 */
internal fun buildVideoProbeBook(origin: String): Book = Book().apply {
    this.origin = origin
    type = BookType.video
}
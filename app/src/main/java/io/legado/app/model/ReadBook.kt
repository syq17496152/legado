package io.legado.app.model

import android.os.Handler
import android.os.Looper
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PageAnim.scrollPageAnim
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReadRecentBook
import io.legado.app.data.entities.BookHighlight
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ReadRecord
import io.legado.app.help.AppWebDav
import io.legado.app.help.storage.ProgressSyncPolicy
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.HighlightPalette
import io.legado.app.help.cache.CacheDecision
import io.legado.app.help.cache.CacheEnv
import io.legado.app.help.cache.CacheKind
import io.legado.app.help.cache.CachePolicy
import io.legado.app.help.HighlightRuleMatcher
import io.legado.app.help.HighlightTextBuilder
import io.legado.app.help.ReadRecordDailyHelper
import io.legado.app.help.book.AutoShelfPolicy
import io.legado.app.help.book.BookContent
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterCoordContext
import io.legado.app.help.book.ChapterSwitchCooldownPolicy
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.ParagraphRuleProcessor
import io.legado.app.help.book.ProgressSaveCoalescer
import io.legado.app.help.book.VipSkipPolicy
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.removeType
import io.legado.app.help.book.isSameNameAuthor
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AdvancedTitleConfig
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.globalExecutor
import io.legado.app.help.readaloud.ReadAloudPendingState
import io.legado.app.model.localBook.TextFile
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.webBook.WebBookDiag
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.CacheBookService
import io.legado.app.service.SpeechFollowState
import io.legado.app.ui.about.ReadRecordWidgetStore
import io.legado.app.ui.book.read.config.HighlightRule
import io.legado.app.ui.book.read.config.HighlightRuleStore
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.thought.ThoughtObsidianExporter
import io.legado.app.utils.postEvent
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

@Suppress("MemberVisibilityCanBePrivate")
object ReadBook : CoroutineScope by MainScope() {
    /** W3-4.2：坐标上下文缓存上限（当前章 + 前后预载章，留 2 个余量）。 */
    private const val MaxCoordContextCount = 5

    /** 「跳到上一章末页」的临时哨兵位置：仅在内存中表示意图，**不得落库**（见 doSaveRead 归一）。 */
    private const val PosEndSentinel = Int.MAX_VALUE

    @Volatile
    var book: Book? = null
    var callBack: WeakReference<CallBack>? = null
    var inBookshelf = false
    var chapterSize = 0
    var simulatedChapterSize = 0
    @Volatile
    var durChapterIndex = 0
    @Volatile
    var durChapterPos = 0
    var isLocalBook = true
    var chapterChanged = false
    var prevTextChapter: TextChapter? = null
    var curTextChapter: TextChapter? = null
    var nextTextChapter: TextChapter? = null
    var bookSource: BookSource? = null
    var msg: String? = null

    /**
     * 阅读进度快照锁。
     *
     * 缺陷背景：换书（[resetData]）在 IO 线程执行，原实现先换 [book] 再分两步写
     * [durChapterIndex]/[durChapterPos]；期间主线程 800ms 延迟写（[doSaveRead]）会读到
     * 「新书 + 旧书的索引/位置」并覆盖新书进度行。这里让「换书 + 设进度」与「保存快照」
     * 使用同一把锁，保证读到的是一个完整代次。
     */
    private val progressLock = Any()

    private data class ProgressSnapshot(
        val book: Book,
        val chapterIndex: Int,
        val chapterPos: Int,
        val bookSource: BookSource?
    )

    private fun snapshotProgress(): ProgressSnapshot? = synchronized(progressLock) {
        val currentBook = book ?: return null
        ProgressSnapshot(currentBook, durChapterIndex, durChapterPos, bookSource)
    }
    private val loadingChapters = arrayListOf<Int>()
    private val readRecord = ReadRecord()
    private val chapterLoadingJobs = ConcurrentHashMap<Int, ChapterLoadJob>()

    /**
     * T1-38（残留缺口）：排版任务必须记录**归属**（书 + 代次）。
     * 原表只以 index 为键且切书时不清，上一本书的第 N 章任务会挡住新书第 N 章，
     * 结果是新书该章永远白屏、generation 一直挂着堵住重试。
     */
    private data class ChapterLoadJob(
        val bookUrl: String,
        val generation: Long,
        val job: Coroutine<*>
    )
    private val paragraphRuleProcessingSemaphore = Semaphore(1)
    private val chapterLoadingLayoutKeys = ConcurrentHashMap<Int, String>()
    private val chapterLoadGenerations = ConcurrentHashMap<Int, Long>()
    private val chapterLoadGenerationSeed = AtomicLong(0L)
    private val chapterLayoutKeys = ConcurrentHashMap<Int, String>()
    /** R-04：已做过章内文本锚校正的章节（按 chapter.url；切书时清空，保证新书重新校正） */
    private val reanchoredChapterKeys = ConcurrentHashMap<String, Boolean>()
    /**
     * W3-4.2：最近排版过的章节 → 坐标换算上下文（当前章 ± 相邻预载章）。
     * 只保留少量引用（段落列表 + 轻量索引），供书签/划线在**消费时**按当前渲染态换算。
     */
    private val chapterCoordContexts = LinkedHashMap<Int, ChapterCoordContext>()
    /** W3-4.2：坐标上下文映射的独立锁（不与 ReadBook 对象锁混用，避免长排版阻塞 UI 读）。 */
    private val coordContextLock = Any()
    /** W3-4.2：打开书签/重排时携带的源坐标（目标章 index → sourceOffset，消费一次即清空）。 */
    @Volatile
    private var pendingSourcePos: Pair<Int, Int>? = null
    @Volatile
    private var paragraphRuleLayoutKey: String = ""
    @Volatile
    private var paragraphRuleRefreshJob: Job? = null
    private val prevChapterLoadingLock = Mutex()
    private val curChapterLoadingLock = Mutex()
    private val nextChapterLoadingLock = Mutex()
    var readStartTime: Long = System.currentTimeMillis()
    @Volatile
    private var readAloudPendingLoadChapterIndex = -1

    /** R15：冷启动首点朗读时正文未排版 —— 待播状态机，章节排版完成后补播一次 */
    private val pendingReadAloud = ReadAloudPendingState()

    /* 跳转进度前进度记录 */
    var lastBookProgress: BookProgress? = null

    /* web端阅读进度记录 */
    var webBookProgress: BookProgress? = null

    var preDownloadTask: Job? = null
    // 并发容器：预下载两路协程（IO）与 CacheBook 的下载回调会跨线程写这两张表。
    // HashSet/HashMap 并发 add/put 会丢更新、扩容期甚至成环；失败计数丢失会导致无限重试。
    val downloadedChapters: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    val downloadFailChapters: MutableMap<Int, Int> = ConcurrentHashMap()
    var contentProcessor: ContentProcessor? = null
    val downloadScope = CoroutineScope(SupervisorJob() + IO)
    val preDownloadSemaphore = Semaphore(2)
    val executor = globalExecutor

    @Volatile
    var highlights: List<BookHighlight> = emptyList()
        private set

    /**
     * 划线载入代次：换书 / 同书重载（目录更新）时自增。
     * IO 载入完成后若代次已过期 ⇒ 丢弃结果，避免旧书结果覆盖新书。
     */
    @Volatile
    private var highlightLoadGeneration = 0

    /**
     * 划线版本：载入 / 新增 / 修改 / 删除时自增。
     *
     * 模板面（WebView）据此判断「**手动划线**变了要不要重装饰重渲染」—— [highlightRulesVersion]
     * 只覆盖**规则**变化，若不单列本版本，划一条线后模板正文不会重绘（用户看到"划了没反应"）。
     */
    @Volatile
    var highlightsVersion = 0
        private set

    @Volatile
    var highlightRules: List<HighlightRule> = emptyList()
        private set

    @Volatile
    var highlightRulesVersion = 0
        private set

    /**
     * §9.5.6：最近一次**成功**（未超预算）的整章匹配结果 —— `章节文本 to 命中集`。
     * 超预算降级时按「章节文本一致」复用，避免低端机上出现「暂不高亮」的视觉跳变。
     */
    @Volatile
    private var lastRuleMatches: Pair<String, List<HighlightRuleMatcher.RuleMatch>>? = null

    /**
     * R4：朗读导航打点（8 处调用点签名保持不变）。
     * 非朗读来源的导航（用户手动翻页/跳转）→ 脱离跟随（取代原 1500ms 时间窗启发式）。
     */
    private fun markReadAloudUserNavigation(fromReadAloud: Boolean) {
        if (!fromReadAloud && BaseReadAloudService.isRun) {
            SpeechFollowState.detachForManualNavigation()
        }
    }

    /**
     * R4：是否允许把朗读进度写回可视阅读位置（原 `isReadAloudUserNavigationActive` 的语义迁移）。
     * 服务未播放时恒定 false —— 禁止「已停止仍写可视页」。
     */
    fun shouldApplySpeechProgressToVisibleReader(): Boolean {
        return SpeechFollowState.shouldApplySpeechProgressToVisibleReader(
            BaseReadAloudService.isPlay()
        )
    }

    fun markRecentRead(book: Book, readTime: Long = System.currentTimeMillis()) {
        executor.execute {
            kotlin.runCatching {
                book.durChapterTime = readTime
                // R 批 Q8（2026-09-26）：这里只戳时间 ⇒ 必须走**单列写**。
                // 原 `book.update()` 是 @Update 整行写，会用内存快照回写全部列，把并发协程期间改过的
                // 其它列（latestChapterTitle / durChapterIndex / group …）静默覆盖回去（lost update）。
                appDb.bookDao.updateReadTime(book.bookUrl, readTime)
                appDb.readRecentBookDao.insert(ReadRecentBook(book.bookUrl, readTime))
                ReadRecordWidgetStore.updateRecentSnapshot(book, readTime)
            }.onFailure {
                AppLog.put("更新最近在读出错\n$it", it)
            }
        }
    }

    fun resetData(book: Book) {
        stopReadAloudForBookSwitch(book)
        releaseAndCancel()
        // 先算好目标进度（需 chapterSize，全部用参数 book，不依赖 ReadBook.book）：
        // 「换书 + 设索引/位置」必须在同一临界区一次完成，否则延迟写会读到新书+旧进度
        readRecord.bookName = book.name
        readRecord.readTime = appDb.readRecordDao.getReadTime(book.name) ?: 0
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        // 目录可能已收缩（换源/重导目录）或导入的是旧进度：索引必须夹取到有效区间，否则打开即错误页
        val targetChapterIndex = ChapterProgressBounds.clamp(book.durChapterIndex, chapterSize)
        val targetChapterPos = book.durChapterPos.coerceAtLeast(0)
        synchronized(progressLock) {
            ReadBook.book = book
            durChapterIndex = targetChapterIndex
            durChapterPos = targetChapterPos
        }
        refreshParagraphRuleLayoutKey()
        loadHighlightRules(book)
        loadHighlights(book)
        contentProcessor = ContentProcessor.get(book)
        isLocalBook = book.isLocal
        clearTextChapter()
        callBack?.get()?.upContent()
        callBack?.get()?.upMenuView()
        callBack?.get()?.upPageAnim()
        upWebBook(book)
        lastBookProgress = null
        webBookProgress = null
        TextFile.clear()
        io.legado.app.model.localBook.PdfFile.clear()
        cancelAllChapterLoadingJobs()
        synchronized(this) {
            loadingChapters.clear()
            chapterLoadingLayoutKeys.clear()
            chapterLoadGenerations.clear()
            chapterLayoutKeys.clear()
            reanchoredChapterKeys.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    fun upData(book: Book) {
        stopReadAloudForBookSwitch(book)
        releaseAndCancel()
        ReadBook.book = book
        refreshParagraphRuleLayoutKey()
        loadHighlightRules(book)
        loadHighlights(book)
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        // 与持久化值比较时用夹取后的目标值：目录收缩后内存里的旧越界索引也必须被纠正
        val targetChapterIndex = ChapterProgressBounds.clamp(book.durChapterIndex, chapterSize)
        if (durChapterIndex != targetChapterIndex) {
            durChapterIndex = targetChapterIndex
            durChapterPos = book.durChapterPos
            clearTextChapter()
        }
        if (curTextChapter?.isCompleted == false) {
            curTextChapter = null
        }
        if (nextTextChapter?.isCompleted == false) {
            nextTextChapter = null
        }
        if (prevTextChapter?.isCompleted == false) {
            prevTextChapter = null
        }
        callBack?.get()?.upMenuView()
        upWebBook(book)
        // T1-38：切书必须连排版任务一起清（否则上一本书同序号任务会挡住新书该章）
        cancelAllChapterLoadingJobs()
        synchronized(this) {
            loadingChapters.clear()
            chapterLoadingLayoutKeys.clear()
            chapterLoadGenerations.clear()
            chapterLayoutKeys.clear()
            reanchoredChapterKeys.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    private fun stopReadAloudForBookSwitch(newBook: Book) {
        val oldBook = ReadBook.book ?: return
        if (oldBook.bookUrl == newBook.bookUrl || !BaseReadAloudService.isRun) return
        saveRead()
        ReadAloud.stopForBookSwitch(appCtx)
        postEvent(
            EventBus.READ_ALOUD_PLAYBACK_STATE,
            io.legado.app.help.readaloud.ReadAloudPlaybackState(
                phase = io.legado.app.help.readaloud.ReadAloudPlaybackState.PHASE_STOPPED,
                bookUrl = oldBook.bookUrl,
                chapterIndex = durChapterIndex,
                serviceRunning = false
            )
        )
        postEvent(EventBus.ALOUD_STATE, io.legado.app.constant.Status.STOP)
        // R4：切换书籍必须重置跟随状态，避免把上一本书的「脱离/跟随」语义带到新书
        SpeechFollowState.reset()
    }

    fun upWebBook(book: Book) {
        if (book.isLocal) {
            bookSource = null
            if (book.getImageStyle().isNullOrBlank() && (book.isImage || book.isPdf)) {
                book.setImageStyle(Book.imgStyleFull)
            }
        } else {
            appDb.bookSourceDao.getBookSource(book.origin)?.let {
                bookSource = it
                if (book.getImageStyle().isNullOrBlank()) {
                    var imageStyle = it.getContentRule().imageStyle
                    if (imageStyle.isNullOrBlank() && (book.isImage || book.isPdf)) {
                        imageStyle = Book.imgStyleFull
                    }
                    book.setImageStyle(imageStyle)
                    if (imageStyle.equals(Book.imgStyleSingle, true)) {
                        book.setPageAnim(0)
                    }
                }
            } ?: let {
                bookSource = null
            }
        }
    }

    fun upReadBookConfig(book: Book) {
        val oldIndex = ReadBookConfig.styleSelect
        ReadBookConfig.isComic = book.isImage
        if (oldIndex != ReadBookConfig.styleSelect) {
            postEvent(EventBus.UP_CONFIG, arrayListOf(1, 2, 5))
            if (AppConfig.readBarStyleFollowPage) {
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }
        }
    }

    fun setProgress(progress: BookProgress) {
        // 负数与越界索引一律拒绝（云端/WebDAV 同步的脏进度不得落库成 -1 或超末章）；
        // 负位置同样拒绝：它会让 getPageIndexByCharIndex 返回 -1（进度条错乱）并随同步扩散
        if (!ChapterProgressBounds.isValid(progress.durChapterIndex, chapterSize)) return
        if (!ChapterProgressBounds.isValidPos(progress.durChapterPos)) return
        if (durChapterIndex != progress.durChapterIndex || durChapterPos != progress.durChapterPos) {
            durChapterIndex = progress.durChapterIndex
            durChapterPos = progress.durChapterPos
            saveRead()
            clearTextChapter()
            callBack?.get()?.upContent()
            loadContent(resetPageOffset = true)
        }
    }

    //暂时保存跳转前进度
    fun saveCurrentBookProgress() {
        if (lastBookProgress != null) return //避免进度条连续跳转不能覆盖最初的进度记录
        lastBookProgress = book?.let { BookProgress(it) }
    }

    //恢复跳转前进度
    fun restoreLastBookProgress() {
        lastBookProgress?.let {
            setProgress(it)
            lastBookProgress = null
        }
    }

    fun clearLastBookProgress() {
        lastBookProgress = null
    }

    fun clearTextChapter() {
        clearExpiredChapterLoadingJob(true)
        prevTextChapter = null
        curTextChapter = null
        nextTextChapter = null
        chapterLayoutKeys.clear()
        // W3-4.2：章节槽清空后，旧的坐标上下文不再对应当前渲染态，必须一并失效
        pendingSourcePos = null
        synchronized(coordContextLock) { chapterCoordContexts.clear() }
        // R15：章节槽整体清空（切书/重载）时待播标记必须失效，否则会误触发朗读
        pendingReadAloud.cancel()
    }

    fun reloadCurrentContent(reason: String = "", keepPosition: Boolean = true) {
        val chapterIndex = durChapterIndex
        if (chapterIndex !in 0 until chapterSize) return
        AppLog.putDebug("reloadCurrentContent: reason=$reason, chapter=$chapterIndex")
        refreshParagraphRuleLayoutKey()
        cancelChapterLoading(chapterIndex)
        chapterLayoutKeys.remove(chapterIndex)
        // W3-4.2：重排会改变渲染文本长度（替换规则开关/段落规则失效等），先把当前渲染位置
        // 折算成源坐标，新的排版在 contentLoadFinish 里再折回 ⇒ 阅读位置不随重排漂移。
        pendingSourcePos = if (keepPosition) {
            toSourcePositionOrNull(chapterIndex, durChapterPos)?.let { chapterIndex to it }
        } else {
            null
        }
        loadContent(
            chapterIndex,
            upContent = true,
            resetPageOffset = !keepPosition,
            forceReload = true
        )
        loadContent(chapterIndex + 1, upContent = false, resetPageOffset = false, forceReload = true)
        loadContent(chapterIndex - 1, upContent = false, resetPageOffset = false, forceReload = true)
    }

    fun relayoutCurrentContent(reason: String = "", keepPosition: Boolean = true) {
        AppLog.putDebug("relayoutCurrentContent: reason=$reason, chapter=$durChapterIndex")
        ChapterProvider.upStyle()
        reloadCurrentContent(reason, keepPosition)
    }

    fun invalidateParagraphRuleLayout() {
        ParagraphRuleProcessor.clearProcessCache(book?.bookUrl)
        refreshParagraphRuleLayoutKey()
        clearTextChapter()
    }

    fun refreshCurrentParagraphRuleResult(): Boolean {
        val currentBook = book ?: return false
        if (currentBook.isEpub) return false
        val chapterIndex = durChapterIndex
        if (chapterIndex !in 0 until chapterSize) return false
        if (paragraphRuleRefreshJob?.isActive == true) return true
        paragraphRuleRefreshJob = launch(Main) {
            delay(80)
            val activeBook = book ?: return@launch
            if (activeBook.bookUrl != currentBook.bookUrl || durChapterIndex != chapterIndex) {
                return@launch
            }
            ParagraphRuleProcessor.clearProcessCache(activeBook.bookUrl, chapterIndex)
            refreshParagraphRuleLayoutKey()
            cancelChapterLoading(chapterIndex)
            curTextChapter?.takeIf { it.chapter.index == chapterIndex }?.cancelLayout()
            curTextChapter = null
            chapterLayoutKeys.remove(chapterIndex)
            callBack?.get()?.upContent(resetPageOffset = false)
            loadContent(chapterIndex, upContent = true, resetPageOffset = false)
        }
        return true
    }

    /**
     * 载入本书划线并**同步锚点**（此前该方法零调用点 ⇒ 已存划线从不渲染，且换书后上一本书的
     * 划线会串到新书同号章节，因为 [highlightsOfChapter] 只按 chapterIndex 过滤）。
     *
     * - 先同步清空 `highlights`：换书瞬间不可能渲染出上一本书的划线（消除 IO 载入窗口期串书）
     * - IO 线程读取；`chapterUrl` 为空的老数据按当前位置一次性回填，索引与目录不一致时按锚重定位
     *   （决策见 [HighlightSyncPolicy]，不动章节内容 —— 只把索引纠到位，渲染自动正确）
     */
    fun loadHighlights(book: Book) {
        highlights = emptyList()
        // R-04：划线集合变化后需重新做章内文本锚校正
        reanchoredChapterKeys.clear()
        val generation = ++highlightLoadGeneration
        Coroutine.async {
            val stored = appDb.bookHighlightDao.getByBook(book.name, book.author)
            if (stored.isEmpty()) return@async stored
            val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            val fixes = HighlightSyncPolicy.planAnchorFixes(stored, chapters)
            if (fixes.isNotEmpty()) {
                fixes.forEach { fix ->
                    fix.highlight.chapterIndex = fix.index
                    fix.highlight.chapterUrl = fix.url
                }
                appDb.bookHighlightDao.insert(*fixes.map { it.highlight }.toTypedArray())
            }
            stored
        }.onSuccess { stored ->
            if (generation != highlightLoadGeneration) return@onSuccess
            highlights = stored
            highlightsVersion++
            callBack?.get()?.upContent(resetPageOffset = false)
        }.onError {
            AppLog.put("载入划线失败", it)
        }
    }

    fun highlightsOfChapter(chapterIndex: Int): List<BookHighlight> {
        return highlights.filter { it.chapterIndex == chapterIndex }
    }

    /**
     * W3-4.2：划线在**当前渲染态**下的章内区间（Canvas 与模板两条渲染口径共用）。
     *
     * 新划线优先按 source 坐标换算（替换规则开关后仍落在原文位置）；老数据（sourcePos < 0）
     * 或上下文缺失时回退既有渲染坐标 ⇒ 行为与改造前一致。
     */
    data class RenderedHighlight(val highlight: BookHighlight, val start: Int, val end: Int)

    fun renderedHighlightRanges(chapterIndex: Int): List<RenderedHighlight> {
        val context = synchronized(coordContextLock) { chapterCoordContexts[chapterIndex] }
        return highlightsOfChapter(chapterIndex).map { highlight ->
            if (context != null && highlight.sourcePos >= 0 &&
                highlight.sourcePosEnd >= highlight.sourcePos
            ) {
                RenderedHighlight(
                    highlight,
                    context.toRendered(highlight.sourcePos),
                    context.toRendered(highlight.sourcePosEnd)
                )
            } else {
                RenderedHighlight(highlight, highlight.chapterPos, highlight.chapterPosEnd)
            }
        }
    }

    /**
     * W3-4.2：渲染坐标 → 源坐标；无该章上下文（未排版过）时返回 null，调用方不得猜。
     */
    fun toSourcePositionOrNull(chapterIndex: Int, renderedPos: Int): Int? {
        val context = synchronized(coordContextLock) { chapterCoordContexts[chapterIndex] }
            ?: return null
        return context.toSource(renderedPos)
    }

    /** 记录最近排版章节的坐标上下文（当前章 ± 相邻预载章，最多保留 5 章）。 */
    private fun cacheCoordContext(
        book: Book,
        chapter: BookChapter,
        displayTitle: String,
        contents: BookContent
    ) {
        val prefix = titlePrefixLength(book, chapter, displayTitle, contents) ?: return
        synchronized(coordContextLock) {
            chapterCoordContexts[chapter.index] =
                ChapterCoordContext(contents.textList, contents.offsetIndex, prefix)
            while (chapterCoordContexts.size > MaxCoordContextCount) {
                val eldest = chapterCoordContexts.keys.firstOrNull() ?: break
                chapterCoordContexts.remove(eldest)
            }
        }
    }

    /**
     * 排版层标题占用的 `chapterPosition` 前缀长度：
     * 显示标题时每行占 `标题文本长度 + 1`（`TextChapterLayout` 把标题行也计入坐标）。
     *
     * @return null ⇒ 无法在不复刻排版的前提下确定（EPUB / 高级标题），消费侧回退旧渲染坐标（不猜）。
     */
    private fun titlePrefixLength(
        book: Book,
        chapter: BookChapter,
        displayTitle: String,
        contents: BookContent
    ): Int? {
        if (book.isEpub) return null
        val titleMode = ReadBookConfig.titleMode
        // 高级标题由独立 Lottie 块渲染，是否成功取决于每本书的规则 ⇒ 不复刻排版，直接放弃映射
        if (titleMode == AdvancedTitleConfig.TITLE_MODE_ADVANCED) return null
        // 隐藏标题且确有正文：标题行完全不进坐标
        if (titleMode == 2 && !chapter.isVolume && contents.textList.isNotEmpty()) return 0
        return displayTitle.splitNotBlank("\n").sumOf { it.length + 1 }
    }

    /**
     * W3-4.2：把待还原的源坐标折算成当前渲染坐标（仅目标章、一次性消费）。
     * 必须在新排版产出 [BookContent] 之后、按 [durChapterPos] 定位分页之前调用。
     */
    private fun applyPendingSourcePos(
        book: Book,
        chapter: BookChapter,
        displayTitle: String,
        contents: BookContent
    ) {
        val pending = pendingSourcePos ?: return
        if (pending.first != chapter.index) return
        // 用户已翻到别的章：旧章的源坐标绝不能写到新章进度上（否则进度串章并落库）
        if (chapter.index != durChapterIndex) {
            pendingSourcePos = null
            return
        }
        pendingSourcePos = null
        val prefix = titlePrefixLength(book, chapter, displayTitle, contents) ?: run {
            // W3-4.2：无稳定标题前缀（EPUB/高级标题）⇒ 不回退猜测，保持原渲染坐标
            AppLog.putDebug("bookmark-restore: skip chapterIndex=${chapter.index} reason=no-title-prefix")
            return
        }
        val renderedPos = ChapterCoordContext(contents.textList, contents.offsetIndex, prefix)
            .toRendered(pending.second)
        // 判定章号与写入必须同锁：计算前缀期间的耗时窗口内，主线程可能已切章
        synchronized(progressLock) {
            if (chapter.index != durChapterIndex) {
                AppLog.putDebug("bookmark-restore: drop stale chapterIndex=${chapter.index}")
                return
            }
            durChapterPos = renderedPos
        }
        AppLog.putDebug(
            "bookmark-restore: chapterIndex=${chapter.index} source=${pending.second} " +
                "rendered=$renderedPos prefix=$prefix"
        )
    }

    /**
     * 加载高亮规则: 当前项目用 SharedPreferences 存储, 非 Room
     * 简化说明: 不按 book.name/origin 过滤, 全量加载已启用规则 | 已知上限: 不支持按书过滤规则 | 升级路径: 后续迁移到 Room 后支持
     */
    fun loadHighlightRules(book: Book) {
        highlightRules = HighlightRuleStore.loadEnabled(appCtx)
        highlightRulesVersion++
    }

    /** 规则集变化后: 重载本书规则 + 升版本(令各 TextChapter 缓存失效) + 重绘当前页 */
    fun upHighlightRules() {
        book?.let { loadHighlightRules(it) }
        callBack?.get()?.upContent(resetPageOffset = false)
    }

    /**
     * 高亮规则 → 匹配层纯规则（**单一映射出口**）。
     *
     * canvas 路径（逐列绘制，见 [ruleMatchesOfChapter]）与模板路径（生成正文 HTML，
     * 见 `HighlightHtmlDecorator`）都从**这里**取规则 ⇒ 两套渲染口径不可能漂移
     * （各写一份时，新增字段必然只落一边 —— 本项目多次栽在这类"双口径"上）。
     */
    fun highlightMatcherRules(): List<HighlightRuleMatcher.Rule> = highlightRules.toList().map {
        HighlightRuleMatcher.Rule(
            id = it.id,
            pattern = it.pattern,
            isRegex = it.isRegex,
            style = it.toHighlightStyle(
                // R-15：按阅读器实际明暗态取色（与色板判定同源，不依赖软件主题）
                night = HighlightPalette.currentTone() == HighlightPalette.Tone.NIGHT
            ),
            timeoutMs = it.timeoutMillisecond,
            replacement = it.replacement,
            isDotAll = it.isDotAll,
            // R12.1：把编辑器里的作用域选项真正传给匹配层（此前该字段无消费点）
            targetScope = it.targetScope
        )
    }

    /** 本章规则命中(整章匹配, 缓存在 TextChapter 上, 随重排/规则版本失效) */
    fun ruleMatchesOfChapter(
        textChapter: TextChapter
    ): List<HighlightRuleMatcher.RuleMatch> {
        // Issue-3 修复：创建本地不可变副本，避免迭代时被其他线程修改触发 ConcurrentModificationException
        // 根因：@Volatile 只保证引用可见性，不保证 ArrayList 内部数据线程安全
        // 加强修复：highlightRules + textChapter.pages 都做 snapshot
        val rulesSnapshot = highlightRules.toList()
        if (rulesSnapshot.isEmpty()) return emptyList()
        val versionSnapshot = highlightRulesVersion
        if (textChapter.highlightRuleMatchesVersion == versionSnapshot) {
            return textChapter.highlightRuleMatches ?: emptyList()
        }
        val pagesSnapshot = textChapter.pages.toList()
        val lines = pagesSnapshot.flatMap { it.lines }.map { line ->
            HighlightTextBuilder.LineInput(
                line.columns.map { col -> (col as? TextColumn)?.charData ?: "" },
                line.charSize,
                line.isParagraphEnd,
                // R12.1：标题行标记，供规则作用域（仅标题/仅正文）过滤
                line.isTitle
            )
        }
        val chapterText = HighlightTextBuilder.buildChapter(lines)
        val rules = highlightMatcherRules()
        val startMs = System.currentTimeMillis()
        // §9.5.6：整章总预算（默认 300ms，可在「其他设置」调整）；超预算即降级，取代「逐规则 3s 累加」
        val budgetMs = AppConfig.highlightMatchBudgetMs.toLong()
        val outcome = HighlightRuleMatcher.matchWithBudget(
            chapterText.text, rules, chapterText.titleFlags,
            deadlineMs = startMs + budgetMs,
            withTemplate = true
        )
        val matches: List<HighlightRuleMatcher.RuleMatch>
        if (outcome.truncated) {
            // 降级：优先复用上次**成功**结果；无可用旧结果则本页暂不高亮。
            // 注意：降级结果**不写入** textChapter 缓存 → 下次调用自然重试并在成功后补齐（不固化半成品）
            val cached = lastRuleMatches
            matches = if (cached != null && cached.first == chapterText.text) cached.second else emptyList()
        } else {
            matches = outcome.matches
            lastRuleMatches = chapterText.text to matches
        }
        runCatching {
            AppLog.putDebugWithTag(
                AppLog.TAG_HIGHLIGHT_STYLE,
                "匹配完成 规则${rules.size} 命中${matches.size} 耗时${System.currentTimeMillis() - startMs}ms" +
                    " 降级=${outcome.truncated} 预算=${budgetMs}ms",
                level = AppLog.Level.INFO
            )
        }
        if (textChapter.isCompleted && !outcome.truncated) {
            textChapter.highlightRuleMatches = matches
            textChapter.highlightRuleMatchesVersion = versionSnapshot
        }
        return matches
    }

    /**
     * 新增划线：**先入内存即时出图**，再于 IO 线程落库（原实现是主线程直写 DB）。
     * 落库前补齐 `chapterUrl`：新增该列后创建侧未传值 ⇒ 用当前目录地址回填为稳定锚，
     * 否则该条划线不受「目录重排重定位」保护。
     */
    fun addHighlight(highlight: BookHighlight) {
        highlights = highlights + highlight
        highlightsVersion++
        callBack?.get()?.upContent(resetPageOffset = false)
        Coroutine.async {
            val bookUrl = book?.bookUrl
            if (highlight.chapterUrl.isBlank() && !bookUrl.isNullOrBlank()) {
                appDb.bookChapterDao.getChapter(bookUrl, highlight.chapterIndex)?.let { chapter ->
                    highlight.chapterUrl = chapter.url
                }
            }
            appDb.bookHighlightDao.insert(highlight)
        }.onError {
            AppLog.put("保存划线失败", it)
        }.onSuccess {
            // NEW-81 接线：划线落库成功后再触发 Obsidian 自动导出（exportBookAsync 内部自判
            // obsidianAutoExport 开关）。放在 insert 之后而非 UI 调用点，避免与异步落库竞态
            // 导致最新一条划线漏导出（导出器按书读全量划线）。
            ThoughtObsidianExporter.exportBookAsync(highlight.bookName, highlight.bookAuthor)
        }
    }

    fun updateHighlight(highlight: BookHighlight) {
        appDb.bookHighlightDao.update(highlight)
        highlights = highlights.map { if (it.time == highlight.time) highlight else it }
        highlightsVersion++
        callBack?.get()?.upContent(resetPageOffset = false)
    }

    fun removeHighlight(highlight: BookHighlight) {
        appDb.bookHighlightDao.delete(highlight)
        highlights = highlights.filter { it.time != highlight.time }
        highlightsVersion++
        callBack?.get()?.upContent(resetPageOffset = false)
    }

    /**
     * B2.5：清除指定章节的全部手动划线（"划错无解"的最小删除入口）。
     *
     * 复用 [removeHighlight] 的「落库删除 + 本地列表同步 + 重绘」链路，逐条删除以保证即时重绘。
     */
    fun clearChapterHighlights(chapterIndex: Int) {
        highlights.filter { it.chapterIndex == chapterIndex }.forEach { removeHighlight(it) }
    }

    fun clearSearchResult() {
        curTextChapter?.clearSearchResult()
        prevTextChapter?.clearSearchResult()
        nextTextChapter?.clearSearchResult()
    }

    fun uploadProgress(toast: Boolean = false, successAction: (() -> Unit)? = null) {
        book?.let {
            launch(IO) {
                AppWebDav.uploadBookProgress(it, toast) {
                    successAction?.invoke()
                }
                ensureActive()
                it.update()
            }
        }
    }

    /**
     * 同步阅读进度
     * 如果当前进度快于服务器进度或者没有进度进行上传，如果慢与服务器进度则执行传入动作
     */
    fun syncProgress(
        newProgressAction: ((progress: BookProgress) -> Unit)? = null,
        uploadSuccessAction: (() -> Unit)? = null,
        syncSuccessAction: (() -> Unit)? = null
    ) {
        if (!AppConfig.syncBookProgress) return
        val book = book ?: return
        Coroutine.async {
            AppWebDav.getBookProgressResult(book)
        }.onError {
            // 协程取消等真异常：不上传、不下载，仅记录
            AppLog.put("拉取阅读进度失败", it)
        }.onSuccess { fetch ->
            // T0-09：三态分流 —— Failed（弱网/401/解析失败）**绝不上传**，避免反向覆盖云端
            when (ProgressSyncPolicy.decide(
                fetch, book.durChapterIndex, book.durChapterPos
            )) {
                ProgressSyncPolicy.Action.SKIP -> {
                    AppLog.put("跳过本次进度同步：云端进度拉取失败（保留本地，不覆盖云端）")
                }

                ProgressSyncPolicy.Action.UPLOAD -> {
                    Coroutine.async {
                        // T0-11：带 Book 上传成功后推进 syncTime 水位
                        AppWebDav.uploadBookProgress(BookProgress(book), book, uploadSuccessAction)
                        book.update()
                    }
                }

                ProgressSyncPolicy.Action.DOWNLOAD -> {
                    (fetch as? ProgressSyncPolicy.Fetch.Ok)?.progress?.let {
                        newProgressAction?.invoke(it)
                    }
                }

                ProgressSyncPolicy.Action.SAME -> syncSuccessAction?.invoke()
            }
        }
    }

    fun upReadTime(forceWidgetUpdate: Boolean = false) {
        if (!AppConfig.enableReadRecord) {
            return
        }
        executor.execute {
            val now = System.currentTimeMillis()
            val wallClockDelta = now - readStartTime
            // N-06（R6）：墙钟校验，裁剪负值（回拨）与异常前跳虚增；后台/锁屏时长已由 Activity 生命周期排除
            val delta = ReadRecordDailyHelper.sanitizeReadDuration(wallClockDelta, wallClockDelta)
            readRecord.readTime += delta
            readStartTime = now
            readRecord.lastRead = now
            appDb.readRecordDao.insert(readRecord)
            ReadRecordDailyHelper.record(delta, now, forceWidgetUpdate)
            // R-18：真实阅读时长累计达到阈值且未入架 ⇒ 自动加入书架
            book?.let { checkAutoShelf(it, delta) }
        }
    }

    /** R-18：进程内各书累计阅读时长与「已尝试入架」标记（仅提示一次）。 */
    private val bookReadMsMap = HashMap<String, Long>()
    private val autoShelfTried = HashSet<String>()

    /**
     * R-18：达到阈值后自动入架。
     *
     * 调用点已在 IO executor 内，可直接查库；非书架书才处理，失败只记日志（不打断阅读）。
     */
    private fun checkAutoShelf(book: Book, delta: Long) {
        if (!AppConfig.autoShelf) return
        val minutes = AppConfig.autoShelfMinutes
        if (!AutoShelfPolicy.isEnabled(minutes)) return
        val key = book.bookUrl
        val accumulated = synchronized(bookReadMsMap) {
            ((bookReadMsMap[key] ?: 0L) + delta).also { bookReadMsMap[key] = it }
        }
        if (!AutoShelfPolicy.reached(accumulated, minutes)) return
        synchronized(autoShelfTried) {
            if (!autoShelfTried.add(key)) return
        }
        kotlin.runCatching {
            if (appDb.bookDao.getBook(key) == null) {
                book.removeType(BookType.notShelf)
                if (book.order == 0) {
                    book.order = appDb.bookDao.minOrder - 1
                }
                book.save()
                appCtx.toastOnUi("已自动加入书架：${book.name}")
            }
        }.onFailure {
            AppLog.put("自动入架失败：${book.name}", it)
        }
    }

    fun upMsg(msg: String?) {
        if (ReadBook.msg != msg) {
            ReadBook.msg = msg
            callBack?.get()?.upContent()
        }
    }

    fun moveToNextPage(fromReadAloud: Boolean = false): Boolean {
        markReadAloudUserNavigation(fromReadAloud)
        var hasNextPage = false
        curTextChapter?.let {
            val nextPagePos = it.getNextPageLength(durChapterPos)
            if (nextPagePos >= 0) {
                hasNextPage = true
                it.getPage(durPageIndex)?.removePageAloudSpan()
                durChapterPos = nextPagePos
                callBack?.get()?.cancelSelect()
                callBack?.get()?.upContent()
                saveRead(true)
            }
        }
        return hasNextPage
    }

    fun moveToPrevPage(fromReadAloud: Boolean = false): Boolean {
        markReadAloudUserNavigation(fromReadAloud)
        var hasPrevPage = false
        curTextChapter?.let {
            val prevPagePos = it.getPrevPageLength(durChapterPos)
            if (prevPagePos >= 0) {
                hasPrevPage = true
                durChapterPos = prevPagePos
                callBack?.get()?.upContent()
                saveRead(true)
            }
        }
        return hasPrevPage
    }

    /** E-21：上次成功切章时间戳（全局单例，跨线程读写用 @Volatile）。 */
    @Volatile
    private var lastChapterSwitchAt = 0L

    /**
     * E-21：抢占一次切章名额（400ms 冷却，朗读豁免）。
     *
     * @return false = 本次切换过频被吞，调用方应直接返回 false
     */
    private fun consumeChapterSwitchSlot(fromReadAloud: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if (ChapterSwitchCooldownPolicy.isTooSoon(lastChapterSwitchAt, now, fromReadAloud)) {
            AppLog.putDebug("章节切换过频，已忽略（间隔 ${now - lastChapterSwitchAt}ms）")
            return false
        }
        lastChapterSwitchAt = now
        return true
    }

    /**
     * W3-4.7（AD-10）：下一章可读索引。`isVip && !isPay` 连续跳过（上限 20），
     * 已购 VIP 章照常读；扫满上限回落普通 +1，保留原有购买/登录提示。
     * 返回 -1 表示无下一章。
     */
    private fun nextReadableTarget(fromIndex: Int): Int {
        val lastIndex = simulatedChapterSize - 1
        if (fromIndex >= lastIndex) return -1
        val bookUrl = book?.bookUrl
        if (bookUrl.isNullOrBlank()) return fromIndex + 1
        val decision = VipSkipPolicy.next(fromIndex, lastIndex) { index ->
            appDb.bookChapterDao.getChapter(bookUrl, index)?.let {
                VipSkipPolicy.ChapterFlag(isVip = it.isVip, isPay = it.isPay)
            }
        }
        if (decision.reason != VipSkipPolicy.Reason.NEXT) {
            AppLog.putDebug(
                "VIP 跳过链 reason=${decision.reason} skipped=${decision.skipped} " +
                    "from=$fromIndex to=${decision.targetIndex}"
            )
        }
        return decision.targetIndex
    }

    fun moveToNextChapter(
        upContent: Boolean,
        upContentInPlace: Boolean = true,
        fromReadAloud: Boolean = false
    ): Boolean {
        val targetIndex = nextReadableTarget(durChapterIndex)
        if (targetIndex > durChapterIndex && targetIndex < simulatedChapterSize) {
            if (!consumeChapterSwitchSlot(fromReadAloud)) return false
            markReadAloudUserNavigation(fromReadAloud)
            // 跳过 VIP 后目标可能不是「预载的下一章」⇒ 只在连续时才复用它
            val loadedNextChapter = nextTextChapter?.takeIf {
                it.isCompleted && targetIndex == durChapterIndex + 1
            }
            if (loadedNextChapter == null) cancelChapterLoading(targetIndex)
            durChapterPos = 0
            durChapterIndex = targetIndex
            clearExpiredChapterLoadingJob()
            prevTextChapter = curTextChapter
            curTextChapter = loadedNextChapter
            nextTextChapter = null
            if (curTextChapter == null) {
                AppLog.putDebug("moveToNextChapter-章节未加载,开始加载")
                if (fromReadAloud) {
                    readAloudPendingLoadChapterIndex = durChapterIndex
                }
                if (upContentInPlace) callBack?.get()?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putDebug("moveToNextChapter-章节已加载,刷新视图")
                callBack?.get()?.upContent()
            }
            loadContent(durChapterIndex.plus(1), upContent, false)
            saveRead()
            callBack?.get()?.upMenuView()
            AppLog.putDebug("moveToNextChapter-curPageChanged()")
            curPageChanged(fromReadAloud = fromReadAloud)
            return true
        } else {
            AppLog.putDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    suspend fun moveToNextChapterAwait(
        upContent: Boolean,
        upContentInPlace: Boolean = true,
        fromReadAloud: Boolean = false
    ): Boolean {
        val targetIndex = nextReadableTarget(durChapterIndex)
        if (targetIndex > durChapterIndex && targetIndex < simulatedChapterSize) {
            if (!consumeChapterSwitchSlot(fromReadAloud)) return false
            markReadAloudUserNavigation(fromReadAloud)
            // 跳过 VIP 后目标可能不是「预载的下一章」⇒ 只在连续时才复用它
            val loadedNextChapter = nextTextChapter?.takeIf {
                it.isCompleted && targetIndex == durChapterIndex + 1
            }
            if (loadedNextChapter == null) cancelChapterLoading(targetIndex)
            durChapterPos = 0
            durChapterIndex = targetIndex
            clearExpiredChapterLoadingJob()
            prevTextChapter = curTextChapter
            curTextChapter = loadedNextChapter
            nextTextChapter = null
            if (curTextChapter == null) {
                AppLog.putDebug("moveToNextChapter-章节未加载,开始加载")
                if (fromReadAloud) {
                    readAloudPendingLoadChapterIndex = durChapterIndex
                }
                if (upContentInPlace) callBack?.get()?.upContentAwait()
                loadContentAwait(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                AppLog.putDebug("moveToNextChapter-章节已加载,刷新视图")
                callBack?.get()?.upContentAwait()
            }
            loadContent(durChapterIndex.plus(1), upContent, false)
            saveRead()
            callBack?.get()?.upMenuView()
            AppLog.putDebug("moveToNextChapter-curPageChanged()")
            curPageChanged(fromReadAloud = fromReadAloud)
            return true
        } else {
            AppLog.putDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    fun moveToPrevChapter(
        upContent: Boolean,
        toLast: Boolean = true,
        upContentInPlace: Boolean = true,
        fromReadAloud: Boolean = false
    ): Boolean {
        if (durChapterIndex > 0) {
            if (!consumeChapterSwitchSlot(fromReadAloud)) return false
            markReadAloudUserNavigation(fromReadAloud)
            val targetIndex = durChapterIndex - 1
            val loadedPrevChapter = prevTextChapter?.takeIf { it.isCompleted }
            if (loadedPrevChapter == null) cancelChapterLoading(targetIndex)
            durChapterPos = if (toLast) loadedPrevChapter?.lastReadLength ?: PosEndSentinel else 0
            durChapterIndex--
            clearExpiredChapterLoadingJob()
            nextTextChapter = curTextChapter
            curTextChapter = loadedPrevChapter
            prevTextChapter = null
            if (curTextChapter == null) {
                if (fromReadAloud) {
                    readAloudPendingLoadChapterIndex = durChapterIndex
                }
                if (upContentInPlace) callBack?.get()?.upContent()
                loadContent(durChapterIndex, upContent, resetPageOffset = false)
            } else if (upContent && upContentInPlace) {
                callBack?.get()?.upContent()
            }
            loadContent(durChapterIndex.minus(1), upContent, false)
            saveRead()
            callBack?.get()?.upMenuView()
            curPageChanged(fromReadAloud = fromReadAloud)
            return true
        } else {
            return false
        }
    }

    fun skipToPage(index: Int, fromReadAloud: Boolean = false, success: (() -> Unit)? = null) {
        markReadAloudUserNavigation(fromReadAloud)
        durChapterPos = curTextChapter?.getReadLength(index) ?: index
        callBack?.get()?.upContent {
            success?.invoke()
        }
        curPageChanged(fromReadAloud = fromReadAloud)
        saveRead(true)
    }

    fun setPageIndex(index: Int, fromReadAloud: Boolean = false) {
        markReadAloudUserNavigation(fromReadAloud)
        recycleRecorders(durPageIndex, index)
        durChapterPos = curTextChapter?.getReadLength(index) ?: index
        saveRead(true)
        curPageChanged(pageChanged = true, fromReadAloud = fromReadAloud)
    }

    fun recycleRecorders(beforeIndex: Int, afterIndex: Int) {
        if (!AppConfig.optimizeRender) {
            return
        }
        executor.execute {
            val textChapter = curTextChapter ?: return@execute
            if (afterIndex > beforeIndex) {
                textChapter.getPage(afterIndex - 2)?.recycleRecorders()
            }
            if (afterIndex < beforeIndex) {
                textChapter.getPage(afterIndex + 3)?.recycleRecorders()
            }
        }
    }

    /**
     * 打开指定章节。
     *
     * @param sourcePos W3-4.2：书签保存的**源坐标**（< 0 = 无/老数据）。排版完成后按当前
     * 替换规则换算成渲染坐标再定位，避免规则开关导致落点漂移。
     */
    fun openChapter(
        index: Int,
        durChapterPos: Int = 0,
        upContent: Boolean = true,
        sourcePos: Int = -1,
        success: (() -> Unit)? = null
    ) {
        // 2026-12-01：公开入口须拒绝负数索引（原判据只有 `index < chapterSize`，
        // 负数会通过并把 durChapterIndex = -1 落库；现有调用方虽已 coerceAtLeast(0)，不依赖调用方）
        if (index in 0 until chapterSize) {
            clearTextChapter()
            pendingSourcePos = if (sourcePos >= 0) index to sourcePos else null
            if (upContent) callBack?.get()?.upContent()
            durChapterIndex = index
            ReadBook.durChapterPos = durChapterPos
            // CT-05：切章立即落盘（不留在 800ms 窗口里，避免切章后进度回退）
            saveRead()
            flushReadProgress()
            loadContent(resetPageOffset = true) {
                success?.invoke()
            }
        }
    }

    /**
     * 当前页面变化
     */
    private fun curPageChanged(pageChanged: Boolean = false, fromReadAloud: Boolean = false) {
        callBack?.get()?.pageChanged()
        curTextChapter?.let {
            if (fromReadAloud && BaseReadAloudService.isRun && it.isCompleted) {
                val scrollPageAnim = pageAnim() == 3
                if (scrollPageAnim && pageChanged) {
                    // 滚动翻页模式：既有语义与优先级保持不变（章节读完即暂停）
                    ReadAloud.pause(appCtx)
                } else {
                    // R4：非滚动路径交由跟随状态机决策（仅朗读推进 / 同步继续 / 停止）
                    when (
                        SpeechFollowState.nextChapterDecision(
                            // 与 moveToNextChapter 同一判定口径（含模拟翻页）
                            hasNextSpeechChapter = durChapterIndex < simulatedChapterSize - 1,
                            visibleSyncMoved = pageChanged
                        )
                    ) {
                        SpeechFollowState.NextChapterDecision.STOP -> ReadAloud.pause(appCtx)
                        else -> readAloud(!BaseReadAloudService.pause)
                    }
                }
            }
        }
        upReadTime()
        preDownload()
    }

    /**
     * 朗读
     */
    fun readAloud(play: Boolean = true, startPos: Int = 0) {
        book ?: return
        val textChapter = curTextChapter
        if (textChapter == null) {
            // R15：冷启动时正文尚未排版，原实现在此处静默返回 ⇒ 首点朗读"没反应"。
            // 置待播标记，由当前章排版完成回调补播一次（不得把守卫放进 play() 入口，
            // 否则章尾「空列表 → 下一章」的正常推进会被吞掉）。
            pendingReadAloud.markPending()
            AppLog.putDebug("readAloud-章节未排版,已置待播标记")
            return
        }
        if (textChapter.isCompleted) {
            // R4：新朗读会话启动 → 恢复跟随（跨章返回/重新发起朗读不再从页首重播）
            SpeechFollowState.restoreForNewSpeechSession()
            ReadAloud.play(appCtx, play, startPos = startPos)
        }
    }

    /**
     * R15：当前章排版完成后补播一次待播朗读（状态机内部先清标记，防回调重入双播）。
     */
    private fun consumePendingReadAloud() {
        if (!pendingReadAloud.consumeIfPending(curTextChapter != null)) return
        AppLog.putDebug("readAloud-章节排版完成,补播待播朗读")
        readAloud()
    }

    /**
     * 当前页数
     */
    val durPageIndex: Int
        get() {
            return curTextChapter?.getPageIndexByCharIndex(durChapterPos) ?: durChapterPos
        }

    /**
     * 是否排版到了当前阅读位置
     */
    val isLayoutAvailable inline get() = durPageIndex >= 0

    val isScroll inline get() = pageAnim() == scrollPageAnim

    val contentLoadFinish get() = curTextChapter != null || msg != null

    /**
     * chapterOnDur: 0为当前页,1为下一页,-1为上一页
     */
    fun textChapter(chapterOnDur: Int = 0): TextChapter? {
        return when (chapterOnDur) {
            0 -> curTextChapter
            1 -> nextTextChapter
            -1 -> prevTextChapter
            else -> null
        }
    }

    /**
     * 加载当前章节和前后一章内容
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param success 当前章节加载完成回调
     */
    fun loadContent(
        resetPageOffset: Boolean,
        success: (() -> Unit)? = null
    ) {
        val isEpub = book?.isEpub == true
        loadContent(durChapterIndex, resetPageOffset = resetPageOffset) {
            success?.invoke()
            if (isEpub) {
                loadContent(durChapterIndex + 1, upContent = false, resetPageOffset = false)
                loadContent(durChapterIndex - 1, upContent = false, resetPageOffset = false)
            }
        }
        if (!isEpub) {
            loadContent(durChapterIndex + 1, resetPageOffset = resetPageOffset)
            loadContent(durChapterIndex - 1, resetPageOffset = resetPageOffset)
        }
    }

    fun loadOrUpContent(success: (() -> Unit)? = null) {
        if (curTextChapter == null) {
            loadContent(durChapterIndex) {
                success?.invoke()
            }
        } else {
            callBack?.get()?.upContent()
        }
        if (nextTextChapter == null) {
            loadContent(durChapterIndex + 1)
        }
        if (prevTextChapter == null) {
            loadContent(durChapterIndex - 1)
        }
    }

    private fun currentChapterLayoutKey(): String {
        val paint = ChapterProvider.contentPaint
        val titlePaint = ChapterProvider.titlePaint
        val currentBook = book
        val processor = contentProcessor
        val replaceRuleKey = processor?.getContentReplaceRules()
            ?.joinToString(",") {
                "${it.id}:${it.pattern.hashCode()}:${it.replacement.hashCode()}:${it.isRegex}:${it.timeoutMillisecond}"
            }.orEmpty()
        return buildString {
            append(ChapterProvider.viewWidth).append('x').append(ChapterProvider.viewHeight)
            append('|').append(ChapterProvider.visibleWidth).append('x').append(ChapterProvider.visibleHeight)
            append('|').append(paint.textSize).append('|').append(paint.color)
            append('|').append(paint.typeface?.style ?: 0)
            append('|').append(titlePaint.textSize).append('|').append(titlePaint.color)
            append('|').append(titlePaint.typeface?.style ?: 0)
            append('|').append(ChapterProvider.contentPaintTextHeight)
            append('|').append(ChapterProvider.titlePaintTextHeight)
            append('|').append(ChapterProvider.lineSpacingExtra)
            append('|').append(ChapterProvider.paragraphSpacing)
            append('|').append(ReadBookConfig.paragraphIndent)
            append('|').append(ReadBookConfig.useZhLayout)
            append('|').append(ReadBookConfig.textFullJustify)
            append('|').append(AppConfig.adaptSpecialStyle)
            if (currentBook != null) {
                append('|').append(currentBook.getUseReplaceRule())
                append('|').append(currentBook.config.delTag)
                append('|').append(currentBook.getReSegment())
                append('|').append(currentBook.getImageStyle())
            }
            append('|').append(replaceRuleKey)
            append('|').append(paragraphRuleLayoutKey)
            // 正文处理开关必须参与排版键：否则切换后命中原缓存（设置"无效"，须切章才生效）
            append(
                ChapterLayoutSignature.contentProcessPart(
                    proofreadOverlay = AppConfig.proofreadOverlay,
                    cleanPageNoise = AppConfig.cleanPageNoise,
                    semanticMerge = AppConfig.semanticParagraphMerge,
                    chineseConverterType = AppConfig.chineseConverterType
                )
            )
        }
    }

    private fun refreshParagraphRuleLayoutKey() {
        val currentBook = book
        paragraphRuleLayoutKey = if (currentBook == null || currentBook.isEpub) {
            ""
        } else {
            appDb.paragraphRuleDao.enabledRulesForBook(currentBook.bookUrl)
                .joinToString("|") { ParagraphRuleProcessor.stableKey(it) }
        }
    }

    private fun showCurrentChapterLoadError(index: Int, message: String, throwable: Throwable? = null) {
        if (index != durChapterIndex) return
        val msg = "加载正文失败\n$message"
        if (throwable != null) {
            AppLog.put(msg, throwable)
        } else {
            AppLog.put(msg)
        }
        launch(Main) {
            upMsg(msg)
            callBack?.get()?.contentLoadFinish()
        }
    }

    /**
     * 加载章节内容
     * @param index 章节序号
     * @param upContent 是否更新视图
     * @param resetPageOffset 滚动阅读是否重置滚动位置
     * @param success 加载完成回调
     */
    fun loadContent(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        forceReload: Boolean = false,
        success: (() -> Unit)? = null
    ) {
        var requestGeneration: Long? = null
        if (forceReload) {
            refreshParagraphRuleLayoutKey()
            cancelChapterLoading(index)
            chapterLayoutKeys.remove(index)
        }
        val layoutKey = currentChapterLayoutKey()
        val cached = textChapter(index - durChapterIndex)
        if (!forceReload && cached?.isCompleted == true && chapterLayoutKeys[index] == layoutKey) {
            logContentCacheHit("memory", index)
            if (upContent) {
                callBack?.get()?.upContent(index - durChapterIndex, resetPageOffset)
            }
            success?.invoke()
            return
        }
        Coroutine.async {
            val book = book
            if (book == null) {
                logContentLoadSkip("book_null", index)
                showCurrentChapterLoadError(index, "书籍数据为空")
                return@async
            }
            refreshParagraphRuleLayoutKey()
            val requestedLayoutKey = currentChapterLayoutKey()
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index)
            if (chapter == null) {
                logContentLoadSkip("chapter_null", index, book)
                showCurrentChapterLoadError(index, "未找到当前章节，可能目录未加载成功")
                return@async
            }
            val generation = beginChapterLoad(index, requestedLayoutKey)
            if (generation != null) {
                requestGeneration = generation
                // S5 缓存命中统计：本地内容缓存命中必须在并发下载前先判定，避免与网络路径混淆
                val cachedContent = BookHelp.getContent(book, chapter)
                if (cachedContent != null) {
                    logContentCacheHit("disk", index)
                    contentLoadFinish(
                        book,
                        chapter,
                        cachedContent,
                        upContent,
                        resetPageOffset,
                        requestGeneration = generation,
                        success = success
                    )
                } else {
                    download(
                        downloadScope,
                        book,
                        chapter,
                        resetPageOffset,
                        requestGeneration = generation,
                        upContent = upContent,
                        success = success
                    )
                }
            } else {
                logContentLoadSkip("already_loading", index, book)
            }
        }.onError {
            requestGeneration?.let { generation -> finishChapterLoad(index, generation) }
            val message = it.localizedMessage ?: it.toString()
            showCurrentChapterLoadError(index, message, it)
            if (index != durChapterIndex) {
                AppLog.put("Load content error\n$message", it)
            }
        }
    }

    suspend fun loadContentAwait(
        index: Int,
        upContent: Boolean = true,
        resetPageOffset: Boolean = false,
        success: (() -> Unit)? = null
    ) = withContext(IO) {
        val requestedLayoutKey = currentChapterLayoutKey()
        val initialGeneration = beginChapterLoad(index, requestedLayoutKey)
        if (initialGeneration != null) {
            try {
                val book = book
                if (book == null) {
                    logContentLoadSkip("book_null_await", index)
                    showCurrentChapterLoadError(index, "Book is null")
                    return@withContext
                }
                refreshParagraphRuleLayoutKey()
                val refreshedLayoutKey = currentChapterLayoutKey()
                val generation = if (refreshedLayoutKey == requestedLayoutKey) {
                    initialGeneration
                } else {
                    updateChapterLoadLayoutKey(index, initialGeneration, refreshedLayoutKey)
                        ?: return@withContext
                }
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index)
                if (chapter == null) {
                    logContentLoadSkip("chapter_null_await", index, book)
                    showCurrentChapterLoadError(index, "Current chapter not found")
                    return@withContext
                }
                // Q5：失败必须以异常表达 ⇒ 交给外层 catch 走既有 showCurrentChapterLoadError 错误页，
                // 不再把错误文案当正文塞进阅读器（并继续走缓存/云上传链路）。
                val cachedContent = BookHelp.getContent(book, chapter)
                if (cachedContent != null) logContentCacheHit("disk", index)
                val content = cachedContent
                    ?: downloadAwait(book, chapter, failOnError = true)
                val applied = contentLoadFinishAwait(
                    book,
                    chapter,
                    content,
                    upContent,
                    resetPageOffset,
                    requestGeneration = generation
                )
                if (applied) success?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.localizedMessage ?: e.toString()
                showCurrentChapterLoadError(index, message, e)
                if (index != durChapterIndex) {
                    AppLog.put("Load content error\n$message", e)
                }
            } finally {
                finishChapterLoad(index, initialGeneration)
            }
        } else {
            logContentLoadSkip("already_loading_await", index)
        }
    }

    /**
     * 下载正文
     */
    private suspend fun downloadIndex(index: Int) {
        if (index < 0) return
        if (index > chapterSize - 1) {
            upToc()
            return
        }
        val book = book ?: return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: return
        if (BookHelp.hasContent(book, chapter)) {
            // 只有仍是当前书才记「已下载」：切书后旧书任务不得污染新书同号章节
            if (this@ReadBook.book?.bookUrl == book.bookUrl) {
                downloadedChapters.add(chapter.index)
            }
        } else {
            delay(1000)
            if (this@ReadBook.book?.bookUrl != book.bookUrl || chapter.bookUrl != book.bookUrl) return
            val generation = beginChapterLoad(index, currentChapterLayoutKey())
            if (generation != null) {
                download(
                    downloadScope,
                    book,
                    chapter,
                    false,
                    preDownloadSemaphore,
                    requestGeneration = generation,
                    upContent = false
                )
            }
        }
    }

    /**
     * 下载正文
     */
    private fun download(
        scope: CoroutineScope,
        expectedBook: Book,
        chapter: BookChapter,
        resetPageOffset: Boolean,
        semaphore: Semaphore? = null,
        requestGeneration: Long? = null,
        upContent: Boolean = true,
        success: (() -> Unit)? = null
    ) {
        val book = expectedBook
        if (this.book?.bookUrl != book.bookUrl || chapter.bookUrl != book.bookUrl) {
            logContentLoadSkip("book_changed_download", chapter.index, book)
            requestGeneration?.let { finishChapterLoad(chapter.index, it) }
            return
        }
        val bookSource = bookSource?.takeIf { it.bookSourceUrl == book.origin }
        if (bookSource != null) {
            CacheBook.getOrCreate(bookSource, book).download(
                scope,
                chapter,
                semaphore,
                resetPageOffset,
                requestGeneration,
                upContent,
                success
            )
        } else {
            logContentLoadSkip("book_source_null", chapter.index, book)
            val msg = if (book.isLocal) "无内容" else "没有书源"
            contentLoadFinish(
                book,
                chapter,
                "加载正文失败\n$msg",
                upContent = upContent,
                resetPageOffset = resetPageOffset,
                requestGeneration = requestGeneration,
                success = success
            )
        }
    }

    /**
     * 下载正文（await 形态）。
     *
     * @param failOnError R 批 Q5（2026-09-26）：`true` 时**失败以异常表达**（不再返回错误文案当正文）。
     *   阅读器 await 路径已用 `true`——失败经外层 `catch (e: Exception)` 走既有的
     *   `showCurrentChapterLoadError` 错误页，而不是把「获取正文失败\n…」当章节正文渲染并继续走
     *   缓存/云上传链路（后者只能靠 `LibraryCloudSync.canUpload` 的字符串前缀嗅探兜底）。
     */
    private suspend fun downloadAwait(
        expectedBook: Book,
        chapter: BookChapter,
        failOnError: Boolean = false
    ): String {
        val book = expectedBook
        if (this.book?.bookUrl != book.bookUrl || chapter.bookUrl != book.bookUrl) {
            logContentLoadSkip("book_changed_download_await", chapter.index, book)
            if (failOnError) throw NoStackTraceException("Load content canceled: book changed")
            return "Load content canceled\nbook changed"
        }
        val bookSource = bookSource?.takeIf { it.bookSourceUrl == book.origin }
        if (bookSource != null) {
            return CacheBook.getOrCreate(bookSource, book).downloadAwait(chapter, failOnError)
        } else {
            logContentLoadSkip("book_source_null_await", chapter.index, book)
            val msg = if (book.isLocal) "无内容" else "没有书源"
            if (failOnError) throw NoStackTraceException(msg)
            return "加载正文失败\n$msg"
        }
    }

    private fun logContentLoadSkip(reason: String, index: Int, activeBook: Book? = book) {
        val dbChapterCount = activeBook?.let {
            runCatching { appDb.bookChapterDao.getChapterCount(it.bookUrl) }.getOrNull()
        }
        // loadingChapters 的增删全部在 synchronized(this) 内（begin/finish/切书 clear）；
        // 诊断读取也必须同锁，否则与 clear()/add 并发时可能读到中间态（日志与实际在途状态不符）
        val loading = synchronized(this) { loadingChapters.contains(index) }
        AppLog.put(
            "read-load skip: reason=$reason, index=$index, " +
                "durChapterIndex=$durChapterIndex, chapterSize=$chapterSize, " +
                "loading=$loading, dbChapterCount=$dbChapterCount, " +
                "bookUrl=${activeBook?.bookUrl}, origin=${activeBook?.origin}, " +
                "bookSource=${bookSource?.bookSourceUrl}"
        )
    }

    /**
     * NB-12a（S5 补齐）：正文缓存命中事件。
     *
     * 缓存读取发生在 ReadBook 侧（内存已排版章节 / 本地章节内容缓存），不经过 WebBook 网络段，
     * 故单独发 `content/content_cache`；网络路径由 `WebBook.getContentAwait` 的 `content_done` 覆盖。
     */
    private fun logContentCacheHit(layer: String, index: Int) {
        AppLog.putEvent(
            scene = "content",
            step = "content_cache",
            extras = WebBookDiag.contentCacheExtras(layer, index)
        )
    }

    @Synchronized
    private fun cancelChapterLoading(index: Int, expectedGeneration: Long? = null) {
        if (expectedGeneration != null && chapterLoadGenerations[index] != expectedGeneration) return
        chapterLoadGenerations.remove(index)
        chapterLoadingJobs.remove(index)?.job?.cancel()
        chapterLoadingLayoutKeys.remove(index)
        loadingChapters.remove(index)
        sequenceOf(prevTextChapter, curTextChapter, nextTextChapter)
            .filterNotNull()
            .filter { it.chapter.index == index && !it.isCompleted }
            .toList()
            .forEach { clearIncompleteChapterSlot(index, it) }
    }

    /**
     * T1-38：切书时取消并清空**全部**排版任务（在锁外 cancel，避免与完成回调互相等待）。
     */
    private fun cancelAllChapterLoadingJobs() {
        val stale = synchronized(this) {
            chapterLoadingJobs.values.map { it.job }.also { chapterLoadingJobs.clear() }
        }
        stale.forEach { kotlin.runCatching { it.cancel() } }
    }

    @Synchronized
    private fun beginChapterLoad(index: Int, layoutKey: String): Long? {
        if (loadingChapters.contains(index)) {
            // 同章同排版键在途 ⇒ 幂等让路（重复请求无需并发）
            if (chapterLoadingLayoutKeys[index] == layoutKey) return null
            // 排版键已变（用户切换字号/正文处理开关等）：在途结果会被 isChapterLoadRequestCurrent 丢弃，
            // 若继续让路则新键永远无人加载（当前章卡在未完成态/白屏）。取消旧任务并让本次接管。
            chapterLoadingJobs.remove(index)?.job?.let { kotlin.runCatching { it.cancel() } }
            chapterLoadGenerations.remove(index)
            chapterLoadingLayoutKeys.remove(index)
            loadingChapters.remove(index)
        }
        loadingChapters.add(index)
        val generation = chapterLoadGenerationSeed.incrementAndGet()
        chapterLoadGenerations[index] = generation
        chapterLoadingLayoutKeys[index] = layoutKey
        return generation
    }

    @Synchronized
    private fun updateChapterLoadLayoutKey(
        index: Int,
        generation: Long,
        layoutKey: String
    ): Long? {
        if (chapterLoadGenerations[index] != generation) return null
        chapterLoadingLayoutKeys[index] = layoutKey
        return generation
    }

    @Synchronized
    private fun finishChapterLoad(index: Int, generation: Long) {
        if (chapterLoadGenerations[index] == generation) {
            chapterLoadGenerations.remove(index)
            chapterLoadingLayoutKeys.remove(index)
            loadingChapters.remove(index)
        }
    }

    internal fun cancelContentLoad(index: Int, generation: Long) {
        finishChapterLoad(index, generation)
    }

    private fun isChapterLoadRequestCurrent(
        bookUrl: String,
        chapterIndex: Int,
        layoutKey: String,
        generation: Long
    ): Boolean {
        return isChapterLoadTokenCurrent(bookUrl, chapterIndex, layoutKey, generation) &&
                currentChapterLayoutKey() == layoutKey
    }

    private fun isChapterLoadTokenCurrent(
        bookUrl: String,
        chapterIndex: Int,
        layoutKey: String,
        generation: Long
    ): Boolean {
        return book?.bookUrl == bookUrl &&
                chapterLoadGenerations[chapterIndex] == generation &&
                chapterLoadingLayoutKeys[chapterIndex] == layoutKey &&
                chapterIndex in durChapterIndex - 1..durChapterIndex + 1
    }

    private fun isChapterLoadSlotCurrent(
        bookUrl: String,
        chapterIndex: Int,
        layoutKey: String,
        generation: Long,
        expectedOffset: Int,
        expectedChapter: TextChapter? = null
    ): Boolean {
        if (!isChapterLoadTokenCurrent(bookUrl, chapterIndex, layoutKey, generation) ||
            chapterIndex - durChapterIndex != expectedOffset
        ) {
            return false
        }
        return expectedChapter == null || textChapter(expectedOffset) === expectedChapter
    }

    @Synchronized
    private fun installChapterSlot(
        bookUrl: String,
        chapterIndex: Int,
        layoutKey: String,
        generation: Long,
        expectedOffset: Int,
        textChapter: TextChapter
    ): Boolean {
        if (!isChapterLoadTokenCurrent(bookUrl, chapterIndex, layoutKey, generation) ||
            chapterIndex - durChapterIndex != expectedOffset
        ) return false
        when (expectedOffset) {
            -1 -> {
                prevTextChapter?.takeIf { it !== textChapter }?.cancelLayout()
                prevTextChapter = textChapter
            }
            0 -> {
                curTextChapter?.takeIf { it !== textChapter }?.cancelLayout()
                curTextChapter = textChapter
            }
            1 -> {
                nextTextChapter?.takeIf { it !== textChapter }?.cancelLayout()
                nextTextChapter = textChapter
            }
            else -> return false
        }
        chapterLayoutKeys[chapterIndex] = layoutKey
        // R-04：当前章排版完成后做一次章内文本锚校正（每章一次；仅在已完成排版时读正文）
        if (expectedOffset == 0 && textChapter.isCompleted) {
            scheduleHighlightReanchor(textChapter)
        }
        return true
    }

    /**
     * R-04：章内文本锚校正 —— 换源/目录重排后 `chapterPos` 可能因排版差异错位，
     * 用创建时的原文快照在当前正文中重新定位（决策见 [HighlightTextAnchor]）。
     *
     * 每章（按 chapter.url）只跑一次，避免每次重排都读整章正文；
     * 校正结果按 `time` 主键覆盖内存快照并落库，只在确有修正时触发一次重绘。
     */
    private fun scheduleHighlightReanchor(textChapter: TextChapter) {
        val chapter = textChapter.chapter
        val key = chapter.url.ifBlank { "${chapter.bookUrl}#${chapter.index}" }
        if (reanchoredChapterKeys.putIfAbsent(key, true) != null) return
        val targets = highlightsOfChapter(chapter.index)
            .filter { HighlightTextAnchor.anchorOf(it).isNotBlank() }
        if (targets.isEmpty()) return
        Coroutine.async {
            val content = textChapter.getContent()
            val fixes = HighlightTextAnchor.planFixes(targets, content)
            if (fixes.isNotEmpty()) {
                appDb.bookHighlightDao.insert(*fixes.toTypedArray())
            }
            fixes
        }.onSuccess { fixes ->
            if (fixes.isEmpty()) return@onSuccess
            val byTime = fixes.associateBy { it.time }
            highlights = highlights.map { byTime[it.time] ?: it }
            highlightsVersion++
            callBack?.get()?.upContent(resetPageOffset = false)
        }.onError {
            AppLog.put("划线文本锚校正失败", it)
        }
    }

    @Synchronized
    fun removeLoading(index: Int) {
        loadingChapters.remove(index)
    }

    @Synchronized
    private fun clearIncompleteChapterSlot(chapterIndex: Int, expectedChapter: TextChapter?) {
        if (expectedChapter == null || expectedChapter.isCompleted) return
        var cleared = false
        if (prevTextChapter === expectedChapter) {
            prevTextChapter = null
            cleared = true
        }
        if (curTextChapter === expectedChapter) {
            curTextChapter = null
            cleared = true
        }
        if (nextTextChapter === expectedChapter) {
            nextTextChapter = null
            cleared = true
        }
        if (cleared) {
            expectedChapter.cancelLayout()
            chapterLayoutKeys.remove(chapterIndex)
        }
    }

    /**
     * 内容加载完成
     */
    @Synchronized
    fun contentLoadFinish(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean,
        canceled: Boolean = false,
        requestGeneration: Long? = null,
        success: (() -> Unit)? = null
    ) {
        val generation = requestGeneration ?: return
        val requestedLayoutKey = chapterLoadingLayoutKeys[chapter.index]
        if (requestedLayoutKey == null || chapter.bookUrl != book.bookUrl || canceled ||
            !isChapterLoadRequestCurrent(
                book.bookUrl,
                chapter.index,
                requestedLayoutKey,
                generation
            )
        ) {
            finishChapterLoad(chapter.index, generation)
            return
        }
        // T1-38：只有「同书同代次」的在途排版才让路；跨书/跨代次的占用者必须先取消，
        // 否则上一本书的同类任务会把新书该章永久堵在 loading（白屏）
        val occupying = chapterLoadingJobs[chapter.index]
        if (occupying != null && occupying.job.isActive) {
            if (ChapterLoadJobGuard.shouldYield(
                    occupying.bookUrl, occupying.generation, book.bookUrl, generation
                )
            ) {
                return
            }
            chapterLoadingJobs.remove(chapter.index, occupying)
            kotlin.runCatching { occupying.job.cancel() }
            finishChapterLoad(chapter.index, occupying.generation)
        }
        var installedTextChapter: TextChapter? = null
        lateinit var job: Coroutine<Boolean>
        job = Coroutine.async(this, start = CoroutineStart.LAZY) {
            if (!isChapterLoadRequestCurrent(
                    book.bookUrl,
                    chapter.index,
                    requestedLayoutKey,
                    generation
                )
            ) {
                return@async false
            }
            val contentProcessor = ContentProcessor.get(book)
            val displayTitle = chapter.getDisplayTitle(
                contentProcessor.getTitleReplaceRules(),
                book.getUseReplaceRule(),
                replaceBook = book.toReplaceBook()
            )
            val contents = paragraphRuleProcessingSemaphore.withPermit {
                ParagraphRuleProcessor.process(
                    book,
                    chapter,
                    contentProcessor.getContent(book, chapter, content, includeTitle = false)
                )
            }
            // W3-4.2：登记本章坐标上下文，并把打开书签/重排携带的源坐标折回渲染坐标
            cacheCoordContext(book, chapter, displayTitle, contents)
            applyPendingSourcePos(book, chapter, displayTitle, contents)
            ensureActive()
            if (!isChapterLoadRequestCurrent(
                    book.bookUrl,
                    chapter.index,
                    requestedLayoutKey,
                    generation
                )
            ) {
                return@async false
            }
            val textChapter = ChapterProvider.getTextChapterAsync(
                this, book, chapter, displayTitle, contents, simulatedChapterSize
            )
            installedTextChapter = textChapter
            when (val offset = chapter.index - durChapterIndex) {
                0 -> curChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    }
                    if (!installed) return@withLock false
                    if (!isChapterLoadSlotCurrent(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    ) return@withLock false
                    callBack?.get()?.upMenuView()
                    var available = false
                    for (page in textChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                generation,
                                offset,
                                textChapter
                            )
                        ) {
                            textChapter.cancelLayout()
                            return@withLock false
                        }
                        val index = page.index
                        if (!available && page.containPos(durChapterPos)) {
                            if (upContent) {
                                callBack?.get()?.upContent(offset, resetPageOffset)
                            }
                            available = true
                        }
                        if (upContent && isScroll && available &&
                            index > durPageIndex && index <= durPageIndex + 2
                        ) {
                            callBack?.get()?.upContent(offset, false)
                        }
                        callBack?.get()?.onLayoutPageCompleted(index, page)
                    }
                    if (!isChapterLoadSlotCurrent(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    ) return@withLock false
                    if (upContent) callBack?.get()?.upContent(offset, !available && resetPageOffset)
                    val fromReadAloud = readAloudPendingLoadChapterIndex == chapter.index
                    if (fromReadAloud) {
                        readAloudPendingLoadChapterIndex = -1
                    }
                    curPageChanged(fromReadAloud = fromReadAloud)
                    callBack?.get()?.contentLoadFinish()
                    // R15：当前章排版完成 → 补播冷启动时被吞掉的朗读请求
                    if (chapter.index == durChapterIndex) consumePendingReadAloud()
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        generation,
                        offset,
                        textChapter
                    )
                }

                -1 -> prevChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    }
                    if (!installed) return@withLock false
                    for (page in textChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                generation,
                                offset,
                                textChapter
                            )
                        ) {
                            textChapter.cancelLayout()
                            return@withLock false
                        }
                    }
                    if (!isChapterLoadSlotCurrent(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    ) return@withLock false
                    if (upContent) callBack?.get()?.upContent(offset, resetPageOffset)
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        generation,
                        offset,
                        textChapter
                    )
                }

                1 -> nextChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            generation,
                            offset,
                            textChapter
                        )
                    }
                    if (!installed) return@withLock false
                    for (page in textChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                generation,
                                offset,
                                textChapter
                            )
                        ) {
                            textChapter.cancelLayout()
                            return@withLock false
                        }
                        if (page.index > 1) {
                            continue
                        }
                        if (upContent) callBack?.get()?.upContent(offset, resetPageOffset)
                    }
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        generation,
                        offset,
                        textChapter
                    )
                }

                else -> false
            }
        }.onError {
            if (it is CancellationException) {
                return@onError
            }
            AppLog.put("ChapterProvider ERROR", it)
            if (chapter.index == durChapterIndex) {
                showCurrentChapterLoadError(
                    chapter.index,
                    "Layout failed: ${it.localizedMessage ?: it::class.java.simpleName}",
                    it
                )
                return@onError
            }
            appCtx.toastOnUi("ChapterProvider ERROR:\n${it.stackTraceStr}")
        }.onSuccess { applied ->
            if (applied) success?.invoke()
        }
        val loadJob = ChapterLoadJob(book.bookUrl, generation, job)
        chapterLoadingJobs[chapter.index] = loadJob
        job.invokeOnCompletion {
            if (chapterLoadingJobs.remove(chapter.index, loadJob)) {
                clearIncompleteChapterSlot(chapter.index, installedTextChapter)
                finishChapterLoad(chapter.index, generation)
            }
        }
        job.start()
    }

    suspend fun contentLoadFinishAwait(
        book: Book,
        chapter: BookChapter,
        content: String,
        upContent: Boolean = true,
        resetPageOffset: Boolean,
        requestGeneration: Long
    ): Boolean {
        if (chapter.bookUrl != book.bookUrl) return false
        val requestedLayoutKey = chapterLoadingLayoutKeys[chapter.index] ?: return false
        if (!isChapterLoadRequestCurrent(
                book.bookUrl,
                chapter.index,
                requestedLayoutKey,
                requestGeneration
            )
        ) return false
        var textChapter: TextChapter? = null
        var applied = false
        try {
            val contentProcessor = ContentProcessor.get(book)
            val displayTitle = chapter.getDisplayTitle(
                contentProcessor.getTitleReplaceRules(),
                book.getUseReplaceRule(),
                replaceBook = book.toReplaceBook()
            )
            val contents = paragraphRuleProcessingSemaphore.withPermit {
                ParagraphRuleProcessor.process(
                    book,
                    chapter,
                    contentProcessor.getContent(book, chapter, content, includeTitle = false)
                )
            }
            // W3-4.2：登记本章坐标上下文，并把打开书签/重排携带的源坐标折回渲染坐标
            cacheCoordContext(book, chapter, displayTitle, contents)
            applyPendingSourcePos(book, chapter, displayTitle, contents)
            ensureActive()
            if (!isChapterLoadRequestCurrent(
                    book.bookUrl,
                    chapter.index,
                    requestedLayoutKey,
                    requestGeneration
                )
            ) return false
            val createdChapter = ChapterProvider.getTextChapterAsync(
                this@ReadBook, book, chapter, displayTitle, contents, simulatedChapterSize
            )
            textChapter = createdChapter
            applied = when (val offset = chapter.index - durChapterIndex) {
                0 -> curChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            requestGeneration,
                            offset,
                            createdChapter
                        )
                    }
                    if (!installed) return@withLock false
                    callBack?.get()?.upMenuView()
                    var available = false
                    for (page in createdChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                requestGeneration,
                                offset,
                                createdChapter
                            )
                        ) {
                            createdChapter.cancelLayout()
                            return@withLock false
                        }
                        val index = page.index
                        if (!available && page.containPos(durChapterPos)) {
                            if (upContent) {
                                callBack?.get()?.upContent(offset, resetPageOffset)
                            }
                            available = true
                        }
                        if (upContent && isScroll && available &&
                            index > durPageIndex && index <= durPageIndex + 2
                        ) {
                            callBack?.get()?.upContent(offset, false)
                        }
                        callBack?.get()?.onLayoutPageCompleted(index, page)
                    }
                    if (!isChapterLoadSlotCurrent(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            requestGeneration,
                            offset,
                            createdChapter
                        )
                    ) return@withLock false
                    if (upContent) callBack?.get()?.upContent(offset, !available && resetPageOffset)
                    val fromReadAloud = readAloudPendingLoadChapterIndex == chapter.index
                    if (fromReadAloud) {
                        readAloudPendingLoadChapterIndex = -1
                    }
                    curPageChanged(fromReadAloud = fromReadAloud)
                    callBack?.get()?.contentLoadFinish()
                    // R15：当前章排版完成 → 补播冷启动时被吞掉的朗读请求
                    if (chapter.index == durChapterIndex) consumePendingReadAloud()
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        requestGeneration,
                        offset,
                        createdChapter
                    )
                }

                -1 -> prevChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            requestGeneration,
                            offset,
                            createdChapter
                        )
                    }
                    if (!installed) return@withLock false
                    for (page in createdChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                requestGeneration,
                                offset,
                                createdChapter
                            )
                        ) {
                            createdChapter.cancelLayout()
                            return@withLock false
                        }
                    }
                    if (upContent) callBack?.get()?.upContent(offset, resetPageOffset)
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        requestGeneration,
                        offset,
                        createdChapter
                    )
                }

                1 -> nextChapterLoadingLock.withLock {
                    val installed = withContext(Main) {
                        ensureActive()
                        installChapterSlot(
                            book.bookUrl,
                            chapter.index,
                            requestedLayoutKey,
                            requestGeneration,
                            offset,
                            createdChapter
                        )
                    }
                    if (!installed) return@withLock false
                    for (page in createdChapter.layoutChannel) {
                        if (!isChapterLoadSlotCurrent(
                                book.bookUrl,
                                chapter.index,
                                requestedLayoutKey,
                                requestGeneration,
                                offset,
                                createdChapter
                            )
                        ) {
                            createdChapter.cancelLayout()
                            return@withLock false
                        }
                        if (page.index > 1) {
                            continue
                        }
                        if (upContent) callBack?.get()?.upContent(offset, resetPageOffset)
                    }
                    isChapterLoadSlotCurrent(
                        book.bookUrl,
                        chapter.index,
                        requestedLayoutKey,
                        requestGeneration,
                        offset,
                        createdChapter
                    )
                }

                else -> false
            }
            return applied
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("ChapterProvider ERROR", e)
            if (chapter.index == durChapterIndex) {
                showCurrentChapterLoadError(
                    chapter.index,
                    "Layout failed: ${e.localizedMessage ?: e::class.java.simpleName}",
                    e
                )
            } else {
                appCtx.toastOnUi("ChapterProvider ERROR:\n${e.stackTraceStr}")
            }
            return false
        } finally {
            if (!applied) clearIncompleteChapterSlot(chapter.index, textChapter)
        }
    }

    fun invalidateEpubResource(bookUrl: String, chapterIndex: Int, src: String) {
        val currentBook = book ?: return
        if (currentBook.bookUrl != bookUrl || !currentBook.isEpub) return
        launch(Main) {
            val changed = sequenceOf(prevTextChapter, curTextChapter, nextTextChapter)
                .filterNotNull()
                .filter { it.chapter.index == chapterIndex }
                .flatMap { it.pages.asSequence() }
                .filter { it.invalidateEpubResource(src) }
                .any()
            if (changed) {
                callBack?.get()?.upContent(0, false)
            }
        }
    }

    /**
     * 预下载时，章节已完，更新目录
     */
    @Synchronized
    fun upToc() {
        val bookSource = bookSource ?: return
        val book = book ?: return
        if (!book.canUpdate) return
        if (chapterSize - durChapterIndex - 1 >= 3) return
        if (System.currentTimeMillis() - book.lastCheckTime < 600000) return
        book.lastCheckTime = System.currentTimeMillis()
        val oldBook = book.copy()
        WebBook.getChapterList(this, bookSource, book).onSuccess(IO) { cList ->
            ensureActive()
            if (cList.size > chapterSize) {
                val oldChapterList = appDb.bookChapterDao.getChapterList(oldBook.bookUrl)
                // 目录插章/删章/重排后旧下标会指向别章：先按章节地址重锚，再迁移缓存与写库
                reanchorChapterIndex(oldBook.bookUrl, oldChapterList, cList)
                BookHelp.remapContentCache(oldBook, oldChapterList, cList)
                if (oldBook.bookUrl == book.bookUrl) {
                    appDb.bookDao.update(book)
                } else {
                    appDb.bookDao.replace(oldBook, book)
                    BookHelp.updateCacheFolder(oldBook, book)
                }
                appDb.runInTransaction {
                    appDb.bookChapterDao.delByBook(oldBook.bookUrl)
                    appDb.bookChapterDao.insert(*cList.toTypedArray())
                }
                onChapterListUpdated(book, false)
                nextTextChapter ?: loadContent(durChapterIndex + 1)
            }
        }
    }

    fun pageAnim(): Int {
        return book?.getPageAnim() ?: ReadBookConfig.pageAnim
    }

    fun setCharset(charset: String) {
        book?.let {
            it.charset = charset
            callBack?.get()?.loadChapterList(it)
        }
        saveRead(fullUpdate = true)
    }

    // ===== CT-05：翻页进度延迟写盘（800ms 尾延迟合并） =====
    // 目的：连续翻页/滚动时 `saveRead(true)` 原先每页一次写库；合并后同一窗口只写一次。
    // 安全：离页（ReadBookActivity.onPause）、切章（openChapter）必须 flush，确保不留未落盘进度。
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val progressSaver by lazy {
        ProgressSaveCoalescer(
            scheduleAt = { delay, task -> mainHandler.postDelayed(task, delay) },
            write = {
                val pageChanged = pendingPageChanged
                pendingPageChanged = false
                doSaveRead(pageChanged = pageChanged, fullUpdate = false)
            }
        )
    }

    /** CT-05：立即落盘并取消未决写入（离页/切章/切书用） */
    fun flushReadProgress() {
        progressSaver.flush()
    }

    fun saveRead(pageChanged: Boolean = false, fullUpdate: Boolean = false) {
        // 全量更新（切书/设置变更等）必须立即落盘，不能进延迟窗口
        if (fullUpdate) {
            pendingPageChanged = false
            progressSaver.requestImmediate()
            doSaveRead(pageChanged, true)
            return
        }
        pendingPageChanged = pendingPageChanged || pageChanged
        progressSaver.request()
    }

    // 延迟窗口合并期间不携带参数；窗口到期时按「最新字段」落盘，
    // 这里只记录窗口内是否发生过翻页，供 SourceCallBack 的语义区分。
    private var pendingPageChanged = false

    private fun doSaveRead(pageChanged: Boolean = false, fullUpdate: Boolean = false) {
        // 锁内一次取齐「书 + 索引 + 位置 + 书源」：避免与 IO 线程换书交错后写入半新半旧进度
        val snapshot = snapshotProgress() ?: return
        val targetBook = snapshot.book
        val targetChapterIndex = snapshot.chapterIndex
        val targetChapterPos = snapshot.chapterPos
        val targetBookSource = snapshot.bookSource
        val durTime = System.currentTimeMillis()
        val chapterChanged = targetBook.durChapterIndex != targetChapterIndex
        targetBook.lastCheckCount = 0
        targetBook.durChapterIndex = targetChapterIndex
        // 哨兵/脏值不得落库：哨兵沿用原持久化位置，负数归 0（否则同步/其它端会拿到非法 pos）
        targetBook.durChapterPos = when {
            targetChapterPos == PosEndSentinel ->
                targetBook.durChapterPos.takeIf { it != PosEndSentinel }?.coerceAtLeast(0) ?: 0
            else -> targetChapterPos.coerceAtLeast(0)
        }
        targetBook.durChapterTime = durTime
        curTextChapter
            ?.takeIf {
                it.chapter.bookUrl == targetBook.bookUrl &&
                        it.chapter.index == targetChapterIndex
            }
            ?.title
            ?.takeIf(String::isNotBlank)
            ?.let { targetBook.durChapterTitle = it }
        val bookSnapshot = targetBook.copy().also {
            it.infoHtml = targetBook.infoHtml
            it.tocHtml = targetBook.tocHtml
            it.downloadUrls = targetBook.downloadUrls
        }
        executor.execute {
            kotlin.runCatching {
                if (!pageChanged || chapterChanged) {
                    appDb.bookChapterDao.getChapter(
                        bookSnapshot.bookUrl,
                        targetChapterIndex
                    )?.let {
                        bookSnapshot.durChapterTitle = it.getDisplayTitle(
                            ContentProcessor.get(bookSnapshot).getTitleReplaceRules(),
                            bookSnapshot.getUseReplaceRule(),
                            replaceBook = bookSnapshot.toReplaceBook()
                        )
                        SourceCallBack.callBackBook(
                            SourceCallBack.SAVE_READ,
                            targetBookSource,
                            bookSnapshot,
                            it,
                            durTime.toString()
                        )
                    }
                }
                if (fullUpdate) {
                    bookSnapshot.update()
                } else {
                    appDb.bookDao.updateReadProgress(
                        bookUrl = bookSnapshot.bookUrl,
                        lastCheckCount = bookSnapshot.lastCheckCount,
                        durChapterTitle = bookSnapshot.durChapterTitle,
                        durChapterIndex = bookSnapshot.durChapterIndex,
                        durChapterPos = bookSnapshot.durChapterPos,
                        durChapterTime = bookSnapshot.durChapterTime
                    )
                }
                appDb.readRecentBookDao.insert(ReadRecentBook(bookSnapshot.bookUrl, durTime))
                ReadRecordWidgetStore.updateRecentSnapshot(bookSnapshot, durTime)
            }.onFailure {
                AppLog.put("保存书籍阅读进度信息出错\n$it", it)
            }
        }
    }

    /**
     * 预下载
     */
    private fun preDownload() {
        if (book?.isLocal == true) return
        executor.execute {
            if (AppConfig.preDownloadNum < 2) {
                upToc()
                return@execute
            }
            preDownloadTask?.cancel()
            preDownloadTask = launch(IO) {
                // R-SRV-02：统一缓存策略（默认仅在「低电量且未充电」时收敛，升级前行为不变）
                val decision = CachePolicy.shouldRun(CacheKind.NOVEL, CacheEnv.fromContext())
                if (decision is CacheDecision.Deny) {
                    AppLog.put("预下载已跳过：${decision.reason}")
                    return@launch
                }
                //预下载
                launch {
                    val maxChapterIndex =
                        min(durChapterIndex + AppConfig.preDownloadNum, chapterSize)
                    for (i in durChapterIndex.plus(2)..maxChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= 3) continue
                        downloadIndex(i)
                    }
                }
                launch {
                    val minChapterIndex = durChapterIndex - min(5, AppConfig.preDownloadNum)
                    for (i in durChapterIndex.minus(2) downTo minChapterIndex) {
                        if (downloadedChapters.contains(i)) continue
                        if ((downloadFailChapters[i] ?: 0) >= 3) continue
                        downloadIndex(i)
                    }
                }
            }
        }
    }

    fun cancelPreDownloadTask() {
        if (contentLoadFinish) {
            // R-SK26-01：只取消预下载调度。当前章的正文加载也跑在 downloadScope 里
            // （loadContent → download），这里再 cancelChildren() 会把正在加载的章节一起杀掉。
            // 在途的单章下载属于 CacheBook，写完缓存自然结束，数量受 preDownloadNum 限制。
            preDownloadTask?.cancel()
        }
    }

    /**
     * 目录刷新后按章节地址重锚当前进度索引（防插章/删章后同下标指向别章）。
     *
     * 仅当本单例正在读 [bookUrl] 且锚点在 [newChapters] 中唯一命中时生效；否则返回 null 不做修改。
     * 锚点优先取已加载当前章地址（[curTextChapter]），未加载时回退旧表同下标章地址。
     * 命中后清空章节槽：prev/cur/next 仍按旧表装载，必须交由后续 loadContent 按新索引重载。
     *
     * @return 重锚后的新索引；未变化或无法判定返回 null
     */
    @Synchronized
    fun reanchorChapterIndex(
        bookUrl: String,
        oldChapters: List<BookChapter>,
        newChapters: List<BookChapter>
    ): Int? {
        val currentBook = book ?: return null
        if (currentBook.bookUrl != bookUrl) return null
        val oldIndex = durChapterIndex
        val newIndex = TocProgressAnchor.remapIndex(
            oldIndex,
            curTextChapter?.chapter?.url,
            oldChapters,
            newChapters
        ) ?: return null
        if (newIndex == oldIndex) return null
        durChapterIndex = newIndex
        currentBook.durChapterIndex = newIndex
        newChapters.getOrNull(newIndex)?.title?.takeIf { it.isNotBlank() }?.let {
            currentBook.durChapterTitle = it
        }
        clearTextChapter()
        return newIndex
    }

    fun onChapterListUpdated(newBook: Book, loadContent: Boolean = true) {
        if (newBook.isSameNameAuthor(book)) {
            book = newBook
            chapterSize = newBook.totalChapterNum
            simulatedChapterSize = newBook.simulatedTotalChapterNum()
            if (simulatedChapterSize > 0 && durChapterIndex > simulatedChapterSize - 1) {
                durChapterIndex = simulatedChapterSize - 1
            }
            // 目录更新可能插章/换章 URL/重排：与 resetData 同口径清排版缓存与在途任务，
            // 否则同号章节会命中旧正文，旧 token 也会被判为"当前"而回写。
            cancelAllChapterLoadingJobs()
            synchronized(this) {
                loadingChapters.clear()
                chapterLoadingLayoutKeys.clear()
                chapterLoadGenerations.clear()
                chapterLayoutKeys.clear()
                reanchoredChapterKeys.clear()
                // 目录整体平移后旧索引失效：不清会让新书同号章节被误判「已下载/已失败」
                downloadedChapters.clear()
                downloadFailChapters.clear()
            }
            // 划线索引会整体平移，必须按锚重定位后再渲染
            loadHighlights(newBook)
            callBack?.get()?.upMenuView()
            if (callBack == null) {
                clearTextChapter()
            } else if (loadContent) {
                loadContent(true)
            } else if (curTextChapter?.isCompleted != true) {
                // 目录刷新（upToc 路径 loadContent=false）取消了在途排版且清空了排版缓存；
                // 若当前章尚未完成，必须补发一次加载，否则本章停在未完成态（白屏/加载层常驻）。
                loadContent(
                    durChapterIndex,
                    upContent = true,
                    resetPageOffset = false,
                    forceReload = true
                )
            }
        }
    }

    private fun clearExpiredChapterLoadingJob(clearAll: Boolean = false) {
        for ((index, loadJob) in chapterLoadingJobs.entries.toList()) {
            if (clearAll || index !in durChapterIndex - 1..durChapterIndex + 1) {
                if (chapterLoadingJobs.remove(index, loadJob)) {
                    kotlin.runCatching { loadJob.job.cancel() }
                }
            }
        }
        for ((index, generation) in chapterLoadGenerations.entries.toList()) {
            if (clearAll || index !in durChapterIndex - 1..durChapterIndex + 1) {
                cancelChapterLoading(index, generation)
            }
        }
    }

    /**
     * 注册回调
     */
    fun register(cb: CallBack) {
        callBack?.get()?.notifyBookChanged()
        callBack = WeakReference(cb)
    }

    /**
     * 取消注册回调
     */
    fun unregister(cb: CallBack): Boolean {
        if (callBack?.get() !== cb) return false
        callBack = null
        releaseAndCancel()
        return true
    }

    private fun releaseAndCancel() {
        msg = null
        preDownloadTask?.cancel()
        downloadScope.coroutineContext.cancelChildren()
        coroutineContext.cancelChildren()
        ImageProvider.clear()
        clearExpiredChapterLoadingJob(true)
        if (!CacheBookService.isRun) {
            CacheBook.close()
        }
    }

    interface CallBack : LayoutProgressListener {
        fun upMenuView()

        fun loadChapterList(book: Book)

        fun upContent(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        suspend fun upContentAwait(
            relativePosition: Int = 0,
            resetPageOffset: Boolean = true,
            success: (() -> Unit)? = null
        )

        fun pageChanged()

        fun contentLoadFinish()

        fun upPageAnim(upRecorder: Boolean = false)

        fun notifyBookChanged()

        fun sureNewProgress(progress: BookProgress)

        fun cancelSelect()
    }

}

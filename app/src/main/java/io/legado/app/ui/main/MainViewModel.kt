package io.legado.app.ui.main

import android.app.Application
import android.os.Build
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.RecyclerView.RecycledViewPool
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookUpdateInfo
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.DefaultData
import io.legado.app.help.book.AutoFollowCacheBudget
import io.legado.app.help.book.AutoFollowCachePolicy
import io.legado.app.help.book.AutoFollowWindow
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.addType
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.book.isUpError
import io.legado.app.help.book.removeType
import io.legado.app.help.book.sync
import io.legado.app.help.config.AppConfig
import io.legado.app.help.memory.FairMemoryGate
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.CacheBookService
import io.legado.app.service.kernel.BookKernel
import io.legado.app.utils.onEachParallelSafe
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.collections.forEach
import kotlin.math.min
import io.legado.app.model.RuleUpdate
import io.legado.app.model.SourceCallBack

class MainViewModel(application: Application) : BaseViewModel(application) {
    private var threadCount = AppConfig.threadCount
    private var poolSize = min(threadCount, AppConst.MAX_THREAD)
    private var upTocPool = Executors.newFixedThreadPool(poolSize).asCoroutineDispatcher()
    /**
     * 待更新目录队列。并发口径：入队/取消在 @Synchronized 方法内，而 `startUpTocJob` 的
     * flow 协程（upTocPool 线程）用 `poll()` 取队首、`onCompletion` 判空、`postUpBooksLiveData`
     * 读 size —— 这些路径**不持锁**。原 `LinkedList` 非线程安全，并发 add/poll 可能丢节点/损坏链
     *（表现为「部分书永远不更新」甚至 NPE），故改为无锁并发队列（FIFO 语义不变）。
     */
    private val waitUpTocBooks = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val onUpTocBooks = ConcurrentHashMap.newKeySet<String>()
    private val eventListenerSource = ConcurrentHashMap<BookSource, Boolean>()
    val onUpBooksLiveData = MutableLiveData<Int>()
    private var upTocJob: Job? = null

    /**
     * upToc 更新队列空闲可观测状态（bookshelf-refresh-and-title-fix 1.1）：
     * true = upTocJob 已排空，书架下拉刷新以 `first { it }` 事件驱动复位转圈。
     * 置位时机：startUpTocJob 入口置 false；onCompletion 排空处置
     * `waitUpTocBooks.isEmpty()`（AD-02 竞态：队列非空重启前保持 false，不虚假放行）。
     */
    private val _upTocIdle = MutableStateFlow(true)
    val upTocIdle: StateFlow<Boolean> = _upTocIdle.asStateFlow()

    /**
     * F5（优化 5，2026-09-21）：书架「更新目录」页内任务条进度。
     *
     * 会话由**用户发起的** [upToc]（书架菜单「更新目录」/ 下拉刷新）开启，`null` = 无会话
     * （页内条零占位）。`total` 随队列补货单调不减，`newChapters` 只统计本次会话内
     * 目录章节数真的变多的书；`running=false` 为结束态（完成或已取消）。
     */
    data class UpTocProgress(
        val total: Int = 0,
        val done: Int = 0,
        val newChapters: Int = 0,
        val running: Boolean = true,
        val cancelled: Boolean = false,
    )

    private val _upTocProgress = MutableStateFlow<UpTocProgress?>(null)
    val upTocProgress: StateFlow<UpTocProgress?> = _upTocProgress.asStateFlow()
    private var cacheBookJob: Job? = null
    val booksListRecycledViewPool = RecycledViewPool().apply {
        setMaxRecycledViews(0, 30)
    }
    val booksGridRecycledViewPool = RecycledViewPool().apply {
        setMaxRecycledViews(0, 100)
    }
    var callback: CallBack? = null
    fun setActivityCallback(callback: CallBack) {
        this.callback = callback
    }

    init {
        // R 批 Q7（2026-09-26）：临时书改**身份化清理**——保留有阅读身份记录（readRecentBooks）的临时书，
        // 避免把「从搜索结果直接读过」的书的进度与最近在读记录一并清掉（原 deleteNotShelfBook 全删）。
        deleteTempByIdentity()
    }

    override fun onCleared() {
        super.onCleared()
        upTocPool.close()
    }

    fun upPool() {
        threadCount = AppConfig.threadCount
        if (upTocJob?.isActive == true || cacheBookJob?.isActive == true) {
            return
        }
        val newPoolSize = min(threadCount, AppConst.MAX_THREAD)
        if (poolSize == newPoolSize) {
            return
        }
        poolSize = newPoolSize
        upTocPool.close()
        upTocPool = Executors.newFixedThreadPool(poolSize).asCoroutineDispatcher()
    }

    fun isUpdate(bookUrl: String): Boolean {
        return onUpTocBooks.contains(bookUrl)
    }

    fun upAllBookToc() {
        execute {
            addUpdateInfosToWaitUp(appDb.bookDao.updateBookInfos, AppConfig.onlyUpdateRead)
        }
    }

    fun ruleSubsUp() {
        execute {
            // T1-15：先把历史 interval=0 的自动订阅一次性归一化（否则「0=仅手动」会让它们永不再更新）
            RuleUpdate.normalizeAutoUpdateInterval()
            val ruleSubs = appDb.ruleSubDao.all
            for (ruleSub in ruleSubs) {
                if (ruleSub.autoUpdate) {
                    val checkResult = RuleUpdate.cacheSource(ruleSub)
                    if(checkResult) {
                        callback?.openImportUi(ruleSub.type, ruleSub.url)
                    }
                }
            }
        }
    }

    fun upToc(books: List<Book>, onlyUpdateRead: Boolean) {
        // 修复（刷新转圈秒收圈竞态）：execute 异步入队，复位协程可能先读到 upTocIdle 初始 true
        // → 入队前同步置 false，保证复位协程等待真实排空信号
        _upTocIdle.value = false
        // F5：确有可更新书籍且当前无进行中会话时才开启页内任务条（避免「正在更新 0 本」空闪，
        // 也避免重复触发把已完成计数清零）
        if (_upTocProgress.value?.running != true && books.any { !it.isLocal && it.canUpdate }) {
            _upTocProgress.value = UpTocProgress()
        }
        execute(context = upTocPool) {
            books.filter {
                !it.isLocal && it.canUpdate
            }.let {
                addToWaitUp(it, onlyUpdateRead)
            }
        }
    }

    @Synchronized
    private fun addToWaitUp(books: List<Book>, onlyUpdateRead: Boolean) {
        books.forEach { book ->
            if (onlyUpdateRead && book.getUnreadChapterNum() > 0) return@forEach
            if (!waitUpTocBooks.contains(book.bookUrl) && !onUpTocBooks.contains(book.bookUrl)) {
                waitUpTocBooks.add(book.bookUrl)
            }
        }
        if (upTocJob == null) {
            startUpTocJob()
        }
    }

    @Synchronized
    private fun addUpdateInfosToWaitUp(books: List<BookUpdateInfo>, onlyUpdateRead: Boolean) {
        books.forEach { book ->
            if (book.isLocal) return@forEach
            if (onlyUpdateRead && book.getUnreadChapterNum() > 0) return@forEach
            if (!waitUpTocBooks.contains(book.bookUrl) && !onUpTocBooks.contains(book.bookUrl)) {
                waitUpTocBooks.add(book.bookUrl)
            }
        }
        if (upTocJob == null) {
            startUpTocJob()
        }
    }

    private fun startUpTocJob() {
        upPool()
        postUpBooksLiveData()
        syncUpTocProgress()
        _upTocIdle.value = false
        upTocJob = viewModelScope.launch(upTocPool) {
            flow {
                while (true) {
                    // W3-4.3（R-NS-02）：CRITICAL 时暂停整条书架更新队列（队列保留，恢复后继续）
                    val plan = FairMemoryGate.plan()
                    FairMemoryGate.logIfChanged("upToc", plan)
                    if (FairMemoryGate.isAllBackgroundPaused(plan)) {
                        delay(1000)
                        continue
                    }
                    emit(waitUpTocBooks.poll() ?: break)
                }
            }.onEachParallelSafe(threadCount) {
                onUpTocBooks.add(it)
                postEvent(EventBus.UP_BOOKSHELF, it)
                // Safe 版：单项失败仍 emit ⇒ 下方 onEach 必做清理与进度同步，
                // 否则该 url 会永久滞留 onUpTocBooks（isUpdate 恒真、自动缓存不再启动）
                kotlin.runCatching { updateToc(it) }
                    .onFailure { e -> AppLog.put("更新目录出错\n${e.localizedMessage}", e) }
            }.onEach {
                onUpTocBooks.remove(it)
                postEvent(EventBus.UP_BOOKSHELF, it)
                postUpBooksLiveData()
                syncUpTocProgress(1)
            }.onCompletion {
                upTocJob = null
                // 队列排空判定与重启判定同源：非空重启前保持 false，防虚假空闲信号
                _upTocIdle.value = waitUpTocBooks.isEmpty()
                if (waitUpTocBooks.isNotEmpty()) {
                    startUpTocJob()
                } else {
                    // F5：排空即落地页内任务条结束态（保留计数，稍后自动消退）
                    finishUpTocProgress()
                }
                if (it == null && cacheBookJob == null && !CacheBookService.isRun) {
                    //所有目录更新完再开始缓存章节
                    cacheBook()
                }
            }.catch {
                AppLog.put("更新目录出错\n${it.localizedMessage}", it)
            }.collect()
        }
    }

    private suspend fun updateToc(bookUrl: String) {
        val book = appDb.bookDao.getBook(bookUrl) ?: return
        val source = appDb.bookSourceDao.getBookSource(book.origin)
        if (source == null) {
            if (!book.isUpError) {
                book.addType(BookType.updateError)
                appDb.bookDao.update(book)
            }
            return
        }
        if (source.eventListener) {
            // 使用 putIfAbsent 确保只添加一次
            if (eventListenerSource.putIfAbsent(source, true) == null) {
                // 通知监听事件的书源，书架刷新开始
                SourceCallBack.callBackSource(viewModelScope, SourceCallBack.START_SHELF_REFRESH, source)
            }
        }
        kotlin.runCatching {
            val oldBook = book.copy()
            if (book.tocUrl.isBlank()) {
                WebBook.getBookInfoAwait(source, book)
            } else {
                WebBook.runPreUpdateJs(source, book)
            }
            val toc = WebBook.getChapterListAwait(source, book).getOrThrow()
            // 批更新期间用户可能已删除该书：立即中止——否则 book.sync 的非空断言会 NPE，
            // 且后续 delByBook/insert 会给已删书籍写入孤儿章节
            if (!BookKernel.bookExists(bookUrl)) {
                AppLog.put("${book.name} 更新目录中止：书籍已被删除")
                return
            }
            book.sync(oldBook)
            // W4-5.3：追更前置条件「更新前已有正文缓存」必须在 addDownload 之前取（后者会建目录）
            val hadCacheBefore = BookHelp.hasAnyCachedContent(book)
            // F5：目录章节数真的变多 = 本书有新章（仅书架任务条会话进行中累计，其他更新路径不统计）
            if (book.totalChapterNum > oldBook.totalChapterNum) {
                markUpTocNewChapter()
            }
            book.removeType(BookType.updateError)
            // 插章/删章后旧下标会指向别章：先重锚（仅当本机正在读该书时生效），再写库
            val oldChapters = BookKernel.chapterList(bookUrl)
            ReadBook.reanchorChapterIndex(bookUrl, oldChapters, toc)?.let { newIndex ->
                book.durChapterIndex = newIndex
                toc.getOrNull(newIndex)?.title
                    ?.takeIf { it.isNotBlank() }
                    ?.let { book.durChapterTitle = it }
            }
            if (book.bookUrl == bookUrl) {
                appDb.bookDao.update(book)
            } else {
                appDb.bookDao.replace(oldBook, book)
                BookHelp.updateCacheFolder(oldBook, book)
            }
            appDb.bookChapterDao.delByBook(bookUrl)
            appDb.bookChapterDao.insert(*toc.toTypedArray())
            ReadBook.onChapterListUpdated(book)
            // N-05（R5）：仅当目录确有更新（新章）时才做预下载缓存，避免每次目录刷新重复缓存。
            // `latestChapterTime` 只在章节数增长时更新（BookChapterList.updateBookTocInfo），
            // 与持久化的 `totalChapterNum` 共同作为跨会话更新代次（旧值来自 DB 的 oldBook），
            // 无需额外 autoCacheMark 表/配置；手动缓存走 CacheBookService，不受此处门控影响。
            val tocUpdated = isTocUpdatedForAutoCache(
                oldTotal = oldBook.totalChapterNum,
                newTotal = book.totalChapterNum,
                oldLatestChapterTime = oldBook.latestChapterTime,
                newLatestChapterTime = book.latestChapterTime,
            )
            // 预缓存自愈（回归修复）：原实现只在「有新章」时投预缓存，导致用户清缓存/缓存被
            // 逐出/跳读后不再补投，阅读时常撞到未缓存章等加载。无新章但整书无任何缓存时也投一次
            // （CacheBook 内部会跳过已缓存章，重复投递代价很低）。
            if (tocUpdated || !hadCacheBefore) {
                addDownload(source, book)
            }
            // W4-5.3（R-NS-23）：新章自动追更缓存（单轮 ≤10 章、日上限 200，只缓存新增章节）
            autoFollowCachePlan(
                book = book,
                oldTotal = oldBook.totalChapterNum,
                hadCacheBefore = hadCacheBefore,
                dailyBudgetLeft = AutoFollowCacheBudget.remaining()
            )?.let { plan ->
                AutoFollowCacheBudget.record(plan.count)
                CacheBook.getOrCreate(source, book).addDownload(plan.startIndex, plan.endIndex)
            }
        }.onFailure {
            currentCoroutineContext().ensureActive()
            AppLog.put("${book.name} 更新目录失败\n${it.localizedMessage}", it)
            //这里可能因为时间太长书籍信息已经更改,所以重新获取
            appDb.bookDao.getBook(book.bookUrl)?.let { book ->
                book.addType(BookType.updateError)
                appDb.bookDao.update(book)
            }
        }
    }

    /**
     * F5：同步页内任务条进度。
     * @param doneDelta 本次完成的书籍数（排队入口传 0，仅刷新 total）
     * total 取「已完成 + 当前队列在途」与会话已有 total 的较大值 ⇒ 队列中途补货时不会倒退。
     */
    @Synchronized
    private fun syncUpTocProgress(doneDelta: Int = 0) {
        val session = _upTocProgress.value ?: return
        val done = session.done + doneDelta
        val total = maxOf(session.total, done + waitUpTocBooks.size + onUpTocBooks.size)
        if (done != session.done || total != session.total) {
            _upTocProgress.value = session.copy(done = done, total = total)
        }
    }

    /** F5：累计「有新章」书籍数（仅会话进行中生效，其他更新路径无会话不统计） */
    @Synchronized
    private fun markUpTocNewChapter() {
        val session = _upTocProgress.value ?: return
        if (!session.running) return
        _upTocProgress.value = session.copy(newChapters = session.newChapters + 1)
    }

    /**
     * F5：任务落地——保留最终计数供页内任务条展示结果态，[UP_TOC_RESULT_HOLD_MS] 后清理会话
     * （页内条自动消退）。已落地（running=false）时幂等返回，保证取消态不被完成态覆盖。
     */
    private fun finishUpTocProgress(cancelled: Boolean = false) {
        val session = _upTocProgress.value ?: return
        if (!session.running) return
        val finalized = session.copy(running = false, cancelled = cancelled)
        _upTocProgress.value = finalized
        viewModelScope.launch {
            delay(UP_TOC_RESULT_HOLD_MS)
            // 期间若已开启新会话（对象不同）则不清除
            if (_upTocProgress.value == finalized) {
                _upTocProgress.value = null
            }
        }
    }

    /**
     * F5：取消书架目录更新（页内任务条「取消」）。语义对齐 AD-09：停止发起新请求，
     * 已完成结果保留不回滚（计数落在结束态文案「已取消（N/M 本已完成）」）。
     */
    fun cancelUpToc() {
        val session = _upTocProgress.value ?: return
        if (!session.running) return
        synchronized(this) { waitUpTocBooks.clear() }
        finishUpTocProgress(cancelled = true)
        upTocJob?.cancel()
        onUpTocBooks.clear()
        _upTocIdle.value = true
    }

    fun postUpBooksLiveData(reset: Boolean = false) {
        if (AppConfig.showWaitUpCount) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                onUpBooksLiveData.postValue(waitUpTocBooks.size + onUpTocBooks.size)
            } else {
                var count = 0
                onUpTocBooks.forEach { _ -> count++ }
                onUpBooksLiveData.postValue(waitUpTocBooks.size + count)
            }
        } else if (reset) {
            onUpBooksLiveData.postValue(0)
        }
    }

    @Synchronized
    private fun addDownload(source: BookSource, book: Book) {
        if (AppConfig.preDownloadNum == 0) return
        // T1-02：只有在线文本需要正文缓存；音频/视频/图片/网页/归档书的「正文」是列表页或占位，
        // 入队只会白耗流量与磁盘（阅读页按需加载不受影响）
        if (!book.isOnLineTxt) return
        val endIndex = min(
            book.totalChapterNum - 1,
            book.durChapterIndex.plus(AppConfig.preDownloadNum)
        )
        val cacheBook = CacheBook.getOrCreate(source, book)
        cacheBook.addDownload(book.durChapterIndex, endIndex)
    }

    /**
     * 缓存书籍
     */
    private fun cacheBook() {
        //开始缓存前，通知监听事件的书源，书架刷新已完成
        eventListenerSource.toList().forEach {
            SourceCallBack.callBackSource(viewModelScope, SourceCallBack.END_SHELF_REFRESH, it.first)
        }
        eventListenerSource.clear()
        if (AppConfig.preDownloadNum == 0) return
        cacheBookJob?.cancel()
        cacheBookJob = viewModelScope.launch(upTocPool) {
            launch {
                while (isActive && CacheBook.isRun) {
                    val isOnUpTocBooksEmpty = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        onUpTocBooks.isEmpty()
                    } else {
                        var isEmpty = true
                        onUpTocBooks.forEach { _ ->
                            isEmpty = false
                            return@forEach
                        }
                        isEmpty
                    }
                    //有目录更新是不缓存,优先更新目录,现在更多网站限制并发
                    CacheBook.setWorkingState(waitUpTocBooks.isEmpty() && isOnUpTocBooksEmpty)
                    delay(1000)
                }
            }
            CacheBook.startProcessJob(upTocPool)
        }
    }

    fun postLoad() {
        execute {
            if (appDb.httpTTSDao.count == 0) {
                DefaultData.httpTTS.let {
                    appDb.httpTTSDao.insert(*it.toTypedArray())
                }
            }
        }
    }

    fun restoreWebDav(name: String) {
        execute {
            AppCloudStorage.restore(name)
        }
    }

    /** 临时书清理（R 批 Q7）：DAO 侧已改为身份化口径，此处只负责切 IO 线程执行。 */
    private fun deleteTempByIdentity() {
        execute {
            appDb.bookDao.deleteTempByIdentity()
        }
    }

    private companion object {
        /** F5：更新目录结束态在页内任务条上的停留时长（到时自动消退，避免常驻占位） */
        const val UP_TOC_RESULT_HOLD_MS = 5000L
    }

    interface CallBack {
        fun openImportUi(type: Int, source: String)
    }

}

/**
 * N-05（R5）：目录是否确有更新，决定是否触发自动预下载缓存。
 *
 * 判定口径：章节总数变化 **或** 最新章更新时间变化即视为「已更新」。
 * `latestChapterTime` 在现有链路中仅在章节数增长时才刷新（`BookChapterList.updateBookTocInfo`），
 * 与持久化的 `totalChapterNum` 共同构成跨会话更新代次，故无需另存标记。
 */
internal fun isTocUpdatedForAutoCache(
    oldTotal: Int,
    newTotal: Int,
    oldLatestChapterTime: Long,
    newLatestChapterTime: Long,
): Boolean = newTotal != oldTotal || newLatestChapterTime != oldLatestChapterTime

/**
 * W4-5.3（R-NS-23）：自动追更缓存的落点判定（抽成纯函数便于 JVM 单测）。
 *
 * 「读过」= 阅读进度已推进，或本就留有正文缓存（两者皆无 ⇒ 用户从未读过，不打扰）。
 */
internal fun autoFollowCachePlan(
    book: Book,
    oldTotal: Int,
    hadCacheBefore: Boolean,
    dailyBudgetLeft: Int,
    nowMs: Long = System.currentTimeMillis()
): AutoFollowCachePolicy.Plan? {
    val raw = AutoFollowCachePolicy.plan(
        isOnlineText = book.isOnLineTxt,
        hasRead = book.durChapterIndex > 0 || hadCacheBefore,
        hasCachedBefore = hadCacheBefore,
        oldTotal = oldTotal,
        newTotal = book.totalChapterNum,
        dailyBudgetLeft = dailyBudgetLeft
    ) ?: return null
    // CT-15：时效窗口 + 就近窗口（只补最近 N 章）
    return AutoFollowWindow.apply(raw, book.latestChapterTime, nowMs)
}

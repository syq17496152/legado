package io.legado.app.model

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ReadRecord
import io.legado.app.help.AppWebDav
import io.legado.app.help.storage.ProgressSyncPolicy
import io.legado.app.help.ConcurrentRateLimiter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.cache.CacheDecision
import io.legado.app.help.cache.CacheEnv
import io.legado.app.help.cache.CacheKind
import io.legado.app.help.cache.CachePolicy
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isSameNameAuthor
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.globalExecutor
import io.legado.app.help.image.ImageUrlExtractor
import io.legado.app.model.manga.MangaSourceFiller
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.book.manga.entities.BaseMangaPage
import io.legado.app.ui.book.manga.entities.MangaChapter
import io.legado.app.ui.book.manga.entities.MangaContent
import io.legado.app.ui.book.manga.entities.MangaPage
import io.legado.app.ui.book.manga.entities.ReaderLoading
import io.legado.app.utils.mapIndexed
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlin.math.min

@Suppress("MemberVisibilityCanBePrivate")
object ReadManga : CoroutineScope by MainScope() {
    var inBookshelf = false
    var book: Book? = null
    val executor = globalExecutor
    var durChapterIndex = 0 //章节位置
    var chapterSize = 0//总章节
    var durChapterPos = 0
    var chapterChanged = false
    var prevMangaChapter: MangaChapter? = null
    var curMangaChapter: MangaChapter? = null
    var nextMangaChapter: MangaChapter? = null
    var bookSource: BookSource? = null
    var readStartTime: Long = System.currentTimeMillis()
    private val readRecord = ReadRecord()
    private val loadingChapters = arrayListOf<Int>()
    var simulatedChapterSize = 0
    var mCallback: Callback? = null
    var preDownloadTask: Job? = null
    // 与 ReadBook 同口径：预下载协程与下载回调跨线程写 ⇒ 必须用并发容器
    val downloadedChapters: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    val downloadFailChapters: MutableMap<Int, Int> = ConcurrentHashMap()
    val downloadScope = CoroutineScope(SupervisorJob() + IO)
    val preDownloadSemaphore = Semaphore(2)
    var rateLimiter = ConcurrentRateLimiter(null)
    val mangaContents get() = buildMangaContent()
    val hasNextChapter get() = durChapterIndex < simulatedChapterSize - 1

    fun resetData(book: Book) {
        ReadManga.book = book
        readRecord.bookName = book.name
        readRecord.readTime = appDb.readRecordDao.getReadTime(book.name) ?: 0
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        durChapterIndex = book.durChapterIndex
        durChapterPos = book.durChapterPos
        clearMangaChapter()
        upWebBook(book)
        synchronized(this) {
            loadingChapters.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    fun upData(book: Book) {
        ReadManga.book = book
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }

        if (durChapterIndex != book.durChapterIndex) {
            durChapterIndex = book.durChapterIndex
            durChapterPos = book.durChapterPos
            clearMangaChapter()
        }
        upWebBook(book)
        synchronized(this) {
            loadingChapters.clear()
            downloadedChapters.clear()
            downloadFailChapters.clear()
        }
    }

    fun upWebBook(book: Book) {
        appDb.bookSourceDao.getBookSource(book.origin)?.let {
            bookSource = it
            rateLimiter = ConcurrentRateLimiter(it)
        } ?: let {
            bookSource = null
        }
    }

    fun clearMangaChapter() {
        prevMangaChapter = null
        curMangaChapter = null
        nextMangaChapter = null
    }

    //每次切换章节更新阅读记录
    fun upReadTime() {
        executor.execute {
            if (!AppConfig.enableReadRecord) {
                return@execute
            }
            readRecord.readTime = readRecord.readTime + System.currentTimeMillis() - readStartTime
            readStartTime = System.currentTimeMillis()
            readRecord.lastRead = System.currentTimeMillis()
            appDb.readRecordDao.insert(readRecord)
        }
    }

    @Synchronized
    private fun addLoading(index: Int): Boolean {
        if (loadingChapters.contains(index)) return false
        loadingChapters.add(index)
        return true
    }

    @Synchronized
    fun removeLoading(index: Int) {
        loadingChapters.remove(index)
    }

    fun loadContent() {
        clearMangaChapter()
        loadContent(durChapterIndex)
        loadContent(durChapterIndex + 1)
        loadContent(durChapterIndex - 1)
    }

    fun loadOrUpContent() {
        if (curMangaChapter == null) {
            loadContent(durChapterIndex)
        } else {
            mCallback?.upContent()
        }
        if (nextMangaChapter == null) {
            loadContent(durChapterIndex + 1)
        }
        if (prevMangaChapter == null) {
            loadContent(durChapterIndex - 1)
        }
    }

    private fun loadContent(index: Int) {
        Coroutine.async {
            val book = book!!
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: return@async
            if (addLoading(index)) {
                BookHelp.getContent(book, chapter)?.let {
                    contentLoadFinish(chapter, it)
                } ?: run {
                    download(downloadScope, chapter)
                }
            }
        }.onError {
            AppLog.put("加载正文出错\n${it.localizedMessage}")
        }
    }

    /**
     * 内容加载完成
     */
    suspend fun contentLoadFinish(
        chapter: BookChapter,
        content: String?,
        errorMsg: String = "加载内容失败",
        canceled: Boolean = false
    ) {
        // 切书竞态：异步取正文期间用户已换书 ⇒ 旧书章节不得写入新书
        // （下面只校验「下标在当前章 ±1」，两本书都停在相近下标时会串页）
        if (isCrossBookChapter(chapter.bookUrl, book?.bookUrl)) {
            AppLog.putDebug("丢弃切书后迟到的漫画正文 index=${chapter.index}")
            return
        }
        removeLoading(chapter.index)
        if (canceled || chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            return
        }
        when (val offset = chapter.index - durChapterIndex) {
            0 -> {
                // M-01：当前源内容为空 / 解析 0 图时，尝试跨源补齐（失败保持原提示）
                val filled = if (content == null || (content.isEmpty() && !chapter.isVolume)) {
                    fillFromOtherSource(chapter)
                } else {
                    null
                }
                val effective = filled ?: content
                if (effective == null) {
                    mCallback?.loadFail(errorMsg)
                    return
                }
                if (effective.isEmpty() && !chapter.isVolume) {
                    mCallback?.loadFail("正文内容为空")
                    return
                }
                var mangaChapter = getManageChapter(chapter, effective)
                if (mangaChapter.imageCount == 0 && !chapter.isVolume && filled == null) {
                    // 当前源解析 0 图 ⇒ 再尝试一次跨源补齐
                    val retry = fillFromOtherSource(chapter)
                    if (retry != null) {
                        val filledChapter = getManageChapter(chapter, retry)
                        if (filledChapter.imageCount > 0) {
                            mangaChapter = filledChapter
                        }
                    }
                }
                if (mangaChapter.imageCount == 0 && !chapter.isVolume) {
                    mCallback?.loadFail("正文没有图片")
                    return
                }
                curMangaChapter = mangaChapter
                mCallback?.upContent()
            }

            -1, 1 -> {
                if (content == null || (!chapter.isVolume && content.isEmpty())) {
                    return
                }
                val mangaChapter = getManageChapter(chapter, content)
                if (mangaChapter.imageCount == 0 && !chapter.isVolume) {
                    return
                }

                when (offset) {
                    -1 -> prevMangaChapter = mangaChapter
                    1 -> nextMangaChapter = mangaChapter
                }

                mCallback?.upContent()
            }
        }
    }

    private fun buildMangaContent(): MangaContent {
        val items = arrayListOf<BaseMangaPage>()
        var pos = 0
        var curFinish = false
        var nextFinish = false
        prevMangaChapter?.let {
            pos += it.pages.size
            items.addAll(it.pages)
        }
        curMangaChapter?.let {
            curFinish = true
            items.addAll(it.pages)
            durChapterPos = if (it.imageCount > 0) {
                durChapterPos.coerceIn(0, it.imageCount - 1)
            } else {
                0
            }
            pos += durChapterPos
            if (!AppConfig.hideMangaTitle && it.imageCount > 0) {
                pos++
            }
        }
        nextMangaChapter?.let {
            nextFinish = true
            items.addAll(it.pages)
        }
        return MangaContent(pos, items, curFinish, nextFinish)
    }

    /**
     * 加载下一章
     */
    fun moveToNextChapter(toFirst: Boolean = false): Boolean {
        if (durChapterIndex < simulatedChapterSize - 1) {
            if (toFirst) {
                mCallback?.showLoading()
                durChapterPos = 0
            }
            durChapterIndex++
            prevMangaChapter = curMangaChapter
            curMangaChapter = nextMangaChapter
            nextMangaChapter = null
            if (curMangaChapter == null) {
                mCallback?.startLoad()
                loadContent(durChapterIndex)
            } else {
                mCallback?.upContent()
            }
            loadContent(durChapterIndex + 1)
            saveRead()
            AppLog.putDebug("moveToNextChapter-curPageChanged()")
            curPageChanged()
            return true
        } else {
            AppLog.putDebug("跳转下一章失败,没有下一章")
            return false
        }
    }

    fun moveToPrevChapter(toFirst: Boolean = false): Boolean {
        if (durChapterIndex > 0) {
            if (toFirst) {
                mCallback?.showLoading()
                durChapterPos = 0
            }
            durChapterIndex--
            nextMangaChapter = curMangaChapter
            curMangaChapter = prevMangaChapter
            prevMangaChapter = null
            if (curMangaChapter == null) {
                loadContent(durChapterIndex)
            } else {
                mCallback?.upContent()
            }
            loadContent(durChapterIndex - 1)
            saveRead()
            // 与 moveToNextChapter 对齐：回上一章同样要结算阅读时长并重算预下载范围，
            // 否则回退后后续章节永不预取（继续下滑时每页都等网络）。
            curPageChanged()
            return true
        }
        return false
    }

    fun curPageChanged() {
        upReadTime()
        preDownload()
    }

    fun saveRead(pageChanged: Boolean = false) {
        executor.execute {
            kotlin.runCatching {
                val book = book ?: return@execute
                book.lastCheckCount = 0
                book.durChapterTime = System.currentTimeMillis()
                val chapterChanged = book.durChapterIndex != durChapterIndex
                book.durChapterIndex = durChapterIndex
                book.durChapterPos = durChapterPos
                if (!pageChanged || chapterChanged) {
                    appDb.bookChapterDao.getChapter(book.bookUrl, durChapterIndex)?.let {
                        book.durChapterTitle = it.getDisplayTitle(
                            ContentProcessor.get(book).getTitleReplaceRules(),
                            book.getUseReplaceRule(),
                            replaceBook = book.toReplaceBook()
                        )
                    }
                }
                appDb.bookDao.update(book)
            }.onFailure {
                AppLog.put("保存漫画阅读进度信息出错\n$it", it)
            }
        }
    }

    private fun downloadNetworkContent(
        bookSource: BookSource,
        scope: CoroutineScope,
        chapter: BookChapter,
        book: Book,
        semaphore: Semaphore?,
        success: suspend (String) -> Unit = {},
        error: suspend () -> Unit = {},
        cancel: suspend () -> Unit = {},
    ) {
        WebBook.getContent(
            scope,
            bookSource,
            book,
            chapter,
            start = CoroutineStart.LAZY,
            executeContext = IO,
            semaphore = semaphore
        ).onSuccess { content ->
            success.invoke(content)
        }.onError {
            error.invoke()
        }.onCancel {
            cancel.invoke()
        }.start()
    }

    private fun preDownload() {
        if (book?.isLocal == true) return
        executor.execute {
            if (AppConfig.preDownloadNum < 2) {
                upToc()
                return@execute
            }
            preDownloadTask?.cancel()
            preDownloadTask = launch(IO) {
                // R-SRV-02：统一缓存策略（漫画与文本共用判定，音频域不受低电量限制）
                val decision = CachePolicy.shouldRun(CacheKind.MANGA, CacheEnv.fromContext())
                if (decision is CacheDecision.Deny) {
                    AppLog.put("漫画预下载已跳过：${decision.reason}")
                    return@launch
                }
                //预下载
                launch {
                    for (i in mangaForwardPreloadRange(
                        durChapterIndex, AppConfig.preDownloadNum, chapterSize
                    )) {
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
        if (curMangaChapter != null && nextMangaChapter != null) {
            // R-SK26-01：同 ReadBook，不能取消共享 downloadScope，否则正在加载的漫画章也被杀。
            preDownloadTask?.cancel()
        }
    }

    private suspend fun downloadIndex(index: Int) {
        if (index < 0) return
        if (index > chapterSize - 1) {
            upToc()
            return
        }
        val book = book ?: return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index) ?: return
        if (BookHelp.hasContent(book, chapter)) {
            // 只有仍是当前书才记「已下载」，防止切书后旧任务污染新书同号章节
            if (this@ReadManga.book?.bookUrl == book.bookUrl) {
                downloadedChapters.add(chapter.index)
            }
        } else {
            delay(1000)
            if (addLoading(index)) {
                download(downloadScope, chapter, preDownloadSemaphore)
            }
        }
    }

    /**
     * 获取正文
     */
    private suspend fun download(
        scope: CoroutineScope,
        chapter: BookChapter,
        semaphore: Semaphore? = null,
    ) {
        val book = book ?: return removeLoading(chapter.index)
        val bookSource = bookSource
        if (bookSource != null) {
            downloadNetworkContent(bookSource, scope, chapter, book, semaphore, success = {
                // 旧书的迟到回调不得写进新书的下载索引
                if (this@ReadManga.book?.bookUrl == book.bookUrl) {
                    downloadedChapters.add(chapter.index)
                    downloadFailChapters.remove(chapter.index)
                }
                contentLoadFinish(chapter, it)
            }, error = {
                if (this@ReadManga.book?.bookUrl == book.bookUrl) {
                    // merge 原子自增：并行失败回调不能丢计数（丢了会无限重试）
                    downloadFailChapters.merge(chapter.index, 1, Int::plus)
                }
                contentLoadFinish(chapter, null)
            }, cancel = {
                contentLoadFinish(chapter, null, canceled = true)
            })
        } else {
            contentLoadFinish(chapter, null, "加载内容失败 没有书源")
        }
    }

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
                if (oldBook.bookUrl == book.bookUrl) {
                    appDb.bookDao.update(book)
                } else {
                    appDb.bookDao.replace(oldBook, book)
                    BookHelp.updateCacheFolder(oldBook, book)
                }
                appDb.bookChapterDao.delByBook(oldBook.bookUrl)
                appDb.bookChapterDao.insert(*cList.toTypedArray())
                onChapterListUpdated(book, false)
                nextMangaChapter ?: loadContent(durChapterIndex + 1)
            }
        }
    }

    fun uploadProgress(successAction: (() -> Unit)? = null) {
        book?.let {
            launch(IO) {
                AppWebDav.uploadBookProgress(it) {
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
        syncSuccessAction: (() -> Unit)? = null,
    ) {
        if (!AppConfig.syncBookProgress) return
        val book = book ?: return
        Coroutine.async {
            AppWebDav.getBookProgressResult(book)
        }.onError {
            AppLog.put("拉取阅读进度失败", it)
        }.onSuccess { fetch ->
            // T0-09：与文本阅读同口径 —— 拉取失败绝不用本地覆盖云端
            when (ProgressSyncPolicy.decide(
                fetch, book.durChapterIndex, book.durChapterPos
            )) {
                ProgressSyncPolicy.Action.SKIP ->
                    AppLog.put("跳过本次进度同步：云端进度拉取失败（保留本地，不覆盖云端）")

                ProgressSyncPolicy.Action.UPLOAD ->
                    Coroutine.async {
                        AppWebDav.uploadBookProgress(BookProgress(book), book, uploadSuccessAction)
                        book.update()
                    }

                ProgressSyncPolicy.Action.DOWNLOAD ->
                    (fetch as? ProgressSyncPolicy.Fetch.Ok)?.progress?.let {
                        newProgressAction?.invoke(it)
                    }

                ProgressSyncPolicy.Action.SAME -> syncSuccessAction?.invoke()
            }
        }
    }

    fun setProgress(progress: BookProgress) {
        if (progress.durChapterIndex < chapterSize &&
            (durChapterIndex != progress.durChapterIndex
                    || durChapterPos != progress.durChapterPos)
        ) {
            mCallback?.showLoading()
            if (progress.durChapterIndex == durChapterIndex) {
                durChapterPos = progress.durChapterPos
                mCallback?.upContent()
            } else {
                durChapterIndex = progress.durChapterIndex
                durChapterPos = progress.durChapterPos
                loadContent()
            }
            saveRead()
        }
    }

    fun showLoading() {
        mCallback?.showLoading()
    }

    fun loadFail(msg: String, retry: Boolean = true) {
        mCallback?.loadFail(msg, retry)
    }

    fun onChapterListUpdated(newBook: Book, loadContent: Boolean = true) {
        if (newBook.isSameNameAuthor(book)) {
            book = newBook
            chapterSize = newBook.totalChapterNum
            simulatedChapterSize = newBook.simulatedTotalChapterNum()
            if (simulatedChapterSize > 0 && durChapterIndex > simulatedChapterSize - 1) {
                durChapterIndex = simulatedChapterSize - 1
            }
            // 目录重排后旧索引失效，必须与 resetData/upData 同口径清空
            synchronized(this) {
                downloadedChapters.clear()
                downloadFailChapters.clear()
            }
            if (mCallback == null) {
                clearMangaChapter()
            } else if (loadContent) {
                loadContent()
            }
        }
    }

    /**
     * 注册回调
     */
    fun register(cb: Callback) {
        mCallback = cb
    }

    /**
     * 取消注册回调
     */
    fun unregister(cb: Callback) {
        if (mCallback === cb) {
            mCallback = null
        }
        preDownloadTask?.cancel()
        preDownloadTask = null
        downloadScope.coroutineContext.cancelChildren()
        coroutineContext.cancelChildren()
    }

    /**
     * M-01：跨源补齐（仅当前章；卷 / 关闭开关时直接跳过）。
     *
     * 失败、超时、无候选一律返回 null，由调用方保持原有的「加载失败」提示；不抛异常、不阻塞其它章节。
     */
    private suspend fun fillFromOtherSource(chapter: BookChapter): String? {
        val book = book ?: return null
        if (chapter.isVolume) return null
        if (!AppConfig.mangaMultiSourceFill) return null
        return kotlin.runCatching {
            MangaSourceFiller.fill(book, chapter, enabled = true)
        }.getOrNull()
    }

    private suspend fun getManageChapter(chapter: BookChapter, content: String): MangaChapter {
        val mangaPages = flowImagesToPages(chapter, content)
        return buildManageChapter(chapter, mangaPages)
    }

    /**
     * 静态解析章节正文图片 URL（能力迁移：图片书源静态解析 0 图时走 WebView 嗅探兜底）
     *
     * 设计参考：docs/specs/sniff-migration-booksource/design.md 子方案A
     * - 静态解析：BookHelp.flowImages 纯正则提取 <img> 标签
     * - 嗅探兜底：静态解析 0 图且非卷时，复用 ImageUrlExtractor.sniffBookChapterImages
     *   （ImageSnifferWebView + IMAGE_SNIFF_JS 5 路 hook，6s 超时）
     * - 卷（isVolume）不嗅探：卷无正文，避免无效 WebView 加载
     */
    private suspend fun flowImagesToPages(
        chapter: BookChapter,
        content: String
    ): List<MangaPage> {
        val list = BookHelp.flowImages(chapter, content)
            .distinctUntilChanged().mapIndexed { index, src ->
                MangaPage(
                    chapterIndex = chapter.index,
                    chapterSize = chapterSize,
                    mImageUrl = src,
                    index = index,
                    mChapterName = chapter.title
                )
            }.toList()

        if (list.isEmpty() && !chapter.isVolume) {
            val book = book ?: return list
            val bookSource = bookSource
            if (bookSource != null) {
                val sniffed = ImageUrlExtractor.sniffBookChapterImages(chapter, book, bookSource)
                if (sniffed.isNotEmpty()) {
                    return sniffed.mapIndexed { index, src ->
                        MangaPage(
                            chapterIndex = chapter.index,
                            chapterSize = chapterSize,
                            mImageUrl = src,
                            index = index,
                            mChapterName = chapter.title
                        )
                    }
                }
            }
        }
        return list
    }

    private fun buildManageChapter(
        chapter: BookChapter,
        list: List<MangaPage>
    ): MangaChapter {
        val imageCount = list.size

        list.forEach {
            it.imageCount = imageCount
        }

        if (AppConfig.hideMangaTitle && imageCount > 0) {
            return MangaChapter(chapter, list, imageCount)
        }

        val pages = mutableListOf<BaseMangaPage>()

        if (imageCount == 0 && chapter.isVolume) {
            pages.add(ReaderLoading(chapter.index, -1, chapter.title, true))
        } else {
            pages.add(ReaderLoading(chapter.index, -1, "阅读 ${chapter.title}"))
            pages.addAll(list)
            pages.add(ReaderLoading(chapter.index, imageCount, "已读完 ${chapter.title}"))
        }

        return MangaChapter(chapter, pages, imageCount)
    }

    interface Callback {
        fun upContent()
        fun loadFail(msg: String, retry: Boolean = true)
        fun sureNewProgress(progress: BookProgress)
        fun showLoading()
        fun startLoad()
    }
}

/**
 * 切书守卫：章节归属与当前书不一致时返回 true（迟到回调必须丢弃）。
 *
 * 背景：`loadContent`/`download` 的异步回调只校验「章节下标在当前章 ±1」，切书后若新书
 * 当前下标恰好落在旧章下标附近（常见：两本书都停在第 0/1 章），旧书页会被写成新书的当前章，
 * 表现为「打开 B 书却显示 A 书的图」。空/未知归属保持兼容放行（老数据不误杀）。
 */
internal fun isCrossBookChapter(chapterBookUrl: String?, currentBookUrl: String?): Boolean =
    !chapterBookUrl.isNullOrBlank() && !currentBookUrl.isNullOrBlank() && chapterBookUrl != currentBookUrl

/**
 * 漫画**前向**预下载区间（纯函数）。
 *
 * 缺陷背景：原实现 `min(current + num, chapterSize)` 把「章节数」当成「最大下标」，
 * 读到倒数几章时区间末项会等于 `chapterSize`（越界下标）⇒ `downloadIndex` 进入
 * `index > chapterSize - 1` 分支，每轮白白触发一次 `upToc()` 联网刷新。
 * 最大合法下标应为 `chapterSize - 1`。
 *
 * @return 需要预取的章节下标区间（可能为空）；`num < 2` 或空书返回空区间
 */
internal fun mangaForwardPreloadRange(
    currentIndex: Int,
    preDownloadNum: Int,
    chapterCount: Int,
): IntRange {
    if (preDownloadNum < 2 || chapterCount <= 0) return IntRange.EMPTY
    val maxIndex = minOf(currentIndex + preDownloadNum, chapterCount - 1)
    val start = currentIndex + 2
    return if (start > maxIndex) IntRange.EMPTY else start..maxIndex
}
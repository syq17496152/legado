package io.legado.app.ui.book.read

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.SourceSwitchHistory
import io.legado.app.help.book.TocLoginWallPolicy
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.info.BookInfoRefreshGuard
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.utils.DocumentUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.mapParallelSafe
import io.legado.app.utils.postEvent
import io.legado.app.utils.toStringArray
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.take
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream

/**
 * 阅读界面数据处理
 */
class ReadBookViewModel(application: Application) : BaseViewModel(application) {
    val permissionDenialLiveData = MutableLiveData<Int>()
    var isInitFinish = false
    var searchContentQuery = ""
    var searchResultList: List<SearchResult>? = null
    var searchResultIndex: Int = 0
    private var changeSourceCoroutine: Coroutine<*>? = null
    // NB-11 补齐：换源代次 + 互斥（连续换源串行化，旧任务不落地）
    // 代次跨线程读写（主线程发起 / IO 任务落地前复检）⇒ @Volatile
    @Volatile
    private var changeSourceVersion = 0
    private val changeSourceMutex = Mutex()

    init {
        AppConfig.detectClickArea()
    }

    fun initReadBookConfig(intent: Intent) {
        val bookUrl = intent.getStringExtra("bookUrl")
        val book = when {
            bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
            else -> appDb.bookDao.getBook(bookUrl)
        } ?: return
        ReadBook.upReadBookConfig(book)
    }

    /**
     * 初始化
     */
    fun initData(intent: Intent, success: (() -> Unit)? = null) {
        execute {
            ReadBook.inBookshelf = intent.getBooleanExtra("inBookshelf", true)
            ReadBook.chapterChanged = intent.getBooleanExtra("chapterChanged", false)
            val bookUrl = intent.getStringExtra("bookUrl")
            val book = when {
                bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
                else -> appDb.bookDao.getBook(bookUrl)
            } ?: ReadBook.book
            when {
                book != null -> {
                    ReadBook.markRecentRead(book)
                    initBook(book)
                }
                else -> {
                    ReadBook.upMsg(context.getString(R.string.no_book))
                    AppLog.put("未找到书籍\nbookUrl:$bookUrl")
                }
            }
            val index = intent.getIntExtra("index", -1)
            val chapterPos = intent.getIntExtra("chapterPos", -1)
            // W3-4.2：书签携带的源坐标（老书签无此 extra ⇒ -1，走原渲染坐标）
            val sourcePos = intent.getIntExtra("sourcePos", -1)
            if (index >= 0 && chapterPos >= 0) { //从书签打开的正文，有进度传递
                ReadBook.saveCurrentBookProgress() //启用恢复进度提示
                openChapter(index, chapterPos, sourcePos)
            }
        }.onSuccess {
            success?.invoke()
        }.onError {
            val msg = "初始化数据失败\n${it.localizedMessage}"
            ReadBook.upMsg(msg)
            AppLog.put(msg, it)
        }.onFinally {
            ReadBook.saveRead()
        }
    }

    private suspend fun initBook(book: Book) {
        val isSameBook = ReadBook.book?.bookUrl == book.bookUrl
        AppLog.put(
            "read-init: start, sameBook=$isSameBook, book=${book.name}, " +
                "bookUrl=${book.bookUrl}, origin=${book.origin}, tocUrl=${book.tocUrl}, " +
                "durChapterIndex=${book.durChapterIndex}, totalChapterNum=${book.totalChapterNum}, " +
                "local=${book.isLocal}"
        )
        if (isSameBook) {
            ReadBook.upData(book)
        } else {
            ReadBook.resetData(book)
        }
        AppLog.put(
            "read-init: after data, chapterSize=${ReadBook.chapterSize}, " +
                "simulatedChapterSize=${ReadBook.simulatedChapterSize}, " +
                "bookSource=${ReadBook.bookSource?.bookSourceUrl}"
        )
        isInitFinish = true
        notifyNoSourceIfNeeded(book)
        if (!book.isLocal && book.tocUrl.isEmpty() && !loadBookInfo(book)) {
            AppLog.put("read-init: stop, reason=book_info_failed, bookUrl=${book.bookUrl}")
            return
        }
        if (book.isLocal && !checkLocalBookFileExist(book)) {
            AppLog.put("read-init: stop, reason=local_file_missing, bookUrl=${book.bookUrl}")
            return
        }
        if ((ReadBook.chapterSize == 0 || book.isLocalModified()) && !loadChapterListAwait(book)) {
            AppLog.put(
                "read-init: stop, reason=toc_failed, chapterSize=${ReadBook.chapterSize}, " +
                    "bookUrl=${book.bookUrl}, origin=${book.origin}"
            )
            return
        }
        ReadBook.upMsg(null)
        if (!isSameBook) {
            AppLog.put("read-init: loadContent, mode=reset, index=${ReadBook.durChapterIndex}")
            ReadBook.loadContent(resetPageOffset = true) {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        } else {
            AppLog.put("read-init: loadContent, mode=same, index=${ReadBook.durChapterIndex}")
            ReadBook.loadOrUpContent {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        }
        if (ReadBook.chapterChanged) {
            // 有章节跳转不同步阅读进度
            ReadBook.chapterChanged = false
        } else if (!(isSameBook && BaseReadAloudService.isRun) && ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress({ progress -> ReadBook.callBack?.get()?.sureNewProgress(progress) })
            } else {
                syncBookProgress(book)
            }
        }
        if (!book.isLocal && ReadBook.bookSource == null) {
            autoChangeSource(book.name, book.author)
            return
        }
    }

    private fun notifyNoSourceIfNeeded(book: Book) {
        if (!book.isLocal && ReadBook.bookSource == null) {
            context.toastOnUi(R.string.error_no_source)
        }
    }

    private fun checkLocalBookFileExist(book: Book): Boolean {
        try {
            LocalBook.getBookInputStream(book)
            return true
        } catch (e: Throwable) {
            ReadBook.upMsg("打开本地书籍出错: ${e.localizedMessage}")
            if (e is SecurityException || e is FileNotFoundException) {
                permissionDenialLiveData.postValue(0)
            }
            return false
        }
    }

    /**
     * 加载详情页
     */
    private suspend fun loadBookInfo(book: Book): Boolean {
        val source = ReadBook.bookSource ?: return true
        try {
            WebBook.getBookInfoAwait(source, book, canReName = false)
            return true
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            ReadBook.upMsg("详情页出错: ${e.localizedMessage}")
            return false
        }
    }

    /**
     * NB-05a：目录需要登录（true=登录墙/验证页，false=已恢复/非登录问题）
     *
     * 由目录刷新失败时按 [TocLoginWallPolicy] 判定；UI 据此展示书源登录入口。
     */
    val tocLoginWallLiveData = MutableLiveData<Boolean>()

    /**
     * 加载目录
     */
    fun loadChapterList(book: Book) {
        execute {
            if (loadChapterListAwait(book)) {
                ReadBook.upMsg(null)
            }
        }
    }

    private suspend fun loadChapterListAwait(book: Book): Boolean {
        if (book.isLocal) {
            kotlin.runCatching {
                LocalBook.getChapterList(book).let {
                    appDb.runInTransaction {
                        appDb.bookChapterDao.delByBook(book.bookUrl)
                        appDb.bookChapterDao.insert(*it.toTypedArray())
                        appDb.bookDao.update(book)
                    }
                    ReadBook.onChapterListUpdated(book)
                }
                return true
            }.onFailure {
                when (it) {
                    is SecurityException, is FileNotFoundException -> {
                        permissionDenialLiveData.postValue(1)
                    }

                    else -> {
                        AppLog.put("LoadTocError:${it.localizedMessage}", it)
                        ReadBook.upMsg("LoadTocError:${it.localizedMessage}")
                    }
                }
                return false
            }
        } else {
            ReadBook.bookSource?.let {
                val oldBook = book.copy()
                AppLog.put(
                    "read-toc: start, book=${book.name}, bookUrl=${book.bookUrl}, " +
                        "origin=${book.origin}, source=${it.bookSourceUrl}"
                )
                WebBook.getChapterListAwait(it, book, true)
                    .onSuccess { cList ->
                        AppLog.put(
                            "read-toc: success, size=${cList.size}, oldBookUrl=${oldBook.bookUrl}, " +
                                "newBookUrl=${book.bookUrl}, first=${cList.firstOrNull()?.title}, " +
                                "last=${cList.lastOrNull()?.title}"
                        )
                        val oldChapterList = appDb.bookChapterDao.getChapterList(oldBook.bookUrl)
                        // 插章/删章后旧下标会指向别章：先按章节地址重锚，保证落库的是新下标
                        ReadBook.reanchorChapterIndex(oldBook.bookUrl, oldChapterList, cList)?.let { newIndex ->
                            book.durChapterIndex = newIndex
                            cList.getOrNull(newIndex)?.title
                                ?.takeIf { it.isNotBlank() }
                                ?.let { book.durChapterTitle = it }
                        }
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
                        ReadBook.onChapterListUpdated(book)
                        // NB-05a：登录后重试成功 ⇒ 需要登录提示自动收起
                        tocLoginWallLiveData.postValue(false)
                        return true
                    }.onFailure {
                        currentCoroutineContext().ensureActive()
                        // NB-05a：登录墙/验证页 ⇒ 展示「需要登录」并提供书源登录入口，不误报网络失败
                        //（含目录解析为空但响应呈登录页特征的场景，见 TocLoginWallPolicy.shouldEscalateEmptyToc）
                        val needLogin = TocLoginWallPolicy.isLoginWall(it)
                        tocLoginWallLiveData.postValue(needLogin)
                        if (needLogin) {
                            ReadBook.upMsg(context.getString(R.string.toc_need_login))
                        } else {
                            ReadBook.upMsg(context.getString(R.string.error_load_toc))
                        }
                        AppLog.put(
                            "read-toc: failed, book=${book.name}, bookUrl=${book.bookUrl}, " +
                                "origin=${book.origin}\n${it.localizedMessage}",
                            it
                        )
                        return false
                    }
            }
        }
        return true
    }

    /**
     * 同步进度
     */
    fun syncBookProgress(
        book: Book,
        alertSync: ((progress: BookProgress) -> Unit)? = null
    ) {
        if (!AppConfig.syncBookProgress) return
        execute {
            AppCloudStorage.getBookProgress(book)
        }.onError {
            AppLog.put("拉取阅读进度失败《${book.name}》\n${it.localizedMessage}", it)
        }.onSuccess { progress ->
            progress ?: return@onSuccess
            if (progress.durChapterIndex == book.durChapterIndex && progress.durChapterPos == book.durChapterPos) {
                return@onSuccess
            }
            if (progress.durChapterIndex < book.durChapterIndex ||
                (progress.durChapterIndex == book.durChapterIndex
                        && progress.durChapterPos < book.durChapterPos)
            ) {
                alertSync?.invoke(progress)
            } else if (progress.durChapterIndex < book.simulatedTotalChapterNum()) {
                ReadBook.setProgress(progress)
                AppLog.put("自动同步阅读进度成功《${book.name}》 ${progress.durChapterTitle}")
                context.toastOnUi("已同步最新阅读进度")
            }
        }
    }

    /**
     * 换源
     *
     * @param rememberPrevious true=记录换源前快照（供「回滚上一书源」一次性使用）；
     *   回滚自身传 false，避免把"当前新书"再记成可回滚目标形成无限抖动。
     */
    fun changeTo(book: Book, toc: List<BookChapter>, rememberPrevious: Boolean = true) {
        changeSourceCoroutine?.cancel()
        if (rememberPrevious) {
            ReadBook.book?.takeIf { it.bookUrl != book.bookUrl }?.let {
                SourceSwitchHistory.remember(it)
            }
        }
        // NB-11 补齐：换源任务代次（连续换源时旧任务不落地，与详情页换源同一口径）
        val changeToken = ++changeSourceVersion
        changeSourceCoroutine = execute {
            changeSourceMutex.withLock {
                if (BookInfoRefreshGuard.isStaleChangeSource(changeToken, changeSourceVersion)) {
                    return@withLock
                }
                ReadBook.upMsg(context.getString(R.string.loading))
                ReadBook.book?.migrateTo(book, toc)
                book.removeType(BookType.updateError)
                ReadBook.book?.delete()
                appDb.bookDao.insert(book)
                appDb.bookChapterDao.insert(*toc.toTypedArray())
                ReadBook.resetData(book)
                ReadBook.upMsg(null)
                ReadBook.loadContent(resetPageOffset = true)
            }
        }.onError {
            AppLog.put("换源失败\n$it", it, true)
            ReadBook.upMsg(null)
        }.onFinally {
            if (!BookInfoRefreshGuard.isStaleChangeSource(changeToken, changeSourceVersion)) {
                postEvent(EventBus.SOURCE_CHANGED, book.bookUrl)
            }
        }
    }

    /**
     * R11：回滚时取「旧源」目录（与换源同一口径：书源缺失即失败；tocUrl 为空先取书籍信息）。
     */
    suspend fun fetchTocForRollback(
        book: Book
    ): Result<Pair<List<BookChapter>, BookSource>> = kotlin.runCatching {
        val source = appDb.bookSourceDao.getBookSource(book.origin)
            ?: throw NoStackTraceException("书源不存在")
        if (book.tocUrl.isEmpty()) {
            WebBook.getBookInfoAwait(source, book)
        }
        Pair(WebBook.getChapterListAwait(source, book).getOrThrow(), source)
    }

    /**
     * 自动换源
     */
    private fun autoChangeSource(name: String, author: String) {
        if (!AppConfig.autoChangeSource) return
        execute {
            val sources = appDb.bookSourceDao.allTextEnabledPart
            flow {
                for (source in sources) {
                    source.getBookSource()?.let {
                        emit(it)
                    }
                }
            }.onStart {
                ReadBook.upMsg(context.getString(R.string.source_auto_changing))
            }.mapParallelSafe(AppConfig.threadCount) { source ->
                val book = WebBook.preciseSearchAwait(source, name, author).getOrThrow()
                if (book.tocUrl.isEmpty()) {
                    WebBook.getBookInfoAwait(source, book)
                }
                val toc = WebBook.getChapterListAwait(source, book).getOrThrow()
                val chapter = toc.getOrElse(book.durChapterIndex) {
                    toc.last()
                }
                val nextChapter = toc.getOrElse(chapter.index) {
                    toc.first()
                }
                WebBook.getContentAwait(
                    bookSource = source,
                    book = book,
                    bookChapter = chapter,
                    nextChapterUrl = nextChapter.url
                )
                book to toc
            }.take(1).onEach { (book, toc) ->
                changeTo(book, toc)
            }.onEmpty {
                throw NoStackTraceException("没有合适书源")
            }.onCompletion {
                ReadBook.upMsg(null)
            }.catch {
                AppLog.put("自动换源失败\n${it.localizedMessage}", it)
                context.toastOnUi("自动换源失败\n${it.localizedMessage}")
            }.collect()
        }
    }

    fun openChapter(
        index: Int,
        durChapterPos: Int = 0,
        sourcePos: Int = -1,
        success: (() -> Unit)? = null
    ) {
        ReadBook.openChapter(index, durChapterPos, sourcePos = sourcePos, success = success)
    }

    fun removeFromBookshelf(success: (() -> Unit)?) {
        removeFromBookshelfByUrl(ReadBook.book?.bookUrl, success)
    }

    /**
     * T0-15：按**显式 bookUrl** 清理未入架临时书。
     *
     * 旧实现直接读全局 `ReadBook.book`，快速切书后它已是新书 ⇒ 旧页销毁会误删新书。
     * 这里按传入 url 取库记录与内存书（内存书仅在 url 匹配时才用）。
     */
    fun removeFromBookshelfByUrl(bookUrl: String?, success: (() -> Unit)?) {
        Coroutine.async {
            val dbBook = bookUrl?.let { appDb.bookDao.getBook(it) }
            val memoryBook = ReadBook.book?.takeIf { it.bookUrl == bookUrl }
            when {
                dbBook?.isNotShelf == true -> dbBook.delete()
                memoryBook?.isNotShelf == true && dbBook == null -> memoryBook.delete()
                dbBook != null || memoryBook != null -> AppLog.put(
                    "跳过删除正式书架书: bookUrl=$bookUrl, inBookshelf=${ReadBook.inBookshelf}"
                )
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun upBookSource(success: (() -> Unit)?) {
        execute {
            ReadBook.book?.let { book ->
                ReadBook.bookSource = appDb.bookSourceDao.getBookSource(book.origin)
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun refreshContentDur(book: Book) {
        execute {
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?.let { chapter ->
                    BookHelp.delContent(book, chapter)
                    ReadBook.reloadCurrentContent("refresh-current-content")
                }
        }
    }

    fun refreshContentAfter(book: Book) {
        execute {
            appDb.bookChapterDao.getChapterList(
                book.bookUrl,
                ReadBook.durChapterIndex,
                book.totalChapterNum
            ).forEach { chapter ->
                BookHelp.delContent(book, chapter)
            }
            ReadBook.reloadCurrentContent("refresh-content-after")
        }
    }

    fun refreshContentAll(book: Book) {
        execute {
            BookHelp.clearCache(book)
            ReadBook.reloadCurrentContent("refresh-content-all")
        }
    }

    /**
     * 保存内容
     */
    fun saveContent(book: Book, content: String) {
        execute {
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?.let { chapter ->
                    BookHelp.saveText(book, chapter, content)
                    ReadBook.reloadCurrentContent("save-content")
                }
        }
    }

    /**
     * 反转内容
     */
    fun reverseContent(book: Book) {
        execute {
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?: return@execute
            val content = BookHelp.getContent(book, chapter) ?: return@execute
            val stringBuilder = StringBuilder()
            content.toStringArray().forEach {
                stringBuilder.insert(0, it)
            }
            BookHelp.saveText(book, chapter, stringBuilder.toString())
            ReadBook.reloadCurrentContent("reverse-content")
        }
    }

    /**
     * 内容搜索跳转
     */
    fun searchResultPositions(
        textChapter: TextChapter,
        searchResult: SearchResult
    ): Array<Int> {
        // calculate search result's pageIndex
        val pages = textChapter.pages
        val content = textChapter.getContent()
        var queryLength = searchContentQuery.length

        var index: Int
        if (searchResult.isRegex) {
            val regex = Regex(searchContentQuery)
            val matches = regex.findAll(content)
            val match = matches.elementAtOrNull(searchResult.resultCountWithinChapter)
            queryLength = match?.value?.length ?: 0
            index = match?.range?.first ?: -1
        } else {
            var count = 0
            index = content.indexOf(searchContentQuery)
            while (count != searchResult.resultCountWithinChapter) {
                index = content.indexOf(searchContentQuery, index + queryLength)
                count += 1
            }
        }
        val contentPosition = index
        var pageIndex = 0
        var length = pages[pageIndex].text.length
        while (length < contentPosition && pageIndex + 1 < pages.size) {
            pageIndex += 1
            length += pages[pageIndex].text.length
        }

        // calculate search result's lineIndex
        val currentPage = pages[pageIndex]
        val curTextLines = currentPage.lines
        var lineIndex = 0
        var curLine = curTextLines[lineIndex]
        length = length - currentPage.text.length + curLine.text.length
        if (curLine.isParagraphEnd) length++
        while (length <= contentPosition && lineIndex + 1 < curTextLines.size) {
            lineIndex += 1
            curLine = curTextLines[lineIndex]
            length += curLine.text.length
            if (curLine.isParagraphEnd) length++
        }

        // charIndex
        val currentLine = currentPage.lines[lineIndex]
        var curLineLength = currentLine.text.length
        if (currentLine.isParagraphEnd) curLineLength++
        length -= curLineLength

        val charIndex = contentPosition - length
        var addLine = 0
        var charIndex2 = 0
        // change line
        if ((charIndex + queryLength) > curLineLength) {
            addLine = 1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        // changePage
        if ((lineIndex + addLine + 1) > currentPage.lines.size) {
            addLine = -1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        return arrayOf(pageIndex, lineIndex, charIndex, addLine, charIndex2, queryLength)
    }

    /**
     * 翻转删除重复标题
     */
    fun reverseRemoveSameTitle() {
        execute {
            val book = ReadBook.book ?: return@execute
            val textChapter = ReadBook.curTextChapter ?: return@execute
            BookHelp.setRemoveSameTitle(
                book, textChapter.chapter, !textChapter.sameTitleRemoved
            )
            ReadBook.reloadCurrentContent("same-title")
        }
    }

    /**
     * 刷新图片
     */
    fun refreshImage(src: String) {
        execute {
            ReadBook.book?.let { book ->
                val vFile = BookHelp.getImage(book, src)
                ImageProvider.bitmapLruCache.remove(vFile.absolutePath)
                vFile.delete()
            }
        }.onFinally {
            ReadBook.loadContent(false)
        }
    }

    /**
     * 保存图片
     */
    fun saveImage(src: String?, uri: Uri) {
        src ?: return
        val book = ReadBook.book ?: return
        execute {
            val image = BookHelp.getImage(book, src)
            FileInputStream(image).use { input ->
                if (uri.isContentScheme()) {
                    DocumentFile.fromTreeUri(context, uri)?.let { doc ->
                        val imageDoc = DocumentUtils.createFileIfNotExist(doc, image.name)!!
                        context.contentResolver.openOutputStream(imageDoc.uri)!!.use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    val dir = File(uri.path ?: uri.toString())
                    val file = FileUtils.createFileIfNotExist(dir, image.name)
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }.onError {
            AppLog.put("保存图片出错\n${it.localizedMessage}", it)
            context.toastOnUi("保存图片出错\n${it.localizedMessage}")
        }
    }

    /**
     * 替换规则变化
     */
    fun replaceRuleChanged() {
        execute {
            ReadBook.book?.let {
                ContentProcessor.get(it).upReplaceRules()
                ReadBook.reloadCurrentContent("replace-rule")
            }
        }
    }

    fun disableSource() {
        execute {
            ReadBook.bookSource?.let {
                it.enabled = false
                appDb.bookSourceDao.update(it)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (BaseReadAloudService.isRun && BaseReadAloudService.pause) {
            ReadAloud.stop(context)
        }
    }

}

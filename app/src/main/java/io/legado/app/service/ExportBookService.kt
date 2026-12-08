package io.legado.app.service

import android.annotation.SuppressLint
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.getExportFileName
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.cache.CacheActivity
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.cnCompare
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.delete
import io.legado.app.utils.find
import io.legado.app.utils.list
import io.legado.app.utils.mapAsync
import io.legado.app.utils.mapAsyncIndexed
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeFile
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.ag2s.epublib.domain.Author
import me.ag2s.epublib.domain.Date
import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.FileResourceProvider
import me.ag2s.epublib.domain.LazyResource
import me.ag2s.epublib.domain.LazyResourceProvider
import me.ag2s.epublib.domain.Metadata
import me.ag2s.epublib.domain.Resource
import me.ag2s.epublib.domain.TOCReference
import me.ag2s.epublib.epub.EpubWriter
import me.ag2s.epublib.epub.EpubWriterProcessor
import me.ag2s.epublib.util.ResourceUtil
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap

/** T1-46：单章正文获取失败时的占位文本（与成功章一起写出，避免整批中断）。 */
private const val CHAPTER_FAILED_PLACEHOLDER = "\n\n（本章内容获取失败）"

/**
 * T1-46：本次导出的章节统计（服务内串行导出 ⇒ 文件级单例足够）。
 * 供 TXT / 标准 EPUB / 自定义范围 EPUB 三条路径统一汇报「成功 N 章 / 失败 M 章」。
 */
private object ExportChapterStats {
    @Volatile
    var total = 0

    @Volatile
    var failed = 0

    fun reset() {
        total = 0
        failed = 0
    }

    @Synchronized
    fun countChapter(failedChapter: Boolean) {
        total++
        if (failedChapter) failed++
    }
}

/**
 * 导出书籍服务
 */
class ExportBookService : BaseService() {

    companion object {
        val exportProgress = ConcurrentHashMap<String, Int>()
        val exportMsg = ConcurrentHashMap<String, String>()

        /**
         * R2（B1，2026-09-23）：导出章节正文的兜底取值。
         *
         * 正文为空时一律返回**空字符串**——修复前调用点写的是字符串字面量 `"null"`，
         * 会被当作正文写进 EPUB（用户可在导出书里看到「null」字样）。
         */
        fun epubChapterContent(content: String?): String = content ?: ""
    }

    data class ExportConfig(
        val path: String,
        val type: String,
        val epubSize: Int = 1,
        val epubScope: String? = null,
        /** R8：是否把当前阅读样式快照追加到导出的 `Styles/main.css`（关闭 ⇒ 与旧版产物一致） */
        val epubIncludeReaderStyle: Boolean = true
    )

    private val groupKey = "${appCtx.packageName}.exportBook"
    /**
     * 待导出队列。并发口径：`onStartCommand`（主线程）入队，而 `export()` 协程（IO）在循环里
     * 迭代取首项并 remove ⇒ 原 `linkedMapOf` 会在「导出进行中又追加任务」时抛
     * ConcurrentModificationException（协程崩溃、该次导出丢失）。改为同步包装的 LinkedHashMap
     * 保留入队顺序，且**所有迭代**必须持有同一把锁（`synchronized(waitExportBooks)`）。
     */
    private val waitExportBooks: MutableMap<String, ExportConfig> =
        java.util.Collections.synchronizedMap(LinkedHashMap())
    private var exportJob: Job? = null

    /** R8：本次导出是否内嵌当前阅读样式（由 ExportConfig 逐书下发） */
    private var includeReaderStyle: Boolean = true
    private var notificationContentText = appCtx.getString(R.string.service_starting)


    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.start -> kotlin.runCatching {
                val bookUrl = intent.getStringExtra("bookUrl")!!
                if (!exportProgress.contains(bookUrl)) {
                    val exportConfig = ExportConfig(
                        path = intent.getStringExtra("exportPath")!!,
                        type = intent.getStringExtra("exportType")!!,
                        epubSize = intent.getIntExtra("epubSize", 1),
                        epubScope = intent.getStringExtra("epubScope"),
                        epubIncludeReaderStyle = intent.getBooleanExtra(
                            "epubIncludeReaderStyle",
                            AppConfig.epubIncludeReaderStyle
                        )
                    )
                    waitExportBooks[bookUrl] = exportConfig
                    exportMsg[bookUrl] = getString(R.string.export_wait)
                    postEvent(EventBus.EXPORT_BOOK, bookUrl)
                    export()
                }
            }.onFailure {
                toastOnUi(it.localizedMessage)
            }

            IntentAction.stop -> {
                notificationManager.cancel(NotificationId.ExportBook)
                stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        exportProgress.clear()
        exportMsg.clear()
        // 迭代必须在锁内取快照：入队发生在主线程/协程，直接遍历同步 Map 仍可能 CME
        val pending = synchronized(waitExportBooks) { waitExportBooks.keys.toList() }
        pending.forEach {
            postEvent(EventBus.EXPORT_BOOK, it)
        }
    }

    @SuppressLint("MissingPermission")
    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_export)
            .setSubText(getString(R.string.export_book))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(groupKey)
            .setGroupSummary(true)
        startForeground(NotificationId.ExportBookService, notification.build())
    }

    private fun upExportNotification(finish: Boolean = false) {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_export)
            .setSubText(getString(R.string.export_book))
            .setContentIntent(activityPendingIntent<CacheActivity>("cacheActivity"))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentText(notificationContentText)
            .setDeleteIntent(servicePendingIntent<ExportBookService>(IntentAction.stop))
            .setGroup(groupKey)
            .setOnlyAlertOnce(true)
        if (!finish) {
            notification.setOngoing(true)
            notification.addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.cancel),
                servicePendingIntent<ExportBookService>(IntentAction.stop)
            )
        }
        notificationManager.notify(NotificationId.ExportBook, notification.build())
    }

    private fun export() {
        if (exportJob?.isActive == true) {
            return
        }
        exportJob = lifecycleScope.launch(IO) {
            while (isActive) {
                val next = synchronized(waitExportBooks) { waitExportBooks.entries.firstOrNull() }
                val (bookUrl, exportConfig) = next ?: let {
                    notificationContentText = "导出完成"
                    upExportNotification(true)
                    stopSelf()
                    return@launch
                }
                exportProgress[bookUrl] = 0
                waitExportBooks.remove(bookUrl)
                val book = appDb.bookDao.getBook(bookUrl)
                try {
                    book ?: throw NoStackTraceException("获取${bookUrl}书籍出错")
                    refreshChapterList(book)
                    notificationContentText = getString(
                        R.string.export_book_notification_content,
                        book.name,
                        waitExportBooks.size
                    )
                    upExportNotification()
                    // T1-46：每本导出前清零统计（Q：串行导出，故文件级单例足够）
                    ExportChapterStats.reset()
                    if (exportConfig.type == "epub") {
                        // R8：本次导出是否内嵌当前阅读样式（逐书配置，串行导出期间有效）
                        includeReaderStyle = exportConfig.epubIncludeReaderStyle
                        if (exportConfig.epubScope.isNullOrBlank()) {
                            exportEpub(exportConfig.path, book)
                        } else {
                            CustomExporter(
                                exportConfig.epubScope,
                                exportConfig.epubSize
                            ).export(exportConfig.path, book)
                        }
                    } else {
                        exportTxt(exportConfig.path, book)
                    }
                    // T1-46：单章失败不再中断整批 —— 成功章照常写出，这里统一汇报并仅在全失败时标整本失败
                    exportMsg[book.bookUrl] = when (val outcome =
                        ExportOutcome.resolve(ExportChapterStats.total, ExportChapterStats.failed)) {
                        ExportOutcome.Result.Success -> getString(R.string.export_success)
                        is ExportOutcome.Result.AllFailed ->
                            throw NoStackTraceException(
                                "全部章节导出失败（${outcome.failed}/${outcome.total}）"
                            )
                        is ExportOutcome.Result.Partial ->
                            "导出完成：成功 ${outcome.ok} 章，失败 ${outcome.failed} 章"
                    }
                } catch (e: Throwable) {
                    ensureActive()
                    exportMsg[bookUrl] = e.localizedMessage ?: "ERROR"
                    AppLog.put("导出书籍<${book?.name ?: bookUrl}>出错", e)
                } finally {
                    exportProgress.remove(bookUrl)
                    postEvent(EventBus.EXPORT_BOOK, bookUrl)
                }
            }
        }
    }

    private fun refreshChapterList(book: Book) {
        if (!book.isLocalModified()) {
            return
        }
        kotlin.runCatching {
            LocalBook.getChapterList(book)
        }.onSuccess {
            appDb.bookChapterDao.delByBook(book.bookUrl)
            appDb.bookChapterDao.insert(*it.toTypedArray())
            appDb.bookDao.update(book)
            ReadBook.onChapterListUpdated(book)
        }
    }

    private data class SrcData(
        val chapterTitle: String,
        val index: Int,
        val src: String
    )

    private suspend fun exportTxt(path: String, book: Book) {
        exportMsg.remove(book.bookUrl)
        postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
        val fileDoc = FileDoc.fromDir(path)
        exportTxt(fileDoc, book)
    }

    private suspend fun exportTxt(fileDoc: FileDoc, book: Book) {
        val filename = book.getExportFileName("txt")
        fileDoc.find(filename)?.delete()

        val bookDoc = fileDoc.createFileIfNotExist(filename)
        val charset = Charset.forName(AppConfig.exportCharset)
        bookDoc.openOutputStream().getOrThrow().bufferedWriter(charset).use { bw ->
            getAllContents(book) { text, srcList ->
                bw.write(text)
                srcList?.forEach {
                    val vFile = BookHelp.getImage(book, it.src)
                    if (vFile.exists()) {
                        fileDoc.createFileIfNotExist(
                            "${it.index}-${MD5Utils.md5Encode16(it.src)}.jpg",
                            subDirs = arrayOf(
                                "${book.name}_${book.author}",
                                "images",
                                it.chapterTitle
                            )
                        ).writeFile(vFile)
                    }
                }
            }
        }
        if (AppConfig.exportToWebDav) {
            // 导出到webdav
            AppWebDav.exportWebDav(bookDoc.uri, filename)
        }
    }

    private suspend fun getAllContents(
        book: Book,
        append: (text: String, srcList: ArrayList<SrcData>?) -> Unit
    ) = coroutineScope {
        val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
        val contentProcessor = ContentProcessor.get(book)
        val qy = "${book.name}\n${
            getString(R.string.author_show, book.getRealAuthor())
        }\n${
            getString(
                R.string.intro_show,
                "\n" + HtmlFormatter.format(book.getDisplayIntro())
            )
        }"
        append(qy, null)
        val threads = if (AppConfig.parallelExportBook) {
            AppConst.MAX_THREAD
        } else {
            1
        }
        flow {
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
                emit(chapter)
            }
        }.mapAsync(threads) { chapter ->
            getExportData(book, chapter, contentProcessor, useReplace)
        }.collectIndexed { index, result ->
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            exportProgress[book.bookUrl] = index
            // T1-46：统计失败章，供导出结果汇报
            ExportChapterStats.countChapter(result.failed)
            append.invoke(result.text, result.resources)
        }

    }

    /** T1-46：单章导出结果（failed = 正文获取失败，已用占位文本代替）。 */
    private data class ExportChapterResult(
        val text: String,
        val resources: ArrayList<SrcData>?,
        val failed: Boolean
    )

    private fun getExportData(
        book: Book,
        chapter: BookChapter,
        contentProcessor: ContentProcessor,
        useReplace: Boolean
    ): ExportChapterResult {
        // T1-46：单章失败只影响该章（原实现抛异常会取消整个 mapAsync flow，后续章节全部不写出）
        return kotlin.runCatching {
            val content = BookHelp.getContent(book, chapter)
            if (content == null && !chapter.isVolume) {
                throw NoStackTraceException("正文为空")
            }
            val content1 = contentProcessor
                .getContent(
                    book,
                    // 不导出vip标识
                    chapter.apply { isVip = false },
                    content ?: "",
                    includeTitle = !AppConfig.exportNoChapterName,
                    useReplace = useReplace,
                    chineseConvert = false,
                    reSegment = false
                ).toString()
            val srcList = if (AppConfig.exportPictureFile) {
                //txt导出图片文件
                val list = arrayListOf<SrcData>()
                content?.split("\n")?.forEachIndexed { index, text ->
                    val matcher = AppPattern.imgPattern.matcher(text)
                    while (matcher.find()) {
                        matcher.group(1)?.let {
                            val src = NetworkUtils.getAbsoluteURL(chapter.url, it)
                            list.add(SrcData(chapter.title, index, src))
                        }
                    }
                }
                list
            } else {
                null
            }
            ExportChapterResult("\n\n$content1", srcList, false)
        }.getOrElse { e ->
            AppLog.put("导出章节失败：${book.name}/${chapter.title}\n${e.localizedMessage}", e)
            ExportChapterResult(CHAPTER_FAILED_PLACEHOLDER, null, true)
        }
    }

    /**
     * 导出Epub
     */
    private suspend fun exportEpub(path: String, book: Book) {
        exportMsg.remove(book.bookUrl)
        postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
        val fileDoc = FileDoc.fromDir(path)
        exportEpub(fileDoc, book)
    }

    private suspend fun exportEpub(fileDoc: FileDoc, book: Book) {
        val filename = book.getExportFileName("epub")
        fileDoc.find(filename)?.delete()

        val epubBook = EpubBook()
        epubBook.version = "2.0"
        //set metadata
        setEpubMetadata(book, epubBook)
        //set cover
        setCover(book, epubBook)
        //set css
        val contentModel = setAssets(fileDoc, book, epubBook)

        //设置正文
        setEpubContent(contentModel, book, epubBook)

        val bookDoc = fileDoc.createFileIfNotExist(filename)
        bookDoc.openOutputStream().getOrThrow().buffered().use { bookOs ->
            EpubWriter().write(epubBook, bookOs)
        }

        if (AppConfig.exportToWebDav) {
            // 导出到webdav
            AppWebDav.exportWebDav(bookDoc.uri, filename)
        }
    }

    private fun setAssets(doc: FileDoc, book: Book, epubBook: EpubBook): String {
        val customPath = doc.find("Asset")
        val contentModel = if (customPath == null) {//使用内置模板
            setAssets(book, epubBook)
        } else {//外部模板
            setAssetsExternal(customPath, book, epubBook)
        }

        return contentModel
    }

    private fun setAssetsExternal(doc: FileDoc, book: Book, epubBook: EpubBook): String {
        var contentModel = ""
        doc.list()!!.forEach { folder ->
            if (folder.isDir && folder.name == "Text") {
                folder.list()!!.sortedWith { o1, o2 ->
                    o1.name.cnCompare(o2.name)
                }.forEach loop@{ file ->
                    if (file.isDir) {
                        return@loop
                    }
                    when {
                        //正文模板
                        file.name.equals("chapter.html", true)
                                || file.name.equals("chapter.xhtml", true) -> {
                            contentModel = file.readText()
                        }
                        //封面等其他模板
                        file.name.endsWith("html", true) -> {
                            epubBook.addSection(
                                FileUtils.getNameExcludeExtension(file.name),
                                ResourceUtil.createPublicResource(
                                    book.name,
                                    book.getRealAuthor(),
                                    book.getDisplayIntro(),
                                    book.kind,
                                    book.wordCount,
                                    file.readText(),
                                    "${folder.name}/${file.name}"
                                )
                            )
                        }
                        //其他格式文件当做资源文件
                        else -> {
                            epubBook.resources.add(
                                Resource(
                                    file.readBytes(),
                                    "${folder.name}/${file.name}"
                                )
                            )
                        }
                    }
                }
            } else if (folder.isDir) {
                //资源文件
                folder.list()!!.forEach loop2@{
                    if (it.isDir) {
                        return@loop2
                    }
                    epubBook.resources.add(
                        Resource(
                            it.readBytes(),
                            "${folder.name}/${it.name}"
                        )
                    )
                }
            } else {//Asset下面的资源文件
                epubBook.resources.add(
                    Resource(
                        folder.readBytes(),
                        folder.name
                    )
                )
            }
        }
        return contentModel
    }

    private fun setAssets(book: Book, epubBook: EpubBook): String {
        epubBook.resources.add(
            Resource(
                appCtx.assets.open("epub/fonts.css").readBytes(),
                "Styles/fonts.css"
            )
        )
        // R8：把当前阅读样式快照追加到 main.css（chapter.html 已引用该表 ⇒ 零模板改动）
        val mainCssBytes = appCtx.assets.open("epub/main.css").readBytes()
        val cssBytes = if (includeReaderStyle) {
            mainCssBytes + io.legado.app.help.export.ReaderStyleCss
                .build(io.legado.app.help.export.ReaderStyleCss.fromReadBookConfig())
                .toByteArray(Charsets.UTF_8)
        } else {
            mainCssBytes
        }
        epubBook.resources.add(Resource(cssBytes, "Styles/main.css"))
        epubBook.resources.add(
            Resource(
                appCtx.assets.open("epub/logo.png").readBytes(),
                "Images/logo.png"
            )
        )
        epubBook.addSection(
            getString(R.string.img_cover),
            ResourceUtil.createPublicResource(
                book.name,
                book.getRealAuthor(),
                book.getDisplayIntro(),
                book.kind,
                book.wordCount,
                String(appCtx.assets.open("epub/cover.html").readBytes()),
                "Text/cover.html"
            )
        )
        epubBook.addSection(
            getString(R.string.book_intro),
            ResourceUtil.createPublicResource(
                book.name,
                book.getRealAuthor(),
                book.getDisplayIntro(),
                book.kind,
                book.wordCount,
                String(appCtx.assets.open("epub/intro.html").readBytes()),
                "Text/intro.html"
            )
        )
        return String(appCtx.assets.open("epub/chapter.html").readBytes())
    }

    private fun setCover(book: Book, epubBook: EpubBook) {
        kotlin.runCatching {
            val file = Glide.with(this)
                .asFile()
                .load(book.getDisplayCover())
                .submit()
                .get()
            val provider = LazyResourceProvider { _ ->
                file.inputStream()
            }
            epubBook.coverImage = LazyResource(provider, "Images/cover.jpg")
        }.onFailure {
            AppLog.put("获取书籍封面出错\n${it.localizedMessage}", it)
        }
    }

    private suspend fun setEpubContent(
        contentModel: String,
        book: Book,
        epubBook: EpubBook
    ) = coroutineScope {
        //正文
        val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
        val contentProcessor = ContentProcessor.get(book)
        val replaceBook = book.toReplaceBook()
        val threads = if (AppConfig.parallelExportBook) {
            AppConst.MAX_THREAD
        } else {
            1
        }
        var parentSection: TOCReference? = null
        // R2（B1，2026-09-23）：统计「非卷章节正文为空」的章节数，供导出结果日志（原缺陷把这类章节
        // 的正文写成字符串字面量 "null"，被当作正文导出到 EPUB）。
        val emptyContentCount = java.util.concurrent.atomic.AtomicInteger(0)
        flow {
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEach { chapter ->
                emit(chapter)
            }
        }.mapAsyncIndexed(threads) { index, chapter ->
            // T1-46：单章失败只丢该章（占位文本），不再让 mapAsync 取消整个 flow
            kotlin.runCatching {
                val content = BookHelp.getContent(book, chapter)
                if (content == null && !chapter.isVolume) {
                    emptyContentCount.incrementAndGet()
                    throw NoStackTraceException("正文为空")
                }
                val (contentFix, resources) = fixPic(
                    book,
                    epubChapterContent(content),
                    chapter
                )
                // 不导出vip标识
                chapter.isVip = false
                val content1 = contentProcessor
                    .getContent(
                        book,
                        chapter,
                        contentFix,
                        includeTitle = false,
                        useReplace = useReplace,
                        chineseConvert = false,
                        reSegment = false
                    ).toString()
                val title = chapter.run {
                    // 不导出vip标识
                    isVip = false
                    getDisplayTitle(
                        contentProcessor.getTitleReplaceRules(),
                        useReplace = useReplace,
                        replaceBook = replaceBook
                    )
                }
                val chapterResource = ResourceUtil.createChapterResource(
                    title.replace("\uD83D\uDD12", ""),
                    content1,
                    contentModel,
                    "Text/chapter_${index}.html"
                )
                ExportChapter(title, chapterResource, resources, chapter)
            }.getOrElse { e ->
                AppLog.put("导出 EPUB 章节失败：${book.name}/${chapter.title}\n${e.localizedMessage}", e)
                val title = chapter.title.ifBlank { "第${index + 1}章" }
                ExportChapter(
                    title,
                    ResourceUtil.createChapterResource(
                        title,
                        CHAPTER_FAILED_PLACEHOLDER,
                        contentModel,
                        "Text/chapter_${index}.html"
                    ),
                    arrayListOf(),
                    chapter,
                    failed = true
                )
            }
        }.collectIndexed { index, exportChapter ->
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            exportProgress[book.bookUrl] = index
            ExportChapterStats.countChapter(exportChapter.failed)
            val (title, chapterResource, resources, chapter) = exportChapter
            epubBook.resources.addAll(resources)
            if (chapter.isVolume) {
                parentSection = epubBook.addSection(title, chapterResource)
            } else if (parentSection == null) {
                epubBook.addSection(title, chapterResource)
            } else {
                epubBook.addSection(parentSection, title, chapterResource)
            }
        }
        // R2（B1，2026-09-23）：导出结果日志——空正文章节计数，便于定位「源规则取不到正文」的章节
        val emptyCount = emptyContentCount.get()
        if (emptyCount > 0) {
            io.legado.app.constant.AppLog.put("导出 EPUB：$emptyCount 个非卷章节正文为空，已按空正文导出")
        }
    }

    data class ExportChapter(
        val title: String,
        val chapterResource: Resource,
        val resources: ArrayList<Resource>,
        val chapter: BookChapter,
        /** T1-46：该章正文获取/加工失败（已用占位文本代替）。 */
        val failed: Boolean = false
    )

    private fun fixPic(
        book: Book,
        content: String,
        chapter: BookChapter
    ): Pair<String, ArrayList<Resource>> {
        val data = StringBuilder("")
        val resources = arrayListOf<Resource>()
        content.split("\n").forEach { text ->
            var text1 = text
            val matcher = AppPattern.imgPattern.matcher(text)
            while (matcher.find()) {
                matcher.group(1)?.let {
                    val src = NetworkUtils.getAbsoluteURL(chapter.url, it)
                    val originalHref =
                        "${MD5Utils.md5Encode16(src)}.${BookHelp.getImageSuffix(src)}"
                    val href =
                        "Images/${MD5Utils.md5Encode16(src)}.${BookHelp.getImageSuffix(src)}"
                    val vFile = BookHelp.getImage(book, src)
                    val fp = FileResourceProvider(vFile.parent)
                    if (vFile.exists()) {
                        val img = LazyResource(fp, href, originalHref)
                        resources.add(img)
                    }
                    text1 = text1.replace(src, "../${href}")
                }
            }
            data.append(text1).append("\n")
        }
        return data.toString() to resources
    }

    private fun setEpubMetadata(book: Book, epubBook: EpubBook) {
        val metadata = Metadata()
        metadata.titles.add(book.name)//书籍的名称
        metadata.authors.add(Author(book.getRealAuthor()))//书籍的作者
        metadata.language = "zh"//数据的语言
        metadata.dates.add(Date())//数据的创建日期
        metadata.publishers.add("Legado")//数据的创建者
        metadata.descriptions.add(book.getDisplayIntro())//书籍的简介
        //metadata.subjects.add("")//书籍的主题，在静读天下里面有使用这个分类书籍
        epubBook.metadata = metadata
    }

    //////end of EPUB

    //////start of custom exporter
    /**
     * 自定义Exporter
     * @param scope 导出范围
     * @param size epub 文件包含最大章节数
     */
    inner class CustomExporter(scopeStr: String, private val size: Int) {

        private var scope = parseExportScope(scopeStr)

        /**
         * 导出Epub
         * @param path 导出的路径
         * @param book 书籍
         */
        suspend fun export(
            path: String,
            book: Book
        ) {
            exportProgress[book.bookUrl] = 0
            exportMsg.remove(book.bookUrl)
            postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
            val currentTimeMillis = System.currentTimeMillis()
            val count = appDb.bookChapterDao.getChapterCount(book.bookUrl)
            scope = scope.filter { it < count }.toHashSet()
            // 范围全非法或书籍当前无章节 ⇒ epubCountForExport(0, size)=0，
            // createEpubs 的 1..0 循环不执行、epubList 为空，原实现静默结束并上报成功。
            requireExportScopeNonEmpty(scope)

            val fileDoc = FileDoc.fromDir(path)

            val (contentModel, epubList) = createEpubs(book, fileDoc)
            var progressBar = 0.0
            epubList.forEachIndexed { index, ep ->
                val (filename, epubBook) = ep
                //设置正文
                setEpubContent(
                    contentModel,
                    book,
                    epubBook,
                    index
                ) { _, _ ->
                    // 将章节写入内存时更新进度条
                    postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
                    progressBar += book.totalChapterNum.toDouble() / scope.size / 2
                    exportProgress[book.bookUrl] = progressBar.toInt()
                }
                save2Drive(filename, epubBook, fileDoc) { total, _ ->
                    //写入硬盘时更新进度条
                    progressBar += book.totalChapterNum.toDouble() / epubList.size / total / 2
                    postEvent(EventBus.EXPORT_BOOK, book.bookUrl)
                    exportProgress[book.bookUrl] = progressBar.toInt()
                }
            }

            val elapsed = System.currentTimeMillis() - currentTimeMillis
            AppLog.put("分割导出书籍 ${book.name} 一共耗时 $elapsed")
        }


        /**
         * 设置epub正文
         *
         * @param contentModel 正文模板
         * @param book 书籍
         * @param epubBook 分割后的epub
         * @param epubBookIndex 分割后的epub序号
         */
        private suspend fun setEpubContent(
            contentModel: String,
            book: Book,
            epubBook: EpubBook,
            epubBookIndex: Int,
            updateProgress: (chapterList: MutableList<BookChapter>, index: Int) -> Unit
        ) {
            //正文
            val useReplace = AppConfig.exportUseReplace && book.getUseReplaceRule()
            val contentProcessor = ContentProcessor.get(book)
            val replaceBook = book.toReplaceBook()
            var chapterList: MutableList<BookChapter> = ArrayList()
            appDb.bookChapterDao.getChapterList(book.bookUrl).forEachIndexed { index, chapter ->
                if (scope.contains(index)) {
                    chapterList.add(chapter)
                }
                if (scope.size == chapterList.size) {
                    return@forEachIndexed
                }
            }
            // val totalChapterNum = book.totalChapterNum / scope.size
            if (chapterList.isEmpty()) {
                throw RuntimeException("书籍<${book.name}>(${epubBookIndex + 1})未找到章节信息")
            }
            // 以**实际已收集章节数**为切片上界：用户范围含非法项、或导出期间目录被刷新导致
            // 章节数变少时，直接按 scope.size 切片会让后续 subList 越界崩溃。
            val range = exportSlice(chapterList.size, epubBookIndex, size)
            if (range.isEmpty()) {
                throw RuntimeException("书籍<${book.name}>(${epubBookIndex + 1})导出范围超出实际章节数")
            }
            chapterList = chapterList.subList(range.first, range.last + 1)
            chapterList.forEachIndexed { index, chapter ->
                currentCoroutineContext().ensureActive()
                updateProgress(chapterList, index)
                // T1-46：单章失败只写占位段，继续导出其余章
                val result = kotlin.runCatching {
                    BookHelp.getContent(book, chapter).let { content ->
                        val (contentFix, resources) = fixPic(
                            book,
                            content ?: if (chapter.isVolume) "" else "null",
                            chapter
                        )
                        epubBook.resources.addAll(resources)
                        val content1 = contentProcessor
                            .getContent(
                                book,
                                chapter,
                                contentFix,
                                includeTitle = false,
                                useReplace = useReplace,
                                chineseConvert = false,
                                reSegment = false
                            ).toString()
                        val title = chapter.run {
                            // 不导出vip标识
                            isVip = false
                            getDisplayTitle(
                                contentProcessor.getTitleReplaceRules(),
                                useReplace = useReplace,
                                replaceBook = replaceBook
                            )
                        }
                        epubBook.addSection(
                            title,
                            ResourceUtil.createChapterResource(
                                title.replace("\uD83D\uDD12", ""),
                                content1,
                                contentModel,
                                "Text/chapter_${index}.html"
                            )
                        )
                    }
                }
                if (result.isFailure) {
                    val e = result.exceptionOrNull()
                    AppLog.put(
                        "导出 EPUB 章节失败：${book.name}/${chapter.title}\n${e?.localizedMessage}", e
                    )
                    val title = chapter.title.ifBlank { "第${index + 1}章" }
                    epubBook.addSection(
                        title,
                        ResourceUtil.createChapterResource(
                            title,
                            CHAPTER_FAILED_PLACEHOLDER,
                            contentModel,
                            "Text/chapter_${index}.html"
                        )
                    )
                }
                ExportChapterStats.countChapter(result.isFailure)
            }
        }

        /**
         * 创建多个epub 对象
         *
         * 分割epub时，一个书籍需要创建多个epub对象
         * @param book 书籍
         * @param fileDoc 导出文件夹文档
         *
         * @return <内容模板字符串, <epub文件名, epub对象>>
         */
        private fun createEpubs(
            book: Book,
            fileDoc: FileDoc
        ): Pair<String, List<Pair<String, EpubBook>>> {
            val paresNumOfEpub = epubCountForExport(scope.size, size)
            val result: MutableList<Pair<String, EpubBook>> = ArrayList(paresNumOfEpub)
            var contentModel = ""
            for (i in 1..paresNumOfEpub) {
                val filename = book.getExportFileName("epub", i)
                fileDoc.find(filename)?.delete()

                val epubBook = EpubBook()
                epubBook.version = "2.0"
                //set metadata
                setEpubMetadata(book, epubBook)
                //set cover
                setCover(book, epubBook)
                //set css
                contentModel = setAssets(fileDoc, book, epubBook)

                // add epubBook
                result.add(Pair(filename, epubBook))
            }
            return Pair(contentModel, result)
        }

        /**
         * 保存文件到 设备
         */
        private suspend fun save2Drive(
            filename: String,
            epubBook: EpubBook,
            fileDoc: FileDoc,
            callback: (total: Int, progress: Int) -> Unit
        ) {
            val bookDoc = fileDoc.createFileIfNotExist(filename)
            bookDoc.openOutputStream().getOrThrow().buffered().use { bookOs ->
                EpubWriter()
                    .setCallback(object : EpubWriterProcessor.Callback {
                        override fun onProgressing(total: Int, progress: Int) {
                            callback(total, progress)
                        }
                    })
                    .write(epubBook, bookOs)
            }

            if (AppConfig.exportToWebDav) {
                // 导出到webdav
                AppWebDav.exportWebDav(bookDoc.uri, filename)
            }
        }
    }
}

/**
 * 解析自定义导出范围（`1,3-5` 这类 **1 基**表达式），返回 0 基下标集合。
 *
 * 健壮性要求（原实现直接 `toInt()`）：用户输入含空段（`1,,3`）、非数字（`abc`）、
 * 全角字符或章节号 0/负数时抛 NumberFormatException / 混入 -1 下标 ⇒ 整个导出任务崩溃。
 * 现改为「非法段忽略」，且**只接受 ≥1** 的章节号（0 与负数不可能指向真实章节，
 * 混入后会让「收集到的章节数 < scope.size」，后续按 scope.size 切片时 subList 越界）。
 */
internal fun parseExportScope(scope: String): Set<Int> {
    val result = linkedSetOf<Int>()
    for (raw in scope.split(",")) {
        val token = raw.trim()
        if (token.isEmpty()) continue
        val v = token.split("-")
        if (v.size != 2) {
            token.toIntOrNull()?.let { if (it >= 1) result.add(it - 1) }
            continue
        }
        val left = v[0].trim().toIntOrNull()
        val right = v[1].trim().toIntOrNull()
        if (left == null || right == null) {
            AppLog.put("Error expression : $raw; 非数字范围")
            continue
        }
        if (left > right) {
            AppLog.put("Error expression : $raw; left > right")
            continue
        }
        for (i in left..right) if (i >= 1) result.add(i - 1)
    }
    return result
}

/**
 * 分割导出时单个 EPUB 的章节切片（半开区间 `[first, last+1)`；无章节时返回 [IntRange.EMPTY]）。
 *
 * 上界取**实际已收集章节数**而不是用户范围条数：范围含非法项或导出期间目录被刷新时，
 * 用 `scope.size` 做上界会让 `subList` 越界（崩溃而非可读报错）。
 */
internal fun exportSlice(chapterCount: Int, epubIndex: Int, size: Int): IntRange {
    if (chapterCount <= 0 || size <= 0 || epubIndex < 0) return IntRange.EMPTY
    val start = (epubIndex.toLong() * size).coerceAtMost(chapterCount.toLong()).toInt()
    val end = ((epubIndex + 1).toLong() * size).coerceAtMost(chapterCount.toLong()).toInt()
    return if (start >= end) IntRange.EMPTY else start until end
}

/**
 * 分割导出应生成的文件数。
 *
 * `size` 来自用户输入（`CacheActivity` 用 `toIntOrNull() ?: 1`，可得到 0 或负数）：
 * 原实现 `total % size` 在 size=0 时**除零崩溃**，size<0 时得出负数 ⇒ 创建循环一个文件都不执行，
 * 表现为「导出成功但没有任何文件」。现把非法分割数收敛为单文件。
 */
internal fun epubCountForExport(total: Int, size: Int): Int {
    if (total <= 0) return 0
    // 非法分割数（0/负数）按「一个文件装全部章节」处理，既避免除零也不静默产出 0 个文件
    if (size <= 0) return 1
    // Long 运算防止 total + size - 1 在 size 接近 Int.MAX_VALUE 时溢出成负数
    return ((total.toLong() + size - 1) / size).toInt()
}

/**
 * 自定义导出范围必须有可导出章节（纯函数，便于 JVM 单测）。
 *
 * 用户输入全为非法项（`abc` / `0` / `3-1`）或书籍当前无章节时，过滤后 scope 为空 ⇒
 * [epubCountForExport] 返回 0 ⇒ `createEpubs` 的 `1..0` 循环不执行、epubList 为空，
 * 导出流程静默结束并上报成功，用户拿不到任何文件且没有任何提示。
 * 在此提前给出可读错误，让调用方按「导出失败」反馈。
 */
internal fun requireExportScopeNonEmpty(scope: Set<Int>) {
    if (scope.isEmpty()) {
        throw NoStackTraceException("导出范围为空（书籍无章节或范围全部无效），未生成文件")
    }
}
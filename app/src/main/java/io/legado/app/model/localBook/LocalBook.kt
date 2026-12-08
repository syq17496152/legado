package io.legado.app.model.localBook

import android.net.Uri
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.EmptyFileException
import io.legado.app.exception.NoBooksDirException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.addType
import io.legado.app.help.book.archiveName
import io.legado.app.help.book.getArchiveUri
import io.legado.app.help.book.getLocalUri
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isArchive
import io.legado.app.help.book.isCbz
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.book.isMobi
import io.legado.app.help.importer.ImportConverter
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.isUmd
import io.legado.app.help.book.removeLocalUriCache
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.help.storage.StorageAccess
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.epubcore.facade.EpubCoreProvider
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking
import org.apache.commons.text.StringEscapeUtils
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.util.regex.Pattern
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext

/**
 * 书籍文件导入 目录正文解析
 * 支持在线文件(txt epub umd 压缩文件 本地文件
 */
object LocalBook {

    private val nameAuthorPatterns = arrayOf(
        Pattern.compile("(.*?)《([^《》]+)》.*?作者：(.*)"),
        Pattern.compile("(.*?)《([^《》]+)》(.*)"),
        Pattern.compile("(^)(.+) 作者：(.+)$"),
        Pattern.compile("(^)(.+) by (.+)$")
    )

    @Throws(FileNotFoundException::class, SecurityException::class)
    fun getBookInputStream(book: Book): InputStream {
        val uri = book.getLocalUri()
        val inputStream = uri.inputStream(appCtx).getOrNull()
            ?: let {
                book.removeLocalUriCache()
                val localArchiveUri = book.getArchiveUri()
                val webDavUrl = book.getRemoteUrl()
                if (localArchiveUri != null) {
                    // 重新导入对应的压缩包
                    importArchiveFile(localArchiveUri, book.originName) {
                        it.contains(book.originName)
                    }.firstOrNull()?.let {
                        getBookInputStream(it)
                    }
                } else if (webDavUrl != null && downloadRemoteBook(book)) {
                    // 下载远程链接
                    getBookInputStream(book)
                } else {
                    null
                }
            }
        if (inputStream != null) return inputStream
        book.removeLocalUriCache()
        throw FileNotFoundException("${uri.path} 文件不存在")
    }

    fun getLastModified(book: Book): Result<Long> {
        return kotlin.runCatching {
            val uri = book.bookUrl.toUri()
            if (uri.isContentScheme()) {
                return@runCatching DocumentFile.fromSingleUri(appCtx, uri)!!.lastModified()
            }
            val file = File(uri.path!!)
            if (file.exists()) {
                return@runCatching file.lastModified()
            }
            throw FileNotFoundException("${uri.path} 文件不存在")
        }
    }

    @Throws(TocEmptyException::class)
    fun getChapterList(book: Book): ArrayList<BookChapter> {
        // N-01：CBZ 漫画整本一章
        if (book.isCbz) {
            val chapter = cbzChapter(book)
            book.totalChapterNum = 1
            book.latestChapterTitle = chapter.title
            book.durChapterTitle = chapter.title
            book.latestChapterTime = System.currentTimeMillis()
            return arrayListOf(chapter)
        }
        val chapters = when {
            book.isEpub -> {
                // 目录必须与分页引擎同源：核心引擎模式下 DB 目录若来自旧引擎（epublib），
                // 两套解析对封面/nav/卷标题/重复 href 处理不同，索引会与核心自建章节错位（错章/越界）。
                // 核心解析失败时回退旧引擎，保证仍能打开书籍。
                val coreChapters = if (AppConfig.useExperimentalEpubCore) {
                    kotlin.runCatching { EpubCoreProvider.getChapterList(book) }
                        .onFailure { AppLog.put("EPUB core 目录解析失败，回退旧引擎", it) }
                        .getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                coreChapters ?: EpubFile.getChapterList(book)
            }

            book.isMarkdown -> {
                MdFile.getChapterList(book)
            }

            book.isUmd -> {
                UmdFile.getChapterList(book)
            }

            book.isPdf -> {
                PdfFile.getChapterList(book)
            }

            book.isMobi -> {
                MobiFile.getChapterList(book)
            }

            else -> {
                TextFile.getChapterList(book)
            }
        }
        if (chapters.isEmpty()) {
            throw TocEmptyException(appCtx.getString(R.string.chapter_list_empty))
        }
        val list = ArrayList(LinkedHashSet(chapters))
        list.forEachIndexed { index, bookChapter ->
            bookChapter.index = index
            if (bookChapter.title.isEmpty()) {
                bookChapter.title = "无标题章节"
            }
        }
        val replaceRules = ContentProcessor.get(book).getTitleReplaceRules()
        val replaceBook = book.toReplaceBook()
        book.durChapterTitle = list.getOrElse(book.durChapterIndex) { list.last() }
            .getDisplayTitle(
                replaceRules,
                book.getUseReplaceRule(),
                replaceBook = replaceBook
            )
        book.latestChapterTitle =
            list.getOrElse(book.simulatedTotalChapterNum() - 1) { list.last() }
                .getDisplayTitle(
                    replaceRules,
                    book.getUseReplaceRule(),
                    replaceBook = replaceBook
                )
        book.totalChapterNum = list.size
        book.latestChapterTime = System.currentTimeMillis()
        return list
    }

    fun getContent(book: Book, chapter: BookChapter): String? {
        // N-01：CBZ 漫画正文为 `<img>` 列表；优先读缓存，缺失（缓存被清）时按图片目录重建
        if (book.isCbz) {
            val cached = File(BookHelp.getCacheDir(book), chapter.getFileName())
            if (cached.exists()) return cached.readText().ifEmpty { null }
            return rebuildCbzContent(book, chapter)
        }
        var content = try {
            when {
                book.isEpub -> {
                    EpubFile.getContent(book, chapter)
                }

                book.isMarkdown -> {
                    MdFile.getContent(book, chapter)
                }

                book.isUmd -> {
                    UmdFile.getContent(book, chapter)
                }

                book.isPdf -> {
                    PdfFile.getContent(book, chapter)
                }

                book.isMobi -> {
                    MobiFile.getContent(book, chapter)
                }

                else -> {
                    TextFile.getContent(book, chapter)
                }
            }
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("获取本地书籍内容失败\n${e.localizedMessage}", e)
            "获取本地书籍内容失败\n${e.localizedMessage}"
        }
        if (book.isEpub) {
            content ?: return null
            if (content.indexOf('&') > -1) {
                content = content.replace("&lt;img", "&lt; img", true)
                return StringEscapeUtils.unescapeHtml4(content)
            }
        }

        if (content.isNullOrEmpty() && !chapter.isVolume) {
            return null
        }

        return content
    }

    fun getCoverPath(book: Book): String {
        return getCoverPath(book.bookUrl)
    }

    private fun getCoverPath(bookUrl: String): String {
        return FileUtils.getPath(
            appCtx.externalFiles,
            "covers",
            "${MD5Utils.md5Encode16(bookUrl)}.jpg"
        )
    }

    /**
     * 下载在线的文件并自动导入到阅读（txt umd epub)
     */
    suspend fun importFileOnLine(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Book {
        return importFile(saveBookFile(str, fileName, source))
    }

    /**
     * 导入本地文件
     */
    fun importFile(uri: Uri): Book {
        // R-MOZ-03：html/htm/md 等非原生格式先转成最小 EPUB，再走既有链路（其余格式原样返回）
        val effectiveUri = ImportConverter.maybeConvert(uri)
        val bookUrl: String
        //updateTime变量不要修改,否则会导致读取不到缓存
        val (fileName, _, _, updateTime, _) = FileDoc.fromUri(effectiveUri, false).apply {
            if (size == 0L) throw EmptyFileException("Unexpected empty File")

            bookUrl = toString()
        }
        // N-01：CBZ 本地漫画走隔离导入分支，不进入 TXT/EPUB 既有分发
        if (fileName.endsWith(".cbz", true)) {
            return importCbzBook(effectiveUri, bookUrl, fileName, updateTime)
        }
        var book = runBlocking(IO) { appDb.bookDao.getBook(bookUrl) }
        if (book == null) {
            val nameAuthor = analyzeNameAuthor(fileName)
            book = Book(
                type = BookType.text or BookType.local,
                bookUrl = bookUrl,
                name = nameAuthor.first,
                author = nameAuthor.second,
                originName = fileName,
                latestChapterTime = updateTime,
                order = runBlocking(IO) { appDb.bookDao.minOrder - 1 }
            )
            upBookInfo(book)
            runBlocking(IO) { appDb.bookDao.insert(book) }
        } else {
            deleteBook(book, false)
            upBookInfo(book)
            // 触发 isLocalModified
            book.latestChapterTime = 0
            //已有书籍说明是更新,删除原有目录
            runBlocking(IO) { appDb.bookChapterDao.delByBook(bookUrl) }
        }
        return book
    }

    fun upBookInfo(book: Book) {
        when {
            book.isEpub -> EpubFile.upBookInfo(book)
            book.isMarkdown -> MdFile.upBookInfo(book)
            book.isUmd -> UmdFile.upBookInfo(book)
            book.isPdf -> PdfFile.upBookInfo(book)
            book.isMobi -> MobiFile.upBookInfo(book)
        }
    }

    /** N-01：导入 `.cbz` 本地漫画为图片书（整本一章），复用 [CbzArchive] 安全解压。 */
    private fun importCbzBook(uri: Uri, bookUrl: String, fileName: String, updateTime: Long): Book {
        val nameAuthor = analyzeNameAuthor(fileName)
        var book = runBlocking(IO) { appDb.bookDao.getBook(bookUrl) }
        if (book == null) {
            book = Book(
                type = BookType.image or BookType.local,
                bookUrl = bookUrl,
                name = nameAuthor.first,
                author = nameAuthor.second,
                originName = fileName,
                latestChapterTime = updateTime,
                order = runBlocking(IO) { appDb.bookDao.minOrder - 1 },
            )
            runBlocking(IO) { appDb.bookDao.insert(book) }
        } else {
            // 更新：清旧目录与章，重新解压
            runBlocking(IO) { appDb.bookChapterDao.delByBook(bookUrl) }
            book.type = BookType.image or BookType.local
            book.originName = fileName
            book.latestChapterTime = updateTime
        }
        val pages = extractCbzPages(uri, book)
        val chapter = cbzChapter(book)
        val contentFile = File(BookHelp.getCacheDir(book), chapter.getFileName())
        contentFile.parentFile?.mkdirs()
        contentFile.writeText(CbzArchive.buildImageContent(pages))
        book.totalChapterNum = 1
        book.latestChapterTitle = chapter.title
        book.durChapterTitle = chapter.title
        book.durChapterIndex = 0
        runBlocking(IO) {
            appDb.bookDao.update(book)
            appDb.bookChapterDao.insert(chapter)
        }
        return book
    }

    /** 把 URI 内容物化到临时文件后交由 [CbzArchive] 解压（兼容 SAF content://）。 */
    private fun extractCbzPages(uri: Uri, book: Book): List<File> {
        val tmp = File.createTempFile("cbz_", ".cbz", appCtx.cacheDir)
        try {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            } ?: throw NoStackTraceException("无法读取 CBZ 文件")
            val pagesDir = File(BookHelp.getCacheDir(book), "cbz")
            return CbzArchive.extractImages(tmp, pagesDir)
        } finally {
            tmp.delete()
        }
    }

    private fun cbzChapter(book: Book): BookChapter = BookChapter(
        url = "cbz:${book.bookUrl}",
        title = book.name.ifBlank { "本地漫画" },
        index = 0,
        bookUrl = book.bookUrl,
        baseUrl = book.bookUrl,
    )

    /** 缓存被清后按已解压图片目录重建章节正文。 */
    private fun rebuildCbzContent(book: Book, chapter: BookChapter): String? {
        val pagesDir = File(BookHelp.getCacheDir(book), "cbz")
        val pages = pagesDir.listFiles()
            ?.filter { it.isFile && CbzArchive.isImageEntry(it.name) }
            ?.sortedWith { a, b -> CbzArchive.naturalCompare(a.name, b.name) }
            ?: return null
        if (pages.isEmpty()) return null
        val content = CbzArchive.buildImageContent(pages)
        val cached = File(BookHelp.getCacheDir(book), chapter.getFileName())
        cached.parentFile?.mkdirs()
        cached.writeText(content)
        return content
    }

    /* 导入压缩包内的书籍 */
    fun importArchiveFile(
        archiveFileUri: Uri,
        saveFileName: String? = null,
        filter: ((String) -> Boolean)? = null
    ): List<Book> {
        val archiveFileDoc = FileDoc.fromUri(archiveFileUri, false)
        val files = ArchiveUtils.deCompress(archiveFileDoc, filter = filter)
        if (files.isEmpty()) {
            throw NoStackTraceException(appCtx.getString(R.string.unsupport_archivefile_entry))
        }
        return files.map {
            saveBookFile(FileInputStream(it), saveFileName ?: it.name).let { uri ->
                importFile(uri).apply {
                    //附加压缩包名称 以便解压文件被删后再解压
                    origin = "${BookType.localTag}::${archiveFileDoc.name}"
                    addType(BookType.archive)
                    save()
                }
            }
        }
    }

    /* 批量导入 支持自动导入压缩包的支持书籍 */
    fun importFiles(uri: Uri): List<Book> {
        val books = mutableListOf<Book>()
        val fileDoc = FileDoc.fromUri(uri, false)
        if (ArchiveUtils.isArchive(fileDoc.name)) {
            books.addAll(
                importArchiveFile(uri) {
                    it.matches(AppPattern.bookFileRegex)
                }
            )
        } else {
            books.add(importFile(uri))
        }
        return books
    }

    fun importFiles(uris: List<Uri>) {
        var errorCount = 0
        uris.forEach { uri ->
            val fileDoc = FileDoc.fromUri(uri, false)
            kotlin.runCatching {
                if (ArchiveUtils.isArchive(fileDoc.name)) {
                    importArchiveFile(uri) {
                        it.matches(AppPattern.bookFileRegex)
                    }
                } else {
                    importFile(uri)
                }
            }.onFailure {
                AppLog.put("ImportFile Error:\nFile $fileDoc\n${it.localizedMessage}", it)
                errorCount += 1
            }
        }
        if (errorCount == uris.size) {
            throw NoStackTraceException("ImportFiles Error:\nAll input files occur error")
        }
    }

    /**
     * 从文件分析书籍必要信息（书名 作者等）
     */
    private fun analyzeNameAuthor(fileName: String): Pair<String, String> {
        val tempFileName = fileName.substringBeforeLast(".")
        var name = ""
        var author = ""
        if (!AppConfig.bookImportFileName.isNullOrBlank()) {
            try {
                //在用户脚本后添加捕获author、name的代码，只要脚本中author、name有值就会被捕获
                val js =
                    AppConfig.bookImportFileName + "\nJSON.stringify({author:author,name:name})"
                //在脚本中定义如何分解文件名成书名、作者名
                val jsonStr = RhinoScriptEngine.run {
                    val bindings = ScriptBindings()
                    bindings["src"] = tempFileName
                    eval(js, bindings)
                }.toString()
                val bookMess = GSON.fromJsonObject<HashMap<String, String>>(jsonStr)
                    .getOrThrow()
                name = bookMess["name"] ?: ""
                author = bookMess["author"]?.takeIf { it.length != tempFileName.length } ?: ""
            } catch (e: Exception) {
                AppLog.put("执行导入文件名规则出错\n${e.localizedMessage}", e)
            }
        }
        if (name.isBlank()) {
            for (pattern in nameAuthorPatterns) {
                pattern.matcher(tempFileName).takeIf { it.find() }?.run {
                    name = group(2)!!
                    val group1 = group(1) ?: ""
                    val group3 = group(3) ?: ""
                    author = BookHelp.formatBookAuthor(group1 + group3)
                    return Pair(name, author)
                }
            }
            name = BookHelp.formatBookName(tempFileName)
            author = BookHelp.formatBookAuthor(tempFileName.replace(name, ""))
                .takeIf { it.length != tempFileName.length } ?: ""
        }
        return Pair(name, author)
    }

    fun deleteBook(book: Book, deleteOriginal: Boolean) {
        kotlin.runCatching {
            BookHelp.clearCache(book)
            if (!book.coverUrl.isNullOrEmpty()) {
                FileUtils.delete(book.coverUrl!!)
            }
            if (deleteOriginal) {
                if (book.bookUrl.isContentScheme()) {
                    val uri = book.bookUrl.toUri()
                    DocumentFile.fromSingleUri(appCtx, uri)?.delete()
                } else {
                    FileUtils.delete(book.bookUrl)
                }
            }
        }
    }

    /**
     * 下载在线的文件
     */
    suspend fun saveBookFile(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Uri {
        // 保存位置由 saveBookFile(inputStream) 内部统一解析（含全盘权限公共目录与回退），
        // 此处不再以 defaultBookTreeUri 是否为空做前置拦截 —— 否则开了全盘权限但没有
        // SAF 目录的用户会被误判为「未设置书籍目录」。
        val inputStream = when {
            str.isAbsUrl() -> AnalyzeUrl(
                str, source = source, callTimeout = 0,
                coroutineContext = currentCoroutineContext()
            ).getInputStreamAwait()

            str.isDataUrl() -> ByteArrayInputStream(
                Base64.decode(
                    str.substringAfter("base64,"),
                    Base64.DEFAULT
                )
            )

            else -> throw NoStackTraceException("在线导入书籍支持http/https/DataURL")
        }
        return saveBookFile(inputStream, fileName)
    }

    @Throws(SecurityException::class)
    fun saveBookFile(
        inputStream: InputStream,
        fileName: String
    ): Uri {
        // 路径穿越防护：Web/MCP 传入的 fileName 会被直接拼进保存目录，必须先只留 basename
        val safeFileName = sanitizeFileName(fileName)
        // 按「显式保存目录 → 已授权目录 → 全盘权限公共目录 → 私有目录」解析可写位置。
        // 只剩私有目录时仍抛 NoBooksDirException：私有目录用户不可见，静默写入等于丢书，
        // 必须让 UI 引导用户设置公共目录（原实现同样抛此异常，语义保持一致）。
        val target = StorageAccess.resolveSaveDir()
        if (target.isPrivate) throw NoBooksDirException()
        inputStream.use {
            return if (target.isContent) {
                val treeUri = target.value.toUri()
                val treeDoc = DocumentFile.fromTreeUri(appCtx, treeUri)
                    ?: throw SecurityException("请重新设置书籍保存位置\nPermission Denial")
                var doc = treeDoc.findFile(safeFileName)
                if (doc == null) {
                    doc = treeDoc.createFile(FileUtils.getMimeType(safeFileName), safeFileName)
                        ?: throw SecurityException("请重新设置书籍保存位置\nPermission Denial")
                }
                appCtx.contentResolver.openOutputStream(doc.uri)!!.use { oStream ->
                    it.copyTo(oStream)
                }
                doc.uri
            } else {
                try {
                    val dir = File(target.value)
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw SecurityException("请重新设置书籍保存位置\nPermission Denial")
                    }
                    val file = dir.getFile(safeFileName)
                    // 原子写：先写同目录 .part 再 rename 替换，避免写盘中途失败把既有书籍文件截断（原书不可恢复）。
                    // rename 失败（极少数跨卷/占用）才退化为复制覆盖；此时旧文件仍完整存在于 .part 之前。
                    val tmp = File(dir, "$safeFileName.part")
                    try {
                        FileOutputStream(tmp).use { oStream ->
                            it.copyTo(oStream)
                        }
                        if (!tmp.renameTo(file)) {
                            tmp.copyTo(file, overwrite = true)
                            tmp.delete()
                        }
                    } catch (e: Throwable) {
                        tmp.delete()
                        throw e
                    }
                    Uri.fromFile(file)
                } catch (e: FileNotFoundException) {
                    throw SecurityException("请重新设置书籍保存位置\nPermission Denial\n$e").apply {
                        addSuppressed(e)
                    }
                }
            }
        }
    }

    fun isOnBookShelf(
        fileName: String
    ): Boolean {
        return runBlocking(IO) { appDb.bookDao.hasFile(fileName) }
    }

    /**
     * 文件名净化（路径穿越防护）。
     *
     * Web/MCP 的 `fileName` 参数会直接拼进书籍保存目录（`dir.getFile(fileName)`），
     * 未净化时 `../../x` 可写出到书籍目录之外。这里只保留 basename 并剥离控制字符；
     * 空/`.`/`..` 退化为 `unnamed`（保留后缀由调用方传入的名字决定）。
     */
    internal fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 0x20 }
            .trim()
        return if (base.isEmpty() || base == "." || base == "..") "unnamed" else base
    }

    //文件类书源 合并在线书籍信息 在线 > 本地
    fun mergeBook(localBook: Book, onLineBook: Book?): Book {
        onLineBook ?: return localBook
        localBook.name = onLineBook.name.ifBlank { localBook.name }
        localBook.author = onLineBook.author.ifBlank { localBook.author }
        localBook.coverUrl = onLineBook.coverUrl
        localBook.intro =
            if (onLineBook.intro.isNullOrBlank()) localBook.intro else onLineBook.intro
        localBook.save()
        return localBook
    }

    //下载book对应的远程文件 并更新Book
    private fun downloadRemoteBook(localBook: Book): Boolean {
        val webDavUrl = localBook.getRemoteUrl()
        if (webDavUrl.isNullOrBlank()) throw NoStackTraceException("Book file is not webDav File")
        try {
            AppConfig.defaultBookTreeUri
                ?: throw NoBooksDirException()
            // 兼容旧版链接
            val webdav: WebDav = kotlin.runCatching {
                WebDav.fromPath(webDavUrl)
            }.getOrElse {
                AppWebDav.authorization?.let { WebDav(webDavUrl, it) }
                    ?: throw WebDavException("Unexpected defaultBookWebDav")
            }
            val inputStream = runBlocking {
                webdav.downloadInputStream()
            }
            inputStream.use {
                if (localBook.isArchive) {
                    // 压缩包
                    val archiveUri = saveBookFile(it, localBook.archiveName)
                    val newBook = importArchiveFile(archiveUri, localBook.originName) { name ->
                        name.contains(localBook.originName)
                    }.first()
                    localBook.origin = newBook.origin
                    localBook.bookUrl = newBook.bookUrl
                } else {
                    // txt epub pdf umd
                    val fileUri = saveBookFile(it, localBook.originName)
                    localBook.bookUrl = FileDoc.fromUri(fileUri, false).toString()
                    localBook.save()
                }
            }
            return true
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("自动下载webDav书籍失败", e)
            return false
        }
    }

}

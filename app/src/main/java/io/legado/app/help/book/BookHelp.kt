package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.ai.AiImageGalleryManager
import io.legado.app.help.MemoryPressure
import io.legado.app.help.cache.CacheTierPolicy
import io.legado.app.help.config.AppConfig
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.text.similarity.JaccardSimilarity
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("unused", "ConstPropertyName")
object BookHelp {
    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private val downloadImages = ConcurrentHashMap<String, Mutex>()
    private val saveTextMutexes = ConcurrentHashMap<String, Mutex>()

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    fun getCacheDir(book: Book): File {
        return downloadDir.getFile(cacheFolderName, book.getFolderName())
    }

    /** W4-5.3：该书目录是否已有正文缓存（任一 `.nb` 文件）—— 自动追更的前置条件。 */
    fun hasAnyCachedContent(book: Book): Boolean {
        return getCacheDir(book).listFiles()
            ?.any { it.isFile && it.name.endsWith(".nb") } == true
    }

    fun clearCache() {
        FileUtils.delete(
            FileUtils.getPath(downloadDir, cacheFolderName)
        )
        // W4-5.4：全局清除 ⇒ 代次前进，在途写入落盘前会被判定为过期
        CacheWriteGuard.invalidateAll()
    }

    fun clearCache(book: Book) {
        val filePath = FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName())
        FileUtils.delete(filePath)
        // W4-5.4：本书清除 ⇒ 代次前进，避免在途写入把刚清掉的章节又写回来
        CacheWriteGuard.invalidate(book.bookUrl)
        // W4-5.2：手动清空缓存即解除「整本缓存免淘汰」标记，避免残留标记误导后续预算判定
        kotlin.runCatching {
            runBlocking(IO) {
                appDb.bookDao.getBook(book.bookUrl)?.takeIf { it.cachePinned }?.let {
                    it.cachePinned = false
                    appDb.bookDao.update(it)
                }
            }
        }
    }

    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName
        )
        FileUtils.move(oldFolderPath, newFolderPath)
    }

    /**
     * 目录刷新后迁移章节缓存文件(nb 主内容 + nr 去重标题标记)。
     * 实现见 [ChapterCacheRemapper]（含 T1-42 内容指纹闸门）。
     */
    fun remapContentCache(
        book: Book,
        oldChapters: List<BookChapter>,
        newChapters: List<BookChapter>
    ) {
        ChapterCacheRemapper.remap(book, oldChapters, newChapters)
    }

    /** 章节缓存文件定位（nb/nr），供迁移与指纹计算共用。 */
    internal fun getChapterCacheFile(book: Book, chapter: BookChapter, suffix: String): File {
        return downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            chapter.getFileName(suffix)
        )
    }

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            appDb.bookDao.all.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    if (!bookFolderNames.contains(bookFile.name)) {
                        FileUtils.delete(bookFile.absolutePath)
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
            // W4-5.2：三层磁盘预算淘汰（只动图片/音视频，正文永不淘汰）
            evictOverBudgetCaches()
        }
    }

    /**
     * W4-5.2（E2 / R-NS-22）：按磁盘预算淘汰**可重建**资源。
     *
     * 口径：`CacheTierPolicy` 只计划 IMAGE / AUDIO；正文（`.nb/.nr`）与清单等 OTHER 一律不动；
     * `Book.cachePinned`（整本缓存）的书整体豁免。日志只记数量，不落书名/目录名。
     */
    private fun evictOverBudgetCaches() {
        val budget = CacheTierPolicy.budgets(
            maxMemoryBytes = Runtime.getRuntime().maxMemory(),
            smallHeap = MemoryPressure.isSmallHeap
        )
        val pinnedFolders = appDb.bookDao.all
            .filter { it.cachePinned }
            .mapTo(hashSetOf()) { it.getFolderName() }
        val result = CacheBudgetSweeper.sweep(
            root = downloadDir.getFile(cacheFolderName),
            pinnedFolders = pinnedFolders,
            budget = budget
        )
        if (result.deletedFiles > 0) {
            AppLog.putInfo("缓存预算淘汰 ${result.deletedFiles} 个可重建文件（图片/音视频），正文保留")
        }
    }

    //清除已经看过的漫画数据
    private fun clearComicCache(book: Book) {
        //只处理漫画
        //为0的时候，不清除已缓存数据
        if (!book.isImage || AppConfig.imageRetainNum == 0) {
            return
        }
        //向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - AppConfig.imageRetainNum
        val endIndex = book.durChapterIndex + AppConfig.preDownloadNum
        val chapterList = runBlocking(IO) { appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex) }
        val imgNames = hashSetOf<String>()
        //获取需要保留章节的图片信息
        chapterList.forEach {
            val content = getContent(book, it)
            if (content != null) {
                val matcher = AppPattern.imgPattern.matcher(content)
                while (matcher.find()) {
                    val src = matcher.group(1) ?: continue
                    val mSrc = NetworkUtils.getAbsoluteURL(it.url, src)
                    imgNames.add("${MD5Utils.md5Encode16(mSrc)}.${getImageSuffix(mSrc)}")
                }
            }
        }
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName
        ).listFiles()?.forEach { imgFile ->
            if (!imgNames.contains(imgFile.name)) {
                imgFile.delete()
            }
        }
    }

    fun ensureLegacyContentAlias(
        book: Book,
        bookChapter: BookChapter,
        content: String? = null,
        suffix: String = "nb"
    ) {
        val legacyFile = getLegacyContentFile(book, bookChapter, suffix) ?: return
        if (legacyFile.exists() && legacyFile.length() > 0) return
        val sourceFile = getContentFileCandidates(book, bookChapter, suffix)
            .firstOrNull { it.exists() && it.length() > 0 }
        legacyFile.parentFile?.mkdirs()
        if (sourceFile != null && sourceFile.absolutePath != legacyFile.absolutePath) {
            kotlin.runCatching {
                sourceFile.copyTo(legacyFile, overwrite = true)
            }
            return
        }
        if (!content.isNullOrEmpty()) {
            legacyFile.createFileIfNotExist().writeText(content)
        }
    }

    fun getChapterCacheFileNames(
        book: Book,
        chapter: BookChapter,
        suffix: String = "nb"
    ): Set<String> {
        return getContentFileCandidates(book, chapter, suffix)
            .mapTo(linkedSetOf()) { it.name }
    }

    suspend fun saveContent(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "开始保存章节内容 bookNameLen=${book.name.length} chapterIndex=${bookChapter.index} contentLen=${content.length}", level = AppLog.Level.INFO)
        // 同章节文件级互斥, 防止批量缓存/前台阅读/换源并发写同一缓存文件互相覆盖 (sync-upstream-optimizations-20260816 R2)
        val file = downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName()
        )
        val mutex = saveTextMutexes.getOrPut(file.absolutePath) { Mutex() }
        try {
            mutex.withLock {
                saveText(book, bookChapter, content)
            }
            //saveImages(bookSource, book, bookChapter, content)
            postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
            AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "章节内容保存成功 bookNameLen=${book.name.length} chapterIndex=${bookChapter.index}", level = AppLog.Level.INFO)
        } catch (e: Exception) {
            AppLog.put("BookHelp: saveContent", e)
        }
    }

    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String
    ) {
        if (content.isEmpty()) return
        // 稳定性边界（AD-28⑥ / NFR-07①）：磁盘将满 ⇒ **禁写并提示**（动作层见 ContentCacheWriteBoundary）。
        // 用户发起的正文编辑若因此被跳过，必须让用户知道"这次没落盘"。
        if (ContentCacheWriteBoundary.blockWriteIfNoSpace(
                downloadDir.usableSpace, content.length, bookChapter.index
            )
        ) {
            return
        }
        //保存文本 (临时文件+原子改名, 中断不产生半写文件)
        val file = FileUtils.createFileIfNotExist(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        )
        val tmpFile = File("${file.absolutePath}.tmp")
        // W4-5.4：写入代次快照 —— 落盘前若代次变了（期间执行过清除）则丢弃临时文件
        val guard = CacheWriteGuard.snapshot(book.bookUrl)
        try {
            tmpFile.writeText(content)
            if (!CacheWriteGuard.isCurrent(book.bookUrl, guard)) {
                return
            }
            if (!tmpFile.renameTo(file)) {
                if (CacheWriteGuard.isCurrent(book.bookUrl, guard)) {
                    file.writeText(content)
                }
            }
        } catch (e: IOException) {
            // 写前判据与真实写入之间有窗口（并发写/瞬时占满/目录只读）⇒ 撞上磁盘满或无权限时同样提示；
            // 异常**按原样上抛**（不改既有调用方的错误语义，`saveContent` 原有 catch 仍会记录）
            ContentCacheWriteBoundary.onWriteFailure(e, bookChapter.index)
            throw e
        } finally {
            tmpFile.delete()
        }
        if (book.isOnLineTxt && AppConfig.tocCountWords) {
            val wordCount = StringUtils.wordCountFormat(content.length)
            bookChapter.wordCount = wordCount
            runBlocking(IO) {
                appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, wordCount)
            }
        }
    }

    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> {
        return flow {
            val matcher = AppPattern.imgPattern.matcher(content)
            while (matcher.find()) {
                val src = matcher.group(1) ?: continue
                // N-01：本地 file/content URI 直通，避免 getAbsoluteURL 破坏本地 scheme
                val mSrc = if (src.startsWith("file:") || src.startsWith("content:")) {
                    src
                } else {
                    NetworkUtils.getAbsoluteURL(bookChapter.url, src)
                }
                emit(mSrc)
            }
        }
    }

    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = AppConfig.updateCacheThreadCount
    ) = coroutineScope {
        flowImages(bookChapter, content).onEachParallel(concurrency) { mSrc ->
            saveImage(bookSource, book, mSrc, bookChapter)
        }.collect()
    }

    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null
    ) {
        AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "开始保存图片 bookNameLen=${book.name.length} srcLen=${src.length} chapterIndex=${chapter?.index ?: -1}", level = AppLog.Level.INFO)
        if (isImageExist(book, src)) {
            return
        }
        val mutex = synchronized(this) {
            downloadImages.getOrPut(src) { Mutex() }
        }
        mutex.lock()
        try {
            if (isImageExist(book, src)) {
                return
            }
            val analyzeUrl = AnalyzeUrl(
                src, source = bookSource, coroutineContext = currentCoroutineContext()
            )
            val bytes = analyzeUrl.getByteArrayAwait()
            //某些图片被加密，需要进一步解密
            runScriptWithContext {
                ImageUtils.decode(
                    src, bytes, isCover = false, bookSource, book
                )
            }?.let {
                if (!checkImage(it)) {
                    // 如果部分图片失效，每次进入正文都会花很长时间再次获取图片数据
                    // 所以无论如何都要将数据写入到文件里
                    // throw NoStackTraceException("数据异常")
                    AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                }
                writeImage(book, src, it)
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val msg = "${book.name} ${chapter?.title} 图片 $src 下载失败\n${e.localizedMessage}"
            AppLog.put(msg, e)
        } finally {
            mutex.unlock()
            downloadImages.remove(src)
        }
    }

    fun getImage(book: Book, src: String): File {
        return downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName,
            "${MD5Utils.md5Encode16(src)}.${getImageSuffix(src)}"
        )
    }

    private fun getContentFileCandidates(book: Book, chapter: BookChapter, suffix: String = "nb"): List<File> {
        val files = linkedSetOf<File>()
        getPrimaryContentFile(book, chapter, suffix).let(files::add)
        getLegacyContentFile(book, chapter, suffix)?.let(files::add)
        return files.toList()
    }

    private fun getPrimaryContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File {
        return if (book.isLocal) {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        } else {
            getStableContentFile(book, chapter, suffix)
                ?: downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        }
    }

    private fun getLegacyContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File? {
        return if (book.isLocal) {
            null
        } else {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.getFileName(suffix))
        }
    }

    private fun getStableContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File? {
        return if (book.isLocal) {
            null
        } else {
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapter.contentCacheFileName(suffix))
        }
    }

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        // T1-11：原子写，避免中断留下半截/0 字节图片
        ImageFileAtomic.write(getImage(book, src), bytes)
    }

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean {
        // T1-11：0 字节视为未缓存（原 `exists()` 会把中断残留当命中，永不重下）
        return ImageFileAtomic.isUsable(getImage(book, src))
    }

    fun getImageSuffix(src: String): String {
        return UrlUtil.getSuffix(src, "jpg")
    }

    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 获取本地书籍文件的ParcelFileDescriptor
     *
     * @param book
     * @return
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun getChapterFiles(book: Book): HashSet<String> {
        val fileNames = hashSetOf<String>()
        if (book.isLocalTxt) {
            return fileNames
        }
        FileUtils.createFolderIfNotExist(
            downloadDir,
            subDirs = arrayOf(cacheFolderName, book.getFolderName())
        ).list()?.let {
            fileNames.addAll(it)
        }
        return fileNames
    }

    /**
     * 检测该章节是否下载
     */
    fun hasContent(book: Book, bookChapter: BookChapter): Boolean {
        return if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) {
            true
        } else {
            downloadDir.exists(
                cacheFolderName,
                book.getFolderName(),
                bookChapter.getFileName()
            )
        }
    }

    /** 检测图片是否下载。T1-12：已知格式读文件头判活（免逐张 decode），未知格式回落 decode；删图与写图同锁。 */
    fun hasImageContent(book: Book, bookChapter: BookChapter): Boolean {
        if (!hasContent(book, bookChapter)) {
            return false
        }
        var ret = true
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        getContent(book, bookChapter)?.let {
            val matcher = AppPattern.imgPattern.matcher(it)
            while (matcher.find()) {
                val src = matcher.group(1)!!
                val image = getImage(book, src)
                if (!ImageFileAtomic.isUsable(image)) {
                    ret = false
                    continue
                }
                // 已知格式（PNG/JPEG/GIF/WEBP/BMP）直接判有效，省掉一次解码器初始化
                if (ImageCacheValidator.detectKnownImage(image) == true) continue
                BitmapFactory.decodeFile(image.absolutePath, op)
                if (op.outWidth < 1 && op.outHeight < 1) {
                    if (SvgUtils.getSize(image.absolutePath) != null) {
                        continue
                    }
                    ret = false
                    ImageCacheValidator.deleteInvalid(image)
                }
            }
        }
        return ret
    }

    private fun checkImage(bytes: ByteArray): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            return SvgUtils.getSize(ByteArrayInputStream(bytes)) != null
        }
        return true
    }

    /**
     * 读取章节内容
     */
    fun getContent(book: Book, bookChapter: BookChapter): String? {
        AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "开始读取章节内容 bookNameLen=${book.name.length} chapterIndex=${bookChapter.index}", level = AppLog.Level.INFO)
        val file = downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName()
        )
        if (file.exists()) {
            val string = file.readText()
            if (string.isEmpty()) {
                return null
            }
            AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "章节内容读取成功(缓存) bookNameLen=${book.name.length} chapterIndex=${bookChapter.index} contentLen=${string.length}", level = AppLog.Level.INFO)
            return string
        }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && book.isEpub) {
                saveText(book, bookChapter, string)
            }
            return string
        }
        return null
    }

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        FileUtils.createFileIfNotExist(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName()
        ).delete()
    }

    /**
     * 删除单章缓存。漫画会一并删除正文中引用的图片缓存。（Archive 回退引入）
     */
    fun delChapterCache(book: Book, bookChapter: BookChapter) {
        if (book.isImage) {
            delChapterImages(book, bookChapter)
        }
        delContent(book, bookChapter)
    }

    private fun delChapterImages(book: Book, bookChapter: BookChapter) {
        val content = getContent(book, bookChapter) ?: return
        val matcher = AppPattern.imgPattern.matcher(content)
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            if (AiImageGalleryManager.imageIdFromUri(src) != null) continue
            val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
            getImage(book, mSrc).takeIf { it.exists() }?.delete()
        }
    }

    /**
     * 设置是否禁用正文的去除重复标题,针对单个章节
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val fileName = bookChapter.getFileName("nr")
        val contentProcessor = ContentProcessor.get(book)
        if (removeSameTitle) {
            val path = FileUtils.getPath(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName
            )
            contentProcessor.removeSameTitleCache.remove(fileName)
            File(path).delete()
        } else {
            FileUtils.createFileIfNotExist(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName
            )
            contentProcessor.removeSameTitleCache.add(fileName)
        }
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        val path = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName("nr")
        )
        return !File(path).exists()
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String {
        return name
            .replace(AppPattern.nameRegex, "")
            .trim { it <= ' ' }
    }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String {
        return author
            .replace(AppPattern.authorRegex, "")
            .trim { it <= ' ' }
    }

    private val jaccardSimilarity by lazy {
        JaccardSimilarity()
    }

    /**
     * 根据目录名获取当前章节
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = getChapterNum(oldDurChapterName)
        val oldName = getPureChapterName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        val durIndex =
            if (oldChapterListSize == 0) oldDurChapterIndex
            else oldDurChapterIndex * oldChapterListSize / newChapterSize
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = 0
        var newNum = 0
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val newName = getPureChapterName(newChapterList[i].title)
                val temp = jaccardSimilarity.apply(oldName, newName)
                if (temp > nameSim) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim < 0.96 && oldChapterNum > 0) {
            for (i in min..max) {
                val temp = getChapterNum(newChapterList[i].title)
                if (temp == oldChapterNum) {
                    newNum = temp
                    newIndex = i
                    break
                } else if (abs(temp - oldChapterNum) < abs(newNum - oldChapterNum)) {
                    newNum = temp
                    newIndex = i
                }
            }
        }
        return if (nameSim > 0.96 || abs(newNum - oldChapterNum) < 1) {
            newIndex
        } else {
            min(max(0, newChapterList.size - 1), oldDurChapterIndex)
        }
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>
    ): Int {
        return oldBook.run {
            getDurChapter(durChapterIndex, durChapterTitle, newChapterList, totalChapterNum)
        }
    }

    private val chapterNamePattern1 by lazy {
        Pattern.compile(
            ".*?第([\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)[章节篇回集话]"
        )
    }

    @Suppress("RegExpSimplifiable")
    private val chapterNamePattern2 by lazy {
        Pattern.compile(
            "^(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[,:、])*([\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)(?:[,:、]|\\.[^\\d])"
        )
    }

    private val regexA by lazy {
        return@lazy "\\s".toRegex()
    }

    private fun getChapterNum(chapterName: String?): Int {
        chapterName ?: return -1
        val chapterName1 = StringUtils.fullToHalf(chapterName).replace(regexA, "")
        return StringUtils.stringToInt(
            (
                    chapterNamePattern1.matcher(chapterName1).takeIf { it.find() }
                        ?: chapterNamePattern2.matcher(chapterName1).takeIf { it.find() }
                    )?.group(1)
                ?: "-1"
        )
    }

    private val regexOther by lazy {
        // 所有非字母数字中日韩文字 CJK区+扩展A-F区
        @Suppress("RegExpDuplicateCharacterInClass")
        return@lazy "[^\\w\\u4E00-\\u9FEF〇\\u3400-\\u4DBF\\u20000-\\u2A6DF\\u2A700-\\u2EBEF]".toRegex()
    }

    @Suppress("RegExpUnnecessaryNonCapturingGroup", "RegExpSimplifiable")
    private val regexB by lazy {
        //章节序号，排除处于结尾的状况，避免将章节名替换为空字串
        return@lazy "^.*?第(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)[章节篇回集话](?!$)|^(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[,:、])*(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)(?:[,:、](?!$)|\\.(?=[^\\d]))".toRegex()
    }

    private val regexC by lazy {
        //前后附加内容，整个章节名都在括号中时只剔除首尾括号，避免将章节名替换为空字串
        return@lazy "(?!^)(?:[〖【《〔\\[{(][^〖【《〔\\[{()〕》】〗\\]}]+)?[)〕》】〗\\]}]$|^[〖【《〔\\[{(](?:[^〖【《〔\\[{()〕》】〗\\]}]+[〕》】〗\\]})])?(?!$)".toRegex()
    }

    private fun getPureChapterName(chapterName: String?): String {
        return if (chapterName == null) "" else StringUtils.fullToHalf(chapterName)
            .replace(regexA, "")
            .replace(regexB, "")
            .replace(regexC, "")
            .replace(regexOther, "")
    }

}

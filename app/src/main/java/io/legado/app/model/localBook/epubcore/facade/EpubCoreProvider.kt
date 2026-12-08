package io.legado.app.model.localBook.epubcore.facade

import androidx.documentfile.provider.DocumentFile
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.getLocalUri
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.epubcore.cache.EpubCoreDiskCache
import io.legado.app.model.localBook.epubcore.font.EpubTypefaceResolver
import io.legado.app.model.localBook.epubcore.image.EpubImageResolver
import io.legado.app.model.localBook.epubcore.layout.EpubCoreLayoutConfig
import io.legado.app.model.localBook.epubcore.layout.EpubCorePage
import io.legado.app.model.localBook.epubcore.web.EpubWebSelectionAction
import io.legado.app.model.localBook.epubcore.web.EpubWebSelectionPayload
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.isContentScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

object EpubCoreProvider {

    private var holder: Holder? = null

    /**
     * DB 目录快照：分页以「章节对象」而非裸索引定位章节。
     *
     * DB 目录可能由旧引擎（epublib）写入，与核心自建章节列表的 index 不一定一致；
     * 按索引盲取会渲染错章。快照按 [chapterSourceKey] 失效（目录刷新会更新章数与时间戳）。
     */
    private var chapterSourceBookKey: String? = null
    private var chapterSourceChapters: List<BookChapter> = emptyList()

    private fun chapterSourceKey(book: Book): String {
        return "${book.bookUrl}|${book.totalChapterNum}|${book.latestChapterTime}"
    }

    @Synchronized
    private fun cachedChapter(book: Book, index: Int): BookChapter? {
        if (chapterSourceBookKey != chapterSourceKey(book)) return null
        return chapterSourceChapters.getOrNull(index)
    }

    /** 取 DB 中的章节对象（必要时加载并缓存快照）；目录已变更时自动重载。 */
    private suspend fun chapterAt(book: Book, index: Int): BookChapter? {
        cachedChapter(book, index)?.let { return it }
        val key = chapterSourceKey(book)
        val loaded = withContext(Dispatchers.IO) { appDb.bookChapterDao.getChapterList(book.bookUrl) }
        synchronized(this) {
            chapterSourceBookKey = key
            chapterSourceChapters = loaded
        }
        return loaded.getOrNull(index)
    }

    @Synchronized
    fun getChapterList(book: Book): ArrayList<BookChapter> {
        val cacheDir = BookHelp.getCacheDir(book)
        val signature = EpubCoreDiskCache.bookSignature(book)
        EpubCoreDiskCache.readChapterList(cacheDir, signature)?.let { cached ->
            return ArrayList(cached.mapIndexed { index, chapter ->
                chapter.copy(bookUrl = book.bookUrl, index = index)
            })
        }
        return ArrayList(open(book).facade.chapters().mapIndexed { index, chapter ->
            chapter.copy(bookUrl = book.bookUrl, index = index)
        })
    }

    suspend fun paginate(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig,
        backgroundSlot: Int? = null
    ): List<EpubCorePage> {
        val facade = synchronized(this) { open(book).facade }
        // 优先用 DB 章节对象经 href 对齐；取不到才退回裸索引（核心自建列表）
        val chapter = chapterAt(book, chapterIndex)
        return if (chapter != null) {
            facade.paginate(chapter, config, backgroundSlot)
        } else {
            facade.paginate(chapterIndex, config, backgroundSlot)
        }
    }

    suspend fun paginate(
        book: Book,
        chapter: BookChapter,
        config: EpubCoreLayoutConfig,
        backgroundSlot: Int? = null
    ): List<EpubCorePage> {
        val facade = synchronized(this) { open(book).facade }
        return facade.paginate(chapter, config, backgroundSlot)
    }

    fun peekPages(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig
    ): List<EpubCorePage>? {
        val facade = synchronized(this) { holder?.takeIf { it.bookUrl == book.bookUrl }?.facade }
            ?: return null
        // 没有目录快照时不做索引猜测：索引映射可能指向另一章，宁可不命中缓存也不能错章。
        val chapter = cachedChapter(book, chapterIndex) ?: return null
        return facade.peekPages(chapter, config)
    }

    fun peekPages(
        book: Book,
        chapter: BookChapter,
        config: EpubCoreLayoutConfig
    ): List<EpubCorePage>? {
        val facade = synchronized(this) { holder?.takeIf { it.bookUrl == book.bookUrl }?.facade }
            ?: return null
        return facade.peekPages(chapter, config)
    }

    suspend fun selectText(
        book: Book,
        page: EpubCorePage,
        chapterIndex: Int,
        pageIndex: Int,
        config: EpubCoreLayoutConfig,
        action: EpubWebSelectionAction,
        x: Float,
        y: Float
    ): EpubWebSelectionPayload? {
        val facade = synchronized(this) { open(book).facade }
        return facade.selectText(page, chapterIndex, pageIndex, config, action, x, y)
    }

    @Synchronized
    fun imageResolver(book: Book): EpubImageResolver {
        return open(book).facade.imageResolver()
    }

    @Synchronized
    fun imageResolverOrNull(book: Book): EpubImageResolver? {
        return runCatching {
            open(book).facade.imageResolver()
        }.onFailure {
            AppLog.putDebug("EPUB core image resolver unavailable: ${it.localizedMessage}", it)
        }.getOrNull()
    }

    @Synchronized
    fun typefaceResolver(book: Book): EpubTypefaceResolver {
        return open(book).facade.typefaceResolver()
    }

    @Synchronized
    fun typefaceResolverOrNull(book: Book): EpubTypefaceResolver? {
        return runCatching {
            open(book).facade.typefaceResolver()
        }.onFailure {
            AppLog.putDebug("EPUB core typeface resolver unavailable: ${it.localizedMessage}", it)
        }.getOrNull()
    }

    @Synchronized
    fun cancelBackgroundLayouts(book: Book? = null) {
        val current = holder ?: return
        if (book != null && current.bookUrl != book.bookUrl) return
        current.facade.cancelBackgroundLayouts()
    }

    @Synchronized
    fun cancelForegroundLayout(book: Book? = null) {
        val current = holder ?: return
        if (book != null && current.bookUrl != book.bookUrl) return
        current.facade.cancelForegroundLayout()
    }

    /**
     * 系统内存压力（S10）：释放阅读面**可重建**资源（背景布局会话的离屏 WebView + 字体/图片缓存）。
     *
     * 判据由 [EpubCoreMemoryTrimPolicy] 给（可 JVM 测）；仅在确有持有（[holder] 非空）时执行，
     * 且**不动前台会话**（正在显示的页不能被拆，否则用户看到空白页）。
     *
     * @return 是否真的执行了释放（false = 无压力信号/无持有）
     */
    @Synchronized
    fun onMemoryPressure(level: Int): Boolean {
        if (!EpubCoreMemoryTrimPolicy.shouldRelease(level)) return false
        val current = holder ?: return false
        val released = current.facade.releaseForMemoryPressure()
        AppLog.putDebugWithTag(
            AppLog.TAG_MEMORY_PRESSURE,
            "EPUB 阅读面内存释放：背景布局会话=$released, level=$level",
            level = AppLog.Level.INFO
        )
        return true
    }

    @Synchronized
    fun clear() {
        holder?.close()
        holder = null
        chapterSourceBookKey = null
        chapterSourceChapters = emptyList()
    }

    @Synchronized
    fun clear(bookUrl: String) {
        if (holder?.bookUrl == bookUrl) {
            clear()
        }
    }

    @Synchronized
    fun clearBookCache(book: Book) {
        clear(book.bookUrl)
        EpubCoreDiskCache.clear(BookHelp.getCacheDir(book))
    }

    private fun open(book: Book): Holder {
        holder?.takeIf { it.bookUrl == book.bookUrl }?.let { return it }
        holder?.close()
        val file = resolveReadableFile(book)
        val facade = EpubCoreFacade.open(
            file = file,
            bookUrl = book.bookUrl,
            bookCacheDir = BookHelp.getCacheDir(book)
        )
        return Holder(book.bookUrl, file, facade).also { holder = it }
    }

    private fun resolveReadableFile(book: Book): File {
        val uri = book.getLocalUri()
        if (!uri.isContentScheme()) {
            uri.path?.let { path ->
                val file = File(path)
                if (file.isFile) return file
            }
        }
        val cacheDir = File(appCtx.cacheDir, "epub-core").apply { mkdirs() }
        val suffix = book.originName.substringAfterLast('.', "epub").ifBlank { "epub" }
        val signature = if (uri.isContentScheme()) {
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
            "${book.bookUrl}|${doc?.length() ?: 0L}|${doc?.lastModified() ?: 0L}"
        } else {
            val file = File(uri.path.orEmpty())
            "${book.bookUrl}|${file.length()}|${file.lastModified()}"
        }
        val cacheFile = File(cacheDir, "${MD5Utils.md5Encode16(signature)}.$suffix")
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            return cacheFile
        }
        LocalBook.getBookInputStream(book).use { input ->
            cacheFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return cacheFile
    }

    private data class Holder(
        val bookUrl: String,
        val file: File,
        val facade: EpubCoreFacade
    ) {
        fun close() {
            runCatching { facade.close() }.onFailure {
                AppLog.putDebug("EPUB core close failed: ${it.localizedMessage}", it)
            }
        }
    }
}

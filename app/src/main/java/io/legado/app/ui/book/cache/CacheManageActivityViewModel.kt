package io.legado.app.ui.book.cache

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.CacheManager
import io.legado.app.help.book.CacheCloudIndex
import io.legado.app.help.book.CacheCloudIndexItem
import io.legado.app.help.book.CacheCloudIndexStore
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.audio.AudioMediaRequestResolver
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.BookVideoCache
import io.legado.app.help.book.CacheBookManifest
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.OfflineWordCount
import io.legado.app.help.book.cacheGroupKey
import io.legado.app.help.book.cacheRemoteKey
import io.legado.app.help.book.cacheSourceKey
import io.legado.app.help.book.cacheSourceName
import io.legado.app.help.book.getBookSource
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.service.kernel.CacheManageKernel
import io.legado.app.service.kernel.VideoCacheKernel
import io.legado.app.model.CacheBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.getMediaRequest
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import io.legado.app.utils.StringUtils
import io.legado.app.utils.externalCache
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.compress.SafeZipExtractor
import io.legado.app.utils.compress.SafeZipLimits
import io.legado.app.utils.compress.readTextLimited
import io.legado.app.utils.isJsonArray
import io.legado.app.help.book.CacheScanCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.File

class CacheManageActivityViewModel(application: Application) : BaseViewModel(application) {

    val itemsLiveData = MutableLiveData<List<CacheBookItem>>()
    val summaryLiveData = MutableLiveData<CacheSummary>()
    val loadingLiveData = MutableLiveData<Boolean>()

    private var loadJob: Job? = null
    /** ADR-05：源选择映射改惰性加载（在 IO 的 load 内首次读取，构造期不占主线程读盘）。 */
    private var selectedSourceKeys: HashMap<String, String>? = null
    var mode: CacheManageMode = CacheManageMode.BOOK
        private set

    private fun selectedSourceKeys(): HashMap<String, String> {
        return selectedSourceKeys ?: loadSelectedSourceKeys().also { selectedSourceKeys = it }
    }

    private fun isSourceAvailable(book: Book, sourceOrigins: Set<String>): Boolean {
        return book.isLocal || (book.origin.isNotBlank() && book.origin in sourceOrigins)
    }

    private fun activeCacheTaskBookUrls(): Set<String> {
        val result = hashSetOf<String>()
        AudioCacheTaskManager.states.value.values.forEach { state ->
            if (state.active) result.add(state.bookUrl)
        }
        VideoCacheKernel.states.value.forEach { (url, progress) ->
            if (progress.running) result.add(url)
        }
        return result
    }

    fun isLoading(): Boolean = loadJob?.isActive == true

    fun clearDisplay() {
        postItems(emptyList(), mode)
    }

    suspend fun loadBookCloudBackupItems(book: Book): List<CacheBookItem> {
        return withContext(Dispatchers.IO) {
            val targetMode = cacheModeForBook(book)
            val sourceOrigins = CacheManageKernel.getAllBookSourceUrls()
            val currentBooks = getBooks(targetMode)
                .filter { it.sameCacheBookAs(book, targetMode) }
            val currentBookUrls = currentBooks.mapTo(hashSetOf()) { it.bookUrl }
            val cacheDirs = CacheManifestHelper.listCacheDirs()
            val cacheDirNames = cacheDirs.mapTo(hashSetOf()) { it.name }
            val manifests = CacheManifestHelper.listManifests(cacheDirs)
                .filter { it.matches(targetMode) }
                .filter { CacheManifestHelper.toBook(it).sameCacheBookAs(book, targetMode) }
            val manifestByBookUrl = manifests.associateBy { it.bookUrl }
            val currentItems = currentBooks
                .asSequence()
                .mapNotNull { current ->
                    buildCacheBookItem(
                        book = current,
                        mode = targetMode,
                        knownManifest = manifestByBookUrl[current.bookUrl],
                        cacheDirNames = cacheDirNames,
                        sourceOrigins = sourceOrigins,
                    )
                }
                .toList()
            val manifestItems = manifests
                .asSequence()
                .filterNot { currentBookUrls.contains(it.bookUrl) }
                .mapNotNull { manifest -> buildCacheBookItem(manifest, targetMode, sourceOrigins) }
                .toList()
            val localItems = currentItems + manifestItems
            val storageKey = AppCloudStorage.cacheStorageKey()
            var remoteIndex = CacheCloudIndexStore.readLocal(storageKey)
            if (AppCloudStorage.isOk && NetworkUtils.isAvailable()) {
                runCatching {
                    AppCloudStorage.downloadCacheIndex().items
                }.onSuccess {
                    remoteIndex = it
                    CacheCloudIndexStore.writeLocal(it, storageKey)
                }
            }
            mergeRemoteItemsForBook(localItems, remoteIndex, targetMode, book, sourceOrigins)
        }
    }

    fun load(mode: CacheManageMode = this.mode) {
        this.mode = mode
        loadJob?.cancel()
        lateinit var job: Job
        job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            loadingLiveData.postValue(true)
            var localPosted = false
            try {
                // ADR-05：确保源选择映射在 IO 首次读取（构造期不读盘）
                selectedSourceKeys()
                val sourceOrigins = CacheManageKernel.getAllBookSourceUrls()
                val cacheDirs = CacheManifestHelper.listCacheDirs()
                val cacheDirNames = cacheDirs.mapTo(hashSetOf()) { it.name }
                val manifests = CacheManifestHelper.listManifests(cacheDirs)
                val manifestByBookUrl = manifests.associateBy { it.bookUrl }
                // ADR-01：轻量候选（只读 bookUrl/name）匹配 目录 / manifest.bookUrl / 运行中任务
                val activeTaskBookUrls = activeCacheTaskBookUrls()
                val candidates = CacheManageKernel.getOnlineCacheCandidates(mode.bookType)
                val matchedUrls = ArrayList<String>(candidates.size.coerceAtMost(256))
                for (candidate in candidates) {
                    if (candidate.bookUrl in activeTaskBookUrls ||
                        manifestByBookUrl.containsKey(candidate.bookUrl) ||
                        cacheDirNames.contains(candidate.folderName())
                    ) {
                        matchedUrls.add(candidate.bookUrl)
                    }
                }
                // 仅对命中缓存的书取完整实体（IN 查询按 500 分片规避 SQLite 绑定上限）
                val currentBooks = if (matchedUrls.isEmpty()) {
                    emptyList()
                } else {
                    CacheManageKernel.getBooksByUrls(matchedUrls)
                }
                val currentBookUrls = currentBooks.mapTo(hashSetOf()) { it.bookUrl }
                val currentItems = currentBooks
                    .asSequence()
                    .mapNotNull { book ->
                        buildCacheBookItem(
                            book = book,
                            mode = mode,
                            knownManifest = manifestByBookUrl[book.bookUrl],
                            cacheDirNames = cacheDirNames,
                            sourceOrigins = sourceOrigins,
                        )
                    }
                    .toList()
                val manifestItems = manifests
                    .asSequence()
                    .filter { it.matches(mode) }
                    .filterNot { currentBookUrls.contains(it.bookUrl) }
                    .mapNotNull { manifest -> buildCacheBookItem(manifest, mode, sourceOrigins) }
                    .toList()
                val localItems = currentItems + manifestItems
                ensureActive()
                val storageKey = AppCloudStorage.cacheStorageKey()
                val mirrorItems = mergeRemoteItems(localItems, CacheCloudIndexStore.readLocal(storageKey), sourceOrigins)
                postItems(mirrorItems, mode)
                localPosted = true
                // ADR-05：本地结果到达即结束 loading（云端索引下载不阻塞首屏）
                loadingLiveData.postValue(false)
                if (AppCloudStorage.isOk && NetworkUtils.isAvailable()) {
                    val remoteIndex = withTimeoutOrNull(REMOTE_INDEX_TIMEOUT_MS) {
                        AppCloudStorage.downloadCacheIndex().items
                    } ?: return@launch
                    CacheCloudIndexStore.writeLocal(remoteIndex, storageKey)
                    ensureActive()
                    val merged = withContext(Dispatchers.Default) {
                        mergeRemoteItems(localItems, remoteIndex, sourceOrigins)
                    }
                    ensureActive()
                    postItems(merged, mode)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (loadJob === job) {
                    loadingLiveData.postValue(false)
                }
            }
        }
        loadJob = job
        job.start()
    }

    private fun postItems(items: List<CacheBookItem>, mode: CacheManageMode) {
        itemsLiveData.postValue(items)
        summaryLiveData.postValue(
            CacheSummary(
                bookCount = items.size,
                cachedChapterCount = items.sumOf { it.cachedCount },
                mode = mode
            )
        )
    }

    fun selectSource(groupKey: String, sourceKey: String) {
        selectedSourceKeys()[groupKey] = sourceKey
        saveSelectedSourceKeys()
        load()
    }

    private fun mergeRemoteItems(
        localItems: List<CacheBookItem>,
        remoteIndex: List<CacheCloudIndexItem>,
        sourceOrigins: Set<String>,
    ): List<CacheBookItem> {
        val flatLocalItems = flattenCacheItemsForGrouping(localItems)
        val localByKey = flatLocalItems.associateBy { it.cacheKey }
        val remoteByKey = remoteIndex
            .asSequence()
            .filter { it.mode == mode.name }
            .associateBy { it.cacheKey }
        val merged = arrayListOf<CacheBookItem>()
        flatLocalItems.forEach { item ->
            val remote = remoteByKey[item.cacheKey]
            merged += if (remote != null) {
                val remoteCount = remote.cachedChapterCount.coerceAtLeast(0)
                val totalCount = maxOf(item.totalChapterCount, remote.totalChapterCount, remoteCount)
                item.copy(
                    cachedCount = maxOf(item.localCachedCount, remoteCount).coerceAtMost(totalCount),
                    totalChapterCount = totalCount,
                    remoteAvailable = true,
                    remoteUpdatedAt = remote.updatedAt,
                    remoteZipFileName = remote.zipFileName,
                    remoteCachedCount = remoteCount
                )
            } else {
                item
            }
        }
        remoteIndex
            .asSequence()
            .filter { it.mode == mode.name }
            .filterNot { localByKey.containsKey(it.cacheKey) }
            .mapNotNull { buildRemoteCacheBookItem(it, mode, sourceOrigins) }
            .forEach { merged += it }
        return groupByBook(merged)
    }

    private fun mergeRemoteItemsForBook(
        localItems: List<CacheBookItem>,
        remoteIndex: List<CacheCloudIndexItem>,
        mode: CacheManageMode,
        book: Book,
        sourceOrigins: Set<String>,
    ): List<CacheBookItem> {
        val flatLocalItems = flattenCacheItemsForGrouping(localItems)
        val localByKey = flatLocalItems.associateBy { it.cacheKey }
        val remoteItems = remoteIndex
            .asSequence()
            .filter { it.matchesBook(book, mode) }
            .toList()
        val remoteByKey = remoteItems.associateBy { it.cacheKey }
        val merged = arrayListOf<CacheBookItem>()
        flatLocalItems.forEach { item ->
            val remote = remoteByKey[item.cacheKey]
            merged += if (remote != null) {
                val remoteCount = remote.cachedChapterCount.coerceAtLeast(0)
                val totalCount = maxOf(item.totalChapterCount, remote.totalChapterCount, remoteCount)
                item.copy(
                    cachedCount = maxOf(item.localCachedCount, remoteCount).coerceAtMost(totalCount),
                    totalChapterCount = totalCount,
                    remoteAvailable = true,
                    remoteUpdatedAt = remote.updatedAt,
                    remoteZipFileName = remote.zipFileName,
                    remoteCachedCount = remoteCount
                )
            } else {
                item
            }
        }
        remoteItems
            .asSequence()
            .filterNot { localByKey.containsKey(it.cacheKey) }
            .mapNotNull { buildRemoteCacheBookItem(it, mode, sourceOrigins) }
            .forEach { merged += it }
        return merged
            .distinctBy { it.cacheKey }
            .sortedWith(
                compareByDescending<CacheBookItem> { maxOf(it.localCachedCount, it.remoteCachedCount) }
                    .thenByDescending { it.cachedCount }
                    .thenBy { it.sourceName }
            )
    }

    private fun buildRemoteCacheBookItem(
        remote: CacheCloudIndexItem,
        mode: CacheManageMode,
        sourceOrigins: Set<String>,
    ): CacheBookItem? {
        if (remote.mode != mode.name) return null
        val book = Book(
            bookUrl = remote.bookUrl,
            origin = remote.origin,
            originName = remote.originName,
            name = remote.name,
            author = remote.author,
            coverUrl = remote.coverUrl,
            intro = remote.intro,
            type = remote.type,
            latestChapterTitle = remote.latestChapterTitle,
            totalChapterNum = remote.totalChapterCount,
            canUpdate = false
        )
        return CacheBookItem(
            book = book,
            mode = mode,
            cacheKey = remote.cacheKey,
            groupKey = remote.groupKey,
            sourceKey = remote.sourceKey,
            sourceName = book.cacheSourceName(),
            cachedCount = remote.cachedChapterCount.coerceAtMost(remote.totalChapterCount.coerceAtLeast(remote.cachedChapterCount)),
            totalChapterCount = remote.totalChapterCount.coerceAtLeast(remote.cachedChapterCount),
            localCachedCount = 0,
            remoteCachedCount = remote.cachedChapterCount,
            localUpdatedAt = 0L,
            inBookshelf = appDb.bookDao.has(remote.bookUrl),
            sourceAvailable = isSourceAvailable(book, sourceOrigins),
            remoteAvailable = true,
            remoteUpdatedAt = remote.updatedAt,
            remoteZipFileName = remote.zipFileName
        )
    }

    /**
     * W2-3.6（U-P0-10）：**离线字数重算**。
     *
     * 只读本地章节表与缓存正文（**不触网**）：单章优先用目录自带 `wordCount`，缺失时读缓存正文
     * 的字符数（与 `BookHelp.saveText` 口径一致）。书架 `wordCount` 有变化才写库，返回更新本数。
     *
     * 上限说明：单本最多统计 [MAX_RECOMPUTE_CHAPTERS] 章，避免超大目录一次重算拖慢 IO；
     * 本地书/音频/图片/视频不计（它们的字数口径不同）。
     */
    suspend fun recomputeWordCounts(books: List<Book>): Int = withContext(Dispatchers.IO) {
        var updated = 0
        books.asSequence()
            .filter { !it.isLocal && !it.isAudio && !it.isImage && !it.isVideo }
            .forEach { book ->
                val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
                    .asSequence()
                    .filterNot { it.isVolume }
                    .take(MAX_RECOMPUTE_CHAPTERS)
                    .toList()
                if (chapters.isEmpty()) return@forEach
                val cacheDir = BookHelp.getCacheDir(book)
                val total = OfflineWordCount.total(chapters.map { chapter ->
                    val declared = OfflineWordCount.parseFormatted(chapter.wordCount)
                    if (declared > 0) return@map declared
                    val cachedText = BookHelp.getChapterCacheFileNames(book, chapter)
                        .asSequence()
                        .map { File(cacheDir, it) }
                        .firstOrNull { it.isFile }
                        ?.let { file -> runCatching { file.readText() }.getOrNull() }
                    OfflineWordCount.chapterCount(cachedText)
                })
                if (total <= 0) return@forEach
                val formatted = StringUtils.wordCountFormat(total)
                if (formatted != book.wordCount) {
                    book.wordCount = formatted
                    appDb.bookDao.update(book)
                    updated++
                }
            }
        updated
    }

    fun deleteBookCache(item: CacheBookItem, target: CacheDeleteTarget, onDone: (CacheDeleteResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                deleteCacheItem(item, target)
            }.getOrElse {
                CacheDeleteResult(errorMessage = it.localizedMessage ?: context.getString(R.string.error))
            }
            withContext(Dispatchers.Main) {
                onDone(result)
            }
            load(mode)
        }
    }

    fun deleteBookCaches(items: List<CacheBookItem>, target: CacheDeleteTarget, onDone: (CacheDeleteResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                var deletedLocal = 0
                var deletedRemote = 0
                items.forEach { item ->
                    val result = deleteCacheItem(item, target, reloadRemoteIndex = false)
                    deletedLocal += result.deletedLocal
                    deletedRemote += result.deletedRemote
                }
                if (target.deleteRemote) {
                    refreshRemoteCacheIndexAfterDelete(items.map { it.cacheKey }.toSet())
                }
                CacheDeleteResult(deletedLocal, deletedRemote)
            }.getOrElse {
                CacheDeleteResult(errorMessage = it.localizedMessage ?: context.getString(R.string.error))
            }
            withContext(Dispatchers.Main) {
                onDone(result)
            }
            load(mode)
        }
    }

    private suspend fun deleteCacheItem(
        item: CacheBookItem,
        target: CacheDeleteTarget,
        reloadRemoteIndex: Boolean = true
    ): CacheDeleteResult {
        var deletedLocal = 0
        var deletedRemote = 0
        if (target.deleteLocal && item.localCachedCount > 0) {
            deleteLocalCache(item.book)
            deletedLocal = 1
        }
        if (target.deleteRemote && item.hasRemoteCache()) {
            item.remoteZipFileName?.takeIf { it.isNotBlank() }?.let { zipFileName ->
                runCatching { AppCloudStorage.deleteCachePackage(zipFileName) }
            }
            CacheCloudIndexStore.removeLocal(item.cacheKey, AppCloudStorage.cacheStorageKey())
            if (reloadRemoteIndex) {
                refreshRemoteCacheIndexAfterDelete(setOf(item.cacheKey))
            }
            deletedRemote = 1
        }
        return CacheDeleteResult(deletedLocal, deletedRemote)
    }

    private fun deleteLocalCache(book: Book) {
        // 先停掉该书的批量缓存任务：原实现只删目录，缓存循环会继续下载下一章并把缓存立刻写回来
        // （用户看到「删除后缓存又出现了」）。
        CacheBook.cacheBookMap[book.bookUrl]?.stop()
        deleteAudioMediaCache(book)
        BookHelp.clearCache(book)
        CacheManifestHelper.delete(book)
    }

    private suspend fun refreshRemoteCacheIndexAfterDelete(cacheKeys: Set<String>) {
        if (cacheKeys.isEmpty()) return
        val storageKey = AppCloudStorage.cacheStorageKey()
        val remoteItems = AppCloudStorage.downloadCacheIndex().items.filterNot { it.cacheKey in cacheKeys }
        AppCloudStorage.uploadCacheIndex(CacheCloudIndex(items = remoteItems))
        CacheCloudIndexStore.writeLocal(remoteItems, storageKey)
    }

    suspend fun getChapterItems(book: Book, key: String? = null): List<CacheChapterItem> {
        return getChapterItems(book, key, CacheChapterFilter.ALL)
    }

    suspend fun getChapterItems(
        book: Book,
        key: String? = null,
        filter: CacheChapterFilter = CacheChapterFilter.ALL
    ): List<CacheChapterItem> {
        return withContext(Dispatchers.IO) {
            val cacheNames = if (book.isAudio) emptySet() else getCacheFileNames(book)
            val manifest = CacheManifestHelper.read(book)
            val dbChapters = if (key.isNullOrBlank()) {
                appDb.bookChapterDao.getChapterList(book.bookUrl)
            } else {
                appDb.bookChapterDao.search(book.bookUrl, key)
            }
            if (book.isAudio && CacheManifestHelper.mergeResourceUrls(dbChapters, manifest)) {
                appDb.bookChapterDao.update(*dbChapters.toTypedArray())
            }
            val chapters = dbChapters.takeIf { it.isNotEmpty() }
                ?: CacheManifestHelper.toChapters(manifest ?: return@withContext emptyList())
                    .filterByKey(key)
            chapters
                .asSequence()
                .filterNot { it.isVolume }
                .mapNotNull { chapter ->
                    val cached = isChapterCached(
                        book,
                        chapter,
                        cacheNames,
                        validateImageContent = false
                    )
                    when (filter) {
                        CacheChapterFilter.CACHED -> if (!cached) return@mapNotNull null
                        CacheChapterFilter.UNCACHED -> if (cached) return@mapNotNull null
                        CacheChapterFilter.ALL -> Unit
                    }
                    CacheChapterItem(chapter = chapter, cached = cached)
                }
                .toList()
        }
    }

    suspend fun deleteChapterCache(book: Book, chapter: BookChapter) {
        deleteChapterCaches(book, listOf(chapter))
    }

    suspend fun deleteChapterCaches(book: Book, chapters: List<BookChapter>) {
        withContext(Dispatchers.IO) {
            if (chapters.isEmpty()) return@withContext
            chapters.forEach { chapter ->
                if (book.isAudio) {
                    ExoPlayerHelper.removeMediaCache(chapter.resourceUrl)
                }
                BookHelp.delChapterCache(book, chapter)
            }
            refreshManifest(book)
        }
    }

    fun cacheBookChapters(book: Book, chapters: List<BookChapter>): Int {
        if (book.isAudio || book.isLocal) return 0
        val indexes = chapters
            .asSequence()
            .filterNot { it.isVolume }
            .map { it.index }
            .distinct()
            .sorted()
            .toList()
        if (indexes.isEmpty()) return 0
        indexes.toRanges().forEach { (start, end) ->
            CacheBook.start(appCtx, book, start, end)
        }
        return indexes.size
    }

    suspend fun cacheAudioChapters(
        book: Book,
        chapters: List<BookChapter>,
        reloadOnFinished: Boolean = true
    ): Int {
        if (!book.isAudio) return 0
        val targets = withContext(Dispatchers.IO) {
            val realChapters = chapters
                .asSequence()
                .filterNot { it.isVolume }
                .toList()
            if (CacheManifestHelper.mergeResourceUrls(realChapters, CacheManifestHelper.read(book))) {
                appDb.bookChapterDao.update(*realChapters.toTypedArray())
            }
            realChapters
                .asSequence()
                .filterNot { ExoPlayerHelper.isMediaCached(it.resourceUrl) }
                .toList()
        }
        if (targets.isEmpty()) return 0
        val started = AudioCacheTaskManager.start(
            book = book,
            chapters = targets,
            resolver = { b, c -> AudioMediaRequestResolver.resolve(context, b, c) },
            onChapterResolved = { chapter, request ->
                if (chapter.resourceUrl != request.url) {
                    chapter.resourceUrl = request.url
                    appDb.bookChapterDao.update(chapter)
                }
            },
            onFinished = {
                refreshManifest(book)
                if (reloadOnFinished && mode == CacheManageMode.AUDIO) {
                    load(mode)
                }
            }
        )
        if (started && mode == CacheManageMode.AUDIO) {
            load(mode)
        }
        return if (started) targets.size else 0
    }

    suspend fun restoreCacheToBookshelf(item: CacheBookItem): Boolean {
        return withContext(Dispatchers.IO) {
            val manifest = item.manifest ?: CacheManifestHelper.read(item.book) ?: return@withContext false
            val sameUrlBook = appDb.bookDao.getBook(manifest.bookUrl)
            val sameNameBook = appDb.bookDao.getBook(manifest.name, manifest.author)
            val targetBook = when {
                sameUrlBook != null -> sameUrlBook.apply {
                    tocUrl = manifest.tocUrl
                    origin = manifest.origin
                    originName = manifest.originName
                    name = manifest.name
                    author = manifest.author
                    kind = manifest.kind
                    coverUrl = manifest.coverUrl
                    intro = manifest.intro
                    type = manifest.type
                    latestChapterTitle = manifest.latestChapterTitle
                    totalChapterNum = manifest.totalChapterNum
                    canUpdate = false
                }.also {
                    appDb.bookDao.update(it)
                }
                sameNameBook != null -> CacheManifestHelper.toBook(manifest).apply {
                    group = sameNameBook.group
                    order = sameNameBook.order
                    durChapterIndex = sameNameBook.durChapterIndex
                    durChapterTitle = sameNameBook.durChapterTitle
                    durChapterPos = sameNameBook.durChapterPos
                    readConfig = sameNameBook.readConfig
                }.also {
                    appDb.bookDao.replace(sameNameBook, it)
                }
                else -> CacheManifestHelper.toBook(manifest).also {
                    appDb.bookDao.insert(it)
                }
            }
            val chapters = CacheManifestHelper.toChapters(manifest, targetBook.bookUrl)
            if (chapters.isNotEmpty()) {
                replaceBookChapters(targetBook.bookUrl, chapters)
            }
            true
        }
    }

    suspend fun createCachePackage(book: Book): File {
        return withContext(Dispatchers.IO) {
            val cacheDir = BookHelp.getCacheDir(book)
            val outDir = File(appCtx.externalCache, "cache_package").apply {
                if (!exists()) mkdirs()
            }
            val fileName = "${book.name}_${book.author}_${System.currentTimeMillis()}"
                .normalizeFileName()
                .ifBlank { "cache_${System.currentTimeMillis()}" }
            val zipFile = File(outDir, "$fileName.zip").apply {
                if (exists()) delete()
            }
            if (book.isAudio) {
                return@withContext createAudioCachePackage(book, cacheDir, outDir, fileName, zipFile)
            }
            if (!cacheDir.exists() || cacheDir.listFiles().isNullOrEmpty()) {
                throw IllegalStateException(context.getString(R.string.cache_manage_no_cache))
            }
            val manifest = refreshManifest(book)
                ?: throw IllegalStateException(context.getString(R.string.cache_manage_manifest_missing))
            if (manifest.cachedChapterCount <= 0) {
                throw IllegalStateException(context.getString(R.string.cache_manage_no_cache))
            }
            if (!ZipUtils.zipFile(cacheDir, zipFile) || !zipFile.exists() || zipFile.length() <= 0L) {
                throw IllegalStateException(context.getString(R.string.cache_manage_pack_failed))
            }
            zipFile
        }
    }

    suspend fun uploadCacheItem(
        item: CacheBookItem,
        strategy: CacheSyncStrategy = CacheSyncStrategy.OVERWRITE
    ) {
        withContext(Dispatchers.IO) {
            val zipFile = if (strategy == CacheSyncStrategy.MERGE && item.hasRemoteCache()) {
                createMergedUploadPackage(item)
            } else {
                createCachePackage(item.book)
            }
            val freshItem = item.withFreshLocalManifest()
            val indexItem = createCacheIndexItem(
                freshItem,
                cachedCountOverride = if (strategy == CacheSyncStrategy.MERGE) readPackageCachedCount(zipFile, item.mode) else null
            )
            AppCloudStorage.uploadCachePackage(indexItem.zipFileName, zipFile)
            val remoteIndex = AppCloudStorage.downloadCacheIndex().items
            val merged = linkedMapOf<String, CacheCloudIndexItem>()
            remoteIndex.forEach { merged[it.cacheKey] = it }
            merged[indexItem.cacheKey] = indexItem
            val finalItems = merged.values.sortedByDescending { it.updatedAt }
            AppCloudStorage.uploadCacheIndex(CacheCloudIndex(items = finalItems))
            CacheCloudIndexStore.writeLocal(finalItems, AppCloudStorage.cacheStorageKey())
        }
    }

    suspend fun downloadRemoteCache(
        item: CacheBookItem,
        strategy: CacheSyncStrategy = CacheSyncStrategy.OVERWRITE
    ): Boolean {
        val zipFileName = item.remoteZipFileName ?: return false
        return withContext(Dispatchers.IO) {
            val tempDir = File(appCtx.externalCache, "cache_remote_import").apply { mkdirs() }
            val zipFile = File(tempDir, "${zipFileName.removeSuffix(".zip")}.zip").apply {
                if (exists()) delete()
            }
            val unzipDir = File(tempDir, "${zipFileName.removeSuffix(".zip")}_unzipped").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            try {
                AppCloudStorage.downloadCachePackage(zipFileName, zipFile)
                SafeZipExtractor.extract(zipFile, unzipDir, CACHE_PACKAGE_ZIP_LIMITS)
                if (item.mode == CacheManageMode.AUDIO) {
                    restoreAudioCachePackage(item.book, unzipDir, strategy)
                } else {
                    restoreChapterCachePackage(item.book, unzipDir, item, strategy)
                }
                hasRestoredLocalCache(item.book, item.mode)
            } finally {
                zipFile.delete()
                unzipDir.deleteRecursively()
            }
        }
    }

    private fun CacheBookItem.withFreshLocalManifest(): CacheBookItem {
        val manifest = CacheManifestHelper.read(book)
        val localCount = manifest?.cachedChapterCount?.takeIf { it > 0 } ?: localCachedCount
        val totalCount = manifest?.totalChapterNum?.takeIf { it > 0 } ?: totalChapterCount
        return copy(
            cachedCount = localCount.coerceAtMost(totalCount),
            totalChapterCount = totalCount,
            localCachedCount = localCount.coerceAtMost(totalCount),
            manifest = manifest ?: this.manifest
        )
    }

    private fun createCacheIndexItem(
        item: CacheBookItem,
        cachedCountOverride: Int? = null
    ): CacheCloudIndexItem {
        val book = item.book
        val modeName = item.mode.name
        val remoteFileName = listOf(
            modeName.lowercase(),
            book.origin.ifBlank { book.originName },
            book.name,
            book.author
        ).joinToString("_").normalizeFileName().ifBlank { item.cacheKey.normalizeFileName() }
        return CacheCloudIndexItem(
            cacheKey = book.cacheRemoteKey(modeName),
            groupKey = book.cacheGroupKey(modeName),
            sourceKey = book.cacheSourceKey(),
            mode = modeName,
            bookUrl = book.bookUrl,
            origin = book.origin,
            originName = book.originName,
            name = book.name,
            author = book.author,
            coverUrl = book.coverUrl,
            intro = book.intro,
            latestChapterTitle = book.latestChapterTitle,
            type = book.type,
            totalChapterCount = item.totalChapterCount,
            cachedChapterCount = cachedCountOverride ?: item.localCachedCount.coerceAtLeast(item.cachedCount),
            zipFileName = remoteFileName,
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun createAudioCachePackage(
        book: Book,
        cacheDir: File,
        outDir: File,
        fileName: String,
        zipFile: File
    ): File {
        val packageDir = File(outDir, "${fileName}_audio").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        var hasCache = false
        if (cacheDir.exists() && !cacheDir.listFiles().isNullOrEmpty()) {
            cacheDir.copyRecursively(File(packageDir, "chapter_cache"), overwrite = true)
            hasCache = true
        }
        val audioDir = File(packageDir, "audio_cache").apply { mkdirs() }
        val databaseChapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val sourceChapters = databaseChapters
            .takeIf { it.isNotEmpty() }
            ?: CacheManifestHelper.read(book)?.let(CacheManifestHelper::toChapters).orEmpty()
        val chapters = sourceChapters
            .map { chapter ->
                if (chapter.isVolume) {
                    return@map AudioCacheManifest.Chapter.from(chapter, fileCount = 0)
                }
                val chapterDir = File(audioDir, chapter.index.toString())
                if (!ExoPlayerHelper.isMediaCached(chapter.resourceUrl)) {
                    chapterDir.deleteRecursively()
                    return@map AudioCacheManifest.Chapter.from(chapter, fileCount = 0)
                }
                val fileCount = ExoPlayerHelper.copyMediaCache(chapter.resourceUrl, chapterDir)
                if (fileCount <= 0) {
                    chapterDir.deleteRecursively()
                    return@map AudioCacheManifest.Chapter.from(chapter, fileCount = 0)
                }
                hasCache = true
                AudioCacheManifest.Chapter.from(chapter, fileCount = fileCount)
            }
        if (!hasCache) {
            packageDir.deleteRecursively()
            throw IllegalStateException(context.getString(R.string.cache_manage_no_cache))
        }
        File(packageDir, "manifest.json").writeText(
            GSON.toJson(
                AudioCacheManifest(
                    version = AUDIO_CACHE_MANIFEST_VERSION,
                    // Audio manifests cannot currently prove that a source catalog is complete.
                    // Restore therefore always merges with an existing database catalog.
                    catalogComplete = false,
                    bookName = book.name,
                    author = book.author,
                    bookUrl = book.bookUrl,
                    chapters = chapters
                )
            )
        )
        val success = ZipUtils.zipFile(packageDir, zipFile)
        packageDir.deleteRecursively()
        if (!success || !zipFile.exists() || zipFile.length() <= 0L) {
            throw IllegalStateException(context.getString(R.string.cache_manage_pack_failed))
        }
        return zipFile
    }

    private fun groupByBook(items: List<CacheBookItem>): List<CacheBookItem> {
        return flattenCacheItemsForGrouping(items)
            .groupBy { it.groupKey }
            .values
            .mapNotNull { group ->
                val variants = group
                    .sortedWith(
                        compareByDescending<CacheBookItem> { if (it.taskState.isVisibleAudioTask()) 1 else 0 }
                            .thenByDescending { maxOf(it.localCachedCount, it.remoteCachedCount) }
                            .thenByDescending { it.cachedCount }
                            .thenBy { it.sourceName }
                    )
                    .map { it.toSourceVariant() }
                val groupKey = group.firstOrNull()?.groupKey ?: return@mapNotNull null
                val selectedKey = selectedSourceKeys()[groupKey]
                val selected = group.firstOrNull { it.sourceKey == selectedKey }
                    ?: group.firstOrNull { it.taskState.isVisibleAudioTask() }
                    ?: group.maxWithOrNull(
                        compareBy<CacheBookItem> { maxOf(it.localCachedCount, it.remoteCachedCount) }
                            .thenBy { it.cachedCount }
                            .thenBy { it.totalChapterCount }
                    )
                    ?: group.first()
                selected.copy(sourceVariants = variants)
            }
            .sortedWith(
                compareByDescending<CacheBookItem> { maxOf(it.localCachedCount, it.remoteCachedCount) }
                    .thenByDescending { it.cachedCount }
                    .thenBy { it.book.name }
                    .thenBy { it.sourceName }
            )
    }

    private fun flattenCacheItemsForGrouping(items: List<CacheBookItem>): List<CacheBookItem> {
        val flattened = linkedMapOf<String, CacheBookItem>()
        fun put(item: CacheBookItem) {
            flattened[item.cacheKey] = item.copy(sourceVariants = emptyList())
        }
        items.forEach { item ->
            put(item)
            item.sourceVariants.forEach { variant ->
                put(variant.toCacheBookItem(item.mode, item.groupKey))
            }
        }
        return flattened.values.toList()
    }

    private fun buildCacheBookItem(
        book: Book,
        mode: CacheManageMode,
        knownManifest: CacheBookManifest? = null,
        cacheDirNames: Set<String> = emptySet(),
        sourceOrigins: Set<String> = emptySet(),
    ): CacheBookItem? {
        val taskState = AudioCacheTaskManager.snapshot(book.bookUrl)
        if (mode == CacheManageMode.VIDEO) {
            return buildVideoCacheBookItem(book, cacheDirNames, sourceOrigins)
        }
        if (mode == CacheManageMode.AUDIO) {
            return buildAudioCacheBookItem(book, knownManifest, taskState, sourceOrigins)
        }
        if (knownManifest == null &&
            taskState?.active != true &&
            !cacheDirNames.contains(book.getFolderName())
        ) {
            return null
        }
        val needsChapterList = book.totalChapterNum <= 0
        val manifest = knownManifest ?: CacheManifestHelper.read(book)
        val dbChapters = if (needsChapterList) {
            appDb.bookChapterDao.getChapterList(book.bookUrl)
        } else {
            emptyList()
        }
        val chapters = dbChapters.takeIf { it.isNotEmpty() }
            ?: manifest?.let(CacheManifestHelper::toChapters)
            ?: emptyList()
        // ADR-02：目录 .nb 计数走 mtime 缓存，避免每次进入全量 File.list() 构造 HashSet
        val rawCachedCount = CacheScanCache.nbCount(BookHelp.getCacheDir(book))
        if (rawCachedCount <= 0 && taskState?.active != true) {
            CacheManifestHelper.delete(book)
            return null
        }
        val totalChapterCount = book.totalChapterNum.takeIf { it > 0 }
            ?: chapters.size.takeIf { it > 0 }
            ?: rawCachedCount
        val cachedCount = rawCachedCount.coerceAtMost(totalChapterCount)
        return CacheBookItem(
            book = book,
            mode = mode,
            cacheKey = book.cacheRemoteKey(mode.name),
            groupKey = book.cacheGroupKey(mode.name),
            sourceKey = book.cacheSourceKey(),
            sourceName = book.cacheSourceName(),
            cachedCount = cachedCount,
            totalChapterCount = totalChapterCount,
            localCachedCount = cachedCount,
            taskState = taskState,
            manifest = manifest,
            localUpdatedAt = resolveLocalUpdatedAt(book, manifest),
            inBookshelf = true,
            sourceAvailable = isSourceAvailable(book, sourceOrigins)
        )
    }

    /**
     * 视频缓存条目（video-cache-and-multiep V1）。
     *
     * 视频没有云端包与 manifest（本期不做），缓存态以 `.mp4` 文件与
     * [VideoCacheKernel] 的运行期进度共同表达。
     */
    private fun buildVideoCacheBookItem(
        book: Book,
        cacheDirNames: Set<String>,
        sourceOrigins: Set<String>,
    ): CacheBookItem? {
        val progress = VideoCacheKernel.progressOf(book.bookUrl)
        val hasDir = cacheDirNames.contains(book.getFolderName())
        if (!hasDir && !progress.running) return null
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val episodes = chapters.filter { !it.isVolume }
        if (episodes.isEmpty()) return null
        val cacheNames = getCacheFileNames(book)
        val cachedCount = episodes.count { chapter ->
            BookVideoCache.cacheFileNames(book, chapter).any(cacheNames::contains)
        }
        if (cachedCount <= 0 && !progress.running) return null
        return CacheBookItem(
            book = book,
            mode = CacheManageMode.VIDEO,
            cacheKey = book.cacheRemoteKey(CacheManageMode.VIDEO.name),
            groupKey = book.cacheGroupKey(CacheManageMode.VIDEO.name),
            sourceKey = book.cacheSourceKey(),
            sourceName = book.cacheSourceName(),
            cachedCount = cachedCount,
            totalChapterCount = episodes.size,
            localCachedCount = cachedCount,
            videoProgress = progress.takeIf { it.running || it.finished },
            manifest = null,
            inBookshelf = true,
            sourceAvailable = isSourceAvailable(book, sourceOrigins)
        )
    }

    private fun buildAudioCacheBookItem(
        book: Book,
        manifest: CacheBookManifest?,
        taskState: AudioCacheTaskState?,
        sourceOrigins: Set<String>,
    ): CacheBookItem? {
        val hasVisibleTask = taskState.isVisibleAudioTask()
        if (manifest == null && !hasVisibleTask) return null
        val candidateCachedIndexes = manifest.cachedIndexes()
        val manifestChapters = manifest?.let(CacheManifestHelper::toChapters).orEmpty()
        val realCachedCount = getAudioCachedCount(manifestChapters, candidateCachedIndexes)
        val taskCompletedCount = taskState?.completedChapters ?: 0
        val rawCachedCount = maxOf(realCachedCount, taskCompletedCount)
        if (rawCachedCount <= 0 && !hasVisibleTask) {
            CacheManifestHelper.delete(book)
            return null
        }
        val totalChapterCount = book.totalChapterNum.takeIf { it > 0 }
            ?: manifest?.totalChapterNum?.takeIf { it > 0 }
            ?: manifestChapters.size.takeIf { it > 0 }
            ?: taskState?.totalChapters?.takeIf { it > 0 }
            ?: rawCachedCount.coerceAtLeast(1)
        val cachedCount = rawCachedCount.coerceAtMost(totalChapterCount)
        return CacheBookItem(
            book = book,
            mode = CacheManageMode.AUDIO,
            cacheKey = book.cacheRemoteKey(CacheManageMode.AUDIO.name),
            groupKey = book.cacheGroupKey(CacheManageMode.AUDIO.name),
            sourceKey = book.cacheSourceKey(),
            sourceName = book.cacheSourceName(),
            cachedCount = cachedCount,
            totalChapterCount = totalChapterCount,
            localCachedCount = cachedCount,
            taskState = taskState,
            manifest = manifest,
            localUpdatedAt = resolveLocalUpdatedAt(book, manifest),
            inBookshelf = true,
            sourceAvailable = isSourceAvailable(book, sourceOrigins)
        )
    }

    private fun buildCacheBookItem(
        manifest: CacheBookManifest,
        mode: CacheManageMode,
        sourceOrigins: Set<String>,
    ): CacheBookItem? {
        val book = CacheManifestHelper.toBook(manifest)
        // ADR-02：文本/漫画直接信任 manifest 已记录的 cached 计数，不再逐章重扫文件
        val rawCachedCount = if (mode == CacheManageMode.AUDIO) {
            val chapters = CacheManifestHelper.toChapters(manifest)
            getAudioCachedCount(chapters, manifest.cachedIndexes())
        } else {
            manifest.chapters.count { it.cached && !it.isVolume }
        }
        if (rawCachedCount <= 0) {
            if (mode == CacheManageMode.AUDIO) {
                CacheManifestHelper.delete(manifest)
            }
            return null
        }
        val totalChapterCount = manifest.totalChapterNum.takeIf { it > 0 }
            ?: manifest.chapters.size.takeIf { it > 0 }
            ?: rawCachedCount
        return CacheBookItem(
            book = book,
            mode = mode,
            cacheKey = book.cacheRemoteKey(mode.name),
            groupKey = book.cacheGroupKey(mode.name),
            sourceKey = book.cacheSourceKey(),
            sourceName = book.cacheSourceName(),
            cachedCount = rawCachedCount.coerceAtMost(totalChapterCount),
            totalChapterCount = totalChapterCount,
            localCachedCount = rawCachedCount.coerceAtMost(totalChapterCount),
            manifest = manifest,
            localUpdatedAt = resolveLocalUpdatedAt(book, manifest),
            inBookshelf = false,
            sourceAvailable = isSourceAvailable(book, sourceOrigins)
        )
    }

    private fun resolveLocalUpdatedAt(book: Book, manifest: CacheBookManifest?): Long {
        val manifestTime = manifest?.updatedAt ?: 0L
        val dirTime = BookHelp.getCacheDir(book)
            .takeIf { it.exists() }
            ?.lastModified()
            ?: 0L
        return maxOf(manifestTime, dirTime)
    }

    private fun getAudioCachedCount(chapters: List<BookChapter>): Int {
        return getAudioCachedCount(chapters, cachedIndexes = null)
    }

    private fun getAudioCachedCount(
        chapters: List<BookChapter>,
        cachedIndexes: Set<Int>? = null
    ): Int {
        return chapters
            .asSequence()
            .filterNot { it.isVolume }
            .filter { cachedIndexes == null || it.index in cachedIndexes }
            .count { ExoPlayerHelper.isMediaCached(it.resourceUrl) }
    }

    private fun CacheBookManifest?.cachedIndexes(): Set<Int>? {
        return this
            ?.chapters
            ?.asSequence()
            ?.filter { it.cached }
            ?.mapTo(hashSetOf()) { it.index }
    }

    private fun getCacheFileNames(book: Book): Set<String> {
        val cacheDir = BookHelp.getCacheDir(book)
        if (!cacheDir.exists() || !cacheDir.isDirectory) return emptySet()
        return cacheDir.list()?.toSet().orEmpty()
    }

    private fun getCacheFileNames(cacheDir: File): Set<String> {
        if (!cacheDir.exists() || !cacheDir.isDirectory) return emptySet()
        return cacheDir.list()?.toSet().orEmpty()
    }

    private fun isChapterCached(
        book: Book,
        chapter: BookChapter,
        cacheNames: Set<String> = getCacheFileNames(book),
        validateImageContent: Boolean = true
    ): Boolean {
        if (book.isLocal) return false
        if (book.isVideo) {
            // video-cache-and-multiep：视频集以 .mp4 后缀落盘，卷行不计入
            if (chapter.isVolume) return false
            return BookVideoCache.cacheFileNames(book, chapter).any(cacheNames::contains)
        }
        if (book.isAudio) return ExoPlayerHelper.isMediaCached(chapter.resourceUrl)
        val hasContent = BookHelp.getChapterCacheFileNames(book, chapter).any(cacheNames::contains)
        return if (validateImageContent && book.isImage && hasContent) {
            BookHelp.hasImageContent(book, chapter)
        } else {
            hasContent
        }
    }

    private fun getBooks(mode: CacheManageMode): List<Book> {
        return when (mode) {
            CacheManageMode.BOOK -> appDb.bookDao.getByTypeOnLine(BookType.text)
            CacheManageMode.AUDIO -> appDb.bookDao.getByTypeOnLine(BookType.audio)
            CacheManageMode.MANGA -> appDb.bookDao.getByTypeOnLine(BookType.image)
            CacheManageMode.VIDEO -> appDb.bookDao.getByTypeOnLine(BookType.video)
        }
    }

    private fun deleteAudioMediaCache(book: Book) {
        if (!book.isAudio) return
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            .takeIf { it.isNotEmpty() }
            ?: CacheManifestHelper.read(book)?.let(CacheManifestHelper::toChapters).orEmpty()
        chapters
            .forEach { ExoPlayerHelper.removeMediaCache(it.resourceUrl) }
    }

    private fun refreshManifest(book: Book): CacheBookManifest? {
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            .takeIf { it.isNotEmpty() }
            ?: CacheManifestHelper.read(book)?.let(CacheManifestHelper::toChapters).orEmpty()
        if (chapters.isEmpty()) {
            CacheManifestHelper.delete(book)
            return null
        }
        val cacheNames = getCacheFileNames(book)
        return CacheManifestHelper.write(book, chapters) {
            isChapterCached(book, it, cacheNames, validateImageContent = false)
        }
    }

    private suspend fun createMergedUploadPackage(item: CacheBookItem): File {
        val zipFileName = item.remoteZipFileName ?: return createCachePackage(item.book)
        return withContext(Dispatchers.IO) {
            val tempDir = File(appCtx.externalCache, "cache_merge_upload").apply { mkdirs() }
            val remoteZip = File(tempDir, "${zipFileName.removeSuffix(".zip")}_remote.zip").apply {
                if (exists()) delete()
            }
            val remoteDir = File(tempDir, "${zipFileName.removeSuffix(".zip")}_remote").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val mergeDir = File(tempDir, "${zipFileName.removeSuffix(".zip")}_merged_${System.currentTimeMillis()}").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val mergedZip = File(tempDir, "${zipFileName.removeSuffix(".zip")}_merged.zip").apply {
                if (exists()) delete()
            }
            try {
                AppCloudStorage.downloadCachePackage(zipFileName, remoteZip)
                SafeZipExtractor.extract(remoteZip, remoteDir, CACHE_PACKAGE_ZIP_LIMITS)
                if (item.mode == CacheManageMode.AUDIO) {
                    val remotePayload = resolveCachePayloadDir(remoteDir, "manifest.json")
                    copyDirectoryContents(remotePayload, mergeDir, overwrite = true)
                    mergeAudioLocalIntoPackage(item.book, mergeDir)
                } else {
                    val remotePayload = resolveCachePayloadDir(remoteDir, CacheManifestHelper.MANIFEST_FILE_NAME)
                    copyDirectoryContents(remotePayload, mergeDir, overwrite = true)
                    mergeChapterLocalIntoPackage(item.book, mergeDir)
                }
                if (!ZipUtils.zipFile(mergeDir, mergedZip) || !mergedZip.exists() || mergedZip.length() <= 0L) {
                    throw IllegalStateException(context.getString(R.string.cache_manage_pack_failed))
                }
                mergedZip
            } finally {
                remoteZip.delete()
                remoteDir.deleteRecursively()
                mergeDir.deleteRecursively()
            }
        }
    }

    private fun readPackageCachedCount(zipFile: File, mode: CacheManageMode): Int? {
        val tempDir = File(appCtx.externalCache, "cache_package_count").apply { mkdirs() }
        val unzipDir = File(tempDir, "${zipFile.nameWithoutExtension}_${System.currentTimeMillis()}").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        return try {
            SafeZipExtractor.extract(zipFile, unzipDir, CACHE_PACKAGE_ZIP_LIMITS)
            if (mode == CacheManageMode.AUDIO) {
                val payloadDir = resolveCachePayloadDir(unzipDir, "manifest.json")
                val manifestFile = File(payloadDir, "manifest.json")
                GSON.fromJsonObject<AudioCacheManifest>(
                    manifestFile.readTextLimited(CacheManifestHelper.MAX_MANIFEST_BYTES)
                ).getOrNull()
                    ?.chapterList()
                    ?.count { chapter ->
                        !chapter.isVolume &&
                            !chapter.resourceUrl.isNullOrBlank() &&
                            countImportableAudioFiles(
                                File(payloadDir, "audio_cache/${chapter.resolvedCacheDir()}")
                            ) > 0
                    }
            } else {
                val manifest = CacheManifestHelper.read(File(resolveCachePayloadDir(unzipDir, CacheManifestHelper.MANIFEST_FILE_NAME), CacheManifestHelper.MANIFEST_FILE_NAME))
                manifest?.cachedChapterCount
            }
        } catch (_: Throwable) {
            null
        } finally {
            unzipDir.deleteRecursively()
        }
    }

    private fun mergeChapterLocalIntoPackage(book: Book, packageDir: File) {
        val localCacheDir = BookHelp.getCacheDir(book)
        if (!localCacheDir.exists()) return
        val remoteManifest = CacheManifestHelper.read(File(packageDir, CacheManifestHelper.MANIFEST_FILE_NAME))
        copyDirectoryContents(localCacheDir, packageDir, overwrite = true)
        val chapters = mergeChapterLists(
            remoteManifest?.let { CacheManifestHelper.toChapters(it, book.bookUrl) }.orEmpty(),
            CacheManifestHelper.read(book)?.let { CacheManifestHelper.toChapters(it, book.bookUrl) }.orEmpty(),
            appDb.bookChapterDao.getChapterList(book.bookUrl)
        )
        if (chapters.isEmpty()) return
        writeChapterManifestToDir(book, chapters, packageDir, remoteManifest)
    }

    private fun mergeAudioLocalIntoPackage(book: Book, packageDir: File) {
        val localCacheDir = BookHelp.getCacheDir(book)
        if (localCacheDir.exists()) {
            copyDirectoryContents(localCacheDir, File(packageDir, "chapter_cache"), overwrite = true)
        }
        val manifestFile = File(packageDir, "manifest.json")
        val oldManifest = manifestFile.takeIf { it.isFile }
            ?.let {
                runCatching {
                    GSON.fromJsonObject<AudioCacheManifest>(
                        it.readTextLimited(CacheManifestHelper.MAX_MANIFEST_BYTES)
                    ).getOrNull()
                }.getOrNull()
            }
        oldManifest?.validateForRestore(book.bookUrl)
        val databaseChapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
        val localChapters = databaseChapters
            .takeIf { it.isNotEmpty() }
            ?: CacheManifestHelper.read(book)?.let(CacheManifestHelper::toChapters).orEmpty()
        val merged = mergeAudioPackageChapters(
            remote = oldManifest?.chapterList().orEmpty(),
            local = localChapters,
            isLocallyCached = { ExoPlayerHelper.isMediaCached(it.resourceUrl) }
        )
        if (merged.isEmpty()) return

        val audioDir = File(packageDir, "audio_cache").apply { mkdirs() }
        val chapters = merged.map { item ->
            val chapterDir = File(audioDir, item.chapter.resolvedCacheDir())
            if (item.replacePackagedFiles) {
                val localSource = checkNotNull(item.localSource)
                val stagingDir = File(audioDir, ".local_${item.chapter.resolvedCacheDir()}_${System.nanoTime()}")
                if (stagingDir.exists()) stagingDir.deleteRecursively()
                stagingDir.mkdirs()
                try {
                    val copied = ExoPlayerHelper.copyMediaCache(localSource.resourceUrl, stagingDir)
                    check(copied > 0 && countImportableAudioFiles(stagingDir) == copied) {
                        context.getString(R.string.cache_manage_pack_failed)
                    }
                    replaceDirectory(chapterDir, stagingDir)
                } finally {
                    if (stagingDir.exists()) stagingDir.deleteRecursively()
                }
            }
            item.chapter.copy(fileCount = countImportableAudioFiles(chapterDir))
        }
        manifestFile.writeText(
            GSON.toJson(
                AudioCacheManifest(
                    version = AUDIO_CACHE_MANIFEST_VERSION,
                    catalogComplete = false,
                    bookName = book.name.ifBlank { oldManifest?.bookName.orEmpty() },
                    author = book.author.ifBlank { oldManifest?.author.orEmpty() },
                    bookUrl = book.bookUrl,
                    chapters = chapters
                )
            )
        )
    }

    private fun restoreChapterCachePackage(
        book: Book,
        unzipDir: File,
        item: CacheBookItem? = null,
        strategy: CacheSyncStrategy = CacheSyncStrategy.OVERWRITE
    ) {
        val payloadDir = resolveCachePayloadDir(unzipDir, CacheManifestHelper.MANIFEST_FILE_NAME)
        val remoteManifest = CacheManifestHelper.read(File(payloadDir, CacheManifestHelper.MANIFEST_FILE_NAME))
        val localManifest = CacheManifestHelper.read(book)
        val cacheDir = BookHelp.getCacheDir(book)
        val stagingDir = if (strategy == CacheSyncStrategy.MERGE) {
            copyMergedPayloadToStaging(
                baseDir = cacheDir,
                payloadDir = payloadDir,
                targetDir = cacheDir,
                remoteWins = true
            )
        } else {
            copyPayloadToStaging(payloadDir, cacheDir)
        }
        if (strategy == CacheSyncStrategy.MERGE) {
            val chapters = mergeChapterLists(
                remoteManifest?.let { CacheManifestHelper.toChapters(it, book.bookUrl) }.orEmpty(),
                localManifest?.let { CacheManifestHelper.toChapters(it, book.bookUrl) }.orEmpty(),
                appDb.bookChapterDao.getChapterList(book.bookUrl)
            )
            writeChapterManifestToDir(book, chapters, stagingDir, remoteManifest ?: localManifest ?: item?.manifest)
        }
        replaceDirectory(cacheDir, stagingDir)
        val manifest = CacheManifestHelper.read(book) ?: rebuildManifestForRestoredCache(book, item)
        if (manifest == null) {
            throw IllegalStateException(context.getString(R.string.cache_manage_legacy_manifest_missing))
        }
        val chapters = CacheManifestHelper.toChapters(manifest, book.bookUrl)
        if (chapters.isNotEmpty() && appDb.bookDao.has(book.bookUrl)) {
            replaceBookChapters(book.bookUrl, chapters)
        }
    }

    private fun rebuildManifestForRestoredCache(book: Book, item: CacheBookItem?): CacheBookManifest? {
        val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            .takeIf { it.isNotEmpty() }
            ?: item?.manifest?.let { CacheManifestHelper.toChapters(it, book.bookUrl) }.orEmpty()
        if (chapters.isEmpty()) return null
        val cacheNames = getCacheFileNames(book)
        return CacheManifestHelper.write(book, chapters) {
            isChapterCached(book, it, cacheNames, validateImageContent = false)
        }
    }

    private fun mergeChapterLists(vararg lists: List<BookChapter>): List<BookChapter> {
        val merged = linkedMapOf<Int, BookChapter>()
        lists.forEach { chapters ->
            chapters
                .asSequence()
                .forEach { chapter ->
                    merged[chapter.index] = chapter
                }
        }
        return merged.values.sortedBy { it.index }
    }

    private fun writeChapterManifestToDir(
        book: Book,
        chapters: List<BookChapter>,
        packageDir: File,
        fallback: CacheBookManifest?
    ): CacheBookManifest? {
        val realChapters = chapters.filterNot { it.isVolume }
        if (realChapters.isEmpty()) return null
        val cacheNames = getCacheFileNames(packageDir)
        val cachedByIndex = realChapters.associate { chapter ->
            chapter.index to BookHelp.getChapterCacheFileNames(book, chapter).any(cacheNames::contains)
        }
        val cachedCount = cachedByIndex.values.count { it }
        if (cachedCount <= 0) return null
        val manifest = CacheBookManifest(
            bookUrl = book.bookUrl.ifBlank { fallback?.bookUrl.orEmpty() },
            tocUrl = book.tocUrl.ifBlank { fallback?.tocUrl.orEmpty() },
            origin = book.origin.ifBlank { fallback?.origin.orEmpty() },
            originName = book.originName.ifBlank { fallback?.originName.orEmpty() },
            name = book.name.ifBlank { fallback?.name.orEmpty() },
            author = book.author.ifBlank { fallback?.author.orEmpty() },
            kind = book.kind ?: fallback?.kind,
            coverUrl = book.coverUrl ?: fallback?.coverUrl,
            intro = book.intro ?: fallback?.intro,
            type = book.type.takeIf { it > 0 } ?: fallback?.type ?: 0,
            folderName = book.getFolderName(),
            latestChapterTitle = book.latestChapterTitle ?: fallback?.latestChapterTitle,
            totalChapterNum = chapters.size.takeIf { it > 0 } ?: book.totalChapterNum,
            updatedAt = System.currentTimeMillis(),
            chapters = chapters.map { chapter ->
                io.legado.app.help.book.CacheChapterManifest(
                    index = chapter.index,
                    title = chapter.title,
                    isVolume = chapter.isVolume,
                    url = chapter.url,
                    baseUrl = chapter.baseUrl,
                    isVip = chapter.isVip,
                    isPay = chapter.isPay,
                    resourceUrl = chapter.resourceUrl,
                    tag = chapter.tag,
                    wordCount = chapter.wordCount,
                    start = chapter.start,
                    end = chapter.end,
                    startFragmentId = chapter.startFragmentId,
                    endFragmentId = chapter.endFragmentId,
                    variable = chapter.variable,
                    imgUrl = chapter.imgUrl,
                    cached = !chapter.isVolume && cachedByIndex[chapter.index] == true
                )
            }
        )
        File(packageDir, CacheManifestHelper.MANIFEST_FILE_NAME).writeText(GSON.toJson(manifest))
        return manifest
    }

    private fun loadSelectedSourceKeys(): HashMap<String, String> {
        return GSON.fromJsonObject<Map<String, String>>(CacheManager.get(SELECTED_SOURCE_CACHE_KEY))
            .getOrNull()
            ?.toMap()
            ?.let { HashMap(it) }
            ?: hashMapOf()
    }

    private fun saveSelectedSourceKeys() {
        val keys = selectedSourceKeys()
        if (keys.isEmpty()) {
            CacheManager.delete(SELECTED_SOURCE_CACHE_KEY)
        } else {
            CacheManager.put(SELECTED_SOURCE_CACHE_KEY, GSON.toJson(keys))
        }
    }

    private companion object {
        private const val SELECTED_SOURCE_CACHE_KEY = "cacheManageSelectedSourceKeys"
        /** 云端索引异步合并超时上限：超时保留本地结果，不阻塞首屏。 */
        private const val REMOTE_INDEX_TIMEOUT_MS = 8_000L

        /** W2-3.6：单本离线字数重算的章节上限（防超大目录一次重算拖慢 IO）。 */
        private const val MAX_RECOMPUTE_CHAPTERS = 5_000
        private val CACHE_PACKAGE_ZIP_LIMITS = SafeZipLimits(
            maxEntries = 50_000,
            maxEntryBytes = 1024L * 1024L * 1024L,
            maxTotalBytes = 5L * 1024L * 1024L * 1024L,
            maxCompressionRatio = 1_000L
        )
    }

    private fun restoreAudioCachePackage(
        book: Book,
        unzipDir: File,
        strategy: CacheSyncStrategy = CacheSyncStrategy.OVERWRITE
    ) {
        val payloadDir = resolveCachePayloadDir(unzipDir, "manifest.json")
        val manifestFile = File(payloadDir, "manifest.json")
        require(manifestFile.isFile) {
            context.getString(R.string.cache_manage_download_failed_simple)
        }
        val audioManifest = GSON.fromJsonObject<AudioCacheManifest>(
            manifestFile.readTextLimited(CacheManifestHelper.MAX_MANIFEST_BYTES)
        ).getOrNull()
            ?: throw IllegalArgumentException(context.getString(R.string.cache_manage_download_failed_simple))
        runCatching { audioManifest.validateForRestore(book.bookUrl) }
            .getOrElse {
                throw IllegalArgumentException(
                    context.getString(R.string.cache_manage_download_failed_simple),
                    it
                )
            }
        val manifestChapters = audioManifest.chapterList()
        val incomingChapters = manifestChapters.map { it.toBookChapter(book.bookUrl) }
        val audioDir = File(payloadDir, "audio_cache")
        val importTargets = manifestChapters.mapNotNull { chapter ->
            if (chapter.isVolume || chapter.resourceUrl.isNullOrBlank()) return@mapNotNull null
            val sourceDir = File(audioDir, chapter.resolvedCacheDir())
            val expectedFiles = countImportableAudioFiles(sourceDir)
            if (expectedFiles <= 0) return@mapNotNull null
            Triple(chapter, sourceDir, expectedFiles)
        }
        val importedResourceUrls = importTargets.mapNotNullTo(hashSetOf()) { it.first.resourceUrl }

        val chapterCacheDir = File(payloadDir, "chapter_cache")
        val cacheDir = BookHelp.getCacheDir(book)
        val chapterCacheStaging = if (chapterCacheDir.exists()) {
            if (strategy == CacheSyncStrategy.MERGE) {
                copyMergedPayloadToStaging(
                    baseDir = cacheDir,
                    payloadDir = chapterCacheDir,
                    targetDir = cacheDir,
                    remoteWins = true
                )
            } else {
                copyPayloadToStaging(chapterCacheDir, cacheDir)
            }
        } else null

        try {
            importTargets.forEach { (chapter, sourceDir, expectedFiles) ->
                val imported = ExoPlayerHelper.importMediaCache(chapter.resourceUrl, sourceDir)
                check(imported == expectedFiles) {
                    context.getString(R.string.cache_manage_download_failed_simple)
                }
            }

            chapterCacheStaging?.let { replaceDirectory(cacheDir, it) }

            if (incomingChapters.isNotEmpty() && appDb.bookDao.has(book.bookUrl)) {
                val existing = appDb.bookChapterDao.getChapterList(book.bookUrl)
                val restored = mergeRestoredAudioCatalog(
                    existing = existing,
                    incoming = incomingChapters,
                    replaceCatalog = false,
                    preferIncomingResourceUrl = { candidate ->
                        candidate.resourceUrl in importedResourceUrls
                    }
                )
                replaceBookChapters(book.bookUrl, restored)
            }
            refreshManifest(book)
        } finally {
            chapterCacheStaging?.takeIf { it.exists() }?.deleteRecursively()
        }
    }

    private fun replaceBookChapters(bookUrl: String, chapters: List<BookChapter>) {
        appDb.runInTransaction {
            appDb.bookChapterDao.delByBook(bookUrl)
            appDb.bookChapterDao.insert(*chapters.toTypedArray())
        }
    }

    private fun copyPayloadToStaging(payloadDir: File, targetDir: File): File {
        require(payloadDir.exists() && payloadDir.isDirectory) {
            context.getString(R.string.cache_manage_download_failed_simple)
        }
        val parent = targetDir.parentFile
            ?: throw IllegalStateException(context.getString(R.string.cache_manage_download_failed_simple))
        parent.mkdirs()
        val stagingDir = File(parent, "${targetDir.name}.restore_${System.currentTimeMillis()}")
        if (stagingDir.exists()) {
            stagingDir.deleteRecursively()
        }
        stagingDir.mkdirs()
        payloadDir.listFiles()?.forEach { file ->
            val target = File(stagingDir, file.name)
            if (file.isDirectory) {
                file.copyRecursively(target, overwrite = true)
            } else {
                file.copyTo(target, overwrite = true)
            }
        }
        if (stagingDir.listFiles().isNullOrEmpty()) {
            stagingDir.deleteRecursively()
            throw IllegalStateException(context.getString(R.string.cache_manage_no_cache))
        }
        return stagingDir
    }

    private fun copyMergedPayloadToStaging(
        baseDir: File,
        payloadDir: File,
        targetDir: File,
        remoteWins: Boolean
    ): File {
        val parent = targetDir.parentFile
            ?: throw IllegalStateException(context.getString(R.string.cache_manage_download_failed_simple))
        parent.mkdirs()
        val stagingDir = File(parent, "${targetDir.name}.merge_${System.currentTimeMillis()}").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        if (baseDir.exists()) {
            copyDirectoryContents(baseDir, stagingDir, overwrite = true)
        }
        copyDirectoryContents(payloadDir, stagingDir, overwrite = remoteWins)
        if (stagingDir.listFiles().isNullOrEmpty()) {
            stagingDir.deleteRecursively()
            throw IllegalStateException(context.getString(R.string.cache_manage_no_cache))
        }
        return stagingDir
    }

    private fun copyDirectoryContents(sourceDir: File, targetDir: File, overwrite: Boolean) {
        if (!sourceDir.exists() || !sourceDir.isDirectory) return
        targetDir.mkdirs()
        sourceDir.listFiles()?.forEach { file ->
            val target = File(targetDir, file.name)
            if (file.isDirectory) {
                if (target.exists() && !target.isDirectory) {
                    if (overwrite) target.delete() else return@forEach
                }
                copyDirectoryContents(file, target, overwrite)
            } else if (overwrite || !target.exists()) {
                file.copyTo(target, overwrite = true)
            }
        }
    }

    private fun replaceDirectory(targetDir: File, replacementDir: File) {
        val parent = targetDir.parentFile
            ?: throw IllegalStateException(context.getString(R.string.cache_manage_download_failed_simple))
        parent.mkdirs()
        val backupDir = File(parent, "${targetDir.name}.backup_${System.currentTimeMillis()}")
        val hadOld = targetDir.exists()
        if (hadOld && !targetDir.renameTo(backupDir)) {
            replacementDir.deleteRecursively()
            throw IllegalStateException(context.getString(R.string.cache_manage_download_failed_simple))
        }
        try {
            if (!replacementDir.renameTo(targetDir)) {
                replacementDir.copyRecursively(targetDir, overwrite = true)
                replacementDir.deleteRecursively()
            }
            if (hadOld) {
                backupDir.deleteRecursively()
            }
        } catch (e: Throwable) {
            targetDir.deleteRecursively()
            if (hadOld && backupDir.exists()) {
                backupDir.renameTo(targetDir)
            }
            throw e
        }
    }

    private fun resolveCachePayloadDir(unzipDir: File, markerName: String): File {
        if (File(unzipDir, markerName).exists()) return unzipDir
        val childDirs = unzipDir.listFiles()
            ?.filter { it.isDirectory }
            .orEmpty()
        return childDirs.firstOrNull { File(it, markerName).exists() }
            ?: childDirs.singleOrNull()
            ?: unzipDir
    }

    private fun hasRestoredLocalCache(book: Book, mode: CacheManageMode): Boolean {
        val manifest = CacheManifestHelper.read(book) ?: return false
        val chapters = CacheManifestHelper.toChapters(manifest)
        if (mode == CacheManageMode.AUDIO) {
            return getAudioCachedCount(chapters, manifest.cachedIndexes()) > 0
        }
        val cacheNames = getCacheFileNames(book)
        return chapters.any { isChapterCached(book, it, cacheNames, validateImageContent = false) }
    }

    private fun CacheBookItem.toSourceVariant(): CacheBookSourceVariant {
        return CacheBookSourceVariant(
            cacheKey = cacheKey,
            sourceKey = sourceKey,
            sourceName = sourceName,
            book = book,
            cachedCount = cachedCount,
            totalChapterCount = totalChapterCount,
            localCachedCount = localCachedCount,
            remoteCachedCount = remoteCachedCount,
            localUpdatedAt = localUpdatedAt,
            taskState = taskState,
            manifest = manifest,
            inBookshelf = inBookshelf,
            sourceAvailable = sourceAvailable,
            remoteAvailable = remoteAvailable,
            remoteUpdatedAt = remoteUpdatedAt,
            remoteZipFileName = remoteZipFileName
        )
    }

    private fun CacheBookSourceVariant.toCacheBookItem(
        mode: CacheManageMode,
        groupKey: String
    ): CacheBookItem {
        return CacheBookItem(
            book = book,
            mode = mode,
            cacheKey = cacheKey,
            groupKey = groupKey,
            sourceKey = sourceKey,
            sourceName = sourceName,
            cachedCount = cachedCount,
            totalChapterCount = totalChapterCount,
            localCachedCount = localCachedCount,
            remoteCachedCount = remoteCachedCount,
            localUpdatedAt = localUpdatedAt,
            taskState = taskState,
            manifest = manifest,
            inBookshelf = inBookshelf,
            sourceAvailable = sourceAvailable,
            remoteAvailable = remoteAvailable,
            remoteUpdatedAt = remoteUpdatedAt,
            remoteZipFileName = remoteZipFileName
        )
    }
}

enum class CacheManageMode(@StringRes val titleRes: Int, val bookType: Int) {
    BOOK(R.string.cache_manage_books, BookType.text),
    AUDIO(R.string.cache_manage_audio, BookType.audio),
    MANGA(R.string.cache_manage_manga, BookType.image),
    VIDEO(R.string.cache_manage_video, BookType.video)
}

private fun cacheModeForBook(book: Book): CacheManageMode {
    return when {
        book.isVideo -> CacheManageMode.VIDEO
        book.isAudio -> CacheManageMode.AUDIO
        book.isImage -> CacheManageMode.MANGA
        else -> CacheManageMode.BOOK
    }
}

private fun Book.sameCacheBookAs(other: Book, mode: CacheManageMode): Boolean {
    if (cacheGroupKey(mode.name) == other.cacheGroupKey(mode.name)) return true
    val name = normalizedCacheText(this.name)
    val otherName = normalizedCacheText(other.name)
    if (name.isBlank() || name != otherName) return false
    val authors = setOf(
        normalizedCacheText(this.author),
        normalizedCacheText(this.getRealAuthor())
    ).filterTo(hashSetOf()) { it.isNotBlank() }
    if (authors.isEmpty()) return true
    return normalizedCacheText(other.author) in authors ||
            normalizedCacheText(other.getRealAuthor()) in authors
}

private fun CacheCloudIndexItem.matchesBook(book: Book, mode: CacheManageMode): Boolean {
    if (this.mode != mode.name) return false
    if (groupKey == book.cacheGroupKey(mode.name)) return true
    val nameMatched = normalizedCacheText(name) == normalizedCacheText(book.name)
    if (!nameMatched) return false
    val authors = setOf(
        normalizedCacheText(book.author),
        normalizedCacheText(book.getRealAuthor())
    ).filterTo(hashSetOf()) { it.isNotBlank() }
    if (authors.isEmpty()) return true
    return normalizedCacheText(author) in authors
}

private fun normalizedCacheText(value: String?): String {
    return value.orEmpty()
        .trim()
        .lowercase()
        .replace("\\s+".toRegex(), "")
}

enum class CacheChapterFilter {
    ALL,
    CACHED,
    UNCACHED
}

data class CacheBookItem(
    val book: Book,
    val mode: CacheManageMode,
    val cacheKey: String,
    val groupKey: String,
    val sourceKey: String,
    val sourceName: String,
    val cachedCount: Int,
    val totalChapterCount: Int,
    val localCachedCount: Int,
    val remoteCachedCount: Int = 0,
    val localUpdatedAt: Long = 0L,
    val taskState: AudioCacheTaskState? = null,
    /** 视频缓存运行期进度（仅 VIDEO 模式使用） */
    val videoProgress: VideoCacheKernel.Progress? = null,
    val manifest: CacheBookManifest? = null,
    val inBookshelf: Boolean = true,
    val sourceAvailable: Boolean = true,
    val remoteAvailable: Boolean = false,
    val remoteUpdatedAt: Long = 0L,
    val remoteZipFileName: String? = null,
    val sourceVariants: List<CacheBookSourceVariant> = emptyList()
)

enum class CacheDeleteTarget(
    @param:StringRes val labelRes: Int,
    val deleteLocal: Boolean,
    val deleteRemote: Boolean
) {
    LOCAL(R.string.cache_manage_delete_local, deleteLocal = true, deleteRemote = false),
    REMOTE(R.string.cache_manage_delete_remote, deleteLocal = false, deleteRemote = true),
    BOTH(R.string.cache_manage_delete_both, deleteLocal = true, deleteRemote = true)
}

enum class CacheSyncStrategy(@param:StringRes val labelRes: Int) {
    OVERWRITE(R.string.cache_manage_sync_overwrite),
    MERGE(R.string.cache_manage_sync_merge)
}

data class CacheDeleteResult(
    val deletedLocal: Int = 0,
    val deletedRemote: Int = 0,
    val errorMessage: String? = null
) {
    @get:StringRes
    val messageRes: Int?
        get() = if (deletedLocal > 0 || deletedRemote > 0) {
            R.string.delete_success
        } else if (errorMessage != null) {
            null
        } else {
            R.string.cache_manage_delete_none
        }
}

data class CacheBookSourceVariant(
    val cacheKey: String,
    val sourceKey: String,
    val sourceName: String,
    val book: Book,
    val cachedCount: Int,
    val totalChapterCount: Int,
    val localCachedCount: Int,
    val remoteCachedCount: Int = 0,
    val localUpdatedAt: Long = 0L,
    val taskState: AudioCacheTaskState? = null,
    val manifest: CacheBookManifest? = null,
    val inBookshelf: Boolean = true,
    val sourceAvailable: Boolean = true,
    val remoteAvailable: Boolean = false,
    val remoteUpdatedAt: Long = 0L,
    val remoteZipFileName: String? = null
)

fun CacheBookItem.hasRemoteCache(): Boolean {
    return remoteAvailable && (remoteCachedCount > 0 || !remoteZipFileName.isNullOrBlank())
}

data class CacheChapterItem(
    val chapter: BookChapter,
    val cached: Boolean
)

data class CacheSummary(
    val bookCount: Int,
    val cachedChapterCount: Int,
    val mode: CacheManageMode
)

private fun CacheBookManifest.matches(mode: CacheManageMode): Boolean {
    return type and mode.bookType > 0
}

private fun AudioCacheTaskState?.isVisibleAudioTask(): Boolean {
    return this?.active == true || this?.status == CacheTaskStatus.PAUSED
}

private fun List<BookChapter>.filterByKey(key: String?): List<BookChapter> {
    if (key.isNullOrBlank()) return this
    return filter { it.title.contains(key, ignoreCase = true) }
}

private fun List<Int>.toRanges(): List<Pair<Int, Int>> {
    if (isEmpty()) return emptyList()
    val ranges = arrayListOf<Pair<Int, Int>>()
    var start = first()
    var previous = first()
    drop(1).forEach { value ->
        if (value == previous + 1) {
            previous = value
        } else {
            ranges.add(start to previous)
            start = value
            previous = value
        }
    }
    ranges.add(start to previous)
    return ranges
}

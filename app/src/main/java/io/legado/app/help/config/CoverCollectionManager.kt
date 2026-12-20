package io.legado.app.help.config

import android.content.Context
import android.net.Uri
import io.legado.app.R
import androidx.annotation.Keep
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.AppCloudStorage
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.putPrefString
import io.legado.app.constant.AppLog
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object CoverCollectionManager {

    const val MODE_RANDOM = "random"
    const val MODE_SEQUENCE = "sequence"
    const val MODE_MIXED = "mixed"
    private const val indexFileName = "collections.json"
    private const val packageFileName = "collection.json"
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")
    @Volatile
    private var dayCache: List<Collection>? = null
    @Volatile
    private var nightCache: List<Collection>? = null
    private val assignmentCache = hashMapOf<String, MutableList<Assignment>>()

    /**
     * 索引「读-改-写」互斥锁。
     *
     * create/update/delete/import 都是 loadIndex → 修改 → saveIndex；无锁时并发操作会互相覆盖
     * （后写者把先写者的新增/删除丢掉）。这里只包住短时文件 IO，不做长任务占锁。
     */
    private val indexLock = Any()

    private fun <T> mutateIndex(isNight: Boolean, block: (MutableList<Collection>) -> T): T {
        return synchronized(indexLock) {
            val list = loadIndex(isNight).toMutableList()
            val result = block(list)
            saveIndex(isNight, list)
            result
        }
    }

    val rootDir: File
        get() = appCtx.externalFiles.getFile("coverCollections")

    private val tempDir: File
        get() = rootDir.getFile("temp").apply { mkdirs() }

    private val remoteCacheDir: File
        get() = rootDir.getFile("remote_cache").apply { mkdirs() }

    fun isMixedMode(): Boolean {
        val isNight = AppConfig.isNightTheme
        return appCtx.getPrefString(
            if (isNight) PreferKey.coverCollectionModeNight else PreferKey.coverCollectionModeDay,
            MODE_RANDOM
        ) == MODE_MIXED
    }

    fun selectionKey(): String {
        val isNight = AppConfig.isNightTheme
        val collectionId = appCtx.getPrefString(
            if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        ).orEmpty()
        val mode = appCtx.getPrefString(
            if (isNight) PreferKey.coverCollectionModeNight else PreferKey.coverCollectionModeDay,
            MODE_RANDOM
        ).orEmpty()
        return "$isNight:$collectionId:$mode"
    }

    suspend fun load(isNight: Boolean): List<Collection> = withContext(IO) {
        loadIndex(isNight).sortedByDescending { it.updatedAt }
    }

    suspend fun loadEntries(isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> = withContext(IO) {
        val local = loadIndex(isNight)
            .map { Entry(it, Source.LOCAL, collectionDir(it)) }
            .associateBy { it.dirName }
        val remote = loadRemoteOrCache(isNight, containerId, scope).associateBy { it.dirName }
        mergeEntryMaps(local, remote)
    }

    /** R43.5：本地快照（本地合集 + 远端缓存，不联网）——封面页首屏立即上屏。 */
    suspend fun loadSnapshot(isNight: Boolean, containerId: String? = null): List<Entry> = withContext(IO) {
        val local = loadIndex(isNight)
            .map { Entry(it, Source.LOCAL, collectionDir(it)) }
            .associateBy { it.dirName }
        val remote = readRemoteCache(isNight, containerId).associateBy { it.dirName }
        mergeEntryMaps(local, remote)
    }

    private fun mergeEntryMaps(local: Map<String, Entry>, remote: Map<String, Entry>): List<Entry> {
        val keys = local.keys + remote.keys
        return keys.mapNotNull { key ->
            val localEntry = local[key]
            val remoteEntry = remote[key]
            when {
                localEntry != null && remoteEntry != null -> localEntry.copy(
                    source = Source.BOTH,
                    remoteUpdatedAt = remoteEntry.remoteUpdatedAt
                )
                localEntry != null -> localEntry
                remoteEntry != null -> remoteEntry
                else -> null
            }
        }.sortedWith(
            compareBy<Entry> { it.source == Source.REMOTE }
                .thenByDescending { if (it.source == Source.REMOTE) it.remoteUpdatedAt else it.collection.updatedAt }
                .thenBy { it.collection.name }
                .thenBy { it.dirName }
        )
    }

    private const val REMOTE_LIST_TIMEOUT_MS = 4_000L


    suspend fun get(isNight: Boolean, id: String?): Collection? = withContext(IO) {
        if (id.isNullOrBlank()) return@withContext null
        loadIndex(isNight).firstOrNull { it.id == id }
    }

    suspend fun selectedEntry(isNight: Boolean): Entry? = withContext(IO) {
        val key = if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        val id = appCtx.getPrefString(key)?.takeIf { it.isNotBlank() } ?: return@withContext null
        val collection = loadIndex(isNight).firstOrNull { it.id == id } ?: return@withContext null
        Entry(collection, Source.LOCAL, collectionDir(collection))
    }

    suspend fun localEntryForKit(isNight: Boolean, refId: String, name: String): Entry? = withContext(IO) {
        val collection = loadIndex(isNight).firstOrNull {
            it.id == refId || it.dirName == refId || it.name == name
        } ?: return@withContext null
        Entry(collection, Source.LOCAL, collectionDir(collection))
    }

    fun cachedName(isNight: Boolean, id: String?): String? {
        if (id.isNullOrBlank()) return null
        val cache = if (isNight) nightCache else dayCache
        return cache?.firstOrNull { it.id == id }?.name
    }

    suspend fun create(name: String, isNight: Boolean): Collection = withContext(IO) {
        val cleanName = name.trim().ifBlank { if (isNight) "Night collection" else "Day collection" }
        // 目录唯一性与索引写入必须在同一临界区：否则两个并发创建可能取到同一 dirName 并互相覆盖索引
        mutateIndex(isNight) { list ->
            val collection = Collection(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                dirName = uniqueDirName(
                    isNight,
                    cleanName.normalizeFileName().ifBlank { System.currentTimeMillis().toString() }
                ),
                isNight = isNight,
                updatedAt = System.currentTimeMillis()
            )
            collectionDir(collection).mkdirs()
            list.add(collection)
            collection
        }
    }

    suspend fun importZip(context: Context, zipFile: File, isNight: Boolean): Collection = withContext(IO) {
        importZipInternal(zipFile, isNight, overwrite = false, remoteUpdatedAt = 0L).collection
    }

    suspend fun importPackage(context: Context, file: File, isNight: Boolean): Collection = withContext(IO) {
        val zipFile = RedAssetPackage.zipPayload(file, tempDir) ?: return@withContext importZipInternal(
            file,
            isNight,
            overwrite = false,
            remoteUpdatedAt = 0L
        ).collection
        try {
            when (RedAssetPackage.classifyZip(zipFile)) {
                RedAssetPackage.Kind.CoverCollection -> importRedCoverCollection(zipFile, file.nameWithoutExtension, isNight)
                RedAssetPackage.Kind.NavigationBar,
                RedAssetPackage.Kind.ThemeZip -> throw IllegalArgumentException(appCtx.getString(R.string.wrong_format))
                RedAssetPackage.Kind.Unknown -> importZipInternal(zipFile, isNight, overwrite = false, remoteUpdatedAt = 0L).collection
            }
        } finally {
            zipFile.delete()
        }
    }

    suspend fun addImages(context: Context, collection: Collection, uris: List<Uri>): Collection = withContext(IO) {
        val dir = collectionDir(collection).apply { mkdirs() }
        val added = arrayListOf<String>()
        uris.forEachIndexed { index, uri ->
            val ext = resolveExtension(context, uri)
            val file = uniqueFile(dir, "${System.currentTimeMillis()}_${index}.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
            if (file.exists() && file.length() > 0L) {
                added.add(file.absolutePath)
            } else {
                file.delete()
            }
        }
        update(collection.copy(
            images = (collection.images + added).distinct(),
            updatedAt = System.currentTimeMillis()
        ))
    }

    suspend fun deleteImage(collection: Collection, imagePath: String): Collection = withContext(IO) {
        if (imagePath !in collection.images) return@withContext collection
        val collectionDir = collectionDir(collection)
        val nextImages = collection.images.filterNot { it == imagePath }
        val imageFile = File(imagePath)
        runCatching {
            val imageCanonical = imageFile.canonicalFile
            val collectionCanonical = collectionDir.canonicalFile
            if (
                imageCanonical.isFile &&
                imageCanonical.path.startsWith(collectionCanonical.path + File.separator)
            ) {
                imageCanonical.delete()
            }
        }
        clearAssignments(collection.id)
        update(collection.copy(
            images = nextImages,
            updatedAt = System.currentTimeMillis()
        ))
    }

    suspend fun rename(collection: Collection, name: String): Collection = withContext(IO) {
        update(collection.copy(
            name = name.trim().ifBlank { collection.name },
            updatedAt = System.currentTimeMillis()
        ))
    }

    suspend fun update(collection: Collection): Collection = withContext(IO) {
        mutateIndex(collection.isNight) { list ->
            val index = list.indexOfFirst { it.id == collection.id }
            if (index >= 0) {
                list[index] = collection
            } else {
                list.add(collection)
            }
        }
        collection
    }

    suspend fun delete(collection: Collection) = withContext(IO) {
        deleteLocal(Entry(collection, Source.LOCAL, collectionDir(collection)))
    }

    suspend fun deleteLocal(entry: Entry) = withContext(IO) {
        val collection = entry.collection
        mutateIndex(collection.isNight) { list ->
            list.removeAll { it.id == collection.id || it.dirName == entry.dirName }
        }
        FileUtils.delete(entry.localDir ?: collectionDir(collection), deleteRootDir = true)
        clearAssignments(collection.id)
        clearSelectedIfNeeded(collection)
    }

    suspend fun upload(entry: Entry, containerId: String? = null, scope: String? = null) = withContext(IO) {
        AppCloudStorage.uploadCoverCollectionPackage(entry.collection.isNight, entry.dirName, exportZip(entry), containerId, scope)
    }

    suspend fun download(entry: Entry, containerId: String? = null, scope: String? = null): Entry = withContext(IO) {
        val zipFile = tempDir.getFile("${entry.dirName}.zip")
        AppCloudStorage.downloadCoverCollectionPackage(entry.collection.isNight, entry.dirName, zipFile, containerId, scope)
        importZipInternal(zipFile, entry.collection.isNight, overwrite = true, remoteUpdatedAt = entry.remoteUpdatedAt)
            .copy(source = Source.BOTH, remoteUpdatedAt = entry.remoteUpdatedAt)
    }

    suspend fun deleteRemote(entry: Entry, containerId: String? = null, scope: String? = null) = withContext(IO) {
        AppCloudStorage.deleteCoverCollectionPackage(entry.collection.isNight, entry.dirName, containerId, scope)
    }

    suspend fun exportZip(entry: Entry): File = withContext(IO) {
        val localEntry = if (entry.source == Source.REMOTE) download(entry) else entry
        val packageDir = tempDir.getFile("export_${localEntry.dirName}_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        val imagesDir = packageDir.getFile("images").apply { mkdirs() }
        val packagedImages = localEntry.collection.images.mapNotNull { path ->
            val source = File(path)
            if (!source.isFile) return@mapNotNull null
            val target = uniqueFile(imagesDir, source.name.normalizeFileName().ifBlank { "image_${System.currentTimeMillis()}.${source.extension}" })
            source.copyTo(target, overwrite = true)
            "images/${target.name}"
        }
        if (packagedImages.isEmpty()) {
            FileUtils.delete(packageDir, deleteRootDir = true)
            throw IllegalArgumentException(appCtx.getString(R.string.cover_collection_no_images_to_export))
        }
        File(packageDir, packageFileName).writeText(GSON.toJson(localEntry.collection.copy(images = packagedImages)))
        val zipFile = tempDir.getFile("${localEntry.dirName}.zip")
        if (zipFile.exists()) zipFile.delete()
        if (!ZipUtils.zipFile(packageDir, zipFile) || !zipFile.exists() || zipFile.length() <= 0L) {
            FileUtils.delete(packageDir, deleteRootDir = true)
            throw IllegalStateException(appCtx.getString(R.string.cover_collection_export_failed_simple))
        }
        FileUtils.delete(packageDir, deleteRootDir = true)
        zipFile
    }

    fun selectedCollectionCover(book: Book): String? {
        val hasOriginalCover = book.getDisplayCover().isRealCoverPath()
        return selectedCollectionCover(
            bookKey = book.bookUrl.ifBlank { "${book.origin}|${book.name}|${book.author}" },
            hasOriginalCover = hasOriginalCover
        )
    }

    fun selectedCollectionCover(searchBook: SearchBook): String? {
        return selectedCollectionCover(
            bookKey = searchBook.bookUrl.ifBlank { "${searchBook.origin}|${searchBook.name}|${searchBook.author}" },
            hasOriginalCover = searchBook.coverUrl.isRealCoverPath()
        )
    }

    fun selectedCollectionCover(bookKey: String, coverPath: String?): String? {
        return selectedCollectionCover(
            bookKey = bookKey,
            hasOriginalCover = coverPath.isRealCoverPath()
        )
    }

    fun String?.isRealCoverPath(): Boolean {
        val value = this?.trim().orEmpty()
        if (value.isBlank() || value.equals("use_default_cover", ignoreCase = true)) {
            return false
        }
        val lowerValue = value.lowercase()
        return when {
            lowerValue.startsWith("http://") ||
                lowerValue.startsWith("https://") ||
                lowerValue.startsWith("content://") ||
                lowerValue.startsWith("android.resource://") ||
                lowerValue.startsWith("file:///android_asset/") -> true
            lowerValue.startsWith("file://") -> runCatching {
                File(Uri.parse(value).path.orEmpty()).isFile
            }.getOrDefault(false)
            File(value).isAbsolute -> File(value).isFile
            else -> true
        }
    }

    private fun selectedCollectionCover(bookKey: String, hasOriginalCover: Boolean): String? {
        val isNight = AppConfig.isNightTheme
        val collectionId = appCtx.getPrefString(
            if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        ) ?: return null
        val collection = loadIndex(isNight).firstOrNull { it.id == collectionId } ?: return null
        if (collection.images.isEmpty()) return null
        val mode = appCtx.getPrefString(
            if (isNight) PreferKey.coverCollectionModeNight else PreferKey.coverCollectionModeDay,
            MODE_RANDOM
        ) ?: MODE_RANDOM
        if (mode == MODE_MIXED && hasOriginalCover) {
            return null
        }
        val path = when (mode) {
            MODE_SEQUENCE -> assignSequential(collection, bookKey)
            else -> collection.images[stableImageIndex(bookKey, collection.images.size)]
        }
        return path.takeIf { File(it).exists() }
    }

    fun setSelected(isNight: Boolean, collectionId: String?) {
        val key = if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        appCtx.putPrefString(key, collectionId.orEmpty())
    }

    fun collectionDir(collection: Collection): File {
        return typeDir(collection.isNight).getFile(collection.dirName)
    }

    private fun importZipInternal(
        zipFile: File,
        fallbackIsNight: Boolean,
        overwrite: Boolean,
        remoteUpdatedAt: Long
    ): Entry {
        val unzipDir = tempDir.getFile("import_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        return try {
            ZipUtils.unZipToPath(zipFile, unzipDir)
            val packageFile = unzipDir.walkTopDown().firstOrNull { it.isFile && it.name == packageFileName }
            val packageRoot = packageFile?.parentFile ?: unzipDir
            val rawCollection = packageFile
                ?.let { GSON.fromJsonObject<Collection>(it.readText()).getOrNull() }
                ?: Collection(
                    name = zipFile.nameWithoutExtension.ifBlank { "Imported collection" },
                    isNight = fallbackIsNight,
                    updatedAt = System.currentTimeMillis()
                )
            val isNight = rawCollection.isNight.takeIf { packageFile != null } ?: fallbackIsNight
            val baseName = rawCollection.name.ifBlank { zipFile.nameWithoutExtension.ifBlank { "Imported collection" } }
            val baseDirName = rawCollection.dirName.ifBlank { baseName.normalizeFileName() }
                .ifBlank { "collection_${System.currentTimeMillis()}" }
            val dirName = if (overwrite) baseDirName else uniqueDirName(isNight, baseDirName)
            val targetDir = typeDir(isNight).getFile(dirName)
            if (targetDir.exists()) {
                if (overwrite) FileUtils.delete(targetDir, deleteRootDir = true) else error("Collection exists")
            }
            targetDir.mkdirs()
            val imagesDir = targetDir.getFile("images").apply { mkdirs() }
            val candidateFiles = if (packageFile != null) {
                rawCollection.images.mapNotNull { value -> resolvePackageImage(packageRoot, value) }
            } else {
                unzipDir.walkTopDown().filter { it.isFile && it.extension.lowercase() in imageExtensions }.toList()
            }
            val images = candidateFiles.mapNotNull { source ->
                if (!source.isFile || source.extension.lowercase() !in imageExtensions) return@mapNotNull null
                val target = uniqueFile(imagesDir, source.name.normalizeFileName().ifBlank { "image_${System.currentTimeMillis()}.${source.extension}" })
                source.copyTo(target, overwrite = true)
                target.absolutePath
            }
            if (images.isEmpty()) {
                FileUtils.delete(targetDir, deleteRootDir = true)
                throw IllegalArgumentException(appCtx.getString(R.string.cover_collection_zip_no_images))
            }
            val collection = rawCollection.copy(
                id = rawCollection.id.ifBlank { UUID.randomUUID().toString() },
                name = baseName,
                dirName = dirName,
                isNight = isNight,
                images = images,
                updatedAt = if (remoteUpdatedAt > 0L) remoteUpdatedAt else System.currentTimeMillis()
            )
            mutateIndex(isNight) { list ->
                list.removeAll { it.dirName == dirName || it.id == collection.id }
                list.add(collection)
            }
            Entry(collection, Source.LOCAL, targetDir, remoteUpdatedAt)
        } finally {
            FileUtils.delete(unzipDir, deleteRootDir = true)
        }
    }

    private fun importRedCoverCollection(zipFile: File, fallbackName: String, isNight: Boolean): Collection {
        val unzipDir = tempDir.getFile("red_cover_import_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        val packageDir = tempDir.getFile("red_cover_package_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        val imagesDir = packageDir.getFile("images").apply { mkdirs() }
        val packageZip = tempDir.getFile("red_cover_package_${UUID.randomUUID()}.zip")
        return try {
            RedAssetPackage.unzipSecure(zipFile, unzipDir)
            unzipDir.walkTopDown().firstOrNull { it.isFile && it.name == packageFileName }?.let {
                return importZipInternal(zipFile, isNight, overwrite = false, remoteUpdatedAt = 0L).collection
            }
            val images = unzipDir.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in imageExtensions }
                .sortedBy { it.name }
                .mapIndexedNotNull { index, source ->
                    val ext = source.extension.lowercase().ifBlank { "jpg" }
                    val target = File(imagesDir, "cover_${index + 1}.$ext")
                    source.copyTo(target, overwrite = true)
                    "images/${target.name}"
                }
                .toList()
            if (images.isEmpty()) {
                throw IllegalArgumentException(appCtx.getString(R.string.cover_collection_zip_no_images))
            }
            val name = fallbackName.ifBlank { "RED Cover Gallery" }
            val collection = Collection(
                id = UUID.randomUUID().toString(),
                name = name,
                dirName = name.normalizeFileName(),
                isNight = isNight,
                images = images,
                updatedAt = System.currentTimeMillis()
            )
            File(packageDir, packageFileName).writeText(GSON.toJson(collection))
            if (!ZipUtils.zipFile(packageDir, packageZip) || !packageZip.isFile || packageZip.length() <= 0L) {
                throw IllegalArgumentException(appCtx.getString(R.string.wrong_format))
            }
            importZipInternal(packageZip, isNight, overwrite = false, remoteUpdatedAt = 0L).collection
        } finally {
            packageZip.delete()
            FileUtils.delete(unzipDir, deleteRootDir = true)
            FileUtils.delete(packageDir, deleteRootDir = true)
        }
    }

    private suspend fun loadRemote(isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        return AppCloudStorage.listCoverCollectionPackages(isNight, containerId, scope).map { file ->
            val dirName = file.displayName.trimEnd('/').removeSuffix(".zip")
            Entry(
                collection = Collection(
                    id = dirName,
                    name = dirName,
                    dirName = dirName,
                    isNight = isNight,
                    updatedAt = file.lastModify
                ),
                source = Source.REMOTE,
                remoteUpdatedAt = file.lastModify
            )
        }
    }

    private suspend fun loadRemoteOrCache(isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        val cached = readRemoteCache(isNight, containerId)
        return runCatching {
            val remote = withTimeoutOrNull(REMOTE_LIST_TIMEOUT_MS) {
                loadRemote(isNight, containerId, scope)
            }
            if (remote == null) {
                AppLog.put("加载远端封面包列表超时: type=${AppCloudStorage.type}, timeout=${REMOTE_LIST_TIMEOUT_MS}ms")
                cached
            } else {
                writeRemoteCache(isNight, remote, containerId)
                remote
            }
        }.getOrElse {
            AppLog.put("加载远端封面包列表失败\n${it.localizedMessage}", it)
            cached
        }
    }

    private fun remoteCacheFile(isNight: Boolean, containerId: String? = null): File {
        val mode = if (isNight) "night" else "day"
        val suffix = containerId?.takeIf { it.isNotBlank() }?.normalizeFileName()?.let { "_$it" }.orEmpty()
        return remoteCacheDir.getFile("$mode$suffix.json")
    }

    private fun readRemoteCache(isNight: Boolean, containerId: String? = null): List<Entry> {
        val file = remoteCacheFile(isNight, containerId)
        if (!file.exists()) return emptyList()
        return GSON.fromJsonArray<RemoteCache>(file.readText()).getOrDefault(emptyList())
            .filter { it.isNight == isNight }
            .map { cache ->
                Entry(
                    collection = Collection(
                        id = cache.dirName,
                        name = cache.name.ifBlank { cache.dirName },
                        dirName = cache.dirName,
                        isNight = cache.isNight,
                        updatedAt = cache.updatedAt
                    ),
                    source = Source.REMOTE,
                    remoteUpdatedAt = cache.updatedAt
                )
            }
    }

    private fun writeRemoteCache(isNight: Boolean, entries: List<Entry>, containerId: String? = null) {
        remoteCacheFile(isNight, containerId).writeText(GSON.toJson(entries.map {
            RemoteCache(
                name = it.collection.name,
                dirName = it.dirName,
                isNight = it.collection.isNight,
                updatedAt = it.remoteUpdatedAt.takeIf { time -> time > 0L } ?: it.collection.updatedAt
            )
        }))
    }

    private fun typeDir(isNight: Boolean): File {
        return rootDir.getFile(if (isNight) "night" else "day").apply { mkdirs() }
    }

    private fun indexFile(isNight: Boolean): File {
        return typeDir(isNight).getFile(indexFileName)
    }

    private fun loadIndex(isNight: Boolean): List<Collection> {
        (if (isNight) nightCache else dayCache)?.let { return it }
        val file = indexFile(isNight)
        // 崩溃窗口恢复：索引已挪到 backup 但 staging 未安装时，若直接按「文件不存在」返回空表，
        // 之后任意一次保存都会把空表写回 ⇒ 用户集合列表整体消失。先让 AtomicTextFileStore 恢复。
        AtomicTextFileStore(file).recoverInterruptedCommit()
        if (!file.exists()) return emptyList()
        val list = GSON.fromJsonArray<Collection>(file.readText()).getOrDefault(emptyList())
            .map { collection ->
                collection.copy(images = collection.images.filter { File(it).exists() })
            }
        if (isNight) {
            nightCache = list
        } else {
            dayCache = list
        }
        return list
    }

    private fun saveIndex(isNight: Boolean, list: List<Collection>) {
        val file = indexFile(isNight)
        file.parentFile?.mkdirs()
        writeJsonFileAtomically(file, GSON.toJson(list))
        if (isNight) {
            nightCache = list
        } else {
            dayCache = list
        }
    }

    private fun uniqueDirName(isNight: Boolean, preferred: String): String {
        val clean = preferred.normalizeFileName().ifBlank { "collection_${System.currentTimeMillis()}" }
        val existing = loadIndex(isNight).mapTo(hashSetOf()) { it.dirName }
        if (clean !in existing && !typeDir(isNight).getFile(clean).exists()) return clean
        var index = 1
        while (true) {
            val candidate = "${clean}_$index"
            if (candidate !in existing && !typeDir(isNight).getFile(candidate).exists()) return candidate
            index++
        }
    }

    private fun uniqueFile(dir: File, preferredName: String): File {
        val clean = preferredName.normalizeFileName().ifBlank { "image_${System.currentTimeMillis()}.jpg" }
        val base = clean.substringBeforeLast('.', clean)
        val suffix = clean.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        var file = File(dir, clean)
        var index = 1
        while (file.exists()) {
            file = File(dir, "${base}_$index$suffix")
            index++
        }
        return file
    }

    private fun clearSelectedIfNeeded(collection: Collection) {
        val key = if (collection.isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        if (appCtx.getPrefString(key) == collection.id) {
            appCtx.putPrefString(key, "")
        }
    }

    private fun assignmentsFile(collectionId: String): File {
        return rootDir.getFile("assignments").apply { mkdirs() }.getFile("$collectionId.json")
    }

    private fun stableImageIndex(bookKey: String, imageCount: Int): Int {
        return (bookKey.hashCode() and Int.MAX_VALUE) % imageCount
    }

    @Synchronized
    private fun assignSequential(collection: Collection, bookUrl: String): String {
        val assignments = assignmentCache.getOrPut(collection.id) {
            readAssignments(collection.id).toMutableList()
        }
        assignments.firstOrNull { it.bookUrl == bookUrl }?.let {
            return collection.images.getOrNull(it.index % collection.images.size) ?: collection.images.first()
        }
        val index = assignments.size % collection.images.size
        assignments.add(Assignment(bookUrl, index))
        saveAssignments(collection.id, assignments)
        return collection.images[index]
    }

    private fun readAssignments(collectionId: String): List<Assignment> {
        val file = assignmentsFile(collectionId)
        return GSON.fromJsonArray<Assignment>(
            file.takeIf { it.exists() }?.readText()
        ).getOrDefault(emptyList())
    }

    private fun saveAssignments(collectionId: String, assignments: List<Assignment>) {
        // 顺序分配表只是「按书稳定选图」的辅助状态（丢失仅重新洗牌），且会在封面渲染热路径被调用；
        // 这里保持普通写，不引入 fsync/回读开销（索引文件才需要原子写）。
        assignmentsFile(collectionId).writeText(GSON.toJson(assignments))
    }

    @Synchronized
    private fun clearAssignments(collectionId: String) {
        assignmentCache.remove(collectionId)
        assignmentsFile(collectionId).delete()
    }

    private fun resolveExtension(context: Context, uri: Uri): String {
        val last = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
        if (last in imageExtensions) return last!!
        val type = context.contentResolver.getType(uri).orEmpty()
        return when {
            type.contains("png", true) -> "png"
            type.contains("webp", true) -> "webp"
            type.contains("bmp", true) -> "bmp"
            else -> "jpg"
        }
    }

    data class Entry(
        val collection: Collection,
        val source: Source,
        val localDir: File? = null,
        val remoteUpdatedAt: Long = 0L
    ) {
        val dirName: String get() = collection.dirName
    }

    enum class Source {
        LOCAL,
        REMOTE,
        BOTH
    }

    @Keep
    data class Collection(
        val id: String = "",
        val name: String = "",
        val dirName: String = "",
        val isNight: Boolean = false,
        val mode: String = MODE_RANDOM,
        val images: List<String> = emptyList(),
        val updatedAt: Long = 0L
    )

    @Keep
    private data class RemoteCache(
        val name: String = "",
        val dirName: String = "",
        val isNight: Boolean = false,
        val updatedAt: Long = 0L
    )

    @Keep
    private data class Assignment(
        val bookUrl: String = "",
        val index: Int = 0
    )
}

/**
 * 原子写 JSON（封面集合索引）。
 *
 * 为什么必须原子：索引文件是用户封面集合的唯一清单，普通 `writeText` 在进程被杀/掉电时
 * 会留下半截 JSON；读取侧 `fromJsonArray(...).getOrDefault(emptyList())` 会静默得到空列表，
 * 随后任何一次保存都会把空列表写回 ⇒ 集合列表整体「消失」（与第67批缓存索引同类缺陷）。
 * 复用全仓统一的 [AtomicTextFileStore]（staging → 校验 → 原子替换）。
 */
internal fun writeJsonFileAtomically(file: File, json: String) {
    AtomicTextFileStore(file).writeVerified(json) { it == json }
}

/**
 * 包内图片路径解析：只接受**位于包根目录之内**的真实文件。
 *
 * 旧实现 `File(value).isAbsolute ? file : File(packageRoot, value)` 会信任包内 `collection.json`
 * 里的任意绝对路径（以及 `../` 逃逸）⇒ 恶意/损坏的集合包可把 App 可读的任意文件复制进集合目录。
 * 导出侧只写 `images/<name>` 相对路径，故按包根做 canonical 包含判定不会影响正常包。
 *
 * @return 包根内的图片文件；越界、缺失、非法路径一律 null（调用方跳过该条目）
 */
internal fun resolvePackageImage(packageRoot: File, value: String): File? {
    if (value.isBlank()) return null
    val base = runCatching { packageRoot.canonicalFile }.getOrNull() ?: return null
    val candidate = if (File(value).isAbsolute || value.startsWith("/")) {
        File(value)
    } else {
        File(packageRoot, value)
    }
    val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
    val inside = canonical.path.startsWith(base.path + File.separator)
    return canonical.takeIf { inside && it.isFile }
}

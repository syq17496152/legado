package io.legado.app.help.config

import android.content.Context
import android.net.Uri
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.getFile
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.UUID

/**
 * R47：FolderCoverManager 的集合素材操作实现（拆分自 FolderCoverManager，G-38 行数门禁）。
 * 含导出、合集图片编辑、指定引用清理、本地删除/剪枝；公开入口仍为 FolderCoverManager 同名委托方法。
 */
internal object FolderCoverEditOps {

    // ===================== 导出（R47 拆分自 FolderCoverManager） =====================

    suspend fun exportZip(entry: FolderCoverManager.Entry): File = withContext(IO) {
        val packageDir = FolderCoverManager.tempDir.getFile("export_${entry.dirName}_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        try {
            val cover = entry.cover
            val exported = mutableListOf<String>()
            if (cover.images.isNotEmpty()) {
                // R45：多图集合导出（保持相对路径结构）
                FolderCoverManager.imageFiles(cover).forEach { rel ->
                    val image = FolderCoverManager.coverFile(cover, rel) ?: return@forEach
                    val dst = packageDir.getFile(rel)
                    dst.parentFile?.mkdirs()
                    image.copyTo(dst, overwrite = true)
                    exported.add(rel)
                }
                if (exported.isEmpty()) throw IllegalArgumentException("文件夹封面图片缺失")
            } else {
                val image = FolderCoverManager.coverFile(cover)
                if (!image.isFile) throw IllegalArgumentException("文件夹封面图片缺失")
                image.copyTo(packageDir.getFile(image.name), overwrite = true)
            }
            val payload = if (cover.images.isNotEmpty()) {
                cover.copy(image = exported.first(), images = exported)
            } else {
                cover.copy(image = FolderCoverManager.coverFile(cover).name)
            }
            File(packageDir, FolderCoverManager.packageFileName).writeText(GSON.toJson(payload))
            val zipFile = FolderCoverManager.tempDir.getFile("${entry.dirName}.zip")
            if (zipFile.exists()) zipFile.delete()
            if (!ZipUtils.zipFile(packageDir, zipFile) || !zipFile.exists() || zipFile.length() <= 0L) {
                throw IllegalStateException("文件夹封面导出失败")
            }
            zipFile
        } finally {
            FileUtils.delete(packageDir, deleteRootDir = true)
        }
    }

    // ===================== R47：合集图片编辑 =====================

    private fun requireEditable(entry: FolderCoverManager.Entry) {
        if (entry.cover.builtin) {
            throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_builtin_readonly))
        }
    }

    private fun resolveExtension(context: Context, uri: Uri): String {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val fromMime = when {
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("gif") -> "gif"
            mime.contains("bmp") -> "bmp"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            else -> ""
        }
        if (fromMime.isNotBlank()) return fromMime
        val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext.takeIf { it in FolderCoverManager.imageExtensions } ?: "jpg"
    }

    private fun copyImageIntoDir(context: Context, dir: File, relativePath: String, uri: Uri): File? {
        val target = dir.getFile(relativePath)
        target.parentFile?.mkdirs()
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target.takeIf { it.isFile && it.length() > 0L } ?: run {
                target.delete()
                null
            }
        }.getOrNull()
    }

    /** 集合目录内唯一的相对图片路径（prefixDir 如 "images" 或空）。 */
    private fun newRelativeImagePath(dir: File, prefixDir: String, ext: String, index: Int = 0): String {
        var ts = System.currentTimeMillis()
        while (true) {
            val name = "img_${ts}_${index}.$ext"
            val rel = if (prefixDir.isBlank()) name else "$prefixDir/$name"
            if (!dir.getFile(rel).exists()) return rel
            ts++
        }
    }

    /** R47：新建自建合集（相册多选图片；默认名/顺序模式；labels 空由 UI 占位）。 */
    suspend fun createCollection(
        context: Context,
        name: String,
        isNight: Boolean,
        uris: List<Uri>
    ): FolderCoverManager.Entry = withContext(IO) {
        if (uris.isEmpty()) throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_pick_images_first))
        val cleanName = name.trim().ifBlank { appCtx.getString(R.string.folder_cover_default_name) }
        val dirName = FolderCoverManager.uniqueDirName(isNight, cleanName.normalizeFileName().ifBlank { "folder_cover_${System.currentTimeMillis()}" })
        val dir = FolderCoverManager.typeDir(isNight).getFile(dirName).apply { mkdirs() }
        val images = mutableListOf<String>()
        uris.forEachIndexed { index, uri ->
            val ext = resolveExtension(context, uri)
            val rel = newRelativeImagePath(dir, "images", ext, index)
            val copied = copyImageIntoDir(context, dir, rel, uri)
            if (copied != null) images.add(rel)
        }
        if (images.isEmpty()) {
            FileUtils.delete(dir, deleteRootDir = true)
            throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_import_failed))
        }
        val cover = FolderCoverManager.FolderCover(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            dirName = dirName,
            isNight = isNight,
            image = images.first(),
            images = images,
            mode = FolderCoverManager.MODE_SEQUENCE,
            labels = emptyList(),
            updatedAt = System.currentTimeMillis()
        )
        synchronized(FolderCoverManager.indexLock) {
            val list = FolderCoverManager.loadIndex(isNight).toMutableList()
            list.add(cover)
            FolderCoverManager.saveIndex(isNight, list)
        }
        FolderCoverManager.entryOf(cover)
    }

    /** R47：向合集追加图片（labels 对齐补空串）。 */
    suspend fun addImagesToCollection(context: Context, entry: FolderCoverManager.Entry, uris: List<Uri>): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val dir = FolderCoverManager.typeDir(cover.isNight).getFile(cover.dirName)
        val oldImages = FolderCoverManager.imageFiles(cover)
        val prefix = oldImages.firstOrNull()?.substringBeforeLast('/', "") ?: ""
        val added = mutableListOf<String>()
        uris.forEachIndexed { index, uri ->
            val ext = resolveExtension(context, uri)
            val rel = newRelativeImagePath(dir, prefix, ext, index + oldImages.size)
            val copied = copyImageIntoDir(context, dir, rel, uri)
            if (copied != null) added.add(rel)
        }
        if (added.isEmpty()) throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_import_failed))
        val labels = FolderCoverManager.alignedLabels(cover.labels, oldImages.size) + List(added.size) { "" }
        val nextImages = oldImages + added
        val next = cover.copy(
            image = nextImages.first(),
            images = nextImages,
            labels = labels,
            mode = FolderCoverManager.normalizeMode(cover.mode),
            updatedAt = System.currentTimeMillis()
        )
        saveCover(next)
        FolderCoverManager.entryOf(next)
    }

    /** R47：逐张替换合集图片（位置与标签不变；同步替换全局/各套件中指向旧路径的指定引用）。 */
    suspend fun replaceImageInCollection(context: Context, entry: FolderCoverManager.Entry, index: Int, uri: Uri): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val images = FolderCoverManager.imageFiles(cover)
        if (index !in images.indices) return@withContext entry
        val oldRel = images[index]
        val dir = FolderCoverManager.typeDir(cover.isNight).getFile(cover.dirName)
        val prefix = oldRel.substringBeforeLast('/', "")
        val ext = resolveExtension(context, uri)
        val newRel = newRelativeImagePath(dir, prefix, ext, index)
        val copied = copyImageIntoDir(context, dir, newRel, uri)
            ?: throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_import_failed))
        val labels = FolderCoverManager.alignedLabels(cover.labels, images.size)
        val nextImages = images.toMutableList().also { it[index] = newRel }
        val next = cover.copy(
            image = nextImages.first(),
            images = nextImages,
            labels = labels,
            mode = FolderCoverManager.normalizeMode(cover.mode),
            updatedAt = System.currentTimeMillis()
        )
        saveCover(next)
        if (oldRel != newRel) {
            runCatching { FolderCoverManager.coverFile(cover, oldRel)?.delete() }
            replaceSpecifiedRefs(cover.isNight, oldRel, newRel)
        }
        FolderCoverManager.entryOf(next)
    }

    /** R47：删除合集单张图片（至少保留 1 张；清理全局/各套件中指向该图的指定引用）。 */
    suspend fun deleteImageFromCollection(entry: FolderCoverManager.Entry, index: Int): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val images = FolderCoverManager.imageFiles(cover)
        if (index !in images.indices) return@withContext entry
        if (images.size <= 1) throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_keep_one_image))
        val removedRel = images[index]
        val labels = FolderCoverManager.alignedLabels(cover.labels, images.size).toMutableList().also { it.removeAt(index) }
        val nextImages = images.toMutableList().also { it.removeAt(index) }
        val next = cover.copy(
            image = nextImages.first(),
            images = nextImages,
            labels = labels,
            mode = FolderCoverManager.normalizeMode(cover.mode),
            updatedAt = System.currentTimeMillis()
        )
        saveCover(next)
        runCatching { FolderCoverManager.coverFile(cover, removedRel)?.delete() }
        removeSpecifiedRefs(cover.isNight, removedRel)
        FolderCoverManager.entryOf(next)
    }

    /** R47：上移/下移调整顺序（images 与 labels 同步移动，image 首图兼容字段同步）。 */
    suspend fun moveImageInCollection(entry: FolderCoverManager.Entry, from: Int, to: Int): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val images = FolderCoverManager.imageFiles(cover)
        if (from !in images.indices || to !in images.indices || from == to) return@withContext entry
        val labels = FolderCoverManager.alignedLabels(cover.labels, images.size)
        val nextImages = images.toMutableList()
        val nextLabels = labels.toMutableList()
        val img = nextImages.removeAt(from); nextImages.add(to, img)
        val lab = nextLabels.removeAt(from); nextLabels.add(to, lab)
        val next = cover.copy(
            image = nextImages.first(),
            images = nextImages,
            labels = nextLabels,
            mode = FolderCoverManager.normalizeMode(cover.mode),
            updatedAt = System.currentTimeMillis()
        )
        saveCover(next)
        FolderCoverManager.entryOf(next)
    }

    suspend fun setImageLabel(entry: FolderCoverManager.Entry, index: Int, label: String): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val images = FolderCoverManager.imageFiles(cover)
        if (index !in images.indices) return@withContext entry
        val labels = FolderCoverManager.alignedLabels(cover.labels, images.size).toMutableList()
        labels[index] = label.trim()
        val next = cover.copy(labels = labels, images = images, updatedAt = System.currentTimeMillis())
        saveCover(next)
        FolderCoverManager.entryOf(next)
    }

    suspend fun renameCollection(entry: FolderCoverManager.Entry, name: String): FolderCoverManager.Entry = withContext(IO) {
        requireEditable(entry)
        val cover = entry.cover
        val clean = name.trim().ifBlank { return@withContext entry }
        val next = cover.copy(name = clean, updatedAt = System.currentTimeMillis())
        saveCover(next)
        FolderCoverManager.entryOf(next)
    }

    private fun saveCover(cover: FolderCoverManager.FolderCover) {
        synchronized(FolderCoverManager.indexLock) {
            val list = FolderCoverManager.loadIndex(cover.isNight).toMutableList()
            val idx = list.indexOfFirst { it.dirName == cover.dirName || (cover.id.isNotBlank() && it.id == cover.id) }
            if (idx >= 0) list[idx] = cover else list.add(cover)
            FolderCoverManager.saveIndex(cover.isNight, list)
        }
    }

    /** 替换指定引用（全局 + 各套件对应模式）。 */
    private fun replaceSpecifiedRefs(isNight: Boolean, oldRel: String, newRel: String) {
        if (FolderCoverManager.specifiedGlobal(isNight) == oldRel) {
            appCtx.putPrefString(FolderCoverManager.specifiedPrefKey(isNight), newRel)
        }
        val cur = FolderCoverManager.specifiedMap(isNight)
        if (cur.values.any { it == oldRel }) {
            val next = cur.mapValues { if (it.value == oldRel) newRel else it.value }
            synchronized(FolderCoverManager.specifiedMapCache) { FolderCoverManager.specifiedMapCache[isNight] = next }
            appCtx.putPrefString(FolderCoverManager.specifiedMapPrefKey(isNight), GSON.toJson(next))
        }
        if (updateKitSpecifiedRefs(isNight) { path -> if (path == oldRel) newRel else path }) {
            FolderCoverManager.kitConfigsCache = null
        }
    }

    /** 清理指定引用（全局 + 各套件对应模式）。 */
    private fun removeSpecifiedRefs(isNight: Boolean, rel: String) {
        if (FolderCoverManager.specifiedGlobal(isNight) == rel) {
            appCtx.putPrefString(FolderCoverManager.specifiedPrefKey(isNight), "")
        }
        val cur = FolderCoverManager.specifiedMap(isNight)
        if (cur.values.any { it == rel }) {
            val next = cur.filterValues { it != rel }
            synchronized(FolderCoverManager.specifiedMapCache) { FolderCoverManager.specifiedMapCache[isNight] = next }
            appCtx.putPrefString(FolderCoverManager.specifiedMapPrefKey(isNight), GSON.toJson(next))
        }
        if (updateKitSpecifiedRefs(isNight) { path -> if (path == rel) "" else path }) {
            FolderCoverManager.kitConfigsCache = null
        }
    }

    private fun updateKitSpecifiedRefs(isNight: Boolean, transform: (String) -> String): Boolean {
        val map = FolderCoverManager.loadKitConfigs()
        var changed = false
        val nextMap = map.toMutableMap()
        map.forEach { (kid, scopes) ->
            fun fix(cfg: FolderCoverManager.KitFolderCoverConfig): FolderCoverManager.KitFolderCoverConfig {
                val sg = cfg.specifiedGlobal.takeIf { it.isNotBlank() }?.let(transform) ?: cfg.specifiedGlobal
                val sm = if (cfg.specifiedMap.isEmpty()) {
                    cfg.specifiedMap
                } else {
                    val updated = cfg.specifiedMap.mapValues { transform(it.value) }
                        .filterValues { it.isNotBlank() }
                    updated
                }
                return if (sg != cfg.specifiedGlobal || sm != cfg.specifiedMap) cfg.copy(specifiedGlobal = sg, specifiedMap = sm) else cfg
            }
            val day = if (isNight) scopes.day else fix(scopes.day)
            val night = if (isNight) fix(scopes.night) else scopes.night
            if (day != scopes.day || night != scopes.night) {
                nextMap[kid] = scopes.copy(day = day, night = night)
                changed = true
            }
        }
        if (changed) {
            appCtx.putPrefString(PreferKey.folderCoverKitConfigs, GSON.toJson(nextMap))
            FolderCoverManager.kitConfigsCache = nextMap
        }
        return changed
    }

    /** 删除合集后：所有引用该目录的套件模式配置复位为「跟随全局默认」。 */
    private fun resetKitConfigsForDeletedDir(dirName: String) {
        val map = FolderCoverManager.loadKitConfigs()
        var changed = false
        val nextMap = map.toMutableMap()
        map.forEach { (kid, scopes) ->
            val day = if (scopes.day.dirName == dirName) FolderCoverManager.KitFolderCoverConfig() else scopes.day
            val night = if (scopes.night.dirName == dirName) FolderCoverManager.KitFolderCoverConfig() else scopes.night
            if (day != scopes.day || night != scopes.night) {
                nextMap[kid] = scopes.copy(day = day, night = night)
                changed = true
            }
        }
        if (changed) {
            appCtx.putPrefString(PreferKey.folderCoverKitConfigs, GSON.toJson(nextMap))
            FolderCoverManager.kitConfigsCache = nextMap
        }
    }

    suspend fun deleteLocal(entry: FolderCoverManager.Entry) = withContext(IO) {
        val cover = entry.cover
        if (cover.builtin) {
            throw IllegalArgumentException(appCtx.getString(R.string.folder_cover_builtin_readonly))
        }
        synchronized(FolderCoverManager.indexLock) {
            val list = FolderCoverManager.loadIndex(cover.isNight).toMutableList()
            list.removeAll { it.dirName == cover.dirName }
            FolderCoverManager.saveIndex(cover.isNight, list)
        }
        FileUtils.delete(entry.localDir ?: FolderCoverManager.typeDir(cover.isNight).getFile(cover.dirName), deleteRootDir = true)
        if (FolderCoverManager.selectedDirName(cover.isNight) == cover.dirName) {
            FolderCoverManager.setSelected(cover.isNight, null)
            // R45：删除当前选中集合时清空该模式的模式/指定偏好，避免残留失效路径
            FolderCoverManager.setMode(cover.isNight, null)
            FolderCoverManager.setSpecifiedGlobal(cover.isNight, null)
            synchronized(FolderCoverManager.specifiedMapCache) { FolderCoverManager.specifiedMapCache.remove(cover.isNight) }
            appCtx.putPrefString(FolderCoverManager.specifiedMapPrefKey(cover.isNight), "")
        }
        resetKitConfigsForDeletedDir(cover.dirName)
    }

    /**
     * R45：清理指定前缀的本地文件夹封面目录/索引项（保留 keepDirNames 中引用）。
     * 同时处理索引内外残留（旧版本升级产生的 `_1/_2` 孤儿目录），返回清理数量。
     */
    suspend fun pruneUnreferencedLocalDirs(
        isNight: Boolean,
        keepDirNames: Set<String>,
        dirNamePrefix: String
    ): Int = withContext(IO) {
        if (dirNamePrefix.isBlank()) return@withContext 0
        var removed = 0
        synchronized(FolderCoverManager.indexLock) {
            val list = FolderCoverManager.loadIndex(isNight)
            val builtinDirs = list.filter { it.builtin }.mapTo(hashSetOf()) { it.dirName }
            val filtered = list.filterNot {
                !it.builtin && it.dirName.startsWith(dirNamePrefix) && it.dirName !in keepDirNames
            }
            if (filtered.size != list.size) {
                removed += list.size - filtered.size
                FolderCoverManager.saveIndex(isNight, filtered)
            }
        }
        val builtinDirs = FolderCoverManager.loadIndex(isNight).filter { it.builtin }.mapTo(hashSetOf()) { it.dirName }
        FolderCoverManager.typeDir(isNight).listFiles()?.forEach { dir ->
            if (dir.isDirectory && dir.name.startsWith(dirNamePrefix) &&
                dir.name !in keepDirNames && dir.name !in builtinDirs
            ) {
                FileUtils.delete(dir, deleteRootDir = true)
                removed++
            }
        }
        if (removed > 0) FolderCoverManager.invalidate()
        removed
    }
}

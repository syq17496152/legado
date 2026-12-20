package io.legado.app.help.storage

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.ReadAloudBgmTrack
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.getFolderNameNoCache
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.cloud.S3ContainerManager
import io.legado.app.model.BookCover
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.ui.book.read.config.HighlightRuleStore
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.RealPathUtil
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getSharedPreferences
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.openInputStream
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.outputStream
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import androidx.core.content.edit

/**
 * F-P0-2 备份选择器（借鉴蛋蛋Max）
 * 章节缓存信息，记录单个章节的缓存文件信息
 */
data class ChapterCacheInfo(
    val index: Int,
    val title: String,
    val titleMD5: String,
    val fileName: String
)

/**
 * F-P0-2 备份选择器（借鉴蛋蛋Max）
 * 书籍缓存索引，恢复时用于匹配
 */
data class BookCacheIndex(
    val bookUrl: String,
    val bookName: String,
    val author: String,
    val folderName: String,
    val chapters: List<ChapterCacheInfo> = emptyList()
)

/**
 * 备份
 */
object Backup {

    /** 备份阶段（R21.8）：收集 → 写 JSON（n/N）→ 打包 → 上传 */
    enum class Stage { COLLECT, WRITE, PACK, UPLOAD }

    /** 阶段回调（默认 null：其它调用点行为完全不变） */
    private var stageListener: ((Stage, Int, Int) -> Unit)? = null
    private var writtenFiles = 0
    private var selectedTotal = 0

    private fun report(stage: Stage, done: Int = writtenFiles, total: Int = selectedTotal) {
        stageListener?.invoke(stage, done, total)
    }

    internal const val runtimeSourceCacheFileName = "runtimeSourceCache.json"
    internal const val bookCacheFolderName = "book_cache"
    private const val bookCacheIndexFileName = "bookCacheIndex.json"
    internal const val READ_BG_DIR = "bg"
    // NEW-51：朗读配乐/音效音频目录（存储侧与 `ReadAloudBgmManageActivity` 的
    // `File(filesDir, "readAloudAudio/$assetType")` 同口径；备份/恢复共用本常量防再次漂移）。
    internal const val READ_ALOUD_AUDIO_DIR = "readAloudAudio"
    // TV 版 V1（Phase 4.4）：频道配置在备份包内的相对条目（非 Room 表，按文件直拷）
    internal const val TV_CHANNELS_ENTRY = "tv/channels.json"

    val backupPath: String by lazy {
        appCtx.filesDir.getFile("backup").createFolderIfNotExist().absolutePath
    }
    val zipFilePath = "${appCtx.externalFiles.absolutePath}${File.separator}tmp_backup.zip"

    private const val TAG = "Backup"

    /** SAF 备份包的创建 MIME（不可为空串，见 `copyBackup(context, uri, fileName)` 注释） */
    internal fun safMimeTypeFor(fileName: String): String =
        if (fileName.endsWith(".zip", ignoreCase = true)) "application/zip"
        else "application/octet-stream"

    // 🔴 已删除死清单 `backupFileNames`（2026-09-27 / REQ-05 对等性修复）
    // 该 lazy 数组**全仓零运行时引用**（仅被注释文字与本单测的历史 KDoc 提及），
    // 是「同一批文件名写在第 3 处」的漂移源头：它既不参与写出、也不参与还原，
    // 却让读者以为「清单已覆盖」。真实三处 = `BackupSelectorConfig.allItems`（勾选）
    // + `Backup.backup()` 写出分支 + `Restore.restore()` 还原分支（AD-20 四处表另含 Web 备份）。

    /**
     * F-P0-2 备份选择器：获取所有背景图片文件
     */
    fun getBackgroundImageFiles(): List<File> {
        val files = mutableListOf<File>()

        // 阅读界面背景图片
        getReadBackgroundImageFiles().let { files.addAll(it) }

        // 主题背景图片（白天/夜间）
        listOf(PreferKey.bgImage, PreferKey.bgImageN).forEach { prefKey ->
            appCtx.getPrefString(prefKey)?.let { path ->
                resolveThemeBackgroundFile(path, prefKey)?.let { files.add(it) }
            }
        }

        // 主题配置中的背景图片
        getThemeConfigBackgroundFiles().forEach { (_, file) -> files.add(file) }

        return files.distinctBy { it.absolutePath }
    }

    private fun getReadBackgroundImageFiles(): List<File> {
        return ReadBookConfig.getAllPicBgStr().mapNotNull { bg ->
            val file = if (bg.contains(File.separator)) {
                File(bg)
            } else {
                appCtx.externalFiles.getFile(READ_BG_DIR, bg)
            }
            file.takeIf { it.exists() && it.isFile }
        }.distinctBy { it.absolutePath }
    }

    private fun resolveThemeBackgroundFile(path: String, prefKey: String): File? {
        val file = when {
            path.startsWith("http") -> {
                val name = ThemeConfig.getUrlToFile(path)
                appCtx.externalFiles.getFile(prefKey, name)
            }
            path.contains(File.separator) -> File(path)
            else -> appCtx.externalFiles.getFile(prefKey, path)
        }
        return file.takeIf { it.exists() && it.isFile }
    }

    private fun getThemeConfigBackgroundFiles(): List<Pair<String, File>> {
        return ThemeConfig.configList.mapNotNull { config ->
            val bgPath = config.backgroundImgPath ?: return@mapNotNull null
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            resolveThemeBackgroundFile(bgPath, prefKey)?.let { prefKey to it }
        }.distinctBy { "${it.first}:${it.second.absolutePath}" }
    }

    private fun getRuntimeSourceCaches(): List<Cache> {
        return appDb.cacheDao.getRuntimeSourceCaches()
    }

    internal fun stageRuntimeSourceCaches(rootPath: String) {
        val runtimeCaches = getRuntimeSourceCaches()
        FileUtils.createFileIfNotExist(rootPath + File.separator + runtimeSourceCacheFileName)
            .writeText(GSON.toJson(runtimeCaches))
    }

    /**
     * TV 版 V1（Phase 4.4）：把 `files/tv/channels.json` 纳入备份包（`tv/channels.json`）。
     *
     * 该文件不是 Room 表，无法走 `writeListToJson`；直接复制原文件可保留频道结构
     * （`TvChannelStore` 写入时已做原子写与清洗）。文件缺失时跳过（未使用 TV 版的用户）。
     */
    internal fun stageTvChannels(rootPath: String) {
        val source = File(appCtx.filesDir, "tv/channels.json")
        if (!source.isFile) return
        runCatching {
            val target = File(rootPath, "tv/channels.json")
            target.parentFile?.mkdirs()
            source.copyTo(target, overwrite = true)
        }.onFailure {
            LogUtils.d(TAG, "TV 频道配置备份失败")
        }
    }

    /**
     * W4-5.1（D4 / U-P0-2）：把排版配置引用的字体文件平铺备份到根目录。
     *
     * 与 `ReadBookConfig.normalizeForBackup` 的**纯文件名**口径配对：恢复侧
     * `Restore.restoreReadFonts` 拷回 `externalFiles/font/` 后，`initConfigs()` 即可解析到。
     * 同名不同源只备份首个（与 `ReadBookConfig.import` 按文件名落盘一致）。
     */
    internal fun stageFontFiles(rootPath: String) {
        val entries = BackupFontFiles.plan(
            paths = ReadBookConfig.getUsedFontPaths(),
            docName = { path -> FileDoc.fromFile(path).name },
            // content URI 在拷入时再真正打开；文件路径直接判定可读性
            exists = { path -> if (path.isContentScheme()) true else File(path).isFile }
        )
        entries.forEach { entry ->
            kotlin.runCatching {
                FileDoc.fromFile(entry.path).openInputStream().getOrNull()?.use { input ->
                    File(rootPath, entry.name).outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }.onFailure {
                LogUtils.d(TAG, "字体备份失败: ${entry.name}")
            }
        }
    }

    /**
     * F-P0-2 备份选择器：备份阅读+主题背景图片到临时目录
     */
    fun stageBackgroundImageFiles(rootPath: String) {
        getReadBackgroundImageFiles().forEach { bgFile ->
            bgFile.copyTo(File(rootPath, bgFile.name), overwrite = true)
        }
        listOf(PreferKey.bgImage, PreferKey.bgImageN).forEach { prefKey ->
            appCtx.getPrefString(prefKey)?.let { path ->
                resolveThemeBackgroundFile(path, prefKey)
            }?.let { bgFile ->
                val targetDir = File(rootPath, prefKey).createFolderIfNotExist()
                bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
            }
        }
        getThemeConfigBackgroundFiles().forEach { (prefKey, bgFile) ->
            val targetDir = File(rootPath, prefKey).createFolderIfNotExist()
            bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
        }
    }

    /**
     * F-P0-2 备份选择器：备份高亮规则背景图片到临时目录
     */
    fun stageHighlightRuleBackgroundFiles(rootPath: String) {
        val targetDir = File(rootPath, HighlightRuleStore.backupBgDirName).createFolderIfNotExist()
        HighlightRuleStore.getUsedBgImageFiles(appCtx).forEach { bgFile ->
            bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
        }
    }

    /**
     * F-P0-2 备份选择器：备份封面图集到临时目录
     */
    internal fun stageCoverGallery(rootPath: String) {
        val groups = appDb.coverGalleryDao.allGroups
        if (groups.isEmpty()) return
        val imagesByGroup = appDb.coverGalleryDao.allImages.groupBy { it.groupId }
        val rootDir = File(rootPath, CoverGalleryRepository.backupDirName).createFolderIfNotExist()
        val usedFolderNames = hashSetOf<String>()
        groups.forEachIndexed { index, group ->
            val folderName = uniqueCoverGalleryFolderName(group.name, index, usedFolderNames)
            val groupDir = File(rootDir, folderName).createFolderIfNotExist()
            imagesByGroup[group.id].orEmpty()
                .sortedWith(compareBy({ it.order }, { it.id }))
                .map { File(it.path) }
                .filter { it.exists() && it.isFile }
                .distinctBy { it.absolutePath }
                .forEach { imageFile ->
                    imageFile.copyTo(File(groupDir, imageFile.name), overwrite = true)
                }
        }
    }

    /**
     * NEW-51（2026-10-16）：朗读配乐 / 音效（分组 + 曲目 + 音频文件）纳入备份。
     *
     * 缺陷背景（用户可感）：`read_aloud_bgm_groups` / `read_aloud_bgm_tracks` 两张表此前
     * 在 `help/storage` 下**零引用** ⇒ 换机 / 重装 / 恢复后用户导入的分组与音频全丢；且音频来自
     * 用户本地文件（非可下载产物）**无法重建**，与「划线 / 名场面书签均入备份」的既有口径不一致。
     *
     * 布局（反向映射见 `Restore.restoreReadAloudBgm`）：元数据 JSON 放备份根；
     * 音频整目录复制到 `<根>/readAloudAudio/`（保留 `<assetType>/` 子目录，与存储侧同构）。
     */
    internal suspend fun stageReadAloudBgm(rootPath: String) {
        writeListToJson(appDb.readAloudBgmDao.groups(), "readAloudBgmGroups.json", rootPath)
        // 全量曲目（含未启用项）：`assetType` 列只由 `normalizeAssetType` 写入 ⇒ 值域恰好是
        // TYPE_BGM / TYPE_SFX 两种，按类型分别取即全量；若日后新增第三种类型，此处需同步扩展。
        writeListToJson(
            appDb.readAloudBgmDao.tracksByType(ReadAloudBgmTrack.TYPE_BGM) +
                appDb.readAloudBgmDao.tracksByType(ReadAloudBgmTrack.TYPE_SFX),
            "readAloudBgmTracks.json", rootPath
        )
        val audioRoot = File(appCtx.filesDir, READ_ALOUD_AUDIO_DIR)
        if (!audioRoot.isDirectory) return
        val target = File(rootPath, READ_ALOUD_AUDIO_DIR).createFolderIfNotExist()
        audioRoot.listFiles()?.filter { it.isDirectory }?.forEach { typeDir ->
            typeDir.copyRecursively(File(target, typeDir.name), overwrite = true)
        }
    }

    private fun uniqueCoverGalleryFolderName(
        groupName: String,
        index: Int,
        usedFolderNames: MutableSet<String>
    ): String {
        val fallbackName = "group${index + 1}"
        val baseName = groupName.ifBlank { fallbackName }.normalizeFileName().ifBlank {
            fallbackName
        }
        var folderName = baseName
        var suffix = 2
        while (!usedFolderNames.add(folderName)) {
            folderName = "$baseName ($suffix)"
            suffix++
        }
        return folderName
    }

    /**
     * F-P0-2 备份选择器：备份选中书籍的缓存文件 + 章节索引
     */
    internal fun stageBookCache(rootPath: String) {
        val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
        if (selectedBooks.isEmpty()) {
            LogUtils.d(TAG, "没有选中要备份缓存的书籍")
            return
        }

        val cacheDir = File(BookHelp.cachePath)
        if (!cacheDir.exists() || !cacheDir.isDirectory) {
            LogUtils.d(TAG, "书籍缓存目录不存在")
            return
        }

        val bookCacheIndexList = mutableListOf<BookCacheIndex>()
        val targetCacheDir = File(rootPath, bookCacheFolderName).createFolderIfNotExist()

        selectedBooks.forEach { book ->
            val folderName = book.getFolderNameNoCache()
            val bookFolder = File(cacheDir, folderName)

            if (!bookFolder.exists() || !bookFolder.isDirectory) {
                LogUtils.d(TAG, "书籍缓存文件夹不存在: ${book.name}")
                return@forEach
            }

            val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl)
            val chapterMap = chapterList.associateBy { it.index }

            val chapterCacheInfos = mutableListOf<ChapterCacheInfo>()
            bookFolder.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".nb")) {
                    parseChapterFileName(file.name, chapterMap)?.let { chapterCacheInfos.add(it) }
                }
            }

            bookCacheIndexList.add(
                BookCacheIndex(
                    bookUrl = book.bookUrl,
                    bookName = book.name,
                    author = book.author ?: "",
                    folderName = folderName,
                    chapters = chapterCacheInfos.sortedBy { it.index }
                )
            )

            val targetBookDir = File(targetCacheDir, folderName).createFolderIfNotExist()
            bookFolder.copyRecursively(targetBookDir, overwrite = true)
            LogUtils.d(TAG, "备份书籍缓存: ${book.name} -> $folderName, 章节数: ${chapterCacheInfos.size}")
        }

        if (bookCacheIndexList.isNotEmpty()) {
            val indexFile = File(rootPath, bookCacheIndexFileName)
            indexFile.writeText(GSON.toJson(bookCacheIndexList))
            LogUtils.d(TAG, "书籍缓存索引已保存，共 ${bookCacheIndexList.size} 本书")
        }
    }

    private fun parseChapterFileName(
        fileName: String,
        chapterMap: Map<Int, BookChapter>
    ): ChapterCacheInfo? {
        if (!fileName.endsWith(".nb")) return null
        val nameWithoutExt = fileName.removeSuffix(".nb")
        val parts = nameWithoutExt.split("-")
        if (parts.size != 2) return null
        val index = parts[0].toIntOrNull() ?: return null
        val titleMD5 = parts[1]
        val chapter = chapterMap[index] ?: return null
        return ChapterCacheInfo(
            index = index,
            title = chapter.title,
            titleMD5 = titleMD5,
            fileName = fileName
        )
    }

    /**
     * F-P0-2 备份选择器：备份选中书籍的章节目录（与缓存一起，确保恢复后可读）
     */
    internal suspend fun stageBookChapterForCache(rootPath: String) {
        val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
        if (selectedBooks.isEmpty()) return

        val allChapters = mutableListOf<BookChapter>()
        selectedBooks.forEach { book ->
            val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            allChapters.addAll(chapters)
        }

        if (allChapters.isNotEmpty()) {
            writeListToJson(allChapters, "bookChapterCache.json", rootPath)
            LogUtils.d(TAG, "章节目录已备份，共 ${allChapters.size} 章")
        }
    }

    private fun getNowZipFileName(): String {
        val backupDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            .format(Date(System.currentTimeMillis()))
        val deviceName = AppConfig.webDavDeviceName
        return if (deviceName?.isNotBlank() == true) {
            "backup${backupDate}-${deviceName}.zip"
        } else {
            "backup${backupDate}.zip"
        }.normalizeFileName()
    }

    private fun shouldBackup(): Boolean {
        val lastBackup = LocalConfig.lastBackup
        return lastBackup + TimeUnit.DAYS.toMillis(1) < System.currentTimeMillis()
    }

    fun autoBack(context: Context) {
        if (!shouldBackup()) return
        Coroutine.async {
            // R9：与恢复共用跨流程共享锁，避免定时备份与恢复并发清空工作目录
            BackupRestoreLock.withStorageLock {
                // R16 + T1-37：统一取云端最近备份（AppCloudStorage 覆盖 S3/WebDAV 双栈）；
                // 查询失败（null）时 lastModify=0 ⇒ 不跳过，回退「当天前缀」判据
                val now = System.currentTimeMillis()
                val latestCloud = kotlin.runCatching { AppCloudStorage.lastBackup() }
                    .getOrNull()?.getOrNull()
                val cloudLastModify = latestCloud?.lastModify ?: 0L
                if (AutoBackupDecision.shouldSkipByCloudLastModify(cloudLastModify, now)) {
                    // 禁止把未来时间写进本地戳（防设备时间漂移导致此后长期不备份）
                    LocalConfig.lastBackup =
                        AutoBackupDecision.normalizeLastBackupTime(cloudLastModify, now)
                    AppLog.put("BackupDiag 自动备份跳过: 云端已有 24h 内备份")
                    return@withStorageLock
                }
                if (shouldBackup()) {
                    val backupZipFileName = getNowZipFileName()
                    // T1-37：文件名含设备名 ⇒ 跨设备精确名永不相等，兜底改为「当天已有任意设备备份」
                    val todayPrefix = "backup" + SimpleDateFormat(
                        "yyyy-MM-dd", Locale.getDefault()
                    ).format(Date())
                    val hasTodayBackup =
                        AutoBackupDecision.matchesDayPrefix(latestCloud?.displayName, todayPrefix)
                    if (!hasTodayBackup && !AppCloudStorage.hasBackup(backupZipFileName)) {
                        // B7：自动备份同样不得在云未配置时把整次备份判失败 —— 未配置就只落本地
                        backup(context, AppConfig.backupPath, uploadCloud = AppCloudStorage.isOk)
                    } else {
                        LocalConfig.lastBackup = System.currentTimeMillis()
                    }
                }
            }
        }.onError {
            AppLog.put("自动备份失败\n${it.localizedMessage}")
        }
    }

    suspend fun backupLocked(
        context: Context,
        path: String?,
        uploadCloud: Boolean = true,
        uploadWebDavFallback: Boolean = false,
        onStage: ((Stage, Int, Int) -> Unit)? = null
    ) {
        // R9：与恢复共用跨流程共享锁；临界区内禁止再调 backupLocked/restoreLocked（不可重入）
        BackupRestoreLock.withStorageLock {
            withContext(IO) {
                stageListener = onStage
                try {
                    backup(context, path, uploadCloud, uploadWebDavFallback)
                    // 诊断埋点（2026-09-15 日志盲区审计 P1）：备份成功完成原只进 logcat（LogUtils.d），
                    // App 日志页不可见；数据安全操作成败必须留痕
                    AppLog.put("BackupDiag 备份完成: cloud=$uploadCloud")
                } finally {
                    stageListener = null
                }
            }
        }
    }

    /**
     * F-P0-2 备份选择器：核心备份逻辑
     * 根据用户在 BackupSelectorConfig 中的选择决定备份哪些内容
     */
    private suspend fun backup(
        context: Context,
        path: String?,
        uploadCloud: Boolean = true,
        uploadWebDavFallback: Boolean = false
    ) {
        LogUtils.d(TAG, "开始备份 path:$path")
        // 「最近备份时间」只在备份真正成功后写入（见本函数末尾）：原实现首行就写，
        // 任何失败（未选内容/加密/打包/写盘）都会让自动备份 24h 内误判「已完成」而静默跳过。
        val aes = BackupAES()
        FileUtils.delete(backupPath)

        val selectedFiles = BackupSelectorConfig.getSelectedFileNames()

        // NB-04：空选择必须拒绝 —— 否则会打包出一个空 ZIP 并覆盖既有备份（不可逆）
        if (selectedFiles.isEmpty()) {
            throw NoStackTraceException("未选择任何备份内容，已取消本次备份")
        }
        writtenFiles = 0
        selectedTotal = selectedFiles.size
        report(Stage.COLLECT)

        // 数据库导出
        if (selectedFiles.contains("bookshelf.json")) {
            writeListToJson(appDb.bookDao.all, "bookshelf.json", backupPath)
        }
        if (selectedFiles.contains("bookmark.json")) {
            writeListToJson(appDb.bookmarkDao.all, "bookmark.json", backupPath)
        }
        if (selectedFiles.contains("bookGroup.json")) {
            writeListToJson(appDb.bookGroupDao.all, "bookGroup.json", backupPath)
        }
        if (selectedFiles.contains("bookSource.json")) {
            writeListToJson(appDb.bookSourceDao.all, "bookSource.json", backupPath)
        }
        if (selectedFiles.contains("rssSources.json")) {
            writeListToJson(appDb.rssSourceDao.all, "rssSources.json", backupPath)
        }
        if (selectedFiles.contains("rssStar.json")) {
            writeListToJson(appDb.rssStarDao.all, "rssStar.json", backupPath)
        }
        // W4 / REQ-17（AD-08）：订阅**已读记录**（四处同名同文件铁律的第 ① 处；
        // 另三处 = Restore 还原分支 / BackupSelectorConfig.allItems / BackupController.executeWebBackup）
        if (selectedFiles.contains("rssReadRecord.json")) {
            writeListToJson(appDb.rssReadRecordDao.getRecords(), "rssReadRecord.json", backupPath)
        }
        if (selectedFiles.contains("replaceRule.json")) {
            writeListToJson(appDb.replaceRuleDao.all, "replaceRule.json", backupPath)
        }
        if (selectedFiles.contains(HighlightRuleStore.backupFileName)) {
            FileUtils.createFileIfNotExist(backupPath + File.separator + HighlightRuleStore.backupFileName)
                .writeText(GSON.toJson(HighlightRuleStore.createBackupData(appCtx)))
        }
        if (selectedFiles.contains("readRecord.json")) {
            writeListToJson(appDb.readRecordDao.all, "readRecord.json", backupPath)
        }
        if (selectedFiles.contains("readRecordDetail.json")) {
            writeListToJson(appDb.readRecordDao.getAllDetailsList(), "readRecordDetail.json", backupPath)
        }
        if (selectedFiles.contains("searchHistory.json")) {
            writeListToJson(appDb.searchKeywordDao.all, "searchHistory.json", backupPath)
        }
        if (selectedFiles.contains("sourceSub.json")) {
            writeListToJson(appDb.ruleSubDao.all, "sourceSub.json", backupPath)
        }
        if (selectedFiles.contains("txtTocRule.json")) {
            writeListToJson(appDb.txtTocRuleDao.all, "txtTocRule.json", backupPath)
        }
        if (selectedFiles.contains("httpTTS.json")) {
            writeListToJson(appDb.httpTTSDao.all, "httpTTS.json", backupPath)
        }
        if (selectedFiles.contains("ttsCastingTemplates.json")) {
            writeListToJson(appDb.ttsCastingTemplateDao.all(), "ttsCastingTemplates.json", backupPath)
        }
        // B2.5：手动划线纳入备份（此前不在备份范围 → 换机/重装即丢且无法重建）
        if (selectedFiles.contains("highlights.json")) {
            writeListToJson(appDb.bookHighlightDao.all, "highlights.json", backupPath)
        }
        // W8 9.5 / REQ-33：名场面书签纳入备份（四处同名同文件铁律的第 ① 处；
        // 另三处 = Restore 还原分支 / BackupSelectorConfig.allItems / BackupController.executeWebBackup）
        if (selectedFiles.contains("sceneBookmarks.json")) {
            writeListToJson(appDb.sceneBookmarkDao.all, "sceneBookmarks.json", backupPath)
        }
        // R8（B2，2026-09-23）：自动任务规则纳入备份
        // （修复前不在备份范围 ⇒ 换机/重装/清数据后任务全丢，且 cron+脚本无法重建）
        if (selectedFiles.contains("autoTask.json")) {
            writeListToJson(appDb.autoTaskRuleDao.all(), "autoTask.json", backupPath)
        }
        if (selectedFiles.contains("keyboardAssists.json")) {
            writeListToJson(appDb.keyboardAssistsDao.all, "keyboardAssists.json", backupPath)
        }
        if (selectedFiles.contains("dictRule.json")) {
            writeListToJson(appDb.dictRuleDao.all, "dictRule.json", backupPath)
        }
        // NEW-50（2026-10-16）：书角角色 + 角色关系纳入备份（此前遗漏 ⇒ 换机/重装后角色与关系全丢）。
        // 四处同名同文件铁律第 ② 处（另三处 = Restore 还原分支 / BackupSelectorConfig.allItems /
        // Web 备份硬编码全集 `service/kernel/BackupKernel.buildBackupZip`）。
        if (selectedFiles.contains("bookCharacters.json")) {
            writeListToJson(appDb.bookCharacterDao.allCharacters(), "bookCharacters.json", backupPath)
        }
        if (selectedFiles.contains("bookCharacterRelations.json")) {
            writeListToJson(appDb.bookCharacterDao.allRelations(), "bookCharacterRelations.json", backupPath)
        }
        if (selectedFiles.contains(CoverGalleryRepository.backupDirName)) {
            stageCoverGallery(backupPath)
        }
        // TV 版 V1（Phase 4.4）：频道配置（非 Room 表，按文件直拷；四处同名同文件铁律第 ② 处）
        if (selectedFiles.contains(TV_CHANNELS_ENTRY)) {
            stageTvChannels(backupPath)
        }

        // 服务器配置加密存储
        if (selectedFiles.contains("servers.json")) {
            GSON.toJson(appDb.serverDao.all).let { json ->
                // T0-12：加密失败必须**中止备份**，不得回落明文（服务器配置含账号/密码）
                val encrypted = aes.runCatching {
                    encryptBase64(json)
                }.getOrElse {
                    throw NoStackTraceException("服务器配置加密失败，已中止备份（不落明文）")
                }
                FileUtils.createFileIfNotExist(backupPath + File.separator + "servers.json")
                    .writeText(encrypted)
            }
        }

        currentCoroutineContext().ensureActive()

        // 阅读配置
        if (selectedFiles.contains(ReadBookConfig.configFileName)) {
            GSON.toJson(ReadBookConfig.getBackupConfigList()).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.configFileName)
                    .writeText(it)
            }
        }
        if (selectedFiles.contains(ReadBookConfig.shareConfigFileName)) {
            GSON.toJson(ReadBookConfig.getBackupShareConfig()).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.shareConfigFileName)
                    .writeText(it)
            }
        }

        // 主题配置
        if (selectedFiles.contains(ThemeConfig.configFileName)) {
            GSON.toJson(ThemeConfig.configList).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ThemeConfig.configFileName)
                    .writeText(it)
            }
        }

        // 直链上传配置
        if (selectedFiles.contains(DirectLinkUpload.ruleFileName)) {
            DirectLinkUpload.getConfig()?.let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + DirectLinkUpload.ruleFileName)
                    .writeText(GSON.toJson(it))
            }
        }

        // 封面规则配置
        if (selectedFiles.contains(BookCover.configFileName)) {
            BookCover.getConfig()?.let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + BookCover.configFileName)
                    .writeText(GSON.toJson(it))
            }
        }

        currentCoroutineContext().ensureActive()

        // 应用主配置
        if (selectedFiles.contains("config.xml")) {
            appCtx.getSharedPreferences(backupPath, "config")?.let { sp ->
                val edit = sp.edit()
                edit.clear()
                appCtx.defaultSharedPreferences.all.forEach { (key, value) ->
                    if (BackupConfig.keyIsNotIgnore(key)) {
                        when (key) {
                            PreferKey.webDavPassword -> {
                                // T0-12：口令加密失败同样中止（原 getOrDefault 会把明文写进备份包）
                                val encrypted = aes.runCatching {
                                    encryptBase64(value.toString())
                                }.getOrElse {
                                    throw NoStackTraceException("WebDAV 口令加密失败，已中止备份（不落明文）")
                                }
                                edit.putString(key, encrypted)
                            }

                            PreferKey.s3Containers -> {
                                // AD-16：多容器 JSON 内含 secretKey/sessionToken，原实现整串原样入包
                                // ⇒ 备份包扩散即可冒用云存储。写包前清空密钥、保留容器壳。
                                edit.putString(key, S3ContainerManager.sanitizeForBackup(value.toString()))
                            }

                            else -> when (value) {
                                is Int -> edit.putInt(key, value)
                                is Boolean -> edit.putBoolean(key, value)
                                is Long -> edit.putLong(key, value)
                                is Float -> edit.putFloat(key, value)
                                is String -> edit.putString(key, value)
                            }
                        }
                    }
                }
                edit.commit()
            }
        }

        currentCoroutineContext().ensureActive()

        // 视频播放配置
        if (selectedFiles.contains("videoConfig.xml")) {
            appCtx.getSharedPreferences(backupPath, "videoConfig")?.let { sp ->
                sp.edit(commit = true) {
                    clear()
                    appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                        when (value) {
                            is Int -> putInt(key, value)
                            is Boolean -> putBoolean(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is String -> putString(key, value)
                        }
                    }
                }
            }
        }

        currentCoroutineContext().ensureActive()

        // 背景图片、高亮规则背景、书源运行数据、书籍缓存
        if (selectedFiles.contains(READ_BG_DIR)) {
            stageBackgroundImageFiles(backupPath)
        }
        // W4-5.1：阅读字体本体（readConfig / shareReadConfig 里记录的字体）
        if (selectedFiles.contains(ReadBookConfig.configFileName) ||
            selectedFiles.contains(ReadBookConfig.shareConfigFileName)
        ) {
            stageFontFiles(backupPath)
        }
        // NEW-51（2026-10-16）：朗读配乐/音效（条目键即目录名，与 `bg` 同口径；
        // 元数据 JSON + 音频目录由 stageReadAloudBgm 一并写出）
        if (selectedFiles.contains(READ_ALOUD_AUDIO_DIR)) {
            stageReadAloudBgm(backupPath)
        }
        if (selectedFiles.contains(HighlightRuleStore.backupFileName)) {
            stageHighlightRuleBackgroundFiles(backupPath)
        }
        if (selectedFiles.contains(runtimeSourceCacheFileName)) {
            stageRuntimeSourceCaches(backupPath)
        }
        if (selectedFiles.contains(bookCacheFolderName)) {
            stageBookCache(backupPath)
            stageBookChapterForCache(backupPath)
        }

        currentCoroutineContext().ensureActive()

        report(Stage.PACK)
        val zipFileName = getNowZipFileName()
        val paths = getBackupPaths()
        FileUtils.delete(zipFilePath)
        FileUtils.delete(zipFilePath.replace("tmp_", ""))

        val backupFileName = if (AppConfig.onlyLatestBackup) {
            "backup.zip"
        } else {
            zipFileName
        }

        if (ZipUtils.zipFiles(paths, zipFilePath)) {
            when {
                path.isNullOrBlank() -> {
                    // 未配置备份路径时，写入公共目录 Download/legado/backup，
                    // 确保用户可在系统文件管理器/文件选择器中直接看到备份文件（Android 11+ 公共目录需 MediaStore 扫描）
                    val defaultDir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS
                    ).getFile("legado", "backup")
                    if (!defaultDir.exists() && !defaultDir.mkdirs()) {
                        throw NoStackTraceException("无法创建默认备份目录\n路径: ${defaultDir.absolutePath}")
                    }
                    copyBackup(defaultDir, backupFileName)
                }

                path.isContentScheme() -> {
                    // SAF tree 若落在 Android/data 私有目录（系统选择器选到私有目录），文件管理器同样不可见
                    val treePath = RealPathUtil.getTreePath(path.toUri())
                    if (treePath != null && treePath.startsWith(appCtx.externalFiles.parent!!)) {
                        throw NoStackTraceException(
                            "备份路径是应用私有目录，系统文件管理器不可见，请重新选择公共目录（如 Download/Documents）"
                        )
                    }
                    copyBackup(context, path.toUri(), backupFileName)
                }

                else -> {
                    val targetFile = File(path)
                    // 已配置的备份路径若指向应用私有目录（Android/data 下），
                    // 文件管理器不可见，会导致"提示备份成功却找不到文件"，直接拒绝并引导重选公共目录
                    if (targetFile.absolutePath.startsWith(appCtx.externalFiles.parent!!)) {
                        throw NoStackTraceException(
                            "备份路径是应用私有目录，系统文件管理器不可见，请重新选择公共目录（如 Download/Documents）"
                        )
                    }
                    copyBackup(targetFile, backupFileName)
                }
            }
            // 打包成功后按云存储类型上传（S3/WebDAV，对齐 archive 多云端能力）
            if (uploadCloud) {
                report(Stage.UPLOAD)
                val cloudType = if (uploadWebDavFallback) CloudStorageType.WEBDAV else AppCloudStorage.type
                AppLog.put("Upload cloud backup: ${cloudType.name} $zipFileName")
                if (uploadWebDavFallback) {
                    AppCloudStorage.backupToWebDav(zipFileName)
                } else {
                    AppCloudStorage.backup(zipFileName)
                }
                AppLog.put("Cloud backup finished: ${cloudType.name} $zipFileName")
            }
        } else {
            // 打包失败不再静默"成功"，向上抛出让调用方提示真实错误
            throw NoStackTraceException("备份文件打包失败，请重试")
        }
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)

        currentCoroutineContext().ensureActive()

        // 全部落盘/上传成功后才记录备份完成时间（失败路径已在上面抛出，不会走到这里）
        LocalConfig.lastBackup = System.currentTimeMillis()

        AppCloudStorage.upBgs(getBackgroundImageFiles().toTypedArray())
    }

    /**
     * F-P0-2 备份选择器：收集备份目录下所有文件路径用于打包
     */
    private fun getBackupPaths(): ArrayList<String> {
        return File(backupPath)
            .listFiles()
            ?.mapTo(arrayListOf()) { it.absolutePath }
            ?: arrayListOf()
    }

    private suspend fun writeListToJson(list: List<Any>, fileName: String, path: String) {
        currentCoroutineContext().ensureActive()
        writtenFiles++
        report(Stage.WRITE)
        withContext(IO) {
            if (list.isNotEmpty()) {
                LogUtils.d(TAG, "阅读备份 $fileName 列表大小 ${list.size}")
                val file = FileUtils.createFileIfNotExist(path + File.separator + fileName)
                file.outputStream().buffered().use {
                    GSON.writeToOutputStream(it, list)
                }
                LogUtils.d(TAG, "阅读备份 $fileName 写入大小 ${file.length()}")
            } else {
                LogUtils.d(TAG, "阅读备份 $fileName 列表为空")
            }
        }
    }

    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(context: Context, uri: Uri, fileName: String) {
        val treeDoc = DocumentFile.fromTreeUri(context, uri)!!
        val partialName = "$fileName.part"
        // NB-04：残留清理（上次中断可能留下 .part）
        treeDoc.findFile(partialName)?.delete()
        // MIME 不能为空串：Android 10+ 的 DocumentsContract 会直接抛
        // IllegalArgumentException("mimeType can't be null") ⇒ 选系统文件夹导出备份必失败
        // （真机 2026-11-01 实测：本方法在 treeDoc.createFile 处抛该异常，界面回执「创建文件失败」）。
        // 本方法只写 ZIP 备份包，MIME 由扩展名派生（见 [safMimeTypeFor]）。
        val partial = treeDoc.createFile(safMimeTypeFor(fileName), partialName)
            ?: throw NoStackTraceException("创建临时文件失败")
        try {
            // 先写临时文件且校验非空，再动旧包 —— 保证「中断不留半份、失败不删旧」
            val outputS = partial.openOutputStream()
                ?: throw NoStackTraceException("打开OutputStream失败")
            outputS.use { out ->
                FileInputStream(zipFilePath).use { inputS ->
                    inputS.copyTo(out)
                }
            }
            if (partial.length() <= 0L) {
                throw NoStackTraceException("备份临时文件写入失败，请检查备份目录权限")
            }
            // 旧包改名为 .old 保留；新包改名成功后才删 .old
            val existing = treeDoc.findFile(fileName)
            val backupOfOld = existing?.let { doc ->
                val oldName = "$fileName.old"
                treeDoc.findFile(oldName)?.delete()
                if (doc.renameTo(oldName)) treeDoc.findFile(oldName) else null
            }
            if (!partial.renameTo(fileName)) {
                // 回滚旧包，绝不把用户留在「两份都不完整」的状态
                backupOfOld?.renameTo(fileName)
                throw NoStackTraceException("备份文件改名失败，请重试")
            }
            backupOfOld?.delete()
        } catch (e: Throwable) {
            partial.delete()
            throw e
        }
    }

    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(rootFile: File, fileName: String) {
        val file = File(rootFile, fileName)
        // NB-04：临时文件 + 原子改名（同目录 rename 为原子操作）；失败保留旧包并清理临时文件
        AtomicBackupFile.writeAtomically(file) { outputS ->
            FileInputStream(zipFilePath).use { inputS ->
                inputS.copyTo(outputS)
            }
        }
        // 检查文件是否真的写入成功
        if (!file.exists() || file.length() == 0L) {
            throw NoStackTraceException("备份文件写入失败，请检查备份路径权限\n路径: ${file.absolutePath}")
        }
        // 通知MediaStore扫描，确保文件在系统文件管理器可见
        MediaScannerConnection.scanFile(appCtx, arrayOf(file.absolutePath), null, null)
    }

    /**
     * 清理备份/恢复工作目录（core-flow-test-coverage BUG-3 修复）。
     *
     * 必须与备份/恢复互斥：[BackupRestoreLock] KDoc 铁律「所有『清空 / 写入 backupPath』
     * 的入口必须经 withStorageLock」。原先无锁清空，却在 App 启动期（App.kt 的 launch 体）
     * 被调用 ⇒ 与进行中的 [backupLocked] / [Restore] 竞争，ZIP 静默丢文件
     * （辞晨以 fbc0492 修复过同款缺陷，我方同存）。
     */
    suspend fun clearCache() {
        BackupRestoreLock.withStorageLock {
            FileUtils.delete(backupPath)
            FileUtils.delete(zipFilePath)
        }
    }
}

/**
 * NB-04：本地备份包原子写（纯 java.io ⇒ JVM 可单测）。
 *
 * 不变量：**任何异常路径都不破坏既有目标文件**。
 * 做法：写 `<name>.part` → 校验非空 → 旧目标改名 `<name>.old` → 临时文件改名为目标 → 删 `.old`；
 * 任一步失败则回滚旧目标并清理临时文件（下次启动的同名写入会先清残留）。
 */
internal object AtomicBackupFile {

    private const val PART_SUFFIX = ".part"
    private const val OLD_SUFFIX = ".old"

    fun writeAtomically(target: File, write: (OutputStream) -> Unit) {
        val dir = target.parentFile ?: throw NoStackTraceException("备份目录不可用：${target.path}")
        if (!dir.exists() && !dir.mkdirs()) {
            throw NoStackTraceException("无法创建备份目录：${dir.absolutePath}")
        }
        val part = File(dir, target.name + PART_SUFFIX)
        val old = File(dir, target.name + OLD_SUFFIX)
        // 残留清理（上次中断留下）
        part.delete()
        old.delete()
        try {
            part.outputStream().buffered().use { out -> write(out) }
            if (part.length() <= 0L) {
                throw NoStackTraceException("备份写入为空：${target.name}")
            }
            val hadOld = target.exists()
            if (hadOld && !target.renameTo(old)) {
                throw NoStackTraceException("无法备份旧文件：${target.name}")
            }
            if (!part.renameTo(target)) {
                if (hadOld) old.renameTo(target)
                throw NoStackTraceException("备份文件改名失败：${target.name}")
            }
            if (hadOld) old.delete()
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }
}

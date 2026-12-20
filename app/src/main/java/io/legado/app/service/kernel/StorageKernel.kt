package io.legado.app.service.kernel

import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.data.appDb
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.MultiDiskCacheFactory
import io.legado.app.help.readaloud.prebuild.TtsPrebuildManager
import io.legado.app.model.Download
import io.legado.app.service.AudioPlayService
import io.legado.app.service.BackupService
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.DownloadService
import io.legado.app.service.DownloadState
import io.legado.app.service.DownloadStatus
import io.legado.app.service.DownloadTaskType
import io.legado.app.utils.externalCache
import io.legado.app.utils.externalFiles
import io.legado.app.utils.startService
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/**
 * ⑯ 文件与存储域业务内核（web-mcp-productization 二期 · tasks 2.20 / 2.28）。
 *
 * 契约同 [BookKernel]：**只返回领域对象 / 结构化 Map**、**全链挂起**、**零 `runBlocking`**、失败抛异常。
 *
 * 数据源（全部既有能力，不新增存储）：
 * - 缓存占用 / 清理（R24 起为**单一数据源**）：8 类分项（书籍/视频/音频/WebView/TTS/图片/下载文件/
 *   备份与导入 tmp）的统计 [breakdown]、dry-run [planClear]、受控清理 [clearCategories] 与配额自动清理
 *   [autoCleanIfEnabled] 全在本内核；[DiagKernel.cacheStats] / [DiagKernel.cacheClear] 反向委托本类；
 * - 下载任务：`appDb.downloadTaskDao.loadAll()` + `DownloadState.queryAllTaskStatus()` **合并**
 *   （内存态优先，与 `DownloadState.resumeFromDb` 的「内存不降级」语义一致）；
 * - 下载发起 / 清理：`model/Download.start(...)` / `DownloadState.removeTask` /
 *   `DownloadService.deleteTaskFiles(...)`（报告 §⑯；`DownloadService` **无 start/stop 静态入口**）；
 * - 本地文件：**`java.io.File` 直接列目录 / 删文件**（见下方降级说明）。
 *
 * 已知上限 / 降级（如实声明）：
 * 1. **不存在 `help/FileHelp`**（报告 §⑯ 全仓 0 命中）；最接近的入口是
 *    `ui/file/FileManageViewModel`（`AndroidViewModel`，依赖 `BaseViewModel.execute` + `LiveData`），
 *    **内核不宜持有 ViewModel** ⇒ 本内核用 `java.io.File` 自实现列目录/删除；
 * 2. **根目录口径**：`appCtx.getExternalFilesDir(null)?.parentFile`（与 `FileManageViewModel.rootDoc`
 *    初值一字不差）；所有路径参数一律**相对根目录**解析并做**越界校验**（canonical path 必须落在根内）；
 * 3. `fileDelete` 的内核职责**只有执行删除 + 逐项回告**：批量（>3）端侧二次确认由**工具层**负责；
 *    删除**目录**用 `deleteRecursively()`，删根目录一律拒绝（回告 `deleted = false`）；
 * 4. `downloadManage("pause")` 经 `IntentAction.pause` 派发给 `DownloadService`
 *    （`DownloadService.onStartCommand` 支持 pause/resume/resumeAll/stop）；
 *    **无「是否运行中」API** ⇒ 运行态只能由 `DownloadState` 状态判定；
 * 5. URL（下载地址）经 [DiagKernel.maskUrl] 打码敏感 query；本地路径为文件系统路径，原样返回。
 */
object StorageKernel {

    /** 文件列表默认上限。 */
    const val DEFAULT_FILE_LIMIT = 200

    /** R24.4：清理耗时超过 3s 时在 LongTaskKernel 登记的任务类别键 */
    const val TASK_KEY_STORAGE_CLEAN = "storageClean"

    /** R24：清理被保护跳过的原因码（UI 侧映射到本地化文案，内核不放中文文案） */
    const val SKIP_VIDEO_PLAYING = "video_playing"
    const val SKIP_AUDIO_BUSY = "audio_busy"
    const val SKIP_READ_ALOUD_RUNNING = "read_aloud_running"
    const val SKIP_DOWNLOAD_RUNNING = "download_running"
    const val SKIP_BACKUP_RUNNING = "backup_running"

    /** R24：8 类存储分项之一（统计 + 清理路径 + 安全属性）。 */
    data class StorageCategory(
        val id: String,
        val bytes: Long,
        val paths: List<String>,
        /** 是否可再生成（一键清理只包含 true 的类别；下载文件为 false） */
        val regenerable: Boolean,
        val needRestart: Boolean = false,
    )

    /** R24.3：清理前 dry-run 预估（只列有体积且满足范围的类别）。 */
    data class CleanPlan(
        val items: List<StorageCategory>,
        val totalBytes: Long,
    )

    data class ClearedCategory(
        val id: String,
        val freedBytes: Long,
        val paths: List<String>,
    )

    data class SkippedCategory(
        val id: String,
        /** 原因码（见 `SKIP_*` 常量），UI 映射本地化文案 */
        val reason: String,
    )

    data class ClearResult(
        val cleared: List<ClearedCategory>,
        val skipped: List<SkippedCategory>,
        val freedBytes: Long,
        val needRestart: Boolean,
    )

    // ============================================================ 缓存 / 存储管理

    /**
     * `storage_manage`：查看占用（始终返回）+ 按类别清理（`clear = true` 时）。
     *
     * `kind` 取值：`books` / `video` / `audio` / `webview` / `tts` / `image` / `downloads` / `tmp` / `all`。
     * 清理释放量取自 [clearByKind] 的 `freedBytes`；播放/朗读/下载/备份中命中的目录会被**跳过**并回告。
     */
    suspend fun manage(
        kind: String = DiagKernel.KIND_ALL,
        clear: Boolean = false,
    ): Map<String, Any?> = withContext(IO) {
        val stats = cacheStats()
        if (!clear) {
            return@withContext mapOf(
                "kind" to kind,
                "stats" to stats,
                "cleared" to false,
                "freedBytes" to 0L,
            )
        }
        val result = clearByKind(kind)
        mapOf(
            "kind" to kind,
            "stats" to stats,
            "cleared" to true,
            "freedBytes" to (result["freedBytes"] as? Long ?: 0L),
            "clearResult" to result,
        )
    }

    /**
     * `cache_stats`：旧四类口径投影（books / video / audio / webview），供仍按旧契约调用的 MCP/Web 使用。
     *
     * 旧 `audio` 曾指 `cacheDir/httpTTS`，R24 起归入 TTS 分类 ⇒ 此处把 `audio + tts` 合并回旧 `audio`，
     * 保持调用方看到的数量与旧版一致；8 类明细请用 [breakdown]。
     */
    suspend fun cacheStats(): Map<String, Any?> {
        val categories = breakdown().associateBy { it.id }
        val books = categories[StorageCleanupPolicy.CATEGORY_BOOKS]
        val video = categories[StorageCleanupPolicy.CATEGORY_VIDEO]
        val audio = categories[StorageCleanupPolicy.CATEGORY_AUDIO]
        val tts = categories[StorageCleanupPolicy.CATEGORY_TTS]
        val webview = categories[StorageCleanupPolicy.CATEGORY_WEBVIEW]
        val items = listOf(
            mapOf(
                "kind" to DiagKernel.KIND_BOOKS,
                "bytes" to (books?.bytes ?: 0L),
                "paths" to (books?.paths ?: emptyList<String>()),
            ),
            mapOf(
                "kind" to DiagKernel.KIND_VIDEO,
                "bytes" to (video?.bytes ?: 0L),
                "paths" to (video?.paths ?: emptyList<String>()),
            ),
            mapOf(
                "kind" to DiagKernel.KIND_AUDIO,
                "bytes" to ((audio?.bytes ?: 0L) + (tts?.bytes ?: 0L)),
                "paths" to ((audio?.paths ?: emptyList()) + (tts?.paths ?: emptyList())),
            ),
            mapOf(
                "kind" to DiagKernel.KIND_WEBVIEW,
                "bytes" to (webview?.bytes ?: 0L),
                "paths" to (webview?.paths ?: emptyList<String>()),
            ),
        )
        return mapOf("total" to items.sumOf { it["bytes"] as Long }, "items" to items)
    }

    // ============================================================ R24 存储治理（8 类分项）

    /** 8 类分项路径（单源；UI / Web / MCP 均经本内核取数）。 */
    private fun categoryPaths(id: String): List<String> = when (id) {
        StorageCleanupPolicy.CATEGORY_BOOKS -> listOf(BookHelp.cachePath)
        StorageCleanupPolicy.CATEGORY_VIDEO ->
            listOf(File(appCtx.externalCache, "exoplayer").absolutePath)
        StorageCleanupPolicy.CATEGORY_AUDIO -> listOf(
            File(appCtx.externalCache, "audio_exoplayer").absolutePath,
            File(appCtx.externalCache, "audio_exoplayer_complete").absolutePath,
        )
        StorageCleanupPolicy.CATEGORY_WEBVIEW -> listOf(
            appCtx.getDir("webview", android.content.Context.MODE_PRIVATE).absolutePath,
            appCtx.getDir("hws_webview", android.content.Context.MODE_PRIVATE).absolutePath,
        )
        StorageCleanupPolicy.CATEGORY_TTS -> listOf(
            File(appCtx.cacheDir, "httpTTS").absolutePath,
            File(appCtx.cacheDir, "tts_prebuild").absolutePath,
            File(appCtx.cacheDir, "aiChatTts").absolutePath,
            File(appCtx.cacheDir, "httpTTS_cache").absolutePath,
        )
        StorageCleanupPolicy.CATEGORY_IMAGE -> listOf(
            File(appCtx.filesDir, MultiDiskCacheFactory.COVER_DIR_NAME).absolutePath,
            File(appCtx.cacheDir, MultiDiskCacheFactory.COMMON_DIR_NAME).absolutePath,
        )
        // 下载文件：默认/已配置的下载目标目录（用户已完成的下载产物，非"可再生成"）
        StorageCleanupPolicy.CATEGORY_DOWNLOADS ->
            listOf(DownloadService.resolveBaseDir(appCtx).absolutePath)
        StorageCleanupPolicy.CATEGORY_TMP -> tmpPaths()
        else -> throw IllegalArgumentException("未知缓存类别：$id")
    }

    /**
     * 备份与导入临时目录/文件（**不含**用户正式备份 zip 与用户导入后的正式资产）。
     *
     * 与各导入入口的临时落点同源：`Backup.zipFilePath`、`OnlineImportDownloader`、`ImportConverter`、
     * 各主题/顶栏/导航栏/封面集导入解压目录、高亮/字体/分享模板导入 zip。
     */
    private fun tmpPaths(): List<String> {
        val externalDirs = listOf(
            "themePackageImports",
            "topBarPackageImports",
            "navBarPackageImports",
            "coverCollectionImports",
            "navigationBarImports",
        )
        val cacheDirs = listOf("online_import", "import_convert")
        val externalCacheDirs = listOf("cache_remote_import")
        val cacheFiles = listOf(
            "highlightRulePack_import.zip",
            "fontpack_import.zip",
            "share_note_template_import.zip",
        )
        val paths = ArrayList<String>()
        paths += File(appCtx.externalFiles, "tmp_backup.zip").absolutePath
        externalDirs.forEach { paths += File(appCtx.externalFiles, it).absolutePath }
        cacheDirs.forEach { paths += File(appCtx.cacheDir, it).absolutePath }
        externalCacheDirs.forEach { paths += File(appCtx.externalCache, it).absolutePath }
        cacheFiles.forEach { paths += File(appCtx.cacheDir, it).absolutePath }
        return paths
    }

    /** 8 类分项统计（目录级，顺序同 [StorageCleanupPolicy.CATEGORY_ORDER]）。 */
    suspend fun breakdown(): List<StorageCategory> = withContext(IO) {
        StorageCleanupPolicy.CATEGORY_ORDER.map { id ->
            val paths = categoryPaths(id)
            StorageCategory(
                id = id,
                bytes = paths.sumOf { sizeOf(File(it)) },
                paths = paths,
                regenerable = StorageCleanupPolicy.isRegenerable(id),
                needRestart = id == StorageCleanupPolicy.CATEGORY_WEBVIEW,
            )
        }
    }

    /** R24.3：dry-run 预估（`regenerableOnly=true` 时只列一键清理会动到的类别；不执行任何删除）。 */
    suspend fun planClear(regenerableOnly: Boolean = true): CleanPlan = withContext(IO) {
        val items = breakdown().filter { it.bytes > 0L && (!regenerableOnly || it.regenerable) }
        CleanPlan(items = items, totalBytes = items.sumOf { it.bytes })
    }

    private fun categoryBlockedReason(id: String): String? = when (id) {
        StorageCleanupPolicy.CATEGORY_VIDEO ->
            if (isVideoPlaying()) SKIP_VIDEO_PLAYING else null
        StorageCleanupPolicy.CATEGORY_AUDIO ->
            if (isAudioBusy()) SKIP_AUDIO_BUSY else null
        StorageCleanupPolicy.CATEGORY_TTS ->
            if (isReadAloudRunning()) SKIP_READ_ALOUD_RUNNING else null
        StorageCleanupPolicy.CATEGORY_DOWNLOADS ->
            if (hasRunningDownload()) SKIP_DOWNLOAD_RUNNING else null
        StorageCleanupPolicy.CATEGORY_TMP ->
            if (isBackupRunning()) SKIP_BACKUP_RUNNING else null
        else -> null
    }

    private fun isVideoPlaying(): Boolean =
        runCatching { com.shuyu.gsyvideoplayer.GSYVideoManager.instance()?.isPlaying() == true }
            .getOrDefault(false)

    private fun isAudioBusy(): Boolean =
        runCatching { BaseReadAloudService.isRun || AudioPlayService.isRun }.getOrDefault(false)

    private fun isReadAloudRunning(): Boolean =
        runCatching { BaseReadAloudService.isRun }.getOrDefault(false)

    private fun hasRunningDownload(): Boolean =
        DownloadState.queryAllTaskStatus().any {
            it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.WAITING
        }

    private fun isBackupRunning(): Boolean =
        LongTaskKernel.tasks.value.values.any {
            it.key == BackupService.TASK_TITLE_BACKUP || it.key == BackupService.TASK_TITLE_RESTORE
        }

    /** R24.1：单类清理（含保护护栏；>3s 接入 LongTaskKernel）。 */
    suspend fun clearCategory(id: String): ClearResult = withContext(IO) {
        clearCategories(listOf(id))
    }

    /** R24.3：一键清理（仅"可再生成"类别；下载文件/书源/进度/备份零触碰）。 */
    suspend fun clearRegenerable(): ClearResult = withContext(IO) {
        clearCategories(StorageCleanupPolicy.CATEGORY_ORDER.filter { StorageCleanupPolicy.isRegenerable(it) })
    }

    /**
     * 清理指定类别集合。
     *
     * - 保护跳过：视频播放 / 朗读或音频播放 / 朗读中 TTS / 下载进行中 / 备份或恢复进行中；
     * - 删除走逐文件受控删除（不调用任意路径递归删），耗时超过 3s 才登记 [LongTaskKernel] 并回报进度；
     * - 释放字节按清理前快照计算（与旧 `CacheManageViewModel` 口径一致）。
     */
    suspend fun clearCategories(ids: List<String>): ClearResult = withContext(IO) {
        val distinctIds = ids.distinct()
        distinctIds.forEach { id ->
            require(id in StorageCleanupPolicy.CATEGORY_ORDER) { "未知缓存类别：$id" }
        }
        val targets = distinctIds.map { it to categoryPaths(it) }
        val plannedBytes = targets.sumOf { (_, paths) -> paths.sumOf { sizeOf(File(it)) } }
        val startMs = System.currentTimeMillis()
        var longTaskId: String? = null
        var deletedBytes = 0L
        val cleared = ArrayList<ClearedCategory>()
        val skipped = ArrayList<SkippedCategory>()

        fun maybeTrackLongTask() {
            if (longTaskId == null &&
                StorageCleanupPolicy.shouldReportLongTask(System.currentTimeMillis() - startMs)
            ) {
                longTaskId = LongTaskKernel.start(
                    title = appCtx.getString(R.string.clear_all_cache),
                    cancellable = false,
                    key = TASK_KEY_STORAGE_CLEAN,
                )
            }
            longTaskId?.let { taskId ->
                LongTaskKernel.update(taskId) {
                    it.copy(
                        bytesDone = deletedBytes,
                        bytesTotal = plannedBytes,
                        indeterminate = plannedBytes <= 0L,
                    )
                }
            }
        }

        // 受控逐文件删除：每删一个文件检查一次耗时（>3s 才接入 LongTaskKernel）
        fun deleteTree(file: File) {
            if (!file.exists()) return
            if (file.isFile) {
                val size = file.length().coerceAtLeast(0L)
                if (file.delete()) {
                    deletedBytes += size
                    maybeTrackLongTask()
                }
                return
            }
            file.listFiles()?.forEach { deleteTree(it) }
            file.delete()
        }

        try {
            targets.forEach { (id, paths) ->
                val blocked = categoryBlockedReason(id)
                if (blocked != null) {
                    skipped += SkippedCategory(id, blocked)
                    return@forEach
                }
                if (id == StorageCleanupPolicy.CATEGORY_TTS) {
                    // 清理联动：取消预合成任务并清空保留名单，防幽灵文件与误判 has()
                    runCatching { TtsPrebuildManager.cancelAllAndClearReserved() }
                }
                val before = paths.sumOf { sizeOf(File(it)) }
                paths.forEach { deleteTree(File(it)) }
                cleared += ClearedCategory(id, before, paths)
            }
        } finally {
            longTaskId?.let { LongTaskKernel.finish(it) }
        }
        ClearResult(
            cleared = cleared,
            skipped = skipped,
            freedBytes = cleared.sumOf { it.freedBytes },
            needRestart = cleared.any { it.id == StorageCleanupPolicy.CATEGORY_WEBVIEW },
        )
    }

    /**
     * 旧 `cache_clear` 口径清理（[DiagKernel.cacheClear] 委托入口）。
     *
     * `all` = 全部可再生成类别；`audio` 同时含新音频与 TTS（旧 `audio` 即 httpTTS）；
     * 返回结构与旧版一致：`cleared/skipped/freedBytes/needRestart`。
     */
    suspend fun clearByKind(kind: String): Map<String, Any?> {
        val normalized = kind.lowercase()
        val ids = when (normalized) {
            DiagKernel.KIND_ALL ->
                StorageCleanupPolicy.CATEGORY_ORDER.filter { StorageCleanupPolicy.isRegenerable(it) }
            DiagKernel.KIND_AUDIO -> listOf(
                StorageCleanupPolicy.CATEGORY_AUDIO,
                StorageCleanupPolicy.CATEGORY_TTS,
            )
            else -> {
                require(normalized in StorageCleanupPolicy.CATEGORY_ORDER) {
                    "未知缓存类别：$kind（支持 books/video/audio/webview/tts/image/downloads/tmp/all）"
                }
                listOf(normalized)
            }
        }
        val result = clearCategories(ids)
        return mapOf(
            "cleared" to result.cleared.map {
                mapOf("kind" to it.id, "freedBytes" to it.freedBytes, "paths" to it.paths)
            },
            "skipped" to result.skipped.map { it.id },
            "freedBytes" to result.freedBytes,
            "needRestart" to result.needRestart,
        )
    }

    // ============================================================ R24.2 配额与自动清理

    /** 递归快照目录内文件（跳过 `excludeNames`；不存在返回空）。 */
    private fun snapshotFiles(
        root: File,
        excludeNames: Set<String> = emptySet(),
    ): List<StorageCleanupPolicy.FileEntry> {
        if (!root.exists()) return emptyList()
        val result = ArrayList<StorageCleanupPolicy.FileEntry>()
        fun walk(file: File) {
            if (file.isFile) {
                if (file.name !in excludeNames) {
                    result += StorageCleanupPolicy.FileEntry(
                        name = file.name,
                        path = file.absolutePath,
                        size = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified(),
                    )
                }
                return
            }
            file.listFiles()?.forEach { walk(it) }
        }
        walk(root)
        return result
    }

    /** 自动清理覆盖的 TTS 目录（不含 `tts_prebuild` 元数据/保留名单落盘目录）。 */
    private fun ttsAutoCleanRoots(): List<File> = listOf(
        File(appCtx.cacheDir, "httpTTS"),
        File(appCtx.cacheDir, "aiChatTts"),
        File(appCtx.cacheDir, "httpTTS_cache"),
    )

    /**
     * R24.2：启动期自动清理（总开关默认关 ⇒ 关闭时零行为、零日志、零请求）。
     *
     * 策略（全部可在 [AppConfig] 调整，0 = 关闭该条）：
     * 1. 书籍正文缓存上限（默认 0=关闭）；
     * 2. TTS：200MB / 7 天（排除预合成保留名单）；
     * 3. 失败下载残留：仅 `.part/.part.seg/.partN/.tmp` 半成品，默认 7 天；
     * 4. 备份与导入临时文件：默认 24h。
     *
     * 每 24h 最多执行一次（`force=true` 可跳过节流，供测试/手动触发）。
     */
    suspend fun autoCleanIfEnabled(force: Boolean = false): Map<String, Any?> = withContext(IO) {
        if (!AppConfig.storageAutoCleanEnabled) {
            return@withContext mapOf(
                "enabled" to false,
                "ran" to false,
                "freedBytes" to 0L,
                "actions" to emptyList<Map<String, Any?>>(),
            )
        }
        val now = System.currentTimeMillis()
        val lastAt = AppConfig.storageAutoCleanLastAt
        if (!force && lastAt > 0L && now - lastAt < StorageCleanupPolicy.AUTO_CLEAN_MIN_INTERVAL_MS) {
            return@withContext mapOf(
                "enabled" to true,
                "ran" to false,
                "freedBytes" to 0L,
                "actions" to emptyList<Map<String, Any?>>(),
            )
        }
        val quota = StorageCleanupPolicy.QuotaConfig(
            enabled = true,
            bookCacheQuotaBytes = AppConfig.storageBookCacheQuotaMb.coerceAtLeast(0).toLong() *
                StorageCleanupPolicy.BYTES_PER_MB,
            ttsQuotaBytes = AppConfig.storageTtsQuotaMb.coerceAtLeast(0).toLong() *
                StorageCleanupPolicy.BYTES_PER_MB,
            ttsMaxAgeMs = AppConfig.storageTtsMaxAgeDays.coerceAtLeast(0).toLong() *
                StorageCleanupPolicy.MS_PER_DAY,
            failedDownloadMaxAgeMs = AppConfig.storageFailedDownloadMaxAgeDays.coerceAtLeast(0).toLong() *
                StorageCleanupPolicy.MS_PER_DAY,
            tmpMaxAgeMs = AppConfig.storageTmpMaxAgeHours.coerceAtLeast(0).toLong() *
                StorageCleanupPolicy.MS_PER_HOUR,
        )
        val actions = ArrayList<Map<String, Any?>>()
        var freed = 0L

        fun deleteSelected(policy: String, files: List<StorageCleanupPolicy.FileEntry>) {
            var removed = 0
            var bytes = 0L
            files.forEach { entry ->
                val file = File(entry.path)
                val size = file.length().coerceAtLeast(0L)
                if (file.isFile && file.delete()) {
                    removed++
                    bytes += size
                }
            }
            if (removed > 0) {
                freed += bytes
                actions += mapOf("policy" to policy, "removed" to removed, "freedBytes" to bytes)
            }
        }

        if (quota.bookCacheQuotaBytes > 0L) {
            val files = snapshotFiles(File(BookHelp.cachePath))
            deleteSelected("bookQuota", StorageCleanupPolicy.selectBookCacheCleanup(files, quota.bookCacheQuotaBytes))
        }
        if (quota.ttsQuotaBytes > 0L || quota.ttsMaxAgeMs > 0L) {
            // 预合成保留名单（用户主动生成的资产）不自动删
            val reserved = runCatching { TtsPrebuildManager.reservedKeys.keys }.getOrDefault(emptySet())
            val files = ttsAutoCleanRoots().flatMap { snapshotFiles(it, reserved) }
            deleteSelected(
                "ttsQuotaOrAge",
                StorageCleanupPolicy.selectTtsCleanup(files, now, quota.ttsQuotaBytes, quota.ttsMaxAgeMs)
            )
        }
        if (quota.failedDownloadMaxAgeMs > 0L) {
            // 只动半成品临时文件，不触碰已完成下载产物（用户数据）
            val files = snapshotFiles(DownloadService.resolveBaseDir(appCtx))
            deleteSelected(
                "failedDownloads",
                StorageCleanupPolicy.selectFailedDownloads(files, now, quota.failedDownloadMaxAgeMs)
            )
        }
        if (quota.tmpMaxAgeMs > 0L) {
            val files = tmpPaths().flatMap { snapshotFiles(File(it)) }
            deleteSelected("backupImportTmp", StorageCleanupPolicy.selectTmpCleanup(files, now, quota.tmpMaxAgeMs))
        }
        AppConfig.storageAutoCleanLastAt = now
        if (actions.isNotEmpty()) {
            kotlin.runCatching {
                AppLog.putDebugWithTag(
                    AppLog.TAG_CACHE_STATS,
                    "存储自动清理: freedBytes=$freed actions=$actions",
                    level = AppLog.Level.INFO,
                )
            }
        }
        mapOf("enabled" to true, "ran" to true, "freedBytes" to freed, "actions" to actions)
    }

    // ============================================================ 本地文件

    /** 根目录（与 `FileManageViewModel.rootDoc` 初值同口径）。 */
    private fun rootDir(): File = appCtx.getExternalFilesDir(null)?.parentFile ?: appCtx.filesDir

    /** 相对路径 → 根内绝对路径（canonical 越界即拒绝）。 */
    private fun resolveSafe(path: String): File {
        val root = rootDir().canonicalFile
        val target = (if (path.isBlank()) root else File(root, path)).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) {
            "路径越界（必须位于根目录内）：$path"
        }
        return target
    }

    private fun relativeTo(root: File, file: File): String =
        file.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar)

    /** 目录递归体积（文件返回自身长度）。 */
    private fun sizeOf(file: File): Long = when {
        !file.exists() -> 0L
        file.isFile -> file.length().coerceAtLeast(0L)
        else -> runCatching { file.listFiles()?.sumOf { sizeOf(it) } ?: 0L }.getOrDefault(0L)
    }

    /**
     * `file_list`：列本地文件（相对根目录；目录在前、再按名称排序 —— 与 `FileManageViewModel.upFiles` 同规则）。
     *
     * @param path 相对根目录的路径（空白 = 根目录）
     * @throws NoSuchElementException 路径不存在
     * @throws IllegalArgumentException 路径越界或不是目录
     */
    suspend fun fileList(path: String = "", limit: Int = DEFAULT_FILE_LIMIT): Map<String, Any?> =
        withContext(IO) {
            val root = rootDir().canonicalFile
            val dir = resolveSafe(path)
            if (!dir.exists()) throw NoSuchElementException("路径不存在：$path")
            if (!dir.isDirectory) throw IllegalArgumentException("不是目录：$path")
            val children = (dir.listFiles() ?: emptyArray())
                .sortedWith(compareBy({ it.isFile }, { it.name }))
            val picked = if (limit > 0) children.take(limit) else children.toList()
            mapOf(
                "root" to root.absolutePath,
                "path" to relativeTo(root, dir),
                "total" to children.size,
                "returned" to picked.size,
                "files" to picked.map {
                    mapOf(
                        "name" to it.name,
                        "path" to relativeTo(root, it),
                        "isDir" to it.isDirectory,
                        "size" to sizeOf(it),
                        "lastModified" to it.lastModified(),
                    )
                },
            )
        }

    /**
     * `file_delete`：删除本地文件 / 目录（**逐项回告**，单项失败不影响其它项）。
     *
     * `paths` 为相对根目录的路径列表；批量（>3）端侧二次确认由**工具层**负责（见类注释「已知上限 3」）。
     */
    suspend fun fileDelete(paths: List<String>): Map<String, Any?> = withContext(IO) {
        require(paths.isNotEmpty()) { "paths 不能为空" }
        val root = rootDir().canonicalFile
        val results = paths.map { path ->
            try {
                val target = resolveSafe(path)
                when {
                    target.path == root.path ->
                        mapOf("path" to path, "deleted" to false, "reason" to "不允许删除根目录")

                    !target.exists() ->
                        mapOf("path" to path, "deleted" to false, "reason" to "不存在")

                    target.isDirectory -> {
                        val ok = target.deleteRecursively()
                        mapOf("path" to path, "deleted" to ok, "reason" to if (ok) null else "目录删除失败")
                    }

                    else -> {
                        val ok = target.delete()
                        mapOf("path" to path, "deleted" to ok, "reason" to if (ok) null else "删除失败")
                    }
                }
            } catch (e: IllegalArgumentException) {
                mapOf("path" to path, "deleted" to false, "reason" to e.message)
            }
        }
        mapOf(
            "total" to results.size,
            "deleted" to results.count { it["deleted"] == true },
            "results" to results,
        )
    }

    // ============================================================ 下载任务

    /** `download_list`：下载任务列表（Room 主存 + `DownloadState` 内存态**合并**，内存态优先）。 */
    suspend fun downloadList(): Map<String, Any?> = withContext(IO) {
        val entities = appDb.downloadTaskDao.loadAll()
        val memory = DownloadState.queryAllTaskStatus().associateBy { it.id }
        val items = entities.map { entity ->
            val mem = memory[entity.id]
            mapOf(
                "taskId" to entity.id,
                "fileName" to entity.fileName,
                "url" to DiagKernel.maskUrl(entity.url),
                "taskType" to entity.taskType,
                "status" to (mem?.status?.name ?: entity.status),
                "progress" to (mem?.progress ?: entity.progress),
                "totalSize" to (mem?.totalSize ?: entity.totalSize),
                "downloadedSize" to (mem?.downloadedSize ?: entity.downloadedSize),
                "speed" to (mem?.speed ?: entity.speed),
                "localPath" to (mem?.localPath ?: entity.localPath),
                "errorCode" to (mem?.errorCode ?: entity.errorCode),
                "startTime" to entity.startTime,
            )
        }
        mapOf("total" to items.size, "items" to items)
    }

    /**
     * `download_manage`：下载任务管理。
     *
     * `action` 取值：
     * - `start`：需 `url`（可选 `fileName`）⇒ 委派 `Download.start(appCtx, url, fileName)`；
     * - `pause`：需 `taskId` ⇒ 经 `IntentAction.pause` 派发给 `DownloadService`；
     * - `delete`：需 `taskId` ⇒ `DownloadState.removeTask` + `DownloadService.deleteTaskFiles`（清本地产物）。
     *
     * @throws IllegalArgumentException 入参缺失或 `action` 未知
     * @throws NoSuchElementException `delete` 时任务不存在
     */
    suspend fun downloadManage(
        action: String,
        taskId: Long = 0L,
        url: String? = null,
        fileName: String? = null,
    ): Map<String, Any?> = withContext(IO) {
        when (action.lowercase()) {
            "start" -> {
                require(!url.isNullOrBlank()) { "start 需提供 url" }
                Download.start(appCtx, url, fileName)
                mapOf(
                    "action" to "start",
                    "accepted" to true,
                    "url" to DiagKernel.maskUrl(url),
                    "fileName" to fileName.orEmpty(),
                )
            }

            "pause" -> {
                require(taskId > 0) { "pause 需提供 taskId" }
                appCtx.startService<DownloadService> {
                    this.action = IntentAction.pause
                    putExtra("downloadId", taskId)
                }
                mapOf("action" to "pause", "accepted" to true, "taskId" to taskId)
            }

            "delete" -> {
                require(taskId > 0) { "delete 需提供 taskId" }
                val entity = appDb.downloadTaskDao.loadById(taskId)
                val mem = DownloadState.queryAllTaskStatus().firstOrNull { it.id == taskId }
                if (entity == null && mem == null) {
                    throw NoSuchElementException("下载任务不存在：taskId=$taskId")
                }
                val taskType = mem?.taskType ?: entity?.let {
                    runCatching { DownloadTaskType.valueOf(it.taskType) }
                        .getOrDefault(DownloadTaskType.DIRECT)
                } ?: DownloadTaskType.DIRECT
                val localPath = mem?.localPath ?: entity?.localPath
                val name = mem?.fileName ?: entity?.fileName.orEmpty()
                DownloadState.removeTask(taskId)
                DownloadService.deleteTaskFiles(appCtx, taskType, localPath, name, taskId)
                mapOf("action" to "delete", "accepted" to true, "taskId" to taskId, "filesCleaned" to true)
            }

            else -> throw IllegalArgumentException("未知下载动作：$action（支持 start/pause/delete）")
        }
    }
}
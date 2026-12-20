package io.legado.app.service

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.help.download.ChunkDownloader
import io.legado.app.help.download.DOWNLOAD_VIDEO_EXTS
import io.legado.app.help.download.DownloadError
import io.legado.app.help.download.DownloadPathReservoir
import io.legado.app.help.download.HlsDownloader
import io.legado.app.help.download.HlsResult
import io.legado.app.help.download.MIME_VIDEO_EXT
import io.legado.app.help.download.TargetDirPolicy
import io.legado.app.help.download.TargetDirStatus
import io.legado.app.help.notification.NotificationBehavior
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.help.notification.NotificationPermissionPrompt
import io.legado.app.help.video.engine.HeaderResolver
import io.legado.app.utils.IntentType
import io.legado.app.utils.getPrefString
import io.legado.app.utils.openFileUri
import io.legado.app.ui.download.DownloadManageActivity
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import splitties.init.appCtx
import splitties.systemservices.connectivityManager
import splitties.systemservices.notificationManager
import java.io.File

/**
 * 下载文件服务（download-manager-maturity，扩展自 video-download-manager）
 *
 * 自研下载引擎调度，替换原系统 DownloadManager 方案：
 * - 直链：ChunkDownloader IDM 动态文件分段（DFS）单文件下载，断点按 .part/.seg 恢复
 * - m3u8：HlsDownloader 分片下载 + ts 转 mp4，断点续传跳过已下分片
 * - 调度：Semaphore 并发上限（注：kotlinx Semaphore 不保证 FIFO 公平，注释修正于 D6）；暂停/恢复单任务（保留临时文件续传）
 * - 失败：错误码落库 + 指数退避自动重试（ENCRYPT/UNSUPPORTED 等永久错误直接失败）
 * - 通知 id 与任务 id 稳定映射（id.toInt()），杜绝多任务错位
 * - 网络策略：仅 WiFi 下载时在移动网络下挂起、恢复 WiFi 自动继续（无限速）
 * - 状态写入 DownloadState（Room 持久化），前台 Service 保活
 */
class DownloadService : BaseService() {

    companion object {
        const val MAX_CONCURRENT = 3
        const val MAX_AUTO_RETRY = 3
        private const val BASE_RETRY_MS = 3_000L
        private const val KEY_ONLY_WIFI = "downloadOnlyWifi"
        /** 下载目标目录（用户可配置绝对路径，空 = 默认应用内置私有目录，无需权限） */
        const val KEY_TARGET_DIR = "downloadTargetDir"

        /** 默认内置私有下载目录：无需任何存储权限即可写入（应用专属），默认位置 */
        fun defaultPublicDir(): File =
            File(
                appCtx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appCtx.filesDir,
                "Legado"
            )

        /** 目标根目录：用户配置优先；未配置时默认内置私有目录（无需授权） */
        fun configuredTargetDir(): File {
            val configured = appCtx.getPrefString(KEY_TARGET_DIR)
            return if (configured.isNullOrBlank()) defaultPublicDir() else File(configured)
        }

        /** 下载目录是否落在公有存储区需授权：仅当用户显式填了公有路径才需要（默认私有无需授权） */
        fun targetDirNeedsPermission(): Boolean {
            val configured = appCtx.getPrefString(KEY_TARGET_DIR)
            if (configured.isNullOrBlank()) return false
            val publicParent = Environment.getExternalStorageDirectory().absolutePath
            return File(configured).absolutePath.startsWith(publicParent)
        }

        /** 分版本存储权限判定：Android 11+ 需 MANAGE_EXTERNAL_STORAGE；8-9 需 WRITE_EXTERNAL_STORAGE；Android 10 无 File 公有写能力 */
        fun storageWriteGranted(): Boolean = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> false
            else -> ContextCompat.checkSelfPermission(
                appCtx, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }

        /** B5 磁盘预检阈值：HLS 分片目录与目标目录双份空间需求（经验值，防写满产生坏文件） */
        private const val HLS_MIN_FREE_BYTES = 200L * 1024 * 1024
        private const val DIRECT_MARGIN_BYTES = 32L * 1024 * 1024

        /** 目标基础目录（静态版，实例 resolveTargetDir 与 UI 清理共用）：权限回退逻辑一致 */
        fun resolveBaseDir(ctx: android.content.Context): File {
            val base = if (TargetDirPolicy.mustFallback(targetDirStatus())) {
                File(
                    ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir,
                    "Legado"
                )
            } else {
                configuredTargetDir()
            }
            return base
        }

        /** 当前目录授权状态（R21.5：下载管理页提示条与 Service 回退共用同一判据） */
        fun targetDirStatus(): TargetDirStatus {
            val publicRoot = Environment.getExternalStorageDirectory().absolutePath
            return TargetDirPolicy.evaluate(
                configured = appCtx.getPrefString(KEY_TARGET_DIR),
                granted = storageWriteGranted(),
                isPublicPath = { it.startsWith(publicRoot) }
            )
        }

        /** B5 磁盘空间预检：可用空间不足返回 false（探测失败视为通过，不误伤） */
        fun ensureDiskSpace(dir: File, needBytes: Long): Boolean =
            runCatching { dir.usableSpace > needBytes }.getOrDefault(true)

        /**
         * 清理任务本地产物（实例 deleteLocalFiles 与管理页 C3/C4 清除记录共用入口）：
         * 最终文件 + DIRECT 的 .part/.seg/存量 .partN + HLS 分片缓存目录
         */
        fun deleteTaskFiles(
            ctx: android.content.Context,
            taskType: DownloadTaskType,
            localPath: String?,
            fileName: String,
            taskId: Long
        ) {
            runCatching {
                if (localPath != null) {
                    File(localPath).delete()
                    // 通用：HLS 重封装先写 `<name>.part`（再原子提升为成品），转封装中途取消/删任务
                    // 会留下它；DIRECT 另有 .part.seg / 存量 .partN。全部按同一目标名清理，避免孤儿。
                    File("$localPath.part").delete()
                    File("$localPath.part.seg").delete()
                    if (taskType == DownloadTaskType.DIRECT) {
                        for (i in 0 until ChunkDownloader.DEFAULT_CHUNKS) {
                            File("$localPath.part$i").delete()
                        }
                    }
                } else {
                    // 仅此处需要目标目录：延后求值，避免目录解析异常把整个清理吞掉
                    val base = resolveBaseDir(ctx)
                    val dir = if (taskType == DownloadTaskType.HLS) File(base, "m3u8") else base
                    File(dir, fileName).delete()
                    File(dir, "$fileName.part").delete()
                    File(dir, "$fileName.part.seg").delete()
                    if (taskType == DownloadTaskType.DIRECT) {
                        for (i in 0 until ChunkDownloader.DEFAULT_CHUNKS) {
                            File(dir, "$fileName.part$i").delete()
                        }
                    }
                }
                if (taskType == DownloadTaskType.HLS) {
                    File(ctx.cacheDir, "video_download_$taskId").deleteRecursively()
                }
            }
        }
    }

    private val groupKey =
        NotificationBehavior.groupKey(appCtx.packageName, NotificationCategory.DOWNLOAD_UPDATE)
    /** R29.4 进度节流状态（按任务 id，完成/失败/删除时清空） */
    private val progressStates =
        java.util.concurrent.ConcurrentHashMap<Long, NotificationBehavior.ProgressState>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_CONCURRENT)
    private val runJobs = DownloadJobRegistry()

    /**
     * 「删除任务」但下载协程尚未真正退出（取消是协作式的）的 id。
     *
     * 协程可能仍在写 `.part/.seg`（Chunk）或分片目录（HLS）：此刻立刻删文件会被它随后重建，
     * 留下**永久孤儿**临时产物（任务记录已删，再没有入口清理）。故先登记，等完成回调收尾后再删。
     */
    private val pendingDeleteIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    /**
     * 任务元信息表。并发口径：写入方既有 `@Synchronized` 的服务方法（start/resume/remove），
     * 也有各任务协程（executeDirect/executeHls 回写 localFile）与 Job 完成回调（延迟删除）。
     * 后两者不持有服务实例锁 ⇒ 必须是并发容器；原 `hashMapOf` 并发读写可能丢条目/损坏结构，
     * 丢条目会让 `runTask` 首行 `?: return` 直接退出，任务停在 WAITING 永不推进。
     */
    private val downloadInfos = java.util.concurrent.ConcurrentHashMap<Long, DownloadInfo>()
    /** 路径占位表：并发任务同名产物必须拿到不同路径（否则共用 .part 互相写坏成品） */
    private val pathReservoir = DownloadPathReservoir()

    override fun onCreate() {
        super.onCreate()
        // 启动恢复：从 Room 重建内存缓存，并把崩溃/重建前正在跑的任务重新入队自动续传。
        // 铁证（live_logcat 22:45 会话）：此前仅回填内存不重新调度，恢复的任务停在 PAUSED
        // 从"下载中"消失，用户误以为"正在下载的任务丢失"。
        resumeAllFromDb()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.start -> {
                val url = intent.getStringExtra("url")
                    ?: return super.onStartCommand(intent, flags, startId)
                startDownload(
                    url,
                    intent.getStringExtra("fileName"),
                    intent.getStringExtra("taskType"),
                    intent.getStringExtra("headers"),
                    intent.getBooleanExtra("autoStart", true),
                    intent.getIntExtra("retry", MAX_AUTO_RETRY),
                    DownloadScene.ofName(intent.getStringExtra("scene"))
                )
            }

            IntentAction.play -> {
                val id = intent.getLongExtra("downloadId", 0)
                val task = DownloadState.tasks.value[id]
                if (task?.localPath != null) {
                    openDownload(task.localPath, task.fileName)
                } else {
                    toastOnUi(getString(R.string.download_unfinished_tip))
                }
            }

            IntentAction.stop -> {
                removeDownload(intent.getLongExtra("downloadId", 0))
            }

            IntentAction.pause -> {
                pauseDownload(intent.getLongExtra("downloadId", 0))
            }

            IntentAction.resume -> {
                resumeDownload(intent.getLongExtra("downloadId", 0))
            }

            IntentAction.resumeAll -> {
                // 管理页打开/进程重启后触发：自动续传所有未完成任务
                resumeAllFromDb()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        // 取消所有下载协程：防止旧实例 scope 的"幽灵协程"在 Service 重建后继续写同一文件、
        // 覆盖新实例对任务状态的控制（铁证：旧 scope 不 cancel，重建后 RUNNING 任务被覆盖成
        // PAUSED 时旧线程仍在跑，状态错乱）。取消后未完成任务保持 RUNNING 落库，下次恢复续传。
        scope.cancel()
        super.onDestroy()
    }

    /**
     * 从 Room 恢复全部任务并自动续传未完成任务（崩溃/Service 重建/管理页打开时调用）。
     * resumeFromDb 返回需自动续传的任务 id；schedule 幂等（已调度的 id 直接跳过），
     * 避免 onCreate 与 resumeAll 动作重复调度产生重复下载线程。
     *
     * 除了内存缺失任务（autoResume），还必须把【内存中 RUNNING/WAITING 但无活跃 job】的任务
     * 一并重新调度：Service 重建时 onDestroy 已 scope.cancel() 取消所有下载协程，但任务状态
     * 停在 RUNNING/WAITING 不消失；若仅按"内存已有→保留"逻辑，这些任务永远不再被调度，
     * 表现为"正在下载的任务卡死 / 新增任务后原任务丢失"（铁证：用户实测新增任务后正在下载
     * 的任务消失）。
     */
    @Synchronized
    private fun resumeAllFromDb() {
        val autoResume = DownloadState.resumeFromDb()
        val activeIds = runJobs.activeIds()
        val toSchedule = LinkedHashSet<Long>()
        toSchedule.addAll(autoResume)
        DownloadState.queryAllTaskStatus().forEach { task ->
            if (task.id !in activeIds &&
                (task.status == DownloadStatus.RUNNING || task.status == DownloadStatus.WAITING)
            ) {
                toSchedule.add(task.id)
            }
        }
        toSchedule.forEach { id ->
            val entity = appDb.downloadTaskDao.loadById(id) ?: return@forEach
            val taskType = runCatching { DownloadTaskType.valueOf(entity.taskType) }
                .getOrDefault(DownloadTaskType.DIRECT)
            // B11 注记：恢复路径 DownloadInfo 未持久化 maxRetry，重建后回落默认 MAX_AUTO_RETRY；
            // 实际语义为"重新获得完整自动重试预算"，对用户表现为恢复后重试次数重置，属可接受行为
            downloadInfos[id] = DownloadInfo(
                entity.url, entity.fileName, taskType, parseHeaders(entity.headersJson),
                // 恢复时带上已持久化路径：占位表据此精确复用，避免重扫出 "(n)" 孤儿
                localFile = entity.localPath
            )
            DownloadState.updateTask(id, DownloadStatus.WAITING)
            schedule(id)
        }
    }

    @Synchronized
    private fun startDownload(
        url: String,
        rawFileName: String?,
        taskTypeStr: String?,
        headersJson: String?,
        autoStart: Boolean = true,
        maxRetry: Int = MAX_AUTO_RETRY,
        scene: DownloadScene = DownloadScene.OTHER
    ) {
        // 防重复：同一 url 且未完成的任务已存在则提示
        val exists = DownloadState.queryAllTaskStatus().any {
            it.url == url && (it.status == DownloadStatus.RUNNING ||
                it.status == DownloadStatus.WAITING || it.status == DownloadStatus.PAUSED)
        }
        if (exists) {
            toastOnUi(R.string.download_already_in_list)
            return
        }
        val taskType = resolveDownloadTaskType(url, taskTypeStr)
        val headers = parseHeaders(headersJson)
        val fileName = resolveFileName(rawFileName, url, taskType)
        // id 由 Room 主键生成：进程被杀后可恢复续传，且作为通知 id 稳定映射
        // Phase 3 头持久化收口：任务创建时以 toJsonHeaders 落库最终解析头（恢复/续传直接还原完整头，不再依赖播放现场遗留头）
        val id = DownloadState.addTask(
            url, fileName, taskType = taskType,
            headersJson = HeaderResolver.toJsonHeaders(headers), scene = scene
        )
        downloadInfos[id] = DownloadInfo(
            url, fileName, taskType, headers, maxRetry = maxRetry.coerceAtLeast(0)
        )
        // autoStart=false：仅入队持久化，不自动开始，供后续手动恢复
        if (!autoStart) {
            DownloadState.updateTask(id, DownloadStatus.PAUSED)
            maybeStopSelf()
            return
        }
        schedule(id)
        toastOnUi(R.string.download_started)
    }

    /** 入队调度：Semaphore 并发控制，超出上限则 waiting 排队 */
    @Synchronized
    private fun schedule(id: Long) {
        if (runJobs.isActive(id)) return
        // 修复竞态：必须先把 Job 写入 runJobs 再启动。原实现直接 launch，IO 线程上的 runTask
        // 可能先于赋值的 `runJobs[id] = job` 执行，读到 map 中还没有自己 ⇒ 原循环条件不成立直接退出，任务静默卡住。
        val job = scope.launch(start = CoroutineStart.LAZY) {
            semaphore.withPermit {
                runTask(id)
            }
        }
        runJobs.put(id, job)
        job.invokeOnCompletion {
            // 只摘自己：暂停后立刻恢复会生成新 Job，旧 Job 的完成回调不能把新 Job 移除
            // （否则后续暂停/删除找不到 Job、再次恢复会重复 launch 并发写同一临时文件）
            runJobs.removeIfCurrent(id, job)
            if (pendingDeleteIds.remove(id)) {
                // 删除任务但协程刚刚才真正退出：等它落完 .seg/分片后再清产物，避免删了又被写回
                scope.launch {
                    try {
                        downloadInfos.remove(id)?.let { deleteLocalFiles(id, it) }
                    } finally {
                        maybeStopSelf()
                    }
                }
            } else {
                maybeStopSelf()
            }
        }
        job.start()
    }

    /** 单任务执行循环：网络策略等待 + 下载 + 退避重试 */
    private suspend fun runTask(id: Long) {
        val info = downloadInfos[id] ?: return
        var attempt = 0
        // 循环只依赖协程自身取消状态（各 await/IO 点会抛 CancellationException），
        // 不再读 runJobs[id]（跨线程 HashMap 读写 + 启动竞态都会导致任务误退出）。
        while (true) {
            // 存储权限门禁（FR-11 公有下载目录）：目标为公有目录但无对应版本写入权限 → 挂起并引导授权
            // 避免无权限直接写导致任务失败，授权后自动继续
            if (targetDirNeedsPermission() && !storageWriteGranted()) {
                DownloadState.updateTask(id, DownloadStatus.PAUSED)
                maybeWarnStoragePermission()
                delay(3_000)
                continue
            }
            // 网络策略（FR-9）：仅 WiFi 开启且当前非 WiFi → 挂起轮询，恢复 WiFi 自动继续
            if (onlyWifiEnabled() && !isWifiNetwork()) {
                DownloadState.updateTask(id, DownloadStatus.PAUSED)
                delay(2_000)
                continue
            }
            DownloadState.updateTask(id, DownloadStatus.RUNNING)
            val attemptResult = try {
                executeAttempt(id, info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("下载执行异常 ${info.fileName}", e)
                DownloadAttempt(success = false, error = DownloadError.IO)
            }
            if (attemptResult.success) {
                handleSuccess(id, info, attemptResult.path ?: "", attemptResult.totalSize)
                return
            }
            val error = attemptResult.error ?: DownloadError.NETWORK
            // 永久性错误（ENCRYPT/UNSUPPORTED）或重试预算耗尽 → 失败；规则抽到 DownloadState.shouldRetry（JVM 可测）
            if (!DownloadState.shouldRetry(error, attempt, info.maxRetry)) {
                handleFail(id, info, error)
                return
            }
            attempt++
            // 退避等待（指数），期间展示 WAITING，避免与 RUNNING/暂停混淆
            DownloadState.updateTask(id, DownloadStatus.WAITING)
            delay(BASE_RETRY_MS * (1L shl attempt))
        }
    }

    private suspend fun executeAttempt(id: Long, info: DownloadInfo): DownloadAttempt {
        val headers = info.headers
        return when (info.taskType) {
            DownloadTaskType.DIRECT -> executeDirect(id, info, headers)
            DownloadTaskType.HLS -> executeHls(id, info, headers)
        }
    }

    private suspend fun executeDirect(
        id: Long,
        info: DownloadInfo,
        headers: Map<String, String>
    ): DownloadAttempt {
        val dir = resolveTargetDir(DownloadTaskType.DIRECT)
        // B5 磁盘空间预检：已知预期体积（DB totalSize 真源）时，可用空间不足直接失败可重试
        val expectedTotal = runCatching { appDb.downloadTaskDao.loadById(id)?.totalSize ?: 0L }
            .getOrDefault(0L)
        if (expectedTotal > 0 && !ensureDiskSpace(dir, expectedTotal + DIRECT_MARGIN_BYTES)) {
            AppLog.put("磁盘空间不足，暂停下载 ${info.fileName}")
            return DownloadAttempt(success = false, error = DownloadError.IO)
        }
        val localFile = pathReservoir.reserve(
            taskId = id,
            dir = dir,
            fileName = info.fileName,
            preferred = downloadInfos[id]?.localFile ?: info.localFile,
        )
        // R-4：attempt 起始即落库最终路径（含 "(n)" 变体），删除清理全程可靠；
        // .part/.seg 为其派生名，rename 前该路径不存在属预期（C1 存在性校验兜底）
        downloadInfos[id] = info.copy(localFile = localFile.path)
        DownloadState.updateTask(
            id, DownloadStatus.RUNNING, localPath = localFile.path, targetDir = dir.path
        )
        val result = ChunkDownloader.downloadDirect(
            info.url, localFile, headers, expectedTotal
        ) { done, total ->
            updateProgress(id, info.fileName, done, total)
        }
        if (!result.ok) {
            return DownloadAttempt(success = false, error = result.error ?: DownloadError.NETWORK)
        }
        // B9：体积全程 Long
        val size = localFile.length()
        // 完整性校验（FR-10）：直链下载成功但产物为空 → 判 INCOMPLETE 可重试
        if (size <= 0) {
            return DownloadAttempt(success = false, error = DownloadError.INCOMPLETE)
        }
        // F1：按 probe Content-Type 纠正产物扩展名（mime 唯一可靠取点=probe 响应头）；
        // 纠正后三处同步：DB localPath/fileName（updateTask 透传）、内存 downloadInfos、返回路径（通知/播放 IntentType 同源）
        val finalFile = correctVideoExtension(id, localFile, result.mime, info)
        return DownloadAttempt(true, finalFile.path, finalFile.length())
    }

    /**
     * F1：DIRECT 产物扩展名纠正——mime 为已知视频类型且当前扩展名不符时 rename（uniqueFile 防覆盖）。
     * 纠正失败（IO 拒绝）不阻断下载成功语义，保留原名仅记日志。
     */
    private fun correctVideoExtension(id: Long, file: File, mime: String?, info: DownloadInfo): File {
        val mimeExt = mime?.let { MIME_VIDEO_EXT[it] } ?: return file
        val name = file.name
        if (name.substringAfterLast('.', "").lowercase() == mimeExt) return file
        val base = name.substringBeforeLast('.', name)
        val parent = file.parentFile ?: return file
        val target = pathReservoir.reserveNew(id, parent, "$base.$mimeExt")
        if (!file.renameTo(target)) {
            pathReservoir.release(target.path, id)
            AppLog.put("F1 扩展名纠正 rename 失败，保留原名 ${info.fileName}")
            return file
        }
        // 旧名占位释放，避免后续任务被 "(n)" 空洞挤走
        pathReservoir.release(file.path, id)
        downloadInfos[id] = info.copy(localFile = target.path, fileName = target.name)
        DownloadState.updateTask(id, localPath = target.path, fileName = target.name)
        AppLog.put("F1 下载产物扩展名按 Content-Type 纠正：${info.fileName} → ${target.name}")
        return target
    }

    private suspend fun executeHls(
        id: Long,
        info: DownloadInfo,
        headers: Map<String, String>
    ): DownloadAttempt {
        val mp4Name = if (info.fileName.endsWith(".mp4", ignoreCase = true)) info.fileName
        else "${info.fileName}.mp4"
        val mp4File = pathReservoir.reserve(
            taskId = id,
            dir = resolveTargetDir(DownloadTaskType.HLS),
            fileName = mp4Name,
            preferred = downloadInfos[id]?.localFile ?: info.localFile,
        )
        downloadInfos[id] = info.copy(localFile = mp4File.path)
        // B5 磁盘空间预检：HLS 分片目录（cache）与目标目录双份空间需求
        if (!ensureDiskSpace(cacheDir, HLS_MIN_FREE_BYTES) ||
            !ensureDiskSpace(mp4File.parentFile ?: cacheDir, HLS_MIN_FREE_BYTES)
        ) {
            AppLog.put("磁盘空间不足，暂停 HLS 下载 ${info.fileName}")
            return DownloadAttempt(success = false, error = DownloadError.IO)
        }
        // R-4：attempt 起始即落库最终路径，删除清理全程可靠（与 executeDirect 同策略）
        DownloadState.updateTask(
            id, DownloadStatus.RUNNING, localPath = mp4File.path,
            targetDir = mp4File.parent
        )
        val tempDir = File(cacheDir, "video_download_$id")
        var mergedTsPath: String? = null
        val result = HlsDownloader.download(
            info.url, mp4File, tempDir, headers,
            onProgress = { done, total ->
                val pct = if (total > 0) (done * 100f / total).toInt() else 0
                DownloadState.updateTask(
                    id, status = DownloadStatus.RUNNING, progress = pct,
                    totalSize = total, downloadedSize = done
                )
            },
            // 分片合并为完整 ts 后立即落库"完成"（产物先指向 ts），再尝试 mp4 转码增强。
            // 即便转码触发 native 崩溃杀进程（Java 层捕获不住的场景），任务也已在完成列表且 ts 完整可播。
            onMerged = { tsFile ->
                val targetTs = pathReservoir.reserveNew(
                    id,
                    resolveTargetDir(DownloadTaskType.HLS),
                    mp4File.nameWithoutExtension + ".ts"
                )
                tsFile.copyTo(targetTs, overwrite = true)
                mergedTsPath = targetTs.path
                val size = targetTs.length()
                DownloadState.updateTask(
                    id, DownloadStatus.COMPLETED, progress = 100,
                    totalSize = size, downloadedSize = size,
                    localPath = targetTs.path
                )
                downloadInfos[id] = info.copy(localFile = targetTs.path)
            }
        )
        return when (result) {
            is HlsResult.Mp4 -> {
                // mp4 转码成功：清理 onMerged 时落位的 ts 副本，避免目标目录残留重复文件
                mergedTsPath?.let {
                    runCatching { File(it).delete() }
                    pathReservoir.release(it, id)
                }
                DownloadAttempt(
                    true, mp4File.path,
                    mp4File.length()
                )
            }
            is HlsResult.TsFallback -> {
                // F1/2.4：回退 ts 时清掉本任务目标名下的半成品 mp4（remux 中途失败残留，防孤儿累积）
                runCatching { mp4File.delete() }
                pathReservoir.release(mp4File.path, id)
                // onMerged 已把 ts 落位目标目录并落库完成，这里直接复用；兜底自行复制
                val targetTs = mergedTsPath ?: run {
                    val ts = File(tempDir, mp4File.nameWithoutExtension + ".ts")
                    val dst = pathReservoir.reserveNew(
                        id,
                        resolveTargetDir(DownloadTaskType.HLS),
                        mp4File.nameWithoutExtension + ".ts"
                    )
                    ts.copyTo(dst, overwrite = true)
                    dst.path
                }
                DownloadAttempt(
                    true, targetTs,
                    File(targetTs).length()
                )
            }
            is HlsResult.UnsupportedCrypto -> DownloadAttempt(
                success = false, error = DownloadError.ENCRYPT
            )
            // 清单形态不支持（字节区间分片 / fMP4）：显式失败，不产出损坏文件
            is HlsResult.UnsupportedPlaylist -> DownloadAttempt(
                success = false, error = DownloadError.UNSUPPORTED
            )
            is HlsResult.Failed -> DownloadAttempt(
                success = false, error = result.error ?: DownloadError.NETWORK
            )
        }
    }

    private fun handleSuccess(id: Long, info: DownloadInfo, localPath: String, size: Long) {
        // B3：成功态显式清空历史 errorCode（失败→重试成功后不残留误导性错误码）
        DownloadState.updateTask(
            id, DownloadStatus.COMPLETED, progress = 100, totalSize = size,
            downloadedSize = size, localPath = localPath, clearError = true
        )
        progressStates.remove(id)
        upDownloadNotification(
            id, "${info.fileName} ${getString(R.string.download_success)}",
            size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            completedPath = localPath
        )
        maybeInstallApk(localPath)
        maybeStopSelf()
    }

    /**
     * 更新包下载完成后拉起系统安装器（app-update-github-channel AD-06）
     *
     * 判据为产物后缀：apk 只可能来自应用内更新下载，故无需额外持久化标记。
     * Android 10+ 后台启动 Activity 受限，此处依赖本服务处于前台服务状态（系统例外条件之一）；
     * 被拦时记日志并由"下载管理页手动打开"兜底，不重复弹窗。
     */
    private fun maybeInstallApk(localPath: String) {
        if (!localPath.endsWith(".apk", ignoreCase = true)) return
        scope.launch(Dispatchers.Main) {
            val apk = File(localPath)
            // R21.6 安装前校验：空文件/不可读直接给明确提示，不再把坏包丢给安装器
            if (!apk.isFile || apk.length() <= 0L || !apk.canRead()) {
                AppLog.put("DownloadDiag 安装前校验失败: 文件不可读或为空")
                toastOnUi(getString(R.string.download_file_missing))
                return@launch
            }
            // R21.6 未知来源安装：未开启时引导去设置，避免只看到安装器一闪而过
            if (!canRequestPackageInstalls()) {
                AppLog.put("DownloadDiag 未授予「安装未知应用」权限，跳设置引导")
                toastOnUi(getString(R.string.app_update_need_install_permission))
                kotlin.runCatching {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return@launch
            }
            kotlin.runCatching {
                openFileUri(
                    Uri.fromFile(File(localPath)),
                    "application/vnd.android.package-archive"
                )
                AppLog.put("DownloadDiag 拉起安装器: ${File(localPath).name}")
            }.onFailure {
                AppLog.put("DownloadDiag 拉起安装器失败: ${it.localizedMessage}", it)
            }
        }
    }

    /** Android 8+ 需用户显式允许「安装未知应用」；低版本视为已允许。 */
    private fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { packageManager.canRequestPackageInstalls() }.getOrDefault(true)
        } else {
            true
        }

    private fun handleFail(id: Long, info: DownloadInfo, error: DownloadError) {
        DownloadState.updateTask(id, DownloadStatus.FAILED, errorCode = error.name)
        progressStates.remove(id)
        val failure = NotificationBehavior.downloadFailure(error.name)
        upDownloadNotification(
            id,
            NotificationBehavior.withErrorCode(
                "${info.fileName} ${getString(R.string.download_error)}",
                failure.errorCode
            ),
            1,
            0,
            retryable = failure.retryable
        )
        toastOnUi(getString(R.string.download_fail_tip))
        maybeStopSelf()
    }

    /** 暂停单任务：取消协程（Chunk/Hls 保留临时文件供续传），置 PAUSED */
    @Synchronized
    private fun pauseDownload(id: Long) {
        runJobs.removeAndCancel(id)
        DownloadState.updateTask(id, DownloadStatus.PAUSED)
        maybeStopSelf()
    }

    /** 恢复单任务：从持久化任务重新入队续传 */
    @Synchronized
    private fun resumeDownload(id: Long) {
        val entity = appDb.downloadTaskDao.loadById(id) ?: return
        val taskType = runCatching { DownloadTaskType.valueOf(entity.taskType) }
            .getOrDefault(DownloadTaskType.DIRECT)
        downloadInfos[id] = DownloadInfo(
            entity.url, entity.fileName, taskType, parseHeaders(entity.headersJson),
            localFile = entity.localPath
        )
        DownloadState.updateTask(id, DownloadStatus.WAITING)
        schedule(id)
    }

    @Synchronized
    private fun removeDownload(downloadId: Long) {
        // A4 孤儿治理：Service 重建后内存 downloadInfos 已清空，此时删除任务必须从 DB 实体
        // 重建产物信息再清理文件，否则只删记录留下孤儿文件（铁证：重建后删除任务文件残留）
        val info = downloadInfos[downloadId] ?: appDb.downloadTaskDao.loadById(downloadId)?.let { entity ->
            val taskType = runCatching { DownloadTaskType.valueOf(entity.taskType) }
                .getOrDefault(DownloadTaskType.DIRECT)
            DownloadInfo(
                entity.url, entity.fileName, taskType, parseHeaders(entity.headersJson),
                localFile = entity.localPath
            )
        }
        // 记录/通知先消失（用户侧立即生效），文件清理按协程是否真的退出分流
        DownloadState.removeTask(downloadId)
        progressStates.remove(downloadId)
        notificationManager.cancel(downloadId.toInt())
        val job = runJobs.removeAndCancel(downloadId)
        if (job != null) {
            // 运行中：立即删会被仍在写的协程重建（.part/.seg/分片目录）⇒ 交给完成回调延迟删
            if (info != null) downloadInfos[downloadId] = info
            pendingDeleteIds.add(downloadId)
            if (job.isCompleted && pendingDeleteIds.remove(downloadId)) {
                // 竞态兜底：完成回调尚未消费标记时由本线程补删（重复删除是幂等的）
                downloadInfos.remove(downloadId)
                info?.let { deleteLocalFiles(downloadId, it) }
                maybeStopSelf()
            }
            return
        }
        // 无运行 Job：直接清理
        downloadInfos.remove(downloadId)
        info?.let { deleteLocalFiles(downloadId, it) }
        maybeStopSelf()
    }

    /** 清理任务关联的本地产物：最终文件 + .part/.seg/存量 .partN + HLS 分片目录（1A.7 批次E 产物兼容） */
    private fun deleteLocalFiles(downloadId: Long, info: DownloadInfo) {
        deleteTaskFiles(
            this, info.taskType, info.localFile, info.fileName, downloadId
        )
        // 产物清理完成后再释放占位，避免任务仍在收尾时被其它任务抢到同名
        pathReservoir.releaseTask(downloadId)
    }

    // region D5 划掉最近任务不中断下载

    override val stopSelfOnTaskRemoved: Boolean = false

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // D5：划掉最近任务不再 stopSelf（任务已落库，进程存活则继续下载）；
        // 但队列空闲时正常退场，避免空闲前台服务+通知常驻
        maybeStopSelf()
    }

    // endregion

    @Synchronized
    private fun maybeStopSelf() {
        val hasRunning = runJobs.hasActive() ||
            DownloadState.queryAllTaskStatus().any {
                it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.WAITING
            }
        if (!hasRunning) stopSelf()
    }

    private fun onlyWifiEnabled(): Boolean = appCtx.getPrefString(KEY_ONLY_WIFI) == "1"

    private fun isWifiNetwork(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val nc = connectivityManager.getNetworkCapabilities(network) ?: return false
        return nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun parseHeaders(json: String?): Map<String, String> {
        // Phase 3 收口：委托 HeaderResolver.fromJsonHeaders（非法/缺失返回空 map → 降级 ChunkDownloader 现状兜底，语义等价）
        val parsed = HeaderResolver.fromJsonHeaders(json)
        if (parsed.isNotEmpty()) return parsed
        return ChunkDownloader.resolveHeaders()
    }

    /** B9：进度全程 Long，去除 >2GB 截断 */
    @Synchronized
    private fun updateProgress(id: Long, fileName: String, done: Long, total: Long) {
        val pct = if (total > 0) (done * 100f / total).toInt() else 0
        DownloadState.updateTask(
            id, status = DownloadStatus.RUNNING, progress = pct,
            totalSize = total, downloadedSize = done
        )
        // R29.4 通知进度节流：≥1% 或 ≥1s 才通知，完成态恒发（通知进度条仍为 Int 口径）
        val decision = NotificationBehavior.progressDecision(
            progressStates[id] ?: NotificationBehavior.ProgressState(),
            pct,
            SystemClock.elapsedRealtime(),
            done = total > 0 && done >= total
        )
        if (decision.emit) {
            progressStates[id] = decision.state
            upDownloadNotification(
                id, "${fileName} ${getString(R.string.downloading)}",
                total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                done.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            )
        }
    }

    /** 目标根目录：用户配置优先，否则默认公有 Downloads/Legado（FR-11） */
    private fun configuredTargetDir(): File = DownloadService.configuredTargetDir()

    /** 目标目录是否落在公有存储区（需存储权限才能 File 写入） */
    private fun targetDirNeedsPermission(): Boolean = DownloadService.targetDirNeedsPermission()

    /** 分版本存储权限判定：Android 11+ 需 MANAGE_EXTERNAL_STORAGE；8-9 需 WRITE_EXTERNAL_STORAGE；Android 10 无 File 公有写能力 */
    private fun storageWriteGranted(): Boolean = DownloadService.storageWriteGranted()

    /** 无存储权限时按去重逻辑提示；明确告知「已改存应用私有目录」，禁止静默换路径 */
    private var lastPermWarnTs = 0L
    private fun maybeWarnStoragePermission() {
        val now = System.currentTimeMillis()
        if (now - lastPermWarnTs < 30_000) return
        lastPermWarnTs = now
        toastOnUi(getString(R.string.download_fallback_private_dir))
    }

    private fun resolveTargetDir(taskType: DownloadTaskType): File {
        // 默认内置私有目录时无需任何权限，保证下载必然成功（稳定性优先）；
        // 仅当用户显式配置了公有路径且未授权时，回落到应用私有外部目录，避免写入失败。
        val dir = if (taskType == DownloadTaskType.HLS) File(resolveBaseDir(this), "m3u8") else resolveBaseDir(this)
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        return dir
    }

    private fun openDownload(localPath: String, fileName: String?) {
        kotlin.runCatching {
            openFileUri(Uri.fromFile(File(localPath)), IntentType.from(fileName ?: localPath))
        }.onFailure {
            AppLog.put("打开下载文件${fileName}出错", it)
        }
    }

    private fun resolveFileName(raw: String?, url: String, taskType: DownloadTaskType): String =
        resolveVideoFileName(raw, url, DOWNLOAD_VIDEO_EXTS)

    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setSubText(getString(R.string.action_download))
            .setGroup(groupKey)
            .setGroupSummary(true)
            .setOngoing(true)
            .build()
        startForeground(NotificationId.DownloadService, notification)
    }

    /**
     * 通知 id 与任务 id 稳定映射：notificationId = id.toInt()（单任务单通知，同 id 原地更新）。
     *
     * @param retryable 失败态且错误可重试时追加「重试」动作（R29.4）
     * @param completedPath 完成态产物路径：apk 追加「安装」动作，其余追加「打开」动作
     */
    private fun upDownloadNotification(
        taskId: Long,
        content: String,
        max: Int,
        progress: Int,
        retryable: Boolean = false,
        completedPath: String? = null,
    ) {
        // R29.6：首次真正产生通知时才置位权限引导（下次回前台请求一次）
        NotificationPermissionPrompt.markPendingIfNeeded(this)
        val notificationId = taskId.toInt()
        val builder = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setSubText(getString(R.string.action_download))
            .setContentTitle(content)
            .setOnlyAlertOnce(true)
            .setDeleteIntent(
                servicePendingIntent<DownloadService>(IntentAction.stop, notificationId) {
                    putExtra("downloadId", taskId)
                }
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setGroup(groupKey)
        if (max > 0 && progress < max) {
            builder.setProgress(max, progress, false)
        }
        if (retryable) {
            builder.addAction(
                R.drawable.ic_refresh_black_24dp,
                getString(R.string.retry),
                servicePendingIntent<DownloadService>(IntentAction.resume, notificationId) {
                    putExtra("downloadId", taskId)
                }
            )
        }
        if (!completedPath.isNullOrBlank()) {
            builder.setAutoCancel(true)
            val isApk = completedPath.endsWith(".apk", ignoreCase = true)
            builder.addAction(
                if (isApk) R.drawable.ic_download else R.drawable.ic_refresh_black_24dp,
                getString(if (isApk) R.string.app_update_install else R.string.open),
                servicePendingIntent<DownloadService>(IntentAction.play, notificationId) {
                    putExtra("downloadId", taskId)
                }
            )
        }
        contentIntentFor(taskId)?.let { builder.setContentIntent(it) }
        notificationManager.notify(notificationId, builder.build())
    }

    /**
     * R21.3：进行中的任务点通知 → 进下载管理并定位高亮；已完成仍直接打开产物（保留原便捷性）。
     * 两种意图都用任务 id 作为 requestCode，保证同一任务的通知意图可原地更新、不堆叠。
     */
    private fun contentIntentFor(taskId: Long): PendingIntent? {
        if (DownloadState.tasks.value[taskId]?.status == DownloadStatus.COMPLETED) {
            return servicePendingIntent<DownloadService>(IntentAction.play, taskId.toInt()) {
                putExtra("downloadId", taskId)
            }
        }
        val intent = Intent(this, DownloadManageActivity::class.java).apply {
            putExtra(DownloadManageActivity.EXTRA_HIGHLIGHT_TASK_ID, taskId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            this,
            taskId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** B9：产物体积改 Long（>2GB 正确） */
    private data class DownloadAttempt(
        val success: Boolean,
        val path: String? = null,
        val totalSize: Long = 0L,
        val error: DownloadError? = null
    )

    private data class DownloadInfo(
        val url: String,
        val fileName: String,
        val taskType: DownloadTaskType,
        val headers: Map<String, String> = emptyMap(),
        val localFile: String? = null,
        val maxRetry: Int = MAX_AUTO_RETRY
    )
}

/** 下载产物文件名非法字符清洗（F1 提取纯函数，Service 与 JVM 单测共用） */
internal fun sanitizeDownloadName(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), "_").trim()

/**
 * F1：下载产物文件名解析纯函数（resolveFileName 委托，JVM 可测）。
 * 标题天然无扩展名（源自章节/影片标题），点后段不在视频扩展白名单（"xx.4K""第1.5集"伪后缀）时补默认 .mp4；
 * 标题为空时从 URL 路径推断，无扩展名仍补 .mp4。
 */
internal fun resolveVideoFileName(raw: String?, url: String, videoExts: Set<String>): String {
    val rawName = raw?.takeIf { it.isNotBlank() } ?: ""
    if (rawName.isNotBlank()) {
        val safe = sanitizeDownloadName(rawName)
        val ext = safe.substringAfterLast('.', "").lowercase()
        // apk 显式放行：更新包文件名必须保留 .apk 后缀，否则系统无法识别为安装包
        // （app-update-github-channel AD-05；仅认 apk，不建通用扩展名白名单以免误伤视频补全）
        if (ext == "apk") return safe
        return if (ext in videoExts) safe else "$safe.mp4"
    }
    val path = url.substringBefore('?').substringBefore('#')
    var last = path.substringAfterLast('/')
    if (last.isBlank() || last.startsWith("#") || last.startsWith("http")) last = "video"
    if (!last.contains('.')) last += ".mp4"
    return sanitizeDownloadName(last)
}

/**
 * 下载任务类型解析纯函数（入队入口委托，JVM 可测）。
 *
 * 显式类型优先（非法值回落自动判定）；未指定时按 URL 是否含 `.m3u8` 判定 ——
 * **必须忽略大小写且不要求结尾**：真实清单地址普遍带 `?token=…` 且可能大写扩展名，
 * 用 `endsWith(".m3u8")` 会把它们误判成直链（下载到的是清单文本而非视频）。
 */
internal fun resolveDownloadTaskType(url: String, explicitType: String?): DownloadTaskType {
    val explicit = explicitType?.let {
        runCatching { DownloadTaskType.valueOf(it) }.getOrNull()
    }
    if (explicit != null) return explicit
    return if (url.contains(".m3u8", ignoreCase = true)) DownloadTaskType.HLS else DownloadTaskType.DIRECT
}
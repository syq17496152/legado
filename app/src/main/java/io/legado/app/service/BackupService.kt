package io.legado.app.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.NotificationId
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.notification.NotificationBehavior
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.help.notification.NotificationPermissionPrompt
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.Restore
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.cloud.S3CapacityFullException
import io.legado.app.service.kernel.LongTaskKernel
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.startService
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import splitties.systemservices.notificationManager

/**
 * B7（R35 P0）：备份前「云上传可执行性」判定结果。
 *
 * @param uploadCloud 是否真的执行云上传（未配置云端时降级为 false，本地备份照常完成）
 * @param degradedToLocal 是否发生了「用户以为会云上传、实际只落了本地」的降级（用于提示文案）
 */
data class BackupCloudPlan(
    val uploadCloud: Boolean,
    val degradedToLocal: Boolean
)

/**
 * B7：(纯函数) 未配置目标云存储时降级为纯本地备份。
 *
 * 改造前：页面固定发起 `uploadCloud=true`，服务直接调云上传，未配 WebDAV 时
 * `WebDavCloudStorageBackend.ensureConfigured` 抛 `WebDAV not configured`，
 * 本地 zip 虽已落盘但整体按失败处理 —— 首次使用（新装/未配云）100% 报错。
 * 这里把「能不能云上传」的判断显式前置：配置齐备才上传，否则只做本地并明确提示。
 */
fun resolveBackupCloudPlan(
    uploadCloud: Boolean,
    webDavFallback: Boolean,
    storageType: CloudStorageType,
    webDavConfigured: Boolean,
    s3Configured: Boolean
): BackupCloudPlan {
    if (!uploadCloud) return BackupCloudPlan(uploadCloud = false, degradedToLocal = false)
    val targetConfigured = when {
        webDavFallback -> webDavConfigured
        storageType == CloudStorageType.WEBDAV -> webDavConfigured
        else -> s3Configured
    }
    return if (targetConfigured) {
        BackupCloudPlan(uploadCloud = true, degradedToLocal = false)
    } else {
        BackupCloudPlan(uploadCloud = false, degradedToLocal = true)
    }
}

/**
 * B7 附带：异常文案能否直接给用户看。
 *
 * 业务异常（`NoStackTraceException`）带的是已本地化的中文原因（如「未选择任何备份内容」），
 * 可原样展示；底层后端异常（`WebDAV not configured` / `S3 not configured` 等英文原串）
 * 不得透出给用户（R30.6 文案单源），统一换成通用本地化文案。
 */
fun localizedBackupFailureReason(raw: String?, fallback: String): String {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return fallback
    return if (text.any { it.code in 0x4E00..0x9FFF }) text else fallback
}

/**
 * 备份 / 恢复前台服务（R23.5）。
 *
 * 为什么必须服务化：改造前备份跑在 `BackupConfigFragment.lifecycleScope` 里，旋转屏幕或切页会随
 * Fragment 销毁被取消（数据安全操作中途夭折）。本服务让备份脱离页面生命周期，页面只负责「发起 + 观察」。
 *
 * 约束：
 * - 备份**可取消**（取消后保留旧备份，产物由 Backup 自身清理）；
 * - 恢复**不可取消**（中断会留下半还原状态，比失败更糟），通知里不提供取消动作；
 * - 进度只经 [LongTaskKernel] 广播，通知与页面弹层共用同一模型（禁止第二套进度）。
 */
class BackupService : BaseService() {

    companion object {
        const val ACTION_BACKUP = "io.legado.app.action.backup"
        const val ACTION_RESTORE = "io.legado.app.action.restore"
        const val ACTION_CANCEL = "io.legado.app.action.backup_cancel"

        private const val EXTRA_PATH = "path"
        private const val EXTRA_CLOUD = "uploadCloud"
        private const val EXTRA_WEBDAV = "uploadWebDavFallback"
        private const val EXTRA_URI = "uri"

        /** 长任务类别键（非本地化）：页面据此在旋转/重建后重新找到进行中的任务（展示标题另取本地化文案） */
        const val TASK_TITLE_BACKUP = "backup"
        const val TASK_TITLE_RESTORE = "restore"

        /** 发起备份（页面只调这个，不再自己跑协程） */
        fun startBackup(
            context: Context,
            path: String?,
            uploadCloud: Boolean = true,
            uploadWebDavFallback: Boolean = false
        ) {
            context.startService<BackupService> {
                action = ACTION_BACKUP
                putExtra(EXTRA_PATH, path)
                putExtra(EXTRA_CLOUD, uploadCloud)
                putExtra(EXTRA_WEBDAV, uploadWebDavFallback)
            }
        }

        /** 发起恢复（不可取消） */
        fun startRestore(context: Context, uri: Uri) {
            context.startService<BackupService> {
                action = ACTION_RESTORE
                putExtra(EXTRA_URI, uri.toString())
            }
        }
    }

    /** dataSync：备份/恢复属数据同步语义（Manifest 同步声明，Android 14+ 运行时类型必须一致） */
    override val startForegroundType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }

    private var job: Job? = null
    private var taskId: String? = null
    /** 恢复不可取消 —— 通知与取消入口据此收敛 */
    private var cancellable = false
    /** R29.4 备份写入阶段进度节流状态（≥1%/≥1s 才更新通知） */
    private var stageProgress = NotificationBehavior.ProgressState()
    /**
     * R29.4 同类通知同 groupKey（按场景分组，与下载/订阅互不折叠）。
     *
     * 注意：Service 无参构造在 `attachBaseContext` 之前执行属性初始化，此时 `packageName` 为 null 会 NPE，
     * 导致 `Unable to instantiate service`（点击备份即闪退）；必须改为首次使用时（已 attach）惰性求值。
     */
    private val groupKey by lazy {
        NotificationBehavior.groupKey(packageName, NotificationCategory.BACKUP)
    }

    override fun onCreate() {
        super.onCreate()
        // R21.9：统一长任务弹层的「取消」按钮走 LongTaskKernel.requestCancel 信号；
        // 服务侧必须消费信号（此前只有通知 ACTION_CANCEL 一条路径，弹层取消会静默无效）
        lifecycleScope.launch {
            LongTaskKernel.cancelSignals.collect { id ->
                if (id == taskId) cancelBackup()
            }
        }
    }

    override fun startForegroundNotification() {
        startForegroundCompat(NotificationId.BackupService, buildNotification(getString(R.string.backup)))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_BACKUP -> runBackup(intent)
            ACTION_RESTORE -> runRestore(intent)
            ACTION_CANCEL -> cancelBackup()
        }
        return START_NOT_STICKY
    }

    private fun runBackup(intent: Intent) {
        val path = intent.getStringExtra(EXTRA_PATH)
        val requestedCloud = intent.getBooleanExtra(EXTRA_CLOUD, true)
        val webdav = intent.getBooleanExtra(EXTRA_WEBDAV, false)
        // B7：未配置目标云存储 ⇒ 降级纯本地（见 resolveBackupCloudPlan），不允许因云未配置让本地备份失败
        val targetType = if (webdav) CloudStorageType.WEBDAV else AppCloudStorage.type
        val plan = resolveBackupCloudPlan(
            uploadCloud = requestedCloud,
            webDavFallback = webdav,
            storageType = targetType,
            webDavConfigured = AppCloudStorage.isConfiguredFor(CloudStorageType.WEBDAV),
            s3Configured = AppCloudStorage.isConfiguredFor(CloudStorageType.S3)
        )
        cancellable = true
        stageProgress = NotificationBehavior.ProgressState()
        val retryBackup = backupRetryIntent(path, requestedCloud, webdav)
        val id = LongTaskKernel.start(
            getString(R.string.backup),
            cancellable = true,
            key = TASK_TITLE_BACKUP
        )
        taskId = id
        job?.cancel()
        job = lifecycleScope.launch {
            try {
                LongTaskKernel.update(id) { it.copy(stage = getString(R.string.backup_stage_collect), indeterminate = true) }
                Backup.backupLocked(this@BackupService, path, plan.uploadCloud, webdav) { stage, done, total ->
                    onBackupStage(id, stage, done, total)
                }
                AppLog.put("BackupDiag 服务内备份完成: cloud=${plan.uploadCloud} degraded=${plan.degradedToLocal}")
                val doneText = if (plan.degradedToLocal) {
                    getString(R.string.backup_success_local_only)
                } else {
                    getString(R.string.backup_success)
                }
                toastOnUi(doneText)
                // R29.4 完成收敛：同 id 原地更新为结果态，点击回到备份页
                postResultNotification(
                    title = getString(R.string.backup),
                    text = doneText,
                )
            } catch (e: CancellationException) {
                // 用户主动取消：保留旧备份，不当作失败
                AppLog.put("BackupDiag 备份已取消（保留既有备份）")
                throw e
            } catch (e: S3CapacityFullException) {
                // S3 容量满：不能再弹页面级对话框（服务可脱离页面），改为通知里给「改用 WebDAV 重试」动作，
                // 语义仍是「由用户决定」，不静默改路
                AppLog.put("BackupDiag S3 容量不足，已提供 WebDAV 重试入口", e)
                toastOnUi(
                    getString(
                        R.string.backup_fail,
                        localizedBackupFailureReason(e.localizedMessage, getString(R.string.backup_fail_generic))
                    )
                )
                notifyWebDavFallback(path)
            } catch (e: Throwable) {
                AppLog.put("BackupDiag 服务内备份失败: ${e.localizedMessage}", e)
                val message = getString(
                    R.string.backup_fail,
                    localizedBackupFailureReason(e.localizedMessage, getString(R.string.backup_fail_generic))
                )
                toastOnUi(message)
                // R29.4 失败可追踪：带错误码 + 原参数「重试」动作
                postFailureNotification(
                    title = getString(R.string.backup),
                    message = message,
                    notice = NotificationBehavior.backupFailure(),
                    retry = retryBackup,
                )
            } finally {
                LongTaskKernel.finish(id)
                taskId = null
                stopSelf()
            }
        }
    }

    /** S3 满后的「改用 WebDAV 重试」通知（点击 = 以 WebDAV 方式重跑同一备份） */
    private fun notifyWebDavFallback(path: String?) {
        val retry = servicePendingIntent<BackupService>(
            ACTION_BACKUP, NotificationId.BackupServiceFallback
        ) {
            putExtra(EXTRA_PATH, path)
            putExtra(EXTRA_CLOUD, true)
            putExtra(EXTRA_WEBDAV, true)
        }
        val notification = NotificationCompat.Builder(this, AppConst.channelIdBackup)
            .setSmallIcon(R.drawable.ic_save)
            .setContentTitle(getString(R.string.backup_restore))
            .setContentText(
                NotificationBehavior.withErrorCode(
                    getString(R.string.backup_stage_upload),
                    NotificationBehavior.backupFailure().errorCode
                )
            )
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setGroup(groupKey)
            .addAction(R.drawable.ic_save, getString(R.string.backup), retry)
            .build()
        notificationManager.notify(NotificationId.BackupServiceFallback, notification)
    }

    private fun onBackupStage(id: String, stage: Backup.Stage, done: Int, total: Int) {
        val text = when (stage) {
            Backup.Stage.COLLECT -> getString(R.string.backup_stage_collect)
            Backup.Stage.WRITE -> getString(R.string.backup_stage_write, done, total)
            Backup.Stage.PACK -> getString(R.string.backup_stage_pack)
            Backup.Stage.UPLOAD -> getString(R.string.backup_stage_upload)
        }
        LongTaskKernel.update(id) {
            it.copy(
                stage = text,
                step = done,
                stepCount = total,
                indeterminate = stage != Backup.Stage.WRITE
            )
        }
        // R29.4 进度节流：写入阶段按 ≥1%/≥1s 更新通知；阶段切换重置状态保证下次立即可见
        val writePct = if (stage == Backup.Stage.WRITE) {
            if (total > 0) (done * 100 / total).coerceIn(0, 100) else 0
        } else {
            null
        }
        val emit = if (stage == Backup.Stage.WRITE) {
            val decision = NotificationBehavior.progressDecision(
                stageProgress,
                writePct ?: 0,
                SystemClock.elapsedRealtime(),
                done = total > 0 && done >= total
            )
            if (decision.emit) stageProgress = decision.state
            decision.emit
        } else {
            stageProgress = NotificationBehavior.ProgressState()
            true
        }
        if (!emit) return
        // 通知与页面同源：文案直接取 LongTaskKernel 的 stage 文案；R25.8 写入阶段给确定进度可朗读
        notificationManager.notify(
            NotificationId.BackupService,
            buildNotification(text.ifBlank { getString(R.string.backup) }, writePct)
        )
    }

    private fun runRestore(intent: Intent) {
        val uri = intent.getStringExtra(EXTRA_URI)?.let(Uri::parse) ?: run {
            stopSelf()
            return
        }
        // 恢复不可取消：登记为不可取消任务，页面在旋转/重建后仍能重新找到并显示「请勿退出」
        cancellable = false
        val id = LongTaskKernel.start(
            getString(R.string.restore),
            cancellable = false,
            key = TASK_TITLE_RESTORE
        )
        LongTaskKernel.update(id) {
            it.copy(stage = getString(R.string.restore_do_not_exit), indeterminate = true)
        }
        job?.cancel()
        job = lifecycleScope.launch {
            try {
                notificationManager.notify(
                    NotificationId.BackupService,
                    buildNotification(getString(R.string.restore_do_not_exit))
                )
                Restore.restore(this@BackupService, uri)
                AppLog.put("BackupDiag 服务内恢复完成")
                postResultNotification(
                    title = getString(R.string.restore),
                    text = getString(R.string.restore_success),
                )
            } catch (e: Throwable) {
                AppLog.put("BackupDiag 服务内恢复失败: ${e.localizedMessage}", e)
                val message = getString(
                    R.string.backup_fail,
                    localizedBackupFailureReason(e.localizedMessage, getString(R.string.backup_fail_generic))
                )
                postFailureNotification(
                    title = getString(R.string.restore),
                    message = message,
                    notice = NotificationBehavior.restoreFailure(),
                    retry = restoreRetryIntent(uri),
                )
            } finally {
                LongTaskKernel.finish(id)
                stopSelf()
            }
        }
    }

    private fun cancelBackup() {
        if (!cancellable) return
        job?.cancel()
        job = null
    }

    /**
     * @param progressPct 写入阶段百分比（0–100，供 TalkBack 朗读「x%」）；null = 不确定进度
     */
    private fun buildNotification(text: String, progressPct: Int? = null) =
        NotificationCompat.Builder(this, AppConst.channelIdBackup)
            .setSmallIcon(R.drawable.ic_save)
            .setContentTitle(getString(R.string.backup_restore))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (progressPct != null) {
                    setProgress(100, progressPct.coerceIn(0, 100), false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .apply {
                if (cancellable) {
                    addAction(
                        R.drawable.ic_stop_black_24dp,
                        getString(R.string.cancel),
                        servicePendingIntent<BackupService>(ACTION_CANCEL, NotificationId.BackupService) {}
                    )
                }
            }
            .build()

    // region R29.4 通知行为规范（完成收敛 / 失败带码重试 / 点击落地）

    /**
     * 结果态通知：先 detach 前台通知再以同 id 更新为可点击结果态。
     * 原因：直接 `stopSelf()` 会连带移除前台通知，用户看不到结果；detach 后同 id 覆盖即满足「单任务单通知」。
     */
    private fun postResultNotification(title: String, text: String) {
        NotificationPermissionPrompt.markPendingIfNeeded(this)
        detachForeground()
        val notification = NotificationCompat.Builder(this, AppConst.channelIdBackup)
            .setSmallIcon(R.drawable.ic_save)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setGroup(groupKey)
            .setContentIntent(backupContentIntent())
            .build()
        notificationManager.notify(NotificationId.BackupService, notification)
    }

    /** 失败通知：正文含错误码 + 「重试」动作（原参数重跑）+ 点击回到备份页。 */
    private fun postFailureNotification(
        title: String,
        message: String,
        notice: NotificationBehavior.FailureNotice,
        retry: PendingIntent?,
    ) {
        NotificationPermissionPrompt.markPendingIfNeeded(this)
        detachForeground()
        val text = NotificationBehavior.withErrorCode(message, notice.errorCode)
        val notification = NotificationCompat.Builder(this, AppConst.channelIdBackup)
            .setSmallIcon(R.drawable.ic_save)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setGroup(groupKey)
            .setContentIntent(backupContentIntent())
            .apply {
                if (notice.retryable && retry != null) {
                    addAction(R.drawable.ic_refresh_black_24dp, getString(R.string.retry), retry)
                }
            }
            .build()
        notificationManager.notify(NotificationId.BackupService, notification)
    }

    private fun detachForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(false)
        }
    }

    /** 点击结果/失败通知回到备份页（ConfigActivity 的 BACKUP_CONFIG 子页）。 */
    private fun backupContentIntent(): PendingIntent {
        val intent = Intent(this, ConfigActivity::class.java).apply {
            putExtra("configTag", ConfigTag.BACKUP_CONFIG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            this,
            NotificationId.BackupService,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun backupRetryIntent(
        path: String?,
        uploadCloud: Boolean,
        webdav: Boolean,
    ): PendingIntent? = servicePendingIntent<BackupService>(ACTION_BACKUP, NotificationId.BackupService) {
        putExtra(EXTRA_PATH, path)
        putExtra(EXTRA_CLOUD, uploadCloud)
        putExtra(EXTRA_WEBDAV, webdav)
    }

    private fun restoreRetryIntent(uri: Uri): PendingIntent? =
        servicePendingIntent<BackupService>(ACTION_RESTORE, NotificationId.BackupService) {
            putExtra(EXTRA_URI, uri.toString())
        }

    // endregion
}

package io.legado.app.help.notification

import io.legado.app.help.error.AppError

/**
 * R29.4 通知行为规范（纯函数，供下载 / 备份 / 订阅 / 自动任务共用）。
 *
 * 规则来源：r29-notification-governance.md §2.3
 * - 单任务单通知：同 id 更新（由调用方保证 id 稳定，本类只负责节流与分组）；
 * - 进度节流：进度变化 ≥1% 或距上次 ≥1s 才发，完成态恒发；
 * - 完成收敛：调用方按产物类型给「安装 / 打开」动作；
 * - 失败可追踪：错误码走 [AppError] 单源决定是否可重试；
 * - 分组：同类通知同 groupKey。
 */
object NotificationBehavior {

    const val PROGRESS_MIN_DELTA_PCT = 1
    const val PROGRESS_MIN_INTERVAL_MS = 1_000L

    /** 单个任务的进度节流状态（只保留上次发送的进度与时间）。 */
    data class ProgressState(
        val lastPct: Int = -1,
        val lastAtMs: Long = 0L,
    )

    /** 节流决策：state 仅在 emit=true 时变化，调用方失败/删除时清空即可。 */
    data class ProgressDecision(
        val emit: Boolean,
        val state: ProgressState,
    )

    /** 失败通知模型：错误码 + 是否给「重试」动作。 */
    data class FailureNotice(
        val errorCode: String,
        val retryable: Boolean,
    )

    /**
     * 进度节流决策。
     *
     * @param prev 上次发送状态（首次传入默认值）
     * @param pct 当前进度（0-100，越界钳制）
     * @param nowMs 单调时钟毫秒（调用方用 elapsedRealtime，避免系统时间跳变）
     * @param done 终态（100%）恒发，保证完成收敛不被节流吞掉
     */
    fun progressDecision(
        prev: ProgressState,
        pct: Int,
        nowMs: Long,
        done: Boolean = false,
    ): ProgressDecision {
        val clamped = pct.coerceIn(0, 100)
        if (done || prev.lastPct < 0) {
            return ProgressDecision(true, ProgressState(clamped, nowMs))
        }
        val delta = clamped - prev.lastPct
        val elapsed = nowMs - prev.lastAtMs
        val emit = delta >= PROGRESS_MIN_DELTA_PCT || elapsed >= PROGRESS_MIN_INTERVAL_MS
        return if (emit) {
            ProgressDecision(true, ProgressState(clamped, nowMs))
        } else {
            ProgressDecision(false, prev)
        }
    }

    /** 同类通知同 groupKey（按场景分，避免订阅汇总把下载任务折叠走）。 */
    fun groupKey(packageName: String, category: NotificationCategory): String =
        "$packageName.notify.${category.id}"

    /** 下载失败通知：错误码与可重试性统一取 [AppError.fromDownloadCode] 单源。 */
    fun downloadFailure(errorCode: String?): FailureNotice {
        val error = AppError.fromDownloadCode(errorCode)
        return FailureNotice(error.code.ifBlank { "UNKNOWN" }, error.retryable)
    }

    /** 备份失败（服务可脱离页面）：错误码/可重试性取 [AppError.fromBackupCode] 单源（R30.9）。 */
    fun backupFailure(): FailureNotice =
        AppError.fromBackupCode("BACKUP_FAILED").let { FailureNotice(it.code, it.retryable) }

    /** 恢复失败：恢复不可取消，但失败后可重新发起恢复。 */
    fun restoreFailure(): FailureNotice =
        AppError.fromBackupCode("RESTORE_FAILED").let { FailureNotice(it.code, it.retryable) }

    /** 失败正文：可读文案 + 错误码（ASCII 括号，不引入硬编码文案）。 */
    fun withErrorCode(message: String, code: String): String = "$message ($code)"
}

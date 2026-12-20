package io.legado.app.help.accessibility

import io.legado.app.help.notification.NotificationBehavior

/**
 * R25.8 TalkBack 播报节流（纯函数）：
 * - Toast 播报：同文案在 [TOAST_THROTTLE_MS] 内不重复播，避免连点刷屏；
 * - 进度播报：复用 R21 口径（≥1% 或 ≥1s，完成态恒发）。
 */
object A11yAnnouncement {

    /** Toast 同文案最短播报间隔（毫秒）。 */
    const val TOAST_THROTTLE_MS = 1_000L

    data class ToastState(
        val lastMessage: String = "",
        val lastAtMs: Long = 0L,
    )

    /** 返回 `Pair(是否播报, 新状态)`；仅 emit=true 时调用方应更新状态。 */
    fun toastDecision(prev: ToastState, message: String, nowMs: Long): Pair<Boolean, ToastState> {
        if (message.isBlank()) return false to prev
        val suppressed = message == prev.lastMessage && nowMs - prev.lastAtMs < TOAST_THROTTLE_MS
        return if (suppressed) {
            false to prev
        } else {
            true to ToastState(message, nowMs)
        }
    }

    /** 进度播报决策：与下载/备份通知同一节流口径，避免 TalkBack 逐帧朗读。 */
    fun progressDecision(
        prev: NotificationBehavior.ProgressState,
        pct: Int,
        nowMs: Long,
        done: Boolean = false,
    ): NotificationBehavior.ProgressDecision =
        NotificationBehavior.progressDecision(prev, pct, nowMs, done)
}

package io.legado.app.help.notification

import android.content.Context
import android.os.Build
import io.legado.app.help.config.AppConfig
import io.legado.app.service.kernel.AppSettingsKernel

/**
 * R29.6 首次通知权限引导（Android 13+ POST_NOTIFICATIONS）。
 *
 * 口径（r29 §五）：不在启动时弹，只在**第一次真正要产生通知**时提示；
 * 产生通知的调用方多在 Service / Worker（无 Activity 可弹窗），故这里只置位「待请求」标记，
 * 由 [io.legado.app.ui.main.MainActivity] 回到前台时消费并弹一次系统权限请求。
 * 用户拒绝后不再重复弹，改由「通知与提醒」设置页显示「系统已禁止」并给系统设置跳转。
 */
object NotificationPermissionPrompt {

    /** 纯函数：是否需要在首次通知时发起权限引导（仅 API 33+ 且未授权且从未问过）。 */
    fun shouldPromptOnFirstNotification(
        sdkInt: Int,
        granted: Boolean,
        alreadyPrompted: Boolean,
    ): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !alreadyPrompted

    /**
     * 通知发送前置钩子：满足首次条件时置位待请求标记（不直接弹窗）。
     *
     * @return true = 本次置位了待请求（调用方无需分支处理，仅便于测试/日志）
     */
    fun markPendingIfNeeded(context: Context): Boolean {
        val granted = NotificationChannelSettings.areNotificationsEnabled(context)
        if (!shouldPromptOnFirstNotification(
                Build.VERSION.SDK_INT,
                granted,
                AppConfig.notifyPermissionPromptAsked
            )
        ) {
            return false
        }
        AppSettingsKernel.notifyPermissionPromptMarkAsked()
        return true
    }

    /** 前台消费：有待请求标记时清标记并返回 true，由 Activity 决定是否弹系统权限框。 */
    fun consumePending(): Boolean = AppSettingsKernel.notifyPermissionPromptConsume()
}

package io.legado.app.help.notification

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * R29.2 通知系统状态读取与系统设置跳转（只读/跳转，不做应用内开关判断）。
 *
 * 应用内开关在 `AppConfig.notify*Enabled`；系统渠道/应用通知关闭由这里探测并在设置页提示
 * 「系统已禁止」。跳转统一走 `ACTION_CHANNEL_NOTIFICATION_SETTINGS`（API 26+），低版本退化到应用详情页。
 */
object NotificationChannelSettings {

    /** 应用级通知总开关（系统层）：Android 13 未授权 POST_NOTIFICATIONS 时也为 false。 */
    fun areNotificationsEnabled(context: Context): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(true)

    /** 单个系统渠道是否可用（`IMPORTANCE_NONE` = 用户或系统已关闭）。 */
    fun isChannelEnabled(context: Context, channelId: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
                ?: return@runCatching true
            val channel = manager.getNotificationChannel(channelId)
                ?: return@runCatching true
            channel.importance != NotificationManager.IMPORTANCE_NONE
        }.getOrDefault(true)
    }

    /** 场景在系统层是否全部可用（应用总开关 + 该场景所有渠道）。 */
    fun isCategorySystemEnabled(context: Context, category: NotificationCategory): Boolean =
        areNotificationsEnabled(context) && category.channelIds.all { isChannelEnabled(context, it) }

    /** 跳到某场景主渠道的系统设置（多渠道场景取第一个渠道）。 */
    fun openChannelSettings(context: Context, category: NotificationCategory) {
        val channelId = category.channelIds.firstOrNull() ?: return
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** 跳到应用级通知设置（权限未授予时引导用）。 */
    fun openAppNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.packageName, null))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

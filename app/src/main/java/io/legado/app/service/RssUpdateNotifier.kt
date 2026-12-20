package io.legado.app.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.NotificationId
import io.legado.app.help.notification.NotificationBehavior
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.help.notification.NotificationChannelSettings
import io.legado.app.help.notification.NotificationPermissionPrompt
import io.legado.app.receiver.NotificationActionReceiver
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.rss.article.RssSortActivity

/**
 * R24.7 订阅新内容汇总通知（渠道使用 R29.1 的 `channel_rss_update`，禁止自建渠道 ID）。
 *
 * 一条汇总（"N 个订阅有 M 篇新内容"）；点击落地：单源通知直达该源文章列表（R29.6），
 * 多源汇总落到订阅页；通知内提供「静默 1 小时」动作（仅订阅提醒，R29.6）。
 * 系统通知被关闭/渠道被禁时返回 false，由调用方决定不去重记账。
 */
object RssUpdateNotifier {

    fun notifySummary(
        context: Context,
        sourceCount: Int,
        newCount: Int,
        sourceUrl: String? = null,
    ): Boolean {
        if (sourceCount <= 0 || newCount <= 0) return false
        // R29.6：首次真正产生通知时才置位权限引导（下次回前台请求一次）
        NotificationPermissionPrompt.markPendingIfNeeded(context)
        if (!NotificationChannelSettings.areNotificationsEnabled(context)) return false
        if (!NotificationChannelSettings.isChannelEnabled(context, AppConst.channelIdRssUpdate)) return false
        val text = context.getString(R.string.notification_rss_update_summary, sourceCount, newCount)
        val clickIntent = if (!sourceUrl.isNullOrBlank()) {
            // 单源：直达该源文章列表
            Intent(context, RssSortActivity::class.java).apply {
                putExtra("sortUrl", null as String?)
                putExtra("sourceUrl", sourceUrl)
                putExtra("key", null as String?)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
        } else {
            // 多源汇总：落到订阅页
            MainActivity.rssIntent(context)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationId.RssUpdateSummary,
            clickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // R29.6：通知内「静默 1 小时」（仅订阅提醒）
        val silenceIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_RSS_SILENCE_1H
        }
        val silencePending = PendingIntent.getBroadcast(
            context,
            NotificationId.RssUpdateSummary + 1,
            silenceIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, AppConst.channelIdRssUpdate)
            .setSmallIcon(R.drawable.ic_network_check)
            .setContentTitle(context.getString(R.string.notification_channel_rss_update))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_stop_black_24dp,
                context.getString(R.string.notification_action_silence_1h),
                silencePending
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setGroup(NotificationBehavior.groupKey(context.packageName, NotificationCategory.RSS_UPDATE))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        return kotlin.runCatching {
            NotificationManagerCompat.from(context).notify(NotificationId.RssUpdateSummary, notification)
            true
        }.getOrDefault(false)
    }
}

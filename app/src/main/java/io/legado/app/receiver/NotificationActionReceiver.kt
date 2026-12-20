package io.legado.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import io.legado.app.constant.AppLog
import io.legado.app.constant.NotificationId
import io.legado.app.service.kernel.AppSettingsKernel

/**
 * R29.6 通知内快捷动作接收器（仅「静默 1 小时」，仅订阅提醒）。
 *
 * 通过通知 Action 的广播 PendingIntent 触发：写入静默截止时间（仅影响订阅提醒）
 * 并撤掉当前含该 Action 的汇总通知；其它场景通知不受影响。
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_RSS_SILENCE_1H) {
            AppSettingsKernel.rssNotifySilenceSave(System.currentTimeMillis() + SILENCE_DURATION_MS)
            runCatching { NotificationManagerCompat.from(context).cancel(NotificationId.RssUpdateSummary) }
            AppLog.put("RSS update notification silenced for 1h")
        }
    }

    companion object {
        const val ACTION_RSS_SILENCE_1H = "io.legado.app.action.rss_silence_1h"
        const val SILENCE_DURATION_MS = 60L * 60 * 1000
    }
}

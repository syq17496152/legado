package io.legado.app.help.notification

import io.legado.app.constant.AppConst
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig

/**
 * R29.2 通知分场景模型（按用户场景命名，界面不出现"渠道"概念）。
 *
 * 每个场景 = 一个应用内偏好开关（默认开）+ 一个/多个系统渠道（R29.1 已注册，禁止各专题私建渠道 ID）。
 * 场景关闭只停通知，不影响任务执行；系统层渠道被关闭由设置页展示「系统已禁止」并给跳转。
 */
enum class NotificationCategory(
    val id: String,
    val prefKey: String,
    val channelIds: List<String>,
) {
    DOWNLOAD_UPDATE(
        "download_update",
        PreferKey.notifyDownloadUpdateEnabled,
        listOf(AppConst.channelIdDownload),
    ),
    RSS_UPDATE(
        "rss_update",
        PreferKey.notifyRssUpdateEnabled,
        listOf(AppConst.channelIdRssUpdate),
    ),
    BACKUP(
        "backup",
        PreferKey.notifyBackupEnabled,
        listOf(AppConst.channelIdBackup),
    ),
    AUTO_TASK(
        "auto_task",
        PreferKey.notifyAutoTaskEnabled,
        listOf(AppConst.channelIdAutoTask),
    ),
    READ_ALOUD_CAST(
        "read_aloud_cast",
        PreferKey.notifyReadAloudCastEnabled,
        listOf(AppConst.channelIdReadAloud, AppConst.channelIdCast),
    );

    companion object {
        fun fromId(id: String): NotificationCategory? = entries.firstOrNull { it.id == id }
    }
}

/** 读取场景的应用内开关（UI/服务共用单源；写入统一走 AppSettingsKernel.notificationCategorySave）。 */
fun NotificationCategory.isEnabledInApp(): Boolean = when (this) {
    NotificationCategory.DOWNLOAD_UPDATE -> AppConfig.notifyDownloadUpdateEnabled
    NotificationCategory.RSS_UPDATE -> AppConfig.notifyRssUpdateEnabled
    NotificationCategory.BACKUP -> AppConfig.notifyBackupEnabled
    NotificationCategory.AUTO_TASK -> AppConfig.notifyAutoTaskEnabled
    NotificationCategory.READ_ALOUD_CAST -> AppConfig.notifyReadAloudCastEnabled
}

/**
 * R29.2 通知门控纯函数：应用开关 + 免打扰（**仅**订阅提醒受免打扰影响）。
 */
object NotificationGate {

    /** 场景级门控：开关关闭不发；免打扰只屏蔽 [NotificationCategory.RSS_UPDATE]。 */
    fun shouldNotify(
        categoryEnabled: Boolean,
        inDnd: Boolean,
        category: NotificationCategory,
    ): Boolean = categoryEnabled && !(category == NotificationCategory.RSS_UPDATE && inDnd)

    /** R29.6 通知内「静默 1 小时」：仅订阅提醒受静默截止时间影响，其余场景不受影响。 */
    fun isSilenced(
        category: NotificationCategory,
        silentUntilMs: Long,
        nowMs: Long,
    ): Boolean = category == NotificationCategory.RSS_UPDATE && silentUntilMs > nowMs

    /** 结合当前分钟与免打扰窗口的便捷入口（供后台刷新/通知发送前调用）。 */
    fun shouldNotifyNow(
        category: NotificationCategory,
        categoryEnabled: Boolean,
        nowMinuteOfDay: Int,
        dnd: DndWindow,
        silentUntilMs: Long = 0L,
        nowMs: Long = 0L,
    ): Boolean = shouldNotify(categoryEnabled, dnd.contains(nowMinuteOfDay), category) &&
        !isSilenced(category, silentUntilMs, nowMs)
}

package io.legado.app.constant

/**
 * 通知ID不能重复,统一规划通知ID
 */
@Suppress("ConstPropertyName")
object NotificationId {

    const val ReadAloudService = 101
    const val AudioPlayService = 102
    const val CacheBookService = 103
    const val ExportBookService = 104
    const val WebService = 105
    const val DownloadService = 106
    const val CheckSourceService = 107
    const val CheckRssSourceService = 110
    const val VideoPlayService = 108
    // F-P1-1 自动任务通知 ID
    const val AutoTaskService = 109
    const val AiTaskService = 112
    const val PublicWebRelayService = 113
    // add-dlna-cast：投屏会话前台服务通知
    const val DlnaCastService = 114
    const val WebDavTask = 111
    // video-cache-and-multiep：书源视频缓存前台服务
    const val VideoCacheService = 115

    // R23.5：备份/恢复前台服务
    const val BackupService = 116

    /** S3 容量满后的「改用 WebDAV 重试」通知 */
    const val BackupServiceFallback = 117

    /** R30.3 定时体检结果汇总通知 */
    const val QualityAutoCheck = 118

    /** R24.7 订阅新内容汇总通知 */
    const val RssUpdateSummary = 119
    const val AutoTaskBookUpdateBase = 20000
    const val AutoTaskNotifyBase = 21000
    const val Download = 10000
    const val ExportBook = 201
    const val AudioCache = 202

}
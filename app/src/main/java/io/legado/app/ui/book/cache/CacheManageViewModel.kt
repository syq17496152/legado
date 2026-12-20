package io.legado.app.ui.book.cache

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.service.kernel.StorageCleanupPolicy
import io.legado.app.service.kernel.StorageKernel
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.Dispatchers.IO
import java.util.Locale
import kotlin.math.max

data class CacheStorageDetail(
    val nameRes: Int,
    val bytes: Long,
    val deletePaths: List<String>,
    /** F6/4.8：WebView 数据删除后需重启应用才能完全生效（webview 进程运行中会重建目录） */
    val needRestart: Boolean = false,
    /** R24：分项标识（books/video/audio/webview/tts/image/downloads/tmp），清理时回传给 [StorageKernel] */
    val id: String = ""
)

/**
 * 缓存 / 存储管理页 ViewModel。
 *
 * R24.1 起统计与删除全部上收到 [StorageKernel]（G-22：业务只在内核），本类只做
 * 「Coroutine 调度 + 领域对象 → UI 展示字段」的薄封装；8 类分项（书籍/视频/音频/WebView/
 * TTS/图片/下载文件/备份与导入 tmp）与 dry-run/配额策略均以内核为单一数据源。
 */
class CacheManageViewModel(application: Application) : BaseViewModel(application) {

    /** 构建 8 类存储分项统计（目录级），供缓存管理页与存储管理页共用。 */
    fun buildStorageBreakdown(): Coroutine<List<CacheStorageDetail>> {
        return execute(context = IO) {
            StorageKernel.breakdown().map { it.toDetail() }
        }
    }

    /** R24.3：清理前 dry-run 预估（只统计不删除）。 */
    fun planClear(regenerableOnly: Boolean = true): Coroutine<StorageKernel.CleanPlan> {
        return execute(context = IO) {
            StorageKernel.planClear(regenerableOnly)
        }
    }

    /** R24.1：单类清理（含保护护栏），返回结构化结果（cleared/skipped/freedBytes/needRestart）。 */
    fun clearCategory(categoryId: String): Coroutine<StorageKernel.ClearResult> {
        return execute(context = IO) {
            StorageKernel.clearCategory(categoryId)
        }
    }

    /** R24.3：一键清理（仅"可再生成"类别）。 */
    fun clearRegenerable(): Coroutine<StorageKernel.ClearResult> {
        return execute(context = IO) {
            StorageKernel.clearRegenerable()
        }
    }

    /**
     * 兼容旧调用：单分项清理，true = 已清理（false = 被保护跳过或未知分项）。
     *
     * 新调用方优先用 [clearCategory] 以拿到跳过原因与释放字节；本方法保留给缓存管理页快速清理。
     */
    fun deleteStorageTarget(detail: CacheStorageDetail): Coroutine<Boolean> {
        return execute(context = IO) {
            if (detail.id.isBlank()) return@execute false
            StorageKernel.clearCategory(detail.id).skipped.isEmpty()
        }.onError {
            kotlin.runCatching {
                io.legado.app.constant.AppLog.putDebugWithTag(
                    io.legado.app.constant.AppLog.TAG_CACHE_STATS,
                    "分项删除失败 target=${detail.nameRes}",
                    it,
                    io.legado.app.constant.AppLog.Level.ERROR
                )
            }
        }
    }
}

/** R24：分项标识 → 展示名称资源。 */
internal fun storageCategoryNameRes(id: String): Int = when (id) {
    StorageCleanupPolicy.CATEGORY_BOOKS -> R.string.cache_stats_books
    StorageCleanupPolicy.CATEGORY_VIDEO -> R.string.cache_stats_video
    StorageCleanupPolicy.CATEGORY_AUDIO -> R.string.cache_stats_audio
    StorageCleanupPolicy.CATEGORY_WEBVIEW -> R.string.cache_stats_webview
    StorageCleanupPolicy.CATEGORY_TTS -> R.string.cache_stats_tts
    StorageCleanupPolicy.CATEGORY_IMAGE -> R.string.cache_stats_image
    StorageCleanupPolicy.CATEGORY_DOWNLOADS -> R.string.cache_stats_downloads
    StorageCleanupPolicy.CATEGORY_TMP -> R.string.cache_stats_tmp
    else -> R.string.storage_manage
}

/** R24：内核跳过原因码 → 可读原因文案资源（禁止仅 toast「删除失败」）。 */
internal fun storageSkipReasonRes(reason: String): Int = when (reason) {
    StorageKernel.SKIP_VIDEO_PLAYING -> R.string.cache_stats_video_playing
    StorageKernel.SKIP_AUDIO_BUSY -> R.string.storage_skip_audio_busy
    StorageKernel.SKIP_READ_ALOUD_RUNNING -> R.string.storage_skip_read_aloud
    StorageKernel.SKIP_DOWNLOAD_RUNNING -> R.string.storage_skip_download
    StorageKernel.SKIP_BACKUP_RUNNING -> R.string.storage_skip_backup
    else -> R.string.delete_fail
}

private fun StorageKernel.StorageCategory.toDetail(): CacheStorageDetail =
    CacheStorageDetail(
        nameRes = storageCategoryNameRes(id),
        bytes = bytes,
        deletePaths = paths,
        needRestart = needRestart,
        id = id,
    )

internal fun directorySize(file: java.io.File): Long {
    if (!file.exists()) return 0L
    if (file.isFile) return max(0L, file.length())
    return kotlin.runCatching {
        file.listFiles()?.sumOf { directorySize(it) } ?: 0L
    }.getOrDefault(0L)
}

internal fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.getDefault(), "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.getDefault(), "%.2f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.getDefault(), "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

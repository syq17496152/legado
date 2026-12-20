package io.legado.app.service.kernel

import kotlin.math.max

/**
 * R24 存储治理纯策略（无 Android 依赖，便于 JVM 单测）。
 *
 * 痛点：存储分项（书籍/视频/音频/WebView/TTS/图片/下载/临时）的计算与清理散落在
 * ViewModel 与多个目录约定里；自动清理若直接写死阈值，既不可测也无法"默认关=零回归"。
 * 因此把「类别清单 / 配额阈值 / 过期与超配额选择 / 半成品文件判定 / 长任务阈值」全部收口为
 * 纯函数，[StorageKernel] 只负责按选择结果做 IO 删除。
 */
object StorageCleanupPolicy {

    const val BYTES_PER_MB = 1024L * 1024L
    const val MS_PER_HOUR = 60L * 60L * 1000L
    const val MS_PER_DAY = 24L * MS_PER_HOUR

    /** 书籍正文缓存上限默认值（MB）：0 = 默认关闭（保守策略） */
    const val DEFAULT_BOOK_CACHE_QUOTA_MB = 0
    const val DEFAULT_TTS_QUOTA_MB = 200
    const val DEFAULT_TTS_MAX_AGE_DAYS = 7
    const val DEFAULT_FAILED_DOWNLOAD_MAX_AGE_DAYS = 7
    const val DEFAULT_TMP_MAX_AGE_HOURS = 24

    /** 清理耗时达到该阈值即接入 LongTaskKernel（R21.7 / R24.4） */
    const val LONG_TASK_THRESHOLD_MS = 3_000L

    /** 自动清理启动期节流：两次自动清理至少间隔 24h */
    const val AUTO_CLEAN_MIN_INTERVAL_MS = MS_PER_DAY

    const val CATEGORY_BOOKS = "books"
    const val CATEGORY_VIDEO = "video"
    const val CATEGORY_AUDIO = "audio"
    const val CATEGORY_WEBVIEW = "webview"
    const val CATEGORY_TTS = "tts"
    const val CATEGORY_IMAGE = "image"
    const val CATEGORY_DOWNLOADS = "downloads"
    const val CATEGORY_TMP = "tmp"

    /** 8 类存储分项（顺序即展示顺序） */
    val CATEGORY_ORDER: List<String> = listOf(
        CATEGORY_BOOKS,
        CATEGORY_VIDEO,
        CATEGORY_AUDIO,
        CATEGORY_WEBVIEW,
        CATEGORY_TTS,
        CATEGORY_IMAGE,
        CATEGORY_DOWNLOADS,
        CATEGORY_TMP,
    )

    /**
     * 「可再生成」类别：一键清理只动这些。
     *
     * `downloads` 不在此列：其中是用户已完成的下载产物（视频/更新包），不属于可再生成缓存；
     * 备份 zip / 用户导入文件亦不在任何清理目录内（保护白名单）。
     */
    val REGENERABLE_CATEGORIES: Set<String> = setOf(
        CATEGORY_BOOKS,
        CATEGORY_VIDEO,
        CATEGORY_AUDIO,
        CATEGORY_WEBVIEW,
        CATEGORY_TTS,
        CATEGORY_IMAGE,
        CATEGORY_TMP,
    )

    /** 自动清理配额配置（纯值对象，供 [StorageKernel] 从偏好构造） */
    data class QuotaConfig(
        val enabled: Boolean = false,
        /** 书籍正文缓存上限（字节）；0 = 关闭 */
        val bookCacheQuotaBytes: Long = DEFAULT_BOOK_CACHE_QUOTA_MB * BYTES_PER_MB,
        /** TTS 配额（字节）；0 = 关闭 */
        val ttsQuotaBytes: Long = DEFAULT_TTS_QUOTA_MB * BYTES_PER_MB,
        /** TTS 最大保留时长；0 = 关闭 */
        val ttsMaxAgeMs: Long = DEFAULT_TTS_MAX_AGE_DAYS * MS_PER_DAY,
        /** 失败下载临时文件最大保留时长；0 = 关闭 */
        val failedDownloadMaxAgeMs: Long = DEFAULT_FAILED_DOWNLOAD_MAX_AGE_DAYS * MS_PER_DAY,
        /** 备份与导入临时文件最大保留时长；0 = 关闭 */
        val tmpMaxAgeMs: Long = DEFAULT_TMP_MAX_AGE_HOURS * MS_PER_HOUR,
    )

    /** 文件快照（只带策略计算所需字段，不暴露 java.io.File 便于纯测） */
    data class FileEntry(
        val name: String,
        val path: String,
        val size: Long,
        val lastModifiedMs: Long,
    )

    fun isRegenerable(categoryId: String): Boolean = categoryId in REGENERABLE_CATEGORIES

    /** 过期文件：`now - lastModified > maxAgeMs`；`maxAgeMs <= 0` 表示关闭该规则（返回空）。 */
    fun expiredByAge(files: List<FileEntry>, nowMs: Long, maxAgeMs: Long): List<FileEntry> {
        if (maxAgeMs <= 0L) return emptyList()
        return files.filter { nowMs - it.lastModifiedMs > maxAgeMs }
    }

    /**
     * 超配额选择：总大小超过 `maxBytes` 时按最旧优先选出待删文件，直到剩余 ≤ 上限。
     * `maxBytes <= 0` 表示不限制（返回空）。
     */
    fun overQuotaOldestFirst(files: List<FileEntry>, maxBytes: Long): List<FileEntry> {
        if (maxBytes <= 0L) return emptyList()
        val total = files.sumOf { max(0L, it.size) }
        if (total <= maxBytes) return emptyList()
        val result = ArrayList<FileEntry>()
        var remaining = total
        for (file in files.sortedBy { it.lastModifiedMs }) {
            if (remaining <= maxBytes) break
            val size = max(0L, file.size)
            result += file
            remaining -= size
        }
        return result
    }

    private val PART_SUFFIX = Regex("\\.part(\\d+)?$")

    /** 下载半成品/临时产物判定：`.part` / `.part.seg` / `.part<N>` / `.tmp`（大小写不敏感）。 */
    fun isIncompleteDownloadName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".tmp") ||
            lower.endsWith(".part.seg") ||
            PART_SUFFIX.containsMatchIn(lower)
    }

    /** 仅筛出下载目录中的半成品文件（失败/中断残留），不触碰已完成文件。 */
    fun filterIncompleteDownloads(files: List<FileEntry>): List<FileEntry> =
        files.filter { isIncompleteDownloadName(it.name) }

    /**
     * TTS 清理选择 = 过期文件 ∪ 超配额最旧文件（按路径去重，过期优先）。
     * 过期与配额任一关闭（0）时只按启用的那条规则计算。
     */
    fun selectTtsCleanup(
        files: List<FileEntry>,
        nowMs: Long,
        maxBytes: Long,
        maxAgeMs: Long,
    ): List<FileEntry> {
        val expired = expiredByAge(files, nowMs, maxAgeMs)
        val expiredPaths = expired.map { it.path }.toSet()
        val overQuota = overQuotaOldestFirst(files, maxBytes).filter { it.path !in expiredPaths }
        return expired + overQuota
    }

    /** 临时文件过期选择（默认 24h）。 */
    fun selectTmpCleanup(files: List<FileEntry>, nowMs: Long, maxAgeMs: Long): List<FileEntry> =
        expiredByAge(files, nowMs, maxAgeMs)

    /** 失败下载临时文件选择（默认 7 天；只看半成品文件）。 */
    fun selectFailedDownloads(files: List<FileEntry>, nowMs: Long, maxAgeMs: Long): List<FileEntry> =
        expiredByAge(filterIncompleteDownloads(files), nowMs, maxAgeMs)

    /** 书籍正文缓存超配额选择（默认关闭；开启后按最旧优先删除直到低于上限）。 */
    fun selectBookCacheCleanup(files: List<FileEntry>, maxBytes: Long): List<FileEntry> =
        overQuotaOldestFirst(files, maxBytes)

    /** 清理是否应接入 LongTaskKernel（>3s 才显示长任务进度，避免小清理闪一下）。 */
    fun shouldReportLongTask(elapsedMs: Long): Boolean = elapsedMs >= LONG_TASK_THRESHOLD_MS
}

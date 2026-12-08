package io.legado.app.help.cache

/**
 * W4-5.2（E2 / R-NS-22）：缓存三层预算与淘汰计划（纯逻辑，便于 JVM 单测）。
 *
 * 现状缺口：正文 `.nb` 与图片/音视频共处同一书目录且**无磁盘预算** ⇒ 图片膨胀会挤爆缓存目录；
 * 清理侧也没有「只淘汰可重建资源」的口径。本策略固定三档预算与淘汰范围：
 * - 正文（TEXT）**永不淘汰**：需要重新联网、且可能已下架，属不可重建数据；
 * - 图片（IMAGE）与音视频（AUDIO）按 **LRU 最旧优先**淘汰；
 * - 整本缓存的书（`Book.cachePinned`）整体豁免。
 *
 * 预算按堆档位给出（与 `MemoryPressure.isSmallHeap` 同口径）：小堆设备收紧图片/音视频额度，
 * 避免「缓存一多，阅读正文就 OOM」。
 */
object CacheTierPolicy {

    enum class Tier { TEXT, IMAGE, AUDIO, OTHER }

    data class Budget(val textBytes: Long, val imageBytes: Long, val audioBytes: Long)

    /** 一条候选缓存文件的元信息（相对书目录的路径 + 归属层 + 体积 + 最近修改时间）。 */
    data class Entry(
        val path: String,
        val tier: Tier,
        val sizeBytes: Long,
        val lastModified: Long
    )

    private const val MB = 1024L * 1024L

    private val IMAGE_EXTENSIONS =
        setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "avif")

    /** 音视频统一计入 AUDIO 层（都可重新下载，属可丢资源）。 */
    private val AUDIO_EXTENSIONS =
        setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "mp4", "m4v", "mkv", "webm", "ts")

    private val TEXT_EXTENSIONS = setOf("nb", "nr")

    /**
     * 按相对路径判定缓存层。
     *
     * 顺序：`images/` 目录优先（历史布局里图片都在该子目录，自定义后缀也归 IMAGE）；
     * 其余按扩展名；正文 `.nb/.nr`；未知归 OTHER（不参与淘汰，避免误删清单等元数据）。
     */
    fun tierOf(relativePath: String): Tier {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return Tier.OTHER
        if (normalized.startsWith("images/")) return Tier.IMAGE
        val name = normalized.substringAfterLast('/')
        val extension = name.substringAfterLast('.', "").lowercase()
        return when {
            extension in IMAGE_EXTENSIONS -> Tier.IMAGE
            extension in AUDIO_EXTENSIONS -> Tier.AUDIO
            extension in TEXT_EXTENSIONS -> Tier.TEXT
            else -> Tier.OTHER
        }
    }

    /** 预算：小堆（≤192MB 级）收紧；大堆给三倍级额度。 */
    fun budgets(maxMemoryBytes: Long, smallHeap: Boolean): Budget {
        if (smallHeap) {
            return Budget(textBytes = 32 * MB, imageBytes = 48 * MB, audioBytes = 96 * MB)
        }
        // 大堆按设备堆的 1/8、1/6、1/4 估算，避免固定值在超大堆设备上过于保守
        val size = if (maxMemoryBytes > 0) maxMemoryBytes else 512 * MB
        return Budget(
            textBytes = (size / 8).coerceAtLeast(64 * MB),
            imageBytes = (size / 6).coerceAtLeast(96 * MB),
            audioBytes = (size / 4).coerceAtLeast(192 * MB)
        )
    }

    /** 超预算的层（仅用于日志诊断；TEXT 超预算也不会被淘汰）。 */
    fun oversizedTiers(entries: List<Entry>, budget: Budget): List<Tier> {
        val result = arrayListOf<Tier>()
        if (sumOf(entries, Tier.TEXT) > budget.textBytes) result.add(Tier.TEXT)
        if (sumOf(entries, Tier.IMAGE) > budget.imageBytes) result.add(Tier.IMAGE)
        if (sumOf(entries, Tier.AUDIO) > budget.audioBytes) result.add(Tier.AUDIO)
        return result
    }

    /**
     * 生成淘汰计划：只处理 IMAGE / AUDIO，超预算时按 `lastModified` 升序（最旧优先）删到不超。
     *
     * @param pinned 整本缓存的书 ⇒ 直接返回空计划（免淘汰）
     * @return 需删除文件的相对路径（调用方按书目录拼接）
     */
    fun planEviction(entries: List<Entry>, budget: Budget, pinned: Boolean): List<String> {
        if (pinned) return emptyList()
        val planned = arrayListOf<String>()
        evictTier(entries, Tier.IMAGE, budget.imageBytes, planned)
        evictTier(entries, Tier.AUDIO, budget.audioBytes, planned)
        return planned
    }

    private fun evictTier(
        entries: List<Entry>,
        tier: Tier,
        capBytes: Long,
        planned: MutableList<String>
    ) {
        val tierEntries = entries.filter { it.tier == tier }
        var total = tierEntries.sumOf { it.sizeBytes }
        if (total <= capBytes) return
        tierEntries.sortedBy { it.lastModified }.forEach { entry ->
            if (total <= capBytes) return@forEach
            planned.add(entry.path)
            total -= entry.sizeBytes
        }
    }

    private fun sumOf(entries: List<Entry>, tier: Tier): Long =
        entries.filter { it.tier == tier }.sumOf { it.sizeBytes }
}

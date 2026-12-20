package io.legado.app.model.tv

/**
 * 多源混排条目（归一化后的最小字段；由 [TvItemMapper] 产出）。
 */
data class TvMediaEntry(
    val id: String,
    val title: String = "",
    val sourceKey: String = "",
    val weight: Int = 1
)

enum class TvMergeMode {
    /** 各源轮询交错（默认）。 */
    INTERLEAVE,

    /** 按源顺序拼接。 */
    CONCAT,

    /** 只做去重（不限制数量，limit<=0 时）。 */
    DEDUPE_ONLY,
}

/**
 * 栏目级多源混排（REQ-19）。
 *
 * 统一规则：按 [TvMediaEntry.id] 去重（保留先出现者）；`limit > 0` 时截断。
 * - CONCAT：源顺序拼接。
 * - INTERLEAVE：按源 weight 降序后轮询。
 * - DEDUPE_ONLY：拼接去重，不重排。
 */
object TvMergePolicy {

    fun merge(groups: List<List<TvMediaEntry>>, mode: TvMergeMode, limit: Int): List<TvMediaEntry> {
        if (groups.isEmpty()) return emptyList()
        val ordered = when (mode) {
            TvMergeMode.INTERLEAVE -> groups.sortedByDescending { group -> group.maxOfOrNull { it.weight } ?: 0 }
            TvMergeMode.CONCAT, TvMergeMode.DEDUPE_ONLY -> groups
        }
        val seq = if (mode == TvMergeMode.INTERLEAVE) interleave(ordered) else ordered.flatten()
        val seen = HashSet<String>()
        val out = ArrayList<TvMediaEntry>(seq.size)
        for (entry in seq) {
            if (!seen.add(entry.id)) continue
            out.add(entry)
            if (limit > 0 && out.size >= limit) break
        }
        return out
    }

    private fun interleave(groups: List<List<TvMediaEntry>>): List<TvMediaEntry> {
        val result = ArrayList<TvMediaEntry>()
        val maxSize = groups.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxSize) {
            groups.forEach { group ->
                group.getOrNull(index)?.let(result::add)
            }
        }
        return result
    }
}

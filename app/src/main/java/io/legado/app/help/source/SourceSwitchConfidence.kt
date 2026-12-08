package io.legado.app.help.source

/**
 * W3-4.5（U-P0-5）：换源前置信度评估（纯函数）。
 *
 * 为什么需要：换源只按「书名列数」选候选时，若候选其实是同名异书（短篇/合集/分卷差异），
 * 换过去会落到完全不同的章节，用户只能再换回来。这里用「当前章节标题能否在候选目录中找到」
 * 给出置信度：命中 ⇒ 直接换；仅包含 ⇒ 可换；找不到 ⇒ 低置信，弹二次确认并说明落点。
 *
 * 只使用目录标题与索引，不发网络、不写库；调用方负责取目录（可复用候选列表已加载的 TOC）。
 */
object SourceSwitchConfidence {

    enum class Level { HIGH, MEDIUM, LOW }

    /** 命中方式（诊断/文案用）。 */
    enum class MatchKind {
        /** 候选同一索引处标题完全一致 */
        SAME_INDEX_SAME_TITLE,

        /** 目录中其它章节标题一致 */
        TITLE_MATCH,

        /** 仅包含关系（一方是另一方子串） */
        TITLE_CONTAINS,

        /** 找不到 ⇒ 按原索引落点（可能错位） */
        INDEX_FALLBACK,

        /** 候选目录为空（无法判断） */
        EMPTY_TOC
    }

    data class ChapterRef(val index: Int, val title: String)

    /**
     * @param level          置信度
     * @param landingIndex   换源后建议落点（EMPTY_TOC 时为 -1）
     * @param landingTitle   落点章节标题（EMPTY_TOC 时为 null）
     * @param chapterCount   候选目录章节数
     * @param matchKind      命中方式
     */
    data class Result(
        val level: Level,
        val landingIndex: Int,
        val landingTitle: String?,
        val chapterCount: Int,
        val matchKind: MatchKind
    ) {
        /** 是否需要二次确认（低置信才确认，避免打扰正常换源）。 */
        val needsConfirm: Boolean get() = level == Level.LOW
    }

    /**
     * 评估候选目录与当前阅读位置的一致性。
     *
     * @param oldIndex 当前书已读章节索引
     * @param oldTitle 当前书已读章节标题（为空时只能按索引落点，判低置信）
     * @param chapters 候选目录（索引 + 标题）
     */
    fun evaluate(oldIndex: Int, oldTitle: String?, chapters: List<ChapterRef>): Result {
        if (chapters.isEmpty()) {
            return Result(Level.LOW, -1, null, 0, MatchKind.EMPTY_TOC)
        }
        val fallback = chapters.firstOrNull { it.index == oldIndex }
            ?: chapters[oldIndex.coerceIn(0, chapters.lastIndex)]
        val title = oldTitle?.trim().orEmpty()
        if (title.isEmpty()) {
            return Result(Level.LOW, fallback.index, fallback.title, chapters.size, MatchKind.INDEX_FALLBACK)
        }
        val normalized = normalize(title)
        chapters.firstOrNull {
            it.index == oldIndex && normalize(it.title) == normalized
        }?.let {
            return Result(Level.HIGH, it.index, it.title, chapters.size, MatchKind.SAME_INDEX_SAME_TITLE)
        }
        chapters.firstOrNull { normalize(it.title) == normalized }?.let {
            return Result(Level.HIGH, it.index, it.title, chapters.size, MatchKind.TITLE_MATCH)
        }
        if (normalized.length >= 2) {
            chapters.firstOrNull {
                val other = normalize(it.title)
                other.length >= 2 && (other.contains(normalized) || normalized.contains(other))
            }?.let {
                return Result(Level.MEDIUM, it.index, it.title, chapters.size, MatchKind.TITLE_CONTAINS)
            }
        }
        return Result(Level.LOW, fallback.index, fallback.title, chapters.size, MatchKind.INDEX_FALLBACK)
    }

    private fun normalize(raw: String): String {
        return raw.lowercase().replace(NORMALIZE_REGEX, "")
    }

    /** 仅保留文字与数字：空白/标点/分隔符差异不应影响「同一章」判定。 */
    private val NORMALIZE_REGEX = Regex("[\\s\\p{Punct}，。、：；！？“”‘’（）《》【】·…—－]+")
}

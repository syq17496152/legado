package io.legado.app.model

import io.legado.app.data.entities.BookHighlight
import kotlin.math.abs

/**
 * R-04 划线**章内文本锚**定位（纯函数，零 Android 依赖，可 JVM 行为测试）。
 *
 * 解决的问题：`chapterUrl` 只保证"落到正确章节"，但换源 / 目录重排 / 排版差异会让章内
 * 偏移 `chapterPos` 失效（同一段文字在新源里可能多几个空格或顺序不同）。
 * 本对象按创建时保存的原文快照在**当前章节正文**里重新查找位置。
 *
 * 安全原则（宁可不错，也不锚错）：
 *  · 当前位置已经与锚文本一致 ⇒ 返回 null（**保持不动**，不产生无意义落库与重绘）
 *  · 锚文本在正文中出现多次 ⇒ 取**离原偏移最近**的一处（用户原位置是最强提示）
 *  · 完全找不到 / 锚太短（< [MIN_ANCHOR_LENGTH]，易误命中）⇒ 返回 null
 */
object HighlightTextAnchor {

    /** 过短的锚（如单个"的"）在整章里必然多处命中，选择放弃定位更安全 */
    const val MIN_ANCHOR_LENGTH = 2

    /** 单章匹配次数上限（防御异常长文本反复命中造成的开销） */
    private const val MAX_HITS = 64

    data class Located(val start: Int, val end: Int)

    /** 取有效锚文本：优先创建时的快照，老数据回退到划线原文 */
    fun anchorOf(highlight: BookHighlight): String =
        highlight.anchorText.ifBlank { highlight.bookText }

    /**
     * @return null 表示"无需/无法修正"；否则为修正后的章内区间
     */
    fun locate(content: String, anchor: String, preferredPos: Int): Located? {
        if (content.isEmpty() || anchor.length < MIN_ANCHOR_LENGTH) return null
        // 当前位置已命中 ⇒ 无需修正
        if (preferredPos >= 0 &&
            preferredPos + anchor.length <= content.length &&
            content.regionMatches(preferredPos, anchor, 0, anchor.length)
        ) {
            return null
        }
        val hits = ArrayList<Int>()
        var from = content.indexOf(anchor)
        while (from >= 0 && hits.size <= MAX_HITS) {
            hits.add(from)
            from = content.indexOf(anchor, from + 1)
        }
        if (hits.isEmpty()) return null
        val best = hits.minByOrNull { abs(it - preferredPos) } ?: return null
        return Located(best, best + anchor.length)
    }

    /** 批量决策：只返回**需要回写**的划线副本（位置已正确的不会出现在结果里） */
    fun planFixes(highlights: List<BookHighlight>, content: String): List<BookHighlight> =
        highlights.mapNotNull { highlight ->
            val located = locate(content, anchorOf(highlight), highlight.chapterPos)
                ?: return@mapNotNull null
            highlight.copy(
                chapterPos = located.start,
                chapterPosEnd = located.end,
                // W3-4.2：本次按新正文重定位 ⇒ 旧源坐标已失效，置 -1 让消费侧回退渲染坐标（不猜）
                sourcePos = -1,
                sourcePosEnd = -1
            )
        }
}

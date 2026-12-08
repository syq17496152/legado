package io.legado.app.help.book

import io.legado.app.data.entities.ReplaceRule

data class BookContent(
    val sameTitleRemoved: Boolean,
    val textList: List<String>,
    //起效的替换规则
    val effectiveReplaceRules: List<ReplaceRule>?,
    // archive 段落规则引擎依赖：段落->原文下标映射（默认按序）
    val sourceIndexes: List<Int> = textList.indices.toList(),
    /**
     * W3-4.2（R-NS-01）：替换前 ↔ 渲染后的坐标映射（无替换命中且无缩进时为 null ⇒ 零额外内存）。
     *
     * 消费方（书签/高亮/段评）使用前**必须**先 [ChapterOffsetIndex.isApplicable] 校验：
     * 段落规则（`ParagraphRuleProcessor`）可能在此之后二次改写段落，届时本索引不再适用。
     */
    val offsetIndex: ChapterOffsetIndex? = null,
    /**
     * W3-4.2：去除重复标题时从正文前缀剥掉的字符数（未剥离为 0）。
     * 历史书签的 `chapterPos` 含该前缀；换算 source 坐标时要扣除（本切片只记录，不改行为）。
     */
    val titleRemovedChars: Int = 0
) {

    override fun toString(): String {
        return textList.joinToString("\n")
    }

}

package io.legado.app.help.book

/**
 * W3-4.2（R-NS-01）：某章**当前渲染态**下的 source ↔ rendered 换算上下文。
 *
 * 为什么要单独一层：书签/划线只存 source 坐标（替换规则生效前），渲染时必须按
 * **当前**替换态换算回 rendered；而 [ChapterOffsetIndex] 只在「替换规则真的命中」时才存在
 * （未开启/未命中时为 null、零额外内存）。若直接把 null 当「恒等」，会漏掉渲染层统一
 * 追加的段首缩进 ⇒ 每个段落累计 1~2 个字符的漂移。故这里统一两条路径：
 *
 * 1. 有索引且与最终段落列表一致（[ChapterOffsetIndex.isApplicable]）⇒ 全量双向映射；
 * 2. 否则退化为「仅缩进」精确换算：source 段无缩进、rendered 段有缩进，段落边界一一对应。
 *
 * 已知上限：段落规则（`ParagraphRuleProcessor`）二次改写段落时，第 1 条的索引会失效，
 * 退回第 2 条只能保证「同一次段落规则结果内」自洽；跨结果漂移不可避免（不猜、不越界）。
 */
class ChapterCoordContext(
    val textList: List<String>,
    offsetIndex: ChapterOffsetIndex?,
    /**
     * 排版层标题占用的前缀长度（`TextChapterLayout` 把显示的标题行也计入
     * `TextLine.chapterPosition`：每行 `标题文本长度 + 1`）。标题隐藏时为 0。
     *
     * 必须计入，否则「书签 chapterPos」比正文段列表坐标多出一个标题长度，落点会偏前。
     */
    val titlePrefixLength: Int = 0
) {

    /** 与最终段落列表一致的替换映射；null ⇒ 走仅缩进换算。 */
    private val index: ChapterOffsetIndex? = offsetIndex?.takeIf { it.isApplicable(textList) }

    /** 是否使用替换规则的完整映射（false = 仅扣除/补回段首缩进）。 */
    val useReplacementIndex: Boolean get() = index != null

    /** rendered → source；越界按边界钳制（绝不返回负数）。 */
    fun toSource(renderedOffset: Int): Int {
        val local = (renderedOffset - titlePrefixLength).coerceAtLeast(0)
        index?.let { return it.toSource(local) }
        return renderedToSourceByIndent(local)
    }

    /** source → rendered；越界按边界钳制（绝不返回负数）。 */
    fun toRendered(sourceOffset: Int): Int {
        val local = index?.toRendered(sourceOffset)
            ?: sourceToRenderedByIndent(sourceOffset.coerceAtLeast(0))
        return titlePrefixLength + local
    }

    /**
     * rendered 坐标 = 段落以单个 `\n` 连接、含段首缩进；
     * source 坐标 = 同口径但**不含缩进**。故只需按段扣除缩进。
     */
    private fun renderedToSourceByIndent(offset: Int): Int {
        if (textList.isEmpty()) return 0
        var renderedCursor = 0
        var sourceCursor = 0
        textList.forEachIndexed { index, text ->
            val indent = leadingIndentLength(text)
            // 落在缩进区内 ⇒ 视为该段起点（与索引路径「变更区入口」口径一致）
            if (offset <= renderedCursor + indent) return sourceCursor
            if (offset <= renderedCursor + text.length) {
                return sourceCursor + (offset - renderedCursor - indent)
            }
            renderedCursor += text.length
            sourceCursor += text.length - indent
            if (index < textList.lastIndex) {
                renderedCursor += 1
                sourceCursor += 1
            }
        }
        return sourceCursor
    }

    private fun sourceToRenderedByIndent(offset: Int): Int {
        if (textList.isEmpty()) return 0
        var renderedCursor = 0
        var sourceCursor = 0
        textList.forEachIndexed { index, text ->
            val indent = leadingIndentLength(text)
            val bodyLength = text.length - indent
            if (offset <= sourceCursor + bodyLength) {
                return renderedCursor + indent + (offset - sourceCursor)
            }
            sourceCursor += bodyLength
            renderedCursor += text.length
            if (index < textList.lastIndex) {
                sourceCursor += 1
                renderedCursor += 1
            }
        }
        return renderedCursor
    }

    private fun leadingIndentLength(text: String): Int {
        var index = 0
        while (index < text.length && text[index].isWhitespace()) index++
        return index
    }
}

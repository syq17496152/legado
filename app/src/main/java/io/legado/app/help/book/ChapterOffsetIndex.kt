package io.legado.app.help.book

import kotlin.math.min

/**
 * W3-4.2（R-NS-01）：正文**坐标映射层**（纯 Kotlin，只读、双向）。
 *
 * 解决什么问题：书签/高亮/段评目前只存「渲染后章节偏移」(`chapterPos`)。替换规则一开一关，
 * 渲染文本长度就变，旧偏移会落到别的句子。本层把「替换前（source）」与「替换后（rendered）」
 * 的**规范化段落**对齐，提供双向换算；书签存 source 坐标、渲染时再换回 rendered。
 *
 * 坐标口径（与 [ChapterSemanticSource] / `TextLine.chapterPosition` 一致）：
 * - 段落以**单个 `\n`** 连接；`[start, endExclusive)`，UTF-16 code unit；
 * - `rendered` = `BookContent.textList`（含段首缩进）连接后的坐标空间；
 * - `source` = 替换规则**生效前**的同口径段落（无缩进）连接后的坐标空间。
 *
 * 段内映射算法（诚实披露已知上限）：
 * - 对「被替换的段落」取**公共前缀 + 公共后缀**，中间视为变更区；
 * - 变更区内的任意偏移一律映射到变更区**入口**（插入感知：新插入的字符回到插入点）；
 * - 一段内若有多处互不相邻的替换，只有最外两侧能精确对齐，中间归入变更区 ——
 *   不会负偏移/越界，也不会漂到别的段落；彻底精确需完整 LCS（升级路径，未在本切片实现）。
 *
 * 体量控制：只对**实际发生替换**的段落存 [SegmentMap]；无替换规则时整层为 null（零额外内存）。
 */
data class ChapterOffsetIndex(
    /** rendered 侧每段起始偏移（升序）。 */
    val renderedStarts: IntArray,
    /** source 侧每段起始偏移（升序）。 */
    val sourceStarts: IntArray,
    /** 仅「文本真的变了」的段落才有映射；key = 段落序号（0-based）。 */
    val changedSegments: Map<Int, SegmentMap>,
    /** rendered 规范化正文总长（用于越界判定与适用性校验）。 */
    val renderedLength: Int,
    /** source 规范化正文总长。 */
    val sourceLength: Int,
    /** 替换规则跨越段落边界（段落数不一致）时为 true：只能做**段落级**对齐。 */
    val crossParagraph: Boolean
) {

    /**
     * 段内映射：`indentLen` 为 rendered 段首缩进长度（source 无缩进）。
     *
     * `prefixLen` / `suffixLen` 是「去掉缩进后的 rendered」与 source 的公共前后缀长度。
     */
    data class SegmentMap(
        val indentLen: Int,
        val renderedTextLen: Int,
        val sourceTextLen: Int,
        val prefixLen: Int,
        val suffixLen: Int
    ) {
        /** 变更区在 rendered 段内的起点（含缩进）。 */
        val renderedChangeStart: Int get() = indentLen + prefixLen

        /** 变更区在 rendered 段内的终点（不含）。 */
        val renderedChangeEnd: Int get() = indentLen + renderedTextLen - suffixLen

        /** rendered 段内局部偏移 → source 段内局部偏移。 */
        fun toSourceLocal(localRendered: Int): Int {
            val local = localRendered.coerceIn(0, indentLen + renderedTextLen)
            if (local <= indentLen) return 0
            val bodyOffset = local - indentLen
            return when {
                // 先判后缀：前缀与后缀在「整段替换」时会相接，交界处必须归后缀（否则后文漂移）
                suffixLen > 0 && bodyOffset >= renderedTextLen - suffixLen ->
                    (sourceTextLen - (renderedTextLen - bodyOffset)).coerceIn(0, sourceTextLen)
                bodyOffset <= prefixLen -> min(bodyOffset, sourceTextLen)
                // 变更区内部：统一回到变更区入口（插入点/替换起点）
                else -> min(prefixLen, sourceTextLen)
            }
        }

        /** source 段内局部偏移 → rendered 段内局部偏移。 */
        fun toRenderedLocal(localSource: Int): Int {
            val local = localSource.coerceIn(0, sourceTextLen)
            return when {
                suffixLen > 0 && local >= sourceTextLen - suffixLen ->
                    indentLen + renderedTextLen - (sourceTextLen - local)
                local <= prefixLen -> indentLen + local
                else -> indentLen + prefixLen
            }
        }
    }

    /** 坐标是否可直接用于渲染侧（防止段落规则二次改写后误用）。 */
    fun isApplicable(renderedParagraphs: List<String>): Boolean {
        var length = 0
        renderedParagraphs.forEachIndexed { index, text ->
            if (index > 0) length += 1
            if (renderedStarts.getOrNull(index) != length) return false
            length += text.length
        }
        return length == renderedLength && renderedParagraphs.size == renderedStarts.size
    }

    /** rendered → source；越界按边界钳制（绝不返回负数）。 */
    fun toSource(renderedOffset: Int): Int {
        if (renderedStarts.isEmpty() || sourceStarts.isEmpty()) return 0
        val offset = renderedOffset.coerceIn(0, renderedLength)
        val rawIndex = segmentIndex(renderedStarts, offset)
        // 跨段替换时段落数可能不一致：超出 source 段落数时按最后一段近似
        val sourceIndex = rawIndex.coerceAtMost(sourceStarts.lastIndex)
        val map = changedSegments[rawIndex]
        val renderedStart = renderedStarts[rawIndex]
        if (map == null) {
            // 未替换且无缩进：两段同长，直接平移
            return (sourceStarts[sourceIndex] + (offset - renderedStart)).coerceIn(0, sourceLength)
        }
        return (sourceStarts[sourceIndex] + map.toSourceLocal(offset - renderedStart))
            .coerceIn(0, sourceLength)
    }

    /** source → rendered；越界按边界钳制（绝不返回负数）。 */
    fun toRendered(sourceOffset: Int): Int {
        if (sourceStarts.isEmpty() || renderedStarts.isEmpty()) return 0
        val offset = sourceOffset.coerceIn(0, sourceLength)
        val rawIndex = segmentIndex(sourceStarts, offset)
        val renderedIndex = rawIndex.coerceAtMost(renderedStarts.lastIndex)
        val map = changedSegments[rawIndex]
        val renderedStart = renderedStarts[renderedIndex]
        if (map == null) {
            return (renderedStart + (offset - sourceStarts[rawIndex])).coerceIn(0, renderedLength)
        }
        return (renderedStart + map.toRenderedLocal(offset - sourceStarts[rawIndex]))
            .coerceIn(0, renderedLength)
    }

    /** 二分查找：最后一个 `starts[i] <= offset` 的 i。 */
    private fun segmentIndex(starts: IntArray, offset: Int): Int {
        var low = 0
        var high = starts.lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= offset) low = mid else high = mid - 1
        }
        return low
    }

    companion object {

        /**
         * 由「替换前段落」与「渲染后段落」构建。
         *
         * @param sourceParagraphs 替换规则生效前的规范化段落（已 trim、去空行、无缩进）
         * @param renderedParagraphs 最终 `BookContent.textList`（可能带段首缩进）
         * @return 无需映射（段落完全一致）时返回 null（零内存）
         */
        fun build(
            sourceParagraphs: List<String>,
            renderedParagraphs: List<String>
        ): ChapterOffsetIndex? {
            if (sourceParagraphs.isEmpty() || renderedParagraphs.isEmpty()) return null
            val cross = sourceParagraphs.size != renderedParagraphs.size
            val pairCount = min(sourceParagraphs.size, renderedParagraphs.size)
            val renderedStarts = IntArray(renderedParagraphs.size)
            val sourceStarts = IntArray(sourceParagraphs.size)
            var renderedCursor = 0
            var sourceCursor = 0
            renderedParagraphs.forEachIndexed { index, text ->
                renderedStarts[index] = renderedCursor
                renderedCursor += text.length + if (index < renderedParagraphs.lastIndex) 1 else 0
            }
            sourceParagraphs.forEachIndexed { index, text ->
                sourceStarts[index] = sourceCursor
                sourceCursor += text.length + if (index < sourceParagraphs.lastIndex) 1 else 0
            }

            val changed = HashMap<Int, SegmentMap>()
            var anyChange = false
            for (index in 0 until pairCount) {
                val renderedText = renderedParagraphs[index]
                val sourceText = sourceParagraphs[index]
                val indentLen = leadingIndentLength(renderedText)
                val body = renderedText.substring(min(indentLen, renderedText.length))
                val prefix = commonPrefix(body, sourceText)
                val suffix = commonSuffix(body, sourceText, prefix)
                val identical = body == sourceText
                // 有缩进也必须建段内映射：rendered 比 source 多出缩进字符，不能用线性平移
                if (!identical || indentLen > 0) {
                    anyChange = true
                    changed[index] = SegmentMap(
                        indentLen = indentLen,
                        renderedTextLen = body.length,
                        sourceTextLen = sourceText.length,
                        prefixLen = prefix,
                        suffixLen = suffix
                    )
                }
            }
            if (!anyChange && !cross) return null
            return ChapterOffsetIndex(
                renderedStarts = renderedStarts,
                sourceStarts = sourceStarts,
                changedSegments = changed,
                renderedLength = renderedCursor,
                sourceLength = sourceCursor,
                crossParagraph = cross
            )
        }

        /** 段首缩进长度（全角空格/普通空白混排都算，最多取到首个非空白）。 */
        private fun leadingIndentLength(text: String): Int {
            var index = 0
            while (index < text.length && text[index].isWhitespace()) index++
            return index
        }

        private fun commonPrefix(a: String, b: String): Int {
            val limit = min(a.length, b.length)
            var index = 0
            while (index < limit && a[index] == b[index]) index++
            return index
        }

        private fun commonSuffix(a: String, b: String, prefix: Int): Int {
            val limit = min(a.length, b.length) - prefix
            var count = 0
            while (count < limit &&
                a[a.length - 1 - count] == b[b.length - 1 - count]
            ) count++
            return count
        }
    }
}

package io.legado.app.help.book

/**
 * W3-4.1（R-MD3-17）：章节语义契约**校验器**（只读、只报告、不修复）。
 *
 * 对应设计稿的 8 条硬不变量（M 版口径，已按「先锁定 M 现状、不强行改成竞品」改写）：
 * 1. 唯一正文：段落必须**恰好铺满**规范正文（无空洞、无重叠、无旁路副本）；
 * 2. 坐标单位：UTF-16 code unit，段落/图片边界**不得切开代理对**；
 * 3. 计数一致：`content.length` 等于段落长度之和 + 段落间单换行；
 * 4. 图片占位：`<img ...>` 必须**完整落在同一段**内且互不重叠（M 保留标记，替换发生在排版层）；
 * 5. 段落编号：从 1 开始连续、段内非空；
 * 6. 样式开关中立：本文件与 [ChapterSemanticSource] **不读任何排版/样式开关**（结构不变量由测试守）；
 * 7. 呈现不改写：校验器只返回违规列表，不修改 [ChapterSemanticSource]；
 * 8. 定位只认规范正文：偏移越界、或落在代理对中间时判定非法，不返回错误段落。
 *
 * 违规只带「代码 + 位置」，**不携带正文内容**（日志/上报不会泄露章节文字）。
 */
object ChapterSemanticContract {

    enum class Code {
        /** 1/3：段落未恰好铺满正文（首段不从 0 开始、末段未到结尾、或段落间不是单换行）。 */
        COVERAGE_MISMATCH,

        /** 2：段落边界或图片边界切开了 UTF-16 代理对。 */
        SURROGATE_SPLIT,

        /** 4：图片标记跨段 / 与另一图片重叠 / 未落在任何段落内。 */
        IMAGE_OUTSIDE_PARAGRAPH,

        /** 4：`images` 记录的区间文本不是 `<img ...>` 标记（记录与正文不一致）。 */
        IMAGE_NOT_MARKUP,

        /** 5：段落编号不连续（不是 1..n）或段落为空。 */
        PARAGRAPH_ORDINAL,

        /** 标题声明：`titleRange` 不等于第一段区间，或与声明的标题文本不符。 */
        TITLE_RANGE_MISMATCH
    }

    /** 违规项：[offset] 是问题位置（无具体位置时为 -1）。 */
    data class Violation(
        val code: Code,
        val offset: Int,
        val detail: String
    )

    /** 校验整份语义层；返回空列表 = 全部不变量通过。 */
    fun validate(source: ChapterSemanticSource): List<Violation> {
        val violations = ArrayList<Violation>()
        val content = source.content
        val paragraphs = source.paragraphs

        validateParagraphOrder(paragraphs, violations)
        validateCoverage(content, paragraphs, violations)
        validateSurrogateBoundaries(content, paragraphs, source.images, violations)
        validateImages(content, paragraphs, source.images, violations)
        validateTitle(content, source.titleRange, paragraphs, violations)
        return violations
    }

    /**
     * 不变量 8：偏移是否可作为规范正文中的合法定位点。
     *
     * 允许 `0` 与 `length`（选区端点）；中间位置若切开代理对则非法。
     */
    fun isValidOffset(source: ChapterSemanticSource, offset: Int): Boolean {
        if (offset < 0 || offset > source.content.length) return false
        return !splitsSurrogatePair(source.content, offset)
    }

    /** 偏移所在的段落（1-based 编号）；偏移落在段落之间的换行或越界时返回 null。 */
    fun paragraphAt(source: ChapterSemanticSource, offset: Int): Int? {
        if (!isValidOffset(source, offset)) return null
        var low = 0
        var high = source.paragraphs.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val span = source.paragraphs[mid]
            when {
                offset < span.start -> high = mid - 1
                offset >= span.endExclusive -> low = mid + 1
                else -> return span.ordinal
            }
        }
        return null
    }

    private fun validateParagraphOrder(
        paragraphs: List<ChapterSemanticSource.ParagraphSpan>,
        violations: MutableList<Violation>
    ) {
        paragraphs.forEachIndexed { index, span ->
            if (span.ordinal != index + 1) {
                violations.add(
                    Violation(
                        Code.PARAGRAPH_ORDINAL,
                        span.start,
                        "ordinal=${span.ordinal} expected=${index + 1}"
                    )
                )
            }
            if (span.length <= 0) {
                violations.add(
                    Violation(Code.PARAGRAPH_ORDINAL, span.start, "empty paragraph")
                )
            }
            if (span.start < 0 || span.endExclusive < span.start) {
                violations.add(
                    Violation(Code.PARAGRAPH_ORDINAL, span.start, "invalid span")
                )
            }
        }
    }

    private fun validateCoverage(
        content: String,
        paragraphs: List<ChapterSemanticSource.ParagraphSpan>,
        violations: MutableList<Violation>
    ) {
        if (paragraphs.isEmpty()) {
            if (content.isNotEmpty()) {
                violations.add(Violation(Code.COVERAGE_MISMATCH, 0, "no paragraphs"))
            }
            return
        }
        if (paragraphs.first().start != 0) {
            violations.add(
                Violation(Code.COVERAGE_MISMATCH, paragraphs.first().start, "first start != 0")
            )
        }
        if (paragraphs.last().endExclusive != content.length) {
            violations.add(
                Violation(
                    Code.COVERAGE_MISMATCH,
                    paragraphs.last().endExclusive,
                    "last end != length"
                )
            )
        }
        for (i in 1 until paragraphs.size) {
            val prev = paragraphs[i - 1]
            val cur = paragraphs[i]
            if (cur.start != prev.endExclusive + 1) {
                violations.add(
                    Violation(Code.COVERAGE_MISMATCH, cur.start, "gap/overlap at paragraph ${i + 1}")
                )
            } else if (content.getOrNull(prev.endExclusive) != '\n') {
                violations.add(
                    Violation(Code.COVERAGE_MISMATCH, prev.endExclusive, "missing newline separator")
                )
            }
        }
        val expected = paragraphs.sumOf { it.length } + (paragraphs.size - 1).coerceAtLeast(0)
        if (expected != content.length) {
            violations.add(
                Violation(Code.COVERAGE_MISMATCH, -1, "expected=$expected actual=${content.length}")
            )
        }
    }

    private fun validateSurrogateBoundaries(
        content: String,
        paragraphs: List<ChapterSemanticSource.ParagraphSpan>,
        images: List<ChapterSemanticSource.ImageSpan>,
        violations: MutableList<Violation>
    ) {
        paragraphs.forEach { span ->
            if (splitsSurrogatePair(content, span.start)) {
                violations.add(Violation(Code.SURROGATE_SPLIT, span.start, "paragraph start"))
            }
            if (splitsSurrogatePair(content, span.endExclusive)) {
                violations.add(Violation(Code.SURROGATE_SPLIT, span.endExclusive, "paragraph end"))
            }
        }
        images.forEach { span ->
            if (splitsSurrogatePair(content, span.start)) {
                violations.add(Violation(Code.SURROGATE_SPLIT, span.start, "image start"))
            }
            if (splitsSurrogatePair(content, span.endExclusive)) {
                violations.add(Violation(Code.SURROGATE_SPLIT, span.endExclusive, "image end"))
            }
        }
    }

    private fun validateImages(
        content: String,
        paragraphs: List<ChapterSemanticSource.ParagraphSpan>,
        images: List<ChapterSemanticSource.ImageSpan>,
        violations: MutableList<Violation>
    ) {
        var lastEnd = -1
        images.forEach { image ->
            if (image.start < lastEnd) {
                violations.add(Violation(Code.IMAGE_OUTSIDE_PARAGRAPH, image.start, "overlap"))
            }
            lastEnd = image.endExclusive
            if (image.start < 0 || image.endExclusive > content.length || image.length <= 0) {
                violations.add(Violation(Code.IMAGE_OUTSIDE_PARAGRAPH, image.start, "out of range"))
                return@forEach
            }
            val text = content.substring(image.start, image.endExclusive)
            if (!text.startsWith("<img", ignoreCase = true) || !text.endsWith(">")) {
                violations.add(Violation(Code.IMAGE_NOT_MARKUP, image.start, "not <img> markup"))
            }
            val owner = paragraphs.firstOrNull { it.contains(image.start) }
            if (owner == null || image.endExclusive > owner.endExclusive) {
                violations.add(
                    Violation(Code.IMAGE_OUTSIDE_PARAGRAPH, image.start, "crosses paragraph/separator")
                )
            }
        }
    }

    private fun validateTitle(
        content: String,
        titleRange: IntRange?,
        paragraphs: List<ChapterSemanticSource.ParagraphSpan>,
        violations: MutableList<Violation>
    ) {
        titleRange ?: return
        val first = paragraphs.firstOrNull()
        if (first == null ||
            titleRange.first != first.start ||
            titleRange.last + 1 != first.endExclusive
        ) {
            violations.add(
                Violation(Code.TITLE_RANGE_MISMATCH, titleRange.first, "title != first paragraph")
            )
            return
        }
        val titleText = content.substring(first.start, first.endExclusive).trim()
        if (titleText.isEmpty()) {
            violations.add(Violation(Code.TITLE_RANGE_MISMATCH, first.start, "blank title"))
        }
    }

    /** `offset` 是否正好落在代理对的中间（切成两半）。 */
    private fun splitsSurrogatePair(content: String, offset: Int): Boolean {
        if (offset <= 0 || offset >= content.length) return false
        return content[offset - 1].isHighSurrogate() && content[offset].isLowSurrogate()
    }
}

package io.legado.app.help.book

/**
 * W3-4.1（R-MD3-17）：章节**语义层**（只读）。
 *
 * 为什么需要：M 的划线/搜索/书签/朗读各自从页面文本反推位置，缺少「处理后的规范正文」这一
 * 唯一权威。本层不参与绘制、不改写正文，只把 `BookContent.textList`（已去重标题、清页码、
 * 接回段落、替换净化之后的段落数组）固化成可校验的坐标模型：
 *
 * - [content]：段落以单个 `\n` 连接后的规范正文（UTF-16 code unit 下标，`[start, endExclusive)`）；
 * - [paragraphs]：每个段落在正文中的区间，编号从 1 开始、连续；
 * - [images]：规范正文中 `<img ...>` 标记的完整区间（**不**替换成占位符 —— M 的规范化层保留标记，
 *   占位替换发生在排版层，本层如实记录，避免与排版实现「同错同绿」）；
 * - [titleRange]：**仅当调用方声明标题且第一段与其逐字相等**时非空（M 现状：标题作为第一段参与坐标）。
 *
 * 纯 Kotlin（无 Android/Room 依赖）⇒ JVM 可测；构建过程只读入参、不做任何字符串改写。
 */
data class ChapterSemanticSource(
    val content: String,
    val paragraphs: List<ParagraphSpan>,
    val images: List<ImageSpan>,
    val titleRange: IntRange?
) {

    /** 段落区间（`start` 含、`endExclusive` 不含）。 */
    data class ParagraphSpan(
        val ordinal: Int,
        val start: Int,
        val endExclusive: Int
    ) {
        val length: Int get() = endExclusive - start

        operator fun contains(offset: Int): Boolean =
            offset in start until endExclusive
    }

    /** 图片标记区间（`<img ...>` 原文）。 */
    data class ImageSpan(
        val start: Int,
        val endExclusive: Int
    ) {
        val length: Int get() = endExclusive - start
    }

    companion object {

        /** 与 `SpecialContentProtector` 同口径的图片标记（只读用，不参与净化）。 */
        private val IMG_REGEX = Regex(
            """<img\b[^>]*>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        /**
         * 由「已处理段落」构建语义层。
         *
         * @param paragraphs `BookContent.textList`（调用方保证已走完内容处理链）
         * @param declaredTitle 调用方声明的标题；只有与第一段**逐字相等**（去首尾空白后）才记为 [titleRange]
         */
        fun fromParagraphs(
            paragraphs: List<String>,
            declaredTitle: String? = null
        ): ChapterSemanticSource {
            val builder = StringBuilder()
            val spans = ArrayList<ParagraphSpan>(paragraphs.size)
            paragraphs.forEachIndexed { index, text ->
                if (index > 0) builder.append('\n')
                val start = builder.length
                builder.append(text)
                spans.add(ParagraphSpan(index + 1, start, builder.length))
            }
            val content = builder.toString()
            val images = IMG_REGEX.findAll(content).map {
                ImageSpan(it.range.first, it.range.last + 1)
            }.toList()
            val title = declaredTitle?.trim().orEmpty()
            val titleRange = if (title.isNotEmpty() &&
                paragraphs.isNotEmpty() &&
                paragraphs[0].trim() == title
            ) {
                val first = spans[0]
                first.start until first.endExclusive
            } else {
                null
            }
            return ChapterSemanticSource(content, spans, images, titleRange)
        }
    }
}

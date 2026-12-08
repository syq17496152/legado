package io.legado.app.help.reader

/**
 * R-01：段落阅读模式的文档模型（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 段落模式把"分页 Canvas"换成"段落流"：每个段落是一个独立块（可复用/可滚动），
 * 图片单独成块。阅读进度仍用**章节内字符偏移**表示（与分页模式的 `durChapterPos` 同语义），
 * 因此两种模式可以互相切换而不丢进度。
 */
object ParagraphDocument {

    /**
     * 文档块。
     *
     * @param start 该块在章节原文中的起始字符偏移（图片块为 `<img` 标签位置）
     * @param end 结束偏移（不含）；图片块与 start 相同
     * @param text 段落文本（图片块为空串）
     * @param imageUrl 图片地址（文本块为 null）
     */
    data class Block(
        val start: Int,
        val end: Int,
        val text: String,
        val imageUrl: String? = null
    ) {
        val isImage: Boolean get() = imageUrl != null
    }

    /**
     * 切分段落。
     *
     * 规则（与阅读观感一致）：
     * - 以换行分段；连续空行合并为一个分隔（不产生空段）；
     * - 每段在原文中的 `start` 指向**首个非空白字符**（与分页模式"页首字符偏移"口径一致）；
     * - 空文本返回空列表。
     */
    fun split(text: String?): List<Block> {
        if (text.isNullOrEmpty()) return emptyList()
        val blocks = ArrayList<Block>(64)
        var lineStart = 0
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') {
                appendParagraph(blocks, text, lineStart, i)
                lineStart = i + 1
            }
            i++
        }
        appendParagraph(blocks, text, lineStart, text.length)
        return blocks
    }

    /**
     * 在段落块中插入图片块（按 `<img` 标签在原文中的位置定位）。
     *
     * @param text 章节原文（含 HTML 图片标签）
     * @param imageUrls 已解析出的图片地址（与标签出现顺序一致）
     * @return 按 [Block.start] 升序的合并块列表
     */
    fun withImages(text: String?, imageUrls: List<String>): List<Block> {
        val blocks = split(text).toMutableList()
        if (text.isNullOrEmpty() || imageUrls.isEmpty()) return blocks
        var searchFrom = 0
        for (url in imageUrls) {
            val tagPos = text.indexOf("<img", searchFrom, ignoreCase = true)
            if (tagPos < 0) break
            blocks.add(Block(tagPos, tagPos, "", url))
            searchFrom = tagPos + 4
        }
        return blocks.sortedBy { it.start }
    }

    /** 二分查找：偏移所在块的下标（越界时夹到首/尾；空文档返回 -1）。 */
    fun indexAtOffset(blocks: List<Block>, offset: Int): Int {
        if (blocks.isEmpty()) return -1
        val safe = offset.coerceAtLeast(0)
        var low = 0
        var high = blocks.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high).ushr(1)
            if (blocks[mid].start <= safe) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /** 块首的字符偏移（越界夹到首/尾；空文档返回 0）。 */
    fun offsetOfBlock(blocks: List<Block>, index: Int): Int {
        if (blocks.isEmpty()) return 0
        return blocks[index.coerceIn(0, blocks.lastIndex)].start
    }

    /** 段内偏移（块内已读字符数；图片块恒为 0）。 */
    fun offsetInBlock(blocks: List<Block>, offset: Int): Int {
        val index = indexAtOffset(blocks, offset)
        if (index < 0) return 0
        val block = blocks[index]
        if (block.isImage) return 0
        return (offset - block.start).coerceIn(0, block.text.length)
    }

    /**
     * 当前段落的展示文本（图片块返回空串；供菜单"复制本段"等能力使用）。
     */
    fun textAtOffset(blocks: List<Block>, offset: Int): String {
        val index = indexAtOffset(blocks, offset)
        if (index < 0) return ""
        return blocks[index].text
    }

    private fun appendParagraph(blocks: MutableList<Block>, text: String, from: Int, to: Int) {
        if (from >= to) return
        var start = from
        while (start < to && text[start].isWhitespace()) start++
        var end = to
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start >= end) return
        blocks.add(Block(start, end, text.substring(start, end)))
    }
}

package io.legado.app.ui.book.toc

import io.legado.app.data.entities.BookChapter

/**
 * R-07 纯函数内核：目录「反向显示」的排序规则。
 *
 * 关键约束（为什么不能直接 `reversed()`）：目录里混有**卷标题行**（`isVolume=true`），
 * 整表反转会把卷标题翻到该卷末尾，出现「章节在上、卷名在下」的错误排版。
 * 正确语义是 **卷块顺序反转 + 块内章节反转，卷标题仍居块首**。
 *
 * 与数据层的关系：本函数只改**展示顺序**，绝不改写 `BookChapter.index` ——
 * 书签 / 阅读进度 / 章节缓存全部按 index 定位，一旦重排索引就会整体错位。
 */
object TocReversePolicy {

    /**
     * @param chapters 按 index 升序的章节列表（含卷标题行）
     * @return 反向显示顺序；无卷标题时等价于整表反转；空列表原样返回
     */
    fun reverseForDisplay(chapters: List<BookChapter>): List<BookChapter> {
        if (chapters.size <= 1) return chapters
        // 按卷切块：卷标题开启新块；首个卷之前的孤立章节自成一块
        val blocks = arrayListOf<MutableList<BookChapter>>()
        var current: MutableList<BookChapter>? = null
        chapters.forEach { chapter ->
            if (chapter.isVolume) {
                current = arrayListOf(chapter)
                blocks.add(current!!)
            } else {
                if (current == null) {
                    current = arrayListOf()
                    blocks.add(current!!)
                }
                current!!.add(chapter)
            }
        }
        return blocks.asReversed().flatMap { block ->
            val header = block.firstOrNull()?.takeIf { it.isVolume }
            val body = if (header != null) block.subList(1, block.size) else block
            if (header != null) listOf(header) + body.asReversed() else body.asReversed()
        }
    }
}

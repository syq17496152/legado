package io.legado.app.model

import io.legado.app.data.entities.BookChapter

/**
 * 目录刷新后的阅读进度锚点重映射（纯函数，JVM 可测）。
 *
 * 背景：`upToc` / 目录刷新会用新表整表替换旧表，但 `Book.durChapterIndex` 是**下标**。
 * 若源在当前位置之前插入/删除章节（补卷、修顺序、合并重复章），同一下标在两张表里是不同章节：
 * 用户会看到别章正文，随后 `saveRead` 把旧下标当新位置落库 ⇒ 进度串章且不可逆。
 *
 * 判定口径：
 * - 锚点取「当前章地址」优先（已加载时最准），否则取旧表同下标章地址；
 * - 在新表按地址匹配，**唯一命中**才返回新下标；
 * - 地址为空、无命中（章被删/换 URL）或重复命中（歧义）一律返回 null，
 *   由调用方保持原下标并按新表长度钳制（保守，不猜）。
 */
object TocProgressAnchor {

    fun remapIndex(
        currentIndex: Int,
        currentUrl: String?,
        oldChapters: List<BookChapter>,
        newChapters: List<BookChapter>
    ): Int? {
        if (currentIndex !in oldChapters.indices) return null
        if (newChapters.isEmpty()) return null
        val anchorUrl = currentUrl?.trim().takeUnless { it.isNullOrEmpty() }
            ?: oldChapters[currentIndex].url.trim()
        if (anchorUrl.isEmpty()) return null
        var hit = -1
        newChapters.forEachIndexed { index, chapter ->
            if (chapter.url.trim() != anchorUrl) return@forEachIndexed
            // 重复地址无法判断「是哪一章」⇒ 不重锚，避免把进度写到错误章节
            if (hit >= 0) return null
            hit = index
        }
        return hit.takeIf { it >= 0 }
    }
}

package io.legado.app.model.localBook.epubcore.facade

import io.legado.app.data.entities.BookChapter
import io.legado.app.model.localBook.epubcore.archive.EpubPath

/**
 * 外部目录（DB 中可能由旧 epublib 解析）与核心引擎自建章节列表的**索引对齐**策略。
 *
 * 背景：两套解析对封面/nav/卷标题/重复 href 的处理不同，同一个 `index` 可能指向不同资源。
 * 若直接按 `index` 取核心章节，会把「第 N 章」渲染成另一章的内容（错章/越界）。
 * 这里以**资源路径**（EPUB 内相对路径）为主键重新定位，片段（fragment）用于同资源多章节消歧。
 */
internal object EpubChapterSourceAlignmentPolicy {

    /**
     * 在核心章节列表中定位与 [requested] 等价的章节。
     *
     * @return 命中的核心章节；`null` 表示无法安全对齐（调用方应原样使用 [requested]，
     *         由核心按请求的 href/片段直接渲染，避免张冠李戴）。
     */
    fun resolve(requested: BookChapter, coreChapters: List<BookChapter>): BookChapter? {
        if (requested.url.isBlank() || requested.url.startsWith("skip:")) return null
        val href = EpubPath.stripFragment(requested.url)
        if (href.isBlank()) return null
        val fragment = requested.startFragmentId ?: EpubPath.decodedFragment(requested.url)
        val candidates = coreChapters.filter {
            !it.url.startsWith("skip:") && EpubPath.stripFragment(it.url) == href
        }
        if (candidates.isEmpty()) return null
        // 1) index 与片段同时命中：目录天然对齐，直接采用（保留核心侧 endFragmentId 等派生信息）
        candidates.firstOrNull {
            it.index == requested.index && it.startFragmentId == fragment
        }?.let { return it }
        // 2) 同资源同片段：目录发生错位时仍可精确落位
        candidates.firstOrNull { it.startFragmentId == fragment }?.let { return it }
        // 3) 请求不含片段：优先整文件章节，避免把整章缩到某个锚点之后
        if (fragment == null) {
            candidates.firstOrNull { it.startFragmentId == null }?.let { return it }
        }
        // 4) 同资源仅一个核心章节：可安全落位；多个且片段无法消歧时放弃（防止错章）
        return candidates.singleOrNull()
    }
}

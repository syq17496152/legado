package io.legado.app.model

/**
 * 章节排版缓存键的「正文处理」分段（纯函数 ⇒ 可直接 JVM 单测）。
 *
 * 缺陷背景：`ReadBook.currentChapterLayoutKey()` 未包含校对叠加 / 页码清洗 / 语义接回 /
 * 繁简转换开关 ⇒ 切换这些设置后 `loadContent(false)` 仍命中旧 `TextChapter`，
 * 正文看起来"设置无效"，必须切章或强制重排才生效。
 */
internal object ChapterLayoutSignature {

    fun contentProcessPart(
        proofreadOverlay: Boolean,
        cleanPageNoise: Boolean,
        semanticMerge: Boolean,
        chineseConverterType: Int
    ): String = buildString {
        append("|proof=").append(proofreadOverlay)
        append("|noise=").append(cleanPageNoise)
        append("|merge=").append(semanticMerge)
        append("|zh=").append(chineseConverterType)
    }
}

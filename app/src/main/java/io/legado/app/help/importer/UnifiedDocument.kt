package io.legado.app.help.importer

/**
 * 导入转换的**统一中间模型**（R-MOZ-03 P1）。
 *
 * 各来源格式（HTML / Markdown / 后续 MOBI）先归一到这里，再交给 EPUB 写出器；
 * 这样「解析」与「打包」两段互相独立，新增格式只需补一个解析器。
 */
data class UnifiedChapter(
    val title: String,
    /** 已消毒的正文 HTML 片段（不含 `<html>/<body>` 外壳）。 */
    val html: String,
)

data class UnifiedDocument(
    val title: String,
    val author: String = "",
    val language: String = "zh",
    val chapters: List<UnifiedChapter> = emptyList(),
    /**
     * 降级标记：解析时结构不可靠（如 Markdown 无标题层级、HTML 无分章标题），
     * 已回退为「整篇一章」或按空行分段。调用方据此在导入提示里说明，**不允许静默产出空章**。
     */
    val degraded: Boolean = false,
)

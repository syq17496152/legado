package io.legado.app.help.book

import io.legado.app.constant.AppLog

/**
 * W3-4.1（R-MD3-17）切片 1：章节语义**探针**（只读、只日志、失败零影响）。
 *
 * 为什么先做探针而不是改排版：语义层一旦与既有页面文本不一致，任何「纠正」都会变成盲改。
 * 本切片只在章节排版前构建一次语义层并校验，把违规写进日志供灰度观察；阅读路径完全不依赖它。
 *
 * 门控：仅 `recordLog` 开启时构建（默认零开销）。日志**只输出违规代码/位置/计数**，
 * 不输出任何正文片段（遵守输出安全：正文可能含敏感称呼/站点文案）。
 */
object ChapterSemanticProbe {

    /** 单次最多输出的违规条目（防日志洪水）。 */
    const val MAX_LOGGED_VIOLATIONS = 5

    /**
     * 阅读路径调用入口（默认关）。
     *
     * 放在 `recordLog` 门控之后：关日志时连语义层都不构建，保证线上零额外分配。
     */
    fun probeIfEnabled(displayTitle: String?, paragraphs: List<String>) {
        if (!AppLog.recordLogEnabled()) return
        probe(displayTitle, paragraphs)
    }

    /**
     * 实际构建 + 校验 + 打日志。
     *
     * @return 违规条数；探针自身异常返回 -1（异常被吞并记日志，绝不向阅读路径抛出）
     */
    fun probe(displayTitle: String?, paragraphs: List<String>): Int = kotlin.runCatching {
        val source = ChapterSemanticSource.fromParagraphs(paragraphs, displayTitle)
        val violations = ChapterSemanticContract.validate(source)
        if (violations.isEmpty()) {
            AppLog.putDebugWithTag(
                AppLog.TAG_CONTENT,
                "语义契约通过 paragraphs=${source.paragraphs.size}" +
                    " images=${source.images.size}" +
                    " len=${source.content.length}" +
                    " title=${source.titleRange != null}",
                level = AppLog.Level.INFO
            )
        } else {
            val head = violations.take(MAX_LOGGED_VIOLATIONS)
                .joinToString("; ") { "${it.code}@${it.offset}(${it.detail})" }
            AppLog.putDebugWithTag(
                AppLog.TAG_CONTENT,
                "语义契约违规 n=${violations.size} first=$head",
                level = AppLog.Level.WARN
            )
        }
        violations.size
    }.getOrElse { error ->
        AppLog.put("章节语义探针异常（不影响阅读）", error)
        -1
    }
}

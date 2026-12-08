package io.legado.app.help.book.library

import org.jsoup.parser.Parser

object LibraryCloudContent {

    fun toUploadText(content: String): String {
        if (content.isBlank()) return ""
        var text = content.replace("\r\n", "\n").replace('\r', '\n')
        text = removeWholeTagRegex.replace(text, "\n")
        text = imageTagRegex.replace(text, "")
        text = brRegex.replace(text, "\n")
        text = blockCloseRegex.replace(text, "\n")
        text = blockOpenRegex.replace(text, "\n")
        text = tagRegex.replace(text, "")
        text = Parser.unescapeEntities(text, false)
        return text
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    fun meaningfulCharCount(content: String): Int {
        return content.count { !it.isWhitespace() }
    }

    private val removeWholeTagRegex = Regex(
        pattern = "<\\s*(script|style|svg|audio|video|canvas|iframe)\\b[\\s\\S]*?<\\s*/\\s*\\1\\s*>",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /**
     * 标签体（不含首尾尖括号）：允许引号内出现 `>`，如 `<img alt="a > b">`。
     *
     * 修复：原正则 `<img\b[^>]*>` / `<[^>]+>` 在首个 `>` 处截断，属性值里的 `>` 会留下
     * `b">` 这类残渣进入上传正文（正文清洗不彻底）。
     */
    private const val TAG_BODY = "(?:\"[^\"]*\"|'[^']*'|[^>\"'])*"

    private val imageTagRegex = Regex("<\\s*img\\b$TAG_BODY>", RegexOption.IGNORE_CASE)
    private val brRegex = Regex("<\\s*br\\s*/?\\s*>", RegexOption.IGNORE_CASE)
    private val blockCloseRegex = Regex(
        "<\\s*/\\s*(p|div|section|article|li|h[1-6]|tr|blockquote)\\s*>",
        RegexOption.IGNORE_CASE
    )
    private val blockOpenRegex = Regex(
        "<\\s*(p|div|section|article|li|h[1-6]|tr|blockquote)\\b$TAG_BODY>",
        RegexOption.IGNORE_CASE
    )
    private val tagRegex = Regex("<$TAG_BODY>")
}

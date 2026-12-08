package io.legado.app.help.book

/**
 * N-09：FTS4 中文分词（纯函数，可 JVM 单测）。
 *
 * `simple` tokenizer 以空白/非字母数字切词，中文需应用侧按字切分，使“斗破”能命中“斗破苍穹”。
 */
object BookSearchTokenizer {

    /** 入库：把文本切成空格分隔的 token（中文按单字，英文/数字按连续串小写）。 */
    fun tokenize(text: String?): String {
        if (text.isNullOrBlank()) return ""
        val sb = StringBuilder()
        for (ch in text) {
            when {
                ch.isWhitespace() -> appendSpace(sb)
                isCjk(ch) -> {
                    appendSpace(sb)
                    sb.append(ch)
                    sb.append(' ')
                }
                ch.isLetterOrDigit() -> sb.append(ch.lowercaseChar())
                else -> appendSpace(sb)
            }
        }
        return sb.toString().trim()
    }

    /** 查询：切分后每个 token 追加 `*` 前缀匹配（仅保留字母数字/中文，天然规避 MATCH 语法字符）。 */
    fun toMatchQuery(key: String?): String {
        val tokens = tokenize(key).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        return tokens.joinToString(" ") { "$it*" }
    }

    private fun appendSpace(sb: StringBuilder) {
        if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
    }

    private fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF
}

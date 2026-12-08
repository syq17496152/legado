package io.legado.app.help.md

/**
 * W2-3.5：YAML frontmatter 识别（纯函数，无 Android 依赖）。
 *
 * Markdown 书常见文首带元数据：
 * ```
 * ---
 * title: 书名
 * author: 作者
 * ---
 * # 第一章
 * ```
 * 若不剔除此块：①切章会把 `author: 作者` + 紧随的 `---` 误判成 Setext 二级标题；
 * ②正文/简介会混入 `title:` 之类的元数据行。
 *
 * 判定规则（保守，宁可不豁免也不吞正文）：
 * - 第 1 行 trim 后必须**恰好**是 `---`；
 * - 在 [MaxLines] 行 / [MaxChars] 字符内出现 trim 后为 `---` 或 `...` 的收尾行；
 * - 未闭合或超限 ⇒ 返回 0（按普通正文处理）。
 */
object MdFrontmatter {

    /** 起止围栏（YAML 文档分隔符）。 */
    const val Fence = "---"

    /** 另一种合法收尾标记（YAML 文档结束符）。 */
    const val EndMarker = "..."

    /** 元数据块行数上限（超限不豁免）。 */
    const val MaxLines = 100

    /** 元数据块字符上限（超限不豁免）。 */
    const val MaxChars = 8 * 1024

    /**
     * frontmatter 的结束偏移（**含**收尾行与其换行符）；无 frontmatter 返回 0。
     *
     * 返回的是可直接 `substring` 的偏移：正文从该位置开始。
     */
    fun endOffset(text: String): Int {
        if (text.isEmpty()) return 0
        val lineEnd = indexOfLineEnd(text, 0)
        if (text.substring(0, lineEnd).trim() != Fence) return 0
        var lines = 0
        var cursor = afterLineEnd(text, lineEnd)
        while (cursor < text.length && lines < MaxLines) {
            val end = indexOfLineEnd(text, cursor)
            if (end > MaxChars) return 0
            val marker = text.substring(cursor, end).trim()
            if (marker == Fence || marker == EndMarker) {
                return afterLineEnd(text, end)
            }
            lines++
            cursor = afterLineEnd(text, end)
        }
        return 0
    }

    /** 行内容结束位置（`\n` 下标或文本长度；`\r` 留在行内，交给 `trim()` 处理）。 */
    private fun indexOfLineEnd(text: String, from: Int): Int {
        var index = from
        while (index < text.length && text[index] != '\n') index++
        return index
    }

    /** 下一行起点（跳过 `\n`；无换行则等于文本长度）。 */
    private fun afterLineEnd(text: String, lineEnd: Int): Int =
        if (lineEnd < text.length) lineEnd + 1 else lineEnd
}

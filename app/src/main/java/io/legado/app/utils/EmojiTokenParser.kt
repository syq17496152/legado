package io.legado.app.utils

/**
 * CT-18：表情令牌解析（纯函数）。
 *
 * 形如 `[微笑]` 的令牌拆成独立片段，UI 按已知表情表渲染；**未知令牌原样保留在文本里**
 * （不得吞字、不得拆坏代理对）。
 */
object EmojiTokenParser {

    /** 令牌名 1~10 个非括号/空白字符，避免把大段方括号文本误判为表情 */
    private val TOKEN_REGEX = Regex("\\[([^\\[\\]\\s]{1,10})]")

    sealed interface Part {
        data class Text(val text: String) : Part
        data class Token(val name: String, val raw: String) : Part
    }

    /**
     * @param known 已知表情名集合；不在集合内的令牌会并入相邻文本（原样输出）
     */
    fun parse(input: String, known: Set<String>): List<Part> {
        if (input.isEmpty()) return emptyList()
        val out = mutableListOf<Part>()
        val textBuf = StringBuilder()
        var last = 0
        fun flushText() {
            if (textBuf.isNotEmpty()) {
                out.add(Part.Text(textBuf.toString()))
                textBuf.clear()
            }
        }
        for (m in TOKEN_REGEX.findAll(input)) {
            val name = m.groupValues[1]
            if (name !in known) continue // 未知令牌留在原文中（不打断扫描，稍后随文本一起输出）
            textBuf.append(input, last, m.range.first)
            flushText()
            out.add(Part.Token(name, m.value))
            last = m.range.last + 1
        }
        textBuf.append(input, last, input.length)
        flushText()
        return out
    }
}

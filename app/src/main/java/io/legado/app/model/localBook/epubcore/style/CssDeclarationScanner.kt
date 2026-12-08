package io.legado.app.model.localBook.epubcore.style

/**
 * 声明级 CSS 扫描（双栈共用单源）。
 *
 * 背景（2026-12-02 实测漂移）：EPUB 有两条并行管线（`epubcore.style.EpubCss` 与
 * `model.localBook.EpubCss`），两边各自实现「找 `!important`」时只用 `indexOf` 直匹配，
 * 导致 CSS 合法的 `! important`（感叹号后带空白）在两条管线里都被当成普通值 —— 样式整条失效。
 * 更糟的是两边各改一份必然再次漂移，故把扫描逻辑收敛到本对象，两端只调用。
 */
object CssDeclarationScanner {

    private const val IMPORTANT = "important"

    /**
     * 返回**引号之外** `!important` 中感叹号的下标（允许 `!` 与关键字之间有空白/换行）；
     * 找不到返回 -1。引号内的字面量（如 `content: "!important"`）不参与判定。
     */
    fun indexOfImportantOutsideQuotes(value: String): Int {
        var quote: Char? = null
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (quote != null) {
                if (char == quote && value.getOrNull(index - 1) != '\\') quote = null
                index++
                continue
            }
            if (char == '\'' || char == '"') {
                quote = char
            } else if (char == '!') {
                var next = index + 1
                while (next < value.length && value[next].isWhitespace()) next++
                if (value.regionMatches(next, IMPORTANT, 0, IMPORTANT.length, ignoreCase = true)) {
                    return index
                }
            }
            index++
        }
        return -1
    }

    /**
     * 顶层逗号切分（选择器列表）：**括号 / 方括号 / 引号内**的逗号不切分。
     * 典型用例：`p:not(.a,.b)`、`[data-k="a,b"]` —— 直接 `split(',')` 会切出垃圾选择器。
     */
    fun splitTopLevelComma(text: String): List<String> {
        val result = arrayListOf<String>()
        var quote: Char? = null
        var parenDepth = 0
        var bracketDepth = 0
        var start = 0
        for (index in text.indices) {
            val char = text[index]
            if (quote != null) {
                if (char == quote && text.getOrNull(index - 1) != '\\') quote = null
                continue
            }
            when (char) {
                '\'', '"' -> quote = char
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '[' -> bracketDepth++
                ']' -> if (bracketDepth > 0) bracketDepth--
                ',' -> if (parenDepth == 0 && bracketDepth == 0) {
                    text.substring(start, index).trim().takeIf { it.isNotBlank() }?.let(result::add)
                    start = index + 1
                }
            }
        }
        text.substring(start).trim().takeIf { it.isNotBlank() }?.let(result::add)
        return result
    }
}

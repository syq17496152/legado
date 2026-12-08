package io.legado.app.help.book

/**
 * NF-04：正文页码/翻页提示清洗（纯函数 ⇒ JVM 可单测）。
 *
 * 目标：去掉书源在正文里混入的「(3/25)」「第 12 页」「下一页」「本章未完，请点击下一页继续阅读」等噪音行。
 * 约束（不误伤）：
 * 1. **只匹配独占整行**的噪音 —— 句中出现数字/日期（如「2024/05/01」「他在第3页写下了名字」）一律不动；
 * 2. 行锚定用 `^...$` + 内容白名单，不做模糊子串删除；
 * 3. 删除后压缩连续空行（最多保留 2 个换行），避免正文出现大段空白。
 *
 * 关闭开关（`AppConfig.cleanPageNoise=false`）时本类不参与处理，行为与现状完全一致。
 */
object PageNoiseCleaner {

    /** 「(3/25)」「3/25」「第 3/25 页」 */
    private val PAGE_INDICATOR = Regex(
        """(?m)^[ \t]*[（(]?[ \t]*(?:第[ \t]*)?\d{1,4}[ \t]*/[ \t]*\d{1,4}[ \t]*[)）]?[ \t]*页?[ \t]*$"""
    )

    /** 「第 12 页」 */
    private val PAGE_LABEL = Regex("""(?m)^[ \t]*第[ \t]*\d{1,4}[ \t]*页[ \t]*$""")

    /** 纯导航词独占一行（不含「目录」，避免误删正文小标题） */
    private val NAV_ONLY = Regex(
        """(?m)^[ \t]*(?:上一页|下一页|上一章|下一章|返回目录|返回书页|加入书签|投推荐票|手机阅读)[ \t]*$"""
    )

    /** 「本章未完，请点击下一页继续阅读」及常见变体 */
    private val CONTINUE_READING = Regex(
        """(?m)^[ \t]*本章未完[，,。]?[ \t]*(?:请)?[ \t]*(?:点击|翻到)?[ \t]*下一页[ \t]*继续阅读[^\n]*$"""
    )

    private val PATTERNS = listOf(PAGE_INDICATOR, PAGE_LABEL, NAV_ONLY, CONTINUE_READING)

    data class Result(val content: String, val removedLines: Int)

    fun clean(text: String): Result {
        if (text.isEmpty()) return Result(text, 0)
        var removed = 0
        var out = text
        PATTERNS.forEach { pattern ->
            out = pattern.replace(out) {
                removed++
                ""
            }
        }
        if (removed == 0) return Result(text, 0)
        // 删除整行会留下空行；压缩连续空行，避免正文出现大段空白
        out = BLANK_LINES.replace(out, "\n\n")
        return Result(out, removed)
    }

    private val BLANK_LINES = Regex("""\n{3,}""")
}

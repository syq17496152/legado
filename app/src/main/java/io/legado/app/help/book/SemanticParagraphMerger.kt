package io.legado.app.help.book

/**
 * NF-08：语义段落修复（按标点证据把被书源折断的行接回）。
 *
 * 设计依据：docs/specs/forks-adoption-and-bugfix/design.md AD-33
 * - 只删「接缝换行与空白」，**不补标点**；
 * - 空白行 / 纯插图行恒为段边界；
 * - 收引号只在同层引号未闭合时接回（防把下一段对白并进来）；
 * - `……` / `——` 被折断（任一侧奇数个）时接回；
 * - 固定栏宽硬折行：上一行达到折行宽度且未以句末标点结束 ⇒ 接回；
 * - 返回「接缝原文 → 修复后」映射，供替换规则 / 划线锚点按原文匹配。
 *
 * 纯函数、零依赖；关闭开关时调用方不执行本类（逐字节等价）。
 */
object SemanticParagraphMerger {

    /** 一条接缝：lineIndex 为合并后在结果中的行号；before/after 为合并前的两行原文 */
    data class Seam(val lineIndex: Int, val before: String, val after: String)

    data class Result(val content: String, val seams: List<Seam>)

    /**
     * 不宜作段首的收尾型标点（中文优先，兼容英文与右引号）。
     *
     * 注意：`…` 与 `—` **不在此列** —— 它们是否属于「上一行被折断」必须由
     * [shouldMerge] ④ 的「两侧都出现且任一侧奇数个」证据判定；若放进本集合会被 ① 无条件接回，
     * 导致以「……」「——」开头的新段落（常见对白）被错误粘进上一段。
     */
    private const val CLOSING_START = "”’」』）】〉》〕｝,.!?;:、，。！？；："

    /** 不宜作段末的开启型标点 */
    private const val OPENING_END = "“‘「『（【〈《〔｛"

    private const val SENTENCE_END = "。！？…”)』」"

    private val IMAGE_LINE = Regex(
        "^\\s*(<img[^>]*>|<br\\s*/?>|\\[img\\].*|\\{\\{image\\}\\}|\\[[^\\]]*])?\\s*$",
        RegexOption.IGNORE_CASE
    )

    fun merge(text: String): Result {
        if (text.isBlank()) return Result(text, emptyList())
        val lines = text.split('\n')
        val wrapWidth = detectWrapWidth(lines)
        val output = ArrayList<String>(lines.size)
        val seams = ArrayList<Seam>()
        // 当前段落内累计未闭合引号数（跨行累计，遇段边界重置）
        var quoteOpen = 0
        for (line in lines) {
            if (output.isEmpty()) {
                output.add(line)
                quoteOpen = quoteBalance(line)
                continue
            }
            val prev = output.last()
            if (shouldMerge(prev, line, quoteOpen, wrapWidth)) {
                seams.add(Seam(output.size - 1, prev, line))
                output[output.size - 1] = prev.trimEnd() + line.trimStart()
                quoteOpen = (quoteOpen + quoteBalance(line)).coerceAtLeast(0)
            } else {
                output.add(line)
                quoteOpen = quoteBalance(line)
            }
        }
        return Result(output.joinToString("\n"), seams)
    }

    private fun shouldMerge(prev: String, cur: String, quoteOpen: Int, wrapWidth: Int): Boolean {
        if (prev.isBlank() || cur.isBlank()) return false
        if (IMAGE_LINE.matches(prev) || IMAGE_LINE.matches(cur)) return false
        val head = cur.trimStart()
        val tail = prev.trimEnd()
        if (head.isEmpty() || tail.isEmpty()) return false

        // ① 行首为收尾型标点：一般接回；引号类需同层未闭合
        if (head[0] in CLOSING_START) {
            return when (head[0]) {
                '”', '’', '」', '』' -> quoteOpen > 0
                else -> true
            }
        }
        // ② 行尾为开启型标点
        if (tail.last() in OPENING_END) return true
        // ④ 省略号/破折号被折断：两侧都出现且任一侧奇数个（单侧奇数多为正常句末省略）
        val ellipsisTail = trailingRun(tail, '…')
        val ellipsisHead = leadingRun(head, '…')
        if (ellipsisTail > 0 && ellipsisHead > 0 && (ellipsisTail % 2 == 1 || ellipsisHead % 2 == 1)) {
            return true
        }
        val dashTail = trailingRun(tail, '—')
        val dashHead = leadingRun(head, '—')
        if (dashTail > 0 && dashHead > 0 && (dashTail % 2 == 1 || dashHead % 2 == 1)) return true
        // ⑤ 固定栏宽硬折行：上一行长度是折行宽度的整数倍且未以句末标点结束
        //（用整数倍而非"等于"：多行连续折行时累积长度仍按同一栏宽成立）
        if (wrapWidth > 0 && tail.length % wrapWidth == 0 && tail.last() !in SENTENCE_END) return true
        return false
    }

    /**
     * 折行宽度探测：取非空、长度 20~200 的行的众数长度；出现次数 ≥3 才认为存在固定栏宽。
     *
     * 下限取 20：短句/诗词常出现大量等长行（如五言/十言），若按 10 字就判折行会把诗词接成一段；
     * 中文网文硬折行通常在 20 字以上。
     */
    private fun detectWrapWidth(lines: List<String>): Int {
        val counts = HashMap<Int, Int>()
        for (line in lines) {
            val length = line.trim().length
            if (length in 20..200) counts[length] = (counts[length] ?: 0) + 1
        }
        val best = counts.entries.maxByOrNull { it.value } ?: return 0
        return if (best.value >= 3) best.key else 0
    }

    private fun trailingRun(text: String, ch: Char): Int {
        var count = 0
        var index = text.length - 1
        while (index >= 0 && text[index] == ch) {
            count++
            index--
        }
        return count
    }

    private fun leadingRun(text: String, ch: Char): Int {
        var count = 0
        var index = 0
        while (index < text.length && text[index] == ch) {
            count++
            index++
        }
        return count
    }

    /** 行内引号未闭合计数：开引号 +1，收引号 -1（段内累计由调用方做） */
    private fun quoteBalance(line: String): Int {
        var balance = 0
        line.forEach { ch ->
            when (ch) {
                '“', '‘', '「', '『' -> balance++
                '”', '’', '」', '』' -> balance--
            }
        }
        return balance
    }
}

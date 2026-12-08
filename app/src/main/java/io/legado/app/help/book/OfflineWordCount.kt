package io.legado.app.help.book

/**
 * W2-3.6（U-P0-10）：**离线字数重算**的纯函数口径。
 *
 * 为什么不联网也要能重算：书架字数来自书源目录（`chapter.wordCount`），源失效/乱填时
 * 会显示 `0字` 或明显偏差；缓存管理页已有每章正文缓存，可直接按缓存内容统计。
 *
 * 口径（与写缓存时 `BookHelp.saveText` 一致）：单章字数 = 正文字符数（`content.length`）；
 * 无缓存时回退解析目录里的 `wordCount` 文本（`3500字` / `1.2万字`）。
 */
object OfflineWordCount {

    /** 单章缓存正文 → 字数（空内容计 0）。 */
    fun chapterCount(content: String?): Int = content?.length ?: 0

    /**
     * 解析目录里的字数字符串。
     *
     * 支持 `3500` / `3500字` / `1.2万字` / `1.2万` / 千分位逗号；无法识别或 ≤0 ⇒ 0。
     */
    fun parseFormatted(text: String?): Int {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return 0
        val cleaned = raw.replace(",", "").replace("，", "")
        val match = FORMATTED.find(cleaned) ?: return cleaned.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val number = match.groupValues[1].toDoubleOrNull() ?: return 0
        val unit = match.groupValues[2]
        val value = when (unit) {
            "万" -> number * 10_000
            "千" -> number * 1_000
            else -> number
        }
        return value.toInt().coerceAtLeast(0)
    }

    /** 合计（过滤负数；空集合 0）。 */
    fun total(counts: Iterable<Int>): Int = counts.sumOf { it.coerceAtLeast(0) }

    private val FORMATTED = Regex("""^([0-9]+(?:\.[0-9]+)?)\s*([万千]?)字?$""")
}

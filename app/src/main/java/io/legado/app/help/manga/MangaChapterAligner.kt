package io.legado.app.help.manga

import kotlin.math.max

/**
 * M-01：跨源章节标题对齐（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 背景：同一本漫画在不同源的目录标题写法各异（"第12话" / "第 12 话 决战" / "12" / "第十二话"），
 * 直接按 URL 或字符串相等无法对齐 ⇒ 需要「归一 + 相似度 + 章节号」三层判定。
 *
 * 安全：只处理标题文本，不做网络/IO；调用方负责失败回退。
 */
object MangaChapterAligner {

    /** 相似度门槛：低于该值视为不同章节（宁可不补，也不能补错章） */
    const val DEFAULT_MIN_SCORE = 0.75f

    /** 标点/空白（含全角空格与常见中英文标点） */
    private val PUNCTUATION = Regex("[\\s\\u3000\\p{Punct}，。、；：？！…—·「」『』（）《》【】〈〉“”‘’]")

    private val CN_DIGIT = mapOf(
        '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
    )
    private val CN_UNIT = mapOf('十' to 10, '百' to 100, '千' to 1000, '万' to 10000)

    /** 「第」+ 数字/中文数字 + 「章|话|回|节|卷|集|篇」结构 */
    private val CHAPTER_PATTERN = Regex("第\\s*([0-9]+|[零〇一二两三四五六七八九十百千万]+)\\s*[章话回节卷集篇话]")

    /** 纯数字标题（"12" / "012"） */
    private val PURE_NUMBER = Regex("^\\d{1,6}$")

    /**
     * 标题归一：全角转半角 → 去标点空白 → 中文数字转阿拉伯 → 小写 → 去前导零。
     *
     * 例："第 12 话 决战！" → "12话决战"；"第十二话" → "12话"
     */
    fun normalizeTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val halfWidth = buildString(raw.length) {
            for (ch in raw) {
                append(
                    when {
                        ch in '０'..'９' -> '0' + (ch - '０')
                        ch in 'Ａ'..'Ｚ' -> 'A' + (ch - 'Ａ')
                        ch in 'ａ'..'ｚ' -> 'a' + (ch - 'ａ')
                        else -> ch
                    }
                )
            }
        }
        var text = PUNCTUATION.replace(halfWidth, "").lowercase()
        // 中文数字 → 阿拉伯（仅处理「第X章」结构，避免把正文词误转）
        text = CHAPTER_PATTERN.replace(text) { m ->
            val num = parseNumberToken(m.groupValues[1])
            if (num != null) "第${num}话" else m.value
        }
        // 纯数字标题去前导零
        if (PURE_NUMBER.matches(text)) {
            text = text.trimStart('0').ifEmpty { "0" }
        }
        return text
    }

    /**
     * 提取章节号（归一后的「第N话」或纯数字；无则 null）。
     */
    fun chapterNumber(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val normalized = normalizeTitle(raw)
        if (normalized.isEmpty()) return null
        val match = Regex("第(\\d{1,6})话").find(normalized)
        if (match != null) return match.groupValues[1].toIntOrNull()
        return normalized.takeIf { PURE_NUMBER.matches(it) }?.toIntOrNull()
    }

    /**
     * 标题相似度（0..1）。
     *
     * 组成：归一化后的 Levenshtein 相似度；章节号相同则给 0.2 加成（封顶 1.0）。
     */
    fun similarity(a: String?, b: String?): Float {
        val left = normalizeTitle(a)
        val right = normalizeTitle(b)
        if (left.isEmpty() || right.isEmpty()) return 0f
        if (left == right) return 1f
        val distance = levenshtein(left, right)
        val base = 1f - distance.toFloat() / max(left.length, right.length).toFloat()
        val sameNumber = chapterNumber(a) != null && chapterNumber(a) == chapterNumber(b)
        return (base + if (sameNumber) 0.2f else 0f).coerceIn(0f, 1f)
    }

    /**
     * 在候选标题中找最匹配的一条。
     *
     * 判定顺序：归一化完全相等 → 章节号相同且相似度达标 → 纯相似度最高且达标。
     *
     * @return 候选下标；无合格候选返回 null
     */
    fun matchIndex(
        targetTitle: String?,
        candidateTitles: List<String?>,
        minScore: Float = DEFAULT_MIN_SCORE
    ): Int? {
        if (targetTitle.isNullOrBlank() || candidateTitles.isEmpty()) return null
        val targetKey = normalizeTitle(targetTitle)
        if (targetKey.isEmpty()) return null
        // 1) 归一化完全相等优先
        candidateTitles.forEachIndexed { index, title ->
            if (normalizeTitle(title) == targetKey) return index
        }
        // 2) 章节号相同 + 相似度达标
        val targetNumber = chapterNumber(targetTitle)
        if (targetNumber != null) {
            candidateTitles.forEachIndexed { index, title ->
                if (chapterNumber(title) == targetNumber &&
                    similarity(targetTitle, title) >= minScore
                ) {
                    return index
                }
            }
        }
        // 3) 相似度最高且达标
        var bestIndex: Int? = null
        var bestScore = 0f
        candidateTitles.forEachIndexed { index, title ->
            val score = similarity(targetTitle, title)
            if (score >= minScore && score > bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun parseNumberToken(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        var total = 0
        var section = 0
        var number = 0
        for (ch in token) {
            when {
                CN_DIGIT.containsKey(ch) -> number = CN_DIGIT.getValue(ch)
                CN_UNIT.containsKey(ch) -> {
                    val unit = CN_UNIT.getValue(ch)
                    if (unit == 10000) {
                        total += (section + number) * unit
                        section = 0
                    } else {
                        section += (if (number == 0) 1 else number) * unit
                    }
                    number = 0
                }

                else -> return null
            }
        }
        return total + section + number
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost
                )
            }
            val temp = previous
            previous = current
            current = temp
        }
        return previous[b.length]
    }
}

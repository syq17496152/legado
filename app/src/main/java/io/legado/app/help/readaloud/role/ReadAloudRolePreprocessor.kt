package io.legado.app.help.readaloud.role

data class ReadAloudRoleRange(
    val paragraphIndex: Int,
    val start: Int,
    val end: Int
)

data class ReadAloudRoleUnit(
    val id: String,
    val kind: String,
    val roleType: String,
    val characterName: String,
    val characterId: Long = 0L,
    val ranges: List<ReadAloudRoleRange>,
    val text: String,
    val speakerHint: String = "",
    val emotionName: String = "",
    val emotionTag: String = "",
    val confidence: Double = 0.0,
    val needsAi: Boolean = false,
    val reason: String = "",
    val cueBefore: String = "",
    val cueAfter: String = ""
) {
    val firstParagraphIndex: Int
        get() = ranges.firstOrNull()?.paragraphIndex ?: -1

    val firstStart: Int
        get() = ranges.firstOrNull()?.start ?: 0

    fun touches(paragraphIndices: Set<Int>): Boolean {
        return ranges.any { it.paragraphIndex in paragraphIndices }
    }
}

data class ReadAloudRolePreprocessResult(
    val version: String,
    val units: List<ReadAloudRoleUnit>
)

object ReadAloudRolePreprocessor {

    const val VERSION = "builtin-dialogue-cluster-v4"

    private val defaultQuotePairs = mapOf(
        '“' to '”',
        '‘' to '’',
        '"' to '"',
        '\'' to '\'',
        '「' to '」',
        '『' to '』'
    )
    private val defaultSentencePunctuation = setOf('。', '！', '？', '…', '!', '?')
    private val defaultThoughtCuePatterns = listOf("心道", "暗道", "想道", "心想")

    private data class RuleConfig(
        val quotePairs: Map<Char, Char> = defaultQuotePairs,
        val sentencePunctuation: Set<Char> = defaultSentencePunctuation,
        val thoughtCuePatterns: List<String> = defaultThoughtCuePatterns,
        val dialogueMinLength: Int = 6,
        val emphasisMaxLength: Int = 8,
        val colonCueMaxLength: Int = 24,
        val mergeCrossParagraphQuote: Boolean = true
    ) {
        /** 提示词交替式；空列表 = 用户显式关闭心理判定 ⇒ null（不得回落默认）。 */
        private val thoughtCueAlternation: String? by lazy {
            thoughtCuePatterns
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString("|") { Regex.escape(it) }
                .ifEmpty { null }
        }

        /** 句末/标点前出现提示词（用于引号前文）。 */
        val thoughtCueRegex: Regex? by lazy {
            thoughtCueAlternation?.let { Regex("(?:$it)\\s*[，,、：:]?\\s*$") }
        }

        /** 后文任意位置出现提示词。 */
        val thoughtCueContainsRegex: Regex? by lazy {
            thoughtCueAlternation?.let { Regex(it) }
        }
    }

    fun process(
        paragraphs: List<String>,
        paragraphOffset: Int = 0
    ): ReadAloudRolePreprocessResult {
        return process(paragraphs, paragraphOffset, loadConfigOrDefault())
    }

    /**
     * 可注入配置的入口（测试/试运行用）：避免依赖全局 `AppConfig`。
     *
     * 语义：**显式空列表 = 用户关闭该能力**（配置层已区分「字段缺失=默认」与「空数组=关闭」），
     * 因此这里不得再 `ifEmpty { 默认 }`，否则用户清空引号对/心理提示词后仍按默认规则切分。
     */
    internal fun process(
        paragraphs: List<String>,
        paragraphOffset: Int,
        ruleConfig: ReadAloudPreprocessRuleConfig
    ): ReadAloudRolePreprocessResult {
        val config = toRuleConfig(ruleConfig)
        if (paragraphs.isEmpty()) {
            return ReadAloudRolePreprocessResult(VERSION, emptyList())
        }
        val units = mutableListOf<ReadAloudRoleUnit>()
        var openQuote: OpenQuote? = null
        paragraphs.forEachIndexed { localIndex, text ->
            val paragraphIndex = paragraphOffset + localIndex
            var cursor = 0
            var index = 0

            openQuote?.let { open ->
                val closeIndex = text.indexOf(open.closeChar)
                if (closeIndex >= 0) {
                    val ranges = open.ranges + ReadAloudRoleRange(paragraphIndex, 0, closeIndex + 1)
                    units += quoteUnit(paragraphs, paragraphOffset, ranges, open.openChar, open.closeChar, config)
                    cursor = closeIndex + 1
                    index = cursor
                    openQuote = null
                } else {
                    open.ranges += ReadAloudRoleRange(paragraphIndex, 0, text.length)
                    cursor = text.length
                    index = text.length
                }
            }

            while (index < text.length) {
                val closeChar = config.quotePairs[text[index]]
                if (closeChar == null) {
                    index++
                    continue
                }
                val endQuote = findClosingQuote(text, index + 1, closeChar)
                if (endQuote >= 0) {
                    addPlainUnits(units, paragraphIndex, text, cursor, index, config)
                    val range = ReadAloudRoleRange(paragraphIndex, index, endQuote + 1)
                    units += quoteUnit(paragraphs, paragraphOffset, listOf(range), text[index], closeChar, config)
                    cursor = endQuote + 1
                    index = cursor
                } else {
                    addPlainUnits(units, paragraphIndex, text, cursor, index, config)
                    openQuote = OpenQuote(
                        openChar = text[index],
                        closeChar = closeChar,
                        ranges = mutableListOf(ReadAloudRoleRange(paragraphIndex, index, text.length))
                    )
                    cursor = text.length
                    index = text.length
                }
            }
            addPlainUnits(units, paragraphIndex, text, cursor, text.length, config)
        }

        openQuote?.let { open ->
            if (open.ranges.isNotEmpty()) {
                units += quoteUnit(paragraphs, paragraphOffset, open.ranges, open.openChar, open.closeChar, config)
            }
        }

        return ReadAloudRolePreprocessResult(
            version = VERSION,
            units = units
                .filter { it.ranges.isNotEmpty() && it.text.isNotBlank() }
                .sortedWith(compareBy<ReadAloudRoleUnit> { it.firstParagraphIndex }.thenBy { it.firstStart })
        )
    }

    private fun addPlainUnits(
        units: MutableList<ReadAloudRoleUnit>,
        paragraphIndex: Int,
        text: String,
        start: Int,
        end: Int,
        config: RuleConfig
    ) {
        if (start >= end) return
        val raw = text.substring(start, end)
        if (raw.isBlank()) return
        val colonIndex = raw.indexOfFirst { it == '：' || it == ':' }
        if (colonIndex in 1..config.colonCueMaxLength) {
            val prefix = raw.substring(0, colonIndex).trim()
            val speechStart = start + colonIndex + 1
            if (speechStart < end && prefix.isNotBlank() && isSimpleCuePrefix(prefix)) {
                units += unit(
                    kind = "dialogue",
                    roleType = "character",
                    characterName = "",
                    ranges = listOf(ReadAloudRoleRange(paragraphIndex, start, end)),
                    text = raw,
                    confidence = 0.46,
                    needsAi = true,
                    reason = "colon_dialogue"
                )
                return
            }
        }
        units += unit(
            kind = "narrator",
            roleType = "narrator",
            characterName = "旁白",
            ranges = listOf(ReadAloudRoleRange(paragraphIndex, start, end)),
            text = raw,
            confidence = 0.82,
            reason = "plain_text"
        )
    }

    private fun quoteUnit(
        paragraphs: List<String>,
        paragraphOffset: Int,
        ranges: List<ReadAloudRoleRange>,
        openChar: Char,
        closeChar: Char,
        config: RuleConfig
    ): ReadAloudRoleUnit {
        val text = ranges.joinToString("\n") { range ->
            val paragraph = paragraphs.getOrNull(range.paragraphIndex - paragraphOffset).orEmpty()
            paragraph.substring(range.start.coerceIn(0, paragraph.length), range.end.coerceIn(0, paragraph.length))
        }
        val prefix = contextBefore(paragraphs, paragraphOffset, ranges.first())
        val suffix = contextAfter(paragraphs, paragraphOffset, ranges.last())
        val inner = text
            .trim()
            .trim(openChar, closeChar, '“', '”', '‘', '’', '"', '\'', '「', '」', '『', '』')
            .trim()
        val isCrossParagraph = ranges.map { it.paragraphIndex }.distinct().size > 1
        val looksLikeDialogue = (isCrossParagraph && config.mergeCrossParagraphQuote) ||
            inner.length >= config.dialogueMinLength ||
            inner.any { it in config.sentencePunctuation }
        // 心理判定完全由配置驱动：提示词列表为空 ⇒ 两个正则均为 null ⇒ 不做心理归因
        // （修复：原后缀判定硬编码「心想/心道/暗道」，用户清空提示词后仍会被判成心理）
        val thought = config.thoughtCueRegex?.containsMatchIn(prefix.takeLast(40)) == true ||
            config.thoughtCueContainsRegex?.containsMatchIn(suffix.take(40)) == true

        if (!looksLikeDialogue) {
            val kind = if (inner.length <= config.emphasisMaxLength) "emphasis" else "citation"
            return unit(
                kind = kind,
                roleType = "narrator",
                characterName = "旁白",
                ranges = ranges,
                text = text,
                confidence = 0.72,
                needsAi = false,
                reason = "quoted_$kind",
                cueBefore = prefix,
                cueAfter = suffix
            )
        }

        val roleType = if (thought) "thought" else "character"
        return unit(
            kind = if (thought) "thought" else "dialogue",
            roleType = roleType,
            characterName = "",
            ranges = ranges,
            text = text,
            confidence = 0.46,
            needsAi = true,
            reason = "quoted_dialogue",
            cueBefore = prefix,
            cueAfter = suffix
        )
    }

    /** 读取全局配置；无上下文/解析失败时退回默认配置（不会把「显式空」变成默认）。 */
    private fun loadConfigOrDefault(): ReadAloudPreprocessRuleConfig {
        return runCatching { ReadAloudPreprocessRuleConfig.current() }
            .getOrElse { ReadAloudPreprocessRuleConfig() }
    }

    private fun toRuleConfig(config: ReadAloudPreprocessRuleConfig): RuleConfig {
        return RuleConfig(
            quotePairs = config.quotePairs
                .mapNotNull { pair ->
                    val open = pair.open.firstOrNull() ?: return@mapNotNull null
                    val close = pair.close.firstOrNull() ?: return@mapNotNull null
                    open to close
                }
                .toMap(),
            sentencePunctuation = config.sentencePunctuation
                .takeIf { it.isNotBlank() }
                ?.toSet()
                ?: defaultSentencePunctuation,
            thoughtCuePatterns = config.thoughtCuePatterns,
            dialogueMinLength = config.dialogueMinLength,
            emphasisMaxLength = config.emphasisMaxLength,
            colonCueMaxLength = config.colonCueMaxLength,
            mergeCrossParagraphQuote = config.mergeCrossParagraphQuote
        )
    }

    private fun unit(
        kind: String,
        roleType: String,
        characterName: String,
        characterId: Long = 0L,
        ranges: List<ReadAloudRoleRange>,
        text: String,
        speakerHint: String = "",
        emotionName: String = "",
        emotionTag: String = "",
        confidence: Double = 0.0,
        needsAi: Boolean = false,
        reason: String = "",
        cueBefore: String = "",
        cueAfter: String = ""
    ): ReadAloudRoleUnit {
        val first = ranges.first()
        val last = ranges.last()
        val hash = Integer.toHexString(text.hashCode())
        val id = "u_${first.paragraphIndex}_${first.start}_${last.paragraphIndex}_${last.end}_${kind}_$hash"
        return ReadAloudRoleUnit(
            id = id,
            kind = kind,
            roleType = roleType,
            characterName = characterName,
            characterId = characterId,
            ranges = ranges,
            text = text,
            speakerHint = speakerHint,
            emotionName = emotionName,
            emotionTag = emotionTag,
            confidence = confidence.coerceIn(0.0, 1.0),
            needsAi = needsAi,
            reason = reason,
            cueBefore = cueBefore.take(160),
            cueAfter = cueAfter.take(160)
        )
    }

    private fun findClosingQuote(text: String, start: Int, closeChar: Char): Int {
        if (start >= text.length) return -1
        return text.indexOf(closeChar, start)
    }

    private fun contextBefore(
        paragraphs: List<String>,
        paragraphOffset: Int,
        range: ReadAloudRoleRange
    ): String {
        val localIndex = range.paragraphIndex - paragraphOffset
        val current = paragraphs.getOrNull(localIndex).orEmpty()
            .substring(0, range.start.coerceIn(0, paragraphs.getOrNull(localIndex).orEmpty().length))
        val previous = paragraphs.getOrNull(localIndex - 1).orEmpty().takeLast(40)
        return (previous + "\n" + current).takeLast(100)
    }

    private fun contextAfter(
        paragraphs: List<String>,
        paragraphOffset: Int,
        range: ReadAloudRoleRange
    ): String {
        val localIndex = range.paragraphIndex - paragraphOffset
        val currentParagraph = paragraphs.getOrNull(localIndex).orEmpty()
        val current = currentParagraph.substring(range.end.coerceIn(0, currentParagraph.length))
        val next = paragraphs.getOrNull(localIndex + 1).orEmpty().take(40)
        return (current + "\n" + next).take(100)
    }

    private fun isSimpleCuePrefix(value: String): Boolean {
        val text = value.trim().trim('“', '”', '‘', '’', '"', '\'', '，', ',', '。', '：', ':')
        if (text.length !in 1..24) return false
        if (text.any { it == '\n' || it == '\r' || it == '\t' }) return false
        return text.none { it in "！？；!?;（）()《》<>[]【】" }
    }

    private data class OpenQuote(
        val openChar: Char,
        val closeChar: Char,
        val ranges: MutableList<ReadAloudRoleRange>
    )
}

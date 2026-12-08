package io.legado.app.help.readaloud.role

import io.legado.app.help.config.AppConfig
import org.json.JSONArray
import org.json.JSONObject

data class ReadAloudQuotePair(
    val open: String,
    val close: String
)

data class ReadAloudPreprocessRuleConfig(
    val quotePairs: List<ReadAloudQuotePair> = defaultQuotePairs,
    val sentencePunctuation: String = "。！？…!?",
    val thoughtCuePatterns: List<String> = listOf("心道", "暗道", "想道", "心想"),
    val dialogueMinLength: Int = 6,
    val emphasisMaxLength: Int = 8,
    val colonCueMaxLength: Int = 24,
    val mergeCrossParagraphQuote: Boolean = true,
    val soundEffectCuePatterns: List<String> = defaultSoundEffectCuePatterns,
    val soundEffectExcludePatterns: List<String> = defaultSoundEffectExcludePatterns,
    val soundEffectContextChars: Int = 28
) {

    fun toJsonString(): String {
        return JSONObject().apply {
            put("quotePairs", JSONArray().apply {
                quotePairs.forEach { pair ->
                    put(JSONObject().apply {
                        put("open", pair.open)
                        put("close", pair.close)
                    })
                }
            })
            put("sentencePunctuation", sentencePunctuation)
            put("thoughtCuePatterns", JSONArray().apply {
                thoughtCuePatterns.forEach(::put)
            })
            put("dialogueMinLength", dialogueMinLength.coerceIn(1, 80))
            put("emphasisMaxLength", emphasisMaxLength.coerceIn(1, 80))
            put("colonCueMaxLength", colonCueMaxLength.coerceIn(1, 80))
            put("mergeCrossParagraphQuote", mergeCrossParagraphQuote)
            put("soundEffectCuePatterns", JSONArray().apply {
                soundEffectCuePatterns.forEach(::put)
            })
            put("soundEffectExcludePatterns", JSONArray().apply {
                soundEffectExcludePatterns.forEach(::put)
            })
            put("soundEffectContextChars", soundEffectContextChars.coerceIn(8, 120))
        }.toString(2)
    }

    companion object {
        val defaultQuotePairs = listOf(
            ReadAloudQuotePair("“", "”"),
            ReadAloudQuotePair("‘", "’"),
            ReadAloudQuotePair("\"", "\""),
            ReadAloudQuotePair("'", "'"),
            ReadAloudQuotePair("「", "」"),
            ReadAloudQuotePair("『", "』")
        )

        val defaultSoundEffectCuePatterns = listOf(
            "吱呀", "砰", "咚", "哐", "啪", "轰", "咔嚓", "咯吱", "哗啦", "嗡",
            "铃声", "脚步声", "敲门声", "开门声", "关门声", "枪声", "雷声", "风声", "雨声"
        )

        val defaultSoundEffectExcludePatterns = listOf(
            "心声", "名声", "声音很", "声音低", "声音冷", "声音沙哑"
        )

        fun current(): ReadAloudPreprocessRuleConfig {
            return parse(AppConfig.aiReadAloudRolePreprocessRules)
        }

        fun parse(json: String): ReadAloudPreprocessRuleConfig {
            return runCatching {
                val root = JSONObject(json)
                ReadAloudPreprocessRuleConfig(
                    // 注意：显式空数组 = 用户关闭该能力（SoundEffectPreprocessor 对空 cue 列表有专门的早退），
                    // 只有「字段缺失」才回落默认值；旧实现用 ifEmpty 会在回读时把用户的「清空」还原成默认。
                    quotePairs = root.optJSONArray("quotePairs")
                        .toQuotePairsOrDefault(defaultQuotePairs),
                    sentencePunctuation = root.optString("sentencePunctuation").ifBlank { "。！？…!?" },
                    thoughtCuePatterns = root.optJSONArray("thoughtCuePatterns")
                        .toStringListOrDefault(listOf("心道", "暗道", "想道", "心想")),
                    dialogueMinLength = root.optInt("dialogueMinLength", 6).coerceIn(1, 80),
                    emphasisMaxLength = root.optInt("emphasisMaxLength", 8).coerceIn(1, 80),
                    colonCueMaxLength = root.optInt("colonCueMaxLength", 24).coerceIn(1, 80),
                    mergeCrossParagraphQuote = root.optBoolean("mergeCrossParagraphQuote", true),
                    soundEffectCuePatterns = root.optJSONArray("soundEffectCuePatterns")
                        .toStringListOrDefault(defaultSoundEffectCuePatterns),
                    soundEffectExcludePatterns = root.optJSONArray("soundEffectExcludePatterns")
                        .toStringListOrDefault(defaultSoundEffectExcludePatterns),
                    soundEffectContextChars = root.optInt("soundEffectContextChars", 28).coerceIn(8, 120)
                )
            }.getOrDefault(ReadAloudPreprocessRuleConfig())
        }

        /**
         * 缺字段（null）→ 默认值；显式空数组 `[]` → 空列表（用户主动关闭）；
         * 有元素但全部非法（空白串/缺 open·close）→ 回落默认值（避免坏配置把能力整块关掉）。
         */
        private fun JSONArray?.toStringListOrDefault(defaults: List<String>): List<String> {
            if (this == null) return defaults
            if (length() == 0) return emptyList()
            return toStringList().ifEmpty { defaults }
        }

        private fun JSONArray?.toQuotePairsOrDefault(
            defaults: List<ReadAloudQuotePair>
        ): List<ReadAloudQuotePair> {
            if (this == null) return defaults
            if (length() == 0) return emptyList()
            return toQuotePairs().ifEmpty { defaults }
        }

        private fun JSONArray?.toQuotePairs(): List<ReadAloudQuotePair> {
            if (this == null) return emptyList()
            val result = mutableListOf<ReadAloudQuotePair>()
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val open = item.optString("open").takeIf { it.isNotBlank() } ?: continue
                val close = item.optString("close").takeIf { it.isNotBlank() } ?: continue
                result += ReadAloudQuotePair(open.take(1), close.take(1))
            }
            return result
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val result = mutableListOf<String>()
            for (index in 0 until length()) {
                optString(index).trim().takeIf { it.isNotBlank() }?.let(result::add)
            }
            return result.distinct()
        }
    }
}

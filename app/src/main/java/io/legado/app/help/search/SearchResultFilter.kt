package io.legado.app.help.search

import io.legado.app.data.entities.SearchBook
import org.json.JSONArray
import org.json.JSONObject

/**
 * CT-04：搜索结果**结果后**二次筛选（纯函数，可单测）。
 *
 * 与既有的 `precisionSearch`（搜索前按书源过滤）互补：本筛选只作用于已返回的结果，
 * 关闭时 `apply` 原样返回，**零行为变化**。
 *
 * 规则（competitor-feature-transfer §CT-04）：
 * - 字数：五档；字数无法解析的结果视为「未知」，筛选时不剔除（避免误伤）
 * - 分类词：优先匹配 `kind` 标签；**完全无标签**才回退标题包含
 */
object SearchResultFilter {

    /** 字数五档（下限含、上限不含） */
    enum class WordCountBucket(val minInclusive: Long, val maxExclusive: Long) {
        UNDER_30W(0, 300_000),
        W30_100W(300_000, 1_000_000),
        W100_300W(1_000_000, 3_000_000),
        W300_500W(3_000_000, 5_000_000),
        OVER_500W(5_000_000, Long.MAX_VALUE);

        companion object {
            fun of(wordCount: Long): WordCountBucket? =
                entries.firstOrNull { wordCount >= it.minInclusive && wordCount < it.maxExclusive }
        }
    }

    data class State(
        val enabled: Boolean = false,
        val buckets: Set<WordCountBucket> = emptySet(),
        val categories: List<String> = emptyList()
    ) {
        val active: Boolean
            get() = enabled && (buckets.isNotEmpty() || categories.isNotEmpty())

        fun toJson(): String {
            val root = JSONObject()
            root.put("enabled", enabled)
            val arr = JSONArray()
            buckets.sortedBy { it.ordinal }.forEach { arr.put(it.name) }
            root.put("buckets", arr)
            val cats = JSONArray()
            categories.forEach { cats.put(it) }
            root.put("categories", cats)
            return root.toString()
        }

        companion object {
            val NONE = State()

            /** 解析失败 → NONE（坏偏好不得让搜索页空白） */
            fun fromJson(raw: String?): State {
                if (raw.isNullOrBlank()) return NONE
                return runCatching {
                    val root = JSONObject(raw)
                    val buckets = mutableSetOf<WordCountBucket>()
                    root.optJSONArray("buckets")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val name = arr.optString(i, "")
                            WordCountBucket.entries.firstOrNull { it.name == name }?.let(buckets::add)
                        }
                    }
                    val cats = mutableListOf<String>()
                    root.optJSONArray("categories")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(cats::add)
                        }
                    }
                    State(root.optBoolean("enabled", false), buckets, cats)
                }.getOrDefault(NONE)
            }
        }
    }

    private val SEPARATORS = Regex("[,，/、|;；\\s]+")

    /**
     * 解析中文字数文本（"120万字"/"1.2亿字"/"5000字"）。
     * @return 字数；无法解析返回 -1
     */
    fun parseWordCount(raw: String?): Long {
        if (raw.isNullOrBlank()) return -1
        val m = Regex("(\\d+(?:\\.\\d+)?)\\s*(亿|万)?").find(raw) ?: return -1
        val value = m.groupValues[1].toDoubleOrNull() ?: return -1
        val unit = m.groupValues[2]
        val multiplier = when (unit) {
            "亿" -> 100_000_000.0
            "万" -> 10_000.0
            else -> 1.0
        }
        return (value * multiplier).toLong()
    }

    /** `kind` 标签拆分（空串 → 空表，表示「完全无标签」） */
    fun tagsOf(book: SearchBook): List<String> =
        book.kind?.split(SEPARATORS)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    private fun matchesCategory(book: SearchBook, word: String): Boolean {
        val tags = tagsOf(book)
        val w = word.lowercase()
        return if (tags.isNotEmpty()) {
            tags.any { it.lowercase().contains(w) }
        } else {
            // 完全无标签才回退标题
            book.name.lowercase().contains(w)
        }
    }

    fun accept(book: SearchBook, state: State): Boolean {
        if (!state.active) return true
        if (state.buckets.isNotEmpty()) {
            val bucket = WordCountBucket.of(parseWordCount(book.wordCount))
            // 字数未知不剔除：宁可多给结果，也不误伤
            if (bucket != null && bucket !in state.buckets) return false
        }
        if (state.categories.isNotEmpty()) {
            if (state.categories.none { matchesCategory(book, it) }) return false
        }
        return true
    }

    /** 关闭筛选时原样返回（引用不变，避免无谓重组） */
    fun apply(books: List<SearchBook>, state: State): List<SearchBook> {
        if (!state.active) return books
        return books.filter { accept(it, state) }
    }
}

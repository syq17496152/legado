package io.legado.app.help.book

import java.util.Locale

object BookTagManagement {

    fun mergeTags(configured: List<String>, existing: List<String>): List<String> {
        val merged = linkedMapOf<String, String>()
        (configured + existing).forEach { rawTag ->
            val tag = rawTag.trim()
            if (tag.isNotEmpty()) {
                merged.putIfAbsent(tag.lowercase(Locale.ROOT), tag)
            }
        }
        return merged.values.toList()
    }

    fun reusableTags(current: List<String>, all: List<String>): List<String> {
        val currentKeys = current.asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        return mergeTags(emptyList(), all).filterNot {
            it.lowercase(Locale.ROOT) in currentKeys
        }
    }

    /** Returns null when the stored value does not need an update. */
    fun updateTag(customTag: String?, tag: String, selected: Boolean): String? {
        // 与 parse/join 一致：先 trim 再比较，否则带首尾空白的标签既勾不上也取消不掉
        val wanted = tag.trim()
        if (wanted.isEmpty()) return null
        val tags = BookTagHelper.parse(customTag).toMutableList()
        val hasTag = tags.any { it.equals(wanted, ignoreCase = true) }
        if (hasTag == selected) return null
        if (selected) {
            tags.add(wanted)
        } else {
            tags.removeAll { it.equals(wanted, ignoreCase = true) }
        }
        return BookTagHelper.join(tags)
    }
}

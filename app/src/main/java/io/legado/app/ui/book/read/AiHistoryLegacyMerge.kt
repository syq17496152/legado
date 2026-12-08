package io.legado.app.ui.book.read

/**
 * AI 阅读历史「新格式 sessions」与「旧格式 records 迁移结果」的合并（纯函数）。
 *
 * 缺陷背景：原实现只要**任意一条**新格式记录存在，就整体忽略旧 `records` 迁移结果；
 * 而真实升级/多设备场景下两者可能同时存在 ⇒ 未被新格式覆盖的旧书历史被永久丢弃
 * （下一次写入即覆盖原始 JSON）。
 *
 * 合并口径（以 `bookUrl` 为身份）：
 * 1. 新格式条目若已有会话（sessions 非空）→ 原样保留；
 * 2. 新格式条目无会话（旧格式反序列化残留）而旧格式有数据 → 用旧格式条目替换；
 * 3. 旧格式独有书籍 → 追加到末尾（去重）。
 */
internal object AiHistoryLegacyMerge {

    fun merge(
        current: List<ReadAiBookHistory>,
        legacy: List<ReadAiBookHistory>
    ): List<ReadAiBookHistory> {
        if (legacy.isEmpty()) return current
        val legacyByUrl = legacy
            .filter { it.bookUrl.isNotBlank() }
            .associateBy { it.bookUrl.trim() }
        val merged = current.map { history ->
            val key = history.bookUrl.trim()
            if (history.sessions.isEmpty()) legacyByUrl[key] ?: history else history
        }.toMutableList()
        val knownUrls = merged.mapTo(mutableSetOf()) { it.bookUrl.trim() }
        legacy.forEach { item ->
            val key = item.bookUrl.trim()
            if (key.isNotBlank() && knownUrls.add(key)) {
                merged.add(item)
            }
        }
        return merged
    }
}

package io.legado.app.tv.search

/**
 * TV 搜索历史（Phase 7.4）：本地最多 20 条、最近优先、去重、可一键清空。
 *
 * 存储与副作用通过构造参数注入（[load]/[save]），便于纯 JVM 单测；
 * 不记录任何设备/时间信息，仅保存关键词本身（隐私口径：不做查询词日志上报）。
 */
class TvSearchHistory(
    private val load: () -> List<String>,
    private val save: (List<String>) -> Unit,
    private val limit: Int = 20
) {

    fun list(): List<String> = load().filter { it.isNotBlank() }.take(limit)

    /** 记录一次搜索：去重（不区分大小写）+ 最近优先 + 截断上限。 */
    fun add(keyword: String): List<String> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return list()
        val current = list().filterNot { it.equals(trimmed, ignoreCase = true) }
        val next = (listOf(trimmed) + current).take(limit)
        save(next)
        return next
    }

    fun clear(): List<String> {
        save(emptyList())
        return emptyList()
    }
}

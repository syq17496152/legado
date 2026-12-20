package io.legado.app.help.source

/**
 * 源分组字符串的纯函数工具（中性层，Kernel 与 UI/测试共用，禁止依赖 UI 包）。
 *
 * 源的 `group` 字段是**逗号串**（一条源可属于多个分组）；`Dao.getByGroup` 用
 * `like '%group%'` 子串匹配，会把「A」误命中「AB」。批量写库前必须用本工具做
 * 「逗号拆分后精确相等」过滤，避免误伤同前缀分组。
 */
object SourceGrouping {

    /** `raw` 的逗号拆分中是否**精确包含** `group`（去空白、大小写敏感）。 */
    fun containsGroup(raw: String?, group: String): Boolean {
        val target = group.trim()
        if (target.isEmpty() || raw.isNullOrBlank()) return false
        return raw.split(',').any { it.trim() == target }
    }

    /**
     * 从分组逗号串中**精确移除** `group` 标签，保留其它分组（源级「移出 / 解散」共用）。
     *
     * 口径与文件夹桌面构建一致：按英文逗号拆分 → 去空白 → 去重保序 → 精确相等移除；
     * 单组源移除后返回空串（回到未分组），子串组名（A / AB）不会互相误伤。
     */
    fun removeGroup(raw: String?, group: String): String {
        val groups = LinkedHashSet<String>()
        if (!raw.isNullOrBlank()) {
            raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { groups.add(it) }
        }
        val target = group.trim()
        if (target.isNotEmpty()) groups.remove(target)
        return groups.joinToString(",")
    }
}

package io.legado.app.ui.feature.folderdesktop

import io.legado.app.help.source.SourceGrouping

/**
 * 文件夹成员写入契约：由三端宿主实现（内部调用 `service/kernel`）。
 * 返回 true 表示写库成功；false 表示校验失败或写库失败（UI 回位并提示）。
 */
interface FolderMembershipOps {

    suspend fun moveToGroup(sourceId: String, targetGroupKey: String): Boolean

    /** 新建文件夹并把 A/B 移入；返回新分组名，失败返回 null。 */
    suspend fun createGroup(sourceIdA: String, sourceIdB: String): String?

    suspend fun mergeGroup(fromKey: String, toKey: String): Boolean

    suspend fun renameGroup(oldKey: String, newKey: String): Boolean

    suspend fun deleteGroup(groupKey: String)
}

/**
 * 分组字符串/位掩码的纯函数工具（单测直接覆盖）。
 *
 * 单归属语义：写入时只保留目标分组。
 */
object FolderGrouping {

    fun splitGroups(raw: String?): LinkedHashSet<String> {
        if (raw.isNullOrBlank()) return LinkedHashSet()
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())
    }

    /** 单归属：直接置为目标分组。 */
    fun assignSingle(raw: String?, target: String): String = target.trim()

    /** 从字符串分组中移除某组，返回逗号串（委托中性层 [SourceGrouping.removeGroup]，避免 Kernel/UI 双实现）。 */
    fun removeGroup(raw: String?, group: String): String =
        SourceGrouping.removeGroup(raw, group)

    /**
     * 展开面板是否应自动收起（回到文件夹看板）。
     *
     * `expandedKey` 为空（未展开）⇒ 不收起；否则当该 key 已不在最新 `items` 中，
     * 或对应条目不再是文件夹 / 成员为空（如删掉最后一个成员）⇒ 收起。
     * 抽成纯函数以便 JVM 行为测试。
     */
    fun shouldCollapseExpanded(
        expandedKey: String?,
        items: Collection<FolderDesktopItem>,
    ): Boolean {
        if (expandedKey == null) return false
        val folder = items.firstOrNull { it.key == expandedKey } as? FolderDesktopItem.Folder
        return folder == null || folder.members.isEmpty()
    }

    /**
     * 生成唯一文件夹名「文件夹 N」；N 从 1 递增，跳过已有名称。
     */
    fun uniqueFolderName(existing: Collection<String>, prefix: String = "文件夹"): String {
        val used = existing.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        var index = 1
        while (true) {
            val candidate = "$prefix $index"
            if (!used.contains(candidate)) return candidate
            index++
        }
    }

    /**
     * 书架位掩码单归属：只清除用户组位，保留其它位。
     *
     * @param current 当前 group 位掩码
     * @param userGroupMask 所有用户组 id 的按位或
     * @param targetGroupId 目标用户组 id
     */
    fun assignSingleMask(current: Long, userGroupMask: Long, targetGroupId: Long): Long =
        (current and userGroupMask.inv()) or targetGroupId
}

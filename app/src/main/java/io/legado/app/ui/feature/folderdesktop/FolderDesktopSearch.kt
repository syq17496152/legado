package io.legado.app.ui.feature.folderdesktop

/**
 * 文件夹桌面搜索过滤纯函数（发现页 R17 与订阅页共用）。
 *
 * 规则（query 去空白、忽略大小写）：
 * 1. 文件夹名命中 ⇒ 该 `Folder` 卡片整体保留（成员/自定义封面不变）；
 * 2. 文件夹名未命中、但**成员名**命中 ⇒ 成员平铺为 `Source` 卡（沿用当前图标档位由调用方保证）；
 * 3. 未分组源名命中 ⇒ 平铺 `Source` 卡；
 * 4. 同一源既在命中文件夹、又自身命中 ⇒ 只在文件夹卡片中出现（不额外平铺）；
 * 5. 空查询 ⇒ 原样返回（保持既有顺序，零额外开销）。
 *
 * 为什么是纯函数：过滤只在内存 List 上做、不查库，便于 JVM 行为测试（含去重/大小写/空查询）。
 */
object FolderDesktopSearch {

    fun filter(allItems: List<FolderDesktopItem>, query: String): List<FolderDesktopItem> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return allItems
        // 第一遍：被整卡保留的文件夹 → 其成员键集合（决定去重优先级：文件夹 > 平铺）
        val keptFolders = allItems.filterIsInstance<FolderDesktopItem.Folder>()
            .filter { it.label.contains(keyword, ignoreCase = true) }
        val keysInKeptFolders = keptFolders
            .flatMap { folder -> folder.members.map { it.key } }
            .toSet()
        // 第二遍：按原顺序产出（保持文件夹自身排序不被过滤打乱）
        val keptFolderKeys = keptFolders.map { it.key }.toSet()
        val emittedFlatKeys = mutableSetOf<String>()
        val result = ArrayList<FolderDesktopItem>(allItems.size)
        allItems.forEach { item ->
            when (item) {
                is FolderDesktopItem.Folder -> {
                    if (item.key in keptFolderKeys) {
                        result.add(item)
                    } else {
                        item.members.forEach { member ->
                            if (!matches(member.tileText, keyword)) return@forEach
                            if (member.key in keysInKeptFolders) return@forEach
                            if (!emittedFlatKeys.add(member.key)) return@forEach
                            result.add(
                                FolderDesktopItem.Source(
                                    id = member.key,
                                    label = member.tileText ?: member.key,
                                    icon = member.icon,
                                    cover = member.cover,
                                    tileText = member.tileText,
                                )
                            )
                        }
                    }
                }

                is FolderDesktopItem.Source -> {
                    if (!matches(item.label, keyword)) return@forEach
                    if (item.id in keysInKeptFolders) return@forEach
                    if (!emittedFlatKeys.add(item.id)) return@forEach
                    result.add(item)
                }
            }
        }
        return result
    }

    private fun matches(text: String?, keyword: String): Boolean =
        text != null && text.contains(keyword, ignoreCase = true)

    /** 展开面板成员默认匹配：tileText 包含关键词（忽略大小写）。 */
    fun defaultMemberMatches(item: FolderMosaicItem, keyword: String): Boolean =
        item.tileText?.contains(keyword, ignoreCase = true) == true

    /**
     * 文件夹展开面板内过滤纯函数（v1.1 UX）：
     * - 空查询原样返回（保持顺序与实例，零额外开销）；
     * - 非空按 [matches] 过滤当前文件夹成员（默认 tileText 忽略大小写包含，书架可传书名/作者）；
     * - 结果为稳定子序列（保持成员原顺序），供面板 LazyGrid 直接渲染。
     */
    fun filterMembers(
        members: List<FolderMosaicItem>,
        query: String,
        matches: (FolderMosaicItem, String) -> Boolean = ::defaultMemberMatches,
    ): List<FolderMosaicItem> {
        val keyword = query.trim()
        if (keyword.isEmpty()) return members
        return members.filter { matches(it, keyword) }
    }
}

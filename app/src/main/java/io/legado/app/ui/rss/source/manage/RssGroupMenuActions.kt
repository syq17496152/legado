package io.legado.app.ui.rss.source.manage

import io.legado.app.ui.widget.compose.AppManagementMenuAction

/**
 * 构建订阅源管理「分组」顶栏菜单的动作列表（纯函数，便于 JVM 侧锁定映射口径）。
 *
 * 顺序契约（2026-11-18 报障修复后保持不变）：分组管理 → 已启用/已禁用/需要登录/未分组 → 各分组。
 * 各分组条目点击后统一以 `group:<分组名>` 作为搜索过滤串。
 */
internal fun buildRssGroupMenuActions(
    groupManageLabel: String,
    filters: List<Pair<String, String>>,
    groups: List<String>,
    onGroupManage: () -> Unit,
    onFilterQuery: (String) -> Unit
): List<AppManagementMenuAction> {
    val actions = ArrayList<AppManagementMenuAction>(1 + filters.size + groups.size)
    actions += AppManagementMenuAction(text = groupManageLabel, onClick = onGroupManage)
    filters.forEach { (label, query) ->
        actions += AppManagementMenuAction(text = label, onClick = { onFilterQuery(query) })
    }
    groups.forEach { group ->
        actions += AppManagementMenuAction(text = group, onClick = { onFilterQuery("group:$group") })
    }
    return actions
}

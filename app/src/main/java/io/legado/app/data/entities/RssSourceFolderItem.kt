package io.legado.app.data.entities

/**
 * 订阅文件夹首屏轻量投影（ADR-09）：仅包含文件夹网格、拖拽分组与长按菜单判定所需字段，
 * 避免为渲染 5000+ 订阅源文件夹而读取 `rssSources` 表中的规则/JS 大字段。
 * 打开源、编辑等需要完整配置的动作按需再查 [RssSource]。
 */
data class RssSourceFolderItem(
    val sourceUrl: String = "",
    val sourceName: String = "",
    val sourceGroup: String? = null,
    val sourceIcon: String = "",
    val type: Int = 0,
    val enabled: Boolean = true,
    val loginUrl: String? = null,
)

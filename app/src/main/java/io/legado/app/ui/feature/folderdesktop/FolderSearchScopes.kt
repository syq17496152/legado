package io.legado.app.ui.feature.folderdesktop

import io.legado.app.data.entities.SourceGroupCover

/**
 * 文件夹展开面板「回车搜索内容」作用域映射纯函数（发现 / 订阅共用）。
 *
 * 背景：
 * - 发现 `SearchActivity` 的 searchScope 走 `SearchScope`：
 *   空=全部；`组名`=按分组；`名称::URL`=单源；`,` 分隔多组；
 * - 订阅 `RssSearchActivity` 的 searchScope 走 `RssSearchScope`：
 *   空=全部；分组名=按分组；`@type:N`=按类型；`@no_group`=未分组（`@` 为保留 token 前缀）。
 *
 * 文件夹 key 直接透传可能撞上上述保留字符 ⇒ 校验失败统一退化为空串（不限定范围），
 * 不修改公共搜索内核协议。纯函数无 Android 依赖，便于 JVM 单测。
 */
object FolderSearchScopes {

    /** 发现文件夹（分组名）→ `SearchScope` 字符串；含 `::` / `,` 或空白退化为 ""（全部）。 */
    fun exploreScope(groupKey: String): String {
        val key = groupKey.trim()
        return if (key.isEmpty() || key.contains("::") || key.contains(",")) "" else key
    }

    /**
     * 订阅文件夹 → `RssSearchScope` 字符串。
     * - 按类型分组（`byType=true`）：type_web/type_image/type_video → `@type:0/1/2`，其它退化为 ""；
     * - 按分组（`byType=false`）：分组名（非空、不以 `@` 开头、不含 `,`），否则退化为 ""。
     */
    fun rssScope(byType: Boolean, folderKey: String): String {
        if (byType) {
            return when (folderKey) {
                SourceGroupCover.KEY_TYPE_WEB -> "@type:0"
                SourceGroupCover.KEY_TYPE_IMAGE -> "@type:1"
                SourceGroupCover.KEY_TYPE_VIDEO -> "@type:2"
                else -> ""
            }
        }
        val key = folderKey.trim()
        return if (key.isEmpty() || key.startsWith("@") || key.contains(",")) "" else key
    }
}

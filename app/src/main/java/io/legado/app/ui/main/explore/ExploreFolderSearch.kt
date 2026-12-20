package io.legado.app.ui.main.explore

import io.legado.app.ui.feature.folderdesktop.FolderDesktopItem
import io.legado.app.ui.feature.folderdesktop.FolderDesktopSearch

/**
 * 发现页「文件夹形态」搜索过滤（兼容入口）。
 *
 * 过滤实现已提升到通用纯函数 [FolderDesktopSearch]（订阅页文件夹形态共用同一套规则）；
 * 本对象保留原签名，避免既有调用方与测试迁移破坏。规则见 [FolderDesktopSearch.filter]。
 */
object ExploreFolderSearch {

    fun filter(allItems: List<FolderDesktopItem>, query: String): List<FolderDesktopItem> =
        FolderDesktopSearch.filter(allItems, query)
}

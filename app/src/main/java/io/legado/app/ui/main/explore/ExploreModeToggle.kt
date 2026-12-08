package io.legado.app.ui.main.explore

import io.legado.app.help.config.AppConfig

/**
 * 发现页右上角「文件夹 / 列表」模式切换的纯逻辑（便于单测，R-04 配对）。
 *
 * 约定：点击图标在「文件夹模式」与「经典列表」之间来回切换；
 * 关闭文件夹时进入经典列表（legacy），开启时保留当前发现模式。
 */
internal object ExploreModeToggle {

    /** 点击后目标是否为文件夹模式：当前是文件夹则关闭，否则开启。 */
    fun nextFolderView(currentFolderView: Boolean): Boolean = !currentFolderView

    /** 图标代表**当前模式**：文件夹模式显示网格图标，列表模式显示列表图标。 */
    fun shouldShowListIcon(folderView: Boolean): Boolean = !folderView

    /** 关闭文件夹后进入经典列表（legacy）；开启文件夹保留原发现模式。 */
    fun discoveryModeAfterToggle(targetFolderView: Boolean, currentMode: String): String =
        if (targetFolderView) currentMode else AppConfig.DISCOVERY_PAGE_MODE_LEGACY
}

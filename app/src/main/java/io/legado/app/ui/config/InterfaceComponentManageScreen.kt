package io.legado.app.ui.config

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.AppTabRow

/**
 * 界面组件管理 Tab 定义（ui-ux-consolidation AD-23）。
 *
 * 五套组件页合并：主题 / 顶栏 / 导航栏 / 封面 / 气泡。
 * 三套包管理 Tab 复用各自 `*Screen` + Manager（应用/导入/导出/删除），完整编辑器仍从旧页深链进入；
 * 封面 / 气泡两页状态轻量，直接在 Tab 内完成。
 */
enum class InterfaceComponentTab(val key: String, val titleRes: Int) {
    THEME(ConfigActivity.TAB_THEME, R.string.theme_list),
    TOPBAR(ConfigActivity.TAB_TOPBAR, R.string.top_bar_manage),
    NAVBAR(ConfigActivity.TAB_NAVBAR, R.string.navigation_bar_manage),
    COVER(ConfigActivity.TAB_COVER, R.string.cover_collection_manage),
    BUBBLE(ConfigActivity.TAB_BUBBLE, R.string.bubble_manage);

    companion object {
        fun fromKey(key: String?): InterfaceComponentTab =
            entries.firstOrNull { it.key == key } ?: THEME
    }
}

/**
 * 合并页外壳：仅负责 Tab 条与内容槽，不重复管理页顶栏（顶栏由 ConfigActivity 的 GlassTopAppBar 承载）。
 * 取色全部经 [rememberAppManagementPalette]，禁止硬编码（G-02）。
 */
@Composable
internal fun InterfaceComponentManageScreen(
    selectedTab: InterfaceComponentTab,
    onTabSelected: (InterfaceComponentTab) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (InterfaceComponentTab) -> Unit
) {
    Column(modifier = modifier.fillMaxSize()) {
        ComponentTabBar(
            tabs = InterfaceComponentTab.entries,
            selectedTab = selectedTab,
            onTabSelected = onTabSelected
        )
        content(selectedTab)
    }
}

/**
 * R14 Tab 归一（2026-12-14）：删掉自绘 `ComponentTabButton`（14% 淡底 + 12dp 圆角 + bodyMedium），
 * 改为唯一 Tab 实现 [AppTabRow]（36dp 胶囊 / 13sp / 选中实心强调色 + 反色文字）。
 */
@Composable
private fun ComponentTabBar(
    tabs: List<InterfaceComponentTab>,
    selectedTab: InterfaceComponentTab,
    onTabSelected: (InterfaceComponentTab) -> Unit
) {
    AppTabRow(
        items = tabs.map { stringResource(it.titleRes) },
        selectedIndex = tabs.indexOf(selectedTab),
        onSelected = { index -> onTabSelected(tabs[index]) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

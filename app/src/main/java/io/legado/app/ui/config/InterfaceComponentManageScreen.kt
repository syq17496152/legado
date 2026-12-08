package io.legado.app.ui.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.lib.theme.composeActionRadius
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.rememberAppManagementPalette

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
    val palette = rememberAppManagementPalette()
    Column(modifier = modifier.fillMaxSize()) {
        ComponentTabBar(
            tabs = InterfaceComponentTab.entries,
            selectedTab = selectedTab,
            palette = palette,
            onTabSelected = onTabSelected
        )
        content(selectedTab)
    }
}

@Composable
private fun ComponentTabBar(
    tabs: List<InterfaceComponentTab>,
    selectedTab: InterfaceComponentTab,
    palette: AppManagementPalette,
    onTabSelected: (InterfaceComponentTab) -> Unit
) {
    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        insidePadding = PaddingValues(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.Start
        ) {
            tabs.forEachIndexed { index, tab ->
                if (index > 0) Spacer(modifier = Modifier.width(4.dp))
                ComponentTabButton(
                    text = stringResource(tab.titleRes),
                    selected = tab == selectedTab,
                    palette = palette,
                    onClick = { onTabSelected(tab) }
                )
            }
        }
    }
}

@Composable
private fun ComponentTabButton(
    text: String,
    selected: Boolean,
    palette: AppManagementPalette,
    onClick: () -> Unit
) {
    val actionRadius = palette.miuix.actionRadius ?: LocalContext.current.composeActionRadius()
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(actionRadius),
        color = if (selected) palette.settings.accent.copy(alpha = 0.14f) else Color.Transparent,
        contentColor = if (selected) palette.settings.accent else palette.settings.primaryText,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Text(
            text = text,
            color = if (selected) palette.settings.accent else palette.settings.primaryText,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

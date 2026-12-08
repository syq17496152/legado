package io.legado.app.ui.widget.components

import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.lib.theme.rememberThemeUiPalette

/**
 * 设置搜索栏（我的页顶部，Rimchars buildVisibleSections 模式的入口；发现/订阅/书源管理等多页共用）
 *
 * 尺寸说明（2026-08-16 收敛）：原实现用 M3 TextField（minHeight=56dp）+ 外层 8dp 上下 padding，
 * 总高约 72dp 在顶部栏场景偏大。改为 BasicTextField 自定义实现，总高约 44dp（40dp 输入区 + 4dp×2
 * 上下留白），与全局字号/圆角 token（AppShapes.Button）统一；接口签名不变，18 处调用点无需改动。
 * 字号走 MaterialTheme.typography.bodyMedium（14sp，与全局刻度 text_14sp 一致），统一由主题管理。
 *
 * 取色说明（topbar-search-entry-align v3，2026-08-28）：背景消费 ThemeUiPalette.searchFieldBackgroundColor
 * （themeSearchFieldBackgroundColor 自定义 key → background_menu 兜底，color.md 取色链）+ 统一 alpha
 * （日 0.18/夜 0.42）与 1dp 描边，对齐 View 侧 TopBarSearchStyle 口径；彻底清除 M3 派生色
 * surfaceVariant（color.md §五禁令 + how-to.md 严禁清单）。
 */
@Composable
fun SettingsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    onSearch: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    /**
     * CE 5.2（可选扩展，默认 null ⇒ 既有调用点零改动）：焦点变化回调。
     * 书源搜索页用它承载原 `SearchView.setOnQueryTextFocusChangeListener` 的语义
     * （聚焦时展示搜索历史、失焦且有结果时收起），避免该页再自建第二套输入框。
     */
    onFocusChanged: ((Boolean) -> Unit)? = null,
    /** Delta v2.1：可选尾槽（如资源中心的「清除」按钮），默认 null 不改既有调用点。 */
    trailing: (@Composable () -> Unit)? = null
) {
    // topbar-search-entry-align v3：palette 槽位取色（自定义 key → background_menu 兜底）+ alpha/描边对齐 View 侧 TopBarSearchStyle
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val isNight = AppConfig.isNightTheme
    val fieldBackground = Color(themeUiPalette.searchFieldBackgroundColor)
        .copy(alpha = if (isNight) 0.42f else 0.18f)
    val fieldStroke = Color(context.primaryTextColor)
        .copy(alpha = if (isNight) 0.10f else 0.08f)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            // U13：取色走主题 palette（原 M3 onSurface 不随自定义主题）
            color = Color(context.primaryTextColor)
        ),
        cursorBrush = SolidColor(Color(context.primaryTextColor)),
        keyboardOptions = if (onSearch != null) KeyboardOptions(imeAction = ImeAction.Search)
        else KeyboardOptions.Default,
        keyboardActions = if (onSearch != null) KeyboardActions(onSearch = { onSearch() })
        else KeyboardActions.Default,
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = Color(context.secondaryTextColor),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder ?: stringResource(R.string.settings_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(context.secondaryTextColor)
                        )
                    }
                    innerTextField()
                }
                if (trailing != null) {
                    Spacer(Modifier.width(4.dp))
                    trailing()
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(40.dp)
            .background(fieldBackground, AppShapes.Search)
            .border(1.dp, fieldStroke, AppShapes.Search)
            // 焦点观察必须排在 focusRequester 之前（在其后的焦点目标上才可被观测到）
            .then(
                if (onFocusChanged != null) {
                    Modifier.onFocusChanged { onFocusChanged(it.isFocused) }
                } else {
                    Modifier
                }
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
    )
}

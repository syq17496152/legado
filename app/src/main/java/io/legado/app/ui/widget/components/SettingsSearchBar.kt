package io.legado.app.ui.widget.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Close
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
import io.legado.app.ui.widget.compose.appEdgeHighlight

/**
 * R18.7：输入条键盘语义单源派生。
 *
 * - 搜索型（页面传了 `onSearch`）⇒ `ImeAction.Search`（回车触发检索）；
 * - 过滤型（就地过滤，无额外动作）⇒ `ImeAction.Done`（回车只收起键盘）。
 *
 * 原实现在过滤型用 `KeyboardOptions.Default`，`singleLine` 下表现为一枚「按了没反应」的
 * 回车键；固定成 `Done` 后语义确定且不引入新行为。
 */
fun resolveImeAction(hasSearch: Boolean): ImeAction =
    if (hasSearch) ImeAction.Search else ImeAction.Done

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
    trailing: (@Composable () -> Unit)? = null,
    /**
     * R18.7（2026-12-15）：内置清除位。`query` 非空时出现，点按清空；
     * 调用方已传 [trailing] 时不重复渲染（避免一枚输入条两个清除入口）。
     */
    clearButton: Boolean = true,
    /**
     * R18.7：键盘语义按「过滤型 / 搜索型」固定——搜索型（传了 [onSearch]）= `Search`，
     * 过滤型 = `Done`（只收起键盘，不触发额外动作）。派生规则见 [resolveImeAction]。
     */
    imeAction: ImeAction = resolveImeAction(onSearch != null)
) {
    // topbar-search-entry-align v3：palette 槽位取色（自定义 key → background_menu 兜底）+ alpha/描边对齐 View 侧 TopBarSearchStyle
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val isNight = AppConfig.isNightTheme
    // R18.6：底色透明度与形状取 AppSearchBarSpec（不再写 0.18/0.42 字面量）
    val fieldBackground = Color(themeUiPalette.searchFieldBackgroundColor).copy(
        alpha = if (isNight) AppSearchBarSpec.FIELD_ALPHA_NIGHT else AppSearchBarSpec.FIELD_ALPHA_DAY
    )
    val fieldStroke = Color(context.primaryTextColor)
        .copy(alpha = if (isNight) 0.10f else 0.08f)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            // R18.6：字号取规格单源（14sp，与全站搜索输入条一致）
            fontSize = AppSearchBarSpec.TextSize,
            // U13：取色走主题 palette（原 M3 onSurface 不随自定义主题）
            color = Color(context.primaryTextColor)
        ),
        cursorBrush = SolidColor(Color(context.primaryTextColor)),
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = if (onSearch != null) KeyboardActions(onSearch = { onSearch() })
        else KeyboardActions.Default,
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppSearchBarSpec.FieldInputPaddingHorizontal),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = Color(context.secondaryTextColor),
                    modifier = Modifier.size(AppSearchBarSpec.IconSize)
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
                } else if (clearButton && query.isNotEmpty()) {
                    // R18.7：内置清除位（Icon 默认 24dp + 8dp/4dp 内距 ⇒ 约 40×32dp 热区，
                    // 受 44dp 输入条规格约束；不写 size() 字面量 ⇒ 与 G-88「显式缩小可点节点」口径区分开）
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.clear),
                        tint = Color(context.secondaryTextColor),
                        modifier = Modifier
                            .clickable(onClick = { onQueryChange("") })
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            // 上下各 2dp 留白 + 40dp 输入区 = 规格总高 44dp（R18.6 前的 4dp 留白偏高 8dp，此处按规格收敛）
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .height(AppSearchBarSpec.FieldHeight - 4.dp)
            .background(fieldBackground, AppSearchBarSpec.FieldShape)
            // R6.2（M3 高光扩展）：输入框顶部柔和高光，与卡片同一配方（白 α6%/4%，墨水屏关闭）；
            // 传 FieldShape 按圆角轮廓裁剪，避免直角高光溢出圆角外成块（面板内搜索框反馈）
            .appEdgeHighlight(shape = AppSearchBarSpec.FieldShape)
            .border(1.dp, fieldStroke, AppSearchBarSpec.FieldShape)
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

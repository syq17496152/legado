package io.legado.app.ui.widget.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.activity.ComponentActivity
import androidx.viewbinding.ViewBinding
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.legado.app.help.config.TopBarConfig
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.rememberAppDialogStyle

/**
 * 菜单动作项，由 [AppMenuSheet] / [AppDropdownMenu] 数据驱动渲染
 *
 * @property icon 图标（ImageVector 源；与 [iconRes] 双源二选一，icon 优先）
 * @property title 标题（调用方传 stringResource，遵守 §6.1 禁硬编码中文）
 * @property tint 图标与文字颜色，默认 null 走主题 onSurfaceVariant
 * @property danger 危险语义（删除/清空等）。**仅管理族列表行的溢出菜单消费**：
 * `SettingsSelectableRow` 把它透传给 `AppManagementMenuAction.danger` 渲染警示色
 * （原状是「行溢出菜单无 danger 通道 ⇒ 删除项只能靠 tint 硬塞色，且经薄壳转换后静默丢失」）。
 * 直接渲染本模型的 `AppMenuSheet` / `AppDropdownMenu` 不消费该字段（沿用 tint 口径），
 * 以免改变其余 30+ 处既有菜单观感。
 * @property checked 勾选态（复选类菜单），null 不显示勾选标记
 * @property onClick 点击回调
 */
data class MenuAction(
    val icon: ImageVector? = null,
    val title: String,
    val tint: androidx.compose.ui.graphics.Color? = null,
    val danger: Boolean = false,
    val checked: Boolean? = null,
    val header: Boolean = false,
    // 顶栏分级语义（topbar-icon-semantics-fix AD-01）：true=固定显示为顶栏一级图标（不进溢出菜单），
    // false=溢出菜单（默认，向后兼容）。消费方：ConfigActivity.ConfigMenuActions（subpage-topbar-unify
    // AD-04 后原 ConfigTopBar 已消灭）；AppMenuSheet/AppDropdownMenu 忽略。
    // 注意：header=true 是溢出菜单内分组标签，不得与 alwaysShow=true 组合。
    val alwaysShow: Boolean = false,
    // W7.2（my-compose-full Delta 3→1）：drawable 资源源（原 MainTopBarView addActionButton 页迁移承载）
    @param:androidx.annotation.DrawableRes val iconRes: Int? = null,
    // W7.2：启用态（原 addActionButton isEnabled 切换承载，false 时图标不响应点击）
    val enabled: Boolean = true,
    /**
     * 行副标题（P1 3.5）：非空时该行升为 56dp 双行（标题 16sp + 副标题 13sp 次级色）。
     * 仅 `AppMenuSheet` 渲染；`AppDropdownMenu` 保持单行（溢出菜单空间有限）。
     */
    val subtitle: String? = null,
    val onClick: () -> Unit
)

/**
 * 长按条目弹出的底部操作面板（L1 层），复用 [AppModalBottomSheet]
 *
 * 数据驱动：传入 [actions] 列表逐项渲染，图标+文字行，触控高度 48dp。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppMenuSheet(
    title: String? = null,
    actions: List<MenuAction>,
    onDismiss: () -> Unit,
    sheetState: androidx.compose.material3.SheetState =
        androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    modifier: Modifier = Modifier,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    // 取色单源（AD-06）：弹层文字/图标一律走 AppDialogStyle 直色（ThemeStore 链），
    // 禁止 MaterialTheme.colorScheme 派生色（其真值取决于宿主是否提供主题作用域，H9/H11 铁律）。
    val dialogStyle = rememberAppDialogStyle()
    AppModalBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = dialogStyle.primaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            )
        }
        if (title != null && actions.isNotEmpty()) {
            HorizontalDivider(
                color = androidx.compose.ui.graphics.Color(
                    io.legado.app.lib.theme.rememberThemeUiPalette().dividerColor
                ),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        actions.forEach { action ->
            if (action.header) {
                Text(
                    text = action.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = action.tint ?: dialogStyle.secondaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        // P1 3.5：分组标签内距 24→16dp（与面板内容对齐，原 24 在窄屏偏左缩进）
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            } else {
                // P1 3.5：单行 48dp / 带副标题 56dp（双行：标题 16sp + 副标题 13sp 次级色）
                val hasSubtitle = !action.subtitle.isNullOrBlank()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (hasSubtitle) 56.dp else 48.dp)
                        .clickable(enabled = action.enabled, onClick = action.onClick)
                        .padding(horizontal = 16.dp)
                ) {
                    MenuActionIcon(
                        action = action,
                        modifier = Modifier.width(24.dp),
                        // 图标与文字同源（不依赖 M3 是否把 contentColor 透传到 LocalContentColor）
                        defaultTint = dialogStyle.primaryText
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = action.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = action.tint ?: dialogStyle.primaryText,
                            maxLines = 1
                        )
                        if (hasSubtitle) {
                            Text(
                                text = action.subtitle.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = dialogStyle.secondaryText,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
        content?.invoke(this)
    }
}

/**
 * 顶栏 action 分级渲染公共组件（subpage-topbar-unify 二期，三页统一顶栏共用）：
 * alwaysShow 且非 header 的一级图标直出，其余进溢出下拉菜单。
 * tint 不显式指定——由宿主顶栏组件（GlassTopAppBar）的 actionIconContentColor
 * （contrastOn 容器色）统一继承（subpage-topbar-unify 红队 R5）。
 */
@Composable
fun RowScope.TopBarActionRow(actions: List<MenuAction>) {
    val primaryActions = actions.filter { it.alwaysShow && !it.header }
    val overflowActions = actions.filter { !it.alwaysShow || it.header }
    var menuExpanded by remember { mutableStateOf(false) }
    // bugfix-0908f 尺寸单源：容器/图标经 TopBarConfig 唯一口径（与主 Tab MainTopBarView 同源）
    val context = LocalContext.current
    val container = TopBarConfig.actionContainerSize(context)
    val icon = TopBarConfig.actionIconSize(context)
    primaryActions.forEach { action ->
        IconButton(
            onClick = action.onClick,
            enabled = action.enabled,
            modifier = Modifier.size(container.dp)
        ) {
            MenuActionIcon(action = action, modifier = Modifier.size(icon.dp))
        }
    }
    if (overflowActions.isNotEmpty()) {
        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(container.dp)) {
                // bugfix-0908f 统一：溢出图标用主 Tab 同款细线资产（与 MainTopBarView 一致）；
                // 顶栏包 §3.2：资产改经 TopBarConfig.Icons 契约取（门禁 20 禁止实现内写死 R.drawable.ic_*）
                Icon(
                    painter = painterResource(TopBarConfig.Icons.more),
                    contentDescription = null,
                    modifier = Modifier.size(icon.dp)
                )
            }
            AppDropdownMenu(
                expanded = menuExpanded,
                onDismiss = { menuExpanded = false },
                actions = overflowActions
            )
        }
    }
}

/**
 * MenuAction 图标双源渲染（W7.2）：icon（ImageVector）优先，fallback iconRes（painterResource）。
 * bugfix-0908f T2：默认 tint 恢复 R5 继承决策——W7.2 双源扩展时误钉 onSurfaceVariant（主题
 * surface 色），顶栏图标既不随容器色对比度也不随日夜切换（真机实锤"颜色不对应"）。改为
 * LocalContentColor.current：M3 TopAppBar 分支=actionIconContentColor，自绘分支=修复后的
 * contentColor 作用域，菜单场景=菜单内容色；显式 action.tint 仍最优先。
 */
@Composable
fun MenuActionIcon(
    action: MenuAction,
    modifier: Modifier = Modifier,
    /**
     * 默认色（可选扩展，默认 null 时既有调用点零改动）：弹层场景传 `AppDialogStyle.primaryText`
     * 以保证**图标与文字同源**且不依赖 M3 `ModalBottomSheet` 是否把 `contentColor` 透传到
     * `LocalContentColor`（AD-06）；顶栏/下拉菜单场景不传 ⇒ 沿用 `LocalContentColor.current` 继承口径。
     */
    defaultTint: Color? = null
) {
    val resolvedTint = action.tint ?: defaultTint ?: LocalContentColor.current
    when {
        action.icon != null -> Icon(
            imageVector = action.icon,
            contentDescription = action.title,
            tint = resolvedTint,
            modifier = modifier
        )
        action.iconRes != null -> Icon(
            painter = androidx.compose.ui.res.painterResource(action.iconRes),
            contentDescription = action.title,
            tint = resolvedTint,
            modifier = modifier
        )
    }
}

/**
 * 运行时顶栏替换（subpage-topbar-unify 二期，共用布局页迁移模式）：
 * 共用布局（如 activity_theme_manage.xml 的 14 页）全部迁移前 XML 的 MainTopBarView
 * 节点必须保留；已迁移页在运行时移除该节点并插入 ComposeView 承载 GlassTopAppBar。
 * 顶栏最终色走 resolvePageBarColorWithAlpha 单源（AD-01 v1.5）。
 *
 * ⚠️ CE-a #8（2026-09-26）后**已无调用点**：14 个共用布局页全部改为「页内直接渲染 GlassTopAppBar」，
 * 共用 XML 亦已退役。本函数保留待「顶栏包 §1/§2」决策是否删除，**禁止新增调用**。
 */
fun ComponentActivity.installGlassTopBar(
    binding: ViewBinding,
    titleProvider: () -> String,
    actionsProvider: () -> List<MenuAction>,
    onBack: () -> Unit
) {
    val container = binding.root as? ViewGroup ?: return
    container.findViewById<View>(io.legado.app.R.id.title_bar)?.let { container.removeView(it) }
    val cv = ComposeView(this).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        // W7.2：通用 LayoutParams（容器 generateLayoutParams 自转换），兼容非 LinearLayout 根布局
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setContent {
            // 宿主主题作用域（AD-01 / G-37）：顶层必须是 LegadoTheme（提供色板）；
            // LegadoComposeTheme 只透传色板并覆盖字体族，仅可作内层字体层。
            LegadoTheme {
                io.legado.app.ui.widget.compose.LegadoComposeTheme {
                    GlassTopAppBar(
                        title = titleProvider(),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = onBack,
                        actions = { TopBarActionRow(actionsProvider()) }
                    )
                }
            }
        }
    }
    container.addView(cv, 0)
}

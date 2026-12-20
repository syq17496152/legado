package io.legado.app.ui.config

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout.LayoutParams as FrameLayoutParams
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.help.config.TopBarConfig
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.MenuActionIcon
import androidx.viewbinding.ViewBinding

/**
 * 设置宿主页（D 类 7.11x：顶栏回退 Archive）。
 * 顶栏统一走 [GlassTopAppBar]（subpage-topbar-unify AD-04：ConfigTopBar 已消灭，
 * Compose 页唯一通用顶栏），Fragment 经 setConfigMenuActions 上报菜单动作，
 * 一级图标直出 + 其余进溢出下拉（MenuAction 适配见 [ConfigMenuActions]）。
 * 主题架构 v2：宿主页豁免主题重建（改色经 ThemeSync 即时换肤），RECREATE 由 BaseActivity 处理。
 */
class ConfigActivity : VMBaseActivity<ViewBinding, ConfigViewModel>() {

    private lateinit var titleComposeView: ComposeView
    private var titleText by mutableStateOf("")
    /**
     * R6.4（T5 大标题收起）：当前子页上报的滚动收起进度（0=展开 20sp，1=收起 18sp）。
     *
     * 由子页（如 [ComposeSettingFragment]）按列表滚动传入，顶栏只改字号不动动作位；
     * 切页时子页会重新上报（首帧即归零），不需要宿主手动复位。
     */
    private var titleCollapseFraction by mutableStateOf(0f)

    /** 子页上报顶栏大标题收起进度（0～1，超界自动夹取）。 */
    fun setPageTitleCollapseFraction(fraction: Float) {
        val normalized = fraction.coerceIn(0f, 1f)
        if (normalized != titleCollapseFraction) {
            titleCollapseFraction = normalized
        }
    }
    // H6: 内部属性用 menuActions（delegate 自动 setter 与下方 setConfigMenuActions 方法 JVM 同名为 clash）
    var menuActions by mutableStateOf<List<MenuAction>>(emptyList())

    fun setConfigMenuActions(actions: List<MenuAction>) {
        if (menuActions != actions) {
            menuActions = actions
        }
    }

    override val binding: ViewBinding by lazy {
        titleText = getString(R.string.setting)
        titleComposeView = ComposeView(this)
        val topBarHost = FrameLayout(this).apply {
            addView(
                titleComposeView,
                FrameLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(
                topBarHost,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                FrameLayout(this@ConfigActivity).apply {
                    id = R.id.configFrameLayout
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            )
        }
        object : ViewBinding {
            override fun getRoot(): View = root
        }
    }
    override val viewModel by viewModels<ConfigViewModel>()

    // 主题架构 v2：设置宿主页豁免主题重建（改色经 ThemeSync 即时换肤，避免活预览页闪屏）
    override val recreateOnThemeChange: Boolean
        get() = false

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        titleComposeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        titleComposeView.setContent {
            // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
            LegadoTheme {
                GlassTopAppBar(
                    title = titleText,
                    navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                    onNavClick = ::supportFinishAfterTransition,
                    // R6.4（T5）：设置页顶栏大标题随列表滚动收起（与书架页同一判据 AppTopBarCollapseSpec）
                    collapseFraction = titleCollapseFraction,
                    actions = { ConfigMenuActions(actions = menuActions) }
                )
            }
        }
        when (val configTag = intent.getStringExtra("configTag")) {
            ConfigTag.OTHER_CONFIG -> replaceFragment(configTag, OtherConfigFragment::class.java)
            // decoration-center-20261204：旧「主题设置」降级为装扮中心 Hub 深链
            ConfigTag.THEME_CONFIG -> openDecorationCenter(configTag)
            ConfigTag.BACKUP_CONFIG -> replaceFragment(configTag, BackupConfigFragment::class.java)
            ConfigTag.AI_CONFIG -> replaceFragment(configTag, AiConfigFragment::class.java)
            // 旧「封面配置」降级为外观细节的封面锚点
            ConfigTag.COVER_CONFIG -> openDecorationAppearance(
                ConfigTag.DECORATION_APPEARANCE,
                DecorationAnchor.APPEARANCE_COVER
            )
            // R39.2：欢迎页独立成页（从「外观细节」迁出，入口收编进「首屏与欢迎」格内）
            ConfigTag.WELCOME_CONFIG -> {
                if (intent.getStringExtra("targetKey").isNullOrBlank()) {
                    val targetKey = intent.getStringExtra(EXTRA_DECORATION_TARGET_KEY)
                        ?: io.legado.app.constant.PreferKey.welcomeShowTime
                    intent.putExtra("targetKey", targetKey)
                }
                replaceFragment(configTag, WelcomeConfigFragment::class.java)
            }
            ConfigTag.PRECISE_MANAGE -> replaceFragment(configTag, PreciseManageFragment::class.java)
            ConfigTag.DISCOVERY_SUBSCRIPTION_CONFIG ->
                replaceFragment(configTag, DiscoverySubscriptionConfigFragment::class.java)
            // video-player-dual-layout：视频播放器全局设置页（路线 B 普通 Fragment）
            ConfigTag.VIDEO_PLAYER -> replaceFragment(configTag, VideoPlayerConfigFragment::class.java)
            // decoration-center-20261204：装扮中心总览（我的页唯一外观入口）
            ConfigTag.DECORATION_CENTER -> openDecorationCenter(configTag)
            // decoration-center-20261204：外观细节子页
            ConfigTag.DECORATION_APPEARANCE -> openDecorationAppearance(configTag)
            // ui-ux-consolidation AD-23 合并页降级为 Hub 分区宫格深链（类保留）
            ConfigTag.INTERFACE_COMPONENT -> openDecorationCenter(
                ConfigTag.DECORATION_CENTER,
                DecorationAnchor.GRID
            )
            else -> finish()
        }
    }

    /** 打开装扮中心 Hub；[tag] 保留调用方原始 Tag（仅用于 Fragment tag 唯一性）。 */
    private fun openDecorationCenter(
        tag: String,
        anchor: String = intent.getStringExtra(EXTRA_DECORATION_ANCHOR).orEmpty()
    ) {
        if (anchor.isNotBlank()) {
            intent.putExtra(EXTRA_DECORATION_ANCHOR, anchor)
        }
        replaceFragment(tag, DecorationCenterFragment::class.java, "$tag:$anchor")
    }

    /**
     * 打开外观细节页。
     *
     * `ComposeSettingFragment` 只从 `activity.intent` 的 `targetKey` 读取定位项，
     * 因此把锚点归一为真实 item key 后再交给宿主（见 [DecorationAnchor.appearanceTargetKey]）。
     */
    private fun openDecorationAppearance(
        tag: String,
        anchor: String = intent.getStringExtra(EXTRA_DECORATION_ANCHOR).orEmpty()
    ) {
        if (anchor.isNotBlank()) {
            intent.putExtra(EXTRA_DECORATION_ANCHOR, anchor)
            if (intent.getStringExtra(EXTRA_DECORATION_TARGET_KEY).isNullOrBlank()) {
                intent.putExtra(EXTRA_DECORATION_TARGET_KEY, anchor)
            }
        }
        replaceFragment(tag, DecorationAppearanceFragment::class.java, "$tag:$anchor")
    }

    override fun setTitle(resId: Int) {
        super.setTitle(resId)
        titleText = getString(resId)
    }

    override fun setTitle(title: CharSequence?) {
        super.setTitle(title)
        titleText = title?.toString().orEmpty()
    }

    /**
     * 替换内容 Fragment。
     *
     * @param configTag 规范化 Tag（写入 intent，保证重建后仍能路由）
     * @param fragmentTag FragmentManager 标签；装扮中心需带锚点避免同 Tag 复用旧实例
     */
    fun <T : Fragment> replaceFragment(
        configTag: String,
        fragmentClass: Class<T>,
        fragmentTag: String = configTag
    ) {
        intent.putExtra("configTag", configTag)
        // 切换目标页时清空上一页上报的菜单，由新页 onViewCreated 上报自己的菜单
        menuActions = emptyList()
        val configFragment = supportFragmentManager.findFragmentByTag(fragmentTag)
            ?: fragmentClass.newInstance()
        supportFragmentManager.beginTransaction()
            .replace(R.id.configFrameLayout, configFragment, fragmentTag)
            .commit()
    }

    override fun observeLiveBus() {
        super.observeLiveBus()
        // RECREATE 订阅上移 BaseActivity（主题架构 v2），此处不再重复订阅
    }

    companion object {
        // AD-23：界面组件管理初始 Tab（由 ThemeConfig/CoverConfig/资源中心等入口指定）
        const val EXTRA_INTERFACE_COMPONENT_TAB = "interfaceComponentTab"
        const val TAB_THEME = "theme"
        const val TAB_TOPBAR = "topbar"
        const val TAB_NAVBAR = "navbar"
        const val TAB_COVER = "cover"
        const val TAB_BUBBLE = "bubble"

        // decoration-center-20261204：Hub / 外观细节锚点与外观定位键
        const val EXTRA_DECORATION_ANCHOR = "decorationAnchor"
        const val EXTRA_DECORATION_TARGET_KEY = "targetKey"
    }

}

/**
 * MenuAction 分级渲染适配（topbar-icon-semantics-fix AD-02 语义平移）：
 * alwaysShow 且非 header 的一级图标直出，其余进溢出下拉菜单。
 * 图标 tint 不显式指定——由 GlassTopAppBar 的 actionIconContentColor（contrastOn 容器色）统一继承，
 * 修复原 ConfigTopBar 混用 palette.primaryText 的半改状态（subpage-topbar-unify 红队 R5）。
 */
@Composable
private fun RowScope.ConfigMenuActions(actions: List<MenuAction>) {
    val primaryActions = actions.filter { it.alwaysShow && !it.header }
    val overflowActions = actions.filter { !it.alwaysShow || it.header }
    var menuExpanded by remember { mutableStateOf(false) }
    // bugfix-0908f 尺寸单源：容器/图标经 TopBarConfig 唯一口径（与主 Tab 同源）
    val context = LocalContext.current
    val container = TopBarConfig.actionContainerSize(context)
    val iconSize = TopBarConfig.actionIconSize(context)
    primaryActions.forEach { action ->
        IconButton(onClick = action.onClick, modifier = Modifier.size(container.dp)) {
            MenuActionIcon(
                action = action,
                modifier = Modifier.size(iconSize.dp)
            )
        }
    }
    if (overflowActions.isNotEmpty()) {
        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(container.dp)) {
                // bugfix-0908f 统一：溢出图标用主 Tab 同款细线资产 ic_more_vert
                Icon(
                    painter = androidx.compose.ui.res.painterResource(io.legado.app.R.drawable.ic_more_vert),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize.dp)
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

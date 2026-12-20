package io.legado.app.ui.config

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKit
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.MainLayoutPresetConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.eink.EinkVisualPolicy
import io.legado.app.help.glide.ImageLoader
import io.legado.app.ui.config.appearance.AppearanceKitSection
import io.legado.app.ui.config.appearance.KitPreviewData
import io.legado.app.ui.config.appearance.buildKitPreviews
import io.legado.app.ui.config.appearance.kitTagLabelRes
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.LegadoComposeTheme
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.releaseComposeImage
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.theme.labelXSmall
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 装扮中心总览页（decoration-center-20261204）。
 *
 * 单页 LazyColumn，区块顺序与锚点一一对应：
 * 预览（preview）→ 一键换装（kits）→ 主界面布局（layout）→ 分区宫格（grid）→ 资源（resources）。
 *
 * 本页只做编排与预览；每类能力均落在唯一管理面（旧管理 Activity / 外观细节子页），
 * 不再出现「Hub → 合并页 → Tab → 子页」的三级结构。
 */
class DecorationCenterFragment : Fragment() {

    private var anchor: String? = null

    private var summaries by mutableStateOf(DecorationSummaries.empty())
    private var kits by mutableStateOf<List<AppearanceKit>>(emptyList())
    private var previews by mutableStateOf<Map<String, KitPreviewData>>(emptyMap())
    private var currentKitId by mutableStateOf("")
    private var loading by mutableStateOf(true)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    LegadoComposeTheme {
                        DecorationCenterScreen(
                            anchor = anchor,
                            loading = loading,
                            summaries = summaries,
                            kits = kits,
                            previews = previews,
                            currentKitId = currentKitId,
                            onModeClick = ::showModeDialog,
                            onApplyKit = ::applyKit,
                            onOpenKitSwitch = ::showKitSwitchDialog,
                            onSelectLayout = ::selectLayout,
                            onOpenActivity = ::openActivity,
                            onOpenAppearance = ::openAppearance,
                            onOpenKitManager = { startActivity<AppearanceKitActivity>() },
                            onOpenResource = ::openResource
                        )
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        anchor = requireActivity().intent?.getStringExtra(ConfigActivity.EXTRA_DECORATION_ANCHOR)
        (activity as? ConfigActivity)?.setTitle(R.string.decoration_center)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        viewLifecycleOwner.lifecycleScope.launch {
            loading = true
            // R43：Hub 只展示「主题套装」（剔除 3 个内置布局伪套件——它们会重置主题且与布局胶囊重复）
            val loadedKits = runCatching {
                // R44：内置「默认」主题卡排最前，与四套导入主题套装并列五张卡
                (AppearanceKitManager.builtinThemeKits() + AppearanceKitManager.importedThemeKits())
                    .filter { AppearanceKitManager.kitComponentTags(it.binding).contains(AppearanceKitManager.TAG_THEME) }
            }.getOrDefault(emptyList())
            val kitPreviews = withContext(Dispatchers.IO) {
                buildKitPreviews(loadedKits)
            }
            val context = requireContext()
            val isNight = AppConfig.isNightTheme
            val appliedDir = context.getPrefString(if (isNight) PreferKey.dNThemeDirName else PreferKey.dThemeDirName)
            val appliedName = context.getPrefString(if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName)
            val prefKitId = runCatching { AppearanceKitManager.currentKitId() }.getOrDefault("")
            kits = loadedKits
            previews = kitPreviews
            // 使用中判定按当前已应用主题命中：手动切到非套件主题时不误高亮过期 pref 套件
            currentKitId = AppearanceKitManager.resolveActiveThemeKitId(
                loadedKits, prefKitId, appliedDir, appliedName, isNight
            ) ?: ""
            summaries = runCatching { loadDecorationSummaries(context) }
                .getOrDefault(DecorationSummaries.empty())
            loading = false
        }
    }

    private fun applyKit(kit: AppearanceKit) {
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching { AppearanceKitManager.apply(requireContext(), kit) }
                .onSuccess {
                    currentKitId = kit.id
                    requireContext().toastOnUi(requireContext().getString(R.string.decoration_kit_applied, kit.name))
                    refresh()
                }
                .onFailure {
                    requireContext().toastOnUi(it.localizedMessage ?: getString(R.string.error))
                }
        }
    }

    /** R43：当前装扮卡「切换套装」→ 统一快选弹层，点选即整套应用。 */
    private fun showKitSwitchDialog() {
        if (kits.isEmpty()) return
        val labels = kits.map { it.name }
        val descriptions = kits.map { kit ->
            val tags = AppearanceKitManager.kitComponentTags(kit.binding)
            if (tags.isEmpty()) kit.summary
            else tags.joinToString(" · ") { getString(kitTagLabelRes(it)) }
        }
        showComposeChoiceListDialog(
            title = getString(R.string.decoration_kit_switch_title),
            labels = labels,
            descriptions = descriptions,
            selectedIndex = kits.indexOfFirst { it.id == currentKitId },
            onSelected = { index -> kits.getOrNull(index)?.let(::applyKit) }
        )
    }

    private fun showModeDialog() {
        val values = listOf("0", "1", "2", "3")
        val labels = listOf(
            getString(R.string.decoration_mode_follow_system),
            getString(R.string.decoration_mode_light),
            getString(R.string.decoration_mode_dark),
            getString(R.string.decoration_mode_eink)
        )
        showComposeChoiceListDialog(
            title = getString(R.string.theme_mode),
            labels = labels,
            selectedIndex = values.indexOf(summaries.themeMode).takeIf { it >= 0 } ?: 0
        ) { index ->
            applyThemeMode(values.getOrElse(index) { "0" })
        }
    }

    /**
     * 日/夜/E-Ink 切换（任务 1.4 / 5.4）。
     *
     * 只写 `themeMode` + `ThemeConfig.applyDayNight`；套装夜间组件的 kit-aware 投影由
     * `AppConfig.onSharedPreferenceChanged` 监听自动完成（AppConfig.kt:142-156），
     * 不在此处重复调用 applyThemePack，避免双写。
     */
    private fun applyThemeMode(value: String) {
        requireContext().putPrefString(PreferKey.themeMode, value)
        ThemeConfig.applyDayNight(requireContext())
        refresh()
    }

    private fun selectLayout(preset: String) {
        val isNight = summaries.isNight
        val topBarDir = requireContext().getPrefString(
            if (isNight) PreferKey.topBarPackageNight else PreferKey.topBarPackageDay,
            "default"
        )
        val navDir = requireContext().getPrefString(
            if (isNight) PreferKey.navigationBarPackageNight else PreferKey.navigationBarPackageDay,
            "default"
        )
        if (needsLayoutResetConfirm(topBarDir, navDir)) {
            showComposeConfirmDialog(
                title = getString(R.string.decoration_section_layout),
                message = getString(R.string.decoration_layout_reset_confirm),
                positiveText = getString(R.string.ok),
                negativeText = getString(R.string.cancel),
                onPositive = { applyLayout(preset) }
            )
        } else {
            applyLayout(preset)
        }
    }

    private fun applyLayout(preset: String) {
        MainLayoutPresetConfig.apply(requireContext(), preset)
        requireContext().toastOnUi(R.string.success)
        refresh()
    }

    private fun openActivity(target: DecorationActivityTarget) {
        when (target) {
            DecorationActivityTarget.THEME_MANAGE -> startActivity<ThemeManageActivity>()
            DecorationActivityTarget.TOP_BAR -> startActivity<TopBarManageActivity>()
            DecorationActivityTarget.NAV_BAR -> startActivity<NavigationBarManageActivity>()
            DecorationActivityTarget.COVER -> startActivity<CoverCollectionManageActivity>()
            DecorationActivityTarget.BUBBLE -> startActivity<BubbleManageActivity>()
            DecorationActivityTarget.FOLDER_COVER -> startActivity<CoverCollectionManageActivity> {
                putExtra(CoverCollectionManageActivity.EXTRA_COVER_TAB, CoverCollectionManageActivity.COVER_TAB_FOLDER)
            }
            DecorationActivityTarget.READER_TEMPLATE -> startActivity<ReaderTemplateManageActivity>()
            DecorationActivityTarget.EPUB_LOADING -> startActivity<EpubLoadingTemplateManageActivity>()
            DecorationActivityTarget.WELCOME -> startActivity<ConfigActivity> {
                putExtra("configTag", ConfigTag.WELCOME_CONFIG)
            }
        }
    }

    private fun openAppearance(anchor: String) {
        startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.DECORATION_APPEARANCE)
            putExtra(ConfigActivity.EXTRA_DECORATION_ANCHOR, anchor)
        }
    }

    private fun openResource(key: String) {
        when (key) {
            DecorationAnchor.DECORATION_RESOURCE_REGISTRY_KEY ->
                startActivity<ResourceRegistryActivity>()

            "shareNoteTemplate" -> startActivity<ShareNoteTemplateManageActivity>()
            "bookInfoManage" -> startActivity<BookInfoManageActivity>()
            "discoverySubscription" -> startActivity<ConfigActivity> {
                putExtra("configTag", ConfigTag.DISCOVERY_SUBSCRIPTION_CONFIG)
            }

            else -> startActivity<ResourceRegistryActivity>()
        }
    }
}

// ===================== 页面组合 =====================

@Composable
internal fun DecorationCenterScreen(
    anchor: String?,
    loading: Boolean,
    summaries: DecorationSummaries,
    kits: List<AppearanceKit>,
    previews: Map<String, KitPreviewData>,
    currentKitId: String,
    onModeClick: () -> Unit,
    onApplyKit: (AppearanceKit) -> Unit,
    onOpenKitSwitch: () -> Unit,
    onSelectLayout: (String) -> Unit,
    onOpenActivity: (DecorationActivityTarget) -> Unit,
    onOpenAppearance: (String) -> Unit,
    onOpenKitManager: () -> Unit,
    onOpenResource: (String) -> Unit,
) {
    val palette = rememberAppManagementPalette()
    val listState = rememberLazyListState()
    val section = DecorationAnchor.hubSectionOf(anchor)
    val anchorIndex = remember(section) { DecorationAnchor.HUB_ORDER.indexOf(section) }
    LaunchedEffect(anchor) {
        if (anchorIndex >= 0) {
            listState.animateScrollToItem(anchorIndex)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, top = 10.dp, end = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = DecorationAnchor.PREVIEW) {
            // Delta v2.1：预览卡 + 主界面布局卡合并为「当前装扮」卡（方案 B）
            DecorationCurrentDressCard(
                summaries = summaries,
                loading = loading,
                palette = palette,
                onModeClick = onModeClick,
                onSwitchKit = if (kits.isEmpty()) null else onOpenKitSwitch,
                onSelectLayout = onSelectLayout
            )
        }
        item(key = DecorationAnchor.KITS) {
            AppearanceKitSection(
                title = stringResource(R.string.decoration_section_theme_kits),
                palette = palette,
                kits = kits,
                previews = previews,
                currentKitId = currentKitId,
                onApply = onApplyKit,
                onEdit = { },
                onDelete = { },
                manageLabel = stringResource(R.string.decoration_kit_manage),
                onManageClick = onOpenKitManager,
                compact = false
            )
        }
        item(key = DecorationAnchor.GRID) {
            DecorationCategoryGrid(
                summaries = summaries,
                palette = palette,
                onOpenActivity = onOpenActivity,
                onOpenAppearance = onOpenAppearance,
                onOpenResource = onOpenResource
            )
        }
        // R39.3：资源区已收编到对应三级页
        // R48：删除宫格下方独立「文件夹封面」入口卡（收口到九宫格「封面」双 Tab 统一页）
    }
}

@Composable
private fun DecorationCurrentDressCard(
    summaries: DecorationSummaries,
    loading: Boolean,
    palette: AppManagementPalette,
    onModeClick: () -> Unit,
    onSwitchKit: (() -> Unit)?,
    onSelectLayout: (String) -> Unit,
) {
    // Delta v2.1（方案 B）：预览卡 + 布局卡合并；E-Ink 下涟漪由统一策略关闭
    val visual = EinkVisualPolicy.of(AppConfig.isEInkMode)
    val radius = palette.miuix.panelRadius ?: 16.dp
    val customHint = stringResource(R.string.decoration_custom_hint)
    val name = if (loading) {
        "…"
    } else {
        summaries.kitName.ifBlank { summaries.themeName }.ifBlank { customHint }
    }
    val subtitle = if (loading) "" else summaries.themeName.ifBlank {
        stringResource(R.string.decoration_mode_follow_system)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 150.dp)
            .clip(RoundedCornerShape(radius))
            .background(Color(palette.settings.row))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 缩略图：E-Ink（themeMode==3，含日间）不加载背景图，仅占位线稿；
        // 高 126dp 恰为卡内高度（min 150 - 上下 padding 24），避免深色主题下同色“消失”并留下底部空白。
        val thumbShape = RoundedCornerShape(palette.miuix.actionRadius ?: 12.dp)
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(126.dp)
                .clip(thumbShape)
                .background(Color(palette.settings.rowPressed))
                .border(
                    width = 1.dp,
                    color = palette.settings.border?.let { Color(it) } ?: palette.settings.divider,
                    shape = thumbShape
                )
        ) {
            if (summaries.themeMode != "3") {
                PreviewBackground(path = summaries.previewBackgroundPath)
            }
            if (summaries.themeMode == "3" || summaries.previewBackgroundPath.isNullOrBlank()) {
                PreviewPlaceholder()
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.decoration_current_label),
                        color = palette.settings.secondaryText,
                        fontSize = 10.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (onSwitchKit != null) {
                        Text(
                            text = stringResource(R.string.decoration_kit_switch),
                            color = palette.settings.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(AppShapes.Capsule)
                                .clickable(onClick = onSwitchKit)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        color = palette.settings.primaryText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    ModeChip(
                        text = modeLabel(summaries.themeMode),
                        palette = palette,
                        indication = if (visual.rippleEnabled) LocalIndication.current else null,
                        onClick = onModeClick
                    )
                }
                Text(
                    text = subtitle,
                    color = palette.settings.secondaryText,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    MainLayoutPresetConfig.PRESET_DEFAULT to R.string.decoration_layout_floating,
                    MainLayoutPresetConfig.PRESET_REGULAR to R.string.decoration_layout_regular,
                    MainLayoutPresetConfig.PRESET_SIDEBAR to R.string.decoration_layout_sidebar
                ).forEach { (value, labelRes) ->
                    LayoutSegment(
                        text = stringResource(labelRes),
                        selected = summaries.layoutPreset == value,
                        palette = palette,
                        indication = if (visual.rippleEnabled) LocalIndication.current else null,
                        onClick = { onSelectLayout(value) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewBackground(path: String?) {
    val palette = rememberAppManagementPalette()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(palette.settings.row))
    ) {
        if (!path.isNullOrBlank()) {
            AndroidView(
                factory = { context ->
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { imageView ->
                    val tag = path
                    if (imageView.tag != tag) {
                        imageView.tag = tag
                        imageView.releaseComposeImage()
                        ImageLoader.load(imageView.context, path).centerCrop().into(imageView)
                    }
                },
                onRelease = { it.releaseComposeImage() },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** 缩略图占位线稿：无背景图或 E-Ink 时可见，避免缩略区与卡面同色而显得空洞。 */
@Composable
private fun PreviewPlaceholder() {
    val palette = rememberAppManagementPalette()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .height(6.dp)
                .clip(AppShapes.rounded(3))
                .background(palette.settings.secondaryText.copy(alpha = 0.35f))
        )
        repeat(3) { index ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (index == 2) 0.7f else 1f)
                    .height(4.dp)
                    .clip(AppShapes.rounded(2))
                    .background(palette.settings.secondaryText.copy(alpha = 0.18f))
            )
        }
    }
}

@Composable
private fun ModeChip(
    text: String,
    palette: AppManagementPalette,
    indication: Indication? = LocalIndication.current,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = AppShapes.Capsule,
        color = palette.settings.accent,
        contentColor = palette.settings.onAccent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .clickable(interactionSource = interaction, indication = indication, onClick = onClick)
            .semantics { contentDescription = "当前显示模式：$text" }
    ) {
        Text(
            text = text,
            color = palette.settings.onAccent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            fontSize = MaterialTheme.typography.bodySmall.fontSize,
            maxLines = 1
        )
    }
}

@Composable
private fun modeLabel(mode: String): String = when (mode) {
    "1" -> stringResource(R.string.decoration_mode_light)
    "2" -> stringResource(R.string.decoration_mode_dark)
    "3" -> stringResource(R.string.decoration_mode_eink)
    else -> stringResource(R.string.decoration_mode_follow_system)
}

@Composable
private fun LayoutSegment(
    text: String,
    selected: Boolean,
    palette: AppManagementPalette,
    indication: Indication?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val radius = palette.miuix.actionRadius ?: 12.dp
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(radius))
            // Delta v2.1：选中态实色 accent + onAccent（AD-15 单源，浅 accent 也有对比）
            .background(if (selected) palette.settings.accent else Color.Transparent)
            .clickable(interactionSource = interaction, indication = indication, onClick = onClick)
            .semantics {
                this.selected = selected
                this.role = Role.RadioButton
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = if (selected) palette.settings.onAccent else palette.settings.primaryText,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

internal data class CategoryCard(
    val anchor: String,
    val titleRes: Int,
    val icon: ImageVector,
    val summary: String,
    val onClick: () -> Unit
)
@Composable
private fun DecorationCategoryGrid(
    summaries: DecorationSummaries,
    palette: AppManagementPalette,
    onOpenActivity: (DecorationActivityTarget) -> Unit,
    onOpenAppearance: (String) -> Unit,
    onOpenResource: (String) -> Unit
) {
    // R39.1：顺序由 DecorationGridOrder 单源驱动（从大到小：主题 → 顶栏 → 导航 → 发现订阅 →
    // 阅读主题 → 外观细节 → 首屏与欢迎 → 封面 → 气泡）；此处按单源顺序逐格构建。
    val cards = DecorationGridOrder.anchors.map { anchor ->
        when (anchor) {
            DecorationAnchor.GRID_THEME -> CategoryCard(
                anchor = DecorationAnchor.GRID_THEME,
                titleRes = R.string.decoration_category_theme,
                icon = Icons.Default.Palette,
                summary = DecorationSummaryFormatter.orDash(summaries.themeName)
            ) { onOpenActivity(DecorationActivityTarget.THEME_MANAGE) }

            DecorationAnchor.GRID_TOPBAR -> CategoryCard(
                anchor = DecorationAnchor.GRID_TOPBAR,
                titleRes = R.string.decoration_category_topbar,
                icon = Icons.Default.ViewAgenda,
                summary = DecorationSummaryFormatter.orDash(summaries.topBarName)
            ) { onOpenActivity(DecorationActivityTarget.TOP_BAR) }

            DecorationAnchor.GRID_NAVBAR -> CategoryCard(
                anchor = DecorationAnchor.GRID_NAVBAR,
                titleRes = R.string.decoration_category_navbar,
                icon = Icons.Default.Navigation,
                summary = DecorationSummaryFormatter.orDash(summaries.navBarName)
            ) { onOpenActivity(DecorationActivityTarget.NAV_BAR) }

            DecorationAnchor.GRID_DISCOVERY -> CategoryCard(
                anchor = DecorationAnchor.GRID_DISCOVERY,
                titleRes = R.string.discovery_subscription_settings_title,
                icon = Icons.Default.RssFeed,
                summary = stringResource(R.string.discovery_subscription_settings_summary)
            ) { onOpenResource("discoverySubscription") }

            DecorationAnchor.GRID_READER -> CategoryCard(
                anchor = DecorationAnchor.GRID_READER,
                titleRes = R.string.decoration_category_reader,
                icon = Icons.Default.MenuBook,
                summary = DecorationSummaryFormatter.orDash(summaries.readerName)
            ) { onOpenActivity(DecorationActivityTarget.READER_TEMPLATE) }

            DecorationAnchor.GRID_APPEARANCE -> CategoryCard(
                anchor = DecorationAnchor.GRID_APPEARANCE,
                titleRes = R.string.decoration_category_appearance,
                icon = Icons.Default.Tune,
                summary = stringResource(R.string.decoration_summary_icon_immersive_alpha)
            ) { onOpenAppearance(DecorationAnchor.APPEARANCE_UI) }

            // R39.2：格名改为「首屏与欢迎」，格内统一承载 首屏开关 + 首屏加载模板 + 欢迎页
            DecorationAnchor.GRID_LOADING -> CategoryCard(
                anchor = DecorationAnchor.GRID_LOADING,
                titleRes = R.string.decoration_category_launch,
                icon = Icons.Default.HourglassEmpty,
                summary = DecorationSummaryFormatter.orDash(summaries.loadingName)
            ) { onOpenActivity(DecorationActivityTarget.EPUB_LOADING) }

            DecorationAnchor.GRID_COVER -> CategoryCard(
                anchor = DecorationAnchor.GRID_COVER,
                titleRes = R.string.decoration_category_cover,
                icon = Icons.Default.Image,
                summary = coverSummary(summaries.coverName, summaries.folderCoverShortName)
            ) { onOpenActivity(DecorationActivityTarget.COVER) }

            DecorationAnchor.GRID_BUBBLE -> CategoryCard(
                anchor = DecorationAnchor.GRID_BUBBLE,
                titleRes = R.string.decoration_category_bubble,
                icon = Icons.Default.ChatBubbleOutline,
                summary = DecorationSummaryFormatter.orDash(summaries.bubbleName)
            ) { onOpenActivity(DecorationActivityTarget.BUBBLE) }

            else -> CategoryCard(
                anchor = anchor,
                titleRes = R.string.decoration_category_appearance,
                icon = Icons.Default.Tune,
                summary = stringResource(R.string.decoration_summary_icon_immersive_alpha)
            ) {}
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.decoration_section_categories),
            color = palette.settings.accent,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(10.dp))
        // 用户裁定（2026-12-04）：固定 3 列 × 3 行九宫格；R39.1 顺序由 DecorationGridOrder 单源驱动
        val columns = 3
        val rows = cards.chunked(columns)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { card ->
                        DecorationCategoryCard(
                            card = card,
                            palette = palette,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * 分区宫格卡（新增组件，已登记 `docs/project-flow/ui-standards/migration-registry.md`）。
 *
 * 取色：卡片面 `palette.settings.row`，图标底 `accent 12%`，文字 `primaryText/secondaryText`。
 */
@Composable
internal fun DecorationCategoryCard(
    card: CategoryCard,
    palette: AppManagementPalette,
    modifier: Modifier = Modifier
) {
    val radius = palette.miuix.panelRadius ?: 14.dp
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = 104.dp)
            .clip(RoundedCornerShape(radius))
            .background(Color(palette.settings.row))
            .clickable(interactionSource = interaction, indication = null, onClick = card.onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Row(
            modifier = Modifier
                .size(30.dp)
                .clip(AppShapes.rounded(9))
                .background(palette.settings.accent.copy(alpha = 0.12f)),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = card.icon,
                contentDescription = null,
                tint = palette.settings.accent,
                modifier = Modifier.size(17.dp)
            )
        }
        Text(
            text = stringResource(card.titleRes),
            color = palette.settings.primaryText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = card.summary,
            color = palette.settings.secondaryText,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// R39.3：DecorationResourceSection / ResourceRow 已删除（资源中心/摘录分享模板/详情页管理
// 收编进「外观细节」三级页的「模板与资源」分组，宫格下方不再保留独立入口）。

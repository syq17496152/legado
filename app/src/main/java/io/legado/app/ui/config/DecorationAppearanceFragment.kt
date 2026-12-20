package io.legado.app.ui.config

import android.net.Uri
import android.os.Build
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.model.BookCover
import io.legado.app.service.kernel.AppSettingsKernel
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingChoiceOption
import io.legado.app.ui.config.compose.SettingChoiceSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSliderSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
import io.legado.app.ui.feature.folderdesktop.FolderGlassSettingsDialog
import io.legado.app.ui.feature.folderdesktop.FolderGlassValues
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.ThemeRebuildCoordinator
import io.legado.app.ui.theme.UiStyle
import io.legado.app.ui.theme.UiStyleStore
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.inputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import io.legado.app.utils.readUri
import io.legado.app.utils.removePref
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 外观细节页（decoration-center-20261204；R39.2 起欢迎页迁出）。
 *
 * 一个宿主承载三组「非主题包」外观项：
 * 1. 界面：启动图标 / 管理栏沉浸 / 导航栏沉浸 / 管理页背景透明度 / 导航栏阴影 / 外观风格；
 * 2. 封面：加载策略 / 封面规则 / 默认封面（日·夜）/ 图集与显示开关（迁自 `CoverConfigFragment`）；
 * 3. 模板与资源：资源中心 / 摘录分享模板 / 书籍信息显示 / 文件夹毛玻璃（R39.3 收编）。
 *
 * R39.2：欢迎页（时长 / 自定义欢迎 / 日·夜欢迎图与文字图标开关）已迁至独立页
 * `WelcomeConfigFragment`，入口收编在「首屏与欢迎」格内，本页不再保留第二处入口。
 */
class DecorationAppearanceFragment : ComposeSettingFragment() {

    override val titleRes: Int = R.string.decoration_appearance_title

    /** 深链锚点只做滚动/高亮，不得自动触发开关（否则会误改用户配置）。 */
    override val autoOpenTargetItem: Boolean = false

    // 滑条拖动中间值回显（渲染层 spec.value 驱动，松手后才提交）
    private var manageBgAlphaDraft: Int? = null
    private var barElevationDraft: Int? = null

    private val requestCodeCover = 311
    private val requestCodeCoverDark = 312

    private val selectImage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            when (it.requestCode) {
                requestCodeCover -> setCoverFromUri(PreferKey.defaultCover, uri)
                requestCodeCoverDark -> setCoverFromUri(PreferKey.defaultCoverDark, uri)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            CoverCollectionManager.load(false)
            CoverCollectionManager.load(true)
            refreshSettings()
        }
    }

    /** 外观锚点 → 分组首项 key（ComposeSettingFragment 只认真实 item key）。 */
    override fun normalizeTargetKey(rawKey: String): String = when (rawKey) {
        DecorationAnchor.APPEARANCE_UI,
        DecorationAnchor.APPEARANCE_COVER,
        DecorationAnchor.APPEARANCE_RESOURCES -> DecorationAnchor.appearanceTargetKey(rawKey)
        // R39.2：欢迎页已迁出本页（独立页），旧锚点回落到界面组首项，避免「找不到目标项」提示
        DecorationAnchor.APPEARANCE_WELCOME -> PreferKey.immersiveManageBar
        else -> rawKey
    }

    override fun buildPageSpec(): SettingPageSpec {
        return SettingPageSpec(
            titleRes = titleRes,
            sections = listOf(
                uiSection(),
                coverFlagsSection(),
                coverDaySection(isNight = false),
                coverDaySection(isNight = true),
                resourceSection()
            )
        )
    }

    // ===================== 界面 =====================

    private fun uiSection(): SettingSectionSpec {
        val context = requireContext()
        val density = context.resources.displayMetrics.density
        val currentElevationDp = (AppConfig.elevation / density).roundToInt().coerceIn(0, 24)
        val uiStyle = UiStyleStore.read()
        return SettingSectionSpec(
            title = getString(R.string.decoration_appearance_section_ui),
            items = listOf(
                SettingChoiceSpec(
                    key = PreferKey.launcherIcon,
                    title = getString(R.string.change_icon),
                    summary = getString(R.string.change_icon_summary),
                    options = iconOptions(),
                    selectedValue = stringSetting(PreferKey.launcherIcon, DEFAULT_LAUNCHER_ICON),
                    visible = Build.VERSION.SDK_INT >= 26,
                    onSelected = { updateStringSetting(PreferKey.launcherIcon, it) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.immersiveManageBar,
                    title = getString(R.string.manage_bar_immersion),
                    summary = getString(R.string.manage_bar_immersion_summary),
                    checked = booleanSetting(PreferKey.immersiveManageBar, true),
                    onCheckedChange = { updateBooleanSetting(PreferKey.immersiveManageBar, it) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.immNavigationBar,
                    title = getString(R.string.imm_navigation_bar),
                    checked = booleanSetting(PreferKey.immNavigationBar, true),
                    onCheckedChange = { updateBooleanSetting(PreferKey.immNavigationBar, it) }
                ),
                SettingSliderSpec(
                    key = PreferKey.manageBgAlpha,
                    title = getString(R.string.manage_bg_alpha),
                    summary = getString(R.string.manage_bg_alpha_summary),
                    value = manageBgAlphaDraft ?: intSetting(PreferKey.manageBgAlpha, 0),
                    valueRange = 0..100,
                    onValueChange = {
                        manageBgAlphaDraft = it
                        refreshSettings()
                    },
                    onValueChangeFinished = {
                        manageBgAlphaDraft?.let { draft ->
                            updateIntSetting(PreferKey.manageBgAlpha, draft)
                        }
                        manageBgAlphaDraft = null
                        refreshSettings()
                        recreateActivities()
                    }
                ),
                SettingSliderSpec(
                    key = PreferKey.barElevation,
                    title = getString(R.string.decoration_appearance_shadow),
                    summary = getString(R.string.bar_elevation),
                    value = barElevationDraft ?: currentElevationDp,
                    valueRange = 0..24,
                    valueFormatter = { "$it dp" },
                    onValueChange = {
                        barElevationDraft = it
                        refreshSettings()
                    },
                    onValueChangeFinished = {
                        barElevationDraft?.let { draft ->
                            AppConfig.elevation = (draft * density).roundToInt()
                        }
                        barElevationDraft = null
                        refreshSettings()
                        recreateActivities()
                    }
                ),
                SettingChoiceSpec(
                    key = PreferKey.uiStyle,
                    title = getString(R.string.ui_style),
                    options = listOf(
                        SettingChoiceOption("classic", getString(R.string.ui_style_classic)),
                        SettingChoiceOption("archive", getString(R.string.ui_style_archive))
                    ),
                    selectedValue = if (uiStyle == UiStyle.Archive) "archive" else "classic",
                    onSelected = {
                        UiStyleStore.write(if (it == "archive") UiStyle.Archive else UiStyle.Classic)
                        recreateActivities()
                    }
                ),
                SettingSwitchSpec(
                    key = PreferKey.mainTabSwitchAnimation,
                    title = getString(R.string.main_tab_switch_animation),
                    summary = getString(R.string.main_tab_switch_animation_summary),
                    checked = booleanSetting(PreferKey.mainTabSwitchAnimation, true),
                    onCheckedChange = { AppSettingsKernel.mainTabSwitchAnimationSave(it) }
                )
            )
        )
    }

    private fun iconOptions(): List<SettingChoiceOption> {
        val entries = resources.getStringArray(R.array.icon_names)
        val values = resources.getStringArray(R.array.icons)
        return values.mapIndexed { index, value ->
            SettingChoiceOption(
                value = value,
                label = entries.getOrElse(index) { value },
                iconName = value
            )
        }
    }

    // ===================== 封面 =====================

    private fun coverFlagsSection(): SettingSectionSpec {
        return SettingSectionSpec(
            title = getString(R.string.decoration_appearance_section_cover),
            items = listOf(
                SettingSwitchSpec(
                    key = PreferKey.loadCoverOnlyWifi,
                    title = getString(R.string.only_wifi),
                    summary = getString(R.string.only_wifi_summary),
                    checked = booleanSetting(PreferKey.loadCoverOnlyWifi, false),
                    onCheckedChange = { updateBooleanSetting(PreferKey.loadCoverOnlyWifi, it) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.loadCoverHighQuality,
                    title = getString(R.string.load_cover_high_quality),
                    summary = getString(R.string.load_cover_high_quality_summary),
                    checked = booleanSetting(PreferKey.loadCoverHighQuality, false),
                    onCheckedChange = { updateBooleanSetting(PreferKey.loadCoverHighQuality, it) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.bookCoverShadow,
                    title = getString(R.string.book_cover_shadow),
                    summary = getString(R.string.book_cover_shadow_summary),
                    checked = booleanSetting(PreferKey.bookCoverShadow, true),
                    searchKeys = listOf("coverShadow", "cover_shadow", "shadow"),
                    onCheckedChange = { updateBooleanSetting(PreferKey.bookCoverShadow, it) }
                ),
                SettingActionSpec(
                    key = "coverRule",
                    title = getString(R.string.cover_rule),
                    summary = getString(R.string.cover_rule_summary),
                    onClick = { showDialogFragment(CoverRuleConfigDialog()) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.useDefaultCover,
                    title = getString(R.string.use_default_cover),
                    summary = getString(R.string.use_default_cover_s),
                    checked = booleanSetting(PreferKey.useDefaultCover, false),
                    onCheckedChange = { updateBooleanSetting(PreferKey.useDefaultCover, it) }
                ),
                SettingActionSpec(
                    key = "coverCollectionManage",
                    title = getString(R.string.cover_collection_manage),
                    summary = getString(R.string.cover_collection_manage),
                    onClick = { startActivity<CoverCollectionManageActivity>() }
                )
            )
        )
    }

    private fun coverDaySection(isNight: Boolean): SettingSectionSpec {
        val collectionKey = if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        val modeKey = if (isNight) PreferKey.coverCollectionModeNight else PreferKey.coverCollectionModeDay
        val defaultCoverKey = if (isNight) PreferKey.defaultCoverDark else PreferKey.defaultCover
        val showNameKey = if (isNight) PreferKey.coverShowNameN else PreferKey.coverShowName
        val showAuthorKey = if (isNight) PreferKey.coverShowAuthorN else PreferKey.coverShowAuthor
        val showName = booleanSetting(showNameKey, true)
        val mode = stringSetting(modeKey, CoverCollectionManager.MODE_RANDOM)
        return SettingSectionSpec(
            title = getString(if (isNight) R.string.night else R.string.day),
            items = listOf(
                SettingActionSpec(
                    key = defaultCoverKey,
                    title = getString(R.string.default_cover),
                    summary = imageSummary(stringSetting(defaultCoverKey, "")),
                    onClick = { showDefaultCoverActions(isNight) }
                ),
                SettingActionSpec(
                    key = collectionKey,
                    title = getString(R.string.cover_collection_select),
                    summary = CoverCollectionManager.cachedName(
                        isNight,
                        stringSetting(collectionKey, "")
                    ) ?: getString(R.string.cover_collection_none),
                    onClick = { selectCoverCollection(isNight) }
                ),
                SettingChoiceSpec(
                    key = modeKey,
                    title = getString(R.string.cover_collection_mode),
                    options = coverModeOptions(),
                    selectedValue = mode,
                    summary = coverModeOptions().firstOrNull { it.value == mode }?.label?.toString().orEmpty(),
                    onSelected = { updateStringSetting(modeKey, it) }
                ),
                // R47：文件夹封面集合——此处为「全局默认」（套件可各自覆盖，入口见装扮中心「文件夹封面」）
                SettingActionSpec(
                    key = if (isNight) PreferKey.folderCoverNight else PreferKey.folderCoverDay,
                    title = getString(R.string.folder_cover_global_select),
                    summary = folderCoverSummary(isNight),
                    onClick = { selectFolderCoverCollection(isNight) }
                ),
                SettingChoiceSpec(
                    key = if (isNight) PreferKey.folderCoverModeNight else PreferKey.folderCoverModeDay,
                    title = getString(R.string.folder_cover_global_mode),
                    options = folderCoverModeOptions(),
                    selectedValue = FolderCoverManager.effectiveMode(isNight),
                    summary = folderCoverModeLabel(FolderCoverManager.effectiveMode(isNight)),
                    onSelected = { value ->
                        FolderCoverManager.setMode(isNight, value)
                        refreshSettings()
                        notifyFolderCoverChanged()
                    }
                ),
                SettingActionSpec(
                    key = if (isNight) PreferKey.folderCoverSpecifiedNight else PreferKey.folderCoverSpecifiedDay,
                    title = getString(R.string.folder_cover_global_specified),
                    summary = folderCoverSpecifiedSummary(isNight),
                    visible = FolderCoverManager.effectiveMode(isNight) == FolderCoverManager.MODE_SPECIFIED,
                    onClick = { selectFolderCoverSpecifiedGlobal(isNight) }
                ),
                SettingSwitchSpec(
                    key = showNameKey,
                    title = getString(R.string.cover_show_name),
                    summary = getString(R.string.cover_show_name_summary),
                    checked = showName,
                    onCheckedChange = { updateBooleanSetting(showNameKey, it) }
                ),
                SettingSwitchSpec(
                    key = showAuthorKey,
                    title = getString(R.string.cover_show_author),
                    summary = getString(R.string.cover_show_author_summary),
                    checked = booleanSetting(showAuthorKey, true),
                    enabled = showName,
                    onCheckedChange = { updateBooleanSetting(showAuthorKey, it) }
                )
            )
        )
    }

    private fun coverModeOptions(): List<SettingChoiceOption> {
        val entries = resources.getStringArray(R.array.cover_collection_mode_entries)
        val values = resources.getStringArray(R.array.cover_collection_mode_values)
        return values.mapIndexed { index, value ->
            SettingChoiceOption(value = value, label = entries.getOrElse(index) { value })
        }
    }

    // ===================== 文件夹封面集合（R45） =====================

    private fun folderCoverModeOptions(): List<SettingChoiceOption> = listOf(
        SettingChoiceOption(FolderCoverManager.MODE_SEQUENCE, getString(R.string.folder_cover_mode_sequence)),
        SettingChoiceOption(FolderCoverManager.MODE_RANDOM, getString(R.string.folder_cover_mode_random)),
        SettingChoiceOption(FolderCoverManager.MODE_SPECIFIED, getString(R.string.folder_cover_mode_specified))
    )

    private fun folderCoverModeLabel(mode: String): String = when (mode) {
        FolderCoverManager.MODE_RANDOM -> getString(R.string.folder_cover_mode_random)
        FolderCoverManager.MODE_SPECIFIED -> getString(R.string.folder_cover_mode_specified)
        else -> getString(R.string.folder_cover_mode_sequence)
    }

    private fun folderCoverLabel(isNight: Boolean, index: Int): String {
        val cover = FolderCoverManager.selectedCover(isNight) ?: return ""
        return FolderCoverManager.labelsFor(cover).getOrNull(index)?.takeIf { it.isNotBlank() }
            ?: getString(R.string.folder_cover_item_default, index + 1)
    }

    private fun folderCoverSummary(isNight: Boolean): String {
        val cover = FolderCoverManager.selectedCover(isNight) ?: return getString(R.string.folder_cover_none)
        return "${cover.name} (${FolderCoverManager.imageFiles(cover).size})"
    }

    private fun folderCoverSpecifiedSummary(isNight: Boolean): String {
        val cover = FolderCoverManager.selectedCover(isNight) ?: return getString(R.string.folder_cover_specified_auto)
        val global = FolderCoverManager.specifiedGlobal(isNight)
        if (global.isBlank()) return getString(R.string.folder_cover_specified_auto)
        val index = FolderCoverManager.imageFiles(cover).indexOf(global)
        return if (index >= 0) folderCoverLabel(isNight, index) else getString(R.string.folder_cover_specified_auto)
    }

    private fun notifyFolderCoverChanged() {
        // R45：ThemeSync.version 让已组合的文件夹封面渲染点立即重组重算；其余事件刷新列表/网页
        io.legado.app.ui.theme.ThemeSync.bump()
        postEvent(EventBus.NOTIFY_MAIN, true)
        postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
    }

    private fun selectFolderCoverCollection(isNight: Boolean) {
        lifecycleScope.launch {
            val entries = FolderCoverManager.loadEntries(isNight)
            val labels = listOf(getString(R.string.folder_cover_none)) +
                entries.map { "${it.cover.name} (${FolderCoverManager.imageFiles(it.cover).size})" }
            val selectedDir = FolderCoverManager.selectedDirName(isNight)
            val selectedIndex = if (selectedDir.isBlank()) {
                0
            } else {
                entries.indexOfFirst { it.cover.dirName == selectedDir }.takeIf { it >= 0 }?.plus(1) ?: 0
            }
            showComposeChoiceListDialog(
                title = getString(R.string.folder_cover_select),
                labels = labels,
                selectedIndex = selectedIndex
            ) { index ->
                val selected = if (index <= 0) null else entries.getOrNull(index - 1)
                // R47：此处仅改全局默认，不改写当前套件 binding/配置（套件配置在管理页单独设置）
                FolderCoverManager.setSelected(isNight, selected?.cover?.dirName)
                refreshSettings()
                notifyFolderCoverChanged()
            }
        }
    }

    private fun selectFolderCoverSpecifiedGlobal(isNight: Boolean) {
        val cover = FolderCoverManager.selectedCover(isNight) ?: return
        val images = FolderCoverManager.imageFiles(cover)
        if (images.isEmpty()) return
        val labels = listOf(getString(R.string.folder_cover_specified_auto)) +
            images.indices.map { folderCoverLabel(isNight, it) }
        val current = FolderCoverManager.specifiedGlobal(isNight)
        val selectedIndex = if (current.isBlank()) 0 else {
            val index = images.indexOf(current)
            if (index >= 0) index + 1 else 0
        }
        showComposeChoiceListDialog(
            title = getString(R.string.folder_cover_specified_global),
            labels = labels,
            selectedIndex = selectedIndex
        ) { index ->
            val chosen = if (index <= 0) null else images.getOrNull(index - 1)
            FolderCoverManager.setSpecifiedGlobal(isNight, chosen)
            refreshSettings()
            notifyFolderCoverChanged()
        }
    }

    private fun selectCoverCollection(isNight: Boolean) {
        lifecycleScope.launch {
            val collections = CoverCollectionManager.load(isNight)
            val labels = listOf(getString(R.string.cover_collection_none)) +
                collections.map { "${it.name} (${it.images.size})" }
            val selectedId = stringSetting(
                if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay,
                ""
            )
            showComposeChoiceListDialog(
                title = getString(R.string.cover_collection_select),
                labels = labels,
                selectedIndex = if (selectedId.isBlank()) {
                    0
                } else {
                    collections.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 }
                        ?.plus(1) ?: -1
                }
            ) { index ->
                val selected = if (index <= 0) null else collections.getOrNull(index - 1)
                CoverCollectionManager.setSelected(isNight, selected?.id)
                lifecycleScope.launch {
                    AppearanceKitManager.syncCurrentCoverCollectionRef(isNight, selected)
                }
                refreshSettings()
                refreshCoverCollection()
            }
        }
    }

    private fun showDefaultCoverActions(isNight: Boolean) {
        val key = if (isNight) PreferKey.defaultCoverDark else PreferKey.defaultCover
        val requestCode = if (isNight) requestCodeCoverDark else requestCodeCover
        if (stringSetting(key, "").isBlank()) {
            launchImagePicker(requestCode)
            return
        }
        showComposeActionListDialog(
            title = getString(R.string.default_cover),
            labels = listOf(getString(R.string.delete), getString(R.string.select_image)),
            dangerIndices = setOf(0),
            negativeText = getString(R.string.cancel),
            onSelected = { index ->
                if (index == 0) {
                    removePref(key)
                    BookCover.upDefaultCover()
                    refreshSettings()
                } else {
                    launchImagePicker(requestCode)
                }
            }
        )
    }

    private fun setCoverFromUri(preferenceKey: String, uri: Uri) {
        readUri(uri) { fileDoc, inputStream ->
            runCatching {
                var file = requireContext().externalFiles
                val suffix = if (fileDoc.name.contains(".9.png", true)) {
                    ".9.png"
                } else {
                    "." + fileDoc.name.substringAfterLast(".")
                }
                val fileName = uri.inputStream(requireContext()).getOrThrow().use {
                    MD5Utils.md5Encode(it) + suffix
                }
                file = FileUtils.createFileIfNotExist(file, "covers", fileName)
                FileOutputStream(file).use { inputStream.copyTo(it) }
                putPrefString(preferenceKey, file.absolutePath)
                BookCover.upDefaultCover()
                refreshSettings()
            }.onFailure {
                appCtx.toastOnUi(it.localizedMessage)
            }
        }
    }

    private fun refreshCoverCollection() {
        BookCover.upDefaultCover()
        postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
        postEvent(EventBus.REFRESH_BOOK_INFO, false)
    }

    // R39.2：欢迎页入口整体迁出（现由 ConfigTag.WELCOME_CONFIG → WelcomeConfigFragment 独立承载，
    // 入口收编在「首屏与欢迎」格内），本页不再保留第二处入口。

    // ===================== 模板与资源 =====================

    private fun resourceSection(): SettingSectionSpec {
        val folderGlass = FolderGlassValues.fromAppConfig()
        val folderGlassSummary = if (folderGlass.enabled) {
            getString(R.string.folder_glass_state_on, folderGlass.level)
        } else {
            getString(R.string.folder_glass_state_off)
        }
        return SettingSectionSpec(
            title = getString(R.string.decoration_section_resources),
            items = listOf(
                SettingActionSpec(
                    key = DecorationAnchor.DECORATION_RESOURCE_REGISTRY_KEY,
                    title = getString(R.string.decoration_resource_center),
                    summary = getString(R.string.decoration_resource_center_summary),
                    onClick = { startActivity<ResourceRegistryActivity>() }
                ),
                SettingActionSpec(
                    key = "shareNoteTemplate",
                    title = getString(R.string.decoration_share_note_template),
                    summary = getString(R.string.decoration_share_note_template_summary),
                    onClick = { startActivity<ShareNoteTemplateManageActivity>() }
                ),
                SettingActionSpec(
                    key = "bookInfoManage",
                    title = getString(R.string.book_info_manage),
                    summary = getString(R.string.book_info_manage_summary),
                    onClick = { startActivity<BookInfoManageActivity>() }
                ),
                // R39.3：原宫格上方「当前装扮」卡里的文件夹毛玻璃入口收编到本三级页
                SettingActionSpec(
                    key = "folderGlass",
                    title = getString(R.string.folder_glass_title),
                    summary = folderGlassSummary,
                    onClick = {
                        showDialogFragment(FolderGlassSettingsDialog.create { refreshSettings() })
                    }
                )
            )
        )
    }

    private fun imageSummary(value: String?): String =
        if (value.isNullOrBlank()) getString(R.string.select_image) else value

    private fun launchImagePicker(requestCode: Int) {
        selectImage.launch {
            this.requestCode = requestCode
            mode = HandleFileContract.IMAGE
        }
    }

    private fun recreateActivities() {
        ThemeRebuildCoordinator.request("decoration-appearance")
    }

    override fun onSettingPreferenceChanged(key: String) {
        when (key) {
            PreferKey.launcherIcon -> LauncherIconHelp.changeIcon(
                stringSetting(PreferKey.launcherIcon, DEFAULT_LAUNCHER_ICON)
            )

            PreferKey.transparentStatusBar,
            PreferKey.immersiveManageBar,
            PreferKey.immNavigationBar -> recreateActivities()

            PreferKey.coverCollectionDay,
            PreferKey.coverCollectionNight,
            PreferKey.defaultCover,
            PreferKey.defaultCoverDark -> refreshSettings()

            PreferKey.coverShowName,
            PreferKey.coverShowNameN -> {
                BookCover.upDefaultCover()
                refreshSettings()
            }

            PreferKey.coverShowAuthor,
            PreferKey.coverShowAuthorN,
            PreferKey.coverCollectionModeDay,
            PreferKey.coverCollectionModeNight,
            PreferKey.bookCoverShadow -> refreshCoverCollection()
        }
    }

    companion object {
        private const val DEFAULT_LAUNCHER_ICON = "ic_launcher"
    }
}

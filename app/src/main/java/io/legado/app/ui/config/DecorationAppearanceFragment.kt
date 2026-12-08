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
import io.legado.app.model.BookCover
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingChoiceOption
import io.legado.app.ui.config.compose.SettingChoiceSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSliderSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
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
 * 外观细节页（decoration-center-20261204）。
 *
 * 一个宿主承载四组「非主题包」外观项：
 * 1. 界面：启动图标 / 管理栏沉浸 / 导航栏沉浸 / 管理页背景透明度 / 导航栏阴影 / 外观风格；
 * 2. 封面：加载策略 / 封面规则 / 默认封面（日·夜）/ 图集与显示开关（迁自 `CoverConfigFragment`）；
 * 3. 欢迎页：时长 / 自定义欢迎 / 日·夜欢迎图与文字图标开关（迁自 `WelcomeConfigFragment`）；
 * 4. 模板与资源：资源中心 / 摘录分享模板 / 书籍信息显示。
 *
 * 旧类 `CoverConfigFragment` / `WelcomeConfigFragment` 保留（深链降级后不再被路由），
 * 本页为唯一用户可达入口，避免三处重复配置（ADR：每类唯一管理面）。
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
    private val requestCodeWelcome = 313
    private val requestCodeWelcomeDark = 314

    private val selectImage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            when (it.requestCode) {
                requestCodeCover -> setCoverFromUri(PreferKey.defaultCover, uri)
                requestCodeCoverDark -> setCoverFromUri(PreferKey.defaultCoverDark, uri)
                requestCodeWelcome -> setWelcomeFromUri(PreferKey.welcomeImage, uri)
                requestCodeWelcomeDark -> setWelcomeFromUri(PreferKey.welcomeImageDark, uri)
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
        DecorationAnchor.APPEARANCE_WELCOME,
        DecorationAnchor.APPEARANCE_RESOURCES -> DecorationAnchor.appearanceTargetKey(rawKey)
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
                welcomeSection(),
                welcomeThemeSection(isNight = false),
                welcomeThemeSection(isNight = true),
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

    // ===================== 欢迎页 =====================

    private fun welcomeSection(): SettingSectionSpec {
        return SettingSectionSpec(
            title = getString(R.string.decoration_appearance_section_welcome),
            items = listOf(
                SettingSliderSpec(
                    key = PreferKey.welcomeShowTime,
                    title = getString(R.string.welcome_show_time),
                    summary = getString(R.string.welcome_show_time_summary),
                    value = intSetting(PreferKey.welcomeShowTime, 0).coerceIn(0, 800),
                    valueRange = 0..800,
                    onValueChange = { updateIntSetting(PreferKey.welcomeShowTime, it) }
                ),
                SettingSwitchSpec(
                    key = PreferKey.customWelcome,
                    title = getString(R.string.custom_welcome),
                    summary = getString(R.string.custom_welcome_summary),
                    checked = booleanSetting(PreferKey.customWelcome, false),
                    onCheckedChange = { updateBooleanSetting(PreferKey.customWelcome, it) }
                )
            )
        )
    }

    private fun welcomeThemeSection(isNight: Boolean): SettingSectionSpec {
        val imageKey = if (isNight) PreferKey.welcomeImageDark else PreferKey.welcomeImage
        val showTextKey = if (isNight) PreferKey.welcomeShowTextDark else PreferKey.welcomeShowText
        val showIconKey = if (isNight) PreferKey.welcomeShowIconDark else PreferKey.welcomeShowIcon
        val requestCode = if (isNight) requestCodeWelcomeDark else requestCodeWelcome
        return SettingSectionSpec(
            title = getString(if (isNight) R.string.night else R.string.day),
            items = listOf(
                SettingActionSpec(
                    key = imageKey,
                    title = getString(R.string.background_image),
                    summary = imageSummary(stringSetting(imageKey, "")),
                    onClick = { showWelcomeImageActions(imageKey, requestCode) }
                ),
                SettingSwitchSpec(
                    key = showTextKey,
                    title = getString(R.string.show_welcome_text),
                    summary = getString(R.string.welcome_text),
                    checked = booleanSetting(showTextKey, true),
                    onCheckedChange = { updateBooleanSetting(showTextKey, it) }
                ),
                SettingSwitchSpec(
                    key = showIconKey,
                    title = getString(R.string.show_icon),
                    summary = getString(R.string.show_default_book_icon),
                    checked = booleanSetting(showIconKey, true),
                    onCheckedChange = { updateBooleanSetting(showIconKey, it) }
                )
            )
        )
    }

    private fun showWelcomeImageActions(key: String, requestCode: Int) {
        if (stringSetting(key, "").isBlank()) {
            launchImagePicker(requestCode)
            return
        }
        showComposeActionListDialog(
            title = getString(R.string.select_image),
            labels = listOf(getString(R.string.delete), getString(R.string.select_image)),
            dangerIndices = setOf(0),
            negativeText = getString(R.string.cancel),
            onSelected = { index ->
                if (index == 0) {
                    removePref(key)
                    BookCover.upDefaultCover()
                } else {
                    launchImagePicker(requestCode)
                }
            }
        )
    }

    private fun setWelcomeFromUri(preferenceKey: String, uri: Uri) {
        putPrefBoolean(PreferKey.customWelcome, true)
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
                // F-P7 按屏幕比例居中裁剪欢迎页图片
                context?.resources?.displayMetrics?.let { dm ->
                    BitmapUtils.cropBitmapToAspectRatio(
                        file.absolutePath,
                        dm.widthPixels,
                        dm.heightPixels
                    )
                }
                putPrefString(preferenceKey, file.absolutePath)
            }.onFailure {
                appCtx.toastOnUi(it.localizedMessage)
            }
        }
    }

    // ===================== 模板与资源 =====================

    private fun resourceSection(): SettingSectionSpec {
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

package io.legado.app.ui.book.read.config

import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSwitchRow
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoComposeTheme
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.showComposeNumberPickerDialog
import io.legado.app.ui.widget.compose.showComposeSingleChoiceDialog
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity

/**
 * 更多阅读设置（偏好面板型弹框迁移 ComposeDialogFragment + AppDialogFrame，设置行按原交互语义重组）
 */
class MoreConfigDialog() : ComposeDialogFragment() {

    override val dialogTheme: Int = R.style.Theme_Legado_ComposeDialog_Bottom
    override val dialogWidth: Int = ViewGroup.LayoutParams.MATCH_PARENT
    override val dialogHeight: Int = ViewGroup.LayoutParams.WRAP_CONTENT
    override val dialogGravity: Int = Gravity.BOTTOM
    override val dialogWindowAnimations: Int = R.style.AnimDialogBottom

    private val slopSquare by lazy { ViewConfiguration.get(requireContext()).scaledTouchSlop }
    private var registeredBottomDialog = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!CanvasRecorderFactory.isSupport) {
            removePref(PreferKey.optimizeRender)
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.run {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawableResource(android.R.color.transparent)
            decorView.setPadding(0, 0, 0, 0)
            val attr = attributes
            attr.dimAmount = 0f
            attr.gravity = Gravity.BOTTOM
            attributes = attr
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (registeredBottomDialog) {
            (activity as? ReadBookActivity)?.let { it.bottomDialog-- }
            registeredBottomDialog = false
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val readActivity = activity as? ReadBookActivity
        val bottomDialog = readActivity?.bottomDialog ?: 0
        val alreadyRegistered = registeredBottomDialog
        val shouldDismissForExistingDialog = !alreadyRegistered && bottomDialog > 0
        if (!alreadyRegistered && readActivity != null) {
            readActivity.bottomDialog = bottomDialog + 1
            registeredBottomDialog = true
        }
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            if (shouldDismissForExistingDialog) {
                post { dismissAllowingStateLoss() }
            }
            setContent {
                // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
                LegadoTheme {
                    if (!shouldDismissForExistingDialog) {
                        LegadoComposeTheme {
                            MoreConfigPanel()
                        }
                    }
                }
            }
        }
    }

    private fun booleanSetting(key: String, defaultValue: Boolean): Boolean {
        return requireContext().getPrefBoolean(key, defaultValue)
    }

    private fun stringSetting(key: String, defaultValue: String): String {
        return requireContext().getPrefString(key, defaultValue) ?: defaultValue
    }

    private fun updateBooleanSetting(key: String, value: Boolean) {
        requireContext().putPrefBoolean(key, value)
    }

    private fun updateStringSetting(key: String, value: String) {
        requireContext().putPrefString(key, value)
    }

    private fun handleSettingChanged(key: String) {
        when (key) {
            PreferKey.readBodyToLh -> activity?.recreate()
            PreferKey.hideStatusBar -> {
                ReadBookConfig.hideStatusBar = booleanSetting(PreferKey.hideStatusBar, false)
                postEvent(EventBus.UP_CONFIG, arrayListOf(0, 2))
            }

            PreferKey.hideNavigationBar -> {
                ReadBookConfig.hideNavigationBar = booleanSetting(PreferKey.hideNavigationBar, false)
                postEvent(EventBus.UP_CONFIG, arrayListOf(0, 2))
            }

            PreferKey.keepLight -> postEvent(key, true)
            PreferKey.textSelectAble -> postEvent(key, booleanSetting(key, true))
            PreferKey.screenOrientation -> {
                (activity as? ReadBookActivity)?.setOrientation()
            }

            PreferKey.textFullJustify,
            PreferKey.textBottomJustify,
            PreferKey.useZhLayout,
            PreferKey.adaptSpecialStyle-> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
            }

            // AD-24 / 9.3：OLED 纯黑开关变更后刷新阅读背景（bgMeanColor / PageView / 导航栏取色）
            PreferKey.oledPureBlack -> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
            }

            PreferKey.showBrightnessView -> {
                postEvent(PreferKey.showBrightnessView, "")
            }

            PreferKey.expandTextMenu -> {
                (activity as? ReadBookActivity)?.textActionMenu?.upMenu()
            }
            PreferKey.contentSelectActions,
            PreferKey.contentSelectDefaultOpen -> {
                (activity as? ReadBookActivity)?.textActionMenu?.upMenu()
            }

            PreferKey.doublePageHorizontal -> {
                ChapterProvider.upLayout()
                ReadBook.loadContent(false)
            }

            // W4-5.6：校对叠加在正文处理入口生效，切换后重载本章（含前后预加载）才可见
            PreferKey.proofreadOverlay -> ReadBook.loadContent(false)

            // 页码清洗 / 语义接回同样只影响正文处理：原先未接线 ⇒ 切换后无任何变化
            PreferKey.cleanPageNoise,
            PreferKey.semanticParagraphMerge -> ReadBook.loadContent(false)

            PreferKey.showReadTitleAddition,
            PreferKey.readMenuAlpha -> {
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }

            PreferKey.progressBarBehavior -> {
                postEvent(EventBus.UP_SEEK_BAR, true)
            }

            PreferKey.noAnimScrollPage -> {
                ReadBook.callBack?.get()?.upPageAnim()
            }

            PreferKey.optimizeRender -> {
                ChapterProvider.upStyle()
                ReadBook.callBack?.get()?.upPageAnim(true)
                ReadBook.loadContent(false)
            }

            PreferKey.paddingDisplayCutouts -> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }
        }
    }

    private fun showPageTouchSlopDialog() {
        showComposeNumberPickerDialog(
            title = getString(R.string.page_touch_slop_dialog_title),
            value = AppConfig.pageTouchSlop,
            minValue = 0,
            maxValue = 9999,
            onValue = {
                AppConfig.pageTouchSlop = it
                postEvent(EventBus.UP_CONFIG, arrayListOf(4))
            }
        )
    }

    private fun showPageTouchClickDialog() {
        showComposeNumberPickerDialog(
            title = getString(R.string.page_touch_click_dialog_title),
            value = AppConfig.pageTouchClick,
            minValue = 0,
            maxValue = 399,
            onValue = {
                AppConfig.pageTouchClick = it
                postEvent(EventBus.UP_CONFIG, arrayListOf(12))
            }
        )
    }

    private fun showReadMenuAlphaDialog(onUpdated: (Int) -> Unit) {
        showComposeNumberPickerDialog(
            title = getString(R.string.read_menu_alpha),
            value = AppConfig.readMenuAlpha,
            minValue = 35,
            maxValue = 100,
            customText = getString(R.string.btn_default_s),
            onCustom = {
                AppConfig.readMenuAlpha = 100
                onUpdated(AppConfig.readMenuAlpha)
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            },
            onValue = {
                AppConfig.readMenuAlpha = it.coerceIn(35, 100)
                onUpdated(AppConfig.readMenuAlpha)
                postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
            }
        )
    }

    @Composable
    private fun MoreConfigPanel() {
        AppDialogFrame(
            title = stringResource(R.string.setting),
            content = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // ===== 基础设置（AD-28：15 项，首屏可见）=====
                    ChoiceRow(
                        key = PreferKey.screenOrientation,
                        title = getString(R.string.screen_direction),
                        entriesRes = R.array.screen_direction_title,
                        valuesRes = R.array.screen_direction_value,
                        defaultValue = "0"
                    )
                    ChoiceRow(
                        key = PreferKey.keepLight,
                        title = getString(R.string.keep_light),
                        entriesRes = R.array.screen_time_out,
                        valuesRes = R.array.screen_time_out_value,
                        defaultValue = "0"
                    )
                    SwitchRow(
                        key = PreferKey.hideStatusBar,
                        title = getString(R.string.pt_hide_status_bar),
                        defaultValue = false
                    )
                    SwitchRow(
                        key = PreferKey.hideNavigationBar,
                        title = getString(R.string.pt_hide_navigation_bar),
                        defaultValue = false
                    )
                    SwitchRow(
                        key = PreferKey.readBodyToLh,
                        title = getString(R.string.read_body_to_lh),
                        defaultValue = true
                    )
                    SwitchRow(
                        key = PreferKey.paddingDisplayCutouts,
                        title = getString(R.string.padding_display_cutouts),
                        defaultValue = false
                    )
                    ChoiceRow(
                        key = PreferKey.doublePageHorizontal,
                        title = getString(R.string.double_page_horizontal),
                        entriesRes = R.array.double_page_title,
                        valuesRes = R.array.double_page_value,
                        defaultValue = "0"
                    )
                    ChoiceRow(
                        key = PreferKey.progressBarBehavior,
                        title = getString(R.string.progress_bar_behavior),
                        entriesRes = R.array.progress_bar_behavior_title,
                        valuesRes = R.array.progress_bar_behavior_value,
                        defaultValue = "page"
                    )
                    // NF-06：四角跟随屏幕圆角（默认开；直角屏/平板/分屏策略自动不裁切）
                    SwitchRow(
                        key = PreferKey.readScreenCorner,
                        title = getString(R.string.read_screen_corner),
                        defaultValue = true
                    )
                    SwitchRow(
                        key = PreferKey.noAnimScrollPage,
                        title = getString(R.string.no_anim_scroll_page),
                        defaultValue = false
                    )
                    SwitchRow(
                        key = PreferKey.autoChangeSource,
                        title = getString(R.string.auto_change_source),
                        defaultValue = true
                    )
                    SwitchRow(
                        key = PreferKey.textSelectAble,
                        title = getString(R.string.selectText),
                        defaultValue = true
                    )
                    SwitchRow(
                        key = PreferKey.showBrightnessView,
                        title = getString(R.string.show_brightness_view),
                        defaultValue = true
                    )
                    // W4-5.16（D3）：翻页三项（类型/速度时长/滚动无动画）统一入口
                    SettingActionRow(
                        title = "翻页设置",
                        summary = "动画类型、速度（时长）与滚动模式的统一设置",
                        onClick = { startActivity<PageTurnSettingsActivity>() }
                    )
                    ChoiceRow(
                        key = PreferKey.clickImgWay,
                        title = getString(R.string.click_image_way),
                        entriesRes = R.array.click_image_way_title,
                        valuesRes = R.array.click_image_way_value,
                        defaultValue = "0"
                    )

                    // ===== 高级设置（AD-28：21 项，默认收起；折叠头显示项数）=====
                    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
                    SettingActionRow(
                        title = if (advancedExpanded) {
                            getString(R.string.uiux_a_advanced_settings)
                        } else {
                            getString(
                                R.string.uiux_a_advanced_settings_count,
                                MoreConfigGroups.ADVANCED.size
                            )
                        },
                        onClick = { advancedExpanded = !advancedExpanded }
                    )
                    if (advancedExpanded) {
                        SwitchRow(
                            key = PreferKey.useZhLayout,
                            title = getString(R.string.use_zh_layout),
                            defaultValue = false
                        )
                        SwitchRow(
                            key = PreferKey.textFullJustify,
                            title = getString(R.string.text_full_justify),
                            defaultValue = true
                        )
                        SwitchRow(
                            key = PreferKey.textBottomJustify,
                            title = getString(R.string.text_bottom_justify),
                            defaultValue = true
                        )
                        SwitchRow(
                            key = PreferKey.adaptSpecialStyle,
                            title = getString(R.string.adapt_special_style),
                            defaultValue = true
                        )
                        // NF-04：正文页码/翻页提示清洗（默认开，关闭即与现状一致）
                        SwitchRow(
                            key = PreferKey.cleanPageNoise,
                            title = getString(R.string.clean_page_noise),
                            defaultValue = true
                        )
                        // NF-08：语义段落接回（默认开，关闭即与改造前逐字节一致）
                        SwitchRow(
                            key = PreferKey.semanticParagraphMerge,
                            title = getString(R.string.semantic_paragraph_merge),
                            defaultValue = true
                        )
                        // W4-5.6（R-NS-05）：叠加 AI 校对 diff（默认关，关闭即与改造前一致）
                        SwitchRow(
                            key = PreferKey.proofreadOverlay,
                            title = getString(R.string.proofread_overlay),
                            defaultValue = false
                        )
                        SwitchRow(
                            key = PreferKey.mouseWheelPage,
                            title = getString(R.string.mouse_wheel_page),
                            defaultValue = true
                        )
                        SwitchRow(
                            key = PreferKey.volumeKeyPage,
                            title = getString(R.string.volume_key_page),
                            defaultValue = true
                        )
                        SwitchRow(
                            key = PreferKey.volumeKeyPageOnPlay,
                            title = getString(R.string.volume_key_page_on_play),
                            defaultValue = false
                        )
                        SwitchRow(
                            key = PreferKey.keyPageOnLongPress,
                            title = getString(R.string.key_page_on_long_press),
                            defaultValue = false
                        )
                        SettingActionRow(
                            title = getString(R.string.page_touch_slop_title),
                            summary = getString(R.string.page_touch_slop_summary, slopSquare.toString()),
                            onClick = ::showPageTouchSlopDialog
                        )
                        SettingActionRow(
                            title = getString(R.string.page_touch_click_title),
                            summary = getString(R.string.page_touch_click_summary),
                            onClick = ::showPageTouchClickDialog
                        )
                        var readMenuAlpha by remember { mutableIntStateOf(AppConfig.readMenuAlpha) }
                        SettingActionRow(
                            title = getString(R.string.read_menu_alpha),
                            summary = getString(R.string.ui_layout_alpha_value, readMenuAlpha),
                            onClick = {
                                showReadMenuAlphaDialog(onUpdated = { readMenuAlpha = it })
                            }
                        )
                        SwitchRow(
                            key = PreferKey.optimizeRender,
                            title = getString(R.string.enable_optimize_render),
                            defaultValue = false,
                            visible = CanvasRecorderFactory.isSupport
                        )
                        SettingActionRow(
                            title = getString(R.string.click_regional_config),
                            onClick = {
                                (activity as? ReadBookActivity)?.showClickRegionalConfig()
                            }
                        )
                        SwitchRow(
                            key = KEY_DISABLE_RETURN_KEY,
                            title = getString(R.string.disable_return_key),
                            defaultValue = false
                        )
                        SettingActionRow(
                            title = getString(R.string.custom_page_key),
                            onClick = {
                                showDialogFragment(PageKeyDialog())
                            }
                        )
                        SwitchRow(
                            key = PreferKey.expandTextMenu,
                            title = getString(R.string.expand_text_menu),
                            defaultValue = false
                        )
                        SettingActionRow(
                            title = getString(R.string.content_select_menu_config),
                            summary = getString(R.string.content_select_menu_config_summary),
                            onClick = {
                                ContentSelectMenuConfigDialog()
                                    .show(childFragmentManager, "contentSelectMenuConfig")
                            }
                        )
                        SwitchRow(
                            key = PreferKey.showReadTitleAddition,
                            title = getString(R.string.show_read_title_addition),
                            defaultValue = true
                        )
                        // 6.2b / 9.7：正文插图超时/重试（默认关，标题已含"慢图超时/单次重试"）
                        SwitchRow(
                            key = PreferKey.imageLoadPolicyEnabled,
                            title = getString(R.string.uiux_a_image_load_policy),
                            defaultValue = false
                        )
                        // 9.3：OLED 纯黑背景（夜间无底图时纯黑，OLED 更省电）
                        SwitchRow(
                            key = PreferKey.oledPureBlack,
                            title = getString(R.string.uiux_a_oled_pure_black),
                            defaultValue = false
                        )
                    }
                }
            },
            actions = {}
        )
    }

    @Composable
    private fun SwitchRow(
        key: String,
        title: String,
        defaultValue: Boolean,
        visible: Boolean = true
    ) {
        if (!visible) return
        var checked by remember { mutableStateOf(booleanSetting(key, defaultValue)) }
        AppDialogSwitchRow(
            text = title,
            checked = checked,
            onCheckedChange = {
                checked = it
                updateBooleanSetting(key, it)
                handleSettingChanged(key)
            }
        )
    }

    @Composable
    private fun ChoiceRow(
        key: String,
        title: String,
        entriesRes: Int,
        valuesRes: Int,
        defaultValue: String
    ) {
        var selectedValue by remember { mutableStateOf(stringSetting(key, defaultValue)) }
        val options = remember(entriesRes, valuesRes) {
            val entries = resources.getStringArray(entriesRes)
            val values = resources.getStringArray(valuesRes)
            values.mapIndexed { index, value ->
                value to entries.getOrElse(index) { value }
            }
        }
        val label = options.firstOrNull { it.first == selectedValue }?.second ?: selectedValue
        SettingActionRow(
            title = title,
            summary = label,
            onClick = {
                showComposeSingleChoiceDialog(
                    title = title,
                    labels = options.map { it.second },
                    selectedIndex = options.indexOfFirst { it.first == selectedValue }.coerceAtLeast(0),
                    positiveText = getString(R.string.ok),
                    negativeText = getString(R.string.cancel),
                    onPositive = { index ->
                        options.getOrNull(index)?.let { option ->
                            selectedValue = option.first
                            updateStringSetting(key, option.first)
                            handleSettingChanged(key)
                        }
                    }
                )
            }
        )
    }

    @Composable
    private fun SettingActionRow(
        title: String,
        summary: String? = null,
        onClick: () -> Unit
    ) {
        val style = rememberAppDialogStyle()
        LegadoMiuixCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            color = style.fieldSurface,
            contentColor = style.primaryText,
            cornerRadius = style.actionRadius,
            insidePadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    color = style.primaryText,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    fontWeight = FontWeight.Medium
                )
                summary?.takeIf { it.isNotBlank() }?.let {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = it,
                        color = style.secondaryText,
                        fontSize = MaterialTheme.typography.bodySmall.fontSize
                    )
                }
            }
        }
    }

    companion object {
        private const val KEY_DISABLE_RETURN_KEY = "disableReturnKey"
    }
}

/**
 * AD-28 / 6.13：阅读设置 36 行分组（基础 15 + 高级 21）。
 * 置于顶层 object（非 MoreConfigDialog 伴生）以便纯 JVM 单测安全加载（不触发 Compose 宿主类初始化）。
 * action 类条目用稳定 token 占位，switch 类复用 PreferKey 常量。
 */
internal object MoreConfigGroups {
    val BASIC = listOf(
        PreferKey.screenOrientation,
        PreferKey.keepLight,
        PreferKey.hideStatusBar,
        PreferKey.hideNavigationBar,
        PreferKey.readBodyToLh,
        PreferKey.paddingDisplayCutouts,
        PreferKey.doublePageHorizontal,
        PreferKey.progressBarBehavior,
        PreferKey.readScreenCorner,
        PreferKey.noAnimScrollPage,
        PreferKey.autoChangeSource,
        PreferKey.textSelectAble,
        PreferKey.showBrightnessView,
        PreferKey.clickImgWay,
        "page_turn_settings"
    )

    val ADVANCED = listOf(
        PreferKey.useZhLayout,
        PreferKey.textFullJustify,
        PreferKey.textBottomJustify,
        PreferKey.adaptSpecialStyle,
        PreferKey.cleanPageNoise,
        PreferKey.semanticParagraphMerge,
        PreferKey.proofreadOverlay,
        PreferKey.mouseWheelPage,
        PreferKey.volumeKeyPage,
        PreferKey.volumeKeyPageOnPlay,
        PreferKey.keyPageOnLongPress,
        "page_touch_slop",
        "page_touch_click",
        "read_menu_alpha",
        PreferKey.optimizeRender,
        "click_regional_config",
        "disableReturnKey",
        "custom_page_key",
        PreferKey.expandTextMenu,
        "content_select_menu_config",
        PreferKey.showReadTitleAddition
    )
}

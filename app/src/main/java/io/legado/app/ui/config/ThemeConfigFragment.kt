package io.legado.app.ui.config

import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import io.legado.app.R
import io.legado.app.ui.theme.ThemeRebuildCoordinator
import io.legado.app.constant.PreferKey
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.EpubLoadingTemplateManager
import io.legado.app.help.config.ThemeConfig
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingChoiceOption
import io.legado.app.ui.config.compose.SettingChoiceSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSliderSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.utils.startActivity

class ThemeConfigFragment : ComposeSettingFragment() {

    override val titleRes: Int = R.string.theme_setting

    // 透明度滑条拖动中间值回显（红队 R1-P1-10：渲染层 spec.value 驱动，无宿主会松手弹回）
    private var manageBgAlphaDraft: Int? = null

    // H6: 三点菜单改由 ConfigActivity 顶栏 AppDropdownMenu 承载（替代 MenuProvider 系统菜单）
    // topbar-icon-semantics-fix 3.1：DarkMode 恢复一级亮度图标（对齐原版 theme_config.xml showAsAction=always）
    // ui-subpage-optimization B1.2：改经 extraMenuActions 上报，避免覆盖基类的页内检索入口
    override fun extraMenuActions(): List<MenuAction> = listOf(
        MenuAction(Icons.Default.DarkMode, getString(R.string.theme_mode), alwaysShow = true) {
            AppConfig.isNightTheme = !AppConfig.isNightTheme
            ThemeConfig.applyDayNight(requireContext())
        }
    )

    override fun buildPageSpec(): SettingPageSpec {
        return SettingPageSpec(
            titleRes = titleRes,
            sections = listOf(
                // A3.6 主题设置组织：原 12 项单列平铺 → 三分区
                // ui-ux-consolidation 3.1：分区标题编码四层（主题模式 / 应用主题 / 界面形态 / 阅读主题），
                // 不改 SettingPageSpec 结构（无 header 槽）也不删任何 item/key（设置搜索依赖 key）。
                // 分区 1：外观与沉浸
                SettingSectionSpec(
                    title = getString(R.string.uiux_b_theme_section_appearance),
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
                            onCheckedChange = {
                                updateBooleanSetting(PreferKey.immersiveManageBar, it)
                            }
                        ),
                        // 管理页背景透明度（ui-theme-governance-polish P6/AD-06）：
                        // 拖动 draft+refreshSettings 实时回显，Finished 提交+RECREATE（拖动中不重建）
                        SettingSliderSpec(
                            key = PreferKey.manageBgAlpha,
                            title = getString(R.string.manage_bg_alpha),
                            summary = getString(R.string.manage_bg_alpha_summary),
                            value = manageBgAlphaDraft
                                ?: intSetting(PreferKey.manageBgAlpha, 0),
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
                        )
                    )
                ),
                // 分区 2：主题与界面形态
                SettingSectionSpec(
                    title = getString(R.string.uiux_b_theme_section_theme_nav),
                    items = listOf(
                        // AD-23：主题/顶栏/导航栏/封面/气泡五个单独入口全部收敛到这一个 Tab 页；
                        // 旧管理页保留深链（通知/资源中心/搜索可直达），设置页不再分别暴露。
                        SettingActionSpec(
                            key = KEY_INTERFACE_COMPONENT_MANAGE,
                            title = getString(R.string.uiux_b_interface_component_manage),
                            summary = getString(R.string.uiux_b_interface_component_manage_summary),
                            searchKeys = listOf("界面组件", "主题管理", "顶栏管理", "导航栏管理", "封面管理", "气泡管理"),
                            onClick = {
                                startActivity<ConfigActivity> {
                                    putExtra("configTag", ConfigTag.INTERFACE_COMPONENT)
                                }
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_DISCOVERY_SUBSCRIPTION_SETTINGS,
                            title = getString(R.string.discovery_subscription_settings_title),
                            summary = getString(R.string.discovery_subscription_settings_summary),
                            onClick = {
                                startActivity<ConfigActivity> {
                                    putExtra("configTag", ConfigTag.DISCOVERY_SUBSCRIPTION_CONFIG)
                                }
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_BOOK_INFO_MANAGE,
                            title = getString(R.string.book_info_manage),
                            summary = getString(R.string.book_info_manage_summary),
                            onClick = { startActivity<BookInfoManageActivity>() }
                        )
                    )
                ),
                // 分区 3：模板与资源
                SettingSectionSpec(
                    title = getString(R.string.uiux_b_theme_section_elements),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_SHARE_NOTE_TEMPLATE_MANAGE,
                            title = "摘录分享模板",
                            summary = "管理正文长按分享图片使用的 HTML 模板",
                            searchKeys = listOf("分享模板", "摘录模板", "笔记模板", "正文分享"),
                            onClick = { startActivity<ShareNoteTemplateManageActivity>() }
                        ),
                        SettingActionSpec(
                            key = KEY_READER_TEMPLATE_MANAGE,
                            title = getString(R.string.uiux_b_reader_template_manage_title),
                            summary = getString(R.string.uiux_b_reader_template_manage_summary),
                            searchKeys = listOf("页面模板", "阅读模板", "排版模板", "正文模板", "模板包"),
                            onClick = { startActivity<ReaderTemplateManageActivity>() }
                        ),
                        // W4-5.19（R-NG-01）：统一资源入口（只读清单；安装/校验/回滚跳各自页面）
                        SettingActionSpec(
                            key = KEY_RESOURCE_REGISTRY,
                            title = "资源中心",
                            summary = "统一查看主题包与阅读模板包的版本、来源与指纹",
                            searchKeys = listOf("资源", "资源中心", "主题包", "模板包", "版本"),
                            onClick = { startActivity<ResourceRegistryActivity>() }
                        ),
                        SettingActionSpec(
                            key = KEY_EPUB_LOADING_TEMPLATE_MANAGE,
                            title = getString(R.string.epub_loading_template_manage),
                            summary = getString(
                                R.string.epub_loading_template_manage_summary,
                                EpubLoadingTemplateManager.selected(requireContext()).name
                            ),
                            searchKeys = listOf("首屏加载", "加载模板", "开书首屏", "首屏模板"),
                            onClick = { startActivity<EpubLoadingTemplateManageActivity>() }
                        ),
                        SettingActionSpec(
                            key = ConfigTag.COVER_CONFIG,
                            title = getString(R.string.cover_config),
                            summary = getString(R.string.cover_config_summary),
                            onClick = {
                                startActivity<ConfigActivity> {
                                    putExtra("configTag", ConfigTag.COVER_CONFIG)
                                }
                            }
                        )
                    )
                )
            )
        )
    }

    override fun onSettingPreferenceChanged(key: String) {
        when (key) {
            PreferKey.launcherIcon -> LauncherIconHelp.changeIcon(
                stringSetting(PreferKey.launcherIcon, DEFAULT_LAUNCHER_ICON)
            )

            PreferKey.transparentStatusBar,
            PreferKey.immersiveManageBar,
            PreferKey.immNavigationBar -> recreateActivities()
        }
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

    private fun recreateActivities() {
        // R-22：统一走重建协调器（400ms 合并 + 2s 冷却），连续调色不再连发 RECREATE 导致页面连闪
        ThemeRebuildCoordinator.request("theme-config")
    }

    companion object {
        private const val DEFAULT_LAUNCHER_ICON = "ic_launcher"
        private const val KEY_INTERFACE_COMPONENT_MANAGE = "interface_component_manage"
        private const val KEY_DISCOVERY_SUBSCRIPTION_SETTINGS = "discoverySubscriptionSettings"
        private const val KEY_BOOK_INFO_MANAGE = "book_info_manage"
        private const val KEY_SHARE_NOTE_TEMPLATE_MANAGE = "share_note_template_manage"
        private const val KEY_READER_TEMPLATE_MANAGE = "reader_template_manage"
        private const val KEY_RESOURCE_REGISTRY = "resource_registry"
        private const val KEY_EPUB_LOADING_TEMPLATE_MANAGE = "epub_loading_template_manage"
    }
}

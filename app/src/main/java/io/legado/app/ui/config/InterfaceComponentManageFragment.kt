package io.legado.app.ui.config

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * 界面组件管理（ui-ux-consolidation AD-23 / 6.8a）。
 *
 * 复用既有 [ConfigActivity] 宿主（顶栏 + 菜单槽 + 管理页背景透明度），只加 [ConfigTag.INTERFACE_COMPONENT] 分支，
 * 不新增 Activity、不改 AndroidManifest。Tab 选中态用 `rememberSaveable`，各 Tab 的滚动/展开态用
 * `SaveableStateHolder` 隔离保存，切换不丢。
 *
 * 6.8a/6.8b 范围：主题 / 顶栏 / 导航栏 / 封面 / 气泡五 Tab 全部接入；前三类复用各自
 * `*Screen` + Manager（列表/应用/导入/导出/删除），完整编辑器仍从旧管理页深链进入。
 */
class InterfaceComponentManageFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val initialTab = InterfaceComponentTab.fromKey(
            activity?.intent?.getStringExtra(ConfigActivity.EXTRA_INTERFACE_COMPONENT_TAB)
        )
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val palette = rememberAppSettingPalette()
                LegadoTheme {
                    var selectedKey by rememberSaveable { mutableStateOf(initialTab.key) }
                    val selectedTab = InterfaceComponentTab.fromKey(selectedKey)
                    val stateHolder = rememberSaveableStateHolder()
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.page)
                    ) {
                        InterfaceComponentManageScreen(
                            selectedTab = selectedTab,
                            onTabSelected = { selectedKey = it.key }
                        ) { tab ->
                            stateHolder.SaveableStateProvider(tab.key) {
                                when (tab) {
                                    InterfaceComponentTab.THEME ->
                                        ThemePackageManageTab(Modifier.fillMaxSize())

                                    InterfaceComponentTab.TOPBAR ->
                                        TopBarPackageManageTab(Modifier.fillMaxSize())

                                    InterfaceComponentTab.NAVBAR ->
                                        NavigationBarPackageManageTab(Modifier.fillMaxSize())

                                    InterfaceComponentTab.COVER ->
                                        CoverCollectionManageTab(Modifier.fillMaxSize())

                                    InterfaceComponentTab.BUBBLE ->
                                        BubbleManageTab(Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? AppCompatActivity)?.setTitle(R.string.uiux_b_interface_component_manage)
    }
}

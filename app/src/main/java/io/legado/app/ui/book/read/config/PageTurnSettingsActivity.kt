package io.legado.app.ui.book.read.config

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.viewbinding.ViewBinding
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.PageAnim
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.utils.PageTurnAnimSpeed

/**
 * W4-5.16（D3）统一「翻页设置」页。
 *
 * 背景：翻页相关输入原本散落在 [ReadStyleDialog]（动画类型）与 [MoreConfigDialog]
 * （滚动无动画开关），而 `PageTurnAnimSpeed` 四档速度**没有 UI 入口**（只有配置读侧）。
 * 本页聚合三项、改动即生效；原对话框保留入口跳转（不破坏既有路径）。
 *
 * 取色：全部走 [rememberAppSettingPalette] 面 token（K2），不硬编码色值。
 */
class PageTurnSettingsActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.attachComposeContent {
            LegadoTheme {
                Column(Modifier.fillMaxSize()) {
                    GlassTopAppBar(
                        title = "翻页设置",
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = { TopBarActionRow(emptyList()) }
                    )
                    PageTurnSettingsScreen()
                }
            }
        }
    }
}

/** 动画类型可选项（与 [ReadStyleDialog.pageAnimOptions] 同一组值与顺序） */
private val pageAnimEntries: List<Pair<Int, String>> = listOf(
    PageAnim.coverPageAnim to "覆盖",
    PageAnim.linkedCoverPageAnim to "联动覆盖",
    PageAnim.slidePageAnim to "滑动",
    PageAnim.simulationPageAnim to "仿真",
    PageAnim.scrollPageAnim to "滚动",
    PageAnim.noAnim to "无动画"
)

private fun speedLabel(tier: Int): String = when (tier) {
    PageTurnAnimSpeed.SLOW -> "慢 · ${PageTurnAnimSpeed.msOf(tier)}ms"
    PageTurnAnimSpeed.STANDARD -> "标准 · ${PageTurnAnimSpeed.msOf(tier)}ms"
    PageTurnAnimSpeed.FAST -> "快 · ${PageTurnAnimSpeed.msOf(tier)}ms"
    else -> "极快 · ${PageTurnAnimSpeed.msOf(tier)}ms"
}

@Composable
private fun PageTurnSettingsScreen() {
    val palette = rememberAppSettingPalette()
    val initialAnim = remember { ReadBook.book?.getPageAnim() ?: ReadBookConfig.pageAnim }
    var selectedAnim by remember { mutableIntStateOf(initialAnim) }
    var speedTier by remember { mutableIntStateOf(AppConfig.pageTurnAnimSpeedTier) }
    var noAnimScroll by remember { mutableStateOf(AppConfig.noAnimScrollPage) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SettingSection(
            title = "翻页动画",
            summary = "当前书的动画档位；修改后立即重排当前章节",
            palette = palette
        ) {
            ChipFlow(
                palette = palette,
                options = pageAnimEntries.map { it.second },
                selectedIndex = pageAnimEntries.indexOfFirst { it.first == selectedAnim }
            ) { index ->
                val anim = pageAnimEntries.getOrNull(index)?.first ?: return@ChipFlow
                if (selectedAnim == anim) return@ChipFlow
                // 与 ReadStyleDialog 一致：书籍级覆盖复位，再写全局档位并立刻生效
                ReadBook.book?.setPageAnim(-1)
                ReadBookConfig.pageAnim = anim
                selectedAnim = anim
                ReadBook.callBack?.get()?.upPageAnim()
                ReadBook.loadContent(false)
            }
        }

        SettingSection(
            title = "动画速度（时长）",
            summary = "四档毫秒值由 PageTurnAnimSpeed 单源映射，非法/缺省回落标准档",
            palette = palette
        ) {
            ChipFlow(
                palette = palette,
                options = (0 until PageTurnAnimSpeed.tierCount).map(::speedLabel),
                selectedIndex = speedTier
            ) { index ->
                if (speedTier == index) return@ChipFlow
                AppConfig.pageTurnAnimSpeedTier = index
                speedTier = index
                // 动画时长在翻页时读取 ⇒ 无需重排正文
            }
        }

        SettingSection(
            title = "滚动模式",
            summary = "滚动翻页时关闭翻页动画（与「更多设置」原开关同一配置键）",
            palette = palette
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(palette.row), RoundedCornerShape(10.dp))
                    .clickable {
                        noAnimScroll = !noAnimScroll
                        AppConfig.noAnimScrollPage = noAnimScroll
                        ReadBook.callBack?.get()?.upPageAnim()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "滚动时不播放动画",
                    color = palette.primaryText,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = noAnimScroll,
                    onCheckedChange = { checked ->
                        noAnimScroll = checked
                        AppConfig.noAnimScrollPage = checked
                        ReadBook.callBack?.get()?.upPageAnim()
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = palette.accent)
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingSection(
    title: String,
    summary: String,
    palette: AppSettingPalette,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = palette.primaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = summary,
            color = palette.secondaryText,
            fontSize = 12.sp
        )
        content()
    }
}

@Composable
private fun ChipFlow(
    palette: AppSettingPalette,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    // 选项数量固定（≤6），单行 Row 即可；溢出交给外层滚动，避免引入额外布局依赖
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Text(
                text = label,
                color = if (selected) palette.accent else palette.secondaryText,
                fontSize = 12.sp,
                modifier = Modifier
                    .background(
                        if (selected) palette.accent.copy(alpha = 0.12f) else Color(palette.row),
                        RoundedCornerShape(50)
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

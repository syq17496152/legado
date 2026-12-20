package io.legado.app.ui.feature.folderdesktop

import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.service.kernel.AppSettingsKernel
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.subtitleLarge
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.LegadoMiuixSlider
import io.legado.app.ui.widget.compose.LegadoMiuixSwitch
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.ui.widget.components.AppShapes
import kotlin.math.roundToInt

/**
 * 文件夹毛玻璃设置值（三处入口共享）。
 *
 * 写入统一走 [AppConfig]（与 `sourceMargin`/`bookGroupStyle` 同口径），
 * 由 `rememberFolderGlassSpec` 监听 Pref 变化即时重组，无需重启或事件总线。
 */
data class FolderGlassValues(
    val enabled: Boolean,
    val level: Int,
    val panelLiquid: Boolean,
    /** 页面底压暗 0–100（0 = 完全透出壁纸）。 */
    val pageDim: Int = 0,
) {
    fun applyToConfig() {
        // G-77：UI 不得直接给 AppConfig 赋值，统一经内核写偏好
        AppSettingsKernel.folderGlassSave(
            enabled = enabled,
            level = level.coerceIn(0, 100),
            panelLiquid = panelLiquid,
            pageDim = pageDim.coerceIn(0, 100),
        )
    }

    companion object {
        fun fromAppConfig() = FolderGlassValues(
            enabled = AppConfig.folderGlassEnabled,
            level = AppConfig.folderGlassLevel,
            panelLiquid = AppConfig.folderPanelLiquidGlass,
            pageDim = AppConfig.folderGlassPageDim,
        )
    }
}

/** 面板液态开关是否对该设备可见（低于 Android 13 不显示）。 */
fun isFolderPanelLiquidGlassAvailable(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/**
 * 共享设置区块：开关 + 强度滑条 + 面板液态开关。
 * 书架布局、书源/订阅布局、装扮中心三处复用，避免各写一套导致漂移。
 */
@Composable
fun FolderGlassSettingSection(
    style: AppDialogStyle,
    values: FolderGlassValues,
    onValuesChange: (FolderGlassValues) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FolderGlassSwitchRow(
            label = stringResource(R.string.folder_glass_switch),
            checked = values.enabled,
            style = style,
            onCheckedChange = { onValuesChange(values.copy(enabled = it)) }
        )
        if (values.enabled) {
            FolderGlassSliderRow(
                title = stringResource(R.string.folder_glass_level),
                value = values.level,
                style = style,
                onValueChange = { onValuesChange(values.copy(level = it)) }
            )
            FolderGlassSliderRow(
                title = stringResource(R.string.folder_glass_page_dim),
                value = values.pageDim,
                style = style,
                onValueChange = { onValuesChange(values.copy(pageDim = it)) }
            )
            if (isFolderPanelLiquidGlassAvailable()) {
                FolderGlassSwitchRow(
                    label = stringResource(R.string.folder_glass_panel_liquid),
                    checked = values.panelLiquid,
                    style = style,
                    onCheckedChange = { onValuesChange(values.copy(panelLiquid = it)) }
                )
            }
        }
        Text(
            text = stringResource(R.string.folder_glass_scope_hint),
            color = style.secondaryText,
            fontSize = MaterialTheme.typography.labelSmall.fontSize,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FolderGlassSwitchRow(
    label: String,
    checked: Boolean,
    style: AppDialogStyle,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(style.actionRadius),
        color = style.surface,
        contentColor = style.primaryText,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                color = style.primaryText,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            LegadoMiuixSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                palette = style.toMiuixPalette(),
            )
        }
    }
}

@Composable
private fun FolderGlassSliderRow(
    title: String,
    value: Int,
    style: AppDialogStyle,
    onValueChange: (Int) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(style.actionRadius),
        color = style.surface,
        contentColor = style.primaryText,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    color = style.primaryText,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = AppShapes.Capsule,
                    color = style.accent.copy(alpha = 0.12f),
                    contentColor = style.accent,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                ) {
                    Text(
                        text = value.toString(),
                        color = style.accent,
                        fontSize = MaterialTheme.typography.bodySmall.fontSize,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
            LegadoMiuixSlider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 100)) },
                palette = style.toMiuixPalette(),
                modifier = Modifier.height(28.dp),
                valueRange = 0f..100f,
                steps = 99,
            )
        }
    }
}

/**
 * 独立设置弹框（装扮中心入口使用）。
 * 布局弹框则直接内嵌 [FolderGlassSettingSection]，保证三处控件与写入完全一致。
 */
class FolderGlassSettingsDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Form
    override val dialogGravity: Int = Gravity.CENTER
    override val dialogWindowAnimations: Int = R.style.AnimDialogCenter

    private var onChanged: (() -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    val style = rememberAppDialogStyle()
                    var values by remember { mutableStateOf(FolderGlassValues.fromAppConfig()) }
                    val spec = FolderGlassDialogSpec()
                    CompositionLocalProvider(
                        LocalTextStyle provides LocalTextStyle.current.copy(
                            fontFamily = style.bodyFontFamily
                        )
                    ) {
                        LegadoMiuixCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 18.dp),
                            color = style.surface,
                            contentColor = style.primaryText,
                            cornerRadius = style.panelRadius,
                            insidePadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = stringResource(R.string.folder_glass_title),
                                    color = style.primaryText,
                                    fontSize = MaterialTheme.typography.subtitleLarge.fontSize,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = style.titleFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = spec.contentMaxHeight)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(spec.sectionGap),
                                ) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(style.actionRadius),
                                        color = style.fieldSurface,
                                        tonalElevation = 0.dp,
                                        shadowElevation = 0.dp,
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            FolderGlassSettingSection(
                                                style = style,
                                                values = values,
                                                onValuesChange = { values = it },
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LegadoMiuixActionButton(
                                        text = stringResource(android.R.string.cancel),
                                        palette = style.toMiuixPalette(),
                                        onClick = { dismissAllowingStateLoss() },
                                        modifier = Modifier.width(92.dp),
                                        cornerRadius = style.actionRadius,
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    LegadoMiuixActionButton(
                                        text = stringResource(android.R.string.ok),
                                        palette = style.toMiuixPalette(),
                                        onClick = {
                                            values.applyToConfig()
                                            onChanged?.invoke()
                                            dismissAllowingStateLoss()
                                        },
                                        modifier = Modifier.width(108.dp),
                                        primary = true,
                                        cornerRadius = style.actionRadius,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private data class FolderGlassDialogSpec(
        val contentMaxHeight: androidx.compose.ui.unit.Dp = 460.dp,
        val sectionGap: androidx.compose.ui.unit.Dp = 8.dp,
    )

    companion object {
        fun create(onChanged: () -> Unit = {}): FolderGlassSettingsDialog =
            FolderGlassSettingsDialog().apply { this.onChanged = onChanged }
    }
}
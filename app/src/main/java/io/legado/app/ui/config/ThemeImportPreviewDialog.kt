package io.legado.app.ui.config

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.rememberAppManagementPalette

/**
 * R27.3/R27.6 导入前预览：顶栏 / 列表 / 详情三处缩略预览 + 底材降级提示 + 应用/取消。
 *
 * R27.6 扩展：支持日/夜/OLED 环境切换与「当前主题 vs 新主题」并排对比；
 * 仅在用户点「应用」后才真正执行（调用方在应用前抓 [io.legado.app.help.config.ThemeApplySnapshotStore] 快照）；
 * 点「取消」不产生任何应用副作用。
 */
@Composable
internal fun ThemeImportPreviewDialog(
    themeName: String,
    preview: ThemePreviewData,
    currentPreview: ThemePreviewData? = null,
    newPreviewForMode: ((ThemePreviewMode) -> ThemePreviewData)? = null,
    currentPreviewForMode: ((ThemePreviewMode) -> ThemePreviewData)? = null,
    backdropHint: String? = null,
    validationHint: String? = null,
    onApply: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = rememberAppManagementPalette()
    val miuix = palette.miuix
    var mode by remember { mutableStateOf(ThemePreviewMode.DAY) }
    val resolvedNew = newPreviewForMode?.invoke(mode) ?: preview
    val resolvedCurrent = currentPreviewForMode?.invoke(mode) ?: currentPreview
    val compare = resolvedCurrent != null
    // R25.7：使用平台 Dialog 窗口语义 ⇒ 焦点被困在弹层内，关闭后由系统恢复到触发控件
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ComposeColor.Black.copy(alpha = 0.54f)),
        contentAlignment = Alignment.Center
    ) {
        LegadoMiuixCard(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.86f),
            color = miuix.surface,
            contentColor = miuix.primaryText,
            cornerRadius = miuix.panelRadius ?: 20.dp,
            insidePadding = PaddingValues(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.theme_preview_title),
                    color = miuix.primaryText,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (themeName.isNotBlank()) {
                    Text(
                        text = themeName,
                        color = miuix.secondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!validationHint.isNullOrBlank()) {
                    // R27.6：仅观感钳制的一条可读提示（作者字段明细不进用户界面）
                    Text(
                        text = validationHint,
                        color = miuix.secondaryText,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
                // R27.6：日/夜/OLED 环境切换
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemePreviewMode.values().forEach { item ->
                        val label = when (item) {
                            ThemePreviewMode.DAY -> stringResource(R.string.theme_preview_env_day)
                            ThemePreviewMode.NIGHT -> stringResource(R.string.theme_preview_env_night)
                            ThemePreviewMode.OLED -> stringResource(R.string.theme_preview_env_oled)
                        }
                        LegadoMiuixActionButton(
                            text = label,
                            palette = miuix,
                            onClick = { mode = item },
                            modifier = Modifier.weight(1f),
                            primary = item == mode,
                            cornerRadius = miuix.actionRadius,
                            minHeight = 40.dp
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (compare) {
                        if (!backdropHint.isNullOrBlank()) {
                            Text(
                                text = backdropHint,
                                color = miuix.secondaryText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        PreviewTile(label = stringResource(R.string.theme_preview_top_bar)) {
                            CompareRow(resolvedCurrent, { TopBarMiniPreview(it) }, { TopBarMiniPreview(resolvedNew) })
                        }
                        PreviewTile(label = stringResource(R.string.theme_preview_list)) {
                            CompareRow(resolvedCurrent, { ListMiniPreview(it) }, { ListMiniPreview(resolvedNew) })
                        }
                        PreviewTile(label = stringResource(R.string.theme_preview_detail)) {
                            CompareRow(resolvedCurrent, { DetailMiniPreview(it) }, { DetailMiniPreview(resolvedNew) })
                        }
                    } else {
                        PreviewTile(label = stringResource(R.string.theme_preview_top_bar)) {
                            TopBarMiniPreview(resolvedNew)
                        }
                        PreviewTile(label = stringResource(R.string.theme_preview_list)) {
                            ListMiniPreview(resolvedNew)
                        }
                        PreviewTile(label = stringResource(R.string.theme_preview_detail)) {
                            DetailMiniPreview(resolvedNew)
                        }
                        if (!backdropHint.isNullOrBlank()) {
                            Text(
                                text = backdropHint,
                                color = miuix.secondaryText,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LegadoMiuixActionButton(
                        text = stringResource(R.string.cancel),
                        palette = miuix,
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                        primary = false,
                        cornerRadius = miuix.actionRadius,
                        minHeight = 46.dp
                    )
                    LegadoMiuixActionButton(
                        text = stringResource(R.string.theme_apply),
                        palette = miuix,
                        onClick = onApply,
                        modifier = Modifier.weight(1f),
                        primary = true,
                        cornerRadius = miuix.actionRadius,
                        minHeight = 46.dp
                    )
                }
            }
        }
    }
    }
}

/** R27.6：当前 vs 新主题左右并排对比（每侧带环境标签）。 */
@Composable
private fun CompareRow(
    current: ThemePreviewData,
    currentContent: @Composable (ThemePreviewData) -> Unit,
    newContent: @Composable () -> Unit,
) {
    val palette = rememberAppManagementPalette()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.theme_preview_current),
                color = palette.miuix.secondaryText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            currentContent(current)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.theme_preview_new),
                color = palette.miuix.secondaryText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            newContent()
        }
    }
}

@Composable
private fun PreviewTile(label: String, content: @Composable () -> Unit) {
    val palette = rememberAppManagementPalette()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            color = palette.miuix.secondaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        content()
    }
}

@Composable
private fun TopBarMiniPreview(preview: ThemePreviewData) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(AppShapes.Tiny)
            .background(ComposeColor(preview.fallbackColor))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(ComposeColor(preview.accentColor))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .width(70.dp)
                    .clip(AppShapes.Capsule)
                    .background(ComposeColor(preview.primaryColor).copy(alpha = 0.78f))
            )
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .height(12.dp)
                    .width(76.dp)
                    .clip(AppShapes.Capsule)
                    .background(
                        ComposeColor(preview.cardColor ?: preview.bottomBackground).copy(alpha = 0.86f)
                    )
            )
        }
    }
}

@Composable
private fun ListMiniPreview(preview: ThemePreviewData) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(2) { index ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(AppShapes.Tiny)
                    .background(
                        ComposeColor(preview.cardColor ?: preview.bottomBackground).copy(alpha = 0.92f)
                    )
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(AppShapes.Tiny)
                            .background(ComposeColor(preview.fallbackColor))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .height(7.dp)
                                .width(if (index == 0) 96.dp else 72.dp)
                                .clip(AppShapes.Capsule)
                                .background(ComposeColor(preview.primaryColor).copy(alpha = 0.8f))
                        )
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(56.dp)
                                .clip(AppShapes.Capsule)
                                .background(ComposeColor(preview.accentColor).copy(alpha = 0.7f))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMiniPreview(preview: ThemePreviewData) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(AppShapes.Tiny)
            .background(
                ComposeColor(preview.cardColor ?: preview.bottomBackground).copy(alpha = 0.92f)
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .fillMaxHeight()
                .clip(AppShapes.Tiny)
                .background(ComposeColor(preview.fallbackColor))
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .height(8.dp)
                    .fillMaxWidth(0.72f)
                    .clip(AppShapes.Capsule)
                    .background(ComposeColor(preview.primaryColor).copy(alpha = 0.82f))
            )
            Box(
                modifier = Modifier
                    .height(6.dp)
                    .fillMaxWidth(0.9f)
                    .clip(AppShapes.Capsule)
                    .background(ComposeColor(preview.bottomBackground).copy(alpha = 0.85f))
            )
            Box(
                modifier = Modifier
                    .height(12.dp)
                    .width(72.dp)
                    .clip(AppShapes.Capsule)
                    .background(ComposeColor(preview.accentColor).copy(alpha = 0.85f))
            )
        }
    }
}

package io.legado.app.ui.config

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.RowIcon
import io.legado.app.ui.widget.components.SettingsCard
import io.legado.app.ui.widget.components.SettingsClickRow
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * L-E5 精准管理（S2 配置列表页）：聚合入口两张卡片。
 * 卡片1 数据管理（URL记录/存储管理/缓存管理/下载管理/文件管理/回收站）。
 * 卡片2 日志与诊断（日志管理 + AD-12 迁入的调试日志悬浮球/调试工具）。
 *
 * 内容区全 Compose：SettingsCard 卡片 + SettingsClickRow 跳转行，顶栏由 ConfigActivity 提供。
 */
@Composable
fun PreciseManageScreen(
    onUrlRecordClick: () -> Unit,
    onStorageManageClick: () -> Unit,
    onCacheManageClick: () -> Unit,
    onDownloadManageClick: () -> Unit,
    onFileManageClick: () -> Unit,
    onLogManageClick: () -> Unit,
    debugBallChecked: Boolean,
    onDebugBallCheckedChange: (Boolean) -> Unit,
    onRecycleBinClick: () -> Unit,
    onDebugToolsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // H9: 根背景直色（palette.page = ThemeStore 背景色），替代 M3 surface；divider 归位 palette.divider
    val palette = rememberAppSettingPalette()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.page)
            .verticalScroll(rememberScrollState())
    ) {
        SettingsCard(
            modifier = Modifier.fillMaxWidth(),
            title = stringResource(R.string.data_manage)
        ) {
            SettingsClickRow(
                icon = Icons.Default.History,
                title = stringResource(R.string.url_record),
                subtitle = stringResource(R.string.url_record_summary),
                onClick = onUrlRecordClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            SettingsClickRow(
                icon = Icons.Default.Storage,
                title = stringResource(R.string.storage_manage),
                subtitle = stringResource(R.string.storage_manage_summary),
                onClick = onStorageManageClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            SettingsClickRow(
                icon = Icons.Default.CloudSync,
                title = stringResource(R.string.cache_manage_title),
                subtitle = stringResource(R.string.cache_manage_summary),
                onClick = onCacheManageClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            SettingsClickRow(
                icon = Icons.Default.Download,
                title = stringResource(R.string.download_manage),
                subtitle = stringResource(R.string.download_manage_summary),
                onClick = onDownloadManageClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            SettingsClickRow(
                icon = Icons.Default.Folder,
                title = stringResource(R.string.file_manage),
                subtitle = stringResource(R.string.file_manage_summary),
                onClick = onFileManageClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            // 回收站内容入口（用户裁定 2026-12-04：归入「数据管理」，紧随文件管理下方）
            SettingsClickRow(
                icon = Icons.Default.Delete,
                title = stringResource(R.string.recycle_bin),
                subtitle = stringResource(R.string.recycle_bin_summary),
                onClick = onRecycleBinClick
            )
        }
        SettingsCard(
            modifier = Modifier.fillMaxWidth(),
            title = stringResource(R.string.log_diagnostics)
        ) {
            // log-system-upgrade：日志管理唯一入口（崩溃日志/保存日志/创建堆转储收口至其右上角溢出菜单）
            SettingsClickRow(
                icon = Icons.Default.Description,
                title = stringResource(R.string.log_manage),
                onClick = onLogManageClick
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            // AD-12 / 6.2：调试日志悬浮球开关（从「其它设置」迁入）
            DiagnoseSwitchRow(
                icon = Icons.Default.BugReport,
                title = stringResource(R.string.debug_log_floating_ball),
                subtitle = stringResource(R.string.debug_log_floating_ball_s),
                checked = debugBallChecked,
                onCheckedChange = onDebugBallCheckedChange,
                palette = palette
            )
            HorizontalDivider(
                color = palette.divider.copy(alpha = 0.5f),
                thickness = 0.5.dp
            )
            // AD-12 / 6.2：调试工具入口（从「其它设置」迁入）
            SettingsClickRow(
                icon = Icons.Default.Build,
                title = stringResource(R.string.debug_tools),
                subtitle = stringResource(R.string.debug_tools_desc),
                onClick = onDebugToolsClick
            )
        }
    }
}

/** 诊断类开关行：整行不点击（避免与 Switch 双触发），仅 Switch 生效。 */
@Composable
private fun DiagnoseSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    palette: AppSettingPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RowIcon(icon = icon)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.primaryText,
                maxLines = 1
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText,
                    maxLines = 2
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

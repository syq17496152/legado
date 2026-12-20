package io.legado.app.ui.config.notification

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import io.legado.app.R
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.ui.widget.compose.AppManagementLazyColumn
import io.legado.app.ui.widget.compose.AppManagementListRow
import io.legado.app.ui.widget.compose.AppManagementScaffold

/** 场景展示名（按用户场景命名，界面不出现"渠道"字样）。 */
internal fun notificationCategoryTitleRes(category: NotificationCategory): Int = when (category) {
    NotificationCategory.DOWNLOAD_UPDATE -> R.string.notification_category_download_update
    NotificationCategory.RSS_UPDATE -> R.string.notification_category_rss_update
    NotificationCategory.BACKUP -> R.string.notification_category_backup
    NotificationCategory.AUTO_TASK -> R.string.notification_category_auto_task
    NotificationCategory.READ_ALOUD_CAST -> R.string.notification_category_read_aloud_cast
}

data class NotificationCategoryUi(
    val id: String,
    val title: String,
    val enabled: Boolean,
    /** 系统层已禁止（应用通知总开关关闭或对应系统渠道 importance == NONE） */
    val systemBlocked: Boolean,
)

data class NotificationSettingsUiState(
    val notificationsAllowed: Boolean = true,
    val categories: List<NotificationCategoryUi> = emptyList(),
    val dndEnabled: Boolean = false,
    val dndStartText: String = "22:00",
    val dndEndText: String = "07:00",
)

/**
 * R29.2「通知与提醒」设置页（挂在「其它设置」分组内的子页，不新增顶层页）。
 *
 * 内容：权限未授予提示 + 5 个场景行（应用内开关 / 系统已禁止提示 / 点行跳系统渠道设置）
 * + 免打扰（默认关，仅影响订阅提醒）起止时间；关闭通知不影响任务执行（页脚说明）。
 */
@Composable
fun NotificationSettingsScreen(
    state: NotificationSettingsUiState,
    onBack: () -> Unit,
    onGrantPermission: () -> Unit,
    onOpenAppNotificationSettings: () -> Unit,
    onCategoryToggle: (String, Boolean) -> Unit,
    onOpenCategorySystemSettings: (String) -> Unit,
    onDndToggle: (Boolean) -> Unit,
    onPickDndStart: () -> Unit,
    onPickDndEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppManagementScaffold(
        title = stringResource(R.string.notification_settings),
        selectedCount = 0,
        totalCount = 0,
        modifier = modifier,
        onBack = onBack,
    ) { palette ->
        AppManagementLazyColumn(palette = palette) {
            if (!state.notificationsAllowed) {
                item(key = "permission_banner") {
                    AppManagementListRow(
                        title = stringResource(R.string.notification_permission_banner_title),
                        subtitle = stringResource(R.string.notification_permission_banner_desc),
                        palette = palette,
                        onClick = onOpenAppNotificationSettings,
                    )
                }
                item(key = "permission_grant") {
                    AppManagementListRow(
                        title = stringResource(R.string.notification_permission_grant),
                        palette = palette,
                        onClick = onGrantPermission,
                    )
                }
            }
            items(state.categories.size) { index ->
                val category = state.categories[index]
                AppManagementListRow(
                    title = category.title,
                    subtitle = if (category.systemBlocked) {
                        stringResource(R.string.notification_system_blocked)
                    } else {
                        null
                    },
                    palette = palette,
                    switchChecked = category.enabled,
                    onSwitchChange = { onCategoryToggle(category.id, it) },
                    // 点行跳系统层对应渠道设置（应用总开关另有行内 switch，互不混淆）
                    onClick = { onOpenCategorySystemSettings(category.id) },
                )
            }
            item(key = "dnd_switch") {
                AppManagementListRow(
                    title = stringResource(R.string.notification_dnd_title),
                    subtitle = stringResource(R.string.notification_dnd_summary),
                    palette = palette,
                    switchChecked = state.dndEnabled,
                    onSwitchChange = onDndToggle,
                )
            }
            item(key = "dnd_start") {
                AppManagementListRow(
                    title = stringResource(R.string.notification_dnd_start),
                    subtitle = state.dndStartText,
                    palette = palette,
                    onClick = onPickDndStart,
                )
            }
            item(key = "dnd_end") {
                AppManagementListRow(
                    title = stringResource(R.string.notification_dnd_end),
                    subtitle = state.dndEndText,
                    palette = palette,
                    onClick = onPickDndEnd,
                )
            }
            item(key = "footnote") {
                Text(
                    text = stringResource(R.string.notification_settings_footnote),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

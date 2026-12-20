package io.legado.app.ui.config.notification

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.config.AppConfig
import io.legado.app.help.notification.DndWindow
import io.legado.app.help.notification.NotificationCategory
import io.legado.app.help.notification.NotificationChannelSettings
import io.legado.app.help.notification.isEnabledInApp
import io.legado.app.service.kernel.AppSettingsKernel
import io.legado.app.ui.theme.LegadoTheme
import kotlinx.coroutines.launch

/**
 * R29.2「通知与提醒」设置页（挂在「其它设置」分组内的子页，不新增顶层页）。
 *
 * 业务写入口全部走 [AppSettingsKernel]（G-77：UI 不直写偏好/AppConfig）；
 * 系统层状态（权限/渠道关闭）只读探测并在页面提示「系统已禁止」，点行跳系统渠道设置。
 */
class NotificationSettingsActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    private var uiState by mutableStateOf(NotificationSettingsUiState())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        reload()
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.attachComposeContent {
            LegadoTheme {
                NotificationSettingsScreen(
                    state = uiState,
                    onBack = { finish() },
                    onGrantPermission = ::requestPermissionOrOpenSettings,
                    onOpenAppNotificationSettings = {
                        NotificationChannelSettings.openAppNotificationSettings(this)
                    },
                    onCategoryToggle = ::onCategoryToggle,
                    onOpenCategorySystemSettings = ::openCategorySystemSettings,
                    onDndToggle = ::onDndToggle,
                    onPickDndStart = { pickTime(isStart = true) },
                    onPickDndEnd = { pickTime(isStart = false) },
                )
            }
        }
        reload()
    }

    override fun onResume() {
        super.onResume()
        // 从系统设置返回后刷新系统层状态（渠道被关闭/权限变更即时反映）
        reload()
    }

    private fun reload() {
        val categories = NotificationCategory.entries.map { category ->
            NotificationCategoryUi(
                id = category.id,
                title = getString(notificationCategoryTitleRes(category)),
                enabled = category.isEnabledInApp(),
                systemBlocked = !NotificationChannelSettings.isCategorySystemEnabled(this, category),
            )
        }
        uiState = NotificationSettingsUiState(
            notificationsAllowed = NotificationChannelSettings.areNotificationsEnabled(this),
            categories = categories,
            dndEnabled = AppConfig.dndEnabled,
            dndStartText = DndWindow.formatClock(AppConfig.dndStartMinute),
            dndEndText = DndWindow.formatClock(AppConfig.dndEndMinute),
        )
    }

    /** Android 13+ 首次未授权走系统权限弹窗；已被永久拒绝或低版本走应用通知设置页。 */
    private fun requestPermissionOrOpenSettings() {
        val needsRuntimePermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            NotificationChannelSettings.openAppNotificationSettings(this)
        }
    }

    private fun onCategoryToggle(categoryId: String, enabled: Boolean) {
        lifecycleScope.launch {
            AppSettingsKernel.notificationCategorySave(categoryId, enabled)
            reload()
        }
    }

    private fun openCategorySystemSettings(categoryId: String) {
        val category = NotificationCategory.fromId(categoryId) ?: return
        NotificationChannelSettings.openChannelSettings(this, category)
    }

    private fun onDndToggle(enabled: Boolean) {
        lifecycleScope.launch {
            AppSettingsKernel.dndSave(enabled)
            reload()
        }
    }

    private fun pickTime(isStart: Boolean) {
        val current = if (isStart) AppConfig.dndStartMinute else AppConfig.dndEndMinute
        TimePickerDialog(
            this,
            { _, hour, minute ->
                lifecycleScope.launch {
                    val picked = hour * 60 + minute
                    if (isStart) {
                        AppSettingsKernel.dndSave(AppConfig.dndEnabled, picked, null)
                    } else {
                        AppSettingsKernel.dndSave(AppConfig.dndEnabled, null, picked)
                    }
                    reload()
                }
            },
            current / 60,
            current % 60,
            true,
        ).show()
    }
}

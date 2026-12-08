package io.legado.app.ui.config

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.MainBottomNavConfig
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.postEvent
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 界面组件管理 · 导航栏包 Tab（AD-23 / 6.8b）。
 *
 * 复用 [NavigationBarPackageManageScreen] 与 [NavigationBarIconConfig]：列表 + 应用/导入/导出/删除在本页完成；
 * 完整导航栏编辑器与底部项管理仍在旧 [NavigationBarManageActivity]（保留深链，作为上下文快捷入口登记）。
 */
@Composable
internal fun NavigationBarPackageManageTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    val scope = rememberCoroutineScope()
    var isNightMode by remember { mutableStateOf(AppConfig.isNightTheme) }
    var entries by remember { mutableStateOf<List<NavigationBarIconConfig.Entry>>(emptyList()) }
    var activeDirName by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var loadVersion by remember { mutableStateOf(0) }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    fun effectLabel(value: String): String = context.getString(
        when (value) {
            "solid" -> R.string.bottom_bar_effect_solid
            "frosted" -> R.string.bottom_bar_effect_frosted
            else -> R.string.bottom_bar_effect_glass
        }
    )

    fun layoutLabel(value: String): String = context.getString(
        when (value) {
            "sidebar" -> R.string.bottom_bar_layout_sidebar
            "standard" -> R.string.bottom_bar_layout_standard
            else -> R.string.bottom_bar_layout_floating
        }
    )

    fun entryInfo(entry: NavigationBarIconConfig.Entry): String = buildString {
        append(layoutLabel(entry.config.layoutMode))
        if (entry.config.layoutMode == "floating") {
            append(" · ")
            append(effectLabel(entry.config.effectMode))
        }
        if (entry.config.layoutMode != "sidebar") {
            append(" · ")
            append(context.getString(R.string.bottom_bar_opacity))
            append(" ")
            append(entry.config.opacity)
            append("%")
            if (entry.config.layoutMode == "standard" && !entry.config.wallpaperPath.isNullOrBlank()) {
                append(" · ")
                append(context.getString(R.string.bottom_bar_wallpaper))
            }
        }
        if (entry.config.updatedAt > 0) {
            append(" · ")
            append(dateFormat.format(Date(maxOf(entry.config.updatedAt, entry.remoteUpdatedAt))))
        }
    }

    fun bottomNavSummary(): String {
        val items = MainBottomNavConfig.items()
        val visible = items.filter { it.visible || MainBottomNavConfig.spec(it.key)?.lockedVisible == true }
        return visible.joinToString(" / ") { item ->
            MainBottomNavConfig.spec(item.key)?.let { context.getString(it.titleRes) } ?: item.key
        }
    }

    fun load() {
        val version = ++loadVersion
        scope.launch {
            kotlin.runCatching {
                withContext(Dispatchers.IO) {
                    NavigationBarIconConfig.loadEntries(isNightMode, includeRemote = true, null, CLOUD_SCOPE)
                }
            }.onSuccess {
                if (version != loadVersion) return@onSuccess
                entries = it
                activeDirName = NavigationBarIconConfig.activeDirName(isNightMode)
                summary = context.getString(
                    if (it.size <= 1) R.string.navigation_bar_package_empty
                    else R.string.navigation_bar_package_summary
                )
            }.onFailure {
                if (version != loadVersion) return@onFailure
                summary = it.localizedMessage.orEmpty()
            }
        }
    }

    fun runAction(block: suspend () -> Unit) {
        scope.launch {
            kotlin.runCatching { block() }
                .onSuccess {
                    context.toastOnUi(R.string.success)
                    load()
                }
                .onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    fun applyPackage(entry: NavigationBarIconConfig.Entry) {
        scope.launch {
            kotlin.runCatching {
                val local = withContext(Dispatchers.IO) {
                    if (entry.source == NavigationBarIconConfig.Source.REMOTE) {
                        NavigationBarIconConfig.download(entry, null, CLOUD_SCOPE)
                    } else {
                        entry
                    }
                }
                NavigationBarIconConfig.apply(local)
                AppearanceKitManager.syncCurrentNavigationBarRef(local.config.isNightMode, local)
                postEvent(EventBus.NAVIGATION_BAR_CHANGED, local.config.isNightMode)
            }.onFailure { context.toastOnUi(it.localizedMessage) }
            load()
        }
    }

    fun confirmDelete(message: String, block: suspend () -> Unit) {
        activity?.showComposeConfirmDialog(
            title = context.getString(R.string.delete),
            message = message,
            positiveText = context.getString(R.string.yes),
            negativeText = context.getString(R.string.no),
            dangerPositive = true,
            onPositive = { runAction(block) }
        )
    }

    fun importPackage(uri: android.net.Uri) {
        scope.launch {
            kotlin.runCatching {
                val dir = context.externalFiles.getFile("navBarPackageImports").apply { mkdirs() }
                val file = File(dir, "import_${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(context.getString(R.string.theme_zip_read_failed))
                withContext(Dispatchers.IO) { NavigationBarIconConfig.importPackage(file) }
            }.onSuccess {
                context.toastOnUi(R.string.success)
                load()
            }.onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { importPackage(it) }
    }
    val exportLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        if (result.uri != null) context.toastOnUi(R.string.export_success)
    }

    fun entryActions(entry: NavigationBarIconConfig.Entry): List<AppManagementMenuAction> {
        val actions = buildList {
            add(NavTabAction.APPLY)
            if (entry.dirName != NavigationBarIconConfig.DEFAULT_DIR_NAME) {
                add(NavTabAction.EDIT)
                add(NavTabAction.EXPORT)
                if (entry.source != NavigationBarIconConfig.Source.REMOTE) add(NavTabAction.UPLOAD)
                if (entry.source != NavigationBarIconConfig.Source.LOCAL) add(NavTabAction.DOWNLOAD)
                if (entry.source != NavigationBarIconConfig.Source.REMOTE) add(NavTabAction.DELETE_LOCAL)
                if (entry.source != NavigationBarIconConfig.Source.LOCAL) add(NavTabAction.DELETE_REMOTE)
                if (entry.source == NavigationBarIconConfig.Source.BOTH) add(NavTabAction.DELETE_BOTH)
            }
        }
        return actions.map { action ->
            AppManagementMenuAction(
                text = context.getString(action.titleRes),
                danger = action.name.startsWith("DELETE")
            ) {
                when (action) {
                    NavTabAction.APPLY -> applyPackage(entry)
                    NavTabAction.EDIT -> context.startActivity<NavigationBarManageActivity>()
                    NavTabAction.EXPORT -> scope.launch {
                        kotlin.runCatching { withContext(Dispatchers.IO) { NavigationBarIconConfig.exportZip(entry) } }
                            .onSuccess { zip ->
                                exportLauncher.launch {
                                    mode = HandleFileContract.EXPORT
                                    showUploadUrl = false
                                    fileData = HandleFileContract.FileData(zip.name, zip, "application/zip")
                                }
                            }
                            .onFailure { context.toastOnUi(it.localizedMessage) }
                    }

                    NavTabAction.UPLOAD -> runAction {
                        NavigationBarIconConfig.upload(entry, null, CLOUD_SCOPE)
                    }

                    NavTabAction.DOWNLOAD -> runAction {
                        NavigationBarIconConfig.download(entry, null, CLOUD_SCOPE)
                    }

                    NavTabAction.DELETE_LOCAL -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_local_confirm)
                    ) {
                        NavigationBarIconConfig.deleteLocal(entry)
                        postEvent(EventBus.NAVIGATION_BAR_CHANGED, entry.config.isNightMode)
                    }

                    NavTabAction.DELETE_REMOTE -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_remote_confirm)
                    ) {
                        NavigationBarIconConfig.deleteRemote(entry, null, CLOUD_SCOPE)
                    }

                    NavTabAction.DELETE_BOTH -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_both_confirm)
                    ) {
                        NavigationBarIconConfig.delete(entry, null, CLOUD_SCOPE)
                        postEvent(EventBus.NAVIGATION_BAR_CHANGED, entry.config.isNightMode)
                    }
                }
            }
        }
    }

    LaunchedEffect(isNightMode) { load() }

    Box(modifier = modifier.fillMaxSize()) {
        NavigationBarPackageManageScreen(
            entries = entries,
            activeDirName = activeDirName,
            isNightMode = isNightMode,
            summaryText = summary,
            bottomNavSummary = bottomNavSummary(),
            onSwitchDayNight = { isNightMode = it },
            onAdd = {
                activity?.showComposeActionListDialog(
                    title = context.getString(R.string.theme_add),
                    labels = listOf(
                        context.getString(R.string.theme_manual_config),
                        context.getString(R.string.theme_import_zip)
                    )
                ) { index ->
                    when (index) {
                        0 -> context.startActivity<NavigationBarManageActivity>()
                        1 -> importLauncher.launch {
                            mode = HandleFileContract.FILE
                            allowExtensions = arrayOf("zip")
                        }
                    }
                }
            },
            onManageBottomNavItems = { context.startActivity<NavigationBarManageActivity>() },
            onApply = { applyPackage(it) },
            onEdit = { context.startActivity<NavigationBarManageActivity>() },
            entryInfo = { entryInfo(it) },
            entryActions = { entryActions(it) }
        )
    }
}

private const val CLOUD_SCOPE = "theme"

private enum class NavTabAction(val titleRes: Int) {
    APPLY(R.string.theme_apply),
    EDIT(R.string.edit),
    EXPORT(R.string.theme_export_zip),
    UPLOAD(R.string.theme_upload_remote),
    DOWNLOAD(R.string.theme_download_local),
    DELETE_LOCAL(R.string.theme_delete_local),
    DELETE_REMOTE(R.string.theme_delete_remote),
    DELETE_BOTH(R.string.theme_delete_both)
}

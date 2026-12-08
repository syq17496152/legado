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
import io.legado.app.help.config.TopBarConfig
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
import java.util.Locale

/**
 * 界面组件管理 · 顶栏包 Tab（AD-23 / 6.8b）。
 *
 * 复用 [TopBarManageScreen] 与 [TopBarConfig]：列表 + 应用/导入/导出/删除在本页完成；
 * 完整顶栏编辑器仍在旧 [TopBarManageActivity]（保留深链，作为上下文快捷入口登记）。
 */
@Composable
internal fun TopBarPackageManageTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    val scope = rememberCoroutineScope()
    var isNightMode by remember { mutableStateOf(AppConfig.isNightTheme) }
    var entries by remember { mutableStateOf<List<TopBarConfig.Entry>>(emptyList()) }
    var activeDirName by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var loadVersion by remember { mutableStateOf(0) }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    fun load() {
        val version = ++loadVersion
        scope.launch {
            kotlin.runCatching {
                withContext(Dispatchers.IO) {
                    TopBarConfig.loadEntries(context, isNightMode, includeRemote = true, null, CLOUD_SCOPE)
                }
            }.onSuccess {
                if (version != loadVersion) return@onSuccess
                entries = it
                activeDirName = TopBarConfig.activeDirName(isNightMode)
                summary = context.getString(R.string.top_bar_manage_summary)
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

    fun applyPackage(entry: TopBarConfig.Entry) {
        scope.launch {
            kotlin.runCatching {
                val local = withContext(Dispatchers.IO) {
                    if (entry.source == TopBarConfig.Source.REMOTE) {
                        TopBarConfig.download(entry, null, CLOUD_SCOPE)
                    } else {
                        entry
                    }
                }
                TopBarConfig.apply(local)
                AppearanceKitManager.syncCurrentTopBarRef(local.config.isNightMode, local)
                postEvent(EventBus.TOP_BAR_CHANGED, local.config.isNightMode)
            }.onFailure { context.toastOnUi(it.localizedMessage) }
            load()
        }
    }

    fun confirmDelete(message: String, block: suspend () -> Unit) {
        activity?.showComposeConfirmDialog(
            title = context.getString(R.string.delete),
            message = message,
            positiveText = context.getString(R.string.delete),
            negativeText = context.getString(R.string.cancel),
            dangerPositive = true,
            onPositive = { runAction(block) }
        )
    }

    fun importPackage(uri: android.net.Uri) {
        scope.launch {
            kotlin.runCatching {
                val dir = context.externalFiles.getFile("topBarPackageImports").apply { mkdirs() }
                val file = File(dir, "import_${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(context.getString(R.string.theme_zip_read_failed))
                withContext(Dispatchers.IO) { TopBarConfig.importZip(file) }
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

    fun entryActions(entry: TopBarConfig.Entry): List<AppManagementMenuAction> {
        val actions = buildList {
            add(TopBarTabAction.APPLY)
            if (entry.dirName != TopBarConfig.DEFAULT_DIR_NAME) {
                add(TopBarTabAction.EDIT)
                add(TopBarTabAction.EXPORT)
                if (entry.source != TopBarConfig.Source.REMOTE) add(TopBarTabAction.UPLOAD)
                if (entry.source != TopBarConfig.Source.LOCAL) add(TopBarTabAction.DOWNLOAD)
                if (entry.source != TopBarConfig.Source.REMOTE) add(TopBarTabAction.DELETE_LOCAL)
                if (entry.source != TopBarConfig.Source.LOCAL) add(TopBarTabAction.DELETE_REMOTE)
                if (entry.source == TopBarConfig.Source.BOTH) add(TopBarTabAction.DELETE_BOTH)
            }
        }
        return actions.map { action ->
            AppManagementMenuAction(
                text = context.getString(action.titleRes),
                danger = action.name.startsWith("DELETE")
            ) {
                when (action) {
                    TopBarTabAction.APPLY -> applyPackage(entry)
                    TopBarTabAction.EDIT -> context.startActivity<TopBarManageActivity>()
                    TopBarTabAction.EXPORT -> scope.launch {
                        kotlin.runCatching { withContext(Dispatchers.IO) { TopBarConfig.exportZip(entry) } }
                            .onSuccess { zip ->
                                exportLauncher.launch {
                                    mode = HandleFileContract.EXPORT
                                    showUploadUrl = false
                                    fileData = HandleFileContract.FileData(zip.name, zip, "application/zip")
                                }
                            }
                            .onFailure { context.toastOnUi(it.localizedMessage) }
                    }

                    TopBarTabAction.UPLOAD -> runAction {
                        TopBarConfig.upload(entry, null, CLOUD_SCOPE)
                    }

                    TopBarTabAction.DOWNLOAD -> runAction {
                        TopBarConfig.download(entry, null, CLOUD_SCOPE)
                    }

                    TopBarTabAction.DELETE_LOCAL -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_local_confirm)
                    ) {
                        TopBarConfig.deleteLocal(entry)
                        postEvent(EventBus.TOP_BAR_CHANGED, entry.config.isNightMode)
                    }

                    TopBarTabAction.DELETE_REMOTE -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_remote_confirm)
                    ) {
                        TopBarConfig.deleteRemote(entry, null, CLOUD_SCOPE)
                    }

                    TopBarTabAction.DELETE_BOTH -> confirmDelete(
                        context.getString(R.string.navigation_bar_delete_both_confirm)
                    ) {
                        TopBarConfig.delete(entry, null, CLOUD_SCOPE)
                        postEvent(EventBus.TOP_BAR_CHANGED, entry.config.isNightMode)
                    }
                }
            }
        }
    }

    LaunchedEffect(isNightMode) { load() }

    Box(modifier = modifier.fillMaxSize()) {
        TopBarManageScreen(
            entries = entries,
            activeDirName = activeDirName,
            isNightMode = isNightMode,
            summaryText = summary,
            dateFormat = dateFormat,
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
                        0 -> context.startActivity<TopBarManageActivity>()
                        1 -> importLauncher.launch {
                            mode = HandleFileContract.FILE
                            allowExtensions = arrayOf("zip")
                        }
                    }
                }
            },
            onApply = { applyPackage(it) },
            onEdit = { context.startActivity<TopBarManageActivity>() },
            entryActions = { entryActions(it) },
            entryBusy = { null },
            busyText = "",
            receipt = null,
            onReceiptDismiss = {}
        )
    }
}

private const val CLOUD_SCOPE = "theme"

private enum class TopBarTabAction(val titleRes: Int) {
    APPLY(R.string.theme_apply),
    EDIT(R.string.edit),
    EXPORT(R.string.theme_export_zip),
    UPLOAD(R.string.theme_upload_remote),
    DOWNLOAD(R.string.theme_download_local),
    DELETE_LOCAL(R.string.theme_delete_local),
    DELETE_REMOTE(R.string.theme_delete_remote),
    DELETE_BOTH(R.string.theme_delete_both)
}

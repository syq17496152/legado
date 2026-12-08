package io.legado.app.ui.config

import android.app.Activity.RESULT_OK
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.jaredrummler.android.colorpicker.ColorPickerDialog
import com.jaredrummler.android.colorpicker.ColorPickerDialogListener
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ImageProvider
import io.legado.app.ui.book.cache.WebDavTaskManager
import io.legado.app.ui.book.cache.WebDavTaskStatus
import io.legado.app.ui.book.cache.WebDavTaskType
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.ComposeActionListDialog
import io.legado.app.ui.widget.compose.ComposeConfirmDialog
import io.legado.app.ui.widget.compose.ComposeNumberPickerDialog
import io.legado.app.ui.widget.compose.ComposeTextInputDialog
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.postEvent
import io.legado.app.utils.sendToClip
import io.legado.app.utils.share
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 「界面组件管理 · 气泡」Tab（AD-23 / 6.8a）。
 *
 * 与 [BubbleManageActivity] 同一套 [BubblePackageManager] / [BubbleManageScreen] / [BubbleEditDialog]；
 * 差异仅宿主：这里用 Compose 作用域与 Fragment 结果 launcher，颜色选择器显式挂监听，
 * 不依赖 Activity 实现 [ColorPickerDialogListener]。旧页保留深链。
 */
@Composable
internal fun BubbleManageTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    val fragmentActivity = context as? FragmentActivity
    val scope = rememberCoroutineScope()
    val palette = rememberAppManagementPalette()

    var entries by remember { mutableStateOf<List<BubblePackageManager.Entry>>(emptyList()) }
    var summary by remember { mutableStateOf("") }
    var activeDirName by remember { mutableStateOf(BubblePackageManager.activeDirName()) }
    var forceSoftwareBubble by remember { mutableStateOf(AppConfig.forceSoftwareParagraphBubble) }
    var cloudContainerId by remember { mutableStateOf<String?>(null) }
    var containerSelectorVisible by remember { mutableStateOf(false) }
    var editingConfig by remember { mutableStateOf<BubblePackageManager.Config?>(null) }
    var editingEntry by remember { mutableStateOf<BubblePackageManager.Entry?>(null) }
    var svgCursorPosition by remember { mutableStateOf(0) }
    var loadVersion by remember { mutableStateOf(0) }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    // Kotlin 局部函数不支持前向引用：尺寸/取色/编辑弹框之间的回路用可空引用打破
    var showBubbleEditDialogRef: ((BubblePackageManager.Entry?) -> Unit)? = null

    val previewCache = remember { BubblePreviewCache() }
    val handledWebDavTasks = remember { mutableSetOf<String>() }

    fun refreshContainer() {
        val containers = AppCloudStorage.listContainers().filter { it.enabled }
        containerSelectorVisible = AppCloudStorage.type == CloudStorageType.S3
        cloudContainerId = if (containerSelectorVisible) {
            AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id ?: containers.firstOrNull()?.id
        } else {
            containers.firstOrNull()?.id
        }
    }

    fun loadPackages() {
        val version = ++loadVersion
        val containerId = cloudContainerId
        loadJob?.cancel()
        loadJob = scope.launch {
            try {
                val snapshot = BubblePackageManager.loadEntrySnapshot(containerId)
                if (version != loadVersion) return@launch
                entries = snapshot.mergedEntries
                activeDirName = BubblePackageManager.activeDirName()
                summary = context.getString(R.string.bubble_manage_summary)
                val refreshed = BubblePackageManager.refreshEntries(snapshot, containerId, CLOUD_SCOPE)
                if (version != loadVersion) return@launch
                entries = refreshed
                activeDirName = BubblePackageManager.activeDirName()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (version == loadVersion) summary = error.localizedMessage ?: ""
            }
        }
    }

    fun notifyBubbleChanged() {
        ImageProvider.clear()
        postEvent(EventBus.UP_CONFIG, arrayListOf(5))
    }

    fun runAction(
        refreshReading: Boolean = true,
        refreshPackages: Boolean = true,
        block: suspend () -> Unit
    ) {
        scope.launch {
            kotlin.runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess {
                    context.toastOnUi(R.string.success)
                    activeDirName = BubblePackageManager.activeDirName()
                    if (refreshReading) notifyBubbleChanged()
                }
                .onFailure { context.toastOnUi(it.localizedMessage) }
            if (refreshPackages) loadPackages()
        }
    }

    fun applyEntry(entry: BubblePackageManager.Entry) {
        runAction(refreshPackages = entry.source == BubblePackageManager.Source.REMOTE) {
            val localEntry = if (entry.source == BubblePackageManager.Source.REMOTE) {
                BubblePackageManager.download(entry, cloudContainerId, CLOUD_SCOPE)
            } else {
                entry
            }
            BubblePackageManager.apply(localEntry)
        }
    }

    fun setForceSoftwareBubble(enabled: Boolean) {
        forceSoftwareBubble = enabled
        AppConfig.forceSoftwareParagraphBubble = enabled
        notifyBubbleChanged()
    }

    fun confirmDelete(block: suspend () -> Unit) {
        activity?.showDialogFragment(
            ComposeConfirmDialog.create(
                title = context.getString(R.string.delete),
                message = context.getString(R.string.sure_del),
                positiveText = context.getString(R.string.ok),
                negativeText = context.getString(R.string.cancel),
                dangerPositive = true,
                onPositive = { runAction(block = block) }
            )
        )
    }

    fun exportZip(entry: BubblePackageManager.Entry, onReady: (File) -> Unit) {
        scope.launch {
            kotlin.runCatching { BubblePackageManager.exportZip(entry) }
                .onSuccess(onReady)
                .onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    fun shareZipFile(entry: BubblePackageManager.Entry) = exportZip(entry) { zip ->
        context.share(zip, "application/zip")
    }

    fun shareZipDirectLink(entry: BubblePackageManager.Entry) {
        scope.launch {
            kotlin.runCatching {
                withContext(Dispatchers.IO) {
                    val zip = BubblePackageManager.exportZip(entry)
                    DirectLinkUpload.upLoad(zip.name, zip, "application/zip")
                }
            }
                .onSuccess { url -> context.share(url, entry.config.name) }
                .onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    fun enqueueUpload(entry: BubblePackageManager.Entry) {
        val queued = WebDavTaskManager.enqueueUpload(
            key = "bubble_upload:${entry.dirName}",
            name = entry.config.name,
            type = WebDavTaskType.BUBBLE_PACKAGE_UPLOAD,
            runningMessage = context.getString(R.string.uiux_b_bubble_uploading)
        ) {
            BubblePackageManager.upload(entry, cloudContainerId, CLOUD_SCOPE)
        }
        context.toastOnUi(
            if (queued) R.string.cache_manage_upload_queued
            else R.string.cache_manage_webdav_task_duplicate
        )
    }

    fun importNetZip(url: String) {
        scope.launch {
            kotlin.runCatching {
                val file = withContext(Dispatchers.IO) {
                    context.externalFiles.getFile(
                        "bubbleImports",
                        "import_${System.currentTimeMillis()}.zip"
                    ).also { target ->
                        target.parentFile?.mkdirs()
                        okHttpClient.newCallResponseBody { url(url) }.use { body ->
                            FileOutputStream(target).use { output -> body.byteStream().copyTo(output) }
                        }
                    }
                }
                BubblePackageManager.importZip(file)
            }.onSuccess {
                context.toastOnUi(R.string.success)
                loadPackages()
            }.onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    fun importZip(uri: Uri) {
        scope.launch {
            kotlin.runCatching {
                val file = context.externalFiles.getFile(
                    "bubbleImports",
                    "import_${System.currentTimeMillis()}.zip"
                )
                file.parentFile?.mkdirs()
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(context.getString(R.string.theme_zip_read_failed))
                BubblePackageManager.importZip(file)
            }.onSuccess {
                context.toastOnUi(R.string.success)
                loadPackages()
            }.onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    // 结果 launcher 必须先于引用它们的局部函数声明（Kotlin 局部变量不做前向引用）
    val svgEditLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.getStringExtra("text")?.let { text ->
                editingConfig = editingConfig?.copy(svgTemplate = text)
                svgCursorPosition = result.data?.getIntExtra("cursorPosition", text.length) ?: text.length
                showBubbleEditDialogRef?.invoke(editingEntry)
            }
        }
    }
    val importPackageLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            if (uri.path == "/$NET_IMPORT_LABEL") {
                activity?.showDialogFragment(
                    ComposeTextInputDialog.create(
                        title = context.getString(R.string.uiux_b_bubble_import_net),
                        hint = "https://...",
                        initialValue = "",
                        positiveText = context.getString(R.string.ok),
                        negativeText = context.getString(R.string.cancel),
                        onPositive = { url ->
                            val trimmed = url.trim()
                            if (trimmed.isNotEmpty()) importNetZip(trimmed)
                        }
                    )
                )
            } else {
                importZip(uri)
            }
        }
    }
    val exportPackageLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            val value = uri.toString()
            if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
                activity?.showDialogFragment(
                    ComposeConfirmDialog.create(
                        title = context.getString(R.string.uiux_b_bubble_upload_success),
                        message = value,
                        positiveText = context.getString(R.string.copy_text),
                        negativeText = context.getString(R.string.cancel),
                        onPositive = {
                            context.sendToClip(value)
                            context.toastOnUi(R.string.copy_complete)
                        }
                    )
                )
            } else {
                context.toastOnUi(R.string.export_success)
            }
        }
    }

    fun applyColorSelection(dialogId: Int, color: Int) {
        val config = editingConfig ?: return
        val hex = String.format(Locale.ROOT, "#%06X", color and 0x00FFFFFF)
        editingConfig = when (dialogId) {
            BubbleEditDialog.COLOR_DAY_NORMAL -> config.copy(dayNormalColor = hex)
            BubbleEditDialog.COLOR_DAY_EMPHASIS -> config.copy(dayEmphasisColor = hex)
            BubbleEditDialog.COLOR_NIGHT_NORMAL -> config.copy(nightNormalColor = hex)
            BubbleEditDialog.COLOR_NIGHT_EMPHASIS -> config.copy(nightEmphasisColor = hex)
            else -> config
        }
        showBubbleEditDialogRef?.invoke(editingEntry)
    }

    fun pickColor(dialogId: Int, currentColor: Int) {
        val host = fragmentActivity ?: return
        val dialog = ColorPickerDialog.newBuilder()
            .setColor(currentColor)
            .setShowAlphaSlider(false)
            .setDialogType(ColorPickerDialog.TYPE_CUSTOM)
            .setDialogId(dialogId)
            .create()
        dialog.setColorPickerDialogListener(object : ColorPickerDialogListener {
            override fun onColorSelected(dialogId: Int, color: Int) {
                applyColorSelection(dialogId, color)
            }

            override fun onDialogDismissed(dialogId: Int) = Unit
        })
        // 库自带的 show(FragmentActivity) 会改写监听；这里用标准 DialogFragment 入口保留显式监听
        dialog.show(host.supportFragmentManager, "bubbleColorPicker")
    }

    fun showSizeScalePicker() {
        val config = editingConfig ?: return
        activity?.showDialogFragment(
            ComposeNumberPickerDialog.create(
                title = context.getString(R.string.uiux_b_bubble_size_scale),
                value = (config.sizeScale.coerceIn(
                    BubblePackageManager.MIN_SIZE_SCALE,
                    BubblePackageManager.MAX_SIZE_SCALE
                ) * 10).toInt(),
                minValue = (BubblePackageManager.MIN_SIZE_SCALE * 10).toInt(),
                maxValue = (BubblePackageManager.MAX_SIZE_SCALE * 10).toInt(),
                isDecimalMode = true,
                positiveText = context.getString(R.string.ok),
                negativeText = context.getString(R.string.cancel),
                onPositive = { value ->
                    editingConfig = config.copy(
                        sizeScale = (value / 10f).coerceIn(
                            BubblePackageManager.MIN_SIZE_SCALE,
                            BubblePackageManager.MAX_SIZE_SCALE
                        )
                    )
                    showBubbleEditDialogRef?.invoke(editingEntry)
                }
            )
        )
    }

    fun showBubbleEditDialog(entry: BubblePackageManager.Entry?) {
        val config = editingConfig ?: return
        activity?.showDialogFragment(
            BubbleEditDialog.create(
                config = config,
                isAdd = entry == null,
                onSaved = { name, updatedConfig ->
                    val next = updatedConfig.copy(name = name.trim().ifBlank { updatedConfig.name })
                    editingConfig = next
                    runAction(refreshReading = entry?.dirName == BubblePackageManager.activeDirName()) {
                        BubblePackageManager.addOrUpdate(next, entry)
                    }
                },
                onNameChanged = { name -> editingConfig = editingConfig?.copy(name = name) },
                onOpenSizeScalePicker = { showSizeScalePicker() },
                onOpenSvgEditor = {
                    val svg = editingConfig?.svgTemplate.orEmpty()
                    svgEditLauncher.launch(Intent(context, CodeEditActivity::class.java).apply {
                        putExtra("text", svg)
                        putExtra("title", context.getString(R.string.uiux_b_bubble_svg_template))
                        putExtra("cursorPosition", svgCursorPosition.coerceIn(0, svg.length))
                    })
                },
                onPickColor = { dialogId, currentColor -> pickColor(dialogId, currentColor) }
            )
        )
    }
    // 回路闭合：尺寸/取色/编辑回到同一编辑弹框（此时函数已定义）
    showBubbleEditDialogRef = { entry -> showBubbleEditDialog(entry) }

    fun showEditDialog(entry: BubblePackageManager.Entry?) {
        if (entry?.source == BubblePackageManager.Source.BUILTIN ||
            entry?.source == BubblePackageManager.Source.REMOTE
        ) return
        editingEntry = entry
        editingConfig = (entry?.config ?: BubblePackageManager.builtinConfig().copy(
            name = context.getString(R.string.uiux_b_bubble_custom_default_name),
            dirName = "",
            updatedAt = System.currentTimeMillis()
        )).copy(dirName = entry?.dirName.orEmpty())
        showBubbleEditDialog(entry)
    }

    fun showAddActions() {
        activity?.showDialogFragment(
            ComposeActionListDialog.create(
                title = context.getString(R.string.add),
                labels = listOf(
                    context.getString(R.string.uiux_b_bubble_create_manual),
                    context.getString(R.string.uiux_b_bubble_import_zip)
                ),
                negativeText = context.getString(R.string.cancel),
                onSelected = { index ->
                    when (index) {
                        0 -> showEditDialog(null)
                        1 -> importPackageLauncher.launch {
                            mode = HandleFileContract.FILE
                            allowExtensions = arrayOf("zip")
                            otherActions = arrayListOf(SelectItem(NET_IMPORT_LABEL, -1))
                        }
                    }
                }
            )
        )
    }

    fun bubbleActions(entry: BubblePackageManager.Entry): List<AppManagementMenuAction> = buildList {
        add(BubbleTabAction.APPLY)
        if (entry.source != BubblePackageManager.Source.BUILTIN) {
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.EDIT)
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.EXPORT)
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.SHARE_ZIP_FILE)
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.SHARE_DIRECT_LINK)
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.UPLOAD)
            if (entry.source != BubblePackageManager.Source.LOCAL) add(BubbleTabAction.DOWNLOAD)
            if (entry.source != BubblePackageManager.Source.REMOTE) add(BubbleTabAction.DELETE_LOCAL)
            if (entry.source != BubblePackageManager.Source.LOCAL) add(BubbleTabAction.DELETE_REMOTE)
            if (entry.source == BubblePackageManager.Source.BOTH) add(BubbleTabAction.DELETE_BOTH)
        }
    }.map { action ->
        AppManagementMenuAction(
            text = context.getString(action.titleRes),
            danger = action == BubbleTabAction.DELETE_LOCAL ||
                action == BubbleTabAction.DELETE_REMOTE ||
                action == BubbleTabAction.DELETE_BOTH
        ) {
            when (action) {
                BubbleTabAction.APPLY -> applyEntry(entry)
                BubbleTabAction.EDIT -> showEditDialog(entry)
                BubbleTabAction.EXPORT -> exportZip(entry) { zip ->
                    exportPackageLauncher.launch {
                        mode = HandleFileContract.EXPORT
                        fileData = HandleFileContract.FileData(zip.name, zip, "application/zip")
                    }
                }

                BubbleTabAction.SHARE_ZIP_FILE -> shareZipFile(entry)
                BubbleTabAction.SHARE_DIRECT_LINK -> shareZipDirectLink(entry)
                BubbleTabAction.UPLOAD -> enqueueUpload(entry)
                BubbleTabAction.DOWNLOAD -> runAction(refreshReading = false) {
                    BubblePackageManager.download(entry, cloudContainerId, CLOUD_SCOPE)
                }

                BubbleTabAction.DELETE_LOCAL -> confirmDelete {
                    BubblePackageManager.deleteLocal(entry)
                }

                BubbleTabAction.DELETE_REMOTE -> confirmDelete {
                    BubblePackageManager.deleteRemote(entry, cloudContainerId, CLOUD_SCOPE)
                }

                BubbleTabAction.DELETE_BOTH -> confirmDelete {
                    BubblePackageManager.deleteLocal(entry)
                    BubblePackageManager.deleteRemote(entry, cloudContainerId, CLOUD_SCOPE)
                }
            }
        }
    }

    fun showContainerSelector() {
        scope.launch {
            val containers = withContext(Dispatchers.IO) {
                AppCloudStorage.listContainers().filter { it.enabled }
            }
            if (containers.isEmpty()) {
                context.toastOnUi(R.string.cloud_storage_config_required)
                return@launch
            }
            val selected = cloudContainerId ?: AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id
            context.showComposeChoiceListDialog(
                title = context.getString(R.string.s3_bucket),
                labels = containers.map(AppCloudStorage::containerDisplayLabel),
                selectedIndex = containers.indexOfFirst { it.id == selected }.coerceAtLeast(0)
            ) { index: Int ->
                val container = containers.getOrNull(index) ?: return@showComposeChoiceListDialog
                if (container.id == selected) return@showComposeChoiceListDialog
                AppCloudStorage.selectContainer(CLOUD_SCOPE, container.id)
                cloudContainerId = container.id
                loadPackages()
            }
        }
    }

    // 容器就绪后再加载；S3 才显示存储位置行
    LaunchedEffect(Unit) {
        refreshContainer()
        loadPackages()
    }
    // WebDAV 上传完成后刷新列表（与旧页一致）
    LaunchedEffect(Unit) {
        WebDavTaskManager.states.collectLatest { states ->
            states.values
                .filter { it.type == WebDavTaskType.BUBBLE_PACKAGE_UPLOAD }
                .filter { it.status == WebDavTaskStatus.COMPLETED }
                .forEach { state ->
                    if (handledWebDavTasks.add("${state.key}:${state.status}")) loadPackages()
                }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if (containerSelectorVisible) {
            AppManagementCard(
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                insidePadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.s3_bucket),
                        color = palette.settings.primaryText,
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize
                    )
                    Text(
                        text = AppCloudStorage.listContainers()
                            .firstOrNull { it.id == cloudContainerId }
                            ?.let { AppCloudStorage.containerDisplayLabel(it) }
                            .orEmpty(),
                        color = palette.settings.accent,
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        modifier = Modifier.clickable { showContainerSelector() }
                    )
                }
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            BubbleManageScreen(
                entries = entries,
                summary = summary,
                activeDirName = activeDirName,
                forceSoftwareBubble = forceSoftwareBubble,
                previewBitmapProvider = previewCache::load,
                onForceSoftwareBubbleChange = { setForceSoftwareBubble(it) },
                onApply = { applyEntry(it) },
                onEdit = { showEditDialog(it) },
                onMoreActions = { bubbleActions(it) },
                onAddClick = { showAddActions() }
            )
        }
    }
}

private enum class BubbleTabAction(val titleRes: Int) {
    APPLY(R.string.uiux_b_bubble_action_apply),
    EDIT(R.string.edit),
    EXPORT(R.string.uiux_b_bubble_action_export_zip),
    SHARE_ZIP_FILE(R.string.uiux_b_bubble_action_share_file),
    SHARE_DIRECT_LINK(R.string.uiux_b_bubble_action_share_link),
    UPLOAD(R.string.theme_upload_remote),
    DOWNLOAD(R.string.theme_download_local),
    DELETE_LOCAL(R.string.theme_delete_local),
    DELETE_REMOTE(R.string.theme_delete_remote),
    DELETE_BOTH(R.string.uiux_b_bubble_action_delete_both)
}

private const val CLOUD_SCOPE = "bubble"
private const val NET_IMPORT_LABEL = "网络导入"

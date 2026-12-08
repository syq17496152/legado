package io.legado.app.ui.config

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 「界面组件管理 · 封面」Tab（AD-23 / 6.8a）。
 *
 * 与 [CoverCollectionManageActivity] 同源（同一 [CoverCollectionManager] 与同一
 * [CoverCollectionManageScreen]），差异仅在宿主：这里用 Compose 作用域 + Fragment 结果 launcher，
 * 避免把 Activity 生命周期逻辑带进合并页；旧页保留深链，行为需保持一致。
 */
@Composable
internal fun CoverCollectionManageTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? androidx.appcompat.app.AppCompatActivity
    val scope = rememberCoroutineScope()
    val palette = rememberAppManagementPalette()
    var isNight by rememberSaveable { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<CoverCollectionManager.Entry>>(emptyList()) }
    var cloudContainerId by remember { mutableStateOf<String?>(null) }
    var containerSelectorVisible by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            entries = CoverCollectionManager.loadEntries(isNight, cloudContainerId, CLOUD_SCOPE)
        }
    }

    fun refreshContainer() {
        val containers = AppCloudStorage.listContainers().filter { it.enabled }
        containerSelectorVisible = AppCloudStorage.type == CloudStorageType.S3
        cloudContainerId = if (containerSelectorVisible) {
            AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id ?: containers.firstOrNull()?.id
        } else {
            containers.firstOrNull()?.id
        }
    }

    fun runAction(block: suspend () -> Unit) {
        scope.launch {
            kotlin.runCatching { block() }
                .onFailure { context.toastOnUi(it.localizedMessage) }
            reload()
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
                selectedIndex = containers.indexOfFirst { it.id == selected }
            ) { index: Int ->
                val container = containers.getOrNull(index) ?: return@showComposeChoiceListDialog
                if (container.id == selected) return@showComposeChoiceListDialog
                AppCloudStorage.selectContainer(CLOUD_SCOPE, container.id)
                cloudContainerId = container.id
                reload()
            }
        }
    }

    fun showCreateDialog() {
        activity?.showComposeTextInputDialog(
            title = context.getString(R.string.cover_collection_name),
            hint = context.getString(R.string.cover_collection_name),
            onPositive = { name: String ->
                scope.launch {
                    kotlin.runCatching { CoverCollectionManager.create(name, isNight) }
                        .onFailure { context.toastOnUi(it.localizedMessage) }
                    reload()
                }
            }
        )
    }

    fun showRenameDialog(entry: CoverCollectionManager.Entry) {
        if (entry.source == CoverCollectionManager.Source.REMOTE) return
        activity?.showComposeTextInputDialog(
            title = context.getString(R.string.cover_collection_name),
            hint = context.getString(R.string.cover_collection_name),
            initialValue = entry.collection.name,
            onPositive = { name: String ->
                scope.launch {
                    kotlin.runCatching { CoverCollectionManager.rename(entry.collection, name) }
                        .onFailure { context.toastOnUi(it.localizedMessage) }
                    reload()
                }
            }
        )
    }

    val importZipLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            scope.launch {
                kotlin.runCatching {
                    val file = withContext(Dispatchers.IO) {
                        val dir = context.externalFiles.getFile("coverCollectionImports").apply { mkdirs() }
                        val target = File(dir, "cover_${System.currentTimeMillis()}.zip")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(target).use { output -> input.copyTo(output) }
                        }
                        target
                    }
                    CoverCollectionManager.importPackage(context, file, isNight)
                }.onFailure { context.toastOnUi(it.localizedMessage) }
                reload()
            }
        }
    }
    val exportZipLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        if (result.uri != null) context.toastOnUi(R.string.export_success)
    }

    fun showAddActions() {
        context.showComposeChoiceListDialog(
            title = context.getString(R.string.add),
            labels = listOf(
                context.getString(R.string.cover_collection_add),
                context.getString(R.string.cover_collection_import_zip)
            )
        ) { index: Int ->
            when (index) {
                0 -> showCreateDialog()
                1 -> importZipLauncher.launch {
                    mode = HandleFileContract.FILE
                    allowExtensions = arrayOf("zip")
                }
            }
        }
    }

    fun coverActions(entry: CoverCollectionManager.Entry): List<AppManagementMenuAction> = buildList {
        if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverTabAction.RENAME)
        if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverTabAction.EXPORT)
        if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverTabAction.UPLOAD)
        if (entry.source != CoverCollectionManager.Source.LOCAL) add(CoverTabAction.DOWNLOAD)
        if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverTabAction.DELETE_LOCAL)
        if (entry.source != CoverCollectionManager.Source.LOCAL) add(CoverTabAction.DELETE_REMOTE)
    }.map { action ->
        AppManagementMenuAction(
            text = context.getString(action.titleRes),
            danger = action == CoverTabAction.DELETE_LOCAL || action == CoverTabAction.DELETE_REMOTE
        ) {
            when (action) {
                CoverTabAction.RENAME -> showRenameDialog(entry)
                CoverTabAction.EXPORT -> scope.launch {
                    kotlin.runCatching { CoverCollectionManager.exportZip(entry) }
                        .onSuccess { zipFile ->
                            exportZipLauncher.launch {
                                mode = HandleFileContract.EXPORT
                                showUploadUrl = false
                                fileData = HandleFileContract.FileData(
                                    zipFile.name, zipFile, "application/zip"
                                )
                            }
                        }
                        .onFailure { context.toastOnUi(it.localizedMessage) }
                }

                CoverTabAction.UPLOAD -> runAction {
                    CoverCollectionManager.upload(entry, cloudContainerId, CLOUD_SCOPE)
                }

                CoverTabAction.DOWNLOAD -> runAction {
                    CoverCollectionManager.download(entry, cloudContainerId, CLOUD_SCOPE)
                }

                CoverTabAction.DELETE_LOCAL -> runAction { CoverCollectionManager.deleteLocal(entry) }
                CoverTabAction.DELETE_REMOTE -> runAction {
                    CoverCollectionManager.deleteRemote(entry, cloudContainerId, CLOUD_SCOPE)
                }
            }
        }
    }

    fun openDetail(entry: CoverCollectionManager.Entry) {
        if (entry.source == CoverCollectionManager.Source.REMOTE) {
            runAction { CoverCollectionManager.download(entry, cloudContainerId, CLOUD_SCOPE) }
            return
        }
        val item = entry.collection
        context.startActivity<CoverCollectionDetailActivity> {
            putExtra("isNight", item.isNight)
            putExtra("id", item.id)
        }
    }

    // 云容器选择态先就绪，再按 (夜间/容器) 加载；容器变化会自动触发一次重载
    LaunchedEffect(Unit) { refreshContainer() }
    LaunchedEffect(isNight, cloudContainerId) { reload() }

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
            CoverCollectionManageScreen(
                isNight = isNight,
                entries = entries,
                onTabChanged = { night ->
                    isNight = night
                    refreshContainer()
                },
                onItemClick = { entry -> openDetail(entry) },
                itemActions = { entry -> coverActions(entry) },
                onAddClick = { showAddActions() }
            )
        }
    }

    // 首次进入同步云容器选择态（S3 才显示选择行）
}

private enum class CoverTabAction(val titleRes: Int) {
    RENAME(R.string.edit),
    EXPORT(R.string.theme_export_zip),
    UPLOAD(R.string.theme_upload_remote),
    DOWNLOAD(R.string.theme_download_local),
    DELETE_LOCAL(R.string.theme_delete_local),
    DELETE_REMOTE(R.string.theme_delete_remote)
}

private const val CLOUD_SCOPE = "coverCollection"

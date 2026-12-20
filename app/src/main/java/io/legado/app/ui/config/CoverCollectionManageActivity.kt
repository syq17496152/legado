package io.legado.app.ui.config

import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.model.BookCover
import io.legado.app.service.kernel.AppSettingsKernel
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppTabRow
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * R48：统一「封面」页。
 *
 * 头部单行（左：书籍封面 / 文件夹封面；右：日间 / 夜间，日夜状态两 Tab 共享），
 * Tab0 复用原 [CoverCollectionManageScreen]（封面图集全部能力 + 「当前使用」选用/模式/不使用），
 * Tab1 渲染 [FolderCoverManageTab]（R47 文件夹封面管理能力）。
 */
class CoverCollectionManageActivity : BaseActivity<ViewBinding>() {

    // 原 activity_cover_collection_manage.xml 已退役（CE-b，含顶栏包 §4.1）：
    // composeShell 合成壳 + attachComposeContent 单源；顶栏由 installGlassTopBar 的运行时注入改为页内直接渲染
    override val binding: ViewBinding by lazy { composeShell(this) }

    private val isNightState = mutableStateOf(false)
    private val entriesState = mutableStateOf<List<CoverCollectionManager.Entry>>(emptyList())
    private var cloudContainerId: String? = null
    // W5.3：S3 容器按钮显隐改 Compose 状态驱动（对齐 TopBarManage 3.1 模式），顶栏迁 installGlassTopBar
    private var containerActionVisible by mutableStateOf(false)
    private var loadJob: kotlinx.coroutines.Job? = null
    /** R43.5：onActivityCreated 已加载 ⇒ 首次 onResume 不重复加载（避免首开双份 IO/网络）。 */
    private var skipFirstResumeReload = true
    private val importZip = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri -> importZip(uri) }
    }
    private val exportZip = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { toastOnUi(R.string.export_success) }
    }

    // R48：统一封面页状态 —— 顶层 Tab（0=书籍封面 / 1=文件夹封面）、Tab1 重载信号、当前使用图集与模式
    private val coverTabState = mutableIntStateOf(0)
    private val folderReloadTickState = mutableIntStateOf(0)
    private val selectedIdState = mutableStateOf<String?>(null)
    private val modeState = mutableStateOf(CoverCollectionManager.MODE_RANDOM)

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        coverTabState.intValue = resolveInitialCoverTab(savedInstanceState)
        isNightState.value = savedInstanceState?.getBoolean(STATE_COVER_NIGHT) ?: AppConfig.isNightTheme
        refreshSelectedState()
        initComposeContent()
        loadCollections()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_COVER_TAB, coverTabValue(coverTabState.intValue))
        outState.putBoolean(STATE_COVER_NIGHT, isNightState.value)
    }

    /** 重建保持 > Intent extra > 上次记忆（缺省 book）；非法值兜底 book。 */
    private fun resolveInitialCoverTab(savedInstanceState: Bundle?): Int {
        savedInstanceState?.getString(STATE_COVER_TAB)?.let { return coverTabIndexOf(it) }
        intent.getStringExtra(EXTRA_COVER_TAB)?.let { return coverTabIndexOf(it) }
        return coverTabIndexOf(appCtx.getPrefString(PreferKey.coverManageLastTab))
    }

    private fun coverTabIndexOf(tab: String?): Int = if (tab == COVER_TAB_FOLDER) 1 else 0

    private fun coverTabValue(index: Int): String = if (index == 1) COVER_TAB_FOLDER else COVER_TAB_BOOK

    @OptIn(ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        binding.root.attachComposeContent {
            Column(modifier = Modifier.fillMaxSize()) {
                // ---- 顶栏（原 installGlassTopBar 注入的 GlassTopAppBar：标题/返回/条件云容器动作逐项不变）----
                LegadoTheme {
                    GlassTopAppBar(
                        title = getString(R.string.decoration_category_cover),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = {
                            TopBarActionRow(
                                if (coverTabState.intValue == 1) {
                                    listOf(
                                        MenuAction(
                                            iconRes = R.drawable.ic_refresh_black_24dp,
                                            title = getString(R.string.folder_cover_restore_builtin),
                                            alwaysShow = true
                                        ) { confirmRestoreBuiltin() }
                                    )
                                } else if (containerActionVisible) {
                                    listOf(
                                        MenuAction(
                                            iconRes = R.drawable.ic_outline_cloud_24,
                                            title = getString(R.string.s3_bucket),
                                            alwaysShow = true
                                        ) { showContainerSelector() }
                                    )
                                } else {
                                    emptyList()
                                }
                            )
                        }
                    )
                    // R48：头部单行 —— 左功能 Tab（书籍封面/文件夹封面）+ 右日夜切换（共享唯一 isNightState）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppTabRow(
                            items = listOf(
                                stringResource(R.string.cover_tab_book),
                                stringResource(R.string.cover_tab_folder)
                            ),
                            selectedIndex = coverTabState.intValue,
                            onSelected = ::onCoverTabSelected,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        AppTabRow(
                            items = listOf(
                                stringResource(R.string.theme_day),
                                stringResource(R.string.theme_night)
                            ),
                            selectedIndex = if (isNightState.value) 1 else 0,
                            onSelected = ::onCoverNightTabSelected,
                            modifier = Modifier.width(148.dp)
                        )
                    }
                }
                // ---- 原 recycler_view 位置（清壳后手拼的 ComposeView）----
                // 修复：原 XML 的 `btn_add`（「创建图集」）是**可见但不可点击**的重复按钮（页面内已有真实入口），
                // 且以 match_parent 高度的手拼 ComposeView 挤在根 LinearLayout 尾部 ⇒ 内容区被挤占 96px；
                // 换装后由 `weight(1f)` 承载屏幕内容，该残留死节点随壳退役（已入 updateLog）
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (coverTabState.intValue == 0) {
                        CoverCollectionManageScreen(
                            isNight = isNightState.value,
                            entries = entriesState.value,
                            onTabChanged = { night ->
                                isNightState.value = night
                                loadCollections()
                            },
                            onItemClick = ::openDetail,
                            itemActions = ::coverActions,
                            onAddClick = ::showAddActions,
                            selectedId = selectedIdState.value,
                            mode = modeState.value,
                            onSelectEntry = ::selectEntry,
                            onModeChanged = ::changeCoverMode,
                            onClearSelection = ::clearSelectedCover,
                            showDayNightTab = false
                        )
                    } else {
                        FolderCoverManageTab(
                            isNight = isNightState.value,
                            onNightChanged = { night -> isNightState.value = night },
                            reloadTick = folderReloadTickState.intValue,
                            onGlobalDefaultClick = ::openGlobalDefaultAppearance
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateContainerMenu()
        refreshSelectedState()
        if (skipFirstResumeReload) {
            skipFirstResumeReload = false
        } else if (coverTabState.intValue == 0) {
            loadCollections()
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    // ---- R48：顶层 Tab / 共享日夜 / 当前使用状态 ----

    private fun onCoverTabSelected(index: Int) {
        val next = if (index == 1) 1 else 0
        if (coverTabState.intValue == next) return
        coverTabState.intValue = next
        AppSettingsKernel.coverManageLastTabSave(coverTabValue(next))
        if (next == 0) {
            refreshSelectedState()
            loadCollections()
        }
    }

    private fun onCoverNightTabSelected(index: Int) {
        val night = index == 1
        if (night == isNightState.value) return
        isNightState.value = night
        refreshSelectedState()
        if (coverTabState.intValue == 0) {
            loadCollections()
        }
        // Tab1（FolderCoverManageTab）以 isNight 为 LaunchedEffect key 自行重载数据
    }

    private fun refreshSelectedState() {
        val night = isNightState.value
        selectedIdState.value = appCtx.getPrefString(
            if (night) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        )?.takeIf { it.isNotBlank() }
        modeState.value = appCtx.getPrefString(
            if (night) PreferKey.coverCollectionModeNight else PreferKey.coverCollectionModeDay,
            CoverCollectionManager.MODE_RANDOM
        )?.takeIf { it.isNotBlank() } ?: CoverCollectionManager.MODE_RANDOM
    }

    private fun selectEntry(entry: CoverCollectionManager.Entry) {
        val night = isNightState.value
        CoverCollectionManager.setSelected(night, entry.collection.id)
        lifecycleScope.launch {
            kotlin.runCatching {
                AppearanceKitManager.syncCurrentCoverCollectionRef(night, entry.collection)
            }
        }
        notifyCoverSelectionChanged()
        refreshSelectedState()
    }

    private fun clearSelectedCover() {
        val night = isNightState.value
        CoverCollectionManager.setSelected(night, null)
        lifecycleScope.launch {
            kotlin.runCatching {
                AppearanceKitManager.syncCurrentCoverCollectionRef(night, null)
            }
        }
        notifyCoverSelectionChanged()
        refreshSelectedState()
    }

    private fun changeCoverMode(mode: String) {
        val night = isNightState.value
        AppSettingsKernel.coverCollectionModeSave(night, mode)
        refreshSelectedState()
        notifyCoverSelectionChanged()
    }

    /** 与 DecorationAppearanceFragment.selectCoverCollection 同源刷新：默认封面缓存 + 书架/详情。 */
    private fun notifyCoverSelectionChanged() {
        BookCover.upDefaultCover()
        postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
        postEvent(EventBus.REFRESH_BOOK_INFO, false)
    }

    private fun openGlobalDefaultAppearance() {
        startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.DECORATION_APPEARANCE)
            putExtra(ConfigActivity.EXTRA_DECORATION_ANCHOR, DecorationAnchor.APPEARANCE_COVER)
        }
    }

    private fun confirmRestoreBuiltin() {
        confirmRestoreBuiltinFolderCovers(this) {
            folderReloadTickState.intValue++
        }
    }

    private fun updateContainerMenu() {
        val containers = AppCloudStorage.listContainers().filter { it.enabled }
        if (AppCloudStorage.type != CloudStorageType.S3) {
            cloudContainerId = containers.firstOrNull()?.id
            containerActionVisible = false
            return
        }
        cloudContainerId = AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id
        containerActionVisible = true
    }

    private fun showContainerSelector() {
        lifecycleScope.launch {
            val containers = withContext(Dispatchers.IO) { AppCloudStorage.listContainers().filter { it.enabled } }
            if (containers.isEmpty()) {
                toastOnUi(R.string.cloud_storage_config_required)
                return@launch
            }
            val selected = cloudContainerId ?: AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id
            showComposeChoiceListDialog(
                title = getString(R.string.s3_bucket),
                labels = containers.map(AppCloudStorage::containerDisplayLabel),
                selectedIndex = containers.indexOfFirst { it.id == selected }
            ) { index ->
                val container = containers.getOrNull(index) ?: return@showComposeChoiceListDialog
                if (container.id == selected) return@showComposeChoiceListDialog
                AppCloudStorage.selectContainer(CLOUD_SCOPE, container.id)
                cloudContainerId = container.id
                updateContainerMenu()
                loadCollections()
            }
        }
    }

    private fun loadCollections() {
        val isNight = isNightState.value
        val containerId = cloudContainerId
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            // R43.5 两段式：先展示本地快照（本地合集 + 远端缓存，不联网），首屏不等远端
            val snapshot = runCatching {
                withContext(Dispatchers.IO) {
                    CoverCollectionManager.loadSnapshot(isNight, containerId)
                }
            }.getOrElse { emptyList() }
            entriesState.value = snapshot
            // 后台刷新远端并合并（远端 4s 超时；失败保留本地快照）
            val fresh = runCatching {
                withContext(Dispatchers.IO) {
                    CoverCollectionManager.loadEntries(isNight, containerId, CLOUD_SCOPE)
                }
            }.getOrNull()
            if (fresh != null) {
                entriesState.value = fresh
            }
        }
    }

    private fun showAddActions() {
        showComposeChoiceListDialog(
            title = getString(R.string.add),
            labels = arrayListOf(
                getString(R.string.cover_collection_add),
                getString(R.string.cover_collection_import_zip)
            )
        ) { index ->
            when (index) {
                0 -> showCreateDialog()
                1 -> importZip.launch {
                    mode = HandleFileContract.FILE
                    allowExtensions = arrayOf("zip")
                }
            }
        }
    }

    private fun showCreateDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.cover_collection_name),
            hint = getString(R.string.cover_collection_name),
            onPositive = { name ->
                lifecycleScope.launch {
                    kotlin.runCatching {
                        CoverCollectionManager.create(name, isNightState.value)
                    }.onFailure {
                        toastOnUi(it.localizedMessage)
                    }
                    loadCollections()
                }
            }
        )
    }

    private fun showRenameDialog(entry: CoverCollectionManager.Entry) {
        if (entry.source == CoverCollectionManager.Source.REMOTE) return
        showComposeTextInputDialog(
            title = getString(R.string.cover_collection_name),
            hint = getString(R.string.cover_collection_name),
            initialValue = entry.collection.name,
            onPositive = { name ->
                lifecycleScope.launch {
                    kotlin.runCatching { CoverCollectionManager.rename(entry.collection, name) }
                        .onFailure { toastOnUi(it.localizedMessage) }
                    loadCollections()
                }
            }
        )
    }

    private fun importZip(uri: Uri) {
        lifecycleScope.launch {
            kotlin.runCatching {
                val file = withContext(Dispatchers.IO) {
                    val dir = externalFiles.getFile("coverCollectionImports").apply { mkdirs() }
                    val target = File(dir, "cover_${System.currentTimeMillis()}.zip")
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                    target
                }
                CoverCollectionManager.importPackage(this@CoverCollectionManageActivity, file, isNightState.value)
            }.onFailure {
                toastOnUi(it.localizedMessage)
            }
            loadCollections()
        }
    }

    private fun openDetail(entry: CoverCollectionManager.Entry) {
        if (entry.source == CoverCollectionManager.Source.REMOTE) {
            runAction { CoverCollectionManager.download(entry, cloudContainerId, CLOUD_SCOPE) }
            return
        }
        val item = entry.collection
        startActivity<CoverCollectionDetailActivity> {
            putExtra("isNight", item.isNight)
            putExtra("id", item.id)
        }
    }

    private fun exportCollection(entry: CoverCollectionManager.Entry) {
        lifecycleScope.launch {
            kotlin.runCatching { CoverCollectionManager.exportZip(entry) }
                .onSuccess { zipFile ->
                    exportZip.launch {
                        mode = HandleFileContract.EXPORT
                        showUploadUrl = false
                        fileData = HandleFileContract.FileData(zipFile.name, zipFile, "application/zip")
                    }
                }
                .onFailure { toastOnUi(it.localizedMessage) }
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        lifecycleScope.launch {
            kotlin.runCatching { block() }
                .onFailure { toastOnUi(it.localizedMessage) }
            loadCollections()
        }
    }

    private fun coverActions(entry: CoverCollectionManager.Entry): List<AppManagementMenuAction> {
        val isCurrent = selectedIdState.value == entry.collection.id
        val actions = buildList {
            if (isCurrent) add(CoverAction.UNSET_CURRENT) else add(CoverAction.SET_CURRENT)
            if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverAction.RENAME)
            if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverAction.EXPORT)
            if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverAction.UPLOAD)
            if (entry.source != CoverCollectionManager.Source.LOCAL) add(CoverAction.DOWNLOAD)
            if (entry.source != CoverCollectionManager.Source.REMOTE) add(CoverAction.DELETE_LOCAL)
            if (entry.source != CoverCollectionManager.Source.LOCAL) add(CoverAction.DELETE_REMOTE)
        }
        return actions.map { action ->
            AppManagementMenuAction(
                text = getString(action.titleRes),
                danger = action == CoverAction.DELETE_LOCAL || action == CoverAction.DELETE_REMOTE
            ) {
                when (action) {
                    CoverAction.SET_CURRENT -> selectEntry(entry)
                    CoverAction.UNSET_CURRENT -> clearSelectedCover()
                    CoverAction.RENAME -> showRenameDialog(entry)
                    CoverAction.EXPORT -> exportCollection(entry)
                    CoverAction.UPLOAD -> runAction { CoverCollectionManager.upload(entry, cloudContainerId, CLOUD_SCOPE) }
                    CoverAction.DOWNLOAD -> runAction { CoverCollectionManager.download(entry, cloudContainerId, CLOUD_SCOPE) }
                    CoverAction.DELETE_LOCAL -> runAction { CoverCollectionManager.deleteLocal(entry) }
                    CoverAction.DELETE_REMOTE -> runAction { CoverCollectionManager.deleteRemote(entry, cloudContainerId, CLOUD_SCOPE) }
                }
            }
        }
    }

    companion object {
        /** R48：统一「封面」页顶层 Tab 的 Intent extra key。 */
        const val EXTRA_COVER_TAB = "coverTab"
        const val COVER_TAB_BOOK = "book"
        const val COVER_TAB_FOLDER = "folder"
        private const val CLOUD_SCOPE = "coverCollection"
        private const val STATE_COVER_TAB = "stateCoverTab"
        private const val STATE_COVER_NIGHT = "stateCoverNight"
    }

    private enum class CoverAction(val titleRes: Int) {
        SET_CURRENT(R.string.cover_collection_set_current),
        UNSET_CURRENT(R.string.cover_collection_unset),
        RENAME(R.string.edit),
        EXPORT(R.string.theme_export_zip),
        UPLOAD(R.string.theme_upload_remote),
        DOWNLOAD(R.string.theme_download_local),
        DELETE_LOCAL(R.string.theme_delete_local),
        DELETE_REMOTE(R.string.theme_delete_remote)
    }
}

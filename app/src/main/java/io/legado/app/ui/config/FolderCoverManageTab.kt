package io.legado.app.ui.config

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.ui.theme.ThemeSync
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.postEvent
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * R48：统一「封面」页的「文件夹封面」Tab —— 从旧 [FolderCoverManageActivity] 迁移的 R47 管理能力
 * （套件绑定 / 合集列表 / 新建 / 删除 / 详情跳转 / 恢复内置）。
 *
 * 日夜状态由宿主统一页共享下发（本 Tab 内不渲染日夜切换）；
 * [reloadTick] 变化（如顶栏「恢复内置合集」）与 `ON_RESUME` 均触发重载。
 */
@Composable
internal fun FolderCoverManageTab(
    isNight: Boolean,
    onNightChanged: (Boolean) -> Unit,
    reloadTick: Int = 0,
    onGlobalDefaultClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val kitsState = remember { mutableStateOf<List<FolderCoverKitRow>>(emptyList()) }
    val entriesState = remember { mutableStateOf<List<FolderCoverManager.Entry>>(emptyList()) }
    val pendingNewNameState = remember { mutableStateOf("") }

    fun load() {
        scope.launch {
            kotlin.runCatching {
                val night = isNight
                val covers = FolderCoverManager.loadEntries(night)
                val kitList = AppearanceKitManager.builtinThemeKits() + AppearanceKitManager.importedThemeKits()
                val rows = kitList.map { kit ->
                    FolderCoverKitRow(
                        id = kit.id,
                        name = kit.name,
                        summary = folderCoverKitSummary(context, kit.id, night, covers)
                    )
                }
                entriesState.value = covers
                kitsState.value = rows
            }.onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    fun notifyFolderCoverChanged() {
        ThemeSync.bump()
        postEvent(EventBus.NOTIFY_MAIN, true)
        postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
    }

    fun deleteCollection(entry: FolderCoverManager.Entry) {
        scope.launch {
            kotlin.runCatching { FolderCoverManager.deleteLocal(entry) }
                .onFailure { context.toastOnUi(it.localizedMessage) }
            notifyFolderCoverChanged()
            load()
        }
    }

    fun showKitSpecifiedDialog(kitId: String, night: Boolean, cover: FolderCoverManager.FolderCover) {
        val images = FolderCoverManager.imageFiles(cover)
        val labels = arrayListOf(context.getString(R.string.folder_cover_specified_auto)) +
            images.indices.map { idx ->
                FolderCoverManager.labelsFor(cover).getOrNull(idx)?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.folder_cover_item_default, idx + 1)
            }
        activity?.showComposeChoiceListDialog(
            title = context.getString(R.string.folder_cover_specified_global),
            labels = labels
        ) { index ->
            val chosen = if (index <= 0) null else images.getOrNull(index - 1)
            val old = FolderCoverManager.kitConfig(kitId, night) ?: FolderCoverManager.KitFolderCoverConfig(
                dirName = cover.dirName
            )
            FolderCoverManager.setKitConfig(kitId, night, old.copy(specifiedGlobal = chosen.orEmpty()))
            notifyFolderCoverChanged()
            load()
        }
    }

    fun editKit(row: FolderCoverKitRow) {
        val night = isNight
        val covers = entriesState.value
        val labels = arrayListOf(
            context.getString(R.string.folder_cover_follow_global),
            context.getString(R.string.folder_cover_unused)
        ) + covers.map { "${it.cover.name} (${FolderCoverManager.imageFiles(it.cover).size})" }
        activity?.showComposeChoiceListDialog(
            title = "${row.name} · ${context.getString(R.string.folder_cover_select)}",
            labels = labels
        ) { index ->
            if (index <= 1) {
                val dirName = if (index == 1) FolderCoverManager.DIR_NONE else ""
                FolderCoverManager.setKitConfig(row.id, night, FolderCoverManager.KitFolderCoverConfig(dirName = dirName))
                notifyFolderCoverChanged()
                load()
            } else {
                val entry = covers.getOrNull(index - 2)
                if (entry != null) {
                    activity?.showComposeChoiceListDialog(
                        title = "${row.name} · ${context.getString(R.string.folder_cover_mode)}",
                        labels = arrayListOf(
                            context.getString(R.string.folder_cover_mode_sequence),
                            context.getString(R.string.folder_cover_mode_random),
                            context.getString(R.string.folder_cover_mode_specified)
                        )
                    ) { modeIndex ->
                        val mode = when (modeIndex) {
                            1 -> FolderCoverManager.MODE_RANDOM
                            2 -> FolderCoverManager.MODE_SPECIFIED
                            else -> FolderCoverManager.MODE_SEQUENCE
                        }
                        val old = FolderCoverManager.kitConfig(row.id, night) ?: FolderCoverManager.KitFolderCoverConfig()
                        val next = old.copy(dirName = entry.cover.dirName, mode = mode)
                        FolderCoverManager.setKitConfig(row.id, night, next)
                        notifyFolderCoverChanged()
                        load()
                        if (mode == FolderCoverManager.MODE_SPECIFIED &&
                            FolderCoverManager.imageFiles(entry.cover).size > 1
                        ) {
                            showKitSpecifiedDialog(row.id, night, entry.cover)
                        }
                    }
                }
            }
        }
    }

    fun openDetail(entry: FolderCoverManager.Entry) {
        context.startActivity<FolderCoverDetailActivity> {
            putExtra("isNight", isNight)
            putExtra("dirName", entry.cover.dirName)
        }
    }

    fun entryActions(entry: FolderCoverManager.Entry): List<AppManagementMenuAction> {
        val actions = mutableListOf<AppManagementMenuAction>()
        if (!entry.cover.builtin) {
            actions.add(
                AppManagementMenuAction(
                    text = context.getString(R.string.folder_cover_delete_collection),
                    danger = true
                ) {
                    activity?.showComposeConfirmDialog(
                        title = context.getString(R.string.folder_cover_delete_collection),
                        message = context.getString(R.string.folder_cover_delete_collection_confirm),
                        positiveText = context.getString(R.string.yes),
                        negativeText = context.getString(R.string.no),
                        dangerPositive = true,
                        onPositive = { deleteCollection(entry) }
                    )
                }
            )
        }
        return actions
    }

    val pickNewImages = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            kotlin.runCatching {
                FolderCoverManager.createCollection(context, pendingNewNameState.value, isNight, uris)
            }.onFailure { context.toastOnUi(it.localizedMessage) }
            notifyFolderCoverChanged()
            load()
        }
    }

    fun showCreateDialog() {
        activity?.showComposeTextInputDialog(
            title = context.getString(R.string.folder_cover_new_collection),
            hint = context.getString(R.string.folder_cover_name_hint),
            onPositive = { name ->
                pendingNewNameState.value = name
                pickNewImages.launch("image/*")
            }
        )
    }

    // R48：首次进入 / 日夜切换 / 宿主重载信号（恢复内置）均重载数据
    LaunchedEffect(isNight, reloadTick) { load() }
    // 从合集详情页返回时即时刷新列表
    DisposableEffect(lifecycleOwner, isNight) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) load()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    FolderCoverManageScreen(
        isNight = isNight,
        kits = kitsState.value,
        entries = entriesState.value,
        onTabChanged = onNightChanged,
        onKitClick = { row -> editKit(row) },
        onEntryClick = { entry -> openDetail(entry) },
        entryActions = { entry -> entryActions(entry) },
        onAddClick = { showCreateDialog() },
        showDayNightTab = false,
        onGlobalDefaultClick = onGlobalDefaultClick,
        modifier = modifier
    )
}

/**
 * R48：恢复内置文件夹封面合集（统一页顶栏动作与 Tab 能力同源）。
 * 确认弹窗 → `AppearanceKitManager.restoreBuiltinFolderCovers()` → 通知刷新 → [onChanged]。
 */
internal fun confirmRestoreBuiltinFolderCovers(activity: AppCompatActivity, onChanged: () -> Unit) {
    activity.showComposeConfirmDialog(
        title = activity.getString(R.string.folder_cover_restore_builtin),
        message = activity.getString(R.string.folder_cover_restore_builtin_confirm),
        positiveText = activity.getString(R.string.yes),
        negativeText = activity.getString(R.string.no),
        onPositive = {
            activity.lifecycleScope.launch {
                kotlin.runCatching { AppearanceKitManager.restoreBuiltinFolderCovers() }
                    .onSuccess { if (it) activity.toastOnUi(R.string.folder_cover_restore_done) }
                    .onFailure { activity.toastOnUi(it.localizedMessage) }
                ThemeSync.bump()
                postEvent(EventBus.NOTIFY_MAIN, true)
                postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
                onChanged()
            }
        }
    )
}

/** R48：单行套件绑定摘要（与 R47 `FolderCoverManageActivity.kitSummary` 同源）。 */
private fun folderCoverKitSummary(
    context: android.content.Context,
    kitId: String,
    isNight: Boolean,
    covers: List<FolderCoverManager.Entry>
): String {
    val cfg = FolderCoverManager.kitConfig(kitId, isNight)
    val bindingDir = AppearanceKitManager.kitFolderCoverDir(kitId, isNight)
    val globalDir = FolderCoverManager.selectedDirName(isNight).takeIf { it.isNotBlank() }
    val dir = FolderCoverManager.resolveSelectedDir(cfg, bindingDir, globalDir)
    if (cfg?.dirName == FolderCoverManager.DIR_NONE || (dir == null && cfg != null && cfg.dirName == FolderCoverManager.DIR_NONE)) {
        return context.getString(R.string.folder_cover_unused)
    }
    if (dir == null) return context.getString(R.string.folder_cover_none)
    val inheritGlobal = cfg != null && cfg.dirName.isBlank() || (cfg == null && bindingDir.isNullOrBlank())
    if (inheritGlobal) {
        val name = covers.firstOrNull { it.cover.dirName == dir }?.cover?.name ?: dir
        return "${context.getString(R.string.folder_cover_follow_global)} · $name"
    }
    val eff = FolderCoverManager.effectiveConfig(isNight, kitId)
    val name = covers.firstOrNull { it.cover.dirName == dir }?.cover?.name ?: eff.cover?.name ?: dir
    return "$name · ${folderCoverModeLabel(context, eff.mode)}"
}

private fun folderCoverModeLabel(context: android.content.Context, mode: String): String = context.getString(
    when (mode) {
        FolderCoverManager.MODE_RANDOM -> R.string.folder_cover_mode_random
        FolderCoverManager.MODE_SPECIFIED -> R.string.folder_cover_mode_specified
        else -> R.string.folder_cover_mode_sequence
    }
)

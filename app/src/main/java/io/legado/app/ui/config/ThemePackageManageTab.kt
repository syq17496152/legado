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
import androidx.core.graphics.toColorInt
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.ThemeApplySnapshot
import io.legado.app.help.config.ThemeApplySnapshotStore
import io.legado.app.help.config.ThemeApplyUndoWindowMs
import io.legado.app.help.config.ThemeBottomBarSpecs
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.ThemePackageManager
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 界面组件管理 · 主题包 Tab（AD-23 / 6.8b）。
 *
 * 复用 [ThemePackageManageScreen] 与 [ThemePackageManager]：列表 + 应用/导入/导出/删除在本页完成；
 * 完整主题编辑器仍在旧 [ThemeManageActivity]（保留深链，作为上下文快捷入口登记）。
 */
@Composable
internal fun ThemePackageManageTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context as? AppCompatActivity
    val scope = rememberCoroutineScope()
    var isNightTheme by remember { mutableStateOf(AppConfig.isNightTheme) }
    var entries by remember { mutableStateOf<List<ThemePackageManager.Entry>>(emptyList()) }
    var summary by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadVersion by remember { mutableStateOf(0) }
    // R27.3：导入/应用前先弹预览，确认后才应用；取消不产生副作用
    var previewEntry by remember { mutableStateOf<ThemePackageManager.Entry?>(null) }
    // R27.6：应用后 5 分钟内可撤销（顶部撤销条，超时自动隐藏）
    var undoSnapshot by remember { mutableStateOf<ThemeApplySnapshot?>(null) }
    var undoTick by remember { mutableStateOf(0) }
    LaunchedEffect(undoTick) {
        if (undoSnapshot != null) {
            delay(ThemeApplyUndoWindowMs)
            undoSnapshot = null
        }
    }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    fun dayShortName(night: Boolean): String =
        context.getString(if (night) R.string.theme_night_short else R.string.theme_day_short)

    fun isApplied(entry: ThemePackageManager.Entry): Boolean {
        val key = if (entry.packageInfo.isNightTheme) PreferKey.dNThemeDirName else PreferKey.dThemeDirName
        val stored = context.getPrefString(key).orEmpty()
        return stored.isNotBlank() && stored == entry.dirName
    }

    fun entryInfo(entry: ThemePackageManager.Entry): String {
        val pkg = entry.packageInfo
        return buildString {
            if (isApplied(entry)) {
                append(context.getString(R.string.theme_current_applied))
                append(" · ")
            }
            append(dayShortName(pkg.isNightTheme))
            append(" · ")
            val time = maxOf(pkg.updatedAt, entry.remoteUpdatedAt)
            append(if (time > 0) dateFormat.format(Date(time)) else context.getString(R.string.theme_time_unknown))
        }
    }

    fun String?.toPreviewColor(night: Boolean): Int = kotlin.runCatching {
        val raw = this?.trim().orEmpty()
        (if (raw.startsWith("#")) raw else "#$raw").toColorInt()
    }.getOrElse {
        // 预览兜底色：主题包未提供色值时按明/暗取纯黑/纯白（仅预览卡使用，不参与页面取色）
        if (night) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    fun String?.toOptionalPreviewColor(): Int? {
        val raw = this?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return kotlin.runCatching { (if (raw.startsWith("#")) raw else "#$raw").toColorInt() }.getOrNull()
    }

    fun previewData(entry: ThemePackageManager.Entry): ThemePreviewData {
        val config = kotlin.runCatching { ThemePackageManager.getConfig(entry) }
            .getOrElse { entry.packageInfo.config }
        val night = entry.packageInfo.isNightTheme
        val backgroundPath = config?.backgroundImgPath?.takeIf { it.isNotBlank() }
        val signature = backgroundPath
            ?.takeIf { !it.startsWith("http", ignoreCase = true) }
            ?.let { path ->
                val file = File(path)
                if (file.exists()) ObjectKey("${file.absolutePath}:${file.length()}:${file.lastModified()}") else null
            }
        return ThemePreviewData(
            fallbackColor = config?.backgroundColor.toPreviewColor(night),
            primaryColor = config?.primaryColor.toPreviewColor(night),
            accentColor = config?.accentColor.toPreviewColor(night),
            bottomBackground = config?.bottomBackground.toPreviewColor(night),
            cardColor = config?.cardColor.toOptionalPreviewColor(),
            mutedColor = config?.mutedColor.toOptionalPreviewColor(),
            tabBackgroundColor = config?.tabBackgroundColor.toOptionalPreviewColor(),
            uiLayoutAlpha = config?.uiLayoutAlpha?.coerceIn(0, 100) ?: 100,
            backgroundPath = backgroundPath,
            signature = signature
        )
    }

    /** R27.6：按日/夜/OLED 环境生成目标包预览（OLED 强制纯黑底）；不改全局状态 */
    fun previewDataForMode(entry: ThemePackageManager.Entry, mode: ThemePreviewMode): ThemePreviewData {
        val config = kotlin.runCatching { ThemePackageManager.getConfig(entry) }
            .getOrElse { entry.packageInfo.config }
        val night = mode != ThemePreviewMode.DAY
        val fallback = if (mode == ThemePreviewMode.OLED) {
            "000000".toPreviewColor(true)
        } else {
            config?.backgroundColor.toPreviewColor(night)
        }
        return ThemePreviewData(
            fallbackColor = fallback,
            primaryColor = config?.primaryColor.toPreviewColor(night),
            accentColor = config?.accentColor.toPreviewColor(night),
            bottomBackground = config?.bottomBackground.toPreviewColor(night),
            cardColor = config?.cardColor.toOptionalPreviewColor(),
            mutedColor = config?.mutedColor.toOptionalPreviewColor(),
            tabBackgroundColor = config?.tabBackgroundColor.toOptionalPreviewColor(),
            uiLayoutAlpha = config?.uiLayoutAlpha?.coerceIn(0, 100) ?: 100,
            backgroundPath = if (mode == ThemePreviewMode.OLED) null else config?.backgroundImgPath?.takeIf { it.isNotBlank() },
            signature = null
        )
    }

    /** R27.6：当前已应用主题在指定环境下的对比预览数据 */
    fun currentPreviewForMode(mode: ThemePreviewMode): ThemePreviewData {
        val night = mode != ThemePreviewMode.DAY
        val config = ThemeConfig.getThemeConfig(context, night)
        val fallback = if (mode == ThemePreviewMode.OLED) {
            "000000".toPreviewColor(true)
        } else {
            config.backgroundColor.toPreviewColor(night)
        }
        return ThemePreviewData(
            fallbackColor = fallback,
            primaryColor = config.primaryColor.toPreviewColor(night),
            accentColor = config.accentColor.toPreviewColor(night),
            bottomBackground = config.bottomBackground.toPreviewColor(night),
            cardColor = config.cardColor.toOptionalPreviewColor(),
            mutedColor = config.mutedColor.toOptionalPreviewColor(),
            tabBackgroundColor = config.tabBackgroundColor.toOptionalPreviewColor(),
            uiLayoutAlpha = config.uiLayoutAlpha?.coerceIn(0, 100) ?: 100,
            backgroundPath = null,
            signature = null
        )
    }

    fun load() {
        val version = ++loadVersion
        loading = true
        loadError = null
        scope.launch {
            kotlin.runCatching { ThemePackageManager.load(isNightTheme, null, CLOUD_SCOPE) }
                .onSuccess { list ->
                    if (version != loadVersion) return@onSuccess
                    loading = false
                    entries = list
                    summary = if (list.isEmpty()) {
                        context.getString(R.string.theme_package_empty, dayShortName(isNightTheme))
                    } else {
                        context.getString(R.string.theme_package_summary_default)
                    }
                }
                .onFailure { error ->
                    if (version != loadVersion) return@onFailure
                    loading = false
                    loadError = error.localizedMessage
                    summary = context.getString(
                        if (AppConfig.syncThemePackages) R.string.theme_package_cloud_load_failed
                        else R.string.theme_package_load_failed,
                        error.localizedMessage
                    )
                }
        }
    }

    fun runAction(successMessage: String, block: suspend () -> Unit) {
        scope.launch {
            kotlin.runCatching { block() }
                .onSuccess {
                    context.toastOnUi(successMessage)
                    load()
                }
                .onFailure { context.toastOnUi(it.localizedMessage) }
        }
    }

    /** R27.3：先打开预览，用户确认后才真正应用 */
    fun applyTheme(entry: ThemePackageManager.Entry) {
        previewEntry = entry
    }

    fun performApplyTheme(entry: ThemePackageManager.Entry) {
        scope.launch {
            // R27.3：应用前快照（失败时回滚，避免半应用残留）
            val snapshot = ThemeApplySnapshotStore.capture(context)
            kotlin.runCatching {
                val local = if (entry.source == ThemePackageManager.Source.REMOTE) {
                    ThemePackageManager.download(entry, null, CLOUD_SCOPE)
                } else {
                    entry
                }
                // R27.6：三档校验门；静默修复/钳制应用修复后配置，仅观感钳制返回一条提示
                val hint = ThemePackageManager.applyWithHint(context, local, switchNightMode = false)
                AppearanceKitManager.syncCurrentThemeRef(local.packageInfo.isNightTheme, local)
                // R44：主题配色页应用内置主题联动底栏规范（仅当前模式匹配条目模式时生效）
                if (local.packageInfo.isNightTheme == AppConfig.isNightTheme) {
                    ThemeBottomBarSpecs.apply(context, local.packageInfo.name)
                }
                hint
            }.onSuccess { validationHint ->
                val message = validationHint ?: if (themeEntryNeedsBackdropHint(entry)) {
                    context.getString(R.string.theme_backdrop_degraded_hint)
                } else {
                    context.getString(R.string.theme_applied)
                }
                context.toastOnUi(message)
                // R27.6：记录快照并开启 5 分钟撤销窗口
                undoSnapshot = snapshot
                undoTick++
                load()
            }.onFailure { error ->
                ThemeApplySnapshotStore.restoreBlocking(context, snapshot)
                context.toastOnUi(context.getString(R.string.theme_apply_failed, error.localizedMessage))
            }
        }
    }

    /** R27.6：5 分钟内撤销上一次应用/恢复默认（按快照恢复日/夜两套与目录引用） */
    fun undoLastApply() {
        val snapshot = undoSnapshot ?: return
        undoSnapshot = null
        scope.launch {
            kotlin.runCatching { ThemeApplySnapshotStore.restore(context, snapshot) }
                .onSuccess {
                    context.toastOnUi(R.string.theme_undone)
                    load()
                }
                .onFailure {
                    context.toastOnUi(context.getString(R.string.theme_apply_failed, it.localizedMessage))
                }
        }
    }

    /** R27.6：恢复默认主题（应用内置包，同样纳入 5 分钟撤销） */
    fun restoreDefaultTheme() {
        scope.launch {
            val snapshot = ThemeApplySnapshotStore.capture(context)
            kotlin.runCatching {
                val builtin = ThemePackageManager.builtinEntryForKit(isNightTheme)
                ThemePackageManager.apply(context, builtin, switchNightMode = false)
                AppearanceKitManager.syncCurrentThemeRef(isNightTheme, builtin)
                // R44：恢复默认主题联动底栏规范（仅当前模式匹配时）
                if (builtin.packageInfo.isNightTheme == AppConfig.isNightTheme) {
                    ThemeBottomBarSpecs.apply(context, builtin.packageInfo.name)
                }
            }.onSuccess {
                undoSnapshot = snapshot
                undoTick++
                context.toastOnUi(R.string.theme_restored_default)
                load()
            }.onFailure { error ->
                ThemeApplySnapshotStore.restoreBlocking(context, snapshot)
                context.toastOnUi(context.getString(R.string.theme_apply_failed, error.localizedMessage))
            }
        }
    }

    fun confirmDelete(message: String, block: suspend () -> Unit) {
        activity?.showComposeConfirmDialog(
            title = context.getString(R.string.delete),
            message = message,
            positiveText = context.getString(R.string.delete),
            negativeText = context.getString(R.string.cancel),
            dangerPositive = true,
            onPositive = { runAction(context.getString(R.string.success), block) }
        )
    }

    fun importThemePackage(uri: android.net.Uri) {
        // R27.3：导入后先预览首个主题，用户确认后才应用
        var firstImportedTheme: ThemePackageManager.Entry? = null
        scope.launch {
            kotlin.runCatching {
                val dir = context.externalFiles.getFile("themePackageImports").apply { mkdirs() }
                val file = File(dir, "import_${System.currentTimeMillis()}.zip")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(context.getString(R.string.theme_zip_read_failed))
                if (ThemePackageManager.importPresetOnly(file)) {
                    context.toastOnUi(R.string.read_preset_imported)
                    return@launch
                }
                if (AppearanceKitManager.isAppearanceKitPackage(file)) {
                    AppearanceKitManager.importPackage(file).total
                } else {
                    val result = ThemePackageManager.importPackageDetailed(file)
                    firstImportedTheme = result.themes.firstOrNull()
                    result.themes.size + result.navigationBars.size + result.coverCollections.size
                }
            }.onSuccess { count ->
                context.toastOnUi(context.getString(R.string.appearance_kit_imported, count))
                load()
                firstImportedTheme?.let { previewEntry = it }
            }.onFailure { context.toastOnUi(context.getString(R.string.theme_import_failed, it.localizedMessage)) }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { importThemePackage(it) }
    }
    val exportLauncher = rememberLauncherForActivityResult(HandleFileContract()) { result ->
        if (result.uri != null) context.toastOnUi(R.string.theme_zip_exported)
    }

    fun entryActions(entry: ThemePackageManager.Entry): List<AppManagementMenuAction> {
        val actions = buildList {
            add(ThemeTabAction.APPLY)
            if (entry.source != ThemePackageManager.Source.REMOTE &&
                entry.source != ThemePackageManager.Source.BUILTIN
            ) {
                add(ThemeTabAction.EDIT)
                add(ThemeTabAction.EXPORT)
            }
            if (entry.source == ThemePackageManager.Source.REMOTE ||
                entry.source == ThemePackageManager.Source.BOTH
            ) add(ThemeTabAction.DOWNLOAD)
            if (entry.source != ThemePackageManager.Source.REMOTE &&
                entry.source != ThemePackageManager.Source.BUILTIN
            ) add(ThemeTabAction.UPLOAD)
            if (!isApplied(entry)) {
                if (entry.source != ThemePackageManager.Source.REMOTE &&
                    entry.source != ThemePackageManager.Source.BUILTIN
                ) add(ThemeTabAction.DELETE_LOCAL)
                if (entry.source != ThemePackageManager.Source.LOCAL &&
                    entry.source != ThemePackageManager.Source.BUILTIN
                ) add(ThemeTabAction.DELETE_REMOTE)
                if (entry.source == ThemePackageManager.Source.BOTH) add(ThemeTabAction.DELETE_BOTH)
            }
        }
        return actions.map { action ->
            AppManagementMenuAction(
                text = context.getString(action.titleRes),
                danger = action.name.startsWith("DELETE")
            ) {
                when (action) {
                    ThemeTabAction.APPLY -> applyTheme(entry)
                    // 编辑：完整主题编辑器在旧管理页（上下文快捷入口）
                    ThemeTabAction.EDIT -> context.startActivity<ThemeManageActivity>()
                    ThemeTabAction.EXPORT -> scope.launch {
                        kotlin.runCatching { ThemePackageManager.exportZip(entry) }
                            .onSuccess { zip ->
                                exportLauncher.launch {
                                    mode = HandleFileContract.EXPORT
                                    showUploadUrl = false
                                    fileData = HandleFileContract.FileData(zip.name, zip, "application/zip")
                                }
                            }
                            .onFailure {
                                context.toastOnUi(context.getString(R.string.theme_export_failed, it.localizedMessage))
                            }
                    }

                    ThemeTabAction.DOWNLOAD -> runAction(context.getString(R.string.theme_downloaded)) {
                        ThemePackageManager.download(entry, null, CLOUD_SCOPE)
                    }

                    ThemeTabAction.UPLOAD -> runAction(context.getString(R.string.cache_manage_upload_queued)) {
                        ThemePackageManager.upload(entry, null, CLOUD_SCOPE)
                    }

                    ThemeTabAction.DELETE_LOCAL -> confirmDelete(
                        context.getString(R.string.theme_delete_local_confirm)
                    ) { ThemePackageManager.deleteLocal(entry) }

                    ThemeTabAction.DELETE_REMOTE -> confirmDelete(
                        context.getString(R.string.theme_delete_remote_confirm)
                    ) { ThemePackageManager.deleteRemote(entry, null, CLOUD_SCOPE) }

                    ThemeTabAction.DELETE_BOTH -> confirmDelete(
                        context.getString(R.string.theme_delete_both_confirm)
                    ) {
                        ThemePackageManager.deleteLocal(entry)
                        ThemePackageManager.deleteRemote(entry, null, CLOUD_SCOPE)
                    }
                }
            }
        }
    }

    LaunchedEffect(isNightTheme) { load() }

    Box(modifier = modifier.fillMaxSize()) {
        ThemePackageManageScreen(
            entries = entries,
            isNightTheme = isNightTheme,
            summaryText = summary,
            onSwitchDayNight = { isNightTheme = it },
            onAdd = {
                activity?.showComposeActionListDialog(
                    title = context.getString(R.string.theme_add),
                    labels = listOf(
                        context.getString(R.string.theme_manual_config),
                        context.getString(R.string.theme_import_zip),
                        context.getString(R.string.theme_restore_default)
                    )
                ) { index ->
                    when (index) {
                        0 -> context.startActivity<ThemeManageActivity>()
                        1 -> importLauncher.launch {
                            mode = HandleFileContract.FILE
                            title = context.getString(R.string.theme_import_zip)
                            // 与旧页一致：同时放行预设资源包（仅含 preset 的 JSON）
                            allowExtensions = arrayOf("zip", "json")
                        }
                        2 -> restoreDefaultTheme()
                    }
                }
            },
            onApply = { applyTheme(it) },
            onEdit = { context.startActivity<ThemeManageActivity>() },
            isApplied = { isApplied(it) },
            entryInfo = { entryInfo(it) },
            entryActions = { entryActions(it) },
            previewData = { previewData(it) },
            loading = loading,
            loadError = loadError,
            onRetryLoad = { load() }
        )
        // R27.6：应用后 5 分钟内顶部撤销条
        ThemeUndoBar(
            visible = undoSnapshot != null,
            message = context.getString(R.string.theme_undo_applied),
            actionText = context.getString(R.string.theme_undo_action),
            onAction = { undoLastApply() }
        )
        // R27.3/R27.6：导入/应用前预览（顶栏/列表/详情 + 当前 vs 新主题对比 + 日/夜/OLED）
        previewEntry?.let { entry ->
            ThemeImportPreviewDialog(
                themeName = entry.packageInfo.name,
                preview = previewData(entry),
                currentPreview = currentPreviewForMode(ThemePreviewMode.DAY),
                newPreviewForMode = { mode -> previewDataForMode(entry, mode) },
                currentPreviewForMode = { mode -> currentPreviewForMode(mode) },
                backdropHint = if (themeEntryNeedsBackdropHint(entry)) {
                    context.getString(R.string.theme_backdrop_degraded_hint)
                } else {
                    null
                },
                validationHint = entry.validationHint,
                onApply = {
                    previewEntry = null
                    performApplyTheme(entry)
                },
                onCancel = { previewEntry = null }
            )
        }
    }
}

private const val CLOUD_SCOPE = "theme"

private enum class ThemeTabAction(val titleRes: Int) {
    APPLY(R.string.theme_apply),
    EDIT(R.string.edit),
    EXPORT(R.string.theme_export_zip),
    DOWNLOAD(R.string.theme_download_local),
    UPLOAD(R.string.theme_upload_remote),
    DELETE_LOCAL(R.string.theme_delete_local),
    DELETE_REMOTE(R.string.theme_delete_remote),
    DELETE_BOTH(R.string.theme_delete_both)
}

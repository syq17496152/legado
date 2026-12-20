package io.legado.app.ui.config

import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.AppTabRow
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import androidx.core.view.isVisible
import android.view.Menu
import android.view.MenuItem
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.ui.widget.compose.releaseComposeImage
import androidx.core.net.toUri
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.jaredrummler.android.colorpicker.ColorPickerDialog
import com.jaredrummler.android.colorpicker.ColorPickerDialogListener
import io.legado.app.R
import io.legado.app.base.BaseActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.ResponsiveColumns
import io.legado.app.constant.PreferKey
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeBackdropCapability
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.ThemeApplySnapshot
import io.legado.app.help.config.ThemeApplySnapshotStore
import io.legado.app.help.config.ThemeApplyUndoWindowMs
import io.legado.app.help.config.ThemeBottomBarSpecs
import io.legado.app.help.config.ThemePackageManager
import io.legado.app.help.glide.ImageLoader
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.ThemeRuntimeKeys
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.applyUiTitleTypeface
import io.legado.app.lib.theme.applyUiBodyTypefaceDeep
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.defaultThemeTextColor
import io.legado.app.lib.theme.defaultThemeTextColorHex
import io.legado.app.lib.theme.loadUiTypeface
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.themeCardColorOrDefault
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.lib.theme.uiTypeface
import io.legado.app.ui.book.cache.WebDavTaskManager
import io.legado.app.ui.book.cache.WebDavTaskStatus
import io.legado.app.ui.book.cache.WebDavTaskType
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.font.FontSelectDialog
import io.legado.app.ui.image.ImageCropContract
import io.legado.app.ui.widget.ModernActionPopup
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.EmptyStateAction
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.LegadoComposeTheme
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeNumberPickerDialog
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.ImageCropHelper
import io.legado.app.utils.ImageTypeUtils
import io.legado.app.utils.applyTint
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.hexString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref
import io.legado.app.utils.setLayout
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.labelXSmall
import io.legado.app.ui.theme.bodyTertiary

class ThemeManageActivity : BaseActivity<ViewBinding>(),
    ColorPickerDialogListener,
    FontSelectDialog.CallBack {

    // 原 activity_theme_manage.xml 已退役（CE-a #8）：composeShell 合成壳 + attachComposeContent 单源；
    // 顶栏由 installGlassTopBar 运行时注入（首插 ComposeView + 移除 R.id.title_bar 锚点）改为**页内直接渲染**
    override val binding: ViewBinding by lazy { composeShell(this) }

    private var entriesState by mutableStateOf<List<ThemePackageManager.Entry>>(emptyList())
    /** R43.5：主题卡展示模型（IO 结果一次性预计算，组合期不再调 previewData/entryInfo/isApplied 读盘）。 */
    private var cardModels by mutableStateOf<List<ThemeCardModel>>(emptyList())
    private var loadJob: kotlinx.coroutines.Job? = null
    // R27.3：导入/应用前预览目标（确认后才应用；取消无副作用）
    private var previewEntryState by mutableStateOf<ThemePackageManager.Entry?>(null)
    // R27.6：应用后 5 分钟内可撤销的快照
    private var undoSnapshotState by mutableStateOf<ThemeApplySnapshot?>(null)

    /** F131 网格加载反馈层：加载中铺骨架卡、失败给可重试的失败卡（均为网格内占位，不遮挡） */
    private var entriesLoading by mutableStateOf(false)
    private var entriesLoadError by mutableStateOf<String?>(null)
    private var summaryTextState by mutableStateOf("")
    internal var isNightTheme by mutableStateOf(false)
    // W5 专项（1.3 收官）：编辑弹框状态 Compose 化——原 DialogThemePackageEditBinding 显示层删除，
    // pending* 状态 mutableStateOf 化供 ThemePackageEditDialog 直接响应式读取；持久化/回调链语义零改动
    internal var editingEntry: ThemePackageManager.Entry? = null
    internal var pendingBlur by mutableStateOf(0)
    internal var pendingMainBackgroundPath: String? by mutableStateOf(null)
    internal var pendingMainBackgroundCrop: String? by mutableStateOf(null)
    internal var pendingBookInfoBackgroundPath: String? by mutableStateOf(null)
    internal var pendingPanelBackgroundPath: String? by mutableStateOf(null)
    internal var pendingPanelBackgroundScaleType by mutableStateOf(ThemeConfig.PANEL_BG_CROP)
    internal var pendingPanelBorderColor: String? by mutableStateOf(null)
    internal var pendingPanelBorderAlpha by mutableStateOf(100)
    internal var pendingUiCornerScale by mutableStateOf(1f)
    internal var pendingUiLayoutAlpha by mutableStateOf(100)
    internal var pendingDialogAlpha by mutableStateOf(100)
    internal var pendingCardColor: String? by mutableStateOf(null)
    internal var pendingMutedColor: String? by mutableStateOf(null)
    internal var pendingSearchFieldBackgroundColor: String? by mutableStateOf(null)
    internal var pendingTabBackgroundColor: String? by mutableStateOf(null)
    internal var pendingShelfColor: String? by mutableStateOf(null)
    internal var pendingCardShadow: Int? by mutableStateOf(null)
    internal var pendingCardBackgroundBlur: Float? by mutableStateOf(null)
    internal var pendingFontScale by mutableStateOf(0)
    internal var pendingUiCornerSearchFollow by mutableStateOf(false)
    internal var pendingUiFontPath: String? by mutableStateOf(null)
    internal var pendingTitleFontPath: String? by mutableStateOf(null)
    private var editingConfigNight: Boolean? = null
    internal var pendingUiFontColor: String? by mutableStateOf(null)
    internal var pendingTitleFontColor: String? by mutableStateOf(null)
    internal var pendingFontTarget = FontTarget.UI
    // 4 个必选色的规范化文本（原编辑弹框 rowPrimary/rowAccent/rowBackground/rowBottomBackground 的 tvValue 语义）
    internal var editPrimaryValue by mutableStateOf("")
    internal var editAccentValue by mutableStateOf("")
    internal var editBackgroundValue by mutableStateOf("")
    internal var editBottomValue by mutableStateOf("")
    internal var editNameValue by mutableStateOf("")
    internal var editNameReadOnly by mutableStateOf(false)
    private var loadVersion = 0
    private var cloudContainerId: String? = null
    // subpage-topbar-unify 二期：顶栏统一组件化（GlassTopAppBar），标题/actions 状态化
    private var topBarTitle by mutableStateOf("")
    private var topBarActions by mutableStateOf<List<MenuAction>>(emptyList())
    private val pendingRemoteSyncTasks = linkedMapOf<String, RemoteSyncTask>()
    @Volatile
    private var syncingRemoteTasks = false
    private var appliedDayThemeOverride by mutableStateOf<String?>(null)
    private var appliedNightThemeOverride by mutableStateOf<String?>(null)
    private var pendingImageCropRequest: ImageCropHelper.Request? = null
    private val handledWebDavTasks = mutableSetOf<String>()
    private val selectImage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            startImageCrop(uri, it.requestCode)
        }
    }
    private val cropImage = registerForActivityResult(ImageCropContract()) { result ->
        val request = pendingImageCropRequest ?: return@registerForActivityResult
        pendingImageCropRequest = null
        if (result == null) {
            return@registerForActivityResult
        }
        val resultPath = result.path
        if (java.io.File(resultPath).exists()) {
            when (request.requestCode) {
                requestMainBackground -> {
                    pendingMainBackgroundPath = resultPath
                    pendingMainBackgroundCrop = formatMainBackgroundCrop(result)
                }
                requestBookInfoBackground -> {
                    pendingBookInfoBackgroundPath = resultPath
                }
                requestPanelBackground -> {
                    pendingPanelBackgroundPath = resultPath
                }
            }
        } else {
            toastOnUi(getString(R.string.image_crop_failed, getString(R.string.unknown)))
        }
    }
    private val importThemePackage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            importThemeZip(uri)
        }
    }
    private val exportThemePackage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let {
            toastOnUi(getString(R.string.theme_zip_exported))
        }
    }
    private val dateFormat by lazy {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    /**
     * 主题活预览页：应用主题后**不重建本 Activity**（与 ConfigActivity 同策略）。
     *
     * 真机崩溃铁证（Android 17 / Compose 1.10.5）：应用主题会发出 RECREATE，本页若随即重建，
     * Compose 根在同一 Lifecycle 上销毁→重建，命中 retain 生命周期存储的
     * `ManagedValuesStore tried to enter composition twice` 竞态而崩溃退出。
     * 豁免后改色经 ThemeSync 即时换肤，窗口底色/系统栏由基类豁免分支原位刷新。
     */
    override val recreateOnThemeChange: Boolean
        get() = false

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initTopBar()
        restorePendingRemoteSyncTasks()
        initComposeContent()
        lifecycleScope.launch {
            kotlin.runCatching {
                ThemePackageManager.ensureLocalAppliedTheme(this@ThemeManageActivity, false)
                ThemePackageManager.ensureLocalAppliedTheme(this@ThemeManageActivity, true)
            }
            loadThemes()
        }
        schedulePendingRemoteSyncTasks()
        observeWebDavTasks()
    }

    override fun onResume() {
        super.onResume()
    }

    /**
     * CE-a #8：Compose 承载页面骨架（顶栏 + 内容区）。
     *
     * 与原 XML 的对应关系：`title_bar` → 页内 `GlassTopAppBar`；`recycler_view`（原 `0dp + weight=1`
     * 的列表位）→ `Box(weight(1f))` 承载 `ThemePackageManageScreen`；`tab_bar` / `tv_summary` /
     * `btn_add` 三节点在迁移前就被运行时摘除（清壳装配），新实现不再重建它们。
     */
    @OptIn(ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        binding.root.attachComposeContent {
            // G-37（K1/AD-01）：LegadoTheme 上提为宿主内容根（原仅裹顶栏 ⇒ 内容区回落 M3 默认色板/字号）
            LegadoTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                    // ---- 顶栏（原 installGlassTopBar 注入的 GlassTopAppBar：标题/返回/动作逐项不变）----
                    GlassTopAppBar(
                        title = topBarTitle,
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = { TopBarActionRow(topBarActions) }
                    )
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        ThemePackageManageScreen(
                            entries = entriesState,
                            cards = cardModels,
                            isNightTheme = isNightTheme,
                            summaryText = summaryTextState,
                            onSwitchDayNight = { night ->
                                if (night != isNightTheme) {
                                    isNightTheme = night
                                    loadThemes()
                                }
                            },
                            onAdd = ::showAddDialog,
                            onApply = ::applyTheme,
                            onEdit = { entry -> showEditDialog(entry) },
                            isApplied = ::isApplied,
                            entryInfo = ::entryInfo,
                            entryActions = ::entryActions,
                            previewData = ::previewData,
                            loading = entriesLoading,
                            loadError = entriesLoadError,
                            onRetryLoad = ::loadThemes
                        )
                    }
                }
                // R27.6：应用后 5 分钟内顶部撤销条
                ThemeUndoBar(
                    visible = undoSnapshotState != null,
                    message = getString(R.string.theme_undo_applied),
                    actionText = getString(R.string.theme_undo_action),
                    onAction = { undoLastApply() }
                )
                // R27.3/R27.6：导入/应用前预览（顶栏/列表/详情 + 当前 vs 新主题 + 日/夜/OLED）
                previewEntryState?.let { entry ->
                    ThemeImportPreviewDialog(
                        themeName = entry.packageInfo.name,
                        preview = previewData(entry),
                        currentPreview = currentPreviewForMode(ThemePreviewMode.DAY),
                        newPreviewForMode = { mode -> previewDataForMode(entry, mode) },
                        currentPreviewForMode = { mode -> currentPreviewForMode(mode) },
                        backdropHint = if (themeEntryNeedsBackdropHint(entry)) {
                            getString(R.string.theme_backdrop_degraded_hint)
                        } else {
                            null
                        },
                        validationHint = entry.validationHint,
                        onApply = {
                            previewEntryState = null
                            performApplyTheme(entry)
                        },
                        onCancel = { previewEntryState = null }
                    )
                }
                }
            }
        }
    }

    /** subpage-topbar-unify: 子页头部统一为 GlassTopAppBar 二期组件。 */

    private fun initTopBar() {
        topBarTitle = getString(R.string.theme_manage_title)
        rebuildTopBarActions()
        // 顶栏改为页内渲染（见 initComposeContent）；此处只做标题/动作状态准备
        updateContainerButton()
    }

    /** actions 重建：S3 容器按钮按云类型动态显隐（原 containerActionButton.isVisible 语义平移）。 */
    private fun rebuildTopBarActions() {
        val showS3 = AppCloudStorage.type == CloudStorageType.S3
        topBarActions = buildList {
            if (showS3) {
                add(
                    MenuAction(
                        iconRes = R.drawable.ic_outline_cloud_24,
                        title = getString(R.string.theme_s3_container_switch),
                        alwaysShow = true
                    ) { showContainerSelector() }
                )
            }
            add(
                MenuAction(
                    iconRes = R.drawable.ic_history,
                    title = getString(R.string.package_sync_task_menu),
                    alwaysShow = true
                ) { showThemeSyncTasks() }
            )
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        return true
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        return super.onCompatOptionsItemSelected(item)
    }

    private fun updateContainerButton() {
        val containers = AppCloudStorage.listContainers().filter { it.enabled }
        if (AppCloudStorage.type != CloudStorageType.S3) {
            cloudContainerId = containers.firstOrNull()?.id
            rebuildTopBarActions()
            return
        }
        cloudContainerId = AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id
            ?: containers.firstOrNull()?.id
        rebuildTopBarActions()
    }

    private fun showContainerSelector() {
        lifecycleScope.launch {
            val containers = withContext(Dispatchers.IO) { AppCloudStorage.listContainers().filter { it.enabled } }
            if (containers.isEmpty()) {
                toastOnUi(R.string.cloud_storage_config_required)
                return@launch
            }
            val selected = cloudContainerId ?: AppCloudStorage.selectedContainer(CLOUD_SCOPE)?.id
            showComposeActionListDialog(
                title = getString(R.string.theme_s3_container_switch),
                labels = containers.map { AppCloudStorage.containerDisplayLabel(it) }
            ) { index ->
                val container = containers.getOrNull(index) ?: return@showComposeActionListDialog
                if (container.id == selected) return@showComposeActionListDialog
                AppCloudStorage.selectContainer(CLOUD_SCOPE, container.id)
                cloudContainerId = container.id
                updateContainerButton()
                loadThemes()
            }
        }
    }
    internal fun loadThemes() {
        val version = ++loadVersion
        val useCloud = AppConfig.syncThemePackages
        entriesLoading = entriesState.isEmpty()
        entriesLoadError = null
        summaryTextState = appendPendingRemoteSummary(getString(R.string.theme_package_summary_default))
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            // R43.5 两段式：先展示本地快照（本地主题包 + 远端缓存，不联网），首屏不等远端 4s 超时
            val snapshot = kotlin.runCatching {
                withContext(Dispatchers.IO) {
                    ThemePackageManager.loadSnapshot(isNightTheme, cloudContainerId)
                }
            }.getOrNull()
            if (version != loadVersion || isFinishing || isDestroyed) return@launch
            if (snapshot != null) {
                entriesLoading = false
                entriesState = snapshot
                cardModels = buildCardModels(snapshot)
                summaryTextState = appendPendingRemoteSummary(themeSummaryFor(snapshot))
            }
            // 后台刷新远端并合并（失败保留本地快照；本地为空时才置错误态）
            kotlin.runCatching {
                ThemePackageManager.load(isNightTheme, cloudContainerId, CLOUD_SCOPE)
            }.onSuccess {
                if (version != loadVersion || isFinishing || isDestroyed) return@onSuccess
                entriesLoading = false
                entriesState = it
                cardModels = buildCardModels(it)
                summaryTextState = appendPendingRemoteSummary(themeSummaryFor(it))
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                if (version != loadVersion || isFinishing || isDestroyed) return@onFailure
                entriesLoading = false
                if (entriesState.isEmpty()) {
                    entriesLoadError = it.localizedMessage
                    summaryTextState = if (useCloud) {
                        getString(R.string.theme_package_cloud_load_failed, it.localizedMessage)
                    } else {
                        getString(R.string.theme_package_load_failed, it.localizedMessage)
                    }
                }
            }
        }
    }

    private fun themeSummaryFor(entries: List<ThemePackageManager.Entry>): String {
        return if (entries.isEmpty()) {
            getString(
                R.string.theme_package_empty,
                getString(if (isNightTheme) R.string.theme_night_short else R.string.theme_day_short)
            )
        } else {
            getString(R.string.theme_package_summary_default)
        }
    }

    private fun buildCardModels(entries: List<ThemePackageManager.Entry>): List<ThemeCardModel> {
        return entries.map { entry ->
            ThemeCardModel(
                entry = entry,
                info = entryInfo(entry),
                preview = previewData(entry),
                isActive = isApplied(entry),
                canEdit = entry.source != ThemePackageManager.Source.BUILTIN &&
                    entry.source != ThemePackageManager.Source.REMOTE
            )
        }
    }

    private fun showAddDialog() {
        showComposeActionListDialog(
            title = getString(R.string.theme_add),
            labels = listOf(
                getString(R.string.theme_manual_config),
                getString(R.string.theme_import_zip),
                getString(R.string.theme_restore_default)
            )
        ) { index ->
            when (index) {
                0 -> showManualAddDialog()
                1 -> importThemePackage.launch {
                    mode = HandleFileContract.FILE
                    title = getString(R.string.theme_import_zip)
                    // W4-5.18：同时放行预设资源包（仅含 preset 的 JSON）
                    allowExtensions = arrayOf("zip", "json")
                }
                2 -> restoreDefaultTheme()
            }
        }
    }

    private fun showManualAddDialog() {
        initEditState(currentConfig(), null)
        showDialogFragment(ThemePackageEditDialog())
    }

    private fun showEditDialog(entry: ThemePackageManager.Entry) {
        if (entry.source == ThemePackageManager.Source.BUILTIN) {
            toastOnUi(R.string.theme_builtin_export_forbidden)
            return
        }
        lifecycleScope.launch {
            kotlin.runCatching {
                if (entry.source == ThemePackageManager.Source.REMOTE) {
                    ThemePackageManager.download(entry, cloudContainerId, CLOUD_SCOPE)
                } else {
                    entry
                }
            }.onSuccess { localEntry ->
                initEditState(ThemePackageManager.getConfig(localEntry), localEntry)
                showDialogFragment(ThemePackageEditDialog())
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                toastOnUi(getString(R.string.theme_package_read_failed, it.localizedMessage))
            }
        }
    }

    // W5 专项：原 createEditBinding 的状态初始化段（View 表单 inflate 段随 Compose 化删除）
    private fun initEditState(
        current: ThemeConfig.Config,
        entry: ThemePackageManager.Entry?
    ) {
        val configNight = current.isNightTheme
        editingConfigNight = configNight
        pendingMainBackgroundPath = current.backgroundImgPath
        pendingMainBackgroundCrop = current.backgroundImgCrop
        pendingBookInfoBackgroundPath = current.bookInfoBackgroundImgPath
        pendingPanelBackgroundPath = current.panelBackgroundImgPath
        pendingPanelBackgroundScaleType = current.panelBackgroundScaleType ?: ThemeConfig.PANEL_BG_CROP
        pendingPanelBorderColor = normalizeOptionalColor(current.panelBorderColor)
        pendingPanelBorderAlpha = current.panelBorderAlpha ?: 100
        pendingBlur = current.backgroundImgBlur
        pendingUiCornerScale = current.uiCornerScale ?: themeUiCornerScale(configNight)
        pendingUiLayoutAlpha = current.uiLayoutAlpha ?: themeUiLayoutAlpha(configNight)
        pendingDialogAlpha = current.dialogAlpha ?: themeDialogAlpha(configNight)
        pendingCardColor = normalizeOptionalColor(current.cardColor)
        pendingMutedColor = normalizeOptionalColor(current.mutedColor)
        pendingSearchFieldBackgroundColor = normalizeOptionalColor(current.searchFieldBackgroundColor)
        pendingTabBackgroundColor = normalizeOptionalColor(current.tabBackgroundColor)
        pendingShelfColor = normalizeOptionalColor(current.shelfColor)
        pendingCardShadow = current.cardShadow
        pendingCardBackgroundBlur = current.cardBackgroundBlur
        pendingFontScale = current.fontScale ?: getPrefInt(ThemeRuntimeKeys.fontScale(configNight), 0)
        pendingUiFontPath = current.uiFontPath ?: getPrefString(ThemeRuntimeKeys.uiFontPath(configNight)).orEmpty()
        pendingTitleFontPath = current.titleFontPath ?: getPrefString(ThemeRuntimeKeys.titleFontPath(configNight)).orEmpty()
        pendingUiFontColor = normalizeOptionalColor(
            current.uiFontColor ?: getPrefString(ThemeRuntimeKeys.uiFontColor(configNight)).orEmpty()
                .takeIf { it.isNotBlank() }
            ?: defaultThemeTextColorHex(configNight)
        )
        pendingTitleFontColor = normalizeOptionalColor(
            current.titleFontColor ?: getPrefString(ThemeRuntimeKeys.titleFontColor(configNight)).orEmpty()
                .takeIf { it.isNotBlank() }
            ?: defaultThemeTextColorHex(configNight)
        )
        pendingUiCornerSearchFollow = current.uiCornerSearchFollow ?: themeUiCornerSearchFollow(configNight)
        editPrimaryValue = normalizeColor(current.primaryColor, colorPrimary)
        editAccentValue = normalizeColor(current.accentColor, colorAccent)
        editBackgroundValue = normalizeColor(current.backgroundColor, colorBackground)
        editBottomValue = normalizeColor(current.bottomBackground, colorBottomBackground)
        editNameValue = current.themeName
        editNameReadOnly = entry?.source == ThemePackageManager.Source.REMOTE
        editingEntry = entry
    }


    internal fun optionalColorForTarget(target: Int): String? {
        return when (target) {
            colorCard -> pendingCardColor
            colorMuted -> pendingMutedColor
            colorSearchFieldBackground -> pendingSearchFieldBackgroundColor
            colorTabBackground -> pendingTabBackgroundColor
            colorShelf -> pendingShelfColor
            colorUiFont -> pendingUiFontColor
            colorTitleFont -> pendingTitleFontColor
            else -> null
        }
    }

    internal fun optionalColorFallback(target: Int): Int {
        return when (target) {
            colorUiFont, colorTitleFont -> defaultFontDemoColor()
            else -> accentColor
        }
    }

    private fun defaultFontDemoColor(): Int {
        return defaultThemeTextColor(isNightTheme)
    }


    // W5 专项：原 updateImageRow 的行值文本逻辑（Dialog 渲染用）
    internal fun cornerScaleText(): String = pendingUiCornerScale.toScaleText()

    internal fun imageValueText(target: ThemeImageTarget): String {
        val path = when (target) {
            ThemeImageTarget.MAIN -> pendingMainBackgroundPath
            ThemeImageTarget.BOOK_INFO -> pendingBookInfoBackgroundPath
            ThemeImageTarget.PANEL -> pendingPanelBackgroundPath
        }
        return when {
            path.isNullOrBlank() && target == ThemeImageTarget.MAIN ->
                getString(R.string.theme_image_value_unselected_blur, pendingBlur)
            path.isNullOrBlank() -> getString(R.string.theme_image_value_unselected)
            target == ThemeImageTarget.MAIN ->
                getString(R.string.theme_image_value_file_blur, File(path).name, pendingBlur)
            else -> File(path).name
        }
    }

    // W5 专项：图片行操作菜单（原行内点击改弹框行回调，状态化后无需手动刷行）
    internal fun showImageActions(target: ThemeImageTarget) {
        val hasImage = when (target) {
            ThemeImageTarget.MAIN -> !pendingMainBackgroundPath.isNullOrBlank()
            ThemeImageTarget.BOOK_INFO -> !pendingBookInfoBackgroundPath.isNullOrBlank()
            ThemeImageTarget.PANEL -> !pendingPanelBackgroundPath.isNullOrBlank()
        }
        val actions = buildList {
            if (target == ThemeImageTarget.MAIN) add(ThemeImageAction.BLUR)
            add(ThemeImageAction.SELECT)
            if (hasImage) add(ThemeImageAction.DELETE)
        }
        val title = when (target) {
            ThemeImageTarget.MAIN -> R.string.theme_image_main_background
            ThemeImageTarget.BOOK_INFO -> R.string.theme_image_book_info_background
            ThemeImageTarget.PANEL -> R.string.theme_image_panel_background
        }
        showComposeChoiceListDialog(
            getString(title),
            actions.map { getString(it.titleRes) }
        ) { index ->
            when (actions[index]) {
                ThemeImageAction.BLUR -> showBlurDialog()
                ThemeImageAction.SELECT -> selectImage.launch {
                    requestCode = when (target) {
                        ThemeImageTarget.MAIN -> requestMainBackground
                        ThemeImageTarget.BOOK_INFO -> requestBookInfoBackground
                        ThemeImageTarget.PANEL -> requestPanelBackground
                    }
                    mode = HandleFileContract.IMAGE
                }
                ThemeImageAction.DELETE -> {
                    when (target) {
                        ThemeImageTarget.MAIN -> {
                            pendingMainBackgroundPath = ""
                            pendingMainBackgroundCrop = null
                        }
                        ThemeImageTarget.BOOK_INFO -> {
                            pendingBookInfoBackgroundPath = ""
                        }
                        ThemeImageTarget.PANEL -> {
                            pendingPanelBackgroundPath = ""
                        }
                    }
                }
            }
        }
    }


    internal fun panelBackgroundModeText(mode: String): String {
        return getString(
            if (mode == ThemeConfig.PANEL_BG_FIT) R.string.theme_image_mode_fit
            else R.string.theme_image_mode_crop
        )
    }
    // W5 专项：模糊度滑条弹框（原 alert{} View 弹框）改 Compose 数字选择器，语义等价（0~25）
    internal fun showBlurDialog() {
        showComposeNumberPickerDialog(
            title = getString(R.string.theme_image_blur),
            value = pendingBlur,
            minValue = 0,
            maxValue = 25,
            onValue = { pendingBlur = it }
        )
    }

    // W5 专项：原 saveTheme(dialogBinding) 改从 Compose 状态取值（名称+4 必选色），其余字段仍读 pending* 状态
    internal fun saveThemeFromDialog(nameInput: String): Boolean {
        val name = nameInput.trim().orEmpty()
            .ifBlank { getString(if (isNightTheme) R.string.theme_night else R.string.theme_day) }
        val baseConfig = editingEntry?.let {
            kotlin.runCatching { ThemePackageManager.getConfig(it) }.getOrNull()
        } ?: currentConfig()
        val config = kotlin.runCatching {
            baseConfig.copy(
                themeName = name,
                isNightTheme = isNightTheme,
                primaryColor = normalizeColor(
                    editPrimaryValue,
                    ThemeStore.primaryColor(this)
                ),
                accentColor = normalizeColor(
                    editAccentValue,
                    ThemeStore.accentColor(this)
                ),
                backgroundColor = normalizeColor(
                    editBackgroundValue,
                    ThemeStore.backgroundColor(this)
                ),
                bottomBackground = normalizeColor(
                    editBottomValue,
                    ThemeStore.bottomBackground(this)
                ),
                transparentNavBar = true,
                backgroundImgPath = pendingMainBackgroundPath,
                backgroundImgBlur = pendingBlur,
                backgroundImgCrop = ThemeConfig.normalizeBackgroundCrop(pendingMainBackgroundCrop),
                bookInfoBackgroundImgPath = pendingBookInfoBackgroundPath,
                panelBackgroundImgPath = pendingPanelBackgroundPath,
                panelBackgroundScaleType = pendingPanelBackgroundScaleType,
                panelBorderColor = pendingPanelBorderColor,
                panelBorderAlpha = pendingPanelBorderAlpha,
                uiCornerScale = pendingUiCornerScale,
                uiLayoutAlpha = pendingUiLayoutAlpha,
                dialogAlpha = pendingDialogAlpha,
                cardColor = pendingCardColor,
                mutedColor = pendingMutedColor,
                searchFieldBackgroundColor = pendingSearchFieldBackgroundColor,
                tabBackgroundColor = pendingTabBackgroundColor,
                shelfColor = pendingShelfColor,
                cardShadow = pendingCardShadow,
                cardBackgroundBlur = pendingCardBackgroundBlur,
                uiCornerSearchFollow = pendingUiCornerSearchFollow,
                fontScale = pendingFontScale,
                uiFontPath = pendingUiFontPath,
                titleFontPath = pendingTitleFontPath,
                uiFontColor = pendingUiFontColor,
                titleFontColor = pendingTitleFontColor
            )
        }.onFailure {
            toastOnUi(R.string.color_format_error)
        }.getOrNull() ?: return false
        addTheme(config)
        return true
    }

    private fun addTheme(config: ThemeConfig.Config) {
        val oldEntry = editingEntry
        lifecycleScope.launch {
            kotlin.runCatching {
                val wasApplied = oldEntry?.let { isApplied(it) } == true
                val exists = ThemePackageManager.localThemeExists(
                    config.isNightTheme,
                    config.themeName,
                    oldEntry?.dirName
                )
                if (exists) {
                    throw IllegalArgumentException(getString(R.string.theme_name_exists))
                }
                val entry = ThemePackageManager.addFromConfig(config)
                if (oldEntry != null && oldEntry.dirName != entry.dirName) {
                    if (oldEntry.source != ThemePackageManager.Source.REMOTE) {
                        ThemePackageManager.deleteLocal(oldEntry)
                    }
                    if (AppConfig.syncThemePackages && oldEntry.source != ThemePackageManager.Source.LOCAL) {
                        enqueueRemoteDelete(oldEntry)
                    }
                }
                if (wasApplied) {
                    ThemePackageManager.apply(this@ThemeManageActivity, entry, switchNightMode = false)
                    AppearanceKitManager.syncCurrentThemeRef(entry.packageInfo.isNightTheme, entry)
                    // R44：仅在应用条目模式与当前显示模式一致时联动底栏规范（避免夜间主题误改当前日间底栏）
                    if (entry.packageInfo.isNightTheme == AppConfig.isNightTheme) {
                        ThemeBottomBarSpecs.apply(this@ThemeManageActivity, entry.packageInfo.name)
                    }
                    if (entry.packageInfo.isNightTheme) {
                        appliedNightThemeOverride = entry.dirName
                    } else {
                        appliedDayThemeOverride = entry.dirName
                    }
                }
                entry to wasApplied
            }.onSuccess {
                toastOnUi(getString(R.string.theme_saved_local))
                loadThemes()
                if (enqueueUploadIfNeeded(it.first)) {
                    showThemeSyncTasks()
                }
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                toastOnUi(getString(R.string.theme_save_failed, it.localizedMessage))
            }
        }
    }

    private fun enqueueUploadIfNeeded(entry: ThemePackageManager.Entry): Boolean {
        if (!AppConfig.syncThemePackages) return false
        return enqueueThemeUpload(entry)
    }

    private fun enqueueThemeUpload(entry: ThemePackageManager.Entry): Boolean {
        return WebDavTaskManager.enqueueUpload(
            key = "theme_upload:${entry.packageInfo.isNightTheme}:${entry.dirName}",
            name = entry.packageInfo.name,
            type = WebDavTaskType.THEME_PACKAGE_UPLOAD,
            runningMessage = getString(R.string.theme_upload_remote),
            successMessage = getString(R.string.theme_sync_done)
        ) {
            ThemePackageManager.upload(entry, cloudContainerId, CLOUD_SCOPE)
        }
    }

    private fun observeWebDavTasks() {
        seedHandledWebDavTasks(WebDavTaskType.THEME_PACKAGE_UPLOAD)
        lifecycleScope.launch {
            WebDavTaskManager.states.collectLatest { states ->
                var shouldReload = false
                var failedMessage: String? = null
                states.values
                    .filter { it.type == WebDavTaskType.THEME_PACKAGE_UPLOAD }
                    .filter { it.status == WebDavTaskStatus.COMPLETED || it.status == WebDavTaskStatus.FAILED }
                    .forEach { state ->
                        if (handledWebDavTasks.add(webDavTaskHandleKey(state.key, state.status))) {
                            shouldReload = true
                            if (state.status == WebDavTaskStatus.FAILED) {
                                failedMessage = state.message
                            }
                        }
                    }
                if (shouldReload) {
                    loadThemes()
                    failedMessage?.let { toastOnUi(getString(R.string.theme_sync_failed, it)) }
                }
            }
        }
    }

    private fun seedHandledWebDavTasks(type: WebDavTaskType) {
        WebDavTaskManager.states.value.values
            .filter { it.type == type }
            .filter { it.status == WebDavTaskStatus.COMPLETED || it.status == WebDavTaskStatus.FAILED }
            .forEach { handledWebDavTasks.add(webDavTaskHandleKey(it.key, it.status)) }
    }

    private fun webDavTaskHandleKey(key: String, status: WebDavTaskStatus): String {
        return "$key:$status"
    }

    private fun showThemeSyncTasks() {
        showPackageSyncTaskDialog(setOf(WebDavTaskType.THEME_PACKAGE_UPLOAD))
    }

    private fun currentConfig(): ThemeConfig.Config {
        val name = getString(if (isNightTheme) R.string.theme_night else R.string.theme_day)
        val primary = getPrefInt(
            if (isNightTheme) PreferKey.cNPrimary else PreferKey.cPrimary,
            getCompatColor(if (isNightTheme) R.color.md_blue_grey_600 else R.color.md_brown_500)
        )
        val accent = getPrefInt(
            if (isNightTheme) PreferKey.cNAccent else PreferKey.cAccent,
            getCompatColor(if (isNightTheme) R.color.md_deep_orange_800 else R.color.md_red_600)
        )
        val background = getPrefInt(
            if (isNightTheme) PreferKey.cNBackground else PreferKey.cBackground,
            getCompatColor(if (isNightTheme) R.color.md_grey_900 else R.color.md_grey_100)
        )
        val bottom = getPrefInt(
            if (isNightTheme) PreferKey.cNBBackground else PreferKey.cBBackground,
            getCompatColor(if (isNightTheme) R.color.md_grey_850 else R.color.md_grey_200)
        )
        return ThemeConfig.Config(
            themeName = name,
            isNightTheme = isNightTheme,
            primaryColor = "#${primary.hexString}",
            accentColor = "#${accent.hexString}",
            backgroundColor = "#${background.hexString}",
            bottomBackground = "#${bottom.hexString}",
            transparentNavBar = true,
            backgroundImgPath = getPrefString(if (isNightTheme) PreferKey.bgImageN else PreferKey.bgImage),
            backgroundImgBlur = getPrefInt(if (isNightTheme) PreferKey.bgImageNBlurring else PreferKey.bgImageBlurring, 0),
            backgroundImgCrop = getPrefString(if (isNightTheme) PreferKey.bgImageNCrop else PreferKey.bgImageCrop),
            bookInfoBackgroundImgPath = getPrefString(if (isNightTheme) PreferKey.bookInfoBgImageN else PreferKey.bookInfoBgImage),
            panelBackgroundImgPath = getPrefString(if (isNightTheme) PreferKey.panelBgImageN else PreferKey.panelBgImage),
            panelBackgroundScaleType = getPrefString(if (isNightTheme) PreferKey.panelBgScaleTypeN else PreferKey.panelBgScaleType)
                ?: ThemeConfig.PANEL_BG_CROP,
            panelBorderColor = getPrefString(if (isNightTheme) PreferKey.panelBorderColorN else PreferKey.panelBorderColor),
            panelBorderAlpha = getPrefInt(if (isNightTheme) PreferKey.panelBorderAlphaN else PreferKey.panelBorderAlpha, 100),
            uiCornerScale = themeUiCornerScale(isNightTheme),
            uiLayoutAlpha = themeUiLayoutAlpha(isNightTheme),
            dialogAlpha = themeDialogAlpha(isNightTheme),
            cardColor = getPrefString(ThemeRuntimeKeys.themeCardColor(isNightTheme)),
            mutedColor = getPrefString(ThemeRuntimeKeys.themeMutedColor(isNightTheme)),
            searchFieldBackgroundColor = getPrefString(
                ThemeRuntimeKeys.themeSearchFieldBackgroundColor(isNightTheme)
            ),
            tabBackgroundColor = getPrefString(ThemeRuntimeKeys.themeTabBackgroundColor(isNightTheme)),
            shelfColor = getPrefString(ThemeRuntimeKeys.themeShelfColor(isNightTheme)),
            cardShadow = getPrefInt(ThemeRuntimeKeys.themeCardShadow(isNightTheme), -1).takeIf { it >= 0 },
            cardBackgroundBlur = getPrefInt(ThemeRuntimeKeys.themeCardBackgroundBlur(isNightTheme), -1)
                .takeIf { it >= 0 }
                ?.let { it / 10f },
            uiCornerSearchFollow = themeUiCornerSearchFollow(isNightTheme),
            fontScale = getPrefInt(ThemeRuntimeKeys.fontScale(isNightTheme), 0),
            uiFontPath = getPrefString(ThemeRuntimeKeys.uiFontPath(isNightTheme)).orEmpty(),
            titleFontPath = getPrefString(ThemeRuntimeKeys.titleFontPath(isNightTheme)).orEmpty(),
            uiFontColor = getPrefString(ThemeRuntimeKeys.uiFontColor(isNightTheme)).orEmpty()
                .takeIf { it.isNotBlank() }
                ?: defaultThemeTextColorHex(isNightTheme),
            titleFontColor = getPrefString(ThemeRuntimeKeys.titleFontColor(isNightTheme)).orEmpty()
                .takeIf { it.isNotBlank() }
                ?: defaultThemeTextColorHex(isNightTheme)
        )
    }

    private fun themeUiCornerScale(isNight: Boolean): Float {
        return getPrefString(ThemeRuntimeKeys.uiCornerScale(isNight), "1")
            ?.toFloatOrNull()
            ?.coerceIn(0f, 3f)
            ?: 1f
    }

    private fun themeUiLayoutAlpha(isNight: Boolean): Int {
        return getPrefInt(
            ThemeRuntimeKeys.uiLayoutAlpha(isNight),
            getPrefInt(PreferKey.uiCornerEffectLevel, 100)
        ).coerceIn(0, 100)
    }

    private fun themeDialogAlpha(isNight: Boolean): Int {
        return getPrefInt(ThemeRuntimeKeys.dialogAlpha(isNight), 100).coerceIn(0, 100)
    }

    private fun themeUiCornerSearchFollow(isNight: Boolean): Boolean {
        return getPrefBoolean(ThemeRuntimeKeys.uiCornerSearchFollow(isNight), false)
    }

    override val curFontPath: String
        get() = when (pendingFontTarget) {
            FontTarget.TITLE -> pendingTitleFontPath
            FontTarget.UI -> pendingUiFontPath
        }.orEmpty()

    override val applySystemTypefaceOnDefault: Boolean
        get() = false

    override fun selectFont(path: String) {
        // W5 专项：状态化后仅更新路径，弹框行自动重组
        when (pendingFontTarget) {
            FontTarget.UI -> pendingUiFontPath = path
            FontTarget.TITLE -> pendingTitleFontPath = path
        }
    }

    internal fun uiFontDisplayName(path: String?): String {
        if (path.isNullOrBlank()) {
            return getString(R.string.default_font)
        }
        val rawName = runCatching {
            val uri = Uri.parse(path)
            when {
                uri.scheme == "content" -> androidx.documentfile.provider.DocumentFile
                    .fromSingleUri(this, uri)
                    ?.name
                uri.scheme == "file" -> File(uri.path.orEmpty()).name
                else -> null
            }
        }.getOrNull()
            ?: path.substringAfterLast(File.separator)
                .substringAfterLast("/")
                .substringAfterLast(":")
        val displayName = when {
            rawName.startsWith("ui_font.") -> rawName.replaceFirst("ui_font", getString(R.string.ui_font))
            rawName.startsWith("title_font.") -> rawName.replaceFirst("title_font", getString(R.string.title_font))
            else -> rawName
                .removePrefix("ui_font_")
                .removePrefix("title_font_")
        }
        return runCatching {
            URLDecoder.decode(displayName, "utf-8")
        }.getOrDefault(displayName).ifBlank {
            getString(R.string.default_font)
        }
    }

    internal enum class FontTarget {
        UI,
        TITLE
    }

    internal fun Float.toScaleText(): String {
        return if (this % 1f == 0f) {
            this.toInt().toString()
        } else {
            String.format(Locale.US, "%.2f", this).trimEnd('0').trimEnd('.')
        }
    }

    internal fun normalizeColor(value: String?, fallbackColor: Int): String {
        return normalizeOptionalColor(value) ?: colorToHex(fallbackColor)
    }

    internal fun normalizeOptionalColor(value: String?): String? {
        val normalized = value.normalizedEditableColorString() ?: return null
        val color = kotlin.runCatching { normalized.toColorInt() }.getOrNull() ?: return null
        return colorToHex(color)
    }

    internal fun colorIntOrDefault(value: String?, fallbackColor: Int): Int {
        return normalizeOptionalColor(value)
            ?.let { kotlin.runCatching { it.toColorInt() }.getOrNull() }
            ?: fallbackColor
    }

    private fun String?.normalizedEditableColorString(): String? {
        val raw = this?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val withoutPrefix = raw
            .removePrefix("#")
            .removePrefix("0x")
            .removePrefix("0X")
        val isHex = withoutPrefix.isNotEmpty() &&
            withoutPrefix.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (!isHex) {
            return raw
        }
        val argb = when (withoutPrefix.length) {
            3 -> "FF" + withoutPrefix.map { "$it$it" }.joinToString("")
            4 -> withoutPrefix.map { "$it$it" }.joinToString("")
            6 -> "FF$withoutPrefix"
            8 -> withoutPrefix
            else -> return null
        }
        return "#${argb.uppercase(Locale.ROOT)}"
    }

    private fun colorToHex(color: Int): String {
        return String.format(Locale.US, "#%06X", 0xFFFFFF and color)
    }

    private fun startImageCrop(uri: Uri, requestCode: Int) {
        val aspect = if (requestCode == requestPanelBackground) 1 to 1 else ImageCropHelper.screenAspect(this)
        val prefix = when (requestCode) {
            requestMainBackground -> "main"
            requestPanelBackground -> "panel"
            else -> "book_info"
        }
        val request = ImageCropHelper.buildRequest(
            context = this,
            sourceUri = uri,
            requestCode = requestCode,
            aspectWidth = aspect.first,
            aspectHeight = aspect.second,
            dirName = "themePackageTemp",
            prefix = prefix,
            targetWidth = 1600
        )
        pendingImageCropRequest = request
        val animatedSource = if (requestCode == requestMainBackground) copyAnimatedBackgroundSource(uri) else null
        cropImage.launch(
            if (animatedSource != null) {
                request.params.copy(
                    uri = animatedSource.toUri(),
                    outputPath = animatedSource.absolutePath,
                    viewportOnly = true
                )
            } else {
                if (requestCode == requestMainBackground) {
                    pendingMainBackgroundCrop = null
                }
                request.params
            }
        )
    }

    private fun copyAnimatedBackgroundSource(uri: Uri): File? {
        return kotlin.runCatching {
            val dir = externalFiles.getFile("themePackageTemp").apply { mkdirs() }
            val temp = File(dir, "main_source_${System.currentTimeMillis()}.img")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            } ?: error(getString(R.string.error_image_url_empty))
            if (!ImageTypeUtils.isAnimatedImage(temp)) {
                temp.delete()
                return null
            }
            val suffix = ImageTypeUtils.preferredRasterExtension(temp, "img")
            val target = File(dir, "main_${System.currentTimeMillis()}.$suffix")
            temp.renameTo(target)
            target.takeIf { it.exists() && it.length() > 0L }
                ?: error(getString(R.string.error_decode_bitmap))
        }.onFailure {
            toastOnUi(getString(R.string.image_crop_failed, it.localizedMessage ?: getString(R.string.unknown)))
        }.getOrNull()
    }

    private fun formatMainBackgroundCrop(result: ImageCropContract.Result): String? {
        val left = result.cropLeft ?: return null
        val top = result.cropTop ?: return null
        val right = result.cropRight ?: return null
        val bottom = result.cropBottom ?: return null
        return ThemeConfig.normalizeBackgroundCrop("$left,$top,$right,$bottom")
    }

    private fun entryActions(entry: ThemePackageManager.Entry): List<AppManagementMenuAction> {
        val actions = buildList {
            add(ThemeAction.APPLY)
            if (entry.source != ThemePackageManager.Source.REMOTE &&
                entry.source != ThemePackageManager.Source.BUILTIN
            ) {
                add(ThemeAction.EDIT)
                add(ThemeAction.EXPORT)
            }
            if (entry.source == ThemePackageManager.Source.REMOTE ||
                entry.source == ThemePackageManager.Source.BOTH
            ) add(ThemeAction.DOWNLOAD)
            if (entry.source != ThemePackageManager.Source.REMOTE &&
                entry.source != ThemePackageManager.Source.BUILTIN
            ) add(ThemeAction.UPLOAD)
            if (!isApplied(entry)) {
                if (entry.source != ThemePackageManager.Source.REMOTE &&
                    entry.source != ThemePackageManager.Source.BUILTIN
                ) add(ThemeAction.DELETE_LOCAL)
                if (entry.source != ThemePackageManager.Source.LOCAL &&
                    entry.source != ThemePackageManager.Source.BUILTIN
                ) add(ThemeAction.DELETE_REMOTE)
                if (entry.source == ThemePackageManager.Source.BOTH) add(ThemeAction.DELETE_BOTH)
            }
        }
        return actions.map { action ->
            AppManagementMenuAction(
                text = getString(action.titleRes),
                danger = action.name.startsWith("DELETE")
            ) {
                when (action) {
                    ThemeAction.APPLY -> applyTheme(entry)
                    ThemeAction.EDIT -> showEditDialog(entry)
                    ThemeAction.EXPORT -> exportThemeZip(entry)
                    ThemeAction.DOWNLOAD -> runAction(getString(R.string.theme_downloaded)) {
                        ThemePackageManager.download(entry, cloudContainerId, CLOUD_SCOPE)
                    }
                    ThemeAction.UPLOAD -> uploadThemeNow(entry)
                    ThemeAction.DELETE_LOCAL -> confirmDeleteTheme(
                        entry,
                        getString(R.string.theme_delete_local_confirm)
                    ) {
                        ThemePackageManager.deleteLocal(entry)
                    }
                    ThemeAction.DELETE_REMOTE -> confirmDeleteTheme(
                        entry,
                        getString(R.string.theme_delete_remote_confirm)
                    ) {
                        enqueueRemoteDelete(entry)
                    }
                    ThemeAction.DELETE_BOTH -> confirmDeleteTheme(
                        entry,
                        getString(R.string.theme_delete_both_confirm)
                    ) {
                        ThemePackageManager.deleteLocal(entry)
                        enqueueRemoteDelete(entry)
                    }
                }
            }
        }
    }

    private fun uploadThemeNow(entry: ThemePackageManager.Entry) {
        val queued = enqueueThemeUpload(entry)
        toastOnUi(if (queued) R.string.cache_manage_upload_queued else R.string.cache_manage_webdav_task_duplicate)
        if (queued) {
            showThemeSyncTasks()
        }
    }

    private fun exportThemeZip(entry: ThemePackageManager.Entry) {
        lifecycleScope.launch {
            kotlin.runCatching {
                ThemePackageManager.exportZip(entry)
            }.onSuccess { zipFile ->
                exportThemePackage.launch {
                    mode = HandleFileContract.EXPORT
                    showUploadUrl = false
                    fileData = HandleFileContract.FileData(
                        zipFile.name,
                        zipFile,
                        "application/zip"
                    )
                }
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                toastOnUi(getString(R.string.theme_export_failed, it.localizedMessage))
            }
        }
    }

    private fun importThemeZip(uri: Uri) {
        lifecycleScope.launch {
            kotlin.runCatching {
                val dir = externalFiles.getFile("themePackageImports").apply { mkdirs() }
                val file = File(dir, "import_${System.currentTimeMillis()}.zip")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(getString(R.string.theme_zip_read_failed))
                // W4-5.18（R-NG-02）：只含 preset 的小清单先于 zip/主题格式识别，
                // 命中即应用阅读设置并结束（不产生主题条目）
                if (ThemePackageManager.importPresetOnly(file)) {
                    toastOnUi(getString(R.string.read_preset_imported))
                    return@launch
                }
                if (AppearanceKitManager.isAppearanceKitPackage(file)) {
                    emptyList<ThemePackageManager.Entry>() to AppearanceKitManager.importPackage(file).total
                } else {
                    val result = ThemePackageManager.importPackageDetailed(file)
                    val extraCount = result.navigationBars.size + result.coverCollections.size
                    val totalCount = if (extraCount > 0) {
                        result.themes.size + extraCount
                    } else {
                        0
                    }
                    result.themes to totalCount
                }
            }.onSuccess {
                toastOnUi(
                    if (it.second > 0) {
                        getString(R.string.appearance_kit_imported, it.second)
                    } else {
                        getString(R.string.theme_imported)
                    }
                )
                loadThemes()
                // R27.3：导入完成后先预览首个导入主题，确认后才应用
                it.first.firstOrNull()?.let { entry -> previewEntryState = entry }
                val hasUploadTask = it.first.any(::enqueueUploadIfNeeded)
                if (hasUploadTask) {
                    showThemeSyncTasks()
                }
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                toastOnUi(getString(R.string.theme_import_failed, it.localizedMessage))
            }
        }
    }

    /** R27.3：先打开预览，用户确认后才真正应用；取消无副作用 */
    private fun applyTheme(entry: ThemePackageManager.Entry) {
        previewEntryState = entry
    }

    private fun performApplyTheme(entry: ThemePackageManager.Entry) {
        lifecycleScope.launch {
            // R27.3：应用前快照（失败时回滚，避免半应用残留）
            val snapshot = ThemeApplySnapshotStore.capture(this@ThemeManageActivity)
            kotlin.runCatching {
                val localEntry = if (entry.source == ThemePackageManager.Source.REMOTE) {
                    ThemePackageManager.download(entry, cloudContainerId, CLOUD_SCOPE)
                } else {
                    entry
                }
                // R27.6：三档校验门；静默修复/钳制应用修复后配置，仅观感钳制返回一条提示
                val hint = ThemePackageManager.applyWithHint(this@ThemeManageActivity, localEntry, switchNightMode = false)
                AppearanceKitManager.syncCurrentThemeRef(localEntry.packageInfo.isNightTheme, localEntry)
                // R44：主题配色页应用内置主题联动底栏规范（仅当前模式匹配条目模式时生效）
                if (localEntry.packageInfo.isNightTheme == AppConfig.isNightTheme) {
                    ThemeBottomBarSpecs.apply(this@ThemeManageActivity, localEntry.packageInfo.name)
                }
                localEntry to hint
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                ThemeApplySnapshotStore.restoreBlocking(this@ThemeManageActivity, snapshot)
                toastOnUi(getString(R.string.theme_apply_failed, it.localizedMessage))
            }.onSuccess { (localEntry, validationHint) ->
                if (localEntry.packageInfo.isNightTheme) {
                    appliedNightThemeOverride = localEntry.dirName
                } else {
                    appliedDayThemeOverride = localEntry.dirName
                }
                // R27.6：仅观感钳制提示优先；否则沿用 R27.4 底材降级/已应用提示
                toastOnUi(
                    validationHint ?: if (shouldShowBackdropDegradeHint(localEntry)) {
                        getString(R.string.theme_backdrop_degraded_hint)
                    } else {
                        getString(R.string.theme_applied)
                    }
                )
                // R27.6：开启 5 分钟撤销窗口
                armUndo(snapshot)
                loadThemes()
            }
        }
    }

    /** R27.6：记录撤销快照并 5 分钟后自动隐藏撤销条 */
    private fun armUndo(snapshot: ThemeApplySnapshot) {
        undoSnapshotState = snapshot
        lifecycleScope.launch {
            kotlinx.coroutines.delay(ThemeApplyUndoWindowMs)
            if (undoSnapshotState === snapshot) undoSnapshotState = null
        }
    }

    /** R27.6：顶栏撤销条动作（按快照恢复日/夜两套与目录引用） */
    private fun undoLastApply() {
        val snapshot = undoSnapshotState ?: return
        undoSnapshotState = null
        lifecycleScope.launch {
            kotlin.runCatching { ThemeApplySnapshotStore.restore(this@ThemeManageActivity, snapshot) }
                .onSuccess {
                    toastOnUi(R.string.theme_undone)
                    loadThemes()
                }
                .onFailure {
                    toastOnUi(getString(R.string.theme_apply_failed, it.localizedMessage))
                }
        }
    }

    /** R27.6：恢复默认主题（应用内置包，同样纳入 5 分钟撤销） */
    private fun restoreDefaultTheme() {
        lifecycleScope.launch {
            val snapshot = ThemeApplySnapshotStore.capture(this@ThemeManageActivity)
            kotlin.runCatching {
                val builtin = ThemePackageManager.builtinEntryForKit(isNightTheme)
                ThemePackageManager.apply(this@ThemeManageActivity, builtin, switchNightMode = false)
                AppearanceKitManager.syncCurrentThemeRef(isNightTheme, builtin)
                // R44：恢复默认主题联动底栏规范（仅当前模式匹配时）
                if (builtin.packageInfo.isNightTheme == AppConfig.isNightTheme) {
                    ThemeBottomBarSpecs.apply(this@ThemeManageActivity, builtin.packageInfo.name)
                }
            }.onSuccess {
                armUndo(snapshot)
                toastOnUi(R.string.theme_restored_default)
                loadThemes()
            }.onFailure {
                ThemeApplySnapshotStore.restoreBlocking(this@ThemeManageActivity, snapshot)
                toastOnUi(getString(R.string.theme_apply_failed, it.localizedMessage))
            }
        }
    }

    /** R27.6：主题包在日/夜/OLED 环境下的预览数据（OLED 强制纯黑底） */
    private fun previewDataForMode(
        entry: ThemePackageManager.Entry,
        mode: ThemePreviewMode
    ): ThemePreviewData {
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
            backgroundPath = if (mode == ThemePreviewMode.OLED) {
                null
            } else {
                config?.backgroundImgPath?.takeIf { it.isNotBlank() }
            },
            signature = null
        )
    }

    /** R27.6：当前已应用主题在指定环境下的对比预览数据 */
    private fun currentPreviewForMode(mode: ThemePreviewMode): ThemePreviewData {
        val night = mode != ThemePreviewMode.DAY
        val config = ThemeConfig.getThemeConfig(this, night)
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

    /**
     * R27.4：主题包是否依赖底材（背景图 / 详情页底图），以及本机是否处于底材降级态。
     * 判据单源在 [ThemeBackdropCapability]（纯函数可单测）。
     */
    private fun shouldShowBackdropDegradeHint(entry: ThemePackageManager.Entry): Boolean {
        val config = entry.packageInfo.config ?: return false
        val hasBackdrop = !config.backgroundImgPath.isNullOrBlank() ||
            !config.bookInfoBackgroundImgPath.isNullOrBlank()
        val reason = ThemeBackdropCapability.resolve(
            sdkInt = android.os.Build.VERSION.SDK_INT,
            reduceVisualEffects = AppConfig.reduceVisualEffects,
            eInkMode = AppConfig.isEInkMode,
            hasBackdrop = hasBackdrop
        )
        return ThemeBackdropCapability.shouldShowDegradeHint(reason)
    }

    private fun isApplied(entry: ThemePackageManager.Entry): Boolean {
        val overrideName = if (entry.packageInfo.isNightTheme) {
            appliedNightThemeOverride
        } else {
            appliedDayThemeOverride
        }
        if (overrideName != null) {
            return overrideName == entry.dirName || overrideName == entry.packageInfo.name
        }
        val dirKey = if (entry.packageInfo.isNightTheme) PreferKey.dNThemeDirName else PreferKey.dThemeDirName
        val storedDirName = getPrefString(dirKey).orEmpty()
        if (storedDirName.isNotBlank()) {
            return storedDirName == entry.dirName
        }
        val nameKey = if (entry.packageInfo.isNightTheme) PreferKey.dNThemeName else PreferKey.dThemeName
        return getPrefString(nameKey) == entry.packageInfo.name
    }

    private fun entryInfo(entry: ThemePackageManager.Entry): String {
        val pkg = entry.packageInfo
        return buildString {
            if (isApplied(entry)) {
                append(getString(R.string.theme_current_applied))
                append(" \u00B7 ")
            }
            append(getString(if (pkg.isNightTheme) R.string.theme_night_short else R.string.theme_day_short))
            append(" \u00B7 ")
            val time = maxOf(pkg.updatedAt, entry.remoteUpdatedAt)
            append(if (time > 0) dateFormat.format(Date(time)) else getString(R.string.theme_time_unknown))
        }
    }

    private fun previewData(entry: ThemePackageManager.Entry): ThemePreviewData {
        val config = kotlin.runCatching { ThemePackageManager.getConfig(entry) }
            .getOrElse { entry.packageInfo.config }
        val fallbackColor = config?.backgroundColor.toPreviewColor(entry.packageInfo.isNightTheme)
        val primaryColor = config?.primaryColor.toPreviewColor(entry.packageInfo.isNightTheme)
        val accentColor = config?.accentColor.toPreviewColor(entry.packageInfo.isNightTheme)
        val bottomBackground = config?.bottomBackground.toPreviewColor(entry.packageInfo.isNightTheme)
        val backgroundPath = config?.backgroundImgPath?.takeIf { it.isNotBlank() }
        val previewSignature = backgroundPath
            ?.takeIf { !it.startsWith("http", ignoreCase = true) }
            ?.let { path ->
                val file = File(path)
                if (file.exists()) {
                    ObjectKey("${file.absolutePath}:${file.length()}:${file.lastModified()}")
                } else {
                    null
                }
            }
        return ThemePreviewData(
            fallbackColor = fallbackColor,
            primaryColor = primaryColor,
            accentColor = accentColor,
            bottomBackground = bottomBackground,
            cardColor = config?.cardColor.toOptionalPreviewColor(),
            mutedColor = config?.mutedColor.toOptionalPreviewColor(),
            tabBackgroundColor = config?.tabBackgroundColor.toOptionalPreviewColor(),
            uiLayoutAlpha = config?.uiLayoutAlpha?.coerceIn(0, 100) ?: 100,
            backgroundPath = backgroundPath,
            signature = previewSignature
        )
    }

    private fun String?.toPreviewColor(isNightTheme: Boolean): Int {
        return kotlin.runCatching {
            val color = this?.trim().orEmpty()
            val normalized = if (color.startsWith("#")) color else "#$color"
            normalized.toColorInt()
        }.getOrElse {
            if (isNightTheme) Color.BLACK else Color.WHITE
        }
    }

    private fun String?.toOptionalPreviewColor(): Int? {
        val value = this?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return kotlin.runCatching {
            val normalized = if (value.startsWith("#")) value else "#$value"
            normalized.toColorInt()
        }.getOrNull()
    }

    private fun runAction(successMessage: String, block: suspend () -> Unit) {
        lifecycleScope.launch {
            kotlin.runCatching {
                block()
            }.onSuccess {
                toastOnUi(successMessage)
                loadThemes()
            }.onFailure {
                if (it.isJobCancellation()) return@onFailure
                toastOnUi(it.localizedMessage)
            }
        }
    }

    private fun enqueueRemoteDelete(entry: ThemePackageManager.Entry) {
        if (!AppConfig.syncThemePackages) return
        enqueueRemoteSync(
            RemoteSyncTask(
                key = "delete:${entry.packageInfo.isNightTheme}:${entry.dirName}",
                type = RemoteSyncTask.Type.DELETE,
                isNightTheme = entry.packageInfo.isNightTheme,
                dirName = entry.dirName
            )
        )
    }

    private fun enqueueRemoteSync(task: RemoteSyncTask) {
        synchronized(pendingRemoteSyncTasks) {
            pendingRemoteSyncTasks[task.key] = task
            savePendingRemoteSyncTasksLocked()
        }
        flushPendingRemoteSyncTasks()
    }

    private fun schedulePendingRemoteSyncTasks() {
        lifecycleScope.launch {
            delay(1_500L)
            if (!isFinishing && !isDestroyed) {
                flushPendingRemoteSyncTasks()
            }
        }
    }

    private fun restorePendingRemoteSyncTasks() {
        val tasks = getPrefString(PreferKey.themePackageSyncTasks).orEmpty()
            .takeIf { it.isNotBlank() }
            ?.let { GSON.fromJsonArray<RemoteSyncTask>(it).getOrNull() }
            .orEmpty()
        if (tasks.isEmpty()) return
        synchronized(pendingRemoteSyncTasks) {
            pendingRemoteSyncTasks.clear()
            tasks.forEach { task ->
                pendingRemoteSyncTasks[task.key] = task.copy(lastError = "")
            }
        }
    }

    private fun savePendingRemoteSyncTasksLocked() {
        val tasks = pendingRemoteSyncTasks.values.toList()
        if (tasks.isEmpty()) {
            removePref(PreferKey.themePackageSyncTasks)
        } else {
            putPrefString(PreferKey.themePackageSyncTasks, GSON.toJson(tasks))
        }
    }

    private fun flushPendingRemoteSyncTasks() {
        val hasPending = synchronized(pendingRemoteSyncTasks) { pendingRemoteSyncTasks.isNotEmpty() }
        if (syncingRemoteTasks || !hasPending || !AppConfig.syncThemePackages) return
        syncingRemoteTasks = true
        themeRemoteSyncScope.launch {
            val failed = linkedMapOf<String, RemoteSyncTask>()
            val tasks = synchronized(pendingRemoteSyncTasks) { pendingRemoteSyncTasks.values.toList() }
            tasks.forEach { task ->
                kotlin.runCatching {
                    task.execute()
                }.onSuccess {
                    synchronized(pendingRemoteSyncTasks) {
                        if (pendingRemoteSyncTasks[task.key] == task) {
                            pendingRemoteSyncTasks.remove(task.key)
                            savePendingRemoteSyncTasksLocked()
                        }
                    }
                }.onFailure {
                    if (!it.isJobCancellation()) {
                        failed[task.key] = task
                    }
                }
            }
            syncingRemoteTasks = false
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext
                if (failed.isEmpty()) {
                    toastOnUi(getString(R.string.theme_sync_done))
                    loadThemes()
                } else {
                    summaryTextState = appendPendingRemoteSummary(getString(R.string.theme_sync_failed_retry))
                    toastOnUi(getString(R.string.theme_sync_failed, failed.values.first().lastError))
                }
            }
            val pendingKeys = synchronized(pendingRemoteSyncTasks) { pendingRemoteSyncTasks.keys.toSet() }
            if (pendingKeys.any { it !in failed.keys }) {
                flushPendingRemoteSyncTasks()
            }
        }
    }

    private fun appendPendingRemoteSummary(base: String): String {
        val pendingCount = synchronized(pendingRemoteSyncTasks) { pendingRemoteSyncTasks.size }
        return if (pendingCount > 0) {
            "$base\n${getString(R.string.theme_sync_pending, pendingCount)}"
        } else {
            base
        }
    }

    private fun confirmDelete(message: String, block: suspend () -> Unit) {
        showComposeConfirmDialog(
            title = getString(R.string.delete),
            message = message,
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            dangerPositive = true,
            onPositive = {
                runAction(getString(R.string.delete_success), block)
            }
        )
    }

    internal fun confirmDeleteTheme(
        entry: ThemePackageManager.Entry,
        message: String,
        block: suspend () -> Unit
    ) {
        if (isApplied(entry)) {
            toastOnUi(getString(R.string.theme_delete_applied_forbidden))
            return
        }
        confirmDelete(message, block)
    }
    // W5 专项：ThemePackageEditDialog 桥接——第三方取色器/字体选择回调链保持宿主承载
    internal fun openColorPicker(dialogId: Int, currentColor: String?, fallbackColor: Int) {
        ColorPickerDialog.newBuilder()
            .setColor(colorIntOrDefault(currentColor, fallbackColor))
            .setShowAlphaSlider(false)
            .setDialogType(ColorPickerDialog.TYPE_CUSTOM)
            .setDialogId(dialogId)
            .show(this)
    }

    internal fun openFontPicker(target: FontTarget) {
        pendingFontTarget = target
        showDialogFragment<FontSelectDialog>()
    }

    override fun onColorSelected(dialogId: Int, color: Int) {
        // W5 专项：状态化后直接写 Compose 状态（原 editDialogBinding 行刷新链删除）
        val hex = colorToHex(color)
        if (setOptionalColor(dialogId, hex)) {
            return
        }
        when (dialogId) {
            colorPrimary -> editPrimaryValue = hex
            colorAccent -> editAccentValue = hex
            colorBackground -> editBackgroundValue = hex
            colorBottomBackground -> editBottomValue = hex
            colorPanelBorder -> pendingPanelBorderColor = hex
        }
    }

    internal fun setOptionalColor(dialogId: Int, hex: String?): Boolean {
        return when (dialogId) {
            colorCard -> {
                pendingCardColor = hex
                true
            }
            colorMuted -> {
                pendingMutedColor = hex
                true
            }
            colorSearchFieldBackground -> {
                pendingSearchFieldBackgroundColor = hex
                true
            }
            colorTabBackground -> {
                pendingTabBackgroundColor = hex
                true
            }
            colorShelf -> {
                pendingShelfColor = hex
                true
            }
            colorUiFont -> {
                pendingUiFontColor = hex
                true
            }
            colorTitleFont -> {
                pendingTitleFontColor = hex
                true
            }
            else -> false
        }
    }

    override fun onDialogDismissed(dialogId: Int) = Unit

    private fun Throwable.isJobCancellation(): Boolean {
        return this is CancellationException || cause?.isJobCancellation() == true
    }

    companion object {
        private val themeRemoteSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val EDIT_DIALOG_WIDTH_RATIO = 0.94f
        private const val EDIT_DIALOG_HEIGHT_RATIO = 0.68f
        private const val EDIT_DIALOG_HEIGHT_RATIO_COMPACT = 0.74f
        private const val requestMainBackground = 301
        private const val requestBookInfoBackground = 302
        private const val requestPanelBackground = 303
        internal const val colorPrimary = 401
        internal const val colorAccent = 402
        internal const val colorBackground = 403
        internal const val colorBottomBackground = 404
        internal const val colorPanelBorder = 405
        internal const val colorCard = 406
        internal const val colorMuted = 407
        internal const val colorSearchFieldBackground = 408
        internal const val colorTabBackground = 409
        internal const val colorShelf = 410
        internal const val colorUiFont = 411
        internal const val colorTitleFont = 412
        private const val CLOUD_SCOPE = "theme"
    }

    private enum class ThemeAction(val titleRes: Int) {
        APPLY(R.string.theme_apply),
        EDIT(R.string.edit),
        EXPORT(R.string.theme_export_zip),
        DOWNLOAD(R.string.theme_download_local),
        UPLOAD(R.string.theme_upload_remote),
        DELETE_LOCAL(R.string.theme_delete_local),
        DELETE_REMOTE(R.string.theme_delete_remote),
        DELETE_BOTH(R.string.theme_delete_both)
    }

    internal enum class ThemeImageAction(val titleRes: Int) {
        BLUR(R.string.theme_image_blur),
        SELECT(R.string.theme_image_select),
        DELETE(R.string.theme_image_delete)
    }

    internal enum class ThemeImageTarget {
        MAIN,
        BOOK_INFO,
        PANEL
    }

    private data class RemoteSyncTask(
        val key: String,
        val type: Type,
        val isNightTheme: Boolean,
        val dirName: String,
        val containerId: String? = null,
        val scope: String? = null,
        var lastError: String = ""
    ) {
        suspend fun execute() {
            val entry = ThemePackageManager.Entry(
                packageInfo = ThemePackageManager.Package(
                    name = dirName,
                    dirName = dirName,
                    isNightTheme = isNightTheme,
                    updatedAt = 0L,
                    config = null
                ),
                source = ThemePackageManager.Source.LOCAL,
                localDir = ThemePackageManager.localDir(isNightTheme, dirName)
            )
            runCatching {
                when (type) {
                    Type.UPLOAD -> ThemePackageManager.upload(entry, containerId, scope)
                    Type.DELETE -> ThemePackageManager.deleteRemote(entry, containerId, scope)
                }
            }.onFailure {
                lastError = it.localizedMessage ?: it.toString()
                throw it
            }.getOrThrow()
        }

        enum class Type {
            UPLOAD,
            DELETE
        }
    }
}

/** R43.5：主题卡一次性预计算展示模型（组合期零磁盘检查/零颜色重算）。 */
internal data class ThemeCardModel(
    val entry: ThemePackageManager.Entry,
    val info: String,
    val preview: ThemePreviewData,
    val isActive: Boolean,
    val canEdit: Boolean
)

internal data class ThemePreviewData(
    val fallbackColor: Int,
    val primaryColor: Int,
    val accentColor: Int,
    val bottomBackground: Int,
    val cardColor: Int?,
    val mutedColor: Int?,
    val tabBackgroundColor: Int?,
    val uiLayoutAlpha: Int,
    val backgroundPath: String?,
    val signature: ObjectKey?
)

@Composable
internal fun ThemePackageManageScreen(
    entries: List<ThemePackageManager.Entry>,
    isNightTheme: Boolean,
    summaryText: String,
    onSwitchDayNight: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onApply: (ThemePackageManager.Entry) -> Unit,
    onEdit: (ThemePackageManager.Entry) -> Unit,
    isApplied: (ThemePackageManager.Entry) -> Boolean,
    entryInfo: (ThemePackageManager.Entry) -> String,
    entryActions: (ThemePackageManager.Entry) -> List<AppManagementMenuAction>,
    previewData: (ThemePackageManager.Entry) -> ThemePreviewData,
    /** F131：加载中铺骨架卡；失败给可重试失败卡（均为网格内占位） */
    loading: Boolean = false,
    loadError: String? = null,
    onRetryLoad: () -> Unit = {},
    /** R43.5：可选预计算展示模型（Activity 传入后组合期不再读盘）；未传时按 entries 记忆化一次 */
    cards: List<ThemeCardModel>? = null
) {
    val palette = rememberAppManagementPalette()
    val resolvedCards = cards ?: remember(entries, isNightTheme) {
        entries.map { entry ->
            ThemeCardModel(
                entry = entry,
                info = entryInfo(entry),
                preview = previewData(entry),
                isActive = isApplied(entry),
                canEdit = entry.source != ThemePackageManager.Source.BUILTIN &&
                    entry.source != ThemePackageManager.Source.REMOTE
            )
        }
    }
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = palette.settings.bodyFontFamily)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = palette.settings.page,
            contentColor = palette.settings.primaryText
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                ThemePackageTabs(
                    isNightTheme = isNightTheme,
                    onSwitchDayNight = onSwitchDayNight
                )
                Text(
                    text = summaryText,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 10.dp, end = 16.dp)
                )
                // 8F.7.2 响应式列数：平板可用宽度 ≥600dp 且字号未放大时 2 列，其余单列
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val gridColumns = ResponsiveColumns.columns(
                        maxWidth = maxWidth,
                        fontScale = LocalDensity.current.fontScale
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(gridColumns),
                        modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 6.dp, top = 8.dp, end = 6.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // F131 加载骨架：数据未到前铺 2 列占位卡（不遮挡、不闪烁替换真实卡）
                    if (loading) {
                        items(count = 4, key = { "skeleton_$it" }) { index ->
                            ThemeExpandSkeleton(palette = palette, index = index)
                        }
                    } else if (loadError != null) {
                        item(key = "load_error", span = { GridItemSpan(maxLineSpan) }) {
                            ThemeLoadFailedCard(
                                errorSummary = loadError,
                                palette = palette,
                                onRetry = onRetryLoad
                            )
                        }
                    } else if (resolvedCards.isEmpty()) {
                        // R22.4：包管理无主题包 → AppEmptyState(SOURCE)，给「添加主题」主入口
                        item(key = "empty_state", span = { GridItemSpan(maxLineSpan) }) {
                            val dayName = stringResource(
                                if (isNightTheme) R.string.theme_night_short else R.string.theme_day_short
                            )
                            AppEmptyState(
                                kind = EmptyKind.SOURCE,
                                title = stringResource(R.string.theme_package_empty, dayName),
                                description = null,
                                primaryAction = EmptyStateAction(
                                    label = stringResource(R.string.theme_add),
                                    onClick = onAdd
                                ),
                                fillMaxSize = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 48.dp)
                            )
                        }
                    } else {
                        items(
                            resolvedCards,
                            key = { "${it.entry.packageInfo.isNightTheme}_${it.entry.dirName}" }
                        ) { model ->
                            val entry = model.entry
                            ThemePackageGridCard(
                                entry = entry,
                                info = model.info,
                                preview = model.preview,
                                isActive = model.isActive,
                                canEdit = model.canEdit,
                                actionsProvider = { entryActions(entry) },
                                palette = palette,
                                onApply = {
                                    if (!model.isActive) onApply(entry)
                                },
                                onEdit = { onEdit(entry) }
                            )
                        }
                    }
                }
                }
                LegadoMiuixActionButton(
                    text = stringResource(R.string.theme_add),
                    palette = palette.miuix,
                    onClick = onAdd,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    primary = false,
                    cornerRadius = palette.miuix.actionRadius,
                    minHeight = 46.dp
                )
            }
        }
    }
}

@Composable
private fun ThemeExpandSkeleton(
    palette: AppManagementPalette,
    index: Int
) {
    // 骨架与真实卡同高（198dp），保证数据到达时布局不跳动
    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth()
            .height(198.dp),
        insidePadding = PaddingValues(8.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(RoundedCornerShape(palette.miuix.panelRadius ?: 12.dp))
                    .background(ComposeColor(palette.settings.rowPressed))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (index % 2 == 0) 0.72f else 0.56f)
                    .height(12.dp)
                    .clip(AppShapes.rounded(6))
                    .background(ComposeColor(palette.settings.rowPressed))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.4f)
                    .height(10.dp)
                    .clip(AppShapes.rounded(5))
                    .background(ComposeColor(palette.settings.rowPressed))
            )
        }
    }
}

@Composable
private fun ThemeLoadFailedCard(
    errorSummary: String?,
    palette: AppManagementPalette,
    onRetry: () -> Unit
) {
    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 8.dp),
        insidePadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.theme_package_grid_load_failed),
                color = palette.settings.primaryText,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = errorSummary.orEmpty().take(160),
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                lineHeight = 18.sp
            )
            LegadoMiuixActionButton(
                text = stringResource(R.string.retry),
                palette = palette.miuix,
                onClick = onRetry,
                primary = true,
                minHeight = 40.dp,
                insidePadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * R14 Tab 归一（2026-12-14）：删除自绘 `ThemePackageTabButton`（32dp / rowPressed 底 / 12dp 圆角），
 * 改用唯一 Tab 实现 [AppTabRow]（36dp 胶囊 / 13sp / 选中实心强调色 + 反色文字）。
 */
@Composable
private fun ThemePackageTabs(
    isNightTheme: Boolean,
    onSwitchDayNight: (Boolean) -> Unit
) {
    AppTabRow(
        items = listOf(
            stringResource(R.string.theme_day),
            stringResource(R.string.theme_night)
        ),
        selectedIndex = if (isNightTheme) 1 else 0,
        onSelected = { index -> onSwitchDayNight(index == 1) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun ThemePackageGridCard(
    entry: ThemePackageManager.Entry,
    info: String,
    preview: ThemePreviewData,
    isActive: Boolean,
    canEdit: Boolean,
    actionsProvider: () -> List<AppManagementMenuAction>,
    palette: AppManagementPalette,
    onApply: () -> Unit,
    onEdit: () -> Unit
) {
    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth()
            .height(198.dp),
        insidePadding = PaddingValues(8.dp),
        onClick = onApply,
        onLongClick = if (canEdit) onEdit else null
    ) {
        ThemePackagePreview(
            preview = preview,
            active = isActive,
            palette = palette,
            radius = palette.miuix.panelRadius ?: 12.dp,
            modifier = Modifier.height(96.dp)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.packageInfo.name,
                        color = palette.settings.primaryText,
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    // F132 主题来源徽标：把"删了会怎样"的决策上下文前置到卡片名称行
                    ThemeSourceBadge(entry = entry, palette = palette)
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = info,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.labelSmall.fontSize,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ThemePackageMoreButton(
                actionsProvider = actionsProvider,
                palette = palette,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                preview.primaryColor,
                preview.accentColor,
                preview.bottomBackground,
                preview.cardColor ?: preview.fallbackColor
            ).forEach { color ->
                ThemeColorDot(color = ComposeColor(color))
            }
        }
    }
}

/**
 * F132 主题来源徽标：内置 / 本地 / 云端 / 本地+云端。
 * 取值直接来自既有 [ThemePackageManager.Source] 四态，零新增数据源。
 */
@Composable
private fun ThemeSourceBadge(
    entry: ThemePackageManager.Entry,
    palette: AppManagementPalette
) {
    val label = when (entry.source) {
        ThemePackageManager.Source.BUILTIN -> stringResource(R.string.theme_source_builtin)
        ThemePackageManager.Source.BOTH -> stringResource(R.string.theme_source_both)
        ThemePackageManager.Source.REMOTE -> stringResource(R.string.theme_source_remote)
        else -> stringResource(R.string.theme_source_local)
    }
    Surface(
        color = palette.settings.accent.copy(alpha = 0.13f),
        shape = AppShapes.Tiny,
        modifier = Modifier.padding(start = 6.dp)
    ) {
        Text(
            text = label,
            color = palette.settings.accent,
            fontSize = MaterialTheme.typography.labelSmall.fontSize,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun ThemePackageMoreButton(
    actionsProvider: () -> List<AppManagementMenuAction>,
    palette: AppManagementPalette,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var popupHandle by remember { mutableStateOf<ModernActionPopup.Handle?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            popupHandle?.dismiss()
            popupHandle = null
        }
    }
    AndroidView(
        factory = { viewContext ->
            TextView(viewContext).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                isSingleLine = true
                textSize = 16f
                text = "\u22EE"
            }
        },
        update = { button ->
            button.setTextColor(palette.settings.primaryText.toArgb())
            button.typeface = context.uiTypeface()
            button.background = UiCorner.actionSelector(
                ComposeColor.Transparent.toArgb(),
                palette.settings.rowPressed,
                (12.dp.value * context.resources.displayMetrics.density)
            )
            button.setOnClickListener { view ->
                val actions = actionsProvider().filter { it.text.isNotBlank() }
                if (actions.isEmpty()) return@setOnClickListener
                popupHandle = ModernActionPopup.show(
                    anchor = view,
                    actions = actions.map { action ->
                        ModernActionPopup.Action(
                            title = action.text.toString(),
                            checked = action.checked,
                            enabled = action.enabled,
                            invoke = action.onClick
                        )
                    },
                    previousPopup = popupHandle
                )
            }
        },
        modifier = modifier.size(32.dp)
    )
}

@Composable
private fun ThemeColorDot(color: ComposeColor) {
    Box(
        modifier = Modifier
            .size(width = 18.dp, height = 8.dp)
            .clip(AppShapes.rounded(4))
            .background(color)
    )
}

@Composable
private fun ThemePackagePreview(
    preview: ThemePreviewData,
    active: Boolean,
    palette: AppManagementPalette,
    radius: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius))
            .background(ComposeColor(preview.fallbackColor))
    ) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    contentDescription = context.getString(R.string.background_image)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
            },
            update = { imageView ->
                imageView.releaseComposeImage()
                imageView.setBackgroundColor(preview.fallbackColor)
                imageView.setImageDrawable(null)
                val path = preview.backgroundPath
                if (!path.isNullOrBlank()) {
                    val appContext = imageView.context.applicationContext ?: imageView.context
                    val request = ImageLoader.load(appContext, path)
                        .centerCrop()
                        .override(360, 200)
                        .error(ColorDrawable(preview.fallbackColor))
                    preview.signature?.let { request.signature(it) }
                    request.into(imageView)
                }
            },
            onRelease = { it.releaseComposeImage() },
            modifier = Modifier.fillMaxSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (active) {
                    Surface(
                        shape = AppShapes.Capsule,
                        color = palette.settings.accent.copy(alpha = 0.90f),
                        contentColor = palette.settings.onAccent,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Text(
                            text = stringResource(R.string.theme_applied_state),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = palette.settings.onAccent,
                            fontSize = MaterialTheme.typography.labelXSmall.fontSize,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val cardAlpha = (preview.uiLayoutAlpha.coerceIn(0, 100) / 100f).coerceIn(0.32f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.68f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(radius / 1.6f))
                        .background(ComposeColor(preview.cardColor ?: preview.bottomBackground).copy(alpha = cardAlpha))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .height(14.dp)
                            .clip(AppShapes.Capsule)
                            .background(ComposeColor(preview.tabBackgroundColor ?: preview.mutedColor ?: preview.cardColor ?: preview.bottomBackground).copy(alpha = 0.84f))
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(18.dp)
                            .clip(AppShapes.Capsule)
                            .background(ComposeColor(preview.accentColor).copy(alpha = 0.82f))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(radius / 1.8f))
                        .background(ComposeColor(preview.bottomBackground).copy(alpha = 0.88f))
                )
            }
        }
    }
}

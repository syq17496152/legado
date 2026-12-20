package io.legado.app.ui.config

import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import io.legado.app.constant.EventBus
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.postEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.config.AppearanceKit
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.AppearanceKitType
import io.legado.app.service.kernel.AppSettingsKernel
import io.legado.app.ui.book.cache.WebDavTaskType
import io.legado.app.ui.config.appearance.AppearanceKitSection
import io.legado.app.ui.config.appearance.KitPreviewData
import io.legado.app.ui.config.appearance.buildKitPreviews
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.AppTopBarCollapseSpec
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.LegadoComposeTheme
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream

/**
 * 套装管理页（AppearanceKitActivity）。
 *
 * decoration-center-20261204 4.6：移除页内 `ui_style` 行（外观风格已收敛到「外观细节」），
 * 套装卡片区抽取到 [AppearanceKitSection]，与装扮中心 Hub 共用同一组件与取色口径。
 */
class AppearanceKitActivity : BaseActivity<ViewBinding>() {

    // 原 activity_theme_manage.xml 已退役（CE-a #8）：composeShell 合成壳 + attachComposeContent 单源；
    // 顶栏由 installGlassTopBar 运行时注入改为**页内直接渲染**
    override val binding: ViewBinding by lazy { composeShell(this) }

    // subpage-topbar-unify 二期：顶栏统一组件化（GlassTopAppBar），标题/actions 状态化
    private var topBarTitle by mutableStateOf("")
    private var topBarActions by mutableStateOf<List<MenuAction>>(emptyList())

    private var kitsState by mutableStateOf<List<AppearanceKit>>(emptyList())
    private var kitPreviewsState by mutableStateOf<Map<String, KitPreviewData>>(emptyMap())
    private var currentKitIdState by mutableStateOf("")

    private val importPackage = registerForActivityResult(HandleFileContract()) {
        it.uri?.let(::importAppearanceKit)
    }

    private val exportPackage = registerForActivityResult(HandleFileContract()) {
        if (it.uri != null) {
            toastOnUi(R.string.export_success)
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initTopBar()
        initComposeContent()
        refreshKits()
    }

    override fun onResume() {
        super.onResume()
        // R43.5：onActivityCreated 已加载 ⇒ 首次 onResume 不重复刷新（后续返回仍刷新）
        if (skipFirstResumeReload) {
            skipFirstResumeReload = false
        } else {
            refreshKits()
        }
    }

    /** subpage-topbar-unify 二期：子页头部统一为 GlassTopAppBar 单一组件，原「新建/导入/导出/同步任务」保持 action 图标。 */
    private fun initTopBar() {
        topBarTitle = getString(R.string.appearance_kit_manage)
        topBarActions = listOf(
            MenuAction(
                iconRes = R.drawable.ic_add,
                title = getString(R.string.appearance_kit_create),
                alwaysShow = true
            ) { showCreateKitDialog() },
            MenuAction(
                iconRes = R.drawable.ic_download,
                title = getString(R.string.appearance_kit_import),
                alwaysShow = true
            ) { selectImportPackage() },
            MenuAction(
                iconRes = R.drawable.ic_export,
                title = getString(R.string.appearance_kit_export),
                alwaysShow = true
            ) { exportCurrentKit() },
            MenuAction(
                iconRes = R.drawable.ic_history,
                title = getString(R.string.package_sync_task_title),
                alwaysShow = true
            ) { showSyncTasks() }
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        binding.root.attachComposeContent {
            // 4.20 大标题滚动收起：列表滚动状态在此提升，顶栏按滚动量插值字号/副标题
            val listState = rememberLazyListState()
            val density = LocalDensity.current.density
            val collapseFraction = AppTopBarCollapseSpec.fraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffsetPx = listState.firstVisibleItemScrollOffset,
                density = density
            )
            Column(modifier = Modifier.fillMaxSize()) {
                // ---- 顶栏（原 installGlassTopBar 注入的 GlassTopAppBar：标题/返回/动作逐项不变）----
                LegadoTheme {
                    GlassTopAppBar(
                        title = topBarTitle,
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = { TopBarActionRow(topBarActions) },
                        collapseFraction = collapseFraction
                    )
                }
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    LegadoComposeTheme {
                        AppearanceKitScreen(
                            kits = kitsState,
                            previews = kitPreviewsState,
                            currentKitId = currentKitIdState,
                            onApply = ::applyKit,
                            onEdit = ::editKit,
                            onDelete = ::confirmDeleteKit,
                            listState = listState
                        )
                    }
                }
            }
        }
    }

    private var skipFirstResumeReload = true

    private fun refreshKits() {
        lifecycleScope.launch {
            // R44：管理页保留布局伪套件，并加入内置「默认」主题套装卡
            val kits = AppearanceKitManager.builtinKits() + AppearanceKitManager.builtinThemeKits() +
                AppearanceKitManager.importedThemeKits()
            kitsState = kits
            currentKitIdState = AppearanceKitManager.currentKitId()
            kitPreviewsState = withContext(Dispatchers.IO) {
                buildKitPreviews(kits)
            }
        }
    }

    private fun applyKit(kit: AppearanceKit) {
        lifecycleScope.launch {
            runCatching {
                AppearanceKitManager.apply(this@AppearanceKitActivity, kit)
            }.onSuccess {
                currentKitIdState = kit.id
                toastOnUi(R.string.success)
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun confirmDeleteKit(kit: AppearanceKit) {
        showComposeConfirmDialog(
            title = getString(R.string.delete),
            message = getString(R.string.appearance_kit_delete_confirm, kit.name),
            positiveText = getString(R.string.delete),
            negativeText = getString(R.string.cancel),
            dangerPositive = true,
            onPositive = { deleteKit(kit) }
        )
    }

    private fun editKit(kit: AppearanceKit) {
        if (kit.type != AppearanceKitType.IMPORTED_THEME) return
        startActivity<AppearanceKitEditActivity> {
            putExtra(AppearanceKitEditActivity.EXTRA_KIT_ID, kit.id)
        }
    }

    private fun deleteKit(kit: AppearanceKit) {
        lifecycleScope.launch {
            runCatching {
                AppearanceKitManager.deleteImportedTheme(this@AppearanceKitActivity, kit)
            }.onSuccess { deleted ->
                toastOnUi(if (deleted) R.string.delete_success else R.string.error)
                refreshKits()
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun showCreateKitDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.appearance_kit_create),
            hint = getString(R.string.appearance_kit_name),
            initialValue = getString(R.string.appearance_kit_manage),
            validateInput = { it.trim().isNotBlank() },
            onPositive = ::createKit
        )
    }

    private fun createKit(name: String) {
        lifecycleScope.launch {
            runCatching {
                AppearanceKitManager.createFromCurrent(this@AppearanceKitActivity, name)
            }.onSuccess { kit ->
                refreshKits()
                startActivity<AppearanceKitEditActivity> {
                    putExtra(AppearanceKitEditActivity.EXTRA_KIT_ID, kit.id)
                }
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun selectImportPackage() {
        importPackage.launch {
            mode = HandleFileContract.FILE
            title = getString(R.string.appearance_kit_import)
            allowExtensions = arrayOf("red", "zip")
        }
    }

    private fun importAppearanceKit(uri: Uri) {
        lifecycleScope.launch {
            runCatching {
                val file = externalFiles.getFile(
                    "appearanceKitImports",
                    "import_${System.currentTimeMillis()}.zip"
                )
                file.parentFile?.mkdirs()
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException(getString(R.string.theme_zip_read_failed))
                AppearanceKitManager.importPackage(file)
            }.onSuccess { result ->
                toastOnUi(getString(R.string.appearance_kit_imported, result.total))
                refreshKits()
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun exportCurrentKit() {
        lifecycleScope.launch {
            runCatching {
                AppearanceKitManager.exportCurrent(this@AppearanceKitActivity)
            }.onSuccess { file ->
                exportPackage.launch {
                    mode = HandleFileContract.EXPORT
                    showUploadUrl = false
                    fileData = HandleFileContract.FileData(
                        file.name.ifBlank { "appearance_kit.zip" },
                        file,
                        "application/zip"
                    )
                }
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun showSyncTasks() {
        showPackageSyncTaskDialog(
            setOf(
                WebDavTaskType.THEME_PACKAGE_UPLOAD,
                WebDavTaskType.TOP_BAR_PACKAGE_UPLOAD,
                WebDavTaskType.NAVIGATION_BAR_PACKAGE_UPLOAD
            )
        )
    }
}

@Composable
private fun AppearanceKitScreen(    kits: List<AppearanceKit>,
    previews: Map<String, KitPreviewData>,
    currentKitId: String,
    onApply: (AppearanceKit) -> Unit,
    onEdit: (AppearanceKit) -> Unit,
    onDelete: (AppearanceKit) -> Unit,
    listState: LazyListState
) {
    val palette = rememberAppManagementPalette()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, top = 10.dp, end = 12.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item("reduce_effects") {
            ReduceVisualEffectsRow()
        }
        item("kits") {
            AppearanceKitSection(
                title = stringResource(R.string.appearance_kit_manage),
                palette = palette,
                kits = kits,
                previews = previews,
                currentKitId = currentKitId,
                onApply = onApply,
                onEdit = onEdit,
                onDelete = onDelete
            )
        }
    }
}

/**
 * 4.24「减弱视觉效果」开关（设置 → 外观 / 装扮中心首行）。
 *
 * 开启后 `Modifier.appGlassBlur` 走静态 tint、缩放与转场动效归零；
 * 切换后发 RECREATE，让已绘制的静态 chrome 立即按新口径重绘（避免「开关点了但界面不变」）。
 * 取色口径：与同页套装卡片一致走 `AppManagementPalette.settings`（row/primaryText/secondaryText），
 * 不直接读 M3 colorScheme（R28 面 token 归属铁律）。
 */
@Composable
private fun ReduceVisualEffectsRow() {
    var enabled by remember { mutableStateOf(AppConfig.reduceVisualEffects) }
    val palette = rememberAppManagementPalette()
    Surface(
        shape = io.legado.app.ui.widget.components.AppShapes.Card,
        color = Color(palette.settings.row),
        onClick = {
            enabled = !enabled
            // G-77：UI 只经内核写偏好，不直接给 AppConfig 字段赋值
            AppSettingsKernel.reduceVisualEffectsSave(enabled)
            postEvent(EventBus.RECREATE, "")
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.reduce_visual_effects),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.settings.primaryText
                )
                Text(
                    text = stringResource(R.string.reduce_visual_effects_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.settings.secondaryText
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    AppSettingsKernel.reduceVisualEffectsSave(it)
                    postEvent(EventBus.RECREATE, "")
                }
            )
        }
    }
}

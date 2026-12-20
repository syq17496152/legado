package io.legado.app.ui.config

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReaderTemplateManager
import io.legado.app.model.localBook.epubcore.template.EpubReaderTemplate
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.code.CodeEditPayloadPolicy
import io.legado.app.ui.code.CodeEditPayloadStore
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.ComposeActionListDialog
import io.legado.app.ui.widget.compose.ComposeConfirmDialog
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 阅读页面模板管理页宿主（epub-md-rich-rendering 阶段 4.8a）。
 *
 * 结构照 `ShareNoteTemplateManageActivity`（同族管理页先例）：
 * `BaseActivity<ViewBinding>` + `composeShell` + `attachComposeContent` 单源，
 * 内容区整体交给 [ReaderTemplateManageScreen]，宿主只负责「IO 编排 + 用户动作 + 弹层」。
 *
 * 取色/刷新卡点：页面行取色由 `AppPackageManageScreen` 的 `rememberAppManagementPalette` 承担
 * （不硬编码色）；`manageBackgroundAlphaEnabled() = true` 接入管理族背景透明度单键。
 */
class ReaderTemplateManageActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    private val entriesState = mutableStateOf<List<ReaderTemplateManager.Entry>>(emptyList())
    private val errorsState = mutableStateOf<List<String>>(emptyList())
    private val appliedState = mutableStateOf(ReaderTemplateManager.appliedId())
    private val effectiveState = mutableStateOf<String?>(null)
    private val templatesEnabledState = mutableStateOf(ReaderTemplateManager.templatesEnabled())
    private var loadJob: Job? = null

    /** 已选中、等待用户确认免责后导入的文件（4.9：导入须显式确认）。 */
    private var pendingImportUri: Uri? = null

    /** 编辑中的模板快照 + 正在编辑的字段（编辑器返回后据此写回）。 */
    private var editingTemplate: EpubReaderTemplate? = null
    private var editingField: TemplateField? = null

    private val importTemplate = registerForActivityResult(HandleFileContract()) { result ->
        val uri = result.uri ?: return@registerForActivityResult
        // 4.9：用户导入模板可能含第三方素材 ⇒ **先显式确认**（免责提示在场）再落库
        pendingImportUri = uri
        showDialogFragment(
            ComposeConfirmDialog.create(
                title = getString(R.string.uiux_b4_reader_template_import_title),
                message = ReaderTemplateManager.importDisclaimer,
                positiveText = getString(R.string.uiux_b4_reader_template_import_confirm_action),
                negativeText = getString(R.string.cancel),
                onPositive = {
                    pendingImportUri?.let(::importFromUri)
                    pendingImportUri = null
                }
            )
        )
    }

    private fun importFromUri(uri: Uri) {
        lifecycleScope.launch {
            val outcome = try {
                withContext(Dispatchers.IO) {
                    // ⚠️ 必须按**字节**读（不能 readText）：ZIP 是二进制，按文本读必然乱码 ⇒
                    // 表现就是"导入只支持 json"（archive 导出的模板包恰是 ZIP）。形态判别在导入层按内容做。
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("无法读取所选文件")
                    ReaderTemplateManager.importFile(bytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("Reader template import failed\n${e.localizedMessage}", e)
                toastOnUi(getString(R.string.wrong_format))
                return@launch
            }
            if (outcome.ok) {
                toastOnUi(R.string.success)
                loadCatalog()
            } else {
                toastOnUi(outcome.failureMessage)
            }
        }
    }

    private val exportTemplate = registerForActivityResult(HandleFileContract()) { result ->
        if (result.uri != null) toastOnUi(R.string.export_success)
    }

    private val editTemplate = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val data = result.data
        val base = editingTemplate
        val field = editingField
        editingTemplate = null
        editingField = null
        if (base == null || field == null) return@registerForActivityResult
        // 载荷可能走内联 `text` 或**临时文件**（4.8c 出方向）：后者须在 IO 线程读取（并读后即删）
        val payloadFile = data?.getStringExtra(CodeEditPayloadPolicy.ExtraTextFile)
        // 内联通道：先同步取（小载荷，无 IO）
        val inlineText = data?.getStringExtra("text")
        // 两个通道都为空 = 编辑器判定"未修改"（只回 cursorPosition）⇒ 无内容可存，**不是错误**
        val hasPayload = payloadFile != null || inlineText != null
        lifecycleScope.launch {
            if (!hasPayload) return@launch
            val text = try {
                when {
                    payloadFile != null -> withContext(Dispatchers.IO) {
                        CodeEditPayloadStore(this@ReaderTemplateManageActivity).read(payloadFile)
                    }
                    else -> inlineText
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("Reader template editor payload read failed\n${e.localizedMessage}", e)
                null
            }
            if (text == null) {
                // 读不到就**明说**：静默当空文本会把用户模板保存成空壳
                toastOnUi("编辑器结果读取失败，已放弃本次修改")
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                ReaderTemplateManager.saveUserTemplate(field.write(base, text))
            }
            if (saved) {
                toastOnUi(R.string.success)
                loadCatalog()
            } else {
                toastOnUi(ReaderTemplateManager.lastLibraryError() ?: getString(R.string.error))
            }
        }
    }

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initComposeContent()
        loadCatalog()
    }

    private var skipFirstResumeReload = true

    override fun onResume() {
        super.onResume()
        // R43.5：onActivityCreated 已加载 ⇒ 首次 onResume 不重复加载（返回本页时仍刷新）
        if (skipFirstResumeReload) {
            skipFirstResumeReload = false
            return
        }
        // 夜间主题可能在别处切换（跟随主题的默认款随日夜变化）⇒ 回来时重算生效模板
        loadCatalog()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        binding.root.attachComposeContent {
            // G-37：`LegadoTheme` 必须上提为承载内容的**根作用域**（`LegadoComposeTheme` 只是字体层，
            // 不提供色板），否则页面在主题包/夜间下会退回默认色板。
            LegadoTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    GlassTopAppBar(
                        title = stringResource(R.string.uiux_b4_reader_template_page_title),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = { TopBarActionRow(emptyList()) }
                    )
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        ReaderTemplateManageScreen(
                            entries = entriesState.value,
                            catalogErrors = errorsState.value,
                            appliedId = appliedState.value,
                            effectiveId = effectiveState.value,
                            templatesEnabled = templatesEnabledState.value,
                            onToggleTemplates = ::toggleTemplates,
                            onApply = ::applyTemplate,
                            onApplyFollowTheme = ::applyFollowTheme,
                            onEdit = ::openTemplateEditor,
                            onMoreActions = ::templateActions,
                            onAddClick = ::showAddActions,
                            onRestoreDefaults = ::confirmRestoreDefaults,
                            onOpenGuide = ::showAuthorGuide
                        )
                    }
                }
            }
        }
    }

    private fun loadCatalog() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val loaded = try {
                withContext(Dispatchers.IO) {
                    val catalog = ReaderTemplateManager.loadCatalog()
                    // 生效模板必须与"可用集 + 当前日夜"同批计算：否则会读到上一份目录的快照
                    val effective = ReaderTemplateManager.resolveEffectiveId(
                        ReaderTemplateManager.appliedId(),
                        AppConfig.isNightTheme,
                        catalog.entries.map { it.id }
                    )
                    catalog to effective
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("Reader template catalog load failed\n${e.localizedMessage}", e)
                toastOnUi(getString(R.string.error))
                return@launch
            }
            entriesState.value = loaded.first.entries
            errorsState.value = loaded.first.errors
            appliedState.value = ReaderTemplateManager.appliedId()
            effectiveState.value = loaded.second
            templatesEnabledState.value = ReaderTemplateManager.templatesEnabled()
        }
    }

    /** 4.9：整体开关。关闭 ⇒ 阅读页完全回到原有排版（无残留）。 */
    private fun toggleTemplates() {
        val next = !ReaderTemplateManager.templatesEnabled()
        ReaderTemplateManager.setTemplatesEnabled(next)
        toastOnUi(if (next) "已启用页面模板" else "已关闭页面模板")
        loadCatalog()
    }

    private fun applyTemplate(entry: ReaderTemplateManager.Entry) {
        lifecycleScope.launch {
            val applied = withContext(Dispatchers.IO) { ReaderTemplateManager.apply(entry.id) }
            if (!applied) {
                toastOnUi("模板不可用：${entry.name}")
                loadCatalog()
            } else {
                toastOnUi(R.string.success)
                loadCatalog()
            }
        }
    }

    private fun applyFollowTheme() {
        ReaderTemplateManager.applyFollowTheme()
        toastOnUi(R.string.success)
        loadCatalog()
    }

    /**
     * 应用内「作者指南」（4.13）：读随包 Markdown 并用 Markwon 渲染。
     *
     * 不新造帮助页：复用既有 [TextDialog] 的 MD 模式（Markwon 已在依赖内，符合"不新造轮子"）。
     * 读资产放 IO 线程；缺失时给出可见提示而非静默无反应（帮助入口点了没反应最容易被认为是坏了）。
     */
    private fun showAuthorGuide() {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    assets.open(GuideAssetPath).bufferedReader().use { it.readText() }
                }.getOrNull().orEmpty()
            }
            if (text.isBlank()) {
                AppLog.put("Reader template author guide missing: $GuideAssetPath")
                toastOnUi("作者指南缺失")
                return@launch
            }
            showDialogFragment(TextDialog("模板作者指南", text, TextDialog.Mode.MD))
        }
    }

    private fun showAddActions() {
        val builtins = entriesState.value.filter { it.source == ReaderTemplateManager.Source.BUILTIN }
        val labels = buildList {
            add(getString(R.string.uiux_b4_reader_template_import_json_title))
            if (builtins.isNotEmpty()) add(getString(R.string.uiux_b4_reader_template_copy_builtin_action))
        }
        showDialogFragment(
            ComposeActionListDialog.create(
                title = getString(R.string.uiux_b4_reader_template_add_title),
                labels = labels,
                negativeText = getString(R.string.cancel)
            ) { index ->
                if (index == 0) {
                    importTemplate.launch {
                        mode = HandleFileContract.FILE
                        title = getString(R.string.uiux_b4_reader_template_import_json_title)
                        // ZIP 放行：archive 导出的模板包就是 ZIP（此前只放行 json ⇒ 用户导不进来）
                        allowExtensions = arrayOf("json", "zip")
                    }
                } else {
                    pickBuiltinToCopy(builtins)
                }
            }
        )
    }

    private fun pickBuiltinToCopy(builtins: List<ReaderTemplateManager.Entry>) {
        showDialogFragment(
            ComposeActionListDialog.create(
                title = getString(R.string.uiux_b4_reader_template_copy_builtin_title),
                labels = builtins.map { it.name },
                negativeText = getString(R.string.cancel)
            ) { index ->
                builtins.getOrNull(index)?.let { duplicateTemplate(it, editAfterCopy = false) }
            }
        )
    }

    private fun templateActions(entry: ReaderTemplateManager.Entry): List<AppManagementMenuAction> = buildList {
        // 4.8b：预览走**正式渲染链路**（同一 TemplateRenderBackend + 模板沙箱），非静态示意图
        add(AppManagementMenuAction("预览") { previewTemplate(entry) })
        add(AppManagementMenuAction("复制新建") { duplicateTemplate(entry, editAfterCopy = false) })
        add(AppManagementMenuAction("导出 JSON") { exportJson(entry) })
        if (entry.source == ReaderTemplateManager.Source.USER) {
            add(AppManagementMenuAction("删除", danger = true) { confirmDelete(entry) })
        }
    }

    /** 4.8b 预览：把模板序列化进弹窗参数，弹窗内用示例章节真实渲染（所见即所得）。 */
    private fun previewTemplate(entry: ReaderTemplateManager.Entry) {
        showDialogFragment(ReaderTemplatePreviewDialog.create(entry.template))
    }

    private fun duplicateTemplate(entry: ReaderTemplateManager.Entry, editAfterCopy: Boolean) {
        lifecycleScope.launch {
            val copy = withContext(Dispatchers.IO) { ReaderTemplateManager.duplicate(entry.id) }
            if (copy == null) {
                toastOnUi(ReaderTemplateManager.lastLibraryError() ?: getString(R.string.error))
                return@launch
            }
            toastOnUi(R.string.success)
            loadCatalog()
            if (editAfterCopy) {
                openTemplateEditor(ReaderTemplateManager.Entry(copy, ReaderTemplateManager.Source.USER))
            }
        }
    }

    private fun openTemplateEditor(entry: ReaderTemplateManager.Entry) {
        val fields = TemplateField.of(entry.template)
        if (fields.isEmpty()) {
            toastOnUi("该模板没有可编辑内容")
            return
        }
        if (fields.size == 1) {
            launchEditor(entry, fields.first())
            return
        }
        showDialogFragment(
            ComposeActionListDialog.create(
                title = getString(R.string.uiux_b4_reader_template_edit_title, entry.name),
                labels = fields.map { it.label },
                negativeText = getString(R.string.cancel)
            ) { index ->
                fields.getOrNull(index)?.let { launchEditor(entry, it) }
            }
        )
    }

    private fun launchEditor(entry: ReaderTemplateManager.Entry, field: TemplateField) {
        editingTemplate = entry.template
        editingField = field
        val text = field.read(entry.template)
        editTemplate.launch(Intent(this, CodeEditActivity::class.java).apply {
            putExtra("title", "${entry.name} · ${field.label}")
            putExtra("languageName", field.language)
            // 显式开启文件通道（4.8c）：本页**双向**都能处理大载荷；其它复用编辑器的调用方不受影响
            putExtra(CodeEditPayloadPolicy.ExtraFileChannelOptIn, true)
            // 4.8c：大载荷（模板 CSS 可达 ≈320KB）**不走 Intent/Binder**，改交临时文件路径，
            // 由编辑器在 IO 线程读取（见 CodeEditPayloadPolicy）。小载荷照旧内联 ⇒ 行为零变化。
            val payloadFile = if (CodeEditPayloadPolicy.useFileChannel(text.length)) {
                // 注意 receiver 是 Intent ⇒ 必须用限定 this 拿 Activity 上下文
                CodeEditPayloadStore(this@ReaderTemplateManageActivity).write(text)
            } else {
                null
            }
            if (payloadFile != null) {
                putExtra(CodeEditPayloadPolicy.ExtraTextFile, payloadFile.absolutePath)
            } else {
                // 小载荷，或临时件写入失败 ⇒ 回落内联（宁可能溢出 Binder，也不能静默丢载荷）
                putExtra("text", text)
            }
        })
    }

    private fun exportJson(entry: ReaderTemplateManager.Entry) {
        // 4.9：导出/分享前给免责提示（内置模板为自研合规素材 ⇒ 提示为空 ⇒ 不打扰用户）
        val notice = ReaderTemplateManager.exportNotice(entry)
        if (notice.isBlank()) {
            launchExport(entry)
            return
        }
        showDialogFragment(
            ComposeConfirmDialog.create(
                title = getString(R.string.uiux_b4_reader_template_export_title),
                message = notice,
                positiveText = getString(R.string.uiux_b4_reader_template_export_continue_action),
                negativeText = getString(R.string.cancel),
                onPositive = { launchExport(entry) }
            )
        )
    }

    private fun launchExport(entry: ReaderTemplateManager.Entry) {
        lifecycleScope.launch {
            val json = withContext(Dispatchers.IO) { ReaderTemplateManager.exportJson(entry.id) }
            if (json == null) {
                toastOnUi(getString(R.string.error))
                return@launch
            }
            exportTemplate.launch {
                mode = HandleFileContract.EXPORT
                fileData = HandleFileContract.FileData(
                    "${safeFileName(entry.name)}.readerTemplate.json",
                    json.toByteArray(),
                    "application/json"
                )
            }
        }
    }

    private fun confirmDelete(entry: ReaderTemplateManager.Entry) {
        showDialogFragment(
            ComposeConfirmDialog.create(
                title = getString(R.string.delete),
                message = entry.name,
                positiveText = getString(R.string.delete),
                negativeText = getString(R.string.cancel),
                dangerPositive = true,
                onPositive = {
                    lifecycleScope.launch {
                        val removed = withContext(Dispatchers.IO) { ReaderTemplateManager.deleteUserTemplate(entry.id) }
                        if (removed) {
                            toastOnUi(R.string.success)
                            loadCatalog()
                        } else {
                            toastOnUi(ReaderTemplateManager.lastLibraryError() ?: getString(R.string.error))
                        }
                    }
                }
            )
        )
    }

    private fun confirmRestoreDefaults() {
        showDialogFragment(
            ComposeConfirmDialog.create(
                title = getString(R.string.uiux_b4_reader_template_restore_default_title),
                message = getString(R.string.uiux_b4_reader_template_restore_message),
                positiveText = getString(R.string.uiux_b4_reader_template_restore_action),
                negativeText = getString(R.string.cancel),
                dangerPositive = true,
                onPositive = {
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { ReaderTemplateManager.restoreDefaults() }
                        toastOnUi(R.string.success)
                        loadCatalog()
                    }
                }
            )
        )
    }

    private fun safeFileName(name: String): String {
        return name.trim().ifBlank { "reader_template" }
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
    }

    /**
     * 模板可编辑字段。
     *
     * 语言名取自本仓内置语法集（`assets/textmate/languages.json` 只有 js / html / markdown）：
     * CSS 走 html 语法（该语法内嵌 `source.css` 规则），不伪装成不存在的 `source.css` 单语法。
     */
    private enum class TemplateField(val label: String, val language: String) {
        FIRST_PAGE("首页 HTML", "text.html.basic"),
        OTHER_PAGE("续页 HTML", "text.html.basic"),
        SCROLL_HTML("滚动 HTML", "text.html.basic"),
        CSS("CSS", "text.html.basic"),
        JAVASCRIPT("JavaScript", "source.js");

        fun read(template: EpubReaderTemplate): String = when (this) {
            FIRST_PAGE -> template.firstPageHtml
            OTHER_PAGE -> template.otherPageHtml
            SCROLL_HTML -> template.scrollHtml
            CSS -> template.css
            JAVASCRIPT -> template.javascript
        }

        fun write(template: EpubReaderTemplate, text: String): EpubReaderTemplate = when (this) {
            FIRST_PAGE -> template.copy(firstPageHtml = text)
            OTHER_PAGE -> template.copy(otherPageHtml = text)
            SCROLL_HTML -> template.copy(scrollHtml = text)
            CSS -> template.copy(css = text)
            JAVASCRIPT -> template.copy(javascript = text)
        }

        companion object {
            /** 与模板类型匹配的字段集（滚动模板不出"首页/续页"，分页模板不出"滚动 HTML"）。 */
            fun of(template: EpubReaderTemplate): List<TemplateField> =
                if (template.isScrolling) {
                    listOf(SCROLL_HTML, CSS, JAVASCRIPT)
                } else {
                    listOf(FIRST_PAGE, OTHER_PAGE, CSS, JAVASCRIPT)
                }
        }
    }

    companion object {
        /**
         * 应用内「作者指南」的资产路径（4.13）。
         *
         * 单源常量：配对测试按**同一路径**校验资产内容（结构约定/字段槽位/合规红线是否仍在），
         * 否则「把指南挪走或删空」不会让任何测试变红（帮助文档静默消失）。
         */
        const val GuideAssetPath = "md/template-author-guide.md"
    }
}
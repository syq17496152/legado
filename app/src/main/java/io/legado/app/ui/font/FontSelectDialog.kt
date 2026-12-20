package io.legado.app.ui.font

import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.FontFormatPolicy
import io.legado.app.help.config.FontNameParser
import io.legado.app.help.config.FontPackManager
import io.legado.app.help.config.FontUsabilityProbe
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.LegadoMiuixPalette
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.showComposeSingleChoiceDialog
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.RealPathUtil
import io.legado.app.utils.cnCompare
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.list
import io.legado.app.utils.listFileDocs
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.putPrefString
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder

/**
 * 字体选择对话框
 *
 * 迁移说明：原 BaseDialogFragment(R.layout.dialog_font_select)（Toolbar + RecyclerView + FontAdapter）
 * 整体迁移为 ComposeDialogFragment + AppDialogFrame + LazyColumn。
 *
 * font-pack-import 改造点：
 * - 首次打开即加载本地字体目录（此前必须先选一次外部文件夹才有列表）；
 * - 格式统一走 [FontFormatPolicy]（ttf/otf/ttc，TTC 不再被过滤）；
 * - 每项展示**家族名**（[FontNameParser]）并以文件名为副标题；
 * - 导入期/选择期做可用性探测（[FontUsabilityProbe]），不可用项标记并拦截；
 * - 底部新增「导入字体包」（[FontPackManager]），导入完成刷新列表。
 */
class FontSelectDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Management

    private var fontItems by mutableStateOf(listOf<FontItem>())
    private var importing by mutableStateOf(false)

    private val selectFontDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (uri.isContentScheme()) {
                putPrefString(PreferKey.fontFolder, uri.toString())
                val doc = DocumentFile.fromTreeUri(requireContext(), uri)
                if (doc != null) {
                    loadFontFiles(FileDoc.fromDocumentFile(doc))
                } else {
                    RealPathUtil.getPath(requireContext(), uri)?.let { path ->
                        loadFontFilesByPermission(path)
                    }
                }
            } else {
                uri.path?.let { path ->
                    putPrefString(PreferKey.fontFolder, path)
                    loadFontFilesByPermission(path)
                }
            }
        }
    }

    /** 字体包选择（SAF）：复制到缓存后交给 [FontPackManager] 事务导入。 */
    private val fontPackPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importFontPack(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    val style = rememberAppDialogStyle()
                    val palette = style.toMiuixPalette()
                    val curName = remember {
                        val curFontPath = callBack?.curFontPath ?: ""
                        kotlin.runCatching {
                            URLDecoder.decode(curFontPath, "utf-8")
                        }.getOrNull()?.substringAfterLast(File.separator)
                    }
                    LaunchedEffect(Unit) {
                        loadLocalFonts()
                        initFontFolder()
                        FontPackManager.cleanupStaleTemp()
                    }
                    AppDialogFrame(
                        title = stringResource(R.string.select_font),
                        scrollContent = false,
                        content = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        enabled = !importing,
                                        onClick = {
                                            fontPackPicker.launch(
                                                arrayOf(
                                                    "application/zip",
                                                    "application/octet-stream",
                                                    "*/*"
                                                )
                                            )
                                        }
                                    ) {
                                        Text(stringResource(R.string.font_pack_import))
                                    }
                                }
                                if (importing) {
                                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text(
                                            text = stringResource(R.string.font_pack_importing),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.secondaryText,
                                            modifier = Modifier.padding(top = 6.dp)
                                        )
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 420.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(fontItems) { item ->
                                        FontItemRow(
                                            item = item,
                                            curName = curName,
                                            palette = palette,
                                            onClick = { onFontSelect(item) }
                                        )
                                    }
                                }
                            }
                        },
                        actions = {
                            LegadoMiuixActionButton(
                                text = stringResource(R.string.default_font),
                                palette = palette,
                                onClick = { showSystemTypefaceDialog() }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            LegadoMiuixActionButton(
                                text = stringResource(R.string.other_folder),
                                palette = palette,
                                onClick = { openFolder() }
                            )
                        }
                    )
                }
            }
        }
    }

    /**
     * 原标题（默认字体）菜单：系统字体单选
     */
    private fun showSystemTypefaceDialog() {
        val requireContext = requireContext()
        showComposeSingleChoiceDialog(
            title = getString(R.string.system_typeface),
            labels = requireContext.resources.getStringArray(R.array.system_typefaces).toList(),
            selectedIndex = AppConfig.systemTypefaces,
            positiveText = getString(android.R.string.ok),
            negativeText = getString(android.R.string.cancel),
            onPositive = { i ->
                AppConfig.systemTypefaces = i
                onDefaultFontChange()
            }
        )
    }

    private fun openFolder() {
        lifecycleScope.launch {
            val defaultPath = "SD${File.separator}Fonts"
            selectFontDir.launch {
                otherActions = arrayListOf(SelectItem(defaultPath, -1))
            }
        }
    }

    /**
     * 首次进入：**先**展示本地字体目录，再按需让用户选择外部文件夹（取消也不会清空列表）。
     *
     * 只有「本地字体目录为空」时才主动弹目录选择：已导入/已有字体的用户不该每次被拦一次。
     */
    private fun initFontFolder() {
        val fontPath = getPrefString(PreferKey.fontFolder)
        if (fontPath.isNullOrEmpty()) {
            if (getLocalFonts().isEmpty()) {
                openFolder()
            }
        } else {
            if (fontPath.isContentScheme()) {
                val doc = DocumentFile.fromTreeUri(requireContext(), Uri.parse(fontPath))
                if (doc?.canRead() == true) {
                    loadFontFiles(FileDoc.fromDocumentFile(doc))
                } else {
                    openFolder()
                }
            } else {
                loadFontFilesByPermission(fontPath)
            }
        }
    }

    private fun getLocalFonts(): ArrayList<FileDoc> {
        val path = FileUtils.getPath(requireContext().externalFiles, "font")
        return File(path).listFileDocs {
            FontFormatPolicy.isReaderFont(it.name)
        }
    }

    /** 仅加载本地字体目录（不依赖 fontFolder 偏好）。 */
    private fun loadLocalFonts() {
        publishFonts(getLocalFonts())
    }

    private fun loadFontFilesByPermission(path: String) {
        PermissionsCompat.Builder()
            .addPermissions(*Permissions.Group.STORAGE)
            .rationale(R.string.tip_perm_request_storage)
            .onGranted {
                loadFontFiles(
                    FileDoc.fromFile(File(path))
                )
            }
            .request()
    }

    private fun loadFontFiles(fileDoc: FileDoc) {
        Coroutine.async(scope = lifecycleScope) {
            val fontItems = fileDoc.list {
                FontFormatPolicy.isReaderFont(it.name)
            } ?: ArrayList()
            mergeFontItems(fontItems, getLocalFonts())
        }.onSuccess {
            publishFonts(it)
        }.onError {
            AppLog.put("加载字体文件失败\n${it.localizedMessage}", it)
            toastOnUi("getFontFiles:${it.localizedMessage}")
        }
    }

    /** 合并两处字体（按文件名去重），并在 IO 线程解析家族名/探测可用性。 */
    private fun publishFonts(items: List<FileDoc>) {
        Coroutine.async(scope = lifecycleScope) {
            withContext(Dispatchers.IO) {
                items.map { doc ->
                    val localFile = localFileOf(doc)
                    val family = localFile?.let { FontNameParser.parse(it) }
                        ?.takeIf { it.isNotBlank() }
                        ?: doc.name.substringBeforeLast('.')
                    val probe = localFile?.let { FontUsabilityProbe.probe(it) }
                    FontItem(
                        doc = doc,
                        family = family,
                        usable = probe?.usable,
                        reason = probe?.reason
                    )
                }
            }
        }.onSuccess {
            fontItems = it
        }.onError {
            AppLog.put("解析字体信息失败\n${it.localizedMessage}", it)
        }
    }

    private fun localFileOf(doc: FileDoc): File? {
        return runCatching {
            if (doc.isContentScheme) {
                RealPathUtil.getPath(requireContext(), doc.uri)?.let(::File)?.takeIf { it.isFile }
            } else {
                doc.uri.path?.let(::File)?.takeIf { it.isFile }
            }
        }.getOrNull()
    }

    private fun mergeFontItems(
        items1: ArrayList<FileDoc>,
        items2: ArrayList<FileDoc>
    ): List<FileDoc> {
        val items = ArrayList(items1)
        items2.forEach { item2 ->
            var isInFirst = false
            items1.forEach for1@{ item1 ->
                if (item2.name == item1.name) {
                    isInFirst = true
                    return@for1
                }
            }
            if (!isInFirst) {
                items.add(item2)
            }
        }
        return items.sortedWith { o1, o2 ->
            o1.name.cnCompare(o2.name)
        }
    }

    /**
     * 选中字体行：不可用字体直接拦截，避免「选了但界面没变」。
     */
    private fun onFontSelect(item: FontItem) {
        if (item.usable == false) {
            AppLog.putWarn("字体不可用已拦截：${item.doc.name}（${item.reason}）")
            toastOnUi(getString(R.string.font_unusable_tip, item.doc.name))
            return
        }
        Coroutine.async(scope = lifecycleScope) {
            callBack?.selectFont(item.doc.toString())
        }.onSuccess {
            dismissAllowingStateLoss()
        }
    }

    private fun importFontPack(uri: Uri) {
        // 状态位在主线程（点击回调）设置；Coroutine.async 的块默认跑在 IO
        importing = true
        Coroutine.async(scope = lifecycleScope) {
            val context = requireContext()
            val temp = File(context.cacheDir, "fontpack_import.zip")
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { out -> input.copyTo(out) }
                    } ?: throw IllegalStateException("无法读取所选文件")
                }
                FontPackManager.importZip(temp)
            } finally {
                runCatching { temp.delete() }
            }
        }.onSuccess { result ->
            importing = false
            val failed = result.rejected.size + result.unusable.size
            AppLog.putInfo(
                "导入字体包 ${result.packName}：新增 ${result.added.size}，跳过 ${result.skipped.size}，失败 $failed"
            )
            toastOnUi(
                getString(
                    R.string.font_pack_import_result,
                    result.added.size,
                    result.skipped.size,
                    failed
                )
            )
            // 导入的字体都落在本地字体目录，刷新它即可
            loadLocalFonts()
        }.onError {
            importing = false
            AppLog.put("导入字体包失败", it)
            toastOnUi(getString(R.string.font_pack_import_failed, it.localizedMessage))
        }
    }

    private fun onDefaultFontChange() {
        callBack?.selectFont("")
    }

    private val callBack: CallBack?
        get() = (parentFragment as? CallBack) ?: (activity as? CallBack)

    interface CallBack {
        fun selectFont(path: String)
        val curFontPath: String
        val applySystemTypefaceOnDefault: Boolean get() = false
    }
}

/** 列表项：文件 + 家族名 + 可用性（null 表示未探测，如 content URI）。 */
private data class FontItem(
    val doc: FileDoc,
    val family: String,
    val usable: Boolean?,
    val reason: String?
)

@Composable
private fun FontItemRow(
    item: FontItem,
    curName: String?,
    palette: LegadoMiuixPalette,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val typeface = remember(item.doc.uri) {
        kotlin.runCatching {
            if (item.doc.isContentScheme) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.contentResolver
                        .openFileDescriptor(item.doc.uri, "r")?.use {
                            Typeface.Builder(it.fileDescriptor).build()
                        }
                } else {
                    Typeface.createFromFile(RealPathUtil.getPath(context, item.doc.uri))
                }
            } else {
                Typeface.createFromFile(item.doc.uri.path!!)
            }
        }.onFailure {
            it.printOnDebug()
            AppLog.put("读取字体 ${item.doc.name} 出错\n${it.localizedMessage}", it, true)
        }.getOrNull()
    }
    LegadoMiuixCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        // AD-08：行底走「次级表面」rowSurface（主题包 tabBackgroundColor），不挪用 mutedColor
        color = palette.rowSurface,
        contentColor = palette.primaryText,
        cornerRadius = palette.actionRadius ?: 9.dp,
        insidePadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.family,
                    color = palette.primaryText,
                    fontFamily = typeface?.let { FontFamily(it) },
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.family != item.doc.name) {
                    Text(
                        text = item.doc.name,
                        color = palette.secondaryText,
                        fontSize = MaterialTheme.typography.labelSmall.fontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.usable == false) {
                    Text(
                        text = stringResource(R.string.font_unusable_tag),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = MaterialTheme.typography.labelSmall.fontSize
                    )
                }
            }
            if (item.doc.name == curName) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

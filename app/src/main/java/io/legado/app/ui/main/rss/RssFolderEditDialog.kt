package io.legado.app.ui.main.rss

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.adapter.FolderItem
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.inputStream
import io.legado.app.utils.readUri
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx
import java.io.FileOutputStream

/**
 * 订阅文件夹编辑弹框（封面 + 名称 + 删除）。
 *
 * 与旧 `RssFolderCoverDialog` 的区别：同屏可改名；删除需二次确认；
 * 虚拟分组不会进入本弹框（宿主按 `FolderItem.isSpecial` 拦截）。
 */
class RssFolderEditDialog() : ComposeDialogFragment() {

    constructor(folder: FolderItem, coverPath: String?) : this() {
        arguments = Bundle().apply {
            putString(ARG_GROUP_KEY, folder.groupKey)
            putString(ARG_GROUP_LABEL, folder.groupLabel)
            putString(ARG_COVER, coverPath)
        }
    }

    override val dialogSize: AppDialogSize = AppDialogSize.Form
    override val dialogGravity: Int = Gravity.CENTER
    override val dialogWindowAnimations: Int = R.style.AnimDialogCenter

    /** 保存回调：新名称 + 封面路径（null=恢复默认）。 */
    var onSave: ((String, String?) -> Unit)? = null

    /** 删除回调（宿主执行移出成员/删组）。 */
    var onDelete: (() -> Unit)? = null

    private val groupKey: String
        get() = requireArguments().getString(ARG_GROUP_KEY).orEmpty()
    private val groupLabel: String
        get() = requireArguments().getString(ARG_GROUP_LABEL).orEmpty()

    private var coverPath by mutableStateOf<String?>(null)

    private val selectImage = registerForActivityResult(HandleFileContract()) { result ->
        val uri = result.uri ?: return@registerForActivityResult
        if (uri.scheme?.lowercase() in listOf("http", "https")) {
            coverPath = uri.toString()
            return@registerForActivityResult
        }
        readUri(uri) { fileDoc, inputStream ->
            try {
                var file = requireContext().externalFiles
                val suffix = if (fileDoc.name.contains(".9.png", true)) {
                    ".9.png"
                } else {
                    "." + fileDoc.name.substringAfterLast(".")
                }
                val fileName = result.uri.inputStream(requireContext()).getOrThrow().use { tmp ->
                    MD5Utils.md5Encode(tmp) + suffix
                }
                file = FileUtils.createFileIfNotExist(file, "covers", fileName)
                FileOutputStream(file).use { outputStream ->
                    inputStream.copyTo(outputStream)
                }
                coverPath = file.absolutePath
            } catch (e: Exception) {
                appCtx.toastOnUi(e.localizedMessage)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        coverPath = arguments?.getString(ARG_COVER)
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    RssFolderEditContent(
                        initialName = groupLabel,
                        coverPath = coverPath,
                        onSelectImage = {
                            selectImage.launch { mode = HandleFileContract.IMAGE }
                        },
                        onRestoreCover = { coverPath = null },
                        onSave = { name ->
                            onSave?.invoke(name, coverPath)
                            dismiss()
                        },
                        onDelete = {
                            this@RssFolderEditDialog.showComposeConfirmDialog(
                                title = getString(R.string.folder_delete),
                                message = getString(R.string.sure_del),
                                positiveText = getString(R.string.yes),
                                negativeText = getString(R.string.no),
                                dangerPositive = true,
                                onPositive = {
                                    onDelete?.invoke()
                                    dismiss()
                                },
                            )
                        },
                        onCancel = { dismiss() },
                    )
                }
            }
        }
    }

    companion object {
        private const val ARG_GROUP_KEY = "groupKey"
        private const val ARG_GROUP_LABEL = "groupLabel"
        private const val ARG_COVER = "cover"
    }
}

@Composable
private fun RssFolderEditContent(
    initialName: String,
    coverPath: String?,
    onSelectImage: () -> Unit,
    onRestoreCover: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val style = rememberAppDialogStyle()
    val palette = style.toMiuixPalette()
    var name by androidx.compose.runtime.remember { mutableStateOf(initialName) }

    AppDialogFrame(
        title = stringResource(R.string.uiux_b_rss_folder_edit),
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .size(width = 90.dp, height = 120.dp)
                        .align(Alignment.CenterHorizontally)
                        .clickable { onSelectImage() },
                ) {
                    BookCoverImage(
                        path = coverPath,
                        name = name,
                        author = null,
                        sourceOrigin = null,
                        modifier = Modifier.fillMaxSize(),
                        style = CoverImageView.CoverStyle.DETAIL,
                        loadOnlyWifi = false,
                        preferThumb = false,
                        allowNameOverlay = true,
                        fillBounds = true,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.group_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(style.actionRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = style.primaryText,
                        unfocusedTextColor = style.primaryText,
                        focusedContainerColor = style.fieldSurface,
                        unfocusedContainerColor = style.fieldSurface,
                        cursorColor = style.accent,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedLabelColor = style.accent,
                        unfocusedLabelColor = style.secondaryText,
                    ),
                    textStyle = LocalTextStyle.current.copy(
                        color = style.primaryText,
                        fontFamily = style.bodyFontFamily,
                    ),
                )
                if (!coverPath.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.restore_default),
                        color = style.accent,
                        fontFamily = style.bodyFontFamily,
                        modifier = Modifier
                            .clickable { onRestoreCover() }
                            .background(Color.Transparent),
                    )
                }
            }
        },
        actions = {
            LegadoMiuixActionButton(
                text = stringResource(R.string.folder_delete),
                palette = palette,
                onClick = onDelete,
                cornerRadius = style.actionRadius,
            )
            LegadoMiuixActionButton(
                text = stringResource(R.string.cancel),
                palette = palette,
                onClick = onCancel,
                cornerRadius = style.actionRadius,
            )
            LegadoMiuixActionButton(
                text = stringResource(R.string.ok),
                palette = palette,
                onClick = { if (name.isNotBlank()) onSave(name.trim()) },
                primary = true,
                cornerRadius = style.actionRadius,
            )
        },
    )
}

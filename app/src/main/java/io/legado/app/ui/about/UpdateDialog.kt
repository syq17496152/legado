package io.legado.app.ui.about

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.constant.IntentAction
import io.legado.app.help.update.AppUpdate
import io.legado.app.lib.theme.uiTypeface
import io.legado.app.model.Download
import io.legado.app.service.DownloadScene
import io.legado.app.service.DownloadService
import io.legado.app.service.DownloadState
import io.legado.app.service.DownloadStatus
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.startService
import io.legado.app.utils.toastOnUi
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class UpdateDialog() : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Confirm

    constructor(updateInfo: AppUpdate.UpdateInfo) : this() {
        arguments = Bundle().apply {
            putString("newVersion", updateInfo.tagName)
            putString("updateBody", updateInfo.updateLog)
            putString("url", updateInfo.downloadUrl)
            putString("name", updateInfo.fileName)
            putLong("assetSize", updateInfo.assetSize)
            putLong("publishDate", updateInfo.publishDate)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val style = rememberAppDialogStyle()
                val title = arguments?.getString("newVersion").orEmpty()
                val updateBody = arguments?.getString("updateBody")
                val url = arguments?.getString("url")
                val name = arguments?.getString("name")
                // R21.2：更新包的下载进度直接在本弹层可见（关掉弹层后由通知与下载管理页接力）
                val tasks by DownloadState.tasks.collectAsState()
                val updateTask = url?.let { downloadUrl ->
                    tasks.values
                        .filter { it.url == downloadUrl && it.scene == DownloadScene.APP_UPDATE }
                        .maxByOrNull { it.id }
                }
                val progressLine = updateTask
                    ?.takeIf { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.WAITING }
                    ?.let {
                        val speed = if (it.speed > 0) " ｜ " + ConvertUtils.formatFileSize(it.speed) + "/s" else ""
                        stringResource(R.string.app_update_downloading, it.progress) + speed
                    }
                // 显示包大小与发布日期 (sync-upstream-optimizations-20260816 R3)
                val assetInfo = buildString {
                    val assetSize = arguments?.getLong("assetSize") ?: 0L
                    if (assetSize > 0) append(ConvertUtils.formatFileSize(assetSize))
                    val publishDate = arguments?.getLong("publishDate") ?: 0L
                    if (publishDate > 0) {
                        if (isNotEmpty()) append(" ｜ ")
                        append(
                            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(publishDate))
                        )
                    }
                }.takeIf { it.isNotEmpty() }

                if (updateBody == null) {
                    toastOnUi("没有数据")
                    dismissAllowingStateLoss()
                    return@setContent
                }

                // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
                // ⚠ 早退（上方 `return@setContent`）必须留在 setContent 本层：`LegadoTheme` 是非内联
                //   `@Composable` lambda，把早退移入其内会被 Kotlin 判 `'return' is prohibited here`
                LegadoTheme {
                    val context = LocalContext.current
                    val markwon = Markwon.builder(context)
                        .usePlugin(GlideImagesPlugin.create(context))
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(context))
                        .build()

                    CompositionLocalProvider(
                        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = style.bodyFontFamily)
                    ) {
                        AppDialogFrame(
                            title = title,
                            message = listOfNotNull(assetInfo, progressLine)
                                .joinToString(" ｜ ")
                                .takeIf { it.isNotEmpty() },
                            content = {
                                AndroidView(
                                    modifier = Modifier.fillMaxWidth(),
                                    factory = { ctx ->
                                        TextView(ctx).apply {
                                            setTextColor(style.primaryText.toArgb())
                                            typeface = ctx.uiTypeface()
                                            setTextIsSelectable(true)
                                            val pad = (12 * ctx.resources.displayMetrics.density).toInt()
                                            setPadding(pad, pad, pad, pad)
                                        }
                                    },
                                    update = { textView ->
                                        markwon.setMarkdown(textView, updateBody)
                                    }
                                )
                            },
                            actions = {
                                val palette = style.toMiuixPalette()
                                val task = updateTask
                                if (task == null) {
                                    LegadoMiuixActionButton(
                                        text = stringResource(R.string.cancel),
                                        palette = palette,
                                        onClick = { dismissAllowingStateLoss() },
                                        cornerRadius = style.actionRadius
                                    )
                                    LegadoMiuixActionButton(
                                        text = stringResource(R.string.action_download),
                                        palette = palette,
                                        onClick = {
                                            if (url != null && name != null) {
                                                Download.start(
                                                    requireContext(), url, name,
                                                    scene = DownloadScene.APP_UPDATE
                                                )
                                                toastOnUi(R.string.download_start)
                                            }
                                        },
                                        primary = true,
                                        cornerRadius = style.actionRadius
                                    )
                                } else when (task.status) {
                                    // 已下完：直接进安装器（走 Service 的既有 open 链路，不另造安装实现）
                                    DownloadStatus.COMPLETED -> {
                                        LegadoMiuixActionButton(
                                            text = stringResource(R.string.close),
                                            palette = palette,
                                            onClick = { dismissAllowingStateLoss() },
                                            cornerRadius = style.actionRadius
                                        )
                                        LegadoMiuixActionButton(
                                            text = stringResource(R.string.app_update_install),
                                            palette = palette,
                                            onClick = {
                                                requireContext().startService<DownloadService> {
                                                    action = IntentAction.play
                                                    putExtra("downloadId", task.id)
                                                }
                                            },
                                            primary = true,
                                            cornerRadius = style.actionRadius
                                        )
                                    }
                                    // 失败：给重试（错误原因在通知与下载管理页可查看）
                                    DownloadStatus.FAILED -> {
                                        LegadoMiuixActionButton(
                                            text = stringResource(R.string.close),
                                            palette = palette,
                                            onClick = { dismissAllowingStateLoss() },
                                            cornerRadius = style.actionRadius
                                        )
                                        LegadoMiuixActionButton(
                                            text = stringResource(R.string.retry),
                                            palette = palette,
                                            onClick = {
                                                if (url != null && name != null) {
                                                    Download.start(
                                                        requireContext(), url, name,
                                                        scene = DownloadScene.APP_UPDATE
                                                    )
                                                }
                                            },
                                            primary = true,
                                            cornerRadius = style.actionRadius
                                        )
                                    }
                                    // 进行中/排队/暂停：可取消
                                    else -> {
                                        LegadoMiuixActionButton(
                                            text = stringResource(R.string.cancel),
                                            palette = palette,
                                            onClick = {
                                                requireContext().startService<DownloadService> {
                                                    action = IntentAction.stop
                                                    putExtra("downloadId", task.id)
                                                }
                                            },
                                            cornerRadius = style.actionRadius
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

}

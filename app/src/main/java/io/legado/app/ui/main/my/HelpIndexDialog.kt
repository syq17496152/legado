package io.legado.app.ui.main.my

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.utils.showHelp

/** 帮助目录条目：title 为展示标题；fileName 对应 assets/web/help/md/{fileName}.md。 */
internal data class HelpIndexEntry(val title: String, val fileName: String)

/**
 * 22 篇帮助目录（AD-15 / 6.4a）。
 * 与 `assets/web/help/md/` 下 22 个 md 一一对应；HelpIndexDialogTest 校验数量与文件存在性。
 * 只做「目录」，不搬动 30+ 处上下文内嵌入口、不改 md 内容（内容维护在 WS-F/6.4b）。
 */
internal val helpIndexEntries: List<HelpIndexEntry> = listOf(
    HelpIndexEntry("应用总览", "appHelp"),
    HelpIndexEntry("自动任务", "autoTaskHelp"),
    HelpIndexEntry("调试工具", "debugHelp"),
    HelpIndexEntry("字典规则", "dictRuleHelp"),
    HelpIndexEntry("扩展内容类型", "ExtensionContentType"),
    HelpIndexEntry("HTTP 朗读", "httpTTSHelp"),
    HelpIndexEntry("JS 语法", "jsHelp"),
    HelpIndexEntry("段落规则", "paragraphRuleHelp"),
    HelpIndexEntry("阅读菜单自定义按钮", "readMenuCustomButtonHelp"),
    HelpIndexEntry("阅读菜单", "readMenuHelp"),
    HelpIndexEntry("正则", "regexHelp"),
    HelpIndexEntry("替换规则", "replaceRuleHelp"),
    HelpIndexEntry("订阅源规则", "rssRuleHelp"),
    HelpIndexEntry("书源规则", "ruleHelp"),
    HelpIndexEntry("书源说明", "SourceMBookHelp"),
    HelpIndexEntry("订阅源说明", "SourceMRssHelp"),
    HelpIndexEntry("规则回收站", "SourceRecycleBinHelp"),
    HelpIndexEntry("TXT 目录规则", "txtTocRuleHelp"),
    HelpIndexEntry("WebDAV 书籍", "webDavBookHelp"),
    HelpIndexEntry("WebDAV 备份", "webDavHelp"),
    HelpIndexEntry("Web 服务与 MCP", "webMcpHelp"),
    HelpIndexEntry("XPath", "xpathHelp")
)

/**
 * 帮助索引弹框（AD-15）：我的页问号按钮打开，列 22 篇帮助；点项 dismiss 后由宿主持久化 `showHelp`。
 * 用 Activity 扩展（而非 DialogFragment 自身 FragmentManager）打开文档，规避事务嵌套异常。
 */
class HelpIndexDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Form

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // G-37/K1：弹窗内容必须在应用主题作用域内
                LegadoTheme {
                    val style = rememberAppDialogStyle()
                    CompositionLocalProvider(
                        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = style.bodyFontFamily)
                    ) {
                        HelpIndexContent(style = style)
                    }
                }
            }
        }
    }

    @Composable
    private fun HelpIndexContent(style: AppDialogStyle) {
        val palette = style.toMiuixPalette()
        AppDialogFrame(
            title = stringResource(R.string.uiux_a_help_index_title),
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    helpIndexEntries.forEach { entry ->
                        Text(
                            text = entry.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val fileName = entry.fileName
                                    dismissAllowingStateLoss()
                                    (activity as? AppCompatActivity)?.showHelp(fileName)
                                }
                                .padding(horizontal = 4.dp, vertical = 11.dp)
                        )
                    }
                }
            },
            actions = {
                LegadoMiuixActionButton(
                    text = stringResource(R.string.cancel),
                    palette = palette,
                    onClick = { dismissAllowingStateLoss() },
                    cornerRadius = style.actionRadius
                )
            }
        )
    }

    companion object {
        fun show(fragment: Fragment) {
            HelpIndexDialog().show(fragment.parentFragmentManager, "HelpIndexDialog")
        }
    }
}

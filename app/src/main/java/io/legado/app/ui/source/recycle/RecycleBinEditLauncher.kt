package io.legado.app.ui.source.recycle

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.model.jsSource.isJsRssSource
import io.legado.app.model.jsSource.isJsSource
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.source.edit.JsSourceEditActivity
import io.legado.app.ui.rss.source.edit.RssJsSourceEditActivity
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 回收站「编辑」入口分流。
 *
 * - 声明式书源/订阅源：把 `recycleBinId` 传给编辑页，由编辑页临时载入（不写库）；
 *   编辑页保存（含调试/登录/搜索触发的保存）成功后删除回收项 = 保存即还原。
 * - JS 源：编辑页依赖主表按 URL 重定向到脚本编排页，故先确认、以覆盖语义还原，再进编排页。
 */
internal object RecycleBinEditLauncher {

    fun open(activity: AppCompatActivity, item: RecycleBinDisplayItem) {
        when (item.type) {
            SourceRecycleBinHelp.TYPE_BOOK_SOURCE -> openBookSource(activity, item.id)
            SourceRecycleBinHelp.TYPE_RSS_SOURCE -> openRssSource(activity, item.id)
        }
    }

    private fun openBookSource(activity: AppCompatActivity, id: Long) {
        activity.lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) {
                SourceRecycleBinHelp.bookSourceFromBin(id)
            }
            if (source == null) {
                // 条目已被还原/彻底删除，或 payload 损坏 ⇒ 明确提示，不进入空白编辑态
                activity.toastOnUi(R.string.recycle_bin_edit_missing)
                return@launch
            }
            if (source.isJsSource()) {
                activity.confirmRestoreForJs(R.string.recycle_bin_edit_js_need_restore) {
                    activity.lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            SourceRecycleBinHelp.getBinItem(id)?.let {
                                SourceRecycleBinHelp.restore(
                                    it,
                                    SourceRecycleBinHelp.RestoreMode.OVERWRITE
                                )
                            }
                        }
                        activity.startActivity<JsSourceEditActivity> {
                            putExtra("sourceUrl", source.bookSourceUrl)
                        }
                    }
                }
            } else {
                activity.startActivity<BookSourceEditActivity> {
                    putExtra("recycleBinId", id)
                }
            }
        }
    }

    private fun openRssSource(activity: AppCompatActivity, id: Long) {
        activity.lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) {
                SourceRecycleBinHelp.rssSourceFromBin(id)
            }
            if (source == null) {
                activity.toastOnUi(R.string.recycle_bin_edit_missing)
                return@launch
            }
            if (source.isJsRssSource()) {
                activity.confirmRestoreForJs(R.string.recycle_bin_edit_js_need_restore) {
                    activity.lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            SourceRecycleBinHelp.getBinItem(id)?.let {
                                SourceRecycleBinHelp.restore(
                                    it,
                                    SourceRecycleBinHelp.RestoreMode.OVERWRITE
                                )
                            }
                        }
                        activity.startActivity<RssJsSourceEditActivity> {
                            putExtra("sourceUrl", source.sourceUrl)
                        }
                    }
                }
            } else {
                activity.startActivity<RssSourceEditActivity> {
                    putExtra("recycleBinId", id)
                }
            }
        }
    }

    private fun AppCompatActivity.confirmRestoreForJs(messageRes: Int, onConfirm: () -> Unit) {
        // R10.3：原生 AlertDialog → Compose 弹层（全站弹层同一套圆角/阴影/动效）
        showComposeConfirmDialog(
            title = getString(R.string.recycle_bin_edit),
            message = getString(messageRes),
            positiveText = getString(R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = onConfirm
        )
    }
}

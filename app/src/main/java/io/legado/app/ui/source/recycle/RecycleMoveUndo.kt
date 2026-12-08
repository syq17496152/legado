package io.legado.app.ui.source.recycle

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import io.legado.app.R
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「移入回收站」后的撤销提示：Snackbar + 撤销动作。
 *
 * 移入在 ViewModel 协程内异步落库，撤销点击可能早于入库完成 ⇒ 内部带短暂重试（最多 ~2s）。
 * 宿主不支持 Snackbar（无合适根 View）时降级为 Toast。
 */
internal fun AppCompatActivity.showRecycleMoveUndo(
    rootView: View,
    type: String,
    keys: List<String>,
    count: Int
) {
    val message = getString(R.string.recycle_bin_moved_count, count)
    if (keys.isEmpty()) {
        toastOnUi(message)
        return
    }
    try {
        Snackbar.make(rootView, message, Snackbar.LENGTH_LONG)
            .setAction(getString(R.string.recycle_bin_undo)) {
                lifecycleScope.launch {
                    var restored = 0
                    repeat(6) {
                        restored = withContext(Dispatchers.IO) {
                            SourceRecycleBinHelp.restoreByKeys(type, keys)
                        }
                        if (restored > 0) {
                            toastOnUi(getString(R.string.recycle_bin_undo_done_count, restored))
                            return@launch
                        }
                        delay(350)
                    }
                    toastOnUi(getString(R.string.recycle_bin_undo_failed))
                }
            }
            .show()
    } catch (_: Throwable) {
        toastOnUi(message)
    }
}

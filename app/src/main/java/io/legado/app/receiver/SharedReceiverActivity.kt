package io.legado.app.receiver

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import io.legado.app.help.share.ShareImportParser
import io.legado.app.help.share.SharedImport
import io.legado.app.ui.association.AddToBookshelfDialog
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.association.ImportRssSourceDialog
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import splitties.init.appCtx

class SharedReceiverActivity : AppCompatActivity() {

    private val receivingType = "text/plain"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // R28.4/R28.7：收到可导入的分享载荷时保持本页存活至弹层关闭（finishOnDismiss），其余沿用既有行为立即收尾
        if (!initIntent()) finish()
    }

    /** @return true = 已弹出导入弹层（由 finishOnDismiss 收尾），false = 已转交其它页面/无需停留 */
    private fun initIntent(): Boolean = when {
        intent.action == Intent.ACTION_SEND && intent.type == receivingType -> {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { dispose(it) } ?: false
        }
        intent.action == Intent.ACTION_PROCESS_TEXT && intent.type == receivingType -> {
            intent.getStringExtra(Intent.EXTRA_PROCESS_TEXT)?.let { dispose(it) } ?: false
        }
        intent.getStringExtra("action") == "readAloud" -> {
            MediaButtonReceiver.readAloud(appCtx, false)
            false
        }
        else -> false
    }

    private fun dispose(text: String): Boolean {
        if (text.isBlank()) {
            return false
        }
        // R28.4 统一识别：书源 / 订阅源 / 书籍串 / 深链走对应导入流程，其余回退既有 多链接→主界面 / 文本→搜索
        when (val shared = ShareImportParser.parse(text)) {
            is SharedImport.BookSources -> {
                showDialogFragment(ImportBookSourceDialog(shared.json, true))
                return true
            }
            is SharedImport.RssSources -> {
                showDialogFragment(ImportRssSourceDialog(shared.json, true))
                return true
            }
            is SharedImport.Book -> {
                showDialogFragment(AddToBookshelfDialog(shared.bookUrl, true))
                return true
            }
            is SharedImport.Link -> if (shared.url.startsWith("legado://", ignoreCase = true) ||
                shared.url.startsWith("yuedu://", ignoreCase = true)
            ) {
                startActivity<OnLineImportActivity> {
                    data = android.net.Uri.parse(shared.url)
                }
                return false
            }
            is SharedImport.Unknown -> Unit
        }
        val urls = text.split("\\s".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        val result = StringBuilder()
        for (url in urls) {
            if (url.matches("http.+".toRegex()))
                result.append("\n").append(url.trim { it <= ' ' })
        }
        if (result.length > 1) {
            startActivity<MainActivity>()
        } else {
            SearchActivity.start(this, text)
        }
        return false
    }
}

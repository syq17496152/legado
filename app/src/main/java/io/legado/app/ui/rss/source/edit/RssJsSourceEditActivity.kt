package io.legado.app.ui.rss.source.edit

import android.app.Activity
import android.os.Bundle
import androidx.activity.result.ActivityResult
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.AppLog
import io.legado.app.model.jsSource.RssJsSourceUpsert
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.code.CodeEditSessionStore
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * JS 单文件订阅源的**编排页**（js-rss-source AD-08）。
 *
 * 与 [io.legado.app.ui.book.source.edit.JsSourceEditActivity] 同构但更薄：
 * 只做「读脚本 → 统一编辑器 → 保存回 `rssSources.mainJs`」一段编排；
 * 调试走订阅源管理页既有 [io.legado.app.ui.rss.source.debug.RssSourceDebugActivity]。
 *
 * 正文出入走 [CodeEditSessionStore] 会话通道（零 Binder），避免大脚本
 * `TransactionTooLargeException`。
 */
class RssJsSourceEditActivity : BaseActivity<ViewBinding>(imageBg = false) {

    private companion object {
        const val TEMPLATE_ASSET = "rss_js_source_template.js"
        const val STATE_OPENED_SOURCE_URL = "openedSourceUrl"
        const val STATE_EDIT_SESSION_ID = "editSessionId"
    }

    override val binding: ViewBinding by lazy { composeShell(this) }

    private var openedSourceUrl: String? = null
    private var editSessionId: String? = null
    private var editorOpening = false

    private val editorResult = registerForActivityResult(
        StartActivityContract(CodeEditActivity::class.java)
    ) { result -> onEditorResult(result) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.attachComposeContent {
            LegadoTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
        openedSourceUrl = savedInstanceState?.getString(STATE_OPENED_SOURCE_URL)
            ?: intent.getStringExtra("sourceUrl")
        editSessionId = savedInstanceState?.getString(STATE_EDIT_SESSION_ID)
        lifecycleScope.launch {
            // 进程被杀留下的陈旧会话兜底清理（当次会话文件都是新的，不受影响）
            withContext(Dispatchers.IO) { CodeEditSessionStore.app.cleanupStale() }
            val text = withContext(Dispatchers.IO) {
                editSessionId?.let(CodeEditSessionStore.app::read)
                    ?: openedSourceUrl?.let { RssSourceKernel.source(it)?.mainJs }
                    ?: assets.open(TEMPLATE_ASSET).bufferedReader().use { it.readText() }
            }
            openEditor(text)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_OPENED_SOURCE_URL, openedSourceUrl)
        outState.putString(STATE_EDIT_SESSION_ID, editSessionId)
    }

    override fun onDestroy() {
        // 流程结束才清理会话（进程重建时 editSessionId 仍需可用）
        if (isFinishing) {
            editSessionId?.let(CodeEditSessionStore.app::delete)
        }
        super.onDestroy()
    }

    private fun openEditor(text: String) {
        if (editorOpening || isFinishing) return
        editorOpening = true
        lifecycleScope.launch {
            try {
                val sessionId = withContext(Dispatchers.IO) {
                    editSessionId?.also { CodeEditSessionStore.app.write(it, text) }
                        ?: CodeEditSessionStore.app.create(text)
                }
                editSessionId = sessionId
                if (isFinishing) return@launch
                editorResult.launch {
                    putExtra(CodeEditSessionStore.ExtraSessionId, sessionId)
                    putExtra(
                        "title",
                        getString(
                            if (openedSourceUrl == null) R.string.js_source_new
                            else R.string.js_source_edit
                        )
                    )
                    putExtra("languageName", "source.js")
                    putExtra(CodeEditActivity.EXTRA_RETURN_UNCHANGED_TEXT, true)
                    // 新建源退出时先确认再走保存（避免误触退出丢掉刚写的脚本）
                    putExtra(CodeEditActivity.EXTRA_CONFIRM_SAVE_ON_EXIT, openedSourceUrl == null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.put("JS 订阅源编辑器打开失败", e)
                toastOnUi(e.localizedMessage)
                finish()
            }
        }
    }

    private fun onEditorResult(result: ActivityResult) {
        val data = result.data
        val returnedSessionId = data?.getStringExtra(CodeEditSessionStore.ExtraSessionId)
        val legacyText = data?.getStringExtra("text")
        if (result.resultCode != Activity.RESULT_OK ||
            returnedSessionId == null && legacyText == null
        ) {
            // 用户放弃编辑（无改动或明确不保存）⇒ 不落库
            finish()
            return
        }
        returnedSessionId?.let { editSessionId = it }
        lifecycleScope.launch {
            val text = try {
                legacyText ?: withContext(Dispatchers.IO) {
                    returnedSessionId?.let(CodeEditSessionStore.app::read)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.put("JS 订阅源会话读取失败", e)
                toastOnUi(e.localizedMessage)
                null
            }
            if (text.isNullOrBlank()) {
                finish()
                return@launch
            }
            kotlin.runCatching {
                withContext(Dispatchers.IO) { RssJsSourceUpsert.save(text, openedSourceUrl) }
            }.onSuccess {
                toastOnUi(R.string.save_success)
                finish()
            }.onFailure {
                toastOnUi(it.localizedMessage)
                finish()
            }
        }
    }
}

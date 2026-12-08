package io.legado.app.model

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.model.jsSource.JsSourceFunctionProbe
import io.legado.app.model.jsSource.isJsSource
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.isTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.String
import kotlin.coroutines.coroutineContext
import kotlin.onFailure

object SourceCallBack {
    const val CLICK_AUTHOR = "clickAuthor"
    const val LONG_CLICK_AUTHOR = "longClickAuthor"
    const val CLICK_BOOK_NAME = "clickBookName"
    const val LONG_CLICK_BOOK_NAME = "longClickBookName"
    const val CLICK_CUSTOM_BUTTON = "clickCustomButton"
    const val LONG_CLICK_CUSTOM_BUTTON = "longClickCustomButton"
    const val CLICK_SHARE_BOOK = "clickShareBook"
    const val CLICK_CLEAR_CACHE = "clickClearCache"
    const val CLICK_COPY_BOOK_URL = "clickCopyBookUrl"
    const val CLICK_COPY_TOC_URL = "clickCopyTocUrl"
    const val CLICK_COPY_PLAY_URL = "clickCopyPlayUrl"
    const val CLICK_BOOK_LABEL = "clickBookLabel"
    const val LONG_CLICK_BOOK_LABEL = "longClickBookLabel"

    const val ADD_BOOK_SHELF = "addBookShelf"
    const val DEL_BOOK_SHELF = "delBookShelf"
    const val SAVE_READ = "saveRead"
    const val START_READ = "startRead"
    const val END_READ = "endRead"
    const val START_SHELF_REFRESH = "startShelfRefresh"
    const val END_SHELF_REFRESH = "endShelfRefresh"

    /**
     * JS 单文件书源的事件回调契约（js-rss-source AD-10）：
     * `onEvent(event, book, chapter, result)`；返回 `"true"` 表示脚本已接管。
     */
    private suspend fun invokeJsEvent(
        source: BookSource,
        event: String,
        book: Book?,
        chapter: BookChapter?,
        result: String?,
    ): Boolean {
        val handled = JsSourceEngine(source, coroutineContext).callFunctionIfExists(
            "onEvent",
            listOf(
                "event" to event,
                "book" to book,
                "chapter" to chapter,
                "result" to result,
            ),
        )
        return handled == "true"
    }

    /** JS 源是否具备事件回调能力：`eventListener` 开启且脚本顶层实现了 `onEvent`。 */
    private fun BookSource.canHandleJsEvent(): Boolean =
        isJsSource() && eventListener && JsSourceFunctionProbe.hasFunction(this, "onEvent")

    /**
     * 声明式源（`callBackJs`）本次事件应执行的脚本；`null` = 不执行。
     *
     * 契约（纯函数，JVM 可测）：`eventListener` 关闭即视为用户禁用该源的全部事件回调，
     * 规则为空/缺失同样不执行。此前 `callBackSource` 漏了 `eventListener` 判断
     * （书架刷新事件仍会执行已禁用的脚本），与 `callBackBook` 行为不一致。
     */
    internal fun legacyCallbackJs(eventListener: Boolean, callBackJs: String?): String? =
        callBackJs?.takeIf { eventListener && it.isNotEmpty() }

    fun callBackBtn(
        activity: AppCompatActivity,
        event: String,
        source: BookSource?,
        book: Book,
        chapter: BookChapter?,
        bookType: Int = 0,
        result: String? = null,
        noCall: (() -> Unit)? = null
    ) {
        if (source == null) {
            noCall?.invoke()
            return
        }
        if (source.canHandleJsEvent()) {
            activity.lifecycleScope.launch(IO) {
                kotlin.runCatching {
                    if (!invokeJsEvent(source, event, book, chapter, result)) {
                        withContext(Dispatchers.Main) { noCall?.invoke() }
                    }
                }.onFailure {
                    AppLog.put(
                        "${source.bookSourceName}\nJS源执行回调事件${event}出错\n${it.localizedMessage}",
                        it,
                        true
                    )
                }
            }
            return
        }
        if (!source.eventListener) {
            noCall?.invoke()
            return
        }
        val jsStr = legacyCallbackJs(source.eventListener, source.getContentRule().callBackJs)
        if (jsStr == null) {
            noCall?.invoke()
            return
        }
        activity.lifecycleScope.launch(IO) {
            val java = SourceLoginJsExtensions(activity, source,  bookType)
            kotlin.runCatching {
                val result = runScriptWithContext {
                    source.evalJS(jsStr) {
                        put("event", event)
                        put("java", java)
                        put("result", result)
                        put("book", book)
                        put("chapter", chapter)
                    }.toString()
                }
                if (!result.isTrue()) {
                    withContext(Dispatchers.Main) {
                        noCall?.invoke()
                    }
                }
            }.onFailure {
                AppLog.put("${source.bookSourceName}\n书源执行回调事件${event}出错\n${it.localizedMessage}", it, true)
            }
        }
    }

    fun callBackBook(
        event: String,
        source: BookSource?,
        book: Book?,
        chapter: BookChapter? = null,
        result: String? = null
    ) {
        if (source == null || book == null) return
        if (source.canHandleJsEvent()) {
            Coroutine.async {
                withTimeout(60000L) { invokeJsEvent(source, event, book, chapter, result) }
            }.onError {
                AppLog.put(
                    "${source.bookSourceName}\nJS源执行回调事件${event}出错\n${it.localizedMessage}",
                    it,
                    true
                )
            }
            return
        }
        if (!source.eventListener) return
        val jsStr = legacyCallbackJs(source.eventListener, source.getContentRule().callBackJs) ?: return
        Coroutine.async {
            withTimeout(60000L) {
                runScriptWithContext(coroutineContext) {
                    source.evalJS(jsStr) {
                        put("event", event)
                        put("result", result)
                        put("book", book)
                        put("chapter", chapter)
                    }
                }
            }
        }.onError {
            AppLog.put("${source.bookSourceName}\n书源执行回调事件${event}出错\n${it.localizedMessage}", it, true)
        }
    }

    fun callBackSource(scope: CoroutineScope, event: String, source: BookSource) {
        if (source.canHandleJsEvent()) {
            scope.launch(IO) {
                kotlin.runCatching {
                    withTimeout(30000L) { invokeJsEvent(source, event, null, null, null) }
                }.onFailure {
                    AppLog.put(
                        "${source.bookSourceName}\nJS源执行回调事件${event}出错\n${it.localizedMessage}",
                        it,
                        true
                    )
                }
            }
            return
        }
        // 与 callBackBook / callBackBtn 同口径：eventListener 关闭即不执行声明式回调
        val jsStr = legacyCallbackJs(source.eventListener, source.getContentRule().callBackJs) ?: return
        scope.launch(IO) {
            kotlin.runCatching {
                withTimeout(30000L) {
                    runScriptWithContext {
                        source.evalJS(jsStr) {
                            put("event", event)
                            put("result", null)
                            put("book", null)
                            put("chapter", null)
                        }
                    }
                }
            }.onFailure {
                AppLog.put("${source.bookSourceName}\n书源执行回调事件${event}出错\n${it.localizedMessage}", it, true)
            }
        }
    }

}
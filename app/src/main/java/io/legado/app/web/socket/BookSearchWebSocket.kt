package io.legado.app.web.socket

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.config.AppConfig
import io.legado.app.model.webBook.SearchModel
import io.legado.app.ui.book.search.SearchScope
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJson
import io.legado.app.web.TokenManager
import io.legado.app.web.WebAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.io.IOException

class BookSearchWebSocket(private val handshake: NanoHTTPD.IHTTPSession) :
    NanoWSD.WebSocket(handshake),
    CoroutineScope by MainScope(),
    SearchModel.CallBack {

    private val normalClosure = NanoWSD.WebSocketFrame.CloseCode.NormalClosure
    private val searchModel = SearchModel(this, this)

    private val SEARCH_FINISH = "Search finish"

    /** T1-20：最后一次收到 pong 的时间戳，供半死连接看门狗判定。 */
    @Volatile
    private var lastPongAt = System.currentTimeMillis()

    override fun onOpen() {
        // 握手鉴权（一期 1.3.2 / REQ-1-109）：令牌由握手 query 参数 `token` 传入；
        // 缺失 / 非法一律关闭连接，不得进入搜索流程。
        if (WebAuth.verifyWs(handshake.parameters["token"]?.firstOrNull()) == TokenManager.Level.NONE) {
            close(NanoWSD.WebSocketFrame.CloseCode.ProtocolError, "unauthorized", false)
            return
        }
        lastPongAt = System.currentTimeMillis()
        launch(IO) {
            kotlin.runCatching {
                // T1-20：首帧心跳延后一个完整周期（修复前 onOpen 立即 ping，与握手/首条消息抢同一时间窗）
                delay(WsHeartbeatPolicy.PING_INTERVAL_MS)
                while (isOpen) {
                    ping("ping".toByteArray())
                    if (!WsHeartbeatPolicy.isAlive(lastPongAt, System.currentTimeMillis())) {
                        // 连续 2 个心跳周期没有 pong ⇒ 判定为半死连接，主动释放
                        close(NanoWSD.WebSocketFrame.CloseCode.GoingAway, "心跳超时", false)
                        break
                    }
                    delay(WsHeartbeatPolicy.PING_INTERVAL_MS)
                }
            }
        }
    }

    override fun onClose(
        code: NanoWSD.WebSocketFrame.CloseCode,
        reason: String,
        initiatedByRemote: Boolean
    ) {
        cancel()
        searchModel.close()
    }

    override fun onMessage(message: NanoWSD.WebSocketFrame) {
        launch(IO) {
            kotlin.runCatching {
                if (!message.textPayload.isJson()) {
                    send("数据必须为Json格式")
                    close(normalClosure, SEARCH_FINISH, false)
                    return@launch
                }
                val searchMap =
                    GSON.fromJsonObject<Map<String, String>>(message.textPayload).getOrNull()
                if (searchMap != null) {
                    val key = searchMap["key"]
                    if (key.isNullOrBlank()) {
                        send(appCtx.getString(R.string.cannot_empty))
                        close(normalClosure, SEARCH_FINISH, false)
                        return@launch
                    }
                    searchModel.search(System.currentTimeMillis(), key)
                }
            }
        }
    }

    override fun onPong(pong: NanoWSD.WebSocketFrame) {
        lastPongAt = System.currentTimeMillis()
    }

    override fun onException(exception: IOException) {

    }

    override fun getSearchScope(): SearchScope = SearchScope(AppConfig.searchScope)

    override fun onSearchStart() {

    }

    override fun onSearchSuccess(searchBooks: List<SearchBook>) {
        send(GSON.toJson(searchBooks))
    }

    override fun onSearchFinish(isEmpty: Boolean, hasMore: Boolean) = close(normalClosure, SEARCH_FINISH, false)

    override fun onSearchCancel(exception: Throwable?) = close(normalClosure, exception?.toString() ?: SEARCH_FINISH, false)

}

package io.legado.app.web.socket


import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.model.Debug
import io.legado.app.utils.*
import io.legado.app.web.TokenManager
import io.legado.app.web.WebAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers.IO
import splitties.init.appCtx

import java.io.IOException

/**
 * web端书源调试
 */
class BookSourceDebugWebSocket(private val handshake: NanoHTTPD.IHTTPSession) :
    NanoWSD.WebSocket(handshake),
    CoroutineScope by MainScope(),
    Debug.Callback {

    private val notPrintState = arrayOf(10, 20, 30, 40)

    /** T1-20：最后一次收到 pong 的时间戳，供半死连接看门狗判定。 */
    @Volatile
    private var lastPongAt = System.currentTimeMillis()

    override fun onOpen() {
        // 握手鉴权（一期 1.3.2 / REQ-1-109）：令牌由握手 query 参数 `token` 传入；
        // 缺失 / 非法一律关闭连接，不得进入调试流程（否则任何同网设备可远程驱动 App 调试）。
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
        // T1-20：只结束自己持有的调试会话，避免关闭一条连接把另一条连接的调试一起清掉
        Debug.cancelDebugIfOwner(this)
    }

    override fun onMessage(message: NanoWSD.WebSocketFrame) {
        launch(IO) {
            kotlin.runCatching {
                if (!message.textPayload.isJson()) {
                    send("数据必须为Json格式")
                    close(NanoWSD.WebSocketFrame.CloseCode.NormalClosure, "调试结束", false)
                    return@launch
                }
                val debugBean =
                    GSON.fromJsonObject<Map<String, String>>(message.textPayload).getOrNull()
                if (debugBean != null) {
                    val tag = debugBean["tag"]
                    val key = debugBean["key"]
                    if (tag.isNullOrBlank() || key.isNullOrBlank()) {
                        send(appCtx.getString(R.string.cannot_empty))
                        close(NanoWSD.WebSocketFrame.CloseCode.NormalClosure, "调试结束", false)
                        return@launch
                    }
                    appDb.bookSourceDao.getBookSource(tag)?.let {
                        Debug.callback = this@BookSourceDebugWebSocket
                        // owner 显式传本连接：会话归属判定依赖它，不能用 launch 的 CoroutineScope
                        Debug.startDebug(this, it, key, owner = this@BookSourceDebugWebSocket)
                    }
                } else {
                    send("数据必须为Json格式")
                    close(NanoWSD.WebSocketFrame.CloseCode.NormalClosure, "调试结束", false)
                    return@launch
                }
            }
        }
    }

    override fun onPong(pong: NanoWSD.WebSocketFrame) {
        lastPongAt = System.currentTimeMillis()
    }

    override fun onException(exception: IOException) {
        Debug.cancelDebugIfOwner(this)
        // T1-20：异常后必须显式关闭连接（修复前只清状态不关连接，服务端会留下僵尸会话）
        kotlin.runCatching {
            close(NanoWSD.WebSocketFrame.CloseCode.InternalServerError, "连接异常", false)
        }
    }

    override fun printLog(state: Int, msg: String) {
        if (state in notPrintState) {
            return
        }
        runOnIO {
            runCatching {
                send(msg)
                if (state == -1 || state == 1000) {
                    Debug.cancelDebugIfOwner(this@BookSourceDebugWebSocket)
                    close(NanoWSD.WebSocketFrame.CloseCode.NormalClosure, "调试结束", false)
                }
            }.onFailure {
                it.printOnDebug()
            }
        }
    }

}

package io.legado.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.sendToClip
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.startService
import io.legado.app.utils.stopService
import io.legado.app.utils.toastOnUi
import io.legado.app.web.HttpServer
import io.legado.app.web.McpAuditor
import io.legado.app.web.WebPortPolicy
import io.legado.app.web.WebSocketServer
import io.legado.app.web.socket.WsHeartbeatPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import splitties.init.appCtx
import splitties.systemservices.powerManager
import splitties.systemservices.wifiManager
import java.io.IOException
import java.net.BindException

class WebService : BaseService() {

    companion object {
        var isRun = false

        /**
         * 当前访问地址（含协议与端口，取自前台通知正文）。
         * **外部只读** —— 唯一写入点是 [setHostAddress]，保证与 [hostAddressFlow] 恒同源。
         */
        var hostAddress = ""
            private set

        /**
         * 地址活字牌数据源（一期 6.2 / S1）：网络变化时服务内已被动刷新地址，
         * 此处把同一值同步为 StateFlow，设置页订阅即可**免轮询**拿到最新地址。
         */
        private val _hostAddressFlow = MutableStateFlow("")
        val hostAddressFlow: StateFlow<String> = _hostAddressFlow.asStateFlow()

        /**
         * 实际监听端口（成功绑定后写入，未运行/启动中为 0）。
         *
         * R-NS-47 / R4.3：端口被占用顺延后，通知与设置页必须回显**真实**监听端口而非配置值；
         * 配置值（`AppConfig.webPort`）仍保留为「下次启动的起始端口」。
         */
        @Volatile
        var actualPort: Int = 0
            private set

        /** 地址唯一写入点：同步静态字段与 StateFlow（避免两条读路径出现分叉）。 */
        private fun setHostAddress(value: String) {
            hostAddress = value
            _hostAddressFlow.value = value
        }

        fun start(context: Context) {
            context.startService<WebService>()
        }

        fun startForeground(context: Context) {
            val intent = Intent(context, WebService::class.java)
            context.startForegroundServiceCompat(intent)
        }

        fun stop(context: Context) {
            context.stopService<WebService>()
        }

        fun serve() {
            appCtx.startService<WebService> {
                action = "serve"
            }
        }
    }

    private val useWakeLock = appCtx.getPrefBoolean(PreferKey.webServiceWakeLock, false)
    private val wakeLock: PowerManager.WakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:WebService")
            .apply {
                setReferenceCounted(false)
            }
    }
    private val wifiLock by lazy {
        @Suppress("DEPRECATION")
        wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "legado:WebService")
            ?.apply {
                setReferenceCounted(false)
            }
    }
    private var httpServer: HttpServer? = null
    private var webSocketServer: WebSocketServer? = null
    private var notificationList = mutableListOf(appCtx.getString(R.string.service_starting))
    private val networkChangedListener by lazy {
        NetworkChangedListener(this)
    }

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        if (useWakeLock) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        isRun = true
        upTile(true)
        // 一期 3.7：审计保留策略（>7 天清理）。放在服务启动时投递一次，不参与任何请求路径。
        McpAuditor.purgeExpired()
        networkChangedListener.register()
        networkChangedListener.onNetworkChanged = {
            val addressList = NetworkUtils.getLocalIPAddress()
            notificationList.clear()
            if (addressList.any()) {
                notificationList.addAll(addressList.map { address ->
                    getString(
                        R.string.http_ip,
                        address.hostAddress,
                        effectivePort()
                    )
                })
                setHostAddress(notificationList.first())
            } else {
                setHostAddress(getString(R.string.network_connection_unavailable))
                notificationList.add(hostAddress)
            }
            startForegroundNotification()
            postEvent(EventBus.WEB_SERVICE, hostAddress)
        }
    }

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.stop -> stopSelf()
            "copyHostAddress" -> sendToClip(hostAddress)
            "serve" -> if (useWakeLock) {
                wakeLock.acquire()
                wifiLock?.acquire()
            }

            else -> upWebServer()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (useWakeLock) {
            wakeLock.release()
            wifiLock?.release()
        }
        networkChangedListener.unRegister()
        isRun = false
        if (httpServer?.isAlive == true) {
            httpServer?.stop()
        }
        if (webSocketServer?.isAlive == true) {
            webSocketServer?.stop()
        }
        // 服务停止后地址即失效：清空静态字段与 StateFlow，设置页活字牌同步回落为"未运行"
        setHostAddress("")
        actualPort = 0
        postEvent(EventBus.WEB_SERVICE, "")
        upTile(false)
    }

    private fun upWebServer() {
        if (httpServer?.isAlive == true) {
            httpServer?.stop()
        }
        if (webSocketServer?.isAlive == true) {
            webSocketServer?.stop()
        }
        val addressList = NetworkUtils.getLocalIPAddress()
        if (!addressList.any()) {
            toastOnUi("web service cant start, no ip address")
            stopSelf()
            return
        }
        // R-NS-47：从配置端口起绑定；仅「端口被占用」顺延（R4.1），区间占满或其它错误立即失败（R4.2）
        val boundPort = bindHttpAndWs(getPort())
        if (boundPort == null) {
            stopSelf()
            return
        }
        actualPort = boundPort
        notificationList.clear()
        notificationList.addAll(addressList.map { address ->
            getString(
                R.string.http_ip,
                address.hostAddress,
                boundPort
            )
        })
        setHostAddress(notificationList.first())
        isRun = true
        postEvent(EventBus.WEB_SERVICE, hostAddress)
        startForegroundNotification()
    }

    /**
     * 从 [startPort] 起尝试绑定 HTTP(port) 与 WebSocket(port+1)（R-NS-47）。
     *
     * - 仅当失败原因为「端口被占用」（`AddrInUse` / WinSock 10048）才顺延到 [WebPortPolicy.nextCandidate]（R4.1）；
     * - 顺延到区间末尾仍失败 ⇒ 记日志并返回 null（R4.2，区间占满）；
     * - 非占用类错误（权限等）⇒ 立即提示并返回 null，**不顺延**（R4.1）。
     *
     * 成功时把两半 server 落到字段并返回实际端口；失败时确保已停止半成品，避免残留占位。
     */
    private fun bindHttpAndWs(startPort: Int): Int? {
        var candidate = startPort
        while (true) {
            val http = HttpServer(candidate)
            val ws = WebSocketServer(candidate + 1)
            try {
                http.start()
                // T1-20：读超时必须显著大于心跳间隔（原 30s 与心跳同值，心跳稍慢就被判定超时断开）
                ws.start(WsHeartbeatPolicy.READ_TIMEOUT_MS)
                httpServer = http
                webSocketServer = ws
                return candidate
            } catch (e: IOException) {
                // 绑定可能一半成功（HTTP 成、WS 败）：两半都清掉，避免半绑定残留继续占端口
                kotlin.runCatching { http.stop() }
                kotlin.runCatching { ws.stop() }
                if (!isAddressInUse(e)) {
                    toastOnUi(e.localizedMessage ?: "")
                    e.printOnDebug()
                    return null
                }
                val next = WebPortPolicy.nextCandidate(candidate)
                if (next == null) {
                    AppLog.putWarn(
                        "WebService: 端口区间 ${WebPortPolicy.RANGE.first}-${WebPortPolicy.RANGE.last} 已被占满" +
                            "（起始 $startPort，末次 $candidate），无法启动"
                    )
                    toastOnUi("web 服务端口区间 ${WebPortPolicy.RANGE.first}-${WebPortPolicy.RANGE.last} 已占满")
                    return null
                }
                AppLog.putWarn("WebService: 端口 $candidate 被占用，顺延到 $next")
                candidate = next
            }
        }
    }

    /** 判断绑定失败是否属于「端口被占用」（Android `EADDRINUSE` / Windows `WSAEADDRINUSE` 10048）。 */
    private fun isAddressInUse(e: IOException): Boolean {
        if (e is BindException) return true
        val msg = e.localizedMessage ?: e.message ?: return false
        return msg.contains("Address already in use", ignoreCase = true) ||
            msg.contains("EADDRINUSE", ignoreCase = true) ||
            msg.contains("10048")
    }

    /** 当前有效端口：已成功绑定取实际端口，否则回落配置端口（供通知/地址回显）。 */
    private fun effectivePort(): Int = actualPort.takeIf { it > 0 } ?: getPort()

    private fun getPort(): Int {
        return WebPortPolicy.normalize(getPrefInt(PreferKey.webPort, WebPortPolicy.DEFAULT))
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        val builder = NotificationCompat.Builder(this, AppConst.channelIdWeb)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(R.drawable.ic_web_service_noti)
            .setOngoing(true)
            .setContentTitle(getString(R.string.web_service))
            .setContentText(notificationList.joinToString("\n"))
            .setContentIntent(
                servicePendingIntent<WebService>("copyHostAddress")
            )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.cancel),
            servicePendingIntent<WebService>(IntentAction.stop)
        )
        val notification = builder.build()
        // NB-01：API 34+ 走 specialUse（Manifest 已声明），避免 Android 15 dataSync 6h 限额静默停止
        startForegroundCompat(NotificationId.WebService, notification)
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun upTile(active: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            kotlin.runCatching {
                startService<WebTileService> {
                    action = if (active) {
                        IntentAction.start
                    } else {
                        IntentAction.stop
                    }
                }
            }

        }
    }
}

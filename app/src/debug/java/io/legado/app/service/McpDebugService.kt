package io.legado.app.service

import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import io.legado.app.base.BaseService
import io.legado.app.constant.AppLog
import io.legado.app.web.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import splitties.init.appCtx

/**
 * MCP **内腿**调试服务（web-mcp-productization 二期 · tasks 5.1 / REQ-2-401）。
 *
 * **仅 debug 变体存在**（本文件位于 `src/debug/`）⇒ 开发者 AI 自查面与产品对外面
 * （1122 / 主 `WebService`）**物理隔离**（与 L3 工具同一隔离哲学，见门禁 G-24）。
 *
 * **端口 8765**（REQ-2-402）。接入：`adb reverse tcp:8765 tcp:8765` 后电脑端访问
 * `http://localhost:8765/mcp`。
 *
 * **鉴权复用主体系**：本服务复用主 `WebService` 的 `HttpServer` 实现 ⇒ 同一个
 * `ApiRegistry`（`/mcp` 已在册，`HttpServer.kt` 零改动）与同一套 `WebAuth` 第一闸
 * ⇒ 不新增鉴权分支、不新增第四端口（AD-03）。
 *
 * **已知上限（如实标注，REQ-2-406 的后续项）**：`~/.legado-mcp-token` 这类「本机固定 token
 * 落盘」尚未实现 —— 当前开发者 AI 用 App 内生成的主令牌即可连通 `localhost:8765/mcp`。
 * 升级路径：在 `WebAuth` 增加"本机回环地址 + 文件令牌"支路（需与主令牌体系一并设计，避免第二套鉴权）。
 */
class McpDebugService : BaseService() {

    private var httpServer: HttpServer? = null

    override fun onCreate() {
        super.onCreate()
        // 🔴 内腿启动**不得在主线程**（实测事故，2026-09-29）：`HttpServer(port)` 的 init 会触发
        // `ApiRouteBootstrap.install()`（175 条路由注册），叠加 `McpToolCatalog` 装配与 19 个域文件/14 个内核
        // 的首次类加载 ⇒ 主线程启动耗时越线，系统打出 `Waited long enough for: ServiceRecord{...McpDebugService}`
        // （Services ANR 前兆），且用户可感知为「App 启动后长时间卡住」。故一律投递到 IO 线程。
        lifecycleScope.launch(Dispatchers.IO) { startDebugServer() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lifecycleScope.launch(Dispatchers.IO) { startDebugServer() }
        return START_STICKY
    }

    override fun onDestroy() {
        stopDebugServer()
        super.onDestroy()
    }

    /**
     * 启动内腿服务。
     *
     * **必须 @Synchronized**（2026-12-01 真机取证）：`onCreate` 与 `onStartCommand` 都会投递
     * 一个 IO 协程进来，`isRun` 要到 `start()` 成功后才置位 ⇒ 两个协程可同时通过 `if (isRun) return`
     * 并各自 bind 同一回环端口。实测日志 1ms 内出现「已启动」+「EADDRINUSE」成对记录，
     * 属自竞争而非跨进程冲突。串行化后第二次进入直接命中 `isRun` 短路。
     */
    @Synchronized
    private fun startDebugServer() {
        if (isRun) return
        try {
            // 与主 WebService 同款实现：NanoHTTPD + ApiRegistry 查表 + WebAuth 鉴权
            // **绑定回环**（AD-03 第 1 条 / tasks 3.5）：内腿只监听 127.0.0.1
            // ⇒ 局域网/外网**物理不可达**，「来源」天然受限于本机，
            // 无需解析任何可伪造请求头（X-Forwarded-For / Host）。
            val server = HttpServer(PORT, LOOPBACK_HOST)
            server.start(SOCKET_READ_TIMEOUT_MS, false)
            httpServer = server
            isRun = true
            AppLog.putDebugWithTag(
                TAG,
                "MCP 内腿服务已启动：$listenAddress",
                level = AppLog.Level.INFO,
            )
        } catch (e: Throwable) {
            // 端口冲突（EADDRINUSE）在**同设备装有两套变体**（如正式包也在跑）或上一次实例
            // 未完全释放时属预期场景：给一行可行动提示，不打印堆栈（避免被误判为启动崩溃）。
            val bindConflict = generateSequence(e) { it.cause }.any { it is java.net.BindException }
            if (bindConflict) {
                AppLog.putDebugWithTag(
                    TAG,
                    "MCP 内腿服务 $PORT 未启动：端口被占用（检查是否有其他变体在同一设备运行）",
                    level = AppLog.Level.WARN,
                )
            } else {
                AppLog.putError("MCP 内腿服务 $PORT 启动失败", e)
            }
            isRun = false
        }
    }

    /** 停止内腿服务（与 [startDebugServer] 同锁，避免 stop/start 交错导致端口归属错乱）。 */
    @Synchronized
    private fun stopDebugServer() {
        runCatching { httpServer?.stop() }
        httpServer = null
        isRun = false
    }

    companion object {
        /** 内腿端口（REQ-2-402）。 */
        const val PORT = 8765

        /** 内腿监听地址：**回环**（物理隔离，见 AD-03）。 */
        const val LOOPBACK_HOST = "127.0.0.1"

        private const val TAG = "McpDebugService"
        private const val SOCKET_READ_TIMEOUT_MS = 10_000

        @Volatile
        var isRun = false
            private set

        /** 监听地址（供日志/调试展示，不含凭据）。 */
        val listenAddress: String get() = "http://127.0.0.1:$PORT/mcp"

        /** 幂等启动（已运行则直接返回）。 */
        fun start(context: Context = appCtx) {
            if (isRun) return
            try {
                context.startService(Intent(context, McpDebugService::class.java))
            } catch (e: Throwable) {
                AppLog.putError("MCP 内腿服务启动失败", e)
            }
        }

        /** 停止服务。 */
        fun stop(context: Context = appCtx) {
            context.stopService(Intent(context, McpDebugService::class.java))
        }
    }
}
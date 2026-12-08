package io.legado.app.help.webView

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import io.legado.app.constant.AppLog
import io.legado.app.help.MemoryPressure
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.rss.read.VisibleWebView
import io.legado.app.utils.runOnUI
import io.legado.app.utils.setDarkeningAllowed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.util.Stack
import kotlin.math.max
import kotlin.random.Random

object WebViewPool {
    const val BLANK_HTML = "about:blank"
    const val DATA_HTML = "data:text/html;charset=utf-8;base64,"

    enum class Scope {
        GLOBAL,
        DISCOVERY,
        RSS
    }

    private class ScopePool(
        val scope: Scope,
        val maxCached: Int,
        val idleTimeout: Long,
        val lastIdleTimeout: Long
    ) {
        val idlePool = Stack<PooledWebView>()
        val inUsePool = mutableMapOf<String, PooledWebView>()
        val resettingPool = mutableMapOf<String, PooledWebView>()
        var needInitialize = true
        var cleanupJob: Job? = null
        var destroyJob: Job? = null
    }

    // P1-C 修复：主线程 Handler，用于在非 UI 线程切回主线程销毁 WebView
    private val mainHandler = Handler(Looper.getMainLooper())

    // R3 钳制：线程数上限放开 256 后，比例派生（n/10）会使缓存 WebView 达 25 个（每实例 20~50MB），
    // 绝对上限 15 防 OOM（video-sniff-403-and-rss-classic-fix AD-10）
    private val globalMaxCached = max(AppConfig.updateCacheThreadCount / 10, 5).coerceAtMost(15)
    private const val IDLE_TIME_OUT: Long = 5 * 60 * 1000 // 闲置5分钟后销毁
    private const val IDLE_TIME_OUT_LAST: Long = 30 * 60 * 1000 // 最后一个闲置30分钟后销毁

    /**
     * NF-07 O3-C2：限定域池上限 3、空闲 180s（常量口径见 [WebViewPoolPolicy]）。
     *
     * 原 2/30s 会让「返回/进详情 >30s 再进」必然冷建；实测第 2 次进入仍 ~5s。
     * 上限与空闲时长仍受 [effectiveMaxCached] 的内存水位裁剪。
     */
    internal const val SCOPED_WEB_VIEW_MAX_NUM = WebViewPoolPolicy.SCOPED_MAX
    internal const val SCOPED_IDLE_TIME_OUT: Long = WebViewPoolPolicy.SCOPED_IDLE_MS

    /** NF-07 O3-C1：视图销毁后的延后回收时长（3 分钟），给「返回后再进」保留热实例 */
    const val SCOPED_DESTROY_DELAY_MS: Long = WebViewPoolPolicy.SCOPED_DESTROY_DELAY_MS
    private val cleanupScope by lazy { CoroutineScope(Dispatchers.IO + SupervisorJob()) }
    private val pools = mutableMapOf<Scope, ScopePool>()

    /**
     * crash-hardening AD-02：压力期间的缓存上限覆盖值。
     * CRITICAL 时置 0（释放即销毁），回到 NORMAL 后清空恢复原策略。
     */
    private var maxCachedOverride: Int? = null

    /**
     * NF-07 O3-C4：限定域池的压力上限覆盖（只作用于 DISCOVERY/RSS）。
     * 内存 MODERATE/LOW 时降为 2；NORMAL 清空；CRITICAL 由 [maxCachedOverride]=0 统一归零。
     */
    private var scopedMaxOverride: Int? = null

    private fun effectiveMaxCached(scopePool: ScopePool): Int =
        WebViewPoolPolicy.effectiveMax(
            base = scopePool.maxCached,
            isScoped = scopePool.scope != Scope.GLOBAL,
            globalOverride = maxCachedOverride,
            scopedOverride = scopedMaxOverride
        )

    /**
     * NB-12a（G-2）：池状态埋点。此前只有销毁日志，无法判断「复用 vs 冷建」与并发占用。
     * 字段契约集中定义在 [WebViewPoolMetrics]（含单测），此处只负责取当前计数。
     */
    private fun logPoolEvent(step: String, scope: Scope, state: String) {
        val scopePool = pools[scope] ?: return
        AppLog.putEvent(
            scene = "webview",
            step = step,
            extras = WebViewPoolMetrics.fields(
                scope = scope.name,
                idle = scopePool.idlePool.size,
                inUse = scopePool.inUsePool.size,
                resetting = scopePool.resettingPool.size,
                state = state
            )
        )
    }

    private fun pool(scope: Scope): ScopePool {
        return pools.getOrPut(scope) {
            when (scope) {
                Scope.GLOBAL -> ScopePool(scope, globalMaxCached, IDLE_TIME_OUT, IDLE_TIME_OUT_LAST)
                Scope.DISCOVERY, Scope.RSS -> ScopePool(
                    scope,
                    SCOPED_WEB_VIEW_MAX_NUM,
                    SCOPED_IDLE_TIME_OUT,
                    SCOPED_IDLE_TIME_OUT
                )
            }
        }
    }

    /**
     * 全局是否空闲（所有 scope 的 inUsePool 均为空）
     * sniff-regression-rss-image-crash: pauseTimers/resumeTimers 为进程级 API，
     * 守卫条件的作用域必须与其一致：scoped 池只隔离缓存容量与闲置回收，
     * 不隔离进程级副作用（回归修复 bbc9d0a89）
     */
    private fun isGlobalIdle(): Boolean = synchronized(this) {
        pools.values.all { it.inUsePool.isEmpty() }
    }

    // 获取一个WebView
    @Synchronized
    fun acquire(context: Context, scope: Scope = Scope.GLOBAL): PooledWebView {
        val scopePool = pool(scope)
        scopePool.destroyJob?.cancel()
        scopePool.destroyJob = null
        val isColdCreate = scopePool.idlePool.isEmpty()
        val pooledWebView = if (!isColdCreate) {
            val cached = scopePool.idlePool.pop() // 复用闲置实例
            // T1-40：闲置实例可能仍挂在旧父容器（切换时序错乱 / 未 release）⇒ 复用前必须摘除
            if (cached.isInUse) {
                AppLog.putDebugWithTag("WebViewPool", "idle WebView still inUse, create new instead")
                destroyOnMainThread(cached.realWebView)
                createNewWebView(scope)
            } else {
                detachIfAttached(cached)
                cached
            }
        } else {
            if (scopePool.needInitialize) {
                scopePool.needInitialize = false
                startCleanupTimer(scopePool)
            }
            createNewWebView(scope) // 创建新实例
        }
        pooledWebView.upContext(context).apply {
            realWebView.settings.setDarkeningAllowed(AppConfig.isNightTheme) //设置是否夜间
            // sniff-regression-rss-image-crash: resumeTimers 为进程级 API，取用时无条件恢复，
            // 防止其他 scope 的 pauseTimers 误冻结本实例（嗅探 6s 窗口内 JS 被冻结导致超时）
            realWebView.resumeTimers()
            isDestroyed = false
            isInUse = true
            // crash-hardening AD-02：新宿主接管后清空上一轮的压力标记（保护位由宿主自行声明）
            pendingDestroy = false
            protected = false
        }
        scopePool.inUsePool[pooledWebView.id] = pooledWebView
        pooledWebView.realWebView.setBackgroundColor(Color.TRANSPARENT)
        // NB-12a：复用/冷建决策落日志（此前只能从 Chromium 进程推断）
        logPoolEvent("pool_acquire", scope, WebViewPoolMetrics.acquireState(isColdCreate))
        return pooledWebView
    }

    /**
     * T1-40：复用前摘除残留父容器。
     *
     * 闲置实例理论上应已 `removeView`，但页面切换时序错乱 / 宿主漏 release 时会残留；
     * 直接复用会表现为「新页面偶发空白」或「同实例被两个容器同时持有」。
     */
    private fun detachIfAttached(pooledWebView: PooledWebView): Boolean {
        val parent = pooledWebView.realWebView.parent as? ViewGroup ?: return false
        AppLog.putDebugWithTag("WebViewPool", "pooled WebView still attached, detach before reuse")
        parent.removeView(pooledWebView.realWebView)
        return true
    }

    // 释放WebView回池
    @Synchronized
    fun release(pooledWebView: PooledWebView) {
        if (pooledWebView.isDestroyed) return
        val scopePool = pool(pooledWebView.scope)
        // crash-hardening AD-02：CRITICAL 压力回收标记 ⇒ 直接销毁，不回流 idle（防止立刻又占内存）
        if (pooledWebView.pendingDestroy) {
            scopePool.inUsePool.remove(pooledWebView.id)
            scopePool.resettingPool.remove(pooledWebView.id)
            pooledWebView.pendingDestroy = false
            pooledWebView.isDestroyed = true
            destroyOnMainThread(pooledWebView.realWebView)
            logPoolEvent("pool_release", pooledWebView.scope, WebViewPoolMetrics.releaseState(WebViewPoolMetrics.ReleaseReason.PRESSURE))
            return
        }
        if (scopePool.inUsePool.remove(pooledWebView.id) == null) {
            scopePool.resettingPool.remove(pooledWebView.id)
            pooledWebView.isDestroyed = true
            destroyOnMainThread(pooledWebView.realWebView)
            logPoolEvent("pool_release", pooledWebView.scope, WebViewPoolMetrics.releaseState(WebViewPoolMetrics.ReleaseReason.NOT_IN_USE))
            return
        }
        scopePool.resettingPool[pooledWebView.id] = pooledWebView
        // 重置WebView状态
        pooledWebView.realWebView.run {
            (parent as? ViewGroup)?.removeView(this)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            stopLoading()
            clearFocus() //清除焦点
            setOnLongClickListener(null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                setOnScrollChangeListener(null)
            }
            setDownloadListener(null)
            outlineProvider = null
            clipToOutline = false
            webChromeClient = null
            removeJavascriptInterface(WebJsExtensions.nameBasic)
            removeJavascriptInterface(WebJsExtensions.nameJava)
            removeJavascriptInterface(WebJsExtensions.nameSource)
            removeJavascriptInterface(WebJsExtensions.nameCache)
            clearFormData() //清除表单数据
            clearMatches() //清除查找匹配项
            clearDisappearingChildren() //清除消失中的子视图
            clearAnimation() //清除动画
            pooledWebView.upContext(appCtx)
            if (scopePool.idlePool.size >= effectiveMaxCached(scopePool) - scopePool.inUsePool.size) {
                // 池子已满，直接销毁
                scopePool.resettingPool.remove(pooledWebView.id)
                pooledWebView.isDestroyed = true
                destroyOnMainThread(pooledWebView.realWebView)
                logPoolEvent("pool_release", pooledWebView.scope, WebViewPoolMetrics.releaseState(WebViewPoolMetrics.ReleaseReason.POOL_FULL))
                return
            }
            webViewClient = object: SilentSslWebViewClient() {
                @SuppressLint("SetJavaScriptEnabled")
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url != BLANK_HTML) return
                    view?.let{ webview ->
                        webview.settings.apply {
                            javaScriptEnabled = false
                            javaScriptEnabled = true // 禁用再启用来重置js环境，注意需要禁用的订阅源需要再次执行
                            blockNetworkImage = false // 确保允许加载网络图片
                            cacheMode = WebSettings.LOAD_DEFAULT // 重置缓存模式
                            useWideViewPort = false // 恢复默认关闭宽视模式
                            loadWithOverviewMode = false // 恢复默认
                            textZoom = 100
                        }
                        // sniff-regression-rss-image-crash: pauseTimers 为进程级 API（冻结进程内所有
                        // WebView 的 JS 定时器与解析），bbc9d0a89 分层后此处只按单 scope 判断，导致
                        // 发现页/订阅页释放时误冻结 GLOBAL 池中正在嗅探的 WebView；守卫改为跨全部
                        // scope 的 inUsePool 全局判断（等价恢复分层前"全进程互斥"语义）
                        if (isGlobalIdle()) {
                            webview.pauseTimers()
                        }
                        webview.onPause()
                    }
                    pooledWebView.isInUse = false
                    pooledWebView.lastUseTime = System.currentTimeMillis()
                    synchronized(this@WebViewPool) {
                        scopePool.resettingPool.remove(pooledWebView.id)
                        if (!pooledWebView.isDestroyed) {
                            scopePool.idlePool.push(pooledWebView)
                            startCleanupTimer(scopePool)
                            // NB-12a：回收成功落池（idle 增长是复用率与内存占用的直接指标）
                            logPoolEvent("pool_release", pooledWebView.scope, WebViewPoolMetrics.releaseState(WebViewPoolMetrics.ReleaseReason.IDLE))
                        }
                    }
                }
            }
            loadUrl(BLANK_HTML)
        }
    }

    /**
     * NF-07 O3-C3：进页预热 1 个限定域实例（只创建、不加载业务页面）。
     *
     * 小堆 / 非 NORMAL 内存 / 已有闲置实例时跳过；创建与释放都在主线程执行。
     */
    fun preheat(scope: Scope) {
        if (scope == Scope.GLOBAL) return
        if (MemoryPressure.isSmallHeap) return
        if (synchronized(this) { pool(scope).idlePool.isNotEmpty() }) return
        mainHandler.post {
            if (MemoryPressure.refreshLevel() != MemoryPressure.PressureLevel.NORMAL) return@post
            if (synchronized(this) { pool(scope).idlePool.isNotEmpty() }) return@post
            kotlin.runCatching {
                val pooled = acquire(appCtx, scope)
                release(pooled)
            }
        }
    }

    fun scheduleDestroyScope(scope: Scope, delayMillis: Long = SCOPED_IDLE_TIME_OUT) {
        if (scope == Scope.GLOBAL) return
        logScopedDestroy(scope, "计划销毁")
        val scopePool = synchronized(this) { pool(scope) }
        scopePool.destroyJob?.cancel()
        scopePool.destroyJob = cleanupScope.launch {
            delay(delayMillis)
            destroyScope(scope)
        }
    }

    fun destroyScope(scope: Scope) {
        if (scope == Scope.GLOBAL) return
        val toDestroy = synchronized(this) {
            val scopePool = pool(scope)
            scopePool.destroyJob?.cancel()
            scopePool.destroyJob = null
            scopePool.cleanupJob?.cancel()
            scopePool.cleanupJob = null
            scopePool.needInitialize = true
            val list = scopePool.idlePool.toMutableList() +
                scopePool.inUsePool.values +
                scopePool.resettingPool.values
            scopePool.idlePool.clear()
            scopePool.inUsePool.clear()
            scopePool.resettingPool.clear()
            list
        }
        logScopedDestroy(scope, "执行销毁", toDestroy.size)
        toDestroy.forEach { destroyNow(it) }
    }

    // B13: 内存压力时清空闲置 WebView 池（本项目独有，保留）
    fun trimMemory() = synchronized(this) {
        pools.values.forEach { scopePool ->
            if (scopePool.idlePool.isEmpty()) return@forEach
            val toRemove = scopePool.idlePool.toList()
            scopePool.idlePool.clear()
            scopePool.needInitialize = true
            scopePool.cleanupJob?.cancel()
            scopePool.cleanupJob = null
            toRemove.forEach { pooled ->
                destroyNow(pooled)
            }
        }
    }

    /**
     * crash-hardening AD-02：按压力档位回收。
     *
     * - MODERATE：清 idle（等价旧 [trimMemory]）
     * - LOW：同 MODERATE（更激进的动作由能力位承担：解码缩放 / 停预取）
     * - CRITICAL：清 idle + 把**未受保护**的在用实例标记 [PooledWebView.pendingDestroy]，
     *   并回调宿主自行移除容器；宿主 release 时直接销毁，不回流 idle
     *
     * ⚠️ 有意不对在用实例调用 `pauseTimers/stopLoading`：`pauseTimers` 是进程级 API，
     * 历史上曾冻结其它页面的 JS 定时器导致嗅探超时（见本文件 resumeTimers 注释），
     * 不能作为压力动作使用。
     */
    fun trim(level: MemoryPressure.PressureLevel) = synchronized(this) {
        when (level) {
            MemoryPressure.PressureLevel.NORMAL -> {
                maxCachedOverride = null
                scopedMaxOverride = null
            }

            MemoryPressure.PressureLevel.MODERATE,
            MemoryPressure.PressureLevel.LOW -> {
                // NF-07 O3-C4：承压时限定域池上限降为 2（全局池不变）
                scopedMaxOverride = WebViewPoolPolicy.SCOPED_PRESSURE_MAX
                trimMemory()
            }

            MemoryPressure.PressureLevel.CRITICAL -> {
                trimMemory()
                maxCachedOverride = 0
                scopedMaxOverride = null
                // NF-07 O3-C4：限定域池立即销毁（设计 §2.2 C4）
                destroyScope(Scope.DISCOVERY)
                destroyScope(Scope.RSS)
                forEachInUse { pooled ->
                    if (pooled.protected) return@forEachInUse
                    pooled.pendingDestroy = true
                    val callback = pooled.onRecycleRequest
                    if (callback != null) {
                        mainHandler.post {
                            kotlin.runCatching { callback() }
                        }
                    }
                }
            }
        }
    }

    /** 声明/解除关键会话保护（视频播放中 / 嗅探会话中 / 表单有未提交输入） */
    fun protect(id: String, isProtected: Boolean) = synchronized(this) {
        pools.values.forEach { pool ->
            pool.inUsePool[id]?.protected = isProtected
        }
    }

    private inline fun forEachInUse(block: (PooledWebView) -> Unit) {
        pools.values.forEach { pool ->
            pool.inUsePool.values.toList().forEach(block)
        }
    }

    private fun logScopedDestroy(scope: Scope, action: String, count: Int? = null) {
        val pageName = when (scope) {
            Scope.DISCOVERY -> "发现页"
            Scope.RSS -> "订阅页"
            Scope.GLOBAL -> return
        }
        val countText = count?.let { ", count=$it" }.orEmpty()
        AppLog.put("$pageName WebView $action: scope=${scope.name}$countText")
    }

    private fun destroyNow(pooledWebView: PooledWebView) {
        pooledWebView.isDestroyed = true
        runOnUI {
            try {
                pooledWebView.realWebView.run {
                    (parent as? ViewGroup)?.removeView(this)
                    stopLoading()
                    loadUrl(BLANK_HTML)
                    destroy()
                }
            } catch (e: Exception) {
                AppLog.put("WebViewPool: destroyNow failed", e)
            }
        }
    }

    /**
     * 安全销毁 WebView，最多重试 3 次
     * P1-C 修复：WebView.destroy() 必须在主线程调用
     * 证据：appLog-26-07-12 多次 "destroy failed after 3 attempts" +
     *       "WebView method was called on thread 'DefaultDispatcher-worker-4'" (5次复发跨多日)
     * 根因：WebView 单线程约束，所有方法必须在 UI 线程调用
     */
    private fun destroyOnMainThread(webView: WebView, maxRetries: Int = 3) {
        // 如果已在主线程，直接执行；否则 post 到主线程
        if (Looper.myLooper() == Looper.getMainLooper()) {
            var attempt = 0
            while (attempt < maxRetries) {
                try {
                    webView.destroy()
                    return
                } catch (e: Exception) {
                    attempt++
                    if (attempt >= maxRetries) {
                        AppLog.put("WebViewPool: destroy failed after $maxRetries attempts", e)
                    }
                }
            }
        } else {
            mainHandler.post { destroyOnMainThread(webView, maxRetries) }
        }
    }

    private fun createNewWebView(scope: Scope): PooledWebView {
        val webView = VisibleWebView(MutableContextWrapper(appCtx))
        preInitWebView(webView)
        return PooledWebView(webView, generateId(scope), scope)
    }

    private fun generateId(scope: Scope): String {
        return "web_${scope.name.lowercase()}_${System.currentTimeMillis()}_${Random.nextLong()}"
    }

    // 初始化
    @SuppressLint("SetJavaScriptEnabled")
    private fun preInitWebView(webView: WebView) {
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        webView.settings.apply {
            javaScriptEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowContentAccess = true
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = 100
        }
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.setBackgroundColor(Color.TRANSPARENT)
    }

    // 定时清理闲置过久的WebView
    private fun startCleanupTimer(scopePool: ScopePool) {
        if (scopePool.cleanupJob?.isActive == true) return
        scopePool.cleanupJob = cleanupScope.launch {
            while (true) {
                delay(30_000) // 每30秒执行一次清理
                val now = System.currentTimeMillis()
                val toRemove = mutableListOf<PooledWebView>()
                var shouldCancel = false
                synchronized(this@WebViewPool) {
                    val idleSize = scopePool.idlePool.size
                    for ((index, pooled) in scopePool.idlePool.withIndex()) {
                        // 修复（2026-12-04）：Stack 下标 0 是**最早 push 的最旧实例**，pop 复用取的是末尾
                        // （最近释放的最热实例）。原实现把长超时给 index==0 ⇒ 最旧的留 30 分钟、
                        // 最热的 5 分钟被销毁，5~30 分钟内返回必然冷建。长超时只给队尾。
                        val timeout = WebViewPoolPolicy.idleTimeoutFor(
                            index = index,
                            size = idleSize,
                            idleMs = scopePool.idleTimeout,
                            lastIdleMs = scopePool.lastIdleTimeout
                        )
                        if (now - pooled.lastUseTime > timeout) {
                            toRemove.add(pooled)
                        }
                    }
                    toRemove.forEach { pooled ->
                        scopePool.idlePool.remove(pooled)
                        destroyNow(pooled)
                    }
                    if (scopePool.idlePool.isEmpty()) {
                        shouldCancel = true
                    }
                }
                if (shouldCancel) {
                    scopePool.needInitialize = true
                    this@launch.cancel()
                }
            }
        }
    }
}

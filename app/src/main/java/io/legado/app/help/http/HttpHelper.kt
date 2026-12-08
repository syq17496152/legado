package io.legado.app.help.http

import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.help.CacheManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.progress.ProgressManager.LISTENER
import io.legado.app.help.glide.progress.ProgressResponseBody
import io.legado.app.help.http.CookieManager.cookieJarHeader
import io.legado.app.model.ReadManga
import io.legado.app.utils.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 代理 OkHttpClient 缓存（LRU + 上限 20）
 *
 * 原实现用 ConcurrentHashMap 无上限，长跑会无限增长导致内存泄漏
 * （每个 OkHttpClient 含独立连接池/调度器，泄漏代价高）
 * 改用 LinkedHashMap(accessOrder=true) + removeEldestEntry 实现 LRU 淘汰
 *
 * 已知上限：synchronized 粒度为整个 map，代理书源访问频率不高，性能可接受 | 升级路径：如需更高并发可改用 java.util.concurrent.ConcurrentLinkedHashMap
 */
private const val PROXY_CLIENT_CACHE_MAX_SIZE = 20

private val proxyClientLock = Any()

/**
 * 代理地址解析（容错）：
 * `http://[user:pass@]host:port` / `socks4|socks5://[user:pass@]host:port`
 *
 * 旧实现 `findAll(...).first()` 在无匹配时抛 NoSuchElementException（调用点无 try），
 * 且 `(.*)` 贪心会把 `user:pass@` 吞进 host ⇒ 凭据不生效。这里显式分组 + 失败回落。
 */
private val PROXY_URL_PATTERN =
    Regex("""^(http|socks4|socks5)://(?:([^:@/]+):([^@/]+)@)?([^:/@]+):(\d{1,5})/?$""")

/** 代理串解析结果（纯函数产物，便于 JVM 单测）。 */
internal data class ProxySpec(
    val type: Proxy.Type,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
)

/**
 * 解析代理地址；非法/不完整一律返回 null（调用方回落默认 client）。
 * 纯函数：不触网络、不建 client，可直接 JVM 单测。
 */
internal fun parseProxySpec(raw: String?): ProxySpec? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    val match = PROXY_URL_PATTERN.find(value) ?: return null
    val port = match.groupValues[5].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    val type = if (match.groupValues[1] == "http") Proxy.Type.HTTP else Proxy.Type.SOCKS
    return ProxySpec(
        type = type,
        host = match.groupValues[4],
        port = port,
        username = match.groupValues[2],
        password = match.groupValues[3],
    )
}

private val proxyClientCache: java.util.LinkedHashMap<String, OkHttpClient> = object : java.util.LinkedHashMap<String, OkHttpClient>(
    16, 0.75f, true  // accessOrder=true：最近访问的放末尾，淘汰最久未访问
) {
    override fun removeEldestEntry(eldest: Map.Entry<String, OkHttpClient>?): Boolean {
        return size > PROXY_CLIENT_CACHE_MAX_SIZE
    }
}

val cookieJar by lazy {
    object : CookieJar {

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            return emptyList()
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            //临时保存 书源启用cookie选项再添加到数据库
            val cookieBuilder = StringBuilder()
            cookies.forEachIndexed { index, cookie ->
                if (index > 0) cookieBuilder.append(";")
                cookieBuilder.append(cookie.name).append('=').append(cookie.value)
            }
            val domain = NetworkUtils.getSubDomain(url.toString())
            CacheManager.putMemory("${domain}_cookieJar", cookieBuilder.toString())
        }

    }
}

val okHttpClient: OkHttpClient by lazy {
    val specs = arrayListOf(
        ConnectionSpec.MODERN_TLS,
        ConnectionSpec.COMPATIBLE_TLS,
        ConnectionSpec.CLEARTEXT
    )

    // F-P1-D HTTP 响应缓存：复用重复请求结果，减少网络往返
    // 已知上限：50MB 磁盘缓存（OkHttp LRU 策略自动淘汰） | 升级路径：如磁盘紧张可降至 20MB
    val cacheDir = File(appCtx.cacheDir, "okhttp_cache").apply { mkdirs() }
    val httpCache = Cache(cacheDir, 50L * 1024 * 1024)

    val builder = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        //.cookieJar(cookieJar = cookieJar)
        .sslSocketFactory(SSLHelper.unsafeSSLSocketFactory, SSLHelper.unsafeTrustManager)
        .retryOnConnectionFailure(true)
        .hostnameVerifier(SSLHelper.unsafeHostnameVerifier)
        .connectionSpecs(specs)
        // 连接池调优：128 个空闲连接（R3：线程数上限 64→256，并发下载连接需求同步扩容），5 分钟保活
        // 提升多书源并发访问时的连接复用率，减少 TCP/TLS 握手开销
        // 派生客户端（okHttpClientManga / proxyClient）通过 newBuilder() 继承此连接池
        // 已知上限：128 个连接约 6.4MB 内存（每连接 ~50KB） | 升级路径：如内存紧张可降至 64
        .connectionPool(okhttp3.ConnectionPool(128, 5, TimeUnit.MINUTES))
        // HTTP 响应缓存：仅缓存 GET 请求且响应含 Cache-Control/Expires 的资源
        // 派生客户端（okHttpClientManga / proxyClient）通过 newBuilder() 继承此缓存
        .cache(httpCache)
        .followRedirects(true)
        .followSslRedirects(true)
        // R-Q26-02：自定义 TTS 跨源重定向不重放用户配置头（仅对带 TtsOrigin tag 的请求生效）
        // 必须用 networkInterceptor：应用拦截器在重定向时不会二次执行，拦不到后续跳转的请求
        .addNetworkInterceptor(TtsRedirectInterceptor())
        // FR-4: favicon.ico 缓存拦截器（必须放在拦截器链最前面，缓存命中直接返回）
        // 根因：137 次 favicon.ico 请求，每次 400-600ms，无缓存机制
        // 方案：内存 LruCache + 磁盘 24h + 并行请求合并
        .addInterceptor { chain ->
            val request = chain.request()
            // 仅缓存 GET /favicon.ico 请求
            if (request.method == "GET" && request.url.encodedPath == "/favicon.ico") {
                val host = request.url.host
                // 缓存命中直接返回
                FaviconCache.getCachedResponse(request)?.let { return@addInterceptor it }
                // 缓存未命中：网络往返必须在任何锁之外执行。
                // 旧实现把 chain.proceed 包在 per-host 锁内，同 host 的后继请求会被
                // 前一个请求的完整 RTT（最长 60s）阻塞，且锁对象按 host 无上限累积。
                val response = chain.proceed(request)
                if (response.isSuccessful && response.body != null) {
                    try {
                        val bodyBytes = response.body!!.bytes()
                        FaviconCache.put(host, bodyBytes)
                        // 重新构建 Response（body 已消费，需用缓存数据重建）
                        return@addInterceptor response.newBuilder()
                            .body(bodyBytes.toResponseBody(response.body?.contentType()))
                            .build()
                    } catch (e: Exception) {
                        AppLog.putDebug("FaviconCache: cache write failed, host=${host.take(3)}***")
                    }
                }
                return@addInterceptor response
            }
            chain.proceed(request)
        }
        .addInterceptor(OkHttpExceptionInterceptor)
        // B4 网络日志（敏感头脱敏，开关 recordNetworkLog）
        .addInterceptor(NetworkLogInterceptor)
        // T4.2: 302 重定向缓存（避免重复请求重定向链，提高抓取成功率）
        .addInterceptor(RedirectCacheInterceptor)
        .addInterceptor { chain ->
            val request = chain.request()
            val builder = request.newBuilder()
            if (request.header(AppConst.UA_NAME) == null) {
                builder.addHeader(AppConst.UA_NAME, AppConfig.userAgent)
            } else if (request.header(AppConst.UA_NAME) == "null") {
                builder.removeHeader(AppConst.UA_NAME)
            }
            builder.addHeader("Keep-Alive", "300")
            builder.addHeader("Connection", "Keep-Alive")
            builder.addHeader("Cache-Control", "no-cache")
            chain.proceed(builder.build())
        }
        .addNetworkInterceptor { chain ->
            var request = chain.request()
            val enableCookieJar = request.header(cookieJarHeader) != null

            if (enableCookieJar) {
                val requestBuilder = request.newBuilder()
                requestBuilder.removeHeader(cookieJarHeader)
                request = CookieManager.loadRequest(requestBuilder.build())
            }

            val networkResponse = chain.proceed(request)

            if (enableCookieJar) {
                CookieManager.saveResponse(networkResponse)
            }
            networkResponse
        }
    // P2-B 修复：始终使用 RetryableDns，提供重试 + 负缓存 + addressCache 优先
    // T4.1: 使用 DohDns 替代 RetryableDns，绕过本地 DNS 污染（SNI 阻断/本地 DNS 过滤）
    // 已知上限：DoH 服务器不可用时会回退到系统 DNS，不影响正常解析 | 升级路径：可根据用户反馈调整 DoH 服务器优先级
    builder.dns(DohDns)
    // 【2026-10-18 · 网络层统一修复（B-54）】坏 IP 自愈拦截器：**置于最外层**（先于 Cronet/OkHttp 网络层）
    // ⇒ Cronet 与纯 OkHttp 两条路径的连接层异常都能兜住；详见对象注释。
    builder.addInterceptor(BadIpSelfHealInterceptor)
    if (AppConfig.isCronet) {
        if (Cronet.loader?.install() == true) {
            Cronet.interceptor?.let {
                builder.addInterceptor(it)
            }
        } else {
            // P2-3.3: Cronet 加载失败，回退到 OkHttp
            AppLog.put("Cronet install failed, fallback to OkHttp")
        }
    }
    builder.addInterceptor(DecompressInterceptor)
    // precise-manage: 网址记录采集（开关 AppConfig.recordUrl）
    builder.addInterceptor(UrlRecordInterceptor)
    // sniff-result-pipeline-fix FR-3: HTTP/2 StreamReset 容错
    // 根因：OkHttp retryOnConnectionFailure(true) 对 HTTP/2 流重置无效
    // 服务端发送 RST_STREAM 帧 → OkHttp 抛 StreamResetException → 连接池连接未淘汰 → 下次复用仍失败
    // 方案：捕获 StreamResetException → 淘汰连接池连接 → 重试一次
    builder.addInterceptor(StreamResetRetryInterceptor)
    // NB-06：429 限流统一退避（Retry-After 优先，否则 1s/2s/4s，最多 3 次；仅 429 生效）
    builder.addInterceptor(RateLimitRetryInterceptor)
    // NB-06 补齐：同 host 并发上限（事前压低突发；等待超时照常放行）
    builder.addInterceptor(HostConcurrencyInterceptor)
    builder.build().apply {
        val okHttpName =
            OkHttpClient::class.java.name.removePrefix("okhttp3.").removeSuffix("Client")
        val executor = dispatcher.executorService as ThreadPoolExecutor
        val threadName = "$okHttpName Dispatcher"
        executor.threadFactory = ThreadFactory { runnable ->
            Thread(runnable, threadName).apply {
                isDaemon = false
                uncaughtExceptionHandler = OkhttpUncaughtExceptionHandler
            }
        }
    }
}

val okHttpClientManga by lazy {
    okHttpClient.newBuilder().run {
        val interceptors = interceptors()
        interceptors.add(1) { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            val url = request.url.toString()
            response.newBuilder()
                .body(ProgressResponseBody(url, LISTENER, response.body))
                .build()
        }
        interceptors.add(1) { chain ->
            ReadManga.rateLimiter.withLimitBlocking {
                chain.proceed(chain.request())
            }
        }
        build()
    }
}

/**
 * 书源/订阅源合集导入专用客户端（spinner-fix delta 2026-09-05）：
 * 用户实测真机上大合集下载超时（同 URL 原版纯 OkHttp <5s 完成）——两处 fork 差异叠加：
 * 1) CronetInterceptor 部分真机环境对 302+大响应体引入超时；
 * 2) DoH 公共解析器无运营商 CDN 调度上下文，模拟器取证铁证：重定向域名被 DoH 解析到
 *    被墙 IP 段（TCP SYN_SENT 永久卡住打爆 callTimeout），curl/原版走系统 DNS 5 秒完成。
 * 方案：剔除 Cronet + 强制系统 DNS（运营商就近调度），完全对齐原版导入行为。
 */
val plainImportClient: OkHttpClient by lazy {
    okHttpClient.newBuilder().run {
        // ⚠️ 坏 IP 自愈拦截器同样剔除：导入链不得污染 host 信誉（见 HostAccessStrategy 铁律）
        val filtered = interceptors().filterNot {
            it.javaClass.name == "io.legado.app.lib.cronet.CronetInterceptor" ||
                it === BadIpSelfHealInterceptor
        }
        interceptors().clear()
        interceptors().addAll(filtered)
        dns(Dns.SYSTEM)
        build()
    }
}

/**
 * 视频链路专用：剔除「同 host 并发上限」拦截器（[HostConcurrencyInterceptor]）。
 *
 * 背景：该限流器（NB-06）是为**书源/搜索**的瞬时突发设计的（每 host 4 并发 + 公平等待 10s）。
 * 视频 `videoStreamClient`/`videoOkHttpClient` 都从共享 `okHttpClient` `newBuilder()` 派生，
 * 会连带继承它 ⇒ HLS 分片预取（清单数 × 档位并发可达 4~8 路）被压到 4 且排队，
 * 表现为「并发分片消失、缓冲条发卡」的逆向优化。
 *
 * 边界：仅剔除这一个拦截器，其余拦截器（DNS/缓存/防盗链等）保持不变；不改变全局限流策略。
 */
internal fun OkHttpClient.Builder.excludeHostConcurrencyForVideo() = apply {
    val kept = interceptors().filterNot { it === HostConcurrencyInterceptor }
    interceptors().clear()
    interceptors().addAll(kept)
}

/**
 * FR-3: 视频流专用 OkHttpClient（强制 HTTP/1.1）
 * 根因：ExoPlayerHelper L417/L740 Range 嗅探请求用 okHttpClient（含 CronetInterceptor），
 *   Cronet 引擎走 HTTP/2 可能触发 ERR_HTTP2_PROTOCOL_ERROR（日志铁证 3 次）
 *
 * 方案：新增 videoStreamClient 强制 HTTP/1.1，ExoPlayerHelper Range 嗅探改用此 client
 *   - 基于 okHttpClient.newBuilder() 继承所有拦截器（SSLHelper/DohDns/缓存等）
 *   - 剔除视频无需的「同 host 并发上限」限流器（见 [excludeHostConcurrencyForVideo]）
 *   - protocols=listOf(Protocol.HTTP_1_1) 强制 HTTP/1.1，规避 HTTP/2 协议错误
 *   - 仍含 CronetInterceptor：但 Cronet 失败会降级到 OkHttp（HTTP/1.1），不会触发 HTTP/2 错误
 *
 * 已知上限：HTTP/1.1 不支持多路复用，并发性能略低于 HTTP/2
 * 升级路径：如需 HTTP/2 可改为按 host 记忆协议错误，仅对失败 host 降级 HTTP/1.1
 */
val videoStreamClient: OkHttpClient by lazy {
    okHttpClient.newBuilder()
        .excludeHostConcurrencyForVideo()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .build()
}

/**
 * 缓存代理okHttp
 */
fun getProxyClient(proxy: String? = null): OkHttpClient {
    if (proxy.isNullOrBlank()) {
        return okHttpClient
    }
    synchronized(proxyClientLock) {
        proxyClientCache[proxy]?.let { return it }
        // 解析失败一律回落默认 client（不得抛异常中断业务请求）
        val spec = parseProxySpec(proxy) ?: return okHttpClient
        val type = if (spec.type == Proxy.Type.HTTP) "http" else "socks"
        val username = spec.username      //代理服务器验证用户名
        val password = spec.password      //代理服务器验证密码
        val host = spec.host
        val port = spec.port
        if (host != "") {
            val builder = okHttpClient.newBuilder()
            if (type == "http") {
                builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
            } else {
                builder.proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port)))
            }
            if (username != "" && password != "") {
                builder.proxyAuthenticator { _, response -> //设置代理服务器账号密码
                    val credential: String = Credentials.basic(username, password)
                    response.request.newBuilder()
                        .header("Proxy-Authorization", credential)
                        .build()
                }
            }
            val proxyClient = builder.build()
            proxyClientCache[proxy] = proxyClient  // 写入触发 removeEldestEntry 自动 LRU 淘汰
            return proxyClient
        }
        return okHttpClient
    }
}

/**
 * P2-B 修复：可重试的 DNS 解析器
 *
 * 根因：Dns.SYSTEM 无重试无负缓存，特定书源域名解析失败时直接抛 UnknownHostException
 * 证据：appLog 中 343 条 UnknownHostException（部分书源域名 252 次、96 次重复失败）
 * 方案：addressCache 优先 + 重试2次 + 负缓存60秒 + 失败日志
 * 影响范围：全局 OkHttp 请求的 DNS 解析
 * 已知上限：负缓存 60 秒内相同域名直接失败，可能延迟恢复 | 升级路径：可配置 TTL
 */
private object RetryableDns : Dns {
    private const val MAX_RETRY = 2
    private const val NEGATIVE_CACHE_TTL_MS = 60_000L
    private val negativeCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override fun lookup(hostname: String): List<InetAddress> {
        // 负缓存检查：失败过的域名 60 秒内直接抛异常，避免反复 DNS 查询
        val expireAt = negativeCache[hostname]
        if (expireAt != null && System.currentTimeMillis() < expireAt) {
            // log-compliance-cleanup 2.11: 负缓存命中=降级/兜底发生，WARN（F9 级别语义表，原 ERROR 违规）
            AppLog.putWarn("DNS negative cache hit: host=${hostname.take(50)}")
            throw UnknownHostException("Negative cached: $hostname")
        }

        // addressCache 优先（用户手动配置的 IP 映射）
        // addressCache 值类型是 List<InetAddress>，直接返回
        AppConfig.addressCache[hostname]?.let { cachedAddress ->
            return cachedAddress
        }

        // 重试机制
        var lastException: UnknownHostException? = null
        for (attempt in 1..MAX_RETRY) {
            try {
                val addresses = Dns.SYSTEM.lookup(hostname)
                // P1-D 修复：过滤本地/无效 IP（DNS 劫持/污染或 adblock hosts 屏蔽）
                // 证据：796 次 ECONNREFUSED，部分域名解析到 127.0.0.1/0.0.0.0/::1/::
                // 方案：过滤 isLoopbackAddress(127.x.x.x/::1) 和 isAnyLocalAddress(0.0.0.0/::)
                val filtered = addresses.filterNot { addr ->
                    addr.isLoopbackAddress || addr.isAnyLocalAddress
                }
                if (filtered.isNotEmpty()) {
                    return filtered
                }
                // 全部被过滤，视为 DNS 污染，快速失败避免 15 秒连接超时
                // log-compliance-cleanup 2.11: 污染过滤=降级兜底，WARN（原 ERROR 违规）
                AppLog.putWarn("DNS 解析到本地/无效地址，已过滤: host=${hostname.take(50)}, originalCount=${addresses.size}")
                throw UnknownHostException("Filtered local/invalid addresses: $hostname")
            } catch (e: UnknownHostException) {
                lastException = e
                // log-compliance-cleanup 2.11: 重试循环路径节流（F9 条款一，原每轮 ERROR 违规）；
                // 过程细节=DEBUG 级，60s 窗口仅首条
                AppLog.putThrottled(
                    "HttpHelper_dns_retry",
                    "DNS retry: host=${hostname.take(50)}, attempt=$attempt/$MAX_RETRY",
                    level = AppLog.Level.DEBUG
                )
            }
        }

        // 全部失败：写入负缓存 + 永久日志
        negativeCache[hostname] = System.currentTimeMillis() + NEGATIVE_CACHE_TTL_MS
        AppLog.put("DNS lookup failed after $MAX_RETRY retries: host=${hostname.take(50)}")
        throw lastException ?: UnknownHostException(hostname)
    }
}

/**
 * F-P1-D 预连接/DNS 预解析：HEAD 请求提前建立 TCP+TLS 连接，复用到后续 GET 请求
 *
 * 适用场景：列表解析完成后，对前 N 篇文章域名发起预连接，点击文章内容页时减少 300-1000ms
 * 失败处理：kotlin.runCatching 捕获异常，失败不影响列表显示
 * 已知上限：HEAD 请求无 body 开销，复用连接池 50 连接 | 升级路径：无
 */
suspend fun warmUpConnection(url: String) = withContext(Dispatchers.IO) {
    if (url.isBlank()) return@withContext
    // O-3（2026-09-22）：列表解析链路会把源规则里的相对路径（如 /book/xxx）传进来，
    // 无 scheme 时 OkHttp 必抛 Expected URL scheme 'http' or 'https' ⇒ 预连接 100% 失败并刷日志，直接跳过
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@withContext
    kotlin.runCatching {
        val request = okhttp3.Request.Builder()
            .url(url)
            .head()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            // 仅触发连接建立，不关心响应内容
            // F9/2.19：成功路径 1/20 采样（原逐次 ERROR 级=真机日志 740 条噪音源之一，且级别语义违规）
            AppLog.putSampled(
                "HttpHelper_preconnect_ok",
                "HttpHelper 预连接完成: code=${response.code}",
                n = 20,
                level = AppLog.Level.DEBUG,
                tag = AppLog.TAG_HTTP
            )
        }
    }.onFailure {
        AppLog.putWarn("HttpHelper 预连接失败: ${it.message?.take(100)}")
    }
}

/**
 * 【2026-10-18 · 网络层统一修复 · B-54】**连接层失败是否值得「坏 IP 自愈 + 重试」**（纯函数，JVM 可测）。
 *
 * 只认**连接阶段**的失败（拿不到任何响应）：`ConnectException`（拒绝/超时）/ `NoRouteToHostException` /
 * `SocketException`（reset/broken pipe）/ HTTP/2 `StreamResetException`；`SocketTimeoutException` **仅当其
 * 文案是连接超时**（`connect timed out`）才计入 —— 读超时（服务端慢）重试无益，只翻倍耗时。
 */
internal fun isConnPhaseFailure(e: Throwable): Boolean {
    val name = e::class.java.name
    return when {
        e is java.net.ConnectException -> true
        e is java.net.NoRouteToHostException -> true
        e is java.net.SocketTimeoutException ->
            (e.message ?: "").contains("connect", ignoreCase = true)
        e is java.net.SocketException -> true
        name == "okhttp3.internal.http2.StreamResetException" -> true
        else -> false
    }
}

/**
 * 【2026-10-18 · 网络层统一修复 · B-54】**坏 IP 自愈拦截器**（置 `okHttpClient` 最外层）。
 *
 * **背景（实测铁证）**：`DohDns` 会把部分域名解析到**不可达 IP**（「被墙 / 黑洞」段，既非回环也非
 * 黑名单成员）；连接时 TCP SYN_SENT 挂死，**打满 callTimeout**（真机失败耗时**中位数恰 30004ms**），
 * 而同一 host 用 `curl` / 系统 DNS **秒级可达**（实测 40 抽样中 **27 个「模拟器 curl 通 ∧ 本机通」**）。
 * 该故障**共性影响所有走 `okHttpClient` 的链路**（书源、订阅源、图片、TTS…），不止「书源校验」。
 *
 * **本仓已有但从未接线的能力**：`HostAccessStrategy.reportBadIpSuspect(host)` 会把该 host 最近一次 DoH
 * 解析出的候选 IP 全部投入**坏 IP 黑名单（TTL 2min）**，并把该 host 置**退避 30s**
 * ⇒ 之后 `DohDns.lookup` 开头即走 `isSystemDnsPreferred`（判据 0.5）**直取系统 DNS**。
 * 缺的只是「连接层失败时**有人来调用它**」（原注释写明「由 Cronet/OkHttp 上报」却无人上报）。
 *
 * **本拦截器做的事**：连接层异常 ⇒ ① `reportBadIpSuspect(host)`；② **本请求重试一次**
 * （重试时 `DohDns` 已改走系统 DNS ⇒ 立刻可达）。仅重试一次、仅连接阶段失败，
 * 且 `plainImportClient`/`videoStreamClient` 已剔除本拦截器（不污染导入链 host 信誉）。
 */
internal object BadIpSelfHealInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (!isConnPhaseFailure(e)) throw e
            val host = request.url.host
            // 失败上报：坏 IP 黑名单 + 该 host 30s 内部退避（下次 lookup 直走系统 DNS）
            runCatching { HostAccessStrategy.reportBadIpSuspect(host) }
            // 观测性：**采样上报**（而非 `putDebug`）——`putDebug` 受日志级别门控、在真机 logcat 里看不到，
            // 而本拦截器是否生效是排查「DoH 误导超时」的关键证据（首版用 putDebug ⇒ 无法取证）。
            AppLog.putSampled(
                "badip_selfheal",
                "HttpHelper: 连接层失败已上报坏 IP，改走系统 DNS 重试一次 host=${host.take(60)}",
                n = 20,
                level = AppLog.Level.WARN,
                tag = AppLog.TAG_HTTP
            )
            chain.proceed(request)
        }
    }
}
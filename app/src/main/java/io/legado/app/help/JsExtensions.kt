package io.legado.app.help

import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import androidx.annotation.Keep
import cn.hutool.core.codec.Base64
import cn.hutool.core.util.HexUtil
import com.script.rhino.rhinoContext
import com.script.rhino.rhinoContextOrNull
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppConst.dateFormat
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BaseSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.crypto.JsCryptoBridge
import io.legado.app.help.http.BackstageWebView
import io.legado.app.help.http.CookieManager.cookieJarHeader
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.SSLHelper
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.BookSourceFileAccessPolicy
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceInteractionBlockedException
import io.legado.app.help.source.SourceInteractionPolicy
import io.legado.app.help.source.SourceSandboxExtensions
import io.legado.app.help.source.SourceVerificationHelp
import io.legado.app.help.source.getSourceType
import io.legado.app.model.Debug
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.QueryTTF
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.association.OpenUrlConfirmActivity
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.JsURL
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.compress.LibArchiveUtils
import io.legado.app.utils.createFileReplace
import io.legado.app.utils.externalCache
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isMainThread
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.mapAsync
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.startActivity
import io.legado.app.utils.toStringArray
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okio.use
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Connection
import org.jsoup.Jsoup
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import androidx.core.net.toUri
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig

/**
 * js扩展类, 在js中通过java变量调用
 * 添加方法，请更新文档/legado/app/src/main/assets/help/JsHelp.md
 * 所有对于文件的读写删操作都是相对路径,只能操作阅读缓存内的文件
 * /android/data/{package}/cache/...
 */
@Keep
@Suppress("unused")
interface JsExtensions : JsEncodeUtils {

    fun getSource(): BaseSource?
    fun getTag(): String?

    /**
     * N-03：同 key 合并并发调用，共享同一结果（复用 [JsConcurrency.singleFlight]）。
     * 用法：`java.singleFlight("k") { ... }`。
     */
    fun singleFlight(key: String, block: org.mozilla.javascript.Function): Any? {
        return runBlocking(context) {
            JsConcurrency.singleFlight.execute(key) { Box(JsConcurrency.invokeJs(block)) }.value
        }
    }

    /**
     * N-03：按 key 互斥执行，最大等待 [timeoutMs]（建议 ≤5000），超时抛可读异常，避免阻塞 Rhino 线程。
     * 用法：`java.lock("k", 5000) { ... }`。
     */
    fun lock(key: String, timeoutMs: Long, block: org.mozilla.javascript.Function): Any? {
        val nullMarker = Any()
        val result = runBlocking(context) {
            val mutex = JsConcurrency.mutexFor(key)
            withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
                mutex.withLock { JsConcurrency.invokeJs(block) ?: nullMarker }
            }
        }
        if (result == null) {
            throw IllegalStateException("lock($key) 等待超时(${timeoutMs}ms)")
        }
        return if (result === nullMarker) null else result
    }

    /**
     * N-03：节流闸门；距上次放行 ≥ [intervalMs] 才返回 true 并刷新时间戳。
     * 用法：`if (java.tick("k", 1000)) { ... }`。
     */
    fun tick(key: String, intervalMs: Long): Boolean = JsConcurrency.tick(key, intervalMs)

    private val context: CoroutineContext
        get() = rhinoContextOrNull?.coroutineContext ?: EmptyCoroutineContext

    /**
     * P0-S3 弹窗拦截开关：由批量流程（搜索/换源）协程树上的 SourceInteractionPolicy 决定，
     * 无 policy 挂载的调用面（单源调试等）恒为 false，弹窗全放行
     */
    private val blockSourceDialogs: Boolean
        get() = context[SourceInteractionPolicy]?.blockDialogs == true

    /**
     * P0-S3 弹窗拦截判定：被拦截时记日志并抛 SourceInteractionBlockedException
     */
    private fun requireSourceDialogAllowed(action: String) {
        if (!blockSourceDialogs) {
            return
        }
        AppLog.putDebugWithTag(
            AppLog.TAG_SOURCE_DIALOG,
            "blockedDialog action=$action ns=${SourceSandboxExtensions.nsShortLabel(getSource())}",
            null,
            AppLog.Level.INFO
        )
        throw SourceInteractionBlockedException(action)
    }

    /**
     * 访问网络,返回String
     */
    fun ajax(url: Any): String? {
        return ajax(url, null)
    }

    fun ajax(url: Any, callTimeout: Long?): String? {
        val urlStr = if (url is List<*>) {
            url.firstOrNull().toString()
        } else {
            url.toString()
        }
        val analyzeUrl = AnalyzeUrl(urlStr, source = getSource(), callTimeout = callTimeout, coroutineContext = context)
        return kotlin.runCatching {
            analyzeUrl.getStrResponse().body
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("ajax(${urlStr}) error\n${it.localizedMessage}", it)
        }.getOrElse {
            it.stackTraceStr
        }
    }

    /**
     * 并发访问网络
     */
    fun ajaxAll(urlList: Array<String>): Array<StrResponse> {
        return ajaxAll(urlList, false)
    }
    fun ajaxAll(urlList: Array<String>, skipRateLimit: Boolean): Array<StrResponse> {
        return runBlocking(context) {
            urlList.asFlow().mapAsync(AppConfig.searchThreadCount) { url ->
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = getSource(),
                    coroutineContext = coroutineContext
                )
                analyzeUrl.getStrResponseAwait(skipRateLimit = skipRateLimit)
            }.flowOn(IO).toList().toTypedArray()
        }
    }

    /**
     * 并发测试网络
     */
    fun ajaxTestAll(urlList: Array<String>, timeout: Int): Array<StrResponse> {
        return ajaxTestAll(urlList, timeout, false)
    }
    fun ajaxTestAll(urlList: Array<String>, timeout: Int, skipRateLimit: Boolean): Array<StrResponse> {
        return runBlocking(context) {
            urlList.asFlow().mapAsync(AppConfig.searchThreadCount) { url ->
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = getSource(),
                    coroutineContext = coroutineContext,
                    callTimeout = timeout.toLong()
                )
                analyzeUrl.getStrResponseAwait(isTest = true, skipRateLimit = skipRateLimit)
            }.flowOn(IO).toList().toTypedArray()
        }
    }


    /**
     * 访问网络,返回Response<String>
     */
    fun connect(urlStr: String): StrResponse {
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = getSource(),
            coroutineContext = context
        )
        return kotlin.runCatching {
            analyzeUrl.getStrResponse()
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("connect(${urlStr}) error\n${it.localizedMessage}", it)
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.stackTraceStr)
        }
    }

    fun connect(urlStr: String, header: String?): StrResponse {
        return connect(urlStr, header, null)
    }

    fun connect(urlStr: String, header: String?, callTimeout: Long?): StrResponse {
        val headerMap = GSON.fromJsonObject<Map<String, String>>(header).getOrNull()
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            headerMapF = headerMap,
            source = getSource(),
            callTimeout = callTimeout,
            coroutineContext = context
        )
        return kotlin.runCatching {
            analyzeUrl.getStrResponse()
        }.onFailure {
            rhinoContextOrNull?.ensureActive()
            AppLog.put("connect($urlStr,$header) error\n${it.localizedMessage}", it)
        }.getOrElse {
            StrResponse(analyzeUrl.url, it.stackTraceStr)
        }
    }

    /**
     * S-09：把已有字符串包装成 `StrResponse`（跨规则传递 / 离线调试 / 二次加工）。
     *
     * Rhino 按**参数个数**选重载，故必须写两个实体函数：
     * 若只写一个带默认参数的函数，两参调用会命中错重载导致 body 丢失。
     */
    fun strResponse(body: String?): StrResponse {
        return StrResponse("http://localhost/", body)
    }

    fun strResponse(url: String?, body: String?): StrResponse {
        return StrResponse(url ?: "http://localhost/", body)
    }

    fun webView(html: String?, url: String?, js: String?): String? {
        return webView(html, url, js, false)
    }

    /**
     * 使用webView访问网络
     * @param html 直接用webView载入的html, 如果html为空直接访问url
     * @param url html内如果有相对路径的资源不传入url访问不了
     * @param js 用来取返回值的js语句, 没有就返回整个源代码
     * @param cacheFirst 优先使用缓存,为true能提高访问速度
     * @return 返回js获取的内容
     */
    fun webView(html: String?, url: String?, js: String?, cacheFirst: Boolean): String? {
        if (isMainThread) {
            error("webView must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                cacheFirst = cacheFirst
            ).getStrResponse().body
        }
    }

    fun webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String): String? {
        return webViewGetSource(html, url, js, sourceRegex, false, 0)
    }
    fun webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String, cacheFirst: Boolean): String? {
        return webViewGetSource(html, url, js, sourceRegex, cacheFirst, 0)
    }

    /**
     * 使用webView获取资源url
     */
    fun webViewGetSource(
        html: String?,
        url: String?,
        js: String?,
        sourceRegex: String,
        cacheFirst: Boolean,
        delayTime:Long
    ): String? {
        if (isMainThread) {
            error("webViewGetSource must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                sourceRegex = sourceRegex,
                cacheFirst = cacheFirst,
                delayTime = delayTime
            ).getStrResponse().body
        }
    }

    fun webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, false, 0)
    }
    fun webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String, cacheFirst: Boolean): String? {
        return webViewGetOverrideUrl(html, url, js, overrideUrlRegex, cacheFirst, 0)
    }

    /**
     * 使用webView获取跳转url
     */
    fun webViewGetOverrideUrl(
        html: String?,
        url: String?,
        js: String?,
        overrideUrlRegex: String,
        cacheFirst: Boolean,
        delayTime:Long
    ): String? {
        if (isMainThread) {
            error("webViewGetOverrideUrl must be called on a background thread")
        }
        return runBlocking(context) {
            BackstageWebView(
                url = url,
                html = html,
                javaScript = js,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                overrideUrlRegex = overrideUrlRegex,
                cacheFirst = cacheFirst,
                delayTime = delayTime
            ).getStrResponse().body
        }
    }

    @JavascriptInterface
    fun openVideoPlayer(url: String, title: String) {
        openVideoPlayer(url, title, false)
    }

    /**
     * 打开内置视频播放器
     * @param url 视频播放链接
     * @param title 视频的标题
     * @param isFloat 是否悬浮窗打开
     */
    @JavascriptInterface
    fun openVideoPlayer(url: String, title: String, isFloat: Boolean) {
        SourceHelp.openVideoPlayer(getSource(), url, title, isFloat)
    }

    /**
     * 使用内置浏览器打开链接，手动验证网站防爬
     * @param url 要打开的链接
     * @param title 浏览器页面的标题
     */
    fun startBrowser(url: String, title: String) {
        return startBrowser(url, title, null)
    }

    fun startBrowser(url: String, title: String, html: String?) {
        rhinoContext.ensureActive()
        // P0-S3 弹窗拦截：批量流程（搜索/换源）协程树挂载 policy 时拒绝打开内置浏览器。
        // 与 startBrowserAwait 同语义——批处理中无人可操作浏览器，静默挂起比直接中断更糟。
        requireSourceDialogAllowed("打开浏览器")
        SourceVerificationHelp.startBrowser(getSource(), url, title, html=html)
    }

    /**
     * 使用内置浏览器打开链接，并等待网页结果
     */
    fun startBrowserAwait(url: String, title: String): StrResponse {
        return startBrowserAwait(url, title, true, null)
    }

    fun startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean): StrResponse {
        return startBrowserAwait(url, title, refetchAfterSuccess, null)
    }

    fun startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean, html: String?): StrResponse {
        rhinoContext.ensureActive()
        // P0-S3 弹窗拦截：批量流程（搜索/换源）协程树挂载 policy 时拒绝验证网页（无法输入，中断为必要语义）
        requireSourceDialogAllowed("验证网页")
        val pair = SourceVerificationHelp.getVerificationResult(
            getSource(), url, title, true, refetchAfterSuccess, html
        )
        val (url2, body) = pair
        return StrResponse(url2.ifEmpty { url }, body)
    }

    /**
     * 打开图片验证码对话框，等待返回验证结果
     */
    fun getVerificationCode(imageUrl: String): String {
        rhinoContext.ensureActive()
        // P0-S3 弹窗拦截：批量流程协程树挂载 policy 时拒绝验证码
        requireSourceDialogAllowed("验证码")
        return SourceVerificationHelp.getVerificationResult(getSource(), imageUrl, "", false).second
    }

    /**
     * 可从网络，本地文件(阅读私有数据目录相对路径)导入JavaScript脚本
     */
    @JavascriptInterface
    fun importScript(path: String): String {
        val result = when {
            path.startsWith("http") -> cacheFile(path)
            else -> readTxtFile(path)
        }
        if (result.isBlank()) throw NoStackTraceException("$path 内容获取失败或者为空")
        return result
    }

    /**
     * 缓存以文本方式保存的文件 如.js .txt等
     * @param urlStr 网络文件的链接
     * @return 返回缓存后的文件内容
     */
    @JavascriptInterface
    fun cacheFile(urlStr: String): String {
        return cacheFile(urlStr, 0)
    }

    /**
     * 缓存以文本方式保存的文件 如.js .txt等
     * @param saveTime 缓存时间，单位：秒
     */
    @JavascriptInterface
    fun cacheFile(urlStr: String, saveTime: Int): String {
        val key = md5Encode16(urlStr)
        val cachePath = CacheManager.get(key)
        return if (
            cachePath.isNullOrBlank() ||
            !getFile(cachePath).exists()
        ) {
            val path = downloadFile(urlStr)
            log("首次下载 $urlStr >> $path")
            CacheManager.put(key, path, saveTime)
            readTxtFile(path)
        } else {
            readTxtFile(cachePath)
        }
    }

    /**
     *js实现读取cookie
     */
    @JavascriptInterface
    fun getCookie(tag: String): String {
        return getCookie(tag, null)
    }

    @JavascriptInterface
    fun getCookie(tag: String, key: String?): String {
        return if (key != null) {
            CookieStore.getKey(tag, key)
        } else {
            CookieStore.getCookie(tag)
        }
    }

    /**
     * 下载文件
     * @param url 下载地址:可带参数type
     * @return 下载的文件相对路径
     */
    @JavascriptInterface
    fun downloadFile(url: String): String {
        rhinoContextOrNull?.ensureActive()
        val analyzeUrl = AnalyzeUrl(url, source = getSource(), coroutineContext = context)
        val type = analyzeUrl.type ?: UrlUtil.getSuffix(url)
        val fileName = "${MD5Utils.md5Encode16(url)}.${type}"
        // P0-S1 书源文件沙箱：命中沙箱则产物写 externalCache/source/{ns}/ 并返回相对沙箱根路径；否则走旧全局根，语义不变
        val target = SourceSandboxExtensions.resolveBookSourceFile(getSource(), fileName)
        val file = target?.file ?: File(FileUtils.getPath(File(FileUtils.getCachePath()), fileName))
        file.delete()
        analyzeUrl.getInputStream().use { iStream ->
            file.createFileReplace()
            try {
                file.outputStream().buffered().use { oStream ->
                    iStream.copyTo(oStream)
                }
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
        }
        return target?.relativePath ?: file.absolutePath.substring(FileUtils.getCachePath().length)
    }


    /**
     * 实现16进制字符串转文件
     * @param content 需要转成文件的16进制字符串
     * @param url 通过url里的参数来判断文件类型
     * @return 相对路径
     */
    @Deprecated(
        "Deprecated",
        ReplaceWith("downloadFile(url)")
    )
    @JavascriptInterface
    fun downloadFile(content: String, url: String): String {
        rhinoContextOrNull?.ensureActive()
        val type = AnalyzeUrl(url, source = getSource(), coroutineContext = context).type
            ?: return ""
        // P0-S1 书源文件沙箱：与单参版统一文件定位原语（同 md5 文件名 + 同沙箱解析），保留 hex 写盘语义
        val fileName = "${MD5Utils.md5Encode16(url)}.${type}"
        val target = SourceSandboxExtensions.resolveBookSourceFile(getSource(), fileName)
        val file = target?.file ?: File(
            FileUtils.getPath(
                FileUtils.createFolderIfNotExist(FileUtils.getCachePath()),
                fileName
            )
        )
        file.createFileReplace()
        HexUtil.decodeHex(content).let {
            if (it.isNotEmpty()) {
                file.writeBytes(it)
            }
        }
        return target?.relativePath ?: file.absolutePath.substring(FileUtils.getCachePath().length)
    }

    /**
     * js实现重定向拦截,网络访问get
     */
    fun get(urlStr: String, headers: Map<String, String>): Connection.Response {
        return get(urlStr, headers, null)
    }

    fun get(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .headers(requestHeaders)
                .method(Connection.Method.GET)
                .execute()
        }
        return response
    }

    /**
     * js实现重定向拦截,网络访问head,不返回Response Body更省流量
     */
    fun head(urlStr: String, headers: Map<String, String>): Connection.Response {
        return head(urlStr, headers, null)
    }

    fun head(urlStr: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .headers(requestHeaders)
                .method(Connection.Method.HEAD)
                .execute()
        }
        return response
    }

    /**
     * 网络访问post
     */
    fun post(urlStr: String, body: String, headers: Map<String, String>): Connection.Response {
        return post(urlStr, body, headers, null)
    }

    fun post(urlStr: String, body: String, headers: Map<String, String>, timeout: Int?): Connection.Response {
        val requestHeaders = if (getSource()?.enabledCookieJar == true) {
            headers.toMutableMap().apply { put(cookieJarHeader, "1") }
        } else headers
        val rateLimiter = ConcurrentRateLimiter(getSource())
        val response = rateLimiter.withLimitBlocking {
            rhinoContextOrNull?.ensureActive()
            Jsoup.connect(urlStr)
                .sslSocketFactory(SSLHelper.unsafeSSLSocketFactory)
                .timeout(timeout ?: 30000)
                .ignoreContentType(true)
                .followRedirects(false)
                .requestBody(body)
                .headers(requestHeaders)
                .method(Connection.Method.POST)
                .execute()
        }
        return response
    }

    /**
     * 二进制 POST（SD-01 扩展）：请求体是 gzip/加密字节流时使用。
     *
     * 为什么不能复用 [post]：jsoup 的 `requestBody(String)` 会在发送时按 UTF-8 重新编码，
     * 0x80 以上字节被改写成多字节序列 ⇒ `Content-Encoding: gzip` 的正文被破坏，
     * 且与按**原始字节**计算的签名/摘要（如 `x-ss-stub`）不再一致（上游直接返回空体 200）。
     *
     * 返回 [StrResponse]（`code()/body()/headers()`），与 [get]/[post] 的 Response 读取口径一致。
     */
    fun postBytes(urlStr: String, body: ByteArray, headers: Map<String, String>): StrResponse {
        val contentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", true) }
            ?.value
            ?.toMediaTypeOrNull()
        val builder = Request.Builder().url(urlStr).post(body.toRequestBody(contentType))
        headers.forEach { (name, value) ->
            if (!name.equals("Content-Type", true)) {
                builder.header(name, value)
            }
        }
        rhinoContextOrNull?.ensureActive()
        val response = okHttpClient.newCall(builder.build()).execute()
        return response.use { r ->
            // 先取原始字节再解码：二进制信封（TTEncrypt）经 `body()` 会失真，
            // 需要逐字节判定的调用方读 `bytes()`（SD 匿名注册）。
            val bytes = r.body?.bytes()
            StrResponse(r, bytes?.let { String(it, Charsets.UTF_8) }, bytes)
        }
    }

    /* Str转ByteArray */
    fun strToBytes(str: String): ByteArray {
        return str.toByteArray(charset("UTF-8"))
    }

    fun strToBytes(str: String, charset: String): ByteArray {
        return str.toByteArray(charset(charset))
    }

    /* ByteArray转Str */
    fun bytesToStr(bytes: ByteArray): String {
        return String(bytes, charset("UTF-8"))
    }

    fun bytesToStr(bytes: ByteArray, charset: String): String {
        return String(bytes, charset(charset))
    }

    /**
     * js实现base64解码,不能删
     */
    @JavascriptInterface
    fun base64Decode(str: String?): String {
        return Base64.decodeStr(str)
    }

    @JavascriptInterface
    fun base64Decode(str: String?, charset: String): String {
        return Base64.decodeStr(str, charset(charset))
    }

    @JavascriptInterface
    fun base64Decode(str: String, flags: Int): String {
        return EncoderUtils.base64Decode(str, flags)
    }

    fun base64DecodeToByteArray(str: String?): ByteArray? {
        if (str.isNullOrBlank()) {
            return null
        }
        return EncoderUtils.base64DecodeToByteArray(str, 0)
    }

    fun base64DecodeToByteArray(str: String?, flags: Int): ByteArray? {
        if (str.isNullOrBlank()) {
            return null
        }
        return EncoderUtils.base64DecodeToByteArray(str, flags)
    }

    @JavascriptInterface
    fun base64Encode(str: String): String? {
        return EncoderUtils.base64Encode(str, 2)
    }

    @JavascriptInterface
    fun base64Encode(str: String, flags: Int): String? {
        return EncoderUtils.base64Encode(str, flags)
    }

    /* HexString 解码为字节数组 */
    fun hexDecodeToByteArray(hex: String): ByteArray? {
        return HexUtil.decodeHex(hex)
    }

    /* hexString 解码为utf8String*/
    @JavascriptInterface
    fun hexDecodeToString(hex: String): String? {
        return HexUtil.decodeHexStr(hex)
    }

    /* utf8 编码为hexString */
    @JavascriptInterface
    fun hexEncodeToString(utf8: String): String? {
        return HexUtil.encodeHexStr(utf8)
    }

    /* ======================================================================
     * SD-01 通用密码原语（自用源调用；只含通用算法，无任何上游常量/业务逻辑）
     * 约束：不打印入参/出参；密钥仅内存（design §4）。
     * ==================================================================== */

    /** 十六进制字符串 → 字节数组（非法 hex 抛可读异常）。 */
    fun hexDecodeToBytes(hex: String): ByteArray = JsCryptoBridge.hexDecode(hex)

    /** 字节数组 → 小写十六进制字符串（新增重载，保留 String 版本）。 */
    fun hexEncodeToString(bytes: ByteArray): String = JsCryptoBridge.hexEncode(bytes)

    fun md5Hex(input: Any): String = JsCryptoBridge.md5Hex(input)

    fun sha512Hex(input: Any): String = JsCryptoBridge.sha512Hex(input)

    fun sm3Hex(input: Any): String = JsCryptoBridge.sm3Hex(input)

    fun sm3Bytes(input: Any): ByteArray = JsCryptoBridge.sm3Bytes(input)

    fun aesCbcEncrypt(input: Any, key: Any, iv: Any): ByteArray =
        JsCryptoBridge.aesCbcEncrypt(input, JsCryptoBridge.toBytes(key), JsCryptoBridge.toBytes(iv), true)

    fun aesCbcEncrypt(input: Any, key: Any, iv: Any, pkcs7: Boolean): ByteArray =
        JsCryptoBridge.aesCbcEncrypt(input, JsCryptoBridge.toBytes(key), JsCryptoBridge.toBytes(iv), pkcs7)

    fun aesCbcDecrypt(input: Any, key: Any, iv: Any): ByteArray =
        JsCryptoBridge.aesCbcDecrypt(input, JsCryptoBridge.toBytes(key), JsCryptoBridge.toBytes(iv), true)

    fun aesCbcDecrypt(input: Any, key: Any, iv: Any, pkcs7: Boolean): ByteArray =
        JsCryptoBridge.aesCbcDecrypt(input, JsCryptoBridge.toBytes(key), JsCryptoBridge.toBytes(iv), pkcs7)

    fun aesCtr(input: Any, key: Any, iv: Any): ByteArray =
        JsCryptoBridge.aesCtr(input, JsCryptoBridge.toBytes(key), JsCryptoBridge.toBytes(iv))

    fun gzip(input: Any): ByteArray = JsCryptoBridge.gzip(input)

    fun gunzip(input: Any): ByteArray = JsCryptoBridge.gunzip(input)

    fun randomBytes(n: Int): ByteArray = JsCryptoBridge.randomBytes(n)

    fun base64UrlNoPad(input: Any): String =
        JsCryptoBridge.base64UrlNoPad(JsCryptoBridge.toBytes(input))

    fun varintEncode(value: Long): ByteArray = JsCryptoBridge.varintEncode(value)

    fun varintDecode(input: Any): Long = JsCryptoBridge.varintDecode(JsCryptoBridge.toBytes(input))

    fun simonEncrypt(input: Any, key: Any): ByteArray =
        JsCryptoBridge.simonEncrypt(input, JsCryptoBridge.toBytes(key))

    fun simonDecrypt(input: Any, key: Any): ByteArray =
        JsCryptoBridge.simonDecrypt(input, JsCryptoBridge.toBytes(key))

    /**
     * 格式化时间
     */
    @JavascriptInterface
    fun timeFormatUTC(time: Long, format: String, sh: Int): String? {
        val utc = SimpleTimeZone(sh, "UTC")
        return SimpleDateFormat(format, Locale.getDefault()).run {
            timeZone = utc
            format(Date(time))
        }
    }

    /**
     * 时间格式化
     */
    @JavascriptInterface
    fun timeFormat(time: Long): String {
        return dateFormat.format(Date(time))
    }

    @JavascriptInterface
    fun encodeURI(str: String): String {
        return try {
            URLEncoder.encode(str, "UTF-8")
        } catch (e: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun encodeURI(str: String, enc: String): String {
        return try {
            URLEncoder.encode(str, enc)
        } catch (e: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun htmlFormat(str: String): String {
        return HtmlFormatter.formatKeepImg(str)
    }

    @JavascriptInterface
    fun t2s(text: String): String {
        return ChineseUtils.t2s(text)
    }

    @JavascriptInterface
    fun s2t(text: String): String {
        return ChineseUtils.s2t(text)
    }

    @JavascriptInterface
    fun getWebViewUA(): String {
        return WebSettings.getDefaultUserAgent(appCtx)
    }

//****************文件操作******************//

    /**
     * 获取本地文件
     * @param path 相对路径
     * @return File
     */
    fun getFile(path: String): File {
        // P0-S1 书源文件沙箱：BookSource 上下文且开关开启时收敛到 externalCache/source/{ns}/，越界抛 SecurityException
        SourceSandboxExtensions.resolveBookSourceFile(getSource(), path)?.let { return it.file }
        val cachePath = appCtx.externalCache.absolutePath
        val aPath = if (path.startsWith(File.separator)) {
            cachePath + path
        } else {
            cachePath + File.separator + path
        }
        val file = File(aPath)
        val safePath = File(appCtx.externalCache.parent!!).canonicalPath
        // T0-06：前缀判定补分隔符（原 startsWith 无分隔符 ⇒ `/cacheEvil` 可越界）
        if (!SandboxPathGuard.isInside(safePath, file.canonicalPath)) {
            throw SecurityException("非法路径")
        }
        return file
    }

    fun readFile(path: String): ByteArray? {
        val file = getFile(path)
        if (file.exists()) {
            return file.readBytes()
        }
        return null
    }

    @JavascriptInterface
    fun readTxtFile(path: String): String {
        val file = getFile(path)
        if (file.exists()) {
            val charsetName = EncodingDetect.getEncode(file)
            return String(file.readBytes(), charset(charsetName))
        }
        return ""
    }

    @JavascriptInterface
    fun readTxtFile(path: String, charsetName: String): String {
        val file = getFile(path)
        if (file.exists()) {
            return String(file.readBytes(), charset(charsetName))
        }
        return ""
    }

    /**
     * 删除本地文件
     */
    @JavascriptInterface
    fun deleteFile(path: String): Boolean {
        val file = getFile(path)
        // P0-S1 书源文件沙箱：删除前校验整个子树在沙箱内（防符号链接/嵌套逃逸）；无沙箱上下文时 no-op
        SourceSandboxExtensions.requireContainedTree(getSource(), file)
        // 破坏性操作加严：空路径会解析成缓存根、`..` 会落到父目录，二者都不得删除（沙箱默认关闭时唯一防线）
        if (!JsFileDeletePolicy.isDeletable(
                cacheRootCanonicalPath = appCtx.externalCache.canonicalPath,
                targetCanonicalPath = file.canonicalPath,
                rawPath = path,
            )
        ) {
            throw SecurityException("非法路径")
        }
        return FileUtils.delete(file, true)
    }

    /**
     * js实现Zip压缩文件解压
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unzipFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * js实现7Zip压缩文件解压
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun un7zFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * js实现Rar压缩文件解压
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unrarFile(zipPath: String): String {
        return unArchiveFile(zipPath)
    }

    /**
     * js实现压缩文件解压
     * @param zipPath 相对路径
     * @return 相对路径
     */
    @JavascriptInterface
    fun unArchiveFile(zipPath: String): String {
        if (zipPath.isEmpty()) return ""
        val zipFile = getFile(zipPath)
        // P0-S1 书源文件沙箱：解压临时目录与产物收敛到沙箱内 ArchiveTemp/{md5}，解压后校验子树；无沙箱上下文走旧全局根
        val sandboxRoot = SourceSandboxExtensions.bookSourceFileRoot(getSource())
        return if (sandboxRoot != null) {
            val tempFolder = BookSourceFileAccessPolicy.resolvePath(sandboxRoot, ArchiveUtils.TEMP_FOLDER_NAME)
            ArchiveUtils.deCompress(zipFile.absolutePath, tempFolder.file.absolutePath)
            val outputRelativePath = ArchiveUtils.TEMP_FOLDER_NAME + File.separator + MD5Utils.md5Encode16(zipFile.name)
            val outputDir = BookSourceFileAccessPolicy.resolvePath(sandboxRoot, outputRelativePath)
            SourceSandboxExtensions.requireContainedTree(getSource(), outputDir.file)
            outputRelativePath
        } else {
            ArchiveUtils.deCompress(zipFile.absolutePath)
            ArchiveUtils.TEMP_FOLDER_NAME + File.separator + MD5Utils.md5Encode16(zipFile.name)
        }
    }

    /**
     * js实现文件夹内所有文本文件读取
     * @param path 文件夹相对路径
     * @return 所有文件字符串换行连接
     */
    @JavascriptInterface
    fun getTxtInFolder(path: String): String {
        if (path.isEmpty()) return ""
        val folder = getFile(path)
        val contents = StringBuilder()
        folder.listFiles().let {
            if (it != null) {
                for (f in it) {
                    val charsetName = EncodingDetect.getEncode(f)
                    contents.append(String(f.readBytes(), charset(charsetName)))
                        .append("\n")
                }
                contents.deleteCharAt(contents.length - 1)
            }
        }
        FileUtils.delete(folder.absolutePath)
        return contents.toString()
    }

    /**
     * 获取网络zip文件里面的数据
     * @param url zip文件的链接或十六进制字符串
     * @param path 所需获取文件在zip内的路径
     * @return zip指定文件的数据
     */
    @JavascriptInterface
    fun getZipStringContent(url: String, path: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    @JavascriptInterface
    fun getZipStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = getZipByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 获取网络zip文件里面的数据
     * @param url zip文件的链接或十六进制字符串
     * @param path 所需获取文件在zip内的路径
     * @return zip指定文件的数据
     */
    @JavascriptInterface
    fun getRarStringContent(url: String, path: String): String {
        val byteArray = getRarByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    @JavascriptInterface
    fun getRarStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = getRarByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 获取网络7zip文件里面的数据
     * @param url 7zip文件的链接或十六进制字符串
     * @param path 所需获取文件在7zip内的路径
     * @return zip指定文件的数据
     */
    @JavascriptInterface
    fun get7zStringContent(url: String, path: String): String {
        val byteArray = get7zByteArrayContent(url, path) ?: return ""
        val charsetName = EncodingDetect.getEncode(byteArray)
        return String(byteArray, Charset.forName(charsetName))
    }

    @JavascriptInterface
    fun get7zStringContent(url: String, path: String, charsetName: String): String {
        val byteArray = get7zByteArrayContent(url, path) ?: return ""
        return String(byteArray, Charset.forName(charsetName))
    }

    /**
     * 获取网络zip文件里面的数据
     * @param url zip文件的链接或十六进制字符串
     * @param path 所需获取文件在zip内的路径
     * @return zip指定文件的数据
     */
    fun getZipByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }
        val bos = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry: ZipEntry
            while (zis.nextEntry.also { entry = it } != null) {
                if (entry.name.equals(path)) {
                    zis.use { it.copyTo(bos) }
                    return bos.toByteArray()
                }
                entry = zis.nextEntry
            }
        }

        log("getZipContent 未发现内容")
        return null
    }

    /**
     * 获取网络Rar文件里面的数据
     * @param url Rar文件的链接或十六进制字符串
     * @param path 所需获取文件在Rar内的路径
     * @return Rar指定文件的数据
     */
    fun getRarByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }

        return ByteArrayInputStream(bytes).use {
            LibArchiveUtils.getByteArrayContent(it, path)
        }
    }

    /**
     * 获取网络7zip文件里面的数据
     * @param url 7zip文件的链接或十六进制字符串
     * @param path 所需获取文件在7zip内的路径
     * @return 7zip指定文件的数据
     */
    fun get7zByteArrayContent(url: String, path: String): ByteArray? {
        val bytes = if (url.isAbsUrl()) {
            AnalyzeUrl(url, source = getSource(), coroutineContext = context).getByteArray()
        } else {
            HexUtil.decodeHex(url)
        }

        return ByteArrayInputStream(bytes).use {
            LibArchiveUtils.getByteArrayContent(it, path)
        }
    }


//******************文件操作************************//

    /**
     * 解析字体Base64数据,返回字体解析类
     */
    @Deprecated(
        "Deprecated",
        ReplaceWith("queryTTF(data)")
    )
    fun queryBase64TTF(data: String?): QueryTTF? {
        log("queryBase64TTF(String)方法已过时,并将在未来删除；请无脑使用queryTTF(Any)替代，新方法支持传入 url、本地文件、base64、ByteArray 自动判断&自动缓存，特殊情况需禁用缓存请传入第二可选参数false:Boolean")
        return queryTTF(data)
    }

    /**
     * 返回字体解析类
     * @param data 支持url,本地文件,base64,ByteArray,自动判断,自动缓存
     * @param useCache 可选开关缓存,不传入该值默认开启缓存
     */
    @OptIn(ExperimentalStdlibApi::class)
    fun queryTTF(data: Any?, useCache: Boolean): QueryTTF? {
        try {
            var key: String? = null
            var qTTF: QueryTTF?
            when (data) {
                is String -> {
                    if (useCache) {
                        key = MessageDigest.getInstance("SHA-256").digest(data.toByteArray())
                            .toHexString()
                        qTTF = AppCacheManager.getQueryTTF(key)
                        if (qTTF != null) return qTTF
                    }
                    val font: ByteArray? = when {
                        data.isAbsUrl() -> AnalyzeUrl(
                            data,
                            source = getSource(),
                            coroutineContext = context
                        ).getByteArray()

                        else -> base64DecodeToByteArray(data)
                    }
                    font ?: return null
                    qTTF = QueryTTF(font)
                }

                is ByteArray -> {
                    if (useCache) {
                        key = MessageDigest.getInstance("SHA-256").digest(data).toHexString()
                        qTTF = AppCacheManager.getQueryTTF(key)
                        if (qTTF != null) return qTTF
                    }
                    qTTF = QueryTTF(data)
                }

                else -> return null
            }
            if (key != null) AppCacheManager.put(key, qTTF)
            return qTTF
        } catch (e: Exception) {
            AppLog.put("[queryTTF] 获取字体处理类出错", e)
            throw e
        }
    }

    fun queryTTF(data: Any?): QueryTTF? {
        return queryTTF(data, true)
    }

    /**
     * @param text 包含错误字体的内容
     * @param errorQueryTTF 错误的字体
     * @param correctQueryTTF 正确的字体
     * @param filter 删除 errorQueryTTF 中不存在的字符
     */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?,
        filter: Boolean
    ): String {
        if (errorQueryTTF == null || correctQueryTTF == null) return text
        val contentArray = text.toStringArray() //这里不能用toCharArray,因为有些文字占多个字节
        val intArray = IntArray(1)
        contentArray.forEachIndexed { index, s ->
            val oldCode = s.codePointAt(0)
            // 忽略正常的空白字符
            if (errorQueryTTF.isBlankUnicode(oldCode)) {
                return@forEachIndexed
            }
            // 删除轮廓数据不存在的字符
            var glyf = errorQueryTTF.getGlyfByUnicode(oldCode)  // 轮廓数据不存在
            if (errorQueryTTF.getGlyfIdByUnicode(oldCode) == 0) glyf = null // 轮廓数据指向保留索引0
            if (filter && (glyf == null)) {
                contentArray[index] = ""
                return@forEachIndexed
            }
            // 使用轮廓数据反查Unicode
            val code = correctQueryTTF.getUnicodeByGlyf(glyf)
            if (code != 0) {
                intArray[0] = code
                contentArray[index] = String(intArray, 0, 1)
            }
        }
        return contentArray.joinToString("")
    }

    /**
     * @param text 包含错误字体的内容
     * @param errorQueryTTF 错误的字体
     * @param correctQueryTTF 正确的字体
     */
    fun replaceFont(
        text: String,
        errorQueryTTF: QueryTTF?,
        correctQueryTTF: QueryTTF?
    ): String {
        return replaceFont(text, errorQueryTTF, correctQueryTTF, false)
    }


    /**
     * 章节数转数字
     */
    @JavascriptInterface
    fun toNumChapter(s: String?): String? {
        s ?: return null
        val matcher = AppPattern.titleNumPattern.matcher(s)
        if (matcher.find()) {
            val intStr = StringUtils.stringToInt(matcher.group(2))
            return "${matcher.group(1)}${intStr}${matcher.group(3)}"
        }
        return s
    }


    fun toURL(urlStr: String): JsURL {
        return JsURL(urlStr)
    }

    fun toURL(url: String, baseUrl: String? = null): JsURL {
        return JsURL(url, baseUrl)
    }

    /**
     * 弹窗提示
     */
    fun toast(msg: Any?) {
        rhinoContextOrNull?.ensureActive()
        // P0-S3 弹窗拦截：批量流程静默+记日志（toast 中断会让"提示后继续"的正常源崩溃，D4 裁决不抛）
        if (blockSourceDialogs) {
            AppLog.putDebugWithTag(
                AppLog.TAG_SOURCE_DIALOG,
                "blockedDialog action=toast ns=${SourceSandboxExtensions.nsShortLabel(getSource())}",
                null,
                AppLog.Level.INFO
            )
            return
        }
        appCtx.toastOnUi("${getTag()}: ${msg.toString()}")
    }

    /**
     * 弹窗提示 停留时间较长
     */
    fun longToast(msg: Any?) {
        rhinoContextOrNull?.ensureActive()
        // P0-S3 弹窗拦截：同 toast 静默+记日志
        if (blockSourceDialogs) {
            AppLog.putDebugWithTag(
                AppLog.TAG_SOURCE_DIALOG,
                "blockedDialog action=longToast ns=${SourceSandboxExtensions.nsShortLabel(getSource())}",
                null,
                AppLog.Level.INFO
            )
            return
        }
        appCtx.longToastOnUi("${getTag()}: ${msg.toString()}")
    }

    /**
     * 输出调试日志
     */
    fun log(msg: Any?): Any? {
        rhinoContextOrNull?.ensureActive()
        getSource()?.let {
            Debug.log(it.getKey(), msg.toString())
        } ?: Debug.log(msg.toString())
        AppLog.putDebug("${getTag() ?: "源"}调试输出: $msg")
        return msg
    }

    /**
     * 输出对象类型
     */
    fun logType(any: Any?) {
        if (any == null) {
            log("null")
        } else {
            log(any.javaClass.name)
        }
    }

    /**
     * 生成UUID
     */
    @JavascriptInterface
    fun randomUUID(): String {
        return UUID.randomUUID().toString()
    }

    @JavascriptInterface
    fun androidId(): String {
        return AppConst.androidId
    }

    @JavascriptInterface
    fun openUrl(url: String) {
        openUrl(url, null)
    }

    /**
     * 打开应用跳转或者网页
     * @param mimeType 指定应用类型
     */
    @JavascriptInterface
    fun openUrl(url: String, mimeType: String? = null) {
        require(url.length < 64 * 1024) { "openUrl parameter url too long" }
        rhinoContextOrNull?.ensureActive()
        if (url.startsWith("legado://") || url.startsWith("yuedu://")) {
            appCtx.startActivity<OnLineImportActivity> {
                data = url.toUri()
            }
            return
        }
        val source = getSource() ?: throw NoStackTraceException("openUrl source cannot be null")
        appCtx.startActivity<OpenUrlConfirmActivity> {
            putExtra("uri", url)
            putExtra("mimeType", mimeType)
            putExtra("sourceOrigin", source.getKey())
            putExtra("sourceName", source.getTag())
            putExtra("sourceType", source.getSourceType())
        }
    }

    /**
     * 获取阅读配置
     */
    @JavascriptInterface
    fun getReadBookConfig(): String {
        return GSON.toJson(ReadBookConfig.durConfig)
    }

    fun getReadBookConfigMap(): Map<String, Any> {
        return ReadBookConfig.durConfig.toMap()
    }

    /**
     * 获取主题模式
     */
    @JavascriptInterface
    fun getThemeMode(): String {
        return AppConfig.themeMode ?: "0"
    }

    /**
     * 获取主题配置
     */
    @JavascriptInterface
    fun getThemeConfig(): String {
        val themeConfig = ThemeConfig.getDurConfig(appCtx)
        return GSON.toJson(themeConfig)
    }

    fun getThemeConfigMap(): Map<String, Any?> {
        return ThemeConfig.getDurConfig(appCtx).toMap()
    }

}

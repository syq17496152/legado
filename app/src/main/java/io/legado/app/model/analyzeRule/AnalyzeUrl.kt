package io.legado.app.model.analyzeRule

import android.annotation.SuppressLint
import androidx.annotation.Keep
import androidx.media3.common.MediaItem
import cn.hutool.core.codec.PercentCodec
import cn.hutool.core.net.RFC3986
import cn.hutool.core.util.HexUtil
import com.bumptech.glide.load.model.GlideUrl
import com.google.gson.annotations.SerializedName
import com.script.buildScriptBindings
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppConst.UA_NAME
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.ConcurrentRateLimiter
import io.legado.app.help.JsExtensions
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.glide.GlideHeaders
import io.legado.app.help.http.BackstageWebView
import io.legado.app.help.webView.WebViewPool
import io.legado.app.help.http.CookieManager
import io.legado.app.help.http.CookieManager.mergeCookies
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.HttpErrorClassifier
import io.legado.app.help.http.ProxyHeaderPolicy
import io.legado.app.help.http.RequestMethod
import io.legado.app.help.http.SingleFlightExecutor
import io.legado.app.help.video.VideoUrlExtractor
import io.legado.app.help.http.StrResponse
import io.legado.app.help.http.TtsRedirectInterceptor
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.get
import io.legado.app.help.http.getProxyClient
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.AutoTaskContext
import io.legado.app.help.http.newCallStrResponse
import io.legado.app.help.http.autoTaskTag
import io.legado.app.help.http.postForm
import io.legado.app.help.http.postJson
import io.legado.app.help.http.postMultipart
import io.legado.app.help.source.getShareScope
import io.legado.app.help.source.scriptCacheObject
import io.legado.app.help.source.withBookSourceClassPolicy
import io.legado.app.model.Debug
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.decodeBase64DataUrlBytes
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.get
import io.legado.app.utils.isJson
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.isXml
import io.legado.app.utils.parseIpsFromString
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.max

/**
 * Created by GKF on 2018/1/24.
 * 搜索URL规则解析
 */
@Suppress("unused", "MemberVisibilityCanBePrivate")
@Keep
@SuppressLint("DefaultLocale")
class AnalyzeUrl(
    private val mUrl: String,
    private val key: String? = null,
    private val page: Int? = null,
    private val speakText: String? = null,
    private val speakSpeed: Int? = null,
    private val currentToneID: String? = null,
    private val currentSpeakerName: String? = null,
    private val currentEmotionName: String? = null,
    private val currentEmotionTag: String? = null,
    private val currentSpeechRouteJson: String? = null,
    private var baseUrl: String = "",
    private val source: BaseSource? = null,
    private val ruleData: RuleDataInterface? = null,
    private val chapter: BookChapter? = null,
    private val readTimeout: Long? = null,
    private val callTimeout: Long? = null,
    private var coroutineContext: CoroutineContext = EmptyCoroutineContext,
    headerMapF: Map<String, String>? = null,
    hasLoginHeader: Boolean = true,
    private val infoMap: MutableMap<String, String>? = null,
    // Archive UI 迁移（Phase 0 地基补齐）：WebView 复用池作用域（GLOBAL/DISCOVERY/RSS）
    private val webViewPoolScope: WebViewPool.Scope = WebViewPool.Scope.GLOBAL
) : JsExtensions {
    constructor(mUrl: String) : this(mUrl, null)

    var ruleUrl = ""
        private set
    var url: String = ""
        private set
    var type: String? = null
        private set
    val headerMap = LinkedHashMap<String, String>()
    private var body: String? = null
    var urlNoQuery: String = ""
        private set
    private var encodedForm: String? = null
    private var encodedQuery: String? = null
    private var charset: String? = null
    private var method = RequestMethod.GET
    private var proxy: String? = null
    private var retry: Int = 0
    // N-03：URL 选项级单请求超时 / 是否跟随重定向（仅作用于本次请求，不改全局）
    private var urlOptionTimeout: Long? = null
    private var urlOptionFollowRedirects: Boolean? = null
    private var networkRetryCount: Int = 0  // P2-3.1: 网络异常自动重试计数器（最多1次）
    private var useWebView: Boolean = false
    private var webJs: String? = null
    private var bodyJs: String? = null
    private var dnsIp: String? = null
    private val enabledCookieJar = source?.enabledCookieJar == true
    private val domain: String
    private var webViewDelayTime: Long = 0
    // 链接选项里的媒体嗅探正则（见 UrlOption.sourceRegex）；调用方未显式传 sourceRegex 时兜底使用
    private var optionSourceRegex: String? = null
    private val concurrentRateLimiter = ConcurrentRateLimiter(source)

    // 服务器ID
    var serverID: Long? = null
        private set

    init {
        coroutineContext = coroutineContext.minusKey(ContinuationInterceptor)
        val urlMatcher = paramPattern.matcher(baseUrl)
        if (urlMatcher.find()) baseUrl = baseUrl.substring(0, urlMatcher.start())
        (headerMapF ?: runScriptWithContext(coroutineContext) {
            source?.getHeaderMap(hasLoginHeader)
        })?.let {
            headerMap.putAll(it)
            // T0-05：proxy 头必须大小写不敏感地剥离（只认小写会把 Proxy/PROXY 当普通头外发）
            proxy = ProxyHeaderPolicy.extractProxy(headerMap)
        }
        initUrl()
        domain = NetworkUtils.getSubDomain(source?.getKey() ?: url)
    }

    /**
     * 处理url
     */
    fun initUrl() {
        ruleUrl = mUrl
        //执行@js,<js></js>
        analyzeJs()
        //替换参数
        replaceKeyPageJs()
        //处理URL
        analyzeUrl()
    }

    /**
     * 执行@js,<js></js>
     */
    private fun analyzeJs() {
        var start = 0
        val jsMatcher = AppPattern.JS_PATTERN.matcher(ruleUrl)
        var result = ruleUrl
        while (jsMatcher.find()) {
            if (jsMatcher.start() > start) {
                ruleUrl.substring(start, jsMatcher.start()).trim().let {
                    if (it.isNotEmpty()) {
                        result = it.replace("@result", result)
                    }
                }
            }
            result = evalJS(jsMatcher.group(2) ?: jsMatcher.group(1), result).toString()
            start = jsMatcher.end()
        }
        if (ruleUrl.length > start) {
            ruleUrl.substring(start).trim().let {
                if (it.isNotEmpty()) {
                    result = it.replace("@result", result)
                }
            }
        }
        ruleUrl = result
    }

    /**
     * 替换关键字,页数,JS
     */
    private fun replaceKeyPageJs() { //先替换内嵌规则再替换页数规则，避免内嵌规则中存在大于小于号时，规则被切错
        //js
        if (ruleUrl.contains("{{") && ruleUrl.contains("}}")) {
            val analyze = RuleAnalyzer(ruleUrl) //创建解析
            //替换所有内嵌{{js}}
            val url = analyze.innerRule("{{", "}}") {
                val jsEval = evalJS(it) ?: ""
                when (jsEval) {
                    is String -> jsEval
                    is Double if jsEval % 1.0 == 0.0 -> String.format("%.0f", jsEval)
                    else -> jsEval.toString()
                }
            }
            if (url.isNotEmpty()) ruleUrl = url
        }
        //page
        page?.let {
            val matcher = pagePattern.matcher(ruleUrl)
            while (matcher.find()) {
                val pages = matcher.group(1)!!.split(",")
                ruleUrl = ruleUrl.replace(
                    matcher.group(),
                    AnalyzeUrlParams.selectPage(pages, page).trim { it <= ' ' }
                )
            }
        }
    }

    /**
     * 解析Url
     */
    private fun analyzeUrl() {
        //replaceKeyPageJs已经替换掉额外内容，此处url是基础形式，可以直接切首个‘,’之前字符串。
        val urlMatcher = paramPattern.matcher(ruleUrl)
        val urlNoOption =
            if (urlMatcher.find()) ruleUrl.substring(0, urlMatcher.start()) else ruleUrl
        url = NetworkUtils.getAbsoluteURL(baseUrl, urlNoOption)
        NetworkUtils.getBaseUrl(url)?.let {
            baseUrl = it
        }
        if (urlNoOption.length != ruleUrl.length) {
            val urlOptionStr = ruleUrl.substring(urlMatcher.end())
            if (Regex("[\"']resolveIp[\"']").containsMatchIn(urlOptionStr)) {
                AppLog.putDebugWithTag(
                    AppLog.TAG_ANALYZE,
                    "UrlOption: legacy alias resolveIp detected, legacy source compat active, path=${url.take(50)}",
                    level = AppLog.Level.INFO
                )
            }
            var urlOption = GSONStrict.fromJsonObject<UrlOption>(urlOptionStr).getOrNull()
            if (urlOption == null) {
                urlOption = GSON.fromJsonObject<UrlOption>(urlOptionStr).getOrNull()
                if (urlOption != null) {
                    log("链接参数 JSON 格式不规范，请改为规范格式")
                } else {
                    // P2-3.2: 两种模式都解析失败，记录警告不阻塞播放
                    // log-compliance-cleanup 2.3: 裸 Log.d 收编 AppLog（recordLog 关时 ERROR 仍输出 logcat）
                    AppLog.putDebugWithTag(
                        AppLog.TAG_ANALYZE,
                        "链接参数解析失败: optionLen=${urlOptionStr.length}, path=${url.take(50)}",
                        level = AppLog.Level.ERROR
                    )
                }
            }
            urlOption?.let { option ->
                option.getMethod()?.let {
                    // core-flow-test-coverage §八 #2 新发现：本项目 okhttp 的 `RequestMethod`
                    // 枚举**仅 GET/POST/HEAD**（PUT/PATCH/DELETE 不存在）⇒ "PUT" 落 else 被当作 GET。
                    // 完整 PUT 支持需替换 method 表述类型（约 10 处），已登记为独立后续项（issues-found）。
                    method = when (it.uppercase()) {
                        "POST" -> RequestMethod.POST
                        "HEAD" -> RequestMethod.HEAD
                        else -> RequestMethod.GET
                    }
                }
                option.getHeaderMap()?.forEach { entry ->
                    headerMap[entry.key.toString()] = entry.value.toString()
                }
                option.getBody()?.let {
                    body = it
                }
                type = option.getType()
                charset = option.getCharset()
                retry = option.getRetry()
                useWebView = option.useWebView()
                webJs = option.getWebJs()
                bodyJs = option.getBodyJs()
                dnsIp = option.getDnsIp()
                // 规则 JSON 不可信：负数会让 OkHttp 抛异常、0/超大值等于永不超时，统一清洗
                UrlOptionTimeoutPolicy.sanitize(option.getTimeout())?.let { urlOptionTimeout = it }
                option.getFollowRedirects()?.let { urlOptionFollowRedirects = it }
                if (!dnsIp.isNullOrBlank()) {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_ANALYZE,
                        "UrlOption: dnsIp applied, value=${dnsIp!!.take(30)}",
                        level = AppLog.Level.INFO
                    )
                }
                option.getJs()?.let { jsStr ->
                    evalJS(jsStr, url)?.toString()?.let {
                        url = it
                    }
                }
                serverID = option.getServerID()
                webViewDelayTime = max(0, option.getWebViewDelayTime() ?: 0)
                optionSourceRegex = option.getSourceRegex()
            }
        }
        urlNoQuery = url
        when (method) {
            RequestMethod.POST -> body?.let {
                if (!it.isJson() && !it.isXml() && headerMap["Content-Type"].isNullOrEmpty()) {
                    analyzeFields(it)
                }
            }

            else -> {
                val pos = url.indexOf('?')
                if (pos != -1) {
                    analyzeQuery(url.substring(pos + 1))
                    urlNoQuery = url.substring(0, pos)
                }
            }
        }
    }

    /**
     * 解析QueryMap <key>=<value>
     * name=
     * name=name
     * name=<BASE64> eg name=bmFtZQ==
     */
    private fun analyzeFields(fieldsTxt: String) {
        encodedForm = encodeParams(fieldsTxt, charset, false)
    }

    private fun analyzeQuery(query: String) {
        encodedQuery = encodeParams(query, charset, true)
    }

    private fun encodeParams(params: String, charset: String?, isQuery: Boolean): String {
        val checkEncoded = charset.isNullOrEmpty()
        val cs = AnalyzeUrlParams.resolveCharset(charset)
        if (isQuery && cs != null) {
            if (NetworkUtils.encodedQuery(params)) {
                return params
            }
            return queryEncoder.encode(params, cs)
        }
        val len = params.length
        val sb = StringBuilder()
        var pos = 0
        while (pos <= len) {
            if (sb.isNotEmpty()) {
                sb.append("&")
            }
            var ampOffset = params.indexOf("&", pos)
            if (ampOffset == -1) {
                ampOffset = len
            }
            val eqOffset = params.indexOf("=", pos)
            val key: String
            val value: String?
            if (eqOffset == -1 || eqOffset > ampOffset) {
                key = params.substring(pos, ampOffset)
                value = null
            } else {
                key = params.substring(pos, eqOffset)
                value = params.substring(eqOffset + 1, ampOffset)
            }
            sb.appendEncoded(key, checkEncoded, cs)
            if (value != null) {
                sb.append("=")
                sb.appendEncoded(value, checkEncoded, cs)
            }
            pos = ampOffset + 1
        }
        return sb.toString()
    }

    private fun StringBuilder.appendEncoded(
        value: String,
        checkEncoded: Boolean,
        charset: Charset?
    ) {
        if (checkEncoded && NetworkUtils.encodedForm(value)) {
            append(value)
        } else if (charset == null) {
            append(EncoderUtils.escape(value))
        } else {
            append(URLEncoder.encode(value, charset))
        }
    }


    /**
     * 执行JS
     */
    fun evalJS(jsStr: String, result: Any? = null): Any? {
        // P0-S4 书源类策略包裹（D5 观察放行/D11 实拦）+ P0-S2 cache 按源命名空间
        return source.withBookSourceClassPolicy {
            val bindings = buildScriptBindings { bindings ->
                bindings["java"] = this
                bindings["baseUrl"] = baseUrl
                bindings["cookie"] = CookieStore
                bindings["cache"] = source.scriptCacheObject()
                bindings["page"] = page
                bindings["key"] = key
                bindings["speakText"] = speakText
                bindings["speakSpeed"] = speakSpeed
                bindings["currentToneID"] = currentToneID
                bindings["currentSpeakerName"] = currentSpeakerName
                bindings["currentEmotionName"] = currentEmotionName
                bindings["currentEmotionTag"] = currentEmotionTag
                bindings["currentSpeechRouteJson"] = currentSpeechRouteJson
                bindings["book"] = ruleData as? Book
                bindings["source"] = source
                bindings["result"] = result
                bindings["infoMap"] = infoMap
            }
            val sharedScope = source?.getShareScope(coroutineContext)
            val scope = if (sharedScope == null) {
                RhinoScriptEngine.getRuntimeScope(bindings)
            } else {
                bindings.apply {
                    prototype = sharedScope
                }
            }
            RhinoScriptEngine.eval(jsStr, scope, coroutineContext)
        }
    }

    fun put(key: String, value: String): String {
        if (key == "bookName" || key == "title") {
            Debug.log("≡变量 $key 在特定情况下会被覆盖，建议使用其他键名")
        }
        chapter?.putVariable(key, value)
            ?: ruleData?.putVariable(key, value)
        return value
    }

    fun get(key: String): String {
        when (key) {
            "bookName" -> (ruleData as? Book)?.let {
                return it.name
            }

            "title" -> chapter?.let {
                return it.title
            }
        }
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    /**
     * 访问网站,返回StrResponse
     *
     * W3-4.4（R-NS-03）：纯 GET（非 WebView、无 body/JS 改写、非调试）走单飞，
     * 同 URL + 同源 + 同 headers 的并发请求只发一次；其余形态行为不变。
     */
    suspend fun getStrResponseAwait(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
        isTest: Boolean = false,
        skipRateLimit: Boolean = false
    ): StrResponse {
        if (type != null) {
            return StrResponse(url, HexUtil.encodeHexStr(getByteArrayAwait()))
        }
        val flightKey = singleFlightKey(isTest)
        if (flightKey != null) {
            return strSingleFlight.execute(flightKey) {
                requestStrResponse(jsStr, sourceRegex, useWebView, isTest, skipRateLimit)
            }
        }
        return requestStrResponse(jsStr, sourceRegex, useWebView, isTest, skipRateLimit)
    }

    /** 实际发请求（限流可选）；单飞与普通路径共用，避免两套入口漂移。 */
    private suspend fun requestStrResponse(
        jsStr: String?,
        sourceRegex: String?,
        useWebView: Boolean,
        isTest: Boolean,
        skipRateLimit: Boolean
    ): StrResponse {
        if (skipRateLimit) {
            return executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
        }
        return concurrentRateLimiter.withLimit {
            executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
        }
    }

    /**
     * 单飞 key：只在「结果完全由 URL/源标识/headers 决定且无副作用」时返回非空。
     * - POST/HEAD、WebView（JS 副作用）、调试请求、data URI、body/bodyJs 改写一律不合并；
     * - headers 排序后入 key ⇒ 不同登录态/自定义头不会误合并。
     */
    private fun singleFlightKey(isTest: Boolean): String? {
        if (isTest) return null
        if (method != RequestMethod.GET) return null
        if (useWebView) return null
        if (type != null) return null
        if (!encodedForm.isNullOrEmpty() || !body.isNullOrBlank()) return null
        if (bodyJs != null) return null
        return buildString(128) {
            append(source?.getKey() ?: "").append('\u0001')
            append(url).append('\u0001')
            headerMap.toSortedMap().forEach { (k, v) ->
                append(k).append('=').append(v).append('\u0001')
            }
        }
    }

    private suspend fun executeStrRequest(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
        isTest: Boolean = false
    ): StrResponse {
        setCookie()
        // W1-2.4：任务上下文（若有）打到每条请求上，Cookie 拦截器据此走任务级容器
        val autoTaskId = AutoTaskContext.currentTaskId()
        val startTime = System.currentTimeMillis()
        AppLog.putDebugWithTag(AppLog.TAG_HTTP, "executeStrRequest 入口 method=$method, path=${url.take(50)}, useWebView=${this.useWebView && useWebView}", level = AppLog.Level.INFO)
        // 链接选项里的 sourceRegex 作为兜底（订阅源无 sourceRegex 字段，靠它启用 WebView 媒体嗅探）
        val effectiveSourceRegex = sourceRegex ?: optionSourceRegex
        // 仅「链接选项启用嗅探」的会话打开全量请求拦截 + 视频嗅探脚本：
        // 自动播放（mediaPlaybackRequiresUserGesture=false）+ fetch/XHR 钩子，避免页面停在首帧不发 m3u8
        val optionSniff = optionSourceRegex != null
        val strResponse: StrResponse
        try {
            // NEW-104：规则产物 URL 为空 / 格式非法时抛**业务异常**（NoStackTraceException），
            // 而非让 OkHttp 抛裸 `IllegalArgumentException: Invalid URL host: ""` ——
            // 后者非 NoStackTraceException ⇒ 失败归因会落到「网站失效/网络」（QualityReportApplier.failureKindOf），
            // 真因其实是**书源规则缺失**（实测：设备巡检 200 样本 #126 即此形态）。
            // 放在 try 内 ⇒ 调试（isTest）路径照旧由下方 catch 转为错误码并回显本条可读 message。
            if (isBlankOrBadHttpUrl(urlNoQuery)) {
                throw NoStackTraceException("请求地址为空或格式非法（疑似书源规则缺失）：${url.take(60)}")
            }
            if (this.useWebView && useWebView) {
                strResponse = when (method) {
                    RequestMethod.POST -> {
                        val res = getClient().newCallStrResponse(retry) {
                            autoTaskTag(autoTaskId)
                            addHeaders(headerMap)
                            url(urlNoQuery)
                            if (!encodedForm.isNullOrEmpty() || body.isNullOrBlank()) {
                                postForm(encodedForm ?: "")
                            } else {
                                postJson(body)
                            }
                        }
                        BackstageWebView(
                            url = res.url,
                            html = res.body,
                            tag = source?.getKey(),
                            javaScript = webJs ?: jsStr,
                            sourceRegex = effectiveSourceRegex,
                            headerMap = headerMap,
                            delayTime = webViewDelayTime,
                            poolScope = webViewPoolScope,
                            interceptAllRequests = optionSniff,
                            videoSniffJs = if (optionSniff) VideoUrlExtractor.VIDEO_SNIFF_JS else null
                        ).getStrResponse()
                    }

                    else -> BackstageWebView(
                        url = url,
                        tag = source?.getKey(),
                        javaScript = webJs ?: jsStr,
                        sourceRegex = effectiveSourceRegex,
                        headerMap = headerMap,
                        delayTime = webViewDelayTime,
                        poolScope = webViewPoolScope,
                        interceptAllRequests = optionSniff,
                        videoSniffJs = if (optionSniff) VideoUrlExtractor.VIDEO_SNIFF_JS else null
                    ).getStrResponse()
                }
            } else {
                strResponse = getClient().newCallStrResponse(retry) {
                    autoTaskTag(autoTaskId)
                    addHeaders(headerMap)
                    when (method) {
                        RequestMethod.POST -> {
                            url(urlNoQuery)
                            val contentType = headerMap["Content-Type"]
                            val body = body
                            if (!encodedForm.isNullOrEmpty() || body.isNullOrBlank()) {
                                postForm(encodedForm ?: "")
                            } else if (!contentType.isNullOrBlank()) {
                                val requestBody = body.toRequestBody(contentType.toMediaType())
                                post(requestBody)
                            } else {
                                postJson(body)
                            }
                        }

                        RequestMethod.HEAD -> {
                            get(urlNoQuery, encodedQuery)
                            head()
                        }

                        else -> get(urlNoQuery, encodedQuery)
                    }
                }.let {
                    val isXml = it.raw.body.contentType()?.toString()
                        ?.matches(AppPattern.xmlContentTypeRegex) == true
                    if (isXml && it.body?.trim()?.startsWith("<?xml", true) == false) {
                        StrResponse(it.raw, "<?xml version=\"1.0\"?>" + it.body)
                    } else if (bodyJs != null) {
                        val body = evalJS(bodyJs!!, it.body).toString()
                        StrResponse(it.raw, body)
                    } else it
                }
            }
            val connectionTime = System.currentTimeMillis() - startTime
            strResponse.putCallTime(connectionTime.toInt())
            AppLog.putDebugWithTag(AppLog.TAG_HTTP, "executeStrRequest 成功 code=${strResponse.code()}, bodyLen=${strResponse.bodyLength()}, cost=${connectionTime}ms", level = AppLog.Level.INFO)
            // NB-12a（S2/S5 网络段）：结构化结果事件。非 2xx 直接以 result=fail + HTTP_<code> 暴露（429/403 可聚合统计）
            val httpCode = strResponse.code()
            if (!HttpEventFields.isOk(httpCode)) {
                // W4-5.9：状态码统一分类（鉴权/限流/4xx/5xx），供上层按类别引导登录或重试
                AppLog.putDebugWithTag(
                    AppLog.TAG_HTTP,
                    "str_request status=$httpCode kind=${HttpErrorClassifier.classifyStatus(httpCode).kind}",
                    level = AppLog.Level.WARN
                )
            }
            AppLog.putEvent(
                scene = "http",
                step = "str_req",
                result = if (HttpEventFields.isOk(httpCode)) AppLog.RESULT_OK else AppLog.RESULT_FAIL,
                elapsedMs = connectionTime.toLong(),
                code = HttpEventFields.codeLabel(httpCode),
                extras = HttpEventFields.extras(
                    useWebView = this.useWebView && useWebView,
                    bodySize = strResponse.bodyLength().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    retryCount = networkRetryCount
                )
            )
            return strResponse
        } catch (e: Exception) {
            AppLog.putDebugWithTag(AppLog.TAG_HTTP, "executeStrRequest 异常 type=${e.javaClass.simpleName}, path=${url.take(50)}", e)
            // P2-3.1/P2-B + W4-5.9：网络重试收敛到 HttpErrorClassifier（超时/DNS/连接/重置可重试 1 次）
            val decision = HttpErrorClassifier.classify(e)
            val isNetworkError = decision.retryable
            val retryDelay = networkRetryDelay(decision, networkRetryCount)
            if (retryDelay != null) {
                networkRetryCount++
                AppLog.putDebugWithTag(
                    AppLog.TAG_ANALYZE,
                    "network retry: path=${url.take(50)}, exception=${e.javaClass.simpleName}, " +
                        "kind=${decision.kind}, retry=$networkRetryCount",
                    level = AppLog.Level.INFO
                )
                // NB-12a（G-4）：重试次数结构化落日志，便于区分「Cronet 自动重试」与「业务重试」
                AppLog.putEvent(
                    scene = "http",
                    step = "http_retry",
                    result = AppLog.RESULT_SKIP,
                    extras = mapOf(
                        "retry" to networkRetryCount,
                        "type" to e.javaClass.simpleName,
                        "kind" to decision.kind.name
                    )
                )
                kotlinx.coroutines.delay(retryDelay)
                return executeStrRequest(jsStr, sourceRegex, useWebView, isTest)
            }
            if (isNetworkError) {
                // log-compliance-cleanup 2.3: 裸 Log.d 收编 AppLog（重试耗尽=用户可感知失败 ERROR）
                AppLog.putDebugWithTag(
                    AppLog.TAG_ANALYZE,
                    "network retry exhausted: path=${url.take(50)}, exception=${e.javaClass.simpleName}",
                    level = AppLog.Level.ERROR
                )
                AppLog.putErrorEnvelope(
                    scene = "http",
                    step = "str_req",
                    code = "NET_RETRY_EXHAUSTED",
                    hint = e.javaClass.simpleName,
                    throwable = e
                )
            }
            if (!isTest) {
                throw e
            }
            val errorCode = when (e) {
                is java.net.SocketTimeoutException -> -2  // 超时错误
                is java.net.UnknownHostException -> -3   // 未找到域名
                is java.net.ConnectException -> -4       // 连接被拒绝
                is java.net.SocketException -> -5        // Socket错误（包括连接重置）
                is javax.net.ssl.SSLException -> -6      // SSL证书或握手错误
                is java.io.InterruptedIOException -> {
                    if (e.message?.contains("timeout") == true) {
                        -1  // 超过设定时间
                    } else -7
                }
                else -> -7  // 其它错误
            }
            return StrResponse(url, e.message).apply {
                putCallTime(errorCode)
            }
        }
    }

    @JvmOverloads
    fun getStrResponse(
        jsStr: String? = null,
        sourceRegex: String? = null,
        useWebView: Boolean = true,
    ): StrResponse {
        return runBlocking(coroutineContext) {
            getStrResponseAwait(jsStr, sourceRegex, useWebView)
        }
    }

    /**
     * R-Q26-02：自定义 TTS 跨源重定向防护 tag（默认 null，不影响其它请求）
     */
    var ttsOriginTag: TtsRedirectInterceptor.TtsOrigin? = null

    /**
     * 访问网站,返回Response
     */
    suspend fun getResponseAwait(): Response {
        concurrentRateLimiter.withLimit {
            setCookie()
            val response = getClient().newCallResponse(retry) {
                // R-Q26-02：自定义 TTS 请求带跨源防护 tag（默认 null，对其它请求零影响）
                ttsOriginTag?.let { tag(TtsRedirectInterceptor.TtsOrigin::class.java, it) }
                addHeaders(headerMap)
                when (method) {
                    RequestMethod.POST -> {
                        url(urlNoQuery)
                        val contentType = headerMap["Content-Type"]
                        val body = body
                        if (!encodedForm.isNullOrEmpty() || body.isNullOrBlank()) {
                            postForm(encodedForm ?: "")
                        } else if (!contentType.isNullOrBlank()) {
                            val requestBody = body.toRequestBody(contentType.toMediaType())
                            post(requestBody)
                        } else {
                            postJson(body)
                        }
                    }

                    else -> get(urlNoQuery, encodedQuery)
                }
            }
            return response
        }
    }

    /**
     * 返回一个errResponse
     */
    fun getErrResponse(e: Throwable): Response = Response.Builder()
        .request(Request.Builder().url(url).build())
        .protocol(okhttp3.Protocol.HTTP_1_1)
        .code(500)
        .message(e.message ?: "Error Response")
        .body(e.stackTraceStr.toResponseBody(null))
        .build()

    /**
     * 返回一个errStrResponse
     */
    fun getErrStrResponse(e: Throwable): StrResponse =
        StrResponse(getErrResponse(e), e.stackTraceStr)

    private fun getClient(): OkHttpClient {
        val client = getProxyClient(proxy)
        // N-03：URL 选项 timeout 作为 callTimeout 的兜底（构造参数优先）
        val effectiveCallTimeout = callTimeout ?: urlOptionTimeout
        if (readTimeout == null && effectiveCallTimeout == null &&
            dnsIp == null && urlOptionFollowRedirects == null
        ) {
            return client
        }
        if (AppConfig.isCronet && dnsIp != null) {
            customIp.put(urlNoQuery, dnsIp!!)
        }
        return client.newBuilder().run {
            if (readTimeout != null) {
                readTimeout(readTimeout, TimeUnit.MILLISECONDS)
                callTimeout(max(60 * 1000L, readTimeout * 2), TimeUnit.MILLISECONDS)
            }
            if (effectiveCallTimeout != null) {
                callTimeout(effectiveCallTimeout, TimeUnit.MILLISECONDS)
            }
            // N-03：仅本次请求克隆客户端，不改变全局 OkHttp 配置
            urlOptionFollowRedirects?.let { followRedirects(it) }
            if (dnsIp != null) {
                val inetAddress = dnsIp!!.parseIpsFromString()
                dns { hostname ->
                    inetAddress ?: Dns.SYSTEM.lookup(hostname)
                }
            }
            build()
        }
    }

    fun getResponse(): Response {
        return runBlocking(coroutineContext) {
            getResponseAwait()
        }
    }

    private fun getByteArrayIfDataUri(): ByteArray? {
        if (!urlNoQuery.startsWith("data:")) {
            return null
        }
        // 3.3.3：统一走宽容解码单源（data64/补填充/URL-safe/百分号转义/畸形清洗 + 32MB 上限）。
        // 原实现用 `Base64.decode(..., DEFAULT)` 严格解码 ⇒ 畸形 data URI 直接抛异常打断整条链路；
        // 返回 null 时由 getByteArrayAwait 回落网络请求
        return urlNoQuery.decodeBase64DataUrlBytes()
    }

    /**
     * 访问网站,返回ByteArray
     *
     * W3-4.4（R-NS-03）：纯 GET 走单飞；`getInputStreamAwait`（流式出口）不参与合并。
     * 等待者拿到的是**副本**，避免共享可变数组被下游原地修改。
     */
    suspend fun getByteArrayAwait(): ByteArray {
        getByteArrayIfDataUri()?.let {
            return it
        }
        val flightKey = singleFlightKey(false)?.let { "$it\u0001bytes" }
        if (flightKey != null) {
            return byteSingleFlight.execute(flightKey) {
                getResponseAwait().body.bytes()
            }.copyOf()
        }
        return getResponseAwait().body.bytes()
    }

    fun getByteArray(): ByteArray {
        return runBlocking(coroutineContext) {
            getByteArrayAwait()
        }
    }

    /**
     * 访问网站,返回InputStream
     */
    suspend fun getInputStreamAwait(): InputStream {
        getByteArrayIfDataUri()?.let {
            return ByteArrayInputStream(it)
        }
        return getResponseAwait().body.byteStream()
    }

    fun getInputStream(): InputStream {
        return runBlocking(coroutineContext) {
            getInputStreamAwait()
        }
    }

    /**
     * 上传文件
     */
    suspend fun upload(fileName: String, file: Any, contentType: String): StrResponse {
        val autoTaskId = AutoTaskContext.currentTaskId()
        return getProxyClient(proxy).newCallStrResponse(retry) {
            autoTaskTag(autoTaskId)
            url(urlNoQuery)
            val bodyMap = parseBodyMapOrThrow(body)
            bodyMap.forEach { entry ->
                if (entry.value.toString() == "fileRequest") {
                    bodyMap[entry.key] = mapOf(
                        Pair("fileName", fileName),
                        Pair("file", file),
                        Pair("contentType", contentType)
                    )
                }
            }
            postMultipart(type, bodyMap)
        }
    }

    /**
     * 设置cookie 优先级
     * urlOption临时cookie > 数据库cookie
     *
     * P5 修复（方案B）：仅补充 header 中没有的 key，不覆盖已有 key
     * 原代码 merge(CS, H) → H 覆盖 CS，与 CookieManager.loadRequest 的 merge(H, CS) → CS 覆盖 H 优先级相反
     * 导致双重合并覆盖链：enabledCookieJar=true 时 CS 值永远赢，过期值无法被 header 正确值覆盖
     * 修复后：AnalyzeUrl 仅补充 header 缺失的 key，loadRequest 仍按 CS 覆盖 H 执行
     * 已知上限：header 中已有的 key 不会被 CS 覆盖，若 CS 中有更新值需依赖 loadRequest | 升级路径：无
     */
    private fun setCookie() {
        val cookie = kotlin.run {
            /* 每次调用getXX cookieJar已经保存过了
            if (enabledCookieJar) {
                val key = "${domain}_cookieJar"
                CacheManager.getFromMemory(key)?.let {
                    return@run it
                }
            }
            */
            CookieStore.getCookie(domain)
        }
        if (cookie.isNotEmpty()) {
            // P5 方案B：仅补充 header 中没有的 key，不覆盖已有 key
            val headerCookie = headerMap["Cookie"]
            if (headerCookie.isNullOrEmpty()) {
                headerMap.put("Cookie", cookie)
            } else {
                val csMap = CookieStore.cookieToMap(cookie)
                val headerMap_ = CookieStore.cookieToMap(headerCookie)
                csMap.forEach { (k, v) ->
                    if (!headerMap_.containsKey(k)) {
                        headerMap_[k] = v
                    }
                }
                headerMap.put("Cookie", CookieStore.mapToCookie(headerMap_) ?: cookie)
            }
        }
        if (enabledCookieJar) {
            headerMap[CookieManager.cookieJarHeader] = "1"
        } else {
            headerMap.remove(CookieManager.cookieJarHeader)
        }
    }

    /**
     *获取处理过阅读定义的urlOption和cookie的GlideUrl
     */
    fun getGlideUrl(): GlideUrl {
        setCookie()
        return GlideUrl(url, GlideHeaders(headerMap))
    }

    fun getUserAgent(): String {
        return headerMap.get(UA_NAME, true) ?: AppConfig.userAgent
    }

    fun isPost(): Boolean {
        return method == RequestMethod.POST
    }

    override fun getSource(): BaseSource? {
        return source
    }

    override fun getTag(): String? {
        return source?.getTag()
    }

    companion object {
        /** W3-4.4（R-NS-03）：进程级单飞表；字符串与字节分开存放，避免类型混淆。 */
        private val strSingleFlight = SingleFlightExecutor<String, StrResponse>()
        private val byteSingleFlight = SingleFlightExecutor<String, ByteArray>()

        val paramPattern: Pattern = Pattern.compile("\\s*,\\s*(?=\\{)")
        private val pagePattern = Pattern.compile("<(.*?)>")
        private val queryEncoder =
            RFC3986.UNRESERVED.orNew(PercentCodec.of("!$%&()*+,/:;=?@[\\]^`{|}"))
        /**
         * 自定义 DNS IP 缓存（LRU + 上限 100）
         *
         * 原实现用 ConcurrentHashMap 无上限，长跑会无限增长
         * 改用 android.util.LruCache（内部 synchronized 线程安全，自动 LRU 淘汰）
         * 使用模式：getClient() 写入 → CronetHelper.customHost() 读取并 remove（一次性）
         * 已知上限：100 个 entry，每 entry 约 100 字节，总计约 10KB | 升级路径：如需更大可调高 maxSize
         */
        val customIp by lazy { android.util.LruCache<String, String>(100) }
        fun AnalyzeUrl.getMediaItem(): MediaItem {
            setCookie()
            return ExoPlayerHelper.createMediaItem(url, headerMap)
        }

        fun AnalyzeUrl.getMediaRequest(): ExoPlayerHelper.MediaRequest {
            setCookie()
            return ExoPlayerHelper.createMediaRequest(url, headerMap)
        }

    }

    @Keep
    data class UrlOption(
        private var method: String? = null,
        private var charset: String? = null,
        private var headers: Any? = null,
        private var body: Any? = null,
        /**
         * 源Url
         **/
        private var origin: String? = null,
        /**
         * 重试次数
         **/
        private var retry: Int? = null,
        /**
         * 类型
         **/
        private var type: String? = null,
        /**
         * 是否使用webView
         **/
        private var webView: Any? = null,
        /**
         * webView中执行的js
         **/
        private var webJs: String? = null,
        /**
         * 自定义的域名ip
         **/
        @SerializedName(value = "dnsIp", alternate = ["resolveIp"])
        private var dnsIp: String? = null,
        /**
         * 解析完url参数时执行的js
         * 执行结果会赋值给url
         */
        private var js: String? = null,
        /**
         * 得到访问结果后执行的js,对结果进行二次处理
         * 执行结果返回为body
         */
        private var bodyJs: String? = null,
        /**
         * 服务器id
         */
        private var serverID: Long? = null,
        /**
         * webview等待页面加载完毕的延迟时间（毫秒）
         */
        private var webViewDelayTime: Long? = null,
        /**
         * WebView 媒体嗅探正则（对资源 URL 做 full-match，命中即返回该地址，不等待页面加载完毕）。
         *
         * 背景：正文规则自带 `sourceRegex` 的链路（书源正文）已支持嗅探，但订阅源（RssSource）
         * 没有该字段，JS 渲染型播放页会因 `onPageFinished` 迟迟不触发而超时。本选项让任意
         * WebView 请求通过链接选项 `,{"webView":true,"sourceRegex":"..."}` 启用同一嗅探能力。
         */
        private var sourceRegex: String? = null,
        /** N-03：单请求超时（毫秒），映射到 callTimeout，不改变全局 OkHttp 配置 */
        private var timeout: Long? = null,
        /** N-03：是否跟随重定向；null 沿用全局配置 */
        private var followRedirects: Boolean? = null,
    ) {
        fun setMethod(value: String?) {
            method = if (value.isNullOrBlank()) null else value
        }

        fun getMethod(): String? {
            return method
        }

        fun setCharset(value: String?) {
            charset = if (value.isNullOrBlank()) null else value
        }

        fun getCharset(): String? {
            return charset
        }

        fun setOrigin(value: String?) {
            origin = if (value.isNullOrBlank()) null else value
        }

        fun getOrigin(): String? {
            return origin
        }

        fun setRetry(value: String?) {
            retry = if (value.isNullOrEmpty()) null else value.toIntOrNull()
        }

        fun getRetry(): Int {
            return retry ?: 0
        }

        fun setType(value: String?) {
            type = if (value.isNullOrBlank()) null else value
        }

        fun getType(): String? {
            return type
        }

        fun useWebView(): Boolean {
            return when (webView) {
                null, "", false, "false" -> false
                else -> true
            }
        }

        fun useWebView(boolean: Boolean) {
            webView = if (boolean) true else null
        }

        fun setHeaders(value: String?) {
            headers = if (value.isNullOrBlank()) {
                null
            } else {
                GSON.fromJsonObject<Map<String, Any>>(value).getOrNull()
            }
        }

        fun getHeaderMap(): Map<*, *>? {
            return when (val value = headers) {
                is Map<*, *> -> value
                is String -> GSON.fromJsonObject<Map<String, Any>>(value).getOrNull()
                else -> null
            }
        }

        fun setBody(value: String?) {
            body = when {
                value.isNullOrBlank() -> null
                value.isJsonObject() -> GSON.fromJsonObject<Map<String, Any>>(value).getOrNull()
                value.isJsonArray() -> GSON.fromJsonArray<Map<String, Any>>(value).getOrNull()
                else -> value
            }
        }

        fun getBody(): String? {
            return body?.let {
                it as? String ?: GSON.toJson(it)
            }
        }

        fun setWebJs(value: String?) {
            webJs = if (value.isNullOrBlank()) null else value
        }

        fun getWebJs(): String? {
            return webJs
        }
        fun setDnsIp(value: String?) {
            dnsIp = if (value.isNullOrBlank()) null else value.trim()
        }

        fun getDnsIp(): String? {
            return dnsIp
        }

        fun getTimeout(): Long? {
            return timeout
        }

        fun getFollowRedirects(): Boolean? {
            return followRedirects
        }

        fun setJs(value: String?) {
            js = if (value.isNullOrBlank()) null else value
        }

        fun getJs(): String? {
            return js
        }

        fun setBodyJs(value: String?) {
            bodyJs = if (value.isNullOrBlank()) null else value
        }

        fun getBodyJs(): String? {
            return bodyJs
        }

        fun setServerID(value: String?) {
            serverID = if (value.isNullOrBlank()) null else value.toLong()
        }

        fun getServerID(): Long? {
            return serverID
        }

        fun setWebViewDelayTime(value: String?) {
            webViewDelayTime = if (value.isNullOrBlank()) null else value.toLong()
        }

        fun getWebViewDelayTime(): Long? {
            return webViewDelayTime
        }

        fun setSourceRegex(value: String?) {
            sourceRegex = if (value.isNullOrBlank()) null else value
        }

        fun getSourceRegex(): String? {
            return sourceRegex
        }
    }

    data class ConcurrentRecord(
        /**
         * 开始访问时间
         */
        var time: Long,
        /**
         * 限制次数
         */
        var accessLimit : Int,
        /**
         * 间隔时间
         */
        var interval : Int,
        /**
         * 正在访问的个数
         */
        var frequency: Int
    )

}

/**
 * 规则产物 URL 是否「为空 / 格式非法」（NEW-104，纯函数 ⇒ 供 JVM 单测覆盖）。
 *
 * 只对 `http` / `https` 起头的地址做 OkHttp 可解析性 + 主机存在性判定：其他 scheme（如 `file:` /
 * `data:` / `@js:` 等规则串）不在 HTTP 请求面，交由既有分支处理，避免误伤。
 * 判定分两段：①解析失败（`toHttpUrlOrNull()` 为 null，即生产环境裸 IAE 的前身）
 * ②解析成功但**主机为空**（如 `http://` / `http://:8080` ⇒ 后续 `newBuilder().build()` 必抛
 * `IllegalArgumentException: Invalid URL host: ""`）。注意 `https:///a` 会被 OkHttp 归一化为
 * `https://a/`（host=a）⇒ 属可发起请求，不在此列。
 */
internal fun isBlankOrBadHttpUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return true
    if (!url.startsWith("http", true)) return false
    val parsed = url.toHttpUrlOrNull() ?: return true
    return parsed.host.isEmpty()
}

/**
 * W4-5.9：网络重试闸门（纯函数，便于单测）—— 返回非空表示本次应重试并按其退避。
 *
 * 语义：可重试种类且当前重试次数未达上限才放行；不可重试种类（SSL/鉴权/未知）恒为 null。
 */
internal fun networkRetryDelay(
    decision: HttpErrorClassifier.Decision,
    retryCount: Int
): Long? {
    if (!HttpErrorClassifier.shouldRetry(decision, retryCount)) return null
    return HttpErrorClassifier.backoffMs(decision.kind, retryCount)
}

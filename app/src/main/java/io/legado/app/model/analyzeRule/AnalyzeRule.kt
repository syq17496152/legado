package io.legado.app.model.analyzeRule

import android.text.TextUtils
import androidx.annotation.Keep
import com.google.gson.internal.LinkedTreeMap
import com.script.CompiledScript
import com.script.buildScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern.JS_PATTERN
import io.legado.app.constant.AppPattern.WebJS_PATTERN
import io.legado.app.data.entities.BaseBook
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssArticle
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.JsExtensions
import io.legado.app.help.http.BackstageWebView
import io.legado.app.help.http.CookieStore
import io.legado.app.help.source.getShareScope
import io.legado.app.help.source.scriptCacheObject
import io.legado.app.help.source.withBookSourceClassPolicy
import io.legado.app.model.Debug
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.isJson
import io.legado.app.utils.isMainThread
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.commons.text.StringEscapeUtils
import org.jsoup.nodes.Node
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import java.lang.ref.WeakReference
import java.net.URL
import java.util.Locale
import java.util.regex.Pattern
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 解析规则获取结果
 */
@Keep
@Suppress("unused", "RegExpRedundantEscape", "MemberVisibilityCanBePrivate")
class AnalyzeRule(
    private var ruleData: RuleDataInterface? = null,
    private val source: BaseSource? = null,
    private val preUpdateJs: Boolean = false,
    private var isFromBookInfo : Boolean = false
) : JsExtensions {

    private val book get() = ruleData as? BaseBook
    private val rssArticle get() = ruleData as? RssArticle

    private var chapter: BookChapter? = null
    private var nextChapterUrl: String? = null
    private var content: Any? = null
    private var baseUrl: String? = null
    private var redirectUrl: URL? = null
    private var isJSON: Boolean = false

    private var analyzeByXPath: AnalyzeByXPath? = null
    private var analyzeByJSoup: AnalyzeByJSoup? = null
    private var analyzeByJSonPath: AnalyzeByJSonPath? = null

    // F-P1-C4 修复无界 HashMap 内存泄漏 | 已知上限：64 条规则缓存（LRU 自动淘汰最久未使用） | 升级路径：无
    private val stringRuleCache = android.util.LruCache<String, List<SourceRule>>(64)
    // regexCache/scriptCache 已提升为 companion object 全局缓存（见 globalRegexCache/globalScriptCache）
    private var topScopeRef: WeakReference<Scriptable>? = null
    private var evalJSCallCount = 0

    /** W1-2.7：`{{}}` 模板嵌套护栏（实例级 ⇒ 并发解析互不影响） */
    private val recursionGuard = RuleRecursionGuard()

    /** W1-2.7：本次解析首个 JS 调用的起始毫秒；0 = 尚未开始 */
    private var jsWallStartMs = 0L

    private var coroutineContext: CoroutineContext = EmptyCoroutineContext

    private var ruleName: String? = null
    fun setRuleName(name: String) {
        if (name.isNotBlank()) {
            ruleName = name
        }
    }

    @JvmOverloads
    fun setContent(content: Any?, baseUrl: String? = null): AnalyzeRule {
        if (content == null) throw AssertionError("内容不可空（Content cannot be null）")
        this.content = content
        isJSON = when (content) {
            is Node -> false
            else -> content.toString().isJson()
        }
        setBaseUrl(baseUrl)
        analyzeByXPath = null
        analyzeByJSoup = null
        analyzeByJSonPath = null
        return this
    }

    fun setBaseUrl(baseUrl: String?): AnalyzeRule {
        baseUrl?.let {
            this.baseUrl = baseUrl
        }
        return this
    }

    fun setRedirectUrl(url: String): URL? {
        if (url.isDataUrl()) {
            return redirectUrl
        }
        try {
            redirectUrl = URL(url)
        } catch (e: Exception) {
            log("URL($url) error\n${e.localizedMessage}")
        }
        return redirectUrl
    }

    /**
     * 获取XPath解析类
     */
    private fun getAnalyzeByXPath(o: Any): AnalyzeByXPath {
        return if (o != content) {
            AnalyzeByXPath(o)
        } else {
            if (analyzeByXPath == null) {
                analyzeByXPath = AnalyzeByXPath(content!!)
            }
            analyzeByXPath!!
        }
    }

    /**
     * 获取JSOUP解析类
     */
    private fun getAnalyzeByJSoup(o: Any): AnalyzeByJSoup {
        return if (o != content) {
            AnalyzeByJSoup(o)
        } else {
            if (analyzeByJSoup == null) {
                analyzeByJSoup = AnalyzeByJSoup(content!!)
            }
            analyzeByJSoup!!
        }
    }

    /**
     * 获取JSON解析类
     */
    private fun getAnalyzeByJSonPath(o: Any): AnalyzeByJSonPath {
        return if (o != content) {
            AnalyzeByJSonPath(o)
        } else {
            if (analyzeByJSonPath == null) {
                analyzeByJSonPath = AnalyzeByJSonPath(content!!)
            }
            analyzeByJSonPath!!
        }
    }

    /**
     * 获取webJs结果
     */
    private fun getWebJsResult(jsStr: String, result: Any): String {
        if (isMainThread) {
            error("webJs must be called on a background thread")
        }
        return runBlocking {
            BackstageWebView(
                url = baseUrl,
                html = content.toString(),
                javaScript = jsStr,
                headerMap = getSource()?.getHeaderMap(true),
                tag = getSource()?.getKey(),
                cacheFirst = true,
                timeout = 10000,
                result = GSON.toJson(result),
                isRule = true
            ).getStrResponse().body.toString()
        }
    }

    /**
     * 获取文本列表
     */
    @JvmOverloads
    fun getStringList(rule: String?, mContent: Any? = null, isUrl: Boolean = false): List<String>? {
        if (rule.isNullOrEmpty()) return null
        val ruleList = splitSourceRuleCacheString(rule)
        return getStringList(ruleList, mContent, isUrl)
    }

    @JvmOverloads
    fun getStringList(
        ruleList: List<SourceRule>,
        mContent: Any? = null,
        isUrl: Boolean = false
    ): List<String>? {
        var result: Any? = null
        val content = mContent ?: this.content
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            if (result is NativeObject) {
                val sourceRule = ruleList.first()
                putRule(sourceRule.putMap)
                val resolvedRule = sourceRule.makeUpRule(result, content)
                result = if (resolvedRule.paramSize > 1) {
                    // get {{}}
                    resolvedRule.rule
                } else {
                    // 键值直接访问（容错 $. 前缀，同 getString 分支）
                    result[resolvedRule.rule.removePrefix("$.")]
                }
                result?.let {
                    if (resolvedRule.replaceRegex.isNotEmpty() && it is List<*>) {
                        result = it.map { o ->
                            replaceRegex(o.toString(), resolvedRule)
                        }
                    } else if (resolvedRule.replaceRegex.isNotEmpty()) {
                        result = replaceRegex(result.toString(), resolvedRule)
                    }
                }
            } else if (result is LinkedTreeMap<*, *>) {
                // 键值直接访问（容错 $. 前缀，同 getString 分支）
                result = result[ruleList.first().rule.removePrefix("$.")]
            } else {
                for (sourceRule in ruleList) {
                    putRule(sourceRule.putMap)
                    val resolvedRule = sourceRule.makeUpRule(result, content)
                    result ?: continue
                    val rule = resolvedRule.rule
                    if (rule.isNotEmpty()) {
                        result = when (sourceRule.mode) {
                            Mode.WebJs -> getWebJsResult(rule, result).let{
                                GSON.fromJsonArray<String>(it).getOrNull() ?: it
                            }
                            Mode.Js -> evalJS(rule, result)
                            Mode.Json -> getAnalyzeByJSonPath(result).getStringList(rule)
                            Mode.XPath -> getAnalyzeByXPath(result).getStringList(rule)
                            Mode.Default -> getAnalyzeByJSoup(result).getStringList(rule)
                            else -> rule
                        }
                    }
                    if (resolvedRule.replaceRegex.isNotEmpty() && result is List<*>) {
                        val newList = ArrayList<String>()
                        for (item in result) {
                            newList.add(replaceRegex(item.toString(), resolvedRule))
                        }
                        result = newList
                    } else if (resolvedRule.replaceRegex.isNotEmpty()) {
                        result = replaceRegex(result.toString(), resolvedRule)
                    }
                }
            }
        }
        if (result == null) return null
        if (result is String) {
            result = result.split("\n")
        }
        if (isUrl) {
            val urlList = ArrayList<String>()
            if (result is List<*>) {
                for (url in result) {
                    val absoluteURL = NetworkUtils.getAbsoluteURL(redirectUrl, url.toString())
                    if (absoluteURL.isNotEmpty() && !urlList.contains(absoluteURL)) {
                        urlList.add(absoluteURL)
                    }
                }
            }
            return urlList
        }
        @Suppress("UNCHECKED_CAST")
        return result as? List<String>
    }

    /**
     * 获取文本
     */
    @JvmOverloads
    fun getString(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false): String {
        if (TextUtils.isEmpty(ruleStr)) return ""
        val ruleList = splitSourceRuleCacheString(ruleStr)
        return getString(ruleList, mContent, isUrl)
    }

    fun getString(ruleStr: String?, unescape: Boolean): String {
        if (TextUtils.isEmpty(ruleStr)) return ""
        val ruleList = splitSourceRuleCacheString(ruleStr)
        return getString(ruleList, unescape = unescape)
    }

    @JvmOverloads
    fun getString(
        ruleList: List<SourceRule>,
        mContent: Any? = null,
        isUrl: Boolean = false,
        unescape: Boolean = true
    ): String {
        var result: Any? = null
        val content = mContent ?: this.content
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            if (result is NativeObject) {
                val sourceRule = ruleList.first()
                putRule(sourceRule.putMap)
                val resolvedRule = sourceRule.makeUpRule(result, content)
                result = if (resolvedRule.paramSize > 1) {
                    // get {{}}
                    resolvedRule.rule
                } else {
                    // 键值直接访问（容错 $. 前缀：{{$.key}} 子规则经 getOrCreateSingleSourceRule 保留原串，裸键取值）
                    result[resolvedRule.rule.removePrefix("$.")]?.toString()
                }?.let {
                    replaceRegex(it, resolvedRule)
                }
            } else if (result is LinkedTreeMap<*, *>) {
                // 键值直接访问（同上：容错 $. 前缀）
                result = result[ruleList.first().rule.removePrefix("$.")]?.toString()
            } else {
                for (sourceRule in ruleList) {
                    putRule(sourceRule.putMap)
                    val resolvedRule = sourceRule.makeUpRule(result, content)
                    result ?: continue
                    val rule = resolvedRule.rule
                    if (rule.isNotBlank() || resolvedRule.replaceRegex.isEmpty()) {
                        result = when (sourceRule.mode) {
                            Mode.WebJs -> getWebJsResult(rule, result)
                            Mode.Js -> evalJS(rule, result)
                            Mode.Json -> getAnalyzeByJSonPath(result).getString(rule)
                            Mode.XPath -> getAnalyzeByXPath(result).getString(rule)
                            Mode.Default -> if (isUrl) {
                                getAnalyzeByJSoup(result).getString0(rule)
                            } else {
                                getAnalyzeByJSoup(result).getString(rule)
                            }

                            else -> rule
                        }
                    }
                    if (result != null && resolvedRule.replaceRegex.isNotEmpty()) {
                        result = replaceRegex(result.toString(), resolvedRule)
                    }
                }
            }
        }
        if (result == null) result = ""
        val resultStr = result.toString()
        val str = if (unescape && resultStr.indexOf('&') > -1) {
            StringEscapeUtils.unescapeHtml4(resultStr)
        } else {
            resultStr
        }
        if (isUrl) {
            return if (str.isBlank()) {
                baseUrl ?: ""
            } else {
                NetworkUtils.getAbsoluteURL(redirectUrl, str)
            }
        }
        return str
    }

    /**
     * 获取Element
     */
    fun getElement(ruleStr: String): Any? {
        if (TextUtils.isEmpty(ruleStr)) return null
        var result: Any? = null
        val content = this.content
        val ruleList = splitSourceRule(ruleStr, true)
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            for (sourceRule in ruleList) {
                putRule(sourceRule.putMap)
                val resolvedRule = sourceRule.makeUpRule(result, content)
                result ?: continue
                val rule = resolvedRule.rule
                result = when (sourceRule.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElement(
                        result.toString(),
                        rule.splitNotBlank("&&")
                    )

                    Mode.WebJs -> GSON.fromJsonObject<Map<String, Any?>>(getWebJsResult(rule, result)).getOrNull()
                    Mode.Js -> evalJS(rule, result)
                    Mode.Json -> getAnalyzeByJSonPath(result).getObject(rule)
                    Mode.XPath -> getAnalyzeByXPath(result).getElements(rule)
                    else -> getAnalyzeByJSoup(result).getElements(rule)
                }
                if (resolvedRule.replaceRegex.isNotEmpty()) {
                    result = replaceRegex(result.toString(), resolvedRule)
                }
            }
        }
        return result
    }

    /**
     * 获取列表
     */
    @Suppress("UNCHECKED_CAST")
    fun getElements(ruleStr: String): List<Any> {
        var result: Any? = null
        val content = this.content
        val ruleList = splitSourceRule(ruleStr, true)
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            for (sourceRule in ruleList) {
                putRule(sourceRule.putMap)
                result ?: continue
                val rule = sourceRule.rule
                result = when (sourceRule.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElements(
                        result.toString(),
                        rule.splitNotBlank("&&")
                    )

                    Mode.WebJs -> GSON.fromJsonArray<Map<String, Any?>>(getWebJsResult(rule, result)).getOrNull()
                    Mode.Js -> evalJS(rule, result)
                    Mode.Json -> getAnalyzeByJSonPath(result).getList(rule)
                    Mode.XPath -> getAnalyzeByXPath(result).getElements(rule)
                    else -> getAnalyzeByJSoup(result).getElements(rule)
                }
            }
        }
        result?.let {
            // P1-2.2: 类型容错，避免 String→List 强制转换抛 ClassCastException
            return when (it) {
                is List<*> -> it as List<Any>
                is String -> {
                    // IF-01（2026-10-07）：脚本/规则返回「JSON 数组字符串」时展开为多元素。
                    // 旧实现一律 `listOf(it)`（恒 1 个元素）⇒「JSON 响应体 + JS 解密合成列表」
                    // （`<js>` 返回 `JSON.stringify(list)`）型订阅源恒取不到数据。
                    // 非数组字符串（HTML 片段/纯文本）未命中 ⇒ 仍走下方原语义，存量源零变化。
                    jsonArrayStringToList(it)?.let { list -> return list }
                    // log-compliance-cleanup 2.4: 裸 Log.d 收编 AppLog（类型包装过程细节=DEBUG，仅 recordLog 开时记录）
                    AppLog.putDebugWithTag(
                        AppLog.TAG_ANALYZE,
                        "getElements type wrap: String -> List (len=${it.length})",
                        level = AppLog.Level.DEBUG
                    )
                    listOf(it)
                }
                else -> {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_ANALYZE,
                        "getElements type wrap: ${it.javaClass.simpleName} -> List",
                        level = AppLog.Level.DEBUG
                    )
                    listOf(it)
                }
            }
        }
        // 诊断埋点（2026-09-15 日志盲区审计 P0）：规则解析空结果原是黑盒——列表规则失效
        // （"列表大小:1"类问题）的最终落点就在此处静默返回空表。记内容规模+规则特征供定位，
        // 不输出业务正文。
        AppLog.putDebugWithTag(
            AppLog.TAG_ANALYZE,
            "AnalyzeRuleDiag getElements 空: contentNull=${content == null}, " +
                "contentLen=${content?.toString()?.length ?: 0}, ruleMode=${ruleList.firstOrNull()?.mode}, ruleLen=${ruleStr.length}",
            level = AppLog.Level.WARN
        )
        return ArrayList()
    }

    /**
     * 保存变量
     */
    private fun putRule(map: Map<String, String>) {
        for ((key, value) in map) {
            put(key, getString(value))
        }
    }

    /**
     * 分离 put 规则。
     *
     * 用**平衡括号扫描**而非正则 `\{[^}]+?\}`：后者遇到嵌套对象 `@put:{"a":{"b":"1"}}`
     * 只截到首个 `}`，先删原文再解析失败 ⇒ put 变量丢失，残留的 `}` 还会让 jsoup 选择器抛异常。
     * 现按完整 JSON 块整段消费：解析成功则收集，失败也只移除完整块（不留残片）。
     */
    private fun splitPutRule(ruleStr: String, putMap: HashMap<String, String>): String {
        if (!ruleStr.contains("@put:", ignoreCase = true)) return ruleStr
        val out = StringBuilder()
        var cursor = 0
        var logged = false
        while (cursor < ruleStr.length) {
            val start = ruleStr.indexOf("@put:", cursor, ignoreCase = true)
            if (start < 0) {
                out.append(ruleStr, cursor, ruleStr.length)
                break
            }
            val braceStart = ruleStr.indexOf('{', start + 5)
            if (braceStart < 0) {
                out.append(ruleStr, cursor, ruleStr.length)
                break
            }
            val braceEnd = findBalancedJsonEnd(ruleStr, braceStart)
            if (braceEnd < 0) {
                // 括号不平衡（规则被截断）：保留剩余原文，避免吞掉后续选择器
                out.append(ruleStr, cursor, ruleStr.length)
                break
            }
            out.append(ruleStr, cursor, start)
            val putJsonStr = ruleStr.substring(braceStart, braceEnd + 1)
            val putJson = GSONStrict.fromJsonObject<Map<String, String>>(putJsonStr).getOrNull()
                ?: GSON.fromJsonObject<Map<String, String>>(putJsonStr).getOrNull()
            if (putJson != null) {
                putMap.putAll(putJson)
            } else if (!logged) {
                Debug.log("≡@put 规则 JSON 格式不规范，请改为规范格式")
                logged = true
            }
            cursor = braceEnd + 1
        }
        return out.toString()
    }

    /** 从 [openIndex] 的 `{` 开始找配对的 `}`（跳过字符串内的括号与转义）；找不到返回 -1。 */
    private fun findBalancedJsonEnd(text: String, openIndex: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openIndex until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    /**
     * 正则替换（消费不可变快照，对齐 LC replaceRegex 语义）
     */
    private fun replaceRegex(result: String, rule: ResolvedSourceRule): String {
        if (rule.replaceRegex.isEmpty()) return result
        val replaceRegex = rule.replaceRegex
        val replacement = rule.replacement
        val regex = compileRegexCache(replaceRegex)
        if (rule.replaceFirst) {
            /* ##match##replace### 获取第一个匹配到的结果并进行替换 */
            if (regex != null) kotlin.runCatching {
                val pattern = regex.toPattern()
                val matcher = pattern.matcher(result)
                return if (matcher.find()) {
                    matcher.group(0)!!.replaceFirst(regex, replacement)
                } else {
                    ""
                }
            }
            return replacement
        } else {
            /* ##match##replace 替换*/
            if (regex != null) kotlin.runCatching {
                return result.replace(regex, replacement)
            }
            return result.replace(replaceRegex, replacement)
        }
    }

    private fun compileRegexCache(regex: String): Regex? {
        return getOrCompileRegex(regex)
    }

    /**
     * getString 类规则缓存
     */
    private fun splitSourceRuleCacheString(ruleStr: String?): List<SourceRule> {
        if (ruleStr.isNullOrEmpty()) return emptyList()
        // F-P1-C4 LruCache 不支持 getOrPut，改用 get + put 模式
        return stringRuleCache.get(ruleStr) ?: splitSourceRule(ruleStr).also {
            stringRuleCache.put(ruleStr, it)
        }
    }

    /**
     * 分解规则生成规则列表
     */
    fun splitSourceRule(ruleStr: String?, allInOne: Boolean = false): List<SourceRule> {
        if (ruleStr.isNullOrEmpty()) return emptyList()
        val ruleList = ArrayList<SourceRule>()
        var mMode: Mode = Mode.Default
        var start = 0
        //仅首字符为:时为AllInOne，其实:与伪类选择器冲突，建议改成?更合理
        // 必须用**本次调用的局部**模式：isRegex 曾是实例字段且从不复位，任何一次 `:` 规则
        // （如详情页 init）都会让同一 AnalyzeRule 后续所有 getString/getStringList 走 Regex 模式，
        // 而这两个方法的 when 无 Regex 分支 ⇒ 直接返回规则原文（书名/作者被写成 "class.x@text"）。
        if (allInOne && ruleStr.startsWith(":")) {
            mMode = Mode.Regex
            start = 1
        }
        var tmp: String
        val jsMatcher = JS_PATTERN.matcher(ruleStr)
        while (jsMatcher.find()) {
            if (jsMatcher.start() > start) {
                tmp = ruleStr.substring(start, jsMatcher.start()).trim { it <= ' ' }
                if (tmp.isNotEmpty()) {
                    ruleList.add(SourceRule(tmp, mMode))
                }
            }
            ruleList.add(SourceRule(jsMatcher.group(2) ?: jsMatcher.group(1), Mode.Js))
            start = jsMatcher.end()
        }
        val webJsMatcher = WebJS_PATTERN.matcher(ruleStr)
        while (webJsMatcher.find()) {
            if (webJsMatcher.start() > start) {
                tmp = ruleStr.substring(start, webJsMatcher.start()).trim { it <= ' ' }
                if (tmp.isNotEmpty()) {
                    ruleList.add(SourceRule(tmp, mMode))
                }
            }
            ruleList.add(SourceRule(webJsMatcher.group(1) ?: "", Mode.WebJs))
            start = webJsMatcher.end()
        }
        if (ruleStr.length > start) {
            tmp = ruleStr.substring(start).trim { it <= ' ' }
            if (tmp.isNotEmpty()) {
                ruleList.add(SourceRule(tmp, mMode))
            }
        }
        return ruleList
    }

    private fun getOrCreateSingleSourceRule(rule: String): List<SourceRule> {
        // F-P1-C4 LruCache 已有 maxSize=64 的 LRU 淘汰，无需 getOrPutLimit 的 16 上限
        return stringRuleCache.get(rule) ?: listOf(SourceRule(rule)).also {
            stringRuleCache.put(rule, it)
        }
    }

    /**
     * 规则解析结果快照（不可变）——对齐 legadoC ResolvedSourceRule
     * makeUpRule 的产物与规则定义分离，缓存命中的 SourceRule 永不被改写（修复缓存污染：V1 跨分支键访问/V2 replaceRegex 残留/V3 重入半更新）
     */
    internal data class ResolvedSourceRule(
        val rule: String,
        val replaceRegex: String = "",
        val replacement: String = "",
        val replaceFirst: Boolean = false,
        val paramSize: Int = 0
    )

    /**
     * 规则类
     */
    inner class SourceRule internal constructor(
        ruleStr: String,
        internal var mode: Mode = Mode.Default
    ) {
        internal val rule: String
        internal val putMap = HashMap<String, String>()
        private val ruleParam = ArrayList<String>()
        private val ruleType = ArrayList<Int>()
        private val getRuleType = -2
        private val jsRuleType = -1
        private val defaultRuleType = 0

        init {
            var rule0 = when {
                mode == Mode.Js || mode == Mode.Regex -> ruleStr
                ruleStr.startsWith("@CSS:", true) -> {
                    mode = Mode.Default
                    ruleStr
                }

                ruleStr.startsWith("@@") -> {
                    mode = Mode.Default
                    ruleStr.substring(2)
                }

                ruleStr.startsWith("@XPath:", true) -> {
                    mode = Mode.XPath
                    ruleStr.substring(7)
                }

                ruleStr.startsWith("@Json:", true) -> {
                    mode = Mode.Json
                    ruleStr.substring(6)
                }

                isJSON || ruleStr.startsWith("$.") || ruleStr.startsWith("$[") -> {
                    mode = Mode.Json
                    ruleStr
                }

                ruleStr.startsWith("/") -> {//XPath特征很明显,无需配置单独的识别标头
                    mode = Mode.XPath
                    ruleStr
                }

                else -> ruleStr
            }
            //分离put（单次赋值给 val rule；splitPutRule 结果即规则定义最终态，其后只读）
            rule = splitPutRule(rule0, putMap)
            //@get,{{ }}, 拆分
            var start = 0
            var tmp: String
            val evalMatcher = evalPattern.matcher(rule)

            if (evalMatcher.find()) {
                tmp = rule.substring(start, evalMatcher.start())
                if (mode != Mode.Js && mode != Mode.Regex &&
                    (evalMatcher.start() == 0 || !tmp.contains("##"))
                ) {
                    mode = Mode.Regex
                }
                do {
                    if (evalMatcher.start() > start) {
                        tmp = rule.substring(start, evalMatcher.start())
                        splitRegex(tmp)
                    }
                    tmp = evalMatcher.group()
                    when {
                        tmp.startsWith("@get:", true) -> {
                            ruleType.add(getRuleType)
                            ruleParam.add(tmp.substring(6, tmp.lastIndex))
                        }

                        tmp.startsWith("{{") -> {
                            ruleType.add(jsRuleType)
                            ruleParam.add(tmp.substring(2, tmp.length - 2))
                        }

                        else -> {
                            splitRegex(tmp)
                        }
                    }
                    start = evalMatcher.end()
                } while (evalMatcher.find())
            }
            if (rule.length > start) {
                tmp = rule.substring(start)
                splitRegex(tmp)
            }
        }

        /**
         * 拆分\$\d{1,2}
         */
        private fun splitRegex(ruleStr: String) {
            var start = 0
            var tmp: String
            val ruleStrArray = ruleStr.split("##")
            val regexMatcher = regexPattern.matcher(ruleStrArray[0])

            if (regexMatcher.find()) {
                if (mode != Mode.Js && mode != Mode.Regex) {
                    mode = Mode.Regex
                }
                do {
                    if (regexMatcher.start() > start) {
                        tmp = ruleStr.substring(start, regexMatcher.start())
                        ruleType.add(defaultRuleType)
                        ruleParam.add(tmp)
                    }
                    tmp = regexMatcher.group()
                    ruleType.add(tmp.substring(1).toInt())
                    ruleParam.add(tmp)
                    start = regexMatcher.end()
                } while (regexMatcher.find())
            }
            if (ruleStr.length > start) {
                tmp = ruleStr.substring(start)
                ruleType.add(defaultRuleType)
                ruleParam.add(tmp)
            }
        }

        /**
         * 替换@get,{{ }}
         * 返回不可变快照（对齐 LC ResolvedSourceRule），不再原地改写 rule/replaceRegex 等字段——缓存命中的 SourceRule 恒为原始规则定义
         *
         * @param result      本段之前的规则输出（仍供 `@js:`/`$1` 等段使用）
         * @param hostContent 调用方的解析内容（原页面 / 当前列表项）；内联子规则 `{{...}}` 以它求值。
         *                    缺省回落到 [result] 仅为兼容旧调用点/测试构造，主链路一律显式传入。
         */
        internal fun makeUpRule(result: Any?, hostContent: Any? = null): ResolvedSourceRule =
            // W1-2.7：`{{}}` 子规则会回调本实例的 getString → 自引用模板会无限递归；
            // 此处按层计数，超限抛 RuleRecursionException（带 ruleName/规则片段）而非 StackOverflowError
            recursionGuard.enter(ruleName ?: rule) { resolveRule(result, hostContent) }

        private fun resolveRule(result: Any?, hostContent: Any? = null): ResolvedSourceRule {
            val infoVal = StringBuilder()
            var resolvedRule = rule
            if (ruleParam.isNotEmpty()) {
                var index = ruleParam.size
                while (index-- > 0) {
                    val regType = ruleType[index]
                    when {
                        regType > defaultRuleType -> {
                            @Suppress("UNCHECKED_CAST")
                            (result as? List<String?>)?.run {
                                if (this.size > regType) {
                                    this[regType]?.let {
                                        infoVal.insert(0, it)
                                    }
                                }
                            } ?: infoVal.insert(0, ruleParam[index])
                        }

                        regType == jsRuleType -> {
                            if (isRule(ruleParam[index])) {
                                val ruleList = getOrCreateSingleSourceRule(ruleParam[index])
                                // 内联子规则 `{{...}}` 的求值内容必须是**调用方解析内容**（原页面 / 当前列表项），
                                // 而非本段之前的规则输出 result：否则 {{@@id.nowimg@src}}、{{$.id}} 之类依赖
                                // 原内容/列表项的子规则会静默取空（fix-analyze-inner-rule-context：订阅列表 JSON
                                // 栏目全空 + 订阅正文图片地址退化为相对路径）。
                                // 兼容说明：SourceRule 为 inner class 绑定创建实例，故 hostContent 必须由调用方显式给出，
                                // 这同时兼顾「规则集合跨实例复用」场景（RssParserByRule 并行 itemRule 逐项求值）。
                                getString(ruleList, hostContent ?: result).let {
                                    infoVal.insert(0, it)
                                }
                            } else {
                                when (val jsEval: Any? = evalJS(ruleParam[index], result)) {
                                    null -> Unit
                                    is String -> infoVal.insert(0, jsEval)
                                    is Double if jsEval % 1.0 == 0.0 -> infoVal.insert(
                                        0,
                                        String.format(Locale.ROOT, "%.0f", jsEval)
                                    )

                                    else -> infoVal.insert(0, jsEval.toString())
                                }
                            }
                        }

                        regType == getRuleType -> {
                            infoVal.insert(0, get(ruleParam[index]))
                        }

                        else -> infoVal.insert(0, ruleParam[index])
                    }
                }
                resolvedRule = infoVal.toString()
            }
            //分离正则表达式（作用于局部快照变量，不回写字段）
            val ruleStrS = resolvedRule.split("##")
            return ResolvedSourceRule(
                rule = ruleStrS[0].trim(),
                replaceRegex = ruleStrS.getOrElse(1) { "" },
                replacement = ruleStrS.getOrElse(2) { "" },
                replaceFirst = ruleStrS.size > 3,
                paramSize = ruleParam.size
            )
        }

        private fun isRule(ruleStr: String): Boolean {
            return ruleStr.startsWith('@') //js首个字符不可能是@，除非是装饰器，所以@开头规定为规则
                    || ruleStr.startsWith("$.")
                    || ruleStr.startsWith("$[")
                    || ruleStr.startsWith("//")
        }

        fun getParamSize(): Int {
            return ruleParam.size
        }
    }

    enum class Mode {
        XPath, Json, Default, Js, Regex, WebJs
    }

    /**
     * 保存数据
     */
    fun put(key: String, value: String): String {
        if (key == "bookName" || key == "title") {
            Debug.log("≡变量 $key 在特定情况下会被覆盖，建议使用其他键名")
        }
        chapter?.putVariable(key, value)
            ?: book?.putVariable(key, value)
            ?: ruleData?.putVariable(key, value)
            ?: source?.put(key, value)
        return value
    }

    /**
     * 获取保存的数据
     */
    fun get(key: String): String {
        when (key) {
            "bookName" -> book?.let {
                return it.name
            }

            "title" -> chapter?.let {
                return it.title
            }
        }
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: book?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: source?.get(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    /**
     * 执行JS
     */
    fun evalJS(jsStr: String, result: Any? = null): Any? {
        // W1-2.7：单次解析的 JS 墙钟预算（只拒绝新调用；Rhino 不可中断，不承诺强杀已执行脚本）
        ensureJsBudget()
        // P0-S4 书源类策略包裹（D5 观察放行/D11 实拦）+ P0-S2 cache 按源命名空间
        return source.withBookSourceClassPolicy {
            val bindings = buildScriptBindings { bindings ->
                bindings["java"] = this
                bindings["cookie"] = CookieStore
                bindings["cache"] = source.scriptCacheObject()
                bindings["source"] = source
                bindings["book"] = book
                bindings["result"] = result
                bindings["baseUrl"] = baseUrl
                bindings["chapter"] = chapter
                bindings["title"] = chapter?.title
                bindings["src"] = content
                bindings["nextChapterUrl"] = nextChapterUrl
                bindings["rssArticle"] = rssArticle
                bindings["fromBookInfo"] = isFromBookInfo
            }
            val topScope = source?.getShareScope(coroutineContext) ?: topScopeRef?.get()
            val scope = if (topScope == null) {
                RhinoScriptEngine.getRuntimeScope(bindings).apply {
                    if (evalJSCallCount++ > 16) {
                        topScopeRef = WeakReference(prototype)
                    }
                }
            } else {
                bindings.apply {
                    prototype = topScope
                }
            }
            val script = compileScriptCache(jsStr)
            script?.eval(scope, coroutineContext)
        }
    }

    /**
     * W1-2.7：单次解析的 JS 墙钟预算检查。
     *
     * 首次调用记录起点；超过 [JsWallClockPolicy.BUDGET_MS] 后**拒绝新调用**（抛
     * [NoStackTraceException]）。不打断正在执行的脚本 —— Rhino 无安全中断点。
     */
    private fun ensureJsBudget() {
        val now = System.currentTimeMillis()
        if (jsWallStartMs == 0L) {
            jsWallStartMs = now
            return
        }
        if (JsWallClockPolicy.isExhausted(jsWallStartMs, now)) {
            throw NoStackTraceException(
                "JS 执行超时（单次解析上限 ${JsWallClockPolicy.BUDGET_MS / 1000}s），已拒绝后续脚本调用" +
                    (ruleName?.let { "：$it" } ?: "")
            )
        }
    }

    private fun compileScriptCache(jsStr: String): CompiledScript? {
        return getOrCompileScript(jsStr)
    }

    override fun getSource(): BaseSource? {
        return source
    }

    override fun getTag(): String? {
        return source?.getTag() ?: ruleName
    }

    /**
     * js实现跨域访问,不能删
     */
    override fun ajax(url: Any): String? {
        val urlStr = if (url is List<*>) {
            url.firstOrNull().toString()
        } else {
            url.toString()
        }
        val analyzeUrl = AnalyzeUrl(
            urlStr,
            source = source,
            ruleData = book,
            coroutineContext = coroutineContext
        )
        return kotlin.runCatching {
            analyzeUrl.getStrResponse().body
        }.onFailure {
            coroutineContext.ensureActive()
            log("ajax(${urlStr}) error\n${it.stackTraceToString()}")
            it.printOnDebug()
        }.getOrElse {
            it.stackTraceStr
        }
    }

    /**
     * 重新获取book
     */
    fun reGetBook() {
        if (!preUpdateJs) throw NoStackTraceException("只能在 preUpdateJs 中调用")
        if (isFromBookInfo) {
            log("重新获取book")
        }
        val bookSource = source as? BookSource
        val book = book as? Book
        if (bookSource == null || book == null) return
        runBlocking(coroutineContext) {
            withTimeout(1800000) {
                WebBook.preciseSearchAwait(bookSource, book.name, book.author)
                    .getOrThrow().let {
                        book.bookUrl = it.bookUrl
                        it.variableMap.forEach { entry ->
                            book.putVariable(entry.key, entry.value)
                        }
                    }
                WebBook.getBookInfoAwait(bookSource, book, false)
            }
        }
    }

    /**
     * 更新tocUrl,有些书源目录url定期更新,可以在js调用更新
     */
    fun refreshTocUrl() {
        if (!preUpdateJs) throw NoStackTraceException("只能在 preUpdateJs 中调用")
        if (isFromBookInfo) {
            log("已跳过重复加载详情页，请优化代码")
            return
        }
        val bookSource = source as? BookSource
        val book = book as? Book
        if (bookSource == null || book == null) return
        runBlocking(coroutineContext) {
            withTimeout(1800000) {
                WebBook.getBookInfoAwait(bookSource, book, false)
            }
        }
    }

    companion object {
        private val evalPattern =
            Pattern.compile("@get:\\{[^}]+?\\}|\\{\\{[\\w\\W]*?\\}\\}", Pattern.CASE_INSENSITIVE)
        private val regexPattern = Pattern.compile("\\$\\d{1,2}")

        // F-P1-C5 全局缓存：scriptCache/regexCache 提升为 companion object，跨实例共享编译结果
        // 线程安全：LruCache 自带 synchronized + @Synchronized 保护编译操作
        // 已知上限：scriptCache 32条/regexCache 64条（LRU 自动淘汰） | 升级路径：无
        private val globalScriptCache = android.util.LruCache<String, CompiledScript>(32)
        private val globalRegexCache = android.util.LruCache<String, Regex?>(64)

        @Synchronized
        fun getOrCompileScript(script: String): CompiledScript? {
            globalScriptCache.get(script)?.let { return it }
            return kotlin.runCatching {
                RhinoScriptEngine.compile(script)
            }.getOrElse {
                AppLog.put("AnalyzeRule JS 编译失败: ${it.message}")
                null
            }?.also {
                globalScriptCache.put(script, it)
                AppLog.put("AnalyzeRule JS 编译并缓存: script 长度=${script.length}")
            }
        }

        @Synchronized
        fun getOrCompileRegex(pattern: String): Regex? {
            globalRegexCache.get(pattern)?.let { return it }
            return kotlin.runCatching {
                pattern.toRegex()
            }.getOrElse {
                AppLog.put("AnalyzeRule Regex 编译失败: ${it.message}")
                null
            }?.also {
                globalRegexCache.put(pattern, it)
            }
        }

        fun AnalyzeRule.setCoroutineContext(context: CoroutineContext): AnalyzeRule {
            coroutineContext = context.minusKey(ContinuationInterceptor)
            return this
        }

        fun AnalyzeRule.setRuleData(ruleData: RuleDataInterface?): AnalyzeRule {
            this.ruleData = ruleData
            return this
        }

        fun AnalyzeRule.setNextChapterUrl(nextChapterUrl: String?): AnalyzeRule {
            this.nextChapterUrl = nextChapterUrl
            return this
        }

        fun AnalyzeRule.setChapter(chapter: BookChapter?): AnalyzeRule {
            this.chapter = chapter
            return this
        }

    }

}

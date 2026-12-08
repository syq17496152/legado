package io.legado.app.model.jsSource

import com.google.gson.JsonObject
import com.script.buildScriptBindings
import com.script.rhino.RhinoClassShutter
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.SharedJsScope
import io.legado.app.utils.GSON
import kotlinx.coroutines.CancellationException
import org.mozilla.javascript.Function
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import kotlin.coroutines.CoroutineContext

/**
 * 从单文件脚本提取稳定的 [RssSource] 配置并校验函数契约。
 *
 * 与书源侧 [JsSourceConfig] 同构但**独立实现**：订阅源的 config 字段集、必备函数
 * （`articles`/`content`）与返回模型都不同，强行抽公共骨架会把两套语义耦在一起。
 * 共同点仅在「引擎 + jsLib 引用解析」，两处复用同一 [JsSourceEngine] 与 [JsSourceLibraryReference]。
 *
 * 契约见 `docs/specs/archive/2026-11-26-js-rss-source/design.md` AD-04。
 */
object RssJsSourceConfig {

    private const val CONFIG_PROPERTY = "config"
    private const val LEGACY_CONFIG_PROPERTY = "source"

    /** 订阅源必备函数：列表 + 正文。 */
    val requiredFunctions = listOf("articles", "content")

    /**
     * 订阅源 config 里出现这些键时一律剥离：
     * JS 源的能力由函数承载，声明式规则字段若被写入会造成「双路径」歧义。
     */
    private val strippedKeys = listOf(
        "mainJs",
        "ruleArticles",
        "ruleNextPage",
        "ruleTitle",
        "rulePubDate",
        "ruleDescription",
        "ruleImage",
        "ruleLink",
        "ruleContent",
        "ruleRoutes",
        "ruleEpisodes",
    )

    fun extract(
        text: String,
        coroutineContext: CoroutineContext? = null,
        externalJsLib: String? = null,
    ): RssSource {
        try {
            return RhinoClassShutter.withBookSourceClassPolicy(
                enabled = true,
                sourceLabel = "JS订阅源导入",
            ) {
                extractInternal(text, coroutineContext, externalJsLib)
            }
        } catch (error: CancellationException) {
            throw error
        }
    }

    private fun extractInternal(
        text: String,
        coroutineContext: CoroutineContext?,
        externalJsLib: String?,
    ): RssSource {
        val scope = RhinoScriptEngine.getRuntimeScope(buildScriptBindings { values ->
            values[JsSourceLibraryReference.SUPPORT_BINDING] = JsSourceLibraryReference.VERSION
        })
        SharedJsScope.installCryptoJs(scope, coroutineContext)
        try {
            RhinoScriptEngine.eval(text, scope, coroutineContext)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw NoStackTraceException("JS订阅源脚本执行失败: ${error.message}")
        }
        val (configName, config) = findConfig(scope, coroutineContext)
        val json = JsSourceEngine.normalizeJsResult(config, coroutineContext)
            ?: throw NoStackTraceException("$configName 配置对象无法解析")
        val jsonObject = runCatching { GSON.fromJson(json, JsonObject::class.java) }.getOrNull()
            ?: throw NoStackTraceException("$configName 配置对象不是合法对象")
        strippedKeys.forEach(jsonObject::remove)
        jsonObject.get("jsLib")?.takeIf {
            it.isJsonPrimitive && it.asJsonPrimitive.isString
        }?.let { library ->
            jsonObject.addProperty(
                "jsLib",
                JsSourceLibraryReference.resolve(library.asString, externalJsLib),
            )
        }
        normalizeSortUrl(jsonObject)
        val source = runCatching { GSON.fromJson(jsonObject, RssSource::class.java) }.getOrNull()
            ?: throw NoStackTraceException("$configName 配置对象字段类型不符")
        if (source.sourceUrl.isBlank()) {
            throw NoStackTraceException("JS订阅源 $configName.sourceUrl 不能为空")
        }
        if (source.sourceName.isBlank()) {
            throw NoStackTraceException("JS订阅源 $configName.sourceName 不能为空")
        }
        requiredFunctions.forEach { name ->
            if (ScriptableObject.getProperty(scope, name) !is Function) {
                throw NoStackTraceException("JS订阅源缺少必备函数 $name")
            }
        }
        // routes ↔ episodes 必须成对（与书源 exploreUrl ↔ explore 的配对校验同构）
        val hasRoutes = ScriptableObject.getProperty(scope, "routes") is Function
        val hasEpisodes = ScriptableObject.getProperty(scope, "episodes") is Function
        if (hasRoutes != hasEpisodes) {
            throw NoStackTraceException("JS订阅源 routes 与 episodes 必须成对实现")
        }
        source.mainJs = text
        return source
    }

    private fun findConfig(
        scope: Scriptable,
        coroutineContext: CoroutineContext?,
    ): Pair<String, Any> {
        val config = ScriptableObject.getProperty(scope, CONFIG_PROPERTY)
        val legacyConfig = ScriptableObject.getProperty(scope, LEGACY_CONFIG_PROPERTY)
        val hasConfig = config != null && config !== Scriptable.NOT_FOUND
        val hasLegacyConfig = legacyConfig != null && legacyConfig !== Scriptable.NOT_FOUND
        if (hasConfig && (!hasLegacyConfig || isCompleteConfig(config, coroutineContext))) {
            return CONFIG_PROPERTY to requireNotNull(config)
        }
        if (hasLegacyConfig) {
            return LEGACY_CONFIG_PROPERTY to requireNotNull(legacyConfig)
        }
        throw NoStackTraceException("JS订阅源缺少顶层 config 配置对象（兼容旧版 source）")
    }

    private fun isCompleteConfig(
        value: Any?,
        coroutineContext: CoroutineContext?,
    ): Boolean {
        val json = JsSourceEngine.normalizeJsResult(value, coroutineContext) ?: return false
        val jsonObject = runCatching { GSON.fromJson(json, JsonObject::class.java) }.getOrNull()
            ?: return false
        return runCatching {
            jsonObject.get("sourceUrl")?.asString?.isNotBlank() == true &&
                jsonObject.get("sourceName")?.asString?.isNotBlank() == true
        }.getOrDefault(false)
    }

    /**
     * `sortUrl` 归一化：
     * - 数组形式 `[{title,url}, ...]` ⇒ 声明式同款 `分类名::分类URL` 换行串；
     * - 字符串形式原样保留（作者可直接写多行串）。
     */
    private fun normalizeSortUrl(jsonObject: JsonObject) {
        val element = jsonObject.get("sortUrl") ?: return
        if (!element.isJsonArray) return
        val lines = element.asJsonArray.mapNotNull { item ->
            when {
                item.isJsonObject -> {
                    val obj = item.asJsonObject
                    val title = runCatching { obj.get("title")?.asString }.getOrNull()
                    val url = runCatching { obj.get("url")?.asString }.getOrNull()
                    if (title.isNullOrBlank() || url.isNullOrBlank()) null else "$title::$url"
                }
                item.isJsonPrimitive -> item.asString.takeIf { it.isNotBlank() }
                else -> null
            }
        }
        if (lines.isEmpty()) {
            jsonObject.remove("sortUrl")
        } else {
            jsonObject.addProperty("sortUrl", lines.joinToString("\n"))
        }
    }
}

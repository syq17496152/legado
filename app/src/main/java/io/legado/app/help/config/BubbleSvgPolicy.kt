package io.legado.app.help.config

import java.util.Locale

internal object BubbleSvgPolicy {
    // 事件处理器可能用空白或 `/` 分隔属性名（`<svg/onload=...>` 在浏览器 HTML 解析下同样可执行），
    // 旧正则只认空白 ⇒ `/` 写法可绕过校验。
    private val eventHandlerPattern = Regex("""[\s/]on[a-z]+\s*=""", RegexOption.IGNORE_CASE)
    private val hrefPattern = Regex(
        """(?:href|xlink:href)\s*=\s*(["'])(.*?)\1""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val urlPattern = Regex(
        """url\s*\((.*?)\)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun validate(svg: String) {
        val lower = svg.lowercase(Locale.ROOT)
        require("<svg" in lower) { "bubble template is not SVG" }
        require("<!doctype" !in lower && "<!entity" !in lower) { "bubble SVG contains XML entities" }
        require("<?xml-stylesheet" !in lower) { "bubble SVG contains an external stylesheet" }
        require("<script" !in lower && "<foreignobject" !in lower) { "bubble SVG contains active content" }
        require(!eventHandlerPattern.containsMatchIn(svg)) { "bubble SVG contains event handlers" }
        for (match in hrefPattern.findAll(svg)) {
            requireSafeReference(match.groupValues[2].trim(), "external reference")
        }
        for (match in urlPattern.findAll(svg)) {
            requireSafeReference(match.groupValues[1].trim().trim('"', '\''), "external URL")
        }
    }

    private fun requireSafeReference(value: String, description: String) {
        require(value.startsWith("#") || value.startsWith("data:image/", ignoreCase = true)) {
            "bubble SVG contains an $description"
        }
    }
}

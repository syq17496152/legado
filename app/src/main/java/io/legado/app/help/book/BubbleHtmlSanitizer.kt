package io.legado.app.help.book

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * W4-5.14（R-MD3-04）段评气泡 HTML 地址过滤。
 *
 * 段评内容来自第三方书源脚本，可能夹带外链/脚本/表单。气泡只应展示
 * **文本 + 站内锚点（`#fragment`）**：
 * - 外链 `<a>` 解包为纯文本（保留文字，不可点）；
 * - 脚本/内嵌对象/表单/自动跳转等危险节点整段移除；
 * - `on*` 事件属性与 `javascript:` 地址一律清除；
 * - 图片保留（头像/配图不是可点外链），但 `javascript:` 源被移除。
 *
 * 纯函数（jsoup 可在 JVM 单测直接跑），由 `BottomWebViewDialog` 在段评模式调用。
 * 正文合法链接不经过本过滤器（只在段评气泡启用）。
 */
object BubbleHtmlSanitizer {

    /** 整段移除的危险节点（含自动跳转/可执行内容） */
    private val DANGEROUS_TAGS = arrayOf(
        "script", "iframe", "frame", "frameset", "object", "embed", "applet",
        "form", "input", "button", "select", "textarea", "link", "meta", "base"
    )

    /**
     * 过滤段评 HTML。
     *
     * `null`/空白原样返回（交给调用方走原有空值分支）；解析失败也返回原文，
     * 避免因过滤把气泡整体打成空白。
     */
    fun sanitize(html: String?): String? {
        if (html.isNullOrBlank()) return html
        return kotlin.runCatching {
            val doc = Jsoup.parseBodyFragment(html)
            DANGEROUS_TAGS.forEach { doc.select(it).remove() }
            doc.select("a").forEach { anchor ->
                val href = anchor.attr("href").trim()
                if (href.startsWith("#")) {
                    // 站内锚点：保留，但去掉新窗口/事件与跳转属性
                    anchor.removeAttr("target")
                    stripEventAttributes(anchor)
                } else {
                    // 外链/站外锚点：解包为文本，气泡内不可点
                    anchor.unwrap()
                }
            }
            doc.select("*").forEach { element ->
                stripEventAttributes(element)
                val src = element.attr("src").trim()
                if (src.startsWith("javascript:", ignoreCase = true)) {
                    element.removeAttr("src")
                }
                if (element.hasAttr("srcdoc")) {
                    element.removeAttr("srcdoc")
                }
                if (element.tagName() == "a" && element.attr("href").trim().startsWith("javascript:", ignoreCase = true)) {
                    element.unwrap()
                }
            }
            doc.body().html()
        }.getOrElse { html }
    }

    private fun stripEventAttributes(element: Element) {
        element.attributes().asList()
            .map { it.key }
            .filter { it.lowercase().startsWith("on") }
            .forEach { element.removeAttr(it) }
    }
}

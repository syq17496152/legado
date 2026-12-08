package io.legado.app.help.importer

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist

/**
 * 导入时的 HTML 消毒（R-MOZ-03）。
 *
 * 🔴 **与 [io.legado.app.utils.HtmlFormatter] 语义相反，禁止互相调用**：
 * - `HtmlFormatter.format` 把标签**全部去掉**，得到纯文本（用于正文净化/朗读）；
 * - 本类**保留排版结构**，只移除可执行/可外联的危险部分。
 *
 * 移除项：`script/style/iframe/object/embed/form/input/button/select/textarea`、
 * 所有 `on*` 事件属性、`javascript:` 链接、`data:` 图片（避免内联载荷）；
 * 图片仅允许 `http/https`。
 *
 * **唯一例外（W2-3.5）**：Markdown 导入路径传 `allowDataImages = true` —— md 里的
 * `![x](data:image/png;base64,…)` 是**用户自有文件**的内容，不放行则图片必然丢失；
 * 该开关**只应在 md 转换处使用**，不得用于任意 HTML 导入。
 */
object HtmlSanitizer {

    private fun baseSafelist(): Safelist = Safelist.relaxed()
        .addTags("div", "hr", "blockquote", "s", "del", "ins")
        .removeTags(
            "script", "style", "iframe", "object", "embed",
            "form", "input", "button", "select", "textarea", "link", "meta"
        )
        .removeAttributes("img", "srcset", "sizes")
        .addProtocols("img", "src", "http", "https")
        .addProtocols("a", "href", "http", "https", "mailto")

    private val safelist: Safelist = baseSafelist()

    /** md 导入专用：额外放行 `data:` 图片（内联 base64）。 */
    private val safelistWithDataImages: Safelist = baseSafelist().addProtocols("img", "src", "data")

    private val outputSettings = Document.OutputSettings().prettyPrint(false)

    /**
     * 消毒一段 HTML；纯文本会自动包成段落（空行分段）。
     *
     * @param allowDataImages 是否放行 `data:` 图片（仅 md 导入路径使用）
     */
    fun sanitize(html: String, allowDataImages: Boolean = false): String {
        val source = if (html.contains("<")) {
            html
        } else {
            html.split(Regex("\\n\\s*\\n"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("") { "<p>${escape(it)}</p>" }
        }
        val active = if (allowDataImages) safelistWithDataImages else safelist
        return Jsoup.clean(source, "", active, outputSettings).trim()
    }

    /** 极简转义（仅用于把纯文本塞进 HTML 片段，不走 Jsoup 全量解析）。 */
    fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

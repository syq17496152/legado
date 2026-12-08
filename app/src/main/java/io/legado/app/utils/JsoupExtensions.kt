package io.legado.app.utils

import org.jsoup.internal.StringUtil
import org.jsoup.nodes.CDataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.Elements
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/** 默认命名空间（`xmlns="..."` 无前缀）在前缀集合中的标记。 */
private const val DEFAULT_NAMESPACE = ""


fun Element.textArray(): Array<String> {
    val sb = StringUtil.borrowBuilder()
    NodeTraversor.traverse(object : NodeVisitor {
        override fun head(node: Node, depth: Int) {
            if (node is TextNode) {
                appendNormalisedText(sb, node)
            } else if (node is Element) {
                if (sb.isNotEmpty() &&
                    (node.isBlock || node.tag().name == "br") &&
                    !lastCharIsWhitespace(sb)
                ) sb.append("\n")
            }
        }

        override fun tail(node: Node, depth: Int) {
            if (node is Element) {
                if (node.isBlock && node.nextSibling() is TextNode
                    && !lastCharIsWhitespace(sb)
                ) {
                    sb.append("\n")
                }
            }
        }
    }, this)
    val text = StringUtil.releaseBuilder(sb).trim { it <= ' ' }
    return text.splitNotBlank("\n")
}

fun Element.findNS(tag: String, namespace: HashSet<String>): Elements {
    return select("*|$tag").filter { el ->
        val name = el.tagName()
        if (name.contains(':')) {
            namespace.contains(name.substringBefore(':'))
        } else {
            // 2026-12-02：DAV 服务器允许用**默认命名空间**（`xmlns="DAV:"`）声明，此时标签无前缀。
            // 原实现只认前缀集合 ⇒ 默认命名空间下一条 response 都匹配不到，云备份列表变空。
            namespace.contains(DEFAULT_NAMESPACE)
        }
    }.toElements()
}

fun Element.findNSPrefix(namespaceURI: String): HashSet<String> {
    val prefixes = hashSetOf<String>()
    // 必须用 `[^xmlns]`（同时匹配 `xmlns` 与 `xmlns:*`）：`[^xmlns:]` 匹配不到默认命名空间声明。
    select("[^xmlns]").forEach { element ->
        element.attributes().forEach { attribute ->
            if (attribute.value != namespaceURI) return@forEach
            val name = attribute.key
            when {
                name == "xmlns" -> prefixes.add(DEFAULT_NAMESPACE)
                name.startsWith("xmlns:") -> prefixes.add(name.substring(6))
            }
        }
    }
    return prefixes
}

fun List<Element>.toElements() = Elements(this)

private fun appendNormalisedText(sb: StringBuilder, textNode: TextNode) {
    val text = textNode.wholeText
    if (preserveWhitespace(textNode.parentNode()) || textNode is CDataNode)
        sb.append(text)
    else StringUtil.appendNormalisedWhitespace(sb, text, lastCharIsWhitespace(sb))
}

private fun preserveWhitespace(node: Node?): Boolean {
    if (node is Element) {
        var el = node as Element?
        var i = 0
        do {
            if (el!!.tag().preserveWhitespace()) return true
            el = el.parent()
            i++
        } while (i < 6 && el != null)
    }
    return false
}

private fun lastCharIsWhitespace(sb: java.lang.StringBuilder): Boolean {
    return sb.isNotEmpty() && sb[sb.length - 1] == ' '
}


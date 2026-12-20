package io.legado.app.model.rss

import io.legado.app.data.entities.RssArticle
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.Debug
import io.legado.app.utils.NetworkUtils
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader

@Suppress("unused")
object RssParserDefault {

    @Throws(XmlPullParserException::class, IOException::class)
    fun parseXML(
        sortName: String,
        xml: String,
        sourceUrl: String
    ): Pair<MutableList<RssArticle>, String?> {
        return try {
            parseXmlInternal(sortName, xml, sourceUrl)
        } catch (e: XmlPullParserException) {
            // 部分源返回的 XML 含未转义裸 &（如链接带多个查询参数），KXmlParser 抛
            // "unterminated entity ref" 导致整页列表加载失败。仅在原样解析失败时，对
            // CDATA/注释之外的裸 & 做最小转义后重试一次；合法 XML 不进入此分支，零影响。
            val sanitized = escapeBareAmpersands(xml)
            if (sanitized != xml) {
                try {
                    return parseXmlInternal(sortName, sanitized, sourceUrl)
                } catch (retryError: XmlPullParserException) {
                    throw unwrapParseError(retryError, xml)
                }
            }
            throw unwrapParseError(e, xml)
        }
    }

    /**
     * 响应是 HTML 网页而非 RSS/Atom 订阅（如网页类型订阅源未配列表规则、把网页地址直接当源 URL）时，
     * HTML 本身不是 well-formed XML（未闭合 `<br>`、裸 `&` 等），转义后仍会被解析器拒绝。
     * 这里改抛可读业务异常，避免把 KXmlParser 底层 `XmlPullParserException` 直接暴露给用户。
     */
    private fun unwrapParseError(original: XmlPullParserException, xml: String): Exception =
        if (looksLikeHtml(xml)) {
            NoStackTraceException("该地址返回的是网页(HTML)，不是 RSS/Atom 订阅；网页源请勾选「单 URL」，或配置列表规则")
        } else {
            original
        }

    internal fun looksLikeHtml(xml: String): Boolean {
        val prefix = xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n').take(1024).lowercase()
        return prefix.startsWith("<!doctype html") || prefix.contains("<html")
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun parseXmlInternal(
        sortName: String,
        xml: String,
        sourceUrl: String
    ): Pair<MutableList<RssArticle>, String?> {

        val articleList = mutableListOf<RssArticle>()
        var currentArticle = RssArticle()

        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false

        val xmlPullParser = factory.newPullParser()
        xmlPullParser.setInput(StringReader(xml))

        // A flag just to be sure of the correct parsing
        var insideItem = false

        var eventType = xmlPullParser.eventType

        // Start parsing the xml
        loop@ while (eventType != XmlPullParser.END_DOCUMENT) {

            // Start parsing the item
            if (eventType == XmlPullParser.START_TAG) {
                when {
                    xmlPullParser.name.equals(RSS_ITEM, true) ->
                        insideItem = true
                    xmlPullParser.name.equals(RSS_ITEM_TITLE, true) ->
                        if (insideItem) currentArticle.title = xmlPullParser.nextText().trim()
                    xmlPullParser.name.equals(RSS_ITEM_LINK, true) ->
                        if (insideItem) currentArticle.link = xmlPullParser.nextText().trim()
                    xmlPullParser.name.equals(RSS_ITEM_THUMBNAIL, true) ->
                        if (insideItem) currentArticle.image = absoluteImageUrl(
                            sourceUrl, xmlPullParser.getAttributeValue(null, RSS_ITEM_URL)
                        )
                    xmlPullParser.name.equals(RSS_ITEM_ENCLOSURE, true) ->
                        if (insideItem) {
                            val type =
                                xmlPullParser.getAttributeValue(null, RSS_ITEM_TYPE)
                            if (type != null && type.contains("image/")) {
                                currentArticle.image = absoluteImageUrl(
                                    sourceUrl, xmlPullParser.getAttributeValue(null, RSS_ITEM_URL)
                                )
                            }
                        }
                    xmlPullParser.name
                        .equals(RSS_ITEM_DESCRIPTION, true) ->
                        if (insideItem) {
                            val description = xmlPullParser.nextText()
                            currentArticle.description = description.trim()
                            if (currentArticle.image == null) {
                                currentArticle.image =
                                    absoluteImageUrl(sourceUrl, getImageUrl(description))
                            }
                        }
                    xmlPullParser.name.equals(RSS_ITEM_CONTENT, true) ->
                        if (insideItem) {
                            val content = xmlPullParser.nextText().trim()
                            currentArticle.content = content
                            if (currentArticle.image == null) {
                                currentArticle.image =
                                    absoluteImageUrl(sourceUrl, getImageUrl(content))
                            }
                        }
                    xmlPullParser.name
                        .equals(RSS_ITEM_PUB_DATE, true) ->
                        if (insideItem) {
                            val nextTokenType = xmlPullParser.next()
                            if (nextTokenType == XmlPullParser.TEXT) {
                                currentArticle.pubDate = xmlPullParser.text.trim()
                            }
                            // Skip to be able to find date inside 'tag' tag
                            continue@loop
                        }
                    xmlPullParser.name.equals(RSS_ITEM_TIME, true) ->
                        if (insideItem) currentArticle.pubDate = xmlPullParser.nextText()
                }
            } else if (eventType == XmlPullParser.END_TAG
                && xmlPullParser.name.equals("item", true)
            ) {
                // The item is correctly parsed
                insideItem = false
                currentArticle.origin = sourceUrl
                currentArticle.sort = sortName
                articleList.add(currentArticle)
                currentArticle = RssArticle()
            }
            eventType = xmlPullParser.next()
        }
        articleList.firstOrNull()?.let {
            Debug.log(sourceUrl, "┌获取标题")
            Debug.log(sourceUrl, "└${it.title}")
            Debug.log(sourceUrl, "┌获取时间")
            Debug.log(sourceUrl, "└${it.pubDate}")
            Debug.log(sourceUrl, "┌获取描述")
            Debug.log(sourceUrl, "└${it.description}")
            Debug.log(sourceUrl, "┌获取图片url")
            Debug.log(sourceUrl, "└${it.image}")
            Debug.log(sourceUrl, "┌获取文章链接")
            Debug.log(sourceUrl, "└${it.link}")
        }
        return Pair(articleList, null)
    }

    /**
     * 转义 XML 中未被实体定义的裸 `&`（如 URL 查询串 `?a=1&b=2`），供原样解析失败后的重试使用。
     *
     * 仅处理 CDATA 与注释之外的区域；合法实体（amp/lt/gt/quot/apos、十进制与十六进制字符引用）
     * 原样保留，未知实体（如 `&nbsp;`）按字面转义，保证不再触发解析器异常。
     */
    internal fun escapeBareAmpersands(xml: String): String {
        if ('&' !in xml) return xml
        val sb = StringBuilder(xml.length + 16)
        var i = 0
        val len = xml.length
        while (i < len) {
            val c = xml[i]
            when {
                c == '<' && xml.startsWith(CDATA_START, i) -> {
                    val end = xml.indexOf(CDATA_END, i + CDATA_START.length)
                    val stop = if (end < 0) len else end + CDATA_END.length
                    sb.append(xml, i, stop)
                    i = stop
                }
                c == '<' && xml.startsWith(COMMENT_START, i) -> {
                    val end = xml.indexOf(COMMENT_END, i + COMMENT_START.length)
                    val stop = if (end < 0) len else end + COMMENT_END.length
                    sb.append(xml, i, stop)
                    i = stop
                }
                c == '&' -> {
                    val semi = findValidEntityEnd(xml, i)
                    if (semi > 0) {
                        sb.append(xml, i, semi + 1)
                        i = semi + 1
                    } else {
                        sb.append("&amp;")
                        i++
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    /**
     * 若 [ampIndex] 处是合法 XML 实体则返回结束分号下标，否则返回 -1。
     * 实体总长度上限 [MAX_ENTITY_TOKEN_LENGTH]，避免把远处的分号误判为实体结束。
     */
    private fun findValidEntityEnd(xml: String, ampIndex: Int): Int {
        val semi = xml.indexOf(';', ampIndex + 1)
        if (semi < 0 || semi - ampIndex > MAX_ENTITY_TOKEN_LENGTH) return -1
        val body = xml.substring(ampIndex + 1, semi)
        val valid = when {
            body == "amp" || body == "lt" || body == "gt" ||
                body == "quot" || body == "apos" -> true
            body.startsWith("#x") || body.startsWith("#X") ->
                body.length > 2 && body.substring(2).all(::isHexDigit)
            body.startsWith("#") ->
                body.length > 1 && body.substring(1).all(::isDigit)
            else -> false
        }
        return if (valid) semi else -1
    }

    private fun isDigit(c: Char): Boolean = c in '0'..'9'

    private fun isHexDigit(c: Char): Boolean =
        isDigit(c) || c in 'a'..'f' || c in 'A'..'F'

    /**
     * 封面地址补全为绝对地址（纯内存操作）。
     *
     * 缺陷背景：默认解析器此前把 `<media:thumbnail url>`、`<enclosure url>`、正文首个
     * `<img src>` 的原始值**直接**写入 `RssArticle.image`。订阅源给相对路径
     * （如 `/upload/cover.jpg`、`cover.png`）时该值原样入库，图片加载器按 URI 解析失败，
     * 表现为「封面全空」且无任何异常日志。绝对地址原样返回，故对既有源零影响。
     */
    private fun absoluteImageUrl(sourceUrl: String, raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { NetworkUtils.getAbsoluteURL(sourceUrl, it) }

    /**
     * Finds the first img tag and get the src as featured image
     *
     * @param input The content in which to search for the tag
     * @return The url, if there is one
     */
    private fun getImageUrl(input: String): String? {

        var url: String? = null
        val patternImg = "(<img [^>]*>)".toPattern()
        val matcherImg = patternImg.matcher(input)
        if (matcherImg.find()) {
            val imgTag = matcherImg.group(1)
            val patternLink = "src\\s*=\\s*\"([^\"]+)\"".toPattern()
            val matcherLink = patternLink.matcher(imgTag!!)
            if (matcherLink.find()) {
                url = matcherLink.group(1)!!.trim()
            }
        }
        return url
    }

    private const val CDATA_START = "<![CDATA["
    private const val CDATA_END = "]]>"
    private const val COMMENT_START = "<!--"
    private const val COMMENT_END = "-->"
    private const val MAX_ENTITY_TOKEN_LENGTH = 12
    private const val RSS_ITEM = "item"
    private const val RSS_ITEM_TITLE = "title"
    private const val RSS_ITEM_LINK = "link"
    private const val RSS_ITEM_CATEGORY = "category"
    private const val RSS_ITEM_THUMBNAIL = "media:thumbnail"
    private const val RSS_ITEM_ENCLOSURE = "enclosure"
    private const val RSS_ITEM_DESCRIPTION = "description"
    private const val RSS_ITEM_CONTENT = "content:encoded"
    private const val RSS_ITEM_PUB_DATE = "pubDate"
    private const val RSS_ITEM_TIME = "time"
    private const val RSS_ITEM_URL = "url"
    private const val RSS_ITEM_TYPE = "type"
}
package io.legado.app.help.share

import com.google.gson.JsonParser

/**
 * R28.4 接收端统一识别结果：扫码 / 粘贴 / 系统分享收到的文本 → 判定对象类型并走既有导入流程。
 */
sealed class SharedImport {
    /** 书源 JSON（对象或数组，含 `bookSourceUrl`） */
    data class BookSources(val json: String) : SharedImport()

    /** 订阅源 JSON（对象或数组，含 `sourceUrl`） */
    data class RssSources(val json: String) : SharedImport()

    /** 书籍分享串 `bookUrl#bookJson` */
    data class Book(val bookUrl: String, val bookJson: String) : SharedImport()

    /** `legado://` / `http(s)://` 直链（走在线导入 / 正常链接流程） */
    data class Link(val url: String) : SharedImport()

    /** 未识别为分享载荷（回退既有搜索/链接行为，不自动弹导入） */
    data class Unknown(val raw: String) : SharedImport()
}

/**
 * R28.4 分享载荷识别（纯函数，无 Android 依赖）。
 *
 * 判定顺序：legado:// 深链 → `bookUrl#json` 书籍串 → JSON 书源/订阅源 → http(s) 链接 → 未知。
 * 仅识别结构字段（`bookSourceUrl` / `sourceUrl` / `bookUrl#json`），不读取业务文案。
 */
object ShareImportParser {

    fun parse(raw: String?): SharedImport {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return SharedImport.Unknown("")
        if (text.startsWith("legado://", ignoreCase = true) ||
            text.startsWith("yuedu://", ignoreCase = true)
        ) {
            return SharedImport.Link(text)
        }
        parseBook(text)?.let { return it }
        parseSourceJson(text)?.let { return it }
        if (text.startsWith("http://", ignoreCase = true) ||
            text.startsWith("https://", ignoreCase = true)
        ) {
            return SharedImport.Link(text)
        }
        return SharedImport.Unknown(text)
    }

    /** 是否属于可自动提示导入的分享载荷（剪贴板提醒只对这三类弹，不骚扰普通文本/链接） */
    fun isImportable(shared: SharedImport): Boolean =
        shared is SharedImport.BookSources ||
            shared is SharedImport.RssSources ||
            shared is SharedImport.Book

    /** 去重用键（载荷首结构标识）；无法识别时返回 null */
    fun dedupeKey(shared: SharedImport): String? = when (shared) {
        is SharedImport.BookSources -> "bookSource:${shared.json.hashCode()}"
        is SharedImport.RssSources -> "rssSource:${shared.json.hashCode()}"
        is SharedImport.Book -> "book:${shared.bookUrl}"
        else -> null
    }

    private fun parseBook(text: String): SharedImport.Book? {
        val idx = text.indexOf('#')
        if (idx <= 0 || idx >= text.length - 1) return null
        val bookUrl = text.substring(0, idx).trim()
        if (!bookUrl.startsWith("http://", ignoreCase = true) &&
            !bookUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        val json = text.substring(idx + 1).trim()
        val element = kotlin.runCatching { JsonParser.parseString(json) }.getOrNull() ?: return null
        if (!element.isJsonObject) return null
        return SharedImport.Book(bookUrl, json)
    }

    private fun parseSourceJson(text: String): SharedImport? {
        if (!text.startsWith("[") && !text.startsWith("{")) return null
        val root = kotlin.runCatching { JsonParser.parseString(text) }.getOrNull() ?: return null
        val first = when {
            root.isJsonObject -> root.asJsonObject
            root.isJsonArray && root.asJsonArray.size() > 0 && root.asJsonArray[0].isJsonObject ->
                root.asJsonArray[0].asJsonObject
            else -> return null
        }
        return when {
            first.has("bookSourceUrl") -> SharedImport.BookSources(text)
            first.has("sourceUrl") -> SharedImport.RssSources(text)
            else -> null
        }
    }
}

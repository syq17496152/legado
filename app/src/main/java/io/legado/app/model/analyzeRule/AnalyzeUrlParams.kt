package io.legado.app.model.analyzeRule

import java.nio.charset.Charset

/**
 * 链接选项的纯参数策略（JVM 可测）。
 *
 * 缺陷背景：
 * 1. `encodeParams` 直接 `charset(name)`：链接选项里 charset 写成 `utf 8`/未知名字会抛
 *    IllegalCharsetNameException/UnsupportedCharsetException，整条请求失败并被误归因为网络/站点问题；
 * 2. 页码模板 `<a,b,c>` 只判 `page < pages.size`，`page=0/-1` 通过后 `pages[page-1]` 越界崩溃。
 */
internal object AnalyzeUrlParams {

    /** 空 ⇒ UTF-8；`escape` ⇒ 不编码（null）；非法名字 ⇒ UTF-8 兜底（不再抛异常）。 */
    fun resolveCharset(name: String?): Charset? = when {
        name.isNullOrEmpty() -> Charsets.UTF_8
        name == "escape" -> null
        else -> kotlin.runCatching { Charset.forName(name) }.getOrNull() ?: Charsets.UTF_8
    }

    /** 页码从 1 开始；非正数/越界统一取最后一个变体（与旧实现的越界回落一致，但不再崩溃）。 */
    fun selectPage(pages: List<String>, page: Int): String {
        if (pages.isEmpty()) return ""
        val index = if (page in 1..pages.size) page - 1 else pages.lastIndex
        return pages[index]
    }
}

package io.legado.app.help.source

import io.legado.app.data.entities.BaseSource
import io.legado.app.help.http.CookieStore

/**
 * WS-H / AD-16 / AD-29：源登录态摘要（App 调试页与 MCP/REST 共用同一份口径）。
 *
 * **只回「是否配置」与 Cookie 数量**，不返回任何 Cookie 内容 / 登录 JS 正文（输出安全）。
 */
data class SourceLoginInfo(
    val hasLoginUrl: Boolean,
    val hasLoginCheckJs: Boolean,
    val hasLoginUi: Boolean,
    val cookieCount: Int,
)

object SourceLoginInspector {

    /**
     * 读取源的登录态摘要。
     *
     * @param source 书源/订阅源（`BaseSource` 已提供 loginUrl / loginUi / getLoginJs）
     */
    fun inspect(source: BaseSource): SourceLoginInfo {
        val hasLoginUrl = !source.loginUrl.isNullOrBlank()
        val hasLoginCheckJs = runCatching { !source.getLoginJs().isNullOrBlank() }.getOrDefault(false)
        val hasLoginUi = !source.loginUi.isNullOrBlank()
        return SourceLoginInfo(
            hasLoginUrl = hasLoginUrl,
            hasLoginCheckJs = hasLoginCheckJs,
            hasLoginUi = hasLoginUi,
            cookieCount = cookieCount(source),
        )
    }

    /** Cookie 条数（来自 [CookieStore]，按源 key/域解析；只计数，不引用内容）。 */
    private fun cookieCount(source: BaseSource): Int {
        val raw = runCatching { CookieStore.getCookie(source.getKey()) }.getOrDefault("")
        if (raw.isBlank()) return 0
        return raw.split(';').count { it.isNotBlank() }
    }
}

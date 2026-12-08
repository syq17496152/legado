package io.legado.app.help.book

import io.legado.app.exception.TocEmptyException
import io.legado.app.exception.TocLoginWallException
import io.legado.app.help.http.StrResponse

/**
 * NB-05a 增量：目录加载失败时区分「需要登录」与真正的网络失败。
 *
 * 两条判定面：
 * 1. 失败已抛出（[isLoginWall]）——命中登录墙/验证页特征，或本就是专用异常；
 * 2. 目录解析为空（[shouldEscalateEmptyToc]）——真实站点被登录墙拦截时**通常返回 200/401 的登录页**，
 *    解析结果为空而不是抛网络异常，必须在「空目录」时补一次响应特征判定，否则会误报成解析失败。
 */
object TocLoginWallPolicy {

    private val LOGIN_HINTS = arrayOf(
        "登录", "登陆", "需要登录", "验证码", "验证",
        "login", "sign in", "captcha", "unauthorized", "forbidden"
    )

    /** 强特征：仅出现「登录」很可能只是导航栏里的「登录/注册」，必须同时出现下列之一才算登录页 */
    private val LOGIN_STRONG_HINTS = arrayOf(
        "密码", "验证码", "账号", "用户名", "password", "passwd",
        "login required", "please sign in", "请先登录", "登录后"
    )

    /** 跳转到登录页的 URL 特征（只在目录为空时参考） */
    private val LOGIN_URL_HINTS = arrayOf(
        "login", "signin", "sign_in", "passport", "logon", "auth/"
    )

    /** 响应体扫描上限：登录页判定只需开头部分，避免大目录页全量扫描 */
    private const val SCAN_LIMIT = 4000

    /**
     * @param message 失败异常消息（成功传 null）
     * @param httpCode 响应码（未知传 0）
     */
    fun isLoginWall(message: String?, httpCode: Int = 0): Boolean {
        if (httpCode == 401 || httpCode == 403) return true
        val text = message.orEmpty()
        if (text.isBlank()) return false
        return LOGIN_HINTS.any { text.contains(it, ignoreCase = true) }
    }

    /**
     * 失败对象归一化判定：专用异常直接归为登录墙，其余回落到消息判定。
     */
    fun isLoginWall(throwable: Throwable?): Boolean {
        if (throwable is TocLoginWallException) return true
        return isLoginWall(throwable?.localizedMessage)
    }

    /**
     * 目录解析为空时的登录墙归因（非空目录**不得**调用本方法）。
     *
     * 判定顺序：响应码 401/403 ⇒ 登录墙；跳转地址含登录特征 ⇒ 登录墙；
     * 响应体同时含「登录」与强特征（密码/验证码/账号…）⇒ 登录墙；其余按普通空目录处理。
     *
     * @param httpCode 目录请求响应码（未知传 0）
     * @param url 目录请求最终地址（未知传 null；只做特征匹配，不落日志）
     * @param body 目录响应体（未知传 null）
     */
    fun shouldEscalateEmptyToc(httpCode: Int, url: String?, body: String?): Boolean {
        if (httpCode == 401 || httpCode == 403) return true
        val urlText = url.orEmpty()
        if (urlText.isNotEmpty() && LOGIN_URL_HINTS.any { urlText.contains(it, ignoreCase = true) }) {
            return true
        }
        val text = body.orEmpty()
        if (text.isEmpty()) return false
        val sample = if (text.length > SCAN_LIMIT) text.substring(0, SCAN_LIMIT) else text
        val hasLoginWord = LOGIN_HINTS.any { sample.contains(it, ignoreCase = true) }
        if (!hasLoginWord) return false
        return LOGIN_STRONG_HINTS.any { sample.contains(it, ignoreCase = true) }
    }

    /**
     * 目录解析守卫：解析结果为空时按响应特征升级为登录墙异常，其余失败原样抛出。
     *
     * 之所以放在策略对象而非调用方，一是语义内聚，二是避免主链文件 `WebBook.kt` 继续膨胀
     * （G-38 单文件行数门禁 800 行）。内联零额外分配。
     */
    inline fun <T> guardEmptyToc(res: StrResponse, block: () -> T): T {
        return try {
            block()
        } catch (e: TocEmptyException) {
            if (shouldEscalateEmptyToc(res.code(), res.url, res.body)) {
                throw TocLoginWallException("目录需要登录（http=${res.code()}）")
            }
            throw e
        }
    }
}

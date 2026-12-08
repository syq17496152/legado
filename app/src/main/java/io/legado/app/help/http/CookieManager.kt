package io.legado.app.help.http

import android.webkit.CookieManager
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.help.CacheManager
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Connection

@Suppress("ConstPropertyName")
object CookieManager {
    /**
     * <domain>_session_cookie 会话期 cookie，应用重启后失效
     * <domain>_cookie cookies 缓存
     */

    const val cookieJarHeader = "CookieJar"

    /**
     * 从响应中保存Cookies
     */
    fun saveResponse(response: Response) {
        val url = response.request.url
        val headers = response.headers
        // W1-2.4：任务上下文内的 Cookie 只落任务容器，绝不回写全局
        val taskId = response.request.tag(AutoTaskTag::class.java)?.taskId
        saveCookiesFromHeaders(url, headers, taskId)
    }

    fun saveResponse(response: Connection.Response) {
        val url = response.url().toHttpUrlOrNull() ?: return
        val headers = response.multiHeaders().toHeaders()
        // Jsoup 路径无 Request 载体、拿不到任务标记 ⇒ 保守写全局（与改造前一致）。
        // 已知上限：纯 jsoup 取值的任务暂不享受任务级隔离（见 tasks 2.4 说明）。
        saveCookiesFromHeaders(url, headers, null)
    }

    private fun saveCookiesFromHeaders(url: HttpUrl, headers: Headers, taskId: String?) {
        val domain = NetworkUtils.getSubDomain(url.toString())
        val cookies = Cookie.parseAll(url, headers)

        if (taskId != null) {
            val allCookie = cookies.getString()
            if (allCookie.isNotBlank()) {
                TaskCookieJar.append(taskId, domain, allCookie)
            }
            return
        }

        val sessionCookie = cookies.filter { !it.persistent }.getString()
        updateSessionCookie(domain, sessionCookie)

        val cookieString = cookies.filter { it.persistent }.getString()
        CookieStore.replaceCookie(domain, cookieString)
    }

    /**
     * 加载Cookies到请求中
     */
    fun loadRequest(request: Request): Request {
        val url = request.url.toString()
        val domain = NetworkUtils.getSubDomain(url)

        // W1-2.4：任务内 = 任务容器优先（覆盖全局），全局只作为「用户手动登录」的兜底；
        // 非任务上下文行为与改造前完全一致。
        val taskId = request.tag(AutoTaskTag::class.java)?.taskId
        val cookie = if (taskId != null) {
            mergeCookies(CookieStore.getCookie(domain), TaskCookieJar.cookie(taskId, domain))
                ?: CookieStore.getCookie(domain)
        } else {
            CookieStore.getCookie(domain)
        }
        val requestCookie = request.header("Cookie")

        // T1-01：显式请求头优先 —— mergeCookiesToMap 是「后者覆盖前者」，
        // 故库在前、显式在后（原实现顺序反了 ⇒ 库中过期值顶掉书源 header 的现值，登录态/校验失败）
        val newCookie = mergeCookies(cookie, requestCookie) ?: return request

        kotlin.runCatching {
            return request.newBuilder()
                .header("Cookie", newCookie)
                .build()
        }.onFailure {
            CookieStore.removeCookie(url)
            val msg = "设置cookie出错，已清除cookie $domain cookie:$newCookie\n$it"
            AppLog.put(msg, it)
        }

        return request
    }

    fun getSessionCookie(domain: String): String? {
        return CacheManager.getFromMemory("${domain}_session_cookie") as? String
    }

    private fun updateSessionCookie(domain: String, cookies: String) {
        val sessionCookie = getSessionCookie(domain)
        if (sessionCookie.isNullOrEmpty()) {
            CacheManager.putMemory("${domain}_session_cookie", cookies)
            return
        }

        val ck = mergeCookies(sessionCookie, cookies) ?: return
        CacheManager.putMemory("${domain}_session_cookie", ck)
    }

    fun mergeCookies(vararg cookies: String?): String? {
        val cookieMap = mergeCookiesToMap(*cookies)
        return CookieStore.mapToCookie(cookieMap)
    }

    fun mergeCookiesToMap(vararg cookies: String?): MutableMap<String, String> {
        // 不能对过滤结果用 reduce：全部为空时 empty collection 会抛 UnsupportedOperationException
        // （原实现遇到「库与显式 cookie 都为空」即崩，现由 CookieMergePriorityTest 锁住）
        val result = HashMap<String, String>()
        cookies.filterNotNull().forEach { result.putAll(CookieStore.cookieToMap(it)) }
        return result
    }

    /**
     * 删除单个Cookie
     *
     * 写回契约（C-4）：删空必须写回空串清除存储 —— 会话层在内存、持久层在 DB + 内存镜像，
     * 两处都要清。旧实现用 `mapToCookie(...)?.let { 写回 }`，删掉最后一个键时 mapToCookie 返回 null
     * 导致写回被静默跳过，旧 Cookie 会在下次读取时复活（与「按键删除风控键」的承诺相悖）。
     */
    fun removeCookie(url: String, key: String) {
        if (key.isBlank()) return
        val domain = NetworkUtils.getSubDomain(url)

        // 与 CookieStore.replaceCookie 共用同一把锁（其读-改-写为 synchronized(this)）：
        // 否则「删键」与「服务端 Set-Cookie 写回」交错时，旧值可把刚删掉的键覆盖回来。
        synchronized(CookieStore) {
            // 会话层（内存）
            val sessionKey = "${domain}_session_cookie"
            getSessionCookie(domain)?.let { cookie ->
                when (val result = removeCookieKeyResult(cookie, key)) {
                    CookieRemovalResult.Absent -> Unit
                    CookieRemovalResult.Cleared -> CacheManager.putMemory(sessionKey, "")
                    is CookieRemovalResult.Remaining -> CacheManager.putMemory(sessionKey, result.cookie)
                }
            }

            // 持久层（DB + 内存镜像）：setCookie 允许空串清除（issue7 语义）
            val cookie = getCookieNoSession(url)
            when (val result = removeCookieKeyResult(cookie, key)) {
                CookieRemovalResult.Absent -> Unit
                CookieRemovalResult.Cleared -> CookieStore.setCookie(url, "")
                is CookieRemovalResult.Remaining -> CookieStore.setCookie(url, result.cookie)
            }
        }
    }

    fun getCookieNoSession(url: String): String {
        val domain = NetworkUtils.getSubDomain(url)
        val cacheCookie = CacheManager.getFromMemory("${domain}_cookie") as? String

        return if (cacheCookie != null) {  // 恢复原版行为：cache 有值（含空串）即返回，避免读到数据库旧 cookie（issue7 回归修复）
            cacheCookie
        } else {
            val cookieBean = runBlocking(IO) { appDb.cookieDao.get(domain) }
            cookieBean?.cookie ?: ""
        }
    }

    fun applyToWebView(url: String) {
        val baseUrl = NetworkUtils.getBaseUrl(url) ?: return
        val cookies = CookieStore.getCookie(url).splitNotBlank(";")
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeSessionCookies(null)
        cookies.forEach {
            cookieManager.setCookie(baseUrl, it)
        }
    }

    fun List<Cookie>.getString() = buildString {
        this@getString.forEachIndexed { index, cookie ->
            if (index > 0) append("; ")
            append(cookie.name).append('=').append(cookie.value)
        }
    }

    private fun Map<String, List<String>>.toHeaders(): Headers {
        return Headers.Builder().apply {
            this@toHeaders.forEach { (k, v) ->
                v.forEach {
                    add(k, it)
                }
            }
        }.build()
    }

}

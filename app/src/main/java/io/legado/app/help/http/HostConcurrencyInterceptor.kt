package io.legado.app.help.http

import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.help.log.DiagEvent
import okhttp3.Interceptor
import okhttp3.Response

/**
 * NB-06 补齐：同 host 并发上限拦截器（跨请求信号量）。
 *
 * 与 [RateLimitRetryInterceptor] 的分工：
 * - 本拦截器：**事前**压低同一站点的瞬时并发（降低被 429 的概率）
 * - [RateLimitRetryInterceptor]：**事后**对 429 按 Retry-After 退避重试
 *
 * 等待超时即放行（只记诊断事件），任何情况下都不改变请求成败语义。
 */
@Keep
object HostConcurrencyInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val host = chain.request().url.host
        val acquired = HostConcurrencyLimiter.acquire(host)
        if (!acquired) {
            // 只记技术结论：host 指纹 + 上限，不含 URL/查询参数
            AppLog.putEvent(
                scene = "http",
                step = "host_concurrency_wait_timeout",
                result = AppLog.RESULT_SKIP,
                extras = mapOf(
                    "host" to DiagEvent.hash8(host),
                    "limit" to HostConcurrencyLimiter.limit
                )
            )
        }
        return try {
            chain.proceed(chain.request())
        } finally {
            if (acquired) HostConcurrencyLimiter.release(host)
        }
    }
}

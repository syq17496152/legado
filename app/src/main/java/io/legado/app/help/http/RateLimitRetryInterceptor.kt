package io.legado.app.help.http

import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.help.log.DiagEvent
import okhttp3.Interceptor
import okhttp3.Response
import kotlin.random.Random

/**
 * NB-06：429 限流退避拦截器。
 *
 * 为什么放拦截层：书源/订阅源/图片/正文共用同一个 OkHttp 客户端，
 * 在单点统一识别 429 才能保证「同一策略、同一日志口径」，避免各业务各写一套。
 *
 * 安全/稳定性：
 * - 只对 429 生效，其它响应原样返回（零额外延迟）
 * - 重试前关闭上一个响应体，防连接泄漏
 * - 每次等待上限与次数上限由 [RetryAfterPolicy] 统一约束
 * - 日志只记 host 指纹与退避参数（不含 URL）
 */
@Keep
object RateLimitRetryInterceptor : Interceptor {

    private const val JITTER_MAX_MS = 250L

    override fun intercept(chain: Interceptor.Chain): Response {
        var response = chain.proceed(chain.request())
        var attempt = 0
        while (attempt < RetryAfterPolicy.MAX_ATTEMPTS && RetryAfterPolicy.isRateLimited(response.code)) {
            val retryAfter = RetryAfterPolicy.parseRetryAfterSeconds(response.header("Retry-After"))
            val delayMs = RetryAfterPolicy.delayForAttempt(
                attempt = attempt,
                retryAfterSeconds = retryAfter,
                jitterMs = Random.nextLong(0, JITTER_MAX_MS + 1)
            )
            AppLog.putEvent(
                scene = "http",
                step = "rate_limited",
                result = AppLog.RESULT_SKIP,
                extras = mapOf(
                    "attempt" to attempt + 1,
                    "delayMs" to delayMs,
                    "hasRetryAfter" to (retryAfter != null),
                    "host" to DiagEvent.hash8(chain.request().url.host)
                )
            )
            runCatching { response.close() }
            runCatching { Thread.sleep(delayMs) }
            attempt++
            response = chain.proceed(chain.request())
        }
        return response
    }
}

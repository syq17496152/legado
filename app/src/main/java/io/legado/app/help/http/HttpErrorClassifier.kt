package io.legado.app.help.http

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * W4-5.9（F5 / R-NS-26）：网络错误映射与重试分类（纯逻辑，JVM 可测）。
 *
 * 现状：`AnalyzeUrl` 只对「传输层异常」做 1 次固定 1s 重试，HTTP 状态码（401/404/429/5xx）
 * 与服务端错误一律交给上层，用户只看到原始异常文本。
 *
 * 现在统一收敛为一处判定：
 * - **网络类**（超时/DNS/连接/重置）→ 可退避重试；
 * - **鉴权类**（401/403）→ 不重试，引导重新登录；
 * - **限流**（429）与**服务端错误**（5xx）→ 可重试一次（指数退避）；
 * - **客户端错误**（其它 4xx）→ 不重试（重试只会重复被拒）；
 * - **SSL/未知** → 不重试（证书问题重试无意义）。
 */
object HttpErrorClassifier {

    enum class Kind {
        NETWORK, TIMEOUT, DNS, CONNECT, SSL,
        AUTH, RATE_LIMIT, CLIENT_ERROR, SERVER_ERROR, UNKNOWN
    }

    /** 判定结果：种类 + 是否可重试 + 最大重试次数 + 首次退避时长。 */
    data class Decision(
        val kind: Kind,
        val retryable: Boolean,
        val maxRetries: Int,
        val backoffMs: Long
    )

    private const val BASE_BACKOFF_MS = 1_000L
    private const val MAX_BACKOFF_MS = 8_000L

    fun classify(throwable: Throwable): Decision = when (throwable) {
        is SocketTimeoutException -> retryable(Kind.TIMEOUT, maxRetries = 1)
        is UnknownHostException -> retryable(Kind.DNS, maxRetries = 1)
        is ConnectException -> retryable(Kind.CONNECT, maxRetries = 1)
        is SSLException -> Decision(Kind.SSL, retryable = false, maxRetries = 0, backoffMs = 0L)
        is SocketException -> retryable(Kind.NETWORK, maxRetries = 1)
        is InterruptedIOException -> {
            // 区分「读超时」与「外部取消」：只有超时才值得重试
            if (throwable.message?.contains("timeout", true) == true) {
                retryable(Kind.TIMEOUT, maxRetries = 1)
            } else {
                Decision(Kind.NETWORK, retryable = false, maxRetries = 0, backoffMs = 0L)
            }
        }
        else -> {
            if (throwable.message?.contains("Connection reset", true) == true) {
                retryable(Kind.NETWORK, maxRetries = 1)
            } else {
                Decision(Kind.UNKNOWN, retryable = false, maxRetries = 0, backoffMs = 0L)
            }
        }
    }

    fun classifyStatus(statusCode: Int): Decision = when {
        statusCode == 401 || statusCode == 403 ->
            Decision(Kind.AUTH, retryable = false, maxRetries = 0, backoffMs = 0L)
        statusCode == 408 -> retryable(Kind.TIMEOUT, maxRetries = 1)
        statusCode == 429 -> retryable(Kind.RATE_LIMIT, maxRetries = 1)
        statusCode in 500..599 -> retryable(Kind.SERVER_ERROR, maxRetries = 1)
        statusCode in 400..499 ->
            Decision(Kind.CLIENT_ERROR, retryable = false, maxRetries = 0, backoffMs = 0L)
        else -> Decision(Kind.UNKNOWN, retryable = false, maxRetries = 0, backoffMs = 0L)
    }

    /** 第 [attempt] 次（从 0 起）重试前的退避：1s → 2s → 4s，封顶 8s。 */
    fun backoffMs(kind: Kind, attempt: Int): Long {
        if (attempt < 0) return 0L
        var value = BASE_BACKOFF_MS
        repeat(attempt.coerceAtMost(3)) { value = (value * 2).coerceAtMost(MAX_BACKOFF_MS) }
        return value
    }

    fun shouldRetry(decision: Decision, attempt: Int): Boolean =
        decision.retryable && attempt < decision.maxRetries

    private fun retryable(kind: Kind, maxRetries: Int): Decision =
        Decision(kind, retryable = true, maxRetries = maxRetries, backoffMs = backoffMs(kind, 0))
}

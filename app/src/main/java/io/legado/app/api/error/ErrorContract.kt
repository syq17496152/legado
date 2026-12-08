package io.legado.app.api.error

import io.legado.app.api.ReturnData
import io.legado.app.help.player.PlaybackErrorKind
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * 统一错误契约的唯一映射出口（AE-02 · 三端共用）。
 *
 * 三条硬约定（同时是 AE-03 的 C2 断言对象）：
 * 1. **调用方取消**（非超时的 [CancellationException]）**原样上抛** —— 取消不是业务错误，
 *    不得被映射成 `INTERNAL`/`500`（该误判会污染审计并把用户取消显示成「服务器内部错误」）；
 * 2. 映射表是**唯一权威**（下表），单测逐条锁定；新增/改动必须在 commit 里显式可见（golden 快照 E4）；
 * 3. 只做 `PlaybackErrorKind → ApiErrorCode` **单向**映射，不新建播放侧枚举（避免双源）。
 *
 * | 输入 | 输出 |
 * |---|---|
 * | `IllegalArgumentException`（入参校验） | `BAD_REQUEST` |
 * | `FileNotFoundException` / `NoSuchElementException` | `NOT_FOUND` |
 * | `TimeoutCancellationException` / `TimeoutException` / `SocketTimeoutException` | `TIMEOUT` |
 * | `IOException`（含 `UnknownHostException` 等网络类） | `UPSTREAM` |
 * | `IllegalStateException` | `INTERNAL`（见下方说明） |
 * | `PlaybackErrorKind.NETWORK / HTTP_STATUS / PARSE / LIVE_WINDOW` | `UPSTREAM` |
 * | `PlaybackErrorKind.RESOURCE` | `NOT_FOUND` |
 * | `PlaybackErrorKind.DECODE / UNSUPPORTED_CODEC` | `UNSUPPORTED` |
 * | `PlaybackErrorKind.UNKNOWN` | `INTERNAL` |
 * | 其余 `Throwable` | `INTERNAL` |
 *
 * **两处与设计稿的有意偏离**（均以「不改既有 HTTP 行为」硬约束为准，已写入 ae-02 §4/§8）：
 * - `IllegalStateException` → `INTERNAL` 而非 `BAD_REQUEST`：`ApiEnvelope` 改造前对它返回 **500**，
 *   归 400 会改变真实 HTTP 行为（goal 明令禁止）；
 * - 新增 `IOException` → `UPSTREAM`、`SocketTimeoutException` → `TIMEOUT`：否则「上游网络失败」
 *   落进 `INTERNAL`，`retryable` 永远为 false，AE-02 的核心价值（前端据 retryable 决定重试）失效。
 *
 * 依赖方向：本对象位于 `api/`，**不得**被 `service/kernel/` 反向依赖（G-22）。
 */
object ErrorContract {

    /** 异常 → 错误体（`source` 标明产生层，便于定位）。 */
    fun of(e: Throwable, source: String = SOURCE_WEB): ApiError {
        // 取消必须原样上抛：这不是「业务失败」，任何错误码都会误导调用方。
        if (e is CancellationException && e !is TimeoutCancellationException) {
            throw e
        }
        val code = when (e) {
            is TimeoutCancellationException, is TimeoutException, is SocketTimeoutException ->
                ApiErrorCode.TIMEOUT

            is IllegalArgumentException -> ApiErrorCode.BAD_REQUEST
            is FileNotFoundException, is NoSuchElementException -> ApiErrorCode.NOT_FOUND
            is IOException -> ApiErrorCode.UPSTREAM
            else -> ApiErrorCode.INTERNAL
        }
        return ApiError(
            code = code.name,
            httpStatus = code.httpStatus,
            retryable = code.retryable,
            message = e.localizedMessage ?: e.message ?: code.defaultMessage,
            traceId = newTraceId(),
            source = source,
        )
    }

    /** 播放错误大类 → 统一错误码（**单向**，不新建播放枚举）。 */
    fun of(kind: PlaybackErrorKind, message: String, source: String = SOURCE_PLAYER): ApiError {
        val code = when (kind) {
            PlaybackErrorKind.NETWORK,
            PlaybackErrorKind.HTTP_STATUS,
            PlaybackErrorKind.PARSE,
            PlaybackErrorKind.LIVE_WINDOW -> ApiErrorCode.UPSTREAM

            PlaybackErrorKind.RESOURCE -> ApiErrorCode.NOT_FOUND

            PlaybackErrorKind.DECODE,
            PlaybackErrorKind.UNSUPPORTED_CODEC -> ApiErrorCode.UNSUPPORTED

            PlaybackErrorKind.UNKNOWN -> ApiErrorCode.INTERNAL
        }
        return ApiError(
            code = code.name,
            httpStatus = code.httpStatus,
            retryable = code.retryable,
            message = message.ifBlank { code.defaultMessage },
            traceId = newTraceId(),
            source = source,
        )
    }

    /** 按枚举名构造错误体（供 MCP 等已有字符串类别的层复用，保证形状一致）。 */
    fun of(code: ApiErrorCode, message: String, source: String): ApiError = ApiError(
        code = code.name,
        httpStatus = code.httpStatus,
        retryable = code.retryable,
        message = message.ifBlank { code.defaultMessage },
        traceId = newTraceId(),
        source = source,
    )

    /** 8 位十六进制关联 ID（足够关联日志，且不含任何业务数据）。 */
    fun newTraceId(): String =
        String.format(Locale.ROOT, "%08x", ThreadLocalRandom.current().nextInt())

    /** 只补 `error` 字段，老字段（isSuccess/errorMsg/data/code）一律不动。 */
    fun wrap(data: ReturnData, error: ApiError?): ReturnData {
        if (error != null) data.setError(error)
        return data
    }

    const val SOURCE_WEB = "web"
    const val SOURCE_MCP = "mcp"
    const val SOURCE_KERNEL = "kernel"
    const val SOURCE_PLAYER = "player"
}

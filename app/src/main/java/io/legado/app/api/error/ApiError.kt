package io.legado.app.api.error

import androidx.annotation.Keep

/**
 * 统一错误体（AE-02）：随响应返回的 `error` 对象，**只加不改**。
 *
 * - 顶层 `isSuccess` / `errorMsg` / `data` / `code` 语义完全不变（REQ-1-302 红线）；
 * - 本对象是**唯一新增**的顶层字段，成功响应时为 `null`（Gson 默认不序列化 null ⇒ 老前端零感知）。
 *
 * `@Keep`：R8 × Gson 反射模型（门禁 G-04），字段名必须保留。
 * `traceId` 为 8 位十六进制，仅用于串联同一请求的 Web / MCP / 内核日志，**不含任何业务数据**。
 *
 * 依据：docs/specs/short-drama-selfhost-20261123/ae-02-error-contract.md §2.2 / §3
 */
@Keep
data class ApiError(
    /** 枚举名（[ApiErrorCode.name]），权威错误类别。 */
    val code: String,
    /** 对应 HTTP 状态码（辅助信息；部分反代/客户端会改写状态码，以 `code` 为准）。 */
    val httpStatus: Int,
    /** 是否值得重试（前端据此决定是否给「重试」按钮）。 */
    val retryable: Boolean,
    /** 人读文案（服务端中文即可；国际化在展示层做）。 */
    val message: String,
    /** 同一次请求内的关联 ID（8 位十六进制）。 */
    val traceId: String,
    /** 产生该错误的层：`web` / `mcp` / `kernel` / `player`。 */
    val source: String,
)

package io.legado.app.help.error

/**
 * 错误诊断串（R30.7）：用户「复制诊断」时给客服/日志用的最小信息集。
 *
 * 安全边界（硬约束）：**只允许**错误码/分类/可重试性/时间/版本/机型/SDK；禁止把 URL、query、
 * cookie、token 等带出去 —— `detail` 里的敏感片段先经 [sanitize] 脱敏，日志原文也不上传。
 */
object AppErrorDiag {

    private val SENSITIVE = Regex(
        "(https?://\\S+|(?:cookie|token|auth|password|secret|passwd|key)=[^\\s&]+)",
        RegexOption.IGNORE_CASE
    )

    fun build(
        error: AppError,
        timestamp: String,
        versionName: String,
        model: String,
        sdkInt: Int
    ): String = buildString {
        append("code=").append(error.code).append('\n')
        append("category=").append(error.category.name).append('\n')
        append("retryable=").append(error.retryable).append('\n')
        append("time=").append(timestamp).append('\n')
        append("version=").append(versionName).append('\n')
        append("device=").append(sanitize(model)).append('\n')
        append("sdk=").append(sdkInt)
        val detail = error.detail
        if (!detail.isNullOrBlank()) {
            append('\n').append("detail=").append(sanitize(detail))
        }
    }

    /** 把 URL 与常见密钥键值对替换成 `***`；其余文本原样保留（便于定位错误类型）。 */
    fun sanitize(raw: String): String = SENSITIVE.replace(raw, "***")
}

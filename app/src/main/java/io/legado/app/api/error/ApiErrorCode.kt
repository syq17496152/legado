package io.legado.app.api.error

/**
 * 统一错误码（AE-02 · 6 类，跨 Web / MCP / 内核 / 播放共用）。
 *
 * 为什么是 6 类而不是竞品那 2 类（`BadRequest` / `Internal`）：
 * M 已有两个**真实语义**在分别使用 —— 504 超时（`ApiEnvelope`）与「不可解码」（`PlaybackErrorKind`）。
 * 压成 2 类会造成现存能力回退，因此 6 类 = 竞品 2 类 + M 已有 2 类 + M 播放 2 类，是「不丢语义」的最小集。
 *
 * `retryable` 单独成字段而不靠 HTTP 码推断：`UNSUPPORTED` 用 415 但语义是「终止」，
 * `UPSTREAM` 用 502 且可重试 —— 前端不该自己维护映射表。
 *
 * 纯枚举、零 Android 依赖 ⇒ 可直接 JVM 单测。
 *
 * 依据：docs/specs/short-drama-selfhost-20261123/ae-02-error-contract.md §2.1
 */
enum class ApiErrorCode(
    val httpStatus: Int,
    val retryable: Boolean,
    val defaultMessage: String
) {
    /** 入参 / 规则 / JSON 非法，重试无用。 */
    BAD_REQUEST(400, false, "请求参数非法"),

    /** 资源不存在（文件 / 记录 / 章节）。 */
    NOT_FOUND(404, false, "资源不存在"),

    /** 本机能力不支持（解码 / 格式 / 协议）。 */
    UNSUPPORTED(415, false, "当前设备不支持该格式"),

    /** 上游源站 / 网络失败，可换源或重试。 */
    UPSTREAM(502, true, "上游服务不可用"),

    /** 超时（与上游失败分开，便于前端切换兜底策略）。 */
    TIMEOUT(504, true, "请求超时"),

    /** 未归类 / 程序缺陷。 */
    INTERNAL(500, false, "服务器内部错误");

    companion object {
        /** 按枚举名解析；无匹配时保守归 [INTERNAL]（宁可提示，不猜可重试）。 */
        fun ofName(name: String?): ApiErrorCode =
            entries.firstOrNull { it.name == name } ?: INTERNAL
    }
}

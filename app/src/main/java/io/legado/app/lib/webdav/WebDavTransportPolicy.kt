package io.legado.app.lib.webdav

/**
 * WebDAV 传输安全判定（R-INK-02）。
 *
 * 背景：`WebDav.toHttpUrl` 会把 `dav://` 映射成 `http://`（明文），而 `AppWebDav` 直接采用用户
 * 填写的地址、不做 scheme 校验 —— 账号密码可能以明文发出。本策略把「是否允许明文」变成**显式选择**：
 * 默认拒绝，用户在设置里开启后才放行并给出警告。
 *
 * 纯函数：不读偏好、不碰网络，便于单测。
 */
sealed interface WebDavTransportDecision {
    /** `https://` / `davs://`：直接放行。 */
    data object Allow : WebDavTransportDecision

    /** 明文但用户显式开启：放行，调用方应提示「凭据将明文传输」。 */
    data object AllowWithWarning : WebDavTransportDecision

    /** 拒绝，并带结构化原因（写入日志/异常信息）。 */
    data class Deny(val reason: String) : WebDavTransportDecision
}

object WebDavTransportPolicy {

    /**
     * @param url WebDAV 根地址（如 `https://host/dav/`、`davs://host/dav/`、`http://host/dav/`）
     * @param allowCleartext 用户是否显式允许明文传输
     */
    fun decide(url: String, allowCleartext: Boolean): WebDavTransportDecision {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", "").lowercase()
        return when (scheme) {
            "https", "davs" -> WebDavTransportDecision.Allow
            "http", "dav" -> if (allowCleartext) {
                WebDavTransportDecision.AllowWithWarning
            } else {
                WebDavTransportDecision.Deny("cleartext_requires_opt_in")
            }
            "" -> WebDavTransportDecision.Deny("missing_scheme")
            else -> WebDavTransportDecision.Deny("unsupported_scheme")
        }
    }
}

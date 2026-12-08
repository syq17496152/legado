package io.legado.app.web.utils

/**
 * T1-50：POST 请求体读取策略（纯函数 ⇒ JVM 可单测）。
 *
 * 缺陷：改造前对所有 POST **无条件** `parseBody`（含未注册路径与未授权请求）⇒
 * 任意请求都能把整包 body 读进内存。现口径：只有「命中路由且鉴权/限流通过」才读，
 * 且超过 1MB 直接 413；审计侧只保留前 2KB。
 *
 * 第二道闸门（[isParsedBodyTooLarge]）：`Content-Length` 可缺失（chunked），预检无从判断，
 * 解析后必须按实际字节再校验一次。判定范围仅 `postData`（URL 编码/JSON 文本）；
 * multipart 上传文件（备份导入、控制台 zip 安装）**不受** 1MB 文本上限约束。
 */
object RequestBodyPolicy {

    /** 请求体上限 1MB */
    const val MAX_BODY_BYTES = 1 shl 20

    /** 审计留痕正文上限（字符） */
    const val AUDIT_BODY_CHARS = 2048

    fun shouldReadBody(method: String?, routeMatched: Boolean, responseAlreadyReady: Boolean): Boolean {
        if (responseAlreadyReady) return false
        if (!routeMatched) return false
        return method?.equals("POST", ignoreCase = true) == true
    }

    fun isBodyTooLarge(contentLength: Long?): Boolean {
        return contentLength != null && contentLength > MAX_BODY_BYTES
    }

    /**
     * 解析后正文是否超限（**第二道闸门**）。
     *
     * 只信 `Content-Length` 会被绕过：NanoHTTPD 对 `Transfer-Encoding: chunked`（无 Content-Length）
     * 会一直读到块结束 ⇒ 预检拿到 null 直接放行，整包正文已经读进内存/临时文件。
     * 因此解析完成后再按 UTF-8 实际字节数兜底拒绝，并清空 postData 防止继续分发。
     *
     * 逐码点累计字节，避免为超限正文再分配一份等长 ByteArray；超过上限立即返回。
     */
    fun isParsedBodyTooLarge(postData: String?): Boolean {
        if (postData == null) return false
        var bytes = 0
        var index = 0
        while (index < postData.length) {
            val codePoint = postData.codePointAt(index)
            bytes += when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            if (bytes > MAX_BODY_BYTES) return true
            index += Character.charCount(codePoint)
        }
        return false
    }

    fun auditBody(postData: String?): String? {
        return postData?.take(AUDIT_BODY_CHARS)
    }
}

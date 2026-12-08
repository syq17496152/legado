package io.legado.app.help.http

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppLog.Level
import io.legado.app.constant.AppLog.TAG_NETWORK_LOG
import io.legado.app.help.config.AppConfig
import io.legado.app.help.logExecutor
import io.legado.app.utils.FileUtils
import io.legado.app.utils.LogUtils
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import splitties.init.appCtx
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.days

object NetworkLog {

    const val MAX_LOG_SIZE = 500
    const val BODY_PREVIEW_SIZE = 512L * 1024L
    private const val DEFAULT_SOURCE = "全局"
    private const val REDACTED = "[已脱敏]"
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    private val nextId = AtomicLong(0)
    private val items = arrayListOf<Entry>()
    private val sensitiveHeaderNames = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "api-key",
        "x-auth-token",
        "x-access-token",
        "x-csrf-token",
        "csrf-token"
    )
    /**
     * URL query 中的凭证参数（保留参数名，仅打码值）。
     *
     * ⚠️ 与 `service/kernel/DiagKernel` 的诊断打码**同一口径**（Kernel 侧为人工镜像）：
     * 此前本表缺 `key` / `signature` / `sig` / `cookie` / `credential` / `app_key` /
     * `client_secret` / `session_id` 等 ⇒ 网络日志页与 AI 导出的 URL 会泄露这些凭证。
     */
    private val credentialQueryPattern = Regex(
        "([?&](?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|app[_-]?key" +
            "|client[_-]?secret|secret[_-]?key|credential(?:s)?|authorization|signature" +
            "|session(?:[_-]?id)?|token|secret|password|passwd|pwd|auth|sign|sig|cookie|key)=)[^&#\\s]*",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val quotedCredentialPattern = Regex(
        "(\"(?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|auth|authorization|token|secret|password|passwd|pwd|session(?:id)?)\"\\s*:\\s*\")[^\"]*(\")",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val formCredentialPattern = Regex(
        "((?:^|[&\\s])(?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|auth|authorization|token|secret|password|passwd|pwd|session(?:id)?)=)[^&\\s]*",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val bearerCredentialPattern = Regex(
        "\\b(Bearer\\s+)[A-Za-z0-9._~+/=-]+",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val basicCredentialPattern = Regex(
        "\\b(Basic\\s+)[A-Za-z0-9._~+/=-]+",
        setOf(RegexOption.IGNORE_CASE)
    )

    val isEnabled: Boolean
        get() = AppConfig.recordNetworkLog

    val logs: List<Entry>
        @Synchronized get() = items.toList()

    @Synchronized
    fun find(id: Long): Entry? {
        return items.firstOrNull { it.id == id }
    }

    @Synchronized
    fun clear() {
        items.clear()
    }

    fun recordOkHttp(
        request: Request,
        response: Response?,
        tookMs: Long,
        error: Throwable? = null
    ) {
        if (!isEnabled) return
        add(
            Entry(
                id = nextId.incrementAndGet(),
                time = System.currentTimeMillis(),
                source = displaySource(request.networkLogSource()),
                type = "OkHttp",
                method = request.method,
                url = redactUrlForLog(request.url.toString()),
                statusCode = response?.code,
                tookMs = tookMs,
                requestHeaders = formatHeaders(request.headers),
                requestBody = requestBodyText(request),
                responseHeaders = response?.headers?.let { formatHeaders(it) },
                responseBody = response?.previewBodyText(),
                error = error?.stackTraceToString()
            )
        )
    }

    fun recordEvent(
        type: String,
        method: String,
        url: String,
        requestHeaders: String? = null,
        requestBody: String? = null,
        statusCode: Int? = null,
        tookMs: Long? = null,
        responseHeaders: String? = null,
        responseBody: String? = null,
        error: Throwable? = null,
        source: String? = null
    ) {
        if (!isEnabled) return
        add(
            Entry(
                id = nextId.incrementAndGet(),
                time = System.currentTimeMillis(),
                source = displaySource(source),
                type = type,
                method = method,
                url = redactUrlForLog(url),
                statusCode = statusCode,
                tookMs = tookMs,
                requestHeaders = requestHeaders?.redactHeaderBlockCredentials(),
                requestBody = requestBody?.limitPreview()?.redactedForNetworkLog(),
                responseHeaders = responseHeaders?.redactHeaderBlockCredentials(),
                responseBody = responseBody?.limitPreview()?.redactedForNetworkLog(),
                error = error?.stackTraceToString()
            )
        )
    }

    @Synchronized
    private fun add(entry: Entry) {
        items.add(0, entry)
        while (items.size > MAX_LOG_SIZE) {
            items.removeLastOrNull()
        }
        persist(entry)
        logSlowOrError(entry)
    }

    private fun persist(entry: Entry) {
        logExecutor.execute {
            kotlin.runCatching {
                val root = appCtx.externalCacheDir ?: return@execute
                val logFolder = FileUtils.createFolderIfNotExist(root, "logs")
                cleanupExpired(logFolder)
                val fileName = "network-log-${LogUtils.getCurrentDateStr("yy-MM-dd")}.txt"
                val file = File(logFolder, fileName)
                file.appendText(entry.detail + "\n\n")
            }
        }
    }

    private fun cleanupExpired(logFolder: File) {
        val expiredTime = System.currentTimeMillis() - 7.days.inWholeMilliseconds
        logFolder.listFiles()?.forEach {
            if (it.name.startsWith("network-log-") && it.lastModified() < expiredTime) {
                it.delete()
            }
        }
    }

    private fun logSlowOrError(entry: Entry) {
        val isError = entry.error != null || (entry.statusCode ?: 0) >= 500
        val isSlow = (entry.tookMs ?: 0L) > 3000L
        if (!isError && !isSlow) return
        AppLog.putDebugWithTag(
            TAG_NETWORK_LOG,
            entry.summary,
            null,
            if (isError) Level.ERROR else Level.INFO
        )
    }

    internal fun displaySource(source: String?): String {
        return source?.takeIf { it.isNotBlank() } ?: DEFAULT_SOURCE
    }

    data class SourceLabel(val value: String)

    fun sourceLabel(value: String?): SourceLabel? {
        return value?.takeIf { it.isNotBlank() }?.let { SourceLabel(it) }
    }

    /** 任意自由文本的日志脱敏（JS 源调试摘要 / 异常信息对外展示前统一走这里） */
    fun redactFreeTextForLog(text: String): String =
        redactUrlForLog(redactCredentialsForLog(text))

    private fun Request.networkLogSource(): String? {
        return tag(SourceLabel::class.java)?.value?.takeIf { it.isNotBlank() }
    }

    fun formatHeaders(headers: Headers): String = buildString {
        for (index in 0 until headers.size) {
            val headerName = headers.name(index)
            val headerValue = if (headerName.isSensitiveHeaderName()) {
                REDACTED
            } else {
                headers.value(index).redactedForNetworkLog()
            }
            append(headerName).append(": ").append(headerValue).append('\n')
        }
    }.trimEnd()

    fun formatHeaders(headers: Map<String, String>): String {
        return headers.entries.joinToString("\n") { (name, value) ->
            val headerValue = if (name.isSensitiveHeaderName()) {
                REDACTED
            } else {
                value.redactedForNetworkLog()
            }
            "$name: $headerValue"
        }
    }

    fun redactCredentialsForLog(text: String): String {
        return text
            .replace(quotedCredentialPattern) { match ->
                match.groupValues[1] + REDACTED + match.groupValues[2]
            }
            .replace(formCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
            .replace(bearerCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
            .replace(basicCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
    }

    private fun String.redactedForNetworkLog(): String {
        return redactCredentialsForLog(this)
    }

    private fun String.isSensitiveHeaderName(): Boolean {
        return trim().lowercase(Locale.ROOT) in sensitiveHeaderNames
    }

    private fun String.redactHeaderBlockCredentials(): String {
        return lineSequence().joinToString("\n") { line ->
            val delimiterIndex = line.indexOf(':')
            if (delimiterIndex <= 0) {
                line.redactedForNetworkLog()
            } else {
                val name = line.substring(0, delimiterIndex)
                if (name.isSensitiveHeaderName()) {
                    "$name: $REDACTED"
                } else {
                    name + line.substring(delimiterIndex).redactedForNetworkLog()
                }
            }
        }
    }

    fun redactUrlForLog(url: String): String {
        return url.replace(credentialQueryPattern) { match ->
            match.groupValues[1] + REDACTED
        }
    }

    private fun requestBodyText(request: Request): String? {
        val body = request.body ?: return null
        return kotlin.runCatching {
            val buffer = okio.Buffer()
            body.writeTo(buffer)
            buffer.readUtf8().limitPreview().redactedForNetworkLog()
        }.getOrElse {
            "[request body unavailable: ${it.localizedMessage}]"
        }
    }

    private fun Response.previewBodyText(): String {
        return kotlin.runCatching {
            val preview = peekBody(BODY_PREVIEW_SIZE)
            val text = preview.string()
            val redactedText = text.redactedForNetworkLog()
            if (body.contentLength() > BODY_PREVIEW_SIZE) {
                "$redactedText\n[truncated at ${BODY_PREVIEW_SIZE} bytes]"
            } else {
                redactedText
            }
        }.getOrElse {
            "[response body unavailable: ${it.localizedMessage}]"
        }
    }

    private fun String.limitPreview(): String {
        val maxChars = BODY_PREVIEW_SIZE.toInt()
        return if (length > maxChars) {
            take(maxChars) + "\n[truncated at $BODY_PREVIEW_SIZE chars]"
        } else {
            this
        }
    }

    data class Entry(
        val id: Long,
        val time: Long,
        val source: String,
        val type: String,
        val method: String,
        val url: String,
        val statusCode: Int?,
        val tookMs: Long?,
        val requestHeaders: String?,
        val requestBody: String?,
        val responseHeaders: String?,
        val responseBody: String?,
        val error: String?
    ) {
        val summary: String
            get() = buildString {
                append('[').append(timeFormat.format(Date(time))).append("] ")
                append(type).append(' ')
                append(method).append(' ')
                statusCode?.let { append(it).append(' ') }
                tookMs?.let { append(it).append("ms ") }
                append(url)
                if (error != null) append("\nERROR: ").append(error.lineSequence().firstOrNull())
                append("\n").append(source)
            }

        val detail: String
            get() = buildString {
                append(summary)
                appendSection("Request headers", requestHeaders)
                appendSection("Request body", requestBody)
                appendSection("Response headers", responseHeaders)
                appendSection("Response body", responseBody)
                appendSection("Error", error)
            }

        private fun StringBuilder.appendSection(title: String, value: String?) {
            if (value.isNullOrEmpty()) return
            append("\n\n== ").append(title).append(" ==\n")
            append(value)
        }
    }
}

/**
 * 给请求挂上来源标签（纯日志用途）：单文件 JS 书的脚本发起请求时无 AnalyzeUrl，
 * 需显式标注才能在网络日志里归类到对应书源。
 */
fun Request.Builder.networkLogSource(sourceTag: String?): Request.Builder = apply {
    NetworkLog.sourceLabel(sourceTag)?.let { tag(it) }
}

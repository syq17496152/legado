package io.legado.app.model.tv

import com.google.gson.Gson
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.postJson
import io.legado.app.help.http.text
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

/**
 * 手机端 → TV 推送客户端（Phase 3.5 / 4.3；design-details §2）。
 *
 * 职责：
 * - 组装 [TvPushEnvelope]（payload = base64(nonce+ciphertext)，AAD 绑定 requestId/version）；
 * - 只允许私网地址（REQ-07：仅私网；避免误发公网/明文投递）；
 * - POST `<tvBaseUrl>/tv/push` 并解析 TV 返回的统一信封（isSuccess/errorMsg/data）。
 *
 * 纯函数（[buildEnvelope]/[isAllowedHost]/[normalizeBaseUrl]）与网络 IO 分离，便于单测。
 */
object TvPushClient {

    private val gson = Gson()

    /** TV 返回结果（data 为 null 表示响应形状异常）。 */
    data class PushResult(
        val success: Boolean,
        val message: String,
        val data: Map<*, *>? = null
    )

    /** 规整用户输入：补协议、去尾部斜杠；空/非法/非私网返回 null。 */
    fun normalizeBaseUrl(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val url = withScheme.toHttpUrlOrNull() ?: return null
        val host = url.host
        if (!isAllowedHost(host)) return null
        // 默认端口省略（okhttp 各版本 HttpUrl.defaultPort 可见性不一致，这里按协议自行判定）
        val defaultPort = if (url.scheme == "https") 443 else 80
        val port = if (url.port == defaultPort) "" else ":${url.port}"
        return "${url.scheme}://$host$port"
    }

    /** 仅允许私网/本机地址（10/8、172.16/12、192.168/16、127/8、169.254/16、IPv6 本机/ULA）。 */
    fun isAllowedHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty()) return false
        if (h == "localhost") return true
        if (h.contains(':')) {
            // IPv6：仅允许回环与 ULA(fc00::/7)/链路本地(fe80::/10)
            return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe8")
                || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb")
        }
        val parts = h.split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it < 0 || it > 255 }) return false
        return when {
            nums[0] == 10 -> true
            nums[0] == 127 -> true
            nums[0] == 192 && nums[1] == 168 -> true
            nums[0] == 172 && nums[1] in 16..31 -> true
            nums[0] == 169 && nums[1] == 254 -> true
            else -> false
        }
    }

    /**
     * 组装加密信封（供单测与调试复用）。
     *
     * @param requestId 幂等键；也是 AAD 组成部分，重试必须复用同一值
     * @param now 时间戳仅用于诊断留痕，不参与加密
     */
    fun buildEnvelope(
        pairCode: String,
        body: TvPushBody,
        requestId: String = UUID.randomUUID().toString(),
        version: Int = TvPushProtocol.VERSION,
        now: () -> Long = System::currentTimeMillis
    ): TvPushEnvelope {
        require(pairCode.isNotBlank()) { "配对码不能为空" }
        require(body.bookSources.size <= TvPushProtocol.MAX_SOURCES_PER_BATCH) { "单批书源超限" }
        require(body.rssSources.size <= TvPushProtocol.MAX_SOURCES_PER_BATCH) { "单批订阅源超限" }
        require((body.channels?.channels?.size ?: 0) <= TvPushProtocol.MAX_CHANNELS_PER_BATCH) { "单批频道超限" }
        val plain = gson.toJson(body).toByteArray(Charsets.UTF_8)
        val encrypted = TvPushCrypto.encrypt(pairCode, requestId, version, plain)
        return TvPushEnvelope(
            requestId = requestId,
            version = version,
            pairCode = pairCode,
            payload = Base64Codec.encode(encrypted)
        )
    }

    /** 推送（私网校验失败直接返回错误，不发请求）。 */
    suspend fun push(
        baseUrl: String,
        pairCode: String,
        body: TvPushBody,
        requestId: String = UUID.randomUUID().toString()
    ): PushResult {
        val normalized = normalizeBaseUrl(baseUrl)
            ?: return PushResult(false, "TV 地址无效（需私网地址，如 192.168.1.10:1122）")
        val envelope = kotlin.runCatching { buildEnvelope(pairCode, body, requestId) }
            .getOrElse { return PushResult(false, it.message ?: "加密失败") }
        val json = gson.toJson(envelope)
        val raw = kotlin.runCatching {
            okHttpClient.newCallResponseBody {
                url("$normalized/tv/push")
                postJson(json)
            }.use { it.text() }
        }.getOrElse { return PushResult(false, "连接 TV 失败：${it.message ?: "网络异常"}") }
        return parseResult(raw)
    }

    fun parseResult(raw: String): PushResult {
        val map = kotlin.runCatching { gson.fromJson(raw, Map::class.java) as Map<*, *> }.getOrNull()
            ?: return PushResult(false, "TV 响应不是合法 JSON")
        val success = map["isSuccess"] == true
        val message = map["errorMsg"]?.toString().orEmpty()
        val data = map["data"] as? Map<*, *>
        return if (success) {
            PushResult(true, message.ifBlank { "推送成功" }, data)
        } else {
            PushResult(false, message.ifBlank { "TV 拒绝了本次推送" }, data)
        }
    }

    /**
     * 标准 Base64 编码（NO_WRAP 等价）。
     *
     * 不用 android.util.Base64：JVM 单测里 Android stub 返回默认值（null）导致断言失真；
     * 也不依赖 java.util.Base64（API 26+，minSdk=23 不可用）。TV 端用 android.util.Base64 解码，
     * 两者产物均为 RFC 4648 标准字母表，可直接互通。
     */
    internal object Base64Codec {
        private const val TABLE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        fun encode(input: ByteArray): String {
            val sb = StringBuilder((input.size + 2) / 3 * 4)
            var i = 0
            while (i < input.size) {
                val b0 = input[i].toInt() and 0xFF
                val b1 = if (i + 1 < input.size) input[i + 1].toInt() and 0xFF else -1
                val b2 = if (i + 2 < input.size) input[i + 2].toInt() and 0xFF else -1
                sb.append(TABLE[b0 shr 2])
                sb.append(TABLE[((b0 and 0x03) shl 4) or ((b1.takeIf { it >= 0 } ?: 0) shr 4)])
                if (b1 >= 0) {
                    sb.append(TABLE[((b1 and 0x0F) shl 2) or ((b2.takeIf { it >= 0 } ?: 0) shr 6)])
                } else {
                    sb.append('=')
                }
                if (b2 >= 0) {
                    sb.append(TABLE[b2 and 0x3F])
                } else {
                    sb.append('=')
                }
                i += 3
            }
            return sb.toString()
        }
    }
}

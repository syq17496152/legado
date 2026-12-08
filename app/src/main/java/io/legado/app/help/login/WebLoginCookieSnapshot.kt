package io.legado.app.help.login

/**
 * W2-3.8.2：网页登录子进程 → 主进程的 **Cookie 快照**编解码（纯函数，无 Android 依赖 ⇒ JVM 可单测）。
 *
 * 为什么需要协议：登录 WebView 跑在独立进程（`SourceLoginProxyActivity`，`:web_login`），
 * 它的 Cookie 只存在于子进程自己的 profile 里；跨进程交接只能走 `Intent` 字符串，
 * 因此必须有稳定、可校验、可限额的线格式。
 *
 * 线格式（v1）：
 * ```
 * v1|<domain>|<name>=<value>;<name>=<value>...
 * ```
 * - `|`、`;`、`=`、`%` 与控制字符在 name/value/domain 内一律百分号转义 ⇒ 分隔符无歧义；
 * - 只承载 **name=value**：`Path`/`Expires`/`Domain` 等属性既不参与登录态，也不跨进程传递
 *   （`CookieManager.getCookie` 本就不返回它们，这里再做一层防御性剔除）；
 * - 总长度按 **UTF-8 字节** 限制在 [MAX_BYTES] 内，超限时**整条丢弃尾部 Cookie**（绝不切断一对），
 *   丢弃数量由 [EncodeResult.truncated] 上报，供调用方落诊断日志。
 */
object WebLoginCookieSnapshot {

    /** 协议版本（不兼容变更时必须换标签，旧标签一律拒绝）。 */
    const val VERSION_TAG = "v1"

    /** 快照体积上限（字节）。Cookie 头本身通常 < 4KB，8KB 已覆盖绝大多数站点且不撑爆 Binder。 */
    const val MAX_BYTES = 8 * 1024

    private const val META_SEPARATOR = '|'
    private const val PAIR_SEPARATOR = ';'
    private const val NAME_VALUE_SEPARATOR = '='
    private const val ESCAPE_PREFIX = '%'
    private const val HEX = "0123456789ABCDEF"

    /**
     * Cookie 属性名（大小写不敏感）。
     *
     * `CookieManager.getCookie` 返回的串里不会出现这些属性；但书源脚本/站点可能拼出
     * `Set-Cookie` 形态的串，若原样带进快照，主进程会把它当成名为 `Path` 的 Cookie 写入。
     * 统一剔除，保证「快照只含 name=value」。
     */
    private val ATTRIBUTE_NAMES = setOf(
        "path", "expires", "domain", "max-age", "secure", "httponly", "samesite",
        "priority", "partitioned", "version", "comment"
    )

    /** 编码结果。[truncated] 为 true 表示尾部有 Cookie 因超限被整条丢弃。 */
    data class EncodeResult(
        val snapshot: String,
        val kept: Int,
        val total: Int
    ) {
        val truncated: Boolean get() = kept < total
    }

    /** 解码结果：`domain` 是登录源标识，主进程必须校验它与当前书源一致后才落库。 */
    data class Decoded(val domain: String, val cookie: String)

    /**
     * 把 WebView 返回的 Cookie 串编码为快照。
     *
     * @param domain 登录源标识（调用方传书源 key，主进程据此防串源）
     * @param rawCookie `CookieManager.getCookie(url)` 的原始串（`a=1; b=2`）
     * @return 无有效 Cookie 或首条即超限时返回 null（调用方按「登录失败」处理）
     */
    fun encode(domain: String, rawCookie: String?): EncodeResult? {
        val pairs = parsePairs(rawCookie)
        if (pairs.isEmpty()) return null
        val head = VERSION_TAG + META_SEPARATOR + escape(domain) + META_SEPARATOR
        val builder = StringBuilder(head)
        var usedBytes = head.toByteArray(Charsets.UTF_8).size
        var kept = 0
        for ((name, value) in pairs) {
            val piece = buildString {
                if (kept > 0) append(PAIR_SEPARATOR)
                append(escape(name))
                append(NAME_VALUE_SEPARATOR)
                append(escape(value))
            }
            val pieceBytes = piece.toByteArray(Charsets.UTF_8).size
            if (usedBytes + pieceBytes > MAX_BYTES) break
            builder.append(piece)
            usedBytes += pieceBytes
            kept++
        }
        if (kept == 0) return null
        return EncodeResult(builder.toString(), kept, pairs.size)
    }

    /**
     * 解码快照。
     *
     * 任何结构不符（版本不认识 / 缺分隔符 / 无有效 Cookie / 明显超长）都返回 null，
     * 由调用方决定「不落库 + 回退」，绝不写入半截或来路不明的 Cookie。
     */
    fun decode(snapshot: String?): Decoded? {
        if (snapshot.isNullOrBlank()) return null
        // 转义后单字符最多 3 字节，以此给入参一个硬上限，避免异常巨大字符串进解析
        if (snapshot.toByteArray(Charsets.UTF_8).size > MAX_BYTES * 3) return null
        val first = snapshot.indexOf(META_SEPARATOR)
        if (first < 0) return null
        if (snapshot.substring(0, first) != VERSION_TAG) return null
        val second = snapshot.indexOf(META_SEPARATOR, first + 1)
        if (second < 0) return null
        val domain = unescape(snapshot.substring(first + 1, second))
        if (domain.isBlank()) return null
        val pairs = parsePairs(snapshot.substring(second + 1), percentEncoded = true)
        if (pairs.isEmpty()) return null
        val cookie = pairs.joinToString("${PAIR_SEPARATOR} ") { (name, value) ->
            "$name=$value"
        }
        return Decoded(domain, cookie)
    }

    /**
     * 解析 `name=value; name2=value2`。
     *
     * @param percentEncoded true 表示入参是快照负载（需要反转义），false 表示 WebView 原始串
     */
    private fun parsePairs(raw: String?, percentEncoded: Boolean = false): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = ArrayList<Pair<String, String>>()
        raw.split(PAIR_SEPARATOR).forEach { item ->
            val pair = item.trim()
            if (pair.isEmpty()) return@forEach
            val eq = pair.indexOf(NAME_VALUE_SEPARATOR)
            if (eq <= 0) return@forEach
            val rawName = pair.substring(0, eq).trim()
            val rawValue = pair.substring(eq + 1).trim()
            val name = if (percentEncoded) unescape(rawName) else rawName
            val value = if (percentEncoded) unescape(rawValue) else rawValue
            if (name.isBlank()) return@forEach
            if (name.lowercase() in ATTRIBUTE_NAMES) return@forEach
            result.add(name to value)
        }
        return result
    }

    /** 百分号转义：只处理会与线格式冲突或不可见的字符，中文等可见字符原样保留。 */
    private fun escape(text: String): String {
        if (text.isEmpty()) return text
        val builder = StringBuilder(text.length)
        text.forEach { ch ->
            val code = ch.code
            if (ch == ESCAPE_PREFIX || ch == META_SEPARATOR || ch == PAIR_SEPARATOR ||
                ch == NAME_VALUE_SEPARATOR || code < 0x20 || code == 0x7F
            ) {
                builder.append(ESCAPE_PREFIX)
                    .append(HEX[code shr 4])
                    .append(HEX[code and 0x0F])
            } else {
                builder.append(ch)
            }
        }
        return builder.toString()
    }

    /** 反转义；非法 `%XX` 原样保留（宁可留字面量，也不让整条 Cookie 丢）。 */
    private fun unescape(text: String): String {
        if (text.indexOf(ESCAPE_PREFIX) < 0) return text
        val builder = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == ESCAPE_PREFIX && i + 2 < text.length) {
                val high = hexValue(text[i + 1])
                val low = hexValue(text[i + 2])
                if (high >= 0 && low >= 0) {
                    builder.append(((high shl 4) or low).toChar())
                    i += 3
                    continue
                }
            }
            builder.append(ch)
            i++
        }
        return builder.toString()
    }

    private fun hexValue(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }
}

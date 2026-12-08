package io.legado.app.help.log

/**
 * NB-12d 诊断事件契约（纯 Kotlin，不依赖 Android ⇒ JVM 单测可直接跑）
 *
 * 字段契约：scene / step / trace / elapsedMs / result / code / hint + extras
 * 安全契约：任何值都过 [sanitize]（URL→url#hash8、凭据→***），禁止落域名/完整 URL/cookie 原文
 * 输出契约：单行 k=v，便于 `adb logcat -s DiagTrace` 过滤与脚本解析；同 scene+step 限流见 [RateLimiter]
 */
object DiagEvent {

    /** 无 traceId 时的占位（后台/周期性事件，非一次用户动作驱动） */
    const val NO_TRACE = "-"

    /** 结果取值（字符串常量便于日志检索；判失败唯一口径见 [isFailure]） */
    const val RESULT_OK = "ok"
    const val RESULT_FAIL = "fail"
    const val RESULT_SKIP = "skip"
    const val RESULT_CANCEL = "cancel"

    /** 单字段值上限：防止异常对象/长文本把一行日志撑到 KB 级 */
    private const val MAX_VALUE_LEN = 160

    /** 完整 URL（scheme://…）：整体替换为定长指纹，避免域名/路径入日志 */
    private val URL_REGEX = Regex("""[a-zA-Z][a-zA-Z0-9+.\-]*://[^\s"'<>]+""")

    /** 凭据类键值：只保留键名，值一律 *** */
    private val SECRET_REGEX =
        Regex("""(?i)\b(cookie|token|authorization|password|secret|api_?key|sign)=([^\s&,;]+)""")

    /** extras 键名白名单（防注入空格/等号破坏单行 k=v 可解析性） */
    private val KEY_REGEX = Regex("""[A-Za-z0-9_]{1,24}""")

    /** 一次用户动作（点击/刷新/切章）生成一次，贯穿该动作全链 */
    fun newTraceId(): String = java.util.UUID.randomUUID().toString().take(8)

    /**
     * 8 位十六进制稳定指纹（FNV-1a 32）。
     * 用途：URL/host/文章标识脱敏后仍可关联同一实体（同值同指纹，跨进程重启不变）。
     */
    fun hash8(value: String?): String {
        if (value.isNullOrEmpty()) return "00000000"
        var hash = -0x7ee3623b // 0x811C9DC5 as Int
        for (ch in value) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash.toUInt().toString(16).padStart(8, '0')
    }

    /** 脱敏：URL→url#hash8、凭据值→***、超长截断（顺序敏感：先脱敏再截断，避免指纹被切半） */
    fun sanitize(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var text = URL_REGEX.replace(raw) { "url#" + hash8(it.value) }
        text = SECRET_REGEX.replace(text) { "${it.groupValues[1]}=***" }
        if (text.length > MAX_VALUE_LEN) {
            text = text.take(MAX_VALUE_LEN) + "…"
        }
        return text
    }

    /**
     * 组装单行事件。
     * extras 按 key 字典序输出（保证同一事件多次打印可比对），非法 key 与 null 值直接丢弃。
     */
    fun formatEvent(
        scene: String,
        step: String,
        traceId: String = NO_TRACE,
        elapsedMs: Long? = null,
        result: String = RESULT_OK,
        code: String? = null,
        hint: String? = null,
        extras: Map<String, Any?> = emptyMap()
    ): String {
        val sb = StringBuilder(96)
        sb.append("scene=").append(sanitize(scene))
        sb.append(" step=").append(sanitize(step))
        sb.append(" trace=").append(sanitize(traceId))
        if (elapsedMs != null) sb.append(" elapsedMs=").append(elapsedMs)
        sb.append(" result=").append(sanitize(result))
        if (!code.isNullOrBlank()) sb.append(" code=").append(sanitize(code))
        if (!hint.isNullOrBlank()) sb.append(" hint=").append(sanitize(hint))
        extras.entries
            .filter { it.value != null && KEY_REGEX.matches(it.key) }
            .sortedBy { it.key }
            .forEach { (key, value) ->
                sb.append(' ').append(key).append('=').append(sanitize(value.toString()))
            }
        return sb.toString()
    }

    /**
     * 判失败口径：ok/skip/cancel 为非失败，其余（含未知值）一律按失败处理。
     * 宁可多报 WARN 也不漏真失败 —— 级别推导由调用方（AppLog）据此决定 INFO/WARN。
     */
    fun isFailure(result: String?): Boolean =
        when (result?.lowercase()) {
            RESULT_OK, RESULT_SKIP, RESULT_CANCEL -> false
            else -> true
        }

    /** 失败原因码映射（见 nf07-observability-gaps §7.2；未识别类型回落类名，供人工定位新异常） */
    fun codeOf(error: Throwable?): String = when (error) {
        null -> "UNKNOWN"
        is kotlinx.coroutines.TimeoutCancellationException -> "TIMEOUT"
        is java.util.concurrent.CancellationException -> "CANCELED"
        is java.net.SocketTimeoutException -> "NET_TIMEOUT"
        is java.net.UnknownHostException -> "NET_DNS_FAIL"
        is java.net.ConnectException -> "NET_REFUSED"
        is java.io.InterruptedIOException -> "NET_TIMEOUT"
        else -> httpCodeOf(error.message) ?: error.javaClass.simpleName.uppercase()
    }

    private val HTTP_CODE_REGEX = Regex("""\b(429|40[13]|5\d\d)\b""")

    private fun httpCodeOf(message: String?): String? {
        if (message.isNullOrEmpty()) return null
        val matched = HTTP_CODE_REGEX.find(message) ?: return null
        return "NET_${matched.value}"
    }

    /**
     * 分段耗时拼装（S1~S5 归因用纯函数）：
     * 输出 `trace=… totalMs=… sumMs=… segments=S1:120,S2:2800`，
     * `sumMs` 与 `totalMs` 的偏差即未埋点空档，验收口径为 ≤5%。
     */
    fun formatSegments(traceId: String, segments: Map<String, Long>, totalMs: Long? = null): String {
        val sum = segments.values.sum()
        val sb = StringBuilder(96)
        sb.append("trace=").append(sanitize(traceId))
        if (totalMs != null) sb.append(" totalMs=").append(totalMs)
        sb.append(" sumMs=").append(sum)
        sb.append(" segments=").append(
            segments.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
        )
        return sb.toString()
    }

    /**
     * 同 key 滑动窗口限流器（防新增埋点反向放大 logcat）。
     * - 窗口内前 [maxPerWindow] 条放行，超出抑制并累计
     * - 下次放行时把「被抑制条数」回传，调用方可追加 suppressed=N（既不丢信息也不刷屏）
     */
    class RateLimiter(
        private val windowMs: Long = 1000L,
        private val maxPerWindow: Int = 5
    ) {

        data class Decision(val emit: Boolean, val suppressed: Int)

        private class Window(val startMs: Long, var emitted: Int, var suppressed: Int)

        private val windows = LinkedHashMap<String, Window>(64)

        @Synchronized
        fun offer(key: String, nowMs: Long = System.currentTimeMillis()): Decision {
            val current = windows[key]
            if (current == null || nowMs - current.startMs >= windowMs) {
                // 新窗口：把上一窗口尾部被抑制的条数带出，避免「静默丢日志」
                val carried = current?.suppressed ?: 0
                if (windows.size >= MAX_KEYS) {
                    val it = windows.entries.iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
                windows[key] = Window(nowMs, 1, 0)
                return Decision(true, carried)
            }
            if (current.emitted < maxPerWindow) {
                current.emitted++
                val carried = current.suppressed
                current.suppressed = 0
                return Decision(true, carried)
            }
            current.suppressed++
            return Decision(false, current.suppressed)
        }

        companion object {
            /** 有界防 key 无界增长（超出按插入序淘汰最旧） */
            private const val MAX_KEYS = 200
        }
    }
}

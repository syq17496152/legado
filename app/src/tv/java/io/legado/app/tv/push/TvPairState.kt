package io.legado.app.tv.push

/**
 * 配对码状态机（Phase 3.3 / REQ-08）：6 位数字、默认 10 分钟 TTL、**一次性**。
 *
 * 纯 Kotlin：时间与随机源可注入，便于单测；TV 端在设置页展示 [current]，
 * 手机用 `/tv/pair` 提交后 [consume] 即失效（防重放）。
 */
class TvPairState(
    private val ttlMs: Long = 10 * 60_000L,
    private val generator: () -> String = { (100_000..999_999).random().toString() }
) {

    private var code: String? = null
    private var issuedAt: Long = 0L

    /** 生成/续期配对码（同一时刻只保留最新一个）。 */
    fun issue(now: Long): String {
        val next = generator()
        code = next
        issuedAt = now
        return next
    }

    /** 当前有效配对码；过期返回 null（并清理）。 */
    fun current(now: Long): String? {
        val value = code ?: return null
        if (now - issuedAt > ttlMs) {
            code = null
            return null
        }
        return value
    }

    /** 校验并一次性消费；成功后该码立即失效。 */
    fun consume(input: String, now: Long): Boolean {
        val value = current(now) ?: return false
        if (input.trim() != value) return false
        code = null
        return true
    }

    /** 主动失效（如用户取消配对）。 */
    fun revoke() {
        code = null
    }
}

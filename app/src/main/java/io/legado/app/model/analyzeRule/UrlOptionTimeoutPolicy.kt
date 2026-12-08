package io.legado.app.model.analyzeRule

/**
 * 书源 URL 选项 `timeout` 的入参清洗（N-03）。
 *
 * `timeout` 来自可导入/可手改的书源规则 JSON，属于不可信输入：
 * - 负数会被 OkHttp 的 `callTimeout()` 直接抛 `IllegalArgumentException`（每次请求都失败）；
 * - `0` 在 OkHttp 语义里是「永不超时」，规则作者多半只是想「沿用默认」，会造成请求悬挂；
 * - 超大值等价于悬挂，并让失败重试/取消长时间无响应。
 *
 * 这里统一收敛：非法值回落 `null`（沿用全局默认），超大值截断到上限。
 */
internal object UrlOptionTimeoutPolicy {

    /** 单请求超时上限（10 分钟）：足够覆盖慢源，又不至于让请求悬挂到用户以为卡死。 */
    const val MAX_TIMEOUT_MS = 10 * 60 * 1000L

    fun sanitize(raw: Long?): Long? {
        if (raw == null || raw <= 0L) return null
        return raw.coerceAtMost(MAX_TIMEOUT_MS)
    }
}

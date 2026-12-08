package io.legado.app.help.exoplayer

/**
 * T1-19：播放请求头按 URL 注册表（替代全局 `setDefaultRequestProperties`）。
 *
 * 背景：原实现在 `createMediaItem` / `setDefaultHeaders` 中直接修改**共享**
 * `okhttpDataFactory` / `cronetDataFactory` 的默认请求头，同进程多播放器（视频页 + 预载任务 + 403 补头重试）
 * 会互相覆盖，后发请求可能携带上一次的 Referer/Cookie ⇒ 偶发 403/3002。
 *
 * 现方案：媒体 URL 与请求头在此登记，`ResolvingDataSource` 解析器**按请求**
 * （`DataSpec.setHttpRequestHeaders`）注入，共享工厂的默认头只保留 UA 兜底，不再被业务改写。
 *
 * 查找顺序（[resolve]）：
 * 1. 精确 URL 命中
 * 2. 去 query/fragment 后同路径命中（分片常带签名 query）
 * 3. host 级兜底（HLS 分片/密钥路径与清单不同，但同 host）
 *
 * 容量 32（LRU，访问序）：同进程并发媒体远小于该值，超出说明旧会话已结束。
 * 纯 JVM 逻辑（无 Android 依赖），线程安全（网络线程与主线程都会访问）。
 */
object MediaHeaderRegistry {

    /** LRU 容量上限 */
    const val MAX_ENTRIES = 32

    private val entries = object : LinkedHashMap<String, Map<String, String>>(8, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Map<String, String>>
        ): Boolean = size > MAX_ENTRIES
    }

    /** 最近登记的 URL：host 兜底时优先返回它（同一 CDN 上的多部媒体不会串用旧 Referer） */
    private var lastPutKey: String? = null

    /**
     * 登记某媒体 URL 的请求头（空头或非 http(s) URL 直接忽略）。
     *
     * 同 URL 重复登记会覆盖旧值（换集/403 补头刷新场景）。
     */
    @Synchronized
    fun put(url: String, headers: Map<String, String>) {
        val key = normalize(url) ?: return
        if (headers.isEmpty()) return
        entries[key] = LinkedHashMap(headers)
        lastPutKey = key
    }

    /** 精确 URL 命中；未命中时退化为「去 query/fragment 后同路径」命中 */
    @Synchronized
    fun get(url: String): Map<String, String>? {
        val key = normalize(url) ?: return null
        entries[key]?.let { return it }
        val path = stripQuery(key)
        entries.forEach { (k, v) ->
            if (stripQuery(k) == path) return v
        }
        return null
    }

    /** host 级兜底：优先命中「最近登记」的同 host 条目，其次任一已登记头 */
    @Synchronized
    fun findByHost(url: String): Map<String, String>? {
        val host = hostOf(url) ?: return null
        lastPutKey?.let { key ->
            if (hostOf(key) == host) return entries[key]
        }
        entries.forEach { (k, v) ->
            if (hostOf(k) == host) return v
        }
        return null
    }

    /** 一次解析：精确/去 query 命中优先，否则 host 兜底 */
    @Synchronized
    fun resolve(url: String): Map<String, String>? = get(url) ?: findByHost(url)

    @Synchronized
    fun clear() {
        entries.clear()
        lastPutKey = null
    }

    @Synchronized
    fun size(): Int = entries.size

    /** 仅接受 http(s)（本地 file:// 无需请求头），去首尾空白 */
    private fun normalize(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
            return null
        }
        return trimmed
    }

    private fun stripQuery(url: String): String =
        url.substringBefore('#').substringBefore('?')

    private fun hostOf(url: String): String? {
        val afterScheme = url.trim().substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val authority = afterScheme.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        val host = authority.substringBefore(':').lowercase()
        return if (host.isEmpty()) null else host
    }
}

package io.legado.app.help.net

import java.util.concurrent.ConcurrentHashMap

/**
 * A2 / R-MD3-03：内链请求守卫 —— 在 [AddressGuard] 的字面量判定之外，补一次 DNS 解析后的内网复核。
 *
 * 为什么需要解析：`evil.example.com` 可以把 A 记录指向 `10.0.0.5`，字面量判定看不出来。
 * 为什么必须可注入 resolver：DNS 是外部状态，纯 JVM 单测不能真解析。
 *
 * 失败策略：resolver 抛错/超时 ⇒ **放行**。理由：解析不了也就导航不了，
 * 此时拦截只会把正常链接一并挡死（观感退化），安全上无增益。
 */
object SourceRequestGuard {

    /** 解析结果缓存时长：同一域名 10 分钟内不重复解析 */
    const val CACHE_TTL_MS = 10 * 60 * 1000L

    /** DNS 复核超时：点击链路上最多等 1.5s，超时按「解析不了 ⇒ 放行」处理 */
    const val DNS_TIMEOUT_MS = 1_500L

    /** 缓存条目上限（防无界增长；超出直接清空，代价只是重新解析） */
    private const val CACHE_MAX = 256

    private data class Entry(val privateHost: Boolean, val at: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    /** 纯字符串预检（不触网）；null = 放行 */
    fun precheck(url: String?): AddressGuard.RejectReason? = AddressGuard.check(url)

    /** 展示用标题：只取 host（失败回退空串，避免把整条 URL 当标题显示） */
    fun displayHost(url: String?): String = AddressGuard.hostOf(url).orEmpty()

    /**
     * 预检 + DNS 解析复核。
     *
     * @param resolver 域名 → IP 字符串列表（生产走 `InetAddress.getAllByName`，测试传假实现）
     * @return null = 放行；非 null = 拒绝原因
     */
    suspend fun checkResolved(
        url: String?,
        resolver: suspend (host: String) -> List<String>,
    ): AddressGuard.RejectReason? {
        precheck(url)?.let { return it }
        val host = AddressGuard.hostOf(url) ?: return AddressGuard.RejectReason.MALFORMED
        val now = System.currentTimeMillis()
        cache[host]?.takeIf { now - it.at <= CACHE_TTL_MS }?.let {
            return if (it.privateHost) AddressGuard.RejectReason.PRIVATE_HOST else null
        }
        val addresses = kotlin.runCatching { resolver(host) }.getOrNull() ?: return null
        // 全部解析结果都落在内网才拒绝：多 A 记录里只要有一个公网地址即可正常访问
        val privateHost = addresses.isNotEmpty() && addresses.all { AddressGuard.isPrivateHost(it) }
        putCache(host, Entry(privateHost, now))
        return if (privateHost) AddressGuard.RejectReason.PRIVATE_HOST else null
    }

    /** 测试钩子：清空解析缓存 */
    internal fun clearCache() = cache.clear()

    private fun putCache(host: String, entry: Entry) {
        if (cache.size >= CACHE_MAX) cache.clear()
        cache[host] = entry
    }
}

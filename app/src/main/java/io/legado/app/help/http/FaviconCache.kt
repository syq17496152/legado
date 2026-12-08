package io.legado.app.help.http

import android.util.LruCache
import io.legado.app.constant.AppLog
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import splitties.init.appCtx
import java.io.File

/**
 * FR-4: favicon.ico 缓存（内存 LruCache + 磁盘 24h）
 *
 * 根因：日志铁证单次会话 137 次 favicon.ico 请求，每次 400-600ms，无缓存机制
 * 方案：内存 LruCache + 磁盘缓存 24h。
 *
 * 注：早期用「per-host 锁 + 锁内 chain.proceed」做并发合并，实测同 host 后继请求会被
 * 前一个请求的完整网络往返阻塞（最长 60s），且锁对象按 host 无上限累积；现已移除，
 * 并发未命中时各自请求、写缓存幂等。
 *
 * W4 整改：同步方法（非 suspend），避免 runBlocking 阻塞 OkHttp 调度线程
 *
 * 已知上限：内存缓存 50 个 favicon（约 50KB-500KB），磁盘缓存无上限（24h 自动过期）
 * 升级路径：如需更精细控制可引入 LRU 磁盘淘汰
 */
object FaviconCache {
    private const val DISK_CACHE_DURATION_MS = 24 * 60 * 60 * 1000L  // 24h
    private const val MAX_MEMORY_CACHE_SIZE = 50  // 最多 50 个 favicon

    /**
     * 单条 favicon 的体积上限（256KB）。
     *
     * 缺陷（2026-12-04）：内存缓存是**按条目数**限制的 `LruCache(50)`，而单条内容是**未受限**的
     * 响应体——对 `/favicon.ico` 返回大文件/HTML 错误页的站点会把整页塞进内存（50 × 数 MB 即 OOM），
     * 同时无上限写入磁盘。favicon 正常 <10KB，256KB 已是很宽松的上界。
     */
    internal const val MAX_FAVICON_BYTES = 256 * 1024

    /** 内存缓存（LruCache，按条目数限制，favicon 通常 <10KB） */
    private val memoryCache = LruCache<String, ByteArray>(MAX_MEMORY_CACHE_SIZE)

    /** 磁盘缓存目录 */
    private val diskCacheDir: File by lazy {
        File(appCtx.cacheDir, "favicon_cache").apply { mkdirs() }
    }



    /**
     * 获取缓存的 favicon Response（内存优先 → 磁盘 → 返回 null 需放行请求）
     *
     * 同步方法，在 OkHttp 拦截器中调用
     * @param request 原始请求
     * @return 命中缓存返回 Response（200 + 缓存 body），未命中返回 null
     */
    fun getCachedResponse(request: Request): Response? {
        val host = request.url.host
        val cached = get(host) ?: return null
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK (FaviconCache)")
            .body(cached.toResponseBody("image/x-icon".toMediaTypeOrNull()))
            .build()
    }

    /**
     * 获取缓存的 favicon 字节数据（内存优先 → 磁盘）
     * @param host 域名
     * @return 缓存数据，未命中返回 null
     */
    fun get(host: String): ByteArray? {
        // 内存缓存
        memoryCache.get(host)?.let { return it }
        // 磁盘缓存
        val diskFile = File(diskCacheDir, "${host.hashCode()}.bin")
        if (diskFile.exists()) {
            val age = System.currentTimeMillis() - diskFile.lastModified()
            if (age < DISK_CACHE_DURATION_MS) {
                return try {
                    val data = diskFile.readBytes()
                    memoryCache.put(host, data)
                    data
                } catch (e: Exception) {
                    AppLog.putDebug("FaviconCache: disk read failed, host=${host.take(3)}***")
                    null
                }
            }
            diskFile.delete()  // 过期删除
        }
        return null
    }

    /**
     * 写入缓存（内存 + 磁盘）。
     *
     * 只缓存合理体积的非空数据：`favicon.ico` 路径可能被站点返回大文件/HTML 错误页，
     * 按条目数限制的 LruCache 挡不住单条超大内容（见 [MAX_FAVICON_BYTES]）。
     */
    fun put(host: String, data: ByteArray) {
        if (data.isEmpty() || data.size > MAX_FAVICON_BYTES) {
            AppLog.putDebug(
                "FaviconCache: skip oversized/empty favicon, host=${host.take(3)}***, size=${data.size}"
            )
            return
        }
        memoryCache.put(host, data)
        try {
            val diskFile = File(diskCacheDir, "${host.hashCode()}.bin")
            // 原子写：半截图标会被当成有效缓存用满 24h（显式坏图）
            val tmp = File(diskFile.path + ".tmp")
            try {
                tmp.writeBytes(data)
                if (!tmp.renameTo(diskFile)) {
                    tmp.copyTo(diskFile, overwrite = true)
                }
            } finally {
                tmp.delete()
            }
        } catch (e: Exception) {
            AppLog.putDebug("FaviconCache: disk write failed, host=${host.take(3)}***")
        }
    }

    /** 仅供测试：清空内存缓存（模拟进程内新会话，验证磁盘命中不受影响）。 */
    internal fun clearMemoryForTest() {
        memoryCache.evictAll()
    }

    /** 仅供测试：清空内存与磁盘缓存。 */
    internal fun clearForTest() {
        memoryCache.evictAll()
        runCatching { diskCacheDir.listFiles()?.forEach { it.delete() } }
    }
}

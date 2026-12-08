package io.legado.app.help.http

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

/**
 * W3-4.4（R-NS-03）：GET 请求单飞（同 key 并发只发一次）。
 *
 * 为什么需要：发现页/目录刷新/换源预览常在同一时刻对同一 URL 发多次 GET
 * （多本书共用分类接口、预取与可见页重叠），既浪费流量也放大对目标站的压力。
 *
 * 设计取舍：
 * 1. **独立 scope**：请求体不在任何调用方的 scope 里执行 ⇒ 某个调用方被取消（翻页/离开页面）
 *    不会连带取消其他等待者，也不会留下"结果返回给已取消调用方"的悬挂态；
 * 2. **只共享不可变结果**：字符串响应天然不可变；ByteArray 由调用点复制后返回，避免共享可变数组；
 * 3. **不做缓存**：完成后立即从在途表移除，下一个请求照常发起（单飞 ≠ 缓存）；
 * 4. **错误共享**：同一次请求的失败对全部等待者可见（同因同果），不吞异常。
 *
 * 已知上限：只按传入 key 去重，调用方必须把「URL + headers + 源标识」等影响结果的要素都放进 key；
 * 响应头/耗时属于首次请求的观测值，等待者拿到的是同一份快照（对正文解析无影响）。
 */
class SingleFlightExecutor<K : Any, V : Any>(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    private val inFlight = ConcurrentHashMap<K, Deferred<Result<V>>>()
    private val lock = Any()

    /**
     * 同 key 并发调用只执行一次 [block]，所有调用方拿到同一结果。
     * 调用方取消只影响自己的 [await]，不影响在途请求与其他等待者。
     */
    suspend fun execute(key: K, block: suspend () -> V): V {
        return getOrCreate(key, block).await().getOrThrow()
    }

    private fun getOrCreate(key: K, block: suspend () -> V): Deferred<Result<V>> {
        synchronized(lock) {
            inFlight[key]?.let { return it }
            val deferred = scope.async {
                try {
                    Result.success(block())
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
            inFlight[key] = deferred
            deferred.invokeOnCompletion {
                synchronized(lock) {
                    if (inFlight[key] === deferred) {
                        inFlight.remove(key)
                    }
                }
            }
            return deferred
        }
    }

    /** 当前在途 key 数（诊断/测试用）。 */
    fun inFlightCount(): Int = inFlight.size
}

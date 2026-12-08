package io.legado.app.help.coroutine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap

/**
 * 同 key 的结果去重加载器（R-AS26-02）。
 *
 * 契约（与竞品修复对齐）：
 * 1. 任务在**成功 / 失败 / 取消**任一终态都必须从在飞表摘除——只在成功路径 remove 会让
 *    发起方取消后的死任务永久驻留，后续同 key 直接抛 `Job was cancelled`；
 * 2. 跟随者若复用到已死任务，摘掉该任务并重试一次（`allowRetry=false` 防死循环）。
 *
 * 与 `SingleFlightExecutor` 的区别：那个面向纯 GET 响应缓存，本类承载「返回 Result 且带
 * 副作用回调」的挂起加载（如书目录）。
 */
class SingleFlightResultLoader<K : Any, V> {

    private val jobs = ConcurrentHashMap<K, Deferred<Result<V>>>()

    /**
     * @param onJoin 复用他人任务并成功时回调（主任务不回调，避免重复副作用）
     * @param block 实际加载体（仅在拿到 key 主任务时执行）
     */
    suspend fun load(
        key: K,
        allowRetry: Boolean = true,
        onJoin: (V) -> Unit = {},
        block: suspend () -> Result<V>
    ): Result<V> {
        val job = CoroutineScope(currentCoroutineContext()).async(start = CoroutineStart.LAZY) {
            block()
        }
        job.invokeOnCompletion { jobs.remove(key, job) }
        val running = jobs.putIfAbsent(key, job)
        if (running == null) {
            // 主任务：失败时向上传播取消，不当成业务失败
            return job.await().onFailure { currentCoroutineContext().ensureActive() }
        }
        // 跟随者：LAZY 任务未启动，取消零成本
        job.cancel()
        val result = try {
            running.await()
        } catch (e: CancellationException) {
            // 自己没被取消 ⇒ 复用到的主任务已死（历史遗留），摘掉并重试一次
            currentCoroutineContext().ensureActive()
            jobs.remove(key, running)
            if (allowRetry) {
                return load(key, allowRetry = false, onJoin = onJoin, block = block)
            }
            return Result.failure(e)
        }
        return result
            .onSuccess(onJoin)
            .onFailure { currentCoroutineContext().ensureActive() }
    }
}

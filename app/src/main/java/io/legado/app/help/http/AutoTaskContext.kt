package io.legado.app.help.http

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext

/**
 * U-P0-3 / W1-2.4：自动任务执行上下文。
 *
 * 为什么用协程上下文而不是 ThreadLocal：
 * 自动任务并发执行（`AutoTaskConcurrency.MAX_CONCURRENT = 2`，`Dispatchers.Default`），
 * 协程恢复可能换线程 ⇒ ThreadLocal 会丢失；单个全局变量则会在两个并发任务间互相覆盖。
 * 协程上下文既能**随任务传播**，又天然**任务间隔离**。
 */
class AutoTaskElement(val taskId: String) : AbstractCoroutineContextElement(AutoTaskElement) {
    companion object Key : CoroutineContext.Key<AutoTaskElement>
}

/** OkHttp 请求标记：让 Cookie 拦截器在**另一个线程**上仍能识别「这条请求属于哪个任务」。 */
data class AutoTaskTag(val taskId: String)

object AutoTaskContext {

    /** 当前协程所属任务 id；非任务上下文返回 null（此时行为与改造前完全一致） */
    suspend fun currentTaskId(): String? = coroutineContext[AutoTaskElement]?.taskId

    /**
     * 以任务身份执行 [block]：块内 `currentTaskId()` 返回 [taskId]，退出即还原。
     */
    suspend fun <T> runAsTask(taskId: String, block: suspend () -> T): T =
        withContext(AutoTaskElement(taskId)) { block() }
}

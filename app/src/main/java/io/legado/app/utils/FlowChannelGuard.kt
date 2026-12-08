package io.legado.app.utils

import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException

/**
 * T1-18：Flow 取消路径的「预期关闭」判定。
 *
 * `callbackFlow` + `repeatOnLifecycle` 组合下有两类**正常**的关闭异常，它们不是错误：
 * - `receive()`：生产者随 STOP 被取消 ⇒ 抛 [ClosedReceiveChannelException]；
 * - `send()`：下游收集方已取消 ⇒ 抛 [ClosedSendChannelException]。
 *
 * 修复前这两类异常会直接逃逸出 flow（页面每次 STOP→START 往返都刷一次未捕获异常），
 * 且块尾的 `close()` 因异常未执行，上游 channel 泄漏。
 */
object FlowChannelGuard {

    /** 是否为「取消导致的通道关闭」这一预期异常。 */
    fun isExpectedCancel(t: Throwable?): Boolean =
        t is ClosedReceiveChannelException || t is ClosedSendChannelException
}

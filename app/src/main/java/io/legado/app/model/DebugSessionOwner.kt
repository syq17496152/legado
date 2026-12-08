package io.legado.app.model

/**
 * T1-20：调试会话归属判定。
 *
 * 修复前 `Debug` 只有一个全局会话（`debugSource/callback/sessionLines`），任一 WebSocket 断开都调用
 * `cancelDebug(true)`，会把另一条连接正在进行的调试状态一起清掉（双连接并发调试互杀）。
 *
 * 归属规则：只有「当前会话持有者」才允许结束会话；非持有者的断开/异常只关闭自身连接。
 */
internal object DebugSessionOwner {

    /**
     * 是否允许本次取消。
     *
     * @param currentOwner 当前会话持有者（null 表示没有进行中的会话）
     * @param caller 发起取消的一方
     */
    fun shouldCancel(currentOwner: Any?, caller: Any?): Boolean =
        currentOwner != null && currentOwner === caller
}

package io.legado.app.web.socket

/**
 * T1-20：WebSocket 心跳与读超时策略。
 *
 * 修复前的三处缺陷：
 * 1. 服务端 socket 读超时被写死为 30s，与心跳间隔相同 ⇒ 心跳帧稍慢一点就被服务端按超时断开；
 * 2. 各 WS 在 `onOpen` 里立即 ping，`onPong` 却完全不记账 ⇒ 客户端半死（进程被杀/网络黑洞）时
 *    没有任何判据，只能靠读超时被动等待；
 * 3. 心跳循环与关闭判定分散在三个文件里，阈值各写一份 30000，无法统一收敛。
 *
 * 收敛结论：读超时必须显著大于心跳间隔；半死连接用「2 个心跳周期未见 pong」作看门狗。
 */
object WsHeartbeatPolicy {

    /** 服务端 socket 读超时：远大于心跳间隔，避免心跳帧与超时判定抢边界。 */
    const val READ_TIMEOUT_MS = 120_000

    /** 心跳（ping）发送间隔。 */
    const val PING_INTERVAL_MS = 30_000L

    /** 半死连接判定窗口：连续错过 2 次心跳应答即视为死连接。 */
    const val DEAD_TIMEOUT_MS = PING_INTERVAL_MS * 2

    /**
     * 连接是否仍存活。
     *
     * @param lastPongAt 最后一次收到 pong 的时间戳（毫秒）
     * @param now 当前时间戳（毫秒）
     */
    fun isAlive(lastPongAt: Long, now: Long): Boolean = now - lastPongAt <= DEAD_TIMEOUT_MS
}

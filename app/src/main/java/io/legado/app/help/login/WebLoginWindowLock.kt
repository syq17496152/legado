package io.legado.app.help.login

import java.util.concurrent.atomic.AtomicBoolean

/**
 * W2-3.8.4：网页登录**单窗口锁**（进程级，纯 JVM 可实现 ⇒ 可单测）。
 *
 * 为什么需要：登录窗口跑在独立进程（`:web_login`），但「同一时间只允许一个登录窗口」
 * 必须由**主进程**裁定 —— 多个 `SourceLoginActivity` 并发时，第二个不应再拉子进程，
 * 否则用户会看到多个登录窗口互相覆盖 Cookie。
 *
 * 语义：
 * - [acquire] 用 CAS，天然对并发安全；
 * - [release] 幂等（重复释不报错），由持有方在「结果返回 / 超时回退 / 页面销毁」三处调用；
 * - 仅在内存中，进程重启即归零 —— 锁的作用域本来就是「当前这次登录窗口」。
 */
object WebLoginWindowLock {

    private val held = AtomicBoolean(false)

    /** @return true 表示本次成功占用；false 表示已有窗口在运行（调用方应拒绝并提示） */
    fun acquire(): Boolean = held.compareAndSet(false, true)

    /** 释放（幂等）。 */
    fun release() {
        held.set(false)
    }

    fun isHeld(): Boolean = held.get()
}

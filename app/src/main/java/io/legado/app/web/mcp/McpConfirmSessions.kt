package io.legado.app.web.mcp

import kotlinx.coroutines.CompletableDeferred

/**
 * MCP 端侧确认会话表（纯状态机，无 Android 依赖，便于确定性单测）。
 *
 * 修复「陈旧确认串号」：确认结果必须与**发起它的请求 id** 绑定。
 * 否则请求 A 超时后确认界面仍停留在前台，用户点击会把结果交给后来到达的请求 B
 * （批准了一个用户没看过的危险操作）。
 *
 * 三条不变量：
 * 1. 同一时刻最多一个待确认请求（后到者直接失败，不排队）；
 * 2. [resolve] 只接受**当前 id**，且一次性消费（重复点击/过期 id 一律 no-op）；
 * 3. [clear] 也只清当前 id，避免超时收尾误清后续请求。
 */
internal class McpConfirmSessions {

    private class Entry(val id: String, val gate: CompletableDeferred<Boolean>)

    private val lock = Any()
    private var current: Entry? = null

    val isPending: Boolean
        get() = synchronized(lock) { current != null }

    /** 尝试登记待确认请求；已有请求时返回 false（不覆盖）。 */
    fun begin(id: String, gate: CompletableDeferred<Boolean>): Boolean = synchronized(lock) {
        if (current != null) {
            false
        } else {
            current = Entry(id, gate)
            true
        }
    }

    /** 按 id 回传结果；id 不匹配或已消费 ⇒ false（fail-closed，不产生任何放行）。 */
    fun resolve(id: String, approved: Boolean): Boolean = synchronized(lock) {
        val entry = current ?: return false
        if (entry.id != id) return false
        current = null
        entry.gate.complete(approved)
        true
    }

    /** 按 id 清理（超时/拉起失败收尾）；id 不匹配时不动当前请求。 */
    fun clear(id: String): Boolean = synchronized(lock) {
        val entry = current ?: return false
        if (entry.id != id) return false
        current = null
        true
    }
}

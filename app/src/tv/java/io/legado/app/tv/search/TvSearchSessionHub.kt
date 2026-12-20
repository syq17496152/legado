package io.legado.app.tv.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * TV 搜索会话中枢（Phase 7.2 手机扫码输入的传输层）。
 *
 * 背景：HttpServer 当前未接 NanoWSD，无法挂 WebSocket ⇒ 采用 **HTTP 长轮询** 回退通道
 * （design 允许 HTTP 回退）。数据流：TV 生成 sid → 手机打开 `/tv/search/session?sid=` 输入 →
 * POST `/tv/search/submit` → TV 的 `/tv/search/poll` 长轮询取回关键词并执行搜索。
 *
 * 约束：
 * - 单 TV 同时只保留一个活跃会话（新会话自动让旧会话失效，避免串词）；
 * - 每个关键词只被取走一次；重复输入覆盖未取走的旧值；
 * - 纯内存、无持久化（不落查询词日志，满足 7.4 隐私口径）。
 */
object TvSearchSessionHub {

    private class Session {
        var pending: String? = null
        var wake: CompletableDeferred<Unit> = CompletableDeferred()
    }

    private val sessions = ConcurrentHashMap<String, Session>()

    /** 生成新会话 id；旧会话（若有）立即失效。 */
    @Synchronized
    fun issue(now: Long = System.currentTimeMillis()): String {
        sessions.clear()
        val sid = "s_${now.toString(36)}_${UUID.randomUUID().toString().take(8)}"
        sessions[sid] = Session()
        return sid
    }

    /** 手机提交关键词；会话不存在返回 false。 */
    fun submit(sid: String, keyword: String): Boolean {
        val session = sessions[sid] ?: return false
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return false
        synchronized(session) {
            session.pending = trimmed
            val wake = session.wake
            session.wake = CompletableDeferred()
            wake.complete(Unit)
        }
        return true
    }

    /** TV 长轮询：等待并取走关键词；超时返回 null。 */
    suspend fun await(sid: String, timeoutMs: Long = 25_000): String? {
        val session = sessions[sid] ?: return null
        // 先来的词直接返回（避免手机比 TV 轮询更早提交时丢词）
        synchronized(session) {
            session.pending?.let { pending ->
                session.pending = null
                return pending
            }
        }
        val wake = synchronized(session) { session.wake }
        withTimeoutOrNull(timeoutMs) { runCatching { wake.await() }.getOrNull() }
        return synchronized(session) {
            session.pending.also { session.pending = null }
        }
    }

    fun close(sid: String) {
        sessions.remove(sid)
    }

    fun hasSession(sid: String): Boolean = sessions.containsKey(sid)
}

package io.legado.app.help.http

import java.util.concurrent.ConcurrentHashMap

/**
 * U-P0-3 / W1-2.4：任务级 Cookie 容器（五层隔离：taskId + domain + name + value + 有效期语义）。
 *
 * 口径：
 * 1. 任务内读写**只落在本容器**，绝不回写全局 `CookieStore` / 会话 Cookie 缓存；
 * 2. 同域不同任务互不可见（key = taskId + domain）；
 * 3. 任务结束由调用方 [clear]，容器按任务整体释放（内存占用与任务数同阶）。
 *
 * 已知上限（诚实披露）：容器**仅在进程内**。自动任务中途进程被杀时，任务本身会按续跑机制
 * 重新开始（W2 检查点），因此跨进程持久化不是当前必需；若将来要求「杀进程后续跑仍需登录态」，
 * 升级路径 = 落库（`TaskCookie` 实体 + DB 版本 +1，走 R-11 迁移）。
 */
object TaskCookieJar {

    /** taskId -> (domain -> cookie 串) */
    private val store = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    /** 追加/合并某任务在某域下的 Cookie（同名以新值覆盖） */
    fun append(taskId: String, domain: String, cookie: String) {
        if (taskId.isBlank() || domain.isBlank() || cookie.isBlank()) return
        val domainMap = store.getOrPut(taskId) { ConcurrentHashMap() }
        // compute 原子合并：同一任务内各章并行下载会并发回写 Set-Cookie（如刷新后的会话 token），
        // 原「读-合并-写回」非原子 ⇒ 并发时后写者可能用旧值覆盖新值（丢登录态更新）
        domainMap.compute(domain) { _, old -> mergeCookie(old, cookie) }
    }

    /**
     * 纯字符串合并（不依赖 `CookieStore`/DB，便于 JVM 断言）：同名后者覆盖，保序。
     * 解析规则：按 `;` 切段、忽略无 `=` 段与空名。
     */
    internal fun mergeCookie(old: String?, new: String): String {
        val map = LinkedHashMap<String, String>()
        listOfNotNull(old, new).forEach { raw ->
            raw.split(';').forEach { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@forEach
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty()) map[name] = value
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** 读取某任务在某域下的 Cookie；无则 null（调用方决定是否回退全局） */
    fun cookie(taskId: String, domain: String): String? {
        if (taskId.isBlank() || domain.isBlank()) return null
        return store[taskId]?.get(domain)?.takeIf { it.isNotBlank() }
    }

    /** 任务结束：整任务释放，防跨轮残留（也保证「任务结束全局 Cookie 未变」） */
    fun clear(taskId: String) {
        if (taskId.isBlank()) return
        store.remove(taskId)
    }

    /** 诊断/测试：当前存活任务数 */
    internal fun taskCount(): Int = store.size

    /** 测试钩子：清空全部 */
    internal fun clearAll() = store.clear()
}

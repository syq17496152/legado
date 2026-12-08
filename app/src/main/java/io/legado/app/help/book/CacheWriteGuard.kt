package io.legado.app.help.book

import android.content.Context
import splitties.init.appCtx
import java.util.concurrent.ConcurrentHashMap

/**
 * W4-5.4（E4 / R-NS-24）：缓存写入代次（清除与写入的竞态屏障）。
 *
 * 缺陷背景：`BookHelp.clearCache()` 与在途的章节写入会并发 —— 清除删了目录，写入随后
 * `rename` 落盘 ⇒ 清完后"幽灵缓存"又回来，且用户看到的大小与文件数对不上。
 *
 * 做法：每本书 + 全局各持一个**单调递增代次**（持久化在独立 prefs，重启仍有效）：
 * 写入前取快照 → 写临时文件 → 落盘前比对；代次变了说明期间发生过清除 ⇒ 丢弃临时文件。
 */
object CacheWriteGuard {

    private const val PREF_NAME = "cache_write_gen"
    private const val KEY_GLOBAL = "\u0000global"

    private val cachedEpochs = ConcurrentHashMap<String, Long>()
    private val cachedGlobal = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)

    data class Snapshot(val global: Long, val book: Long)

    /** 快照是否仍然有效（纯函数，便于单测）。 */
    fun isCurrent(snapshot: Snapshot, global: Long, book: Long): Boolean {
        return snapshot.global == global && snapshot.book == book
    }

    /** 代次自增（溢出回绕到 1，保持单调可用）。 */
    fun nextEpoch(current: Long): Long = if (current == Long.MAX_VALUE) 1L else current + 1L

    fun snapshot(bookUrl: String): Snapshot = Snapshot(currentGlobal(), currentBook(bookUrl))

    /** 该书的写入是否仍然有效（期间未发生清除）。 */
    fun isCurrent(bookUrl: String, snapshot: Snapshot): Boolean =
        isCurrent(snapshot, currentGlobal(), currentBook(bookUrl))

    fun invalidate(bookUrl: String): Long {
        val next = nextEpoch(currentBook(bookUrl))
        cachedEpochs[bookUrl] = next
        prefs().edit().putLong(bookUrl, next).apply()
        return next
    }

    fun invalidateAll(): Long {
        val next = nextEpoch(currentGlobal())
        cachedGlobal.set(next)
        prefs().edit().putLong(KEY_GLOBAL, next).apply()
        return next
    }

    private fun currentGlobal(): Long {
        val cached = cachedGlobal.get()
        if (cached != Long.MIN_VALUE) return cached
        val stored = prefs().getLong(KEY_GLOBAL, 0L)
        cachedGlobal.compareAndSet(Long.MIN_VALUE, stored)
        return cachedGlobal.get()
    }

    private fun currentBook(bookUrl: String): Long {
        cachedEpochs[bookUrl]?.let { return it }
        val stored = prefs().getLong(bookUrl, 0L)
        return cachedEpochs.getOrPut(bookUrl) { stored }
    }

    private fun prefs() =
        appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
}

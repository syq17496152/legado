package io.legado.app.help.image

import java.util.concurrent.ConcurrentHashMap

/**
 * 「正在解析中」键集合（自由布局 ratio 预取的精确去重）。
 *
 * 缺陷（2026-12-04）：原实现用 `Collections.newSetFromMap(HashMap())` 包了一个**非线程安全**的
 * `HashSet`，而 `prefetch` 在 IO 线程池上并发执行 `prefetchOne`（`PREFETCH_CONCURRENCY=3`）⇒
 * `add/remove` 未同步：并发可能互相覆盖（去重失效 → 同一张图被重复查库/下载/解码），
 * `HashMap` 在并发扩容时还可能丢条目或结构损坏。
 *
 * 现改为 `ConcurrentHashMap.newKeySet()`：`add` 的返回值就是原子的「是否首次占位」，
 * 正好匹配「只有首个批次负责解析」的语义。
 */
internal object InFlightKeys {

    private val keys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** @return true = 本次成功占位（调用方负责解析并 [remove]）；false = 已有在途任务 */
    fun add(key: String): Boolean = keys.add(key)

    fun remove(key: String) {
        keys.remove(key)
    }

    /** 测试/诊断观察 */
    internal fun size(): Int = keys.size

    /** 仅供测试 */
    internal fun clearForTest() {
        keys.clear()
    }
}

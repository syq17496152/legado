package io.legado.app.model.localBook.epubcore.cache

import io.legado.app.model.localBook.epubcore.layout.EpubCorePage

class EpubCoreMemoryCache(
    initialMaxPageSets: Int = 48
) {

    @Volatile
    private var maxPageSets: Int = initialMaxPageSets.coerceAtLeast(1)
    private val pages = object : LinkedHashMap<String, List<EpubCorePage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<EpubCorePage>>?): Boolean {
            return size > maxPageSets
        }
    }

    @Synchronized
    fun getPages(key: String): List<EpubCorePage>? = pages[key]

    @Synchronized
    fun putPages(key: String, value: List<EpubCorePage>) {
        pages[key] = value
    }

    @Synchronized
    fun clear() {
        pages.clear()
    }

    /**
     * OOM v6.6：运行时缩容/扩容（原实现 `removeEldestEntry` 只在 put 时生效，压力下不会主动收缩）。
     * accessOrder=true ⇒ 迭代器首个即最久未用。
     */
    @Synchronized
    fun resize(newMaxPageSets: Int) {
        maxPageSets = newMaxPageSets.coerceAtLeast(1)
        val iterator = pages.keys.iterator()
        while (pages.size > maxPageSets && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    @Synchronized
    fun retainedPageSets(): Int = pages.size
}

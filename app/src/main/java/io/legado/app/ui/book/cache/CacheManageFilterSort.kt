package io.legado.app.ui.book.cache

import io.legado.app.R
import io.legado.app.utils.cnCompare

/**
 * 缓存管理过滤/排序纯逻辑（ADR-04）：
 * 预计算排序键（最近缓存时间/最近阅读时间）一次遍历 variants，比较器只读字段；
 * 可在 Dispatchers.Default 调用，避免主线程 O(N log N) 次 Collator 获取与 variants 遍历。
 */
internal data class CacheSortableItem(
    val item: CacheBookItem,
    val updatedAt: Long,
    val readAt: Long,
)

internal fun CacheBookItem.computeLastCacheUpdatedAt(): Long {
    var latest = maxOf(localUpdatedAt, remoteUpdatedAt)
    for (variant in sourceVariants) {
        val time = maxOf(variant.localUpdatedAt, variant.remoteUpdatedAt)
        if (time > latest) latest = time
    }
    return latest
}

internal fun CacheBookItem.computeLastReadAt(): Long {
    var latest = if (inBookshelf) book.durChapterTime else 0L
    for (variant in sourceVariants) {
        if (variant.inBookshelf) {
            val time = variant.book.durChapterTime
            if (time > latest) latest = time
        }
    }
    return latest
}

internal fun CacheBookItem.matchesCacheSearch(key: String): Boolean {
    if (key.isBlank()) return true
    if (book.name.contains(key, ignoreCase = true) ||
        book.author.contains(key, ignoreCase = true) ||
        sourceName.contains(key, ignoreCase = true)
    ) return true
    return sourceVariants.any {
        it.book.name.contains(key, ignoreCase = true) ||
            it.book.author.contains(key, ignoreCase = true) ||
            it.sourceName.contains(key, ignoreCase = true)
    }
}

/** 与原 `CacheManageSortMode.comparator()` 逐条语义等价（含 tie-breaker）。 */
internal fun cacheSortComparator(
    sortMode: CacheManageSortMode,
    nameComparator: (String, String) -> Int = { a, b -> a.cnCompare(b) },
): Comparator<CacheSortableItem> {
    return when (sortMode) {
        CacheManageSortMode.RECENT -> Comparator { a, b ->
            b.updatedAt.compareTo(a.updatedAt).takeIf { it != 0 }
                ?: nameComparator(a.item.book.name, b.item.book.name).takeIf { it != 0 }
                ?: nameComparator(a.item.sourceName, b.item.sourceName)
        }
        CacheManageSortMode.LAST_READ -> Comparator { a, b ->
            b.readAt.compareTo(a.readAt).takeIf { it != 0 }
                ?: nameComparator(a.item.book.name, b.item.book.name).takeIf { it != 0 }
                ?: nameComparator(a.item.sourceName, b.item.sourceName).takeIf { it != 0 }
                ?: b.updatedAt.compareTo(a.updatedAt)
        }
        CacheManageSortMode.NAME -> Comparator { a, b ->
            nameComparator(a.item.book.name, b.item.book.name).takeIf { it != 0 }
                ?: nameComparator(a.item.sourceName, b.item.sourceName).takeIf { it != 0 }
                ?: b.updatedAt.compareTo(a.updatedAt)
        }
    }
}

/** 过滤 + 预计算排序键 + 排序（纯函数，可在后台线程执行）。 */
internal fun sortAndFilterCacheItems(
    items: List<CacheBookItem>,
    searchKey: String,
    sortMode: CacheManageSortMode,
    nameComparator: (String, String) -> Int = { a, b -> a.cnCompare(b) },
): List<CacheBookItem> {
    val filtered = if (searchKey.isBlank()) items else items.filter { it.matchesCacheSearch(searchKey) }
    if (filtered.size <= 1) return filtered
    val decorated = filtered.map {
        CacheSortableItem(
            item = it,
            updatedAt = it.computeLastCacheUpdatedAt(),
            readAt = it.computeLastReadAt(),
        )
    }
    return decorated.sortedWith(cacheSortComparator(sortMode, nameComparator)).map { it.item }
}

enum class CacheManageSortMode(val titleRes: Int) {
    RECENT(R.string.cache_manage_sort_time),
    LAST_READ(R.string.cache_manage_sort_last_read),
    NAME(R.string.cache_manage_sort_name);

    /** 旧排序入口（供测试对照/兼容调用）；与预计算路径语义一致。 */
    fun comparator(): Comparator<CacheBookItem> {
        return when (this) {
            RECENT -> Comparator { o1, o2 ->
                o2.computeLastCacheUpdatedAt().compareTo(o1.computeLastCacheUpdatedAt()).takeIf { it != 0 }
                    ?: o1.book.name.cnCompare(o2.book.name).takeIf { it != 0 }
                    ?: o1.sourceName.cnCompare(o2.sourceName)
            }
            LAST_READ -> Comparator { o1, o2 ->
                o2.computeLastReadAt().compareTo(o1.computeLastReadAt()).takeIf { it != 0 }
                    ?: o1.book.name.cnCompare(o2.book.name).takeIf { it != 0 }
                    ?: o1.sourceName.cnCompare(o2.sourceName).takeIf { it != 0 }
                    ?: o2.computeLastCacheUpdatedAt().compareTo(o1.computeLastCacheUpdatedAt())
            }
            NAME -> Comparator { o1, o2 ->
                o1.book.name.cnCompare(o2.book.name).takeIf { it != 0 }
                    ?: o1.sourceName.cnCompare(o2.sourceName).takeIf { it != 0 }
                    ?: o2.computeLastCacheUpdatedAt().compareTo(o1.computeLastCacheUpdatedAt())
            }
        }
    }
}

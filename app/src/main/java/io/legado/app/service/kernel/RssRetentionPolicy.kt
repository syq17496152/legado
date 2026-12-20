package io.legado.app.service.kernel

/**
 * R24.9 订阅文章保留与清理纯策略：
 * - 按源保留最近 N 条（默认 200），超出部分仅清理**已读**文章（未读不动）；
 * - 已读且入库超过 D 天（默认 90）的文章清理（未读不动）；
 * - 年龄以文章 `orderValue`（入库时间序，毫秒近似值）为准，不解析格式各异的 pubDate。
 */
object RssRetentionPolicy {

    const val DEFAULT_KEEP_COUNT = 200
    const val DEFAULT_READ_MAX_AGE_DAYS = 90
    const val MS_PER_DAY = 24L * 60L * 60L * 1000L

    data class Row(
        val link: String,
        val sort: String,
        val read: Boolean,
        val orderValue: Long,
    )

    /** 超出最近 `keepCount` 条的部分中，仅选已读文章。 */
    fun selectOverCount(rows: List<Row>, keepCount: Int): List<Row> {
        if (keepCount <= 0) return emptyList()
        val sorted = rows.sortedByDescending { it.orderValue }
        return sorted.drop(keepCount).filter { it.read }
    }

    /** 已读且入库超过 `readMaxAgeDays` 天的文章。 */
    fun selectExpiredRead(rows: List<Row>, nowMs: Long, readMaxAgeDays: Int): List<Row> {
        if (readMaxAgeDays <= 0) return emptyList()
        val maxAgeMs = readMaxAgeDays * MS_PER_DAY
        return rows.filter { row ->
            row.read && row.orderValue > 0L && nowMs - row.orderValue > maxAgeMs
        }
    }

    /** 合并两类选择并按 `(link, sort)` 去重（保持稳定顺序）。 */
    fun selectToDelete(
        rows: List<Row>,
        keepCount: Int,
        nowMs: Long,
        readMaxAgeDays: Int,
    ): List<Row> {
        val merged = LinkedHashMap<Pair<String, String>, Row>()
        selectOverCount(rows, keepCount).forEach { merged[it.link to it.sort] = it }
        selectExpiredRead(rows, nowMs, readMaxAgeDays).forEach { merged[it.link to it.sort] = it }
        return merged.values.toList()
    }
}

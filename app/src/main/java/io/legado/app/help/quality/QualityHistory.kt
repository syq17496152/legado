package io.legado.app.help.quality

/**
 * R30.4 单次体检摘要：时间 / 源数 / 可用数 / 失败数。
 *
 * 只存计数，不存源名/URL（避免历史数据泄露业务信息）。
 */
data class QualityTrendSummary(
    val timestamp: Long,
    val total: Int,
    val usable: Int,
    val failed: Int
) {
    /** 可用率百分比（0..100，向下取整；total 非法时返回 0） */
    val usablePercent: Int
        get() = if (total <= 0) 0 else (usable.coerceAtLeast(0).toLong() * 100L / total).toInt()
}

/**
 * R30.4 体检历史趋势纯函数（无 Android 依赖）：
 * 摘要生成、近 N 条追加、文本编解码、距今天数与「上次」选取。
 */
object QualityHistory {

    /** 报告页展示的最近条数上限 */
    const val MAX_ENTRIES = 5

    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    private const val FIELD_SEP = ","
    private const val LINE_SEP = "\n"

    /** 由四态计数生成摘要（总源数 = 四态之和） */
    fun summarize(
        timestamp: Long,
        usable: Int,
        suspect: Int,
        failed: Int,
        untested: Int
    ): QualityTrendSummary = QualityTrendSummary(
        timestamp = timestamp,
        total = usable + suspect + failed + untested,
        usable = usable,
        failed = failed
    )

    /** 追加一条摘要，按时间倒序（新在前）只保留最近 max 条 */
    fun append(
        history: List<QualityTrendSummary>,
        entry: QualityTrendSummary,
        max: Int = MAX_ENTRIES
    ): List<QualityTrendSummary> {
        if (max <= 0) return emptyList()
        return (listOf(entry) + history)
            .sortedByDescending { it.timestamp }
            .take(max)
    }

    /** 序列化为每行一条 `timestamp,total,usable,failed` 的文本 */
    fun encode(history: List<QualityTrendSummary>): String =
        history.joinToString(LINE_SEP) { entry ->
            "${entry.timestamp}$FIELD_SEP${entry.total}$FIELD_SEP${entry.usable}$FIELD_SEP${entry.failed}"
        }

    /** 反序列化：非法行跳过、按时间倒序、最多 MAX_ENTRIES 条 */
    fun decode(text: String?): List<QualityTrendSummary> {
        if (text.isNullOrBlank()) return emptyList()
        return text.lineSequence()
            .mapNotNull { line -> parseLine(line.trim()) }
            .sortedByDescending { it.timestamp }
            .take(MAX_ENTRIES)
            .toList()
    }

    private fun parseLine(line: String): QualityTrendSummary? {
        val parts = line.split(FIELD_SEP)
        if (parts.size != 4) return null
        val timestamp = parts[0].toLongOrNull() ?: return null
        val total = parts[1].toIntOrNull() ?: return null
        val usable = parts[2].toIntOrNull() ?: return null
        val failed = parts[3].toIntOrNull() ?: return null
        if (timestamp < 0 || total < 0 || usable < 0 || failed < 0) return null
        return QualityTrendSummary(timestamp, total, usable, failed)
    }

    /** 距今天数（整日向下取整；未来时间或非法时间返回 0） */
    fun daysAgo(timestamp: Long, now: Long): Int {
        if (timestamp <= 0 || now <= timestamp) return 0
        return ((now - timestamp) / DAY_MILLIS).toInt()
    }

    /**
     * 「上次」= 历史中最近一条，且排除当前会话刚写入的那条（按时间戳匹配）。
     * 无本次会话记录（如重新打开报告页）时直接取最近一条。
     */
    fun previousOf(
        history: List<QualityTrendSummary>,
        currentTimestamp: Long?
    ): QualityTrendSummary? =
        if (currentTimestamp == null) {
            history.firstOrNull()
        } else {
            history.firstOrNull { it.timestamp != currentTimestamp }
        }
}

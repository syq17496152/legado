package io.legado.app.help.ai

import io.legado.app.data.entities.AiFeedback
import java.io.File

/**
 * W4-5.8（R-NS-07）反馈闭环策略 —— **纯函数，可纯 JVM 单测**。
 *
 * 规则：用户否决某类提案后，**同书同类**在 [PROTECT_DAYS] 天内不再提（限期保护区间）；
 * 到期自动恢复；接受/其它类型不受影响。
 *
 * CSV 导出为「可被 Excel/模型侧直接吃」的最小格式：固定表头 + 双引号转义 + 换行/逗号安全。
 */
object AiFeedbackPolicy {

    /** 默认保护天数（设计口径：7 天；到期自动恢复） */
    const val PROTECT_DAYS = 7

    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /** CSV 表头（顺序即列序，导出与解析同源） */
    val CSV_HEADER = listOf(
        "id", "targetType", "targetId", "action", "reason", "bookUrl", "createdAt"
    )

    /** 保护期窗口（毫秒） */
    fun protectWindowMillis(days: Int = PROTECT_DAYS): Long = days.coerceAtLeast(0) * DAY_MILLIS

    /** 保护期截止时间（用于 UI 展示「至 yyyy-MM-dd」） */
    fun protectUntilMillis(rejectedAt: Long, days: Int = PROTECT_DAYS): Long =
        rejectedAt + protectWindowMillis(days)

    /**
     * 最近一次否决是否仍处于保护期。
     *
     * @param lastRejectedAt 最近一次 reject 的时间；null 表示从未否决
     */
    fun isSuppressed(
        lastRejectedAt: Long?,
        now: Long = System.currentTimeMillis(),
        days: Int = PROTECT_DAYS
    ): Boolean {
        if (lastRejectedAt == null) return false
        val elapsed = now - lastRejectedAt
        return elapsed in 0 until protectWindowMillis(days)
    }

    /** 从一批反馈里取最近一次 reject 的时间（无则 null）。 */
    fun latestRejectAt(records: List<AiFeedback>): Long? =
        records.asSequence()
            .filter { it.action == AiFeedback.ACTION_REJECT }
            .maxOfOrNull { it.createdAt }

    /** 是否应继续向用户提某类提案（false = 处于保护期，别再打扰）。 */
    fun shouldPropose(
        records: List<AiFeedback>,
        now: Long = System.currentTimeMillis(),
        days: Int = PROTECT_DAYS
    ): Boolean = !isSuppressed(latestRejectAt(records), now, days)

    /** 生成 CSV 文本（含表头；无记录时只有表头）。 */
    fun toCsv(records: List<AiFeedback>): String {
        val builder = StringBuilder()
        builder.append(CSV_HEADER.joinToString(",")).append('\n')
        records.forEach { record ->
            builder.append(
                listOf(
                    record.id.toString(),
                    record.targetType,
                    record.targetId,
                    record.action,
                    record.reason,
                    record.bookUrl,
                    record.createdAt.toString()
                ).joinToString(",") { escape(it) }
            ).append('\n')
        }
        return builder.toString()
    }

    /** 写 CSV 到文件（UTF-8 无 BOM；返回写入字符数）。 */
    fun writeCsv(records: List<AiFeedback>, target: File): Int {
        target.parentFile?.mkdirs()
        val text = toCsv(records)
        target.writeText(text, Charsets.UTF_8)
        return text.length
    }

    /** CSV 字段转义：含逗号/引号/换行时整体加引号，内部引号翻倍。 */
    private fun escape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuote) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}

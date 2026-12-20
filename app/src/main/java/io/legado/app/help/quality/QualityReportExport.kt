package io.legado.app.help.quality

import io.legado.app.model.DimState
import io.legado.app.model.SourceQualityReport
import io.legado.app.model.SourceQualityScorer

/** R30.2 体检报告导出行（只含脱敏后的展示字段：源名/状态/分数/覆盖度/失败维度/证据摘要）。 */
data class QualityExportRow(
    val source: String,
    val state: String,
    val score: Int,
    val coveragePercent: Int,
    val failedDimensions: List<String>,
    val evidence: String
)

/**
 * R30.2 体检报告导出纯函数（无 Android 依赖）：行为映射 + 脱敏 + CSV/Markdown 生成。
 *
 * 脱敏约束：不输出源 URL；文本中的 URL 去掉查询串/锚点，cookie/header/token 等键值整体打码。
 */
object QualityReportExport {

    /** 证据摘要最大长度（超出截断，避免表格爆炸） */
    const val MAX_EVIDENCE_LENGTH = 80

    private const val CSV_HEADER = "source,state,score,coverage,failed_dimensions,evidence"

    /** URL 去掉 `?query` / `#fragment`，保留 scheme://host/path */
    private val URL_QUERY_REGEX = Regex("(https?://[^\\s?#]+)[?#][^\\s]*")

    /** cookie/header/token 等敏感键值整体打码（到行尾，宁可多抹） */
    private val SENSITIVE_REGEX =
        Regex("(?i)\\b(cookie|set-cookie|authorization|header|headers|token)\\b\\s*[:=]\\s*[^\\r\\n]+")

    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * 源名 + 报告 → 导出行列表。
     * 失败维度取 `DimState.FAIL` 维度名（字典序）；证据取首个有内容的 FAIL 维度 evidence。
     */
    fun rowsFromReports(reports: List<Pair<String, SourceQualityReport>>): List<QualityExportRow> =
        reports.map { (name, report) ->
            val failedDims = report.dimensions
                .filterValues { it.state == DimState.FAIL }
                .keys
                .map { it.name }
                .sorted()
            val evidence = report.dimensions.values
                .firstOrNull { it.state == DimState.FAIL && it.evidence.isNotBlank() }
                ?.evidence.orEmpty()
            QualityExportRow(
                source = sanitizeText(name),
                state = SourceQualityScorer.toUserState(report).name,
                score = report.score,
                coveragePercent = (report.coverage * 100).toInt().coerceIn(0, 100),
                failedDimensions = failedDims,
                evidence = sanitizeText(evidence).take(MAX_EVIDENCE_LENGTH)
            )
        }

    /**
     * 文本脱敏：URL 去查询/锚点 → cookie/header/token 键值打码 → 折叠空白。
     */
    fun sanitizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = raw.trim()
        text = URL_QUERY_REGEX.replace(text) { it.groupValues[1] }
        text = SENSITIVE_REGEX.replace(text) { "${it.groupValues[1]}=***" }
        text = WHITESPACE_REGEX.replace(text, " ")
        return text
    }

    /** CSV：表头 + 6 列数据（RFC4180 转义；以 = + - @ 开头的单元格加 ' 防公式注入） */
    fun toCsv(rows: List<QualityExportRow>): String {
        val sb = StringBuilder()
        sb.append(CSV_HEADER).append("\r\n")
        rows.forEach { row ->
            sb.append(csvCell(row.source)).append(',')
                .append(csvCell(row.state)).append(',')
                .append(row.score).append(',')
                .append(row.coveragePercent).append('%').append(',')
                .append(csvCell(row.failedDimensions.joinToString("|"))).append(',')
                .append(csvCell(row.evidence)).append("\r\n")
        }
        return sb.toString()
    }

    /** Markdown：标题 + 四态汇总 + 明细表格（单元格内 `|` 转义、换行折叠） */
    fun toMarkdown(rows: List<QualityExportRow>, timestamp: Long = System.currentTimeMillis()): String {
        val sb = StringBuilder()
        sb.append("# Source Quality Report\n\n")
        sb.append("- generated_at: ").append(timestamp).append('\n')
        sb.append("- total: ").append(rows.size).append('\n')
        sb.append("- usable: ").append(rows.count { it.state == SourceQualityScorer.UserState.USABLE.name }).append('\n')
        sb.append("- failed: ").append(rows.count { it.state == SourceQualityScorer.UserState.FAILED.name }).append('\n')
        sb.append("- suspect: ").append(rows.count { it.state == SourceQualityScorer.UserState.SUSPECT.name }).append('\n')
        sb.append("- untested: ").append(rows.count { it.state == SourceQualityScorer.UserState.UNTESTED.name }).append('\n')
        sb.append('\n')
        sb.append("| source | state | score | coverage | failed_dimensions | evidence |\n")
        sb.append("| --- | --- | --- | --- | --- | --- |\n")
        rows.forEach { row ->
            sb.append("| ").append(mdCell(row.source))
                .append(" | ").append(mdCell(row.state))
                .append(" | ").append(row.score)
                .append(" | ").append(row.coveragePercent).append('%')
                .append(" | ").append(mdCell(row.failedDimensions.joinToString("|")))
                .append(" | ").append(mdCell(row.evidence)).append(" |\n")
        }
        return sb.toString()
    }

    /** 导出文件名主干（不含扩展名） */
    fun fileBaseName(timestamp: Long): String = "quality-report-$timestamp"

    private fun csvCell(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in charArrayOf('=', '+', '-', '@')) "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else {
            safe
        }
    }

    private fun mdCell(value: String): String =
        value.replace("|", "\\|").replace("\n", " ").replace("\r", " ")
}

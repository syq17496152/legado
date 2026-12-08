package io.legado.app.help.player

import io.legado.app.utils.DiagnosticsSanitizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CT-06：播放诊断快照 → 可分享文本（纯函数，便于 JVM 单测）。
 *
 * 内容口径（design §CT-06）：`playerState/kind/route/attempts/cooldown/ms` + 最近 N 条日志；
 * **不包含**完整 URL、key、cookie（统一交给 [DiagnosticsSanitizer]）。
 */
object PlaybackDiagnostics {

    /** 最多携带的日志行数（导出体积与可读性折中）。 */
    const val MAX_LOG_LINES = 30

    /** 单行最大字符数（超长日志截断，避免刷屏）。 */
    private const val MAX_LINE_CHARS = 300

    data class Snapshot(
        /** 播放器状态描述（如 `error` / `no_url` / `playing`）。 */
        val playerState: String,
        /** 错误大类（来自 [PlaybackErrorPolicy.classify] 的产物；null 表示未分类）。 */
        val kind: PlaybackErrorKind?,
        /** 当前线路索引（0-based；无多线路时为 0）。 */
        val routeIndex: Int,
        val routeCount: Int,
        /** 本会话已消耗的自愈/降级次数。 */
        val attempts: Int,
        val coolingDown: Boolean,
        val maxAttempts: Int = PlaybackErrorPolicy.MAX_ATTEMPTS,
        /** 原始错误提示（会被脱敏后输出）。 */
        val errorInfo: String? = null,
        /** CENC 声明编码（h264/h265/bytevc2…；无则为 null）。 */
        val cencCodec: String? = null,
        /** 是否持有瞬时 key（**只输出布尔**，不输出 key 内容）。 */
        val hasKey: Boolean = false,
        /** 最近日志（调用方按时间倒序传入，这里只取前 [MAX_LOG_LINES] 行）。 */
        val logs: List<String> = emptyList(),
        val nowMs: Long = System.currentTimeMillis()
    )

    fun build(snapshot: Snapshot): String {
        val sb = StringBuilder(512)
        sb.append("PlaybackDiagnostics v1\n")
        sb.append("time=").append(formatTime(snapshot.nowMs)).append('\n')
        sb.append("state=").append(snapshot.playerState).append('\n')
        sb.append("kind=").append(snapshot.kind?.name ?: "NONE").append('\n')
        sb.append("route=").append(snapshot.routeIndex + 1).append('/').append(snapshot.routeCount).append('\n')
        sb.append("attempts=").append(snapshot.attempts).append('/').append(snapshot.maxAttempts)
            .append(" coolingDown=").append(snapshot.coolingDown).append('\n')
        sb.append("cencCodec=").append(snapshot.cencCodec ?: "-")
            .append(" hasKey=").append(snapshot.hasKey).append('\n')
        val error = snapshot.errorInfo?.takeIf { it.isNotBlank() }
        if (error != null) {
            sb.append("error=").append(line(DiagnosticsSanitizer.sanitizeText(error))).append('\n')
        }
        val lines = snapshot.logs.take(MAX_LOG_LINES)
        sb.append("--- recent logs (").append(lines.size).append(") ---\n")
        lines.forEach { raw ->
            sb.append(line(DiagnosticsSanitizer.sanitizeText(raw))).append('\n')
        }
        return sb.toString()
    }

    private fun line(text: String): String =
        if (text.length <= MAX_LINE_CHARS) text else text.substring(0, MAX_LINE_CHARS) + "…(truncated)"

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
}

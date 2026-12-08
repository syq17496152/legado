package io.legado.app.help.exoplayer

/**
 * 播放状态快照（应用线程写、预取线程读；不可变）。
 *
 * 从 [VideoSegmentPrefetcher] 抽出（守 G-38 单文件行数）：只描述数据，不含任何策略。
 */
internal data class PrefetchSnapshot(
    val sessionId: Long,
    val positionMs: Long,
    val bufferedPositionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val isLive: Boolean,
    val buffering: Boolean,
    val paused: Boolean,
    val foreground: Boolean,
    val isMetered: Boolean,
    val videoCacheEnabled: Boolean,
    val prefetchEnabled: Boolean,
    val cacheSizeBytes: Long,
    val bitrateBps: Long,
    val bandwidthEstimateBps: Long,
    val hasDrm: Boolean,
    val headers: Map<String, String>,
    /** 直链源（非 HLS）的播放地址；HLS 为 null */
    val directUri: String? = null,
    /** 嗅探出的 contentType（C.TYPE_OTHER 才走直链 Range 预取） */
    val contentType: Int = -1,
    val supportsRange: Boolean = false,
    /** 内存桶当前深度（毫秒），用于磁盘池 NEAR 分区；0=未知 */
    val bucketDepthMs: Long = 0L,
    /** 本集已写入磁盘池的字节数（应用线程维护的累计值） */
    val episodeWrittenBytes: Long = 0L,
    /** 本会话是否已有有效实测吞吐样本（升档门槛） */
    val hasMeasuredSample: Boolean = false,
    /** 上一次档位（自调档滞回） */
    val previousTier: SegmentPrefetchPolicy.NetworkTier? = null,
    /** 距上次档位切换的毫秒数 */
    val msSinceTierSwitch: Long = 0L,
    /** 是否允许整集全量（低电/过热/近 30s 卡顿时为 false） */
    val allowFullEpisode: Boolean = true,
)

/**
 * 临时诊断（缓冲卡顿取证用）：一行汇总预取侧关键状态。
 *
 * 重点判定 R4：`budget`（预取可用带宽）是否低于 `required`（码率 × 倍速）。
 * 从 [VideoSegmentPrefetcher] 下沉到此（守 G-38），验证完成后删除本函数及调用点。
 */
internal fun PrefetchSnapshot.diagLine(
    tier: SegmentPrefetchPolicy.NetworkTier?,
    written: Long,
): String {
    val input = SegmentPrefetchPolicy.Input(
        segments = emptyList(),
        currentPositionMs = positionMs,
        bufferedPositionMs = bufferedPositionMs,
        durationMs = durationMs,
        speed = speed,
        isLive = isLive,
        hasEndList = true,
        hasByteRange = false,
        hasDrm = hasDrm,
        isMetered = isMetered,
        videoCacheEnabled = videoCacheEnabled,
        prefetchEnabled = prefetchEnabled,
        buffering = buffering,
        paused = paused,
        foreground = foreground,
        cacheSizeBytes = cacheSizeBytes,
        bitrateBps = bitrateBps,
        bandwidthEstimateBps = bandwidthEstimateBps,
        bucketDepthMs = bucketDepthMs,
        episodeWrittenBytes = written,
        hasMeasuredSample = hasMeasuredSample,
        previousTier = previousTier,
        msSinceTierSwitch = msSinceTierSwitch,
        allowFullEpisode = allowFullEpisode,
    )
    val effectiveTier = tier ?: SegmentPrefetchPolicy.tierOf(bandwidthEstimateBps)
    val budget = SegmentPrefetchPolicy.budget(input, effectiveTier)
    val bufferMs = (bufferedPositionMs - positionMs).coerceAtLeast(0L)
    val effSpeed = if (speed > 0f) speed else 1f
    val requiredBps = (bitrateBps * effSpeed).toLong()
    // 注意：沿用既有口径——budget() 以 bps 带宽 × 比例得出（字段名为 bytesPerSec，但数值即 bps），
    // 因此这里与 requiredBps（bps）直接比较，不能再 ×8，否则会把 R4 误判为“预算充足”。
    val budgetBps = budget.bytesPerSec
    // 1.2 倍余量：预算低于「码率×倍速×1.2」即认为预取追不上播放
    val r4Violation = requiredBps > 0L && budgetBps < requiredBps * 6 / 5
    return "ptier=${effectiveTier.name} conc=${effectiveTier.concurrency} " +
        "budget=${budget.state}:${budgetBps}bps bitrate=$bitrateBps speed=$effSpeed " +
        "required=${requiredBps}bps bufferMs=$bufferMs buffering=$buffering " +
        "written=$written r4Violation=$r4Violation"
}

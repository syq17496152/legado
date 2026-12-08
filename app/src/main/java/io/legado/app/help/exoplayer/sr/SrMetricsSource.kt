package io.legado.app.help.exoplayer.sr

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import java.util.concurrent.atomic.AtomicInteger

/**
 * 帧率指标源（§14.10 B-08）。
 *
 * 实现 media3 [VideoFrameMetadataListener]：播放线程只做原子累加，1s 采样由 [drainFps] 在主线程调用。
 * 不改 `PlayerStats`，避免影响播放统计浮层。
 */
class SrMetricsSource : VideoFrameMetadataListener {

    private val frameCount = AtomicInteger(0)

    @Volatile
    var lastFps: Int = 0
        private set

    override fun onVideoFrameAboutToBeRendered(
        presentationTimeUs: Long,
        releaseTimeNs: Long,
        format: Format,
        mediaFormat: android.media.MediaFormat?
    ) {
        frameCount.incrementAndGet()
    }

    /** 采样并清零；返回距上次采样的约每秒帧数。 */
    fun drainFps(elapsedMs: Long): Int {
        val frames = frameCount.getAndSet(0)
        val fps = if (elapsedMs <= 0L) 0 else (frames * 1000.0 / elapsedMs).toInt()
        lastFps = fps
        return fps
    }

    fun reset() {
        frameCount.set(0)
        lastFps = 0
    }
}

/** 从 [Format] 提取 HDR/杜比/10bit 判定（§14.10 B-10）。 */
@OptIn(UnstableApi::class)
object SrFormatInfo {

    data class Info(val hdr: Boolean, val dolbyVision: Boolean, val tenBit: Boolean)

    private val EMPTY = Info(hdr = false, dolbyVision = false, tenBit = false)

    fun from(format: Format?): Info {
        if (format == null) return EMPTY
        val c = format.colorInfo
        val dv = format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
            format.codecs?.startsWith("dvh") == true ||
            format.codecs?.startsWith("dvhe") == true
        val tenBit = (c?.lumaBitdepth ?: 8) > 8 || (c?.chromaBitdepth ?: 8) > 8
        val hdr = c != null && (
            c.hdrStaticInfo != null ||
                c.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_ST2084 ||
                c.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_HLG
            )
        // 无 colorInfo 时保守：不判 HDR（避免误开导致偏色，交由其它条件）
        return Info(hdr = hdr, dolbyVision = dv, tenBit = tenBit)
    }
}

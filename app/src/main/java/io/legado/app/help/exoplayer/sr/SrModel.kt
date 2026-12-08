package io.legado.app.help.exoplayer.sr

import androidx.annotation.StringRes
import io.legado.app.R

/** 设备档位（B-07）。P1 只用 A/B/C，S 预留给 P2 NCNN。 */
enum class SrTier { A, B, C, S }

/** 超分模式：画质优先 24fps / 流畅优先 30fps。 */
enum class SrMode(val minFps: Int) {
    QUALITY(24),
    SMOOTH(30);

    companion object {
        fun of(value: Int): SrMode = if (value == SMOOTH.ordinal) SMOOTH else QUALITY
    }
}

/** 引擎选择：自动 / Anime4K / NCNN（P2 置灰）。 */
enum class SrEngine {
    AUTO, ANIME4K, NCNN;

    companion object {
        fun of(value: Int): SrEngine = values().getOrElse(value) { AUTO }
    }
}

/** 目标分辨率设置：自动 / 720p / 1080p。 */
enum class SrTargetSetting {
    AUTO, P720, P1080;

    companion object {
        fun of(value: Int): SrTargetSetting = values().getOrElse(value) { AUTO }
    }
}

/** 回退原因（§14.11 第 3 条）。优先级见 [SrFallbackReason.messageRes] 调用方。 */
enum class SrFallbackReason {
    NONE, USER_OFF, SUSPENDED, HDR, DOLBY_VISION, TEN_BIT, DRM, LIVE,
    GLES_UNSUPPORTED, RENDER_TYPE_UNSUPPORTED, SIZE_INVALID,
    INJECT_FAILED, THERMAL, LOW_MEMORY, DECODE_FAILED;

    @get:StringRes
    val messageRes: Int
        get() = when (this) {
            NONE -> 0
            USER_OFF -> 0
            SUSPENDED -> R.string.video_sr_reason_suspended
            HDR -> R.string.video_sr_reason_hdr
            DOLBY_VISION -> R.string.video_sr_reason_dolby_vision
            TEN_BIT -> R.string.video_sr_reason_ten_bit
            DRM -> R.string.video_sr_reason_drm
            LIVE -> R.string.video_sr_reason_live
            GLES_UNSUPPORTED -> R.string.video_sr_reason_gles
            RENDER_TYPE_UNSUPPORTED -> R.string.video_sr_reason_render_type
            SIZE_INVALID -> R.string.video_sr_reason_size
            INJECT_FAILED -> R.string.video_sr_reason_inject_failed
            THERMAL -> R.string.video_sr_reason_thermal
            LOW_MEMORY -> R.string.video_sr_reason_low_memory
            DECODE_FAILED -> R.string.video_sr_reason_decode_failed
        }
}

/** 设备能力快照。 */
data class SrCapability(
    val glesMajor: Int,
    val glesMinor: Int,
    val maxTextureSize: Int,
    val isLowRam: Boolean,
    val ramMb: Int,
    val hasVulkan: Boolean
) {
    val tier: SrTier
        get() = when {
            isLowRam || ramMb < 3072 || glesMajor < 3 -> SrTier.C
            maxTextureSize < 4096 -> SrTier.C
            ramMb >= 4096 -> if (hasVulkan) SrTier.S else SrTier.A
            else -> SrTier.B
        }
}

/** 单个播放输入的视频信息。 */
data class SrInput(
    val srcWidth: Int,
    val srcHeight: Int,
    val hdr: Boolean,
    val dolbyVision: Boolean,
    val tenBit: Boolean,
    val drmActive: Boolean,
    val isTextureView: Boolean,
    /** 直播流：design §3.4 规则 5 要求置灰，不做超分。 */
    val isLive: Boolean = false
)

/** 决策结果。modelFast=true 表示使用 Anime4K S 模型（轻量），false 为 M 模型。 */
data class SrDecision(
    val enabled: Boolean,
    val modelFast: Boolean,
    val targetW: Int,
    val targetH: Int,
    val reason: SrFallbackReason
) {
    companion object {
        fun disabled(reason: SrFallbackReason): SrDecision =
            SrDecision(false, true, 0, 0, reason)
    }
}

/** 控制器下发给效果链的效果规格（不含 media3 类型，便于纯函数测试）。 */
data class SrEffectSpec(val modelFast: Boolean, val targetW: Int, val targetH: Int) {
    companion object {
        fun from(decision: SrDecision): SrEffectSpec? =
            if (!decision.enabled) null
            else SrEffectSpec(decision.modelFast, decision.targetW, decision.targetH)
    }
}

/** 供设置面板/状态行展示的运行态快照（由 SrSession.state 暴露）。 */
data class SrUiState(
    val enabled: Boolean = false,
    val srcWidth: Int = 0,
    val srcHeight: Int = 0,
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    val fps: Int = 0,
    val modelFast: Boolean = true,
    val reason: SrFallbackReason = SrFallbackReason.NONE,
    /** 当前片源不可超分的原因（HDR/DV/10bit/DRM/直播），与用户开关无关，供 UI 置灰。 */
    val unavailableReason: SrFallbackReason? = null
)

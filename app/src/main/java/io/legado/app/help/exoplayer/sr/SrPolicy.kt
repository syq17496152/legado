package io.legado.app.help.exoplayer.sr

/**
 * 超分决策（纯函数，§14.10 B-07/B-11）。
 *
 * 判定顺序与回退原因优先级一致：输入合法性 → 渲染类型 → GLES → HDR/杜比/10bit/DRM/直播 → 热 → 目标分辨率。
 * 无误时按源分辨率与设备档位给出「是否用轻量 S 模型」「目标宽高」。
 */
object SrPolicy {

    const val THERMAL_NORMAL = 0
    const val THERMAL_WARM = 1
    const val THERMAL_HOT = 2
    const val THERMAL_CRITICAL = 3

    fun decide(
        cap: SrCapability,
        input: SrInput,
        mode: SrMode,
        targetSetting: SrTargetSetting,
        thermal: Int
    ): SrDecision {
        if (input.srcWidth <= 0 || input.srcHeight <= 0) {
            return SrDecision.disabled(SrFallbackReason.SIZE_INVALID)
        }
        if (!input.isTextureView) {
            return SrDecision.disabled(SrFallbackReason.RENDER_TYPE_UNSUPPORTED)
        }
        if (cap.glesMajor < 3) {
            return SrDecision.disabled(SrFallbackReason.GLES_UNSUPPORTED)
        }
        if (input.dolbyVision) return SrDecision.disabled(SrFallbackReason.DOLBY_VISION)
        if (input.hdr) return SrDecision.disabled(SrFallbackReason.HDR)
        if (input.tenBit) return SrDecision.disabled(SrFallbackReason.TEN_BIT)
        if (input.drmActive) return SrDecision.disabled(SrFallbackReason.DRM)
        // 直播流：design §3.4 规则 5（置灰跳过，避免边播边超分抢帧）
        if (input.isLive) return SrDecision.disabled(SrFallbackReason.LIVE)
        if (thermal >= THERMAL_CRITICAL) {
            return SrDecision.disabled(SrFallbackReason.THERMAL)
        }
        if (input.srcWidth > cap.maxTextureSize || input.srcHeight > cap.maxTextureSize) {
            return SrDecision.disabled(SrFallbackReason.SIZE_INVALID)
        }

        val srcShort = minOf(input.srcWidth, input.srcHeight)
        // 按短边判定清晰度档（横屏为高度）：180/240 档 x4；360/480 档 x2；720+ 只做 restore 不放大
        val factor = when {
            srcShort <= 300 -> 4
            srcShort <= 540 -> 2
            else -> 1
        }
        // 档位上限按「长边」表示：540p≈960 / 720p≈1280 / 1080p≈1920
        val tierCapLong = when (cap.tier) {
            SrTier.C -> 960
            SrTier.B -> 1280
            else -> 1920
        }
        val settingCapLong = when (targetSetting) {
            SrTargetSetting.AUTO -> tierCapLong
            SrTargetSetting.P720 -> 1280
            SrTargetSetting.P1080 -> 1920
        }

        var outW = input.srcWidth * factor
        var outH = input.srcHeight * factor
        if (factor > 1) {
            val longEdge = maxOf(outW, outH)
            if (longEdge > settingCapLong) {
                val scale = settingCapLong.toFloat() / longEdge
                outW = (outW * scale).toInt()
                outH = (outH * scale).toInt()
            }
        }
        val maxTex = cap.maxTextureSize
        if (outW > maxTex || outH > maxTex) {
            val scale = maxTex.toFloat() / maxOf(outW, outH)
            outW = (outW * scale).toInt()
            outH = (outH * scale).toInt()
        }
        outW = (outW / 2) * 2
        outH = (outH / 2) * 2
        if (outW <= 0 || outH <= 0) {
            return SrDecision.disabled(SrFallbackReason.SIZE_INVALID)
        }

        // 轻量模型：低端档恒用 S；流畅优先（30fps 底线）也用 S；否则画质优先用 M
        val modelFast = cap.tier == SrTier.C || mode == SrMode.SMOOTH
        return SrDecision(
            enabled = true,
            modelFast = modelFast,
            targetW = outW,
            targetH = outH,
            reason = SrFallbackReason.NONE
        )
    }
}

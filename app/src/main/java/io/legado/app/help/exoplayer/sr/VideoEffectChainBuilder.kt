package io.legado.app.help.exoplayer.sr

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GaussianBlur
import io.legado.app.help.exoplayer.ImageEnhanceEffects
import splitties.init.appCtx

/**
 * 视频效果链唯一构建器（§14.10 B-06）。
 *
 * 规则：
 * - 超分开启（sr != null）：`降噪(可选) → Anime4KEffect`，**不注入锐化**（避免双锐化）；
 * - 超分关闭且画质增强开启：沿用 [ImageEnhanceEffects.buildEffects]（降噪 + 锐化）；
 * - 两者都关：空列表（调用方不得 setVideoEffects(空列表)，见 ExoVideoManager 守卫）。
 */
@OptIn(UnstableApi::class)
object VideoEffectChainBuilder {

    fun build(
        enhanceEnabled: Boolean,
        sharpenLevel: Int,
        denoiseLevel: Int,
        sr: SrEffectSpec?
    ): List<Effect> {
        if (sr != null) {
            val effects = mutableListOf<Effect>()
            val sigma = ImageEnhanceEffects.denoiseSigma(denoiseLevel)
            if (sigma > 0f) {
                effects.add(GaussianBlur(sigma))
            }
            effects.add(Anime4KEffect.create(appCtx, sr.modelFast, sr.targetW, sr.targetH))
            return effects
        }
        if (!enhanceEnabled) return emptyList()
        return ImageEnhanceEffects.buildEffects(sharpenLevel, denoiseLevel)
    }
}

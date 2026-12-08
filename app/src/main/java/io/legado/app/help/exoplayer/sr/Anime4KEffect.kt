package io.legado.app.help.exoplayer.sr

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Anime4K 超分效果（media3 GlEffect 入口）。
 *
 * 一个 effect 对应一个 [Anime4KShaderProgram]（内部多 pass），并声明放大后的目标尺寸。
 * 由 [VideoEffectChainBuilder] 组装进 setVideoEffects 链；禁止一 pass 一 effect。
 */
@OptIn(UnstableApi::class)
class Anime4KEffect(
    private val chainTexts: List<String>,
    private val targetWidth: Int,
    private val targetHeight: Int
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return Anime4KShaderProgram(chainTexts, targetWidth, targetHeight)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return inputWidth <= 0 || inputHeight <= 0 || targetWidth <= 0 || targetHeight <= 0
    }

    companion object {
        /** 从 assets 读取指定档位（fast=S 模型，否则 M 模型）并构造效果。 */
        fun create(context: Context, fast: Boolean, targetWidth: Int, targetHeight: Int): Anime4KEffect {
            return Anime4KEffect(Anime4KShaderProgram.loadChain(context, fast), targetWidth, targetHeight)
        }
    }
}

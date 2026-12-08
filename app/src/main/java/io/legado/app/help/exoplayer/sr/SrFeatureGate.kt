package io.legado.app.help.exoplayer.sr

/**
 * 构建期超分总开关（§14.11 第 9 条「回滚」）。
 *
 * 关闭后 [SrSession] 一律判定为不可用（等同用户关闭），效果链不注入 Anime4K；
 * 与用户开关 `videoSrEnabled` 相互独立，用于灰度/紧急回滚，无需改用户配置。
 */
object SrFeatureGate {
    /** PoC 已通过、实现已落地，默认开启；如需紧急回滚置 false。 */
    @Volatile
    var P1_ENABLED: Boolean = true
}

package io.legado.app.help.gsyVideo

/**
 * NB-12b（S7）：播放器错误码归一（纯 Kotlin ⇒ JVM 可单测）。
 *
 * ExoPlayer 的 `errorCode` 在不同版本含义会漂移，故日志同时保留 codeName；
 * 统一前缀 `EXO_` 便于按 code 聚合统计（如 4001/4003 网络类、3001/3002 解析类）。
 */
object VideoErrorCodes {

    fun of(errorCode: Int): String = "EXO_$errorCode"

    /** 粗略归类：网络 / 解析 / DRM / 其它（用于快速判断是否需要换源） */
    fun stageOf(errorCode: Int): String = when (errorCode) {
        in 4000..4999 -> "network"
        in 3000..3999 -> "parse"
        in 6000..6999 -> "drm"
        else -> "other"
    }
}

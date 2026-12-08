package io.legado.app.help.media

/**
 * T1-09：媒体通知文本解析（纯函数 ⇒ JVM 可单测）。
 *
 * 原实现在 `VideoPlayService.upMediaMetadata` 用 `?: "null"` 兜底，null 会被写成**字面量 "null"**
 * 显示在通知栏/锁屏/蓝牙元数据（RSS 集无标题、本地视频无 book 时必现）。
 * 这里统一改为「首个非空白值，否则回落到可读文案」。
 */
object MediaTextResolver {

    fun firstNonBlank(fallback: String, vararg candidates: String?): String {
        for (candidate in candidates) {
            if (!candidate.isNullOrBlank()) return candidate
        }
        return fallback
    }
}

package io.legado.app.service

/**
 * 下载场景（R21.1）：区分「视频缓存」与「应用更新」，让更新包在下载管理里可识别、可回跳安装。
 *
 * 旧调用点默认 [OTHER]，行为零变化；只有应用更新显式传 [APP_UPDATE]。
 */
enum class DownloadScene {
    /** 视频/书籍等媒体缓存 */
    VIDEO,

    /** 应用更新包（安装器入口） */
    APP_UPDATE,

    /** 其它直链下载（默认，兼容全部旧调用点） */
    OTHER;

    companion object {
        /** 未知/空值一律回退 [OTHER]，避免旧库脏数据导致崩溃。 */
        fun ofName(name: String?): DownloadScene =
            values().firstOrNull { it.name == name } ?: OTHER
    }
}

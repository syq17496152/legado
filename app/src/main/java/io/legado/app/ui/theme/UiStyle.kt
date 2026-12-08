package io.legado.app.ui.theme

import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig

/**
 * CT-F-02 / 8F.6：外观风格档位（方案 A —— 只切间距，不碰圆角）。
 *
 * 职责边界：`UiStyle` 只负责页面级间距档位；书架布局形态归 `bookshelfLayout`、
 * 配色归 `editTheme`、圆角唯一权威源是 `uiCornerScale`。
 * 因此本文件与其映射器**禁止**出现 `AppShapes.rounded(...)`（源码探针锁定）。
 */
enum class UiStyle {
    Classic,
    Archive;

    companion object {
        /** 未知/空白一律回落 Classic（偏好损坏不崩） */
        fun fromStorage(raw: String?): UiStyle {
            return when (raw?.trim()?.lowercase()) {
                "archive" -> Archive
                else -> Classic
            }
        }
    }
}

object UiStyleStore {

    fun read(): UiStyle = UiStyle.fromStorage(AppConfig.uiStyle)

    /** 写失败回落 Classic 并记一条 debug（不打断用户操作） */
    fun write(style: UiStyle) {
        kotlin.runCatching {
            AppConfig.uiStyle = style.name
        }.onFailure {
            AppLog.put("UiStyleStore.write fallback Classic: ${it.localizedMessage}")
        }
    }
}

package io.legado.app.help.book

import io.legado.app.utils.MD5Utils
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref
import splitties.init.appCtx

enum class BookCloudEntryMode {
    CACHE_PACKAGE,
    LIBRARY_CHAPTER
}

/**
 * 每本书的云章节入口模式（缓存包 / 云书库章节）。
 *
 * 存储键必须**无碰撞**：原实现用 `bookUrl.hashCode().toString(16)` 作后缀，两个不同书 URL
 * （如 `…/Aa` 与 `…/BB`）只要 Java 哈希相同就共享同一偏好 —— 改一本书的模式会串到另一本。
 * 现改为 MD5 摘要；读取时兼容旧的 hashCode 键（老用户已保存的选择不丢），写入/清理时一并清掉旧键。
 */
object BookCloudEntryModeStore {

    private const val PREFIX = "bookCloudEntryMode_"

    fun get(bookUrl: String): BookCloudEntryMode {
        val key = normalizeKey(bookUrl)
        val stored = appCtx.getPrefString(prefKey(key))
            ?: appCtx.getPrefString(legacyPrefKey(key))
        return when (stored) {
            BookCloudEntryMode.LIBRARY_CHAPTER.name -> BookCloudEntryMode.LIBRARY_CHAPTER
            else -> BookCloudEntryMode.CACHE_PACKAGE
        }
    }

    fun set(bookUrl: String, mode: BookCloudEntryMode) {
        val key = normalizeKey(bookUrl)
        appCtx.putPrefString(prefKey(key), mode.name)
        // 迁移：旧键读到过也一并清掉，避免下次再走兼容分支
        appCtx.removePref(legacyPrefKey(key))
    }

    fun clear(bookUrl: String) {
        val key = normalizeKey(bookUrl)
        appCtx.removePref(prefKey(key))
        appCtx.removePref(legacyPrefKey(key))
    }

    /** 空白 URL 归一到同一命名空间（历史上即 `default`）。 */
    private fun normalizeKey(bookUrl: String): String = bookUrl.trim().ifBlank { "default" }

    private fun prefKey(normalized: String): String = PREFIX + "md5_" + MD5Utils.md5Encode16(normalized)

    /** 旧版本键：书 URL 的 Java hashCode（仅读兼容，不再写入）。 */
    private fun legacyPrefKey(normalized: String): String =
        PREFIX + normalized.hashCode().toString(16)
}

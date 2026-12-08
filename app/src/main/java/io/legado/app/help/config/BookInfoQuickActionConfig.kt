package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref
import splitties.init.appCtx

enum class BookInfoQuickActionType {
    SOURCE,
    TOC,
    GALLERY,
    GROUP,
    CLOUD,
    CUSTOM_BUTTON,
    EDIT_INFO,
    SHELF,
    READ
}

data class BookInfoQuickActionItem(
    val type: BookInfoQuickActionType = BookInfoQuickActionType.SOURCE,
    val enabled: Boolean = true,
    val alias: String = ""
)

object BookInfoQuickActionConfig {

    private const val PREF_ACTIONS = "bookInfoQuickActions"
    private const val PREF_CUSTOM_ALIAS_PREFIX = "bookInfoQuickActionCustomAlias_"

    private val defaultItems = listOf(
        BookInfoQuickActionItem(BookInfoQuickActionType.SOURCE),
        BookInfoQuickActionItem(BookInfoQuickActionType.TOC),
        BookInfoQuickActionItem(BookInfoQuickActionType.GALLERY)
    )
    private val supportedTypes = listOf(
        BookInfoQuickActionType.SOURCE,
        BookInfoQuickActionType.TOC,
        BookInfoQuickActionType.GALLERY,
        BookInfoQuickActionType.GROUP,
        BookInfoQuickActionType.CLOUD,
        BookInfoQuickActionType.CUSTOM_BUTTON
    )

    fun load(): List<BookInfoQuickActionItem> {
        val raw = appCtx.getPrefString(PREF_ACTIONS).orEmpty()
        val stored = GSON.fromJsonObject<Settings>(raw).getOrNull()?.actions.orEmpty()
        return normalize(stored.ifEmpty { defaultItems })
    }

    fun save(items: List<BookInfoQuickActionItem>) {
        appCtx.putPrefString(PREF_ACTIONS, GSON.toJson(Settings(normalize(items))))
    }

    fun reset() {
        save(defaultItems)
    }

    fun defaults(): List<BookInfoQuickActionItem> {
        return normalize(defaultItems)
    }

    fun customButtonAlias(sourceUrl: String): String {
        // 兼容旧版本哈希键：老用户已设置的自定义别名不丢
        return appCtx.getPrefString(customAliasKey(sourceUrl))
            ?: appCtx.getPrefString(legacyCustomAliasKey(sourceUrl))
            ?: ""
    }

    fun saveCustomButtonAlias(sourceUrl: String, alias: String) {
        appCtx.putPrefString(customAliasKey(sourceUrl), alias.trim())
        // 写入即迁移：清理旧哈希键
        appCtx.removePref(legacyCustomAliasKey(sourceUrl))
    }

    private fun normalize(items: List<BookInfoQuickActionItem>): List<BookInfoQuickActionItem> {
        val used = hashSetOf<BookInfoQuickActionType>()
        val normalized = mutableListOf<BookInfoQuickActionItem>()
        items.forEach { item ->
            if (item.type in supportedTypes && used.add(item.type)) {
                normalized += item.copy(alias = item.alias.trim())
            }
        }
        supportedTypes.forEach { type ->
            if (used.add(type)) {
                normalized += BookInfoQuickActionItem(type, enabled = false)
            }
        }
        return normalized
    }

    /**
     * 自定义别名键：按书源 URL 隔离。
     *
     * 修复：原实现用 `sourceUrl.hashCode()` 拼键 ⇒ 两个不同书源 URL 只要 Java 哈希相同
     * 就共享别名（改一个串到另一个）。改用 MD5；旧哈希键仅读兼容（见 [legacyCustomAliasKey]）。
     */
    private fun customAliasKey(sourceUrl: String): String =
        PREF_CUSTOM_ALIAS_PREFIX + "md5_" + MD5Utils.md5Encode16(normalizeSourceUrl(sourceUrl))

    private fun legacyCustomAliasKey(sourceUrl: String): String =
        PREF_CUSTOM_ALIAS_PREFIX + normalizeSourceUrl(sourceUrl).hashCode().toString(16)

    private fun normalizeSourceUrl(sourceUrl: String): String =
        sourceUrl.trim().ifBlank { "default" }

    /** GSON 反序列化目标：必须 @Keep —— actions 为 List<BookInfoQuickActionItem>，
     * 泛型签名被 R8 剥离后元素退化为 LinkedTreeMap（2026-09-22 全量审计命中）
     */
    @Keep
    private data class Settings(
        val actions: List<BookInfoQuickActionItem> = emptyList()
    )
}
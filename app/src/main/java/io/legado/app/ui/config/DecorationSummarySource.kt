package io.legado.app.ui.config

import android.content.Context
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.help.config.EpubLoadingTemplateManager
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.help.config.MainLayoutPresetConfig
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.help.config.ReaderTemplateManager
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.TopBarConfig
import io.legado.app.utils.getPrefString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 装扮中心 Hub 摘要快照（decoration-center-20261204）。
 *
 * 全部字段在 `onResume` 一次性读取并缓存，**禁止在 Compose 组合期读 SharedPreferences**
 * （设计 §1.4/§2.5：组合期读 prefs 会造成每帧 IO 与重组抖动）。
 *
 * 配色不在此处解析：预览卡底色/强调色一律走 Compose 调色板 token（门禁 16 取色口径）。
 */
internal data class DecorationSummaries(
    val isNight: Boolean,
    val themeMode: String,
    val layoutPreset: String,
    val kitName: String,
    val themeName: String,
    val topBarName: String,
    val navBarName: String,
    val coverName: String,
    val bubbleName: String,
    /** R47：当前生效主题套件的文件夹封面摘要（合集名 · 模式 / 跟随全局 / 不使用）。 */
    val folderCoverName: String = "",
    /** R48：当前生效套件的文件夹封面短摘要（仅合集名 / 跟随全局 / 不使用，不含模式）。 */
    val folderCoverShortName: String = "",
    val readerName: String,
    val loadingName: String,
    val previewBackgroundPath: String?
) {
    companion object {
        fun empty(): DecorationSummaries = DecorationSummaries(
            isNight = false,
            themeMode = "0",
            layoutPreset = MainLayoutPresetConfig.PRESET_DEFAULT,
            kitName = "",
            themeName = "",
            topBarName = "",
            navBarName = "",
            coverName = "",
            bubbleName = "",
            readerName = "",
            loadingName = "",
            previewBackgroundPath = null
        )
    }
}

/** 读取当前装扮摘要；异常项以空串降级（副标显示 `—`，不阻塞点击）。 */
internal suspend fun loadDecorationSummaries(context: Context): DecorationSummaries =
    withContext(Dispatchers.IO) {
        val isNight = AppConfig.isNightTheme
        val themeName = prefsString(
            context,
            if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName
        )
        val currentKitId = AppearanceKitManager.currentKitId()
        val kitName = runCatching {
            // R44：与 Hub 使用中判定同源（含内置「默认」主题套装卡）
            val kits = AppearanceKitManager.builtinThemeKits() + AppearanceKitManager.importedThemeKits()
            val appliedDir = prefsString(
                context,
                if (isNight) PreferKey.dNThemeDirName else PreferKey.dThemeDirName
            )
            // R43：与 Hub 使用中判定同源——按当前已应用主题匹配，手动切到非套件主题时不显示过期套件名
            val activeKitId = AppearanceKitManager.resolveActiveThemeKitId(
                kits, currentKitId, appliedDir, themeName, isNight
            )
            kits.firstOrNull { it.id == activeKitId }?.name.orEmpty()
        }.getOrElse { "" }

        val themeConfig = runCatching {
            ThemeConfig.configList.firstOrNull {
                it.themeName == themeName && it.isNightTheme == isNight
            } ?: ThemeConfig.configList.firstOrNull { it.isNightTheme == isNight }
        }.getOrNull()

        val coverId = prefsString(
            context,
            if (isNight) PreferKey.coverCollectionNight else PreferKey.coverCollectionDay
        )
        runCatching { CoverCollectionManager.load(isNight) }
        val coverName = runCatching {
            CoverCollectionManager.cachedName(isNight, coverId).orEmpty()
        }.getOrElse { "" }

        val readerName = runCatching {
            val id = ReaderTemplateManager.effectiveId(isNight)
            ReaderTemplateManager.loadCatalog().entries.firstOrNull { it.id == id }?.name.orEmpty()
        }.getOrElse { "" }

        val bubbleName = runCatching {
            BubblePackageManager.currentEntry().config.name
        }.getOrElse { "" }

        val topBarName = runCatching {
            TopBarConfig.currentEntry(context, isNight).config.name
        }.getOrElse { "" }

        val navBarName = runCatching {
            NavigationBarIconConfig.currentEntry(isNight).config.name
        }.getOrElse { "" }

        val loadingName = runCatching {
            EpubLoadingTemplateManager.selected(context).name
        }.getOrElse { "" }

        // R47：当前生效套件的文件夹封面摘要
        val folderCoverName = runCatching {
            val eff = FolderCoverManager.effectiveConfig(isNight)
            val cover = eff.cover
            when {
                cover != null -> {
                    val modeLabel = context.getString(
                        when (eff.mode) {
                            FolderCoverManager.MODE_RANDOM -> R.string.folder_cover_mode_random
                            FolderCoverManager.MODE_SPECIFIED -> R.string.folder_cover_mode_specified
                            else -> R.string.folder_cover_mode_sequence
                        }
                    )
                    "${cover.name} · $modeLabel"
                }
                else -> ""
            }
        }.getOrElse { "" }

        // R48：Hub 九宫格「封面」格的短摘要（只看合集名 / 跟随全局 / 不使用，不含模式）
        val folderCoverShortName = runCatching {
            val eff = FolderCoverManager.effectiveConfig(isNight)
            val cover = eff.cover
            when {
                cover != null -> cover.name
                FolderCoverManager.kitConfig(FolderCoverManager.activeKitId(), isNight)?.dirName ==
                    FolderCoverManager.DIR_NONE -> context.getString(R.string.folder_cover_unused)
                else -> context.getString(R.string.folder_cover_follow_global)
            }
        }.getOrElse { "" }

        DecorationSummaries(
            isNight = isNight,
            themeMode = prefsString(context, PreferKey.themeMode, "0"),
            layoutPreset = MainLayoutPresetConfig.currentPreset(),
            kitName = kitName,
            themeName = themeName,
            topBarName = topBarName,
            navBarName = navBarName,
            coverName = coverName,
            bubbleName = bubbleName,
            folderCoverName = folderCoverName,
            folderCoverShortName = folderCoverShortName,
            readerName = readerName,
            loadingName = loadingName,
            previewBackgroundPath = themeConfig?.backgroundImgPath?.takeIf { it.isNotBlank() }
        )
    }

private fun prefsString(context: Context, key: String, default: String = ""): String =
    context.getPrefString(key, default) ?: default

/**
 * R48：装扮中心九宫格「封面」格摘要合并（纯函数，可单测）。
 * 去空白后以「 · 」连接；全空返回「—」。
 */
internal fun coverSummary(coverName: String?, folderCoverName: String?): String {
    val parts = listOfNotNull(
        coverName?.trim()?.takeIf { it.isNotEmpty() },
        folderCoverName?.trim()?.takeIf { it.isNotEmpty() }
    )
    return if (parts.isEmpty()) "—" else parts.joinToString(" · ")
}

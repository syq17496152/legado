package io.legado.app.lib.theme

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Theme
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getPrefString
import java.io.File

/**
 * 当前主题背景图文件解析（单源）。
 *
 * 用途：主界面壁纸层与文件夹毛玻璃纹理共用同一套「主题模式 → Pref 键 → 本地文件」口径，
 * 避免 feature 层反向依赖主界面（`ui/main`）的壁纸签名实现。
 *
 * 口径与原 `MainThemeBackgroundState.signature` 完全一致：
 * - E-Ink 不返回背景图；
 * - 仅 Light/Dark 主题消费 `bgImage/bgImageN`；
 * - 远程 URL 先落盘到 `externalFiles/bgImage|bgImageN/` 再返回本地路径。
 */
object ThemeBackgroundFile {

    /** 当前主题应消费的背景图 Pref 键；跟随系统/墨水屏等模式返回 null。 */
    fun imageKey(isNight: Boolean = AppConfig.isNightTheme): String? = when (ThemeConfig.getTheme()) {
        Theme.Light -> PreferKey.bgImage
        Theme.Dark -> PreferKey.bgImageN
        else -> null
    }

    /** 当前可用的背景图文件；任一前置条件不满足返回 null。 */
    fun current(context: Context): File? {
        if (AppConfig.isEInkMode) return null
        val key = imageKey() ?: return null
        val raw = context.getPrefString(key)?.takeIf { it.isNotBlank() } ?: return null
        return resolve(context, key, raw)
    }

    fun resolve(context: Context, imageKey: String, rawPath: String): File? {
        val path = resolvePath(context, imageKey, rawPath) ?: return null
        return File(path).takeIf { it.isFile && it.canRead() }
    }

    /** 把 Pref 中记录的路径解析为本地路径（远程 URL 先查落盘文件）。 */
    fun resolvePath(context: Context, imageKey: String, path: String): String? {
        if (!path.startsWith("http", ignoreCase = true)) return path
        val name = urlToBackgroundFileName(path)
        return FileUtils.getPath(context.externalFiles, imageKey, name)
    }

    fun urlToBackgroundFileName(url: String): String {
        val suffix = when {
            url.contains(".9.png", ignoreCase = true) -> ".9.png"
            url.contains(".png", ignoreCase = true) -> ".png"
            url.contains(".gif", ignoreCase = true) -> ".gif"
            url.contains("webp", ignoreCase = true) -> ".webp"
            else -> ".jpg"
        }
        return MD5Utils.md5Encode16(url) + suffix
    }
}

package io.legado.app.lib.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.ui.theme.ThemeSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 主题包「详情页背景」（`bookInfoBackgroundImgPath`）的取用与解码。
 *
 * 背景：主题包字段早已存在并可编辑，但详情页此前只显示封面模糊图，导致图主题包的
 * 详情页背景静默失效（builtin-image-theme-package-20261209）。这里提供唯一取用入口：
 * - [bookInfoThemeBackgroundPath]：当前生效主题的可用本地文件（导入包已解析为绝对路径）；
 * - [rememberThemeBookInfoBackground]：Compose 侧降采样解码，供沉浸式/现代详情页作为底图。
 */

/** 仅接受存在且非空的本地文件；空串/null 返回 null。 */
internal fun usableBookInfoBackgroundPath(path: String?): String? {
    val value = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val file = File(value)
    return value.takeIf { file.isFile && file.length() > 0L }
}

fun bookInfoThemeBackgroundPath(context: Context): String? =
    usableBookInfoBackgroundPath(
        ThemeConfig.getThemeConfig(context, AppConfig.isNightTheme).bookInfoBackgroundImgPath
    )

@Composable
fun rememberThemeBookInfoBackground(): ImageBitmap? {
    val context = LocalContext.current
    val isNight = AppConfig.isNightTheme
    val themeVersion = ThemeSync.version
    val path = remember(context, isNight, themeVersion) {
        bookInfoThemeBackgroundPath(context)
    }
    if (path == null) return null
    val state = produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
                while (longEdge / (sample * 2) >= 1440) {
                    sample *= 2
                }
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(path, options)?.asImageBitmap()
            }.getOrNull()
        }
    }
    return state.value
}

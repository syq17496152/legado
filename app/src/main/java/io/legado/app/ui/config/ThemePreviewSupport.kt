package io.legado.app.ui.config

import android.os.Build
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeBackdropCapability
import io.legado.app.help.config.ThemePackageManager

/** R27.6：对比预览环境（日间 / 夜间 / OLED 纯黑）。 */
internal enum class ThemePreviewMode { DAY, NIGHT, OLED }

/**
 * R27.3/R27.4：主题包是否依赖底材且本机处于降级态（预览与应用后给同一提示）。
 */
internal fun themeEntryNeedsBackdropHint(entry: ThemePackageManager.Entry): Boolean {
    val config = kotlin.runCatching { ThemePackageManager.getConfig(entry) }
        .getOrElse { entry.packageInfo.config } ?: return false
    val hasBackdrop = !config.backgroundImgPath.isNullOrBlank() ||
        !config.bookInfoBackgroundImgPath.isNullOrBlank()
    val reason = ThemeBackdropCapability.resolve(
        sdkInt = Build.VERSION.SDK_INT,
        reduceVisualEffects = AppConfig.reduceVisualEffects,
        eInkMode = AppConfig.isEInkMode,
        hasBackdrop = hasBackdrop
    )
    return ThemeBackdropCapability.shouldShowDegradeHint(reason)
}

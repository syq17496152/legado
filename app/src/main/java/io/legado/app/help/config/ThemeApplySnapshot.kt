package io.legado.app.help.config

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * R27.3 应用前主题快照：记录应用前日/夜两套配置与已应用目录名。
 *
 * 取消预览不触发应用；应用失败或用户主动撤销时按快照恢复两套配置与目录引用，
 * 避免「日间已换、夜间没换」之类的半应用残留。
 */
data class ThemeApplySnapshot(
    val dayConfigJson: String,
    val nightConfigJson: String,
    val dayDirName: String?,
    val nightDirName: String?,
    // R44：主题应用联动底栏规范，撤销时底栏偏好一并恢复（默认 null 兼容旧快照）
    val mainLayoutPreset: String? = null,
    val bottomBarLayoutMode: String? = null,
    val bottomBarEffectMode: String? = null,
    val bottomBarShowLabels: Boolean? = null
)

/** R27.6：应用后撤销窗口（5 分钟） */
const val ThemeApplyUndoWindowMs = 5 * 60 * 1000L

/** R27.6：应用后撤销是否仍有效（纯函数，便于单测窗口边界） */
fun isThemeUndoWindowOpen(appliedAtMs: Long, nowMs: Long, windowMs: Long = ThemeApplyUndoWindowMs): Boolean =
    nowMs >= appliedAtMs && nowMs - appliedAtMs <= windowMs

object ThemeApplySnapshotStore {

    fun capture(context: Context): ThemeApplySnapshot {
        val dayConfig = ThemeConfig.getThemeConfig(context, false)
        val nightConfig = ThemeConfig.getThemeConfig(context, true)
        return ThemeApplySnapshot(
            dayConfigJson = GSON.toJson(dayConfig),
            nightConfigJson = GSON.toJson(nightConfig),
            dayDirName = context.getPrefString(PreferKey.dThemeDirName),
            nightDirName = context.getPrefString(PreferKey.dNThemeDirName),
            mainLayoutPreset = context.getPrefString(PreferKey.mainLayoutPreset),
            bottomBarLayoutMode = AppConfig.bottomBarLayoutMode,
            bottomBarEffectMode = AppConfig.bottomBarEffectMode,
            bottomBarShowLabels = AppConfig.bottomBarShowLabels
        )
    }

    suspend fun restore(context: Context, snapshot: ThemeApplySnapshot) = withContext(Dispatchers.Main) {
        restoreBlocking(context, snapshot)
    }

    /** 同步恢复（失败回滚路径不依赖协程调度，保证异常分支也能尽力恢复） */
    fun restoreBlocking(context: Context, snapshot: ThemeApplySnapshot) {
        val day = GSON.fromJson(snapshot.dayConfigJson, ThemeConfig.Config::class.java)
        val night = GSON.fromJson(snapshot.nightConfigJson, ThemeConfig.Config::class.java)
        if (day != null) {
            ThemeConfig.applyConfig(context, day.copy(isNightTheme = false), switchNightMode = false, notify = true)
        }
        if (night != null) {
            ThemeConfig.applyConfig(context, night.copy(isNightTheme = true), switchNightMode = false, notify = true)
        }
        context.putPrefString(PreferKey.dThemeDirName, snapshot.dayDirName.orEmpty())
        context.putPrefString(PreferKey.dNThemeDirName, snapshot.nightDirName.orEmpty())
        // R44：仅在快照含底栏字段时写回，避免旧快照误清空底栏偏好
        snapshot.mainLayoutPreset?.let { context.putPrefString(PreferKey.mainLayoutPreset, it) }
        snapshot.bottomBarLayoutMode?.let { AppConfig.bottomBarLayoutMode = it }
        snapshot.bottomBarEffectMode?.let { AppConfig.bottomBarEffectMode = it }
        snapshot.bottomBarShowLabels?.let { AppConfig.bottomBarShowLabels = it }
    }
}

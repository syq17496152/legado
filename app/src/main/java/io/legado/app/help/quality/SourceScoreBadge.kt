package io.legado.app.help.quality

/**
 * R30.5 书源列表评分徽标显示判定（纯函数，无 Android 依赖）。
 *
 * 默认关（[enabled] = false）时不返回任何文案，保证不出现视觉噪音。
 */
object SourceScoreBadge {

    /** 低分阈值（与体检「低分」筛选口径一致：< 60 标红） */
    const val LOW_SCORE_THRESHOLD = 60

    /** 是否渲染徽标：仅用户开启且有最近一次体检分数时显示 */
    fun text(enabled: Boolean, score: Int?): String? =
        if (enabled && score != null) score.toString() else null

    /** 徽标是否按低分告警色显示 */
    fun isLowScore(score: Int?): Boolean = score != null && score < LOW_SCORE_THRESHOLD
}

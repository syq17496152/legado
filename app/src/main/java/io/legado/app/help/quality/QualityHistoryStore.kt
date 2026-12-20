package io.legado.app.help.quality

import android.content.Context
import androidx.core.content.edit
import splitties.init.appCtx

/**
 * R30.4 体检历史摘要持久化：按源类型（书源/订阅源）分槽存最近 [QualityHistory.MAX_ENTRIES] 条。
 *
 * 仅存摘要统计（时间/源数/可用数/失败数），不落源名/URL。
 */
object QualityHistoryStore {

    private const val PREF_NAME = "quality_history"
    private const val KEY_PREFIX = "summary_"

    fun load(typeTag: String): List<QualityTrendSummary> {
        val text = prefs().getString(KEY_PREFIX + typeTag, null)
        return QualityHistory.decode(text)
    }

    /** 追加一条摘要并返回更新后的历史（新在前） */
    @Synchronized
    fun record(typeTag: String, summary: QualityTrendSummary): List<QualityTrendSummary> {
        val updated = QualityHistory.append(load(typeTag), summary)
        prefs().edit { putString(KEY_PREFIX + typeTag, QualityHistory.encode(updated)) }
        return updated
    }

    private fun prefs() = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
}

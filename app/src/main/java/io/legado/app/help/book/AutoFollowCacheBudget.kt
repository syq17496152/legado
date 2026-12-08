package io.legado.app.help.book

import android.content.Context
import splitties.init.appCtx
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * W4-5.3：自动追更缓存的「当日额度」存储（薄层，纯逻辑在 [AutoFollowCachePolicy]）。
 *
 * 单独一份 prefs（不挤进全局配置）⇒ 与其它设置项解耦，开关默认全开无需迁移。
 */
object AutoFollowCacheBudget {

    private const val PREF_NAME = "auto_follow_cache"
    private const val KEY_DATE = "quotaDate"
    private const val KEY_USED = "quotaUsed"

    private fun prefs() =
        appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun today(): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun remaining(): Int {
        val sp = prefs()
        return AutoFollowCachePolicy.quotaLeft(
            storedDate = sp.getString(KEY_DATE, "") ?: "",
            today = today(),
            usedToday = sp.getInt(KEY_USED, 0)
        )
    }

    /** 记录本轮实际入队章数（跨天自动从 0 起算）。 */
    fun record(count: Int) {
        if (count <= 0) return
        val day = today()
        val sp = prefs()
        val used = if (sp.getString(KEY_DATE, "") == day) sp.getInt(KEY_USED, 0) else 0
        sp.edit()
            .putString(KEY_DATE, day)
            .putInt(KEY_USED, used + count)
            .apply()
    }
}

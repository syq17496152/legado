package io.legado.app.help.book

/**
 * R-18：按真实阅读时长自动入架的判定策略。
 *
 * 用「阅读页实际停留时长」而不是「打开过」作为判据（`ReadBook.upReadTime` 的增量），
 * 累计达到阈值且书籍尚未入架时自动加入书架；仅对未入架书籍生效，不改分组。
 */
object AutoShelfPolicy {

    /** 默认阈值（分钟）。 */
    const val DEFAULT_MINUTES = 3

    /** 设置项允许范围。 */
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 60

    private const val MINUTE_MS = 60_000L

    /** 阈值是否有效（<=0 视为关闭）。 */
    fun isEnabled(minutes: Int): Boolean = minutes > 0

    /** 累计阅读时长是否达到阈值。 */
    fun reached(accumulatedMs: Long, minutes: Int): Boolean =
        isEnabled(minutes) && accumulatedMs >= minutes * MINUTE_MS
}

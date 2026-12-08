package io.legado.app.help.book

/**
 * W3-4.7（AD-10 / D5）：付费章节跳过策略的**唯一出口**。
 *
 * 判定条件固定为 `isVip && !isPay`（已购章节必须正常读取，不得跳过）。章级入口只给
 * `ReadBook.moveToNextChapter` / `moveToNextChapterAwait` 用；`moveToNextPage` 是页级翻页，
 * 不参与（避免同一页内被"跳过"而错位）。朗读域当前冻结，接口先留位。
 *
 * 上限 [DEFAULT_MAX_SKIP]：整本 VIP 时不无限向后扫；扫满上限仍无免费章 ⇒ 回落普通 +1，
 * 让原有的「购买/登录」提示照常出现，而不是表现为"翻不动"。
 */
object VipSkipPolicy {

    const val DEFAULT_MAX_SKIP = 20

    enum class Reason {
        /** 下一章可读（无需跳过或已跳过若干） */
        NEXT,

        /** 跳过若干 VIP 未购章节后命中免费章 */
        SKIP_VIP,

        /** 扫满上限仍全是 VIP 未购 ⇒ 回落普通 +1 */
        CAP_FALLBACK,

        /** 已到最后一章 */
        END
    }

    data class ChapterFlag(val isVip: Boolean, val isPay: Boolean)

    /**
     * @param targetIndex 建议落点（END 时为 -1）
     * @param skipped     跳过章节数
     */
    data class Decision(val targetIndex: Int, val skipped: Int, val reason: Reason)

    /**
     * @param fromIndex 当前章节索引
     * @param lastIndex 最后一章索引（含）
     * @param maxSkip   最多连续跳过的章节数
     * @param flagAt    取指定章标记；返回 null 表示未知（不跳过，保守前进）
     */
    fun next(
        fromIndex: Int,
        lastIndex: Int,
        maxSkip: Int = DEFAULT_MAX_SKIP,
        flagAt: (Int) -> ChapterFlag?
    ): Decision {
        if (fromIndex >= lastIndex) return Decision(-1, 0, Reason.END)
        val limit = maxSkip.coerceAtLeast(1)
        var target = fromIndex + 1
        var skipped = 0
        while (target <= lastIndex) {
            val flag = flagAt(target) ?: return Decision(target, skipped, Reason.NEXT)
            if (flag.isVip && !flag.isPay) {
                // 2026-12-02：达到上限后仍要**探测下一章**。原实现 `skipped < limit` 直接退出循环，
                // 恰好跳满上限且下一章免费时会误判 CAP_FALLBACK，把用户丢回付费章
                // （与「扫满上限仍无免费章」语义不符）。此处只在下一章**仍是**未购 VIP 时回落。
                if (skipped >= limit) {
                    return Decision(fromIndex + 1, skipped, Reason.CAP_FALLBACK)
                }
                skipped++
                target++
            } else {
                return Decision(target, skipped, if (skipped > 0) Reason.SKIP_VIP else Reason.NEXT)
            }
        }
        return Decision(-1, skipped, Reason.END)
    }

    /** 朗读/缓存等其它域复用同一判定（接口留位，当前仅阅读域接线）。 */
    fun shouldSkip(chapter: ChapterFlag?): Boolean {
        return chapter != null && chapter.isVip && !chapter.isPay
    }
}

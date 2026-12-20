package io.legado.app.tv.push

/**
 * 推送条目（手机侧选中要推的源）。[key] 为源唯一标识（bookSourceUrl / rss sourceUrl）。
 */
data class TvPushItem(
    val key: String,
    val type: Int
)

enum class TvPushKind {
    BOOK,
    RSS
}

/** 推送计划：真正写入的条目 + 被过滤/去重的统计（回执给手机展示）。 */
data class TvPushPlan(
    val accepted: List<TvPushItem>,
    val skippedType: Int = 0,
    val duplicated: Int = 0,
    val invalid: Int = 0
) {
    val acceptedCount: Int get() = accepted.size
}

/**
 * 手机 → TV 推送的筛选逻辑（Phase 3.1 / REQ-06）。
 *
 * 类型白名单：
 * - 书源：2 图片 / 4 视频（TV V1 不做文本）；
 * - 订阅源：0 新闻 / 1 图片 / 2 视频（直播）。
 * 去重：与 TV 已有源（[existingKeys]）及本次批次内重复均计入 [TvPushPlan.duplicated]。
 *
 * 纯函数，无 IO，便于单测；实际写库由调用方（TV 端推送端点）执行。
 */
object TvPushKernel {

    private val BOOK_TYPES = setOf(2, 4)
    private val RSS_TYPES = setOf(0, 1, 2)

    fun plan(kind: TvPushKind, items: List<TvPushItem>, existingKeys: Set<String>): TvPushPlan {
        val allowed = when (kind) {
            TvPushKind.BOOK -> BOOK_TYPES
            TvPushKind.RSS -> RSS_TYPES
        }
        var skipped = 0
        var duplicated = 0
        var invalid = 0
        val seen = HashSet<String>()
        val accepted = ArrayList<TvPushItem>(items.size)
        items.forEach { item ->
            val key = item.key.trim()
            if (key.isEmpty()) {
                invalid++
                return@forEach
            }
            if (item.type !in allowed) {
                skipped++
                return@forEach
            }
            if (!seen.add(key) || key in existingKeys) {
                duplicated++
                return@forEach
            }
            accepted += item.copy(key = key)
        }
        return TvPushPlan(
            accepted = accepted,
            skippedType = skipped,
            duplicated = duplicated,
            invalid = invalid
        )
    }
}

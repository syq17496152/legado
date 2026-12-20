package io.legado.app.ui.feature.tvchannel

import io.legado.app.model.tv.TvChannel
import io.legado.app.model.tv.TvChannelSource

/**
 * 「TV 频道管理」编辑态草稿（Feature-first：ui/feature/tvchannel）。
 *
 * 纯数据 + 纯函数，便于单测；落盘前统一转回共享契约 [TvChannel]（由 TvChannelKernel 校验/夹紧）。
 */
data class TvChannelDraft(
    val id: String = "",
    val title: String = "",
    val type: String = TYPE_BOOK,
    val merge: String = MERGE_INTERLEAVE,
    val style: String = STYLE_PORTRAIT,
    val limit: Int = 30,
    val enabled: Boolean = true,
    val order: Int = 0,
    val sources: List<TvChannelSourceDraft> = emptyList()
) {
    companion object {
        const val TYPE_BOOK = "book"
        const val TYPE_RSS = "rss"
        const val MERGE_INTERLEAVE = "interleave"
        const val MERGE_CONCAT = "concat"
        const val MERGE_DEDUPE = "dedupeOnly"
        const val STYLE_PORTRAIT = "portrait"
        const val STYLE_LANDSCAPE = "landscape"
        const val STYLE_WIDE = "wide"

        val MERGE_OPTIONS = listOf(
            MERGE_INTERLEAVE to "交错混排",
            MERGE_CONCAT to "按源拼接",
            MERGE_DEDUPE to "全量去重"
        )
        val STYLE_OPTIONS = listOf(
            STYLE_PORTRAIT to "竖版海报",
            STYLE_LANDSCAPE to "横版卡片",
            STYLE_WIDE to "宽幅轮播"
        )
    }
}

data class TvChannelSourceDraft(
    val sourceKey: String = "",
    val kinds: List<String> = emptyList(),
    val limit: Int = 20,
    val weight: Int = 1
)

/** 频道 → 草稿。 */
fun TvChannel.toDraft(): TvChannelDraft = TvChannelDraft(
    id = id,
    title = title,
    type = type,
    merge = merge,
    style = style,
    limit = limit,
    enabled = enabled,
    order = order,
    sources = sources.map {
        TvChannelSourceDraft(
            sourceKey = it.sourceKey,
            kinds = it.kinds,
            limit = it.limit,
            weight = it.weight
        )
    }
)

/** 草稿 → 频道（updatedAt 由内核写入，此处保持 0 避免覆盖并发的远端新版本）。 */
fun TvChannelDraft.toChannel(): TvChannel = TvChannel(
    id = id.trim(),
    title = title.trim(),
    type = type,
    merge = merge,
    style = style,
    limit = limit,
    enabled = enabled,
    order = order,
    sources = sources.map {
        TvChannelSource(
            sourceKey = it.sourceKey,
            kinds = it.kinds,
            limit = it.limit,
            weight = it.weight
        )
    }
)

/** 保存前校验：返回错误文案；null = 通过。 */
fun TvChannelDraft.validate(): String? {
    if (title.isBlank()) return "请填写频道名称"
    if (sources.isEmpty()) return "至少选择一个源"
    if (sources.any { it.sourceKey.isBlank() }) return "存在未选择的源"
    val duplicated = sources.groupBy { it.sourceKey }.filterValues { it.size > 1 }.keys
    if (duplicated.isNotEmpty()) return "同一频道内不能重复添加同一源"
    return null
}

/** 生成频道 id：`ch_` + 时间戳 + 随机后缀（长度受 TvChannelValidator 约束：≤32）。 */
fun newChannelId(now: Long = System.currentTimeMillis(), salt: Int = (0..99).random()): String =
    "ch_${now}_$salt".take(32)

/** 草稿内增删源（纯函数，便于测试）。 */
fun TvChannelDraft.withSource(draft: TvChannelSourceDraft): TvChannelDraft =
    copy(sources = sources + draft)

fun TvChannelDraft.withoutSource(sourceKey: String): TvChannelDraft =
    copy(sources = sources.filterNot { it.sourceKey == sourceKey })

fun TvChannelDraft.replaceSource(index: Int, draft: TvChannelSourceDraft): TvChannelDraft =
    copy(sources = sources.mapIndexed { i, item -> if (i == index) draft else item })

/** 交换两个源的位置（上移/下移使用）。 */
fun TvChannelDraft.moveSource(from: Int, to: Int): TvChannelDraft {
    if (from !in sources.indices || to !in sources.indices || from == to) return this
    val list = sources.toMutableList()
    val item = list.removeAt(from)
    list.add(to, item)
    return copy(sources = list)
}

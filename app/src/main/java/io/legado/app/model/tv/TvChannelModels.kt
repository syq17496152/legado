package io.legado.app.model.tv

/**
 * TV 频道配置模型（契约见 design-details §1）。
 *
 * 位于主源码以便手机端「TV 频道管理」与 TV 端共用同一契约。
 * 序列化用 Gson；Gson 反序列化不走 Kotlin 默认值，故所有读取必须经 [TvChannelValidator.sanitize]
 * 做空值兜底，禁止直接信任 JSON 内容。
 */
data class TvChannelSource(
    val sourceKey: String = "",
    val kinds: List<String> = emptyList(),
    val limit: Int = 20,
    val weight: Int = 1
)

data class TvChannel(
    val id: String = "",
    val title: String = "",
    val type: String = "book",
    val merge: String = "interleave",
    val style: String = "portrait",
    val limit: Int = 30,
    val order: Int = 0,
    val enabled: Boolean = true,
    val updatedAt: Long = 0L,
    val filter: Map<String, String> = emptyMap(),
    val sources: List<TvChannelSource> = emptyList()
)

data class TvChannelConfig(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val channels: List<TvChannel> = emptyList()
)

/**
 * 配置清洗与合并。
 *
 * 清洗规则：丢弃缺 id/title 的频道；丢弃缺 sourceKey 的源；limit 夹到 1..100；weight 夹到 1..10；
 * 按 order 升序（同序按 id 稳定排序）。
 * 合并规则（REQ-20）：按频道 id 合并，频道级 [TvChannel.updatedAt] 新者胜；单侧独有频道保留。
 */
object TvChannelValidator {

    const val MAX_LIMIT = 100
    const val MAX_WEIGHT = 10

    fun sanitize(config: TvChannelConfig?): TvChannelConfig {
        val raw = config ?: return TvChannelConfig()
        val cleaned = raw.channels
            .filter { it.id.isNotBlank() && it.title.isNotBlank() }
            .map { channel ->
                channel.copy(
                    limit = channel.limit.coerceIn(1, MAX_LIMIT),
                    sources = channel.sources
                        .filter { it.sourceKey.isNotBlank() }
                        .map { source ->
                            source.copy(
                                limit = source.limit.coerceIn(1, MAX_LIMIT),
                                weight = source.weight.coerceIn(1, MAX_WEIGHT)
                            )
                        }
                )
            }
            .sortedWith(compareBy({ it.order }, { it.id }))
        return raw.copy(
            version = if (raw.version <= 0) 1 else raw.version,
            channels = cleaned
        )
    }

    /** 双向合并：同 id 取 updatedAt 新者；各自独有保留；结果重新排序。 */
    fun merge(local: TvChannelConfig?, remote: TvChannelConfig?): TvChannelConfig {
        val left = sanitize(local)
        val right = sanitize(remote)
        val byId = linkedMapOf<String, TvChannel>()
        left.channels.forEach { byId[it.id] = it }
        right.channels.forEach { incoming ->
            val current = byId[incoming.id]
            if (current == null || incoming.updatedAt >= current.updatedAt) {
                byId[incoming.id] = incoming
            }
        }
        return TvChannelConfig(
            version = maxOf(left.version, right.version),
            updatedAt = maxOf(left.updatedAt, right.updatedAt),
            channels = byId.values.sortedWith(compareBy({ it.order }, { it.id }))
        )
    }
}

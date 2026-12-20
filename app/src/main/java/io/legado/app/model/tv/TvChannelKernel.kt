package io.legado.app.model.tv

/**
 * 频道管理内核（Phase 4.1）：在 [TvChannelStore] 之上提供增删改/启停/排序/远端合并。
 *
 * 手机端「TV 频道管理」与 TV 端推送端共用；所有写操作都会重新 [TvChannelValidator.sanitize]
 * 并原子落盘；[now] 可注入，便于单测断言 `updatedAt`。
 */
class TvChannelKernel(
    private val store: TvChannelStore,
    private val now: () -> Long = System::currentTimeMillis
) {

    suspend fun load(): TvChannelConfig = store.load()

    /** 新增或按 id 更新（写入频道级 updatedAt）。 */
    suspend fun upsert(channel: TvChannel): TvChannelConfig {
        val config = store.load()
        val stamped = channel.copy(updatedAt = now())
        val channels = config.channels.filterNot { it.id == stamped.id } + stamped
        val next = TvChannelValidator.sanitize(config.copy(updatedAt = stamped.updatedAt, channels = channels))
        store.save(next)
        return next
    }

    suspend fun delete(id: String): TvChannelConfig {
        val config = store.load()
        val next = config.copy(
            updatedAt = now(),
            channels = config.channels.filterNot { it.id == id }
        )
        store.save(next)
        return TvChannelValidator.sanitize(next)
    }

    suspend fun setEnabled(id: String, enabled: Boolean): TvChannelConfig {
        val config = store.load()
        val next = config.copy(
            updatedAt = now(),
            channels = config.channels.map { if (it.id == id) it.copy(enabled = enabled) else it }
        )
        store.save(next)
        return TvChannelValidator.sanitize(next)
    }

    /** 按传入顺序重排（未列出的频道排在其后，保持相对顺序）。 */
    suspend fun reorder(orderedIds: List<String>): TvChannelConfig {
        val config = store.load()
        val rank = orderedIds.withIndex().associate { it.value to it.index }
        val channels = config.channels.sortedWith(
            compareBy({ rank[it.id] ?: Int.MAX_VALUE }, { it.order }, { it.id })
        ).mapIndexed { index, channel -> channel.copy(order = index) }
        val next = config.copy(updatedAt = now(), channels = channels)
        store.save(next)
        return TvChannelValidator.sanitize(next)
    }

    /** 手机推送来的配置合并（频道级 updatedAt 新者胜）。 */
    suspend fun applyRemote(remote: TvChannelConfig): TvChannelConfig {
        val merged = TvChannelValidator.merge(store.load(), remote)
        val next = merged.copy(updatedAt = now())
        store.save(next)
        return next
    }
}

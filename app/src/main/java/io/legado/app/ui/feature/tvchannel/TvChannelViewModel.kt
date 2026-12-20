package io.legado.app.ui.feature.tvchannel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.tv.TvChannel
import io.legado.app.model.tv.TvChannelConfig
import io.legado.app.model.tv.TvChannelKernel
import io.legado.app.model.tv.TvChannelStore
import io.legado.app.model.tv.TvPushBody
import io.legado.app.model.tv.TvPushClient
import io.legado.app.service.kernel.BookSourceKernel
import io.legado.app.service.kernel.RssSourceKernel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 手机端「TV 频道管理」状态容器（Phase 4.2 / 4.3 / 3.5）。
 *
 * 复用主源码共享契约：频道读写走 [TvChannelKernel]/[TvChannelStore]，
 * 推送走 [TvPushClient]（AES-GCM，pairCode 派生密钥）；本类只做编排，不重复实现加解密。
 */
class TvChannelViewModel(app: Application) : AndroidViewModel(app) {

    data class SourceOption(val key: String, val name: String, val group: String)

    data class UiState(
        val loading: Boolean = true,
        val channels: List<TvChannel> = emptyList(),
        val bookSources: List<SourceOption> = emptyList(),
        val rssSources: List<SourceOption> = emptyList(),
        val kindsBySource: Map<String, List<String>> = emptyMap(),
        val draft: TvChannelDraft? = null,
        val tvAddress: String = "",
        val pairCode: String = "",
        val pushing: Boolean = false,
        val pushMessage: String = "",
        val message: String = ""
    )

    private val prefs = app.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val store = TvChannelStore(File(app.filesDir, "tv/channels.json"))
    private val kernel = TvChannelKernel(store)

    private val _state = MutableStateFlow(
        UiState(
            tvAddress = prefs.getString(PREF_TV_ADDRESS, "").orEmpty(),
            pairCode = prefs.getString(PREF_PAIR_CODE, "").orEmpty()
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 缓存实体原始对象，推送时按引用源序列化（保持规则原样）。 */
    private var bookByKey: Map<String, BookSource> = emptyMap()
    private var rssByKey: Map<String, RssSource> = emptyMap()

    fun load() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            val config = kernel.load()
            val books = kotlin.runCatching { BookSourceKernel.sources() }.getOrDefault(emptyList())
            val rss = kotlin.runCatching { RssSourceKernel.sources() }.getOrDefault(emptyList())
            bookByKey = books.associateBy { it.bookSourceUrl }
            rssByKey = rss.associateBy { it.sourceUrl }
            _state.value = _state.value.copy(
                loading = false,
                channels = config.channels,
                bookSources = books.map { SourceOption(it.bookSourceUrl, it.bookSourceName, it.bookSourceGroup.orEmpty()) },
                rssSources = rss.map { SourceOption(it.sourceUrl, it.sourceName, it.sourceGroup.orEmpty()) }
            )
        }
    }

    // ---------------- 频道列表操作 ----------------

    fun setEnabled(channel: TvChannel, enabled: Boolean) = launchAction {
        val config = kernel.setEnabled(channel.id, enabled)
        _state.value = _state.value.copy(channels = config.channels)
    }

    fun delete(channel: TvChannel) = launchAction {
        val config = kernel.delete(channel.id)
        _state.value = _state.value.copy(channels = config.channels)
    }

    fun move(channel: TvChannel, offset: Int) {
        val list = _state.value.channels.toMutableList()
        val index = list.indexOfFirst { it.id == channel.id }
        val target = index + offset
        if (index < 0 || target !in list.indices) return
        list.removeAt(index)
        list.add(target, channel)
        viewModelScope.launch {
            val config = kernel.reorder(list.map { it.id })
            _state.value = _state.value.copy(channels = config.channels)
        }
    }

    // ---------------- 编辑草稿 ----------------

    fun startCreate() {
        _state.value = _state.value.copy(
            draft = TvChannelDraft(id = newChannelId(), title = "", order = _state.value.channels.size)
        )
    }

    fun startEdit(channel: TvChannel) {
        _state.value = _state.value.copy(draft = channel.toDraft())
    }

    fun closeDraft() {
        _state.value = _state.value.copy(draft = null)
    }

    fun updateDraft(transform: (TvChannelDraft) -> TvChannelDraft) {
        val draft = _state.value.draft ?: return
        _state.value = _state.value.copy(draft = transform(draft))
    }

    fun addSourceToDraft(option: SourceOption) {
        val draft = _state.value.draft ?: return
        updateDraft { it.withSource(TvChannelSourceDraft(sourceKey = option.key)) }
        loadKinds(option.key)
    }

    fun removeSourceFromDraft(sourceKey: String) {
        updateDraft { it.withoutSource(sourceKey) }
    }

    fun updateDraftSource(index: Int, transform: (TvChannelSourceDraft) -> TvChannelSourceDraft) {
        val draft = _state.value.draft ?: return
        val item = draft.sources.getOrNull(index) ?: return
        updateDraft { it.replaceSource(index, transform(item)) }
    }

    fun moveDraftSource(index: Int, offset: Int) {
        updateDraft { it.moveSource(index, index + offset) }
    }

    /** 书源分类（exploreKinds）；订阅源暂无分类概念，返回空。 */
    fun loadKinds(sourceKey: String) {
        if (_state.value.kindsBySource.containsKey(sourceKey)) return
        val book = bookByKey[sourceKey] ?: return
        viewModelScope.launch {
            val kinds = kotlin.runCatching {
                withContext(Dispatchers.IO) { book.exploreKinds().map { it.title } }
            }.getOrDefault(emptyList())
            _state.value = _state.value.copy(
                kindsBySource = _state.value.kindsBySource + (sourceKey to kinds)
            )
        }
    }

    fun saveDraft() = launchAction {
        val draft = _state.value.draft ?: return@launchAction
        val error = draft.validate()
        if (error != null) {
            _state.value = _state.value.copy(message = error)
            return@launchAction
        }
        val config = kernel.upsert(draft.toChannel())
        _state.value = _state.value.copy(channels = config.channels, draft = null, message = "已保存")
    }

    // ---------------- 推送 ----------------

    fun setTvAddress(value: String) {
        prefs.edit().putString(PREF_TV_ADDRESS, value).apply()
        _state.value = _state.value.copy(tvAddress = value)
    }

    fun setPairCode(value: String) {
        prefs.edit().putString(PREF_PAIR_CODE, value).apply()
        _state.value = _state.value.copy(pairCode = value)
    }

    /** 原子推送：所有频道引用的源（去重）+ 频道配置。 */
    fun push() {
        val snapshot = _state.value
        if (snapshot.pushing) return
        if (snapshot.channels.isEmpty()) {
            _state.value = snapshot.copy(pushMessage = "还没有频道可推送")
            return
        }
        if (snapshot.pairCode.isBlank()) {
            _state.value = snapshot.copy(pushMessage = "请输入 TV 上显示的配对码")
            return
        }
        val bookKeys = snapshot.channels.flatMap { ch -> ch.sources.map { it.sourceKey } }
            .filter { bookByKey.containsKey(it) }.distinct()
        val rssKeys = snapshot.channels.flatMap { ch -> ch.sources.map { it.sourceKey } }
            .filter { rssByKey.containsKey(it) }.distinct()
        val body = TvPushBody(
            bookSources = bookKeys.mapNotNull { bookByKey[it] }.map { gson.toJson(it) },
            rssSources = rssKeys.mapNotNull { rssByKey[it] }.map { gson.toJson(it) },
            channels = TvChannelConfig(version = 1, updatedAt = System.currentTimeMillis(), channels = snapshot.channels)
        )
        val missing = snapshot.channels
            .flatMap { it.sources }
            .map { it.sourceKey }
            .filter { !bookByKey.containsKey(it) && !rssByKey.containsKey(it) }
            .distinct()
        _state.value = snapshot.copy(pushing = true, pushMessage = "正在推送…")
        viewModelScope.launch {
            val result = TvPushClient.push(snapshot.tvAddress, snapshot.pairCode, body)
            val text = if (result.success) {
                val stats = result.data
                val saved = "源 书源${stats?.get("bookSaved") ?: 0}/订阅${stats?.get("rssSaved") ?: 0}，频道${stats?.get("channels") ?: 0}"
                if (missing.isEmpty()) "推送成功：$saved" else "推送成功：$saved；本机缺源 ${missing.size} 个"
            } else {
                "推送失败：${result.message}"
            }
            _state.value = _state.value.copy(pushing = false, pushMessage = text)
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = "")
    }

    private fun launchAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            kotlin.runCatching { block() }
                .onFailure { _state.value = _state.value.copy(message = it.message ?: "操作失败") }
        }
    }

    private companion object {
        const val PREF_FILE = "tv_channel_prefs"
        const val PREF_TV_ADDRESS = "tv_address"
        const val PREF_PAIR_CODE = "pair_code"
    }
}

package io.legado.app.help.video

import io.legado.app.model.VideoPlay
import org.json.JSONArray
import org.json.JSONObject

/**
 * P-04 / 9.6.4（8F.4.6）：**已知不可播集**记忆（per book JSON，仅章节索引）。
 *
 * 为什么需要这层记忆：`BookChapter` 没有 codec 字段（本期禁改 DB），选集面板在打开时
 * 并不知道每集的实际编码。因此采用「首次取流判定 → 记忆」策略：当
 * [VideoPlaybackPipeline.isUnsupportedCodec] 命中（`bytevc2`/`vvc` 等本客户端无法解码）时，
 * 记录该集索引；此后打开选集面板即可置灰并提示「暂不支持」。
 *
 * 与 [WatchedEpisodesStore] 同构：只存章节 [index]，不存任何标题/URL 等业务文本；
 * per book 限量 [MAX_EPISODES_PER_BOOK]，书籍维度 LRU [MAX_BOOKS]。
 *
 * 纯逻辑（[encode]/[decode]/[mark]/[isUnsupported]）可单测；[markUnsupported] 等门面接
 * `VideoPlay.videoPrefs`（videoPlayer 专用 SharedPreferences，不落数据库）。
 */
object UnsupportedEpisodesStore {

    const val MAX_EPISODES_PER_BOOK = 200
    const val MAX_BOOKS = 50

    // ===== 纯逻辑 =====

    fun encode(map: Map<String, List<Int>>): String {
        val root = JSONObject()
        map.forEach { (book, list) ->
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            root.put(book, arr)
        }
        return root.toString()
    }

    /** 解析失败（损坏）→ 空表，不让坏偏好阻断选集渲染 */
    fun decode(raw: String?): LinkedHashMap<String, MutableList<Int>> {
        val out = LinkedHashMap<String, MutableList<Int>>()
        if (raw.isNullOrBlank()) return out
        runCatching {
            val root = JSONObject(raw)
            root.keys().forEach { book ->
                val arr = root.optJSONArray(book) ?: return@forEach
                val list = mutableListOf<Int>()
                for (i in 0 until arr.length()) {
                    if (arr.isNull(i)) continue
                    list.add(arr.optInt(i, -1))
                }
                list.removeAll { it < 0 }
                if (list.isNotEmpty()) out[book] = list
            }
        }
        return out
    }

    /**
     * 标记不可播：去重、按书限量、按书 LRU（重新插入到末尾）。
     * @return 同一 map 实例（原地修改），便于调用链继续序列化
     */
    fun mark(
        map: LinkedHashMap<String, MutableList<Int>>,
        bookKey: String,
        index: Int,
        maxEpisodes: Int = MAX_EPISODES_PER_BOOK,
        maxBooks: Int = MAX_BOOKS
    ): LinkedHashMap<String, MutableList<Int>> {
        if (bookKey.isEmpty() || index < 0) return map
        val list = map.remove(bookKey) ?: mutableListOf()
        if (!list.contains(index)) list.add(index)
        while (list.size > maxEpisodes) list.removeAt(0)
        map[bookKey] = list
        while (map.size > maxBooks) map.remove(map.keys.first())
        return map
    }

    fun isUnsupported(map: Map<String, List<Int>>, bookKey: String, index: Int): Boolean =
        map[bookKey]?.contains(index) == true

    /**
     * 撤销单集标记（该集后来在别的线路/重试后成功起播）。
     * 就地修改；若本书列表空则移除该书键。
     */
    fun unmark(
        map: LinkedHashMap<String, MutableList<Int>>,
        bookKey: String,
        index: Int
    ): LinkedHashMap<String, MutableList<Int>> {
        val list = map[bookKey] ?: return map
        list.remove(index)
        if (list.isEmpty()) map.remove(bookKey)
        return map
    }

    /** 本书已知不可播集索引集合（全集下标语义，供选集面板生成 flags） */
    fun unsupportedIndexes(map: Map<String, List<Int>>, bookKey: String): Set<Int> =
        map[bookKey]?.toSet() ?: emptySet()

    // ===== 存储门面 =====

    fun markUnsupported(bookUrl: String, index: Int) {
        if (bookUrl.isEmpty() || index < 0) return
        val map = decode(VideoPlay.unsupportedEpisodesJson)
        mark(map, bookUrl, index)
        VideoPlay.unsupportedEpisodesJson = encode(map)
    }

    fun isUnsupported(bookUrl: String, index: Int): Boolean {
        if (bookUrl.isEmpty() || index < 0) return false
        return isUnsupported(decode(VideoPlay.unsupportedEpisodesJson), bookUrl, index)
    }

    /**
     * 撤销单集标记；仅当确有该标记时才写偏好（正常起播路径零写入）。
     */
    fun unmarkIfPresent(bookUrl: String, index: Int) {
        if (bookUrl.isEmpty() || index < 0) return
        val map = decode(VideoPlay.unsupportedEpisodesJson)
        if (!isUnsupported(map, bookUrl, index)) return
        unmark(map, bookUrl, index)
        VideoPlay.unsupportedEpisodesJson = encode(map)
    }

    /** 本书已知不可播集（全集下标） */
    fun unsupportedIndexes(bookUrl: String): Set<Int> {
        if (bookUrl.isEmpty()) return emptySet()
        return unsupportedIndexes(decode(VideoPlay.unsupportedEpisodesJson), bookUrl)
    }

    /**
     * 全书废止（换线路/重试成功后调用）：编码能力与线路相关，某线路不可播不代表其他线路
     * 也不可播；成功播放一集后清空本书标记，避免长期误置灰。
     */
    fun clear(bookUrl: String) {
        val map = decode(VideoPlay.unsupportedEpisodesJson)
        if (map.remove(bookUrl) != null) {
            VideoPlay.unsupportedEpisodesJson = encode(map)
        }
    }
}

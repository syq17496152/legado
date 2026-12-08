package io.legado.app.help.video

import io.legado.app.model.VideoPlay
import org.json.JSONObject

/**
 * CT-10：每本书「已看集」记忆，与单点续播（[VideoPlay.durChapterPos] 等）**分离**。
 *
 * - 只记录章节 [index]，不存任何标题/URL等业务文本
 * - per book 上限 [MAX_EPISODES_PER_BOOK]；超出后丢最早标记
 * - 书籍维度上限 [MAX_BOOKS]，LRU 淘汰最久未看的书
 *
 * 纯逻辑（[encode]/[decode]/[mark]）可单测；[markWatched] 等门面接
 * `VideoPlay.videoPrefs`（videoPlayer 专用 SharedPreferences）。
 */
object WatchedEpisodesStore {

    const val MAX_EPISODES_PER_BOOK = 200
    const val MAX_BOOKS = 50

    // ===== 纯逻辑 =====

    fun encode(map: Map<String, List<Int>>): String {
        val root = JSONObject()
        map.forEach { (book, list) ->
            val arr = org.json.JSONArray()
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
     * 标记已看：去重、按书限量、按书 LRU（重新插入到末尾）。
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

    fun isWatched(map: Map<String, List<Int>>, bookKey: String, index: Int): Boolean =
        map[bookKey]?.contains(index) == true

    // ===== 存储门面 =====

    fun markWatched(bookUrl: String, index: Int) {
        if (bookUrl.isEmpty() || index < 0) return
        val map = decode(VideoPlay.watchedEpisodesJson)
        mark(map, bookUrl, index)
        VideoPlay.watchedEpisodesJson = encode(map)
    }

    fun isWatched(bookUrl: String, index: Int): Boolean {
        if (bookUrl.isEmpty() || index < 0) return false
        return isWatched(decode(VideoPlay.watchedEpisodesJson), bookUrl, index)
    }

    fun clear(bookUrl: String) {
        val map = decode(VideoPlay.watchedEpisodesJson)
        if (map.remove(bookUrl) != null) {
            VideoPlay.watchedEpisodesJson = encode(map)
        }
    }
}

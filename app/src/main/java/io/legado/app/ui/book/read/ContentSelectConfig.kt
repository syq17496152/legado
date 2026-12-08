package io.legado.app.ui.book.read

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.putPrefString
import java.net.URLEncoder

object ContentSelectConfig {

    const val ACTION_WEB_SEARCH = "web_search"
    const val ACTION_REPLACE = "replace"
    const val ACTION_COPY = "copy"
    const val ACTION_BOOKMARK = "bookmark"
    const val ACTION_ALOUD = "aloud"
    const val ACTION_DICT = "dict"
    const val ACTION_ASK_AI = "ask_ai"
    const val ACTION_GENERATE_IMAGE = "generate_image"
    const val ACTION_SHARE_IMAGE = "share_image"

    /** B2.5：手动划线（高亮）动作 —— 此前整条链零可达，本次恢复入口 */
    const val ACTION_HIGHLIGHT = "highlight"

    /** R14（B3）：选中文字直达编辑器并定位到选中位置 */
    const val ACTION_EDIT_HERE = "edit_here"

    /** Q-N4：选中文字交给 AI 净化（去广告/乱码/错别字，不改原意） */
    const val ACTION_AI_PURIFY = "ai_purify"

    /** W8 9.3（REQ-32）：选中文字加入名场面书签 */
    const val ACTION_SCENE_BOOKMARK = "scene_bookmark"

    private val legacyDefaultActions = setOf(
        ACTION_REPLACE,
        ACTION_COPY,
        ACTION_BOOKMARK,
        ACTION_ALOUD,
        ACTION_DICT,
        ACTION_ASK_AI,
        ACTION_GENERATE_IMAGE
    )

    private val defaultActionsBeforeShare = setOf(
        ACTION_WEB_SEARCH,
        ACTION_REPLACE,
        ACTION_COPY,
        ACTION_BOOKMARK,
        ACTION_ALOUD,
        ACTION_DICT,
        ACTION_ASK_AI,
        ACTION_GENERATE_IMAGE
    )

    val defaultActions = setOf(
        ACTION_WEB_SEARCH,
        // B2.5：新用户默认可见划线入口；**不动** legacyDefaultActions / defaultActionsBeforeShare
        // （那两个集合参与"老用户偏好迁移"判定，改动会使迁移逻辑失效）
        ACTION_HIGHLIGHT,
        ACTION_REPLACE,
        ACTION_COPY,
        ACTION_BOOKMARK,
        ACTION_ALOUD,
        ACTION_DICT,
        ACTION_ASK_AI,
        ACTION_GENERATE_IMAGE,
        ACTION_SHARE_IMAGE,
        // R14（B3）：新用户默认可见「编辑此处」；同样不动 legacy 两集合（参与老用户偏好迁移判定）
        ACTION_EDIT_HERE,
        // Q-N4：新用户默认可见「AI 净化」（老用户可在选区菜单配置页自行勾选）
        ACTION_AI_PURIFY,
        // W8 9.3（REQ-32）：新用户默认可见「加入名场面」；同样不动 legacy 两集合（参与老用户偏好迁移判定）
        ACTION_SCENE_BOOKMARK
    )

    val defaultOpenValues = listOf("", ACTION_WEB_SEARCH, ACTION_DICT, ACTION_ASK_AI)
    private val removedActionIds = emptySet<String>()

    /**
     * T1-53：选区菜单动作的**默认显示顺序**（与 `res/menu/content_select_action.xml` 的 item 顺序一致）。
     *
     * 用途：
     * ① 用户从未调整过顺序时，菜单按此顺序渲染（= 历史行为，零变化）；
     * ② 顺序偏好里出现未知/已删除 id 时按此列表**补缺**，保证新增动作不会因缺键而不显示。
     */
    val defaultActionOrder = listOf(
        ACTION_REPLACE,
        ACTION_COPY,
        ACTION_WEB_SEARCH,
        ACTION_BOOKMARK,
        ACTION_ALOUD,
        ACTION_DICT,
        ACTION_ASK_AI,
        ACTION_GENERATE_IMAGE,
        ACTION_SHARE_IMAGE,
        ACTION_HIGHLIGHT,
        ACTION_EDIT_HERE,
        ACTION_AI_PURIFY,
        ACTION_SCENE_BOOKMARK
    )

    private val orderSeparator = "|"

    /**
     * T1-53 纯函数内核：把偏好原始串归一化为**有序动作 id 列表**（无 Context 依赖，可 JVM 单测）。
     *
     * 归一化规则（四者合一）：①按 `|` 切分；②剔除未知 id（已删除/脏数据）；③去重；
     * ④按 [defaultActionOrder] 补齐缺失项（保证新增动作不会因存量键缺项而不显示）。
     * 空串输入返回默认顺序 ⇒ 首次使用与"从未调整"行为完全一致。
     */
    fun actionOrderFrom(raw: String): List<String> {
        val known = defaultActionOrder.toSet()
        val parsed = raw.split(orderSeparator)
            .map { it.trim() }
            .filter { it in known }
            .distinct()
        return parsed + defaultActionOrder.filterNot { it in parsed }
    }

    /**
     * T1-53：读取**保序**的动作 id 列表。
     *
     * 归一化结果与存量键不同（无键 / 含脏 id / 缺新动作）时立即写回 ⇒ 老用户首次读取即完成迁移，
     * 且迁移**不触碰** `contentSelectActions`（显隐偏好）本身。
     */
    fun actionIdsOrdered(context: Context): List<String> {
        val saved = context.getPrefString(PreferKey.contentSelectActionOrder).orEmpty()
        val ordered = actionOrderFrom(saved)
        val normalized = ordered.joinToString(orderSeparator)
        if (normalized != saved) {
            context.putPrefString(PreferKey.contentSelectActionOrder, normalized)
        }
        return ordered
    }

    /** T1-53：保存动作显示顺序（未知 id 剔除后归一化，保证键内容恒为完整 13 项序列）。 */
    fun saveActionOrder(context: Context, ids: List<String>) {
        val normalized = actionOrderFrom(ids.joinToString(orderSeparator))
        context.putPrefString(
            PreferKey.contentSelectActionOrder,
            normalized.joinToString(orderSeparator)
        )
    }

    data class SearchEngine(
        val id: String = "",
        val name: String = "",
        val url: String = "",
        val hideCss: String? = null
    )

    private val defaultBingHideCss = """
        header#b_header,
        #b_header,
        #sb_form,
        #b_searchboxForm,
        .b_searchboxForm,
        .b_searchbox,
        .b_scopebar,
        #est_switch {
            display: none !important;
        }
    """.trimIndent()

    private val defaultBaiduHideCss = """
        .se-page-hd,
        .se-page-hd-fixed,
        .se-results-top,
        .se-head-tablink,
        .se-head-logo,
        .se-box,
        .se-form,
        .se-searchbox,
        .sfc-dom,
        #head,
        #s_tab,
        #u,
        .s_form {
            display: none !important;
        }
    """.trimIndent()

    private val defaultBaiduBaikeHideCss = """
        header,
        .navbar-wrapper,
        .lemmaWgt-searchHeader,
        .search-box,
        .header-wrapper,
        .baike-header,
        .wgt-searchbar {
            display: none !important;
        }
    """.trimIndent()

    private val defaultGoogleHideCss = """
        header,
        #searchform,
        .sfbg,
        .minidiv,
        [jsname="RNNXgb"],
        form[role="search"],
        div[role="search"] {
            display: none !important;
        }
    """.trimIndent()

    private val legacyDefaultSearchEngineIds = listOf("bing", "baidu", "google")

    val defaultSearchEngines = listOf(
        SearchEngine(
            "baidu_baike",
            "百度百科",
            "https://baike.baidu.com/item/{queryPath}",
            defaultBaiduBaikeHideCss
        ),
        SearchEngine("bing", "Bing", "https://www.bing.com/search?q={query}", defaultBingHideCss),
        SearchEngine("baidu", "Baidu", "https://www.baidu.com/s?wd={query}", defaultBaiduHideCss),
        SearchEngine("google", "Google", "https://www.google.com/search?q={query}", defaultGoogleHideCss)
    )

    fun selectedActionIds(context: Context): Set<String> {
        val saved = context.getPrefStringSet(PreferKey.contentSelectActions, null)
            ?.filterNot { it in removedActionIds }
            ?.toSet()
            ?: return defaultActions
        return if (saved == legacyDefaultActions || saved == defaultActionsBeforeShare) {
            defaultActions
        } else {
            saved
        }
    }

    fun searchEngines(context: Context): List<SearchEngine> {
        val raw = context.getPrefString(PreferKey.contentSelectSearchEngines).orEmpty()
        val parsed = raw.takeIf { it.isNotBlank() }?.let {
            runCatching {
                GSON.fromJson(it, Array<SearchEngine>::class.java).toList()
            }.getOrNull()
        }
        val sanitized = sanitizeSearchEngines(parsed.orEmpty())
        if (isLegacyDefaultSearchEngines(sanitized)) {
            saveDefaultSearchEngines(context)
            return defaultSearchEngines
        }
        return sanitized.ifEmpty { defaultSearchEngines }
    }

    fun saveSearchEngines(context: Context, engines: List<SearchEngine>) {
        val normalized = sanitizeSearchEngines(engines).ifEmpty { defaultSearchEngines }
        context.putPrefString(PreferKey.contentSelectSearchEngines, GSON.toJson(normalized))
        val currentId = context.getPrefString(PreferKey.contentSelectSearchEngineId).orEmpty()
        if (normalized.none { it.id == currentId }) {
            context.putPrefString(PreferKey.contentSelectSearchEngineId, normalized.first().id)
        }
    }

    fun resetSearchEngines(context: Context) {
        saveDefaultSearchEngines(context)
    }

    fun currentSearchEngine(context: Context): SearchEngine {
        val engines = searchEngines(context)
        val currentId = context.getPrefString(PreferKey.contentSelectSearchEngineId).orEmpty()
        return engines.firstOrNull { it.id == currentId } ?: engines.first()
    }

    fun selectSearchEngine(context: Context, id: String) {
        if (searchEngines(context).any { it.id == id }) {
            context.putPrefString(PreferKey.contentSelectSearchEngineId, id)
        }
    }

    fun buildSearchUrl(engine: SearchEngine, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val pathEncoded = encoded.replace("+", "%20")
        val template = engine.url.trim()
        if (template.contains("{queryPath}")) {
            return template.replace("{queryPath}", pathEncoded)
        }
        if (template.contains("{query}")) {
            return template.replace("{query}", encoded)
        }
        val separator = when {
            template.endsWith("?") || template.endsWith("&") -> ""
            template.contains("?") -> "&"
            else -> "?"
        }
        return "$template${separator}q=$encoded"
    }

    private fun saveDefaultSearchEngines(context: Context) {
        context.putPrefString(PreferKey.contentSelectSearchEngines, GSON.toJson(defaultSearchEngines))
        context.putPrefString(PreferKey.contentSelectSearchEngineId, defaultSearchEngines.first().id)
    }

    private fun isLegacyDefaultSearchEngines(engines: List<SearchEngine>): Boolean {
        return engines.map { it.id } == legacyDefaultSearchEngineIds
    }

    private fun sanitizeSearchEngines(engines: List<SearchEngine>): List<SearchEngine> {
        return engines.mapNotNull { engine ->
            val id = engine.id.trim()
            val name = engine.name.trim()
            val url = engine.url.trim()
            if (id.isBlank() || name.isBlank() || !url.startsWith("http", ignoreCase = true)) {
                null
            } else {
                val fallbackHideCss = engine.hideCss?.trim()
                    ?: defaultSearchEngines.firstOrNull { it.id == id }?.hideCss
                SearchEngine(
                    id = id,
                    name = name,
                    url = url,
                    hideCss = fallbackHideCss
                )
            }
        }.distinctBy { it.id }
    }
}

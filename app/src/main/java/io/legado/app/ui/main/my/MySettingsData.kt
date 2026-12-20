package io.legado.app.ui.main.my

import android.app.Activity
import android.content.Context
import android.content.res.XmlResourceParser
import androidx.appcompat.app.AppCompatActivity
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.service.WebService
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.about.ReadRecordStatsActivity
import io.legado.app.ui.autoTask.AutoTaskActivity
import io.legado.app.ui.book.bookmark.AllBookmarkActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.book.toc.rule.TxtTocRuleActivity
import io.legado.app.ui.config.BubbleManageActivity
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.config.CoverCollectionManageActivity
import io.legado.app.ui.config.DecorationActivityTarget
import io.legado.app.ui.config.DecorationSearchEntry
import io.legado.app.ui.config.DecorationSearchRegistry
import io.legado.app.ui.config.DecorationTarget
import io.legado.app.ui.config.EpubLoadingTemplateManageActivity
import io.legado.app.ui.config.NavigationBarManageActivity
import io.legado.app.ui.config.ReaderTemplateManageActivity
import io.legado.app.ui.config.RelaySettingsActivity
import io.legado.app.ui.config.ThemeManageActivity
import io.legado.app.ui.config.TopBarManageActivity
import io.legado.app.ui.config.WebServiceSettingsActivity
import io.legado.app.ui.config.WebServiceSettingsLogic
import io.legado.app.ui.dict.rule.DictRuleActivity
import io.legado.app.ui.highlight.HighlightRuleActivity
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.ui.rss.source.manage.RssSourceActivity
import io.legado.app.ui.scene.SceneBookmarkActivity
import io.legado.app.ui.source.recycle.RecycleBinActivity
import io.legado.app.ui.widget.compose.ComposeActionListDialog
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import org.xmlpull.v1.XmlPullParser

/**
 * 我的页设置数据构建 + 行点击路由 + 主题模式/Web 服务交互。
 *
 * 供 MyFragment 与 SettingsSearchActivity 两宿主共用，防止行为漂移（header-search-unify AD-03/AD-05）。
 * 逻辑平迁自 MyFragment 原私有方法，仅将接收者由 Fragment 替换为 Context/Activity：
 * - getString() → context.getString()
 * - view?.post  → window?.decorView?.post
 * - showDialogFragment 走 AppCompatActivity 扩展（io.legado.app.utils）
 * - "exit" 行由 activity?.finish()（退出宿主 Activity）改为 finish()（退出搜索页自身）
 */

// ===================== 数据构建（纯函数） =====================

internal fun buildSettingsSections(context: Context): List<MySettingsSectionModel> {
    fun actionRow(
        key: String,
        titleRes: Int,
        summaryRes: Int?,
        danger: Boolean = false
    ): MySettingsRowModel {
        return MySettingsRowModel(
            key = key,
            title = context.getString(titleRes),
            summary = summaryRes?.let(context::getString),
            danger = danger
        )
    }

    return listOf(
        MySettingsSectionModel(
            title = context.getString(R.string.config_category_content),
            rows = listOf(
                actionRow("bookSourceManage", R.string.book_source_manage, R.string.book_source_manage_desc),
                actionRow("rssSourceManage", R.string.rss_source_manage, R.string.rss_source_manage_summary),
                // TV 版 V1（Phase 4.2）：手机端频道编排与推送入口
                actionRow("tvChannelManage", R.string.tv_channel_manage, R.string.tv_channel_manage_desc),
                actionRow("txtTocRuleManage", R.string.txt_toc_rule, R.string.config_txt_toc_rule),
                actionRow("replaceManage", R.string.replace_purify, R.string.replace_purify_desc),
                actionRow("dictRuleManage", R.string.dict_rule, R.string.config_dict_rule),
                actionRow("highlightRule", R.string.highlight_rule_manage, R.string.highlight_rule_manage_desc)
            )
        ),
        MySettingsSectionModel(
            title = context.getString(R.string.config_category_appearance),
            rows = listOf(
                actionRow(
                    "decorationCenter",
                    R.string.decoration_center,
                    R.string.decoration_center_summary
                )
            )
        ),
        MySettingsSectionModel(
            title = context.getString(R.string.config_category_sync),
            rows = listOf(
                actionRow("web_dav_setting", R.string.backup_restore, R.string.web_dav_set_import_old),
                actionRow(
                    "publicWebRelay",
                    R.string.public_web_relay,
                    R.string.public_web_relay_summary
                ),
                MySettingsRowModel(
                    key = PreferKey.webService,
                    title = context.getString(R.string.web_service),
                    summary = context.getString(R.string.web_service_desc),
                    kind = MySettingsRowKind.WebService
                )
            )
        ),
        MySettingsSectionModel(
            title = context.getString(R.string.config_category_tools),
            rows = listOf(
                actionRow("ai_setting", R.string.ai_setting, R.string.ai_setting_summary),
                actionRow("autoTask", R.string.auto_task_manage, R.string.auto_task_manage_desc),
                // video-player-dual-layout R11：视频播放器全局设置入口（布局模式/播放器类型/缓存等中心化配置）
                actionRow("videoPlayerSetting", R.string.video_setting, R.string.video_setting_summary),
                // bugfix-0908 T3：书架媒体页与书架页视频书点击（播放队列注入）功能重复，入口与页面删除
                actionRow("bookmark", R.string.bookmark, R.string.all_bookmark),
                // W8 9.4（REQ-32）：名场面书签库入口（防死页面：页面 + 本入口 + handleSettingsRowClick 三处齐备才算完成）
                actionRow("sceneBookmark", R.string.scene_bookmark_library, R.string.scene_bookmark_summary),
                actionRow("readRecord", R.string.read_record, R.string.read_record_summary),
                actionRow("setting", R.string.other_setting, R.string.other_setting_s),
                // U05（B2-1）：精准管理由独立分区并入工具末位，避免「分区名 = 唯一行名」的重复
                actionRow("preciseManage", R.string.precise_manage, R.string.precise_manage_summary)
            )
        ),
        MySettingsSectionModel(
            title = context.getString(R.string.config_category_about),
            rows = listOf(
                // 2026-12-14 用户裁定：行标题改回「关于」，不再拼接产品名（原 U05 的做法被撤销）
                MySettingsRowModel(
                    key = "about",
                    title = context.getString(R.string.about),
                    summary = null
                ),
                actionRow("exit", R.string.exit, null)
            )
        )
    )
}

internal fun buildSettingsSubSearchItems(context: Context): List<MySettingsSubSearchItem> {
    // decoration-center-20261204 5.2：装扮相关搜索项唯一来源为 DecorationSearchRegistry，
    // 不再解析 pref_config_theme/cover/welcome（死键与投影键不会出现在结果里）。
    val decorationItems = DecorationSearchRegistry.entries().map { entry ->
        MySettingsSubSearchItem(
            ownerKey = "decorationCenter",
            title = context.getString(entry.titleRes),
            summary = entry.summaryRes?.let(context::getString).orEmpty(),
            key = entry.key,
            ownerConfigTag = ConfigTag.DECORATION_CENTER,
            anchor = entry.anchor
        )
    }
    return decorationItems + listOf(
        Triple("web_dav_setting", R.xml.pref_config_backup, ConfigTag.BACKUP_CONFIG),
        Triple("ai_setting", R.xml.pref_config_ai, ConfigTag.AI_CONFIG),
        Triple("setting", R.xml.pref_config_other, ConfigTag.OTHER_CONFIG)
    ).flatMap { (ownerKey, xmlRes, ownerConfigTag) ->
        buildPreferenceXmlSearchItems(context, ownerKey, xmlRes, ownerConfigTag)
    } + listOf(
        // video-player-dual-layout R11：视频播放器全局设置页搜索条目
        // （key 为 video_config 独立文件键名，仅作搜索跳转锚点；ownerConfigTag=VIDEO_PLAYER）
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.video_layout_mode),
            summary = context.getString(R.string.video_layout_mode_summary),
            key = "layoutMode",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        ),
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.player_type),
            summary = "",
            key = "playerType",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        ),
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.auto_play),
            summary = "",
            key = "autoPlay",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        ),
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.cache_play),
            summary = "",
            // C6 审计修复（2026-09-22）：原 key = "cachePlay" 指向已 @Deprecated 的 VideoPlay.cachePlay
            // （getter 恒 false、setter 仅写死键），实际生效开关是 VideoPlay.videoCache（videoPrefs "videoCache"）
            // ⇒ 搜索索引键与生效键对齐，避免命中后跳到的开关与索引项不是同一个。
            key = "videoCache",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        ),
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.video_cache_size),
            summary = "",
            key = "videoCacheSize",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        ),
        MySettingsSubSearchItem(
            ownerKey = "videoPlayerSetting",
            title = context.getString(R.string.player_buffer_strategy),
            summary = "",
            key = "playerBufferStrategy",
            ownerConfigTag = ConfigTag.VIDEO_PLAYER
        )
    ) + buildPreciseManageSearchItems(context)
}

/**
 * 精准管理整页可搜索（AD-05）：
 * 该页内容为 Compose 专属（无 preference XML），若不在此登记，全局搜索将完全搜不到
 * （原始缺陷：搜索「回收站」命中 0 条）。9 项与 PreciseManageScreen 的行一一对应。
 */
private fun buildPreciseManageSearchItems(context: Context): List<MySettingsSubSearchItem> {
    fun item(key: String, titleRes: Int, summaryRes: Int?): MySettingsSubSearchItem {
        return MySettingsSubSearchItem(
            ownerKey = "preciseManage",
            title = context.getString(titleRes),
            summary = summaryRes?.let(context::getString).orEmpty(),
            key = key,
            ownerConfigTag = ConfigTag.PRECISE_MANAGE
        )
    }
    return listOf(
        item("urlRecord", R.string.url_record, R.string.url_record_summary),
        item("storageManage", R.string.storage_manage, R.string.storage_manage_summary),
        item("cacheManage", R.string.cache_manage_title, R.string.cache_manage_summary),
        item("downloadManage", R.string.download_manage, R.string.download_manage_summary),
        item("fileManage", R.string.file_manage, R.string.file_manage_summary),
        item("logManage", R.string.log_manage, null),
        item(
            "debugBall",
            R.string.debug_log_floating_ball,
            R.string.debug_log_floating_ball_s
        ),
        item("recycleBin", R.string.recycle_bin, R.string.recycle_bin_summary),
        item("debugTools", R.string.debug_tools, R.string.debug_tools_desc)
    )
}

private fun buildPreferenceXmlSearchItems(
    context: Context,
    ownerKey: String,
    xmlRes: Int,
    ownerConfigTag: String
): List<MySettingsSubSearchItem> {
    val items = ArrayList<MySettingsSubSearchItem>()
    val parser: XmlResourceParser = context.resources.getXml(xmlRes)
    try {
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                val title = collectPreferenceAttr(context, parser, "title").orEmpty()
                val key = collectPreferenceAttr(context, parser, "key").orEmpty()
                if (title.isNotBlank() && key.isNotBlank()) {
                    items.add(
                        MySettingsSubSearchItem(
                            ownerKey = ownerKey,
                            title = title,
                            summary = collectPreferenceAttr(context, parser, "summary").orEmpty(),
                            key = key.removePrefix("search_jump_"),
                            ownerConfigTag = ownerConfigTag
                        )
                    )
                }
            }
            eventType = parser.next()
        }
    } finally {
        parser.close()
    }
    return items
}

private fun collectPreferenceAttr(
    context: Context,
    parser: XmlResourceParser,
    attrName: String
): String? {
    val namespace = "http://schemas.android.com/apk/res/android"
    val attrValue = parser.getAttributeValue(namespace, attrName)?.trim().orEmpty()
    if (attrValue.isBlank()) return null
    val attrRes = parser.getAttributeResourceValue(namespace, attrName, 0)
    return if (attrRes != 0) {
        runCatching {
            context.getString(attrRes)
        }.getOrNull()?.trim().orEmpty().takeIf { it.isNotBlank() }
    } else {
        attrValue.removePrefix("@").takeIf { it.isNotBlank() }
    }
}

/** Web 服务当前 UI 状态（WebService.isRun + 地址/描述） */
internal fun Context.webServiceUiState(): MyWebServiceUiState {
    return MyWebServiceUiState(
        checked = WebService.isRun,
        // 一期 §6：措辞与设置页共用一处（原实现在「运行中但地址未就绪」时会渲染成空行）
        summary = WebServiceSettingsLogic.serviceSummaryText(
            serviceRunning = WebService.isRun,
            hostAddress = WebService.hostAddress,
            stoppedText = getString(R.string.web_service_desc),
            pendingText = getString(R.string.web_address_pending)
        )
    )
}

// ===================== 行点击路由（Activity 扩展） =====================

internal fun Activity.handleSettingsRowClick(key: String, searchTarget: MySettingsSubSearchItem?) {
    if (searchTarget != null) {
        // decoration-center-20261204 5.2：先查装扮注册表；命中即按其 target 精确落点
        DecorationSearchRegistry.findByKey(searchTarget.key)?.let { entry ->
            openDecorationTarget(entry)
            return
        }
        // AD-05：精准管理下的「回收站」子项直达回收站页面（其余子项打开精准管理页）
        if (searchTarget.ownerConfigTag == ConfigTag.PRECISE_MANAGE && searchTarget.key == "recycleBin") {
            startActivity<RecycleBinActivity>()
            return
        }
        startActivity<ConfigActivity> {
            putExtra("configTag", searchTarget.ownerConfigTag)
            putExtra("targetKey", searchTarget.key)
        }
        return
    }
    when (key) {
        "bookSourceManage" -> startActivity<BookSourceActivity>()
        "rssSourceManage" -> startActivity<RssSourceActivity>()
        "tvChannelManage" -> startActivity<io.legado.app.ui.feature.tvchannel.TvChannelActivity>()
        "replaceManage" -> startActivity<ReplaceRuleActivity>()
        "dictRuleManage" -> startActivity<DictRuleActivity>()
        "txtTocRuleManage" -> startActivity<TxtTocRuleActivity>()
        "bookmark" -> startActivity<AllBookmarkActivity>()
        // W8 9.4（REQ-32）：名场面书签库（全量视图，无 extra）
        "sceneBookmark" -> startActivity<SceneBookmarkActivity>()
        "autoTask" -> startActivity<AutoTaskActivity>()
        "preciseManage" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.PRECISE_MANAGE)
        }
        "setting" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.OTHER_CONFIG)
        }

        "web_dav_setting" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.BACKUP_CONFIG)
        }

        "publicWebRelay" -> startActivity<RelaySettingsActivity>()

        // decoration-center-20261204 4.1：我的页唯一外观入口
        "decorationCenter" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.DECORATION_CENTER)
        }

        "ai_setting" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.AI_CONFIG)
        }

        // video-player-dual-layout R11：视频播放器全局设置页路由
        "videoPlayerSetting" -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.VIDEO_PLAYER)
        }

        // W3.5 孤儿治理：fileManage 死分支删除（我的页无该入口行，FileManageActivity 活入口在精准管理/AI 设置页）

        // 我的-阅读记录入口默认进入阅读统计；记录列表降为三级页，由统计页右上角「阅读记录」菜单进入
        "readRecord" -> startActivity<ReadRecordStatsActivity>()
        // 兼容别名：旧搜索/深链 key 同样落入统计页
        "readStats" -> startActivity<ReadRecordStatsActivity>()
        // bugfix-0908 T3：featureBooks 分支删除（书架媒体入口移除）
        "highlightRule" -> startActivity<HighlightRuleActivity>()
        "about" -> startActivity<AboutActivity>()
        "exit" -> finish()
    }
}

/** 按注册表落点打开（Hub / 外观细节 / 原子管理页）。 */
private fun Activity.openDecorationTarget(entry: DecorationSearchEntry) {
    when (val target = entry.target) {
        DecorationTarget.Hub -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.DECORATION_CENTER)
            putExtra(ConfigActivity.EXTRA_DECORATION_ANCHOR, entry.anchor)
        }

        DecorationTarget.Appearance -> startActivity<ConfigActivity> {
            putExtra("configTag", ConfigTag.DECORATION_APPEARANCE)
            putExtra(ConfigActivity.EXTRA_DECORATION_ANCHOR, entry.anchor)
            putExtra(ConfigActivity.EXTRA_DECORATION_TARGET_KEY, entry.key)
        }

        is DecorationTarget.Activity -> when (target.activity) {
            DecorationActivityTarget.THEME_MANAGE -> startActivity<ThemeManageActivity>()
            DecorationActivityTarget.TOP_BAR -> startActivity<TopBarManageActivity>()
            DecorationActivityTarget.NAV_BAR -> startActivity<NavigationBarManageActivity>()
            DecorationActivityTarget.COVER -> startActivity<CoverCollectionManageActivity>()
            DecorationActivityTarget.FOLDER_COVER -> startActivity<CoverCollectionManageActivity> {
                putExtra(CoverCollectionManageActivity.EXTRA_COVER_TAB, CoverCollectionManageActivity.COVER_TAB_FOLDER)
            }
            DecorationActivityTarget.BUBBLE -> startActivity<BubbleManageActivity>()
            DecorationActivityTarget.READER_TEMPLATE -> startActivity<ReaderTemplateManageActivity>()
            DecorationActivityTarget.EPUB_LOADING ->
                startActivity<EpubLoadingTemplateManageActivity>()
            DecorationActivityTarget.WELCOME -> startActivity<ConfigActivity> {
                putExtra("configTag", ConfigTag.WELCOME_CONFIG)
                putExtra("targetKey", entry.key)
            }
        }
    }
}

// ===================== 主题模式（AppCompatActivity 扩展） =====================

// ===================== Web 服务（AppCompatActivity 扩展） =====================

internal fun AppCompatActivity.setWebServiceEnabled(
    enabled: Boolean,
    onStateChanged: (MyWebServiceUiState) -> Unit
) {
    putPrefBoolean(PreferKey.webService, enabled)
    if (enabled) {
        WebService.start(this)
    } else {
        WebService.stop(this)
    }
    onStateChanged(webServiceUiState())
}

internal fun AppCompatActivity.handleWebServiceClick(onStateChanged: (MyWebServiceUiState) -> Unit) {
    if (WebService.isRun) {
        showWebServiceOptions()
    } else {
        setWebServiceEnabled(true, onStateChanged)
    }
}

fun AppCompatActivity.showWebServiceOptions() {
    val url = WebService.hostAddress.takeIf { WebService.isRun } ?: return
    showDialogFragment(
        ComposeActionListDialog.create(
            title = getString(R.string.web_service),
            // 一期 §6.6：保留复制/打开两个快捷动作，并补「设置」入口 —— 否则新页只能从「其他设置」绕进去
            labels = listOf(
                getString(R.string.copy_text),
                getString(R.string.open_in_browser),
                getString(R.string.web_service_settings_title)
            ),
            descriptions = listOf(
                url,
                url,
                getString(R.string.web_service_settings_entry_summary)
            ),
            negativeText = getString(R.string.cancel),
            onSelected = { index ->
                when (index) {
                    0 -> sendToClip(url)
                    1 -> openUrl(url)
                    2 -> startActivity<WebServiceSettingsActivity>()
                }
            }
        )
    )
}
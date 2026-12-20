package io.legado.app.ui.config

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.core.view.postDelayed
import androidx.fragment.app.activityViewModels
import com.jeremyliao.liveeventbus.LiveEventBus
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.AppFreezeMonitor
import io.legado.app.help.DispatchersMonitor
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.EpubLoadingTemplateManager
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.help.storage.StorageAccess
import io.legado.app.model.CheckRssSource
import io.legado.app.model.CheckSource
import io.legado.app.model.ImageProvider
import io.legado.app.receiver.SharedReceiverActivity
import io.legado.app.ui.book.read.config.ContentSelectMenuConfigDialog
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingChoiceOption
import io.legado.app.ui.config.compose.SettingChoiceSpec
import io.legado.app.ui.config.compose.SettingItemSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
import io.legado.app.ui.config.notification.NotificationSettingsActivity
import io.legado.app.ui.debug.DebugToolsActivity
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeNumberPickerDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.LogUtils
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefString
import io.legado.app.utils.removePref
import io.legado.app.utils.restart
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

/**
 * 其它设置
 * L-E3 S2 → E3 7.11al 升级：内容区 Compose 化（ComposeSettingFragment，对齐 Archive）。
 * 保留主项目增强：showDiscovery/showRss、updateToVariant、searchThreadCount/updateCacheThreadCount/
 * rssParseConcurrency/imageLoadConcurrency、debugLogFloatingBall、debug_tools 调试工具入口、
 * 老用户线程数迁移一次性提示（migratedThreadCountJustDone）。
 * 注意：legacy 单线程数 threadCount 已迁移为搜索/更新缓存分离配置，不再展示。
 */
class OtherConfigFragment : ComposeSettingFragment() {

    private val viewModel by activityViewModels<ConfigViewModel>()
    private val packageManager = appCtx.packageManager
    private val componentName = ComponentName(
        appCtx,
        SharedReceiverActivity::class.java.name
    )
    private val localBookTreeSelect = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { treeUri ->
            val uri = treeUri.toString()
            // 选中的目录同时进入「已授权目录」并成为默认保存位置。
            // 旧实现只写 defaultBookTreeUri ⇒ 目录无法复用到多目录浏览（storage-permission-full-access）
            StorageAccess.addSafeDir(uri)
            StorageAccess.setDefaultSaveDir(uri)
            refreshSettings()
        }
    }

    override val titleRes: Int = R.string.other_setting

    override fun onResume() {
        super.onResume()
        val enabled = isProcessTextEnabled()
        if (booleanSetting(PreferKey.processText, true) != enabled) {
            updateBooleanSetting(PreferKey.processText, enabled)
        }
        // 老用户线程数配置迁移后首次进入提示
        if (AppConfig.migratedThreadCountJustDone) {
            AppConfig.migratedThreadCountJustDone = false
            context?.let {
                it.longToastOnUi(R.string.migrated_thread_count_toast)
            }
        }
    }

    override fun buildPageSpec(): SettingPageSpec {
        return SettingPageSpec(
            titleRes = titleRes,
            sections = listOf(
                SettingSectionSpec(
                    items = listOf(
                        choice(
                            key = KEY_LANGUAGE,
                            title = getString(R.string.language),
                            entriesRes = R.array.language,
                            valuesRes = R.array.language_value,
                            defaultValue = "auto"
                        )
                    )
                ),
                SettingSectionSpec(
                    title = getString(R.string.main_activity),
                    items = listOf(
                        switch(
                            key = PreferKey.autoRefresh,
                            title = getString(R.string.pt_auto_refresh),
                            summary = getString(R.string.ps_auto_refresh),
                            defaultValue = false
                        ),
                        switch(
                            key = PreferKey.onlyUpdateRead,
                            title = getString(R.string.only_update_read),
                            summary = getString(R.string.ps_only_update_read),
                            defaultValue = false,
                            visible = booleanSetting(PreferKey.autoRefresh, false)
                        ),
                        switch(
                            key = PreferKey.defaultToRead,
                            title = getString(R.string.pt_default_read),
                            summary = getString(R.string.ps_default_read),
                            defaultValue = false
                        ),
                        switch(
                            key = PreferKey.showDiscovery,
                            title = getString(R.string.show_discovery),
                            defaultValue = true
                        ),
                        switch(
                            key = PreferKey.showRss,
                            title = getString(R.string.show_rss),
                            defaultValue = true
                        ),
                        // 🔴 已移除「悬浮底栏搜索框显隐」开关（PreferKey.floatingBottomBarHideSearch）——
                        // 底栏悬浮搜索按钮已按用户裁决删除（2026-09-27），该开关失去意义。
                        choice(
                            key = PreferKey.defaultHomePage,
                            title = getString(R.string.default_home_page),
                            entriesRes = R.array.default_home_page,
                            valuesRes = R.array.default_home_page_value,
                            defaultValue = "bookshelf"
                        )
                    )
                ),
                // R29.2：通知与提醒（挂现有设置分组内的子页，不新增顶层页）
                SettingSectionSpec(
                    title = getString(R.string.notification_settings),
                    items = listOf(
                        SettingActionSpec(
                            key = KEY_NOTIFICATION_SETTINGS,
                            title = getString(R.string.notification_settings),
                            summary = getString(R.string.notification_settings_summary),
                            onClick = { startActivity<NotificationSettingsActivity>() }
                        )
                    )
                ),
                SettingSectionSpec(
                    title = getString(R.string.other_setting),
                    items = otherSettingItems()
                )
            )
        )
    }

    override fun onSettingPreferenceChanged(key: String) {
        when (key) {
            PreferKey.threadCount -> {
                postEvent(PreferKey.threadCount, "")
            }

            PreferKey.searchThreadCount -> {
                postEvent(PreferKey.searchThreadCount, "")
                context?.let {
                    it.toastOnUi(R.string.search_thread_count_toast)
                }
            }

            PreferKey.updateCacheThreadCount -> {
                postEvent(PreferKey.updateCacheThreadCount, "")
                context?.let {
                    it.toastOnUi(R.string.update_cache_thread_count_toast)
                }
            }

            PreferKey.epubReadEngine -> {
                postEvent(EventBus.UP_CONFIG, arrayListOf(13))
            }

            PreferKey.recordLog -> {
                AppConfig.recordLog = booleanSetting(PreferKey.recordLog, false)
                LogUtils.upLevel()
                LogUtils.logDeviceInfo()
                // F9/2.18：enableLogger 开关收编 AppLog.syncEventBusLogger 单源（与 App 启动链同源防覆盖）
                AppLog.syncEventBusLogger()
                AppFreezeMonitor.init(appCtx)
                DispatchersMonitor.init()
            }

            PreferKey.processText -> {
                setProcessTextEnable(booleanSetting(PreferKey.processText, true))
            }

            PreferKey.showDiscovery, PreferKey.showRss -> postEvent(EventBus.NOTIFY_MAIN, true)

            KEY_LANGUAGE -> view?.postDelayed(1000) {
                appCtx.restart()
            }

            PreferKey.highBrush -> {
                // AppConfig 全局监听已同步 useHighRefreshRate；窗口显示模式需重建 Activity 才生效（R-32）
                activity?.recreate()
            }
        }
    }

    private fun otherSettingItems(): List<SettingItemSpec> {
        return listOf(
            intChoice(
                key = PreferKey.fastScrollerTouchTargetDp,
                title = getString(R.string.fast_scroller_touch_target),
                entriesRes = R.array.fast_scroller_touch_target_entries,
                valuesRes = R.array.fast_scroller_touch_target_values,
                defaultValue = AppConfig.DEFAULT_FAST_SCROLLER_TOUCH_TARGET_DP
            ),
            choice(
                key = PreferKey.epubReadEngine,
                title = getString(R.string.epub_read_engine),
                summary = epubReadEngineSummary(),
                entriesRes = R.array.epub_read_engine_entries,
                valuesRes = R.array.epub_read_engine_values,
                defaultValue = AppConfig.EPUB_READ_ENGINE_CORE
            ),
            // R3 首屏加载模板第二入口已按 WS-F/6.6 删除（只保留主题设置处）
            SettingActionSpec(
                key = KEY_LOCAL_PASSWORD,
                title = getString(R.string.set_local_password),
                summary = getString(R.string.set_local_password_summary),
                onClick = ::alertLocalPassword
            ),
            SettingActionSpec(
                key = PreferKey.userAgent,
                title = getString(R.string.user_agent),
                summary = userAgentValue(),
                onClick = ::showUserAgentDialog
            ),
            SettingActionSpec(
                key = PreferKey.customHosts,
                title = getString(R.string.custom_hosts),
                summary = getString(R.string.custom_hosts_summary),
                onClick = ::showCustomHostsDialog
            ),
            // 存储访问分组（全盘权限 + 多目录授权）拆至 StorageAccessSettingsUi，避免单文件超行数上限
            *StorageAccessSettingsUi.items(
                fragment = this,
                onChanged = ::refreshSettings,
                requestPickDir = { hint ->
                    localBookTreeSelect.launch {
                        title = hint
                        mode = HandleFileContract.DIR_SYS
                    }
                }
            ).toTypedArray(),
            SettingActionSpec(
                key = PreferKey.defaultBookTreeUri,
                title = getString(R.string.book_tree_uri_t),
                summary = AppConfig.defaultBookTreeUri ?: getString(R.string.book_tree_uri_s),
                onClick = {
                    localBookTreeSelect.launch {
                        title = getString(R.string.select_book_folder)
                        mode = HandleFileContract.DIR_SYS
                    }
                }
            ),
            numberAction(
                key = PreferKey.sourceEditMaxLine,
                title = getString(R.string.source_edit_text_max_line),
                summary = getString(
                    R.string.source_edit_max_line_summary,
                    AppConfig.sourceEditMaxLine.toString()
                ),
                min = 10,
                max = Int.MAX_VALUE,
                value = AppConfig.sourceEditMaxLine,
                onSelected = { AppConfig.sourceEditMaxLine = it }
            ),
            // 源校验配置已按 WS-F/6.6 从「其它设置」删除（主入口：书源管理页菜单，BookSourceActivity L890）
            // NEW-33：订阅源校验设置入口（此前 CheckRssSource 的配置面全仓零入口 ⇒ 只能跑默认档）
            SettingActionSpec(
                key = PreferKey.checkRssSource,
                title = getString(R.string.check_rss_source_config),
                summary = CheckRssSource.summary,
                onClick = { showDialogFragment<CheckRssSourceConfig>() }
            ),
            // NEW-81：Obsidian 批注导出配置入口。此前 5 个 `obsidian*` 配置键与整条导出链路
            // （exporter/API/Markdown 生成）全仓零 UI、零调用 ⇒ 划线批注导出在设置页无任何路径。
            SettingActionSpec(
                key = PreferKey.obsidianExportMethod,
                title = getString(R.string.obsidian_export_config),
                summary = getString(R.string.obsidian_export_config_summary),
                onClick = { showDialogFragment<ObsidianExportConfig>() }
            ),
            SettingActionSpec(
                key = PreferKey.uploadRule,
                title = getString(R.string.direct_link_upload_rule),
                summary = getString(R.string.direct_link_upload_rule_summary),
                onClick = { showDialogFragment<DirectLinkUploadConfig>() }
            ),
            switch(
                key = PreferKey.cronet,
                title = "Cronet",
                summary = getString(R.string.pref_cronet_summary),
                defaultValue = false
            ),
            switch(
                key = PreferKey.antiAlias,
                title = getString(R.string.anti_alias),
                summary = getString(R.string.pref_anti_alias_summary),
                defaultValue = false
            ),
            switch(
                key = PreferKey.highBrush,
                title = getString(R.string.high_brush_title),
                summary = getString(R.string.high_brush_summary),
                defaultValue = true
            ),
            switch(PreferKey.autoShelf, getString(R.string.auto_shelf_title), getString(R.string.auto_shelf_summary), false),
            numberAction(PreferKey.autoShelfMinutes, getString(R.string.auto_shelf_minutes), AppConfig.autoShelfMinutes.toString(), io.legado.app.help.book.AutoShelfPolicy.MIN_MINUTES, io.legado.app.help.book.AutoShelfPolicy.MAX_MINUTES, AppConfig.autoShelfMinutes) { AppConfig.autoShelfMinutes = it },
            numberAction(
                key = PreferKey.bitmapCacheSize,
                title = getString(R.string.bitmap_cache_size),
                summary = getString(R.string.bitmap_cache_size_summary, AppConfig.bitmapCacheSize.toString()),
                min = 1,
                max = 1024,
                value = AppConfig.bitmapCacheSize,
                onSelected = {
                    AppConfig.bitmapCacheSize = it
                    ImageProvider.bitmapLruCache.resize(ImageProvider.cacheSize)
                }
            ),
            numberAction(
                key = PreferKey.imageRetainNum,
                title = getString(R.string.image_retain_number),
                summary = getString(R.string.image_retain_number_summary, AppConfig.imageRetainNum.toString()),
                min = 0,
                max = 999,
                value = AppConfig.imageRetainNum,
                onSelected = { AppConfig.imageRetainNum = it }
            ),
            numberAction(
                key = PreferKey.preDownloadNum,
                title = getString(R.string.pre_download),
                summary = getString(R.string.pre_download_s, AppConfig.preDownloadNum.toString()),
                min = 0,
                max = 9999,
                value = AppConfig.preDownloadNum,
                onSelected = { AppConfig.preDownloadNum = it }
            ),
            switch(
                key = PreferKey.replaceEnableDefault,
                title = getString(R.string.replace_enable_default_t),
                summary = getString(R.string.replace_enable_default_s),
                defaultValue = true
            ),
            switch(
                key = KEY_MEDIA_BUTTON_ON_EXIT,
                title = getString(R.string.media_button_on_exit_title),
                summary = getString(R.string.media_button_on_exit_summary),
                defaultValue = true
            ),
            switch(
                key = PreferKey.readAloudByMediaButton,
                title = getString(R.string.read_aloud_by_media_button_title),
                summary = getString(R.string.read_aloud_by_media_button_summary),
                defaultValue = false
            ),
            switch(
                key = PreferKey.ignoreAudioFocus,
                title = getString(R.string.ignore_audio_focus_title),
                summary = getString(R.string.ignore_audio_focus_summary),
                defaultValue = false
            ),
            switch(
                key = PreferKey.autoClearExpired,
                title = getString(R.string.auto_clear_expired),
                summary = getString(R.string.auto_clear_expired_summary),
                defaultValue = true
            ),
            switch(
                key = PreferKey.showAddToShelfAlert,
                title = getString(R.string.show_add_to_shelf_alert_title),
                summary = getString(R.string.show_add_to_shelf_alert_summary),
                defaultValue = true
            ),
            choice(
                key = PreferKey.updateToVariant,
                title = getString(R.string.update_to_variant_title),
                summary = getString(R.string.update_to_variant_summary),
                entriesRes = R.array.default_app_variant,
                valuesRes = R.array.default_app_variant_value,
                defaultValue = "default_version"
            ),
            switch(
                key = KEY_AUTO_UPDATE_VARIANT,
                title = getString(R.string.auto_update),
                summary = getString(R.string.auto_update_summary),
                defaultValue = true
            ),
            switch(
                key = PreferKey.showMangaUi,
                title = getString(R.string.show_manga_ui),
                defaultValue = true
            ),
            // W5 6.3 / REQ-22：音量键翻页开关（与 showMangaUi 同族同形，XML 处同步登记供设置搜索收录）
            switch(
                key = PreferKey.mangaVolumeKeyPage,
                title = getString(R.string.manga_volume_key_page),
                summary = getString(R.string.manga_volume_key_page_summary),
                defaultValue = true
            ),
            // M-01：漫画缺图/缺章跨源补齐（XML 处同步登记供设置搜索收录）
            switch(
                key = PreferKey.mangaMultiSourceFill,
                title = getString(R.string.manga_multi_source_fill),
                summary = getString(R.string.manga_multi_source_fill_summary),
                defaultValue = true
            ),
            // T0-04：登录头严格作用域（XML 处同步登记供设置搜索收录）
            switch(
                key = PreferKey.loginHeaderScopeStrict,
                title = getString(R.string.login_header_scope_strict),
                summary = getString(R.string.login_header_scope_strict_summary),
                defaultValue = false
            ),
            // W7 8.2 / REQ-30：文章级离线预取（打开文章即把该文章全部图片预下到磁盘缓存；默认关；
            // XML 处同步登记供设置搜索收录——与 W5 音量键开关同族同形）
            switch(
                key = PreferKey.imageArticlePrefetch,
                title = getString(R.string.image_article_prefetch),
                summary = getString(R.string.image_article_prefetch_summary),
                defaultValue = false
            ),
            // 视频播放器全局设置已按 WS-F/6.6 从「其它设置」删除（主入口：「我的」→ 视频设置）
            switch(
                key = PreferKey.autoRefreshMediaToc,
                title = getString(R.string.auto_refresh_media_toc),
                summary = getString(R.string.auto_refresh_media_toc_summary),
                defaultValue = true
            ),
            // Web 服务设置已按 WS-F/6.6 从「其它设置」删除（主入口：「我的」→ Web 服务）
            SettingActionSpec(
                key = PreferKey.shrinkDatabase,
                title = getString(R.string.shrink_database),
                summary = getString(R.string.shrink_database_summary),
                onClick = ::shrinkDatabase
            ),
            // 主项目增强：搜索 / 更新缓存分离线程数（legacy 单线程数已迁移并隐藏）
            numberAction(
                key = PreferKey.searchThreadCount,
                title = getString(R.string.search_thread_count_title),
                summary = getString(R.string.search_thread_count_summary, AppConfig.searchThreadCount.toString()),
                min = 1,
                max = 128,
                value = AppConfig.searchThreadCount,
                onSelected = { AppConfig.searchThreadCount = it }
            ),
            numberAction(
                key = PreferKey.updateCacheThreadCount,
                title = getString(R.string.update_cache_thread_count_title),
                summary = getString(
                    R.string.update_cache_thread_count_summary,
                    AppConfig.updateCacheThreadCount.toString()
                ),
                min = 1,
                max = 256,
                value = AppConfig.updateCacheThreadCount,
                onSelected = { AppConfig.updateCacheThreadCount = it }
            ),
            numberAction(
                key = PreferKey.rssParseConcurrency,
                title = getString(R.string.rss_parse_concurrency),
                summary = getString(R.string.rss_parse_concurrency_summary, AppConfig.rssParseConcurrency.toString()),
                min = 1,
                max = 20,
                value = AppConfig.rssParseConcurrency,
                onSelected = { AppConfig.rssParseConcurrency = it }
            ),
            numberAction(
                key = PreferKey.imageLoadConcurrency,
                title = getString(R.string.image_load_concurrency),
                summary = getString(
                    R.string.image_load_concurrency_summary,
                    AppConfig.imageLoadConcurrency.toString()
                ),
                min = 1,
                max = 20,
                value = AppConfig.imageLoadConcurrency,
                onSelected = { AppConfig.imageLoadConcurrency = it }
            ),
            // §9.5.6 高亮规则匹配性能治理：整章匹配总预算（超限降级，防低端机翻页卡顿）
            numberAction(
                key = PreferKey.highlightMatchBudgetMs,
                title = getString(R.string.highlight_match_budget),
                summary = getString(
                    R.string.highlight_match_budget_summary,
                    AppConfig.highlightMatchBudgetMs.toString()
                ),
                min = 50,
                max = 5000,
                value = AppConfig.highlightMatchBudgetMs,
                onSelected = { AppConfig.highlightMatchBudgetMs = it }
            ),
            switch(
                key = PreferKey.processText,
                title = getString(R.string.add_to_text_context_menu_t),
                summary = getString(R.string.add_to_text_context_menu_s),
                defaultValue = true
            ),
            switch(
                key = PreferKey.recordLog,
                title = getString(R.string.record_log),
                summary = getString(R.string.record_debug_log),
                defaultValue = false
            ),
            // 调试日志悬浮球 / 回收站 / 调试工具已按 AD-12/6.2 迁入「精准管理 → 日志与诊断」
            switch(
                key = PreferKey.recordHeapDump,
                title = getString(R.string.record_heap_dump_t),
                summary = getString(R.string.record_heap_dump_s),
                defaultValue = false
            )
        )
    }

    private fun switch(
        key: String,
        title: String,
        summary: String? = null,
        defaultValue: Boolean,
        visible: Boolean = true
    ): SettingSwitchSpec {
        return SettingSwitchSpec(
            key = key,
            title = title,
            summary = summary,
            checked = booleanSetting(key, defaultValue),
            visible = visible,
            onCheckedChange = { updateBooleanSetting(key, it) }
        )
    }

    private fun choice(
        key: String,
        title: String,
        entriesRes: Int,
        valuesRes: Int,
        defaultValue: String,
        summary: String? = null
    ): SettingChoiceSpec {
        val options = choiceOptions(entriesRes, valuesRes)
        val selectedValue = stringSetting(key, defaultValue)
        return SettingChoiceSpec(
            key = key,
            title = title,
            summary = summary ?: choiceLabel(options, selectedValue),
            options = options,
            selectedValue = selectedValue,
            onSelected = { updateStringSetting(key, it) }
        )
    }

    private fun intChoice(
        key: String,
        title: String,
        entriesRes: Int,
        valuesRes: Int,
        defaultValue: Int,
        summary: String? = null
    ): SettingChoiceSpec {
        val options = choiceOptions(entriesRes, valuesRes)
        val selectedValue = intSetting(key, defaultValue).toString()
        return SettingChoiceSpec(
            key = key,
            title = title,
            summary = summary ?: choiceLabel(options, selectedValue),
            options = options,
            selectedValue = selectedValue,
            onSelected = { updateIntSetting(key, it.toIntOrNull() ?: defaultValue) }
        )
    }

    private fun choiceOptions(
        entriesRes: Int,
        valuesRes: Int
    ): List<SettingChoiceOption> {
        val entries = resources.getStringArray(entriesRes)
        val values = resources.getStringArray(valuesRes)
        return values.mapIndexed { index, value ->
            SettingChoiceOption(
                value = value,
                label = entries.getOrElse(index) { value }
            )
        }
    }

    private fun choiceLabel(
        options: List<SettingChoiceOption>,
        selectedValue: String
    ): String {
        return options.firstOrNull { it.value == selectedValue }
            ?.label
            ?.toString()
            ?: selectedValue
    }

    private fun numberAction(
        key: String,
        title: String,
        summary: String,
        min: Int,
        max: Int,
        value: Int,
        onSelected: (Int) -> Unit
    ): SettingActionSpec {
        return SettingActionSpec(
            key = key,
            title = title,
            summary = summary,
            onClick = {
                showComposeNumberPickerDialog(
                    title = title,
                    value = value,
                    minValue = min,
                    maxValue = max,
                    onValue = onSelected
                )
            }
        )
    }

    private fun epubReadEngineSummary(): String {
        val current = when (AppConfig.epubReadEngine) {
            AppConfig.EPUB_READ_ENGINE_TEXT -> getString(R.string.epub_read_engine_text)
            else -> getString(R.string.epub_read_engine_core)
        }
        return "${getString(R.string.epub_read_engine_summary)}\n$current"
    }

    private fun showUserAgentDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.user_agent),
            hint = getString(R.string.user_agent),
            initialValue = userAgentValue(),
            onPositive = { userAgent ->
                if (userAgent.isNullOrBlank()) {
                    removePref(PreferKey.userAgent)
                } else {
                    putPrefString(PreferKey.userAgent, userAgent)
                }
            }
        )
    }

    private fun userAgentValue(): String {
        return stringSetting(PreferKey.userAgent, "")
            .ifBlank { DEFAULT_USER_AGENT }
    }

    private fun showCustomHostsDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.custom_hosts),
            hint = getString(R.string.json_format),
            initialValue = AppConfig.customHosts.orEmpty(),
            minLines = 8,
            maxLines = 14,
            onPositive = { customHosts ->
                if (customHosts.isJsonObject()) {
                    putPrefString(PreferKey.customHosts, customHosts)
                } else {
                    removePref(PreferKey.customHosts)
                }
            }
        )
    }

    // F6/4.7：清除缓存/清除 WebView 数据两入口已删除（与精准管理-缓存管理重复，且全量删 cacheDir
    // 无播放中保护；WebView 清理迁移为缓存管理第 4 分项——见 CacheManageViewModel）

    private fun shrinkDatabase() {
        showComposeConfirmDialog(
            title = getString(R.string.sure),
            message = getString(R.string.shrink_database),
            positiveText = getString(android.R.string.ok),
            negativeText = getString(R.string.no),
            onPositive = { viewModel.shrinkDatabase() }
        )
    }

    private fun isProcessTextEnabled(): Boolean {
        return packageManager.getComponentEnabledSetting(componentName) !=
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setProcessTextEnable(enable: Boolean) {
        if (enable) {
            packageManager.setComponentEnabledSetting(
                componentName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        } else {
            packageManager.setComponentEnabledSetting(
                componentName,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    private fun alertLocalPassword() {
        showComposeTextInputDialog(
            title = getString(R.string.set_local_password),
            hint = "password",
            message = getString(R.string.set_local_password_summary),
            onPositive = { LocalConfig.password = it }
        )
    }

    companion object {
        private const val KEY_LANGUAGE = "language"
        private const val KEY_LOCAL_PASSWORD = "localPassword"
        private const val KEY_MEDIA_BUTTON_ON_EXIT = "mediaButtonOnExit"
        private const val KEY_NOTIFICATION_SETTINGS = "notificationSettings"
        private const val KEY_AUTO_UPDATE_VARIANT = "autoUpdateVariant"

        private val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" +
                BuildConfig.Cronet_Main_Version +
                " Safari/537.36"
    }
}

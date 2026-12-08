package io.legado.app.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.sr.SrCapabilityDetector
import io.legado.app.help.exoplayer.sr.SrFallbackReason
import io.legado.app.help.exoplayer.sr.SrSessionRegistry
import io.legado.app.help.exoplayer.sr.SrTier
import io.legado.app.model.VideoPlay
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.theme.UiStyleSpacing
import io.legado.app.ui.theme.UiStyleStore
import io.legado.app.ui.widget.components.SettingsCard
import io.legado.app.ui.widget.components.SettingsClickRow
import io.legado.app.ui.widget.components.SettingsToggleRow
import io.legado.app.ui.widget.components.SingleChoiceDialog
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import kotlin.math.roundToInt

/**
 * R3 阶段5：视频设置面板（Compose 化内容，task 12.4B L-D9 视频设置弹框改造）
 *
 * 由 [VideoSettingsPanel]（BottomSheetDialogFragment 壳）通过 ComposeView 承载。
 * 100% 保留旧 View 面板全部功能：播放控制 / 播放信息 / 功能菜单 / 调试日志 / 播放设置 / 播放器优化。
 * 仅依赖 [VideoPlay] 全局配置与外部回调，无 View 依赖。
 *
 * video-player-ux-fixes P3：取色同源治理（color.md 门禁）——MaterialTheme.colorScheme.* 全部替换
 * 为 rememberAppDialogStyle()（themeUiPalette 同源），Dialog 壳/BottomSheet 壳双入口视觉统一。
 * [showDragHandle]：拖拽手柄为 BottomSheet 专属视觉，Dialog 壳（SettingsDialog）传 false 隐藏。
 *
 * video-player-dual-layout AD-04（设置中心化分工）：
 * - [PanelHost.PLAYER_PAGE]（播放页面板）：布局模式即时切换 / 播放控制 / 播放信息 / 功能菜单 / 画质增强即时调节
 * - [PanelHost.GLOBAL]（全局设置页）：布局模式默认值 / 播放设置 / 播放器优化 / 画质增强默认参数
 * 两宿主读写同一 [VideoPlay] 配置源（单源双入口，无事件总线）。
 *
 * 样式统一（2026-09-06 用户反馈：面板与全局子页面风格不一致）：分区由自造裸标题 SectionHeader
 * 迁移为 [SettingsCard] 卡片化分组（AppShapes.Card 18dp + accent 标题，对齐 PreciseManageScreen
 * 规范样板），行间补 palette.divider 分隔线；PanelButton 圆角 AppShapes.Chip(8dp)→AppShapes.Button(12dp)
 * 对齐按钮 token。业务逻辑/回调/双宿主分支/滚动契约（heightIn+verticalScroll）不变。
 */
enum class PanelHost { PLAYER_PAGE, GLOBAL }

@Composable
fun VideoSettingsPanelContent(
    videoUrl: String?,
    description: String?,
    showLogin: Boolean,
    debugLog: String,
    pressSpeedSummary: String,
    // C6 审计修复（2026-09-22）：原 `onDismissRequest: () -> Unit` 形参在函数体内**零引用**
    // （3 个调用方都在传值，形成「传了但收不到」的静默失联）；面板关闭由外层壳
    // （AppDialogFrame / AppModalBottomSheet / Dialog）自行承担 ⇒ 移除该失联形参。
    onSkip: (Long) -> Unit,
    onRatio: () -> Unit,
    onAudioTrack: () -> Unit,
    onCopyUrl: () -> Unit,
    onFloatWindow: () -> Unit,
    onOtherPlayer: () -> Unit,
    onEditSource: () -> Unit,
    onLogin: () -> Unit,
    onLog: () -> Unit,
    onPickPressSpeed: () -> Unit,
    showDragHandle: Boolean = true,
    host: PanelHost = PanelHost.PLAYER_PAGE,
    onLayoutModeSelected: (Int) -> Unit = {},
    /** video-super-resolution B-04：关闭超分后由播放页重建实例；全局页为空实现。 */
    onSrRebuild: () -> Unit = {},
    expand: Boolean = false,
) {
    // 播放设置开关状态（初值读自 VideoPlay，变更即写回）
    var autoPlay by remember { mutableStateOf(VideoPlay.autoPlay) }
    var startFull by remember { mutableStateOf(VideoPlay.startFull) }
    var fullBottomProgress by remember { mutableStateOf(VideoPlay.fullBottomProgressBar) }
    // P-12 12.5：是否显示缓冲灰条（默认 true = 改造前行为）
    var showBufferProgress by remember { mutableStateOf(VideoPlay.videoShowBufferProgress) }
    var muteOnStart by remember { mutableStateOf(VideoPlay.muteOnStart) }
    // P1（2026-11-25）：CENC 有 kid 时的通路偏好（默认 false = 下载解密）
    var cencDrmPreferred by remember { mutableStateOf(AppConfig.cencDrmPreferred) }
    // add-dlna-cast：投屏设置（初值读自 VideoPlay，变更即写回）
    var dlnaCastEnabled by remember { mutableStateOf(VideoPlay.dlnaCastEnabled) }
    var dlnaForceProxy by remember { mutableStateOf(VideoPlay.dlnaForceProxy) }
    var skipTime by remember { mutableStateOf(VideoPlay.videoSkipTime) }
    var cacheSize by remember { mutableStateOf(VideoPlay.videoCacheSize) }
    var cachePlay by remember { mutableStateOf(VideoPlay.videoCache) }
    // AD-46：移动网络也预取（默认开，可在本面板关闭）
    var prefetchOnMobile by remember { mutableStateOf(VideoPlay.prefetchOnMobile) }
    // AD-49：播完立即续播（0=立即；关闭则先提示 3 秒可取消）
    var advanceInstant by remember { mutableStateOf(VideoPlay.advanceCountdownSec <= 0) }
    // P-05（8F.4.7）：自动播放下一集总开关（默认开 = 原行为）
    var autoAdvanceEnabled by remember { mutableStateOf(VideoPlay.autoAdvanceEnabled) }
    var playerType by remember { mutableStateOf(VideoPlay.playerType) }
    var seekSensitivity by remember { mutableStateOf(VideoPlay.seekSensitivity) }
    // video-player-image-enhance A2.2: 画质增强状态（初值读自 VideoPlay，变更即写回+实时预览）
    var enhanceEnabled by remember { mutableStateOf(VideoPlay.enhanceEnabled) }
    var enhanceBrightness by remember { mutableStateOf(VideoPlay.enhanceBrightness) }
    var enhanceContrast by remember { mutableStateOf(VideoPlay.enhanceContrast) }
    var enhanceSaturation by remember { mutableStateOf(VideoPlay.enhanceSaturation) }
    var enhanceColorTemp by remember { mutableStateOf(VideoPlay.enhanceColorTemp) }
    var enhancePreset by remember { mutableStateOf(VideoPlay.enhancePreset) }
    // video-player-image-enhance B 批：锐化/降噪档位（0 关 / 1 轻 / 2 中 / 3 强）
    var enhanceSharpenLevel by remember { mutableStateOf(VideoPlay.enhanceSharpenLevel) }
    var enhanceDenoiseLevel by remember { mutableStateOf(VideoPlay.enhanceDenoiseLevel) }
    // video-super-resolution P1：超分状态（初值读自 VideoPlay，变更即写回+重新决策）
    var srEnabled by remember { mutableStateOf(VideoPlay.videoSrEnabled) }
    var srMode by remember { mutableStateOf(VideoPlay.videoSrMode) }
    var srTarget by remember { mutableStateOf(VideoPlay.videoSrTarget) }
    var srEngine by remember { mutableStateOf(VideoPlay.videoSrEngine) }
    var showSrRisk by remember { mutableStateOf(false) }
    var firstFramePreload by remember { mutableStateOf(VideoPlay.playerFirstFramePreload) }
    var bufferStrategy by remember { mutableStateOf(VideoPlay.playerBufferStrategy) }
    var historyEnabled by remember { mutableStateOf(VideoPlay.playerHistoryEnabled) }
    var errorTip by remember { mutableStateOf(VideoPlay.playerErrorTip) }
    var autoReconnect by remember { mutableStateOf(VideoPlay.playerAutoReconnect) }
    var showDebug by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<PanelSelection?>(null) }
    // video-player-dual-layout：布局模式（初值读自 VideoPlay，双宿主可见）
    var layoutMode by remember { mutableStateOf(VideoPlay.layoutMode) }
    // 取色同源（P3）：与 AppDialogFrame 规范壳共用一套色板
    val style = rememberAppDialogStyle()
    // 样式统一：divider 与卡片标题取色走 setting palette（对齐 PreciseManageScreen 样板）
    val palette = rememberAppSettingPalette()
    // CT-F-02：页面级留白走风格档位（Classic 与改前逐像素一致）
    val uiStyle = remember { UiStyleStore.read() }

    Column(
        modifier = if (expand) {
            // video-player-dual-layout：全局设置页宿主——填满页面高度（父级提供有界高度）
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = UiStyleSpacing.page(uiStyle))
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = UiStyleSpacing.page(uiStyle))
        }
    ) {
        // 拖拽手柄（BottomSheet 专属，Dialog 壳隐藏）
        if (showDragHandle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .background(
                            color = style.stroke,
                            shape = AppShapes.Tiny
                        )
                )
            }
        }

        // ====== 布局模式（video-player-dual-layout，双宿主可见：全局=默认值，播放页=即时切换） ======
        SettingsCard(title = stringResource(R.string.video_layout_mode)) {
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.video_layout_mode),
                value = if (layoutMode == 1) {
                    stringResource(R.string.video_layout_mode_traditional)
                } else {
                    stringResource(R.string.video_layout_mode_immersive)
                },
                onClick = { selection = PanelSelection.LayoutMode }
            )
        }

        if (host == PanelHost.PLAYER_PAGE) {
        // ====== 播放控制 ======
        SettingsCard(title = stringResource(R.string.video_play_control)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PanelButton("←30s") { onSkip(-30000) }
                PanelButton("←10s") { onSkip(-10000) }
                PanelButton("10s→") { onSkip(10000) }
                PanelButton("30s→") { onSkip(30000) }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PanelButton(stringResource(R.string.video_ratio)) { onRatio() }
                PanelButton(stringResource(R.string.video_audio_track)) { onAudioTrack() }
            }
        }

        // ====== 播放信息 ======
        SettingsCard(title = stringResource(R.string.video_play_info)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiStyleSpacing.page(uiStyle), vertical = UiStyleSpacing.entry(uiStyle)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.video_play_url_format, videoUrl ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = style.secondaryText,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                PanelButton(stringResource(R.string.copy_text)) { onCopyUrl() }
            }
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = style.secondaryText,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                )
            }
        }

        // ====== 功能 ======
        SettingsCard(title = stringResource(R.string.video_function)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PanelButton(stringResource(R.string.float_window)) { onFloatWindow() }
                PanelButton(stringResource(R.string.open_other_video_player)) { onOtherPlayer() }
                PanelButton(stringResource(R.string.edit_source)) { onEditSource() }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showLogin) {
                    PanelButton(stringResource(R.string.login)) { onLogin() }
                }
                PanelButton(stringResource(R.string.log)) { onLog() }
                PanelButton(stringResource(R.string.debug)) { showDebug = !showDebug }
            }
            if (showDebug) {
                Text(
                    text = debugLog,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = style.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                        .background(
                            color = style.fieldSurface,
                            shape = AppShapes.Chip
                        )
                        .padding(8.dp)
                )
            }
        }
        } // end PLAYER_PAGE sections

        if (host == PanelHost.GLOBAL) {
        // ====== 投屏（add-dlna-cast REQ-12）======
        SettingsCard(title = stringResource(R.string.dlna_settings_group)) {
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.dlna_settings_enabled),
                subtitle = stringResource(R.string.dlna_settings_enabled_summary),
                checked = dlnaCastEnabled,
                onCheckedChange = {
                    dlnaCastEnabled = it
                    VideoPlay.dlnaCastEnabled = it
                }
            )
            RowDivider(palette.divider)
            // 「强制走代理」只在启用投屏时有意义
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.dlna_settings_force_proxy),
                subtitle = stringResource(R.string.dlna_settings_force_proxy_summary),
                checked = dlnaForceProxy,
                enabled = dlnaCastEnabled,
                onCheckedChange = {
                    dlnaForceProxy = it
                    VideoPlay.dlnaForceProxy = it
                }
            )
        }
        // ====== 播放设置 ======
        SettingsCard(title = stringResource(R.string.video_play_setting)) {
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.auto_play),
                checked = autoPlay,
                onCheckedChange = {
                    autoPlay = it
                    VideoPlay.autoPlay = it
                }
            )
            if (autoPlay) {
                SettingsToggleRow(
                    icon = null,
                    title = stringResource(R.string.start_full),
                    checked = startFull,
                    onCheckedChange = {
                        startFull = it
                        VideoPlay.startFull = it
                    }
                )
            }
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.full_bottom_progress),
                checked = fullBottomProgress,
                onCheckedChange = {
                    fullBottomProgress = it
                    VideoPlay.fullBottomProgressBar = it
                }
            )
            RowDivider(palette.divider)
            // P-12 12.5：缓冲灰条显示开关（关闭后隐藏底部条并清零灰条，主进度仍可拖动；实时生效）
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.video_show_buffer_progress),
                subtitle = stringResource(R.string.video_show_buffer_progress_summary),
                checked = showBufferProgress,
                onCheckedChange = {
                    showBufferProgress = it
                    VideoPlay.videoShowBufferProgress = it
                }
            )
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.mute_on_start),
                checked = muteOnStart,
                onCheckedChange = {
                    muteOnStart = it
                    VideoPlay.muteOnStart = it
                }
            )
            RowDivider(palette.divider)
            // P1（2026-11-25 真机）：CENC 通路偏好。真机 DRM 会话构建失败会导致「播放失败」，
            // 默认走下载解密；此开关只给确认本机 DRM 正常的用户使用，下次起播生效。
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.video_cenc_drm_preferred),
                subtitle = stringResource(R.string.video_cenc_drm_preferred_summary),
                checked = cencDrmPreferred,
                onCheckedChange = {
                    cencDrmPreferred = it
                    AppConfig.cencDrmPreferred = it
                }
            )
            RowDivider(palette.divider)
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.press_speed),
                value = pressSpeedSummary,
                onClick = onPickPressSpeed
            )
            RowDivider(palette.divider)
            // video-player-ux-fixes P2: 滑动快进灵敏度（5 档，即时生效）
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.seek_sensitivity),
                value = stringResource(R.string.seek_sensitivity_multiplier_format, seekSensitivity / 10f),
                onClick = { selection = PanelSelection.SeekSensitivity }
            )
            RowDivider(palette.divider)
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.video_skip_time),
                value = stringResource(R.string.video_seconds_format, skipTime),
                onClick = { selection = PanelSelection.SkipTime }
            )
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.cache_play),
                checked = cachePlay,
                onCheckedChange = {
                    cachePlay = it
                    VideoPlay.videoCache = it
                }
            )
            RowDivider(palette.divider)
            // AD-46：移动网络也预取（默认开；关闭后移动网络下不再提前缓存）
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.video_prefetch_on_mobile),
                subtitle = stringResource(R.string.video_prefetch_on_mobile_summary),
                checked = prefetchOnMobile,
                onCheckedChange = {
                    prefetchOnMobile = it
                    VideoPlay.prefetchOnMobile = it
                }
            )
            RowDivider(palette.divider)
            // P-05（8F.4.7）：自动播放下一集总开关（默认开；关闭后播完即停）
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.video_auto_advance),
                subtitle = stringResource(R.string.video_auto_advance_summary),
                checked = autoAdvanceEnabled,
                onCheckedChange = {
                    autoAdvanceEnabled = it
                    VideoPlay.autoAdvanceEnabled = it
                }
            )
            if (autoAdvanceEnabled) {
                RowDivider(palette.divider)
                // AD-49：播完立即续播（默认关=3 秒可取消提示）
                SettingsToggleRow(
                    icon = null,
                    title = stringResource(R.string.video_advance_instant),
                    subtitle = stringResource(R.string.video_advance_instant_summary),
                    checked = advanceInstant,
                    onCheckedChange = {
                        advanceInstant = it
                        VideoPlay.advanceCountdownSec = if (it) 0 else 3
                    }
                )
            }
            RowDivider(palette.divider)
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.video_cache_size),
                value = if (cacheSize == 0) {
                    stringResource(R.string.video_cache_size_auto)
                } else {
                    stringResource(R.string.video_cache_size_summary, cacheSize)
                },
                onClick = { selection = PanelSelection.CacheSize }
            )
            RowDivider(palette.divider)
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.player_type),
                value = playerTypeLabel(playerType),
                onClick = { selection = PanelSelection.PlayerType }
            )
        }

        }

        // ====== 画质增强（video-player-image-enhance A2.2，单源双入口：全局=默认参数，播放页=即时调节） ======
        SettingsCard(title = stringResource(R.string.image_enhance)) {
            Text(
                text = stringResource(R.string.image_enhance_note),
                style = MaterialTheme.typography.bodySmall,
                color = style.secondaryText,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)
            )
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.image_enhance_enable),
                checked = enhanceEnabled,
                onCheckedChange = {
                    enhanceEnabled = it
                    VideoPlay.enhanceEnabled = it
                    ImageEnhanceController.applyToRegistered()
                    // AD-01b：立即治理 B 批效果链（守卫返回空链 → setVideoEffects 清空残留，当前播放实例即刻生效）
                    ImageEnhanceController.applyEffectsToPlayer()
                }
            )
            if (enhanceEnabled) {
                EnhanceSliderRow(
                    label = stringResource(R.string.image_enhance_brightness),
                    value = enhanceBrightness / 10f,
                    valueRange = -50f..50f,
                    onCommit = {
                        enhanceBrightness = it
                        VideoPlay.enhanceBrightness = it
                        // AD-02：手动调节即偏离预设，联动「自定义」
                        if (enhancePreset != 3) {
                            enhancePreset = 3
                            VideoPlay.enhancePreset = 3
                        }
                        ImageEnhanceController.applyToRegistered()
                    }
                )
                EnhanceSliderRow(
                    label = stringResource(R.string.image_enhance_contrast),
                    value = enhanceContrast / 10f,
                    valueRange = -50f..50f,
                    onCommit = {
                        enhanceContrast = it
                        VideoPlay.enhanceContrast = it
                        // AD-02：手动调节即偏离预设，联动「自定义」
                        if (enhancePreset != 3) {
                            enhancePreset = 3
                            VideoPlay.enhancePreset = 3
                        }
                        ImageEnhanceController.applyToRegistered()
                    }
                )
                EnhanceSliderRow(
                    label = stringResource(R.string.image_enhance_saturation),
                    value = enhanceSaturation / 10f,
                    valueRange = -100f..100f,
                    onCommit = {
                        enhanceSaturation = it
                        VideoPlay.enhanceSaturation = it
                        // AD-02：手动调节即偏离预设，联动「自定义」
                        if (enhancePreset != 3) {
                            enhancePreset = 3
                            VideoPlay.enhancePreset = 3
                        }
                        ImageEnhanceController.applyToRegistered()
                    }
                )
                EnhanceSliderRow(
                    label = stringResource(R.string.image_enhance_color_temp),
                    value = enhanceColorTemp / 10f,
                    valueRange = -50f..50f,
                    onCommit = {
                        enhanceColorTemp = it
                        VideoPlay.enhanceColorTemp = it
                        // AD-02：手动调节即偏离预设，联动「自定义」
                        if (enhancePreset != 3) {
                            enhancePreset = 3
                            VideoPlay.enhancePreset = 3
                        }
                        ImageEnhanceController.applyToRegistered()
                    }
                )
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.image_enhance_preset),
                    value = presetLabel(enhancePreset),
                    onClick = { selection = PanelSelection.EnhancePreset }
                )
                RowDivider(palette.divider)
                // B 批：锐化/降噪档位（进阶档，media3-effect 效果链）
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.image_enhance_sharpen),
                    value = sharpenLabel(enhanceSharpenLevel),
                    onClick = { selection = PanelSelection.EnhanceSharpen }
                )
                RowDivider(palette.divider)
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.image_enhance_denoise),
                    value = denoiseLabel(enhanceDenoiseLevel),
                    onClick = { selection = PanelSelection.EnhanceDenoise }
                )
            }
        }

        // ====== 视频超分（video-super-resolution P1，实验） ======
        val srContext = androidx.compose.ui.platform.LocalContext.current
        val srState by SrSessionRegistry.state.collectAsState()
        val srShowNew = remember { !VideoPlay.videoSrBadgeSeen }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (!VideoPlay.videoSrBadgeSeen) VideoPlay.videoSrBadgeSeen = true
        }
        val srDeviceKey = android.os.Build.MODEL + "|" + android.os.Build.DEVICE
        fun srApply() {
            SrSessionRegistry.active()?.recompute()
            ImageEnhanceController.applyEffectsToPlayer()
        }
        fun srEnable(value: Boolean) {
            val hadActiveSr = SrSessionRegistry.active()?.decision?.enabled == true
            srEnabled = value
            VideoPlay.videoSrEnabled = value
            if (!value && hadActiveSr) {
                // B-04：关闭超分必须重建播放实例才能彻底移除 GL 效果链（身份覆盖仍会保留 GL 管线）
                onSrRebuild()
            } else {
                srApply()
            }
        }
        SettingsCard(
            title = stringResource(R.string.video_sr_title) +
                if (srShowNew) " · " + stringResource(R.string.video_sr_new) else ""
        ) {
            Text(
                text = stringResource(R.string.video_sr_note),
                style = MaterialTheme.typography.bodySmall,
                color = style.secondaryText,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)
            )
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.video_sr_enable),
                checked = srEnabled,
                // HDR/DV/10bit/DRM/直播：当前片源不可超分 ⇒ 置灰（已开启时仍允许关闭）
                enabled = srEnabled || srState.unavailableReason == null,
                onCheckedChange = { want ->
                    if (want && srState.unavailableReason != null) {
                        // 置灰兜底：无障碍/自动点击也可能触发回调
                    } else if (want) {
                        val lowTier = SrCapabilityDetector.detect(srContext).tier == SrTier.C
                        val ackValid = VideoPlay.videoSrRiskAck &&
                            VideoPlay.videoSrRiskAckDevice == srDeviceKey
                        if (lowTier && !ackValid) {
                            showSrRisk = true
                        } else {
                            srEnable(true)
                        }
                    } else {
                        srEnable(false)
                        android.widget.Toast.makeText(
                            srContext, R.string.video_sr_restored_original,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
            if (!srEnabled) {
                val unavailable = srState.unavailableReason
                if (unavailable != null && unavailable.messageRes != 0) {
                    Text(
                        text = stringResource(unavailable.messageRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = style.secondaryText,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    )
                }
            }
            if (srEnabled) {
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.video_sr_mode),
                    value = if (srMode == 1) {
                        stringResource(R.string.video_sr_mode_smooth)
                    } else {
                        stringResource(R.string.video_sr_mode_quality)
                    },
                    onClick = { selection = PanelSelection.SrMode }
                )
                RowDivider(palette.divider)
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.video_sr_engine),
                    value = when (srEngine) {
                        1 -> stringResource(R.string.video_sr_engine_anime4k)
                        2 -> stringResource(R.string.video_sr_engine_ncnn)
                        else -> stringResource(R.string.video_sr_engine_auto)
                    },
                    onClick = { selection = PanelSelection.SrEngine }
                )
                RowDivider(palette.divider)
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.video_sr_target),
                    value = when (srTarget) {
                        1 -> "720p"
                        2 -> "1080p"
                        else -> stringResource(R.string.video_sr_target_auto)
                    },
                    onClick = { selection = PanelSelection.SrTarget }
                )
                val srStatus = when {
                    srState.enabled -> stringResource(
                        R.string.video_sr_status_on, srState.targetWidth, srState.targetHeight
                    ) + " · " + srState.fps + "fps"
                    srState.reason != SrFallbackReason.NONE && srState.reason.messageRes != 0 ->
                        stringResource(srState.reason.messageRes)
                    else -> null
                }
                if (srStatus != null) {
                    RowDivider(palette.divider)
                    Text(
                        text = srStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = style.secondaryText,
                        modifier = Modifier
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                RowDivider(palette.divider)
                SettingsClickRow(
                    icon = null,
                    title = stringResource(R.string.video_sr_reset),
                    value = "",
                    onClick = {
                        VideoPlay.videoSrMode = 0
                        VideoPlay.videoSrTarget = 0
                        VideoPlay.videoSrEngine = 0
                        srMode = 0
                        srTarget = 0
                        srEngine = 0
                        srEnable(false)
                        android.widget.Toast.makeText(
                            srContext, R.string.video_sr_restored_original,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }
        }
        androidx.compose.runtime.LaunchedEffect(showSrRisk) {
            if (showSrRisk) {
                androidx.appcompat.app.AlertDialog.Builder(srContext)
                    .setTitle(R.string.video_sr_risk_title)
                    .setMessage(R.string.video_sr_risk_body)
                    .setPositiveButton(R.string.video_sr_risk_continue) { _, _ ->
                        VideoPlay.videoSrRiskAck = true
                        VideoPlay.videoSrRiskAckDevice = srDeviceKey
                        showSrRisk = false
                        srEnable(true)
                    }
                    .setNegativeButton(R.string.video_sr_risk_cancel) { _, _ ->
                        showSrRisk = false
                    }
                    .show()
            }
        }

        if (host == PanelHost.GLOBAL) {
        // ====== 播放器优化 ======
        SettingsCard(title = stringResource(R.string.video_player_optimization)) {
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.player_first_frame_preload),
                checked = firstFramePreload,
                onCheckedChange = {
                    firstFramePreload = it
                    VideoPlay.playerFirstFramePreload = it
                }
            )
            RowDivider(palette.divider)
            SettingsClickRow(
                icon = null,
                title = stringResource(R.string.player_buffer_strategy),
                value = bufferStrategyLabel(bufferStrategy),
                onClick = { selection = PanelSelection.BufferStrategy }
            )
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.player_history_enabled),
                checked = historyEnabled,
                onCheckedChange = {
                    historyEnabled = it
                    VideoPlay.playerHistoryEnabled = it
                }
            )
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.player_error_tip),
                checked = errorTip,
                onCheckedChange = {
                    errorTip = it
                    VideoPlay.playerErrorTip = it
                }
            )
            RowDivider(palette.divider)
            SettingsToggleRow(
                icon = null,
                title = stringResource(R.string.player_auto_reconnect),
                checked = autoReconnect,
                onCheckedChange = {
                    autoReconnect = it
                    VideoPlay.playerAutoReconnect = it
                }
            )
        }
        } // end GLOBAL 播放器优化
    }

    // ====== 下拉选择弹窗（替代旧 Spinner） ======
    when (val sel = selection) {
        // video-player-dual-layout：布局模式选择（双宿主；播放页选中后经 onLayoutModeSelected 重建续播）
        PanelSelection.LayoutMode -> {
            val options = listOf(
                stringResource(R.string.video_layout_mode_immersive),
                stringResource(R.string.video_layout_mode_traditional)
            )
            // F182：把已有的 video_layout_mode_summary 透出到选择面板（原先该资源零消费，用户无从
            // 得知两种模式长什么样、切换后会发生什么——低频但重代价（Activity 级重建）的操作需要预期管理）
            val summaries = listOf(
                stringResource(R.string.video_layout_mode_summary),
                stringResource(R.string.video_layout_mode_traditional_summary)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.video_layout_mode),
                options = options,
                selectedIndex = layoutMode.coerceIn(0, 1),
                optionSummaries = summaries,
                onSelect = {
                    layoutMode = it
                    VideoPlay.layoutMode = it
                    onLayoutModeSelected(it)
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.SkipTime -> {
            val values = intArrayOf(10, 30, 60, 90, 120)
            val options = values.map { stringResource(R.string.video_seconds_format, it) }
            val index = values.indexOfFirst { it == skipTime }.coerceAtLeast(0)
            SingleChoiceDialog(
                title = stringResource(R.string.video_skip_time),
                options = options,
                selectedIndex = index,
                onSelect = {
                    skipTime = values[it]
                    VideoPlay.videoSkipTime = values[it]
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.CacheSize -> {
            // video-buffer-prefetch-v2 AD-16：0=自动（按设备内存/可用存储），并开放 1GB/2GB 大容量
            val values = intArrayOf(0, 100, 200, 500, 1024, 2048)
            val options = values.map {
                if (it == 0) {
                    stringResource(R.string.video_cache_size_auto)
                } else {
                    stringResource(R.string.video_cache_size_summary, it)
                }
            }
            val index = values.indexOfFirst { it == cacheSize }.coerceAtLeast(0)
            SingleChoiceDialog(
                title = stringResource(R.string.video_cache_size),
                options = options,
                selectedIndex = index,
                onSelect = {
                    cacheSize = values[it]
                    VideoPlay.videoCacheSize = values[it]
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.PlayerType -> {
            // video-sniff-403-and-rss-classic-fix Phase 2 (3.6)：WebView 播放器已删除，仅剩 自动/内置 两档
            val options = listOf(
                stringResource(R.string.player_type_auto),
                stringResource(R.string.player_type_exo)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.player_type),
                options = options,
                selectedIndex = playerType.coerceIn(0, 1),
                onSelect = {
                    playerType = it
                    VideoPlay.playerType = it
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        // video-player-ux-fixes P2: 滑动快进灵敏度 5 档（5=0.5x/7=0.7x/10=1.0x/15=1.5x/20=2.0x）
        PanelSelection.SeekSensitivity -> {
            val values = intArrayOf(5, 7, 10, 15, 20)
            val options = values.map { stringResource(R.string.seek_sensitivity_multiplier_format, it / 10f) }
            val index = values.indexOfFirst { it == seekSensitivity }.coerceAtLeast(0)
            SingleChoiceDialog(
                title = stringResource(R.string.seek_sensitivity),
                options = options,
                selectedIndex = index,
                onSelect = {
                    seekSensitivity = values[it]
                    VideoPlay.seekSensitivity = values[it]
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        // video-player-image-enhance A2.2: 预设选择（应用后写回四参数并联动滑条）
        PanelSelection.EnhancePreset -> {
            val options = listOf(
                stringResource(R.string.image_enhance_preset_original),
                stringResource(R.string.image_enhance_preset_eye_care),
                stringResource(R.string.image_enhance_preset_vivid),
                stringResource(R.string.image_enhance_preset_custom)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.image_enhance_preset),
                options = options,
                selectedIndex = enhancePreset.coerceIn(0, 3),
                onSelect = {
                    enhancePreset = it
                    VideoPlay.enhancePreset = it
                    when (it) {
                        0 -> { enhanceBrightness = 0; enhanceContrast = 0; enhanceSaturation = 0; enhanceColorTemp = 0 }
                        1 -> { enhanceBrightness = -50; enhanceContrast = 0; enhanceSaturation = 0; enhanceColorTemp = 300 }
                        2 -> { enhanceBrightness = 0; enhanceContrast = 120; enhanceSaturation = 300; enhanceColorTemp = 0 }
                    }
                    if (it != 3) {
                        VideoPlay.enhanceBrightness = enhanceBrightness
                        VideoPlay.enhanceContrast = enhanceContrast
                        VideoPlay.enhanceSaturation = enhanceSaturation
                        VideoPlay.enhanceColorTemp = enhanceColorTemp
                        ImageEnhanceController.applyToRegistered()
                    }
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        // video-player-image-enhance B 批：锐化档位（0 关 / 1 轻 / 2 中 / 3 强）
        PanelSelection.EnhanceSharpen -> {
            val options = listOf(
                stringResource(R.string.image_enhance_level_off),
                stringResource(R.string.image_enhance_level_light),
                stringResource(R.string.image_enhance_level_medium),
                stringResource(R.string.image_enhance_level_strong)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.image_enhance_sharpen),
                options = options,
                selectedIndex = enhanceSharpenLevel.coerceIn(0, 3),
                onSelect = {
                    enhanceSharpenLevel = it
                    VideoPlay.enhanceSharpenLevel = it
                    ImageEnhanceController.applyEffectsToPlayer()
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        // video-player-image-enhance B 批：降噪档位（0 关 / 1 轻 / 2 中）
        PanelSelection.EnhanceDenoise -> {
            val options = listOf(
                stringResource(R.string.image_enhance_level_off),
                stringResource(R.string.image_enhance_level_light),
                stringResource(R.string.image_enhance_level_medium)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.image_enhance_denoise),
                options = options,
                selectedIndex = enhanceDenoiseLevel.coerceIn(0, 2),
                onSelect = {
                    enhanceDenoiseLevel = it
                    VideoPlay.enhanceDenoiseLevel = it
                    ImageEnhanceController.applyEffectsToPlayer()
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.BufferStrategy -> {
            val options = listOf(
                stringResource(R.string.player_buffer_strategy_auto),
                stringResource(R.string.player_buffer_strategy_aggressive),
                stringResource(R.string.player_buffer_strategy_balanced),
                stringResource(R.string.player_buffer_strategy_conservative)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.player_buffer_strategy),
                options = options,
                selectedIndex = bufferStrategy.coerceIn(0, 3),
                onSelect = {
                    bufferStrategy = it
                    VideoPlay.playerBufferStrategy = it
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.SrMode -> {
            val options = listOf(
                stringResource(R.string.video_sr_mode_quality),
                stringResource(R.string.video_sr_mode_smooth)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.video_sr_mode),
                options = options,
                selectedIndex = srMode.coerceIn(0, 1),
                onSelect = {
                    srMode = it
                    VideoPlay.videoSrMode = it
                    SrSessionRegistry.active()?.recompute()
                    ImageEnhanceController.applyEffectsToPlayer()
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.SrTarget -> {
            val options = listOf(
                stringResource(R.string.video_sr_target_auto),
                "720p",
                "1080p"
            )
            SingleChoiceDialog(
                title = stringResource(R.string.video_sr_target),
                options = options,
                selectedIndex = srTarget.coerceIn(0, 2),
                onSelect = {
                    srTarget = it
                    VideoPlay.videoSrTarget = it
                    SrSessionRegistry.active()?.recompute()
                    ImageEnhanceController.applyEffectsToPlayer()
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        PanelSelection.SrEngine -> {
            val engineCtx = androidx.compose.ui.platform.LocalContext.current
            val options = listOf(
                stringResource(R.string.video_sr_engine_auto),
                stringResource(R.string.video_sr_engine_anime4k),
                stringResource(R.string.video_sr_engine_ncnn)
            )
            SingleChoiceDialog(
                title = stringResource(R.string.video_sr_engine),
                options = options,
                selectedIndex = srEngine.coerceIn(0, 2),
                onSelect = {
                    if (it == 2) {
                        // NCNN 为 P2，置灰不可选
                        android.widget.Toast.makeText(
                            engineCtx,
                            R.string.video_sr_engine_ncnn_unavailable,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        srEngine = it
                        VideoPlay.videoSrEngine = it
                        SrSessionRegistry.active()?.recompute()
                        ImageEnhanceController.applyEffectsToPlayer()
                    }
                    selection = null
                },
                onDismiss = { selection = null }
            )
        }
        null -> Unit
    }
}

/** 行间分隔线（对齐 PreciseManageScreen 样板：palette.divider 半透明 0.5dp） */
@Composable
private fun RowDivider(color: Color) {
    HorizontalDivider(
        color = color.copy(alpha = 0.5f),
        thickness = 0.5.dp
    )
}

/** 面板紧凑按钮（fieldSurface 圆角对齐 AppShapes.Button 12dp 按钮 token，取色同源 P3） */
@Composable
private fun PanelButton(text: String, onClick: () -> Unit) {
    val style = rememberAppDialogStyle()
    Surface(
        onClick = onClick,
        shape = AppShapes.Button,
        color = style.fieldSurface,
        contentColor = style.primaryText
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

/** 下拉选择类型 */
private enum class PanelSelection { LayoutMode, SkipTime, CacheSize, PlayerType, SeekSensitivity, EnhancePreset, EnhanceSharpen, EnhanceDenoise, BufferStrategy, SrMode, SrEngine, SrTarget }

/** 播放器类型标签（Phase 2：已收敛为 自动/内置 两档，原 WebView 项删除） */
@Composable
private fun playerTypeLabel(type: Int): String = when (type) {
    1 -> stringResource(R.string.player_type_exo)
    else -> stringResource(R.string.player_type_auto)
}

/** video-player-image-enhance A2.2: 预设标签 */
@Composable
private fun presetLabel(preset: Int): String = when (preset) {
    1 -> stringResource(R.string.image_enhance_preset_eye_care)
    2 -> stringResource(R.string.image_enhance_preset_vivid)
    3 -> stringResource(R.string.image_enhance_preset_custom)
    else -> stringResource(R.string.image_enhance_preset_original)
}

/** video-player-image-enhance B 批: 锐化档位标签 */
@Composable
private fun sharpenLabel(level: Int): String = when (level) {
    1 -> stringResource(R.string.image_enhance_level_light)
    2 -> stringResource(R.string.image_enhance_level_medium)
    3 -> stringResource(R.string.image_enhance_level_strong)
    else -> stringResource(R.string.image_enhance_level_off)
}

/** video-player-image-enhance B 批: 降噪档位标签 */
@Composable
private fun denoiseLabel(level: Int): String = when (level) {
    1 -> stringResource(R.string.image_enhance_level_light)
    2 -> stringResource(R.string.image_enhance_level_medium)
    else -> stringResource(R.string.image_enhance_level_off)
}

/**
 * video-player-image-enhance A2.2: 画质增强滑条行（RA2 拖动即时生效）
 * onCommit 收十倍整值（与 VideoPlay 存储一致），拖动过程实时写回+刷新滤镜
 */
@Composable
private fun EnhanceSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onCommit: (Int) -> Unit
) {
    val style = rememberAppDialogStyle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = style.primaryText,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format("%+.1f", value),
                style = MaterialTheme.typography.bodySmall,
                color = style.secondaryText
            )
        }
        Slider(
            value = value,
            onValueChange = { onCommit((it * 10).roundToInt()) },
            valueRange = valueRange
        )
    }
}

@Composable
private fun bufferStrategyLabel(strategy: Int): String = when (strategy) {
    1 -> stringResource(R.string.player_buffer_strategy_aggressive)
    2 -> stringResource(R.string.player_buffer_strategy_balanced)
    3 -> stringResource(R.string.player_buffer_strategy_conservative)
    else -> stringResource(R.string.player_buffer_strategy_auto)
}

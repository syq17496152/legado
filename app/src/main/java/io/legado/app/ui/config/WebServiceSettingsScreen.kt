package io.legado.app.ui.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.theme.bodyTertiary
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementIconAction
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppSettingSectionTitle
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixPalette
import io.legado.app.ui.widget.compose.LegadoMiuixSwitch
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.web.TokenManager
import io.legado.app.web.WebAuthDebugBranch
import io.legado.app.web.WebPortPolicy

/**
 * 页面渲染状态（一期 §6）：由 [WebServiceSettingsActivity] 组装，屏幕侧**只读**。
 *
 * 全部字段带默认值 ⇒ 预览/单测可只填关心的分支。
 */
@Immutable
internal data class WebServiceSettingsState(
    val serviceRunning: Boolean = false,
    val hostAddress: String = "",
    val port: Int = WebPortPolicy.DEFAULT,
    val wakeLock: Boolean = false,
    val strict: Boolean = false,
    /** 免鉴权直连（AUTHOFF-07）：`true` 时全端点按 ADMIN 直连且跳过危险工具端侧确认。 */
    val authDisabled: Boolean = false,
    val showFirstLaunchGuide: Boolean = false,
    val tokenStatuses: List<TokenManager.TokenStatus> = emptyList(),
    // 四期 §3：公网中继卡片（状态真源 = RelayConfig / RelayState，本页不持有第二份配置）
    val relayEnabled: Boolean = false,
    val relayPaired: Boolean = false,
    val relayConnected: Boolean = false,
    // 调试通道（调试卷支路开关）：仅测试包渲染；release 面 WebAuthDebugBranch.isAvailable()==false ⇒ 卡片不出现
    val debugBranchEnabled: Boolean = false,
    // 一键初始化（spec B-6）显示用：内腿是否已就绪 + 凭据掩码（掩码由变体实现给出，release 恒空）
    val debugLegRunning: Boolean = false,
    val debugMaskedToken: String = ""
)

/**
 * 「Web 服务与 AI 接入」设置页内容（web-mcp-productization 一期 · §6.1）。
 *
 * 页面只做渲染与回调，服务启停 / 端口重启联动 / 令牌生成撤销全部由宿主 Activity 编排。
 * 取色一律走 [rememberAppManagementPalette]（面 token 直色），无硬编码色号（K1 已登记）。
 */
@Composable
internal fun WebServiceSettingsScreen(
    state: WebServiceSettingsState,
    onBack: () -> Unit,
    onServiceToggle: (Boolean) -> Unit,
    onEditPort: () -> Unit,
    onWakeLockToggle: (Boolean) -> Unit,
    onStrictToggle: (Boolean) -> Unit,
    /** 免鉴权直连开关（AUTHOFF-07）；开启前的红色二次确认由宿主 Activity 负责。 */
    onAuthDisabledToggle: (Boolean) -> Unit,
    onCopyAddress: () -> Unit,
    onOpenBrowser: () -> Unit,
    onGenerateToken: (TokenManager.Level) -> Unit,
    onRevokeToken: (TokenManager.Level) -> Unit,
    onDismissFirstLaunchGuide: () -> Unit,
    onGuideCopyAddress: () -> Unit,
    onGuideOpenBrowser: () -> Unit,
    onGuideGenerateReadonlyToken: () -> Unit,
    // 四期 §3：公网中继卡片（开关 / 跳原中继设置页）+ §2.2 帮助入口 + §2.1 S7 一键断电
    onRelayToggle: (Boolean) -> Unit,
    onOpenRelaySettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onShutdownAll: () -> Unit,
    /** 调试卷支路开关（design 4.2 前端入口 / tasks 2.5）；release 面卡片不渲染，回调不会被调用。 */
    onDebugBranchToggle: (Boolean) -> Unit,
    /** 一键初始化：开服务 + 起内腿（spec B-6）；release 面卡片不渲染，回调不会被调用。 */
    onDebugInit: () -> Unit
) {
    val palette = rememberAppManagementPalette()
    // 真机缺陷修复（2026-09-29 两次截图实测）：
    // ① `miuix.surfaceVariant` = `colors.row` ⇒ 与卡面**同色**，非主按钮完全不可见；
    // ② 换 `rowPressed` 仍不可见 —— `UiCorner.surfaceColor(..., pressed=true)` 只把 alpha +0.08，
    //    在不透明主题（`layoutAlpha()==1f`）下与未按下值**完全相同** ⇒ 无层次差。
    // 故次级按钮底改用 `settings.page`（页面根背景面）：它与卡面（`row`）**必然不同值**，
    // 仍是主题面 token（非硬编码色），日夜/主题色/主题包三态都随主题走。
    val actionPalette = remember(palette) {
        palette.miuix.copy(surfaceVariant = palette.settings.page)
    }
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = palette.settings.bodyFontFamily)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = palette.settings.page,
            contentColor = palette.settings.primaryText
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // GlassTopAppBar 自带状态栏 inset，此处只补导航栏
                    .navigationBarsPadding()
            ) {
                GlassTopAppBar(
                    title = stringResource(R.string.web_service_settings_title),
                    navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                    onNavClick = onBack
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    if (state.showFirstLaunchGuide) {
                        AppSettingSectionTitle(
                            title = stringResource(R.string.web_first_launch_title),
                            palette = palette.settings
                        )
                        AppManagementCard(palette = palette) {
                            FirstLaunchGuide(
                                palette = palette,
                                buttons = actionPalette,
                                onOpenBrowser = onGuideOpenBrowser,
                                onCopyAddress = onGuideCopyAddress,
                                onGenerateToken = onGuideGenerateReadonlyToken,
                                onDismiss = onDismissFirstLaunchGuide
                            )
                        }
                    }
                    ServiceSection(
                        state = state,
                        palette = palette,
                        onServiceToggle = onServiceToggle,
                        onEditPort = onEditPort,
                        onWakeLockToggle = onWakeLockToggle
                    )
                    AddressSection(
                        state = state,
                        palette = palette,
                        buttons = actionPalette,
                        onCopyAddress = onCopyAddress,
                        onOpenBrowser = onOpenBrowser
                    )
                    TokenSection(
                        state = state,
                        palette = palette,
                        buttons = actionPalette,
                        onGenerateToken = onGenerateToken,
                        onRevokeToken = onRevokeToken
                    )
                    RelaySection(
                        state = state,
                        palette = palette,
                        buttons = actionPalette,
                        onRelayToggle = onRelayToggle,
                        onOpenRelaySettings = onOpenRelaySettings
                    )
                    SecuritySection(
                        state = state,
                        palette = palette,
                        buttons = actionPalette,
                        onStrictToggle = onStrictToggle,
                        onAuthDisabledToggle = onAuthDisabledToggle,
                        onShutdownAll = onShutdownAll
                    )
                    HelpSection(
                        palette = palette,
                        onOpenHelp = onOpenHelp
                    )
                    DebugChannelSection(
                        state = state,
                        palette = palette,
                        buttons = actionPalette,
                        onDebugBranchToggle = onDebugBranchToggle,
                        onDebugInit = onDebugInit
                    )
                }
            }
        }
    }
}

/** 服务区：总开关 + 端口 + 唤醒锁。 */
@Composable
private fun ServiceSection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    onServiceToggle: (Boolean) -> Unit,
    onEditPort: () -> Unit,
    onWakeLockToggle: (Boolean) -> Unit
) {
    val stoppedText = stringResource(R.string.web_service_stopped)
    val pendingText = stringResource(R.string.web_address_pending)
    val statusText = WebServiceSettingsLogic.serviceSummaryText(
        serviceRunning = state.serviceRunning,
        hostAddress = state.hostAddress,
        stoppedText = stoppedText,
        pendingText = pendingText
    )
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_service),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_service),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = statusText,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            LegadoMiuixSwitch(
                checked = state.serviceRunning,
                onCheckedChange = onServiceToggle,
                palette = palette.miuix
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onEditPort
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_port_title),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.web_port_summary, state.port.toString()) +
                        " · " + stringResource(R.string.web_port_range_hint),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            AppManagementIconAction(
                iconRes = R.drawable.ic_edit,
                contentDescription = stringResource(R.string.edit),
                tint = palette.settings.primaryText,
                onClick = onEditPort
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_service_wake_lock),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.web_service_wake_lock_summary),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            LegadoMiuixSwitch(
                checked = state.wakeLock,
                onCheckedChange = onWakeLockToggle,
                palette = palette.miuix
            )
        }
    }
}

/** 地址活字牌（S1）：点按整行复制；未运行时不给点（无地址可复制）。 */
@Composable
private fun AddressSection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onCopyAddress: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val copyable = state.serviceRunning && state.hostAddress.isNotBlank()
    val addressText = WebServiceSettingsLogic.serviceSummaryText(
        serviceRunning = state.serviceRunning,
        hostAddress = state.hostAddress,
        stoppedText = stringResource(R.string.web_address_unavailable),
        pendingText = stringResource(R.string.web_address_pending)
    )
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_address),
        palette = palette.settings
    )
    AppManagementCard(
        palette = palette,
        onClick = onCopyAddress.takeIf { copyable }
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(
                text = addressText,
                color = if (copyable) palette.settings.accent else palette.settings.secondaryText,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                // 未开启时**不得**再重复一遍"未开启"（真机截图实测为重复文案）⇒ 给可操作提示
                text = stringResource(
                    if (copyable) R.string.web_address_tap_to_copy else R.string.web_address_hint_when_off
                ),
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyTertiary.fontSize
            )
        }
        if (copyable) {
            LegadoMiuixActionButton(
                text = stringResource(R.string.open_in_browser),
                palette = buttons,
                onClick = onOpenBrowser,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                primary = true,
                cornerRadius = buttons.actionRadius
            )
        }
    }
}

/** 令牌区：三级列表（生成 / 重新生成 / 撤销）+ 明文只显示一次告示。 */
@Composable
private fun TokenSection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onGenerateToken: (TokenManager.Level) -> Unit,
    onRevokeToken: (TokenManager.Level) -> Unit
) {
    val neverText = stringResource(R.string.web_token_never_generated)
    val generatedAtTemplate = stringResource(R.string.web_token_generated_at)
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_token),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        WebServiceSettingsLogic.tokenLevelsInDisplayOrder().forEachIndexed { index, level ->
            if (index > 0) {
                Spacer(modifier = Modifier.height(14.dp))
            }
            val status = state.tokenStatuses.firstOrNull { it.level == level }
            val generated = status?.generatedAt != null
            val statusText = WebServiceSettingsLogic.tokenStatusText(status?.generatedAt, neverText) { millis ->
                generatedAtTemplate.format(WebServiceSettingsLogic.formatGeneratedAt(millis))
            }
            Text(
                text = stringResource(WebServiceSettingsLogic.levelTitleRes(level)),
                color = palette.settings.primaryText,
                fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = statusText,
                color = if (generated) palette.settings.accent else palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                modifier = Modifier.padding(top = 3.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LegadoMiuixActionButton(
                    text = stringResource(
                        if (generated) R.string.web_token_regenerate else R.string.web_token_generate
                    ),
                    palette = buttons,
                    onClick = { onGenerateToken(level) },
                    modifier = Modifier.weight(1f),
                    cornerRadius = buttons.actionRadius
                )
                if (generated) {
                    LegadoMiuixActionButton(
                        text = stringResource(R.string.web_token_revoke),
                        palette = buttons,
                        onClick = { onRevokeToken(level) },
                        modifier = Modifier.weight(1f),
                        danger = true,
                        cornerRadius = buttons.actionRadius
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.web_token_plain_only_once),
            color = palette.settings.secondaryText,
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            lineHeight = 18.sp
        )
    }
}

/** 公网中继区（四期 §3）：状态 + 开关 + 跳原中继设置页（不引入第二份配置/第二套页面）。 */
@Composable
private fun RelaySection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onRelayToggle: (Boolean) -> Unit,
    onOpenRelaySettings: () -> Unit
) {
    val relayStateText = stringResource(
        when {
            !state.relayEnabled -> R.string.web_relay_state_off
            state.relayConnected -> R.string.web_relay_state_connected
            else -> R.string.web_relay_state_paired
        }
    )
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_relay),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.public_web_relay),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = relayStateText,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            LegadoMiuixSwitch(
                checked = state.relayEnabled,
                onCheckedChange = onRelayToggle,
                palette = palette.miuix
            )
        }
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_relay_open_settings),
            palette = buttons,
            onClick = onOpenRelaySettings,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            cornerRadius = buttons.actionRadius
        )
    }
}

/** 帮助区（四期 §2.2）：入口挂「网页服务 + MCP」使用帮助（md 资产）。 */
@Composable
private fun HelpSection(
    palette: AppManagementPalette,
    onOpenHelp: () -> Unit
) {
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_help),
        palette = palette.settings
    )
    AppManagementCard(palette = palette, onClick = onOpenHelp) {
        Text(
            text = stringResource(R.string.web_help_open),
            color = palette.settings.primaryText,
            fontSize = MaterialTheme.typography.bodyLarge.fontSize,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(vertical = 6.dp)
        )
    }
}

/** 安全区：严格模式开关 + S7 一键断电（危险动作，红色二次确认在宿主侧）。 */
@Composable
private fun SecuritySection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onStrictToggle: (Boolean) -> Unit,
    onAuthDisabledToggle: (Boolean) -> Unit,
    onShutdownAll: () -> Unit
) {
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_security),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        // 免鉴权直连（AUTHOFF-07）：默认关闭；开启态用主题错误色常驻警示（不硬编码色号）
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_auth_off_title),
                    color = if (state.authDisabled) MaterialTheme.colorScheme.error else palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.web_auth_off_summary),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
                if (state.authDisabled) {
                    Text(
                        text = stringResource(R.string.web_auth_off_warning),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            LegadoMiuixSwitch(
                checked = state.authDisabled,
                onCheckedChange = onAuthDisabledToggle,
                palette = palette.miuix
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_auth_strict_title),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    // 免鉴权档优先：严格模式不再生效，摘要改为说明文案（开关同时置灰）
                    text = stringResource(
                        if (state.authDisabled) R.string.web_auth_off_strict_ignored
                        else R.string.web_auth_strict_summary
                    ),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            LegadoMiuixSwitch(
                checked = state.strict,
                onCheckedChange = onStrictToggle,
                palette = palette.miuix,
                enabled = !state.authDisabled
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.web_shutdown_summary),
            color = palette.settings.secondaryText,
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            lineHeight = 18.sp
        )
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_shutdown_title),
            palette = buttons,
            onClick = onShutdownAll,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            danger = true,
            cornerRadius = buttons.actionRadius
        )
    }
}

/** S2 首启引导卡：三个按钮 + 关闭；关闭即置位首启标志（保证"首次弹、二次不弹"）。 */
@Composable
private fun FirstLaunchGuide(
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onOpenBrowser: () -> Unit,
    onCopyAddress: () -> Unit,
    onGenerateToken: () -> Unit,
    onDismiss: () -> Unit
) {
    Text(
        text = stringResource(R.string.web_first_launch_summary),
        color = palette.settings.secondaryText,
        fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
        lineHeight = 19.sp
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LegadoMiuixActionButton(
            text = stringResource(R.string.open_in_browser),
            palette = buttons,
            onClick = onOpenBrowser,
            modifier = Modifier.weight(1f),
            primary = true,
            cornerRadius = buttons.actionRadius
        )
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_first_launch_copy),
            palette = buttons,
            onClick = onCopyAddress,
            modifier = Modifier.weight(1f),
            cornerRadius = buttons.actionRadius
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_first_launch_token),
            palette = buttons,
            onClick = onGenerateToken,
            modifier = Modifier.weight(1f),
            cornerRadius = buttons.actionRadius
        )
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_first_launch_dismiss),
            palette = buttons,
            onClick = onDismiss,
            modifier = Modifier.weight(1f),
            cornerRadius = buttons.actionRadius
        )
    }
}

/**
 * 调试通道（design 4.2 前端入口 / tasks 2.5）：调试卷支路开关 + 一键初始化指引。
 *
 * **变体隔离**：卡片是否渲染由 [WebAuthDebugBranch.isAvailable] 决定 ——
 * debug 面恒 `true`（可见开关），release 面恒 `false`（正式包**看不到任何调试入口**，
 * 即「新增符号不泄漏到 release」，tasks 5.5.2）。
 *
 * 开关语义（`PreferKey.webAuthDebugBranch`）：关闭后即使三条件满足也完全回落三级令牌校验。
 */
@Composable
private fun DebugChannelSection(
    state: WebServiceSettingsState,
    palette: AppManagementPalette,
    buttons: LegadoMiuixPalette,
    onDebugBranchToggle: (Boolean) -> Unit,
    onDebugInit: () -> Unit
) {
    if (!WebAuthDebugBranch.isAvailable()) return
    val stateText = when (
        WebServiceSettingsLogic.debugChannelState(state.debugBranchEnabled, state.serviceRunning)
    ) {
        WebServiceSettingsLogic.DebugChannelState.OFF ->
            stringResource(R.string.web_debug_channel_state_off)

        WebServiceSettingsLogic.DebugChannelState.ON_SERVICE_RUNNING ->
            stringResource(R.string.web_debug_channel_state_on)

        WebServiceSettingsLogic.DebugChannelState.ON_SERVICE_STOPPED ->
            stringResource(R.string.web_debug_channel_state_stopped)
    }
    AppSettingSectionTitle(
        title = stringResource(R.string.web_section_debug_channel),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_debug_branch_title),
                    color = palette.settings.primaryText,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stateText,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
                Text(
                    text = stringResource(R.string.web_debug_channel_hint),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            LegadoMiuixSwitch(
                checked = state.debugBranchEnabled,
                onCheckedChange = onDebugBranchToggle,
                palette = palette.miuix
            )
        }
        // 一键初始化（spec B-6）：开服务 + 起内腿，并把「连接方式 + 凭据掩码」摆在同一处
        LegadoMiuixActionButton(
            text = stringResource(R.string.web_debug_init_button),
            palette = buttons,
            onClick = onDebugInit,
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = buttons.actionRadius
        )
        Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(
                text = stringResource(
                    when (WebServiceSettingsLogic.debugInitStatus(state.serviceRunning, state.debugLegRunning)) {
                        WebServiceSettingsLogic.DebugInitStatus.READY -> R.string.web_debug_init_ready
                        WebServiceSettingsLogic.DebugInitStatus.SERVICE_OFF -> R.string.web_debug_init_service_off
                        WebServiceSettingsLogic.DebugInitStatus.LEG_PENDING -> R.string.web_debug_init_pending
                    }
                ),
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                lineHeight = 18.sp
            )
            Text(
                text = stringResource(
                    R.string.web_debug_connect_forward,
                    WebServiceSettingsLogic.DEBUG_FORWARD_COMMAND
                ),
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                lineHeight = 18.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
            // 凭据只显示掩码（完整值仅存在于 debug 源码常量；release 面 maskedToken() 为空 ⇒ 不渲染该行）
            if (state.debugMaskedToken.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.web_debug_token_masked, state.debugMaskedToken),
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
    }
}

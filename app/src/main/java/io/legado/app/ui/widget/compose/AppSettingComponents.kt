package io.legado.app.ui.widget.compose

import io.legado.app.ui.widget.components.AppShapes
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.widget.ImageButton
import android.widget.ImageView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.widget.components.AppMotion
import io.legado.app.help.config.TopBarConfig
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.lib.theme.titleTextColor
import io.legado.app.lib.theme.toThemeTextColorOrNull
import io.legado.app.lib.theme.composeActionRadius
import io.legado.app.lib.theme.composePanelRadius
import io.legado.app.ui.widget.ModernActionPopup
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.bodySecondary
import io.legado.app.ui.theme.rowSubtitle
import io.legado.app.ui.theme.rowTitle
import io.legado.app.ui.theme.sectionTitle

@Immutable
data class AppSettingPalette(
    val page: Color,
    val row: Int,
    val rowPressed: Int,
    val divider: Color,
    val bottomBar: Int,
    val bottomBarText: Color,
    val border: Int?,
    val primaryText: Color,
    val secondaryText: Color,
    val accent: Color,
    val danger: Color,
    val disabledText: Color,
    val onAccent: Color,
    val panelRadiusPx: Float,
    val bodyFontFamily: FontFamily,
    val titleFontFamily: FontFamily,
    val themeSignature: String
)

@Immutable
data class AppManagementPalette(
    val settings: AppSettingPalette,
    val miuix: LegadoMiuixPalette
)

@Immutable
data class AppManagementMenuAction(
    val text: CharSequence,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    // 顶栏包 §1.2 路径 B（2026-09-25）：图标**双源**（与契约 `MenuAction` 的 `icon` / `iconRes` 一一对应，
    // icon 优先）。补齐原因：`MenuAction → AppManagementMenuAction` 跨模型转换时图标无处承载 ⇒
    // 溢出弹层只能渲染纯文字。实测这几页的溢出条目**用的是 ImageVector 源**（如下载页 `Icons.Default.*`），
    // 只补 iconRes 仍显示不出图标 ⇒ 必须双源同时承载。
    val icon: ImageVector? = null,
    val iconRes: Int? = null,
    val onClick: () -> Unit
)

@Composable
fun rememberAppSettingPalette(): AppSettingPalette {
    val context = LocalContext.current
    val dialogStyle = rememberAppDialogStyle()
    val themeUiPalette = rememberThemeUiPalette()
    val rowBaseColor = themeUiPalette.cardColor
    // 文字/强调前景色按实际背景明暗推导，避免随 night 标志产生深底深字/浅底白字
    val customUiText = AppConfig.uiFontColor.toThemeTextColorOrNull()
    val customTitleText = AppConfig.titleFontColor.toThemeTextColorOrNull()
    val secondaryText = if (customUiText != null) {
        Color(customUiText).copy(alpha = 0.72f)
    } else {
        Color(context.secondaryTextColor)
    }
    // followup F4 v3：透明度语义（0=不透明原状，>0 半透明叠加透出底图；红队 R5-1 预混废弃）
    val page = if (io.legado.app.help.config.AppConfig.manageBgAlphaFraction > 0f) {
        Color(context.backgroundColor).copy(alpha = io.legado.app.help.config.AppConfig.manageBgAlphaFraction)
    } else {
        Color(context.backgroundColor)
    }
    val row = UiCorner.surfaceColor(rowBaseColor)
    val rowPressed = UiCorner.surfaceColor(rowBaseColor, pressed = true)
    val divider = Color(themeUiPalette.dividerColor)
    val bottomBarBase = if (themeUiPalette.hasCustomCardColor || themeUiPalette.hasCustomMutedColor) {
        themeUiPalette.mutedColor
    } else {
        context.bottomBackground
    }
    val bottomBarText = Color(customUiText ?: context.primaryTextColor)
    val border = UiCorner.panelBorderColor(context)
    val primaryText = Color(customTitleText ?: customUiText ?: context.titleTextColor)
    val accentArgb = context.accentColor
    val accent = Color(accentArgb)
    // onAccent 单源（AD-15）：统一走 AppUiTokens.onAccent → ThemeSpec.contrastOn，禁止在此重复推导
    val onAccent = AppUiTokens.onAccent(accent)
    val panelRadiusPx = UiCorner.panelRadius(context)
    return remember(
        page,
        row,
        rowPressed,
        divider,
        bottomBarBase,
        bottomBarText,
        border,
        primaryText,
        secondaryText,
        accent,
        onAccent,
        dialogStyle.danger,
        panelRadiusPx,
        dialogStyle.bodyFontFamily,
        dialogStyle.titleFontFamily,
        themeUiPalette.signature
    ) {
        AppSettingPalette(
            page = page,
            row = row,
            rowPressed = rowPressed,
            divider = divider,
            bottomBar = bottomBarBase,
            bottomBarText = bottomBarText,
            border = border,
            primaryText = primaryText,
            secondaryText = secondaryText,
            accent = accent,
            danger = dialogStyle.danger,
            disabledText = secondaryText.copy(alpha = 0.48f),
            onAccent = onAccent,
            panelRadiusPx = panelRadiusPx,
            bodyFontFamily = dialogStyle.bodyFontFamily,
            titleFontFamily = dialogStyle.titleFontFamily,
            themeSignature = themeUiPalette.signature
        )
    }
}

@Composable
fun rememberAppManagementPalette(): AppManagementPalette {
    val context = LocalContext.current
    val colors = rememberAppSettingPalette()
    val panelRadius = context.composePanelRadius()
    val actionRadius = context.composeActionRadius()
    return remember(colors, panelRadius, actionRadius) {
        AppManagementPalette(
            settings = colors,
            miuix = LegadoMiuixPalette(
                accent = colors.accent,
                surface = colors.page,
                surfaceVariant = Color(colors.row),
                primaryText = colors.primaryText,
                secondaryText = colors.secondaryText,
                danger = colors.danger,
                onAccent = colors.onAccent,
                panelRadius = panelRadius,
                actionRadius = actionRadius
            )
        )
    }
}

@Composable
fun AppManagementLazyColumn(
    palette: AppManagementPalette,
    modifier: Modifier = Modifier,
    state: androidx.compose.foundation.lazy.LazyListState =
        androidx.compose.foundation.lazy.rememberLazyListState(),
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(AppListSpacing.Section),
    showFastScroller: Boolean = true,
    content: LazyListScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            content = content
        )
        ComposeLazyListFastScroller(
            state = state,
            enabled = showFastScroller,
            modifier = Modifier.align(Alignment.CenterEnd),
            touchTargetWidth = AppConfig.fastScrollerTouchTargetDp.dp
        )
    }
}

/**
 * 管理族列表「行节拍」实测值（拖拽换序位移 → 目标下标换算专用）。
 *
 * 行节拍 = 共享行 `AppManagementListRow` 的真实高度（`minHeight` + Card 内边距上下各 8dp +
 * 垂直外边距上下各 4dp）+ 列表项间距（`AppManagementLazyColumn` 的 `AppListSpacing.Normal`）。
 * 该值随字体缩放、行内副标题行数变化 ⇒ **不得在页内用 dp 常量推算**（2026-09-26 实测：
 * 旧写死 64dp 与真实 88dp 不符 ⇒ 拖拽换序提前跳位）。
 *
 * 取相邻可视项 offset 之差，天然含列表项间距；可视项不足 2 个（拖不动）时回退 `fallbackPx`。
 */
fun LazyListState.measuredRowPitchPx(fallbackPx: Float): Float {
    val visible = layoutInfo.visibleItemsInfo
    if (visible.size >= 2) {
        val pitch = (visible[1].offset - visible[0].offset).toFloat()
        if (pitch > 0f) return pitch
    }
    return fallbackPx
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppManagementCard(
    palette: AppManagementPalette,
    modifier: Modifier = Modifier,
    insidePadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(
            horizontal = AppPageSpacing.Page,
            vertical = AppListSpacing.Section
        ),
    enabled: Boolean = true,
    drawPanelImage: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // P0 2.6：圆角由 px 反算 dp（与原 panelRadiusPx 同源），绘制统一委托 LegadoMiuixCard
    val cornerRadius = with(LocalDensity.current) { palette.settings.panelRadiusPx.toDp() }
    val clickableModifier = when {
        onClick != null && onLongClick != null -> Modifier.combinedClickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick
        )
        onClick != null -> Modifier.clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
        else -> Modifier
    }
    // P0 2.6：卡片绘制（壁纸/描边/圆角/填充）统一由 LegadoMiuixCard 承担，本组件只保留交互壳
    LegadoMiuixCard(
        modifier = modifier
            .fillMaxWidth()
            // 页面左右留白走 token（P1 3.6，16dp）；纵向 4dp 为卡片间最小呼吸位，
            // 主要间距由 `AppManagementLazyColumn` 的 `AppListSpacing.Section`（12dp）承担。
            .padding(horizontal = AppPageSpacing.Page, vertical = 4.dp)
            .then(clickableModifier),
        color = Color(if (pressed) palette.settings.rowPressed else palette.settings.row),
        contentColor = palette.settings.primaryText,
        cornerRadius = cornerRadius,
        insidePadding = insidePadding,
        elevationDp = 0.dp,
        drawPanelImage = drawPanelImage,
        borderColor = palette.settings.border?.let { Color(it) },
        content = content
    )
}

@Composable
fun AppManagementListRow(
    title: String,
    palette: AppManagementPalette,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    selectionVisible: Boolean = true,
    animatedSelection: Boolean = false,
    reserveSelectionSlot: Boolean = false,
    onToggleSelection: (() -> Unit)? = null,
    switchChecked: Boolean? = null,
    onSwitchChange: ((Boolean) -> Unit)? = null,
    titleMaxLines: Int = 2,
    subtitleMaxLines: Int = 1,
    minHeight: Dp = 0.dp,
    drawPanelImage: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    moreActions: List<AppManagementMenuAction> = emptyList(),
    onDelete: (() -> Unit)? = null,
    moreIndicatorColor: Color? = null,
    headerContent: (@Composable ColumnScope.() -> Unit)? = null,
    trailingBeforeSwitch: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null
) {
    AppManagementCard(
        palette = palette,
        modifier = modifier.fillMaxWidth(),
        insidePadding = PaddingValues(
            horizontal = AppPageSpacing.Page,
            vertical = AppPageSpacing.Entry
        ),
        drawPanelImage = drawPanelImage,
        onClick = onClick,
        onLongClick = onLongClick
    ) {
        headerContent?.invoke(this)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (minHeight > 0.dp) {
                        Modifier.defaultMinSize(minHeight = minHeight)
                    } else {
                        Modifier
                    }
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leadingContent?.invoke()
            AppManagementSelectionSlot(
                visible = selectionVisible && onToggleSelection != null,
                animated = animatedSelection,
                reserveSpace = reserveSelectionSlot,
                selected = selected,
                palette = palette,
                onToggleSelection = onToggleSelection
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = palette.settings.primaryText,
                    // 行标题语义级（P2 4.2）：16sp Medium，替代 bodySecondary（15sp）+ 手写字重
                    fontSize = MaterialTheme.typography.rowTitle.fontSize,
                    lineHeight = MaterialTheme.typography.rowTitle.lineHeight,
                    fontWeight = MaterialTheme.typography.rowTitle.fontWeight,
                    fontFamily = palette.settings.bodyFontFamily,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
                subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        color = palette.settings.secondaryText,
                        // 行副标题语义级（P2 4.2）：13sp Normal，替代 bodySmall（12sp）
                        fontSize = MaterialTheme.typography.rowSubtitle.fontSize,
                        lineHeight = MaterialTheme.typography.rowSubtitle.lineHeight,
                        fontFamily = palette.settings.bodyFontFamily,
                        maxLines = subtitleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            trailingBeforeSwitch?.invoke(this)
            if (switchChecked != null && onSwitchChange != null) {
                LegadoMiuixSwitch(
                    checked = switchChecked,
                    onCheckedChange = onSwitchChange,
                    palette = palette.miuix
                )
            }
            onEdit?.let {
                AppManagementIconAction(
                    iconRes = R.drawable.ic_edit,
                    contentDescription = stringResource(R.string.edit),
                    tint = palette.settings.primaryText,
                    onClick = it
                )
            }
            if (moreActions.isNotEmpty()) {
                Box(
                    modifier = Modifier.size(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AppManagementMoreActionButton(
                        actionsProvider = { moreActions },
                        palette = palette,
                        contentDescription = stringResource(R.string.more_menu),
                        modifier = Modifier.fillMaxSize()
                    )
                    moreIndicatorColor?.let { color ->
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                    }
                }
            } else {
                onMore?.let {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AppManagementIconAction(
                            iconRes = R.drawable.ic_more_vert,
                            contentDescription = stringResource(R.string.more_menu),
                            tint = palette.settings.primaryText,
                            onClick = it
                        )
                        moreIndicatorColor?.let { color ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(color)
                            )
                        }
                    }
                }
            }
            onDelete?.let {
                AppManagementIconAction(
                    iconRes = R.drawable.ic_outline_delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = palette.settings.danger,
                    onClick = it
                )
            }
        }
    }
}

@Composable
private fun AppManagementSelectionSlot(
    visible: Boolean,
    animated: Boolean,
    reserveSpace: Boolean,
    selected: Boolean,
    palette: AppManagementPalette,
    onToggleSelection: (() -> Unit)?
) {
    if (!animated && !reserveSpace && !visible) {
        return
    }
    val targetWidth = if (visible || reserveSpace) 36.dp else 0.dp
    val width by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = tween(durationMillis = AppMotion.ms(AppMotion.FAST_MS)),
        label = "managementSelectionSlotWidth"
    )
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = AppMotion.ms(AppMotion.FAST_MS)),
        label = "managementSelectionSlot"
    )
    Box(
        modifier = Modifier.width(if (animated) width else targetWidth),
        contentAlignment = Alignment.CenterStart
    ) {
        if (visible || progress > 0.01f) {
            AppManagementCheckbox(
                selected = selected,
                palette = palette,
                onToggleSelection = onToggleSelection.takeIf { visible },
                modifier = Modifier.graphicsLayer {
                    alpha = if (animated) progress else 1f
                    translationX = if (animated) (1f - progress) * -8.dp.toPx() else 0f
                }
            )
        }
    }
}

@Composable
private fun AppManagementCheckbox(
    selected: Boolean,
    palette: AppManagementPalette,
    onToggleSelection: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val checkedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = AppMotion.ms(AppMotion.FAST_MS)),
        label = "managementCheckboxChecked"
    )
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(AppShapes.rounded(8))
            .background(palette.settings.accent.copy(alpha = checkedProgress))
            .border(
                width = 1.2.dp,
                color = if (selected) {
                    palette.settings.accent
                } else {
                    palette.settings.secondaryText.copy(alpha = 0.46f)
                },
                shape = AppShapes.rounded(8)
            )
            .clickable(
                enabled = onToggleSelection != null,
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onToggleSelection?.invoke() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_check),
            contentDescription = null,
            tint = palette.settings.onAccent,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer {
                    alpha = checkedProgress
                }
        )
    }
}

@Composable
fun AppManagementMoreActionButton(
    actionsProvider: () -> List<AppManagementMenuAction>,
    palette: AppManagementPalette,
    modifier: Modifier = Modifier,
    iconRes: Int = R.drawable.ic_more_vert,
    contentDescription: String? = null,
    tint: Color = palette.settings.primaryText
) {
    var popupHandle by remember { mutableStateOf<ModernActionPopup.Handle?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            popupHandle?.dismiss()
            popupHandle = null
        }
    }
    // bugfix-0908f 尺寸单源：容器走 TopBarConfig 唯一口径（与主 Tab 同源）；
    // padding = (容器 − 图标)/2，使图标视觉尺寸 = actionIconSize（与 IconButton+Icon 同口径）
    val context = LocalContext.current
    val container = TopBarConfig.actionContainerSize(context)
    val iconSize = TopBarConfig.actionIconSize(context)
    AndroidView(
        factory = { ctx ->
            ImageButton(ctx).apply {
                val padDp = (container - iconSize) / 2f
                val padding = (padDp * ctx.resources.displayMetrics.density).toInt()
                background = null
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(padding, padding, padding, padding)
            }
        },
        update = { button ->
            button.setImageResource(iconRes)
            button.contentDescription = contentDescription
            button.setColorFilter(tint.toArgb())
            button.setOnClickListener { view ->
                val actions = actionsProvider().filter { it.text.isNotBlank() }
                if (actions.isEmpty()) return@setOnClickListener
                popupHandle = ModernActionPopup.show(
                    anchor = view,
                    actions = actions.map { action ->
                        ModernActionPopup.Action(
                            title = action.text.toString(),
                            checked = action.checked,
                            enabled = action.enabled,
                            // 顶栏包 §1.2 路径 B：图标双源必须同链透传（漏传 ⇒ 溢出条目静默无图标）
                            icon = action.icon,
                            iconRes = action.iconRes,
                            invoke = action.onClick
                        )
                    },
                    previousPopup = popupHandle
                )
            }
        },
        modifier = modifier.size(container.dp)
    )
}

@Composable
fun AppManagementIconAction(
    iconRes: Int,
    contentDescription: String?,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // bugfix-0908f 尺寸单源：容器/图标经 TopBarConfig 唯一口径（与主 Tab MainTopBarView 同源），
    // regular 顶栏包 36/20、default 34/18，×fontScale，禁止写死第二套基准
    val context = LocalContext.current
    val container = TopBarConfig.actionContainerSize(context)
    val iconSize = TopBarConfig.actionIconSize(context)
    IconButton(
        onClick = onClick,
        modifier = modifier.size(container.dp)
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize.dp)
        )
    }
}

@Composable
fun AppSettingSectionTitle(
    title: CharSequence?,
    palette: AppSettingPalette,
    modifier: Modifier = Modifier
) {
    if (title.isNullOrBlank()) return
    Text(
        text = title.toString(),
        // 组标题语义级（P2 3.11 / 4.2）：13sp Medium +0.2sp + 次级灰。
        // 原先用「bodyMedium + accent」——组标题是分区标签，不应与可点击强调元素抢视觉。
        color = palette.secondaryText,
        fontSize = MaterialTheme.typography.sectionTitle.fontSize,
        lineHeight = MaterialTheme.typography.sectionTitle.lineHeight,
        letterSpacing = MaterialTheme.typography.sectionTitle.letterSpacing,
        fontWeight = MaterialTheme.typography.sectionTitle.fontWeight,
        fontFamily = palette.titleFontFamily,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp)
    )
}

fun Modifier.appSettingPanelBackground(
    normalColor: Int,
    panelImage: Drawable?,
    borderColor: Int?,
    radiusPx: Float
): Modifier {
    return drawWithCache {
        val path = Path()
        val strokeWidth = 1f
        val inset = strokeWidth / 2f
        val rect = RectF(inset, inset, size.width - inset, size.height - inset)
        path.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
        // R43.5：bounds 与 size 同生命周期，随 drawWithCache 复用，避免每帧每卡分配 Rect
        val panelBounds = Rect(0, 0, size.width.toInt(), size.height.toInt())
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = normalColor
        }
        val strokePaint = borderColor?.let { color ->
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                this.strokeWidth = strokeWidth
                this.color = color
            }
        }
        onDrawBehind {
            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                nativeCanvas.drawPath(path, fillPaint)
                panelImage?.let { drawable ->
                    drawable.bounds = panelBounds
                    drawable.draw(nativeCanvas)
                }
                strokePaint?.let { nativeCanvas.drawPath(path, it) }
            }
        }
    }
}

fun Modifier.appSettingRowDecoration(
    pressed: Boolean,
    pressedColor: Int,
    dividerColor: Color,
    showDivider: Boolean,
    radiusPx: Float,
    isFirst: Boolean = false,
    isLast: Boolean,
    danger: Boolean = false,
    dangerColor: Color = Color.Transparent
): Modifier {
    return drawWithCache {
        val path = Path()
        val rect = RectF(0f, 0f, size.width, size.height)
        val top = if (isFirst) radiusPx else 0f
        val bottom = if (isLast) radiusPx else 0f
        path.addRoundRect(
            rect,
            floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom),
            Path.Direction.CW
        )
        val pressedPaint = if (pressed) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = pressedColor
            }
        } else {
            null
        }
        val dangerPaint = if (danger) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = dangerColor.copy(alpha = 0.10f).toArgb()
            }
        } else {
            null
        }
        val dividerInset = 16.dp.toPx()
        onDrawBehind {
            if (dangerPaint != null || pressedPaint != null) {
                drawIntoCanvas { canvas ->
                    val nativeCanvas = canvas.nativeCanvas
                    dangerPaint?.let { nativeCanvas.drawPath(path, it) }
                    pressedPaint?.let { nativeCanvas.drawPath(path, it) }
                }
            }
            if (showDivider) {
                val y = size.height - 1f
                drawLine(
                    color = dividerColor,
                    start = Offset(dividerInset, y),
                    end = Offset(size.width - dividerInset, y),
                    strokeWidth = 1f
                )
            }
        }
    }
}

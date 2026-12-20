package io.legado.app.ui.widget.compose

import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.Text
import io.legado.app.R
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.composeActionRadius
import io.legado.app.lib.theme.composePanelRadius
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardDefaults as MiuixCardDefaults
import top.yukonga.miuix.kmp.basic.Slider as MiuixSlider
import top.yukonga.miuix.kmp.basic.SliderDefaults as MiuixSliderDefaults
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch
import top.yukonga.miuix.kmp.basic.SwitchDefaults as MiuixSwitchDefaults
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.bodySecondary
import io.legado.app.ui.widget.components.AppElevation
import io.legado.app.ui.widget.components.AppMotion
import io.legado.app.ui.widget.components.contrastOn
import io.legado.app.utils.ColorUtils
import io.legado.app.ui.widget.components.AppShapes

private const val MIUIX_PANEL_ANIMATION_MS = 160
private const val MIUIX_PANEL_DISMISS_MS = MIUIX_PANEL_ANIMATION_MS + 20L

@Immutable
data class LegadoMiuixPalette(
    val accent: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val danger: Color,
    val onAccent: Color = Color.Unspecified,
    val panelRadius: Dp? = null,
    val actionRadius: Dp? = null,
    /**
     * 菜单/选择行「椭圆底」（AD-08）：token 归属「次级表面」= `tabBackgroundColor`
     * （`ui-standards/color.md` §六：chip/Tab/次级表面/悬停 走 tabBackgroundColor，**禁 mutedColor**；
     * mutedColor 只归底栏底 / 弹框输入底 / scrim）。
     * 默认取 [surfaceVariant] 保持既有构造点零改动。
     */
    val rowSurface: Color = surfaceVariant
) {
    /**
     * accent 底上的前景色（light-theme-contrast-fix 2.13）：
     * 未显式传入时按 accent 亮度自适应选黑白（浅 accent 白字隐形防御）；显式传入则尊重调用方。
     */
    val resolvedOnAccent: Color
        get() = if (onAccent == Color.Unspecified) contrastOn(accent) else onAccent
}

fun AppDialogStyle.toMiuixPalette(): LegadoMiuixPalette {
    return LegadoMiuixPalette(
        accent = accent,
        surface = surface,
        surfaceVariant = fieldSurface,
        primaryText = primaryText,
        secondaryText = secondaryText,
        danger = danger,
        onAccent = onAccent,
        panelRadius = panelRadius,
        actionRadius = actionRadius,
        rowSurface = rowSurface
    )
}

@Composable
fun LegadoResourceIcon(
    iconName: String,
    modifier: Modifier = Modifier,
    resType: String = "mipmap"
) {
    val context = LocalContext.current
    val resId = remember(iconName, resType) {
        context.resources.getIdentifier(iconName, resType, context.packageName)
    }
    if (resId == 0) return
    AndroidView(
        factory = { viewContext ->
            ImageView(viewContext).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
            }
        },
        update = { imageView ->
            imageView.setImageResource(resId)
        },
        modifier = modifier
    )
}

private fun canUseRealMiuix(): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
}

@Composable
fun LegadoMiuixCard(
    modifier: Modifier = Modifier,
    color: Color,
    contentColor: Color,
    cornerRadius: Dp,
    insidePadding: PaddingValues = PaddingValues(0.dp),
    /**
     * fallback（非 Miuix 环境）卡片阴影（P1 3.9）：默认 2dp 极轻阴影。
     *
     * 为什么需要：去掉描边后（AD-03）若卡片与背景亮度接近，边界会「糊」在一起；
     * 2dp 阴影提供最低成本的分离线索。弹层等已自带大阴影的宿主应显式传 0.dp，避免叠加。
     */
    elevationDp: Dp = AppElevation.CARD_DP.dp,
    /**
     * 叠加主题面板壁纸（设置/管理族卡片，P0 2.6 原语收敛）。
     * 开启后改走 `appSettingPanelBackground` 自绘路径（壁纸 + 圆角 + 可选描边）。
     */
    drawPanelImage: Boolean = false,
    /** 面板壁纸叠加强度（R40.5：弹框跟随 dialogAlpha；1f = 卡片默认不透明壁纸） */
    panelImageAlpha: Float = 1f,
    /** 主题面板描边色（null = 不画）；与 [drawPanelImage] 任一开启即走自绘路径 */
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    if (drawPanelImage || borderColor != null) {
        val context = LocalContext.current
        val radiusPx = with(LocalDensity.current) { cornerRadius.toPx() }
        val panelSyncVersion = io.legado.app.ui.theme.ThemeSync.version
        val panelImage = if (drawPanelImage) {
            remember(context, radiusPx, panelImageAlpha, panelSyncVersion) {
                UiCorner.panelImageDrawable(context, radiusPx, alphaMultiplier = panelImageAlpha)
            }
        } else {
            null
        }
        Column(
            modifier = modifier
                .appSettingPanelBackground(
                    normalColor = color.toArgb(),
                    panelImage = panelImage,
                    borderColor = borderColor?.toArgb(),
                    radiusPx = radiusPx
                )
                .padding(insidePadding),
            content = content
        )
        return
    }
    if (canUseRealMiuix()) {
        MiuixCard(
            modifier = modifier,
            cornerRadius = cornerRadius,
            insideMargin = insidePadding,
            colors = MiuixCardDefaults.defaultColors(
                color = color,
                contentColor = contentColor
            ),
            content = content
        )
        return
    }
    Surface(
        modifier = modifier.appEdgeHighlight(),
        shape = RoundedCornerShape(cornerRadius),
        color = color,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = elevationDp
    ) {
        Column(modifier = Modifier.padding(insidePadding), content = content)
    }
}

@Composable
fun LegadoMiuixActionButton(
    text: String,
    palette: LegadoMiuixPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    cornerRadius: Dp? = null,
    minWidth: Dp = 76.dp,
    minHeight: Dp = 40.dp,
    insidePadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
) {
    val resolvedCornerRadius = cornerRadius ?: palette.actionRadius ?: LocalContext.current.composeActionRadius()
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val effectiveMinHeight = minHeight.coerceAtLeast((40f * fontScale).dp)
    val background = when {
        primary -> palette.accent
        danger -> palette.danger.copy(alpha = 0.13f)
        else -> palette.surfaceVariant
    }
    val content = when {
        primary -> palette.resolvedOnAccent
        danger -> palette.danger
        else -> palette.primaryText
    }
    // 忙态自带转圈（对齐 AppPackageManageActionButton 的 F136① 范式）：长任务期间点击无视觉反馈
    // 会诱发重复提交；loading 与 enabled 由调用方成对传入（loading=true 时按禁用态渲染）。
    val buttonContent: @Composable () -> Unit = {
        if (loading) {
            CircularProgressIndicator(
                color = content,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            color = content,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            lineHeight = 20.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    if (canUseRealMiuix()) {
        MiuixButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            cornerRadius = resolvedCornerRadius,
            minWidth = minWidth,
            minHeight = effectiveMinHeight,
            insideMargin = insidePadding,
            colors = MiuixButtonDefaults.buttonColors(
                color = background,
                disabledColor = background.copy(alpha = 0.46f),
                contentColor = content,
                disabledContentColor = content.copy(alpha = 0.38f)
            )
        ) {
            buttonContent()
        }
        return
    }
    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = effectiveMinHeight)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(resolvedCornerRadius),
        color = background,
        contentColor = content,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = effectiveMinHeight)
                .padding(insidePadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            buttonContent()
        }
    }
}

@Composable
fun LegadoMiuixSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stroke: Color? = null,
    compact: Boolean = false
) {
    // stroke：仅未选中态描边（对齐原 BookshelfMiniSwitch 语义），双渲染路径共用同一 modifier
    // （miuix colors 无 stroke 槽，不能走 colors 参数）；compact：38x22dp mini 尺寸且关阴影
    // （复现原书架私有开关视觉，规避 E-Ink 下 shadow 永久灰圈）
    var switchModifier = modifier.shadow(
        elevation = if (compact) 0.dp else if (enabled) 3.dp else 1.dp,
        shape = AppShapes.Capsule,
        clip = false
    )
    if (stroke != null) {
        switchModifier = switchModifier.border(
            width = 1.dp,
            color = if (checked) Color.Transparent else stroke,
            shape = AppShapes.Capsule
        )
    }
    if (compact) {
        CompactMiuixSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            palette = palette,
            modifier = switchModifier,
            enabled = enabled
        )
        return
    }
    if (canUseRealMiuix()) {
        MiuixSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = switchModifier,
            colors = MiuixSwitchDefaults.switchColors(
                checkedThumbColor = palette.resolvedOnAccent,
                uncheckedThumbColor = palette.secondaryText.copy(alpha = 0.72f),
                disabledCheckedThumbColor = palette.resolvedOnAccent.copy(alpha = 0.42f),
                disabledUncheckedThumbColor = palette.secondaryText.copy(alpha = 0.32f),
                checkedTrackColor = palette.accent,
                uncheckedTrackColor = palette.surfaceVariant,
                disabledCheckedTrackColor = palette.accent.copy(alpha = 0.24f),
                disabledUncheckedTrackColor = palette.surfaceVariant.copy(alpha = 0.46f)
            )
        )
        return
    }
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = switchModifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = palette.resolvedOnAccent,
            uncheckedThumbColor = palette.secondaryText.copy(alpha = 0.72f),
            disabledCheckedThumbColor = palette.resolvedOnAccent.copy(alpha = 0.42f),
            disabledUncheckedThumbColor = palette.secondaryText.copy(alpha = 0.32f),
            checkedTrackColor = palette.accent,
            uncheckedTrackColor = palette.surfaceVariant,
            disabledCheckedTrackColor = palette.accent.copy(alpha = 0.24f),
            disabledUncheckedTrackColor = palette.surfaceVariant.copy(alpha = 0.46f)
        )
    )
}

/**
 * mini 自绘开关（compact 模式专用）：38x22dp 轨道 / 16dp thumb / 无阴影，复现原
 * BookshelfMiniSwitch 视觉。库 Switch 尺寸固定无法经 colors 缩放，故 compact 走自绘。
 * 语义：toggleable(role=Switch)（自绘无内层 Switch，需自带点击与语义）；thumb 颜色
 * 与标准路径一致取 resolvedOnAccent 自适应黑白（浅 accent 下对比度改善）。
 */
@Composable
private fun CompactMiuixSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val trackWidth = 38.dp
    val trackHeight = 22.dp
    val thumbSize = 16.dp
    val thumbPadding = 3.dp
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbSize - thumbPadding else thumbPadding,
        animationSpec = tween(durationMillis = AppMotion.ms(AppMotion.FAST_MS)),
        label = "compactSwitchThumb"
    )
    Box(
        modifier = modifier
            .width(trackWidth)
            .height(trackHeight)
            .clip(AppShapes.Capsule)
            .background(
                if (checked) {
                    if (enabled) palette.accent else palette.accent.copy(alpha = 0.24f)
                } else {
                    if (enabled) palette.surfaceVariant else palette.surfaceVariant.copy(alpha = 0.46f)
                }
            )
            .then(
                if (enabled) {
                    Modifier.toggleable(
                        value = checked,
                        role = Role.Switch,
                        onValueChange = onCheckedChange
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Box(
            modifier = Modifier
                .size(thumbSize)
                .offset(x = thumbOffset, y = thumbPadding)
                .clip(CircleShape)
                .background(palette.resolvedOnAccent)
        )
    }
}

@Composable
fun LegadoMiuixSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null
) {
    if (canUseRealMiuix()) {
        MiuixSlider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            modifier = modifier.fillMaxWidth(),
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            colors = MiuixSliderDefaults.sliderColors(
                foregroundColor = palette.accent,
                disabledForegroundColor = palette.accent.copy(alpha = 0.28f),
                backgroundColor = palette.surfaceVariant,
                disabledBackgroundColor = palette.surfaceVariant.copy(alpha = 0.44f),
                thumbColor = palette.resolvedOnAccent,
                disabledThumbColor = palette.resolvedOnAccent.copy(alpha = 0.42f),
                keyPointColor = palette.secondaryText.copy(alpha = 0.32f),
                keyPointForegroundColor = palette.resolvedOnAccent.copy(alpha = 0.68f)
            )
        )
        return
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.fillMaxWidth(),
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        colors = SliderDefaults.colors(
            activeTrackColor = palette.accent,
            inactiveTrackColor = palette.surfaceVariant,
            thumbColor = palette.resolvedOnAccent,
            activeTickColor = palette.resolvedOnAccent.copy(alpha = 0.72f),
            inactiveTickColor = palette.secondaryText.copy(alpha = 0.32f),
            disabledActiveTrackColor = palette.accent.copy(alpha = 0.28f),
            disabledInactiveTrackColor = palette.surfaceVariant.copy(alpha = 0.44f),
            disabledThumbColor = palette.resolvedOnAccent.copy(alpha = 0.42f),
            disabledActiveTickColor = palette.resolvedOnAccent.copy(alpha = 0.34f),
            disabledInactiveTickColor = palette.secondaryText.copy(alpha = 0.18f)
        )
    )
}

@Composable
fun AppThemedStepperSlider(
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    step: Int = 1,
    trackHeight: Dp = 34.dp,
    thumbSize: Dp = 26.dp,
    endpointWidth: Dp = 30.dp,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val safeStep = step.coerceAtLeast(1)
    val clampedValue = value.coerceIn(range)
    val rangeSize = (range.last - range.first).coerceAtLeast(1)
    val fraction = ((clampedValue - range.first).toFloat() / rangeSize).coerceIn(0f, 1f)
    val latestValue by rememberUpdatedState(clampedValue)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val endpointWidthPx = with(density) { endpointWidth.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(trackHeight)
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val thumbSizePx = with(density) { thumbSize.toPx() }
        val centerStartPx = (heightPx / 2f).coerceAtMost(widthPx / 2f)
        val centerEndPx = (widthPx - heightPx / 2f).coerceAtLeast(centerStartPx)
        val usablePx = (centerEndPx - centerStartPx).coerceAtLeast(1f)
        val thumbOffsetPx = (
            centerStartPx + usablePx * fraction - thumbSizePx / 2f
            ).roundToInt()

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(range, safeStep, enabled) {
                    if (!enabled) {
                        return@pointerInput
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val width = size.width.toFloat()
                        val centerStart = (size.height / 2f).coerceAtMost(width / 2f)
                        val centerEnd = (width - size.height / 2f).coerceAtLeast(centerStart)
                        val usable = (centerEnd - centerStart).coerceAtLeast(1f)
                        val touchSlop = viewConfiguration.touchSlop
                        var currentValue = latestValue
                        var didChange = false
                        var totalX = 0f
                        var totalY = 0f
                        var dragging = false

                        fun steppedValue(rawValue: Float, atStart: Boolean, atEnd: Boolean): Int {
                            if (atStart) return range.first
                            if (atEnd) return range.last
                            val stepped = range.first + (
                                (rawValue - range.first) / safeStep
                                ).roundToInt() * safeStep
                            return stepped.coerceIn(range)
                        }

                        fun valueForPosition(x: Float): Int {
                            val clamped = x.coerceIn(centerStart, centerEnd)
                            val atStart = clamped <= centerStart
                            val atEnd = clamped >= centerEnd
                            val rawValue = range.first + ((clamped - centerStart) / usable) *
                                (range.last - range.first)
                            return steppedValue(rawValue, atStart = atStart, atEnd = atEnd)
                        }

                        fun applyValue(value: Int) {
                            val next = value.coerceIn(range)
                            if (next != currentValue) {
                                currentValue = next
                                didChange = true
                                latestOnValueChange(next)
                            }
                        }

                        fun applyPosition(x: Float) {
                            applyValue(valueForPosition(x))
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            totalX += delta.x
                            totalY += delta.y
                            if (!dragging && abs(totalX) > touchSlop && abs(totalX) > abs(totalY)) {
                                dragging = true
                            }
                            if (dragging) {
                                applyPosition(change.position.x)
                                change.consume()
                            }
                        }

                        if (!dragging) {
                            when {
                                down.position.x <= endpointWidthPx -> {
                                    applyValue((currentValue - safeStep).coerceIn(range))
                                }

                                down.position.x >= size.width - endpointWidthPx -> {
                                    applyValue((currentValue + safeStep).coerceIn(range))
                                }

                                else -> applyPosition(down.position.x)
                            }
                        }

                        if (didChange) {
                            latestOnValueChangeFinished?.invoke()
                        }
                    }
                },
            shape = CircleShape,
            color = if (enabled) {
                palette.surfaceVariant
            } else {
                palette.surfaceVariant.copy(alpha = 0.46f)
            },
            contentColor = palette.primaryText,
            tonalElevation = 0.dp,
            shadowElevation = if (enabled) 1.dp else 0.dp
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StepperEndpointText(
                        text = "-",
                        enabled = enabled && clampedValue > range.first,
                        palette = palette,
                        modifier = Modifier.width(endpointWidth)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    StepperEndpointText(
                        text = "+",
                        enabled = enabled && clampedValue < range.last,
                        palette = palette,
                        modifier = Modifier.width(endpointWidth)
                    )
                }
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(thumbOffsetPx, 0) }
                        .size(thumbSize),
                    shape = CircleShape,
                    color = if (enabled) palette.surface else palette.surface.copy(alpha = 0.62f),
                    contentColor = palette.primaryText,
                    tonalElevation = 0.dp,
                    shadowElevation = if (enabled) 3.dp else 0.dp
                ) {}
            }
        }
    }
}

@Composable
private fun StepperEndpointText(
    text: String,
    enabled: Boolean,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            // U63：步进端点必须与轨道（surfaceVariant）保持可读对比度；
            // 原 palette.accent 在 #8A85A0 轨道上仅 1.48，改用黑白择优（≥4.5）。
            color = if (enabled) {
                Color(ColorUtils.contrastOnColor(palette.surfaceVariant.toArgb()))
            } else {
                palette.secondaryText.copy(alpha = 0.36f)
            },
            fontSize = MaterialTheme.typography.bodyLarge.fontSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun LegadoMiuixFloatingPanel(
    visible: Boolean,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    width: Dp = 304.dp,
    cornerRadius: Dp? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val resolvedCornerRadius = cornerRadius ?: palette.panelRadius ?: LocalContext.current.composePanelRadius()
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = MIUIX_PANEL_ANIMATION_MS),
        label = "legadoMiuixFloatingPanel"
    )
    Surface(
        modifier = modifier
            .width(width)
            .graphicsLayer {
                alpha = progress
                scaleX = 0.96f + 0.04f * progress
                scaleY = 0.96f + 0.04f * progress
                translationY = (1f - progress) * 12f
            },
        shape = RoundedCornerShape(resolvedCornerRadius),
        color = palette.surface,
        contentColor = palette.primaryText,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun LegadoMiuixChoiceRow(
    text: String,
    selected: Boolean,
    palette: LegadoMiuixPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    minHeight: Dp = 40.dp,
    compact: Boolean = false,
    showSelectedMark: Boolean = true,
    enabled: Boolean = true,
    leadingIconName: String? = null,
    textAlign: TextAlign = TextAlign.Center,
    // H16（菜单统一）：ImageVector 直绘图标（与 leadingIconName 互斥，MenuAction 场景用），
    // tint=条目内容色覆盖（危险项 danger 红等），null 时回落选中/常规语义色
    leadingIcon: ImageVector? = null,
    // 顶栏包 §1.2（2026-09-25）：drawable 资源源图标（与 leadingIcon / leadingIconName 三者互斥，
    // 优先级 icon > iconRes > iconName）。补齐原因：MenuAction 是「双源」模型（icon 与 iconRes 二选一），
    // 而本组件原只接 ImageVector ⇒ **iconRes-only 动作静默无图标**（顶栏一级路径正确、溢出路径丢失）。
    leadingIconRes: Int? = null,
    tint: Color? = null
) {
    val actionRadius = palette.actionRadius ?: LocalContext.current.composeActionRadius()
    val contentAlpha = if (enabled) 1f else 0.42f
    val selectedColor = palette.accent.copy(alpha = contentAlpha)
    val primaryColor = palette.primaryText.copy(alpha = contentAlpha)
    val effectiveColor = tint ?: if (selected) selectedColor else primaryColor
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeight)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(actionRadius),
        color = if (selected) palette.accent.copy(alpha = 0.14f) else palette.rowSurface,
        contentColor = effectiveColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(
                    horizontal = if (compact) 11.dp else 13.dp,
                    vertical = if (compact) 7.dp else 9.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = tint ?: LocalContentColor.current,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(if (compact) 9.dp else 12.dp))
            } else if (leadingIconRes != null) {
                // 顶栏包 §1.2：drawable 源与 ImageVector 源**同尺寸同间距**（口径逐字对齐上面分支）
                Icon(
                    painter = painterResource(leadingIconRes),
                    contentDescription = null,
                    tint = tint ?: LocalContentColor.current,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(if (compact) 9.dp else 12.dp))
            } else {
                leadingIconName?.let { iconName ->
                    LegadoResourceIcon(
                        iconName = iconName,
                        modifier = Modifier.size(if (compact) 28.dp else 34.dp)
                    )
                    Spacer(modifier = Modifier.width(if (compact) 9.dp else 12.dp))
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = when (textAlign) {
                    TextAlign.Start, TextAlign.Left -> Alignment.Start
                    TextAlign.End, TextAlign.Right -> Alignment.End
                    else -> Alignment.CenterHorizontally
                }
            ) {
                Text(
                    text = text,
                    color = effectiveColor,
                    textAlign = textAlign,
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = if (compact) 13.sp else 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = it,
                        color = palette.secondaryText.copy(alpha = contentAlpha),
                        fontSize = MaterialTheme.typography.labelSmall.fontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (showSelectedMark) {
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .then(
                            if (selected) Modifier.background(selectedColor)
                            else Modifier.border(1.5.dp, primaryColor.copy(alpha = 0.4f), CircleShape)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                // 选中点内芯按选中色亮度自适应（light-theme-contrast-fix 2.16）
                                .background(contrastOn(selectedColor).copy(alpha = 0.94f))
                        )
                    }
                }
            }
        }
    }
}

private object LegadoMiuixCenterPopupPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val x = ((windowSize.width - popupContentSize.width) / 2)
            .coerceIn(0, max(0, windowSize.width - popupContentSize.width))
        val y = ((windowSize.height - popupContentSize.height) / 2)
            .coerceIn(0, max(0, windowSize.height - popupContentSize.height))
        return IntOffset(x, y)
    }
}

@Composable
fun <T> LegadoMiuixSelectField(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    optionDescription: ((T) -> String)? = null,
    onSelected: (T) -> Unit,
    palette: LegadoMiuixPalette,
    modifier: Modifier = Modifier,
    cornerRadius: Dp? = null,
    compact: Boolean = false,
    showSelectedMark: Boolean = true,
    popupTitle: String? = label,
    popupWidth: Dp = 304.dp
) {
    val resolvedCornerRadius = cornerRadius ?: palette.actionRadius ?: LocalContext.current.composeActionRadius()
    var expanded by remember { mutableStateOf(false) }
    var panelVisible by remember { mutableStateOf(false) }
    var transitionVersion by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    fun dismissOptions() {
        val version = ++transitionVersion
        panelVisible = false
        scope.launch {
            delay(MIUIX_PANEL_DISMISS_MS)
            if (transitionVersion == version) {
                expanded = false
            }
        }
    }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "miuixSelectArrow"
    )
    val labelSpacing = if (compact) 5.dp else 7.dp
    val fieldHorizontalPadding = if (compact) 12.dp else 13.dp
    val fieldVerticalPadding = if (compact) 9.dp else 11.dp
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(labelSpacing)
    ) {
        Text(
            text = label,
            color = palette.secondaryText,
            fontSize = MaterialTheme.typography.bodySmall.fontSize,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        LegadoMiuixCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (expanded) {
                        dismissOptions()
                    } else {
                        transitionVersion++
                        expanded = true
                    }
            },
            color = palette.surface,
            contentColor = palette.primaryText,
            cornerRadius = resolvedCornerRadius,
            insidePadding = PaddingValues(
                horizontal = fieldHorizontalPadding,
                vertical = fieldVerticalPadding
            )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = optionLabel(selected),
                        color = palette.primaryText,
                        fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    optionDescription?.invoke(selected)?.takeIf { it.isNotBlank() }?.let {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = it,
                            color = palette.secondaryText,
                            fontSize = MaterialTheme.typography.labelSmall.fontSize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier.width(30.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_expand_more),
                        contentDescription = null,
                        tint = palette.secondaryText,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = arrowRotation }
                    )
                }
            }
        }
    }
    if (expanded) {
        Popup(
            popupPositionProvider = LegadoMiuixCenterPopupPositionProvider,
            onDismissRequest = { dismissOptions() },
            properties = PopupProperties(focusable = true)
        ) {
            LaunchedEffect(Unit) {
                panelVisible = true
            }
            LegadoMiuixFloatingPanel(
                visible = panelVisible,
                palette = palette,
                width = popupWidth,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
            ) {
                popupTitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        color = palette.primaryText,
                        fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.forEach { option ->
                        val isSelected = option == selected
                        LegadoMiuixChoiceRow(
                            text = optionLabel(option),
                            selected = isSelected,
                            palette = palette,
                            onClick = {
                                onSelected(option)
                                dismissOptions()
                            },
                            description = optionDescription?.invoke(option),
                            minHeight = if (compact) 38.dp else 42.dp,
                            compact = compact,
                            showSelectedMark = showSelectedMark
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LegadoMiuixSection(
    title: String,
    palette: LegadoMiuixPalette,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    LegadoMiuixCard(
        modifier = modifier.fillMaxWidth(),
        color = palette.surfaceVariant,
        contentColor = palette.primaryText,
        cornerRadius = cornerRadius,
        insidePadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = title,
            color = palette.accent,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        content()
    }
}

@Composable
fun LegadoMiuixActionRow(
    text: String,
    palette: LegadoMiuixPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    danger: Boolean = false,
    cornerRadius: Dp? = null
) {
    val resolvedCornerRadius = cornerRadius ?: palette.actionRadius ?: LocalContext.current.composeActionRadius()
    LegadoMiuixCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = if (danger) palette.danger.copy(alpha = 0.12f) else palette.surfaceVariant,
        contentColor = if (danger) palette.danger else palette.primaryText,
        cornerRadius = resolvedCornerRadius,
        insidePadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Column {
            Text(
                text = text,
                color = if (danger) palette.danger else palette.primaryText,
                fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            description?.takeIf { it.isNotBlank() }?.let {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = it,
                    color = palette.secondaryText,
                    fontSize = MaterialTheme.typography.labelSmall.fontSize,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

package io.legado.app.ui.config.appearance

import android.graphics.drawable.ColorDrawable
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.R
import io.legado.app.help.config.AppearanceKit
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.AppearanceKitType
import io.legado.app.help.config.ThemePackageManager
import io.legado.app.help.glide.ImageLoader
import io.legado.app.ui.theme.ResponsiveColumns
import io.legado.app.ui.theme.labelXSmall
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppSettingSectionTitle
import io.legado.app.ui.widget.compose.releaseComposeImage
import splitties.init.appCtx
import java.io.File

/**
 * 「一键换装」套装区（decoration-center-20261204）。
 *
 * 从 `AppearanceKitActivity` 原样抽取，供装扮中心 Hub 与套装管理页共用同一视觉与取色口径
 * （门禁 G-02：禁止硬编码颜色，色值全部来自主题配置或 palette）。
 */

/** 套件网格行数（向上取整；空列表=0，列数非法按 1 列兜底）。 */
internal fun kitGridRowCount(itemCount: Int, columns: Int): Int {
    if (itemCount <= 0) return 0
    val safeColumns = if (columns <= 0) 1 else columns
    return (itemCount + safeColumns - 1) / safeColumns
}

internal data class KitPreviewData(
    val backgroundColor: Int,
    val primaryColor: Int,
    val accentColor: Int,
    val cardColor: Int,
    val bottomColor: Int,
    val backgroundPath: String?,
    val signature: ObjectKey?
) {
    companion object {
        fun default(): KitPreviewData {
            return KitPreviewData(
                backgroundColor = android.graphics.Color.rgb(246, 247, 249),
                primaryColor = android.graphics.Color.rgb(42, 46, 52),
                accentColor = android.graphics.Color.rgb(80, 120, 220),
                cardColor = android.graphics.Color.WHITE,
                bottomColor = android.graphics.Color.rgb(236, 238, 242),
                backgroundPath = null,
                signature = null
            )
        }
    }
}

/** 读取套装预览数据（主题包配置 + 背景图签名 `path:length:lastModified`）。 */
internal suspend fun buildKitPreview(kit: AppearanceKit): KitPreviewData {
    val binding = kit.binding
    val themeRef = binding?.dayTheme ?: binding?.nightTheme
    val isNight = binding?.dayTheme == null && binding?.nightTheme != null
    val entry = themeRef?.let { ref ->
        ThemePackageManager.loadLocalOnly(isNight).firstOrNull {
            it.dirName == ref.dirName || it.packageInfo.name == ref.name
        }
    }
    val config = entry?.let {
        runCatching { ThemePackageManager.getConfig(it) }.getOrNull()
    }
    val darkFallback = kit.id == AppearanceKitManager.KIT_SIDEBAR || isNight
    val accentFallback = ContextCompat.getColor(appCtx, R.color.accent)
    val backgroundColor = config?.backgroundColor.toPreviewColor(darkFallback, accentFallback)
    val primaryColor = config?.primaryColor.toPreviewColor(darkFallback, accentFallback)
    val accentColor =
        config?.accentColor.toPreviewColor(darkFallback, accentFallback, defaultAccent = true)
    val bottomColor = config?.bottomBackground.toPreviewColor(darkFallback, accentFallback)
    val cardColor = config?.cardColor.toOptionalPreviewColor() ?: bottomColor
    val backgroundPath = config?.backgroundImgPath?.takeIf { it.isNotBlank() } ?: kit.previewPath
    val signature = backgroundPath
        ?.takeIf { !it.startsWith("http", ignoreCase = true) }
        ?.let { path ->
            val file = File(path)
            if (file.exists()) {
                ObjectKey("${file.absolutePath}:${file.length()}:${file.lastModified()}")
            } else {
                null
            }
        }
    return KitPreviewData(
        backgroundColor = backgroundColor,
        primaryColor = primaryColor,
        accentColor = accentColor,
        cardColor = cardColor,
        bottomColor = bottomColor,
        backgroundPath = backgroundPath,
        signature = signature
    )
}

private fun String?.toPreviewColor(
    isNight: Boolean,
    accentFallback: Int,
    defaultAccent: Boolean = false
): Int {
    return runCatching {
        val value = this?.trim().orEmpty()
        val normalized = if (value.startsWith("#")) value else "#$value"
        normalized.toColorInt()
    }.getOrElse {
        when {
            defaultAccent -> accentFallback
            isNight -> android.graphics.Color.rgb(26, 28, 32)
            else -> android.graphics.Color.rgb(246, 247, 249)
        }
    }
}

private fun String?.toOptionalPreviewColor(): Int? {
    val value = this?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return runCatching {
        val normalized = if (value.startsWith("#")) value else "#$value"
        normalized.toColorInt()
    }.getOrNull()
}

/** 套装区（标题 + 响应式网格）。 */
@Composable
internal fun AppearanceKitSection(
    title: String,
    palette: AppManagementPalette,
    kits: List<AppearanceKit>,
    previews: Map<String, KitPreviewData>,
    currentKitId: String,
    onApply: (AppearanceKit) -> Unit,
    onEdit: (AppearanceKit) -> Unit,
    onDelete: (AppearanceKit) -> Unit,
    modifier: Modifier = Modifier,
    manageLabel: String? = null,
    onManageClick: (() -> Unit)? = null,
    /** Delta v2.1：Hub 用单行横滑紧凑卡；套装管理页保持响应式网格（默认 false）。 */
    compact: Boolean = false
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                AppSettingSectionTitle(title = title, palette = palette.settings)
            }
            if (manageLabel != null && onManageClick != null) {
                Text(
                    text = manageLabel,
                    color = palette.settings.accent,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    modifier = Modifier
                        .clickable(onClick = onManageClick)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        if (kits.isEmpty()) {
            Text(
                text = stringResource(R.string.decoration_empty_kits),
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
            )
            return@Column
        }
        if (compact) {
            // Delta v2.1：Hub 单行横滑（122×150），540dp 宽可同屏约 4 张
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                lazyRowItems(kits, key = { it.id }) { kit ->
                    AppearanceKitCard(
                        kit = kit,
                        preview = previews[kit.id] ?: KitPreviewData.default(),
                        active = kit.id == currentKitId,
                        palette = palette,
                        onClick = { if (kit.id != currentKitId) onApply(kit) },
                        onLongClick = if (kit.type == AppearanceKitType.IMPORTED_THEME) {
                            { onEdit(kit) }
                        } else {
                            null
                        },
                        compact = true,
                        modifier = Modifier.width(122.dp)
                    )
                }
            }
            return@Column
        }
        // 8F.7.2 响应式列数：宽屏且字号未放大时 2 列，其余单列；行高按实际列数折算
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val gridColumns = ResponsiveColumns.columns(
                maxWidth = maxWidth,
                fontScale = LocalDensity.current.fontScale
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(gridColumns),
                modifier = Modifier
                    .fillMaxWidth()
                    .height((kitGridRowCount(kits.size, gridColumns) * 214).dp),
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                userScrollEnabled = false
            ) {
                items(kits, key = { it.id }) { kit ->
                    AppearanceKitCard(
                        kit = kit,
                        preview = previews[kit.id] ?: KitPreviewData.default(),
                        active = kit.id == currentKitId,
                        palette = palette,
                        onClick = { if (kit.id != currentKitId) onApply(kit) },
                        onLongClick = if (kit.type == AppearanceKitType.IMPORTED_THEME) {
                            { onEdit(kit) }
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppearanceKitCard(
    kit: AppearanceKit,
    preview: KitPreviewData,
    active: Boolean,
    palette: AppManagementPalette,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compact) 150.dp else 206.dp)
            .clip(RoundedCornerShape(palette.miuix.panelRadius ?: 14.dp))
            .background(if (pressed) Color(palette.settings.rowPressed) else Color(palette.settings.row))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(if (compact) 8.dp else 9.dp)
    ) {
        AppearanceKitPreview(
            preview = preview,
            active = active,
            palette = palette,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 70.dp else 104.dp)
        )
        Spacer(modifier = Modifier.height(if (compact) 5.dp else 8.dp))
        Text(
            text = kit.name,
            color = palette.settings.primaryText,
            fontSize = if (compact) {
                MaterialTheme.typography.bodySmall.fontSize
            } else {
                MaterialTheme.typography.bodyMedium.fontSize
            },
            lineHeight = if (compact) 16.sp else 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(if (compact) 2.dp else 4.dp))
        Text(
            text = kit.summary,
            color = palette.settings.secondaryText,
            fontSize = MaterialTheme.typography.labelSmall.fontSize,
            lineHeight = if (compact) 13.sp else 15.sp,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.weight(1f))
        if (!compact) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(preview.primaryColor, preview.accentColor, preview.cardColor, preview.bottomColor)
                    .forEach {
                        Box(
                            modifier = Modifier
                                .size(width = 18.dp, height = 8.dp)
                                .clip(AppShapes.rounded(4))
                                .background(Color(it))
                        )
                    }
            }
        }
    }
}

@Composable
private fun AppearanceKitPreview(
    preview: KitPreviewData,
    active: Boolean,
    palette: AppManagementPalette,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(palette.miuix.panelRadius ?: 12.dp))
            .background(Color(preview.backgroundColor))
    ) {
        AndroidView(
            factory = { context ->
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = context.getString(R.string.background_image)
                }
            },
            update = { imageView ->
                imageView.setBackgroundColor(preview.backgroundColor)
                val path = preview.backgroundPath?.takeIf { it.isNotBlank() }
                val loadTag = "${path.orEmpty()}|${preview.backgroundColor}|${preview.signature}"
                if (imageView.tag != loadTag) {
                    imageView.tag = loadTag
                    imageView.releaseComposeImage()
                    if (path != null) {
                        val appContext = imageView.context.applicationContext ?: imageView.context
                        val request = ImageLoader.load(appContext, path)
                            .centerCrop()
                            .error(ColorDrawable(preview.backgroundColor))
                        preview.signature?.let { request.signature(it) }
                        request.into(imageView)
                    }
                }
            },
            onRelease = { it.releaseComposeImage() },
            modifier = Modifier.fillMaxSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(9.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (active) {
                    Surface(
                        shape = AppShapes.Capsule,
                        color = palette.settings.accent.copy(alpha = 0.92f),
                        contentColor = palette.settings.onAccent,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Text(
                            text = stringResource(R.string.theme_applied_state),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = palette.settings.onAccent,
                            fontSize = MaterialTheme.typography.labelXSmall.fontSize,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(24.dp)
                        .clip(AppShapes.rounded(8))
                        .background(Color(preview.cardColor).copy(alpha = 0.86f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(15.dp)
                        .clip(AppShapes.rounded(8))
                        .background(Color(preview.bottomColor).copy(alpha = 0.90f))
                )
            }
        }
    }
}

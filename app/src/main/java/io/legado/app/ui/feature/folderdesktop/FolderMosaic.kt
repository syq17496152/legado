package io.legado.app.ui.feature.folderdesktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.image.CoverImageView

/**
 * 文件夹卡片：自定义封面 > 主题文件夹封面（R42 / FolderCoverManager）> N×N 拼图 > 文件夹图标。
 *
 * 组件内部微间距/圆角按 2×2=6/5、3×3=4/4、4×4=3/3 固定（非页面级 spacing token）。
 */
@Composable
fun FolderMosaic(
    label: String,
    items: List<FolderMosaicItem>,
    gridSize: Int,
    modifier: Modifier = Modifier,
    customCover: String? = null,
    /** 玻璃模式：容器背衬置透明让卡片玻璃可见；首字瓦片仍用可读性下限底色。 */
    glassActive: Boolean = false,
    /** R45：文件夹稳定 key（带页面前缀）与展示序号，用于文件夹封面集合按模式取图。 */
    folderKey: String? = null,
    folderIndex: Int = -1,
) {
    val themeUiPalette = rememberThemeUiPalette()
    val settingPalette = rememberAppSettingPalette()
    // 拼图瓦片背衬应用可读性下限（玻璃主题低透明度下不漏底/不糊字）
    val tileBg = readableSurface(themeUiPalette.cardColor)
    val containerBg = if (glassActive) Color.Transparent else tileBg
    val normalized = gridSize.coerceIn(2, 4)

    // R42/R45：主题套件携带的文件夹封面集合（按模式/文件夹序号取图；未启用/失效回落拼图/图标）
    // 读取 ThemeSync.version 建立 Compose 失效依赖：外观细节改模式/指定/集合后即时重组重算
    val coverSyncVersion = io.legado.app.ui.theme.ThemeSync.version
    val themeFolderCover = if (coverSyncVersion >= 0L) {
        FolderCoverManager.currentCoverPath(AppConfig.isNightTheme, folderKey, folderIndex)
    } else {
        null
    }
    val effectiveCover = FolderCoverManager.resolveFolderCoverPath(customCover, themeFolderCover)
    if (!effectiveCover.isNullOrBlank()) {
        BookCoverImage(
            path = effectiveCover,
            name = label,
            author = null,
            sourceOrigin = null,
            modifier = modifier.fillMaxSize(),
            style = CoverImageView.CoverStyle.DETAIL,
            loadOnlyWifi = false,
            // 文件夹拼图属小尺寸格：走缩略图缓存，避免大量封面全尺寸解码（9.4 性能）
            preferThumb = true,
            allowNameOverlay = false,
            fillBounds = true,
        )
        return
    }

    val slots = mosaicSlots(items, normalized)
    if (slots.all { it == null }) {
        // A+C：玻璃模式下空文件夹不再铺不透明背衬，保留父级玻璃 tint 透出壁纸
        Box(
            modifier = modifier.fillMaxSize().then(
                if (glassActive) Modifier else Modifier.background(tileBg)
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = null,
                tint = settingPalette.secondaryText,
                modifier = Modifier.fillMaxWidth(0.32f),
            )
        }
        return
    }

    val padding = when (normalized) {
        2 -> 6.dp
        3 -> 4.dp
        else -> 3.dp
    }
    val gap = when (normalized) {
        2 -> 5.dp
        3 -> 4.dp
        else -> 3.dp
    }
    val cellRadius = mosaicCellRadiusDp(normalized).dp
    val tileFontSize = when (normalized) {
        2 -> 9.sp
        3 -> 7.sp
        else -> 6.sp
    }

    Column(
        modifier = modifier.fillMaxSize().background(containerBg).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        repeat(normalized) { row ->
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                repeat(normalized) { column ->
                    val item = slots.getOrNull(row * normalized + column)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .clip(RoundedCornerShape(cellRadius)),
                    ) {
                        if (item != null) {
                            MosaicCell(
                                item = item,
                                label = label,
                                fontSize = tileFontSize,
                                tileBg = tileBg,
                                tileText = settingPalette.secondaryText,
                                cellRadius = cellRadius,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MosaicCell(
    item: FolderMosaicItem,
    label: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    tileBg: Color,
    tileText: Color,
    cellRadius: Dp,
) {
    val imagePath = item.cover ?: item.icon
    if (!imagePath.isNullOrBlank()) {
        BookCoverImage(
            path = imagePath,
            name = item.tileText ?: label,
            author = null,
            sourceOrigin = null,
            modifier = Modifier.fillMaxSize(),
            style = CoverImageView.CoverStyle.DETAIL,
            loadOnlyWifi = false,
            // 文件夹拼图属小尺寸格：走缩略图缓存，避免大量封面全尺寸解码（9.4 性能）
            preferThumb = true,
            allowNameOverlay = false,
            fillBounds = true,
            // 与父级格子同圆角：避免 DETAIL 的 12dp 在小格子里把图标切成圆形
            cornerRadius = cellRadius,
        )
        return
    }
    val text = item.tileText?.trim()?.firstOrNull()?.uppercase()
        ?: androidx.compose.ui.res.stringResource(io.legado.app.R.string.folder_tile_fallback)
    Box(
        modifier = Modifier.fillMaxSize().background(tileBg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = tileText,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/**
 * 拼图格子圆角（dp）：2×2=5、3×3=4、4×4=3，越界按 2/4 档位钳制。
 *
 * 必须显著小于封面详情风格（12dp）——小格子里 12dp 会把图标切成圆形，
 * 纯函数便于单测锁定档位（R-04 配对测试）。
 */
internal fun mosaicCellRadiusDp(gridSize: Int): Float = when (gridSize.coerceIn(2, 4)) {
    2 -> 5f
    3 -> 4f
    else -> 3f
}

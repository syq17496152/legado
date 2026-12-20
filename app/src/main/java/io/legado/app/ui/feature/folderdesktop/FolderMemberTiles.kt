package io.legado.app.ui.feature.folderdesktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.image.CoverImageView

/** 小图标成员（订阅源）：图标固定 50dp + 名称在下方，保持与源列表一致的视觉尺寸。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderIconTile(
    item: FolderMosaicItem,
    coverBg: Color,
    insertion: FolderDropZone? = null,
    modifier: Modifier = Modifier,
) {
    val settingPalette = rememberAppSettingPalette()
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(AppShapes.Chip)
                .background(coverBg),
        ) {
            val imagePath = item.cover ?: item.icon
            if (!imagePath.isNullOrBlank()) {
                BookCoverImage(
                    path = imagePath,
                    name = item.tileText,
                    author = null,
                    sourceOrigin = null,
                    modifier = Modifier.fillMaxSize(),
                    style = CoverImageView.CoverStyle.DETAIL,
                    loadOnlyWifi = false,
                    // 面板成员同为小尺寸：走缩略图缓存（9.4 性能）
                    preferThumb = true,
                    allowNameOverlay = true,
                    fillBounds = true,
                    // 与父级 8dp 裁剪同径：否则阴影仍按 DETAIL 12dp 清除，四角露黑（audit-202610）
                    cornerRadius = folderMemberTileRadiusDp().dp,
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = item.tileText?.trim()?.firstOrNull()?.uppercase()
                            ?: stringResource(R.string.folder_tile_fallback),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // 插入指示：提示成员将落在目标前/后
            if (insertion != null) {
                Box(
                    modifier = Modifier
                        .align(
                            if (insertion == FolderDropZone.Before) Alignment.CenterStart
                            else Alignment.CenterEnd
                        )
                        .padding(vertical = 4.dp, horizontal = 1.dp)
                        .width(3.dp)
                        .fillMaxHeight(0.72f)
                        .clip(AppShapes.rounded(2))
                        .background(settingPalette.accent),
                )
            }
        }
        Text(
            text = item.tileText.orEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = settingPalette.primaryText,
            fontSize = 12.sp,
            fontFamily = FontFamily(context.titleTypeface()),
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderMemberTile(
    item: FolderMosaicItem,
    coverBg: Color,
    insertion: FolderDropZone? = null,
    modifier: Modifier = Modifier,
) {
    val settingPalette = rememberAppSettingPalette()
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(AppShapes.Chip)
                .background(coverBg),
        ) {
            val imagePath = item.cover ?: item.icon
            if (!imagePath.isNullOrBlank()) {
                BookCoverImage(
                    path = imagePath,
                    name = item.tileText,
                    author = null,
                    sourceOrigin = null,
                    modifier = Modifier.fillMaxSize(),
                    style = CoverImageView.CoverStyle.DETAIL,
                    loadOnlyWifi = false,
                    // 面板成员同为小尺寸：走缩略图缓存（9.4 性能）
                    preferThumb = true,
                    allowNameOverlay = true,
                    fillBounds = true,
                    // 与父级 8dp 裁剪同径：否则阴影仍按 DETAIL 12dp 清除，四角露黑（audit-202610）
                    cornerRadius = folderMemberTileRadiusDp().dp,
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = item.tileText?.trim()?.firstOrNull()?.uppercase()
                            ?: stringResource(R.string.folder_tile_fallback),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // 插入指示：提示成员将落在目标前/后
            if (insertion != null) {
                Box(
                    modifier = Modifier
                        .align(
                            if (insertion == FolderDropZone.Before) Alignment.CenterStart
                            else Alignment.CenterEnd
                        )
                        .padding(vertical = 10.dp, horizontal = 2.dp)
                        .width(3.dp)
                        .fillMaxHeight(0.62f)
                        .clip(AppShapes.rounded(2))
                        .background(settingPalette.accent),
                )
            }
        }
        Text(
            text = item.tileText.orEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = settingPalette.primaryText,
            fontSize = 12.sp,
            fontFamily = FontFamily(context.titleTypeface()),
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

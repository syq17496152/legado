package io.legado.app.ui.config

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.ui.theme.bodyTertiary
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.rememberAppManagementPalette

/**
 * R47：文件夹封面合集详情/编辑页（全图网格 + 标签；点击图片由宿主弹出替换/标签/排序/删除动作）。
 * 内置合集（12 生肖）只读：仅展示全部图片与标签，不暴露编辑动作。
 */
@Composable
internal fun FolderCoverDetailScreen(
    images: List<String>,
    labels: List<String>,
    builtin: Boolean,
    onImageClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.settings.page)
    ) {
        if (builtin) {
            Text(
                text = stringResource(R.string.folder_cover_readonly_hint),
                color = palette.settings.secondaryText,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(images, key = { index, path -> "$index:$path" }) { index, path ->
                FolderCoverImageCell(
                    index = index,
                    imagePath = path,
                    label = labels.getOrElse(index) { "" },
                    palette = palette,
                    onClick = { onImageClick(index) }
                )
            }
        }
    }
}

@Composable
private fun FolderCoverImageCell(
    index: Int,
    imagePath: String,
    label: String,
    palette: AppManagementPalette,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.rounded(10))
            .clickable(onClick = onClick)
            .padding(bottom = 4.dp)
    ) {
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            },
            update = { iv ->
                Glide.with(iv).load(imagePath).centerCrop().into(iv)
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(AppShapes.rounded(10))
                .background(Color(palette.settings.row))
        )
        Text(
            text = if (label.isNotBlank()) label else stringResource(R.string.folder_cover_item_default, index + 1),
            color = palette.settings.primaryText,
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 3.dp)
        )
    }
}

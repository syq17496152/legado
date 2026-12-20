package io.legado.app.ui.config

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.lib.theme.composeActionRadius
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.AppTabRow
import io.legado.app.ui.widget.compose.AppListSpacing
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementMoreActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.releaseComposeImage
import io.legado.app.ui.theme.bodyTertiary

/** R47：管理页一行套件绑定摘要。 */
internal data class FolderCoverKitRow(
    val id: String,
    val name: String,
    val summary: String
)

/**
 * R47：文件夹封面管理页（日/夜切换 + 主题套件绑定列表 + 合集列表 + 新建/删除入口）。
 * 业务动作经回调交宿主 Activity 调 Manager，Screen 仅负责展示与触发。
 */
@Composable
internal fun FolderCoverManageScreen(
    isNight: Boolean,
    kits: List<FolderCoverKitRow>,
    entries: List<FolderCoverManager.Entry>,
    onTabChanged: (Boolean) -> Unit,
    onKitClick: (FolderCoverKitRow) -> Unit,
    onEntryClick: (FolderCoverManager.Entry) -> Unit,
    entryActions: (FolderCoverManager.Entry) -> List<AppManagementMenuAction>,
    onAddClick: () -> Unit,
    showDayNightTab: Boolean = true,
    onGlobalDefaultClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = rememberAppManagementPalette()
    val actionRadius = palette.miuix.actionRadius ?: context.composeActionRadius()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.settings.page)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        if (showDayNightTab) {
            AppTabRow(
                items = listOf(
                    stringResource(R.string.theme_day),
                    stringResource(R.string.theme_night)
                ),
                selectedIndex = if (isNight) 1 else 0,
                onSelected = { index -> onTabChanged(index == 1) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        // R48：用途说明（12sp secondaryText，距 Tab 行 4dp，与书籍封面 Tab 视觉统一）
        Text(
            text = stringResource(R.string.folder_cover_hint),
            color = palette.settings.secondaryText,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp)
        )
        if (onGlobalDefaultClick != null) {
            // R48：全局默认设置直达入口（跳外观细节封面区）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onGlobalDefaultClick?.invoke() }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.cover_global_default_entry),
                    color = palette.settings.accent,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "›",
                    color = palette.settings.accent,
                    fontSize = 16.sp
                )
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(AppListSpacing.Normal)
        ) {
            item(key = "kit_header") {
                SectionTitle(stringResource(R.string.folder_cover_kit_binding), palette.settings.accent)
            }
            items(kits.size, key = { index -> "kit_${kits[index].id}" }) { index ->
                val row = kits[index]
                AppManagementCard(
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onKitClick(row) },
                    insidePadding = PaddingValues(12.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = row.name,
                            color = palette.settings.primaryText,
                            fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = row.summary,
                            color = palette.settings.secondaryText,
                            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            item(key = "collection_header") {
                SectionTitle(stringResource(R.string.folder_cover_collections), palette.settings.accent)
            }
            items(entries.size, key = { index -> "cover_${entries[index].cover.dirName}" }) { index ->
                val entry = entries[index]
                FolderCoverEntryRow(
                    entry = entry,
                    palette = palette,
                    onClick = { onEntryClick(entry) },
                    moreActions = entryActions(entry)
                )
            }
        }
        LegadoMiuixActionButton(
            text = stringResource(R.string.folder_cover_new_collection),
            palette = palette.miuix,
            onClick = onAddClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            cornerRadius = actionRadius
        )
    }
}

@Composable
private fun SectionTitle(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun FolderCoverEntryRow(
    entry: FolderCoverManager.Entry,
    palette: io.legado.app.ui.widget.compose.AppManagementPalette,
    onClick: () -> Unit,
    moreActions: List<AppManagementMenuAction>
) {
    val cover = entry.cover
    val count = FolderCoverManager.imageFiles(cover).size
    val modeLabel = stringResource(
        when (FolderCoverManager.normalizeMode(cover.mode)) {
            FolderCoverManager.MODE_RANDOM -> R.string.folder_cover_mode_random
            FolderCoverManager.MODE_SPECIFIED -> R.string.folder_cover_mode_specified
            else -> R.string.folder_cover_mode_sequence
        }
    )
    val info = "$count · $modeLabel"
    val firstPath = FolderCoverManager.imageFiles(cover).firstOrNull()
        ?.let { FolderCoverManager.coverFile(cover, it)?.absolutePath }
    AppManagementCard(
        palette = palette,
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        insidePadding = PaddingValues(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                },
                update = { iv ->
                    Glide.with(iv.context.applicationContext ?: iv.context)
                        .load(firstPath)
                        .centerCrop()
                        .into(iv)
                },
                onRelease = { it.releaseComposeImage() },
                modifier = Modifier
                    .size(width = 54.dp, height = 54.dp)
                    .clip(AppShapes.rounded(8))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = cover.name,
                        color = palette.settings.primaryText,
                        fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (cover.builtin) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.folder_cover_builtin_badge),
                            color = palette.settings.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(AppShapes.rounded(4))
                                .background(palette.settings.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = info,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            AppManagementMoreActionButton(
                actionsProvider = { moreActions },
                palette = palette,
                contentDescription = stringResource(R.string.more)
            )
        }
    }
}

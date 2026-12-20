package io.legado.app.ui.config

import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.AppTabRow
import android.content.Context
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.lib.theme.composeActionRadius
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppListSpacing
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementMoreActionButton
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.releaseComposeImage
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.theme.bodyTertiary

/**
 * 封面图集管理屏（R48 起作为统一「封面」页的「书籍封面」Tab 内容）。
 *
 * 新增参数全部带默认值：旧调用点（界面组件管理 `CoverCollectionManageTab`）保持原行为；
 * 统一页传入当前使用状态与模式切换回调，展示「当前使用」卡并在列表行标记「使用中」。
 */
@Composable
internal fun CoverCollectionManageScreen(
    isNight: Boolean,
    entries: List<CoverCollectionManager.Entry>,
    onTabChanged: (Boolean) -> Unit,
    onItemClick: (CoverCollectionManager.Entry) -> Unit,
    itemActions: (CoverCollectionManager.Entry) -> List<AppManagementMenuAction>,
    onAddClick: () -> Unit,
    selectedId: String? = null,
    mode: String = CoverCollectionManager.MODE_RANDOM,
    onSelectEntry: ((CoverCollectionManager.Entry) -> Unit)? = null,
    onModeChanged: ((String) -> Unit)? = null,
    onClearSelection: (() -> Unit)? = null,
    showDayNightTab: Boolean = true
) {
    val context = LocalContext.current
    val palette = rememberAppManagementPalette()
    val actionRadius = palette.miuix.actionRadius ?: context.composeActionRadius()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.settings.page)
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        if (showDayNightTab) {
            // Tab bar（统一页由 Activity 头部统一渲染日夜切换，这里传 false 隐藏）
            CoverCollectionTabBar(
                isNight = isNight,
                onTabChanged = onTabChanged
            )
        }
        // R48：用途说明（12sp secondaryText，距 Tab 行 4dp）
        Text(
            text = stringResource(R.string.cover_book_hint),
            color = palette.settings.secondaryText,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp)
        )
        if (onModeChanged != null) {
            CoverCurrentUsingCard(
                entries = entries,
                selectedId = selectedId,
                mode = mode,
                palette = palette,
                onModeChanged = onModeChanged,
                onClearSelection = onClearSelection
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        // List
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(AppListSpacing.Normal)
        ) {
            itemsIndexed(entries, key = { _, entry -> "${entry.collection.id}_${entry.source}" }) { _, entry ->
                CoverCollectionItemRow(
                    entry = entry,
                    palette = palette,
                    inUse = !selectedId.isNullOrBlank() && selectedId == entry.collection.id,
                    onSelectEntry = onSelectEntry,
                    onClick = { onItemClick(entry) },
                    moreActions = itemActions(entry)
                )
            }
        }
        // Add button
        LegadoMiuixActionButton(
            text = stringResource(R.string.cover_collection_add),
            palette = palette.miuix,
            onClick = onAddClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            cornerRadius = actionRadius
        )
    }
}

/** R48：书籍封面「当前使用」状态卡（选用哪个图集 / 模式切换 / 不使用）。 */
@Composable
private fun CoverCurrentUsingCard(
    entries: List<CoverCollectionManager.Entry>,
    selectedId: String?,
    mode: String,
    palette: AppManagementPalette,
    onModeChanged: (String) -> Unit,
    onClearSelection: (() -> Unit)?
) {
    val context = LocalContext.current
    val enabled = !selectedId.isNullOrBlank()
    val selectedName = entries.firstOrNull { it.collection.id == selectedId }?.collection?.name
    val statusText = if (enabled) {
        "${stringResource(R.string.cover_collection_current_using)}：${selectedName ?: selectedId.orEmpty()}"
    } else {
        stringResource(R.string.cover_collection_not_using)
    }
    val modeLabel = coverModeLabel(context, mode)
    val modeEntries = context.resources.getStringArray(R.array.cover_collection_mode_entries)
    val modeValues = context.resources.getStringArray(R.array.cover_collection_mode_values)
    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        insidePadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = statusText,
                color = palette.settings.primaryText,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            // 模式切换（顺序/随机/混合，复用既有模式数组）
            Text(
                text = "$modeLabel ▾",
                color = palette.settings.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(AppShapes.rounded(6))
                    .clickable {
                        context.showComposeChoiceListDialog(
                            title = context.getString(R.string.cover_collection_mode),
                            labels = modeEntries.toList(),
                            selectedIndex = modeValues.indexOf(mode)
                        ) { index: Int ->
                            modeValues.getOrNull(index)?.let(onModeChanged)
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (enabled && onClearSelection != null) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.cover_collection_unset),
                    color = palette.settings.secondaryText,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(AppShapes.rounded(6))
                        .clickable { onClearSelection?.invoke() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private fun coverModeLabel(context: Context, mode: String): String = context.getString(
    when (mode) {
        CoverCollectionManager.MODE_SEQUENCE -> R.string.cover_collection_mode_sequence
        CoverCollectionManager.MODE_MIXED -> R.string.cover_collection_mode_mixed
        else -> R.string.cover_collection_mode_random
    }
)

/**
 * R14 Tab 归一（2026-12-14）：删除自绘 `TabButton`（14% 淡底 + 12dp 圆角 + bodyMedium），
 * 改用唯一 Tab 实现 [AppTabRow]（36dp 胶囊 / 13sp / 选中实心强调色 + 反色文字）。
 */
@Composable
private fun CoverCollectionTabBar(
    isNight: Boolean,
    onTabChanged: (Boolean) -> Unit
) {
    AppTabRow(
        items = listOf(
            stringResource(R.string.theme_day),
            stringResource(R.string.theme_night)
        ),
        selectedIndex = if (isNight) 1 else 0,
        onSelected = { index -> onTabChanged(index == 1) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun CoverCollectionItemRow(
    entry: CoverCollectionManager.Entry,
    palette: AppManagementPalette,
    inUse: Boolean,
    onSelectEntry: ((CoverCollectionManager.Entry) -> Unit)?,
    onClick: () -> Unit,
    moreActions: List<AppManagementMenuAction>
) {
    val collection = entry.collection
    val sourceText = when (entry.source) {
        CoverCollectionManager.Source.LOCAL -> stringResource(R.string.theme_source_local)
        CoverCollectionManager.Source.REMOTE -> stringResource(R.string.theme_source_remote)
        CoverCollectionManager.Source.BOTH -> stringResource(R.string.theme_source_both)
    }
    val infoText = "${stringResource(R.string.cover_collection_images_count, collection.images.size)} · $sourceText"

    AppManagementCard(
        palette = palette,
        modifier = Modifier
            .fillMaxWidth(),
        onClick = onClick,
        insidePadding = PaddingValues(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Preview image
            AndroidView(
                factory = { context ->
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { imageView ->
                    Glide.with(imageView.context.applicationContext ?: imageView.context)
                        .load(collection.images.firstOrNull())
                        .centerCrop()
                        .into(imageView)
                },
                onRelease = { it.releaseComposeImage() },
                modifier = Modifier
                    .size(width = 54.dp, height = 72.dp)
                    .clip(AppShapes.rounded(8))
            )
            Spacer(modifier = Modifier.width(12.dp))
            // Text info
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = collection.name,
                        color = palette.settings.primaryText,
                        fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (inUse) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.cover_collection_in_use),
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
                    text = infoText,
                    color = palette.settings.secondaryText,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // R48：未使用图集提供行内一键「设为当前使用」
            if (!inUse && onSelectEntry != null) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.cover_collection_set_current),
                    color = palette.settings.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(AppShapes.rounded(6))
                        .clickable { onSelectEntry(entry) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            AppManagementMoreActionButton(
                actionsProvider = { moreActions },
                palette = palette,
                contentDescription = stringResource(R.string.more)
            )
        }
    }
}

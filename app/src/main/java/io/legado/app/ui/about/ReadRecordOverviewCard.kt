package io.legado.app.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.help.config.CoverCollectionManager.isRealCoverPath
import io.legado.app.ui.theme.bodyTertiary
import io.legado.app.ui.theme.numeric
import io.legado.app.ui.theme.rowSubtitle
import io.legado.app.ui.theme.rowTitle
import io.legado.app.ui.theme.subtitleLarge
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.LegadoMiuixCard
import io.legado.app.ui.widget.compose.releaseComposeImage
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.TagChip
import io.legado.app.ui.widget.image.CircleImageView
import io.legado.app.ui.widget.image.CoverImageView

@Immutable
data class ReadRecordOverviewUi(
    val todayValue: String,
    val todayLabel: String,
    val monthValue: String,
    val monthLabel: String,
    val totalValue: String,
    val totalLabel: String,
    val activeDaysValue: String,
    val activeDaysLabel: String
)

@Immutable
data class ReadRecordRecentBookUi(
    val name: String,
    val meta: String,
    val readTime: String
)

@Immutable
data class ReadRecordDayUi(
    val title: String,
    val subtitle: String,
    val readTime: String
)

@Immutable
data class ReadRecordRankUi(
    val name: String,
    val meta: String,
    val readTime: String,
    val dimmed: Boolean,
    val book: Book?,
    val snapshot: ReadRecentVisualSnapshot?
)

@Immutable
data class ReadRecordCoverUi(
    val book: Book?,
    val snapshot: ReadRecentVisualSnapshot
)

@Immutable
data class ReadRecordGoalUi(
    val userName: String,
    val avatar: String?,
    val todayText: String,
    val totalText: String,
    val booksText: String,
    val progressText: String,
    val progressPercent: Int,
    /** F161：今日目标达成态（达成时进度文案与徽标一并切换，见统计页 renderGoalCard） */
    val achieved: Boolean = false
)

@Composable
fun ReadRecordOverviewCard(
    ui: ReadRecordOverviewUi,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ReadRecordOverviewMetric(
                value = ui.todayValue,
                label = ui.todayLabel,
                palette = palette,
                modifier = Modifier.weight(1f)
            )
            ReadRecordOverviewMetric(
                value = ui.monthValue,
                label = ui.monthLabel,
                palette = palette,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ReadRecordOverviewMetric(
                value = ui.totalValue,
                label = ui.totalLabel,
                palette = palette,
                modifier = Modifier.weight(1f)
            )
            ReadRecordOverviewMetric(
                value = ui.activeDaysValue,
                label = ui.activeDaysLabel,
                palette = palette,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun ReadRecordRecentBooksList(
    items: List<ReadRecordRecentBookUi>,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    Column(modifier = modifier.fillMaxWidth()) {
        items.forEachIndexed { index, item ->
            ReadRecordRecentBookRow(
                item = item,
                palette = palette,
                onClick = { onClick(index) },
                onLongClick = { onLongClick(index) }
            )
            if (index < items.lastIndex) {
                ReadRecordDivider(palette.divider)
            }
        }
    }
}

@Composable
fun ReadRecordDailyList(
    items: List<ReadRecordDayUi>,
    onLongClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    Column(modifier = modifier.fillMaxWidth()) {
        items.forEachIndexed { index, item ->
            ReadRecordDayRow(
                item = item,
                palette = palette,
                onLongClick = { onLongClick(index) }
            )
            if (index < items.lastIndex) {
                ReadRecordDivider(palette.divider)
            }
        }
    }
}

@Composable
fun ReadRecordRankList(
    items: List<ReadRecordRankUi>,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    Column(modifier = modifier.fillMaxWidth()) {
        items.forEachIndexed { index, item ->
            ReadRecordRankRow(
                item = item,
                palette = palette,
                onClick = { onClick(index) },
                onLongClick = { onLongClick(index) }
            )
            if (index < items.lastIndex) {
                ReadRecordDivider(palette.divider)
            }
        }
    }
}

@Composable
fun ReadRecordRankLazyList(
    items: List<ReadRecordRankUi>,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        itemsIndexed(
            items = items,
            // key 含书名：同一 bookUrl 可能对应多条不同书名的阅读记录（改名/多设备回灌），
            // 仅用 bookUrl 会触发 LazyColumn「Key was already used」崩溃
            key = { index, item -> "${item.name}|${item.snapshot?.bookUrl ?: item.book?.bookUrl ?: index}" }
        ) { index, item ->
            ReadRecordRankRow(
                item = item,
                palette = palette,
                onClick = { onClick(index) },
                onLongClick = { onLongClick(index) }
            )
            if (index < items.lastIndex) {
                ReadRecordDivider(palette.divider)
            }
        }
    }
}

@Composable
fun ReadRecordRankDialogContent(
    items: List<ReadRecordRankItem>,
    formatDuring: (Long) -> String,
    onClick: (ReadRecordRankItem) -> Unit,
    onLongClick: (ReadRecordRankItem, () -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val rankItems = remember(items) {
        mutableStateListOf<ReadRecordRankItem>().apply {
            addAll(items)
        }
    }
    ReadRecordRankLazyList(
        items = rankItems.mapIndexed { index, item ->
            val author = item.book?.author ?: item.snapshot?.author ?: item.displayAuthor
            ReadRecordRankUi(
                name = item.book?.name ?: item.snapshot?.name ?: item.displayName,
                meta = if (author.isBlank()) {
                    context.getString(R.string.read_record_rank_number, index + 1)
                } else {
                    "${index + 1}. $author"
                },
                readTime = formatDuring(item.readTime),
                dimmed = item.book == null,
                book = item.book,
                snapshot = item.snapshot
            )
        },
        onClick = { index ->
            rankItems.getOrNull(index)?.let(onClick)
        },
        onLongClick = { index ->
            rankItems.getOrNull(index)?.let { item ->
                onLongClick(item) {
                    rankItems.remove(item)
                }
            }
        },
        modifier = modifier
    )
}

@Composable
fun ReadRecordCoverRow(
    items: List<ReadRecordCoverUi>,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(
            items = items,
            // key 含书名：快照列表按「书名+作者」去重，同 bookUrl 可存在不同书名的快照，单用 bookUrl 会重复
            key = { _, item -> "${item.snapshot.name}|${item.snapshot.bookUrl}" }
        ) { index, item ->
            ReadRecordCoverItem(
                item = item,
                onClick = { onClick(index) },
                onLongClick = { onLongClick(index) }
            )
        }
    }
}

@Composable
fun ReadRecordGoalCardContent(
    ui: ReadRecordGoalUi,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette().settings
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AndroidView(
                modifier = Modifier
                    .size(64.dp)
                    .clip(AppShapes.Circle),
                factory = { CircleImageView(it) },
                update = { avatar ->
                    avatar.loadReadRecordAvatar(ui.avatar)
                },
                onRelease = { it.releaseComposeImage() }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp)
            ) {
                if (ui.userName.isNotBlank()) {
                    Text(
                        text = ui.userName,
                        color = palette.secondaryText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.padding(top = if (ui.userName.isBlank()) 0.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ui.todayText,
                        color = palette.primaryText,
                        style = MaterialTheme.typography.rowTitle.copy(
                            fontFamily = palette.titleFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // F161：达成态静态徽标（复用全局 TagChip，不做动画/弹窗）
                    if (ui.achieved) {
                        Spacer(modifier = Modifier.width(6.dp))
                        TagChip(
                            text = stringResource(R.string.read_record_goal_achieved),
                            color = palette.accent.copy(alpha = 0.16f),
                            contentColor = palette.accent
                        )
                    }
                }
                Text(
                    text = ui.progressText,
                    color = palette.secondaryText,
                    style = MaterialTheme.typography.bodyTertiary.copy(fontFamily = palette.bodyFontFamily),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
                LinearProgressIndicator(
                    progress = { ui.progressPercent.coerceIn(0, 100) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .height(8.dp),
                    color = palette.accent,
                    trackColor = palette.divider,
                    strokeCap = StrokeCap.Round
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = ui.totalText,
                color = palette.secondaryText,
                style = MaterialTheme.typography.bodyTertiary.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = ui.booksText,
                color = palette.secondaryText,
                style = MaterialTheme.typography.bodyTertiary.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReadRecordRecentBookRow(
    item: ReadRecordRecentBookUi,
    palette: AppSettingPalette,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(38.dp)
                .background(palette.accent)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = item.name,
                color = palette.primaryText,
                style = MaterialTheme.typography.rowTitle.copy(fontFamily = palette.titleFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.meta,
                color = palette.secondaryText,
                style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Column(
            modifier = Modifier.padding(start = 12.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = item.readTime,
                color = palette.secondaryText,
                style = MaterialTheme.typography.numeric.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // F162：行尾「续读 ›」——复用整行点击的既有跳转，仅补行动暗示（成就 → 行动回路）
            Text(
                text = stringResource(R.string.read_record_continue_reading),
                color = palette.accent,
                style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReadRecordDayRow(
    item: ReadRecordDayUi,
    palette: AppSettingPalette,
    onLongClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .combinedClickable(onClick = {}, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = palette.primaryText,
                style = MaterialTheme.typography.rowTitle.copy(fontFamily = palette.titleFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.subtitle,
                color = palette.secondaryText,
                style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Text(
            text = item.readTime,
            color = palette.primaryText,
            style = MaterialTheme.typography.numeric.copy(fontFamily = palette.bodyFontFamily),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReadRecordRankRow(
    item: ReadRecordRankUi,
    palette: AppSettingPalette,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val alpha = if (item.dimmed) 0.72f else 1f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 78.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ReadRecordBookCoverImage(
            book = item.book,
            snapshot = item.snapshot,
            modifier = Modifier
                .width(54.dp)
                .height(72.dp)
                .graphicsLayer { this.alpha = alpha },
            style = CoverImageView.CoverStyle.COMPACT
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = item.name,
                color = palette.primaryText.copy(alpha = alpha),
                style = MaterialTheme.typography.rowTitle.copy(
                    fontFamily = palette.titleFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.meta,
                color = palette.secondaryText.copy(alpha = alpha),
                style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Text(
            text = item.readTime,
            color = palette.secondaryText.copy(alpha = alpha),
            style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReadRecordCoverItem(
    item: ReadRecordCoverUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    ReadRecordBookCoverImage(
        book = item.book,
        snapshot = item.snapshot,
        modifier = Modifier
            .width(78.dp)
            .height(104.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        style = CoverImageView.CoverStyle.GRID
    )
}

@Composable
private fun ReadRecordBookCoverImage(
    book: Book?,
    snapshot: ReadRecentVisualSnapshot?,
    modifier: Modifier = Modifier,
    style: CoverImageView.CoverStyle
) {
    if (book != null) {
        BookCoverImage(
            book = book,
            modifier = modifier,
            style = style,
            loadOnlyWifi = false,
            preferThumb = true,
            fillBounds = true
        )
        return
    }
    val originalCover = snapshot?.displayCover()
    val bookKey = snapshot?.bookUrl
        ?.takeIf { it.isNotBlank() }
        ?: listOf(snapshot?.name, snapshot?.author).joinToString("|")
    val collectionCover = CoverCollectionManager.selectedCollectionCover(bookKey, originalCover)
    val usingCollectionCover = collectionCover != null
    val forceOriginalCover = collectionCover == null &&
        CoverCollectionManager.isMixedMode() &&
        originalCover.isRealCoverPath()
    BookCoverImage(
        path = collectionCover ?: originalCover,
        name = snapshot?.name,
        author = snapshot?.author,
        sourceOrigin = null,
        modifier = modifier,
        style = style,
        loadOnlyWifi = false,
        preferThumb = true,
        forcePath = usingCollectionCover || forceOriginalCover,
        allowNameOverlay = usingCollectionCover || !originalCover.isRealCoverPath(),
        fillBounds = true
    )
}

@Composable
private fun ReadRecordDivider(color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(color)
    )
}

@Composable
private fun ReadRecordOverviewMetric(
    value: String,
    label: String,
    palette: AppSettingPalette,
    modifier: Modifier = Modifier
) {
    val radius = with(LocalDensity.current) { palette.panelRadiusPx.toDp() }
    LegadoMiuixCard(
        modifier = modifier.heightIn(min = 88.dp),
        color = Color(palette.row),
        contentColor = palette.primaryText,
        cornerRadius = radius,
        insidePadding = PaddingValues(16.dp),
        drawPanelImage = true,
        borderColor = palette.border?.let { Color(it) },
        elevationDp = 0.dp
    ) {
        Text(
            text = value,
            color = palette.primaryText,
            style = MaterialTheme.typography.subtitleLarge.copy(
                fontFamily = palette.titleFontFamily,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            color = palette.secondaryText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

package io.legado.app.ui.main.readrecord

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.service.kernel.ReadStatsDailySummary
import io.legado.app.service.kernel.ReadStatsDashboard
import io.legado.app.service.kernel.ReadStatsRecentBook
import io.legado.app.service.kernel.ReadHeatmapCell
import io.legado.app.ui.about.ReadRecordCoverRow
import io.legado.app.ui.about.ReadRecordCoverUi
import io.legado.app.ui.about.ReadRecordDailyList
import io.legado.app.ui.about.ReadRecordDayUi
import io.legado.app.ui.about.ReadRecordGoalCardContent
import io.legado.app.ui.about.ReadRecordGoalConfig
import io.legado.app.ui.about.ReadRecordGoalUi
import io.legado.app.ui.about.ReadRecordOverviewCard
import io.legado.app.ui.about.ReadRecordOverviewUi
import io.legado.app.ui.about.ReadRecordRankItem
import io.legado.app.ui.about.ReadRecordRankList
import io.legado.app.ui.about.ReadRecordRankUi
import io.legado.app.ui.about.ReadRecentVisualItem
import io.legado.app.ui.about.ReadRecordComponents
import io.legado.app.ui.about.ReadRecordComponentItem
import io.legado.app.ui.about.ReadRecordComponentType
import io.legado.app.ui.about.ReadRecordRecentBooksList
import io.legado.app.ui.about.ReadRecordRecentBookUi
import io.legado.app.ui.theme.rowSubtitle
import io.legado.app.ui.theme.rowTitle
import io.legado.app.ui.widget.AppTagNavSpec
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.components.AppTagNavChip
import io.legado.app.ui.widget.components.ConfirmDialog
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val YearChipWidth = 92.dp

/**
 * 阅读统计页（纯 Compose）。
 * 取色统一走 [rememberAppManagementPalette]（页面/卡片/文字/分隔/强调/圆角/字体族），
 * 筛选 chip 复用小药丸 [AppTagNavChip]，所有数据来自 [ReadStatsDashboard]（内核 IO 聚合）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadRecordStatsScreen(
    selectedDate: LocalDate,
    dashboard: ReadStatsDashboard?,
    components: List<ReadRecordComponentItem>,
    isLoading: Boolean,
    onBack: () -> Unit,
    onOpenRecords: () -> Unit,
    onCustomizeComponents: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onEditGoal: () -> Unit,
    onRecentBookClick: (Book) -> Unit,
    onRecentBookLongClick: (ReadStatsRecentBook) -> Unit,
    onRecentCoverClick: (ReadRecentVisualItem) -> Unit,
    onRecentCoverLongClick: (ReadRecentVisualItem) -> Unit,
    onRankClick: (ReadRecordRankItem) -> Unit,
    onRankLongClick: (ReadRecordRankItem) -> Unit,
    onShowAllRank: () -> Unit,
    onDeleteDaily: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val managementPalette = rememberAppManagementPalette()
    val palette = managementPalette.settings
    val data = dashboard ?: remember(selectedDate) { emptyReadStatsDashboard(selectedDate) }
    val datePattern = stringResource(R.string.read_record_date_pattern)
    val monthPattern = stringResource(R.string.read_record_month_pattern)
    val fullDayFormatter = remember(datePattern) { DateTimeFormatter.ofPattern(datePattern, Locale.getDefault()) }
    val monthFormatter = remember(monthPattern) { DateTimeFormatter.ofPattern(monthPattern, Locale.getDefault()) }
    val lastOpenFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val enabledComponents = remember(components) {
        components.filter { it.enabled }.ifEmpty { components.take(1) }
    }
    val monthLabels = remember(context) {
        (1..12).map { context.getString(R.string.read_record_month_value, it) }
    }
    val daysInMonth = YearMonth.from(selectedDate).lengthOfMonth()
    val dayLabels = remember(daysInMonth) { (1..daysInMonth).map { it.toString() } }
    var pendingDeleteDaily by remember { mutableStateOf<LocalDate?>(null) }

    val overviewUi = remember(data, context) { data.toOverviewUi(context) }
    val onSelectMonth: (Int) -> Unit = { monthIndex ->
        val target = YearMonth.of(selectedDate.year, monthIndex + 1)
        onSelectDate(target.atDay(selectedDate.dayOfMonth.coerceAtMost(target.lengthOfMonth())))
    }
    val onSelectDay: (Int) -> Unit = { dayIndex ->
        val month = YearMonth.from(selectedDate)
        onSelectDate(month.atDay((dayIndex + 1).coerceIn(1, daysInMonth)))
    }
    val onYearClick: () -> Unit = {
        val years = ((selectedDate.year - 5)..(selectedDate.year + 1)).toList()
        context.showComposeChoiceListDialog(
            title = context.getString(R.string.read_record_select_year),
            labels = years.map { context.getString(R.string.read_record_year_value, it) }
        ) { index ->
            val targetYear = years.getOrNull(index) ?: return@showComposeChoiceListDialog
            val targetMonth = YearMonth.of(targetYear, selectedDate.monthValue)
            onSelectDate(targetMonth.atDay(selectedDate.dayOfMonth.coerceAtMost(targetMonth.lengthOfMonth())))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.page)
    ) {
        GlassTopAppBar(
            title = stringResource(R.string.uiux_a_read_statistics),
            navIcon = Icons.AutoMirrored.Filled.ArrowBack,
            onNavClick = onBack,
            barHeight = 56.dp,
            actions = {
                TopBarActionRow(
                    listOf(
                        MenuAction(
                            icon = Icons.Filled.History,
                            title = stringResource(R.string.read_record),
                            onClick = onOpenRecords
                        ),
                        MenuAction(
                            iconRes = R.drawable.ic_more_vert,
                            title = stringResource(R.string.read_record_customize_components),
                            onClick = onCustomizeComponents
                        )
                    )
                )
            },
            secondRow = {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppTagNavChip(
                        text = context.getString(R.string.read_record_year_value, selectedDate.year),
                        selected = false,
                        onClick = onYearClick,
                        modifier = Modifier.width(YearChipWidth)
                    )
                    CenteredTagRow(
                        items = monthLabels,
                        selectedIndex = selectedDate.monthValue - 1,
                        onSelected = onSelectMonth,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "date_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        text = selectedDate.format(fullDayFormatter),
                        color = palette.primaryText,
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = palette.titleFontFamily),
                        modifier = Modifier.clickable {
                            DatePickerDialog(
                                context,
                                { _, year, month, dayOfMonth ->
                                    onSelectDate(LocalDate.of(year, month + 1, dayOfMonth))
                                },
                                selectedDate.year,
                                selectedDate.monthValue - 1,
                                selectedDate.dayOfMonth
                            ).show()
                        }
                    )
                    Text(
                        text = context.getString(
                            if (data.hasDailyStats) R.string.read_record_stats_ready
                            else R.string.read_record_stats_waiting
                        ),
                        color = palette.secondaryText,
                        style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    CenteredTagRow(
                        items = dayLabels,
                        selectedIndex = selectedDate.dayOfMonth - 1,
                        onSelected = onSelectDay,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                    )
                }
            }

            items(enabledComponents, key = { it.type.name }) { item ->
                when (item.type) {
                    ReadRecordComponentType.OVERVIEW -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        ) {
                            ReadRecordOverviewCard(ui = overviewUi)
                        }
                    }

                    ReadRecordComponentType.HEATMAP -> {
                        val monthLabelTexts = remember(data.heatmapCells, monthFormatter) {
                            val cells = data.heatmapCells
                            listOf(
                                cells.firstOrNull()?.date?.format(monthFormatter).orEmpty(),
                                cells.getOrNull(cells.size / 2)?.date?.format(monthFormatter).orEmpty(),
                                cells.lastOrNull()?.date?.format(monthFormatter).orEmpty()
                            )
                        }
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_heatmap)
                        ) {
                            Text(
                                text = stringResource(R.string.read_record_heatmap_range),
                                color = palette.secondaryText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily)
                            )
                            if (data.hasDailyStats) {
                                Text(
                                    text = context.getString(
                                        R.string.read_record_heatmap_summary,
                                        data.longestStreak,
                                        formatReadRecordDuration(context, data.maxDayTime)
                                    ),
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp)
                            ) {
                                Text(
                                    text = monthLabelTexts[0],
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = monthLabelTexts[1],
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = monthLabelTexts[2],
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            ReadRecordHeatmap(
                                cells = data.heatmapCells,
                                cardColor = Color(palette.row),
                                accentColor = palette.accent,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                            if (!data.hasDailyStats) {
                                Text(
                                    text = stringResource(R.string.read_record_stats_waiting),
                                    color = palette.secondaryText,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily),
                                    modifier = Modifier.padding(top = 12.dp)
                                )
                            }
                        }
                    }

                    ReadRecordComponentType.RECENT_COVERS -> {
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_recent_covers)
                        ) {
                            if (data.recentCoverItems.isEmpty()) {
                                ReadRecordEmptyHint(palette, stringResource(R.string.read_record_empty_recent_books))
                            } else {
                                ReadRecordCoverRow(
                                    items = data.recentCoverItems.map {
                                        ReadRecordCoverUi(it.book, it.snapshot)
                                    },
                                    onClick = { index ->
                                        data.recentCoverItems.getOrNull(index)?.let(onRecentCoverClick)
                                    },
                                    onLongClick = { index ->
                                        data.recentCoverItems.getOrNull(index)?.let(onRecentCoverLongClick)
                                    }
                                )
                            }
                        }
                    }

                    ReadRecordComponentType.RECENT_BOOKS -> {
                        val recentUi = remember(data.recentBooks, context, lastOpenFormatter) {
                            data.recentBooks.map {
                                ReadRecordRecentBookUi(
                                    name = it.book.name,
                                    meta = buildRecentBookMeta(context, it.book, lastOpenFormatter),
                                    readTime = formatReadRecordDuration(context, it.totalReadTime)
                                )
                            }
                        }
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_recent_books)
                        ) {
                            if (recentUi.isEmpty()) {
                                ReadRecordEmptyHint(palette, stringResource(R.string.read_record_empty_recent_books))
                            } else {
                                ReadRecordRecentBooksList(
                                    items = recentUi,
                                    onClick = { index ->
                                        data.recentBooks.getOrNull(index)?.let { onRecentBookClick(it.book) }
                                    },
                                    onLongClick = { index ->
                                        data.recentBooks.getOrNull(index)?.let(onRecentBookLongClick)
                                    }
                                )
                            }
                        }
                    }

                    ReadRecordComponentType.READ_RANK -> {
                        val topRankItems = remember(data.rankItems) { data.rankItems.take(5) }
                        val rankUi = remember(topRankItems, context) {
                            topRankItems.mapIndexed { index, item ->
                                val name = item.book?.name ?: item.snapshot?.name ?: item.displayName
                                val author = item.book?.author ?: item.snapshot?.author ?: item.displayAuthor
                                ReadRecordRankUi(
                                    name = name,
                                    meta = if (author.isBlank()) {
                                        context.getString(R.string.read_record_rank_number, index + 1)
                                    } else {
                                        "${index + 1}. $author"
                                    },
                                    readTime = formatReadRecordDuration(context, item.readTime),
                                    dimmed = item.book == null,
                                    book = item.book,
                                    snapshot = item.snapshot
                                )
                            }
                        }
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_read_rank),
                            trailing = if (data.rankItems.isNotEmpty()) {
                                {
                                    Box(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable(onClick = onShowAllRank)
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = stringResource(R.string.read_record_view_all_rank),
                                            color = palette.accent,
                                            style = MaterialTheme.typography.rowSubtitle.copy(fontFamily = palette.bodyFontFamily)
                                        )
                                    }
                                }
                            } else null
                        ) {
                            if (rankUi.isEmpty()) {
                                ReadRecordEmptyHint(palette, stringResource(R.string.read_record_rank_empty))
                            } else {
                                ReadRecordRankList(
                                    items = rankUi,
                                    onClick = { index -> topRankItems.getOrNull(index)?.let(onRankClick) },
                                    onLongClick = { index -> topRankItems.getOrNull(index)?.let(onRankLongClick) }
                                )
                            }
                        }
                    }

                    ReadRecordComponentType.DAILY_RECORDS -> {
                        val dailyUi = remember(data.dailyTimeline, context, fullDayFormatter) {
                            data.dailyTimeline.map {
                                ReadRecordDayUi(
                                    title = it.date.format(fullDayFormatter),
                                    subtitle = buildDaySubtitle(context, it.date),
                                    readTime = formatReadRecordDuration(context, it.readTime)
                                )
                            }
                        }
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_recent_days)
                        ) {
                            if (dailyUi.isEmpty() || !data.hasDailyStats) {
                                ReadRecordEmptyHint(palette, stringResource(R.string.read_record_empty_daily))
                            } else {
                                ReadRecordDailyList(
                                    items = dailyUi,
                                    onLongClick = { index ->
                                        data.dailyTimeline.getOrNull(index)?.let {
                                            pendingDeleteDaily = it.date
                                        }
                                    }
                                )
                            }
                        }
                    }

                    ReadRecordComponentType.GOAL_CARD -> {
                        val goalUi = remember(data, context) {
                            buildGoalUi(context, data.goalConfig, data.todayTime, data.totalTime, data.readBookCount)
                        }
                        ReadRecordPanelCard(
                            managementPalette = managementPalette,
                            palette = palette,
                            title = stringResource(R.string.read_record_goal_card),
                            trailing = {
                                IconButton(
                                    onClick = onEditGoal,
                                    enabled = !isLoading,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = stringResource(R.string.edit),
                                        tint = palette.secondaryText
                                    )
                                }
                            }
                        ) {
                            ReadRecordGoalCardContent(ui = goalUi)
                        }
                    }
                }
            }
        }
    }

    pendingDeleteDaily?.let { date ->
        ConfirmDialog(
            title = stringResource(R.string.delete),
            text = date.format(fullDayFormatter),
            confirmText = stringResource(R.string.yes),
            cancelText = stringResource(R.string.no),
            destructive = true,
            onConfirm = {
                pendingDeleteDaily = null
                onDeleteDaily(date)
            },
            onDismiss = { pendingDeleteDaily = null }
        )
    }
}

@Composable
private fun ReadRecordPanelCard(
    managementPalette: AppManagementPalette,
    palette: AppSettingPalette,
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    AppManagementCard(
        palette = managementPalette,
        modifier = Modifier.fillMaxWidth(),
        insidePadding = PaddingValues(16.dp),
        drawPanelImage = true
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = palette.primaryText,
                style = MaterialTheme.typography.rowTitle.copy(fontFamily = palette.titleFontFamily),
                modifier = Modifier.weight(1f)
            )
            trailing?.invoke()
        }
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun ReadRecordEmptyHint(palette: AppSettingPalette, text: String) {
    Text(
        text = text,
        color = palette.secondaryText,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = palette.bodyFontFamily)
    )
}

@Composable
private fun CenteredTagRow(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val gap = AppTagNavSpec.ITEM_GAP_DP.dp
    LaunchedEffect(selectedIndex, items.size) {
        if (items.isEmpty()) return@LaunchedEffect
        val target = selectedIndex.coerceIn(0, items.lastIndex)
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
            listState.scrollToItem((target - 2).coerceAtLeast(0))
            delay(16)
        }
        val info = listState.layoutInfo
        val targetInfo = info.visibleItemsInfo.firstOrNull { it.index == target } ?: return@LaunchedEffect
        val viewportCenter = (info.viewportStartOffset + info.viewportEndOffset) / 2
        val itemCenter = targetInfo.offset + targetInfo.size / 2
        val delta = itemCenter - viewportCenter
        if (abs(delta) > 4) {
            listState.animateScrollBy(delta.toFloat())
        }
    }
    LazyRow(
        state = listState,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        itemsIndexed(items) { index, label ->
            AppTagNavChip(
                text = label,
                selected = index == selectedIndex,
                onClick = { onSelected(index) }
            )
        }
    }
}

private fun emptyReadStatsDashboard(date: LocalDate): ReadStatsDashboard {
    val start = date.minusDays(111)
    val cells = (0L..111L).map { offset ->
        ReadHeatmapCell(start.plusDays(offset), 0L)
    }
    return ReadStatsDashboard(
        today = date,
        todayTime = 0L,
        monthTime = 0L,
        totalTime = 0L,
        activeDays = 0,
        heatmapCells = cells,
        recentBooks = emptyList(),
        dailyTimeline = emptyList(),
        hasDailyStats = false,
        recentCoverItems = emptyList(),
        rankItems = emptyList(),
        goalConfig = ReadRecordGoalConfig(),
        readBookCount = 0,
        latestRecentReadTime = 0L,
        longestStreak = 0,
        maxDayTime = 0L
    )
}

private fun ReadStatsDashboard.toOverviewUi(context: Context): ReadRecordOverviewUi {
    val placeholder = context.getString(R.string.read_record_placeholder)
    return ReadRecordOverviewUi(
        todayValue = if (hasDailyStats) formatReadRecordDuration(context, todayTime) else placeholder,
        todayLabel = context.getString(
            if (today == LocalDate.now()) R.string.read_record_today_label
            else R.string.read_record_selected_day_label
        ),
        monthValue = if (hasDailyStats) formatReadRecordDuration(context, monthTime) else placeholder,
        monthLabel = context.getString(R.string.read_record_month_label),
        totalValue = formatReadRecordDuration(context, totalTime),
        totalLabel = context.getString(R.string.read_record_total_label),
        activeDaysValue = context.getString(R.string.read_record_active_days_value, activeDays),
        activeDaysLabel = context.getString(R.string.read_record_active_days_label)
    )
}

private fun buildRecentBookMeta(
    context: Context,
    book: Book,
    lastOpenFormatter: SimpleDateFormat
): String {
    val parts = mutableListOf<String>()
    book.durChapterTitle?.trim()?.takeIf { it.isNotEmpty() }?.let {
        parts += context.getString(R.string.read_record_current_chapter, it)
    }
    parts += context.getString(
        R.string.read_record_last_open,
        lastOpenFormatter.format(Date(book.durChapterTime))
    )
    return parts.joinToString(" · ")
}

private fun buildDaySubtitle(context: Context, date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> context.getString(R.string.read_record_today_word)
        today.minusDays(1) -> context.getString(R.string.read_record_yesterday_word)
        else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
}

private fun buildGoalUi(
    context: Context,
    config: ReadRecordGoalConfig,
    todayTime: Long,
    totalTime: Long,
    readBookCount: Int
): ReadRecordGoalUi {
    val todayText = formatReadRecordDuration(context, todayTime)
    val totalText = formatReadRecordDuration(context, totalTime)
    val goalMs = config.dailyGoalMinutes * 60L * 1000L
    val percent = if (goalMs <= 0L) 0 else ((todayTime * 100) / goalMs).toInt().coerceIn(0, 100)
    val achieved = goalMs > 0L && todayTime >= goalMs
    return ReadRecordGoalUi(
        userName = config.userName.orEmpty(),
        avatar = config.avatar,
        todayText = context.getString(R.string.read_record_goal_today, todayText),
        totalText = context.getString(R.string.read_record_goal_total, totalText),
        booksText = context.getString(R.string.read_record_goal_books, readBookCount),
        progressText = context.getString(
            if (achieved) R.string.read_record_goal_achieved_hint
            else R.string.read_record_goal_target_progress,
            todayText,
            formatReadRecordDuration(context, goalMs)
        ),
        progressPercent = percent,
        achieved = achieved
    )
}

/** 时长格式化（与旧统计页口径一致：本地化天/时/分/秒；天/时>0 时省略秒）。 */
fun formatReadRecordDuration(context: Context, mss: Long): String {
    val days = mss / (1000 * 60 * 60 * 24)
    val hours = mss % (1000 * 60 * 60 * 24) / (1000 * 60 * 60)
    val minutes = mss % (1000 * 60 * 60) / (1000 * 60)
    val seconds = mss % (1000 * 60) / 1000
    val d = if (days > 0) context.getString(R.string.duration_day, days) else ""
    val h = if (hours > 0) context.getString(R.string.duration_hour, hours) else ""
    val m = if (minutes > 0) context.getString(R.string.duration_minute, minutes) else ""
    val s = if (seconds > 0 && days == 0L && hours == 0L) {
        context.getString(R.string.duration_second, seconds)
    } else {
        ""
    }
    val time = "$d$h$m$s"
    return if (time.isBlank()) context.getString(R.string.duration_zero) else time
}

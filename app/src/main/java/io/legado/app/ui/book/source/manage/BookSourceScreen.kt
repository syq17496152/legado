package io.legado.app.ui.book.source.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.EmptyStateAction
import io.legado.app.ui.widget.components.InlineTaskBar
import io.legado.app.ui.widget.components.InlineTaskState
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.compose.AppManagementLazyColumn
import io.legado.app.ui.widget.compose.AppManagementListRow
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.bodyTertiary

/**
 * 空态动作集（优化 2：无结果态导入引导）——聚成数据类避免把 5 个回调平铺进
 * 本已很长的 [BookSourceScreen] 参数表。
 */
internal data class BookSourceEmptyActions(
    val onAdd: () -> Unit,
    val onImportLocal: () -> Unit,
    val onImportOnline: () -> Unit,
    val onImportQr: () -> Unit,
    val onClearSearch: () -> Unit
)

@Composable
internal fun BookSourceScreen(
    sources: List<BookSourcePart>,
    selectedUrls: Set<String>,
    isSelectMode: Boolean,
    showSourceHost: Boolean,
    sourceHostHeaders: Map<String, String?>,
    debugMessages: Map<String, String>,
    // P1/B1-②：书源 → 引用书籍数（副标题在校验消息为空时展示；不参与排序）
    bookCounts: Map<String, Int> = emptyMap(),
    // R30.5：列表行尾评分徽标（默认关；分数来自最近一次体检会话结果）
    showScoreBadge: Boolean = false,
    qualityScores: Map<String, Int> = emptyMap(),
    isChecking: Boolean,
    // 批D：校验进度横幅（原 Snackbar 承载，改 Compose 状态驱动）
    checkBannerText: String? = null,
    /** Q-N5：横幅是否处于进行中（false ⇒ 结果回执态，转圈改关闭动作） */
    checkBannerRunning: Boolean = true,
    /** Q-N5：单源过程文案（origin → `校验中·阶段`）；空串/缺项 ⇒ 沿用既有副标题口径 */
    checkStageTexts: Map<String, String> = emptyMap(),
    onCancelCheck: () -> Unit = {},
    // bugfix-0908 T5：数据版本信号（宿主实际变更时递增），替代原万级 joinToString 指纹
    dataVersion: Int = 0,
    /** 当前搜索词（优化 2 空态双语义判据） */
    searchQuery: String,
    emptyActions: BookSourceEmptyActions,
    /** F68 聚合条：一键筛选失效源（走宿主既有 `updateSearchQuery("失效")` 链路） */
    onFilterFailed: () -> Unit,
    /** F68 聚合条：对当前可见源发起校验（复用宿主既有校验流程） */
    onCheck: () -> Unit,
    reorderEnabled: Boolean,
    onReorder: (List<BookSourcePart>) -> Unit,
    onToggleSelect: (BookSourcePart) -> Unit,
    onToggleEnabled: (BookSourcePart, Boolean) -> Unit,
    onEdit: (BookSourcePart) -> Unit,
    sourceMenuActions: (BookSourcePart) -> List<AppManagementMenuAction>,
    /** Rev3：首次加载中（仅首次，搜索输入不重置）→ 骨架占位，空态后置。 */
    loading: Boolean = false,
    /** Rev3：校验消息实际变化时递增，用于健康度统计缓存键。 */
    debugVersion: Int = 0
) {
    val palette = rememberAppManagementPalette()
    val lazyListState = rememberLazyListState()
    // bugfix-0908 T5：原 sourcesSignature（万级 joinToString 巨串，每次重组重建+比较）删除，
    // 改 dataVersion 整数版本信号驱动快照与 orderedSources（宿主仅在实际变更时递增）。
    val versionedSources = remember(dataVersion) { sources.toList() }
    // Rev3：数据到达同一帧同步初始化（不再经 LaunchedEffect 晚一帧导致空列表闪现）
    var orderedSources by remember(dataVersion, reorderEnabled) {
        mutableStateOf(versionedSources, referentialEqualityPolicy())
    }
    val reorderState = rememberReorderableLazyListState(lazyListState) { from, to ->
        orderedSources = orderedSources.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
    }
    // bugfix-0908 T5：预构建扁平 RowModel（含域名分组头），单 items(key) 批量提交，
    // 消除原 forEach 万级闭包展开与 content 作用域内 SnapshotStateMap 直读。
    // 构建置于组合上下文（dataVersion 仅在宿主实际变更时递增）
    val rowModels = remember(dataVersion, showSourceHost) {
        buildList {
            versionedSources.forEach { source ->
                if (showSourceHost) {
                    val host = sourceHostHeaders[source.bookSourceUrl]
                    if (host != null) {
                        add(SourceRowModel(key = "host:${source.bookSourceUrl}", headerText = host, source = source))
                    }
                }
                add(SourceRowModel(key = source.bookSourceUrl, headerText = null, source = source))
            }
        }
    }

    @Composable
    fun itemRow(source: BookSourcePart, dragHandle: (@Composable () -> Unit)? = null) {
        val message = debugMessages[source.bookSourceUrl].orEmpty()
        // Q-N5：进行中的源优先展示七阶段过程文案（如「校验中·搜索」），零值时回落到既有口径
        val stageText = checkStageTexts[source.bookSourceUrl].orEmpty()
        // P1/B1-②：校验消息优先；空位显示"引用书籍 N 本"
        val subtitle = message.ifBlank {
            stageText.ifBlank {
                stringResource(R.string.source_book_count, bookCounts[source.bookSourceUrl] ?: 0)
            }
        }
        BookSourceItemRow(
            title = source.getDisPlayNameGroup(),
            enabled = source.enabled,
            hasExploreUrl = source.hasExploreUrl,
            hasJs = source.hasJs,
            enabledExplore = source.enabledExplore,
            score = qualityScores[source.bookSourceUrl],
            showScoreBadge = showScoreBadge,
            debugMessage = subtitle,
            debugInProgress = (message.isNotBlank() &&
                isChecking &&
                !message.contains(FINAL_DEBUG_MESSAGE_REGEX)) || stageText.isNotBlank(),
            isSelected = source.bookSourceUrl in selectedUrls,
            isSelectMode = isSelectMode,
            palette = palette,
            onToggleSelect = { onToggleSelect(source) },
            onToggleEnabled = { enabled -> onToggleEnabled(source, enabled) },
            onEdit = { onEdit(source) },
            moreActions = sourceMenuActions(source),
            dragHandle = dragHandle
        )
    }

    // 批D：校验进度横幅（原 Snackbar 承载，校验中显示在列表顶部，可取消）
    // A2.4.5：私有 CheckProgressBanner 提升为公共 InlineTaskBar（同语义复用，消除重复实现）
    // F68 健康度聚合条：计数从既有 debugMessages（校验消息，末尾为 成功/失败）派生，零新增存储。
    // 口径与既有 FINAL_DEBUG_MESSAGE_REGEX 一致；未出消息的源计入「未校验」。
    // Rev3：健康度统计按 (dataVersion, debugVersion) 缓存，避免每次重组全量遍历
    val healthStats = remember(dataVersion, debugVersion) {
        var healthy = 0
        var failed = 0
        var unchecked = 0
        versionedSources.forEach { source ->
            val message = debugMessages[source.bookSourceUrl].orEmpty()
            when {
                message.contains(DEBUG_FAILED_MARK) -> failed++
                message.contains(DEBUG_SUCCESS_MARK) -> healthy++
                else -> unchecked++
            }
        }
        Triple(healthy, failed, unchecked)
    }
    val healthyCount = healthStats.first
    val failedCount = healthStats.second
    val uncheckedCount = healthStats.third

    Column(modifier = Modifier.fillMaxSize()) {
        checkBannerText?.takeIf { it.isNotBlank() }?.let { bannerText ->
            InlineTaskBar(
                // Q-N5：结果态不再转圈（动作退化为「关闭结果回执」，不打断任何任务）
                state = if (checkBannerRunning) InlineTaskState.Running else InlineTaskState.Done,
                text = bannerText,
                onCancel = onCancelCheck,
                actionLabel = if (checkBannerRunning) {
                    stringResource(R.string.cancel)
                } else {
                    stringResource(R.string.close)
                }
            )
        }
        // 仅在确有校验结果时出现（全未校验时该条无信息量，属噪声）
        if (healthyCount + failedCount > 0) {
            SourceHealthBar(
                healthyCount = healthyCount,
                failedCount = failedCount,
                uncheckedCount = uncheckedCount,
                palette = palette,
                onFilterFailed = onFilterFailed,
                onCheck = onCheck
            )
        }
        AppManagementLazyColumn(
            palette = palette,
            state = lazyListState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
        // 优化 2 无结果态导入引导：原实现列表为空即全白，无法区分"库空"与"搜不到"。
        // 空库 → 添加 + 三种导入；有搜索词 → 清空搜索纠偏。
        // Rev3：首次加载中显示骨架，不在数据到达前误闪 SOURCE 空态。
        if (loading && versionedSources.isEmpty()) {
            item(key = "__book_source_loading__") {
                ShelfListSkeleton(
                    compact = false,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else if (versionedSources.isEmpty()) {
            item(key = "__book_source_empty__") {
                if (searchQuery.isBlank()) {
                    // R22.4：空态统一走 AppEmptyState(SOURCE)，多动作变体保留「添加 + 三导入」
                    AppEmptyState(
                        kind = EmptyKind.SOURCE,
                        title = stringResource(R.string.book_source_empty_title),
                        description = stringResource(R.string.book_source_empty_subtitle),
                        primaryAction = EmptyStateAction(
                            label = stringResource(R.string.add_book_source),
                            onClick = emptyActions.onAdd
                        ),
                        secondaryActions = listOf(
                            EmptyStateAction(
                                label = stringResource(R.string.import_local),
                                onClick = emptyActions.onImportLocal
                            ),
                            EmptyStateAction(
                                label = stringResource(R.string.import_on_line),
                                onClick = emptyActions.onImportOnline
                            ),
                            EmptyStateAction(
                                label = stringResource(R.string.import_by_qr_code),
                                onClick = emptyActions.onImportQr
                            )
                        ),
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // R22.4：搜索无匹配必须走 RESULT，禁止复用空库「去添加」语义
                    AppEmptyState(
                        kind = EmptyKind.RESULT,
                        title = stringResource(R.string.book_source_no_match_title),
                        description = stringResource(R.string.book_source_no_match_subtitle, searchQuery),
                        primaryAction = EmptyStateAction(
                            label = stringResource(R.string.book_source_clear_search),
                            onClick = emptyActions.onClearSearch
                        ),
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        if (reorderEnabled) {
            // 手动排序:扁平列表 + 拖动手柄重排(长按仍为多选,不冲突)。
            items(
                items = orderedSources,
                key = { it.bookSourceUrl },
                contentType = { "bookSource" }
            ) { source ->
                ReorderableItem(reorderState, key = source.bookSourceUrl) {
                    itemRow(source) {
                        Icon(
                            painter = painterResource(R.drawable.ic_drag_handle),
                            contentDescription = stringResource(R.string.sort),
                            tint = palette.settings.secondaryText,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(22.dp)
                                .draggableHandle(
                                    onDragStopped = { onReorder(orderedSources) }
                                )
                        )
                    }
                }
            }
        } else {
            items(
                items = rowModels,
                key = { it.key },
                contentType = { if (it.headerText != null) "bookSourceHost" else "bookSource" }
            ) { row ->
                if (row.headerText != null) {
                    BookSourceHostHeader(
                        hostText = row.headerText,
                        palette = palette
                    )
                }
                itemRow(row.source)
            }
        }
        }
    }
}

/**
 * F68 健康度聚合条：校验后一次性给出「可用 / 失效 / 未校验」分布，
 * 免去用户在万级列表里逐行找红字。点「失效 N」直接复用宿主既有失效筛选链路。
 */
@Composable
private fun SourceHealthBar(
    healthyCount: Int,
    failedCount: Int,
    uncheckedCount: Int,
    palette: AppManagementPalette,
    onFilterFailed: () -> Unit,
    onCheck: () -> Unit
) {
    val settings = palette.settings
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = stringResource(R.string.source_health_healthy, healthyCount),
            color = colorResource(R.color.success),
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.source_health_failed, failedCount),
            color = if (failedCount > 0) settings.danger else settings.secondaryText,
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(enabled = failedCount > 0, onClick = onFilterFailed)
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.source_health_unchecked, uncheckedCount),
            color = settings.secondaryText,
            fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        LegadoMiuixActionButton(
            text = stringResource(R.string.source_health_check_all),
            palette = palette.miuix,
            onClick = onCheck,
            minWidth = 56.dp,
            minHeight = 30.dp,
            insidePadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun BookSourceHostHeader(
    hostText: String,
    palette: AppManagementPalette
) {
    Text(
        text = hostText,
        color = palette.settings.accent,
        fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun BookSourceItemRow(
    title: String,
    enabled: Boolean,
    hasExploreUrl: Boolean,
    hasJs: Boolean,
    enabledExplore: Boolean,
    score: Int? = null,
    showScoreBadge: Boolean = false,
    debugMessage: String,
    debugInProgress: Boolean,
    isSelected: Boolean,
    isSelectMode: Boolean,
    palette: AppManagementPalette,
    onToggleSelect: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    moreActions: List<AppManagementMenuAction>,
    dragHandle: (@Composable () -> Unit)? = null
) {
    AppManagementListRow(
        title = title,
        palette = palette,
        subtitle = debugMessage,
        selected = isSelected,
        selectionVisible = isSelectMode,
        animatedSelection = true,
        reserveSelectionSlot = isSelectMode,
        onToggleSelection = onToggleSelect,
        switchChecked = enabled,
        onSwitchChange = onToggleEnabled,
        titleMaxLines = 1,
        subtitleMaxLines = 1,
        minHeight = 56.dp,
        drawPanelImage = false,
        onClick = {
            if (isSelectMode) onToggleSelect() else onEdit()
        },
        onLongClick = onToggleSelect,
        onEdit = onEdit,
        moreActions = moreActions,
        moreIndicatorColor = if (hasExploreUrl) {
            if (enabledExplore) palette.settings.accent else palette.settings.danger
        } else {
            null
        },
        leadingContent = dragHandle,
        trailingBeforeSwitch = {
            Box(
                modifier = Modifier.width(30.dp),
                contentAlignment = Alignment.Center
            ) {
                val scoreText = io.legado.app.help.quality.SourceScoreBadge.text(showScoreBadge, score)
                if (debugInProgress) {
                    CircularProgressIndicator(
                        color = palette.settings.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else if (scoreText != null) {
                    // R30.5：评分徽标（仅开启且有体检分数时显示；<60 走 danger 色）
                    Text(
                        text = scoreText,
                        color = if (io.legado.app.help.quality.SourceScoreBadge.isLowScore(score)) {
                            palette.settings.danger
                        } else {
                            palette.settings.secondaryText
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                } else if (hasJs) {
                    // JS 单文件书源标识（无声明式规则，编辑入口走脚本编辑器）
                    Text(
                        text = "JS",
                        color = palette.settings.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    )
}

private val FINAL_DEBUG_MESSAGE_REGEX = Regex("成功|失败")

/** F68 聚合条计数判据（与 [FINAL_DEBUG_MESSAGE_REGEX] 同口径） */
private const val DEBUG_SUCCESS_MARK = "成功"
private const val DEBUG_FAILED_MARK = "失败"

/** bugfix-0908 T5：扁平行模型（域名分组头或普通源行），单 items(key) 批量提交 */
private data class SourceRowModel(
    val key: String,
    val headerText: String?,
    val source: BookSourcePart
)

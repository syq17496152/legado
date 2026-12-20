package io.legado.app.ui.book.source.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.quality.QualityHistory
import io.legado.app.help.quality.QualityTrendSummary
import io.legado.app.model.SourceQualityReport
import io.legado.app.model.SourceQualityScorer
import io.legado.app.ui.widget.compose.AppManagementListRow
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 体检结果页的展示组件（从 [SourceQualityReportActivity] 拆出，守 G-38 单文件行数上限）。
 */

/**
 * F69 体检完成结论卡：一次性给出「可用/可疑/失败/未校验」四态计数，
 * 免去用户逐行点数。点按某一态复用下方筛选 chips 的同一 filter 状态。
 */
@Composable
internal fun SummaryCard(
    summary: List<Int>,
    filter: SourceQualityScorer.UserState?,
    settings: AppSettingPalette,
    onStateClick: (SourceQualityScorer.UserState) -> Unit
) {
    if (summary.sum() == 0) return
    val successColor = colorResource(R.color.success)
    Surface(
        color = Color(settings.row),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            SummaryStat(
                label = stringResource(R.string.import_check_state_usable),
                count = summary[0],
                color = successColor,
                selected = filter == SourceQualityScorer.UserState.USABLE,
                settings = settings
            ) { onStateClick(SourceQualityScorer.UserState.USABLE) }
            SummaryStat(
                label = stringResource(R.string.import_check_state_suspect),
                count = summary[1],
                color = settings.secondaryText,
                selected = filter == SourceQualityScorer.UserState.SUSPECT,
                settings = settings
            ) { onStateClick(SourceQualityScorer.UserState.SUSPECT) }
            SummaryStat(
                label = stringResource(R.string.import_check_state_failed),
                count = summary[2],
                color = settings.danger,
                selected = filter == SourceQualityScorer.UserState.FAILED,
                settings = settings
            ) { onStateClick(SourceQualityScorer.UserState.FAILED) }
            SummaryStat(
                label = stringResource(R.string.import_check_state_untested),
                count = summary[3],
                color = settings.disabledText,
                selected = filter == SourceQualityScorer.UserState.UNTESTED,
                settings = settings
            ) { onStateClick(SourceQualityScorer.UserState.UNTESTED) }
        }
    }
}

/**
 * R30.4 历史趋势卡：首行「上次：X% 可用 · N 天前」（当天显示「今天」），
 * 点按展开最近 5 次摘要（时间 · 可用率 · 失败数）。无历史时不渲染。
 */
@Composable
internal fun TrendCard(
    previous: QualityTrendSummary,
    history: List<QualityTrendSummary>,
    expanded: Boolean,
    settings: AppSettingPalette,
    onToggle: () -> Unit
) {
    val days = remember(previous.timestamp) {
        QualityHistory.daysAgo(previous.timestamp, System.currentTimeMillis())
    }
    val lastText = if (days <= 0) {
        stringResource(R.string.quality_trend_last_today, previous.usablePercent)
    } else {
        stringResource(R.string.quality_trend_last, previous.usablePercent, days)
    }
    Surface(
        color = Color(settings.row),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = lastText,
                    style = MaterialTheme.typography.bodySmall,
                    color = settings.secondaryText,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.quality_trend_toggle),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expanded) settings.accent else settings.secondaryText
                )
            }
            if (expanded) {
                history.forEach { entry ->
                    Text(
                        text = stringResource(
                            R.string.quality_trend_row,
                            formatTrendTime(entry.timestamp),
                            entry.usablePercent,
                            entry.failed
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = settings.primaryText,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

private fun formatTrendTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

@Composable
internal fun SummaryStat(
    label: String,
    count: Int,
    color: Color,
    selected: Boolean,
    settings: AppSettingPalette,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = color
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) settings.accent else settings.secondaryText,
            maxLines = 1
        )
    }
}

/**
 * F70 删除备份回执条：替代一次性 toast（易错过、路径无法复制），
 * 页内常驻直到用户关闭；路径只读展示 + 一键复制。
 */
@Composable
internal fun ResultReceiptBar(
    count: Int,
    path: String,
    settings: AppSettingPalette,
    miuixPalette: LegadoMiuixPalette,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = Color(settings.row),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.quality_report_deleted_title, count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = settings.primaryText,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.close),
                    style = MaterialTheme.typography.labelMedium,
                    color = settings.secondaryText,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = path,
                    style = MaterialTheme.typography.bodySmall,
                    color = settings.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                LegadoMiuixActionButton(
                    text = stringResource(R.string.quality_report_copy_path),
                    palette = miuixPalette,
                    onClick = onCopy,
                    minWidth = 64.dp,
                    minHeight = 30.dp,
                    insidePadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

/**
 * 体检结果行。
 *
 * **行组件收敛（2026-09-26）**：原为**自绘裸 `Column`**（行高/外边距/自绘 Checkbox 自成一套），
 * 与「我的」管理族其余列表页的 Miuix Card 行（`AppManagementListRow`）观感不一致。
 * 现统一换该单源行：勾选槽 → `selected`/`onToggleSelection`，得分 → `trailingBeforeSwitch`，
 * 原因串 → `subtitle`（行内左侧不再手写 52dp 缩进）。取色全部随 `AppManagementPalette`。
 */
@Composable
internal fun ReportRow(
    name: String,
    report: SourceQualityReport,
    checked: Boolean,
    palette: AppManagementPalette,
    onToggle: () -> Unit
) {
    val settings = palette.settings
    val userState = SourceQualityScorer.toUserState(report)
    val stateText = when (userState) {
        SourceQualityScorer.UserState.USABLE -> stringResource(R.string.import_check_state_usable)
        SourceQualityScorer.UserState.FAILED -> stringResource(R.string.import_check_state_failed)
        SourceQualityScorer.UserState.SUSPECT -> stringResource(R.string.import_check_state_suspect)
        SourceQualityScorer.UserState.UNTESTED -> stringResource(R.string.import_check_state_untested)
    }
    val reasons = mutableListOf<String>()
    reasons.add(stateText)
    report.suspectReasons.forEach { reasons.add(it.name) }
    report.dimensions.values.firstOrNull { it.state == io.legado.app.model.DimState.FAIL }?.let {
        reasons.add(it.evidence)
    }
    AppManagementListRow(
        title = name,
        subtitle = reasons.filter { it.isNotBlank() }.joinToString(" | ").take(50),
        palette = palette,
        titleMaxLines = 1,
        subtitleMaxLines = 1,
        // 与书源管理基线行同高（56dp）；不叠面板纹理图（BookSourceScreen 同口径）
        minHeight = 56.dp,
        drawPanelImage = false,
        selected = checked,
        onToggleSelection = onToggle,
        // 整行点按即切换勾选（与原自绘 Column 的整行 clickable 行为一致）
        onClick = onToggle,
        trailingBeforeSwitch = {
            Text(
                text = "${report.score} · ${(report.coverage * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = if (userState == SourceQualityScorer.UserState.FAILED) {
                    settings.danger
                } else {
                    settings.secondaryText
                }
            )
        }
    )
}

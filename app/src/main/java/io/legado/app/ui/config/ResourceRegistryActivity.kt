package io.legado.app.ui.config

import android.os.Bundle
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.config.AppConfig
import io.legado.app.help.eink.EinkVisual
import io.legado.app.help.eink.EinkVisualPolicy
import io.legado.app.help.resource.ResourceRegistry
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.SettingsCard
import io.legado.app.ui.widget.components.SettingsSearchBar
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.AppSettingPalette
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.utils.startActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * W4-5.19（R-NG-01）统一资源**入口页**（只读清单 + 跳转既有管理页）。
 *
 * Delta v2.1（2026-12-06）信息架构：
 * 统计概览（主题包/阅读模板，可点筛选）→ 搜索 → 按类型分组卡片 → 三态（全空/筛选空/加载）。
 *
 * 不新建安装器：导入/校验/回滚仍由 [io.legado.app.help.config.ThemePackageManager] /
 * [io.legado.app.help.config.ReaderTemplateManager] 及其管理页负责。
 */
class ResourceRegistryActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    private var loadJob: Job? = null
    private val entriesState = mutableStateOf<List<ResourceRegistry.ResourceEntry>>(emptyList())
    private val loadingState = mutableStateOf(true)

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.attachComposeContent {
            LegadoTheme {
                Column(Modifier.fillMaxSize()) {
                    GlassTopAppBar(
                        title = stringResource(R.string.resource_center_title),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = {
                            TopBarActionRow(
                                listOf(
                                    MenuAction(
                                        icon = Icons.Default.Refresh,
                                        title = stringResource(R.string.refresh),
                                        alwaysShow = true,
                                        enabled = !loadingState.value,
                                        onClick = { load() }
                                    )
                                )
                            )
                        }
                    )
                    ResourceRegistryScreen(
                        entries = entriesState.value,
                        loading = loadingState.value,
                        onRefresh = { load() },
                        // decoration-center-20261204 4.7：主题资源直达主题配色管理页
                        onOpenTheme = { startActivity<ThemeManageActivity>() },
                        onOpenTemplate = { startActivity<ReaderTemplateManageActivity>() },
                        onOpenEntry = { entry ->
                            when (entry.type) {
                                ResourceRegistry.Type.THEME ->
                                    startActivity<ThemeManageActivity>()

                                ResourceRegistry.Type.READER_TEMPLATE ->
                                    startActivity<ReaderTemplateManageActivity>()
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Delta v2.1：每次返回都重载，保证从管理页导入/删除后清单即时更新
        load()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    private fun load() {
        loadJob?.cancel()
        loadingState.value = true
        loadJob = lifecycleScope.launch {
            entriesState.value = ResourceRegistry.list()
            loadingState.value = false
        }
    }
}

// ===================== 纯函数（JVM 可测） =====================

/** 来源枚举 → 展示文案资源；未知值返回 null（调用方原样显示）。 */
internal fun sourceLabelRes(source: String): Int? = when (source) {
    "BUILTIN" -> R.string.decoration_source_builtin
    "LOCAL" -> R.string.decoration_source_local
    "REMOTE" -> R.string.decoration_source_remote
    "BOTH" -> R.string.decoration_source_both
    "USER" -> R.string.decoration_source_user
    else -> null
}

/**
 * 版本展示（R1/R22）：
 * - 主题包 `version` 实际是 `updatedAt` 毫秒时间戳 → `yyyy-MM-dd`；内置或 `<=0` 返回空（来源列已显示「内置」）；
 * - 阅读模板 `version` 是 schemaVersion → `v{n}`；`<=0` 返回空。
 */
internal fun formatResourceVersion(
    type: ResourceRegistry.Type,
    version: String,
    source: String
): String = when (type) {
    ResourceRegistry.Type.THEME -> {
        if (source == "BUILTIN") {
            ""
        } else {
            val ts = version.toLongOrNull() ?: 0L
            if (ts <= 0L) "" else {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts))
            }
        }
    }

    ResourceRegistry.Type.READER_TEMPLATE -> {
        val v = version.toIntOrNull() ?: 0
        if (v > 0) "v$v" else ""
    }
}

/** 类型筛选 + 关键词过滤（AND）；[sourceLabels] 允许 UI 传入本地化来源文案参与搜索。 */
internal fun filterResources(
    entries: List<ResourceRegistry.ResourceEntry>,
    type: ResourceRegistry.Type?,
    query: String,
    sourceLabels: Map<String, String> = emptyMap()
): List<ResourceRegistry.ResourceEntry> {
    val q = query.trim().lowercase()
    return entries.filter { entry ->
        (type == null || entry.type == type) &&
            (q.isEmpty() || buildSearchText(entry, sourceLabels).contains(q))
    }
}

private fun buildSearchText(
    entry: ResourceRegistry.ResourceEntry,
    sourceLabels: Map<String, String>
): String = listOf(
    entry.name,
    entry.id,
    entry.version,
    sourceLabels[entry.source] ?: entry.source,
    formatResourceVersion(entry.type, entry.version, entry.source)
).joinToString(" ").lowercase()

/** 某类型的内置数量（仅 `BUILTIN`；`BOTH` 视为导入）。 */
internal fun builtinCount(
    entries: List<ResourceRegistry.ResourceEntry>,
    type: ResourceRegistry.Type
): Int = entries.count { it.type == type && it.source == "BUILTIN" }

// ===================== 页面 =====================

@Composable
private fun ResourceRegistryScreen(
    entries: List<ResourceRegistry.ResourceEntry>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenTemplate: () -> Unit,
    onOpenEntry: (ResourceRegistry.ResourceEntry) -> Unit
) {
    val palette = rememberAppSettingPalette()
    val visual = EinkVisualPolicy.of(AppConfig.isEInkMode)
    // R25：旋转/重建后保留筛选与关键词
    var typeFilterName by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val filterType = typeFilterName?.let {
        runCatching { ResourceRegistry.Type.valueOf(it) }.getOrNull()
    }
    val themeLabel = stringResource(R.string.decoration_resource_stat_theme)
    val templateLabel = stringResource(R.string.decoration_resource_stat_template)
    val sourceLabels = mapOf(
        "BUILTIN" to stringResource(R.string.decoration_source_builtin),
        "LOCAL" to stringResource(R.string.decoration_source_local),
        "REMOTE" to stringResource(R.string.decoration_source_remote),
        "BOTH" to stringResource(R.string.decoration_source_both),
        "USER" to stringResource(R.string.decoration_source_user)
    )
    val filtered = remember(entries, filterType, query, sourceLabels) {
        filterResources(entries, filterType, query, sourceLabels)
    }
    // R26：筛选/搜索变化后回顶，避免保留旧滚动索引
    LaunchedEffect(filterType, query) {
        if (filtered.isNotEmpty()) {
            runCatching { listState.scrollToItem(0) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ResourceStatCard(
                label = themeLabel,
                total = entries.count { it.type == ResourceRegistry.Type.THEME },
                builtin = builtinCount(entries, ResourceRegistry.Type.THEME),
                loaded = !loading,
                selected = filterType == ResourceRegistry.Type.THEME,
                palette = palette,
                visual = visual,
                onClick = {
                    typeFilterName = if (typeFilterName == ResourceRegistry.Type.THEME.name) {
                        null
                    } else {
                        ResourceRegistry.Type.THEME.name
                    }
                },
                modifier = Modifier.weight(1f)
            )
            ResourceStatCard(
                label = templateLabel,
                total = entries.count { it.type == ResourceRegistry.Type.READER_TEMPLATE },
                builtin = builtinCount(entries, ResourceRegistry.Type.READER_TEMPLATE),
                loaded = !loading,
                selected = filterType == ResourceRegistry.Type.READER_TEMPLATE,
                palette = palette,
                visual = visual,
                onClick = {
                    typeFilterName = if (typeFilterName == ResourceRegistry.Type.READER_TEMPLATE.name) {
                        null
                    } else {
                        ResourceRegistry.Type.READER_TEMPLATE.name
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }

        SettingsSearchBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.decoration_resource_search_hint),
            trailing = {
                if (query.isNotEmpty()) {
                    val clearLabel = stringResource(R.string.decoration_resource_clear_filter)
                    Text(
                        text = "×",
                        color = palette.secondaryText,
                        fontSize = 16.sp,
                        modifier = Modifier
                            .clickable { query = "" }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .semantics { contentDescription = clearLabel }
                    )
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChip(palette, stringResource(R.string.decoration_resource_manage_theme), onOpenTheme)
            ToolChip(palette, stringResource(R.string.decoration_resource_manage_template), onOpenTemplate)
        }

        when {
            loading -> {
                Text(
                    text = "…",
                    color = palette.secondaryText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }

            entries.isEmpty() -> ResourceEmptyState(
                title = stringResource(R.string.decoration_resource_empty_title),
                desc = stringResource(R.string.decoration_resource_empty_desc),
                palette = palette
            )

            filtered.isEmpty() -> ResourceEmptyState(
                title = stringResource(R.string.decoration_resource_filter_empty),
                desc = "",
                actionLabel = stringResource(R.string.decoration_resource_clear_filter),
                onAction = {
                    typeFilterName = null
                    query = ""
                },
                palette = palette
            )

            else -> LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                ResourceRegistry.Type.entries.forEach { type ->
                    val list = filtered.filter { it.type == type }
                    if (list.isEmpty()) return@forEach
                    item(key = "group_${type.name}") {
                        SettingsCard(
                            modifier = Modifier.fillMaxWidth(),
                            title = if (type == ResourceRegistry.Type.THEME) themeLabel else templateLabel,
                            extraSlot = {
                                Text(
                                    text = stringResource(R.string.decoration_resource_items, list.size),
                                    color = palette.secondaryText,
                                    fontSize = 11.sp
                                )
                            }
                        ) {
                            list.forEachIndexed { index, entry ->
                                ResourceRow(
                                    entry = entry,
                                    palette = palette,
                                    visual = visual,
                                    onClick = { onOpenEntry(entry) }
                                )
                                if (index != list.lastIndex) {
                                    HorizontalDivider(
                                        color = palette.divider.copy(alpha = 0.5f),
                                        thickness = visual.dividerWidth
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun ResourceStatCard(
    label: String,
    total: Int,
    builtin: Int,
    loaded: Boolean,
    selected: Boolean,
    palette: AppSettingPalette,
    visual: EinkVisual,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    val borderColor = when {
        selected -> palette.accent
        palette.border != null -> Color(palette.border)
        else -> Color.Transparent
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) palette.accent.copy(alpha = 0.12f) else Color(palette.row),
                shape
            )
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = if (visual.rippleEnabled) LocalIndication.current else null,
                onClickLabel = label,
                role = Role.Tab,
                onClick = onClick
            )
            .semantics {
                this.selected = selected
                this.role = Role.Tab
            }
            .heightIn(min = 64.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            color = palette.secondaryText,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (loaded) total.toString() else "—",
            color = palette.primaryText,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Text(
            text = if (loaded) {
                stringResource(
                    R.string.decoration_resource_stat_builtin_imported,
                    builtin,
                    (total - builtin).coerceAtLeast(0)
                )
            } else {
                "—"
            },
            color = palette.secondaryText,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToolChip(
    palette: AppSettingPalette,
    label: String,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Text(
        text = label,
        color = palette.accent,
        fontSize = 11.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(palette.accent.copy(alpha = 0.12f))
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp)
    )
}

@Composable
private fun ResourceRow(
    entry: ResourceRegistry.ResourceEntry,
    palette: AppSettingPalette,
    visual: EinkVisual,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val dayNight = entry.isNightTheme?.let {
        stringResource(if (it) R.string.decoration_theme_night else R.string.decoration_theme_day)
    }
    val versionLabel = formatResourceVersion(entry.type, entry.version, entry.source)
    val sourceLabel = sourceLabelRes(entry.source)?.let { stringResource(it) } ?: entry.source
    val meta = listOfNotNull(
        dayNight,
        versionLabel.takeIf { it.isNotBlank() },
        sourceLabel
    ).joinToString(" · ")
    val hash = entry.sha256.take(8)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interaction,
                indication = if (visual.rippleEnabled) LocalIndication.current else null,
                onClickLabel = stringResource(R.string.decoration_resource_manage),
                onClick = onClick
            )
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(AppShapes.rounded(9))
                .background(palette.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (entry.type == ResourceRegistry.Type.THEME) "Aa" else "RT",
                color = palette.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.name.ifBlank { entry.id },
                color = palette.primaryText,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = meta,
                    color = palette.secondaryText,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (hash.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = hash,
                        color = palette.secondaryText,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.secondaryText.copy(alpha = 0.10f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.decoration_resource_manage) + " ›",
            color = palette.accent,
            fontSize = 11.sp,
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

@Composable
private fun ResourceEmptyState(
    title: String,
    desc: String,
    palette: AppSettingPalette,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val borderColor = palette.border?.let { Color(it) } ?: palette.divider
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.5.dp, borderColor, RoundedCornerShape(14.dp))
        )
        Text(
            text = title,
            color = palette.primaryText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        if (desc.isNotBlank()) {
            Text(
                text = desc,
                color = palette.secondaryText,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                color = palette.accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

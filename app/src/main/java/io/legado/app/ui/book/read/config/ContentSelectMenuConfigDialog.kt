package io.legado.app.ui.book.read.config

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.ui.book.read.ContentSelectConfig
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefString
import io.legado.app.utils.putPrefStringSet
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.bodySecondary

class ContentSelectMenuConfigDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Form

    private data class ActionItem(
        val id: String,
        val titleRes: Int
    )

    private data class DefaultOpenItem(
        val id: String,
        val titleRes: Int
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
                LegadoTheme {
                    val initialSelected = remember {
                        sanitizeActionIds(ContentSelectConfig.selectedActionIds(requireContext()))
                            .toList()
                    }
                    var selectedActions by rememberSaveable {
                        mutableStateOf(initialSelected)
                    }
                    // T1-53：全部动作的显示顺序（含未勾选项，共 13 项）。
                    // 首次读取即由 `actionIdsOrdered` 完成旧偏好迁移（无键 / 脏 id / 缺新动作都会写回规范值）。
                    val initialOrder = remember {
                        ContentSelectConfig.actionIdsOrdered(requireContext())
                    }
                    var orderedIds by rememberSaveable {
                        mutableStateOf(initialOrder)
                    }
                    val initialDefaultOpen = remember {
                        requireContext()
                            .getPrefString(PreferKey.contentSelectDefaultOpen, "")
                            .orEmpty()
                            .takeIf { it in defaultOpenValues }
                            .orEmpty()
                    }
                    var defaultOpen by rememberSaveable {
                        mutableStateOf(initialDefaultOpen)
                    }
                    val style = rememberAppDialogStyle()
                    CompositionLocalProvider(
                        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = style.bodyFontFamily)
                    ) {
                        AppDialogFrame(
                            title = stringResource(R.string.content_select_menu_config),
                            // T1-53：内容区自带 LazyColumn（拖拽列表），必须关闭外层的统一滚动
                            scrollContent = false,
                            content = {
                                ContentSelectMenuContent(
                                    selectedActions = selectedActions.toSet(),
                                    orderedIds = orderedIds,
                                    defaultOpen = defaultOpen,
                                    style = style,
                                    onActionToggle = { actionId ->
                                        selectedActions = selectedActions
                                            .toMutableSet()
                                            .apply {
                                                if (!add(actionId)) {
                                                    remove(actionId)
                                                }
                                            }
                                            .toList()
                                    },
                                    onReorder = { reordered -> orderedIds = reordered },
                                    onDefaultOpenChange = { defaultOpen = it }
                                )
                            },
                            actions = {
                                val palette = style.toMiuixPalette()
                                LegadoMiuixActionButton(
                                    text = stringResource(R.string.cancel),
                                    palette = palette,
                                    onClick = { dismissAllowingStateLoss() },
                                    cornerRadius = style.actionRadius
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                LegadoMiuixActionButton(
                                    text = stringResource(R.string.ok),
                                    palette = palette,
                                    primary = true,
                                    onClick = {
                                        saveConfig(selectedActions.toSet(), orderedIds, defaultOpen)
                                    },
                                    cornerRadius = style.actionRadius
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    private fun saveConfig(
        actions: Set<String>,
        orderedIds: List<String>,
        defaultOpen: String
    ) {
        val selected = sanitizeActionIds(actions).toMutableSet()
        if (defaultOpen.isNotEmpty()) {
            selected += defaultOpen
        }
        if (selected.isEmpty()) {
            selected += ContentSelectConfig.ACTION_COPY
        }
        val context = requireContext()
        context.putPrefStringSet(PreferKey.contentSelectActions, selected)
        // T1-53：显隐与顺序是两个独立偏好（顺序含未勾选项，勾选状态不影响排序）
        ContentSelectConfig.saveActionOrder(context, orderedIds)
        context.putPrefString(PreferKey.contentSelectDefaultOpen, defaultOpen)
        postEvent(EventBus.CONTENT_SELECT_MENU_CONFIG_CHANGED, true)
        dismissAllowingStateLoss()
    }

    @Composable
    private fun ContentSelectMenuContent(
        selectedActions: Set<String>,
        orderedIds: List<String>,
        defaultOpen: String,
        style: AppDialogStyle,
        onActionToggle: (String) -> Unit,
        onReorder: (List<String>) -> Unit,
        onDefaultOpenChange: (String) -> Unit
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionTitle(
                title = stringResource(R.string.content_select_actions),
                style = style
            )
            // T1-53：动作列表改为可拖拽（手柄居左、开关居右），顺序即时写入本地草稿，点「确定」才落库
            val lazyListState = rememberLazyListState()
            val reorderState = rememberReorderableLazyListState(lazyListState) { from, to ->
                onReorder(orderedIds.toMutableList().apply { add(to.index, removeAt(from.index)) })
            }
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 200.dp, max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(orderedIds, key = { it }) { actionId ->
                    ReorderableItem(reorderState, key = actionId) {
                        ActionDragRow(
                            title = stringResource(actionTitleRes(actionId)),
                            checked = actionId in selectedActions,
                            style = style,
                            onClick = { onActionToggle(actionId) },
                            dragHandle = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_drag_handle),
                                    contentDescription = stringResource(R.string.sort),
                                    tint = style.secondaryText,
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(22.dp)
                                        .draggableHandle()
                                )
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            SectionTitle(
                title = stringResource(R.string.content_select_default_open),
                style = style
            )
            defaultOpenItems.forEach { item ->
                RadioRow(
                    title = stringResource(item.titleRes),
                    selected = defaultOpen == item.id,
                    style = style,
                    onClick = { onDefaultOpenChange(item.id) }
                )
            }
        }
    }

    @Composable
    private fun ActionDragRow(
        title: String,
        checked: Boolean,
        style: AppDialogStyle,
        onClick: () -> Unit,
        dragHandle: @Composable () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = { onClick() }
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            dragHandle()
            Text(
                text = title,
                color = style.primaryText,
                fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                modifier = Modifier.weight(1f)
            )
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = style.accent,
                    uncheckedColor = style.secondaryText,
                    checkmarkColor = style.surface
                )
            )
        }
    }

    /** T1-53：顺序列表里只有 id，标题从 actionItems 白名单反查（未知 id 已在偏好读取阶段被剔除）。 */
    private fun actionTitleRes(actionId: String): Int =
        actionItems.firstOrNull { it.id == actionId }?.titleRes ?: R.string.copy_text

    @Composable
    private fun SectionTitle(
        title: String,
        style: AppDialogStyle
    ) {
        Text(
            text = title,
            color = style.accent,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            fontWeight = FontWeight.Medium,
            fontFamily = style.titleFontFamily,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 2.dp)
        )
    }

    @Composable
    private fun RadioRow(
        title: String,
        selected: Boolean,
        style: AppDialogStyle,
        onClick: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    onClick = onClick
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = style.primaryText,
                fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                modifier = Modifier.weight(1f)
            )
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(
                    selectedColor = style.accent,
                    unselectedColor = style.secondaryText
                )
            )
        }
    }

    companion object {
        private val defaultOpenValues = ContentSelectConfig.defaultOpenValues

        private val actionItems = listOf(
            ActionItem(ContentSelectConfig.ACTION_REPLACE, R.string.replace),
            ActionItem(ContentSelectConfig.ACTION_COPY, R.string.copy_text),
            ActionItem(ContentSelectConfig.ACTION_WEB_SEARCH, R.string.search),
            ActionItem(ContentSelectConfig.ACTION_BOOKMARK, R.string.bookmark),
            ActionItem(ContentSelectConfig.ACTION_ALOUD, R.string.read_aloud),
            ActionItem(ContentSelectConfig.ACTION_DICT, R.string.dict),
            ActionItem(ContentSelectConfig.ACTION_ASK_AI, R.string.ask_ai),
            ActionItem(ContentSelectConfig.ACTION_GENERATE_IMAGE, R.string.ai_image_generate),
            ActionItem(ContentSelectConfig.ACTION_SHARE_IMAGE, R.string.share),
            // B2.5：划线动作必须登记在这里（`sanitizeActionIds` 的白名单由本列表派生），
            // 否则用户在配置页保存一次后该动作会被静默剔除、菜单里消失
            ActionItem(ContentSelectConfig.ACTION_HIGHLIGHT, R.string.highlight),
            // R14（B3）：同为白名单派生项，未登记则用户保存一次后该动作被静默剔除
            ActionItem(ContentSelectConfig.ACTION_EDIT_HERE, R.string.edit_here),
            // Q-N4：同为白名单派生项，未登记则用户保存一次后该动作被静默剔除
            ActionItem(ContentSelectConfig.ACTION_AI_PURIFY, R.string.ai_purify),
            // W8 9.3（REQ-32）：同为白名单派生项，未登记则用户保存一次后该动作被静默剔除
            ActionItem(ContentSelectConfig.ACTION_SCENE_BOOKMARK, R.string.scene_bookmark_add)
        )
        private val knownActionIds = actionItems.map { it.id }.toSet()

        private val defaultOpenItems = listOf(
            DefaultOpenItem("", R.string.default_none),
            DefaultOpenItem(ContentSelectConfig.ACTION_WEB_SEARCH, R.string.default_search),
            DefaultOpenItem(ContentSelectConfig.ACTION_DICT, R.string.default_dict),
            DefaultOpenItem(ContentSelectConfig.ACTION_ASK_AI, R.string.default_ask_ai)
        )

        private fun sanitizeActionIds(ids: Iterable<String>): Set<String> {
            return ids.filterTo(linkedSetOf()) { it in knownActionIds }
        }
    }
}

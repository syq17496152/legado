package io.legado.app.ui.book.bookmark

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.Bookmark
import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.EmptyStatePlaceholder
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.components.GlassTopAppBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.legado.app.ui.widget.components.GroupHeader
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * 全部书签页 Compose 受控组件（L-B5 枝叶页，S2 列表管理范式）。
 * 状态由宿主（Activity）传入，事件全部上抛；顶栏 GlassTopAppBar + 导出菜单 +
 * 按书分组的书签列表（GroupHeader 折叠/收起）+ 空态 + 点击查书跳读/长按编辑。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AllBookmarkScreen(
    bookmarks: List<Bookmark>,
    onBack: () -> Unit,
    onExportJson: () -> Unit,
    onExportMd: () -> Unit,
    onItemClick: (Bookmark) -> Unit,
    onItemLongClick: (Bookmark) -> Unit,
    modifier: Modifier = Modifier,
    /** Rev3：首次加载中 → 骨架占位，空态后置。 */
    loading: Boolean = false
) {
    var moreMenuVisible by remember { mutableStateOf(false) }
    var collapsedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }

    // Rev3：分组 O(N) 聚合移出组合期主线程；null=计算中（骨架承接），保留上一帧 Map 避免更新闪烁
    var groups by remember { mutableStateOf<Map<String, List<Bookmark>>?>(null) }
    LaunchedEffect(bookmarks) {
        groups = withContext(Dispatchers.Default) {
            bookmarks.groupBy { with(it) { "$bookName($bookAuthor)" } }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            GlassTopAppBar(
                title = stringResource(R.string.all_bookmark),
                navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNavClick = onBack,
                actions = {
                    IconButton(onClick = { moreMenuVisible = true }) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.more_menu)
                        )
                    }
                    AppDropdownMenu(
                        expanded = moreMenuVisible,
                        onDismiss = { moreMenuVisible = false },
                        actions = listOf(
                            MenuAction(Icons.Default.FileDownload, stringResource(R.string.export), onClick = onExportJson),
                            MenuAction(Icons.Default.Description, stringResource(R.string.export_md), onClick = onExportMd)
                        )
                    )
                }
            )
            val grouped = groups
            if ((loading && bookmarks.isEmpty()) || (grouped == null && bookmarks.isNotEmpty())) {
                ShelfListSkeleton(
                    compact = true,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (bookmarks.isEmpty()) {
                EmptyStatePlaceholder(
                    // D8b：空态改用脚本生成的插画（多形状；fillColor 由 Icon tint 着色，不写死主题色）
                    icon = ImageVector.vectorResource(R.drawable.ill_empty_bookmark),
                    title = stringResource(R.string.all_bookmark_empty_title),
                    subtitle = stringResource(R.string.all_bookmark_empty_subtitle),
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    grouped.orEmpty().forEach { (groupName, items) ->
                        val collapsed = groupName in collapsedGroups
                        item(key = "header_$groupName") {
                            GroupHeader(
                                name = groupName,
                                enabledCount = items.size,
                                totalCount = items.size,
                                collapsed = collapsed,
                                onToggleCollapse = {
                                    collapsedGroups =
                                        if (collapsed) collapsedGroups - groupName
                                        else collapsedGroups + groupName
                                }
                            )
                        }
                        if (!collapsed) {
                            items(items, key = { it.time }) { bookmark ->
                                BookmarkItem(
                                    bookmark = bookmark,
                                    onClick = { onItemClick(bookmark) },
                                    onLongClick = { onItemLongClick(bookmark) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkItem(
    bookmark: Bookmark,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    // H11: 列表项卡片直色（palette.row），文字 onSurface/onSurfaceVariant → primaryText/secondaryText
    val palette = rememberAppSettingPalette()
    Surface(
        color = Color(palette.row),
        shape = AppShapes.Chip,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = bookmark.chapterName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (bookmark.bookText.isNotEmpty()) {
                Text(
                    text = bookmark.bookText,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (bookmark.content.isNotEmpty()) {
                Text(
                    text = bookmark.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

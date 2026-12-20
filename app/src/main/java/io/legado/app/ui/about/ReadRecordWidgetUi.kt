package io.legado.app.ui.about

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.config.CoverCollectionManager
import io.legado.app.help.config.CoverCollectionManager.isRealCoverPath
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.themeMutedColorOrDefault
import io.legado.app.model.BookCover
import io.legado.app.help.glide.ImageLoader
import io.legado.app.ui.book.info.BookInfoNavigator
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.toastOnUi

fun Context.openReadRecordBook(
    book: io.legado.app.data.entities.Book?,
    fallbackName: String? = null
) {
    if (book == null) {
        fallbackName?.trim()?.takeIf { it.isNotEmpty() }?.let {
            SearchActivity.start(this, it)
            return
        }
        toastOnUi(getString(R.string.read_record_goal_open_missing))
        return
    }
    startActivityForBook(book)
}

fun Context.openReadRecordBookInfo(
    book: Book?,
    fallbackName: String? = null
) {
    if (book == null) {
        fallbackName?.trim()?.takeIf { it.isNotEmpty() }?.let {
            SearchActivity.start(this, it)
            return
        }
        toastOnUi(getString(R.string.read_record_goal_open_missing))
        return
    }
    BookInfoNavigator.open(this, book)
}

fun Context.showReadRecordBookActionDialog(
    title: String,
    book: Book?,
    fallbackName: String? = null,
    onDeleteRecord: () -> Unit
) {
    showComposeChoiceListDialog(
        title = title,
        labels = listOf(
            getString(R.string.read_record_open_book_info),
            getString(R.string.read_record_delete_entry)
        ),
        onSelected = { index ->
            when (index) {
                0 -> openReadRecordBookInfo(book, fallbackName)
                1 -> onDeleteRecord()
            }
        }
    )
}

fun ImageView.loadReadRecordCover(path: String?) {
    BookCover.load(context, path).into(this)
}

fun CoverImageView.loadReadRecordCover(
    book: Book?,
    snapshot: ReadRecentVisualSnapshot?,
    fallbackPath: String? = null
) {
    if (book != null) {
        load(book)
        return
    }
    val originalCover = snapshot?.displayCover() ?: fallbackPath
    val bookKey = snapshot?.bookUrl
        ?.takeIf { it.isNotBlank() }
        ?: listOf(snapshot?.name, snapshot?.author).joinToString("|")
    val collectionCover = CoverCollectionManager.selectedCollectionCover(bookKey, originalCover)
    val usingCollectionCover = collectionCover != null
    val forceOriginalCover = collectionCover == null &&
        CoverCollectionManager.isMixedMode() &&
        originalCover.isRealCoverPath()
    load(
        path = collectionCover ?: originalCover,
        name = snapshot?.name,
        author = snapshot?.author,
        forcePath = usingCollectionCover || forceOriginalCover,
        allowNameOverlay = usingCollectionCover || !originalCover.isRealCoverPath()
    )
}

fun ImageView.loadReadRecordAvatar(path: String?) {
    ImageLoader.load(context, path)
        .placeholder(R.drawable.ic_read_record_default_avatar)
        .error(R.drawable.ic_read_record_default_avatar)
        .centerCrop()
        .into(this)
}

/**
 * 阅读记录排行弹框（deep-fix D2 批 B：AlertDialog+ComposeView 换壳 ComposeDialogFrame 体系。
 * 列表数据与回调为运行时持有：进程重建/配置变更后自动关闭，与原 AlertDialog 行为一致）
 */
class ReadRecordRankDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Confirm

    private var rankItems: List<ReadRecordRankItem> = emptyList()
    private var formatDuring: ((Long) -> String)? = null
    private var onDeleteRecord: ((ReadRecordRankItem) -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LaunchedEffect(rankItems.isEmpty() || formatDuring == null) {
                    if (rankItems.isEmpty() || formatDuring == null) {
                        dismissAllowingStateLoss()
                    }
                }
                LegadoTheme {
                    val context = LocalContext.current
                    val palette = rememberAppDialogStyle().toMiuixPalette()
                    AppDialogFrame(
                        title = stringResource(R.string.read_record_read_rank),
                        scrollContent = false,
                        content = {
                            Box(modifier = Modifier.padding(horizontal = 4.dp)) {
                                ReadRecordRankDialogContent(
                                    items = rankItems,
                                    formatDuring = { value ->
                                        formatDuring?.invoke(value).orEmpty()
                                    },
                                    onClick = { item ->
                                        context.openReadRecordBook(item.book, item.displayName)
                                    },
                                    onLongClick = { item, removeItem ->
                                        context.showReadRecordBookActionDialog(
                                            title = item.book?.name
                                                ?: item.snapshot?.name
                                                ?: item.displayName,
                                            book = item.book,
                                            fallbackName = item.displayName
                                        ) {
                                            onDeleteRecord?.invoke(item)
                                            removeItem()
                                        }
                                    },
                                    modifier = Modifier.height(420.dp)
                                )
                            }
                        },
                        actions = {
                            LegadoMiuixActionButton(
                                text = stringResource(android.R.string.ok),
                                palette = palette,
                                onClick = { dismissAllowingStateLoss() }
                            )
                        }
                    )
                }
            }
        }
    }

    companion object {
        fun create(
            items: List<ReadRecordRankItem>,
            formatDuring: (Long) -> String,
            onDeleteRecord: ((ReadRecordRankItem) -> Unit)? = null
        ): ReadRecordRankDialog {
            return ReadRecordRankDialog().apply {
                this.rankItems = items.toList()
                this.formatDuring = formatDuring
                this.onDeleteRecord = onDeleteRecord
            }
        }
    }
}

fun buildReadRecordPreviewBackground(context: Context, weight: Float = 1f): GradientDrawable {
    return UiCorner.rounded(
        ColorUtils.adjustAlpha(context.themeMutedColorOrDefault(), 0.92f),
        UiCorner.panelRadius(context) * weight.coerceAtLeast(0.8f)
    )
}

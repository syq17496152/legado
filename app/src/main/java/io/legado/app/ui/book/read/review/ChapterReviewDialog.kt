package io.legado.app.ui.book.read.review

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.review.ChapterReviewService
import io.legado.app.model.ReadBook
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.ReaderDialogContrast
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.utils.ColorUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext

/**
 * CT-11：本章段评（复用书源 `ReviewRule`）。
 *
 * 默认关闭：仅当用户在阅读菜单打开「段评」且书源配置了 `reviewUrl` 时入口可见。
 * 设计稿写「段落后长按」，本期落在阅读菜单入口（点击目标与段落命中区解耦风险更低，
 * 已在 test-report 记录偏离）；数据与渲染链路按设计实现。
 */
class ChapterReviewDialog() : ComposeDialogFragment() {

    private sealed interface UiState {
        data object Loading : UiState
        data class Error(val message: String) : UiState
        data class Ready(val items: List<ChapterReviewService.Item>) : UiState
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // 段评是阅读页内浮层：以**阅读背景/正文色**为准，而非 App 全局主题。
                // 否则阅读页深色 + App 浅色主题时会出现「白底浅灰字」（用户真机反馈）。
                val baseStyle = rememberAppDialogStyle()
                val style = remember(
                    baseStyle,
                    ReadBookConfig.bgMeanColor,
                    ReadBookConfig.textColor,
                    ReadBookConfig.textAccentColor
                ) { readerReviewStyle(baseStyle) }
                val palette = style.toMiuixPalette()
                var state by remember { mutableStateOf<UiState>(UiState.Loading) }
                val noRule = stringResource(R.string.chapter_review_no_rule)
                val failed = stringResource(R.string.chapter_review_failed)

                LaunchedEffect(Unit) {
                    val book = ReadBook.book
                    val source = ReadBook.bookSource
                    val chapter = ReadBook.curTextChapter?.chapter
                    if (book == null || source == null || chapter == null) {
                        state = UiState.Error(failed)
                        return@LaunchedEffect
                    }
                    if (!ChapterReviewService.hasReviewRule(source)) {
                        state = UiState.Error(noRule)
                        return@LaunchedEffect
                    }
                    state = withContext(IO) {
                        kotlin.runCatching {
                            UiState.Ready(ChapterReviewService.load(book, source, chapter))
                        }.getOrElse { UiState.Error(failed) }
                    }
                }

                AppDialogFrame(
                    title = stringResource(R.string.chapter_review_title),
                    // 段评列表是 LazyColumn：关闭框架外层 verticalScroll，避免无限高度约束崩溃
                    scrollContent = false,
                    content = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            when (val s = state) {
                                UiState.Loading -> Text(
                                    text = stringResource(R.string.chapter_review_loading),
                                    color = style.secondaryText,
                                    style = MaterialTheme.typography.bodyMedium
                                )

                                is UiState.Error -> Text(
                                    text = s.message,
                                    color = style.secondaryText,
                                    style = MaterialTheme.typography.bodyMedium
                                )

                                is UiState.Ready -> if (s.items.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.chapter_review_empty),
                                        color = style.secondaryText,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                } else {
                                    LazyColumn(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 360.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(s.items) { item ->
                                            ReviewRow(
                                                item = item,
                                                primaryText = style.primaryText,
                                                secondaryText = style.secondaryText,
                                                avatarColor = style.fieldSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        Spacer(modifier = Modifier.width(4.dp))
                        LegadoMiuixActionButton(
                            text = stringResource(R.string.confirm),
                            palette = palette,
                            primary = true,
                            onClick = { dismissAllowingStateLoss() }
                        )
                    },
                    styleOverride = style
                )
            }
        }
    }

    /**
     * 由阅读页配色构造弹框风格（[AppDialogStyle]）。
     *
     * - 表面色取 `ReadBookConfig.bgMeanColor`（阅读背景平均色）；为 0（未计算/纯图背景）时
     *   按 App 夜间标志回落；
     * - 文字色优先用阅读正文色，但经 [ReaderDialogContrast] 校验对比度，不足时自动换墨色
     *   （修复「注释说按背景明暗推导、实现按全局 night」的历史不一致）；
     * - 强调色/头像底色跟随阅读主题的强调色。
     */
    private fun readerReviewStyle(base: AppDialogStyle): AppDialogStyle {
        // 背景优先取阅读页实时背景（见 ReadBookConfig.currentSurfaceColor：
        // bgMeanColor → 当前 bg Drawable 现场取色 → 夜间/日间默认）。
        val surface = ReadBookConfig.currentSurfaceColor()
        val accent = ReadBookConfig.textAccentColor
        val primary = ReaderDialogContrast.readableText(surface, ReadBookConfig.textColor)
        return base.copy(
            accent = Color(accent),
            surface = Color(surface),
            fieldSurface = Color(ColorUtils.blendColors(surface, accent, 0.10f)),
            primaryText = Color(primary),
            secondaryText = Color(ColorUtils.withAlpha(primary, 0.72f)),
            stroke = Color(ColorUtils.withAlpha(primary, 0.16f)),
            // 阅读页内浮层跟阅读背景纯色，不得叠 App 主题面板壁纸
            drawPanelImage = false
        )
    }

    @Composable
    private fun ReviewRow(
        item: ChapterReviewService.Item,
        primaryText: androidx.compose.ui.graphics.Color,
        secondaryText: androidx.compose.ui.graphics.Color,
        avatarColor: androidx.compose.ui.graphics.Color
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            // 头像位：主题色圆形占位（不引入网络图片依赖；未知头像不塌陷）
            Spacer(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(avatarColor)
            )
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    text = item.content,
                    color = primaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Normal
                )
                if (item.postTime.isNotEmpty()) {
                    Text(
                        text = item.postTime,
                        color = secondaryText,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }

    companion object {
        const val TAG = "ChapterReviewDialog"
    }
}

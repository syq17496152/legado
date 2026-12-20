package io.legado.app.ui.widget.components

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.lib.theme.UiCorner
import io.legado.app.ui.widget.compose.appSettingPanelBackground
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * 列表条目卡片原语（S2 列表工具，公共组件库三期）。
 *
 * 圆角 **18dp**（可经 [BookListCardMetrics] 覆盖）+ 背景 + 卡片壁纸 + `heightIn`；
 * content 内边距由 [BookListCardMetrics] 传入（默认 h16）；
 * 布局与交互解耦，content 以 lambda 抛出；`combinedClickable`（点击+长按由调用方回调）。
 * 容器色默认调色板直色 `palette.settings.row`（H10 归位，非 M3 surface），可由调用方按需传入覆盖。
 * 卡片壁纸与全站卡片同源（`appSettingPanelBackground` + `UiCorner.panelImageDrawable`），
 * 圆角取本组件自身 metrics，保证图片圆角与裁剪一致。
 * 规格：ui-standards §3.4 `ListCard`（task 12.2F，from legado-archive BookListCardComponents）。
 */

/** ListCard 度量参数（布局与交互解耦）。 */
data class BookListCardMetrics(
    val cornerRadius: Dp = 18.dp,
    val contentPadding: PaddingValues = PaddingValues(16.dp),
    val minHeight: Dp = 72.dp,
)

/**
 * 列表卡片圆角换算（dp → px）：裁剪与壁纸绘制共用同一结果，
 * 避免两处半径不一致导致图片溢出/角落残缺（同 BookCoverImage 阴影半径教训）。
 */
internal fun listCardCornerPx(radius: Dp, density: Density): Float = with(density) { radius.toPx() }

@Composable
fun ListCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    metrics: BookListCardMetrics = BookListCardMetrics(),
    containerColor: Color? = null,
    content: @Composable () -> Unit,
) {
    // H10: 默认走调色板直色（palette.row），不再隐式 M3 surface；调用方可按需显式覆盖
    val palette = rememberAppSettingPalette()
    val rowColor = containerColor ?: Color(palette.row)
    val context = LocalContext.current
    val shape = RoundedCornerShape(metrics.cornerRadius)
    val cornerPx = listCardCornerPx(metrics.cornerRadius, LocalDensity.current)
    // 壁纸缓存键含圆角与主题签名：换主题/换壁纸/改圆角都会重新取图
    val panelImage = remember(context, cornerPx, palette.themeSignature) {
        UiCorner.panelImageDrawable(context, cornerPx)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = metrics.minHeight)
            .clip(shape)
            .appSettingPanelBackground(
                // appSettingPanelBackground 的 normalColor 形参是 ColorInt，Color 需显式转 argb
                normalColor = rowColor.toArgb(),
                panelImage = panelImage,
                borderColor = null,
                radiusPx = cornerPx
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(modifier = Modifier.padding(metrics.contentPadding)) {
            content()
        }
    }
}

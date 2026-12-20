package io.legado.app.ui.widget.components

import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.theme.LocalEinkVisual
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 骨架屏亮度（CT-F-03 / 8F.3.2，纯函数便于单测）。
 *
 * @return null 表示走呼吸动画；非 null 表示静止在该亮度（墨水屏）
 */
internal fun staticSkeletonAlpha(animationsEnabled: Boolean): Float? =
    if (animationsEnabled) null else 0.75f

/**
 * 书架骨架屏（加载占位，MoRealm shimmer 思路轻量版：呼吸淡入淡出）
 */
@Composable
fun ShelfGridSkeleton(
    columns: Int = 3,
    itemCount: Int = 9,
    modifier: Modifier = Modifier
) {
    // CT-F-03 / 8F.3.2：墨水屏关闭滤波动画 ⇒ 骨架构图静止（固定 0.75 亮度，不产生持续重组/全刷）
    val eink = LocalEinkVisual.current
    val staticAlpha = staticSkeletonAlpha(eink.animationsEnabled)
    val alpha = if (staticAlpha == null) {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val animated by transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "skeletonAlpha"
        )
        animated
    } else {
        0.75f
    }

    // R28（2026-09-23）：骨架屏占位底改走面 token tabBackgroundColor（原取 M3 派生键 surfaceVariant）
    val base = androidx.compose.ui.graphics.Color(
        io.legado.app.lib.theme.rememberThemeUiPalette().tabBackgroundColor
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        for (i in 0 until itemCount step columns) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                for (j in 0 until columns) {
                    if (i + j >= itemCount) break
                    SkeletonItem(alpha = alpha, base = base, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SkeletonItem(
    alpha: Float,
    base: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.alpha(alpha)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(AppShapes.IconContainer)
                .background(base)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .height(14.dp)
                .clip(AppShapes.Tiny)
                .background(base)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(12.dp)
                .clip(AppShapes.Tiny)
                .background(base)
        )
    }
}

/**
 * 文件夹桌面专用骨架：与真实文件夹卡片同几何（1:1 卡片 + 同圆角/下方两行标签占位），
 * 网格列数/间距/内容边距由调用方传入以对齐真实 `LazyVerticalGrid`，避免出现竖长方形书封占位。
 * 墨水屏沿用静止亮度，非墨水屏呼吸淡入淡出；加载占位不滚动、不响应触摸。
 */
@Composable
fun FolderGridSkeleton(
    columns: Int,
    spacing: Dp,
    contentPadding: PaddingValues,
    cardShape: Shape = AppShapes.IconContainer,
    modifier: Modifier = Modifier,
    itemCount: Int = 32,
) {
    val eink = LocalEinkVisual.current
    val staticAlpha = staticSkeletonAlpha(eink.animationsEnabled)
    val alpha = if (staticAlpha == null) {
        val transition = rememberInfiniteTransition(label = "folderSkeleton")
        val animated by transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "folderSkeletonAlpha"
        )
        animated
    } else {
        staticAlpha
    }
    // 与通用骨架同源面 token（R28/J3：禁止 M3 派生色）
    val base = androidx.compose.ui.graphics.Color(
        io.legado.app.lib.theme.rememberThemeUiPalette().tabBackgroundColor
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns.coerceAtLeast(2)),
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = false,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        items(count = itemCount) {
            Column(
                modifier = Modifier.alpha(alpha),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(cardShape)
                        .background(base)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(12.dp)
                        .clip(AppShapes.Tiny)
                        .background(base)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.46f)
                        .height(12.dp)
                        .clip(AppShapes.Tiny)
                        .background(base)
                )
            }
        }
    }
}

/** 书架列表样式骨架屏（与单列/紧凑列表布局匹配，避免加载闪烁） */
@Composable
fun ShelfListSkeleton(
    compact: Boolean = false,
    itemCount: Int = 6,
    modifier: Modifier = Modifier
) {
    // CT-F-03 / 8F.3.2：墨水屏下列表骨架同样静止
    val eink = LocalEinkVisual.current
    val staticAlpha = staticSkeletonAlpha(eink.animationsEnabled)
    val alpha = if (staticAlpha == null) {
        val transition = rememberInfiniteTransition(label = "skeletonList")
        val animated by transition.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "skeletonListAlpha"
        )
        animated
    } else {
        staticAlpha
    }

    // R28（2026-09-23）：骨架屏占位底改走面 token tabBackgroundColor（原取 M3 派生键 surfaceVariant）
    val base = androidx.compose.ui.graphics.Color(
        io.legado.app.lib.theme.rememberThemeUiPalette().tabBackgroundColor
    )
    val coverSize = if (compact) 48.dp else 60.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(itemCount) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 76.dp else 96.dp)
                    .alpha(alpha),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(coverSize)
                        .clip(AppShapes.Chip)
                        .background(base)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(16.dp)
                            .clip(AppShapes.Tiny)
                            .background(base)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .height(12.dp)
                            .clip(AppShapes.Tiny)
                            .background(base)
                    )
                }
            }
        }
    }
}
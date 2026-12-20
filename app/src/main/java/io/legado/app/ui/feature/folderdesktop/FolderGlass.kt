package io.legado.app.ui.feature.folderdesktop

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeBackgroundFile
import io.legado.app.ui.theme.ThemeSync
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.stackBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * 文件夹毛玻璃渲染（Compose 实现）。
 *
 * folder-glass-page-transparency-20261209（A+C）后结构：
 * 1. 页面级 [FolderPageGlassBackdrop]：只绘制可调压暗层（默认透明，透出主界面壁纸）；
 * 2. 容器级 [folderGlassCardModifier]：卡片外壳半透明 tint + 描边 + 高光；
 * 3. 内容级：拼图/首字瓦片仍由调用方用 `readableSurface` 保证可读性下限。
 *
 * folder-glass-panel-frost-fontcolor-20261209：页面仍然透明，但**展开面板**恢复局部静态磨砂
 * （[FolderGlassPanelFrost] 使用预模糊纹理 + 页色 scrim）。纹理只在面板组合时加载，网格页不触发解码。
 */

/** 文件夹玻璃运行态（页面/卡片/面板共享）。 */
data class FolderGlassUiState(
    val spec: FolderGlassSpec = FolderGlassSpec.Disabled,
    val mode: FolderGlassMode = FolderGlassMode.Off,
    val isNight: Boolean = false,
)

/** 订阅三个玻璃 Pref + 主题版本，配置变化即重组。 */
@Composable
fun rememberFolderGlassSpec(): FolderGlassSpec {
    val context = LocalContext.current
    val themeVersion = ThemeSync.version
    var spec by remember(context) { mutableStateOf(readFolderGlassSpec()) }
    DisposableEffect(context, themeVersion) {
        spec = readFolderGlassSpec()
        val prefs = context.defaultSharedPreferences
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PreferKey.folderGlassEnabled ||
                key == PreferKey.folderGlassLevel ||
                key == PreferKey.folderPanelLiquidGlass ||
                key == PreferKey.folderGlassPageDim
            ) {
                spec = readFolderGlassSpec()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return spec
}

private fun readFolderGlassSpec() = FolderGlassSpec(
    enabled = AppConfig.folderGlassEnabled,
    level = AppConfig.folderGlassLevel,
    panelLiquid = AppConfig.folderPanelLiquidGlass,
    pageDim = AppConfig.folderGlassPageDim,
)

/** 解析当前应使用的渲染模式（含 E-Ink / 无壁纸降级）。 */
@Composable
fun rememberFolderGlassMode(spec: FolderGlassSpec): FolderGlassMode {
    val context = LocalContext.current
    val themeVersion = ThemeSync.version
    val hasWallpaper = remember(spec.enabled, themeVersion) {
        spec.enabled && ThemeBackgroundFile.current(context) != null
    }
    return resolveFolderGlassMode(
        enabled = spec.enabled,
        eInk = AppConfig.isEInkMode,
        hasWallpaper = hasWallpaper,
    )
}

/**
 * 取预模糊壁纸纹理（**仅展开面板使用**）；非 Glass 模式或加载中返回 null。
 *
 * key = 壁纸签名 + 日/夜 + 强度（10 档量化）；120ms 去抖合并连续变更。
 * 纹理由 [FolderGlassTextureCache] 全进程复用，缓存淘汰时不手动 recycle（可能仍被绘制层引用）。
 */
@Composable
fun rememberFolderGlassTexture(
    spec: FolderGlassSpec,
    mode: FolderGlassMode,
): ImageBitmap? {
    if (mode != FolderGlassMode.Glass) return null
    val context = LocalContext.current
    val themeVersion = ThemeSync.version
    val signature = remember(themeVersion) { backgroundSignature(context) }
    val isNight = AppConfig.isNightTheme
    val levelKey = (spec.safeLevel / 10) * 10
    val cacheKey = signature?.let { "$it|$isNight|$levelKey" }
    cacheKey?.let { FolderGlassTextureCache.get(it) }?.let { return it }
    if (cacheKey == null || signature == null) return null
    val path = signature.substringBefore('|')
    val state = produceState<ImageBitmap?>(null, cacheKey, path) {
        delay(120)
        val loaded = withContext(Dispatchers.IO) {
            runCatching { loadBlurredTexture(path, levelKey) }.getOrNull()
        }
        if (loaded != null) FolderGlassTextureCache.put(cacheKey, loaded)
        value = loaded
    }
    return state.value
}

private fun backgroundSignature(context: Context): String? =
    ThemeBackgroundFile.current(context)?.let { "${it.absolutePath}|${it.length()}|${it.lastModified()}" }

/** 未命中缓存时在 IO 线程解码缩略图并高斯模糊；任何失败返回 null。 */
private fun loadBlurredTexture(path: String, levelKey: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val maxEdge = max(bounds.outWidth, bounds.outHeight)
    if (maxEdge <= 0) return null
    var sample = 1
    while (maxEdge / (sample * 2) >= 128) {
        sample *= 2
    }
    val decodeOptions = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(path, decodeOptions) ?: return null
    val scaled = scaleToMaxEdge(decoded, 128)
    if (scaled !== decoded) decoded.recycle()
    val blurred = runCatching { scaled.stackBlur(folderGlassBlurRadiusPx(levelKey)) }.getOrNull()
    if (blurred == null) {
        scaled.recycle()
        return null
    }
    if (blurred !== scaled) scaled.recycle()
    return blurred.asImageBitmap()
}

private fun scaleToMaxEdge(bitmap: Bitmap, maxEdge: Int): Bitmap {
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= maxEdge) return bitmap
    val ratio = maxEdge.toFloat() / longest
    val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
    val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, width, height, true)
}

/** 预模糊纹理缓存：容量 2；不在 eviction 中 recycle（纹理可能仍被绘制层引用）。 */
internal object FolderGlassTextureCache {
    private val cache = LruCache<String, ImageBitmap>(2)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, value: ImageBitmap) {
        synchronized(cache) { cache.put(key, value) }
    }
}

/**
 * 展开面板静态磨砂：预模糊壁纸纹理（Crop）+ 页色 scrim。
 *
 * 页面网格保持透明，只有这块覆盖式整页面板需要磨砂底；`pageColor` 必须传**不透明**页色
 * （背景图模式下 `Context.backgroundColor` 为透明，会混成黑色）。
 */
@Composable
fun FolderGlassPanelFrost(
    state: FolderGlassUiState,
    pageColor: Color,
    texture: ImageBitmap,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = texture,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    pageColor.copy(
                        alpha = folderGlassPageScrimAlpha(state.spec.safeLevel, state.isNight)
                    )
                )
        )
    }
}

/**
 * 页面级玻璃底衬：Glass = 可调压暗（默认 0，完全透出壁纸）；TintOnly = 不透明页底。
 * Off 时调用方不应调用（直接返回，避免多画一层）。
 */
@Composable
fun FolderPageGlassBackdrop(
    state: FolderGlassUiState,
    pageColor: Color,
    modifier: Modifier = Modifier,
) {
    val mode = state.mode
    if (mode == FolderGlassMode.Off) return
    val alpha = if (mode == FolderGlassMode.Glass) {
        folderGlassPageDimAlpha(state.spec.safePageDim)
    } else {
        1f
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pageColor.copy(alpha = alpha))
    )
}

/**
 * 卡片外壳玻璃：tint + 1dp 描边 + 顶部高光；Off 时返回空 Modifier（调用方走实心卡面）。
 *
 * 描边/高光颜色由调用方按 [folderGlassStrokeColor] / [folderGlassHighlightAlpha] 计算，
 * **不得传文字色**（AD-10：日间文字色为黑，会把浅色卡染成黑边+黑雾）。
 *
 * 由调用方先 `clip(shape)` 再叠加，保证圆角一致。
 */
fun folderGlassCardModifier(
    state: FolderGlassUiState,
    pageColor: Color,
    glassStroke: Color,
    glassHighlight: Color,
    shape: androidx.compose.ui.graphics.Shape,
): Modifier {
    if (state.mode == FolderGlassMode.Off) return Modifier
    val level = state.spec.safeLevel
    return Modifier
        .background(pageColor.copy(alpha = folderGlassTintAlpha(level)))
        .border(1.dp, glassStroke, shape)
        .folderGlassHighlight(glassHighlight)
}

/** 顶部高光：顶部色块渐隐到透明的 42% 高度矩形（先画高光再画内容，避免盖住拼图）。 */
private fun Modifier.folderGlassHighlight(color: Color): Modifier = drawWithContent {
    val height = size.height * 0.42f
    if (height > 0f && color.alpha > 0f) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(color, Color.Transparent),
                startY = 0f,
                endY = height,
            ),
            size = Size(size.width, height),
        )
    }
    drawContent()
}

/** 玻璃模式下的文字光晕：用页面色描边，深浅主题都能提升模糊壁纸上的可读性。 */
fun folderGlassLabelShadow(pageColor: Color): Shadow =
    Shadow(color = pageColor.copy(alpha = 0.7f), offset = Offset.Zero, blurRadius = 4f)

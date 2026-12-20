package io.legado.app.ui.widget.compose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.composed
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeBackgroundFile
import io.legado.app.ui.theme.ThemeSync
import io.legado.app.utils.stackBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 4.21 实时模糊门控（AD-09）+ 4.24「减弱视觉效果」降级。
 *
 * 为什么必须门控：`Modifier.blur` 依赖 `RenderEffect`（**Android 12 / API 31+**），
 * 低于 31 调用会直接抛异常或渲染失效；本项目 minSdk=23，故必须显式判 SDK。
 * 另：`reduceVisualEffects`（无障碍/低端机）开启时即使 API 足够也走静态 tint，
 * 这是「宁可不用效果，也不能让界面糊成一片」的兜底口径。
 *
 * 判据抽成纯函数 [AppGlassBlurSpec.shouldBlur]，JVM 可直接断言，避免只能在真机上肉眼验。
 */
object AppGlassBlurSpec {

    /** `Modifier.blur` 真正可用的最低 SDK（RenderEffect 引入版本）。 */
    const val MIN_SDK_FOR_BLUR = Build.VERSION_CODES.S

    /**
     * 是否走真模糊。
     *
     * @param sdkInt 当前设备 SDK
     * @param reduceVisualEffects 用户是否开启「减弱视觉效果」
     * @param radiusDp 模糊半径；≤0 视为不需要模糊（避免空效果仍走 RenderEffect）
     */
    fun shouldBlur(sdkInt: Int, reduceVisualEffects: Boolean, radiusDp: Float): Boolean =
        sdkInt >= MIN_SDK_FOR_BLUR && !reduceVisualEffects && radiusDp > 0f
}

/**
 * 玻璃背板模糊：API 31+ 且未开启「减弱视觉效果」时真模糊，否则退化为 [fallbackTint]。
 *
 * @param radius 模糊半径（建议 12–24dp；越大越耗 GPU）
 * @param fallbackTint 降级底色（一般为半透明面 token）；为空则完全不画背景
 */
fun Modifier.appGlassBlur(radius: Dp, fallbackTint: Color? = null): Modifier = composed {
    val useBlur = AppGlassBlurSpec.shouldBlur(
        sdkInt = Build.VERSION.SDK_INT,
        reduceVisualEffects = AppConfig.reduceVisualEffects,
        radiusDp = radius.value
    )
    when {
        useBlur -> this.blur(radius)
        fallbackTint != null -> this.background(fallbackTint)
        else -> this
    }
}

/** 常用档位：顶栏/底栏 16dp、弹层背板 24dp（与 `AppElevation` 同族口径）。 */
object AppGlassBlurDefaults {
    val Chrome: Dp = 16.dp
    val Overlay: Dp = 24.dp
}

/**
 * chrome 玻璃配方常量（`ui-standards/material.md` §二）。
 *
 * 为什么是「预模糊纹理」而不是每帧 `RenderEffect`：chrome 背后是**静态**背景图（L0 页底层），
 * 内容不参与模糊（同文 §二 性能红线）。对静态底材做一次 128px 缩略 + 高斯，缓存后按屏拉伸，
 * 全 API 可用且每帧成本为 0；`Modifier.appGlassBlur`（真 `RenderEffect`）保留给**图像底材随内容滚动**
 * 的场景（顶栏壁纸、书籍详情头图）。
 */
object AppGlassChromeSpec {

    /** 玻璃态底色不透明度：低于此值文字对比不足，高于此值看不出底材（§二「72%」）。 */
    const val GLASS_TINT_ALPHA = 0.72f

    /** 降级态（无底材 / 减弱效果 / 墨水屏）实色不透明度：禁止透明穿透。 */
    const val FALLBACK_TINT_ALPHA = 0.96f

    /**
     * R40.6：有全局主题底图时，二级页顶栏是否应「透明透出宿主整屏底图」而非叠加预模糊整图横带。
     *
     * 条件：可用全局底图 + 沉浸开关开启 + 顶栏无包壁纸/无自定义背景 + 未降级（减弱效果/墨水屏）。
     * 命中后顶栏不取 [rememberChromeGlassTexture] 的 128px 缩略模糊纹理（避免被 Crop 成整图中部横带），
     * 与主 Tab（`MainTopBarView` 透明 + decorView 整屏底图）保持同一底图、同一裁切。
     */
    fun shouldRevealHostBackground(
        hasThemeBgImage: Boolean,
        immersiveManageBar: Boolean,
        hasTopBarWallpaper: Boolean,
        hasCustomTopBarBackground: Boolean,
        reduceVisualEffects: Boolean,
        eInk: Boolean
    ): Boolean = hasThemeBgImage &&
        immersiveManageBar &&
        !hasTopBarWallpaper &&
        !hasCustomTopBarBackground &&
        !reduceVisualEffects &&
        !eInk

    /** 判定玻璃背衬是否可用：无底材或有任一降级条件即不可用。 */
    fun canRenderGlass(
        hasBackdrop: Boolean,
        reduceVisualEffects: Boolean,
        eInk: Boolean,
        barAlpha: Float,
    ): Boolean = hasBackdrop && !reduceVisualEffects && !eInk && barAlpha < 0.99f

    /**
     * R5.2（M4 底材上限解耦）：顶栏容器实际使用的不透明度。
     *
     * 旧口径把「底材可见性」与「容器是否透明」耦合在一起（`barAlpha < 0.99` 才画底材）——
     * 于是页面底不透明时（管理页/设置页默认如此）底材永远被容器色实心盖住，等同「底材只在透明页存在」。
     * 解耦后：**只要存在底材且未降级**，容器改为按 [GLASS_TINT_ALPHA] 半透明叠在底材上，
     * 不透明页同样能透出底材（真机证据见 tasks R5.2 实拍）。
     *
     * @param barAlpha 顶栏原本的容器不透明度（来自 TopBarConfig/页面色）
     * @return 容器应使用的 alpha；降级或无底材时**原样返回**，保证像素零变化
     */
    fun resolveChromeTintAlpha(
        barAlpha: Float,
        hasBackdrop: Boolean,
        reduceVisualEffects: Boolean,
        eInk: Boolean,
    ): Float {
        if (!hasBackdrop || reduceVisualEffects || eInk) return barAlpha
        // 已比玻璃态更透的顶栏保持用户设定（不反向变实）
        return if (barAlpha >= 0.99f) GLASS_TINT_ALPHA else barAlpha
    }
}

/**
 * chrome 背衬纹理（预模糊的当前主题背景图缩略）。
 *
 * 返回 null 的全部情形都**必须**回落实色：无背景图 / 墨水屏 / 开启「减弱视觉效果」/ 解码失败。
 * 失败静默降级是刻意的——玻璃只是观感增强，不能因为它让页面画不出来。
 */
@Composable
fun rememberChromeGlassTexture(): ImageBitmap? {
    if (AppConfig.reduceVisualEffects || AppConfig.isEInkMode) return null
    val context = LocalContext.current
    // 主题/背景图变更后必须换纹理：ThemeSync 由 ThemeConfig 写入时 bump
    val themeVersion = ThemeSync.version
    val isNight = AppConfig.isNightTheme
    val signature = remember(themeVersion, isNight) {
        ThemeBackgroundFile.current(context)?.let {
            "${it.absolutePath}|${it.length()}|${it.lastModified()}"
        }
    } ?: return null
    ChromeGlassTextureCache.get(signature)?.let { return it }
    val loaded = produceState<ImageBitmap?>(null, signature) {
        val bitmap = withContext(Dispatchers.IO) {
            val path = signature.substringBefore('|')
            runCatching { loadChromeTexture(path) }.getOrNull()
        }
        if (bitmap != null) ChromeGlassTextureCache.put(signature, bitmap)
        value = bitmap
    }
    return loaded.value
}

/**
 * chrome 玻璃底衬：只画**已模糊的底材**，不画 tint。
 *
 * 为什么不自带 tint：容器色由宿组件自绘（`GlassTopAppBar` 的 `background(barColor)`），
 * 本层若再叠一次同色会造成「双份透明度」（0.7 叠 0.7 ≈ 0.91，玻璃直接变白片）。
 * 因此本层在无底材/降级时不画任何东西 ⇒ 视觉与改造前完全一致（零回归）。
 *
 * @param barAlpha 宿容器色的不透明度：≥0.99 视为不透明顶栏，无需底衬（省一次绘制）
 */
@Composable
fun AppGlassChromeBackdrop(
    barAlpha: Float,
    modifier: Modifier = Modifier,
    texture: ImageBitmap? = rememberChromeGlassTexture(),
) {
    val enabled = AppGlassChromeSpec.canRenderGlass(
        hasBackdrop = texture != null,
        reduceVisualEffects = AppConfig.reduceVisualEffects,
        eInk = AppConfig.isEInkMode,
        barAlpha = barAlpha
    )
    if (!enabled || texture == null) return
    Box(modifier = modifier) {
        Image(
            bitmap = texture,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** 预模糊纹理缓存：容量 2（日/夜各一），不在淘汰时 recycle（可能仍被绘制层引用）。 */
private object ChromeGlassTextureCache {
    private val cache = LruCache<String, ImageBitmap>(2)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, value: ImageBitmap) {
        synchronized(cache) { cache.put(key, value) }
    }
}

/** 解码 → 缩到 128px 长边 → 高斯；采样点远小于屏宽，拉伸后即为「磨砂」而非「马赛克」。 */
private fun loadChromeTexture(path: String): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
    if (maxEdge <= 0) return null
    var sample = 1
    while (maxEdge / (sample * 2) >= 128) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    ) ?: return null
    val longest = maxOf(decoded.width, decoded.height)
    val scaled = if (longest > 128) {
        val ratio = 128f / longest
        Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * ratio).toInt().coerceAtLeast(1),
            (decoded.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    } else {
        decoded
    }
    if (scaled !== decoded) decoded.recycle()
    val blurred = runCatching { scaled.stackBlur(10) }.getOrElse {
        scaled.recycle()
        return null
    }
    if (blurred !== scaled) scaled.recycle()
    return blurred.asImageBitmap()
}

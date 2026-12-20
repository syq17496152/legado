package io.legado.app.lib.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.toColorInt
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.ColorUtils as AppColorUtils
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import splitties.init.appCtx
import java.io.File

/** E-Ink 为纯纸面观感，不允许铺任何卡片/面板壁纸。 */
internal fun panelImageEnabled(isEInkMode: Boolean): Boolean = !isEInkMode

object UiCorner {

    private var panelBitmapKey: String? = null
    private var panelBitmap: Bitmap? = null

    fun scale(): Float {
        return AppConfig.uiCornerScale.coerceIn(0f, 3f)
    }

    fun panelRadius(context: Context): Float {
        return context.resources.getDimension(R.dimen.ui_panel_radius) * scale()
    }

    fun actionRadius(context: Context): Float {
        return context.resources.getDimension(R.dimen.ui_action_radius) * scale()
    }

    fun scaledDp(value: Float): Float {
        return value.dpToPx() * scale()
    }

    fun searchRadius(value: Float): Float {
        return if (AppConfig.uiCornerSearchFollow) {
            scaledDp(value)
        } else {
            value.dpToPx()
        }
    }

    fun effectMode(): String = "solid"

    fun layoutAlpha(): Float {
        return AppConfig.uiLayoutAlpha.coerceIn(0, 100) / 100f
    }

    fun surfaceColor(color: Int, pressed: Boolean = false): Int {
        val alpha = (layoutAlpha() + if (pressed) 0.08f else 0f).coerceIn(0f, 1f)
        return ColorUtils.setAlphaComponent(color, (alpha * 255).toInt())
    }

    fun effectStrokeColor(color: Int): Int {
        val base = if (AppColorUtils.isColorLight(color)) Color.BLACK else Color.WHITE
        val alpha = 0.10f
        return ColorUtils.setAlphaComponent(base, (alpha.coerceIn(0f, 0.5f) * 255).toInt())
    }

    private fun roundedColor(color: Int, radius: Float, pressed: Boolean, transparent: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(if (transparent) surfaceColor(color, pressed) else color)
        }
    }

    fun rounded(color: Int, radius: Float): GradientDrawable {
        return roundedColor(color, radius, false, true)
    }

    fun opaqueRounded(color: Int, radius: Float): GradientDrawable {
        return roundedColor(color, radius, false, false)
    }

    fun panelRounded(context: Context, color: Int, radius: Float): Drawable {
        val border = panelBorderColor(context)
        val base = if (border != null) {
            roundedStroke(color, radius, 1.dpToPx(), border)
        } else {
            rounded(color, radius)
        }
        val image = panelImageDrawable(context, radius)
        if (image == null) {
            return base
        }
        if (border == null) {
            return LayerDrawable(arrayOf(base, image))
        }
        return LayerDrawable(
            arrayOf(
                base,
                image,
                strokeOnly(radius, 1.dpToPx(), border)
            )
        )
    }

    fun panelInsetStrokeDrawable(
        context: Context,
        color: Int,
        radius: Float
    ): Drawable {
        return PanelInsetStrokeDrawable(
            color = surfaceColor(color),
            radius = radius,
            panelImage = panelImageDrawable(context, radius),
            strokeColor = panelBorderColor(context)
        )
    }

    /** R40.5：当前模式是否真的配置了可用的面板/卡片壁纸（E-Ink/空路径/文件缺失均 false）。 */
    fun hasPanelImage(context: Context): Boolean {
        if (!panelImageEnabled(AppConfig.isEInkMode)) return false
        val path = context.getPrefString(
            if (AppConfig.isNightTheme) PreferKey.panelBgImageN else PreferKey.panelBgImage
        )
        if (path.isNullOrBlank() || path.startsWith("http", ignoreCase = true)) return false
        return File(path).isFile
    }

    fun panelImageDrawable(
        context: Context,
        radius: Float,
        alphaMultiplier: Float = 1f
    ): Drawable? {
        // E-Ink 为纯纸面观感：与本类之外 ThemeConfig.getBgImage 的口径一致，卡片壁纸一律不铺
        if (!panelImageEnabled(AppConfig.isEInkMode)) return null
        val path = context.getPrefString(
            if (AppConfig.isNightTheme) PreferKey.panelBgImageN else PreferKey.panelBgImage
        )
        // R43.5：组合/绘制路径只读缓存，绝不主线程解码；未命中触发后台预热，完成后 ThemeSync.bump 重绘
        val bitmap = cachedPanelBitmap(path) ?: run {
            warmPanelBitmapAsync(path)
            return null
        }
        val mode = context.getPrefString(
            if (AppConfig.isNightTheme) PreferKey.panelBgScaleTypeN else PreferKey.panelBgScaleType
        ) ?: ThemeConfig.PANEL_BG_CROP
        return RoundedBitmapDrawable(
            bitmap = bitmap,
            radius = radius,
            fitInside = mode == ThemeConfig.PANEL_BG_FIT,
            alphaMultiplier = alphaMultiplier
        )
    }

    @Volatile
    private var panelWarmInFlightKey: String? = null

    private fun warmPanelBitmapAsync(path: String?) {
        if (path.isNullOrBlank() || path.startsWith("http", ignoreCase = true)) return
        val file = File(path)
        if (!file.exists()) return
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        if (panelWarmInFlightKey == key) return
        panelWarmInFlightKey = key
        io.legado.app.help.coroutine.Coroutine.async {
            loadPanelBitmap(path)
        }.onSuccess {
            if (panelWarmInFlightKey == key) panelWarmInFlightKey = null
            io.legado.app.ui.theme.ThemeSync.bump()
        }.onError {
            if (panelWarmInFlightKey == key) panelWarmInFlightKey = null
        }
    }

    fun warmPanelBitmap(context: Context = appCtx) {
        if (!panelImageEnabled(AppConfig.isEInkMode)) return
        val path = context.getPrefString(
            if (AppConfig.isNightTheme) PreferKey.panelBgImageN else PreferKey.panelBgImage
        )
        loadPanelBitmap(path)
    }

    fun roundedStroke(color: Int, radius: Float, strokeWidth: Int, strokeColor: Int): GradientDrawable {
        return rounded(color, radius).apply {
            setStroke(strokeWidth, strokeColor)
        }
    }

    fun strokeOnly(radius: Float, strokeWidth: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.TRANSPARENT)
            setStroke(strokeWidth, strokeColor)
        }
    }

    fun opaqueRoundedStroke(color: Int, radius: Float, strokeWidth: Int, strokeColor: Int): GradientDrawable {
        return opaqueRounded(color, radius).apply {
            setStroke(strokeWidth, strokeColor)
        }
    }

    fun actionSelector(defaultColor: Int, pressedColor: Int, radius: Float): StateListDrawable {
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), roundedColor(pressedColor, radius, true, false))
            addState(intArrayOf(android.R.attr.state_selected), roundedColor(pressedColor, radius, true, false))
            addState(intArrayOf(), opaqueRounded(defaultColor, radius))
        }
    }

    fun actionStrokeSelector(
        defaultColor: Int,
        pressedColor: Int,
        radius: Float,
        strokeWidth: Int,
        strokeColor: Int
    ): StateListDrawable {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                roundedColor(pressedColor, radius, true, false).apply {
                    setStroke(strokeWidth, strokeColor)
                }
            )
            addState(
                intArrayOf(android.R.attr.state_selected),
                roundedColor(pressedColor, radius, true, false).apply {
                    setStroke(strokeWidth, strokeColor)
                }
            )
            addState(intArrayOf(), opaqueRoundedStroke(defaultColor, radius, strokeWidth, strokeColor))
        }
    }

    fun loadPanelBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank() || path.startsWith("http", ignoreCase = true)) {
            panelBitmapKey = null
            panelBitmap = null
            return null
        }
        val file = File(path)
        if (!file.exists()) {
            panelBitmapKey = null
            panelBitmap = null
            return null
        }
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        panelBitmap?.takeIf { panelBitmapKey == key && !it.isRecycled }?.let { return it }
        return kotlin.runCatching {
            BitmapUtils.decodeBitmap(file.absolutePath, 1080, 1080)
        }.getOrNull()?.also {
            panelBitmapKey = key
            panelBitmap = it
        }
    }

    /** R43.5：只读已缓存 Bitmap（不触发解码）。 */
    private fun cachedPanelBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank() || path.startsWith("http", ignoreCase = true)) return null
        val file = File(path)
        if (!file.exists()) return null
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        return panelBitmap?.takeIf { panelBitmapKey == key && !it.isRecycled }
    }

    fun panelBorderColor(context: Context): Int? {
        // E-Ink 为纯纸面观感：与本类 panelImageEnabled 同口径，不绘制面板描边
        if (!panelImageEnabled(AppConfig.isEInkMode)) return null
        val key = if (AppConfig.isNightTheme) PreferKey.panelBorderColorN else PreferKey.panelBorderColor
        val value = context.getPrefString(key)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { applyPanelBorderAlpha(context, value.toColorInt()) }.getOrNull()
    }

    fun panelBorderAlpha(context: Context): Int {
        val key = if (AppConfig.isNightTheme) PreferKey.panelBorderAlphaN else PreferKey.panelBorderAlpha
        return context.getPrefInt(key, 100).coerceIn(0, 100)
    }

    private fun applyPanelBorderAlpha(context: Context, color: Int): Int {
        val alpha = panelBorderAlpha(context) * 255 / 100
        return ColorUtils.setAlphaComponent(color, alpha.coerceIn(0, 255))
    }

    class RoundedBitmapDrawable(
        private val bitmap: Bitmap,
        private val radius: Float,
        private val fitInside: Boolean,
        alphaMultiplier: Float = 1f
    ) : Drawable() {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            alpha = (layoutAlpha() * alphaMultiplier.coerceIn(1f, 4f) * 255).toInt().coerceIn(0, 255)
        }
        private val rect = RectF()
        private val matrix = Matrix()

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            if (bounds.isEmpty) return
            rect.set(bounds)
            val scale = if (fitInside) {
                minOf(bounds.width() / bitmap.width.toFloat(), bounds.height() / bitmap.height.toFloat())
            } else {
                maxOf(bounds.width() / bitmap.width.toFloat(), bounds.height() / bitmap.height.toFloat())
            }
            val dx = bounds.left + (bounds.width() - bitmap.width * scale) / 2f
            val dy = bounds.top + (bounds.height() - bitmap.height * scale) / 2f
            matrix.reset()
            matrix.setScale(scale, scale)
            matrix.postTranslate(dx, dy)
            paint.shader?.setLocalMatrix(matrix)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class PanelInsetStrokeDrawable(
        color: Int,
        private val radius: Float,
        private val panelImage: Drawable?,
        strokeColor: Int?
    ) : Drawable() {

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        private val strokePaint = strokeColor?.let {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f
                this.color = it
            }
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            if (bounds.isEmpty) return
            val strokeInset = 0.5f
            rect.set(
                bounds.left + strokeInset,
                bounds.top + strokeInset,
                bounds.right - strokeInset,
                bounds.bottom - strokeInset
            )
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            panelImage?.let {
                it.bounds = bounds
                it.draw(canvas)
            }
            strokePaint?.let {
                canvas.drawRoundRect(rect, radius, radius, it)
            }
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint?.alpha = alpha
            panelImage?.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            strokePaint?.colorFilter = colorFilter
            panelImage?.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
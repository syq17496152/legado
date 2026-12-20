package io.legado.app.ui.feature.folderdesktop

/**
 * 文件夹毛玻璃材质模型与纯函数（无 Android 依赖，便于 JVM 行为测试）。
 *
 * 设计：docs/specs/folder-glass-style-20261208/design.md §1.3。
 * 强度 `level` 统一口径 0–100：越界一律按 0/100 处理。
 */

/** 玻璃渲染模式：关闭 / 纯色半透明 / 模糊壁纸。 */
enum class FolderGlassMode { Off, TintOnly, Glass }

/** 三端共享的玻璃配置快照。 */
data class FolderGlassSpec(
    val enabled: Boolean,
    val level: Int,
    val panelLiquid: Boolean,
    /** 页面底压暗 0–100：0 = 完全透出壁纸，100 = 叠加 60% 页色。 */
    val pageDim: Int = 0,
) {
    val safeLevel: Int get() = level.coerceIn(0, 100)

    val safePageDim: Int get() = pageDim.coerceIn(0, 100)

    companion object {
        val Disabled = FolderGlassSpec(enabled = false, level = 55, panelLiquid = false)
    }
}

/** 128px 缩略纹理上的高斯模糊半径（px）：8–24。 */
fun folderGlassBlurRadiusPx(level: Int): Int {
    val safe = level.coerceIn(0, 100)
    return (8f + safe / 100f * 16f).toInt().coerceIn(8, 24)
}

/**
 * 页面级 scrim 透明度：0.36–0.64，夜间 +0.06，上限 0.72。
 *
 * 下限保证「深色主题 + 亮壁纸」最坏组合下正文仍可读（配合文字光晕）。
 */
fun folderGlassPageScrimAlpha(level: Int, isNight: Boolean): Float {
    val safe = level.coerceIn(0, 100)
    val base = 0.36f + safe / 100f * 0.28f
    val nightBoost = if (isNight) 0.06f else 0f
    return (base + nightBoost).coerceIn(0.36f, 0.72f)
}

/**
 * 页面底压暗透明度：0–0.60。
 *
 * folder-glass-page-transparency-20261209（A+C）：Glass 模式改为透出真实壁纸，
 * 不再使用固定 scrim；压暗仅作可读性调节，默认 0（完全透出）。
 */
fun folderGlassPageDimAlpha(pageDim: Int): Float {
    return (pageDim.coerceIn(0, 100) / 100f) * 0.60f
}

/** 卡片/面板外壳 tint 透明度：0.06–0.22。 */
fun folderGlassTintAlpha(level: Int): Float {
    val safe = level.coerceIn(0, 100)
    return (0.06f + safe / 100f * 0.16f).coerceIn(0.06f, 0.22f)
}

/**
 * 1dp 描边透明度：0.14–0.26。
 *
 * ⚠️ AD-10 起 UI 不再消费（描边改按 [folderGlassStrokeColor] 的底色档位，避免文字色染黑）；
 * 保留函数供既有单测与外部复用，勿在新代码中引用。
 */
fun folderGlassBorderAlpha(level: Int): Float {
    val safe = level.coerceIn(0, 100)
    return (0.14f + safe / 100f * 0.12f).coerceIn(0f, 1f)
}

/** 顶部高光透明度：0.06–0.12。 */
fun folderGlassHighlightAlpha(level: Int): Float {
    val safe = level.coerceIn(0, 100)
    return (0.06f + safe / 100f * 0.06f).coerceIn(0f, 1f)
}

/**
 * 玻璃卡片圆角（dp）：桌面文件夹用 16dp 的图标级圆角，与拼图内格（3~5dp）形成「大卡套小图」层级。
 *
 * 不复用 `AppShapes.Chip`(8dp)：后者是全站卡片/气泡 token，改它会波及 30+ 组件（AD-11）。
 */
const val FOLDER_CARD_CORNER_DP: Float = 16f

/**
 * 玻璃卡片描边色（ARGB，白色系）：**不得复用文字色**（AD-10）。
 *
 * 历史缺陷：日间 `primaryTextColor` 为黑色，被当作 1dp 描边（alpha≈0.21）+ 顶部渐变高光，
 * 浅色卡片被黑边/黑雾包裹，观感「发黑」。
 *
 * 档位：亮卡（不透明且亮度 > 150）白色 0.55（白底上靠色差分层，仍保留轮廓）；
 * 暗卡白色 0.22；输入带透明度（背景图模式下可能拿到透明页色）按暗卡档位兜底。
 */
fun folderGlassStrokeColor(pageColor: Int): Int {
    val alpha = (pageColor ushr 24) and 0xFF
    val r = (pageColor ushr 16) and 0xFF
    val g = (pageColor ushr 8) and 0xFF
    val b = pageColor and 0xFF
    val luminance = 0.299f * r + 0.587f * g + 0.114f * b
    val strokeAlpha = if (alpha >= 0xF0 && luminance > 150f) 0.55f else 0.22f
    return (strokeAlpha * 255f).toInt() shl 24 or 0xFFFFFF
}

/**
 * 顶部白高光透明度（按卡片底色分档）：暗卡沿用 0.06–0.12；亮卡 ×1.4（上限 0.18）。
 *
 * 原因：白色高光压在浅色卡上对比度天然更低，不提高档位会「看不见」（AD-10 Tradeoff）。
 */
fun folderGlassHighlightAlpha(level: Int, pageColor: Int): Float {
    val base = folderGlassHighlightAlpha(level)
    val alpha = (pageColor ushr 24) and 0xFF
    val r = (pageColor ushr 16) and 0xFF
    val g = (pageColor ushr 8) and 0xFF
    val b = pageColor and 0xFF
    val luminance = 0.299f * r + 0.587f * g + 0.114f * b
    val light = alpha >= 0xF0 && luminance > 150f
    return if (light) (base * 1.4f).coerceAtMost(0.18f) else base
}

/**
 * 顶部高光颜色（ARGB）：白色 + [folderGlassHighlightAlpha] 档位。
 *
 * 独立成函数而不是在 Compose 侧写 `Color.White.copy(...)`——取色 token 门禁 G-02 禁止 UI 层字面量色，
 * 白色高光同样走纯函数单源（与描边 [folderGlassStrokeColor] 对称）。
 */
fun folderGlassHighlightColor(level: Int, pageColor: Int): Int {
    val alpha = (folderGlassHighlightAlpha(level, pageColor) * 255f).toInt().coerceIn(0, 255)
    return alpha shl 24 or 0xFFFFFF
}

/**
 * 渲染模式判定：
 * - 未开启或墨水屏 ⇒ [FolderGlassMode.Off]（保持现状）；
 * - 有可用壁纸 ⇒ [FolderGlassMode.Glass]；
 * - 无壁纸（纯色主题/解码失败）⇒ [FolderGlassMode.TintOnly]。
 */
fun resolveFolderGlassMode(
    enabled: Boolean,
    eInk: Boolean,
    hasWallpaper: Boolean,
): FolderGlassMode = when {
    !enabled || eInk -> FolderGlassMode.Off
    hasWallpaper -> FolderGlassMode.Glass
    else -> FolderGlassMode.TintOnly
}

/**
 * 展开面板是否启用液态玻璃：总开关 + 面板开关 + Android 13+ + 采样源可用，四者缺一不可。
 *
 * @param sdkInt 当前设备 API level（注入而非直读 Build，便于单测）
 * @param hasSampleSource 壁纸采样层是否已注册且有尺寸
 */
fun canUseFolderPanelLiquidGlass(
    enabled: Boolean,
    panelLiquid: Boolean,
    sdkInt: Int,
    hasSampleSource: Boolean,
): Boolean = enabled && panelLiquid && sdkInt >= 33 && hasSampleSource

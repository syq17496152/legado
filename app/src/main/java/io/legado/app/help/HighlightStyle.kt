package io.legado.app.help

/**
 * F-P1-2 高亮规则系统（借鉴阅读T）
 * 高亮样式(可组合)。各通道独立可选:0 / null = 该通道关闭。
 * 颜色为 ARGB Int;线类装饰 color == 0 表示「跟随字色」。
 * 纯数据,序列化为 BookHighlight.style(JSON);手动高亮与后续关键词/正则规则共用。
 */
data class HighlightStyle(
    val fill: Int = 0,                 // 背景填充(含 alpha;0=不填充)
    val textColor: Int = 0,            // 字体色(0=保持阅读默认字色)
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Underline? = null,  // 下划线(含波浪/虚线/点线/双线);null=无
    val strike: Deco? = null,          // 删除线;null=无
    val box: Deco? = null,             // 方框;null=无
    val emphasis: Deco? = null,        // 着重号(字下圆点);null=无
    val fontPath: String = "",         // 自定义字体路径(空=跟随阅读字体)
    /**
     * R12.4 语义色板槽位（见 [HighlightPalette.Slot]）：
     * 非空表示本样式的颜色由色板派生 → 渲染时按**当前阅读器态**（白天/夜间/墨水屏）解析；
     * 为 null 表示用户手选色或旧数据 → 原样使用，**不做自动改写**。
     */
    val paletteSlot: String? = null,
    /** R1a：背景填充形状（null = 矩形，与改造前等价） */
    val fillShape: FillShape? = null,
    /** R1a：文字阴影（null = 无阴影，与改造前等价） */
    val shadow: Shadow? = null,
    /**
     * R26：**相对字号倍率**（null/1.0 = 与正文同字号，零回归）。
     *
     * ⚠ 结构约束（实施期实测，2026-09-24）：本阅读器正文是**预排版**的
     * （`TextChapterLayout` 用单一 paint 逐字测量列宽），本字段在**绘制期**覆写画笔字号
     * ⇒ 只影响字形大小，不参与列宽测量。故域收敛在 [MIN_FONT_SCALE]..[MAX_FONT_SCALE]（±10%），
     * 与既有「加粗/斜体」在绘制期的可接受漂移同量级；超域会被 [sanitized] 夹回。
     * 升级路径：若要支持更大范围，需把该字段引入排版测量（列宽按样式分档），属排版引擎级改造。
     */
    val fontScale: Float? = null,
    /**
     * R26：**字距增量（em）**（null/0 = 不改，零回归）；域 [MIN_LETTER_SPACING_EM]..[MAX_LETTER_SPACING_EM]。
     *
     * 语义说明（与 spec「相对倍率」的差异，实施期裁定）：`Paint.letterSpacing` 的默认值是 **0**，
     * 「相对倍率」乘 0 恒为 0（等于该通道永不生效）⇒ 本字段实现为**em 增量**（加法），才有可感知语义。
     */
    val letterSpacingEm: Float? = null,
    /**
     * R-03：高亮**背景图**（本地文件路径 / `content://` URI；null 或空白 = 无背景图）。
     *
     * 与 [fill] 的关系：背景图是底层纹理，[fill] 非 0 时按半透明叠加在其上（形成色调统一）。
     * 与 legacy `HighlightRule.bgImage` 的关系：规则编辑保存时以本字段为准；
     * 旧数据仍在 legacy 字段时由 `HighlightRule.toHighlightStyle()` 合并进来。
     */
    val bgImage: String? = null,
    /** R-03：背景图填充模式（取值见 [BgFit]；越界由 [sanitized] 夹回） */
    val bgImageFit: Int = BgFit.TILE,
    /**
     * R-03：背景图缩放倍率（相对文字框尺寸；null = 1.0）。
     *
     * 可空原因：GSON 反序列化缺字段时 `Float?` 为 null，而非 0（后者会被当成"缩到不可见"）。
     */
    val bgImageScale: Float? = null,
    /** R-03：外扩档位（[BgExtend]；0 小 / 1 中 / 2 大），决定背景图相对文字外框的外扩量 */
    val bgImageExtend: Int = BgExtend.SMALL,
    /**
     * R-03：点九边角保护比例（0~0.45 四边同值；null = 默认 [DEFAULT_BG_INSET]）。
     *
     * 语义：源图左右（上下）各取该比例作为**不拉伸的角区**，中间区域单/双轴拉伸。
     * 简化说明：不解析 `.9.png` 的 chunk inset 信息（Android 无公开读取 API），
     * 用统一比例近似；已知上限：非正方形纹理的角区比例无法逐边独立设置；
     * 升级路径：新增四边独立 inset 字段并在编辑器暴露为四个滑块。
     */
    val bgImageInset: Float? = null
) {
    data class Underline(
        val kind: Kind = Kind.SOLID,
        val color: Int = 0,
        /** 线宽（px）；null = 未设置 → 渲染取 [resolvedWidth]（保持旧观感零回归） */
        val width: Float? = null,
        /** 线距（px，基线上方偏移量）；null = 未设置 → 渲染取 [resolvedDistance] */
        val distance: Float? = null
    ) {
        /** 实际绘制线宽：未设置回退默认 1.5f（与改造前硬编码一致） */
        val resolvedWidth: Float get() = width ?: DEFAULT_WIDTH

        /** 实际绘制线距：未设置回退默认 2f（与改造前硬编码一致） */
        val resolvedDistance: Float get() = distance ?: DEFAULT_DISTANCE

        companion object {
            /** 与改造前下划线硬编码线宽一致（零回归基线） */
            const val DEFAULT_WIDTH = 1.5f

            /** 与改造前下划线硬编码线距一致（零回归基线） */
            const val DEFAULT_DISTANCE = 2f
        }
    }
    data class Deco(val color: Int = 0)              // color==0 跟随字色
    enum class Kind { SOLID, WAVY, DASHED, DOTTED, DOUBLE }

    /** R-03：背景图填充模式常量（配 `bgImageFit` 使用） */
    object BgFit {
        /** 平铺：源图按原尺寸重复，适合小纹理 */
        const val TILE = 0

        /** 拉伸：九宫格切片拉伸铺满（点九默认），角区不拉伸 */
        const val STRETCH = 1

        /** 居中裁剪：保持源图比例、铺满后裁剪多余部分 */
        const val CENTER_CROP = 2

        /** 完整显示：保持源图比例、完整居中（可能留白） */
        const val FIT_CENTER = 3

        const val MIN = TILE
        const val MAX = FIT_CENTER
    }

    /** R-03：背景图外扩档位（相对文字外框向四周外扩，营造"贴纸/胶带"感） */
    object BgExtend {
        const val SMALL = 0
        const val MEDIUM = 1
        const val LARGE = 2

        const val MIN = SMALL
        const val MAX = LARGE
    }

    /** R1a：背景填充形状。RECTANGLE 为默认（与改造前逐列矩形等价） */
    enum class FillShape { RECTANGLE, ROUNDED, MARKER, HALF, BASELINE, PILL }

    /**
     * R1a：文字阴影。颜色允许半透明（不参与色板槽位替换，见 [HighlightPalette.resolve]）。
     * radius/dx/dy 单位为 px。
     */
    data class Shadow(
        val radius: Float = 0f,
        val dx: Float = 0f,
        val dy: Float = 0f,
        val color: Int = 0
    ) {
        /**
         * 归一化：`radius` 过小视为**无阴影**（`"shadow": {}` 反序列化得 radius=0 的兜底），
         * 并把偏移/半径夹到合理域，防手改 JSON 写出极端值导致整列描边。
         */
        fun normalized(): Shadow? {
            val r = radius.coerceIn(0f, 25f)
            if (r < 0.5f) return null
            return copy(radius = r, dx = dx.coerceIn(-25f, 25f), dy = dy.coerceIn(-25f, 25f))
        }
    }

    /** R1a：实际填充形状（未设置 → 矩形，零回归） */
    val resolvedFillShape: FillShape get() = fillShape ?: FillShape.RECTANGLE

    /** 是否含非矩形填充形状（缩进列跳过判定的输入） */
    val hasNonRectFillShape: Boolean get() = resolvedFillShape != FillShape.RECTANGLE

    /** 完全空样式(等价于「无高亮」) */
    val isEmpty: Boolean
        get() = fill == 0 && textColor == 0 && !bold && !italic &&
                underline == null && strike == null && box == null && emphasis == null &&
                fontPath.isEmpty() && shadow == null && !hasFontOverrides && !hasBgImage

    /** R-03：是否配置了背景图（空白字符串视同未配置） */
    val hasBgImage: Boolean
        get() = !bgImage.isNullOrBlank()

    /** R-03：实际填充模式（越界回落平铺） */
    val resolvedBgImageFit: Int
        get() = bgImageFit.takeIf { it in BgFit.MIN..BgFit.MAX } ?: BgFit.TILE

    /** R-03：实际缩放倍率（null/越界回落 1.0~域内） */
    val resolvedBgImageScale: Float
        get() = (bgImageScale ?: 1f).coerceIn(MIN_BG_SCALE, MAX_BG_SCALE)

    /** R-03：实际点九边角保护比例（null 用默认；越界夹到合法域） */
    val resolvedBgImageInset: Float
        get() = (bgImageInset ?: DEFAULT_BG_INSET).coerceIn(0f, MAX_BG_INSET)

    /** R-03：实际外扩档位（越界夹到 SMALL..LARGE） */
    val resolvedBgImageExtend: Int
        get() = bgImageExtend.coerceIn(BgExtend.MIN, BgExtend.MAX)

    /** R26：是否设置了字号/字距覆写（两者都属「绘制期覆写」通道） */
    val hasFontOverrides: Boolean
        get() = fontScale != null || letterSpacingEm != null

    /** 实际字号倍率：未设置或 ≤0 回退 1.0（零回归基线） */
    val resolvedFontScale: Float
        get() = fontScale?.takeIf { it > 0f } ?: 1f

    /** 实际字距增量（em）：未设置回退 0（零回归基线） */
    val resolvedLetterSpacingEm: Float
        get() = letterSpacingEm ?: 0f

    /** 是否需要「逐列绘制」(任何非纯背景填充的通道都需要) */
    val needsPerColumnDraw: Boolean
        get() = textColor != 0 || bold || italic ||
                underline != null || strike != null || box != null || emphasis != null ||
                fontPath.isNotEmpty() || hasFontOverrides

    /**
     * 空值兜底（健壮性）。
     *
     * 背景：本类经 GSON 反序列化（`BookHighlight.style` / `HighlightRule.styleJson`）时，
     * 缺失的字段会被写入 **null**（GSON 不调用 Kotlin 默认值），使「非空声明」在运行期失效——
     * 一旦后续调用 `copy()` 就会抛
     * `NullPointerException: Parameter specified as non-null is null: ... parameter fontPath`。
     *
     * 处置（**统一归一化出口**）：补齐可空风险字段（`fontPath`），并归一化新增通道
     * （阴影半径过小 → 无阴影；下划线线宽/线距夹到合法域）。
     * 调用点：反序列化出口（`HighlightRule.toHighlightStyle` / `BookHighlight.styleObj` /
     * `CssStyleParser`）与色板解析入口（[HighlightPalette.resolve]）。
     */
    fun sanitized(): HighlightStyle {
        @Suppress("SENSELESS_COMPARISON")
        var s = if (fontPath == null) copy(fontPath = "") else this
        // R1a：阴影归一化（`radius` 过小 → 视为无阴影，防 `"shadow": {}` 造成整列描边）
        val normalizedShadow = s.shadow?.normalized()
        if (normalizedShadow != s.shadow) s = s.copy(shadow = normalizedShadow)
        // B2-④：线宽/线距越界兜底（手改 JSON / 旧数据；域与 HighlightRuleStore.sanitizeRule 一致）
        s.underline?.let { u ->
            val w = u.width?.coerceIn(0.1f, 10f)
            val d = u.distance?.coerceIn(0f, 20f)
            if (w != u.width || d != u.distance) {
                s = s.copy(underline = u.copy(width = w, distance = d))
            }
        }
        // R26：字号倍率/字距增量越界兜底（手改 JSON 写出极端值 → 会与相邻列重叠/整行挤压）
        s.fontScale?.let { scale ->
            val clamped = scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            if (clamped != scale) s = s.copy(fontScale = clamped)
        }
        s.letterSpacingEm?.let { em ->
            val clamped = em.coerceIn(MIN_LETTER_SPACING_EM, MAX_LETTER_SPACING_EM)
            if (clamped != em) s = s.copy(letterSpacingEm = clamped)
        }
        // R-03：背景图归一（空白路径视为未配置；fit/extend/scale/inset 越界夹回，
        // 防手改 JSON 写出缩放 0（不可见）或外扩过大（盖住邻行））
        if (s.bgImage?.isBlank() == true) s = s.copy(bgImage = null)
        if (s.hasBgImage) {
            val fit = s.bgImageFit.coerceIn(BgFit.MIN, BgFit.MAX)
            val extend = s.bgImageExtend.coerceIn(BgExtend.MIN, BgExtend.MAX)
            val scale = s.bgImageScale?.coerceIn(MIN_BG_SCALE, MAX_BG_SCALE)
            val inset = s.bgImageInset?.coerceIn(0f, MAX_BG_INSET)
            if (fit != s.bgImageFit || extend != s.bgImageExtend ||
                scale != s.bgImageScale || inset != s.bgImageInset
            ) {
                s = s.copy(
                    bgImageFit = fit,
                    bgImageExtend = extend,
                    bgImageScale = scale,
                    bgImageInset = inset
                )
            }
        }
        return s
    }

    companion object {
        /**
         * R26 字号倍率域（±10%）。
         *
         * 定档依据：正文预排版（列宽按单一 paint 测量），绘制期覆写字形大小会带来与「加粗」
         * 同量级的相邻列漂移；±10% 是「可感知但不破坏版式」的上界。
         */
        const val MIN_FONT_SCALE = 0.9f
        const val MAX_FONT_SCALE = 1.1f

        /** R26 字距增量域（em）：0～+0.1em（再大则整行超宽） */
        const val MIN_LETTER_SPACING_EM = 0f
        const val MAX_LETTER_SPACING_EM = 0.1f

        /** R-03 背景图缩放域（0.5~2.0 倍；再小不可见、再大锯齿明显） */
        const val MIN_BG_SCALE = 0.5f
        const val MAX_BG_SCALE = 2f

        /** R-03 点九边角保护默认比例（四角各 25% 不拉伸） */
        const val DEFAULT_BG_INSET = 0.25f

        /** R-03 点九边角保护上限（超过 45% 中间区过窄，拉伸会糊成一团） */
        const val MAX_BG_INSET = 0.45f
    }
}

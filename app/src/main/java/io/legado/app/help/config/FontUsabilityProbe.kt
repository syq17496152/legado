package io.legado.app.help.config

import android.graphics.Paint
import android.graphics.Typeface
import java.io.File

/**
 * 字体可用性探测（Android 侧）。
 *
 * 设备实测（Android 9）：`Typeface.createFromFile` 对**非法文件不抛异常**，而是返回系统默认
 * `Typeface`（伪字体的 hash 与 `Typeface.DEFAULT` 完全一致）⇒ 仅判断「不抛异常」会把伪字体
 * 当成可用。因此采用三重判据：
 * 1. 能创建且**不是**系统默认 Typeface；
 * 2. 抽样字形存在（中/英/数字/中文标点）；
 * 3. 与默认字体的测量结果完全一致时标记 `warn-same-metrics`（合法字体也可能命中，仅提示）。
 *
 * 注意：创建 Typeface 有 IO 开销，调用方应放到 `Dispatchers.IO`。
 */
object FontUsabilityProbe {

    private val SAMPLE_GLYPHS = listOf("中", "A", "0", "，")
    private const val SAMPLE_TEXT = "中文测试ABC"

    data class Result(val usable: Boolean, val reason: String)

    fun probe(file: File): Result {
        if (!file.isFile || file.length() <= 0L) {
            return Result(false, "file-missing")
        }
        val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull()
            ?: return Result(false, "create-failed")
        return probe(typeface)
    }

    fun probe(typeface: Typeface): Result {
        val default = Typeface.DEFAULT
        if (typeface == default || typeface.equals(default)) {
            return Result(false, "fallback-to-default")
        }
        val paint = Paint().apply { this.typeface = typeface }
        val missing = SAMPLE_GLYPHS.filterNot { paint.hasGlyph(it) }
        if (missing.isNotEmpty()) {
            return Result(false, "missing-glyphs:$missing")
        }
        val defaultWidth = Paint().apply { this.typeface = default }.measureText(SAMPLE_TEXT)
        if (paint.measureText(SAMPLE_TEXT) == defaultWidth) {
            return Result(true, "warn-same-metrics")
        }
        return Result(true, "ok")
    }

    /** 按文件路径探测（路径不存在/不可读均判不可用）。 */
    fun probe(path: String): Result {
        if (path.isBlank()) return Result(false, "blank-path")
        return probe(File(path))
    }
}

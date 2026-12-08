package io.legado.app.utils

/**
 * 图片降采样比率（纯函数，供 `BitmapUtils` / `SvgUtils` 共用；零 Android 依赖 ⇒ JVM 可测）。
 *
 * 缺陷背景：两处旧实现都是 `width?.let { src / it }`，调用方在布局尚未测量完成时传入 0
 * ⇒ `ArithmeticException: / by zero`（BitmapUtils 侧会被脱困成破图，SvgUtils 侧直接抛）。
 * 现统一口径：**期望尺寸 null/<=0 视为该维不限制**，原图尺寸未知返回 -1。
 *
 * @param src       原图该维尺寸（<=0 表示未知 ⇒ 返回 -1，由调用方按「不缩放」处理）
 * @param requested 期望显示尺寸（null 或 <=0 表示该维不限制）
 * @return `src / requested`（可能为 0，表示原图小于目标）；无法计算返回 -1
 */
internal fun imageSampleRatio(src: Int, requested: Int?): Int {
    if (src <= 0) return -1
    val target = requested?.takeIf { it > 0 } ?: return -1
    return src / target
}

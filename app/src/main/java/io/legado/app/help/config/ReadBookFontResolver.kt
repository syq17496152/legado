package io.legado.app.help.config

import java.io.File

/**
 * W4-5.1（D4 / U-P0-2）：阅读字体跨设备备份/恢复的路径归一与解析。
 *
 * 缺陷背景：`ReadBookConfig.import` 期望包内是**纯文件名**（`configDir.getFile(fontName)`），
 * 而整包备份此前既没把字体文件打进 ZIP，也没把 `textFont` 归一 ⇒ 换机恢复后必然丢字体。
 *
 * 口径：
 * - 备份侧 [toBareName] 归一为纯文件名（与 `BgTextConfigDialog.exportConfig` 同口径）；
 * - 恢复侧 [resolve] 把纯文件名（或已失效的旧绝对路径）解析到本机 `externalFiles/font/<name>`；
 * - 解析不到返回空串 ⇒ 调用方回落系统字体并留日志，避免"看起来还在、其实没生效"。
 */
object ReadBookFontResolver {

    /** 取末段文件名（同时兼容 `/` 与 `\`，便于 JVM 单测跨平台）。 */
    fun toBareName(stored: String): String =
        stored.substringAfterLast('/').substringAfterLast('\\')

    /**
     * 是否可备份的字体文件：统一走 [FontFormatPolicy]（ttf/otf/ttc）。
     *
     * 历史口径曾包含 woff/woff2，但 Android `Typeface` 不支持这两种格式，
     * 继续声明会导致「备份携带了却恢复后无法使用」的误导。
     */
    fun isFontFileName(name: String): Boolean = FontFormatPolicy.isReaderFont(name)

    /**
     * 把配置里记录的字体引用解析为**本机可用**的路径。
     *
     * @param stored 配置值（本机绝对路径 / 纯文件名 / 旧设备绝对路径）
     * @param fontDir 本机字体目录（`externalFiles/font`）
     * @param exists 存在性判定（便于单测替换）
     * @return 可用绝对路径；文件缺失或不是字体时返回空串
     */
    fun resolve(stored: String, fontDir: String, exists: (String) -> Boolean): String {
        if (stored.isBlank()) return ""
        // 同机恢复/未搬家：原路径仍有效就直接用，避免无意义改写
        if (exists(stored)) return stored
        val name = toBareName(stored)
        if (!isFontFileName(name)) return ""
        if (fontDir.isBlank()) return ""
        val candidate = File(fontDir, name).absolutePath
        return if (exists(candidate)) candidate else ""
    }
}

package io.legado.app.help.config

/**
 * 阅读字体格式白名单（单一来源）。
 *
 * 收口原因：字体选择列表此前用正则只认 `ttf/otf`，而备份/模板侧的扩展名声明又包含
 * `woff/woff2`，两处口径不一致 ⇒ 实测中 `ttc`（系统/Windows 中文字体常见格式）在列表里
 * 不可见，而 `woff/woff2` 被误当作阅读字体格式（Android `Typeface` 并不支持）。
 *
 * Android `Typeface.createFromFile` 实际支持：TrueType(`ttf`)、CFF(`otf`)、集合(`ttc`，取首个 face)。
 */
object FontFormatPolicy {

    /** 阅读字体允许的扩展名（小写）。 */
    val READER_EXTENSIONS = setOf("ttf", "otf", "ttc")

    /** 单字体文件体积上限：64MB（覆盖常见中文字体；超限在导入期拒绝）。 */
    const val MAX_FILE_BYTES: Long = 64L * 1024 * 1024

    /** 取小写扩展名（无扩展名返回空串）。 */
    fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()

    /** 是否可作为阅读字体（按扩展名）。 */
    fun isReaderFont(name: String): Boolean =
        extensionOf(name) in READER_EXTENSIONS
}

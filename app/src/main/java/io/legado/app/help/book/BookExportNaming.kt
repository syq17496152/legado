package io.legado.app.help.book

import io.legado.app.utils.normalizeFileName

/**
 * T1-28：导出文件名兜底（纯函数 ⇒ JVM 可单测）。
 *
 * 缺陷：导出名直接拼「书名 作者」，含 `/ \ : * ? " < > |`、超长、或命中 Windows 保留名时
 * 创建文件失败（界面只回「导出失败」，用户无从得知原因）。
 *
 * 口径：非法字符统一 `_`、去首尾空白、主名截断 120 字符、空名回落「未命名」、
 * Windows 保留名（CON/PRN/AUX/NUL/COM1-9/LPT1-9）加 `_` 前缀。
 */
object BookExportNaming {

    private val WINDOWS_RESERVED = Regex(
        "^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])$",
        RegexOption.IGNORE_CASE
    )

    const val MAX_BASE_LENGTH = 120
    const val FALLBACK_NAME = "未命名"

    fun sanitize(raw: String, suffix: String): String {
        var base = raw.normalizeFileName().trim()
        if (base.length > MAX_BASE_LENGTH) {
            base = base.take(MAX_BASE_LENGTH).trim()
        }
        if (base.isBlank()) {
            base = FALLBACK_NAME
        }
        if (WINDOWS_RESERVED.matches(base)) {
            base = "_$base"
        }
        return "$base.$suffix"
    }
}

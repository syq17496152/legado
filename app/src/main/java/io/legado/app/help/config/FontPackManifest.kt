package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/**
 * 字体包清单（`fontpack.json`）模型与校验（纯 JVM，无 Android 依赖）。
 *
 * 包结构：
 * ```
 * fontpack.json          # 本清单
 * fonts/<file>           # 字体文件（ttf/otf/ttc）
 * LICENSES/NOTICE.txt    # 许可说明
 * ```
 *
 * 安全口径：清单只是「期望值」，导入时仍以实际文件为准逐项校验；
 * 这里只负责格式与字段边界，避免非法包进入后续流程。
 */
object FontPackManifestParser {

    const val SUPPORTED_VERSION = 1

    /** 清单文件体积上限：512KB。 */
    const val MAX_MANIFEST_BYTES = 512 * 1024

    /** 单个包内字体数量上限。 */
    const val MAX_FONTS = 64

    @Keep
    data class Manifest(
        val formatVersion: Int = 0,
        val id: String = "",
        val name: String = "",
        val version: String = "",
        val license: String = "",
        val note: String? = null,
        val fonts: List<Font> = emptyList()
    )

    @Keep
    data class Font(
        val file: String = "",
        val family: String? = null,
        val type: String? = null,
        val sizeBytes: Long = 0L,
        val sha256: String? = null
    )

    /**
     * 解析并校验清单。
     *
     * @throws IllegalArgumentException 任一校验失败（调用方负责提示与清理）
     */
    fun parse(json: String): Manifest {
        require(json.isNotBlank()) { "字体包清单为空" }
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_MANIFEST_BYTES) {
            "字体包清单超过 ${MAX_MANIFEST_BYTES / 1024}KB"
        }
        val manifest = GSON.fromJsonObject<Manifest>(json)
            .getOrElse { throw IllegalArgumentException("字体包清单不是合法 JSON：${it.message}") }
        return validate(manifest)
    }

    /** 校验字段边界（可单独用于已反序列化对象）。 */
    fun validate(manifest: Manifest): Manifest {
        require(manifest.formatVersion == SUPPORTED_VERSION) {
            "不支持的字体包版本：${manifest.formatVersion}（当前支持 $SUPPORTED_VERSION）"
        }
        require(manifest.id.isNotBlank() && manifest.id.length <= 128) { "字体包 id 非法" }
        require(manifest.name.isNotBlank() && manifest.name.length <= 200) { "字体包名称非法" }
        require(manifest.version.isNotBlank() && manifest.version.length <= 64) { "字体包版本号非法" }
        require(manifest.license.isNotBlank() && manifest.license.length <= 64) { "字体包许可标识非法" }
        require(manifest.fonts.isNotEmpty()) { "字体包内没有字体" }
        require(manifest.fonts.size <= MAX_FONTS) { "字体包字体数超过 $MAX_FONTS" }
        manifest.fonts.forEach { validateFont(it) }
        return manifest
    }

    private fun validateFont(font: Font) {
        require(font.file.isNotBlank() && font.file.length <= 260) { "字体文件路径非法" }
        require(isSafeRelativeFontPath(font.file)) { "字体文件路径越界：${font.file}" }
        require(FontFormatPolicy.isReaderFont(font.file)) {
            "不支持的字体格式：${font.file}（仅支持 ttf/otf/ttc）"
        }
        require(font.sizeBytes >= 0L) { "字体体积非法：${font.file}" }
        require(font.sizeBytes <= FontFormatPolicy.MAX_FILE_BYTES) {
            "字体文件超过 ${FontFormatPolicy.MAX_FILE_BYTES / (1024 * 1024)}MB：${font.file}"
        }
        font.sha256?.takeIf { it.isNotBlank() }?.let {
            require(it.length == 64 && it.all { ch -> ch.isDigit() || ch in 'a'..'f' || ch in 'A'..'F' }) {
                "字体哈希非法：${font.file}"
            }
        }
    }

    /** 只接受 `fonts/<单段文件名>`，拒绝绝对路径、`..`、反斜杠与目录穿越。 */
    internal fun isSafeRelativeFontPath(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.startsWith("/") || path.startsWith("\\")) return false
        if (path.contains('\\')) return false
        if (path.contains("..")) return false
        val segments = path.split('/')
        return segments.size == 2 && segments[0] == "fonts" &&
            segments[1].isNotBlank() && segments[1] != "." && segments[1] != ".."
    }
}

package io.legado.app.help.resource

import io.legado.app.constant.AppLog
import io.legado.app.help.config.ReaderTemplateManager
import io.legado.app.help.config.ThemePackageManager
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * W4-5.19（R-NG-01）统一资源**只读清单**。
 *
 * 设计边界（施工级深挖已定）：M 已有主题包与阅读模板包两套完整体系
 * （导入/校验/原子替换/回滚都在各自 Manager 内），**不再新建安装器**。
 * 本对象只做「聚合展示」：类型 / id / 名称 / 版本 / sha256 / 来源，
 * 供统一入口页列出，安装/校验/回滚仍跳各自现有页面。
 *
 * sha256 口径：主题包取 `theme.json` 字节；阅读模板取 `exportJson(id)` 文本字节 ——
 * 都是「同一资源重复导出结果稳定」的表示，便于用户比对两份包是否同一版本。
 */
object ResourceRegistry {

    enum class Type(val label: String) {
        THEME("主题包"),
        READER_TEMPLATE("阅读模板")
    }

    data class ResourceEntry(
        val type: Type,
        val id: String,
        val name: String,
        val version: String,
        /** 64 位小写十六进制；拿不到内容时为空串（不阻塞清单展示） */
        val sha256: String,
        val source: String,
        /** Delta v2.1：主题包区分日/夜（同日/夜同名时列表可区分）；非主题为 null */
        val isNightTheme: Boolean? = null
    )

    /** 聚合清单（IO 操作；单条失败只跳过该条并留痕，不影响其它资源）。 */
    suspend fun list(): List<ResourceEntry> = withContext(IO) {
        val result = arrayListOf<ResourceEntry>()
        result.addAll(loadThemes())
        result.addAll(loadReaderTemplates())
        result
    }

    private suspend fun loadThemes(): List<ResourceEntry> {
        val entries = arrayListOf<ResourceEntry>()
        listOf(false, true).forEach { night ->
            kotlin.runCatching { ThemePackageManager.loadLocalOnly(night) }
                .onFailure { AppLog.put("资源清单：主题包读取失败（night=$night）", it) }
                .onSuccess { themes ->
                    themes.forEach { entry ->
                        val pkg = entry.packageInfo
                        val manifest = File(File(ThemePackageManager.rootDir, pkg.dirName), "theme.json")
                        entries.add(
                            ResourceEntry(
                                type = Type.THEME,
                                id = pkg.dirName,
                                name = pkg.name,
                                version = pkg.updatedAt.toString(),
                                sha256 = sha256HexOf(manifest),
                                source = entry.source.name,
                                isNightTheme = night
                            )
                        )
                    }
                }
        }
        return entries.distinctBy { it.type to it.id }
    }

    private fun loadReaderTemplates(): List<ResourceEntry> {
        return kotlin.runCatching {
            ReaderTemplateManager.loadCatalog().entries.map { entry ->
                val json = ReaderTemplateManager.exportJson(entry.id)
                ResourceEntry(
                    type = Type.READER_TEMPLATE,
                    id = entry.id,
                    name = entry.name,
                    version = entry.template.schemaVersion.toString(),
                    sha256 = json?.let { sha256Hex(it.toByteArray(Charsets.UTF_8)) } ?: "",
                    source = entry.source.name
                )
            }
        }.getOrElse {
            AppLog.put("资源清单：阅读模板读取失败", it)
            emptyList()
        }
    }

    private fun sha256HexOf(file: File): String {
        if (!file.isFile) return ""
        return kotlin.runCatching { sha256Hex(file.readBytes()) }.getOrDefault("")
    }

    /** SHA-256 十六进制（小写）；纯函数，便于 JVM 单测。 */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        digest.forEach { b ->
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"
}

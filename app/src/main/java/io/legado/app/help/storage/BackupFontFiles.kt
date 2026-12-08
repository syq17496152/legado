package io.legado.app.help.storage

import io.legado.app.help.config.ReadBookFontResolver

/**
 * W4-5.1（D4 / U-P0-2）：字体文件纳入备份的收集计划（纯逻辑，便于单测）。
 *
 * 只收集「当前可读 + 扩展名合法」的字体，并按备份名去重（同名不同源只留首个）——
 * 与 `ReadBookConfig.import` 按文件名落盘 `externalFiles/font/<name>` 的语义一致，
 * 否则两份同名文件会在恢复侧互相覆盖。
 */
internal object BackupFontFiles {

    data class Entry(val path: String, val name: String)

    /**
     * @param paths 配置中记录的字体引用（绝对路径或 content URI）
     * @param docName 取显示名（content URI 需查 DocumentFile；文件路径取末段）
     * @param exists 判断引用当前是否可读
     */
    fun plan(
        paths: List<String>,
        docName: (String) -> String,
        exists: (String) -> Boolean
    ): List<Entry> {
        val usedNames = hashSetOf<String>()
        val entries = arrayListOf<Entry>()
        paths.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { path ->
                if (!exists(path)) return@forEach
                val name = docName(path).ifBlank { ReadBookFontResolver.toBareName(path) }
                if (!ReadBookFontResolver.isFontFileName(name)) return@forEach
                if (usedNames.add(name)) entries.add(Entry(path, name))
            }
        return entries
    }
}

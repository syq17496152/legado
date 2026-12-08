package io.legado.app.help.book

import io.legado.app.help.cache.CacheTierPolicy
import java.io.File

/**
 * W4-5.2（E2 / R-NS-22）：按预算清扫缓存根目录（纯文件系统逻辑，JVM 可测）。
 *
 * 只做执行：把每本书目录的文件交给 [CacheTierPolicy] 计划，再按计划删除；
 * 正文与未知类型一律不动（策略层已保证），`pinnedFolders` 内的书整体跳过。
 */
internal object CacheBudgetSweeper {

    data class Result(val scannedBooks: Int, val deletedFiles: Int)

    fun sweep(
        root: File,
        pinnedFolders: Set<String>,
        budget: CacheTierPolicy.Budget
    ): Result {
        val bookDirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        var deleted = 0
        bookDirs.forEach { bookDir ->
            val entries = arrayListOf<CacheTierPolicy.Entry>()
            bookDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val relativePath = file.relativeTo(bookDir).path
                entries.add(
                    CacheTierPolicy.Entry(
                        path = relativePath,
                        tier = CacheTierPolicy.tierOf(relativePath),
                        sizeBytes = file.length(),
                        lastModified = file.lastModified()
                    )
                )
            }
            CacheTierPolicy.planEviction(
                entries = entries,
                budget = budget,
                pinned = bookDir.name in pinnedFolders
            ).forEach { relativePath ->
                if (File(bookDir, relativePath).delete()) deleted++
            }
        }
        return Result(scannedBooks = bookDirs.size, deletedFiles = deleted)
    }
}

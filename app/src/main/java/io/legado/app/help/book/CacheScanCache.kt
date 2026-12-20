package io.legado.app.help.book

import java.io.File

/**
 * 缓存管理扫描的进程内缓存（ADR-02）：
 * - manifest 解析结果按「路径 + mtime + size」失效；
 * - 缓存目录 `.nb` 计数按「目录路径 + 目录 mtime」失效（目录 mtime 随文件增删变化）。
 * 仅进程内使用，不落盘；写/删 manifest 时由 [CacheManifestHelper] 主动失效。
 */
object CacheScanCache {

    private data class ManifestEntry(
        val mtime: Long,
        val length: Long,
        val manifest: CacheBookManifest?,
    )

    private data class NbCountEntry(
        val dirMtime: Long,
        val count: Int,
    )

    private val manifests = HashMap<String, ManifestEntry>()
    private val nbCounts = HashMap<String, NbCountEntry>()

    /**
     * 读取 manifest（带 mtime/length 缓存）。loader 仅在缓存未命中时执行。
     * 文件不存在时返回 null 且不缓存（避免后续文件出现前误命中）。
     */
    @Synchronized
    fun manifest(file: File, loader: (File) -> CacheBookManifest?): CacheBookManifest? {
        if (!file.isFile) {
            manifests.remove(file.absolutePath)
            return null
        }
        val mtime = file.lastModified()
        val length = file.length()
        val key = file.absolutePath
        val cached = manifests[key]
        if (cached != null && cached.mtime == mtime && cached.length == length) {
            return cached.manifest
        }
        val loaded = loader(file)
        manifests[key] = ManifestEntry(mtime, length, loaded)
        return loaded
    }

    /** 统计缓存目录内 `.nb` 文件数量（按目录 mtime 缓存；目录不存在返回 0）。 */
    @Synchronized
    fun nbCount(cacheDir: File): Int {
        if (!cacheDir.isDirectory) {
            nbCounts.remove(cacheDir.absolutePath)
            return 0
        }
        val mtime = cacheDir.lastModified()
        val key = cacheDir.absolutePath
        val cached = nbCounts[key]
        if (cached != null && cached.dirMtime == mtime) {
            return cached.count
        }
        val count = cacheDir.list()?.count { it.endsWith(".nb") } ?: 0
        nbCounts[key] = NbCountEntry(mtime, count)
        return count
    }

    @Synchronized
    fun invalidateManifest(file: File) {
        manifests.remove(file.absolutePath)
    }

    @Synchronized
    fun invalidateDir(cacheDir: File) {
        nbCounts.remove(cacheDir.absolutePath)
    }

    @Synchronized
    fun clear() {
        manifests.clear()
        nbCounts.clear()
    }
}

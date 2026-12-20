package io.legado.app.data.entities

import io.legado.app.constant.AppPattern
import io.legado.app.utils.MD5Utils
import kotlin.math.min

/**
 * 缓存管理页轻量候选投影（ADR-01）：仅取匹配磁盘缓存目录所需的最小列，
 * 避免为找出少量有缓存的书而物化全部在线书籍的全字段实体。
 */
data class CacheBookCandidate(
    val bookUrl: String = "",
    val name: String = "",
) {
    /** 与 [Book.getFolderNameNoCache] 完全同口径，用于匹配缓存目录名。 */
    fun folderName(): String {
        return name.replace(AppPattern.fileNameRegex, "").let {
            it.substring(0, min(9, it.length)) + MD5Utils.md5Encode16(bookUrl)
        }
    }
}

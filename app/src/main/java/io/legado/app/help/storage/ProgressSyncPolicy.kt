package io.legado.app.help.storage

import io.legado.app.data.entities.BookProgress
import java.io.FileNotFoundException
import java.net.URLDecoder

/**
 * T0-09/10/11：云端阅读进度同步的判定内核（纯函数 ⇒ JVM 可单测）。
 *
 * T0-09：区分「云端确实没有」与「网络/认证失败」——后者绝不能用本地进度反向覆盖云端。
 * T0-10：进度文件名是 URL 编码形态，而 WebDAV 列表返回的是解码名 ⇒ 需解码后再建键/查键。
 * T0-11：以服务器 `lastModify` 与本地 `syncTime` 比较水位，相等不拉取。
 */
object ProgressSyncPolicy {

    sealed class Fetch {
        data class Ok(val progress: BookProgress) : Fetch()
        object NotFound : Fetch()
        data class Failed(val error: Throwable) : Fetch()
    }

    enum class Action { UPLOAD, DOWNLOAD, SAME, SKIP }

    /**
     * 失败归因：404 / FileNotFound / 消息含 "not found" ⇒ NotFound；其余 ⇒ Failed。
     */
    fun classify(httpCode: Int?, error: Throwable?): Fetch {
        if (httpCode == 404) return Fetch.NotFound
        if (error != null) {
            if (error is FileNotFoundException) return Fetch.NotFound
            val msg = error.localizedMessage.orEmpty()
            if (msg.contains("404") || msg.contains("not found", ignoreCase = true)) {
                return Fetch.NotFound
            }
            return Fetch.Failed(error)
        }
        return Fetch.Failed(IllegalStateException("未知的进度拉取失败"))
    }

    /** 三态 → 动作（Failed 一律 SKIP：不下载也不上传）。 */
    fun decide(fetch: Fetch, localIndex: Int, localPos: Int): Action {
        return when (fetch) {
            is Fetch.Failed -> Action.SKIP
            Fetch.NotFound -> Action.UPLOAD
            is Fetch.Ok -> {
                val remote = fetch.progress
                when {
                    remote.durChapterIndex > localIndex -> Action.DOWNLOAD
                    remote.durChapterIndex < localIndex -> Action.UPLOAD
                    remote.durChapterPos > localPos -> Action.DOWNLOAD
                    remote.durChapterPos < localPos -> Action.UPLOAD
                    else -> Action.SAME
                }
            }
        }
    }

    /** T0-11：仅当云端更新时间严格大于本地水位才拉取（相等说明已同步过）。 */
    fun shouldPull(lastModify: Long, syncTime: Long): Boolean {
        return lastModify > syncTime
    }

    /**
     * T0-10：把 URL 编码的进度文件名还原为可读键（列表 API 返回的 displayName 已解码）。
     * 解码失败时原样返回（宁可查不到，也不抛错打断整批同步）。
     */
    fun decodeKey(encoded: String): String {
        return kotlin.runCatching {
            URLDecoder.decode(encoded, "UTF-8")
        }.getOrDefault(encoded)
    }
}

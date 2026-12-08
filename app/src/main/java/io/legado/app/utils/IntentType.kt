package io.legado.app.utils

import android.net.Uri
import java.io.File

object IntentType {

    fun from(uri: Uri): String {
        return from(uri.toString())
    }

    fun from(file: File): String {
        return from(file.absolutePath)
    }

    fun from(path: String?): String {
        val suffix = path
            ?.substringAfterLast(File.separator)
            ?.substringAfterLast(".", "")
            ?.lowercase()
        return when (suffix) {
            // 2026-12-02：audio/video 两行原先写反（mp3 被标成 video/*、mp4 被标成 audio/*），
            // 导致下载管理“打开文件”匹配错应用或打不开。
            "m4a", "mp3", "mid", "xmf", "ogg", "wav" -> "audio/*"
            "3gp", "mp4" -> "video/*"
            "jpg", "gif", "png", "jpeg", "bmp" -> "image/*"
            "", "txt", "json", "log" -> "text/plain"
            "apk" -> "application/vnd.android.package-archive"
            else -> "*/*"
        }
    }

}
package io.legado.app.help.quality

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * R30.2 报告导出落盘：Android 10+ 写 MediaStore.Downloads（公共下载目录，免存储权限），
 * 低版本回退到应用专属下载目录（同样免权限）。失败抛异常由调用方提示。
 */
object QualityReportExportStore {

    const val MIME_CSV = "text/csv"
    const val MIME_MARKDOWN = "text/markdown"

    /**
     * 保存文本文件。
     * @return Android 10+ 返回展示文件名；低版本返回绝对路径
     */
    fun save(context: Context, fileName: String, mimeType: String, content: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("MediaStore openOutputStream failed")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                // 写失败清理占位行，避免 Downloads 出现空文件
                kotlin.runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return fileName
        }
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        return file.absolutePath
    }
}

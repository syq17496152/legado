package io.legado.app.help.share

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.QRCodeUtils
import io.legado.app.utils.sendToClip
import io.legado.app.utils.share
import io.legado.app.utils.shareWithQr
import io.legado.app.utils.toastOnUi

/**
 * R28.1 统一分享出口：四类对象的系统分享 / 二维码 / 复制只经本单源，
 * 页面菜单不再自拼 `Intent(ACTION_SEND)`（二维码内容恒取 [SharePayload.qrContent]，R28.2）。
 *
 * R28.3 分享前脱敏检查：命中敏感字段时先弹确认「去掉后分享 / 仍要分享 / 取消」，
 * 日志只记字段名与数量（[ShareSanitize.logSummary]），不含字段值。
 *
 * R28.7：二维码先选「保存到相册（MediaStore）/ 分享给他人 / 取消」，失败给可读提示。
 */
object ShareLauncher {

    /** 文本分享（书源/订阅/书籍/摘录文本）或文件分享（摘录图片卡片） */
    fun share(
        context: Context,
        payload: SharePayload,
        title: String = context.getString(R.string.share),
    ) {
        confirmSensitive(context, payload) { safe ->
            val file = safe.file
            if (file != null) {
                context.share(file, safe.mimeType)
            } else {
                context.share(safe.text, title)
            }
        }
    }

    /** 二维码分享：内容来自同一 payload（[SharePayload.qrContent]），禁止另行拼接 */
    fun shareQr(
        context: Context,
        payload: SharePayload,
        title: String = context.getString(R.string.share),
        errorCorrectionLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.L,
    ) {
        confirmSensitive(context, payload) { safe ->
            val activity = context as? AppCompatActivity
            if (activity == null) {
                shareQrDirect(context, safe, title, errorCorrectionLevel)
            } else {
                activity.showComposeConfirmDialog(
                    title = activity.getString(R.string.qr_share_dialog_title),
                    message = activity.getString(R.string.qr_share_dialog_message),
                    positiveText = activity.getString(R.string.qr_save_to_gallery),
                    negativeText = activity.getString(R.string.qr_share_via_system),
                    neutralText = activity.getString(android.R.string.cancel),
                    onPositive = { saveQrToGallery(activity, safe) },
                    onNegative = { shareQrDirect(activity, safe, title, errorCorrectionLevel) },
                )
            }
        }
    }

    /** 复制到剪贴板；`sanitized=true` 时复制去掉登录信息后的副本 */
    fun copy(context: Context, payload: SharePayload, sanitized: Boolean = false) {
        val text = if (sanitized) payload.sanitizedText else payload.text
        if (payload.hasSensitive) {
            AppLog.put(ShareSanitize.logSummary(payload.hits) + " action=copy_sanitized=$sanitized")
        }
        context.sendToClip(text)
    }

    /**
     * R28.7 二维码存相册：Android 10+ 走 MediaStore（`Pictures/Legado`，不额外申请存储权限）；
     * 低版本走 `MediaStore.Images.Media.insertImage`；成功/失败均给出可读提示。
     */
    fun saveQrToGallery(context: Context, payload: SharePayload): Boolean {
        val bitmap = QRCodeUtils.createQRCode(payload.qrContent, errorCorrectionLevel = ErrorCorrectionLevel.L)
        if (bitmap == null) {
            context.toastOnUi(R.string.text_too_long_qr_error)
            return false
        }
        val saved = kotlin.runCatching {
            val displayName = "qrcode_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                insertQrViaMediaStore(context, bitmap, displayName)
            } else {
                MediaStore.Images.Media.insertImage(context.contentResolver, bitmap, displayName, null) != null
            }
        }.getOrDefault(false)
        if (saved) {
            context.toastOnUi(R.string.qr_saved_to_gallery)
        } else {
            context.toastOnUi(R.string.qr_save_failed)
        }
        return saved
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun insertQrViaMediaStore(context: Context, bitmap: Bitmap, displayName: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Legado")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: error("qr output stream unavailable")
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            true
        } catch (t: Throwable) {
            kotlin.runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    private fun shareQrDirect(
        context: Context,
        payload: SharePayload,
        title: String,
        errorCorrectionLevel: ErrorCorrectionLevel,
    ) {
        context.shareWithQr(payload.qrContent, title, errorCorrectionLevel)
    }

    /**
     * R28.3 命中敏感字段 → 弹确认框；无命中 / 非 Activity 上下文直接放行。
     * 三选项语义：positive=去掉后分享（脱敏副本）、negative=仍要分享（原样）、neutral=取消。
     */
    private fun confirmSensitive(
        context: Context,
        payload: SharePayload,
        onConfirmed: (SharePayload) -> Unit,
    ) {
        if (!payload.hasSensitive) {
            onConfirmed(payload)
            return
        }
        val activity = context as? AppCompatActivity
        if (activity == null) {
            onConfirmed(payload)
            return
        }
        val fields = payload.hitFieldNames.joinToString(" / ")
        activity.showComposeConfirmDialog(
            title = activity.getString(R.string.share_sanitize_title),
            message = activity.getString(R.string.share_sanitize_message, fields),
            positiveText = activity.getString(R.string.share_sanitize_remove),
            negativeText = activity.getString(R.string.share_sanitize_as_is),
            neutralText = activity.getString(android.R.string.cancel),
            onPositive = {
                AppLog.put(ShareSanitize.logSummary(payload.hits) + " action=remove")
                onConfirmed(payload.withSanitized())
            },
            onNegative = {
                AppLog.put(ShareSanitize.logSummary(payload.hits) + " action=as_is")
                onConfirmed(payload)
            },
            onNeutral = {
                AppLog.put(ShareSanitize.logSummary(payload.hits) + " action=cancel")
            },
        )
    }
}

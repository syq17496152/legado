package io.legado.app.ui.widget.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.help.error.AppError
import io.legado.app.help.error.AppErrorDiag
import io.legado.app.ui.widget.compose.AppUiTokens
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 三档错误 UI 的单源（R30.7）：整页 [AppErrorView] / 非阻塞 [showErrorToast] / 需决策的 [AppErrorDialog]。
 *
 * 文案与可重试性全部来自 [AppError]，页面不得自拼「出错了」；诊断统一走 [AppErrorDiag]
 * （已脱敏，不含 URL / cookie / 书名）。
 */
@Composable
fun AppErrorView(
    error: AppError,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onCopyDiag: (() -> Unit)? = null,
    fillMaxSize: Boolean = true,
) {
    EmptyStatePlaceholder(
        icon = Icons.Default.Warning,
        title = errorMessageText(error),
        subtitle = errorCodeText(error),
        primaryAction = onRetry?.let { EmptyStateAction(stringResource(R.string.retry), it) },
        secondaryActions = onCopyDiag?.let {
            listOf(EmptyStateAction(stringResource(R.string.copy_error_detail), it))
        } ?: emptyList(),
        modifier = modifier,
        fillMaxSize = fillMaxSize,
    )
}

/**
 * 需用户决策的错误弹层（重试 / 复制诊断 / 关闭）。
 *
 * 与 `ConfirmDialog` 同源（M3 AlertDialog + `AppUiTokens.dialogStyle()` 直色），只多一个可选动作槽，
 * 避免为此另造一套弹层外观（R10.3 收口后 Compose 弹层是唯一形态）。
 */
@Composable
fun AppErrorDialog(
    error: AppError,
    onDismiss: () -> Unit,
    extraText: String? = null,
    onRetry: (() -> Unit)? = null,
    onCopyDiag: (() -> Unit)? = null,
) {
    val style = AppUiTokens.dialogStyle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = errorMessageText(error), style = MaterialTheme.typography.titleMedium) },
        text = {
            Text(
                text = listOfNotNull(extraText, errorCodeText(error))
                    .filter { it.isNotBlank() }
                    .joinToString("\n"),
                textAlign = TextAlign.Start,
                color = style.secondaryText,
            )
        },
        confirmButton = {
            TextButton(onClick = { onRetry?.invoke() ?: onDismiss() }) {
                Text(
                    text = stringResource(if (onRetry != null) R.string.retry else R.string.close),
                    color = style.accent,
                )
            }
        },
        dismissButton = if (onCopyDiag != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onCopyDiag) {
                        Text(text = stringResource(R.string.copy_error_detail), color = style.accent)
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.close))
                    }
                }
            }
        } else {
            null
        },
    )
}

/** 非阻塞提示（Toast）：只给可读文案，不展示 code 与 detail。 */
fun showErrorToast(context: Context, error: AppError) {
    Toast.makeText(context, errorMessageText(context, error), Toast.LENGTH_LONG).show()
}

/**
 * 复制脱敏诊断串到剪贴板。
 * @return false = 剪贴板不可用（调用方应回退为弹层内直接展示 code）
 */
fun copyErrorDiag(context: Context, error: AppError): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(
        ClipData.newPlainText(
            "AppError",
            AppErrorDiag.build(
                error = error,
                timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
                versionName = kotlin.runCatching { AppConst.appInfo.versionName }.getOrDefault(""),
                model = Build.MODEL ?: "",
                sdkInt = Build.VERSION.SDK_INT,
            )
        )
    )
    Toast.makeText(context, R.string.copy_complete, Toast.LENGTH_SHORT).show()
    return true
}

@Composable
private fun errorMessageText(error: AppError): String =
    if (error.messageRes == AppError.NO_MESSAGE) {
        stringResource(R.string.download_error_code, error.code)
    } else {
        stringResource(error.messageRes)
    }

private fun errorMessageText(context: Context, error: AppError): String =
    if (error.messageRes == AppError.NO_MESSAGE) {
        context.getString(R.string.download_error_code, error.code)
    } else {
        context.getString(error.messageRes)
    }

@Composable
private fun errorCodeText(error: AppError): String =
    if (error.code.isBlank()) "" else stringResource(R.string.download_error_code, error.code)

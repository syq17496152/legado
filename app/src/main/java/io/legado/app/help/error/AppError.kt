package io.legado.app.help.error

import androidx.annotation.StringRes
import io.legado.app.R

/**
 * 展示层错误分类：回答「用户能做什么」，而不是「服务端返回什么」。
 *
 * 与 AE-02 的关系：协议层的唯一词汇表是 `api/error/ApiErrorCode`（BAD_REQUEST/NOT_FOUND/
 * UNSUPPORTED/UPSTREAM/TIMEOUT/INTERNAL，带 httpStatus 与 retryable），服务 Web/MCP/播放上行；
 * 本枚举只服务**页面展示与处置建议**（重试 / 去设置 / 仅说明），两者不互相替代，也不新建第三套。
 */
enum class ErrorCategory {
    /** 网络/源站：可原样重试 */
    NETWORK,

    /** 内容解析/解密/转封装：重试无意义，需换源或换格式 */
    PARSE,

    /** 权限/授权：需用户去设置页授予 */
    PERMISSION,

    /** 存储/IO：多为空间或读写失败，可重试 */
    STORAGE,

    /** 未归类：保守可重试，避免把可恢复问题锁死 */
    UNKNOWN
}

/**
 * 单一错误模型（R30.6）：页面禁止自拼「出错了」文案，一律由本类给出 code/分类/文案/可重试性。
 *
 * @param code 原始错误码（保持既有枚举 name，便于日志与下载任务表对齐）
 * @param category 展示层分类，决定 UI 的建议动作
 * @param messageRes 本地化文案资源；[NO_MESSAGE] 表示无专用文案，UI 退化为「错误：<code>」
 * @param retryable 是否值得给「重试」按钮
 * @param detail 诊断细节，**只进日志/诊断串，禁止直接展示给用户**（可能含 URL、主机名等）
 */
data class AppError(
    val code: String,
    val category: ErrorCategory,
    @StringRes val messageRes: Int,
    val retryable: Boolean,
    val detail: String? = null
) {

    companion object {
        /** 无专用文案的哨兵值；`@StringRes` 不认 0，故用常量表达「不引用资源」。 */
        const val NO_MESSAGE = 0

        /**
         * 下载域错误码 → [AppError]（唯一入口，替代页面里的 `when (errorCode)` 文案映射）。
         *
         * 码值来自 `DownloadService` 写入 `DownloadTaskEntity.errorCode` 的枚举 name；未知码按
         * [ErrorCategory.UNKNOWN] + 可重试处理，并保留原始 code 供 UI 展示（行为与改造前一致）。
         * `detail` 恒为 null：码值本身不含 URL / cookie，异常原文不得上行到 UI。
         */
        fun fromDownloadCode(code: String?): AppError = when (code) {
            null -> AppError("", ErrorCategory.UNKNOWN, NO_MESSAGE, retryable = true)
            "HTTP" -> AppError("HTTP", ErrorCategory.NETWORK, R.string.download_error_http, true)
            "NETWORK" -> AppError("NETWORK", ErrorCategory.NETWORK, R.string.download_error_network, true)
            "INCOMPLETE" -> AppError("INCOMPLETE", ErrorCategory.NETWORK, R.string.download_error_incomplete, true)
            "IO" -> AppError("IO", ErrorCategory.STORAGE, R.string.download_error_io, true)
            // 目录/存储权限缺失：重试无效，须引导用户去授权（R21.5 产生该码）
            "PERMISSION" -> AppError(
                "PERMISSION", ErrorCategory.PERMISSION, R.string.download_need_storage_permission, false
            )
            // 加密流不支持：换源或换清晰度才有意义
            "ENCRYPT" -> AppError("ENCRYPT", ErrorCategory.PARSE, R.string.download_error_encrypt, false)
            // 转封装失败 / 格式不支持：本机能力问题，重试无意义
            "NATIVE_REMUX" -> AppError("NATIVE_REMUX", ErrorCategory.PARSE, R.string.download_error_remux, false)
            "UNSUPPORTED" -> AppError("UNSUPPORTED", ErrorCategory.PARSE, R.string.download_error_unsupported, false)
            else -> AppError(code, ErrorCategory.UNKNOWN, NO_MESSAGE, retryable = true)
        }

        /**
         * R30.9 备份域：备份/恢复失败码 → [AppError]（与通知/页面共用单源）。
         * 备份与恢复均可原参数重试；文案复用 `backup_fail_generic`，异常原文只进日志。
         */
        fun fromBackupCode(code: String?): AppError = when (code) {
            "BACKUP_FAILED", "RESTORE_FAILED" ->
                AppError(code, ErrorCategory.STORAGE, R.string.backup_fail_generic, retryable = true)
            else -> AppError(code ?: "BACKUP_FAILED", ErrorCategory.UNKNOWN, R.string.backup_fail_generic, retryable = true)
        }

        /**
         * R30.9 体检域：`SourceQualityChecker` 的 `FailureKind.name` → [AppError]。
         * 超时/网络可重试；脚本与规则失败是确定性失败，重试只会拉长巡检。
         */
        fun fromQualityFailureCode(code: String?): AppError = when (code) {
            "TIMEOUT" -> AppError("TIMEOUT", ErrorCategory.NETWORK, R.string.import_check_state_failed, retryable = true)
            "NETWORK" -> AppError("NETWORK", ErrorCategory.NETWORK, R.string.import_check_state_failed, retryable = true)
            "SCRIPT" -> AppError("SCRIPT", ErrorCategory.PARSE, R.string.import_check_state_failed, retryable = false)
            else -> AppError(code ?: "NONE", ErrorCategory.UNKNOWN, R.string.import_check_state_failed, retryable = false)
        }

        /**
         * R30.9 导入域：`OnlineImportFailureKind.name` → [AppError]（文案复用 `online_import_error_*` 单源）。
         * kind 以字符串传入，避免 help 层反向依赖 ui 层枚举。
         */
        fun fromImportKind(kind: String?): AppError = when (kind) {
            "SOURCE_URL_INVALID" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_source_url, false)
            "CREDENTIALS_NOT_ALLOWED" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_credentials, false)
            "LOCALHOST_NOT_ALLOWED" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_localhost, false)
            "UNSAFE_ADDRESS" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_unsafe_address, false)
            "HOST_UNRESOLVED" -> AppError(kind, ErrorCategory.NETWORK, R.string.online_import_error_host_unresolved, true)
            "HTTP_STATUS" -> AppError(kind, ErrorCategory.NETWORK, R.string.online_import_error_http_status, true)
            "TOO_LARGE" -> AppError(kind, ErrorCategory.STORAGE, R.string.online_import_error_too_large, false)
            "EMPTY_DOWNLOAD" -> AppError(kind, ErrorCategory.NETWORK, R.string.online_import_error_empty_download, true)
            "REDIRECT_INVALID" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_redirect, false)
            "REDIRECT_DOWNGRADE" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_redirect_downgrade, false)
            "TOO_MANY_REDIRECTS" -> AppError(kind, ErrorCategory.NETWORK, R.string.online_import_error_too_many_redirects, false)
            "PROXY_NOT_ALLOWED" -> AppError(kind, ErrorCategory.PERMISSION, R.string.online_import_error_proxy, false)
            "ROUTE_UNAVAILABLE" -> AppError(kind, ErrorCategory.NETWORK, R.string.online_import_error_route, true)
            "HOST_NOT_IMPORT" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_host_not_import, false)
            "SRC_MISSING" -> AppError(kind, ErrorCategory.UNKNOWN, R.string.online_import_error_src_missing, false)
            "PACKAGE_MALFORMED" -> AppError(kind, ErrorCategory.PARSE, R.string.online_import_error_package_malformed, false)
            "PACKAGE_UNSUPPORTED" -> AppError(kind, ErrorCategory.PARSE, R.string.online_import_error_package_unsupported, false)
            "PACKAGE_RULE_INVALID" -> AppError(kind, ErrorCategory.PARSE, R.string.online_import_error_package_rule_invalid, false)
            "PACKAGE_LIMIT_EXCEEDED" -> AppError(kind, ErrorCategory.STORAGE, R.string.online_import_error_package_limit, false)
            else -> AppError(kind ?: "IMPORT_FAILED", ErrorCategory.UNKNOWN, R.string.unknown_error, retryable = true)
        }
    }
}

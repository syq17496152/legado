package io.legado.app.help.share

import java.io.File

/**
 * R28.1 分享对象类型（四类起步：书源 / 订阅源 / 书籍 / 摘录）。
 *
 * `wireName` 与统一导入识别口径共用，避免分享侧与接收侧各写一套类型名。
 */
enum class ShareTarget(val wireName: String) {
    BOOK_SOURCE("bookSource"),
    RSS_SOURCE("rssSource"),
    BOOK("book"),
    EXCERPT("excerpt");

    companion object {
        fun fromWireName(value: String?): ShareTarget? =
            entries.firstOrNull { it.wireName == value?.trim() }
    }
}

/**
 * R28.1 统一分享载荷（纯数据，无 Android 依赖）。
 *
 * R28.2 约定：二维码内容与文本分享串**同 payload**（[qrContent] 恒等于 [text]），禁止两套内容；
 * 脱敏命中只记录字段路径与键名（[SensitiveField]，不含字段值），原文 [text] 不被改动，
 * 用户选择「去掉登录信息再分享」时改用 [withSanitized] 生成的副本。
 */
data class SharePayload(
    val target: ShareTarget,
    /** 分享串原文（未脱敏；书籍为 `bookUrl#json`，超阈值降级为 `bookUrl`） */
    val text: String,
    /** 去掉敏感字段后的副本；无命中时与 [text] 相同 */
    val sanitizedText: String = text,
    /** 敏感字段命中（仅路径与键名） */
    val hits: List<SensitiveField> = emptyList(),
    /** 文件型主格式（摘录图片卡片）；null = 文本分享 */
    val file: File? = null,
    val mimeType: String = "text/plain",
    val title: String? = null,
) {
    val hasSensitive: Boolean get() = hits.isNotEmpty()

    /** 二维码内容恒等于分享串（R28.2） */
    val qrContent: String get() = text

    /** 脱敏副本对应的二维码内容（与脱敏后的分享串保持一致） */
    val sanitizedQrContent: String get() = sanitizedText

    val hitFieldNames: List<String> get() = hits.map { it.fieldName }.distinct()

    /** 去掉登录信息后的分享副本（不改动本地源与原 [text]） */
    fun withSanitized(): SharePayload = copy(text = sanitizedText, hits = emptyList())
}

/**
 * R28.1 统一分享入口：各页菜单只经 [ShareEntry] 生成载荷，再交给 `ShareLauncher` 发起,
 * 不再各自拼装分享串 / 二维码内容。
 */
object ShareEntry {

    /** 书籍 JSON 携带上限（Binder 事务约 1MB，chooser 包装翻倍 ⇒ 300KB 保守安全，沿用既有阈值） */
    const val MAX_BOOK_JSON_LENGTH = 300_000

    /** 书源 / 订阅源 JSON 串 → 载荷（附带脱敏扫描结果，不改原文） */
    fun forSourceJson(target: ShareTarget, json: String): SharePayload {
        require(target == ShareTarget.BOOK_SOURCE || target == ShareTarget.RSS_SOURCE) {
            "仅书源/订阅源支持 JSON 载荷：$target"
        }
        val result = ShareSanitize.sanitize(json)
        return SharePayload(
            target = target,
            text = json,
            sanitizedText = result.sanitizedJson,
            hits = result.hits,
        )
    }

    /** 书籍 → 载荷：`bookUrl#bookJson`；JSON 超阈值降级仅分享 bookUrl（防 TransactionTooLargeException） */
    fun forBook(
        bookUrl: String,
        bookJson: String,
        maxJsonLength: Int = MAX_BOOK_JSON_LENGTH,
    ): SharePayload {
        val text = if (bookJson.length > maxJsonLength) bookUrl else "$bookUrl#$bookJson"
        return SharePayload(target = ShareTarget.BOOK, text = text)
    }

    /** 摘录 → 载荷：主格式图片卡片（[imageFile]），次格式纯文本（[plainText]） */
    fun forExcerpt(
        imageFile: File?,
        plainText: String,
        title: String? = null,
    ): SharePayload = SharePayload(
        target = ShareTarget.EXCERPT,
        text = plainText,
        file = imageFile,
        mimeType = if (imageFile != null) "image/png" else "text/plain",
        title = title,
    )
}

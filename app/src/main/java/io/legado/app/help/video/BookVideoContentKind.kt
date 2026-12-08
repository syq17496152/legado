package io.legado.app.help.video

/**
 * AD-04：书源章节正文的形态分类（从 [VideoPlaybackPipeline] 抽出以控制单文件行数，G-38）。
 *
 * 旧实现用 `startsWith("<")` 一刀切当作 MPD，导致 HTML 页面被写成 .mpd 而无法播放；
 * 现按内容特征三态区分：MPD 清单 / HTML 页面 / 直链。
 */
enum class BookVideoContentKind { MPD, HTML, DIRECT }

/**
 * AD-04 纯函数：判定书源章节正文形态（单测锁定）。
 * - 含 `<MPD`（忽略大小写）→ [BookVideoContentKind.MPD]
 * - 以 `<` 开头（HTML/XML 页面）→ [BookVideoContentKind.HTML]
 * - 其余 → [BookVideoContentKind.DIRECT]
 */
internal fun classifyBookVideoContent(content: String): BookVideoContentKind = when {
    content.contains("<MPD", ignoreCase = true) -> BookVideoContentKind.MPD
    content.trimStart().startsWith("<") -> BookVideoContentKind.HTML
    else -> BookVideoContentKind.DIRECT
}

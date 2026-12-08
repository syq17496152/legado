package io.legado.app.help.dlna

import io.legado.app.help.video.VideoUrlExtractor

/**
 * 投屏投递地址策略（2026-12-05 用户裁定）。
 *
 * 视频页用 WebView 播放时 `VideoPlay.videoUrl` 是**网页地址**（如视频站详情页），
 * 直接投给电视必然拉流失败。投屏前必须先经 R5 抓包嗅探出真实视频直链再投递。
 *
 * 判定为「已是直链」的两种情况直接投，避免无谓的 WebView 嗅探（3~15 秒）：
 *  - 视频流后缀/特征地址（m3u8/mp4/mpd/flv/...，见 [VideoUrlExtractor.isDirectVideoStreamUrl]）
 *  - 本地文件（file://）
 */
internal object CastUrlPolicy {

    /** 当前地址是否需要先嗅探出真实流地址 */
    fun needsSniff(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.startsWith("file://")) return false
        return !VideoUrlExtractor.isDirectVideoStreamUrl(url)
    }
}

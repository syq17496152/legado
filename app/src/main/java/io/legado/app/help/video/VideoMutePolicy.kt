package io.legado.app.help.video

/**
 * P5（2026-11-25 用户反馈「默认静音时好时坏」）：起播静音决策。
 *
 * 语义拆两层：
 * - 「起播静音」设置（[io.legado.app.model.VideoPlay.muteOnStart]）是**新会话基线**；
 * - 会话内手动静音切换只记在内存（[io.legado.app.model.VideoPlay.sessionMutedOrNull]），
 *   换集沿用，退出播放器即失效。
 *
 * 抽成纯函数的原因：旧实现是 `videoMutedOrNull ?: muteOnStart`，把「跨会话记忆」压过了
 * 用户设置，表现为「设置开着有时却有声」；该决策必须可单测。
 */
object VideoMutePolicy {

    /**
     * @param muteOnStart 设置里的「起播静音」
     * @param sessionMuted 本次会话内用户手动切换后的静音态；null = 本会话未手动切换
     * @param isNewSession 是否新的播放会话（新进入播放器/换片）
     */
    fun resolveStartMuted(
        muteOnStart: Boolean,
        sessionMuted: Boolean?,
        isNewSession: Boolean,
    ): Boolean = if (isNewSession) muteOnStart else (sessionMuted ?: muteOnStart)
}

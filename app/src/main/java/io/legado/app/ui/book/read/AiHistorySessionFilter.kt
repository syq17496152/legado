package io.legado.app.ui.book.read

/**
 * AI 阅读历史会话保留判定（纯函数，便于 JVM 单测）。
 *
 * 为什么单独抽：原持久化层过滤「全部消息为空白」的会话，会把用户刚新建的**空会话**丢弃；
 * 面板随后按该会话 id 追加首条消息时找不到它，只能回落到旧会话 ⇒ 新对话被并入旧对话。
 * 约定：**当前会话永远保留**（即使还没有任何消息），其余会话仍要求至少一条非空消息。
 */
internal object AiHistorySessionFilter {

    fun keep(session: ReadAiSession, currentSessionId: String): Boolean {
        if (session.id.isBlank()) return false
        if (session.id == currentSessionId) return true
        return session.messages.any { it.content.isNotBlank() }
    }
}

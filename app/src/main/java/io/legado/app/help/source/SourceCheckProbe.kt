package io.legado.app.help.source

/**
 * NF-02：书源校验增强的两个「可解释判定」（纯函数 ⇒ JVM 可单测）。
 *
 * 1. **固定书单源**：不同关键词返回完全相同的一批书（标题+作者集合相等）⇒ 该源的搜索是假搜索；
 * 2. **后段抽样**：取目录末 N 章验证正文，末段为空/需付费 ⇒ 后段付费或已失效；
 *    命中登录墙/验证码 ⇒ 只标记「需人工复核」，**不判失败**（避免误杀需登录的可用源）；
 *    网络类失败 ⇒ 记「未抽样」，同样不判失败。
 */
object SourceCheckProbe {

    /** 书的最小身份（标题 + 作者），用于跨关键词比对。 */
    data class BookRef(val title: String, val author: String)

    /** 不同关键词返回同一批书 ⇒ 固定书单源；空集合不参与判定。 */
    fun isFixedBookList(first: List<BookRef>, second: List<BookRef>): Boolean {
        if (first.isEmpty() || second.isEmpty()) return false
        val a = first.mapTo(HashSet()) { it.title.trim() to it.author.trim() }
        val b = second.mapTo(HashSet()) { it.title.trim() to it.author.trim() }
        return a.isNotEmpty() && a == b
    }

    /**
     * 后段抽样章节下标（0 基）。
     *
     * @param total 目录章节总数
     * @param budget 抽样预算（默认 2 章）
     */
    fun tailProbeIndexes(total: Int, budget: Int = 2): List<Int> {
        if (total <= 0 || budget <= 0) return emptyList()
        val n = minOf(budget, total)
        return (total - n until total).toList()
    }

    enum class ContentProbeVerdict {
        /** 正文正常（无需处理） */
        OK,

        /** 末段正文为空 ⇒ 后段付费/失效（判异常） */
        TAIL_PAYWALL,

        /** 登录墙/验证码 ⇒ 需人工复核，不判失败 */
        MANUAL_REVIEW,

        /** 网络/超时类失败 ⇒ 未抽样，不判失败 */
        NOT_SAMPLED
    }

    private val LOGIN_HINTS = arrayOf("登录", "登陆", "验证码", "login", "captcha")
    private val NETWORK_HINTS = arrayOf(
        "timeout", "超时", "failed to connect", "connection", "unable to resolve", "network"
    )

    /**
     * 抽样正文结果判定。
     *
     * @param message 失败异常消息（成功时传 null）
     * @param contentLength 取到的正文字符数（失败传 0）
     */
    fun classifyContentProbe(message: String?, contentLength: Int): ContentProbeVerdict {
        if (contentLength > 0) return ContentProbeVerdict.OK
        val msg = message.orEmpty()
        if (LOGIN_HINTS.any { msg.contains(it, ignoreCase = true) }) {
            return ContentProbeVerdict.MANUAL_REVIEW
        }
        if (NETWORK_HINTS.any { msg.contains(it, ignoreCase = true) }) {
            return ContentProbeVerdict.NOT_SAMPLED
        }
        return ContentProbeVerdict.TAIL_PAYWALL
    }
}

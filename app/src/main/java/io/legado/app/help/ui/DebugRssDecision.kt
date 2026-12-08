package io.legado.app.help.ui

/**
 * WS-H / AD-17：订阅源调试「是否进入内容页」三态决策（纯函数，便于 JVM 单测）。
 *
 * 根因：旧 `Debug.kt` 用 `ruleArticles 非空 && ruleDescription 为空` 的组合条件，
 * 有描述规则就一律「存在描述规则，不解析内容页」结束；且列表规则为空时同样误报描述规则。
 * 新口径：描述规则**不再**是跳过内容页的理由（线上 RssParserByRule 用描述规则提供正文是正确行为，
 * 调试需要看到内容页/视频取流）；仅在「列表规则为空且未提供内容页 URL」时无法盲请求，提示改用 URL。
 */
object DebugRssDecision {

    enum class Mode {
        /** 列表规则为空（详情型源）且未提供内容页 URL ⇒ 只能提示用 URL 调试 */
        NEED_CONTENT_URL,
        /** 进入内容页调试 */
        ENTER_CONTENT,
        /** 列表解析完成但为空 */
        LIST_EMPTY,
    }

    /** 决策 + 面向用户的一句话文案。 */
    data class Decision(val mode: Mode, val message: String)

    /**
     * @param ruleArticlesBlank 列表规则是否为空（`ruleArticles.isNullOrBlank()`）
     * @param hasAbsUrl 是否传入了绝对内容页 URL（`key.isAbsUrl()`）
     * @param listCount 列表解析条数
     * @param hasDescriptionRule 是否配置描述规则（`ruleDescription` 非空）
     */
    fun resolve(
        ruleArticlesBlank: Boolean,
        hasAbsUrl: Boolean,
        listCount: Int,
        hasDescriptionRule: Boolean,
    ): Decision {
        if (ruleArticlesBlank) {
            return if (hasAbsUrl) {
                Decision(Mode.ENTER_CONTENT, "列表规则为空（详情型源）→ 内容页调试")
            } else {
                Decision(Mode.NEED_CONTENT_URL, "列表规则为空：请用内容页 URL 调试")
            }
        }
        if (listCount <= 0) {
            return Decision(Mode.LIST_EMPTY, "列表解析完成，为空")
        }
        return if (hasDescriptionRule) {
            Decision(Mode.ENTER_CONTENT, "描述规则已在列表页提供正文 → 继续内容页调试")
        } else {
            Decision(Mode.ENTER_CONTENT, "列表解析完成 → 内容页调试")
        }
    }
}

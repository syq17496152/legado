package io.legado.app.help.ai

/**
 * W4-5.7（R-NS-06）AI 预算策略 —— **纯函数，可纯 JVM 单测**。
 *
 * 与「上下文裁剪」的区别（AD-18）：`AiContextManager.fitMessages` 是单次请求的上下文长度控制，
 * 不记账；本策略只看「钱」：日累计 / 书累计 / 超限是否要用户同意。
 *
 * 口径：
 * - 金额内部统一用**微元**（1 元 = 1_000_000 微元，Long）；价格配置用「分 / 百万 token」输入，内部 ×10_000 换算 ——
 *   单次请求成本常常不足 1 分，用「分」会失真，用「微元」既有精度又不溢出。
 * - 预算配置 0 表示「不限」，默认全 0 ⇒ 升级前后行为完全一致（不拦截任何请求）。
 * - 预检估算**上浮 20%**（[ESTIMATE_INFLATION]）：宁可提前一次同意，也不要事后超支。
 */
object AiBudgetPolicy {

    /** 1 分 = 10_000 微元 */
    const val MICROS_PER_CENT = 10_000L

    /** 1 元 = 1_000_000 微元 */
    const val MICROS_PER_YUAN = 1_000_000L

    /** 预检估算上浮系数（按需求：估算上浮 20%），整数运算避免浮点误差 */
    private const val INFLATION_NUMERATOR = 12L
    private const val INFLATION_DENOMINATOR = 10L

    /** 输出 token 的保守预留（响应长度未知，按固定预留估算，避免低估） */
    const val OUTPUT_RESERVE_TOKENS = 800

    data class Prices(
        val inputCentsPerMTok: Int = 0,
        val outputCentsPerMTok: Int = 0
    ) {
        val configured: Boolean get() = inputCentsPerMTok > 0 || outputCentsPerMTok > 0
    }

    sealed interface Decision {
        /** 未设置预算（全 0）⇒ 不拦截 */
        data object Unlimited : Decision

        /** 在预算内（或今日已同意超支） */
        data class Allowed(val projectedMicros: Long) : Decision

        /** 超限且今日未同意 ⇒ 调用方必须停止并提示；用户同意后本日放行 */
        data class NeedConsent(
            val projectedMicros: Long,
            val dailyLimitMicros: Long,
            val bookLimitMicros: Long,
            /** 书维度预计用量（书上限才是触发维度时用于文案；缺省沿用日维度投影，兼容既有构造） */
            val projectedBookMicros: Long = projectedMicros
        ) : Decision
    }

    /** 配置（微元；0 = 不限） */
    data class Limits(
        val dailyMicros: Long = 0L,
        val bookMicros: Long = 0L
    ) {
        val unlimited: Boolean get() = dailyMicros <= 0L && bookMicros <= 0L
    }

    /** 已用量（微元） */
    data class Usage(
        val dailyMicros: Long = 0L,
        val bookMicros: Long = 0L
    )

    /**
     * 估算一次请求成本（微元，含 20% 上浮）。
     *
     * 价格未配置（两档均为 0）时返回 0 —— 此时若用户设了预算但没设单价，
     * 预算永远不会被触发（诚实口径：无价无法算钱），设置页需提示先填单价。
     */
    fun estimateMicros(
        inputTokens: Int,
        outputTokens: Int = OUTPUT_RESERVE_TOKENS,
        prices: Prices
    ): Long {
        if (!prices.configured) return 0L
        val inputCost = inputTokens.toLong() * prices.inputCentsPerMTok * MICROS_PER_CENT / 1_000_000L
        val outputCost = outputTokens.toLong() * prices.outputCentsPerMTok * MICROS_PER_CENT / 1_000_000L
        val raw = inputCost + outputCost
        // 只有确实有成本时才上浮（0 成本不应被浮成 0 之外的值）
        if (raw <= 0L) return 0L
        return raw * INFLATION_NUMERATOR / INFLATION_DENOMINATOR
    }

    /** 把一次实际用量换算成成本（微元，不上浮 —— 实际花多少记多少） */
    fun actualMicros(inputTokens: Int, outputTokens: Int, prices: Prices): Long {
        if (!prices.configured) return 0L
        val inputCost = inputTokens.toLong() * prices.inputCentsPerMTok * MICROS_PER_CENT / 1_000_000L
        val outputCost = outputTokens.toLong() * prices.outputCentsPerMTok * MICROS_PER_CENT / 1_000_000L
        return inputCost + outputCost
    }

    /**
     * 判定本次请求能否继续。
     *
     * @param consentToday 今日是否已点过「继续消耗」；为 true 时即使超限也放行（本日余下请求不再打断）
     */
    fun evaluate(
        usage: Usage,
        limits: Limits,
        estimatedMicros: Long,
        consentToday: Boolean
    ): Decision {
        if (limits.unlimited) return Decision.Unlimited
        val projectedDaily = usage.dailyMicros + estimatedMicros
        val projectedBook = usage.bookMicros + estimatedMicros
        val dailyOver = limits.dailyMicros > 0L && projectedDaily > limits.dailyMicros
        val bookOver = limits.bookMicros > 0L && projectedBook > limits.bookMicros
        if (!dailyOver && !bookOver) return Decision.Allowed(projectedDaily)
        if (consentToday) return Decision.Allowed(projectedDaily)
        return Decision.NeedConsent(
            projectedDaily,
            limits.dailyMicros,
            limits.bookMicros,
            projectedBookMicros = projectedBook
        )
    }

    /** 微元 → 「¥3.27」展示串（不足 0.01 元按 0.00 展示，避免出现 ¥0.003） */
    fun formatYuan(micros: Long): String {
        val cents = micros / MICROS_PER_CENT
        return "¥%.2f".format(cents / 100.0)
    }

    /** 超限提示文案（不含任何密钥/地址） */
    fun consentMessage(decision: Decision.NeedConsent): String {
        // 只展示**真正触发拦截**的维度：若日上限未超而书上限超了，仍按日上限+日投影展示会自相矛盾
        //（「已超出（预计 ¥0.20 / 上限 ¥10.00）」）⇒ 用户误以为还有预算。
        val dailyExceeded = decision.dailyLimitMicros > 0L &&
            decision.projectedMicros > decision.dailyLimitMicros
        val projected: Long
        val limit: Long
        if (dailyExceeded) {
            projected = decision.projectedMicros
            limit = decision.dailyLimitMicros
        } else {
            projected = decision.projectedBookMicros
            limit = decision.bookLimitMicros.takeIf { it > 0L } ?: decision.dailyLimitMicros
        }
        return "AI 预算已超出（预计 ${formatYuan(projected)} / 上限 ${formatYuan(limit)}）。" +
            "继续本日将放行后续请求；也可在「设置 → AI → AI 预算」调整或重置。"
    }
}

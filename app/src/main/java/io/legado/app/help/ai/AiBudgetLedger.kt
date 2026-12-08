package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import org.json.JSONObject
import splitties.init.appCtx
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * W4-5.7（R-NS-06）AI 用量账本（日 / 书两级累计 + 当日同意标记）。
 *
 * 存储选型（诚实披露）：落 **独立 SharedPreferences JSON** 而不是新表 ——
 * ① `ai_read_aloud_usage_records` 是朗读域专属审计表，混入通用 AI 用量会污染语义；
 * ② 日/书两级累计 + 一次同意只需要「当日一行」，prefs JSON 足够且天然跨日归零；
 * ③ 避免为一个可推导聚合再升一次 DB 版本（G-12 覆盖安装成本高）。
 * 升级路径：若未来需要长期成本报表，再按 R-11 迁移到 `ai_usage_ledger` 表。
 *
 * 上限：单日书籍键最多 [MAX_BOOK_KEYS] 个（超出后不再新增键，日累计仍精确）——
 * 防止长时间使用后 prefs 无限膨胀；日切换时整份状态重建。
 */
object AiBudgetLedger {

    /** 单日书籍键上限（超出后只记日累计） */
    const val MAX_BOOK_KEYS = 50

    private const val PREFS_NAME = "ai_budget"
    private const val KEY_STATE = "day_state"

    /** 可注入存储（单测用内存实现；运行时用 prefs） */
    interface Store {
        fun read(): String?
        fun write(json: String)
    }

    data class DayState(
        val day: String = "",
        val usedMicros: Long = 0L,
        val tokens: Long = 0L,
        val consent: Boolean = false,
        val books: Map<String, Long> = emptyMap()
    )

    private object PrefsStore : Store {
        private val prefs by lazy { appCtx.getSharedPreferences(PREFS_NAME, 0) }

        override fun read(): String? = prefs.getString(KEY_STATE, null)

        override fun write(json: String) {
            prefs.edit().putString(KEY_STATE, json).apply()
        }
    }

    private val defaultStore: Store = PrefsStore

    fun dayKey(now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    /** 读取当日状态；跨日自动归零（不保留历史，避免无界增长）。 */
    @Synchronized
    fun snapshot(now: Long = System.currentTimeMillis(), store: Store = defaultStore): DayState {
        val today = dayKey(now)
        val state = parse(store.read())
        if (state.day != today) return DayState(day = today)
        return state
    }

    /** 记一笔实际花费；成本与 token 都为 0 时不写盘（缓存命中/纯本地路径）。 */
    @Synchronized
    fun addCost(
        micros: Long,
        tokens: Long,
        bookKey: String,
        now: Long = System.currentTimeMillis(),
        store: Store = defaultStore
    ): DayState {
        if (micros <= 0L && tokens <= 0L) return snapshot(now, store)
        val state = snapshot(now, store)
        val books = if (bookKey.isBlank() || micros <= 0L) {
            state.books
        } else if (state.books.containsKey(bookKey) || state.books.size < MAX_BOOK_KEYS) {
            state.books + (bookKey to (state.books[bookKey] ?: 0L) + micros)
        } else {
            state.books
        }
        val updated = state.copy(
            usedMicros = state.usedMicros + micros.coerceAtLeast(0L),
            tokens = state.tokens + tokens.coerceAtLeast(0L),
            books = books
        )
        store.write(serialize(updated))
        return updated
    }

    /** 今日同意「继续消耗」（当日余下请求不再打断；跨日自动失效）。 */
    @Synchronized
    fun grantConsent(
        now: Long = System.currentTimeMillis(),
        store: Store = defaultStore
    ): DayState {
        val updated = snapshot(now, store).copy(consent = true)
        store.write(serialize(updated))
        return updated
    }

    /** 重置今日用量与同意标记（预算可重置）。 */
    @Synchronized
    fun resetToday(
        now: Long = System.currentTimeMillis(),
        store: Store = defaultStore
    ): DayState {
        val fresh = DayState(day = dayKey(now))
        store.write(serialize(fresh))
        return fresh
    }

    private fun serialize(state: DayState): String {
        val books = JSONObject()
        state.books.forEach { (key, value) -> books.put(key, value) }
        return JSONObject()
            .put("day", state.day)
            .put("usedMicros", state.usedMicros)
            .put("tokens", state.tokens)
            .put("consent", state.consent)
            .put("books", books)
            .toString()
    }

    private fun parse(raw: String?): DayState {
        if (raw.isNullOrBlank()) return DayState()
        return kotlin.runCatching {
            val json = JSONObject(raw)
            val booksJson = json.optJSONObject("books") ?: JSONObject()
            val books = HashMap<String, Long>(booksJson.length())
            booksJson.keys().forEach { key ->
                books[key] = booksJson.optLong(key, 0L)
            }
            DayState(
                day = json.optString("day"),
                usedMicros = json.optLong("usedMicros"),
                tokens = json.optLong("tokens"),
                consent = json.optBoolean("consent"),
                books = books
            )
        }.getOrElse {
            // 账本损坏按「今日清零」处理（宁可少算一次预算，也不能让 AI 永久不可用）
            AppLog.put("AI 预算账本解析失败（按今日清零）", it)
            DayState()
        }
    }
}

/** 预算超限（未同意）时抛出；调用方按普通业务异常提示，用户同意后可重试。 */
class AiBudgetExceededException(message: String) : io.legado.app.exception.NoStackTraceException(message)

/**
 * W4-5.7（R-NS-06）预算闸门：请求前判定 + 请求后记账 + 同意/重置入口。
 */
object AiBudgetGate {

    fun prices(): AiBudgetPolicy.Prices = AiBudgetPolicy.Prices(
        inputCentsPerMTok = AppConfig.aiPriceInputCentsPerMTok,
        outputCentsPerMTok = AppConfig.aiPriceOutputCentsPerMTok
    )

    fun limits(): AiBudgetPolicy.Limits = AiBudgetPolicy.Limits(
        dailyMicros = AppConfig.aiBudgetDailyCents.toLong() * AiBudgetPolicy.MICROS_PER_CENT,
        bookMicros = AppConfig.aiBudgetBookCents.toLong() * AiBudgetPolicy.MICROS_PER_CENT
    )

    /**
     * 请求前闸门：超限且今日未同意 ⇒ 抛 [AiBudgetExceededException]（调用方停止本次请求并提示）。
     *
     * 未配置预算（默认）时零开销直接返回；估算上浮 20% 见 [AiBudgetPolicy.estimateMicros]。
     */
    fun checkBeforeRequest(
        inputTokens: Int,
        bookKey: String = "",
        now: Long = System.currentTimeMillis()
    ) {
        val limits = limits()
        if (limits.unlimited) return
        val state = AiBudgetLedger.snapshot(now)
        val usage = AiBudgetPolicy.Usage(
            dailyMicros = state.usedMicros,
            bookMicros = if (bookKey.isBlank()) 0L else state.books[bookKey] ?: 0L
        )
        val estimate = AiBudgetPolicy.estimateMicros(inputTokens, prices = prices())
        when (val decision = AiBudgetPolicy.evaluate(usage, limits, estimate, state.consent)) {
            is AiBudgetPolicy.Decision.NeedConsent ->
                throw AiBudgetExceededException(AiBudgetPolicy.consentMessage(decision))
            else -> Unit
        }
    }

    /** 请求后记账（实际 token 按当前单价换算；单价未配置则为 0，只累计 token）。 */
    fun record(
        stats: AiUsageStats,
        bookKey: String = "",
        now: Long = System.currentTimeMillis()
    ) {
        if (stats.totalTokens <= 0 && stats.inputTokens <= 0 && stats.outputTokens <= 0) return
        val micros = AiBudgetPolicy.actualMicros(stats.inputTokens, stats.outputTokens, prices())
        AiBudgetLedger.addCost(micros, stats.totalTokens.toLong(), bookKey, now)
    }

    /** 用户同意「继续消耗」：本日余下请求放行。 */
    fun grantConsentToday(now: Long = System.currentTimeMillis()) {
        AiBudgetLedger.grantConsent(now)
    }

    /** 重置今日用量（预算可重置）。 */
    fun resetToday(now: Long = System.currentTimeMillis()) {
        AiBudgetLedger.resetToday(now)
    }

    /** 设置页展示用：「今日已用 ¥x.xx / 上限 ¥y.yy」。未设预算时标注「不限」。 */
    fun summaryText(now: Long = System.currentTimeMillis()): String {
        val state = AiBudgetLedger.snapshot(now)
        val limits = limits()
        val used = AiBudgetPolicy.formatYuan(state.usedMicros)
        val limitText = when {
            limits.dailyMicros > 0L -> AiBudgetPolicy.formatYuan(limits.dailyMicros)
            limits.bookMicros > 0L -> "单书 ${AiBudgetPolicy.formatYuan(limits.bookMicros)}"
            else -> "不限"
        }
        val consentText = if (state.consent) " · 今日已同意继续" else ""
        return "今日已用 $used · 上限 $limitText$consentText"
    }
}

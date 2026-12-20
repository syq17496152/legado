package io.legado.app.service.kernel

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecordDaily
import io.legado.app.ui.about.ReadRecordGoalConfig
import io.legado.app.ui.about.ReadRecordRankItem
import io.legado.app.ui.about.ReadRecentVisualItem
import io.legado.app.ui.about.ReadRecordWidgetStore
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale

data class ReadHeatmapCell(
    val date: LocalDate,
    val readTime: Long
)

data class ReadStatsRecentBook(
    val book: Book,
    val totalReadTime: Long
)

data class ReadStatsDailySummary(
    val date: LocalDate,
    val readTime: Long
)

data class ReadStatsDashboard(
    val today: LocalDate,
    val todayTime: Long,
    val monthTime: Long,
    val totalTime: Long,
    val activeDays: Int,
    val heatmapCells: List<ReadHeatmapCell>,
    val recentBooks: List<ReadStatsRecentBook>,
    val dailyTimeline: List<ReadStatsDailySummary>,
    val hasDailyStats: Boolean,
    val recentCoverItems: List<ReadRecentVisualItem>,
    val rankItems: List<ReadRecordRankItem>,
    val goalConfig: ReadRecordGoalConfig,
    val readBookCount: Int,
    val latestRecentReadTime: Long,
    /** F162：热力图摘要——最长连续阅读天数 */
    val longestStreak: Int,
    /** F162：热力图摘要——单日最高阅读时长（毫秒） */
    val maxDayTime: Long
)

/**
 * ⑩ 统计域业务内核（web-mcp-productization 二期 · tasks 2.15 / 2.28）。
 *
 * 契约同 [BookKernel]：**只返回领域对象 / 结构化 Map**、**全链挂起**、**零 `runBlocking`**、失败抛异常。
 *
 * 数据源（全部为既有能力，不新增存储）：
 * - 日阅读记录：`appDb.readRecordDailyDao.allDesc`（`ReadRecordDaily`，`date` 为主键，`yyyy-MM-dd`）
 * - 阅读目标：`ReadRecordWidgetStore.loadGoalConfig()/saveGoalConfig()`（键 `PreferKey.readRecordGoalConfig`）
 * - 热力图：与统计页同源（现算，不落库）
 *
 * 已知上限：统计口径为**现算聚合**（不落库），超大历史（数千天）时按 `limit` 截断返回；
 * 升级路径：需要时改为 DAO 侧 `SUM` 聚合查询。
 */
object ReadStatsKernel {

    /** 与 `ReadRecordDaily.date` 一致的键格式（`yyyy-MM-dd`）。 */
    private val DATE_KEY = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private fun ReadRecordDaily.toMap(): Map<String, Any?> = mapOf(
        "date" to date,
        "readTimeMs" to readTime,
        "readMinutes" to (readTime / 60_000L),
        "updatedAt" to updatedAt,
    )

    /** `read_records_list`：日阅读记录列表（倒序；`limit <= 0` 表示不限）。 */
    suspend fun records(limit: Int = 0): Map<String, Any?> = withContext(IO) {
        val all = appDb.readRecordDailyDao.allDesc
        val picked = if (limit > 0) all.take(limit) else all
        mapOf(
            "total" to all.size,
            "returned" to picked.size,
            "records" to picked.map { it.toMap() },
        )
    }

    /**
     * `read_stats_get`：阅读统计（日/周/月/总）。
     *
     * 口径（显式声明，便于 REST ↔ MCP 对拍）：
     * - `today` = 键为今日的记录；`week` = 本周（ISO 周，周一起）；`month` = 本月；
     * - `all` = 全部历史；`activeDays` = 有记录的日期数（打卡天数）。
     */
    suspend fun stats(): Map<String, Any?> = withContext(IO) {
        val all = appDb.readRecordDailyDao.allDesc
        val today = LocalDate.now()
        val weekStart = today.with(WeekFields.ISO.dayOfWeek(), 1L)
        val monthStart = today.withDayOfMonth(1)

        fun sumSince(predicate: (LocalDate) -> Boolean): Long =
            all.filter { runCatching { LocalDate.parse(it.date, DATE_KEY) }.getOrNull()?.let(predicate) == true }
                .sumOf { it.readTime }

        val todayMs = all.firstOrNull { it.date == today.format(DATE_KEY) }?.readTime ?: 0L
        val weekMs = sumSince { !it.isBefore(weekStart) && !it.isAfter(today) }
        val monthMs = sumSince { !it.isBefore(monthStart) && !it.isAfter(today) }
        val totalMs = all.sumOf { it.readTime }

        mapOf(
            "todayMs" to todayMs,
            "weekMs" to weekMs,
            "monthMs" to monthMs,
            "totalMs" to totalMs,
            "activeDays" to all.size,
            "daily" to all.take(30).map { it.toMap() },
        )
    }

    /** `read_heatmap_get`：热力图数据（日期 + 阅读时长；`days` 为回溯天数，<=0 表示全部）。 */
    suspend fun heatmap(days: Int = 0): Map<String, Any?> = withContext(IO) {
        val all = appDb.readRecordDailyDao.allDesc
        val from = heatmapFromDate(LocalDate.now(), days)
        val picked = if (from != null) {
            all.filter { runCatching { LocalDate.parse(it.date, DATE_KEY) }.getOrNull()?.let { d -> !d.isBefore(from) } == true }
        } else {
            all
        }
        mapOf(
            "total" to all.size,
            "cells" to picked.map { mapOf("date" to it.date, "readTimeMs" to it.readTime) },
        )
    }

    /** `read_goal_get`：阅读目标（`ReadRecordGoalConfig`：用户名 / 头像 / 每日目标分钟）。 */
    suspend fun goalGet(): ReadRecordGoalConfig = withContext(IO) { ReadRecordWidgetStore.loadGoalConfig() }

    /**
     * `read_goal_save`：保存阅读目标。
     *
     * 入参可只给部分字段（其余沿用现值 —— 避免"改目标把头像清空"这类意外）。
     */
    suspend fun goalSave(
        userName: String? = null,
        avatar: String? = null,
        dailyGoalMinutes: Int? = null,
    ): ReadRecordGoalConfig = withContext(IO) {
        val current = ReadRecordWidgetStore.loadGoalConfig()
        val updated = current.copy(
            userName = userName ?: current.userName,
            avatar = avatar ?: current.avatar,
            dailyGoalMinutes = dailyGoalMinutes ?: current.dailyGoalMinutes,
        )
        ReadRecordWidgetStore.saveGoalConfig(updated)
        updated
    }

    /** 统计页目标编辑：整体保存（允许清空用户名/头像，区别 goalSave 的部分字段语义）。 */
    suspend fun saveGoalConfig(config: ReadRecordGoalConfig) = withContext(IO) {
        ReadRecordWidgetStore.saveGoalConfig(config)
    }

    /** 便于上层构造 `yyyy-MM-dd` 键（与 `ReadRecordDaily.date` 同口径）。 */
    fun todayKey(): String = LocalDate.now().format(DATE_KEY)

    /** 便于测试与调用方统一 locale（周起始判定用 ISO 周，不受系统 locale 影响）。 */
    internal val ISO_LOCALE: Locale = Locale.ROOT

    /**
     * 阅读统计页仪表盘数据（一次 IO 聚合，口径与原 `ReadRecordFragment.buildDashboard` 完全一致）。
     */
    suspend fun dashboard(date: LocalDate): ReadStatsDashboard = withContext(IO) {
        val month = YearMonth.from(date)
        val readRecordMap = appDb.readRecordDao.allShow.associateBy { it.bookName }
        val totalTime = appDb.readRecordDao.allTime
        val dailyStats = appDb.readRecordDailyDao.allDesc.mapNotNull { record ->
            runCatching {
                ReadStatsDailySummary(
                    date = LocalDate.parse(record.date),
                    readTime = record.readTime
                )
            }.getOrNull()
        }.sortedByDescending { it.date }
        val dailyMap = dailyStats.associate { it.date to it.readTime }
        val activeDatesAsc = dailyStats.filter { it.readTime > 0L }.map { it.date }.sorted()
        val longestStreak = computeLongestStreak(activeDatesAsc)
        val maxDayTime = dailyStats.maxOfOrNull { it.readTime } ?: 0L
        val recentBooks = appDb.readRecentBookDao.recentBooks(6)
            .map { book ->
                ReadStatsRecentBook(
                    book = book,
                    totalReadTime = readRecordMap[book.name]?.readTime ?: 0L
                )
            }
        val heatmapCells = buildHeatmapCells(date, dailyMap)
        ReadStatsDashboard(
            today = date,
            todayTime = dailyMap[date] ?: 0L,
            monthTime = dailyStats.filter { YearMonth.from(it.date) == month }.sumOf { it.readTime },
            totalTime = totalTime,
            activeDays = dailyStats.count { it.readTime > 0L },
            heatmapCells = heatmapCells,
            recentBooks = recentBooks,
            dailyTimeline = dailyStats.take(14),
            hasDailyStats = dailyStats.isNotEmpty(),
            recentCoverItems = ReadRecordWidgetStore.loadRecentVisualItems(5),
            rankItems = ReadRecordWidgetStore.buildRankItems(),
            goalConfig = ReadRecordWidgetStore.loadGoalConfig(),
            readBookCount = appDb.readRecordDao.allShow.size,
            latestRecentReadTime = appDb.readRecentBookDao.latestReadTime() ?: 0L,
            longestStreak = longestStreak,
            maxDayTime = maxDayTime
        )
    }

    /** 最近阅读时间（供统计页 onResume 判断是否需要重载）。 */
    suspend fun latestRecentReadTime(): Long = withContext(IO) {
        appDb.readRecentBookDao.latestReadTime() ?: 0L
    }

    /** 删除按日阅读摘要。 */
    suspend fun deleteDailyRecord(date: LocalDate) = withContext(IO) {
        appDb.readRecordDailyDao.delete(date.toString())
    }

    /** 删除某本书的阅读记录（排行/最近列表长按删除）。 */
    suspend fun deleteReadRecord(bookName: String) = withContext(IO) {
        appDb.readRecordDao.deleteByName(bookName)
    }

    /** 删除最近在读记录并清理快照（最近在读列表长按删除）。 */
    suspend fun deleteRecentBook(book: Book) = withContext(IO) {
        appDb.readRecentBookDao.deleteSameBook(book.name, book.author)
        ReadRecordWidgetStore.removeRecentSnapshot(book)
    }

    /** 按 bookUrl 删除最近在读记录与快照（最近封面快照长按删除）。 */
    suspend fun deleteRecentSnapshot(bookUrl: String) = withContext(IO) {
        appDb.readRecentBookDao.delete(bookUrl)
        ReadRecordWidgetStore.removeRecentSnapshot(bookUrl)
    }

    /** 统计页点击书目时按书名查找在架书籍。 */
    suspend fun findBookByName(name: String): Book? = withContext(IO) {
        appDb.bookDao.findByName(name).firstOrNull()
    }
}

/** 最长连续阅读天数（纯函数；输入已按日期升序且仅包含有阅读的日期）。 */
internal fun computeLongestStreak(activeDatesAsc: List<LocalDate>): Int {
    var longest = 0
    var running = 0
    activeDatesAsc.forEachIndexed { index, day ->
        running = if (index > 0 && day == activeDatesAsc[index - 1].plusDays(1)) running + 1 else 1
        if (running > longest) longest = running
    }
    return longest
}

/** 构建截至 date 的最近 16 周（112 天）热力图 cells（纯函数）。 */
internal fun buildHeatmapCells(date: LocalDate, dailyMap: Map<LocalDate, Long>): List<ReadHeatmapCell> {
    val start = date.minusDays(111)
    return (0L..111L).map { offset ->
        val day = start.plusDays(offset)
        ReadHeatmapCell(day, dailyMap[day] ?: 0L)
    }
}

/** 热力图回溯上限（约 100 年）：超出按上限收敛，避免日期运算越界。 */
internal const val MAX_HEATMAP_DAYS = 36_500

/**
 * 热力图回溯起点（纯函数）。
 *
 * 缺陷背景：`LocalDate.now().minusDays(days - 1)` 对 `days = Int.MAX_VALUE` 超出
 * LocalDate 可表示范围，抛 DateTimeException ⇒ `/getReadHeatmap`（及 MCP `read_heatmap_get`）500。
 * 现按上限 [MAX_HEATMAP_DAYS] 收敛；`days <= 0` 返回 null 表示不限（沿用既有语义）。
 */
internal fun heatmapFromDate(today: LocalDate, days: Int): LocalDate? {
    if (days <= 0) return null
    val span = days.coerceAtMost(MAX_HEATMAP_DAYS).toLong() - 1L
    return today.minusDays(span)
}

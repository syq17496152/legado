package io.legado.app.help

import io.legado.app.data.appDb
import io.legado.app.data.entities.ReadRecordDaily
import io.legado.app.receiver.ReadGoalWidgetProvider
import io.legado.app.receiver.ReadRankWidgetProvider
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 阅读时长按日归账。
 *
 * T1-34：跨午夜必须**切窗口** —— 原实现把整段 delta 记在 `timestamp` 所在日，
 * 用户 23:50→00:10 的 20 分钟会全算到次日（阅读目标/排行榜失真）。
 */
object ReadRecordDailyHelper {

    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    /**
     * 单次结算允许计入的最大时长（默认 12 小时），用于防系统时间前跳造成的阅读时长虚增。
     * 后台/锁屏时长本就不计入（Activity 在 `onPause` 结算、`onResume` 重置 `readStartTime`）。
     */
    const val DEFAULT_MAX_SINGLE_SESSION_MS: Long = 12L * 60 * 60 * 1000

    /**
     * N-06（R6）墙钟校验：把一次结算的原始时长裁剪到合法区间（纯函数 ⇒ JVM 可单测）。
     *
     * - `wallClockDelta <= 0`（系统时间回拨 / 时区跳变）：按 `readTime` 计，但不超过单次上限；
     * - 否则取 `min(readTime, wallClockDelta)`，防「本地累计时长超过真实经过时长」；
     * - 最终裁剪到 `[0, maxSingleMs]`，杜绝负值回冲（回拨）与异常前跳导致的虚增。
     */
    fun sanitizeReadDuration(
        readTime: Long,
        wallClockDelta: Long,
        maxSingleMs: Long = DEFAULT_MAX_SINGLE_SESSION_MS,
    ): Long {
        if (readTime <= 0L) return 0L
        val base = if (wallClockDelta <= 0L) readTime else minOf(readTime, wallClockDelta)
        return base.coerceIn(0L, maxSingleMs)
    }

    /**
     * 把 [readTime] 毫秒按本地时区午夜边界切成 `(日期键, 毫秒)` 段（纯函数 ⇒ JVM 可单测）。
     *
     * @param endTimestamp 本次结算的结束时刻
     * @param readTime 本次结算覆盖的时长（> 0）
     */
    fun splitAcrossMidnight(
        endTimestamp: Long,
        readTime: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<Pair<String, Long>> {
        if (readTime <= 0L) return emptyList()
        val startAt = endTimestamp - readTime
        val segments = ArrayList<Pair<String, Long>>(2)
        var cursor = startAt
        while (cursor < endTimestamp) {
            val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
            val nextDayStart = date.plusDays(1)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
            val segmentEnd = minOf(endTimestamp, nextDayStart)
            val millis = segmentEnd - cursor
            if (millis > 0) {
                segments.add(date.format(dateFormatter) to millis)
            }
            // 防死循环：时区 DST 跳变可能让 nextDayStart 不前进
            if (segmentEnd <= cursor) break
            cursor = segmentEnd
        }
        return segments
    }

    /** 日累计读写的临界区：文本/漫画/听书/视频多入口并发结算时防丢更新。 */
    private val dailyAccumulator by lazy {
        DailyReadTimeAccumulator(
            load = { date -> appDb.readRecordDailyDao.get(date) },
            save = { record -> appDb.readRecordDailyDao.insert(record) }
        )
    }

    fun record(
        readTime: Long,
        timestamp: Long = System.currentTimeMillis(),
        forceWidgetUpdate: Boolean = false
    ) {
        if (readTime <= 0L) return
        val segments = splitAcrossMidnight(timestamp, readTime)
        segments.forEach { (dateKey, millis) ->
            dailyAccumulator.add(dateKey, millis, timestamp)
        }
        ReadGoalWidgetProvider.updateAll(appCtx, force = forceWidgetUpdate)
        ReadRankWidgetProvider.updateAll(appCtx, force = forceWidgetUpdate)
    }
}

/**
 * 每日阅读时长累计器（读-改-写临界区）。
 *
 * 缺陷背景：`ReadRecordDailyHelper.record` 原实现直接 `get → readTime + millis → insert`，
 * 而调用方分布在文本 / 漫画 / 听书 / 视频等多条链路（各自线程池异步结算）——
 * 并发落到同一天时后写者用旧快照覆盖，单次增量被静默丢弃（阅读目标 / 热力图 / 排行失真）。
 * 现把「读取当前值 → 累加 → 写回」收进同一把锁；DAO 与表结构不变。
 */
internal class DailyReadTimeAccumulator(
    private val load: (dateKey: String) -> ReadRecordDaily?,
    private val save: (ReadRecordDaily) -> Unit,
) {
    private val lock = Any()

    fun add(dateKey: String, millis: Long, timestamp: Long) {
        synchronized(lock) {
            val current = load(dateKey)
            val record = if (current == null) {
                ReadRecordDaily(date = dateKey, readTime = millis, updatedAt = timestamp)
            } else {
                current.copy(readTime = current.readTime + millis, updatedAt = timestamp)
            }
            save(record)
        }
    }
}

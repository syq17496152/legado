package io.legado.app.help.notification

/** R29.3 免打扰时段（仅订阅提醒）：跨天计算纯函数，无 Android 依赖。 */
data class DndWindow(
    val enabled: Boolean,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int
) {
    /**
     * 当前分钟是否落在免打扰窗口内。
     * 区间语义：[start, end)；start == end 视为未设置窗口（返回 false）。
     * 跨天示例：22:00–07:00 ⇒ start=1320, end=420，now=1380/120 命中，now=720 不命中。
     */
    fun contains(minuteOfDay: Int): Boolean {
        if (!enabled) return false
        val now = normalizeMinute(minuteOfDay)
        val start = normalizeMinute(startMinuteOfDay)
        val end = normalizeMinute(endMinuteOfDay)
        if (start == end) return false
        return if (start < end) {
            now in start until end
        } else {
            now >= start || now < end
        }
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
        const val DEFAULT_START = 22 * 60
        const val DEFAULT_END = 7 * 60

        fun normalizeMinute(minuteOfDay: Int): Int {
            val mod = minuteOfDay % MINUTES_PER_DAY
            return if (mod < 0) mod + MINUTES_PER_DAY else mod
        }

        /** 解析 `HH:mm`（容错空格与越界，越界取模归一到 0..1439）；解析失败返回 null。 */
        fun parseClock(text: String?): Int? {
            val raw = text?.trim().orEmpty()
            if (raw.isEmpty()) return null
            val parts = raw.split(":")
            if (parts.size != 2) return null
            val hour = parts[0].trim().toIntOrNull() ?: return null
            val minute = parts[1].trim().toIntOrNull() ?: return null
            if (hour < 0 || minute < 0) return null
            return normalizeMinute(hour * 60 + minute)
        }

        /** 分钟数 → `HH:mm`（越界先取模归一，用于设置页展示）。 */
        fun formatClock(minuteOfDay: Int): String {
            val m = normalizeMinute(minuteOfDay)
            return "%02d:%02d".format(m / 60, m % 60)
        }

        /** 默认免打扰关闭；起止缺省 22:00–07:00。 */
        fun default(): DndWindow = DndWindow(
            enabled = false,
            startMinuteOfDay = DEFAULT_START,
            endMinuteOfDay = DEFAULT_END
        )
    }
}

/** 纯函数入口：用于直接以分钟数判定（供单测与非设置页调用）。 */
fun isInDndWindow(minuteOfDay: Int, startMinuteOfDay: Int, endMinuteOfDay: Int, enabled: Boolean = true): Boolean =
    DndWindow(enabled, startMinuteOfDay, endMinuteOfDay).contains(minuteOfDay)

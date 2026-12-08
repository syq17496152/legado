package io.legado.app.help.download

import org.json.JSONObject
import java.io.File

/**
 * 分片下载的断点续传日志（`.part.seg`）编解码与校验（纯逻辑 ⇒ 可单测）。
 *
 * 修复的真实缺陷：旧日志只写 `total + segments`，**已完成段落的字节数（completedBytes）没有落盘**
 * （完成段会从 segments 移除并累加进内存变量）。于是进程被杀后恢复时 completed=0，
 * 待下段全部完成后 `sum = 剩余段字节 < total` ⇒ 永远判 `INCOMPLETE`，下次再因日志空而整包重下
 * —— 即「断点续传实际不可用」。现在日志显式持久化 completed，并在读取时做不变量校验，
 * 校验失败按「无有效日志」处理（删 .part 重下），宁可重下也不把错位数据当续传。
 */
internal object ChunkSegmentJournal {

    /** 日志写串行化锁：6 个分段工作线程会并发触发保存（暂停/多段同时完成）。 */
    private val writeLock = Any()

    /** 单个分段快照（start/end 为闭区间绝对偏移）。 */
    data class SegmentSnapshot(
        val start: Long,
        val end: Long,
        val downloaded: Long
    ) {
        val remain: Long get() = end - start + 1 - downloaded
    }

    /** 解析结果：已完成字节 + 待下分段。 */
    data class Snapshot(
        val completed: Long,
        val segments: List<SegmentSnapshot>
    )

    fun encode(total: Long, completed: Long, segments: List<SegmentSnapshot>): String {        return JSONObject().apply {
            put("total", total)
            put("completed", completed)
            put("segments", org.json.JSONArray().apply {
                segments.forEach { s ->
                    put(
                        JSONObject()
                            .put("s", s.start)
                            .put("e", s.end)
                            .put("d", s.downloaded)
                    )
                }
            })
        }.toString()
    }

    /**
     * 原子写续传日志（同目录 `.tmp` + rename，全程串行）。
     *
     * 缺陷：多个分段线程会并发调用保存（暂停 / 多段几乎同时完成），旧实现各自写同一个
     * `.tmp` 再 rename ⇒ 日志可能被截断/覆盖坏，`decode` 返回 null 后已完成字节整包丢弃重下。
     */
    fun writeAtomic(segFile: File, text: String) {
        synchronized(writeLock) {
            val tmp = File(segFile.path + ".tmp")
            try {
                tmp.writeText(text)
                if (!tmp.renameTo(segFile)) {
                    tmp.copyTo(segFile, overwrite = true)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    /**
     * 解析并校验日志。
     *
     * 返回 null 表示日志不可用（解析失败 / total 不符 / 区间越界或重叠 / **覆盖缺口**
     * （completed + 待下段总长 != total）/ 已下字节与段长矛盾 / 无待下段），
     * 调用方应丢弃 `.part` 并重新切分。
     */
    fun decode(text: String, total: Long): Snapshot? {
        if (total <= 0L) return null
        return runCatching {
            val json = JSONObject(text)
            if (json.optLong("total") != total) return null
            // 旧版本日志没有 completed 字段：其语义是「已完成字节丢失」，继续用它必然在
            // 剩余段下完后判 INCOMPLETE，白白多下一轮。直接判失效、立刻重新切分更省流量。
            if (!json.has("completed")) return null
            val completed = json.optLong("completed", 0L)
            if (completed < 0L || completed > total) return null
            val arr = json.optJSONArray("segments") ?: return null
            val list = ArrayList<SegmentSnapshot>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = SegmentSnapshot(o.getLong("s"), o.getLong("e"), o.getLong("d"))
                // 区间必须落在 [0, total) 且已下不超过段长
                if (s.start < 0L || s.end < s.start || s.end >= total) return null
                if (s.downloaded < 0L || s.downloaded > s.end - s.start + 1) return null
                list.add(s)
            }
            if (list.isEmpty()) return null
            // 覆盖不变量（关键）：队列里只装「未完成区间」（完成的段已从队列移除并计入 completed），
            // 所以 completed + 待下段总长必须**恰好**等于总长。之和偏小意味着有区间既不在队列、
            // 也不在已完成里（历史 bug：split 出的后半段被认领后取消，该区间永久丢失）——
            // 这种日志继续用会每轮都判 INCOMPLETE 且永远补不齐，必须在解码阶段拒绝、重新切分。
            val covered = list.sumOf { it.end - it.start + 1 }
            if (completed + covered != total) return null
            // 待下段之间不得重叠：重叠会让两个连接写同一区间并重复计入 completed
            val ordered = list.sortedBy { it.start }
            for (i in 1 until ordered.size) {
                if (ordered[i].start <= ordered[i - 1].end) return null
            }
            Snapshot(completed, ordered)
        }.getOrNull()
    }
}

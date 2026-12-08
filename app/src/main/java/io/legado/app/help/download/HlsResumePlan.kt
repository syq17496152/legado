package io.legado.app.help.download

/**
 * HLS 断点续传「清单结构指纹」（纯逻辑 ⇒ JVM 可单测）。
 *
 * 为什么需要：分片临时目录按任务/章节复用，而 `seg_00000.ts` 这类命名只表达**索引**。
 * 若本次清单与上次的分片结构不同（换集、源站换码流、重新切片），索引范围可能照样重叠 ——
 * 继续复用旧分片会把两份不同内容按索引拼进同一个 ts：文件能播、时长也对，内容却是错乱的，
 * 且现场没有任何报错。
 *
 * 指纹只取「分片数 + 总时长」：
 * - 能覆盖换集/换码流/重新切片（结构几乎必然变化）；
 * - **不取 URI**，避免签名/防盗链参数轮换导致每次续传都误判成新清单（那样会把续传彻底废掉）。
 */
internal object HlsResumePlan {

    /** 生成结构指纹：`分片数|总时长ms`。 */
    fun of(segmentCount: Int, totalDurationMs: Long): String = "$segmentCount|$totalDurationMs"

    /**
     * 存档指纹是否与本次一致。
     *
     * [saved] 为空（首次下载 / 旧版本没有指纹文件）⇒ 视为一致，保留既有续传行为、不误杀。
     */
    fun matches(saved: String?, current: String): Boolean {
        if (saved.isNullOrBlank()) return true
        return saved.trim() == current
    }
}

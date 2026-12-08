package io.legado.app.help.video.engine

import java.net.URI

/**
 * m3u8/HLS 清单纯函数解析器。
 *
 * video-sniff-403-and-rss-classic-fix 4.4/AD-07：从 HlsDownloader 等价下沉，
 * 播放侧（M3u8PreCheck 结构感知/Phase 4 variant 感知）与下载侧共享。
 *
 * 仅承载无网络 IO、无 Android 依赖、无全局状态的纯文本解析能力：
 * 分片解析、多码率选优、AES-128 KEY 属性解析、相对地址 resolve。
 * 解析行为与原 HlsDownloader 实现逐行等价（等价迁移，禁止逻辑变更）。
 */
object M3u8Parser {

    /**
     * #EXT-X-KEY 行的原始属性解析结果（未做支持性判定，判定逻辑由调用方承担）。
     *
     * @param method METHOD 属性值（已大写、去引号）；清单未声明 METHOD 时为 null
     * @param uri    URI 属性值（key 的相对/绝对地址）；未声明时为 null
     * @param iv     IV 属性值（16 字节）；未声明时为 null（调用方按媒体序号派生）
     */
    data class KeyInfo(
        val method: String?,
        val uri: String?,
        val iv: ByteArray?
    )

    /**
     * 多码率主清单选优：返回 BANDWIDTH 最高的码流 URI。
     *
     * 原实现来自 HlsDownloader.pickBestVariant（等价下沉）。
     */
    fun pickBestVariant(playlist: String): String? {
        val uriRegex = """^[^#].*""".toRegex()
        val lines = playlist.lineSequence().toList()
        var bestUri: String? = null
        var bestBandwidth = -1L
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                // B10：剥离 AVERAGE-BANDWIDTH 干扰（否则 find() 会命中其子串取错码流）
                val bw = Regex("""(?<![A-Z-])BANDWIDTH=(\d+)""")
                    .find(line.replace("AVERAGE-BANDWIDTH", "X-BW"))?.groupValues?.get(1)
                    ?.toLongOrNull() ?: 0L
                // 下一行是非 # 开头的码流 URI；空行同样要跳过：
                // 部分 CDN 生成的清单会在 STREAM-INF 与 URI 之间夹空行，旧实现会取到空串而漏选码流。
                var j = i + 1
                var candidate: String? = null
                while (j < lines.size &&
                    (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))
                ) j++
                if (j < lines.size) candidate = lines[j].trim()
                uriRegex.matchEntire(candidate ?: "")?.let {
                    if (bw > bestBandwidth || bestUri == null) {
                        bestBandwidth = bw
                        bestUri = candidate
                    }
                }
                i = j
            } else {
                i++
            }
        }
        return bestUri
    }

    /**
     * 判定是否 master（多码率主）清单：含 #EXT-X-STREAM-INF 标签行即为 master。
     * video-sniff-403-and-rss-classic-fix Phase 4 (5.4)：播放侧 variant 感知辅助（纯文本判定，
     * 供播放侧 PROBE/未来 Exo 层在 fetch 清单文本后直接判定，无需网络 IO）。
     */
    fun isMasterPlaylist(text: String): Boolean =
        text.lineSequence().any { it.trimStart().startsWith("#EXT-X-STREAM-INF") }

    /**
     * 从 master 清单文本中选出最优 variant 并 resolve 为绝对地址（纯文本版组合：
     * [pickBestVariant] 选 BANDWIDTH 最高码流 + [resolveRelative] 相对地址解析，
     * 供播放侧 PROBE/未来 Exo 层 fetch 后直接消费，本阶段仅落地函数+单测不强行接入播放链）。
     * 非 master（媒体清单/空文本）返回 null——调用方应将原地址按媒体清单处理。
     */
    fun pickVariantFromText(text: String, baseUrl: String): String? {
        if (!isMasterPlaylist(text)) return null
        return pickBestVariant(text)?.let { resolveRelative(baseUrl, it) }
    }

    /**
     * 解析媒体清单中的分片（#EXTINF 后跟的 URI）并累加 EXTINF 声明的总时长（毫秒）。
     *
     * 总时长用于 ts→mp4 重封装后的完整性校验（B 方案）：MediaExtractor 单轨模型在
     * 编码参数切换点可能提前截断，mp4 实际时长会显著小于清单声明的总时长，据此回退保留 ts。
     * 原实现来自 HlsDownloader.parseSegments（等价下沉）。
     */
    fun parseSegments(playlist: String): Pair<List<String>, Long> {
        val result = mutableListOf<String>()
        var totalMs = 0L
        val lines = playlist.lineSequence().toList()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("#EXTINF")) {
                // #EXTINF:10.000, 或 #EXTINF:10,title，取冒号后逗号前的秒数
                Regex("""#EXTINF:\s*([0-9.]+)""").find(line)?.groupValues?.get(1)
                    ?.toDoubleOrNull()?.let { totalMs += (it * 1000).toLong() }
                var j = i + 1
                // 缺陷（2026-12-04）：只跳过以 `#` 开头的行，若 #EXTINF 与其 URI 之间夹了**空行**
                // （手工拼接/部分 CDN 生成的清单常见），j 会停在空行上 ⇒ 该分片被整段丢弃，
                // 下载产物缺段（时长仍按 EXTINF 累加，完整性校验也会因此误判）。空行必须一并跳过。
                while (j < lines.size && (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))) j++
                if (j < lines.size) {
                    val uri = lines[j].trim()
                    if (uri.isNotEmpty() && !uri.startsWith("#")) result.add(uri)
                }
                i = j
            } else {
                i++
            }
        }
        return result to totalMs
    }

    /**
     * 相对地址 resolve：绝对地址原样返回；相对路径按 base 解析，URI 解析失败退化为 base 截断拼接。
     * 原实现来自 HlsDownloader.resolve（等价下沉）。
     */
    fun resolveRelative(base: String, path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return runCatching { URI(base).resolve(path).toString() }
            .getOrDefault(trimToBase(base) + path)
    }

    private fun trimToBase(url: String): String {
        val idx = url.lastIndexOf('/')
        return if (idx >= 0) url.substring(0, idx + 1) else url
    }

    /**
     * 解析清单中的 #EXT-X-KEY 行原始属性（METHOD/URI/IV）。
     *
     * 仅做文本提取，不做支持性判定：无 KEY 行返回 null；METHOD 为 null 表示未声明或 NONE 之外的
     * 判定（NONE/非 AES-128/缺 URI）由调用方按原 HlsDownloader.parseCrypto 逻辑处理。
     * 原实现来自 HlsDownloader.parseCrypto 的纯解析部分（等价下沉，key 拉取 IO 留在下载侧）。
     */
    fun parseKeyInfo(playlist: String): KeyInfo? {
        val keyLine = playlist.lineSequence().firstOrNull { it.trim().startsWith("#EXT-X-KEY:") }
            ?: return null
        return parseKeyLine(keyLine.trim())
    }

    /**
     * 清单是否包含**多组不一致**的 `#EXT-X-KEY`（密钥轮换 / 明密混排）。
     *
     * 为什么需要：`parseKeyInfo` 只取第一组 key，而 HLS 允许中途换 key。单 key 模型用于整条
     * 清单时，换 key 之后的分片会解成乱码，却被当成下载成功（合并 ts / 保留 ts）—— 用户得到
     * 一个能打开但内容损坏的视频。因此下载侧遇到多组 key 必须显式拒绝（当前仅支持单一 AES-128）。
     *
     * 重复声明同一组 key（很多站点每个分片前都重复 KEY 行）不算不一致，不影响既有可下载流。
     */
    fun hasInconsistentKeys(playlist: String): Boolean {
        val keys = playlist.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("#EXT-X-KEY:") }
            .map { parseKeyLine(it) }
            .toList()
        if (keys.size <= 1) return false
        val first = keys.first()
        return keys.any { !sameKey(it, first) }
    }

    /**
     * 是否含 `#EXT-X-BYTERANGE`（字节区间分片）。
     *
     * 下载侧按整文件取流，无法表达「同一资源只取某段」：继续下载会把同一资源重复写入合并产物，
     * 产出「任务成功但内容重复/错乱」的视频。因此下载侧必须据此显式拒绝。
     */
    fun hasByteRangeSegments(playlist: String): Boolean =
        playlist.lineSequence().any { it.trim().startsWith("#EXT-X-BYTERANGE") }

    /**
     * 是否含 `#EXT-X-MAP`（fMP4/CMAF 初始化段）。
     *
     * 缺初始化段时直接拼接 `.m4s` 分片得不到可播文件（MediaExtractor 无 SPS/PPS 与 moov 头），
     * 现有链路会把它当 ts 落盘并标记完成 ⇒ 下载侧必须显式拒绝，不产出损坏产物。
     */
    fun hasInitSegment(playlist: String): Boolean =
        playlist.lineSequence().any { it.trim().startsWith("#EXT-X-MAP") }

    private fun parseKeyLine(keyLine: String): KeyInfo {
        // METHOD 值兼容带引号形式：METHOD="AES-128" 也是合法清单写法
        val method = Regex("""METHOD\s*=\s*"?([^",\s]+)""").find(keyLine)?.groupValues?.get(1)
            ?.uppercase()?.removeSurrounding("\"")
        val uri = Regex("""URI\s*=\s*"([^"]+)"""").find(keyLine)?.groupValues?.get(1)
        val iv = Regex("""IV\s*=\s*0x([0-9a-fA-F]{32})""").find(keyLine)?.groupValues?.get(1)?.let { hexStr ->
            hexStr.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }
        return KeyInfo(method, uri, iv)
    }

    private fun sameKey(a: KeyInfo, b: KeyInfo): Boolean {
        if (a.method != b.method || a.uri != b.uri) return false
        return when {
            a.iv == null && b.iv == null -> true
            a.iv == null || b.iv == null -> false
            else -> a.iv.contentEquals(b.iv)
        }
    }

    /**
     * 解析 #EXT-X-MEDIA-SEQUENCE 媒体序号起点（缺省 0），供 AES-128 缺省 IV = 起点 + 分片索引。
     * 原实现来自 HlsDownloader.parseCrypto（B4 修复，等价下沉）。
     */
    fun parseMediaSequence(playlist: String): Long =
        Regex("""#EXT-X-MEDIA-SEQUENCE:\s*(\d+)""")
            .find(playlist)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
}

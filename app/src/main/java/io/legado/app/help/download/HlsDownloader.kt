package io.legado.app.help.download

import android.annotation.SuppressLint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import io.legado.app.constant.AppLog
import io.legado.app.help.http.videoStreamClient
import io.legado.app.help.video.engine.M3u8Parser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** m3u8 下载结果 */
sealed class HlsResult {
    /** 已成功重封装为 mp4 */
    object Mp4 : HlsResult()

    /** 转 mp4 失败，回退保留合并后的 .ts */
    object TsFallback : HlsResult()

    /** 非 AES-128 加密流（DRM/SAMPLE-AES 等）不支持（AES-128 已支持解密下载） */
    object UnsupportedCrypto : HlsResult()

    /**
     * 清单形态不支持下载：
     * - `#EXT-X-BYTERANGE` 字节区间分片（按整文件取流会重复写入同一资源）
     * - `#EXT-X-MAP` fMP4/CMAF（缺初始化段，拼接后不可播）
     *
     * 显式失败，避免产出「任务成功但文件损坏」的产物。
     */
    object UnsupportedPlaylist : HlsResult()

    /** 下载/合并失败（携带错误码） */
    class Failed(val error: DownloadError) : HlsResult()
}

/**
 * m3u8/HLS 下载器：解析清单 → 并发下载 ts 分片（AES-128 解密）→ 合并为单个 .ts → 平台重封装为 mp4。
 *
 * 转换失败时保留 .ts，保证"下载成功不丢数据"。AES-128 加密支持解密（与播放器能力对齐），仅 DRM 拒绝。
 */
object HlsDownloader {

    /**
     * log-compliance-cleanup 2.8: 转封装诊断日志单点收编（原 9 处裸 Log.d("HlsRemux")）。
     * 过程细节=DEBUG 级（仅 recordLog 开启时记录），异常走 ERROR；tag 登记于 AppLog.TAG_HLS_REMUX，
     * 属重大功能正式诊断链（只降频不删除，AGENTS.md 诊断日志保留铁律）。
     */
    private fun remuxLog(message: String, tr: Throwable? = null) {
        AppLog.putDebugWithTag(
            AppLog.TAG_HLS_REMUX,
            message,
            tr,
            level = if (tr != null) AppLog.Level.ERROR else AppLog.Level.DEBUG
        )
    }

    /**
     * 下载 m3u8 并尝试转 mp4
     *
     * @param outputMp4 目标 mp4 文件（转换成功时产出）
     * @param tempDir   分片/临时 ts 存放目录（完成后清理）
     * @param client    网络客户端（默认复用视频流单例；单测可注入普通客户端隔离全局拦截器）
     */
    suspend fun download(
        m3u8Url: String,
        outputMp4: File,
        tempDir: File,
        headers: Map<String, String>,
        onProgress: (downloaded: Long, total: Long) -> Unit,
        onMerged: (tsFile: File) -> Unit = {},
        client: OkHttpClient = videoStreamClient
    ): HlsResult {
        return runCatching {
            // 断点续传（用户2026-08-27反馈"杀进程重启后点继续直接下载失败"）：
            // 1) 每次 attempt 都会重新拉取 m3u8 清单，很多视频站的 m3u8 URL 带时效签名，
            //    进程被杀/重启后 URL 已失效（fetch 404/403）→ 整个任务失败。
            // 2) 因此首次下载成功后把【媒体清单文本 + 实际媒体 URL】保存到 tempDir；
            //    续传时若主清单拉取失败，回退使用已保存清单继续下载分片（分片路径通常无签名）。
            tempDir.mkdirs()
            val manifestFile = File(tempDir, "manifest_media.m3u8")
            val mediaUrlFile = File(tempDir, "manifest_media_url.txt")
            // 清理残留 .tmp（上次进程被强杀时正在写的半截分片）：不清理会干扰后续原子写
            tempDir.listFiles()
                ?.filter { it.name.endsWith(".tmp") }
                ?.forEach { it.delete() }

            val primaryFetch = runCatching {
                var p = fetch(m3u8Url, headers, client)
                var m = m3u8Url
                // master 清单：选择 BANDWIDTH 最高的主码流
                if (p.contains("#EXT-X-STREAM-INF")) {
                    val variant = pickBestVariant(p)
                        ?: throw IOException("master 清单无法解析码流")
                    m = resolve(m, variant)
                    p = fetch(m, headers, client)
                }
                p to m
            }
            val playlist: String
            val mediaUrl: String
            if (primaryFetch.isSuccess) {
                val (p, m) = primaryFetch.getOrThrow()
                playlist = p
                mediaUrl = m
                // 刷新保存的清单：续传成功后下次回退用最新内容。
                // 必须原子写：半截清单会被下次续传当成有效存档（少解析分片 ⇒ 静默产出缺尾视频）。
                runCatching { writeAtomically(manifestFile, playlist) }
                runCatching { writeAtomically(mediaUrlFile, mediaUrl) }
            } else {
                // 主清单拉取失败：回退到上次保存的清单（断点续传场景）
                val savedUrl = mediaUrlFile.takeIf { it.exists() }?.readText()?.trim().orEmpty()
                val savedManifest = manifestFile.takeIf { it.exists() }?.readText().orEmpty()
                val primaryErr = primaryFetch.exceptionOrNull()
                if (savedUrl.isNotBlank() && savedManifest.isNotBlank()) {
                    AppLog.put(
                        "Hls 主清单拉取失败(${primaryErr?.message?.take(60)}), " +
                            "回退已保存清单续传 urlPath=${savedUrl.take(8)}***"
                    )
                    mediaUrl = savedUrl
                    playlist = savedManifest
                } else {
                    throw (primaryErr ?: IOException("清单拉取失败"))
                }
            }

            // 加密流处理：AES-128（标准 HLS 加密）与播放器能力对齐——播放器能播的分片下载也支持解密；
            // 仅非 AES-128（DRM 等）才拒绝（与内置播放器能力保持一致，避免"能看不能下"的反常体验）。
            val crypto = parseCrypto(mediaUrl, playlist, headers, client)
            if (crypto is Crypto.Unsupported) return HlsResult.UnsupportedCrypto

            // 清单形态门禁（与加密门禁同口径）：字节区间分片 / fMP4 初始化段当前下载链路无法正确
            // 还原 —— 继续下载只会产出「任务成功但文件损坏」的产物，必须显式失败。
            val hasByteRange = M3u8Parser.hasByteRangeSegments(playlist)
            val hasInitSegment = M3u8Parser.hasInitSegment(playlist)
            if (hasByteRange || hasInitSegment) {
                AppLog.put(
                    "Hls 清单形态不支持下载: byteRange=$hasByteRange, fmp4=$hasInitSegment"
                )
                return HlsResult.UnsupportedPlaylist
            }

            // 清单含 EXT-X-DISCONTINUITY（广告/多段不同编码拼接）：MediaExtractor 单轨连续模型
            // 在编码参数切换点会把后续样本视为新轨/结束当前轨，remux 会提前截断（铁证：用户反馈
            // "带广告视频下载后 mp4 只播放前面十几秒广告"）。命中则直接保留完整 ts，跳过 mp4 重封装。
            val hasDiscontinuity = playlist.contains("#EXT-X-DISCONTINUITY")
            val (segments, totalDurationMs) = parseSegments(playlist)
            if (segments.isEmpty()) throw IOException("未解析到分片")

            // 断点续传一致性（清单结构指纹）：tempDir 按任务/章节复用，若本次清单的分片数或总时长
            // 与上次不同（换集/源站换码流/重新切片），旧 `seg_*.ts` 属于另一份清单 —— 索引范围可能
            // 刚好重叠，继续复用会把两段不同内容拼进同一个 ts（可播放但内容错乱，且无任何报错）。
            val planFile = File(tempDir, "manifest_plan.txt")
            val plan = HlsResumePlan.of(segments.size, totalDurationMs)
            val savedPlan = runCatching { planFile.takeIf { it.exists() }?.readText() }.getOrNull()
            if (!HlsResumePlan.matches(savedPlan, plan)) {
                AppLog.put(
                    "Hls 清单结构变化，废弃旧分片重新下载: segments=${segments.size}, durMs=$totalDurationMs"
                )
                tempDir.listFiles()
                    ?.filter { it.name.startsWith("seg_") }
                    ?.forEach { it.delete() }
            }
            runCatching { writeAtomically(planFile, plan) }

            val segFiles = mutableListOf<File>()
            val segUrls = segments.map { resolve(mediaUrl, it) }
            // 进度回调用"字节"而非"分片数"表示：累计每个分片实际下载字节数，
            // 用已完成分片的平均大小估算总字节数（下载进行中无法预先知道总大小）。
            // 断点续传：tempDir 中已存在的 seg_*.ts（进程被杀/暂停残留）按"已下"跳过并计入已有字节。
            // 只统计正式分片（seg_*.ts），排除 .tmp 半截文件：半截分片续传时会重新下载，避免合并出损坏 ts。
            val totalSegments = segments.size
            // 清理与当前清单不匹配的残留分片（索引越界/非法命名）：修复前合并阶段扫描整个目录，
            // 清单变短或换码流后旧的 `seg_00099.ts` 会被追加进 ts（多出上一版视频片段/内容错乱）。
            tempDir.listFiles()
                ?.filter { it.name.startsWith("seg_") }
                ?.filterNot { isCurrentSegmentFile(it.name, totalSegments) }
                ?.forEach { it.delete() }
            fun existingSegFiles(): List<File> =
                tempDir.listFiles()?.filter { isCurrentSegmentFile(it.name, totalSegments) } ?: emptyList()
            val existingBytes = existingSegFiles().sumOf { it.length() }
            val doneBytes = AtomicLong(existingBytes)
            val doneCount = AtomicInteger(existingSegFiles().size)
            val semaphore = Semaphore(DownloadConcurrencyPolicy.segmentPermits())

            coroutineScope {
                for (i in segUrls.indices) {
                    val segFile = File(tempDir, String.format("seg_%05d.ts", i))
                    segFiles.add(segFile)
                    async {
                        semaphore.withPermit {
                            // 已下分片（长度>0）跳过，进度已计入 existingBytes
                            if (segFile.exists() && segFile.length() > 0) return@withPermit
                            downloadSegment(segUrls[i], headers, crypto, i, segFile, client)
                            val segSize = segFile.length()
                            doneBytes.addAndGet(segSize)
                            doneCount.incrementAndGet()
                            val count = doneCount.get()
                            val accumulated = doneBytes.get()
                            val avg = if (count > 0) accumulated / count else 0L
                            val estimatedTotal = avg * totalSegments
                            onProgress(accumulated, estimatedTotal)
                        }
                    }
                }
            }

            // 合并分片为单个 .ts（按文件名序 seg_00000~seg_N，保证顺序正确）。
            // 必须用同一个输出流 + 追加写入：若在 forEach 内每次重新打开 outputStream()，
            // 默认覆盖模式会把前面已合并的分片清掉，最终 ts 只含最后一个分片，转出的 mp4 会严重缩水。
            val tsFile = File(tempDir, outputMp4.nameWithoutExtension + ".ts")
            tsFile.outputStream().use { out ->
                // 只合并当前清单对应的分片（segFiles 已按索引有序）：扫描目录会把上一版清单/其它
                // 码流残留的 `seg_*.ts` 一并追加，产出多段内容的损坏 ts。
                segFiles.forEach { f ->
                    f.inputStream().use { it.copyTo(out) }
                }
            }
            tsFileLenCheck(tsFile)

            // 分片合并成功即"下载实质完成"：先回调让上层立即落库 COMPLETED（产物指向完整 ts），
            // 再尝试 mp4 转码增强。即便转码触发 native 崩溃杀进程，用户也保有完成记录 + 完整 ts。
            onMerged(tsFile)

            // 广告/多段拼接流（EXT-X-DISCONTINUITY）：remux 单轨模型必然截断，直接保留完整 ts
            if (hasDiscontinuity) {
                AppLog.put("Hls 清单含 EXT-X-DISCONTINUITY（广告/编码切换），保留完整 ts，跳过 mp4 重封装")
                segFiles.forEach { it.delete() }
                return HlsResult.TsFallback
            }

            // ts → mp4 重封装（csd 严格校验不满足时跳过，保留 ts）
            // R-NS-51：先写 .part，校验 ftyp 后再原子提升为正式 mp4；失败保留 ts，绝不留半截 mp4
            val partMp4 = File(outputMp4.parentFile, outputMp4.name + ".part")
            runCatching { partMp4.delete() }
            var ok = TsToMp4Remuxer.remux(tsFile, partMp4, expectedDurationMs = totalDurationMs)
            if (ok) {
                ok = DownloadAtomic.promote(partMp4, outputMp4)
                if (!ok) {
                    remuxLog("mp4 产物校验失败（无 ftyp），回退保留 ts")
                    runCatching { partMp4.delete() }
                }
            } else {
                runCatching { partMp4.delete() }
            }
            // 无论如何清理分片（网络/临时产物）；根据转换结果决定是否保留 ts
            segFiles.forEach { it.delete() }
            if (ok) {
                tsFile.delete()
                HlsResult.Mp4
            } else {
                HlsResult.TsFallback
            }
        }.getOrElse { e ->
            // 取消（暂停/删除）：重新抛出保留协程取消语义，绝不当失败处理
            if (e is kotlinx.coroutines.CancellationException) throw e
            HlsResult.Failed(classifyFailure(e))
        }
    }

    /**
     * 失败原因归一为 [DownloadError]（JVM 可测的纯函数）。
     *
     * 修复：原实现把「清单 HTTP 非 2xx」「本地写盘失败」等普通 `IOException` 一律归为 NETWORK，
     * 管理页会把 404/磁盘满显示成「网络错误」。分类顺序：带码异常 > 瞬时网络异常 > 其余 IO > 未知。
     */
    internal fun classifyFailure(e: Throwable): DownloadError = when (e) {
        is DownloadException -> e.code
        is java.net.SocketTimeoutException,
        is java.net.ConnectException,
        is java.net.UnknownHostException,
        is java.net.SocketException,
        is javax.net.ssl.SSLException -> DownloadError.NETWORK
        is IOException -> DownloadError.IO
        else -> DownloadError.NETWORK
    }

    private fun tsFileLenCheck(f: File) {
        if (!f.exists() || f.length() == 0L) throw IOException("合并后的 ts 为空")
    }

    /**
     * 文件是否为当前清单可用的正式分片（`seg_{5位索引}.ts` 且索引在 `[0, segmentCount)`）。
     *
     * 纯函数：续传时用于①清理越界残留（清单变短/换码流）②只统计/合并当前分片。
     * 非本命名（含 `.tmp` 半截文件）一律不认。
     */
    internal fun isCurrentSegmentFile(name: String, segmentCount: Int): Boolean {
        if (segmentCount <= 0) return false
        if (!name.startsWith("seg_") || !name.endsWith(".ts")) return false
        val index = name.removePrefix("seg_").removeSuffix(".ts").toIntOrNull() ?: return false
        return index in 0 until segmentCount
    }

    /**
     * 原子写文本（同目录 `.tmp` + rename）。
     *
     * 续传存档（媒体清单 / 媒体地址 / 结构指纹）必须「要么完整、要么不存在」：进程在写盘瞬间被强杀
     * 留下半截清单时，下次回退会把它当有效清单解析 —— 分片数变少 ⇒ 下完合并仍报成功，
     * 用户得到的是**缺尾但可播放**的视频，现场零报错。
     */
    internal fun writeAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                // rename 不可用（如 Windows 目标已存在）/跨目录：退化为覆盖复制
                tmp.copyTo(file, overwrite = true)
            }
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    private suspend fun fetch(url: String, headers: Map<String, String>, client: OkHttpClient): String =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .get()
                .build()
            client.newCall(request).execute().use { resp ->
                // 清单 HTTP 失败必须带码抛（原为普通 IOException ⇒ 被归为 NETWORK，UI 误报「网络错误」）
                if (!resp.isSuccessful) throw DownloadException(DownloadError.HTTP, "清单 HTTP ${resp.code}")
                resp.body?.string() ?: throw DownloadException(DownloadError.IO, "清单体为空")
            }
        }

    private suspend fun downloadSegment(
        url: String,
        headers: Map<String, String>,
        crypto: Crypto,
        segIndex: Int,
        destFile: File,
        client: OkHttpClient
    ) = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        val request = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .get()
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw DownloadException(DownloadError.HTTP, "分片 HTTP ${resp.code}")
            val body = resp.body ?: throw DownloadException(DownloadError.IO, "响应体为空")
            // 原子写：先写 .tmp 临时文件，完整后再 rename 为正式分片。
            // 修复（用户2026-08-27 反馈断点续传失败）：进程被强杀时正在写的分片会留半截，
            // 若直接写正式文件名，续传时 exists && length>0 会把它当成"已下分片"跳过，
            // 合并的 ts 损坏（转 mp4 失败/内容残缺）。.tmp 残留不会被当分片，续传时重新下载。
            val tmpFile = File(destFile.parentFile, destFile.name + ".tmp")
            // OOM v6.6：流式解密/写盘，不再 body.bytes() + 明文副本双份驻留。
            tmpFile.outputStream().use { out ->
                when (crypto) {
                    is Crypto.Aes128 -> crypto.openDecryptStream(body.byteStream(), segIndex)
                        .use { it.copyTo(out, DEFAULT_BUFFER_SIZE) }

                    is Crypto.None -> body.byteStream()
                        .use { it.copyTo(out, DEFAULT_BUFFER_SIZE) }

                    else -> throw DownloadException(DownloadError.IO, "不支持的分片加密方式")
                }
            }
            if (!tmpFile.renameTo(destFile)) {
                // rename 失败（跨目录/被占用）：退化为复制
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    private sealed class Crypto {
        /** 无加密 */
        object None : Crypto()

        /** 非 AES-128（DRM 等，拒绝） */
        object Unsupported : Crypto()

        /** AES-128：key 已加载，按给定 IV（缺省用媒体序号 = MEDIA-SEQUENCE 起点 + 分片序号）CBC 解密 */
        class Aes128(
            private val key: ByteArray,
            private val explicitIv: ByteArray?,
            // B4：缺省 IV 必须用媒体序号（#EXT-X-MEDIA-SEQUENCE 起点 + 分片索引），
            // 而非清单内索引；非 0 起始清单按清单索引解密会得到乱码
            private val mediaSequenceBase: Long
        ) : Crypto() {

            /** OOM v6.6：流式解密，边读边写盘，不再把整片密文+明文同时放堆。 */
            fun openDecryptStream(input: java.io.InputStream, segIndex: Int): java.io.InputStream {
                return javax.crypto.CipherInputStream(input, newCipher(segIndex))
            }

            private fun newCipher(segIndex: Int): Cipher {
                val iv = explicitIv ?: ByteArray(16).also { arr ->
                    var v = mediaSequenceBase + segIndex
                    for (i in 15 downTo 0) { arr[i] = (v and 0xFF).toByte(); v = v ushr 8 }
                }
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                return cipher
            }
        }
    }

    /**
     * 解析清单中的加密信息（#EXT-X-KEY）。
     *
     * 仅支持标准 AES-128（METHOD=AES-128，key 为明文 URL）；显式 METHOD=NONE 视为明文；
     * 其余（SAMPLE-AES/DRM 等）判定 Unsupported 并记日志——与内置播放器（ExoPlayer）能力对齐：能播的分片即能下。
     * 属性文本解析已下沉 M3u8Parser（video-sniff-403-and-rss-classic-fix 4.4/AD-07），此处保留支持性判定与 key 拉取 IO。
     */
    private suspend fun parseCrypto(
        mediaUrl: String,
        playlist: String,
        headers: Map<String, String>,
        client: OkHttpClient
    ): Crypto {
        val keyInfo = M3u8Parser.parseKeyInfo(playlist) ?: return Crypto.None
        // 密钥轮换 / 明密混排必须在任何早退之前判定：首个 KEY 行是 NONE 时旧实现直接返回明文，
        // 后续 AES 分片被当明文合并（产物可打开但内容损坏，且仍报下载成功）。
        if (M3u8Parser.hasInconsistentKeys(playlist)) {
            AppLog.put("Hls 清单存在多组/混用 #EXT-X-KEY（密钥轮换或明密混排），当前仅支持单一 AES-128，拒绝下载")
            return Crypto.Unsupported
        }
        val method = keyInfo.method
        if (method == null || method == "NONE") return Crypto.None
        if (method != "AES-128") {
            // SAMPLE-AES/DRM 等：播放器内部可解但不支持下载解密，记录方法名便于真机定位
            AppLog.put("Hls 加密方法不支持: METHOD=$method")
            return Crypto.Unsupported
        }
        val uri = keyInfo.uri ?: return Crypto.Unsupported
        val keyUrl = resolve(mediaUrl, uri)
        val iv = keyInfo.iv
        // key 请求透传源站 headers（Referer/UA 等可能校验），避免 key 拉取被拒
        val keyBytes = withContext(Dispatchers.IO) {
            val req = Request.Builder().url(keyUrl)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("key HTTP ${resp.code}")
                resp.body?.bytes() ?: throw IOException("key 体为空")
            }
        }
        if (keyBytes.size != 16) throw IOException("AES-128 key 长度异常: ${keyBytes.size}")
        // B4：解析媒体序号起点（缺省 0），供缺省 IV = MEDIA-SEQUENCE + 分片索引
        val mediaSequenceBase = M3u8Parser.parseMediaSequence(playlist)
        AppLog.put(
            "Hls 加密流: METHOD=AES-128, IV=${if (iv != null) "显式" else "媒体序号($mediaSequenceBase)"}"
        )
        return Crypto.Aes128(keyBytes, iv, mediaSequenceBase)
    }

    /** 多码率选优：委托 M3u8Parser（video-sniff-403-and-rss-classic-fix 4.4/AD-07 等价下沉） */
    private fun pickBestVariant(playlist: String): String? = M3u8Parser.pickBestVariant(playlist)

    /**
     * 解析媒体清单中的分片（#EXTINF 后跟的 URI）并累加 EXTINF 声明的总时长（毫秒）。
     *
     * 总时长用于 ts→mp4 重封装后的完整性校验（B 方案）：MediaExtractor 单轨模型在
     * 编码参数切换点可能提前截断，mp4 实际时长会显著小于清单声明的总时长，据此回退保留 ts。
     */
    private fun parseSegments(playlist: String): Pair<List<String>, Long> =
        M3u8Parser.parseSegments(playlist)

    /** 相对地址 resolve：委托 M3u8Parser（video-sniff-403-and-rss-classic-fix 4.4/AD-07 等价下沉） */
    private fun resolve(base: String, path: String): String =
        M3u8Parser.resolveRelative(base, path)

    /**
     * ts → mp4 重封装（仅 remux，不转码）
     *
     * 用平台 MediaExtractor 解封装 + MediaMuxer 重封装。为规避 HLS 分片 PTS 每片重启，
     * 对每一条音/视频轨做 PTS 单调递增矫正。
     *
     * TS 容器 csd 预热：MediaExtractor 解析 MPEG-TS 时，视频轨 csd-0（SPS/PPS）需要
     * 推进到关键帧后才会由解析器注入；若未推进样本就 getTrackFormat，正常流也会拿到
     * 空/残缺 csd 而被误判为坏流回退 ts（铁证：真实下载产物全部只剩 .ts 无 .mp4）。
     * 因此先选中视频轨读到关键帧，再 seekTo(0) 从头正式重封装。
     */
    @SuppressLint("NewApi")
    object TsToMp4Remuxer {
        /**
         * 视频轨 csd-0 最小合法字节数（H264 SPS+PPS 约 20+ 字节，低于此值视为残缺流）
         */
        private const val MIN_VIDEO_CSD_BYTES = 24

        /** mp4 实际时长低于清单声明总时长的此比例时判定重封装不完整（MediaExtractor 单轨模型截断） */
        private const val DURATION_COVER_RATIO = 0.9

        /**
         * F1/2.4：样本 PTS 上限（25h，µs）。TS 流 PTS 异常（负值/巨大值/shift 累积越界）喂给平台
         * MPEG4Writer 会触发其内部 32 位时长乘法溢出 UBSan abort（native 崩溃无法 try-catch 捕获，
         * 进程直接死亡——真机铁证 2026-09-10）。写入前钳制，越界即停轨回退 ts。
         */
        private const val MAX_SAMPLE_PTS_US = 90_000_000_000L

        fun remux(tsFile: File, mp4File: File, expectedDurationMs: Long = 0): Boolean {
            return runCatching {
                mp4File.delete()
                val extractor = MediaExtractor()
                var muxer: MediaMuxer? = null
                var started = false
                try {
                    extractor.setDataSource(tsFile.path)
                    remuxLog("ts=${tsFile.length()} tracks=${extractor.trackCount}")
                    muxer = MediaMuxer(mp4File.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                    // —— csd 预热：推进视频轨样本，让 TS 解析器注入完整 SPS/PPS，并【保存】完整 csd ——
                    // 铁证1：此前"读到第一个关键帧就停"的预热，对部分流（SPS/PPS 不在首关键帧内）
                    // 仍拿不到完整 csd-0 → 误判坏流回退 ts（用户实测"下载后还是 ts"）。
                    // 铁证2（本次修复关键）：预热只设 warmed=true 不保存 csd，随后 unselectTrack +
                    // seekTo(0) 会**重置 TS 解析器状态**，正式 addTrack 时 getTrackFormat 拿到的
                    // csd-0 又被清空 → csdOk 校验失败 → 全部回退 TsFallback（用户实测"还是没转成 mp4"）。
                    // 现把预热到的完整 csd duplicate 保存，addTrack 时用拷贝 format 显式注入。
                    // 注意：getTrackFormat 返回同一 MediaFormat 实例，csd-0 随解析器推进实时更新。
                    var savedVideoCsd: ByteBuffer? = null
                    for (i in 0 until extractor.trackCount) {
                        val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                        if (!mime.startsWith("video/")) continue
                        extractor.selectTrack(i)
                        // 预热前定位到轨道开头：TS 解析器须从首个样本起推进，SPS/PPS 才被注入 csd-0
                        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        val probeBuf = ByteBuffer.allocate(1 shl 20)
                        var probe = 0
                        var warmed = false
                        while (probe < 500) {
                            val size = extractor.readSampleData(probeBuf, 0)
                            if (size < 0) break
                            extractor.advance()
                            probe++
                            val fmt = extractor.getTrackFormat(i)
                            val csd0 = fmt.getByteBuffer("csd-0")
                            if (csd0 != null && csd0.remaining() >= MIN_VIDEO_CSD_BYTES && hasPayload(csd0)) {
                                // 深拷贝而非 duplicate：duplicate 与原始 csd-0 共享底层字节数组，
                                // 后续 selectTrack + seekTo(0) 重置 TS 解析器可能**原地清空**该数组，
                                // 导致"保存的完整 csd"随之被清空 → addTrack 注入无效 → 转码仍回退 ts
                                //（铁证：用户实测"下载后 ts 还是没转成 mp4"）。
                                val arr = ByteArray(csd0.remaining())
                                val dup = csd0.duplicate()
                                dup.get(arr)
                                savedVideoCsd = ByteBuffer.wrap(arr)
                                warmed = true
                                break
                            }
                        }
                        extractor.unselectTrack(i)
                        remuxLog("warmup track=$i mime=$mime probe=$probe warmed=$warmed csd=${savedVideoCsd?.remaining()}B")
                        break
                    }

                    val muxTrack = mutableMapOf<Int, Int>()
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                        var csdDbg = "csd=null"
                        var trackFormat = format
                        if (mime.startsWith("video/")) {
                            if (savedVideoCsd != null) {
                                // 用预热保存的完整 csd 覆盖原生 format 的 csd-0（seekTo 后可能被清空）。
                                // getTrackFormat 返回同一 MediaFormat 实例，直接 setByteBuffer 即可注入。
                                format.setByteBuffer("csd-0", savedVideoCsd)
                                trackFormat = format
                                csdDbg = "csd=${savedVideoCsd.remaining()}B"
                            } else {
                                // 预热 500 样本内仍拿不到完整 csd：按原生 format 校验，残缺则回退 ts
                                val csd0 = format.getByteBuffer("csd-0")
                                csdDbg = if (csd0 == null) "csd=null" else "csd=${csd0.remaining()}B"
                                val csdOk = csd0 != null && csd0.remaining() >= MIN_VIDEO_CSD_BYTES &&
                                    hasPayload(csd0)
                                if (!csdOk) return@runCatching false
                            }
                        } else {
                            remuxLog("other track=$i mime=$mime $csdDbg")
                        }
                        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                            muxTrack[i] = muxer.addTrack(trackFormat)
                        }
                    }
                    if (muxTrack.isEmpty()) throw IOException("无可用音视频轨道")
                    remuxLog("mux tracks=$muxTrack")

                    for ((src, dst) in muxTrack) {
                        extractor.selectTrack(src)
                        // 关键：每轨写入前必须 seekTo(0) 重新定位。MediaExtractor 样本游标全局共享，
                        // 前一轨道读到末尾后 selectTrack 切换轨道不会自动回到该轨道开头，直接
                        // readSampleData 会返回 -1（无样本）→ 视频轨 0 字节 → mp4 只有音频/极小甚至失败。
                        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        var lastTime = Long.MIN_VALUE
                        var shift = 0L
                        val buffer: ByteBuffer = ByteBuffer.allocate(1 shl 20)
                        val info = MediaCodec.BufferInfo()
                        while (true) {
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) break
                            var pts = extractor.sampleTime
                            // F1/2.4：PTS 钳制——原始样本越界或 shift 累积后越界均停本轨回退 ts（防 MPEG4Writer native abort）
                            if (pts < 0L || pts > MAX_SAMPLE_PTS_US) {
                                remuxLog("abnormal sample pts=$pts, fallback ts")
                                return@runCatching false
                            }
                            if (lastTime != Long.MIN_VALUE && pts < lastTime) {
                                shift += lastTime - pts
                            }
                            pts += shift
                            if (pts > MAX_SAMPLE_PTS_US) {
                                remuxLog("shift overflow pts=$pts shift=$shift, fallback ts")
                                return@runCatching false
                            }
                            lastTime = pts
                            val key = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            info.set(0, size, pts, key)
                            if (!started) {
                                muxer.start()
                                started = true
                            }
                            muxer.writeSampleData(dst, buffer, info)
                            extractor.advance()
                        }
                        extractor.unselectTrack(src)
                    }

                    // B 方案：重封装完整性校验——mp4 实际时长须覆盖清单声明的总时长（比例下限）。
                    // 否则判定 MediaExtractor 在编码参数切换点（广告/多段拼接）提前截断，
                    // 返回 false 让上层回退保留完整 ts，避免"mp4 只播前面十几秒广告"。
                    if (expectedDurationMs > 0) {
                        val actual = mp4DurationMs(mp4File)
                        if (actual > 0 && actual < expectedDurationMs * DURATION_COVER_RATIO) {
                            remuxLog(
                                "mp4 duration too short: actual=${actual}ms expected=${expectedDurationMs}ms, fallback ts"
                            )
                            return@runCatching false
                        }
                        remuxLog(
                            "mp4 duration ok: actual=${actual}ms expected=${expectedDurationMs}ms"
                        )
                    }
                    mp4File.exists() && mp4File.length() > 0
                } finally {
                    extractor.release()
                    if (started) runCatching { muxer?.stop() }
                    muxer?.release()
                }
            }.onFailure { remuxLog("remux exception: ${it.message}", it) }
                .getOrDefault(false)
        }

        /** csd-0 数据段是否含非零 payload（全零视为无有效 NAL 数据的残缺流） */
        private fun hasPayload(csd: ByteBuffer): Boolean {
            val dup = csd.duplicate()
            var i = 0
            while (i < dup.remaining() && i < 32) {
                if (dup.get() != 0.toByte()) return true
                i++
            }
            return false
        }

        /** 读取 mp4 容器时长（毫秒）；非 mp4（如 ts）或读取失败返回 0 */
        private fun mp4DurationMs(f: File): Long {
            return runCatching {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(f.path)
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                } finally {
                    mmr.release()
                }
            }.getOrDefault(0L)
        }
    }
}
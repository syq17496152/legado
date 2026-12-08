package io.legado.app.help.download

import io.legado.app.help.http.videoStreamClient
import io.legado.app.help.config.AppConfig
import io.legado.app.help.video.engine.HeaderResolver
import io.legado.app.model.VideoPlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

/** 直链下载结果（ok=false 时 error 非空；mime=probe 响应 Content-Type，供扩展名纠正） */
data class ChunkResult(val ok: Boolean, val error: DownloadError? = null, val mime: String? = null) {
    companion object {
        val SUCCESS = ChunkResult(true, null)
    }
}

/** C6/F1 单源：本地视频扩展名白名单（Service 命名补全/MIME 纠正与 UI 播放判定共用，download 域非 UI 层） */
val DOWNLOAD_VIDEO_EXTS = setOf(
    "mp4", "mkv", "webm", "avi", "mov", "flv", "wmv",
    "3gp", "m4v", "m2ts", "ts", "rmvb", "rm", "f4v"
)

/** F1：响应 Content-Type → 标准视频扩展名映射（仅收录视频类 mime；缺省类型不纠正） */
val MIME_VIDEO_EXT = mapOf(
    "video/mp4" to "mp4",
    "video/webm" to "webm",
    "video/x-matroska" to "mkv",
    "video/quicktime" to "mov",
    "video/x-msvideo" to "avi",
    "video/x-flv" to "flv",
    "video/mpeg" to "mpeg",
    "video/3gpp" to "3gp",
    "video/mp2t" to "ts"
)

/**
 * 直链下载引擎（IDM 动态文件分段 / DFS，download-manager-optimize 批次E）
 *
 * 支持 Range(206) 且 total>0 的地址进入动态分段模式：
 * - 单文件 `{最终名}.part`，每连接独立 RandomAccessFile 按绝对偏移写入（区间互不重叠）
 * - 内存逻辑分段队列（@Synchronized 快照），初始按 min(连接数, total/最小段长) 均匀切分
 * - 空闲连接认领剩余最大的段：未开始整段认领，进行中则将其剩余区间对半取后半（IDM in-half 规则）
 * - 连接完成免重连直接循环认领（连接复用）
 * - 断点文件 `{最终名}.part.seg`（aria2 控制文件模式）：每 5s + 暂停/失败/终态前强制落盘，
 *   恢复时读 .seg 重建队列；.seg 为进度唯一真源（单文件绝对偏移写入中间可能有洞）
 * - 完成条件：所有段满且 sum==total（段级校验取代旧 .partN 合并前逐片校验），rename 为最终文件并删除 .seg
 *
 * 门禁（E6）：200 响应（不支持 Range）或 206 但 Content-Range 无有效总长（total<=0）一律回退单流且不写 .seg；
 * 切分前置门禁保证 min(maxConnections, total/MIN_SEGMENT_SIZE) >= 1。
 * 单流路径保留 A2 完整性校验（total>0 时 downloaded==total，提前 EOF 报 INCOMPLETE），
 * 并同样先写 `.part`、完整后原子提升为最终文件（防取消/强杀留下的半截文件被误判成功）。
 *
 * A3 续传一致性：expectedTotal（DB totalSize 真源）与 probe total 均>0 且不一致时，清空 .part/.seg/存量 .partN 按新 total 重下。
 * 存量兼容（E6）：存在 .partN 且无有效 .seg → 删全部 .partN 全新下载；存在 .part 但 .seg 缺失/损坏 → 删 .part+.seg 重下。
 * 错误分类不变：HTTP/IO/NETWORK/INCOMPLETE 可重试，ENCRYPT/UNSUPPORTED 永久。
 * 网络层复用 videoStreamClient（强制 HTTP/1.1），无新增依赖。
 */
object ChunkDownloader {

    /** 旧静态分片数量：仅用于存量 .partN 清理兼容，新引擎不再使用 */
    const val DEFAULT_CHUNKS = 3
    private const val MAX_CONNECTIONS = 6
    private const val MIN_SEGMENT_SIZE = 1024L * 1024L
    private const val BUFFER_SIZE = 64 * 1024
    private const val SEG_SAVE_INTERVAL_MS = 5000L

    /** 逻辑分段（三字段均为 Long，>2GB 偏移安全） */
    private class Segment(val start: Long, var end: Long, var downloaded: Long) {
        val remain: Long get() = end - start + 1 - downloaded
    }

    /** 解析下载请求头：优先任务级 headersJson 还原完整头，其次播放时防盗链头，最后回退默认 UA（旧任务 headersJson 缺失→降级现状行为，零破坏） */
    fun resolveHeaders(headersJson: String? = null): Map<String, String> =
        HeaderResolver.fromJsonHeaders(headersJson).ifEmpty {
            // 3.3.7：默认 UA 收口到 AppConfig.userAgent 单源（其缺省值用 BuildConfig.Cronet_Main_Version
            // 派生，与内置 Cronet so 版本一致），替换原硬编码 `Chrome/125.0.0.0`（与 so 版本漂移）
            VideoPlay.currentPlayHeaders ?: mapOf("User-Agent" to AppConfig.userAgent)
        }

    /**
     * 直链下载入口：probe 后按门禁选择动态分段或单流模式
     *
     * @param expectedTotal DB 落库 totalSize 真源（0 视为无记录跳过比对）
     * @return 成功返回 ok=true；失败返回 ok=false + 错误码（调用方负责标记 FAILED/仅删除记录）
     */
    suspend fun downloadDirect(
        url: String,
        localFile: File,
        headers: Map<String, String>,
        expectedTotal: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): ChunkResult {
        val target = localFile
        // 若目标最终文件已存在（上次合并完成但任务未结算），直接视为成功。
        // 修复：已知预期总长时必须校验长度——单流旧实现直接写最终文件，取消/进程被杀会留下
        // 半截文件，原逻辑「存在且非空即成功」会把损坏产物当完成；长度不符则清理重下。
        if (target.exists() && target.length() > 0) {
            if (isCompletedTarget(target.length(), expectedTotal)) {
                return ChunkResult.SUCCESS
            }
            runCatching { target.delete() }
        }
        val (total, range, mime) = probe(url, headers)
        // A3 续传一致性：DB totalSize 与 probe total 不一致 → CDN 内容已变，清空产物重下
        if (range && total > 0) {
            if (expectedTotal > 0 && expectedTotal != total) {
                cleanupArtifacts(target)
            }
            // F1：mime 透传给调用方（产物扩展名纠正）
            return downloadDynamic(url, target, headers, total, onProgress).copy(mime = mime)
        }
        // E6 门禁：不支持 Range 或 total 未知 → 单流回退
        cleanupArtifacts(target)
        return downloadSingle(url, target, headers, onProgress).copy(mime = mime)
    }

    /**
     * 已存在的最终产物是否可直接视为完成。
     *
     * [expectedTotal]<=0（无 DB 记录）时保持历史行为「非空即成功」；
     * 已知总长时必须长度一致，否则视为旧版本/中断留下的半截文件。
     */
    internal fun isCompletedTarget(existingLength: Long, expectedTotal: Long): Boolean =
        existingLength > 0 && (expectedTotal <= 0 || existingLength == expectedTotal)

    private fun classify(e: Throwable, fallbackIo: Boolean): DownloadError = when (e) {
        is DownloadException -> e.code
        is java.net.SocketTimeoutException, is java.net.ConnectException,
        is java.net.UnknownHostException -> DownloadError.NETWORK
        is IOException -> if (fallbackIo) DownloadError.IO else DownloadError.NETWORK
        else -> DownloadError.NETWORK
    }

    /** F1：probe 返回值扩展 mime（响应 Content-Type，扩展名纠正唯一可靠取点） */
    private suspend fun probe(url: String, headers: Map<String, String>): Triple<Long, Boolean, String?> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .header("Range", "bytes=0-0")
                .get()
                .build()
            runCatching {
                videoStreamClient.newCall(request).execute().use { resp ->
                    val total = resp.header("Content-Range")
                        ?.substringAfterLast('/')?.toLongOrNull() ?: 0L
                    val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    Triple(total, resp.code == 206 && total > 0, mime)
                }
            }.getOrDefault(Triple(0L, false, null))
        }

    /** 清理全部临时产物：新引擎 .part/.seg + 存量 .partN */
    private fun cleanupArtifacts(target: File) {
        // 先删日志再删数据：反序时进程若死在两步之间会留下「.seg 完好、.part 已删」的危险状态
        File(target.path + ".part.seg").delete()
        File(target.path + ".part").delete()
        for (i in 0 until DEFAULT_CHUNKS) {
            File(target.path + ".part$i").delete()
        }
    }

    // ---------------- 动态分段（IDM DFS） ----------------

    private suspend fun downloadDynamic(
        url: String,
        target: File,
        headers: Map<String, String>,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ): ChunkResult = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val partFile = File(target.path + ".part")
        val segFile = File(target.path + ".part.seg")
        val lock = Any()
        val segments = ArrayList<Segment>()
        var completedBytes = 0L
        var savedAt = 0L

        /** 已完成字节 + 进行中段进度（同一快照读取点，禁止多连接独立累加） */
        fun snapshotSum(): Long = synchronized(lock) { completedBytes + segments.sumOf { it.downloaded } }

        fun saveSeg(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - savedAt < SEG_SAVE_INTERVAL_MS) return
            savedAt = now
            runCatching {
                // completed 与 segments 必须在同一把锁内取快照：完成段会从 segments 移除并累加进
                // completedBytes，分开读取会丢掉两者之间的差额（断点续传读数偏小 ⇒ 永远 INCOMPLETE）。
                val (completedSnapshot, listSnapshot) = synchronized(lock) {
                    completedBytes to segments.map {
                        ChunkSegmentJournal.SegmentSnapshot(it.start, it.end, it.downloaded)
                    }
                }
                val text = ChunkSegmentJournal.encode(total, completedSnapshot, listSnapshot)
                // 并发保护下沉到日志写入器：多个分段线程同时保存时不得互相截断 .tmp
                ChunkSegmentJournal.writeAtomic(segFile, text)
            }
        }

        fun loadSeg(): Boolean {
            if (!segFile.exists()) return false
            val snapshot = runCatching {
                ChunkSegmentJournal.decode(segFile.readText(), total)
            }.getOrNull() ?: return false
            // 日志可能先于数据块落盘：.part 丢失/被截断时按日志续写会留下零洞，
            // 而 sum==total 的自洽校验仍会通过 ⇒ 必须先校验物理文件覆盖续写起点。
            val resumeEnd = snapshot.segments.maxOfOrNull { it.start + it.downloaded } ?: 0L
            if (!ChunkResumeGuard.canResume(partFile.exists(), partFile.length(), resumeEnd)) {
                return false
            }
            synchronized(lock) {
                completedBytes = snapshot.completed
                segments.clear()
                snapshot.segments.forEach {
                    segments.add(Segment(it.start, it.end, it.downloaded))
                }
            }
            return true
        }

        // 断点恢复 / 存量兼容（E6）
        if (!loadSeg()) {
            // 日志无效（含 .part 缺失/截断）⇒ 连日志一起清掉，避免下一轮误用陈旧偏移
            segFile.delete()
            if (partFile.exists()) partFile.delete()
            for (i in 0 until DEFAULT_CHUNKS) File(target.path + ".part$i").delete()
            // E2 初始切分：门禁保证 total>0；段数 = min(连接数, total/最小段长)，至少 1 段
            val segCount = minOf(MAX_CONNECTIONS.toLong(), total / MIN_SEGMENT_SIZE).toInt()
                .coerceAtLeast(1)
            val base = total / segCount
            synchronized(lock) {
                var start = 0L
                for (i in 0 until segCount) {
                    val end = if (i == segCount - 1) total - 1 else start + base - 1
                    segments.add(Segment(start, end, 0L))
                    start = end + 1
                }
            }
        }

        /** 认领工作：优先整段认领剩余最大者，进行中段剩余对半取后半；无可认领返回 null（调用方区分空队列与等待） */
        fun claim(): Segment? {
            synchronized(lock) {
                // 清理「已下满但仍留在队列」的段：不计入会让 sum 偏小（续传后永远 INCOMPLETE），
                // 且 remain<=0 会让 maxBy 恒小于 MIN ⇒ 工作线程空转不退出。
                val finished = segments.filter { it.remain <= 0L }
                if (finished.isNotEmpty()) {
                    finished.forEach {
                        segments.remove(it)
                        completedBytes += it.end - it.start + 1
                    }
                }
                if (segments.isEmpty()) return null
                val target1 = segments.maxByOrNull { it.remain } ?: return null
                if (target1.remain < MIN_SEGMENT_SIZE) {
                    // 尾局小段：必须整段交给一个线程收尾。旧实现返回 null 让工作线程「等待别人完成」，
                    // 但队列里已没有任何进行中的段（进行中的段不在队列），会永远等不到 ⇒ 续传挂死。
                    segments.remove(target1)
                    return target1
                }
                return if (target1.downloaded == 0L) {
                    segments.remove(target1)
                    target1
                } else {
                    val half = target1.remain / 2
                    val newSeg = Segment(
                        target1.start + target1.downloaded + half,
                        target1.end,
                        0L
                    )
                    target1.end = target1.start + target1.downloaded + half - 1
                    // 注意：newSeg 交给调用方独占，**不能**同时留在队列里 ——
                    // 否则会被另一线程再次 claim（downloaded==0 分支移除并返回同一对象），
                    // 两个线程重复写同一段并各自 finishSegment ⇒ completedBytes 重复累加 ⇒ 假 INCOMPLETE。
                    newSeg
                }
            }
        }

        fun finishSegment(seg: Segment) {
            synchronized(lock) {
                segments.remove(seg)
                completedBytes += seg.end - seg.start + 1
            }
        }

        try {
            coroutineScope {
                repeat(MAX_CONNECTIONS) {
                    launch(Dispatchers.IO) {
                        var raf: RandomAccessFile? = null
                        // 在途分段：claim 时可能把 split 出的后半段交给本线程（该段不在队列里），
                        // 若本线程取消/异常退出而不归还，这段区间就既不在队列也不在 completed 里，
                        // 断点日志出现覆盖缺口 ⇒ 后续每轮都判 INCOMPLETE（永久无法下完）。
                        var inFlight: Segment? = null
                        try {
                            while (isActive) {
                                // claim 只在队列为空时返回 null（尾局小段会整段交给单线程收尾）
                                val seg = claim() ?: break
                                inFlight = seg
                                if (raf == null) {
                                    raf = RandomAccessFile(partFile, "rw")
                                }
                                downloadSegmentRange(url, headers, seg, raf) {
                                    onProgress(snapshotSum(), total)
                                }
                                finishSegment(seg)
                                inFlight = null
                                saveSeg(false)
                            }
                        } finally {
                            // 未 finish 的在途分段：已下满的必须计入完成（取消恰好落在
                            // 「写完最后一字节、尚未 finishSegment」窗口时，原实现既不完成也不归还
                            // ⇒ 断点日志出现覆盖缺口 ⇒ 下次整包重下）；未下满的归还队列。
                            inFlight?.let { seg ->
                                synchronized(lock) {
                                    if (segments.none { it === seg }) {
                                        if (seg.remain <= 0L) {
                                            completedBytes += seg.end - seg.start + 1
                                        } else {
                                            segments.add(seg)
                                        }
                                    }
                                }
                            }
                            runCatching { raf?.close() }
                        }
                    }
                }
            }
            // 段级完整性校验（取代旧 A1 逐片校验）：全部段满且 sum==total
            val sum = snapshotSum()
            if (sum != total) {
                saveSeg(true)
                throw DownloadException(DownloadError.INCOMPLETE, "分段不完整: $sum/$total")
            }
            // 完成：rename 最终文件 + 删除 .seg（防孤儿 sidecar）
            if (!partFile.renameTo(target)) {
                partFile.copyTo(target, overwrite = true)
                partFile.delete()
            }
            segFile.delete()
            ChunkResult.SUCCESS
        } catch (e: CancellationException) {
            // 暂停/取消：强制落盘 .seg 供续传，保留 .part
            saveSeg(true)
            throw e
        } catch (e: Exception) {
            saveSeg(true)
            if (snapshotSum() == 0L) {
                partFile.delete()
                segFile.delete()
            }
            ChunkResult(false, classify(e, fallbackIo = true))
        }
    }

    /** 单段下载：写入绝对偏移区间，EOF 早于区间尾时报 INCOMPLETE（A1 段级校验语义） */
    private suspend fun downloadSegmentRange(
        url: String,
        headers: Map<String, String>,
        seg: Segment,
        raf: RandomAccessFile,
        report: (Long) -> Unit
    ) {
        val segLen = seg.end - seg.start + 1
        val request = Request.Builder().url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=${seg.start + seg.downloaded}-${seg.end}")
            .get()
            .build()
        videoStreamClient.newCall(request).execute().use { resp ->
            if (resp.code != 206) throw DownloadException(DownloadError.HTTP, "服务器不支持分段(HTTP ${resp.code})")
            val body = resp.body ?: throw DownloadException(DownloadError.IO, "响应体为空")
            val input = body.byteStream()
            val buf = ByteArray(BUFFER_SIZE)
            raf.seek(seg.start + seg.downloaded)
            var written = seg.downloaded
            while (written < segLen) {
                val read = input.read(buf, 0, minOf(BUFFER_SIZE.toLong(), segLen - written).toInt())
                if (read < 0) throw DownloadException(
                    DownloadError.INCOMPLETE,
                    "分段提前结束: ${seg.start + written}/${seg.end}"
                )
                coroutineContext.ensureActive()
                raf.write(buf, 0, read)
                written += read
                seg.downloaded = written
                report(read.toLong())
            }
        }
    }

    // ---------------- 单流回退（E6，保留 A2 校验 + B2 取消传播） ----------------

    private suspend fun downloadSingle(
        url: String,
        localFile: File,
        headers: Map<String, String>,
        onProgress: (Long, Long) -> Unit
    ): ChunkResult = withContext(Dispatchers.IO) {
        localFile.parentFile?.mkdirs()
        // 修复：单流也必须先写 .part，完整后再原子提升为最终文件。
        // 原实现直接写 localFile，取消/进程被杀留下半截文件，重试时会被「存在且非空即成功」误判。
        val partFile = File(localFile.path + ".part")
        runCatching {
            val request = Request.Builder().url(url)
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .get()
                .build()
            var total = 0L
            var downloaded = 0L
            videoStreamClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw DownloadException(DownloadError.HTTP, "HTTP ${resp.code}")
                val body = resp.body ?: throw DownloadException(DownloadError.IO, "响应体为空")
                total = resp.header("Content-Length")?.toLongOrNull()
                    ?: body.contentLength().takeIf { it >= 0 } ?: 0L
                partFile.outputStream().use { out ->
                    val input = body.byteStream()
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        coroutineContext.ensureActive()
                        out.write(buf, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            // A2 完整性校验：total 已知时提前 EOF 报 INCOMPLETE（可重试）
            if (total > 0 && downloaded < total) {
                throw DownloadException(DownloadError.INCOMPLETE, "下载不完整: $downloaded/$total")
            }
            // 原子提升：只有完整落盘才出现最终文件（重试的「已存在即成功」判断才可靠）
            if (!partFile.renameTo(localFile)) {
                partFile.copyTo(localFile, overwrite = true)
                partFile.delete()
            }
            ChunkResult.SUCCESS
        }.getOrElse { e ->
            // B2：取消必须传播，不得吞为失败；残留 .part 一并清理（单流无断点信息）
            runCatching { partFile.delete() }
            if (e is CancellationException) throw e
            ChunkResult(false, classify(e, fallbackIo = false))
        }
    }
}

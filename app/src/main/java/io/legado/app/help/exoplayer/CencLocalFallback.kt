package io.legado.app.help.exoplayer

import android.media.MediaDrm
import androidx.media3.common.C
import cn.hutool.core.util.HexUtil
import io.legado.app.constant.AppLog
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import splitties.init.appCtx
import java.io.File

/**
 * CENC 软件降级入口（设计 AD-04）：设备不支持 ClearKey 时，先本地解密再按普通文件播放。
 *
 * 触发条件（全部满足才生效，其余零影响）：
 * 1. 书源声明 `encryption=cenc-aes-ctr` 且有合法 kid；
 * 2. 本机 `MediaDrm` 不支持 ClearKey 方案；
 * 3. `CencKeyProvider` 能拿到 16 字节 key。
 *
 * 解密结果按 `url+kid` 摘要缓存到 `cacheDir/cenc/`，跨集/重播复用；失败一律返回 null（回落到原路径）。
 */
object CencLocalFallback {

    /** 单文件上限：软件解密需整段驻留内存，短剧单集 10~80MB，留足余量但不无限吃内存 */
    private const val MAX_BYTES = 192L * 1024 * 1024

    /**
     * 缓存文件版本盐：参与文件名摘要。
     * 必须随「解密重写算法」变更递增 —— 否则同名旧产物会被 ExoPlayer 的 SimpleCache（按 URI 键）
     * 命中旧字节，导致明明已重写的新文件仍按旧结构解析（2026-10-27 真机铁证）。
     */
    private const val CACHE_VERSION = "cenc-rw3"

    /** 本机是否具备 ClearKey MediaDrm（不支持才需要软件降级） */
    fun isClearKeySupported(): Boolean =
        kotlin.runCatching { MediaDrm.isCryptoSchemeSupported(C.CLEARKEY_UUID) }.getOrDefault(false)

    /** 是否需要走软件降级 */
    fun isRequired(kid: String?, encryption: String?): Boolean =
        CencDrmSessionProvider.isCencEncryption(encryption) &&
            CencDrmSessionProvider.normalizeKid(kid) != null &&
            !isClearKeySupported()

    /**
     * 下载 + 解密 + 落盘缓存。
     *
     * @return 明文 fMP4 本地文件；任何前置条件不满足或失败返回 null（调用方保持原逻辑）
     */
    suspend fun prepare(
        url: String,
        headers: Map<String, String>,
        kid: String,
        key: ByteArray
    ): File? {
        val normalizedKid = CencDrmSessionProvider.normalizeKid(kid) ?: return null
        return decryptAndStore(url, "$url|$normalizedKid", headers, key)
    }

    /**
     * 无 kid 的下载解密（SD-02 第 3 级）：流式/默认路径失败时的兜底。
     *
     * 与 [prepare] 的差异只在缓存身份：无 kid 时用「url + key 指纹」区分，
     * 避免同集换 key 后命中旧明文（key 只以摘要参与命名，不落明文）。
     */
    suspend fun prepareWithoutKid(
        url: String,
        headers: Map<String, String>,
        key: ByteArray
    ): File? {
        if (key.size != 16) return null
        return decryptAndStore(url, cacheIdentityNoKid(url, key), headers, key)
    }

    /**
     * 无 kid 时的缓存身份：`url + key 指纹`。
     *
     * 必须随 key 变化（同集换 key 不能命中旧明文），但又不能把 key 明文写进文件名。
     */
    internal fun cacheIdentityNoKid(url: String, key: ByteArray): String =
        "$url|nokid|" + MD5Utils.md5Encode(HexUtil.encodeHexStr(key))

    private suspend fun decryptAndStore(
        url: String,
        cacheIdentity: String,
        headers: Map<String, String>,
        key: ByteArray
    ): File? = withContext(IO) {
        if (key.size != 16) return@withContext null
        val dir = File(appCtx.cacheDir, "cenc").apply { mkdirs() }
        val target = File(dir, MD5Utils.md5Encode("$CACHE_VERSION|$cacheIdentity") + ".mp4")
        if (target.isFile && target.length() > 0) {
            AppLog.put("CencFallback: 命中本地解密缓存, size=${target.length()}")
            return@withContext target
        }
        val bytes = download(url, headers) ?: return@withContext null
        var plainBytes: ByteArray? = null
        var sampleCount = 0
        var trackCount = 0
        var patchedBoxes = 0
        // 1) 分片 fMP4（moof）：CencFmp4Decryptor；2) 渐进式 MP4（moov+mdat）：CencProgressiveDecryptor
        val fragmented = kotlin.runCatching { CencFmp4Decryptor.decrypt(bytes, key) }.getOrNull()
        if (fragmented != null && fragmented.stats.sampleCount > 0) {
            plainBytes = fragmented.bytes
            sampleCount = fragmented.stats.sampleCount
            trackCount = fragmented.stats.trackCount
            patchedBoxes = fragmented.stats.patchedBoxes
        } else {
            val progressive = kotlin.runCatching { CencProgressiveDecryptor.decrypt(bytes, key) }.getOrNull()
            if (progressive != null && progressive.sampleCount > 0) {
                // 就地解密：bytes 即解密后字节
                plainBytes = bytes
                sampleCount = progressive.sampleCount
                trackCount = progressive.trackCount
                patchedBoxes = progressive.patchedBoxes
                AppLog.put("CencFallback: 渐进式 CENC 就地解密, tracks=${progressive.trackCount}, samples=${progressive.sampleCount}")
            }
        }
        if (plainBytes == null || sampleCount <= 0) {
            AppLog.putWarn("CencFallback: 未发现可解密样本（分片/渐进式均不匹配）")
            return@withContext null
        }
        val temp = File(dir, target.name + ".tmp")
        kotlin.runCatching {
            temp.writeBytes(plainBytes)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure {
            AppLog.put("CencFallback: 落盘失败 ${it.javaClass.simpleName}", it)
            temp.delete()
            return@withContext null
        }
        AppLog.put(
            "CencFallback: 本地解密完成, tracks=$trackCount, samples=$sampleCount, " +
                "patched=$patchedBoxes, size=${target.length()}"
        )
        target
    }

    /**
     * 下载进度分桶（纯函数，单测锁定）：按 25% 一档，0..3。
     *
     * 只在响应带 Content-Length 时用于日志打点，避免每 64KB 刷一行。
     */
    internal fun downloadProgressBucket(percent: Int): Int =
        (percent.coerceIn(0, 100) / 25).coerceAtMost(3)

    private suspend fun download(url: String, headers: Map<String, String>): ByteArray? {
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) ->
            // Host/Content-Length 等由 OkHttp 自管，避免非法 header
            if (name.equals("Host", true) || name.equals("Content-Length", true)) return@forEach
            kotlin.runCatching { builder.header(name, value) }
        }
        val response = kotlin.runCatching { okHttpClient.newCall(builder.build()).execute() }
            .getOrElse {
                AppLog.put("CencFallback: 下载请求失败 ${it.javaClass.simpleName}")
                return null
            }
        response.use { resp ->
            if (!resp.isSuccessful) {
                AppLog.putWarn("CencFallback: 下载失败 code=${resp.code}")
                return null
            }
            val body = resp.body ?: return null
            val declared = body.contentLength()
            if (declared > MAX_BYTES) {
                AppLog.putWarn("CencFallback: 媒体过大(${declared})，放弃软件解密")
                return null
            }
            val stream = body.byteStream()
            val output = java.io.ByteArrayOutputStream(if (declared > 0) declared.toInt() else 1 shl 20)
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastBucket = -1
            while (true) {
                // 用户在下载解密期间返回/切集 ⇒ 协程取消，这里按块检查并及时中止，避免继续吃流量
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BYTES) {
                    AppLog.putWarn("CencFallback: 媒体超限($total)，放弃软件解密")
                    return null
                }
                output.write(buffer, 0, read)
                if (declared > 0) {
                    val bucket = downloadProgressBucket((total * 100 / declared).toInt())
                    if (bucket != lastBucket) {
                        lastBucket = bucket
                        AppLog.put("CencFallback: 下载解密进度 ${bucket * 25}%")
                    }
                }
            }
            return output.toByteArray()
        }
    }
}

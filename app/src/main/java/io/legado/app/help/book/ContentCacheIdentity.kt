package io.legado.app.help.book

import io.legado.app.utils.MD5Utils
import java.io.File

/**
 * T1-42：内容缓存的「内容指纹」判定（纯 java.io ⇒ JVM 可单测）。
 *
 * 目录刷新后 `remapContentCache` 按 URL / 标题匹配重建缓存文件名；但在
 * 「url 与标题同时变化」时无法判定新旧章节是否同一内容 —— 错迁比不迁更糟
 * （用户看到的是错章节且很难察觉）。
 *
 * 因此本类只承担**安全的那一半**：
 * 1. 为已缓存章节记录内容 MD5（清单 `contentMd5`，旧清单缺字段 ⇒ null）；
 * 2. 迁移前校验「清单记录的指纹」与「待迁移文件的实际指纹」一致，不一致就拒绝迁移
 *    （说明该文件已被改坏/被替换，宁可重下）。
 *
 * 说明：「url + 标题同时变化」的自动匹配需要稳定的内容身份（见设计文档 E-01 / R-04），
 * 在拿到新章节内容之前无法安全判定，本期不做（已登记为残留）。
 */
object ContentCacheIdentity {

    /** 单章指纹只对小于该大小的文件计算，避免目录刷新时读数十 MB（卡顿）。 */
    const val MAX_FINGERPRINT_BYTES = 8L * 1024 * 1024

    /**
     * 是否允许迁移缓存文件。
     *
     * @param recordedMd5 清单里记录的内容指纹（旧清单没有该字段 ⇒ null）
     * @param fileMd5 待迁移文件的实际指纹（读失败/超限 ⇒ null）
     */
    fun shouldMigrate(recordedMd5: String?, fileMd5: String?): Boolean {
        // 旧清单无指纹：保持既有行为（按 url/标题匹配即迁移）
        if (recordedMd5.isNullOrBlank()) return true
        return fileMd5 != null && fileMd5 == recordedMd5
    }

    /** 计算文件内容 MD5；不存在/空文件/超限/读取失败一律返回 null（调用方按「无指纹」处理）。 */
    fun md5Of(file: File, maxBytes: Long = MAX_FINGERPRINT_BYTES): String? {
        if (!file.isFile || file.length() <= 0L || file.length() > maxBytes) return null
        return kotlin.runCatching {
            file.inputStream().use { MD5Utils.md5Encode(it) }
        }.getOrNull()
    }
}

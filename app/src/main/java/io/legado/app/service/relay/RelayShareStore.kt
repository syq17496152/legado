package io.legado.app.service.relay

import android.content.Context
import androidx.annotation.Keep
import com.google.gson.reflect.TypeToken
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString

/**
 * R28.5 中继分享本机记录（只存本机；不进入任何日志 / 诊断输出）。
 * `expiresAtMs = 0` 表示永久有效。
 */
@Keep
data class RelayShareRecord(
    val id: String = "",
    val shareUrl: String = "",
    val createdAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val permanent: Boolean = false,
    val allowProgress: Boolean = false,
)

/**
 * R28.5 中继分享清单本机持久化（单一读写入口；`RelayKernel` 断电吊销与「我的分享」页共用）。
 *
 * 纯函数（[recordFrom]/[addRecord]/[removeRecord]/[activeRecords]/[decode]/[encode]）可单测；
 * Android 侧仅读写私有偏好 [PreferKey.publicWebRelayShareList]，不写业务日志。
 */
object RelayShareStore {

    /** 本机保留上限（防偏好无限增长） */
    const val MAX_RECORDS = 50

    private val listType = object : TypeToken<List<RelayShareRecord>>() {}.type

    /** 创建成功回执 → 本机记录（`expiresAt` 为秒级时间戳，落库统一毫秒；永久分享记 0） */
    internal fun recordFrom(result: RelayShareResult, nowMs: Long): RelayShareRecord = RelayShareRecord(
        id = result.id,
        shareUrl = result.shareUrl,
        createdAtMs = nowMs,
        expiresAtMs = if (result.permanent) 0L else result.expiresAt * 1000L,
        permanent = result.permanent,
        allowProgress = result.allowProgress,
    )

    /** 新记录置顶、按 id 去重、截断到 [MAX_RECORDS] */
    fun addRecord(list: List<RelayShareRecord>, record: RelayShareRecord): List<RelayShareRecord> =
        (listOf(record) + list.filterNot { it.id == record.id }).take(MAX_RECORDS)

    fun removeRecord(list: List<RelayShareRecord>, id: String): List<RelayShareRecord> =
        list.filterNot { it.id == id }

    /** 仍有效的记录（永久 或 未过期） */
    fun activeRecords(list: List<RelayShareRecord>, nowMs: Long): List<RelayShareRecord> =
        list.filter { it.permanent || it.expiresAtMs > nowMs }

    fun decode(json: String?): List<RelayShareRecord> {
        if (json.isNullOrBlank()) return emptyList()
        return kotlin.runCatching { GSON.fromJson<List<RelayShareRecord>>(json, listType) }
            .getOrNull()
            ?.filter { it.id.isNotBlank() }
            ?: emptyList()
    }

    fun encode(list: List<RelayShareRecord>): String = GSON.toJson(list)

    fun list(context: Context): List<RelayShareRecord> =
        decode(context.getPrefString(PreferKey.publicWebRelayShareList, null))

    internal fun add(
        context: Context,
        result: RelayShareResult,
        nowMs: Long = System.currentTimeMillis(),
    ): List<RelayShareRecord> {
        val next = addRecord(list(context), recordFrom(result, nowMs))
        context.putPrefString(PreferKey.publicWebRelayShareList, encode(next))
        return next
    }

    fun remove(context: Context, id: String): List<RelayShareRecord> {
        val next = removeRecord(list(context), id)
        context.putPrefString(PreferKey.publicWebRelayShareList, encode(next))
        return next
    }

    /** 整体覆盖保存（批量吊销后写入剩余可吊销记录；空列表清空存储） */
    fun save(context: Context, list: List<RelayShareRecord>) {
        if (list.isEmpty()) {
            clear(context)
        } else {
            context.putPrefString(PreferKey.publicWebRelayShareList, encode(list))
        }
    }

    fun clear(context: Context) {
        context.putPrefString(PreferKey.publicWebRelayShareList, null)
    }
}

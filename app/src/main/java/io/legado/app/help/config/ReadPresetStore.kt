package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import splitties.init.appCtx
import java.io.File
import java.util.UUID

/**
 * R-05：阅读预设（样式 + 行为偏好的一次性快照）。
 *
 * 设计要点：
 * ① 样式部分直接复用 [ReadBookConfig.Config]（它已是"样式库"的完整快照模型，
 *    含排版/字体/背景/页眉页脚），避免逐字段映射造成新增字段漏存；
 * ② 行为偏好只收 [ReadPresetStore.prefSpecs] **显式白名单**内的键（白名单外的偏好永不写入，
 *    防止预设污染与阅读排版无关的全局设置）；
 * ③ 本文件不进备份白名单（Backup 按清单取文件）⇒ 预设是**本机**资产，
 *    避免把字体/背景绝对路径带进备份造成跨设备失效。
 */
@Keep
data class ReadPreset(
    var id: String = "",
    var name: String = "",
    var config: ReadBookConfig.Config = ReadBookConfig.Config(),
    /** 行为偏好快照：键 ∈ [ReadPresetStore.prefSpecs]，值统一按字符串编码（bool → "1"/"0"） */
    var prefs: Map<String, String> = emptyMap()
)

object ReadPresetStore {

    private const val FILE_NAME = "readPresets.json"

    enum class PrefType { BOOL, INT, STRING }

    data class PrefSpec(val key: String, val type: PrefType)

    /**
     * 预设携带的**行为偏好白名单**（排版权重之外的阅读行为）。
     *
     * 新增项必须同时满足：①键在 [PreferKey] 中存在；②有明确的读写通路（见 [applyPref]）。
     */
    val prefSpecs: List<PrefSpec> = listOf(
        PrefSpec(PreferKey.hideStatusBar, PrefType.BOOL),
        PrefSpec(PreferKey.hideNavigationBar, PrefType.BOOL),
        PrefSpec(PreferKey.readBodyToLh, PrefType.BOOL),
        PrefSpec(PreferKey.autoReadSpeed, PrefType.INT),
        PrefSpec(PreferKey.autoReadMode, PrefType.INT),
        PrefSpec(PreferKey.screenOrientation, PrefType.STRING)
    )

    private val presetFile: File
        get() = File(appCtx.filesDir, FILE_NAME)

    /** 读取全部预设；文件缺失返回空表，JSON 损坏则改名 `.bak` 后回落空表（不静默丢弃原文件）。 */
    @Synchronized
    fun getAll(): List<ReadPreset> {
        val file = presetFile
        val text = file.readTextAfterAtomicRecovery() ?: return emptyList()
        return decode(text) ?: run {
            runCatching { file.renameTo(File(appCtx.filesDir, "$FILE_NAME.bak")) }
            emptyList()
        }
    }

    /** 保存（同 id 覆盖，否则追加）。返回保存后的完整列表。 */
    @Synchronized
    fun save(preset: ReadPreset): List<ReadPreset> {
        val list = getAll().toMutableList()
        val target = if (preset.id.isBlank()) preset.copy(id = UUID.randomUUID().toString()) else preset
        val index = list.indexOfFirst { it.id == target.id }
        if (index >= 0) list[index] = target else list.add(target)
        write(list)
        return list
    }

    @Synchronized
    fun rename(id: String, newName: String): List<ReadPreset> {
        val list = getAll().toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0 && newName.isNotBlank()) {
            list[index] = list[index].copy(name = newName.trim())
            write(list)
        }
        return list
    }

    @Synchronized
    fun delete(id: String): List<ReadPreset> {
        val list = getAll().filterNot { it.id == id }
        write(list)
        return list
    }

    /** 采集"当前阅读状态"为预设快照。 */
    fun snapshotFromCurrent(name: String): ReadPreset = ReadPreset(
        name = name,
        config = ReadBookConfig.durConfig.copy(),
        prefs = prefSpecs.associate { spec -> spec.key to readPref(spec) }
    )

    /**
     * 应用预设：先恢复样式快照，再逐键写白名单偏好，最后一次性刷新阅读页。
     *
     * 刷新事件 `(0,1,2,5)` 与"样式库切换"同口径（系统栏 / 背景 / 样式 / 重排），
     * 保证状态栏隐藏、背景、行距等一次性全部生效。
     */
    fun apply(preset: ReadPreset) {
        ReadBookConfig.durConfig = preset.config.copy()
        preset.prefs.forEach { (key, value) ->
            prefSpecs.firstOrNull { it.key == key }?.let { applyPref(it, value) }
        }
        ReadBookConfig.save()
        postEvent(EventBus.UP_CONFIG, arrayListOf(0, 1, 2, 5))
    }

    // ---- 偏好读写（白名单内才有通路，白名单外的键不会进入这里） ----

    private fun readPref(spec: PrefSpec): String = when (spec.type) {
        PrefType.BOOL -> if (appCtx.getPrefBoolean(spec.key)) "1" else "0"
        PrefType.INT -> appCtx.getPrefInt(spec.key).toString()
        PrefType.STRING -> appCtx.getPrefString(spec.key).orEmpty()
    }

    private fun applyPref(spec: PrefSpec, value: String) {
        when (spec.key) {
            PreferKey.hideStatusBar -> {
                val v = value == "1"
                appCtx.putPrefBoolean(spec.key, v)
                ReadBookConfig.hideStatusBar = v
            }

            PreferKey.hideNavigationBar -> {
                val v = value == "1"
                appCtx.putPrefBoolean(spec.key, v)
                ReadBookConfig.hideNavigationBar = v
            }

            PreferKey.readBodyToLh -> {
                val v = value == "1"
                appCtx.putPrefBoolean(spec.key, v)
                ReadBookConfig.readBodyToLh = v
            }

            PreferKey.autoReadSpeed -> appCtx.putPrefInt(spec.key, value.toIntOrNull() ?: 46)
            PreferKey.autoReadMode -> appCtx.putPrefInt(spec.key, value.toIntOrNull() ?: 0)
            PreferKey.screenOrientation -> appCtx.putPrefString(spec.key, value)
            else -> Unit // 白名单外的键不会被采集，这里只是防御
        }
    }

    private fun write(list: List<ReadPreset>) {
        // 原子写：普通 writeText 半截会触发下方「损坏改名 .bak + 回落空表」，用户预设从 UI 消失。
        runCatching { presetFile.writeTextAtomically(encode(list)) }
    }

    internal fun encode(list: List<ReadPreset>): String = GSON.toJson(list)

    /** 解码失败返回 null（调用方据此判定"损坏"并改名 .bak）。 */
    internal fun decode(json: String): List<ReadPreset>? =
        kotlin.runCatching { GSON.fromJsonArray<ReadPreset>(json).getOrThrow() }.getOrNull()

    /** 当前偏好读取入口（供 UI 预览/测试使用）。 */
    fun currentPrefValue(key: String): String? {
        val spec = prefSpecs.firstOrNull { it.key == key } ?: return null
        return readPref(spec)
    }
}

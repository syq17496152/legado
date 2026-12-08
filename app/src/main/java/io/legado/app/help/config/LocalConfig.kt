package io.legado.app.help.config

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.legado.app.utils.getBoolean
import io.legado.app.utils.putBoolean
import io.legado.app.utils.putLong
import io.legado.app.utils.putString
import io.legado.app.utils.remove
import splitties.init.appCtx

@Suppress("ConstPropertyName")
object LocalConfig : SharedPreferences
by appCtx.getSharedPreferences("local", Context.MODE_PRIVATE) {

    private const val versionCodeKey = "appVersionCode"
    private const val versionNameKey = "appVersionName"

    /**
     * 本地密码,用来对需要备份的敏感信息加密,如 webdav 配置等
     */
    var password: String?
        get() = getString("password", null)
        set(value) {
            if (value != null) {
                putString("password", value)
            } else {
                remove("password")
            }
        }

    var lastBackup: Long
        get() = getLong("lastBackup", 0)
        set(value) {
            putLong("lastBackup", value)
        }

    var privacyPolicyOk: Boolean
        get() = getBoolean("privacyPolicyOk")
        set(value) {
            putBoolean("privacyPolicyOk", value)
        }

    val readHelpVersionIsLast: Boolean
        get() = isLastVersion(1, "readHelpVersion", "firstRead")

    val backupHelpVersionIsLast: Boolean
        get() = isLastVersion(1, "backupHelpVersion", "firstBackup")

    /** 阅读页菜单帮助是否已看过。
     *
     * ⚠️ 版本必须随**帮助内容更新**同步 +1：`isLastVersion` 只在版本变化时才重弹一次
     * ⇒ 不升版本的话，老用户（含"找不到阅读页模板入口"的那批）**永远不会再看到**新增的入口说明。
     * v2（2026-10-12）：新增「阅读页模板（主题）」章节（入口路径/适用范围/导入 ZIP/立即生效）。
     */
    val readMenuHelpVersionIsLast: Boolean
        get() = isLastVersion(2, "readMenuHelpVersion", "firstReadMenu")

    val bookSourcesHelpVersionIsLast: Boolean
        get() = isLastVersion(1, "bookSourceHelpVersion", "firstOpenBookSources")

    val webDavBookHelpVersionIsLast: Boolean
        get() = isLastVersion(1, "webDavBookHelpVersion", "firstOpenWebDavBook")

    val ruleHelpVersionIsLast: Boolean
        get() = isLastVersion(1, "ruleHelpVersion")

    // T0-17：内置数据迁移旗标改为「只读判定 + 导入成功后显式标记」。
    // 原 isLastVersion 读即写：进程在「旗标已写、导入未跑完」之间被杀 ⇒ 内置数据永久缺失且不再重试。
    val needUpHttpTTS: Boolean
        get() = versionOf("httpTtsVersion") < 6

    fun markHttpTtsDone() = markVersion("httpTtsVersion", 6)

    val needUpTxtTocRule: Boolean
        get() = versionOf("txtTocRuleVersion") < 4

    fun markTxtTocRuleDone() = markVersion("txtTocRuleVersion", 4)

    val needUpRssSources: Boolean
        get() = versionOf("rssSourceVersion") < 7

    fun markRssSourcesDone() = markVersion("rssSourceVersion", 7)

    val needUpDictRule: Boolean
        get() = versionOf("needUpDictRule") < 2

    fun markDictRuleDone() = markVersion("needUpDictRule", 2)

    /** E4/F-2：选角模板内置导入旗标（per-key 独立计数器，新键从 1 起语义） */
    val needUpTtsCastingTemplates: Boolean
        get() = versionOf("ttsCastingTemplatesVersion") < 1

    fun markTtsCastingTemplatesDone() = markVersion("ttsCastingTemplatesVersion", 1)

    /**
     * T1-15：历史订阅 `updateInterval=0`（默认值）的一次性归一化旗标。
     * 「0 = 仅手动」落地后，自动更新的老订阅若保持 0 会**永不再更新**，
     * 故启动时把 `autoUpdate && interval<=0` 的一次性写为 24h（无 schema 变更）。
     */
    val needNormalizeRuleSubInterval: Boolean
        get() = versionOf("ruleSubIntervalVersion") < 1

    fun markRuleSubIntervalNormalized() = markVersion("ruleSubIntervalVersion", 1)

    private fun versionOf(versionKey: String): Int = getInt(versionKey, 0)

    private fun markVersion(versionKey: String, version: Int) {
        edit { putInt(versionKey, version) }
    }

    /** F4/4.4：内置高亮规则版本旗标（高亮为 SP 存储无 Room 旗标链；新增内置规则时 bump 推送老用户） */
    val needUpHighlightRules: Boolean
        get() = !isLastVersion(1, "highlightRuleVersion")

    // builtin-replace-id-fix：替换净化内置规则旗标已删除——isLastVersion「读后即写回」语义存在
    // 评估与执行非原子的机会丢失窗口（实测踩坑），改为 DefaultData.upVersion 每次启动无旗标幂等同步。
    // 遗留 SP 键 replaceRuleVersion 不再读取，无需清理（Room 无关，仅 SP 冗余）。

    var versionCode
        get() = getLong(versionCodeKey, 0)
        set(value) {
            edit { putLong(versionCodeKey, value) }
        }

    /**
     * 上一版本名（unify-changelog-and-release）。
     *
     * 用于「更新版本后」弹窗按「上一版本 → 当前版本」区间展示更新说明。
     * 与 [versionCode] 同法持久化，在 `MainActivity.upVersion()` 中「先读旧值（= 上一版本）再写回当前值」；
     * 首轮升级（或从旧版本升级）该键为空 ⇒ 展示侧兜底仅取最新一天。
     */
    var appVersionName: String
        get() = getString(versionNameKey, "") ?: ""
        set(value) {
            edit { putString(versionNameKey, value) }
        }

    var lastCheckUpdate: Long
        get() = getLong("lastCheckUpdate", 0)
        set(value) {
            putLong("lastCheckUpdate", value)
        }

    val isFirstOpenApp: Boolean
        get() {
            val value = getBoolean("firstOpen", true)
            if (value) {
                edit { putBoolean("firstOpen", false) }
            }
            return value
        }

    @Suppress("SameParameterValue")
    private fun isLastVersion(
        lastVersion: Int,
        versionKey: String,
        firstOpenKey: String? = null
    ): Boolean {
        var version = getInt(versionKey, 0)
        if (version == 0 && firstOpenKey != null) {
            if (!getBoolean(firstOpenKey, true)) {
                version = 1
            }
        }
        if (version < lastVersion) {
            edit { putInt(versionKey, lastVersion) }
            return false
        }
        return true
    }

    var bookInfoDeleteAlert: Boolean
        get() = getBoolean("bookInfoDeleteAlert", true)
        set(value) {
            putBoolean("bookInfoDeleteAlert", value)
        }

    var deleteBookOriginal: Boolean
        get() = getBoolean("deleteBookOriginal")
        set(value) {
            putBoolean("deleteBookOriginal", value)
        }

    var appCrash: Boolean
        get() = getBoolean("appCrash")
        set(value) {
            putBoolean("appCrash", value)
        }

    /**
     * RssFree 自由布局诊断日志全量开关（compose-shell-binding-fix，默认关）。
     * 默认下 [RssFreeGridLayoutManager] 常规逐帧状态走 2000ms 窗口节流；
     * 专项排查自由布局时打开恢复全量。
     * ⚠️ 该开关供 LayoutManager 布局路径消费，读取方必须实例级缓存，
     * 禁止每帧调用 getter（底层 CacheManager 为 runBlocking(IO)）。
     */
    var rssFreeFullLog: Boolean
        get() = getBoolean("rssFreeFullLog")
        set(value) {
            putBoolean("rssFreeFullLog", value)
        }

}

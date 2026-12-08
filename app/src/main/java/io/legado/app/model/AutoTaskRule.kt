package io.legado.app.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName
import java.util.UUID

/**
 * F-P1-1 自动任务规则实体
 * 借鉴自阅读T (skybbk1001/legadoT)
 *
 * 每个 AutoTaskRule 定义一个定时任务：cron 调度 + JS 脚本执行 + 结果协议处理。
 */
@Entity(tableName = "auto_task_rules")
data class AutoTaskRule(
    @PrimaryKey
    @SerializedName("id")
    var id: String = UUID.randomUUID().toString(),
    @SerializedName("name")
    var name: String = "",
    @SerializedName("enable")
    var enable: Boolean = true,
    @SerializedName("cron")
    var cron: String? = AutoTask.DEFAULT_CRON,
    @SerializedName("loginUrl")
    var loginUrl: String? = null,
    @SerializedName("loginUi")
    var loginUi: String? = null,
    @SerializedName("loginCheckJs")
    var loginCheckJs: String? = null,
    @SerializedName("comment")
    var comment: String? = null,
    @SerializedName("script")
    var script: String = "",
    @SerializedName("header")
    var header: String? = null,
    @SerializedName("jsLib")
    var jsLib: String? = null,
    @SerializedName("concurrentRate")
    var concurrentRate: String? = null,
    @SerializedName("enabledCookieJar")
    var enabledCookieJar: Boolean = true,
    @SerializedName("lastRunAt")
    var lastRunAt: Long = 0L,
    @SerializedName("lastResult")
    var lastResult: String? = null,
    @SerializedName("lastError")
    var lastError: String? = null,
    @SerializedName("lastLog")
    var lastLog: String? = null,
    /**
     * W2-3.1（R-FORK-04）：任务级续跑断点（脚本自定义的不透明字符串）。
     *
     * 协议：脚本通过 `__taskCheckpoint` 读到上次保存的断点，返回
     * `{"checkpoint": "..."}` 保存；返回空串/`null` 表示清除；返回结果**不含**该键则保持原值。
     * 为空（老规则 / 从未返回）时脚本拿不到该全局变量，行为与改造前逐字符一致。
     */
    @SerializedName("checkpoint")
    var checkpoint: String? = null
)

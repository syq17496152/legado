package io.legado.app.data.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * W4-5.8（R-NS-07）AI 提案反馈闭环。
 *
 * 只记「用户对某个 AI 提案的处置」（accept / reject）+ 原因：
 * - 否决后同类提案在 `AiFeedbackPolicy.PROTECT_DAYS` 保护期内**不再打扰**；
 * - 记录可导出 CSV 供模型侧分析（不落原文/密钥，只有类型、标识与原因）。
 *
 * [bookUrl] 用于「同书同类」判定（设计口径），空串表示全局反馈（不限书）。
 */
@Entity(
    tableName = "ai_feedback",
    indices = [
        Index(value = ["bookUrl", "targetType", "createdAt"]),
        Index(value = ["createdAt"])
    ]
)
data class AiFeedback(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(defaultValue = "")
    val targetType: String = "",
    @ColumnInfo(defaultValue = "")
    val targetId: String = "",
    @ColumnInfo(defaultValue = "accept")
    val action: String = ACTION_ACCEPT,
    @ColumnInfo(defaultValue = "")
    val reason: String = "",
    @ColumnInfo(defaultValue = "")
    val bookUrl: String = "",
    @ColumnInfo(defaultValue = "0")
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        /** 用户接受提案 */
        const val ACTION_ACCEPT = "accept"

        /** 用户否决提案（触发保护期） */
        const val ACTION_REJECT = "reject"
    }
}

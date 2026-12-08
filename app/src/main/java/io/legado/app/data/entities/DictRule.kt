package io.legado.app.data.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import kotlinx.coroutines.currentCoroutineContext

/**
 * 字典规则
 */
@Entity(tableName = "dictRules")
data class DictRule(
    @PrimaryKey
    var name: String = "",
    var urlRule: String = "",
    var showRule: String = "",
    @ColumnInfo(defaultValue = "1")
    var enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0")
    var sortNumber: Int = 0
) {

    override fun hashCode(): Int {
        return name.hashCode()
    }

    override fun equals(other: Any?): Boolean {
        if (other is DictRule) {
            return name == other.name
        }
        return false
    }

    /**
     * 搜索字典
     */
    suspend fun search(word: String): String {
        val analyzeUrl = AnalyzeUrl(urlRule, key = word, coroutineContext = currentCoroutineContext())
        val body = analyzeUrl.getStrResponseAwait().body
        if (showRule.isBlank()) {
            // 空响应（204 / 空体 / 已被读取）时 body 为 null，此处直接返回页面原文。
            // 不得用 `!!` 强解：字典查词（DictViewModel）与 MCP `dict_lookup` 会因此抛 NPE，
            // 而不是返回「无内容」这一正常结果。
            return body.orEmpty()
        }
        val analyzeRule = AnalyzeRule().setCoroutineContext(currentCoroutineContext())
        analyzeRule.setRuleName(name)
        return analyzeRule.getString(showRule, mContent = body)
    }

    suspend fun buttonClick(name: String, click: String) {
        val analyzeRule = AnalyzeRule().setCoroutineContext(currentCoroutineContext())
        analyzeRule.setRuleName(this.name)
        analyzeRule.evalJS(click , name)
    }

}
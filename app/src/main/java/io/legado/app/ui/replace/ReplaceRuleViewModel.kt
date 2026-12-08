package io.legado.app.ui.replace

import android.app.Application
import android.text.TextUtils
import io.legado.app.base.BaseViewModel
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.service.kernel.ReplaceRuleKernel
import io.legado.app.utils.splitNotBlank

/**
 * 替换规则数据修改
 * 修改数据要copy,直接修改会导致界面不刷新
 */
class ReplaceRuleViewModel(application: Application) : BaseViewModel(application) {

    fun update(vararg rule: ReplaceRule) {
        execute {
            ReplaceRuleKernel.updateRules(rule.toList())
        }
    }

    fun delete(rule: ReplaceRule) {
        execute {
            // B7 回收站：删除前回收（开关关时 recycle 内部直接 return，不影响原行为）
            kotlin.runCatching { SourceRecycleBinHelp.recycleReplaceRules(listOf(rule)) }
            ReplaceRuleKernel.deleteRules(listOf(rule))
        }
    }

    /** 显式移入回收站：强制入库（忽略开关）后从原表删除。 */
    fun moveToRecycleBin(rule: ReplaceRule) {
        execute {
            kotlin.runCatching { SourceRecycleBinHelp.recycleReplaceRules(listOf(rule), force = true) }
            ReplaceRuleKernel.deleteRules(listOf(rule))
        }
    }

    /** 批量显式移入回收站。 */
    fun moveToRecycleBin(rules: List<ReplaceRule>) {
        if (rules.isEmpty()) return
        execute {
            kotlin.runCatching { SourceRecycleBinHelp.recycleReplaceRules(rules, force = true) }
            ReplaceRuleKernel.deleteRules(rules)
        }
    }

    fun toTop(rule: ReplaceRule) {
        execute {
            rule.order = ReplaceRuleKernel.minOrder() - 1
            ReplaceRuleKernel.updateRules(listOf(rule))
        }
    }

    fun topSelect(rules: List<ReplaceRule>) {
        execute {
            var minOrder = ReplaceRuleKernel.minOrder() - rules.size
            rules.forEach {
                it.order = ++minOrder
            }
            ReplaceRuleKernel.updateRules(rules)
        }
    }

    fun toBottom(rule: ReplaceRule) {
        execute {
            rule.order = ReplaceRuleKernel.maxOrder() + 1
            ReplaceRuleKernel.updateRules(listOf(rule))
        }
    }

    fun bottomSelect(rules: List<ReplaceRule>) {
        execute {
            var maxOrder = ReplaceRuleKernel.maxOrder()
            rules.forEach {
                it.order = maxOrder++
            }
            ReplaceRuleKernel.updateRules(rules)
        }
    }

    fun upOrder(rules: List<ReplaceRule>) {
        if (rules.isEmpty()) return
        val normalized = rules.mapIndexed { index, rule ->
            rule.copy(order = index + 1)
        }
        execute {
            ReplaceRuleKernel.updateRules(normalized)
        }
    }

    fun enableSelection(rules: List<ReplaceRule>) {
        execute {
            val array = Array(rules.size) {
                rules[it].copy(isEnabled = true)
            }
            ReplaceRuleKernel.updateRules(array.toList())
        }
    }

    fun disableSelection(rules: List<ReplaceRule>) {
        execute {
            val array = Array(rules.size) {
                rules[it].copy(isEnabled = false)
            }
            ReplaceRuleKernel.updateRules(array.toList())
        }
    }

    fun delSelection(rules: List<ReplaceRule>) {
        execute {
            // B7 回收站：删除前回收（开关关时 recycle 内部直接 return，不影响原行为）
            kotlin.runCatching { SourceRecycleBinHelp.recycleReplaceRules(rules) }
            ReplaceRuleKernel.deleteRules(rules)
        }
    }

    fun addGroup(group: String) {
        execute {
            val sources = ReplaceRuleKernel.noGroupRules()
            sources.forEach { source ->
                source.group = group
            }
            ReplaceRuleKernel.updateRules(sources)
        }
    }

    fun upGroup(oldGroup: String, newGroup: String?) {
        execute {
            val sources = ReplaceRuleKernel.rulesByGroup(oldGroup)
            sources.forEach { source ->
                source.group?.splitNotBlank(",")?.toHashSet()?.let {
                    it.remove(oldGroup)
                    if (!newGroup.isNullOrEmpty())
                        it.add(newGroup)
                    source.group = TextUtils.join(",", it)
                }
            }
            ReplaceRuleKernel.updateRules(sources)
        }
    }

    fun delGroup(group: String) {
        execute {
            execute {
                val sources = ReplaceRuleKernel.rulesByGroup(group)
                sources.forEach { source ->
                    source.group?.splitNotBlank(",")?.toHashSet()?.let {
                        it.remove(group)
                        source.group = TextUtils.join(",", it)
                    }
                }
                ReplaceRuleKernel.updateRules(sources)
            }
        }
    }
}

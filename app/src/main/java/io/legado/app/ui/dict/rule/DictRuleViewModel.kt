package io.legado.app.ui.dict.rule

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.DictRule
import io.legado.app.help.DefaultData
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.service.kernel.RuleKernel
import io.legado.app.utils.toastOnUi

class DictRuleViewModel(application: Application) : BaseViewModel(application) {


    fun update(vararg dictRule: DictRule) {
        execute {
            RuleKernel.updateDictRules(dictRule.toList())
        }.onError {
            val msg = "更新字典规则出错\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    fun delete(vararg dictRule: DictRule) {
        execute {
            // B7 回收站：删除前回收（开关关时 recycle 内部直接 return，不影响原行为）
            kotlin.runCatching { SourceRecycleBinHelp.recycleDictRules(dictRule.toList()) }
            RuleKernel.deleteDictRules(dictRule.toList())
        }.onError {
            val msg = "删除字典规则出错\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    /** 显式移入回收站：强制入库（忽略开关）后从原表删除。 */
    fun moveToRecycleBin(vararg dictRule: DictRule) {
        execute {
            kotlin.runCatching { SourceRecycleBinHelp.recycleDictRules(dictRule.toList(), force = true) }
            RuleKernel.deleteDictRules(dictRule.toList())
        }.onError {
            val msg = "移入回收站出错\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    fun enableSelection(vararg dictRule: DictRule) {
        execute {
            val array = dictRule.map { it.copy(enabled = true) }.toTypedArray()
            RuleKernel.insertDictRules(array.toList())
        }
    }

    fun disableSelection(vararg dictRule: DictRule) {
        execute {
            val array = dictRule.map { it.copy(enabled = false) }.toTypedArray()
            RuleKernel.insertDictRules(array.toList())
        }
    }

    fun importDefault() {
        execute {
            DefaultData.importDefaultDictRules()
        }
    }

}
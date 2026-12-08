package io.legado.app.ui.source.recycle

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.SourceRecycleBin
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.utils.toastOnUi

class RecycleBinViewModel(application: Application) : BaseViewModel(application) {

    fun restore(item: SourceRecycleBin, overwrite: Boolean) {
        execute {
            SourceRecycleBinHelp.restore(item, overwrite)
        }.onError {
            val msg = "恢复规则失败\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }.onSuccess {
            context.toastOnUi("已恢复")
        }
    }

    /** 还原冲突三态（覆盖/跳过/保留两者）。 */
    fun restore(item: SourceRecycleBin, mode: SourceRecycleBinHelp.RestoreMode) {
        execute {
            SourceRecycleBinHelp.restore(item, mode)
        }.onError {
            val msg = "恢复规则失败\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    fun delete(vararg items: SourceRecycleBin) {
        execute {
            SourceRecycleBinHelp.deleteItems(*items)
        }.onError {
            val msg = "删除回收项失败\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    fun empty() {
        execute {
            SourceRecycleBinHelp.clearAll()
        }.onError {
            val msg = "清空回收站失败\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    /** 清空某一分类（真正删除）；返回删除条数用于提示。 */
    fun emptyByType(type: String) {
        execute {
            SourceRecycleBinHelp.clearByType(type)
        }.onError {
            val msg = "清空该分类失败\n${it.localizedMessage}"
            AppLog.put(msg, it)
            context.toastOnUi(msg)
        }
    }

    fun hasConflict(item: SourceRecycleBin): io.legado.app.help.coroutine.Coroutine<Boolean> {
        return execute {
            SourceRecycleBinHelp.hasConflict(item)
        }
    }
}

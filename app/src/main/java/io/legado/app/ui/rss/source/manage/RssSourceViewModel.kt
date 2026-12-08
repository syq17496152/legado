package io.legado.app.ui.rss.source.manage

import android.app.Application
import android.text.TextUtils
import io.legado.app.base.BaseViewModel
import io.legado.app.data.entities.RssSource
import io.legado.app.help.DefaultData
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import java.io.File
import java.util.Date
import java.util.Locale

/**
 * 订阅源管理数据修改
 * 修改数据要copy,直接修改会导致界面不刷新
 */
class RssSourceViewModel(application: Application) : BaseViewModel(application) {

    fun topSource(vararg sources: RssSource) {
        execute {
            sources.sortBy { it.customOrder }
            val minOrder = RssSourceKernel.minOrder() - 1
            val array = Array(sources.size) {
                sources[it].copy(customOrder = minOrder - it)
            }
            RssSourceKernel.updateSources(array.toList())
        }
    }

    fun bottomSource(vararg sources: RssSource) {
        execute {
            sources.sortBy { it.customOrder }
            val maxOrder = RssSourceKernel.maxOrder() + 1
            val array = Array(sources.size) {
                sources[it].copy(customOrder = maxOrder + it)
            }
            RssSourceKernel.updateSources(array.toList())
        }
    }

    fun del(vararg rssSource: RssSource) {
        execute {
            RssSourceKernel.deleteSources(rssSource.toList())
        }
    }

    /** 显式/批量移入回收站（最终从原表删除，原列表/搜索立即不可见）。 */
    fun moveToRecycleBin(sources: List<RssSource>) {
        execute {
            io.legado.app.help.source.SourceHelp.moveRssSourcesToRecycleBin(sources)
        }
    }

    fun update(vararg rssSource: RssSource) {
        execute { RssSourceKernel.updateSources(rssSource.toList()) }
    }

    fun upOrder() {
        execute { RssSourceKernel.renumberOrders() }
    }

    fun upOrder(sources: List<RssSource>) {
        if (sources.isEmpty()) return
        execute {
            RssSourceKernel.upOrderSources(sources)
        }
    }

    fun enableSelection(sources: List<RssSource>) {
        execute {
            RssSourceKernel.updateSources(sources.map { it.copy(enabled = true) })
        }
    }

    fun disableSelection(sources: List<RssSource>) {
        execute {
            RssSourceKernel.updateSources(sources.map { it.copy(enabled = false) })
        }
    }

    fun saveToFile(sources: List<RssSource>, success: (file: File, name: String) -> Unit) {
        execute {
            val name = if (sources.size == 1) {
                "rssSource_${sources.first().sourceName.normalizeFileName()}.json"
            } else {
                val timestamp = java.text.SimpleDateFormat("yyyyMMddHHmm", Locale.getDefault()).format(Date())
                "rssSource_$timestamp.json"
            }
            val path = "${context.filesDir}/shareRssSource.json"
            FileUtils.delete(path)
            val file = FileUtils.createFileWithReplace(path)
            file.writeText(GSON.toJson(sources))
            Pair(file, name)
        }.onSuccess {
            success.invoke(it.first, it.second)
        }.onError {
            context.toastOnUi(it.stackTraceStr)
        }
    }

    fun selectionAddToGroups(sources: List<RssSource>, groups: String) {
        execute {
            RssSourceKernel.updateSources(sources.map { it.copy().addGroup(groups) })
        }
    }

    fun selectionRemoveFromGroups(sources: List<RssSource>, groups: String) {
        execute {
            RssSourceKernel.updateSources(sources.map { it.copy().removeGroup(groups) })
        }
    }

    fun addGroup(group: String) {
        execute {
            val sources = RssSourceKernel.noGroupSources()
            sources.forEach { source -> source.sourceGroup = group }
            RssSourceKernel.updateSources(sources)
        }
    }

    fun upGroup(oldGroup: String, newGroup: String?) {
        execute {
            val sources = RssSourceKernel.sourcesByGroup(oldGroup)
            sources.forEach { source ->
                source.sourceGroup?.splitNotBlank(",")?.toHashSet()?.let {
                    it.remove(oldGroup)
                    if (!newGroup.isNullOrEmpty())
                        it.add(newGroup)
                    source.sourceGroup = TextUtils.join(",", it)
                }
            }
            RssSourceKernel.updateSources(sources)
        }
    }

    fun delGroup(group: String) {
        execute {
            val sources = RssSourceKernel.sourcesByGroup(group)
            sources.forEach { source ->
                source.sourceGroup?.splitNotBlank(",")?.toHashSet()?.let {
                    it.remove(group)
                    source.sourceGroup = TextUtils.join(",", it)
                }
            }
            RssSourceKernel.updateSources(sources)
        }
    }

    fun importDefault() {
        execute {
            DefaultData.importDefaultRssSources()
        }
    }

    fun disable(rssSource: RssSource) {
        execute {
            rssSource.enabled = false
            RssSourceKernel.updateSources(listOf(rssSource))
        }
    }

}

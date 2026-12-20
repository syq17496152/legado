package io.legado.app.ui.book.storage

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.service.kernel.StorageKernel
import io.legado.app.ui.book.cache.CacheManageViewModel
import io.legado.app.ui.book.cache.CacheStorageDetail

/**
 * precise-manage: 存储管理页 ViewModel（委托 CacheManageViewModel → StorageKernel 单源）。
 */
class StorageManageViewModel(application: Application) : BaseViewModel(application) {

    private val cacheManageViewModel by lazy { CacheManageViewModel(application) }

    fun buildStorageBreakdown(): Coroutine<List<CacheStorageDetail>> {
        return cacheManageViewModel.buildStorageBreakdown()
    }

    fun planClear(regenerableOnly: Boolean = true): Coroutine<StorageKernel.CleanPlan> {
        return cacheManageViewModel.planClear(regenerableOnly)
    }

    fun clearCategory(categoryId: String): Coroutine<StorageKernel.ClearResult> {
        return cacheManageViewModel.clearCategory(categoryId)
    }

    fun clearRegenerable(): Coroutine<StorageKernel.ClearResult> {
        return cacheManageViewModel.clearRegenerable()
    }

    fun deleteStorageTarget(detail: CacheStorageDetail): Coroutine<Boolean> {
        return cacheManageViewModel.deleteStorageTarget(detail)
    }
}

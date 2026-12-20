package io.legado.app.ui.config

import android.os.Bundle
import androidx.viewbinding.ViewBinding
import io.legado.app.base.BaseActivity
import io.legado.app.base.composeShell
import io.legado.app.utils.startActivity

/**
 * R48：旧「文件夹封面」管理页已收口到统一「封面」页（[CoverCollectionManageActivity] 的文件夹封面 Tab）。
 * 保留类名与 Manifest 注册以兼容旧深链/快捷方式，启动后立即重定向并结束自身。
 */
class FolderCoverManageActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        startActivity<CoverCollectionManageActivity> {
            putExtra(CoverCollectionManageActivity.EXTRA_COVER_TAB, CoverCollectionManageActivity.COVER_TAB_FOLDER)
        }
        finish()
    }
}

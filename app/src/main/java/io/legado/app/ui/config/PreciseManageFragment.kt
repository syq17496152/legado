package io.legado.app.ui.config

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import io.legado.app.R
import io.legado.app.help.DebugFloatBallManager
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.cache.CacheManageActivity
import io.legado.app.ui.book.storage.StorageManageActivity
import io.legado.app.ui.debug.DebugToolsActivity
import io.legado.app.ui.download.DownloadManageActivity
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.ui.log.LogActivity
import io.legado.app.ui.source.recycle.RecycleBinActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.urlrecord.UrlRecordActivity
import io.legado.app.utils.startActivity

/**
 * 精准管理聚合入口：数据管理（网址记录/存储管理/缓存管理/下载管理/文件管理）+
 * 日志与诊断（日志管理 + AD-12 迁入的调试日志悬浮球/规则回收站/调试工具）。
 * 内容区 Compose 化（[PreciseManageScreen]），顶栏由 ConfigActivity 提供。
 *
 * AD-12 / 6.2：调试三项从「其它设置」迁入此处，全局搜索不再命中旧 XML 空项（同步删 XML 死命中）。
 */
class PreciseManageFragment : Fragment() {

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setContent {
                LegadoTheme {
                    // 悬浮球开关状态（初值读 AppConfig computed getter，切换时回写并刷新）
                    val debugBall = remember { mutableStateOf(AppConfig.debugLogFloatingBall) }
                    PreciseManageScreen(
                        onUrlRecordClick = { startActivity<UrlRecordActivity>() },
                        onStorageManageClick = { startActivity<StorageManageActivity>() },
                        onCacheManageClick = { startActivity<CacheManageActivity>() },
                        onDownloadManageClick = { startActivity<DownloadManageActivity>() },
                        onFileManageClick = { startActivity<FileManageActivity>() },
                        onLogManageClick = { startActivity<LogActivity>() },
                        debugBallChecked = debugBall.value,
                        onDebugBallCheckedChange = { enabled ->
                            AppConfig.debugLogFloatingBall = enabled
                            debugBall.value = enabled
                            // 与 OtherConfigFragment 原副作用同口径：开→挂载，关→隐藏
                            if (enabled) {
                                DebugFloatBallManager.onActivityResumed(requireActivity())
                            } else {
                                DebugFloatBallManager.updateState(false)
                            }
                        },
                        onRecycleBinClick = { startActivity<RecycleBinActivity>() },
                        onDebugToolsClick = { startActivity<DebugToolsActivity>() }
                    )
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.precise_manage)
    }
}

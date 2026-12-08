package io.legado.app.ui.rss.source.manage

import android.view.View
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.activityViewModels
import io.legado.app.R
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.ComposeGroupManageDialogContent
import io.legado.app.ui.widget.compose.AppDialogSize
import kotlinx.coroutines.flow.conflate

class GroupManageDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Management
    override val dialogWindowAnimations: Int = R.style.AnimDialogFade
    override val dialogHeight: Int = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
    private val viewModel: RssSourceViewModel by activityViewModels()

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: android.view.ViewGroup?,
        savedInstanceState: android.os.Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // G-37（K1/AD-01）：宿主内容根须为 LegadoTheme（否则主题包/夜间下回落 M3 默认色板/字号）
                LegadoTheme {
                    val groups by RssSourceKernel.flowGroups()
                        .conflate()
                        .collectAsState(initial = emptyList())
                    ComposeGroupManageDialogContent(
                        groups = groups,
                        onAddGroup = viewModel::addGroup,
                        onRenameGroup = { old, new -> viewModel.upGroup(old, new) },
                        onDeleteGroup = viewModel::delGroup,
                        onDismiss = { dismissAllowingStateLoss() }
                    )
                }
            }
        }
    }
}

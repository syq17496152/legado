package io.legado.app.ui.feature.tvchannel

import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.GlassTopAppBar

/**
 * 手机端「TV 频道管理」入口（Phase 4.2；Feature-first：ui/feature/tvchannel）。
 *
 * 页面主体由 [TvChannelScreen] 渲染，状态在 [TvChannelViewModel]；
 * 本类只负责 Compose 壳与生命周期触发加载。
 */
class TvChannelActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }
    private val viewModel: TvChannelViewModel by viewModels()

    override fun onActivityCreated(savedInstanceState: android.os.Bundle?) {
        binding.root.attachComposeContent { TvChannelContent() }
        viewModel.load()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun TvChannelContent() {
        Column(modifier = Modifier.fillMaxSize()) {
            LegadoTheme {
                GlassTopAppBar(
                    title = getString(R.string.tv_channel_manage),
                    navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                    onNavClick = { finish() }
                )
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                TvChannelScreen(viewModel)
            }
        }
    }
}

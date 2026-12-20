package io.legado.app.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.service.kernel.LongTask
import io.legado.app.service.kernel.LongTaskKernel
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette

/**
 * R21.9：统一长任务进度弹层（>3s 才出现，后台任务由各自服务通知兜底）。
 *
 * 数据源是 [LongTaskKernel]（唯一进度模型，禁止第二套）：备份/恢复/缓存/导入都只往里写，
 * 本弹层只读。三态：
 * - 可取消：右下「取消」→ `requestCancel(id)`，任务侧自行退出；
 * - 不可取消（如恢复）：不显示取消，改显示 `restore_do_not_exit`「请勿退出」；
 * - 任务消失：自动 `dismissAllowingStateLoss()`（不靠调用方记得关）。
 *
 * 为什么 >3s 才显示：秒级任务弹一下再消失比不弹更烦；阈值取 [SHOW_DELAY_MS]。
 */
class LongTaskDialog : ComposeDialogFragment() {

    /** 只观察指定 title 的任务（null = 任意任务，用于单任务页面）。Compose 状态：show() 可切换目标。 */
    private var taskTitle by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 任务进行中不允许返回键/点外部关闭：关闭会让用户误以为任务被取消
        isCancelable = false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // 在 composition 内读（state），show() 切换任务时能重组
                val titleFilter = taskTitle
                val tasks by LongTaskKernel.tasks.collectAsStateWithLifecycle()
                val task: LongTask? = remember(tasks, titleFilter) {
                    tasks.values.firstOrNull {
                        titleFilter == null || it.key == titleFilter || it.title == titleFilter
                    }
                }
                // 任务结束（或被别的入口 finish）→ 自动关闭
                LaunchedEffect(task == null) {
                    if (task == null) dismissAllowingStateLoss()
                }
                val current = task ?: return@setContent
                // >3s 才显示：秒级任务不该闪一个框。按任务真实开始时间计算剩余等待，
                // 已进行超过阈值的任务（如弹层晚于任务打开）立即显示，不再白等 3 秒。
                val remainMs = remember(current.id) {
                    if (current.startedAtMs <= 0L) 0L
                    else (SHOW_DELAY_MS - (System.currentTimeMillis() - current.startedAtMs)).coerceAtLeast(0L)
                }
                var visible by remember(current.id) { mutableStateOf(remainMs <= 0L) }
                LaunchedEffect(current.id) {
                    if (remainMs > 0L) {
                        kotlinx.coroutines.delay(remainMs)
                        visible = true
                    }
                }
                if (!visible) return@setContent

                val style = rememberAppDialogStyle()
                val palette = style.toMiuixPalette()
                AppDialogFrame(
                    title = current.title.ifBlank { stringResource(R.string.loading) },
                    message = current.stage,
                    content = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (current.indeterminate || current.fraction <= 0f) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(
                                    progress = { current.fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "${(current.fraction * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText
                                )
                            }
                            if (!current.cancellable) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.restore_do_not_exit),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText
                                )
                            }
                        }
                    },
                    actions = {
                        if (current.cancellable) {
                            LegadoMiuixActionButton(
                                text = stringResource(R.string.cancel),
                                palette = palette,
                                onClick = { LongTaskKernel.requestCancel(current.id) },
                                cornerRadius = style.actionRadius
                            )
                        }
                    }
                )
            }
        }
    }

    companion object {
        /** 弹层出现阈值：任务持续超过该时长才展示。 */
        const val SHOW_DELAY_MS = 3_000L

        /**
         * 显示弹层（同一 tag 幂等，重复调用不会叠两个）。
         *
         * 若已有弹层且目标不同（例如先观察备份、再要观察导入），切换观察目标而不新建，
         * 避免新任务因「已有弹层」被直接 return 掉而永不显示。
         *
         * @param taskTitle 只观察该 title 的任务；null = 任意任务
         */
        fun show(manager: FragmentManager, taskTitle: String? = null) {
            val tag = "LongTaskDialog"
            val existing = manager.findFragmentByTag(tag) as? LongTaskDialog
            if (existing != null) {
                if (existing.taskTitle != taskTitle) existing.taskTitle = taskTitle
                return
            }
            LongTaskDialog().apply {
                this.taskTitle = taskTitle
            }.show(manager, tag)
        }
    }
}

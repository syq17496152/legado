package io.legado.app.ui.about

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.AppDialogTextField
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette

/**
 * 阅读目标编辑弹框（ComposeDialogFragment + AppDialogFrame 主题化）。
 *
 * 迁移自旧 `AlertDialog.Builder + EditText/Button` 形式，字段与保存口径保持一致：
 * 用户名、头像 URI/路径（支持选图后裁剪回填）、每日目标分钟（非法/<=0 回退 120）。
 */
class ReadRecordGoalDialog : ComposeDialogFragment() {

    override val dialogSize: AppDialogSize = AppDialogSize.Confirm

    private var initialConfig: ReadRecordGoalConfig = ReadRecordGoalConfig()
    private var onPickAvatarRequest: (((String) -> Unit) -> Unit)? = null
    private var onSave: ((ReadRecordGoalConfig) -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LaunchedEffect(onSave == null) {
                    if (onSave == null) {
                        dismissAllowingStateLoss()
                    }
                }
                LegadoTheme {
                    ReadRecordGoalDialogContent(
                        initial = initialConfig,
                        onPickAvatarRequest = onPickAvatarRequest,
                        onCancel = { dismissAllowingStateLoss() },
                        onSave = { config ->
                            onSave?.invoke(config)
                            dismissAllowingStateLoss()
                        }
                    )
                }
            }
        }
    }

    companion object {
        fun create(
            initial: ReadRecordGoalConfig,
            onPickAvatarRequest: (((String) -> Unit) -> Unit)? = null,
            onSave: (ReadRecordGoalConfig) -> Unit
        ): ReadRecordGoalDialog {
            return ReadRecordGoalDialog().apply {
                this.initialConfig = initial
                this.onPickAvatarRequest = onPickAvatarRequest
                this.onSave = onSave
            }
        }
    }
}

@Composable
private fun ReadRecordGoalDialogContent(
    initial: ReadRecordGoalConfig,
    onPickAvatarRequest: (((String) -> Unit) -> Unit)?,
    onCancel: () -> Unit,
    onSave: (ReadRecordGoalConfig) -> Unit
) {
    val dialogStyle = rememberAppDialogStyle()
    val palette = dialogStyle.toMiuixPalette()
    var userName by remember { mutableStateOf(initial.userName.orEmpty()) }
    var avatar by remember { mutableStateOf(initial.avatar.orEmpty()) }
    var goalMinutes by remember { mutableStateOf(initial.dailyGoalMinutes.toString()) }

    AppDialogFrame(
        title = stringResource(R.string.read_record_goal_card),
        scrollContent = true,
        content = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppDialogTextField(
                    value = userName,
                    onValueChange = { userName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.read_record_goal_user_name)
                )
                AppDialogTextField(
                    value = avatar,
                    onValueChange = { avatar = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.read_record_goal_avatar),
                    maxLines = 2
                )
                if (onPickAvatarRequest != null) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        LegadoMiuixActionButton(
                            text = stringResource(R.string.read_record_goal_avatar_pick),
                            palette = palette,
                            onClick = {
                                onPickAvatarRequest.invoke { path -> avatar = path }
                            }
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.read_record_goal_avatar_hint),
                    color = dialogStyle.secondaryText,
                    style = MaterialTheme.typography.bodySmall
                )
                AppDialogTextField(
                    value = goalMinutes,
                    onValueChange = { value -> goalMinutes = value.filter { it.isDigit() } },
                    modifier = Modifier.fillMaxWidth(),
                    label = stringResource(R.string.read_record_goal_minutes),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        actions = {
            LegadoMiuixActionButton(
                text = stringResource(android.R.string.cancel),
                palette = palette,
                onClick = onCancel
            )
            Spacer(modifier = Modifier.width(10.dp))
            LegadoMiuixActionButton(
                text = stringResource(android.R.string.ok),
                palette = palette,
                primary = true,
                onClick = {
                    val minutes = goalMinutes.toIntOrNull()?.coerceAtLeast(1) ?: 120
                    onSave(
                        ReadRecordGoalConfig(
                            userName = userName.trim().ifBlank { null },
                            avatar = avatar.trim().ifBlank { null },
                            dailyGoalMinutes = minutes
                        )
                    )
                }
            )
        }
    )
}

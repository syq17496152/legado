package io.legado.app.ui.book.read.config

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.help.config.ReadPreset
import io.legado.app.help.config.ReadPresetManifest
import io.legado.app.help.config.ReadPresetStore
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.toastOnUi
import java.io.File

/**
 * R-05：阅读预设区 —— 一键应用"样式 + 阅读行为偏好"的整组快照。
 *
 * 从 `ReadStyleDialog` 抽出为独立文件（G-38 行数门禁；预设管理本身是独立职责，
 * 与字号/行距等单项调节无耦合）。
 *
 * @param host 需要它来弹文本输入/单选菜单（`showComposeXxx` 均为 Fragment 扩展）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReadPresetSection(host: Fragment, style: AppDialogStyle) {
    val context = LocalContext.current
    var version by rememberSaveable { mutableIntStateOf(0) }
    val presets = remember(version) { ReadPresetStore.getAll() }
    ReaderSectionCard(style = style, title = context.getString(R.string.read_preset)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            presets.forEach { preset ->
                PresetChip(
                    name = preset.name,
                    style = style,
                    onClick = {
                        ReadPresetStore.apply(preset)
                        context.toastOnUi(
                            context.getString(R.string.read_preset_applied, preset.name)
                        )
                        version++
                    },
                    onLongClick = { showPresetActions(host, preset) { version++ } }
                )
            }
            PresetChip(
                name = context.getString(R.string.add),
                style = style,
                onClick = { saveCurrentPreset(host, presets.size) { version++ } },
                onLongClick = {}
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetChip(
    name: String,
    style: AppDialogStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(style.actionRadius))
            .background(style.fieldSurface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = name,
            color = style.primaryText,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize
        )
    }
}

/** 保存当前阅读状态为预设：默认名"预设 N"，用户可改。 */
private fun saveCurrentPreset(host: Fragment, index: Int, onChanged: () -> Unit) {
    host.showComposeTextInputDialog(
        title = host.getString(R.string.read_preset_save_current),
        hint = host.getString(R.string.read_preset_name),
        initialValue = host.getString(R.string.read_preset_default_name, index + 1),
        validateInput = { it.isNotBlank() },
        onPositive = { name ->
            ReadPresetStore.save(ReadPresetStore.snapshotFromCurrent(name.trim()))
            onChanged()
        }
    )
}

/** 长按 chip：重命名 / 用当前覆盖 / 导出资源包 / 删除。 */
private fun showPresetActions(host: Fragment, preset: ReadPreset, onChanged: () -> Unit) {
    host.showComposeChoiceListDialog(
        title = preset.name,
        labels = listOf(
            host.getString(R.string.read_preset_rename),
            host.getString(R.string.read_preset_overwrite),
            host.getString(R.string.read_preset_export),
            host.getString(R.string.delete)
        )
    ) { index ->
        when (index) {
            0 -> host.showComposeTextInputDialog(
                title = host.getString(R.string.read_preset_rename),
                hint = host.getString(R.string.read_preset_name),
                initialValue = preset.name,
                validateInput = { it.isNotBlank() },
                onPositive = { name ->
                    ReadPresetStore.rename(preset.id, name.trim())
                    onChanged()
                }
            )

            1 -> {
                // 用当前状态覆盖该预设：保留 id 与名称，只换快照内容
                ReadPresetStore.save(
                    ReadPresetStore.snapshotFromCurrent(preset.name).copy(id = preset.id)
                )
                onChanged()
            }

            2 -> exportPreset(host, preset)

            3 -> {
                ReadPresetStore.delete(preset.id)
                onChanged()
            }
        }
    }
}

/**
 * W4-5.18（R-NG-02）导出「仅预设」资源包并分享。
 *
 * 只写 `preset` 段、不打包任何主题资产；用户可再通过「导入主题包」走
 * `ThemePackageManager.importPackage` 的 preset-only 分支直接应用。
 */
private fun exportPreset(host: Fragment, preset: ReadPreset) {
    val context = host.context ?: return
    kotlin.runCatching {
        val dir = File(context.externalCacheDir, "readPresets").apply { mkdirs() }
        val safeName = preset.name.trim().ifBlank { "preset" }
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
        val file = File(dir, "$safeName.readPreset.json")
        file.writeText(ReadPresetManifest.encode(preset))
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileProvider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出阅读预设"))
    }.onFailure {
        AppLog.put("阅读预设导出失败", it)
    }
}

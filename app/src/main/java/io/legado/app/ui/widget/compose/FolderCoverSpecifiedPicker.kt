package io.legado.app.ui.widget.compose

import android.content.Context
import io.legado.app.R
import io.legado.app.help.config.FolderCoverManager

/**
 * R45/R47：文件夹封面「逐文件夹指定」选择弹层（三页文件夹长按气泡共用）。
 *
 * 按当前生效作用域（套件配置 / 全局默认）取有效合集与当前指定，写入对应作用域
 * （`FolderCoverManager.setFolderSpecifiedScoped`），随后由调用方刷新宿主列表。
 */
object FolderCoverSpecifiedPicker {

    /** 当前是否可指定（当前生效套件的有效合集图片多于 1 张才显示入口）。 */
    fun canSpecify(isNight: Boolean): Boolean =
        FolderCoverManager.effectiveImageCount(isNight) > 1

    fun show(
        context: Context,
        isNight: Boolean,
        folderKey: String,
        onChanged: () -> Unit = {},
    ) {
        val eff = FolderCoverManager.effectiveConfig(isNight)
        val cover = eff.cover ?: return
        val images = FolderCoverManager.imageFiles(cover)
        if (images.isEmpty()) return
        val labels = FolderCoverManager.labelsFor(cover)
        val current = eff.specifiedMap[folderKey]
        val optionLabels = mutableListOf<CharSequence>(context.getString(R.string.folder_cover_specified_clear))
        val values = mutableListOf<String?>(null)
        images.forEachIndexed { index, relativePath ->
            val label = labels.getOrNull(index)?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.folder_cover_item_default, index + 1)
            optionLabels.add(label)
            values.add(relativePath)
        }
        val selectedIndex = if (current.isNullOrBlank()) 0 else {
            val idx = images.indexOf(current)
            if (idx >= 0) idx + 1 else 0
        }
        context.showComposeChoiceListDialog(
            title = context.getString(R.string.folder_cover_specified_for_folder),
            labels = optionLabels,
            selectedIndex = selectedIndex
        ) { index ->
            val chosen = values.getOrNull(index)
            FolderCoverManager.setFolderSpecifiedScoped(isNight, folderKey, chosen)
            io.legado.app.ui.theme.ThemeSync.bump()
            onChanged()
        }
    }
}

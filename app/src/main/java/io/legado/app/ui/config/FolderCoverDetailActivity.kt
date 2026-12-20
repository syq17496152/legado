package io.legado.app.ui.config

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.EventBus
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.ThemeSync
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * R47：文件夹封面合集详情/编辑页宿主。
 * 相册多选追加、单张替换、改标签、上移下移、删图（最后一张禁止）、改名；内置合集只读。
 */
class FolderCoverDetailActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    private var isNight = false
    private var dirName = ""
    private var entryState by mutableStateOf<FolderCoverManager.Entry?>(null)
    private var replaceIndex: Int? = null

    private val addImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val entry = entryState ?: return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { FolderCoverManager.addImagesToCollection(this@FolderCoverDetailActivity, entry, uris) }
                .onFailure { toastOnUi(it.localizedMessage) }
            afterChanged()
        }
    }

    private val replaceImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val entry = entryState ?: return@registerForActivityResult
        val index = replaceIndex ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching { FolderCoverManager.replaceImageInCollection(this@FolderCoverDetailActivity, entry, index, uri) }
                .onFailure { toastOnUi(it.localizedMessage) }
            replaceIndex = null
            afterChanged()
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        isNight = intent.getBooleanExtra("isNight", false)
        dirName = intent.getStringExtra("dirName").orEmpty()
        initComposeContent()
        load()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        binding.root.attachComposeContent {
            Column(modifier = Modifier.fillMaxSize()) {
                LegadoTheme {
                    GlassTopAppBar(
                        title = entryState?.cover?.name ?: getString(R.string.folder_cover_manage_title),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = {
                            val entry = entryState
                            if (entry != null && !entry.cover.builtin) {
                                TopBarActionRow(
                                    listOf(
                                        MenuAction(
                                            iconRes = R.drawable.ic_edit,
                                            title = getString(R.string.folder_cover_rename_collection),
                                            alwaysShow = false
                                        ) { showRenameDialog(entry) },
                                        MenuAction(
                                            iconRes = R.drawable.ic_import,
                                            title = getString(R.string.folder_cover_append_images),
                                            alwaysShow = true
                                        ) { addImages.launch("image/*") }
                                    )
                                )
                            }
                        }
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val cover = entryState?.cover
                    val images = cover?.let { c ->
                        FolderCoverManager.imageFiles(c).mapNotNull { rel ->
                            FolderCoverManager.coverFile(c, rel)?.absolutePath
                        }
                    }.orEmpty()
                    val labels = cover?.let { FolderCoverManager.labelsFor(it) }.orEmpty()
                    FolderCoverDetailScreen(
                        images = images,
                        labels = labels,
                        builtin = cover?.builtin == true,
                        onImageClick = { index -> onImageClicked(index) }
                    )
                }
            }
        }
    }

    private fun load() {
        lifecycleScope.launch {
            runCatching {
                FolderCoverManager.loadEntries(isNight).firstOrNull { it.cover.dirName == dirName }
            }.onSuccess { entryState = it }
        }
    }

    private fun afterChanged() {
        load()
        ThemeSync.bump()
        postEvent(EventBus.NOTIFY_MAIN, true)
        postEvent(EventBus.BOOKSHELF_REFRESH, UUID.randomUUID().toString())
    }

    private fun showRenameDialog(entry: FolderCoverManager.Entry) {
        showComposeTextInputDialog(
            title = getString(R.string.folder_cover_rename_collection),
            hint = getString(R.string.folder_cover_name_hint),
            initialValue = entry.cover.name,
            onPositive = { name ->
                lifecycleScope.launch {
                    runCatching { FolderCoverManager.renameCollection(entry, name) }
                        .onFailure { toastOnUi(it.localizedMessage) }
                    afterChanged()
                }
            }
        )
    }

    private fun onImageClicked(index: Int) {
        val entry = entryState ?: return
        if (entry.cover.builtin) {
            toastOnUi(R.string.folder_cover_builtin_readonly)
            return
        }
        val count = FolderCoverManager.imageFiles(entry.cover).size
        showComposeChoiceListDialog(
            title = getString(R.string.folder_cover_item_default, index + 1),
            labels = arrayListOf(
                getString(R.string.folder_cover_replace_image),
                getString(R.string.folder_cover_edit_labels),
                getString(R.string.folder_cover_move_up),
                getString(R.string.folder_cover_move_down),
                getString(R.string.folder_cover_delete_image)
            )
        ) { choice ->
            when (choice) {
                0 -> {
                    replaceIndex = index
                    replaceImage.launch("image/*")
                }
                1 -> showLabelDialog(entry, index)
                2 -> moveImage(entry, index, index - 1)
                3 -> moveImage(entry, index, index + 1)
                4 -> confirmDeleteImage(entry, index)
            }
        }
    }

    private fun showLabelDialog(entry: FolderCoverManager.Entry, index: Int) {
        val current = FolderCoverManager.labelsFor(entry.cover).getOrNull(index).orEmpty()
        showComposeTextInputDialog(
            title = getString(R.string.folder_cover_edit_labels),
            hint = getString(R.string.folder_cover_label_hint),
            initialValue = current,
            onPositive = { label ->
                lifecycleScope.launch {
                    runCatching { FolderCoverManager.setImageLabel(entry, index, label) }
                        .onFailure { toastOnUi(it.localizedMessage) }
                    afterChanged()
                }
            }
        )
    }

    private fun moveImage(entry: FolderCoverManager.Entry, from: Int, to: Int) {
        val count = FolderCoverManager.imageFiles(entry.cover).size
        if (to !in 0 until count) return
        lifecycleScope.launch {
            runCatching { FolderCoverManager.moveImageInCollection(entry, from, to) }
                .onFailure { toastOnUi(it.localizedMessage) }
            afterChanged()
        }
    }

    private fun confirmDeleteImage(entry: FolderCoverManager.Entry, index: Int) {
        showComposeConfirmDialog(
            title = getString(R.string.folder_cover_delete_image),
            message = getString(R.string.folder_cover_delete_image_confirm),
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            dangerPositive = true,
            onPositive = {
                lifecycleScope.launch {
                    runCatching { FolderCoverManager.deleteImageFromCollection(entry, index) }
                        .onFailure { toastOnUi(it.localizedMessage) }
                    afterChanged()
                }
            }
        )
    }
}

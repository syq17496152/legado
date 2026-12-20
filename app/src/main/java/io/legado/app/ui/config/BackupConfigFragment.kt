package io.legado.app.ui.config

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.List
import androidx.core.content.edit
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppCloudStorage
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.cloud.S3CapacityFullException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupConfig
import io.legado.app.help.storage.BackupSelectorConfig
import io.legado.app.help.storage.ImportOldData
import io.legado.app.help.storage.Restore
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.service.BackupService
import io.legado.app.service.kernel.LongTaskKernel
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.config.compose.ComposeSettingFragment
import io.legado.app.ui.config.compose.SettingActionSpec
import io.legado.app.ui.config.compose.SettingChoiceOption
import io.legado.app.ui.config.compose.SettingChoiceSpec
import io.legado.app.ui.config.compose.SettingPageSpec
import io.legado.app.ui.config.compose.SettingSectionSpec
import io.legado.app.ui.config.compose.SettingSwitchSpec
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.dialog.LongTaskDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeMultiChoiceDialog
import io.legado.app.ui.widget.compose.showComposeTextFormDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.checkWrite
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.launch
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class BackupConfigFragment : ComposeSettingFragment() {

    private companion object {
        const val KEY_WEB_DAV_ACCOUNT_MANAGE = "webDavAccountManage"
        const val KEY_S3_CONTAINER_MANAGE = "s3ContainerManage"
        const val KEY_LIBRARY_CONTAINER_MANAGE = "libraryContainerManage"
        const val KEY_WEB_DAV_BACKUP = "web_dav_backup"
        const val KEY_WEB_DAV_RESTORE = "web_dav_restore"
        const val KEY_IMPORT_OLD = "import_old"
        /** R17（B3）：备份内容分选入口 */
        const val KEY_BACKUP_CONTENT_SELECT = "backupContentSelect"
    }

    private val viewModel by activityViewModels<ConfigViewModel>()
    private val waitDialog by lazy { WaitDialog(requireContext()) }
    private var restoreJob: Job? = null
    private var activeBackupPath: String? = null
    private var pendingS3FullBackupPath: String? = null

    private val selectBackupPath = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (uri.isContentScheme()) {
                AppConfig.backupPath = uri.toString()
            } else {
                AppConfig.backupPath = uri.path
            }
        }
    }
    private val backupDir = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            if (uri.isContentScheme()) {
                AppConfig.backupPath = uri.toString()
                backup(uri.toString())
            } else {
                uri.path?.let { path ->
                    AppConfig.backupPath = path
                    backup(path)
                }
            }
        }
    }
    private val restoreDoc = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            // R23.5：恢复同样交给前台服务（不可取消），页面只观察进度
            BackupService.startRestore(requireContext(), uri)
        }
    }
    private val restoreOld = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ImportOldData.importUri(appCtx, uri)
        }
    }

    override val titleRes: Int = R.string.backup_restore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        migrateCloudStoragePreferenceTypes()
    }

    // H6: 三点菜单改由 ConfigActivity 顶栏 AppDropdownMenu 承载（替代 MenuProvider 系统菜单）
    // topbar-icon-semantics-fix 3.1：Help 恢复一级问号图标（对齐原版 backup_restore.xml showAsAction=always）
    // ui-subpage-optimization B1.2：改经 extraMenuActions 上报，避免覆盖基类的页内检索入口
    override fun extraMenuActions(): List<MenuAction> = listOf(
        MenuAction(Icons.AutoMirrored.Filled.Help, getString(R.string.help), alwaysShow = true) {
            showHelp("webDavHelp")
        },
        MenuAction(Icons.Default.List, getString(R.string.log)) {
            showDialogFragment<AppLogDialog>()
        }
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (!LocalConfig.backupHelpVersionIsLast) {
            showHelp("webDavHelp")
        }
        observeBackupTask()
    }

    /**
     * R23.5 / R21.9：备份/恢复已迁到前台服务，页面只做「发起 + 观察」。
     *
     * 观察 [LongTaskKernel]（进度单源），有任务时显示统一长任务弹层 [LongTaskDialog]
     * （>3s 才出现；备份可取消、恢复显示「请勿退出」；任务消失自动关闭）。
     * 因此旋转屏幕/切页只重建页面，不中断实际备份。
     */
    private fun observeBackupTask() {
        viewLifecycleOwner.lifecycleScope.launch {
            LongTaskKernel.tasks
                .map { tasks ->
                    tasks.values.firstOrNull {
                        it.key == BackupService.TASK_TITLE_BACKUP ||
                            it.key == BackupService.TASK_TITLE_RESTORE
                    }
                }
                .distinctUntilChanged { old, new -> (old == null) == (new == null) }
                .collect { active ->
                    if (active == null) {
                        activeBackupPath = null
                        return@collect
                    }
                    // 弹层按任务 key 过滤；同一 tag 幂等，重复进入页面不会叠框
                    LongTaskDialog.show(
                        requireActivity().supportFragmentManager,
                        active.key
                    )
                }
        }
    }

    override fun buildPageSpec(): SettingPageSpec {
        val type = CloudStorageType.from(getPrefString(PreferKey.cloudStorageType))
        val webDavVisible = type == CloudStorageType.WEBDAV
        val s3Visible = type == CloudStorageType.S3
        val syncBookProgress = booleanSetting(PreferKey.syncBookProgress, true)
        return SettingPageSpec(
            titleRes = titleRes,
            sections = listOf(
                SettingSectionSpec(
                    title = getString(R.string.web_dav_set),
                    items = listOf(
                        choice(
                            key = PreferKey.cloudStorageType,
                            title = getString(R.string.cloud_storage),
                            entriesRes = R.array.cloud_storage_types,
                            valuesRes = R.array.cloud_storage_type_values,
                            defaultValue = CloudStorageType.WEBDAV.name
                        ),
                        SettingActionSpec(
                            key = KEY_WEB_DAV_ACCOUNT_MANAGE,
                            title = getString(R.string.webdav_account_manage),
                            summary = webDavAccountSummary(),
                            visible = webDavVisible,
                            onClick = ::showWebDavAccountDialog
                        ),
                        SettingActionSpec(
                            key = PreferKey.webDavDir,
                            title = getString(R.string.sub_dir),
                            summary = AppConfig.webDavDir ?: "legado",
                            visible = webDavVisible,
                            onClick = {
                                showTextSettingDialog(
                                    key = PreferKey.webDavDir,
                                    title = getString(R.string.sub_dir),
                                    initialValue = AppConfig.webDavDir ?: "legado"
                                )
                            }
                        ),
                        SettingActionSpec(
                            key = PreferKey.webDavDeviceName,
                            title = getString(R.string.webdav_device_name),
                            summary = getPrefString(PreferKey.webDavDeviceName),
                            visible = webDavVisible,
                            onClick = {
                                showTextSettingDialog(
                                    key = PreferKey.webDavDeviceName,
                                    title = getString(R.string.webdav_device_name),
                                    initialValue = AppConfig.webDavDeviceName ?: ""
                                )
                            }
                        ),
                        // R6：云端备份自动收敛（仅 WebDAV；0 = 关闭）
                        SettingChoiceSpec(
                            key = PreferKey.webDavBackupRetainCount,
                            title = getString(R.string.uiux_b4_backup_retain_title),
                            summary = getString(R.string.uiux_b4_backup_retain_summary),
                            options = choiceOptions(
                                R.array.webdav_backup_retain_entries,
                                R.array.webdav_backup_retain_values
                            ),
                            selectedValue = stringSetting(
                                PreferKey.webDavBackupRetainCount,
                                AppConfig.DEFAULT_WEBDAV_BACKUP_RETAIN.toString()
                            ),
                            visible = webDavVisible,
                            onSelected = {
                                updateStringSetting(PreferKey.webDavBackupRetainCount, it)
                            }
                        ),
                        // R9：本地书导入后自动上传（只传文件，不改 origin；同名冲突跳过）
                        SettingSwitchSpec(
                            key = PreferKey.autoUploadLocalBookToWebDav,
                            title = getString(R.string.uiux_b4_backup_auto_upload_title),
                            summary = getString(R.string.uiux_b4_backup_auto_upload_summary),
                            checked = booleanSetting(PreferKey.autoUploadLocalBookToWebDav, false),
                            visible = webDavVisible,
                            onCheckedChange = {
                                updateBooleanSetting(PreferKey.autoUploadLocalBookToWebDav, it)
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_S3_CONTAINER_MANAGE,
                            title = getString(R.string.s3_container_manage),
                            summary = getString(R.string.s3_container_manage_summary),
                            visible = s3Visible,
                            onClick = {
                                requireContext().startActivity<S3ContainerManageActivity>()
                            }
                        ),
                        SettingActionSpec(
                            key = KEY_LIBRARY_CONTAINER_MANAGE,
                            title = getString(R.string.uiux_b4_backup_s3_container_title),
                            summary = getString(R.string.uiux_b4_backup_s3_container_summary),
                            onClick = {
                                requireContext().startActivity<LibraryContainerManageActivity>()
                            }
                        ),
                        SettingSwitchSpec(
                            key = PreferKey.autoSwitchS3Container,
                            title = getString(R.string.s3_auto_switch_container),
                            summary = getString(R.string.s3_auto_switch_container_summary),
                            checked = booleanSetting(PreferKey.autoSwitchS3Container, true),
                            visible = s3Visible,
                            onCheckedChange = {
                                updateBooleanSetting(PreferKey.autoSwitchS3Container, it)
                            }
                        ),
                        SettingSwitchSpec(
                            key = PreferKey.syncThemePackages,
                            title = getString(R.string.sync_theme_packages),
                            summary = getString(R.string.sync_theme_packages_summary),
                            checked = booleanSetting(PreferKey.syncThemePackages, false),
                            onCheckedChange = { checked ->
                                if (checked && !hasCloudStorageAccount()) {
                                    toastOnUi(R.string.cloud_storage_config_required)
                                } else {
                                    updateBooleanSetting(PreferKey.syncThemePackages, checked)
                                }
                            }
                        ),
                        switch(
                            key = PreferKey.syncBookProgress,
                            title = getString(R.string.sync_book_progress_t),
                            summary = getString(R.string.sync_book_progress_s),
                            defaultValue = true
                        ),
                        SettingSwitchSpec(
                            key = PreferKey.syncBookProgressPlus,
                            title = getString(R.string.sync_book_progress_plus_t),
                            summary = getString(R.string.sync_book_progress_plus_s),
                            checked = booleanSetting(PreferKey.syncBookProgressPlus, false),
                            enabled = syncBookProgress,
                            onCheckedChange = {
                                updateBooleanSetting(PreferKey.syncBookProgressPlus, it)
                            }
                        )
                    )
                ),
                SettingSectionSpec(
                    title = getString(R.string.backup_restore),
                    items = listOf(
                        SettingActionSpec(
                            key = PreferKey.backupPath,
                            title = getString(R.string.backup_path),
                            summary = AppConfig.backupPath ?: getString(R.string.select_backup_path),
                            onClick = { selectBackupPath.launch() }
                        ),
                        SettingActionSpec(
                            key = KEY_WEB_DAV_BACKUP,
                            title = getString(R.string.backup),
                            // B7：未配置云存储时不得再宣称「本地和 WebDav 一起备份」（与实际行为不符）
                            summary = getString(backupSummaryRes(AppCloudStorage.isOk)),
                            onClick = { backup() }
                        ),
                        // R17（B3）：备份前按内容分选（与「恢复忽略」两套机制**各自独立**）
                        SettingActionSpec(
                            key = KEY_BACKUP_CONTENT_SELECT,
                            title = getString(R.string.backup_content_select),
                            summary = backupContentSelectSummary(),
                            onClick = ::backupContentSelect
                        ),
                        SettingActionSpec(
                            key = KEY_WEB_DAV_RESTORE,
                            title = getString(R.string.restore),
                            summary = getString(R.string.restore_summary),
                            onClick = { restore() },
                            onLongClick = { restoreFromLocal() }
                        ),
                        SettingActionSpec(
                            key = PreferKey.restoreIgnore,
                            title = getString(R.string.restore_ignore),
                            summary = getString(R.string.restore_ignore_summary),
                            onClick = ::backupIgnore
                        ),
                        SettingActionSpec(
                            key = KEY_IMPORT_OLD,
                            title = getString(R.string.menu_import_old_version),
                            summary = getString(R.string.import_old_summary),
                            onClick = { restoreOld.launch() }
                        ),
                        switch(
                            key = PreferKey.onlyLatestBackup,
                            title = getString(R.string.only_latest_backup_t),
                            summary = getString(R.string.only_latest_backup_s),
                            defaultValue = true
                        ),
                        switch(
                            key = PreferKey.autoCheckNewBackup,
                            title = getString(R.string.auto_check_new_backup_t),
                            summary = getString(R.string.auto_check_new_backup_s),
                            defaultValue = true
                        )
                    )
                )
            )
        )
    }

    private fun migrateCloudStoragePreferenceTypes() {
        val preferences = appCtx.defaultSharedPreferences
        val booleanDefaults = mapOf(
            PreferKey.s3PathStyle to true,
            PreferKey.autoSwitchS3Container to true,
            PreferKey.s3FullWebDavFallbackNeverRemind to false
        )
        booleanDefaults.forEach { (key, defaultValue) ->
            val raw = preferences.all[key]
            if (raw != null && raw !is Boolean) {
                val value = when (raw) {
                    is String -> raw.toBooleanStrictOrNull() ?: (raw == "1")
                    is Number -> raw.toInt() != 0
                    else -> defaultValue
                }
                preferences.edit().putBoolean(key, value).apply()
            }
        }
    }

    override fun onSettingPreferenceChanged(key: String) {
        when (key) {
            PreferKey.backupPath,
            PreferKey.webDavDeviceName -> refreshSettings()

            PreferKey.cloudStorageType,
            PreferKey.webDavUrl,
            PreferKey.webDavAccount,
            PreferKey.webDavPassword,
            PreferKey.webDavDir -> view?.post {
                refreshSettings()
                viewModel.upCloudStorageConfig()
            }

            PreferKey.s3Containers,
            PreferKey.s3ContainerSelections,
            PreferKey.autoSwitchS3Container -> view?.post {
                refreshSettings()
                viewModel.upCloudStorageConfig()
            }
        }
    }

    private fun switch(
        key: String,
        title: String,
        summary: String,
        defaultValue: Boolean
    ): SettingSwitchSpec {
        return SettingSwitchSpec(
            key = key,
            title = title,
            summary = summary,
            checked = booleanSetting(key, defaultValue),
            onCheckedChange = { updateBooleanSetting(key, it) }
        )
    }

    private fun choice(
        key: String,
        title: String,
        entriesRes: Int,
        valuesRes: Int,
        defaultValue: String
    ): SettingChoiceSpec {
        val options = choiceOptions(entriesRes, valuesRes)
        return SettingChoiceSpec(
            key = key,
            title = title,
            summary = choiceLabel(options, stringSetting(key, defaultValue)),
            options = options,
            selectedValue = stringSetting(key, defaultValue),
            onSelected = { updateStringSetting(key, it) }
        )
    }

    private fun choiceOptions(
        entriesRes: Int,
        valuesRes: Int
    ): List<SettingChoiceOption> {
        val entries = resources.getStringArray(entriesRes)
        val values = resources.getStringArray(valuesRes)
        return values.mapIndexed { index, value ->
            SettingChoiceOption(
                value = value,
                label = entries.getOrElse(index) { value }
            )
        }
    }

    private fun choiceLabel(
        options: List<SettingChoiceOption>,
        selectedValue: String
    ): String {
        return options.firstOrNull { it.value == selectedValue }
            ?.label
            ?.toString()
            ?: selectedValue
    }

    private fun showTextSettingDialog(
        key: String,
        title: String,
        initialValue: String
    ) {
        showComposeTextInputDialog(
            title = title,
            hint = title,
            initialValue = initialValue,
            onPositive = {
                appCtx.defaultSharedPreferences.edit {
                    putString(key, it.trim())
                }
            }
        )
    }

    private fun hasCloudStorageAccount(): Boolean {
        return when (CloudStorageType.from(getPrefString(PreferKey.cloudStorageType))) {
            CloudStorageType.WEBDAV -> hasWebDavAccount()
            CloudStorageType.S3 -> hasS3Account()
        }
    }

    private fun hasWebDavAccount(): Boolean {
        return !getPrefString(PreferKey.webDavAccount).isNullOrBlank()
                && !getPrefString(PreferKey.webDavPassword).isNullOrBlank()
    }

    private fun hasS3Account(): Boolean {
        return AppCloudStorage.listContainers().any {
            it.enabled && it.endpoint.isNotBlank() && it.bucket.isNotBlank()
                    && it.accessKey.isNotBlank() && it.secretKey.isNotBlank()
        }
    }

    private fun webDavAccountSummary(): String {
        val url = getPrefString(PreferKey.webDavUrl).orEmpty()
        val account = getPrefString(PreferKey.webDavAccount).orEmpty()
        val password = getPrefString(PreferKey.webDavPassword).orEmpty()
        return when {
            url.isBlank() && account.isBlank() && password.isBlank() ->
                getString(R.string.webdav_account_manage_summary)
            account.isBlank() ->
                url.ifBlank { getString(R.string.webdav_account_manage_summary) }
            url.isBlank() ->
                account
            else ->
                "$url / $account"
        }
    }

    /**
     * 备份忽略设置
     */
    private fun backupIgnore() {
        val checkedIndices = BackupConfig.ignoreKeys.indices
            .filter { BackupConfig.ignoreConfig[BackupConfig.ignoreKeys[it]] ?: false }
            .toSet()
        showComposeMultiChoiceDialog(
            title = getString(R.string.restore_ignore),
            labels = BackupConfig.ignoreTitle.toList(),
            checkedIndices = checkedIndices,
            negativeText = getString(android.R.string.ok),
            onItemCheckedChange = { which, isChecked ->
                BackupConfig.ignoreKeys.getOrNull(which)?.let { key ->
                    BackupConfig.ignoreConfig[key] = isChecked
                    BackupConfig.saveIgnoreConfig()
                }
            }
        )
    }

    /**
     * R17（B3）：备份内容分选。
     *
     * - **本地/云端共用同一类别模型**：选中的文件名列表由 `Backup.backup()` 统一消费（云端上传走同一路径）；
     * - 与「恢复忽略」**解耦**：本表决定「备份什么」，恢复忽略决定「恢复什么」，两套机制互不干扰；
     * - 与 R8 的 `autoTask.json` 归属对接：该条目已在 `BackupSelectorConfig.allItems` 中登记（类别=数据库）。
     */
    private fun backupContentSelect() {
        val items = BackupSelectorConfig.allItems
        val checked = items.indices
            .filter { BackupSelectorConfig.isSelected(items[it].key) }
            .toSet()
        showComposeMultiChoiceDialog(
            title = getString(R.string.backup_content_select),
            labels = items.map { "${it.group} · ${it.title}" },
            checkedIndices = checked,
            negativeText = getString(android.R.string.ok),
            onItemCheckedChange = { which, isChecked ->
                items.getOrNull(which)?.let { item ->
                    BackupSelectorConfig.setSelected(item.key, isChecked)
                    BackupSelectorConfig.save()
                }
                refreshSettings()
            }
        )
    }

    /** R17：分选摘要（已选 N / 共 M 项）。 */
    private fun backupContentSelectSummary(): String {
        val items = BackupSelectorConfig.allItems
        val selected = items.count { BackupSelectorConfig.isSelected(it.key) }
        return getString(R.string.backup_content_select_summary, selected, items.size)
    }

    private fun showWebDavAccountDialog() {
        showComposeTextFormDialog(
            title = getString(R.string.webdav_account_manage),
            labels = listOf(
                getString(R.string.web_dav_url),
                getString(R.string.web_dav_account),
                getString(R.string.web_dav_pw)
            ),
            initialValues = listOf(
                getPrefString(PreferKey.webDavUrl).orEmpty(),
                getPrefString(PreferKey.webDavAccount).orEmpty(),
                getPrefString(PreferKey.webDavPassword).orEmpty()
            ),
            passwordFields = setOf(2),
            onPositive = { values ->
                appCtx.defaultSharedPreferences.edit {
                    putString(PreferKey.webDavUrl, values.getOrNull(0).orEmpty().trim())
                    putString(PreferKey.webDavAccount, values.getOrNull(1).orEmpty().trim())
                    putString(PreferKey.webDavPassword, values.getOrNull(2).orEmpty())
                }
                refreshSettings()
                viewModel.upCloudStorageConfig()
            }
        )
    }


    fun backup(ignoreS3FullPrompt: Boolean = false) {
        // R17（B3）：**全不勾选阻止提交**（不得产出空备份）；此判定必须先于云存储容量回退分支，
        // 否则会出现「S3 满 → 回退 WebDAV」先弹窗、再发现无可备份内容的错序交互。
        if (BackupSelectorConfig.isNoneSelected()) {
            toastOnUi(R.string.backup_content_select_empty)
            return
        }
        val backupPath = AppConfig.backupPath
        if (backupPath.isNullOrEmpty()) {
            backupDir.launch()
        } else {
            if (backupPath.isContentScheme()) {
                lifecycleScope.launch {
                    val canWrite = withContext(IO) {
                        FileDoc.fromDir(backupPath).checkWrite()
                    }
                    if (canWrite) {
                        backup(backupPath, uploadCloud = true, checkS3FullPrompt = !ignoreS3FullPrompt)
                    } else {
                        backupDir.launch()
                    }
                }
            } else {
                backupUsePermission(backupPath, checkS3FullPrompt = !ignoreS3FullPrompt)
            }
        }
    }

    private fun backup(
        backupPath: String,
        uploadCloud: Boolean = true,
        uploadWebDavFallback: Boolean = false,
        checkS3FullPrompt: Boolean = true
    ) {
        if (uploadCloud && checkS3FullPrompt && shouldShowS3FullWebDavFallback()) {
            showS3FullWebDavFallbackDialog(backupPath)
            return
        }
        // R23.5：备份交由前台服务执行（旋转/切页不中断）；等待框与取消由 observeBackupTask 统一驱动
        activeBackupPath = backupPath
        BackupService.startBackup(
            requireContext(), backupPath, uploadCloud, uploadWebDavFallback
        )
    }

    private fun shouldShowS3FullWebDavFallback(): Boolean {
        if (CloudStorageType.from(getPrefString(PreferKey.cloudStorageType)) != CloudStorageType.S3) {
            return false
        }
        if (appCtx.defaultSharedPreferences.getBoolean(PreferKey.s3FullWebDavFallbackNeverRemind, false)) {
            return false
        }
        val items = AppCloudStorage.listContainers().filter { it.enabled }
        return items.isNotEmpty() && items.all { it.isFull }
    }

    private fun showS3FullWebDavFallbackDialog(backupPath: String) {
        pendingS3FullBackupPath = backupPath
        val hasWebDav = !getPrefString(PreferKey.webDavAccount).isNullOrBlank()
                && !getPrefString(PreferKey.webDavPassword).isNullOrBlank()
        val messageRes = if (hasWebDav) {
            R.string.s3_full_webdav_fallback_message
        } else {
            R.string.s3_full_no_webdav_fallback_message
        }
        val neverRemind = {
            appCtx.defaultSharedPreferences.edit {
                putBoolean(PreferKey.s3FullWebDavFallbackNeverRemind, true)
            }
            retryActiveBackup(uploadCloud = false, uploadWebDavFallback = false)
        }
        if (hasWebDav) {
            showComposeConfirmDialog(
                title = getString(R.string.s3_full_webdav_fallback_title),
                message = getString(messageRes),
                positiveText = getString(R.string.s3_full_webdav_fallback_upload),
                negativeText = getString(R.string.s3_full_webdav_fallback_ignore),
                neutralText = getString(R.string.s3_full_webdav_fallback_never),
                onPositive = {
                    retryActiveBackup(uploadCloud = true, uploadWebDavFallback = true)
                },
                onNegative = {
                    retryActiveBackup(uploadCloud = false, uploadWebDavFallback = false)
                },
                onNeutral = neverRemind
            )
        } else {
            showComposeConfirmDialog(
                title = getString(R.string.s3_full_webdav_fallback_title),
                message = getString(messageRes),
                positiveText = getString(R.string.s3_full_webdav_fallback_ignore),
                neutralText = getString(R.string.s3_full_webdav_fallback_never),
                showNegative = false,
                onPositive = {
                    retryActiveBackup(uploadCloud = false, uploadWebDavFallback = false)
                },
                onNeutral = neverRemind
            )
        }
    }

    private fun retryActiveBackup(uploadCloud: Boolean, uploadWebDavFallback: Boolean) {
        val path = pendingS3FullBackupPath ?: activeBackupPath
        pendingS3FullBackupPath = null
        if (path.isNullOrBlank()) {
            backup(ignoreS3FullPrompt = true)
        } else {
            backup(
                path,
                uploadCloud = uploadCloud,
                uploadWebDavFallback = uploadWebDavFallback,
                checkS3FullPrompt = false
            )
        }
    }

    private fun backupUsePermission(path: String, checkS3FullPrompt: Boolean = true) {
        PermissionsCompat.Builder()
            .addPermissions(*Permissions.Group.STORAGE)
            .rationale(R.string.tip_perm_request_storage)
            .onGranted {
                backup(path, uploadCloud = true, checkS3FullPrompt = checkS3FullPrompt)
            }
            .request()
    }

    fun restore() {
        waitDialog.setText(R.string.loading)
        waitDialog.setOnCancelListener {
            restoreJob?.cancel()
        }
        waitDialog.show()
        Coroutine.async {
            restoreJob = coroutineContext[Job]
            showRestoreDialog(requireContext())
        }.onError {
            AppLog.put("恢复备份出错\n${it.localizedMessage}", it)
            if (context == null) {
                return@onError
            }
            showComposeConfirmDialog(
                title = getString(R.string.restore),
                message = "Cloud storage error\n${it.localizedMessage}\nRestore from local backup?",
                onPositive = {
                    restoreFromLocal()
                }
            )
        }.onFinally {
            waitDialog.dismiss()
        }
    }

    private suspend fun showRestoreDialog(context: Context) {
        val names = withContext(IO) {
            ensureCloudStorageForRestore()
            AppCloudStorage.getBackupNames()
        }
        if (AppCloudStorage.isJianGuoYun && names.size > 700) {
            context.toastOnUi("由于坚果云限制列出文件数量，部分备份可能未显示，请及时清理旧备份")
        }
        if (names.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            withContext(Main) {
                context.showComposeChoiceListDialog(
                    title = context.getString(R.string.select_restore_file),
                    labels = names
                ) { index ->
                    if (index in 0 until names.size) {
                        view?.post {
                            restoreWebDav(names[index])
                        }
                    }
                }
            }
        } else {
            throw NoStackTraceException("Cloud storage backup file not found")
        }
    }

    private suspend fun ensureCloudStorageForRestore() {
        val currentType = CloudStorageType.from(getPrefString(PreferKey.cloudStorageType))
        if (currentType == CloudStorageType.S3 && hasS3Account()) {
            AppCloudStorage.upConfig()
            return
        }
        if (currentType == CloudStorageType.WEBDAV && hasWebDavAccount()) {
            AppCloudStorage.upConfig()
            return
        }
        val fallbackType = when {
            hasS3Account() -> CloudStorageType.S3
            hasWebDavAccount() -> CloudStorageType.WEBDAV
            else -> throw NoStackTraceException("Cloud storage is not configured")
        }
        appCtx.defaultSharedPreferences.edit {
            putString(PreferKey.cloudStorageType, fallbackType.name)
        }
        withContext(Main) {
            refreshSettings()
        }
        AppCloudStorage.upConfig()
    }

    private fun restoreWebDav(name: String) {
        waitDialog.setText(R.string.restore)
        waitDialog.show()
        val task = Coroutine.async {
            AppCloudStorage.restore(name)
        }.onError {
            AppLog.put("云端恢复出错\n${it.localizedMessage}", it)
            appCtx.toastOnUi("云端恢复出错\n${it.localizedMessage}")
        }.onFinally {
            waitDialog.dismiss()
        }
        waitDialog.setOnCancelListener {
            task.cancel()
        }
    }

    private fun restoreFromLocal() {
        restoreDoc.launch {
            title = getString(R.string.select_restore_file)
            mode = HandleFileContract.FILE
            allowExtensions = arrayOf("zip")
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        waitDialog.dismiss()
    }

}

/**
 * B7（R35 P0）：备份入口副标题按云存储配置切换。
 *
 * 未配置云存储时不得再宣称「本地和 WebDav 一起备份」（与实际行为不符）——
 * 改由本纯函数派生，页面只读结果，避免文案与行为再次漂移。
 */
fun backupSummaryRes(cloudConfigured: Boolean): Int =
    if (cloudConfigured) R.string.backup_summary else R.string.backup_summary_local_only

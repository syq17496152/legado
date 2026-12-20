package io.legado.app.help.config

import android.content.Context
import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.annotation.Keep
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.AppCloudStorage
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.themeCardColorOrDefault
import io.legado.app.lib.theme.themeColorOrNull
import io.legado.app.lib.theme.themeMutedColorOrDefault
import io.legado.app.lib.theme.themeUiSignature
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.ImageTypeUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import splitties.init.appCtx
import java.io.File

object TopBarConfig {

    const val DEFAULT_DIR_NAME = "default"
    const val STYLE_DEFAULT = "default"
    const val STYLE_REGULAR = "regular"
    private const val packageFileName = "top_bar.json"
    private const val remoteListTimeoutMillis = 4_000L
    private const val activeDayKey = PreferKey.topBarPackageDay
    private const val activeNightKey = PreferKey.topBarPackageNight

    val rootDir: File
        get() = appCtx.externalFiles.getFile("topBarPackages")

    private val tempDir: File
        get() = appCtx.externalFiles.getFile("topBarTemp").apply { mkdirs() }

    private val remoteCacheDir: File
        get() = rootDir.getFile("remote_cache").apply { mkdirs() }

    @Keep
    data class Config(
        var name: String,
        var isNightMode: Boolean,
        var style: String = STYLE_DEFAULT,
        var tagBarColor: Int? = null,
        var tagBarAlpha: Int = 100,
        var tagSelectedColor: Int? = null,
        var tagSelectedAlpha: Int = 100,
        var wallpaperPath: String? = null,
        var wallpaperCropLeft: Float? = null,
        var wallpaperCropTop: Float? = null,
        var wallpaperCropRight: Float? = null,
        var wallpaperCropBottom: Float? = null,
        var wallpaperAlpha: Int = 100,
        var backgroundColor: Int? = null,
        var cornerScale: Float? = null,
        var expandFiltersByDefault: Boolean = false,
        var hideFilterToggleWhenExpanded: Boolean = false,
        // 默认 true：底栏悬浮搜索按钮删除后，顶栏搜索是「书架 / 我的」的搜索入口（用户裁决 2026-09-27）
        var showSearchInDefaultStyle: Boolean = true,
        var updatedAt: Long = System.currentTimeMillis()
    )

    data class Entry(
        val config: Config,
        val source: Source,
        val dirName: String,
        val localDir: File? = null,
        val remoteUpdatedAt: Long = 0L
    )

    enum class Source { BUILTIN, LOCAL, REMOTE, BOTH }

    @Keep
    private data class RemoteCache(
        val name: String,
        val dirName: String,
        val isNightMode: Boolean,
        val updatedAt: Long
    )

    fun defaultConfig(context: Context, isNight: Boolean): Config {
        val style = MainLayoutPresetConfig.defaultTopBarStyle()
        return Config(
            name = defaultName(isNight),
            isNightMode = isNight,
            style = style,
            tagBarColor = context.themeColorOrNull(PreferKey.themeTabBackgroundColor)
                ?: context.themeMutedColorOrDefault(),
            tagBarAlpha = if (style == STYLE_REGULAR) 0 else 100,
            tagSelectedColor = context.themeCardColorOrDefault(),
            backgroundColor = defaultBackgroundColor(isNight),
            cornerScale = if (style == STYLE_REGULAR) 0f else 1f,
            showSearchInDefaultStyle = MainLayoutPresetConfig.defaultTopBarShowSearch(),
            updatedAt = 0L
        )
    }

    fun currentConfig(context: Context, isNight: Boolean = AppConfig.isNightTheme): Config {
        return currentEntry(context, isNight).config
    }

    fun activeDirName(isNight: Boolean): String {
        return appCtx.getPrefString(if (isNight) activeNightKey else activeDayKey, DEFAULT_DIR_NAME)
            ?.ifBlank { DEFAULT_DIR_NAME }
            ?: DEFAULT_DIR_NAME
    }

    /**
     * 顶栏样式签名：用于「同签名早退、变签名重算」的刷新判据。
     *
     * ⚠ 两分支都**必须**纳入 `themeUiSignature()`（R29 根修，2026-09-23）：
     * 自定义顶栏包分支原先只含 `isNight + 包名 + 配置文件 mtime`，而**换主题色不改这三者**
     * ⇒ 签名不变 ⇒ 消费方（`RoundedTagBarView` / `MainTopBarView` / `ExploreFragment` /
     * `ReadRecordFragment`）的 `applyTopBarStyle()` 非 force 调用直接早退 ⇒ 标签栏底色
     * 不随主题色变化（B3/C4 失守，2026-09-23 审计实证）。
     */
    fun currentSignature(isNight: Boolean): String {
        val dirName = activeDirName(isNight)
        if (dirName == DEFAULT_DIR_NAME) {
            return "$isNight|$DEFAULT_DIR_NAME|${MainLayoutPresetConfig.defaultTopBarStyle()}|${MainLayoutPresetConfig.defaultTopBarShowSearch()}|${appCtx.themeUiSignature()}"
        }
        val configFile = File(localDir(isNight, dirName), packageFileName)
        return "$isNight|$dirName|${configFile.lastModified()}|${appCtx.themeUiSignature()}"
    }

    fun currentEntry(context: Context, isNight: Boolean): Entry {
        val dirName = activeDirName(isNight)
        if (dirName == DEFAULT_DIR_NAME) return defaultEntry(context, isNight)
        return readEntry(localDir(isNight, dirName)) ?: defaultEntry(context, isNight)
    }

    fun currentWallpaperFile(context: Context, isNight: Boolean): File? {
        val entry = currentEntry(context, isNight)
        val path = entry.config.wallpaperPath?.takeIf { it.isNotBlank() } ?: return null
        val file = File(path)
        val resolved = if (file.isAbsolute) {
            file
        } else {
            File(entry.localDir ?: localDir(entry.config.isNightMode, entry.dirName), path)
        }
        return resolved.takeIf { it.exists() && it.isFile }
    }

    suspend fun loadEntries(context: Context, isNight: Boolean, includeRemote: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        val local = loadLocal(isNight).associateBy { it.dirName }
        val remote = if (includeRemote) {
            loadRemoteOrCache(isNight, containerId, scope).associateBy { it.dirName }
        } else {
            emptyMap()
        }
        return mergeEntries(context, isNight, local, remote)
    }

    /**
     * R43.5：本地快照（本地包 + 远端缓存，不联网）——供子页面首屏立即上屏，再后台刷新远端。
     */
    suspend fun loadSnapshot(context: Context, isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        val local = loadLocal(isNight).associateBy { it.dirName }
        val remote = readRemoteCache(isNight, containerId).associateBy { it.dirName }
        return mergeEntries(context, isNight, local, remote)
    }

    private fun mergeEntries(
        context: Context,
        isNight: Boolean,
        local: Map<String, Entry>,
        remote: Map<String, Entry>
    ): List<Entry> {
        val entries = linkedMapOf<String, Entry>()
        entries[DEFAULT_DIR_NAME] = defaultEntry(context, isNight)
        (local.keys + remote.keys).forEach { key ->
            val localEntry = local[key]
            val remoteEntry = remote[key]
            entries[key] = when {
                localEntry != null && remoteEntry != null -> localEntry.copy(
                    source = Source.BOTH,
                    remoteUpdatedAt = remoteEntry.remoteUpdatedAt
                )
                localEntry != null -> localEntry
                remoteEntry != null -> remoteEntry
                else -> return@forEach
            }
        }
        return entries.values.sortedWith(
            compareBy<Entry> { it.dirName != DEFAULT_DIR_NAME }
                .thenBy { it.source == Source.REMOTE }
                .thenByDescending { if (it.source == Source.REMOTE) it.remoteUpdatedAt else it.config.updatedAt }
                .thenBy { it.config.name }
                .thenBy { it.dirName }
        )
    }

    fun addOrUpdate(config: Config, oldEntry: Entry? = null): Entry {
        val normalized = normalizeConfig(config)
        val name = normalized.name.trim().ifBlank { defaultName(normalized.isNightMode) }
        val keepOldDir = oldEntry != null &&
            oldEntry.dirName.isNotBlank() &&
            oldEntry.dirName != DEFAULT_DIR_NAME &&
            oldEntry.source != Source.REMOTE
        val preferredDirName = name.normalizeFileName().ifBlank { "top_bar_${System.currentTimeMillis()}" }
        val dirName = if (keepOldDir) {
            oldEntry.dirName
        } else {
            uniqueDirName(normalized.isNightMode, preferredDirName)
        }
        if (localNameExists(normalized.isNightMode, name, oldEntry?.dirName)) {
            throw IllegalArgumentException(appCtx.getString(R.string.top_bar_name_exists))
        }
        val dir = localDir(normalized.isNightMode, dirName).apply { mkdirs() }
        val next = normalized.copy(
            name = name,
            wallpaperPath = normalizeWallpaperPath(normalized.wallpaperPath, dir),
            updatedAt = System.currentTimeMillis()
        )
        File(dir, packageFileName).writeTextAtomically(GSON.toJson(next))
        return Entry(next, Source.LOCAL, dirName, localDir = dir)
    }

    private fun localNameExists(isNightMode: Boolean, name: String, excludeDirName: String? = null): Boolean {
        return loadLocal(isNightMode).any {
            it.dirName != excludeDirName && it.config.name == name
        }
    }

    private fun uniqueDirName(isNightMode: Boolean, preferred: String): String {
        val clean = preferred.normalizeFileName().ifBlank { "top_bar_${System.currentTimeMillis()}" }
        if (readEntry(localDir(isNightMode, clean)) == null) return clean
        var index = 1
        while (true) {
            val candidate = "${clean}_$index"
            if (readEntry(localDir(isNightMode, candidate)) == null) return candidate
            index++
        }
    }

    fun apply(entry: Entry) {
        val key = if (entry.config.isNightMode) activeNightKey else activeDayKey
        appCtx.putPrefString(key, entry.dirName)
    }

    suspend fun loadLocalOnlyForKit(isNight: Boolean): List<Entry> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        loadLocal(isNight)
    }

    fun defaultEntryForKit(context: Context, isNight: Boolean): Entry {
        return defaultEntry(context, isNight)
    }

    suspend fun restoreApplied(isNight: Boolean): Entry? {
        val dirName = activeDirName(isNight)
        if (dirName == DEFAULT_DIR_NAME) return defaultEntry(appCtx, isNight)
        readEntry(localDir(isNight, dirName))?.let { return it }
        val remoteEntries = loadRemoteOrCache(isNight)
        val remote = remoteEntries.firstOrNull { it.dirName == dirName }
            ?: remoteEntries.firstOrNull { it.config.name.normalizeFileName() == dirName }
            ?: run {
                io.legado.app.constant.AppLog.put("恢复顶栏包未找到: $dirName")
                return null
            }
        return runCatching { download(remote) }.onSuccess {
            if (it.dirName != dirName) apply(it)
        }.getOrElse {
            io.legado.app.constant.AppLog.put("恢复顶栏包下载失败: $dirName\n${it.localizedMessage}", it)
            null
        }
    }

    fun deleteLocal(entry: Entry) {
        if (entry.dirName == DEFAULT_DIR_NAME) return
        FileUtils.delete(entry.localDir ?: localDir(entry.config.isNightMode, entry.dirName), deleteRootDir = true)
        resetActiveIfNeeded(entry)
    }

    suspend fun deleteRemote(entry: Entry, containerId: String? = null, scope: String? = null) {
        if (entry.dirName == DEFAULT_DIR_NAME) return
        AppCloudStorage.deleteTopBarPackage(entry.config.isNightMode, entry.dirName, containerId, scope)
    }

    suspend fun delete(entry: Entry, containerId: String? = null, scope: String? = null) {
        if (entry.dirName == DEFAULT_DIR_NAME) return
        when (entry.source) {
            Source.REMOTE -> deleteRemote(entry, containerId, scope)
            Source.BOTH -> {
                val remoteResult = runCatching { deleteRemote(entry, containerId, scope) }
                deleteLocal(entry)
                remoteResult.getOrThrow()
            }
            Source.LOCAL -> deleteLocal(entry)
            Source.BUILTIN -> return
        }
        resetActiveIfNeeded(entry)
    }

    suspend fun exportZip(entry: Entry): File {
        val localEntry = if (entry.source == Source.REMOTE) download(entry) else entry
        val dir = localEntry.localDir ?: localDir(localEntry.config.isNightMode, localEntry.dirName)
        val zipFile = tempDir.getFile("${localEntry.dirName}.zip")
        if (zipFile.exists()) zipFile.delete()
        ZipUtils.zipFile(dir, zipFile)
        return zipFile
    }

    fun importZip(zipFile: File): Entry = importZipInternal(zipFile)

    suspend fun upload(entry: Entry, containerId: String? = null, scope: String? = null) {
        if (entry.dirName == DEFAULT_DIR_NAME) return
        AppCloudStorage.uploadTopBarPackage(entry.config.isNightMode, entry.dirName, exportZip(entry), containerId, scope)
    }

    suspend fun download(entry: Entry, containerId: String? = null, scope: String? = null): Entry {
        val zipFile = tempDir.getFile("${entry.dirName}.zip")
        AppCloudStorage.downloadTopBarPackage(entry.config.isNightMode, entry.dirName, zipFile, containerId, scope)
        return importZipInternal(zipFile, entry.remoteUpdatedAt).copy(source = Source.BOTH, remoteUpdatedAt = entry.remoteUpdatedAt)
    }

    fun withOpacity(color: Int, opacity: Int): Int {
        val alpha = (opacity.coerceIn(0, 100) * 255 / 100).coerceIn(0, 255)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * 顶栏图标资产契约（顶栏包 §1.1，2026-09-25）：两侧实现（View `MainTopBarView` / Compose
     * `GlassTopAppBar`）一律经本契约取图标资源，**禁止在实现内写死 `R.drawable.xxx`**
     * （顶栏图标资产统一铁律；原先两侧各写 9–11 处硬编码 ⇒ 换资产必漏改）。
     */
    object Icons {
        /** 更多（主 Tab 与子页一级/溢出共用同一入口图标）。 */
        @DrawableRes
        val more: Int = R.drawable.ic_more_vert

        /** 搜索（顶栏动作按钮 + 内联搜索胶囊前缀）。 */
        @DrawableRes
        val search: Int = R.drawable.ic_search

        /** 排序 / 筛选入口。 */
        @DrawableRes
        val sort: Int = R.drawable.ic_sort

        /** 收藏（订阅 Star）。 */
        @DrawableRes
        val star: Int = R.drawable.ic_star_border

        /** 刷新。 */
        @DrawableRes
        val refresh: Int = R.drawable.ic_refresh_black_24dp

        /** 登录。 */
        @DrawableRes
        val login: Int = R.drawable.ic_bottom_person

        /** 筛选展开/收起指示（标题行右端）。 */
        @DrawableRes
        val filterToggle: Int = R.drawable.ic_expand_more

        /** 标题选择箭头（`titleSelect`）。 */
        @DrawableRes
        val titleArrow: Int = R.drawable.ic_arrow_drop_down

        /** 返回位默认资产（Compose 顶栏「默认返回」语义归一目标，见 AD-TB-09）。 */
        @DrawableRes
        val navBack: Int = R.drawable.ic_back

        /**
         * 选择态关闭位（2026-09-26 顶栏包 §3.2 补齐）：管理族顶栏搜索框清除位 / 多选态 ✕。
         * 原在 `AppManagementScaffold` 内写死 `R.drawable.ic_baseline_close`，纳入契约后
         * 由门禁 20（`audit_topbar_hardcode.py`）阻断实现内硬编码。
         */
        @DrawableRes
        val close: Int = R.drawable.ic_baseline_close
    }

    /**
     * 顶栏图标/容器尺寸缩放因子（bugfix-0908f 资产统一追加）：
     * 跟随主题设置"字体大小"（fontScale，经 AppContextWrapper 写入 configuration，
     * 取值 0.8~1.6）。顶栏按钮容器与图标绘制尺寸 = 基准 dp × 本因子，
     * 使图标与标题（sp 已随 fontScale 缩放）同步联动主题设置。
     * 单源口径：GlassTopAppBar 两分支 / MainTopBarView / AppManagementScaffold 一律经本函数取因子。
     */
    fun iconScale(context: Context): Float {
        // theme-fontscale-daynight AD-01：日夜感知读取（夜间主题字号 fontScaleN 独立生效）
        return io.legado.app.base.AppContextWrapper.getFontScaleForContext(context).coerceIn(0.8f, 1.6f)
    }

    /**
     * 顶栏动作按钮容器基准（dp，顶栏包 §1.4 基准统一 / design AD-TB-07）：
     * 基准**唯一来源 = `dimens`**——regular 顶栏包 `top_bar_regular_action_size`（36dp）/
     * default `bookshelf_action_button_size`（34dp），与 `MainTopBarView` 使用**同一资源 id**
     * （原先本文件另存 36f/34f 常量，与资源重复维护 ⇒ 改一处必漏一处）。
     * 取 px（`getDimension` 返回 float，无 `getDimensionPixelSize` 的取整漂移）后按 density 折回 dp，
     * 再乘 fontScale ⇒ 与旧口径（基准 dp × fontScale）逐位等价。
     */
    private fun actionContainerBaseDp(context: Context): Float {
        val resId = if (currentConfig(context, AppConfig.isNightTheme).style == STYLE_REGULAR) {
            R.dimen.top_bar_regular_action_size
        } else {
            R.dimen.bookshelf_action_button_size
        }
        return context.resources.getDimension(resId) / context.resources.displayMetrics.density
    }

    /** 图标内边距基准（dp）：与 `MainTopBarView` 同源资源 `bookshelf_action_button_padding`（8dp）。 */
    private fun actionIconPaddingDp(context: Context): Float {
        return context.resources.getDimension(R.dimen.bookshelf_action_button_padding) /
            context.resources.displayMetrics.density
    }

    /**
     * 顶栏动作按钮容器尺寸（dp，×fontScale）：
     * regular 顶栏包 36 / default 34。所有顶栏动作按钮唯一取值入口。
     */
    fun actionContainerSize(context: Context): Float {
        return actionContainerBaseDp(context) * iconScale(context)
    }

    /**
     * 顶栏动作图标绘制尺寸（dp，×fontScale）：容器 − 2×8dp 内边距，
     * 对齐 MainTopBarView CENTER_INSIDE 视觉口径（default 18 / regular 20）。
     */
    fun actionIconSize(context: Context): Float {
        return actionContainerSize(context) - 2 * actionIconPaddingDp(context) * iconScale(context)
    }

    fun defaultBackgroundColor(isNight: Boolean): Int {
        return if (isNight) Color.BLACK else Color.WHITE
    }

    fun resolveBackgroundColor(config: Config): Int {
        return config.backgroundColor ?: defaultBackgroundColor(config.isNightMode)
    }

    /**
     * 子页面顶栏背景三级决策链（subpage-topbar-unify AD-01/AD-05）：
     * 1. 顶栏包显式自定义背景色（hasCustomBackground 值比较判定，避免 defaultConfig 恒填默认色恒真陷阱）
     * 2. 沉浸开关开启 → 页面底色（context.backgroundColor）
     * 3. 兜底 → 主题主色（context.primaryColor）
     *
     * 本函数是全 App 顶栏语义色唯一权威源（对标 NG topBarContainer 单源模式）：非壁纸态基色
     * 一律由此产出；壁纸态叠加语义（withOpacity + resolveBackgroundColor）不走本函数，
     * 由各顶栏组件保持原逻辑（AD-02：保护顶栏包"默认包底色"契约）。
     */
    fun resolvePageBarColor(context: Context, config: Config): Int {
        return when {
            hasCustomBackground(config) -> resolveBackgroundColor(config)
            // 沉浸分支（用户语义，六验裁决）：设置全局壁纸后期望顶栏透明透出壁纸——
            // 有背景图时 backgroundColor=TRANSPARENT 是"沉浸透明"的正确信号，
            // 禁止回退主色（v1.2 曾错误回退导致全绿）；无壁纸时 backgroundColor=页面底色
            AppConfig.immersiveManageBar -> context.backgroundColor
            else -> context.primaryColor
        }
    }

    /**
     * 子页顶栏最终色（色相+透明度合一）——全 App 顶栏组件唯一取色入口
     * （subpage-topbar-unify AD-01 v1.6）：三组件一律消费本函数，禁止各自计算。
     * alpha 规则：基色自带透明（沉浸+全局壁纸=TRANSPARENT，用户"透明透壁纸"语义）
     * → 保持原 alpha 透出壁纸；基色不透明 → 透明度设置 manageBgAlphaFraction
     * （>0 半透明对齐管理族透明度设置，=0 回退实色）。壁纸图由组件以 wallpaperAlpha 叠加。
     */
    fun resolvePageBarColorWithAlpha(context: Context, config: Config): Int {
        val base = resolvePageBarColor(context, config)
        val baseAlpha = (base ushr 24) and 0xFF
        val a = if (baseAlpha < 0xFF) {
            baseAlpha
        } else {
            ((AppConfig.manageBgAlphaFraction.takeIf { it > 0f } ?: 1f).coerceIn(0f, 1f) * 255).toInt()
        }
        return Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
    }

    /**
     * 显式自定义背景色判定（ui-theme-governance-polish P5/AD-05）：
     * resolveBackgroundColor 兜底后与默认值做值比较——禁止用 backgroundColor != null 判定
     * （defaultConfig 恒填默认色恒真陷阱），也禁止裸值比较（自定义包 JSON 可为 null）。
     */
    fun hasCustomBackground(config: Config): Boolean {
        return resolveBackgroundColor(config) != defaultBackgroundColor(config.isNightMode)
    }

    fun resolveCornerScale(config: Config): Float {
        return config.cornerScale ?: 1f
    }

    fun cornerRadius(context: Context, config: Config): Float {
        return context.resources.getDimension(R.dimen.ui_panel_radius) * resolveCornerScale(config).coerceIn(0f, 3f)
    }

    private fun defaultEntry(context: Context, isNight: Boolean): Entry {
        return Entry(defaultConfig(context, isNight), Source.BUILTIN, DEFAULT_DIR_NAME)
    }

    private fun loadLocal(isNight: Boolean): List<Entry> {
        return typeDir(isNight).listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { readEntry(it) }
            .orEmpty()
    }

    private suspend fun loadRemote(isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        return AppCloudStorage.listTopBarPackages(isNight, containerId, scope).mapNotNull { file ->
            val name = remoteZipBaseName(file.displayName)
            val dirName = name.normalizeFileName().ifBlank {
                AppLog.put("跳过异常远端顶栏包: ${file.displayName}")
                return@mapNotNull null
            }
            Entry(
                Config(name = name.ifBlank { dirName }, isNightMode = isNight, updatedAt = file.lastModify),
                Source.REMOTE,
                dirName,
                remoteUpdatedAt = file.lastModify
            )
        }.dedupeRemoteEntries()
    }

    private fun remoteZipBaseName(displayName: String): String {
        val name = displayName.trim().trimEnd('/').trim()
        return if (name.endsWith(".zip", ignoreCase = true)) {
            name.dropLast(4).trim()
        } else {
            name
        }
    }

    private fun List<Entry>.dedupeRemoteEntries(): List<Entry> {
        return groupBy { it.dirName }.values.mapNotNull { entries ->
            entries.maxByOrNull { it.remoteUpdatedAt }
        }
    }

    private suspend fun loadRemoteOrCache(isNight: Boolean, containerId: String? = null, scope: String? = null): List<Entry> {
        val cached = readRemoteCache(isNight, containerId)
        return try {
            val remote = withTimeout(remoteListTimeoutMillis) {
                loadRemote(isNight, containerId, scope)
            }
            writeRemoteCache(isNight, remote, containerId)
            remote
        } catch (e: TimeoutCancellationException) {
            AppLog.put(
                "加载远端顶栏包列表超时: type=${AppCloudStorage.type}, container=${containerId.orEmpty()}, timeout=${remoteListTimeoutMillis}ms"
            )
            cached
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put(
                "加载远端顶栏包列表失败: type=${AppCloudStorage.type}, container=${containerId.orEmpty()}\n${e.localizedMessage}",
                e
            )
            cached
        }
    }

    private fun readRemoteCache(isNight: Boolean, containerId: String? = null): List<Entry> {
        val file = remoteCacheFile(isNight, containerId)
        if (!file.exists()) return emptyList()
        return GSON.fromJsonArray<RemoteCache>(file.readText()).getOrDefault(emptyList())
            .filter { it.isNightMode == isNight }
            .mapNotNull { cache ->
                val dirName = cache.dirName.ifBlank { cache.name.normalizeFileName() }
                    .ifBlank { return@mapNotNull null }
                Entry(
                    Config(name = cache.name.ifBlank { dirName }, isNightMode = isNight, updatedAt = cache.updatedAt),
                    Source.REMOTE,
                    dirName,
                    remoteUpdatedAt = cache.updatedAt
                )
            }
    }

    private fun writeRemoteCache(isNight: Boolean, entries: List<Entry>, containerId: String? = null) {
        val cache = entries.map {
            RemoteCache(
                name = it.config.name,
                dirName = it.dirName,
                isNightMode = it.config.isNightMode,
                updatedAt = it.remoteUpdatedAt.takeIf { time -> time > 0L } ?: it.config.updatedAt
            )
        }
        remoteCacheFile(isNight, containerId).writeTextIfChanged(GSON.toJson(cache))
    }

    private fun remoteCacheFile(isNight: Boolean, containerId: String? = null): File {
        val mode = if (isNight) "night" else "day"
        val suffix = containerId?.takeIf { it.isNotBlank() }?.normalizeFileName()?.let { "_$it" }.orEmpty()
        return remoteCacheDir.getFile("$mode$suffix.json")
    }

    private fun readEntry(dir: File): Entry? {
        val file = File(dir, packageFileName)
        file.recoverAtomicWrite()
        if (!file.exists()) return null
        val config = GSON.fromJsonObject<Config>(file.readText()).getOrNull()?.let(::normalizeConfig)
            ?: return null
        return Entry(config, Source.LOCAL, dir.name, localDir = dir)
    }

    private fun importZipInternal(zipFile: File, remoteUpdatedAt: Long = 0L): Entry {
        val unzipDir = tempDir.getFile("import_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        return try {
            ZipUtils.unZipToPath(zipFile, unzipDir)
            val packageFile = unzipDir.walkTopDown().firstOrNull { it.isFile && it.name == packageFileName }
                ?: throw IllegalArgumentException(appCtx.getString(R.string.top_bar_config_missing))
            val config = normalizeConfig(GSON.fromJsonObject<Config>(packageFile.readText()).getOrThrow())
            if (remoteUpdatedAt == 0L) {
                config.updatedAt = System.currentTimeMillis()
            }
            val dirName = config.name.normalizeFileName().ifBlank { "top_bar_${System.currentTimeMillis()}" }
            val targetDir = localDir(config.isNightMode, dirName)
            if (targetDir.exists()) FileUtils.delete(targetDir, deleteRootDir = true)
            targetDir.mkdirs()
            packageFile.parentFile?.copyRecursively(targetDir, overwrite = true)
            val finalConfig = config.copy(
                wallpaperPath = normalizeWallpaperPath(config.wallpaperPath, targetDir)
            )
            File(targetDir, packageFileName).writeTextAtomically(GSON.toJson(finalConfig))
            Entry(finalConfig, Source.LOCAL, dirName, localDir = targetDir, remoteUpdatedAt = remoteUpdatedAt)
        } finally {
            FileUtils.delete(unzipDir, deleteRootDir = true)
        }
    }

    private fun normalizeConfig(config: Config): Config {
        config.style = when (config.style) {
            STYLE_DEFAULT, STYLE_REGULAR -> config.style
            "immersive", "flow" -> STYLE_REGULAR
            else -> STYLE_DEFAULT
        }
        config.tagBarAlpha = config.tagBarAlpha.coerceIn(0, 100)
        config.tagSelectedAlpha = config.tagSelectedAlpha.coerceIn(0, 100)
        config.wallpaperAlpha = config.wallpaperAlpha.coerceIn(0, 100)
        config.wallpaperPath = config.wallpaperPath?.takeIf { it.isNotBlank() }
        normalizeWallpaperCrop(config)
        config.cornerScale = config.cornerScale?.coerceIn(0f, 3f)
        return config
    }

    private fun normalizeWallpaperCrop(config: Config) {
        val left = config.wallpaperCropLeft?.coerceIn(0f, 1f)
        val top = config.wallpaperCropTop?.coerceIn(0f, 1f)
        val right = config.wallpaperCropRight?.coerceIn(0f, 1f)
        val bottom = config.wallpaperCropBottom?.coerceIn(0f, 1f)
        if (
            config.wallpaperPath.isNullOrBlank() ||
            left == null || top == null || right == null || bottom == null ||
            right <= left || bottom <= top
        ) {
            config.wallpaperCropLeft = null
            config.wallpaperCropTop = null
            config.wallpaperCropRight = null
            config.wallpaperCropBottom = null
            return
        }
        config.wallpaperCropLeft = left
        config.wallpaperCropTop = top
        config.wallpaperCropRight = right
        config.wallpaperCropBottom = bottom
    }

    private fun normalizeWallpaperPath(path: String?, dir: File): String? {
        val value = path?.takeIf { it.isNotBlank() } ?: return null
        val source = File(value)
        if (!source.isAbsolute) {
            return value
        }
        if (!source.exists() || !source.isFile) {
            return null
        }
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("top_bar_wallpaper.") }
            ?.forEach { it.delete() }
        val suffix = when {
            ImageTypeUtils.isAnimatedImage(source) -> ImageTypeUtils.preferredRasterExtension(source)
            source.extension.isNotBlank() -> source.extension
            else -> "jpg"
        }
        val target = File(dir, "top_bar_wallpaper.$suffix")
        if (source.absolutePath != target.absolutePath) {
            source.copyTo(target, overwrite = true)
        }
        return target.name
    }

    private fun resetActiveIfNeeded(entry: Entry) {
        if (activeDirName(entry.config.isNightMode) == entry.dirName) {
            appCtx.putPrefString(if (entry.config.isNightMode) activeNightKey else activeDayKey, DEFAULT_DIR_NAME)
        }
    }

    private fun localDir(isNight: Boolean, dirName: String): File = typeDir(isNight).getFile(dirName)

    private fun typeDir(isNight: Boolean): File {
        return rootDir.getFile(if (isNight) "night" else "day").apply { mkdirs() }
    }

    private fun defaultName(isNight: Boolean): String {
        return appCtx.getString(if (isNight) R.string.top_bar_night_default_name else R.string.top_bar_day_default_name)
    }
}
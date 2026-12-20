package io.legado.app.help.config

import android.content.Context
import android.net.Uri
import androidx.annotation.Keep
import com.google.gson.reflect.TypeToken
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.UUID

/**
 * 主题级「文件夹封面」（R42 / KitComponentType.FOLDER_COVER；R45 扩展为多图集合 + 模式）。
 *
 * 为什么需要：文件夹在 `FolderMosaic` / `SourceFolderComposeGrid` / `BookshelfScreen` 只有
 * 「单文件夹自定义封面 → 成员拼图/默认图标」两条本地图层，主题套件无法携带全局文件夹封面。
 * 这里提供套件组件级的文件夹封面管理：存储 `externalFiles/folderCovers/{day,night}/<dirName>/`
 * （`folder_cover.json` + 图片集合），选中项记在 PreferKey.folderCoverDay/Night。
 *
 * R45：
 * - 一个包可含多张图（`images` 相对路径有序列表 + `mode` 默认模式 + 可选 `labels` 文案）；
 * - 旧单图包（`images` 为空，仅 `image`）按 1 张集合兼容；
 * - 支持三种展示模式：顺序（按展示序号循环）/ 随机（folderKey 稳定哈希）/ 指定（逐文件夹 → 统一 → 回落顺序）。
 */
object FolderCoverManager {
    const val MODE_SEQUENCE = "sequence"
    const val MODE_RANDOM = "random"
    const val MODE_SPECIFIED = "specified"

    /** R47：公共只读内置合集（12 生肖）固定目录名与内置显示名。 */
    const val DIR_BUILTIN_ZODIAC = "builtin_zodiac"
    const val BUILTIN_ZODIAC_NAME = "十二生肖"

    /** R47：套件配置 dirName 哨兵——显式不使用主题文件夹封面。 */
    const val DIR_NONE = "__none__"

    private const val indexFileName = "folder_covers.json"
    internal const val packageFileName = "folder_cover.json"
    internal val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")
    private val validModes = setOf(MODE_SEQUENCE, MODE_RANDOM, MODE_SPECIFIED)
    private val specifiedMapType = object : TypeToken<Map<String, String>>() {}.type
    private val kitConfigsType = object : TypeToken<Map<String, KitFolderCoverScopes>>() {}.type

    @Volatile
    private var dayCache: List<FolderCover>? = null

    @Volatile
    private var nightCache: List<FolderCover>? = null

    /** R45：逐文件夹指定映射内存缓存（避免封面渲染热路径反复 Gson 解析 pref）。 */
    internal val specifiedMapCache = hashMapOf<Boolean, Map<String, String>>()

    /** R47：套件文件夹封面配置内存缓存（pref JSON 的 Gson 解析结果）。 */
    @Volatile
    internal var kitConfigsCache: Map<String, KitFolderCoverScopes>? = null

    /**
     * 索引「读-改-写」互斥锁。
     */
    internal val indexLock = Any()

    val rootDir: File
        get() = appCtx.externalFiles.getFile("folderCovers")

    internal val tempDir: File
        get() = rootDir.getFile("temp").apply { mkdirs() }

    fun typeDir(isNight: Boolean): File =
        rootDir.getFile(if (isNight) "night" else "day").apply { mkdirs() }

    private fun indexFile(isNight: Boolean): File = typeDir(isNight).getFile(indexFileName)
    private fun prefKey(isNight: Boolean): String = if (isNight) PreferKey.folderCoverNight else PreferKey.folderCoverDay
    private fun modePrefKey(isNight: Boolean): String = if (isNight) PreferKey.folderCoverModeNight else PreferKey.folderCoverModeDay
    internal fun specifiedPrefKey(isNight: Boolean): String = if (isNight) PreferKey.folderCoverSpecifiedNight else PreferKey.folderCoverSpecifiedDay
    internal fun specifiedMapPrefKey(isNight: Boolean): String = if (isNight) PreferKey.folderCoverSpecifiedMapNight else PreferKey.folderCoverSpecifiedMapDay

    fun invalidate() {
        dayCache = null
        nightCache = null
        kitConfigsCache = null
        synchronized(specifiedMapCache) { specifiedMapCache.clear() }
    }

    internal fun loadIndex(isNight: Boolean): List<FolderCover> {
        (if (isNight) nightCache else dayCache)?.let { return it }
        synchronized(indexLock) {
            (if (isNight) nightCache else dayCache)?.let { return it }
            val file = indexFile(isNight)
            val list = if (!file.exists()) {
                emptyList()
            } else {
                GSON.fromJsonArray<FolderCover>(file.readText()).getOrDefault(emptyList())
            }
            if (isNight) nightCache = list else dayCache = list
            return list
        }
    }

    internal fun saveIndex(isNight: Boolean, list: List<FolderCover>) {
        val file = indexFile(isNight)
        file.parentFile?.mkdirs()
        writeJsonFileAtomically(file, GSON.toJson(list))
        if (isNight) nightCache = list else dayCache = list
    }

    fun setSelected(isNight: Boolean, dirName: String?) {
        appCtx.putPrefString(prefKey(isNight), dirName.orEmpty())
    }

    fun selectedDirName(isNight: Boolean): String =
        appCtx.getPrefString(prefKey(isNight)).orEmpty()

    /** R45：当前模式选中的文件夹封面包（同步读内存索引缓存；未选中返回 null）。 */
    fun selectedCover(isNight: Boolean): FolderCover? {
        val dirName = selectedDirName(isNight).takeIf { it.isNotBlank() } ?: return null
        return loadIndex(isNight).firstOrNull { it.dirName == dirName }
    }

    /** R45：当前选中集合的图片数量（模板/长按入口显隐用）。 */
    fun selectedImageCount(isNight: Boolean): Int =
        selectedCover(isNight)?.let { imageFiles(it).size } ?: 0

    /** R45：集合图片列表（旧单图包 `images` 为空时回落 `[image]`）。 */
    fun imageFiles(cover: FolderCover): List<String> =
        cover.images.filter { it.isNotBlank() }.ifEmpty {
            listOf(cover.image.ifBlank { "folder_cover.jpg" })
        }

    /** R45：与 images 对齐的标签列表（缺项用空串，由 UI 以资源占位）。 */
    fun labelsFor(cover: FolderCover): List<String> = alignedLabels(cover.labels, imageFiles(cover).size)

    internal fun alignedLabels(labels: List<String>, count: Int): List<String> =
        List(count) { index -> labels.getOrElse(index) { "" } }

    internal fun normalizeMode(value: String?): String =
        value?.takeIf { it in validModes } ?: MODE_SEQUENCE

    /** R45：生效模式（用户 pref 合法非空优先，否则包默认，非法回落顺序）。 */
    internal fun effectiveModeOf(cover: FolderCover, prefMode: String?): String =
        prefMode?.takeIf { it in validModes } ?: normalizeMode(cover.mode)

    fun effectiveMode(isNight: Boolean): String {
        val cover = selectedCover(isNight) ?: return MODE_SEQUENCE
        return effectiveModeOf(cover, appCtx.getPrefString(modePrefKey(isNight)))
    }

    fun setMode(isNight: Boolean, mode: String?) {
        appCtx.putPrefString(modePrefKey(isNight), mode?.takeIf { it in validModes }.orEmpty())
    }

    fun specifiedGlobal(isNight: Boolean): String =
        appCtx.getPrefString(specifiedPrefKey(isNight)).orEmpty()

    fun setSpecifiedGlobal(isNight: Boolean, imageRelativePath: String?) {
        appCtx.putPrefString(specifiedPrefKey(isNight), imageRelativePath.orEmpty())
    }

    /** R45：逐文件夹指定映射（不可变快照；Gson 解析失败/损坏按空 map 兜底）。 */
    fun specifiedMap(isNight: Boolean): Map<String, String> {
        synchronized(specifiedMapCache) {
            specifiedMapCache[isNight]?.let { return it }
        }
        val raw = appCtx.getPrefString(specifiedMapPrefKey(isNight)).orEmpty()
        val parsed = if (raw.isBlank()) {
            emptyMap()
        } else {
            runCatching { GSON.fromJson<Map<String, String>>(raw, specifiedMapType) }
                .getOrNull()
                ?.filter { it.key.isNotBlank() && it.value.isNotBlank() }
                ?: emptyMap()
        }
        synchronized(specifiedMapCache) { specifiedMapCache[isNight] = parsed }
        return parsed
    }

    /** R45：写/清某个文件夹的指定封面（`imageRelativePath == null` 或空表示恢复自动）。 */
    fun setFolderSpecified(isNight: Boolean, folderKey: String, imageRelativePath: String?) {
        if (folderKey.isBlank()) return
        val current = specifiedMap(isNight)
        val next = current.toMutableMap()
        if (imageRelativePath.isNullOrBlank()) {
            next.remove(folderKey)
        } else {
            next[folderKey] = imageRelativePath
        }
        synchronized(specifiedMapCache) { specifiedMapCache[isNight] = next }
        appCtx.putPrefString(specifiedMapPrefKey(isNight), GSON.toJson(next))
    }

    /**
     * R45：纯函数——按模式为当前文件夹选择集合中的图片相对路径。
     *
     * @param images 集合图片相对路径（有序）
     * @param mode 生效模式（sequence/random/specified）
     * @param folderKey 文件夹稳定 key（随机哈希/逐文件夹指定用）
     * @param folderIndex 页面展示序号（仅顺序及回落用；<0 取首图）
     * @param specifiedGlobal 统一指定图片（specified 模式用；不在 images 中视同未指定）
     * @param specifiedMap 逐文件夹指定映射（specified 模式优先）
     * @return 选中的相对路径；集合为空返回 null
     */
    internal fun resolveImageForFolder(
        images: List<String>,
        mode: String,
        folderKey: String?,
        folderIndex: Int,
        specifiedGlobal: String? = null,
        specifiedMap: Map<String, String> = emptyMap()
    ): String? {
        if (images.isEmpty()) return null
        val count = images.size
        fun sequential(): String = images[if (folderIndex >= 0) folderIndex % count else 0]
        return when (mode) {
            MODE_SPECIFIED -> {
                val perFolder = folderKey?.let { specifiedMap[it] }
                when {
                    perFolder != null && images.contains(perFolder) -> perFolder
                    specifiedGlobal != null && images.contains(specifiedGlobal) -> specifiedGlobal
                    else -> sequential()
                }
            }
            MODE_RANDOM -> {
                val key = folderKey.orEmpty()
                val index = (key.hashCode() and Int.MAX_VALUE) % count
                images[index]
            }
            else -> sequential()
        }
    }

    fun coverFile(cover: FolderCover): File {
        val dir = typeDir(cover.isNight).getFile(cover.dirName)
        val image = cover.image.ifBlank { "folder_cover.jpg" }
        return dir.getFile(image)
    }

    /**
     * R45：解析包内相对路径图片（拒绝绝对路径/`..` 越界出包目录，沿用 CoverCollectionManager 同口径）。
     */
    fun coverFile(cover: FolderCover, relativePath: String): File? {
        val normalized = relativePath.replace('\\', '/').trim().trimStart('/')
        if (normalized.isBlank()) return null
        if (File(normalized).isAbsolute) return null
        val dir = typeDir(cover.isNight).getFile(cover.dirName)
        val root = dir.canonicalFile
        val target = File(root, normalized).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return null
        return target.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * UI 渲染热路径：同步读内存缓存索引（未选中/目录或图片缺失返回 null）。
     * 供 FolderMosaic / SourceFolderComposeGrid / BookshelfScreen 统一取当前模式文件夹封面。
     */
    fun currentCoverPath(isNight: Boolean): String? = currentCoverPath(isNight, null, -1)

    /**
     * R47：按 folderKey 与展示序号，依据当前生效套件（套件显式配置 > 套件 binding > 全局默认）解析封面绝对路径。
     * 解析图缺失时回退集合中首个存在文件；无有效图返回 null（UI 回落拼图/图标）。
     */
    fun currentCoverPath(isNight: Boolean, folderKey: String?, folderIndex: Int): String? {
        val eff = effectiveConfig(isNight)
        val cover = eff.cover ?: return null
        val images = imageFiles(cover)
        if (images.isEmpty()) return null
        val relative = resolveImageForFolder(
            images = images,
            mode = eff.mode,
            folderKey = folderKey,
            folderIndex = folderIndex,
            specifiedGlobal = if (eff.mode == MODE_SPECIFIED) eff.specifiedGlobal else null,
            specifiedMap = if (eff.mode == MODE_SPECIFIED) eff.specifiedMap else emptyMap()
        )
        val chosen = relative?.let { coverFile(cover, it) }
        if (chosen != null) return chosen.absolutePath
        // 解析图缺失/非法：回退集合中首个有效图
        return images.firstNotNullOfOrNull { coverFile(cover, it)?.absolutePath }
    }

    // ===================== R47：按主题套件绑定配置 =====================

    /** R47：当前生效套件 id（未设置时视为内置「默认」主题卡）。 */
    fun activeKitId(): String {
        return appCtx.getPrefString(PreferKey.currentAppearanceKitId)
            ?.takeIf { it.isNotBlank() }
            ?: AppearanceKitManager.KIT_DEFAULT_THEME
    }

    internal fun loadKitConfigs(): Map<String, KitFolderCoverScopes> {
        kitConfigsCache?.let { return it }
        synchronized(indexLock) {
            kitConfigsCache?.let { return it }
            val raw = appCtx.getPrefString(PreferKey.folderCoverKitConfigs).orEmpty()
            val parsed = if (raw.isBlank()) {
                emptyMap()
            } else {
                runCatching { GSON.fromJson<Map<String, KitFolderCoverScopes>>(raw, kitConfigsType) }
                    .getOrNull()
                    ?.filter { it.key.isNotBlank() }
                    ?: emptyMap()
            }
            kitConfigsCache = parsed
            return parsed
        }
    }

    private fun saveKitConfigs(map: Map<String, KitFolderCoverScopes>) {
        appCtx.putPrefString(PreferKey.folderCoverKitConfigs, GSON.toJson(map))
        kitConfigsCache = map
    }

    /** 套件某模式的显式配置；null 表示该套件尚无配置记录（回落 binding/全局）。 */
    fun kitConfig(kitId: String, isNight: Boolean): KitFolderCoverConfig? {
        if (kitId.isBlank()) return null
        val scopes = loadKitConfigs()[kitId] ?: return null
        return if (isNight) scopes.night else scopes.day
    }

    fun setKitConfig(kitId: String, isNight: Boolean, config: KitFolderCoverConfig) {
        if (kitId.isBlank()) return
        synchronized(indexLock) {
            val map = loadKitConfigs().toMutableMap()
            val old = map[kitId] ?: KitFolderCoverScopes()
            map[kitId] = if (isNight) old.copy(night = config) else old.copy(day = config)
            saveKitConfigs(map)
        }
    }

    /** 套件套件在任一模式引用某目录（管理页删除合集/引用统计用）。 */
    fun kitConfigsReferencing(dirName: String): Set<String> {
        if (dirName.isBlank()) return emptySet()
        return loadKitConfigs().filterValues { scopes ->
            scopes.day.dirName == dirName || scopes.night.dirName == dirName
        }.keys
    }

    /**
     * R47：仅当该套件从未有过配置记录时，以套件 binding 引用种子日/夜配置（mode 留空=合集默认）。
     * 已有显式配置（含「跟随全局」dirName="" /「不使用」DIR_NONE）不覆盖。
     */
    fun ensureKitConfigFromBinding(kitId: String, dayDir: String?, nightDir: String?) {
        if (kitId.isBlank()) return
        synchronized(indexLock) {
            val map = loadKitConfigs()
            if (map.containsKey(kitId)) return
            val cleanDay = dayDir?.takeIf { it.isNotBlank() }.orEmpty()
            val cleanNight = nightDir?.takeIf { it.isNotBlank() }.orEmpty()
            if (cleanDay.isBlank() && cleanNight.isBlank()) return
            val next = map.toMutableMap()
            next[kitId] = KitFolderCoverScopes(
                day = KitFolderCoverConfig(dirName = cleanDay),
                night = KitFolderCoverConfig(dirName = cleanNight)
            )
            saveKitConfigs(next)
        }
    }

    /**
     * 纯函数：解析套件某模式最终选中的合集目录名。
     * config 缺失 → bindingDir → globalDir；config.dirName 空 → globalDir；DIR_NONE → null。
     */
    internal fun resolveSelectedDir(
        config: KitFolderCoverConfig?,
        bindingDir: String?,
        globalDir: String?
    ): String? {
        if (config == null) {
            return bindingDir?.takeIf { it.isNotBlank() } ?: globalDir?.takeIf { it.isNotBlank() }
        }
        return when {
            config.dirName == DIR_NONE -> null
            config.dirName.isNotBlank() -> config.dirName
            else -> globalDir?.takeIf { it.isNotBlank() }
        }
    }

    /**
     * 纯函数：解析生效模式。套件作用域：套件显式合法 mode 优先，否则合集默认；
     * 全局作用域：全局 mode pref（合法）优先，否则合集默认。
     */
    internal fun resolveScopeMode(
        fromKit: Boolean,
        kitMode: String?,
        collectionDefault: String?,
        globalModePref: String?
    ): String {
        if (fromKit) {
            kitMode?.takeIf { it in validModes }?.let { return it }
            return normalizeMode(collectionDefault)
        }
        globalModePref?.takeIf { it in validModes }?.let { return it }
        return normalizeMode(collectionDefault)
    }

    /** 纯函数：按作用域取统一指定与逐文件夹指定（套件作用域读套件配置，否则读全局 prefs）。 */
    internal fun resolveScopeSpecified(
        fromKit: Boolean,
        config: KitFolderCoverConfig?,
        globalGlobal: String,
        globalMap: Map<String, String>
    ): Pair<String, Map<String, String>> {
        return if (fromKit) {
            (config?.specifiedGlobal.orEmpty()) to (config?.specifiedMap ?: emptyMap())
        } else {
            globalGlobal to globalMap
        }
    }

    data class EffectiveConfig(
        val cover: FolderCover?,
        val dirName: String?,
        val mode: String,
        val fromKit: Boolean,
        val specifiedGlobal: String,
        val specifiedMap: Map<String, String>
    )

    /** R47：同步解析某套件（默认当前生效套件）某模式的最终文件夹封面配置（渲染热路径/UI 摘要共用）。 */
    fun effectiveConfig(isNight: Boolean, kitId: String? = activeKitId()): EffectiveConfig {
        val kid = kitId?.takeIf { it.isNotBlank() }
        val config = kid?.let { kitConfig(it, isNight) }
        val bindingDir = kid?.let { AppearanceKitManager.kitFolderCoverDir(it, isNight) }
        val globalDir = selectedDirName(isNight).takeIf { it.isNotBlank() }
        val dir = resolveSelectedDir(config, bindingDir, globalDir)
        val fromKit = when {
            config != null && config.dirName.isNotBlank() && config.dirName != DIR_NONE -> true
            config == null && !bindingDir.isNullOrBlank() -> true
            else -> false
        }
        val cover = dir?.let { d -> loadIndex(isNight).firstOrNull { it.dirName == d } }
        val mode = resolveScopeMode(
            fromKit = fromKit,
            kitMode = config?.takeIf { fromKit }?.mode,
            collectionDefault = cover?.mode,
            globalModePref = appCtx.getPrefString(modePrefKey(isNight))
        )
        val kitCfg = config?.takeIf { fromKit }
        val (sg, sm) = resolveScopeSpecified(fromKit, kitCfg, specifiedGlobal(isNight), specifiedMap(isNight))
        return EffectiveConfig(
            cover = cover,
            dirName = cover?.dirName,
            mode = mode,
            fromKit = fromKit,
            specifiedGlobal = sg,
            specifiedMap = sm
        )
    }

    /** 有效合集图片数（长按指定入口显隐用）。 */
    fun effectiveImageCount(isNight: Boolean, kitId: String? = activeKitId()): Int =
        effectiveConfig(isNight, kitId).cover?.let { imageFiles(it).size } ?: 0

    /** R47：写指定封面到当前生效作用域（套件作用域写套件配置；全局作用域写全局 pref）。 */
    fun setFolderSpecifiedScoped(
        isNight: Boolean,
        folderKey: String,
        relativePath: String?,
        kitId: String? = activeKitId()
    ) {
        if (folderKey.isBlank()) return
        val eff = effectiveConfig(isNight, kitId)
        val kid = kitId?.takeIf { it.isNotBlank() }
        if (eff.fromKit && kid != null) {
            val cfg = kitConfig(kid, isNight) ?: KitFolderCoverConfig(dirName = eff.dirName.orEmpty())
            val nextMap = cfg.specifiedMap.toMutableMap()
            if (relativePath.isNullOrBlank()) nextMap.remove(folderKey) else nextMap[folderKey] = relativePath
            setKitConfig(kid, isNight, cfg.copy(specifiedMap = nextMap))
        } else {
            setFolderSpecified(isNight, folderKey, relativePath)
        }
    }

    /**
     * 文件夹封面优先级（纯函数，可单测）：单文件夹自定义封面 > 主题文件夹封面 > null（回落成员拼图/默认图标）。
     * 三页（书架 FolderMosaic/GroupCover、发现/订阅 FolderMosaic、书源/订阅 SourceFolderCover）共用同一判据。
     */
    internal fun resolveFolderCoverPath(customCover: String?, themeFolderCover: String?): String? =
        customCover?.takeIf { it.isNotBlank() } ?: themeFolderCover?.takeIf { it.isNotBlank() }

    suspend fun loadEntries(isNight: Boolean): List<Entry> = withContext(IO) {
        loadIndex(isNight).sortedByDescending { it.updatedAt }.map { entryOf(it) }
    }

    suspend fun selectedEntry(isNight: Boolean): Entry? = withContext(IO) {
        selectedCover(isNight)?.let { entryOf(it) }
    }

    suspend fun localEntryForKit(isNight: Boolean, dirName: String, name: String): Entry? = withContext(IO) {
        loadIndex(isNight).firstOrNull { it.dirName == dirName || it.name == name }?.let { entryOf(it) }
    }

    internal fun entryOf(cover: FolderCover): Entry =
        Entry(cover, typeDir(cover.isNight).getFile(cover.dirName))

    /** R47：按 FolderCover 构造本地条目（套件导出/UI 详情复用）。 */
    fun entryFor(cover: FolderCover): Entry = entryOf(cover)

    /** R47：清空某模式的全局默认文件夹封面选择/模式/统一指定/逐文件夹指定。 */
    fun clearGlobalSelection(isNight: Boolean) {
        setSelected(isNight, null)
        setMode(isNight, null)
        setSpecifiedGlobal(isNight, null)
        synchronized(specifiedMapCache) { specifiedMapCache[isNight] = emptyMap() }
        appCtx.putPrefString(specifiedMapPrefKey(isNight), "")
    }

    /**
     * R45/R47：导入文件夹封面包。
     * @param allowBuiltin 仅套件/内置资产导入路径可传 true；包内声明 `builtin=true` 时按固定 dirName 覆盖式重建只读内置合集。
     */
    suspend fun importZip(
        zipFile: File,
        isNight: Boolean,
        allowBuiltin: Boolean = false
    ): Entry = withContext(IO) {
        val unzipDir = tempDir.getFile("import_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        try {
            ZipUtils.unZipToPath(zipFile, unzipDir)
            val packageFile = unzipDir.walkTopDown().firstOrNull { it.isFile && it.name == packageFileName }
            val packageRoot = packageFile?.parentFile ?: unzipDir
            val raw = packageFile
                ?.let { GSON.fromJsonObject<FolderCover>(it.readText()).getOrNull() }
                ?: FolderCover(
                    name = zipFile.nameWithoutExtension.ifBlank { "文件夹封面" },
                    isNight = isNight,
                    updatedAt = System.currentTimeMillis()
                )
            val night = raw.isNight.takeIf { packageFile != null } ?: isNight
            val builtin = allowBuiltin && raw.builtin
            val baseName = if (builtin) {
                raw.name.ifBlank { BUILTIN_ZODIAC_NAME }
            } else {
                raw.name.ifBlank { zipFile.nameWithoutExtension.ifBlank { "文件夹封面" } }
            }
            val baseDirName = raw.dirName.ifBlank { baseName.normalizeFileName() }
                .ifBlank { "folder_cover_${System.currentTimeMillis()}" }
            val dirName = if (builtin) baseDirName else uniqueDirName(night, baseDirName)
            val parentDir = typeDir(night)
            // 内置合集覆盖式重建：先写临时目录，再替换旧目录（先删旧再改名，保证固定目录名稳定）
            val targetDir = if (builtin) {
                parentDir.getFile(".tmp_${dirName}_${System.currentTimeMillis()}").apply {
                    if (exists()) FileUtils.delete(this, deleteRootDir = true)
                    mkdirs()
                }
            } else {
                parentDir.getFile(dirName).apply {
                    if (!exists()) mkdirs()
                }
            }
            val rootCanonical = packageRoot.canonicalFile

            val exportedImages = mutableListOf<String>()
            val declaredImages = raw.images.filter { it.isNotBlank() }
            if (declaredImages.isNotEmpty()) {
                declaredImages.forEach { value ->
                    val source = resolvePackageFile(packageRoot, value) ?: return@forEach
                    val srcCanonical = source.canonicalFile
                    val rel = srcCanonical.relativeTo(rootCanonical).path
                        .replace(File.separatorChar, '/')
                        .trim('/')
                    if (rel.isBlank() || rel.split('/').any { it == ".." }) return@forEach
                    val dst = targetDir.getFile(rel)
                    dst.parentFile?.mkdirs()
                    srcCanonical.copyTo(dst, overwrite = true)
                    exportedImages.add(rel)
                }
            }
            var singleImageName = ""
            if (exportedImages.isEmpty()) {
                val imageSource = resolvePackageFile(packageRoot, raw.image)
                    ?: unzipDir.walkTopDown().firstOrNull {
                        it.isFile && it.extension.lowercase() in imageExtensions
                    }
                if (imageSource == null || !imageSource.isFile) {
                    if (builtin) FileUtils.delete(targetDir, deleteRootDir = true)
                    throw IllegalArgumentException("文件夹封面包内缺少图片")
                }
                val ext = imageSource.extension.lowercase().ifBlank { "jpg" }
                singleImageName = "folder_cover.$ext"
                imageSource.copyTo(targetDir.getFile(singleImageName), overwrite = true)
            }
            if (builtin) {
                val finalDir = parentDir.getFile(dirName).apply {
                    if (exists()) FileUtils.delete(this, deleteRootDir = true)
                }
                if (!targetDir.renameTo(finalDir)) {
                    copyDirectory(targetDir, finalDir)
                    FileUtils.delete(targetDir, deleteRootDir = true)
                }
            }
            val cover = if (exportedImages.isEmpty()) {
                FolderCover(
                    id = UUID.randomUUID().toString(),
                    name = baseName,
                    dirName = dirName,
                    isNight = night,
                    image = singleImageName,
                    images = emptyList(),
                    builtin = builtin,
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                raw.copy(
                    id = UUID.randomUUID().toString(),
                    name = baseName,
                    dirName = dirName,
                    isNight = night,
                    image = exportedImages.first(),
                    images = exportedImages,
                    mode = normalizeMode(raw.mode),
                    labels = raw.labels,
                    builtin = builtin,
                    updatedAt = System.currentTimeMillis()
                )
            }
            synchronized(indexLock) {
                val list = loadIndex(night).toMutableList()
                list.removeAll { it.dirName == dirName || it.id == cover.id }
                list.add(cover)
                saveIndex(night, list)
            }
            entryOf(cover)
        } finally {
            FileUtils.delete(unzipDir, deleteRootDir = true)
        }
    }

    private fun copyDirectory(src: File, dst: File) {
        dst.mkdirs()
        src.listFiles()?.forEach { child ->
            val target = File(dst, child.name)
            if (child.isDirectory) copyDirectory(child, target) else child.copyTo(target, overwrite = true)
        }
    }

    suspend fun exportZip(entry: Entry): File = FolderCoverEditOps.exportZip(entry)

    // ===================== R47：合集图片编辑（实现见 FolderCoverEditOps） =====================

    suspend fun createCollection(context: Context, name: String, isNight: Boolean, uris: List<Uri>): Entry =
        FolderCoverEditOps.createCollection(context, name, isNight, uris)

    suspend fun addImagesToCollection(context: Context, entry: Entry, uris: List<Uri>): Entry =
        FolderCoverEditOps.addImagesToCollection(context, entry, uris)

    suspend fun replaceImageInCollection(context: Context, entry: Entry, index: Int, uri: Uri): Entry =
        FolderCoverEditOps.replaceImageInCollection(context, entry, index, uri)

    suspend fun deleteImageFromCollection(entry: Entry, index: Int): Entry =
        FolderCoverEditOps.deleteImageFromCollection(entry, index)

    suspend fun moveImageInCollection(entry: Entry, from: Int, to: Int): Entry =
        FolderCoverEditOps.moveImageInCollection(entry, from, to)

    suspend fun setImageLabel(entry: Entry, index: Int, label: String): Entry =
        FolderCoverEditOps.setImageLabel(entry, index, label)

    suspend fun renameCollection(entry: Entry, name: String): Entry =
        FolderCoverEditOps.renameCollection(entry, name)

    suspend fun deleteLocal(entry: Entry) = FolderCoverEditOps.deleteLocal(entry)

    /** R45：清理指定前缀的本地文件夹封面目录/索引项（保留 keepDirNames 引用），返回清理数量。 */
    suspend fun pruneUnreferencedLocalDirs(isNight: Boolean, keepDirNames: Set<String>, dirNamePrefix: String): Int =
        FolderCoverEditOps.pruneUnreferencedLocalDirs(isNight, keepDirNames, dirNamePrefix)

    internal fun uniqueDirName(isNight: Boolean, preferred: String): String {
        val clean = preferred.normalizeFileName().ifBlank { "folder_cover_${System.currentTimeMillis()}" }
        val existing = loadIndex(isNight).mapTo(hashSetOf()) { it.dirName }
        if (clean !in existing && !typeDir(isNight).getFile(clean).exists()) return clean
        var index = 1
        while (true) {
            val candidate = "${clean}_$index"
            if (candidate !in existing && !typeDir(isNight).getFile(candidate).exists()) return candidate
            index++
        }
    }

    /** 只接受包根之内真实文件，拒绝绝对路径/`../` 逃逸（与 CoverCollectionManager 同口径）。 */
    private fun resolvePackageFile(packageRoot: File, value: String): File? {
        val normalized = value.replace('\\', '/').trim('/').takeIf { it.isNotBlank() } ?: return null
        if (File(normalized).isAbsolute) return null
        val root = packageRoot.canonicalFile
        val target = File(root, normalized).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return null
        return target.takeIf { it.isFile }
    }

    data class Entry(
        val cover: FolderCover,
        val localDir: File? = null
    ) {
        val dirName: String get() = cover.dirName
    }

    @Keep
    data class FolderCover(
        val id: String = "",
        val name: String = "",
        val dirName: String = "",
        val isNight: Boolean = false,
        val image: String = "folder_cover.jpg",
        /** R45：多图集合相对路径有序列表；空=旧单图包兼容（按 image 处理）。 */
        val images: List<String> = emptyList(),
        /** R45：包默认展示模式（sequence/random/specified）。 */
        val mode: String = MODE_SEQUENCE,
        /** R45：与 images 对齐的可选标签（如 12 生肖名）；缺项由 UI 以资源占位。 */
        val labels: List<String> = emptyList(),
        /** R47：公共只读内置合集（12 生肖）不可编辑/删除，仅可恢复重建。 */
        val builtin: Boolean = false,
        val updatedAt: Long = 0L
    )

    /** R47：套件某模式的文件夹封面配置。dirName ""=跟随全局默认；DIR_NONE=不使用；否则指定合集目录。 */
    @Keep
    data class KitFolderCoverConfig(
        val dirName: String = "",
        /** 空=合集默认 mode；合法值=该套件显式顺序/随机/指定。 */
        val mode: String = "",
        val specifiedGlobal: String = "",
        val specifiedMap: Map<String, String> = emptyMap()
    )

    @Keep
    data class KitFolderCoverScopes(
        val day: KitFolderCoverConfig = KitFolderCoverConfig(),
        val night: KitFolderCoverConfig = KitFolderCoverConfig()
    )
}

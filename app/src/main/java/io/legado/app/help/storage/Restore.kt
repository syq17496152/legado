package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst.androidId
import io.legado.app.constant.AppLog
import kotlinx.coroutines.CancellationException
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterRelation
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.CoverGalleryGroup
import io.legado.app.data.entities.CoverGalleryImage
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.writeTextAtomically
import io.legado.app.help.source.SourceQueryCache
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookHighlight
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.data.entities.ReadAloudBgmGroup
import io.legado.app.data.entities.ReadAloudBgmTrack
import io.legado.app.data.entities.ReadRecord
import io.legado.app.data.entities.ReadRecordDetail
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.SceneBookmark
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.upType
import io.legado.app.help.config.FontQuotaPolicy
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadBookFontResolver
import io.legado.app.help.config.ThemeConfig
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.tv.TvChannelConfig
import io.legado.app.model.tv.TvChannelStore
import io.legado.app.model.tv.TvChannelValidator
import io.legado.app.ui.book.read.config.HighlightRuleStore
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getSharedPreferences
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.openInputStream
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay

import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream

/**
 * 恢复
 */
object Restore {

    private const val TAG = "Restore"

    /**
     * 备份包「已知条目」清单（单源＝`BackupSelectorConfig.allItems`）。
     *
     * 供 [BackupPackageValidator] 判断包内出现的条目是否被写坏 —— 从配置**派生**而非另抄一份，
     * 避免与「备份写出清单 / 恢复读取清单」形成三处漂移（本项目已多次踩过该类隐性缺陷）。
     * ⚠️ 必须含**全部类别**（`.json` 数据 + 目录 `bg`/`book_cache`/封面图集 + XML 配置）：
     * 若只取 `.json`，则"用户只勾非 JSON 类目"的合法包会因"一条已知条目都没有"被判空包而**整体拒绝**
     * （[BackupPackageValidator] 内部再按扩展名决定是否做内容解析判定）。
     */
    private val knownBackupEntries: List<String> by lazy {
        BackupSelectorConfig.allItems.map { it.fileName }
    }

    /**
     * 恢复（本地文件）。
     * R9：把「清空工作目录 + 解压」与「落库」整体纳入跨流程共享锁，
     * 避免恢复过程中被并发备份（或另一条恢复）清空工作目录。
     */
    suspend fun restore(context: Context, uri: Uri) {
        LogUtils.d(TAG, "开始恢复备份 uri:$uri")
        restoreAll {
            kotlin.runCatching {
                FileUtils.delete(Backup.backupPath)
                if (uri.isContentScheme()) {
                    DocumentFile.fromSingleUri(context, uri)!!.openInputStream()!!.use {
                        ZipUtils.unZipToPath(it, Backup.backupPath)
                    }
                } else {
                    ZipUtils.unZipToPath(File(uri.path!!), Backup.backupPath)
                }
            }.onFailure {
                AppLog.put("复制解压文件出错\n${it.localizedMessage}", it)
            }.isSuccess
        }
    }

    /**
     * 恢复全流程入口（R9）：准备阶段与落库同处一个临界区。
     *
     * 云存储 / WebDAV / 本地文件三条恢复入口统一走此入口，保证「清空+解压+落库」全过程互斥。
     *
     * @param prepare 准备阶段（清理工作目录 + 解压/下载落盘）；返回 false 表示准备失败，不再落库
     */
    suspend fun restoreAll(prepare: suspend () -> Boolean) {
        BackupRestoreLock.withStorageLock {
            if (!prepare()) return@withStorageLock
            kotlin.runCatching {
                // 只有真正落库成功才更新「最近备份时间」：包校验失败会 return false，
                // 若仍更新时间会让自动备份 24h 内误判「已有备份」而静默跳过。
                if (restoreUnlocked(Backup.backupPath)) {
                    LocalConfig.lastBackup = System.currentTimeMillis()
                }
            }.onFailure {
                appCtx.toastOnUi("恢复备份出错\n${it.localizedMessage}")
                AppLog.put("恢复备份出错\n${it.localizedMessage}", it)
            }
        }
    }

    /**
     * 工作目录已就绪时的落库入口（对外唯一加锁入口）。
     * 注意：临界区内禁止再调用本方法（`Mutex` 不可重入）。
     */
    suspend fun restoreLocked(path: String) {
        BackupRestoreLock.withStorageLock {
            restoreUnlocked(path)
        }
    }

    /**
     * 未加锁的落库实现：仅供 [restoreAll] / [restoreLocked] 在持有共享锁时调用。
     *
     * R10（本轮）：落库**前置校验**包完整性 —— 否则缺文件的包会走"逐条目静默跳过"，
     * 用户拿到「恢复成功」却是半恢复（书架等主数据没进来，且无从判断少了什么）。
     * 校验不通过直接中止（**不动库**），给用户可读回执以便换包重试。
     */
    private suspend fun restoreUnlocked(path: String): Boolean {
        val report = BackupPackageValidator.validate(File(path), knownBackupEntries)
        if (!report.ok) {
            appCtx.toastOnUi("备份包异常（${report.describe()}），已中止恢复以免数据半恢复")
            AppLog.put(
                "备份包校验未通过，中止恢复：存在已知条目=${report.present.size} 损坏=${report.malformed}"
            )
            return false
        }
        // T1-44：落库前开恢复日记 —— 中途失败会保留 PENDING + 已应用条目（可诊断、可安全重试）
        RestoreJournal.begin(appCtx.filesDir)
        try {
            restore(path)
            RestoreJournal.commit(appCtx.filesDir)
        } catch (e: Throwable) {
            val applied = RestoreJournal.read(appCtx.filesDir)?.appliedEntries?.size ?: 0
            AppLog.put("恢复中断：已保留恢复日记（PENDING，已应用 $applied 项）", e)
            throw e
        }
        return true
    }

    /**
     * TV 频道配置恢复（Phase 4.4）：`tv/channels.json` 按频道 id + 频道级 `updatedAt` 合并，
     * 新者胜、单侧独有保留；写入仍走原子替换。包内缺失/损坏时跳过（不阻断整包恢复）。
     */
    internal suspend fun restoreTvChannels(path: String) {
        val file = File(path, "tv/channels.json")
        if (!file.isFile) return
        val remote = runCatching {
            GSON.fromJson(file.readText(), TvChannelConfig::class.java)
        }.getOrNull() ?: run {
            AppLog.put("TV 频道配置解析失败，已跳过（不中断恢复）")
            return
        }
        val store = TvChannelStore(File(appCtx.filesDir, "tv/channels.json"))
        val merged = TvChannelValidator.merge(store.load(), remote)
            .copy(updatedAt = System.currentTimeMillis())
        store.save(merged)
    }

    private suspend fun restore(path: String) {        val aes = BackupAES()
        fileToListT<Book>(path, "bookshelf.json")?.let {
            it.forEach { book ->
                book.upType()
            }
            it.filter { book -> book.isLocal }
                .forEach { book ->
                    book.coverUrl = LocalBook.getCoverPath(book)
                }
            val ignoreLocalBook = BackupConfig.ignoreLocalBook
            val backupBooks = it.filterNot { book -> ignoreLocalBook && book.isLocal }
            // W3-4.6（D11）：按 (name,author) 归组后再落库 —— 同一作品的多个书源版本只留一条书架记录，
            // 本地进度不旧时只补元数据（原实现逐条 update 会把本地新进度覆盖回备份旧值）。
            val localBooks = withContext(IO) { appDb.bookDao.all }
            val plan = BookRestorePlanner.plan(backupBooks, localBooks)
            withContext(IO) {
                if (plan.toUpdate.isNotEmpty()) {
                    appDb.bookDao.update(*plan.toUpdate.toTypedArray())
                }
                if (plan.metadataUpdates.isNotEmpty()) {
                    appDb.bookDao.update(*plan.metadataUpdates.toTypedArray())
                }
                if (plan.toInsert.isNotEmpty()) {
                    appDb.bookDao.insert(*plan.toInsert.toTypedArray())
                }
            }
            AppLog.put("恢复书架：${plan.summary}")
        }
        fileToListT<Bookmark>(path, "bookmark.json")?.let {
            withContext(IO) { appDb.bookmarkDao.insert(*it.toTypedArray()) }
        }
        // B2.5：手动划线导入（insert 为 REPLACE → 幂等，重复恢复不会产生重复记录）
        fileToListT<BookHighlight>(path, "highlights.json")?.let {
            withContext(IO) { appDb.bookHighlightDao.insert(*it.toTypedArray()) }
        }
        // W8 9.5 / REQ-33：名场面书签还原（`@Insert(REPLACE)` ⇒ 幂等；旧备份无该文件时静默跳过）。
        // 描述与标签是库内字段，随行一起回填 ⇒ 恢复后 AI 描述保留。
        fileToListT<SceneBookmark>(path, "sceneBookmarks.json")?.let { list ->
            withContext(IO) { list.forEach { appDb.sceneBookmarkDao.insert(it) } }
        }
        // NEW-50（2026-10-16）：书角角色 → 角色关系。**顺序不可颠倒**：`book_character_relations`
        // 对 `book_characters` 有 FK+CASCADE，先插关系会因父行缺失抛 SQLiteConstraintException；
        // 关系侧再按「库内现存角色 id」过滤，防「只勾选关系」或旧包缺角色时插入悬空外键。
        // 两侧均为 `@Insert(REPLACE)` ⇒ 幂等，重复恢复不产生重复行。
        fileToListT<BookCharacter>(path, "bookCharacters.json")?.let { list ->
            withContext(IO) { list.forEach { appDb.bookCharacterDao.insertCharacter(it) } }
        }
        fileToListT<BookCharacterRelation>(path, "bookCharacterRelations.json")?.let { list ->
            withContext(IO) {
                val aliveIds = appDb.bookCharacterDao.allCharacters().mapTo(mutableSetOf()) { it.id }
                list.filter { it.fromCharacterId in aliveIds && it.toCharacterId in aliveIds }
                    .forEach { appDb.bookCharacterDao.insertRelation(it) }
            }
        }
        // R8（B2，2026-09-23）：自动任务规则导入（autoTaskRuleDao 亦为 REPLACE ⇒ 幂等）。
        // 恢复后**必须立即重排**：否则规则已在库里但系统闹钟未建立，用户会以为「恢复了却不跑」。
        // 旧备份不含该文件时 fileToListT 返回 null ⇒ 静默跳过（不报错）。
        fileToListT<io.legado.app.model.AutoTaskRule>(path, "autoTask.json")?.let {
            withContext(IO) { appDb.autoTaskRuleDao.insert(*it.toTypedArray()) }
            io.legado.app.model.AutoTask.refreshSchedule()
        }
        fileToListT<BookGroup>(path, "bookGroup.json")?.let {
            withContext(IO) { appDb.bookGroupDao.insert(*it.toTypedArray()) }
        }
        fileToListT<BookSource>(path, "bookSource.json")?.let {
            withContext(IO) { appDb.bookSourceDao.insert(*it.toTypedArray()) }
            // R18（B4）：写源入口 ④备份恢复（书源）—— 使查询缓存整体失效
            SourceQueryCache.invalidate()
        } ?: run {
            val bookSourceFile = File(path, "bookSource.json")
            if (bookSourceFile.exists()) {
                // 旧格式兜底（best-effort）：旧包里的 bookSource.json 可能不是数组（单对象），
                // ImportOldData 抛 ClassCastException / 缺字段异常 ⇒ 若不隔离，会中断**已经应用半程**的恢复。
                // 与选角模板/正文缓存同口径：单个旧文件解析失败只留痕，不阻断整包恢复。
                legacyBookSourceImportOutcome {
                    ImportOldData.importOldSource(bookSourceFile.readText())
                }?.let {
                    AppLog.put("旧格式书源导入失败，已跳过（不中断恢复）", it)
                }
            }
        }
        fileToListT<RssSource>(path, "rssSources.json")?.let {
            withContext(IO) { appDb.rssSourceDao.insert(*it.toTypedArray()) }
            // R18（B4）：写源入口 ④备份恢复（订阅源）
            SourceQueryCache.invalidate()
        }
        // TV 版 V1（Phase 4.4）：频道配置恢复 —— 按频道 id + updatedAt 合并（REQ-20），
        // 缺失该文件（旧包/未勾选）时静默跳过，不阻断整包恢复。
        restoreTvChannels(path)
        fileToListT<RssStar>(path, "rssStar.json")?.let {
            withContext(IO) { appDb.rssStarDao.insert(*it.toTypedArray()) }
        }
        // W4 / REQ-17（AD-08）：订阅已读记录还原（四处同名同文件铁律的第 ② 处）
        // 说明：Dao 的 insertRecord 为 `@Insert(onConflict = IGNORE)` ⇒ 已存在的记录不会被覆盖
        //（恢复语义：只补回缺失的已读状态，不推翻本机更新的阅读进度）。
        fileToListT<RssReadRecord>(path, "rssReadRecord.json")?.let {
            withContext(IO) { appDb.rssReadRecordDao.insertRecord(*it.toTypedArray()) }
        }
        fileToListT<ReplaceRule>(path, "replaceRule.json")?.let {
            withContext(IO) { appDb.replaceRuleDao.insert(*it.toTypedArray()) }
        }
        fileToListT<SearchKeyword>(path, "searchHistory.json")?.let {
            withContext(IO) { appDb.searchKeywordDao.insert(*it.toTypedArray()) }
        }
        fileToListT<RuleSub>(path, "sourceSub.json")?.let {
            withContext(IO) { appDb.ruleSubDao.insert(*it.toTypedArray()) }
        }
        fileToListT<TxtTocRule>(path, "txtTocRule.json")?.let {
            withContext(IO) { appDb.txtTocRuleDao.insert(*it.toTypedArray()) }
        }
        fileToListT<HttpTTS>(path, "httpTTS.json")?.let {
            withContext(IO) { appDb.httpTTSDao.insert(*it.toTypedArray()) }
        }
        // E3/F-1：选角模板恢复（Dao insert=REPLACE 追加式幂等）；异常隔离防单文件损坏中断 restoreLocked
        fileToListT<io.legado.app.data.entities.TtsCastingTemplate>(path, "ttsCastingTemplates.json")?.let {
            try {
                withContext(IO) { appDb.ttsCastingTemplateDao.insert(*it.toTypedArray()) }
                // 恢复后失效激活快照（热生效，无需重启）
                io.legado.app.help.readaloud.casting.TtsCastingStore.invalidateSnapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("选角模板恢复失败，已跳过：${e.message}")
            }
        }
        fileToListT<DictRule>(path, "dictRule.json")?.let {
            withContext(IO) { appDb.dictRuleDao.insert(*it.toTypedArray()) }
        }
        fileToListT<KeyboardAssist>(path, "keyboardAssists.json")?.let {
            // 先删后建必须同事务：两步之间若被取消/写盘失败，用户既有配置会被永久清空。
            // 用 room-ktx 的挂起事务（deleteAll 是 suspend，不能放进 runInTransaction）。
            appDb.withTransaction {
                appDb.keyboardAssistsDao.deleteAll()
                appDb.keyboardAssistsDao.insert(*it.toTypedArray())
            }
        }
        fileToListT<ReadRecord>(path, "readRecord.json")?.let {
            it.forEach { readRecord ->
                //判断是不是本机记录
                if (readRecord.deviceId != androidId) {
                    withContext(IO) { appDb.readRecordDao.insert(readRecord) }
                } else {
                    val time = withContext(IO) {
                        appDb.readRecordDao.getReadTime(readRecord.deviceId, readRecord.bookName)
                    }
                    if (time == null || time < readRecord.readTime) {
                        withContext(IO) { appDb.readRecordDao.insert(readRecord) }
                    }
                }
            }
        }
        // F-P0-2 备份选择器（借鉴蛋蛋Max）恢复阅读记录详情
        fileToListT<ReadRecordDetail>(path, "readRecordDetail.json")?.let {
            withContext(IO) { appDb.readRecordDao.insertDetails(*it.toTypedArray()) }
        }
        File(path, "servers.json").takeIf {
            it.exists()
        }?.runCatching {
            var json = readText()
            if (!json.isJsonArray()) {
                json = aes.decryptStr(json)
            }
            GSON.fromJsonArray<Server>(json).getOrNull()?.let {
                withContext(IO) { appDb.serverDao.insert(*it.toTypedArray()) }
            }
        }?.onFailure {
            AppLog.put("恢复服务器配置出错\n${it.localizedMessage}", it)
        }
        File(path, DirectLinkUpload.ruleFileName).takeIf {
            it.exists()
        }?.runCatching {
            val json = readText()
            ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, json)
        }?.onFailure {
            AppLog.put("恢复直链上传出错\n${it.localizedMessage}", it)
        }
        //恢复主题配置
        File(path, ThemeConfig.configFileName).takeIf {
            it.exists()
        }?.runCatching {
            restoreConfigFileAtomically(this, File(ThemeConfig.configFilePath))
            ThemeConfig.upConfig()
            // theme-fontscale-daynight AD-03：历史内置主题资产已移除，恢复不再合并补齐；
            // 旧备份中的主题包体系数据由主题列表按本地包正常恢复
        }?.onFailure {
            AppLog.put("恢复主题出错\n${it.localizedMessage}", it)
        }
        File(path, BookCover.configFileName).takeIf {
            it.exists()
        }?.runCatching {
            val json = readText()
            BookCover.saveCoverRule(json)
        }?.onFailure {
            AppLog.put("恢复封面规则出错\n${it.localizedMessage}", it)
        }
        if (!BackupConfig.ignoreReadConfig) {
            // W4-5.1：字体文件必须先落盘，`initConfigs()` 才能把纯文件名解析为绝对路径
            restoreReadFonts(path)
            //恢复阅读界面配置
            File(path, ReadBookConfig.configFileName).takeIf {
                it.exists()
            }?.runCatching {
                restoreConfigFileAtomically(this, File(ReadBookConfig.configFilePath))
                ReadBookConfig.initConfigs()
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
            File(path, ReadBookConfig.shareConfigFileName).takeIf {
                it.exists()
            }?.runCatching {
                restoreConfigFileAtomically(this, File(ReadBookConfig.shareConfigFilePath))
                ReadBookConfig.initShareConfig()
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
        }
        // ===== REQ-05 / 1.2.7 备份↔恢复对等性补全（此前「只备份不还原」的 5 类） =====
        // 缺口实情：这些类别在 `BackupSelectorConfig.allItems` 里可勾选、备份侧也会写出，
        // 但 Restore 侧从未读回 ⇒ 换设备/重装后静默丢失（用户报障 #1 根因之一）。
        // 顺序：背景图先落盘，再由下方 config 段恢复的配置去引用它们。
        restoreHighlightRule(path)
        restoreRuntimeSourceCache(path)
        restoreBackgroundImages(path)
        restoreBookCache(path)
        restoreCoverGallery(path)
        // NEW-51（2026-10-16）：朗读配乐/音效（分组 + 曲目 + 音频文件）——此前只备份不还原同类缺口
        restoreReadAloudBgm(path)

        //AppWebDav.downBgs()
        appCtx.getSharedPreferences(path, "config")?.all?.let { map ->
            val edit = appCtx.defaultSharedPreferences.edit()

            map.forEach { (key, value) ->
                if (BackupConfig.keyIsNotIgnore(key)) {
                    when (key) {
                        PreferKey.webDavPassword -> {
                            kotlin.runCatching {
                                aes.decryptStr(value.toString())
                            }.getOrNull()?.let {
                                edit.putString(key, it)
                            } ?: let {
                                if (appCtx.getPrefString(PreferKey.webDavPassword)
                                        .isNullOrBlank()
                                ) {
                                    edit.putString(key, value.toString())
                                }
                            }
                        }

                        else -> when (value) {
                            is Int -> edit.putInt(key, value)
                            is Boolean -> edit.putBoolean(key, value)
                            is Long -> edit.putLong(key, value)
                            is Float -> edit.putFloat(key, value)
                            is String -> edit.putString(key, value)
                        }
                    }
                }
            }
            edit.apply()
            // 线程池拆分：恢复后清除迁移标志位，触发下次启动时重新迁移
            // 这样旧版本备份（只有 threadCount）恢复后能正确迁移，新版本备份（已有新配置）恢复后不会覆盖
            appCtx.defaultSharedPreferences.edit().remove(PreferKey.migratedThreadCount).apply()
        }
        appCtx.getSharedPreferences(path, "videoConfig")?.all?.let { map ->
            appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).edit().apply {
                map.forEach { (key, value) ->
                    when (value) {
                        is Int -> putInt(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is String -> putString(key, value)
                    }
                }
                apply()
            }
        }
        ReadBookConfig.apply {
            comicStyleSelect = appCtx.getPrefInt(PreferKey.comicStyleSelect)
            readStyleSelect = appCtx.getPrefInt(PreferKey.readStyleSelect)
            shareLayout = appCtx.getPrefBoolean(PreferKey.shareLayout)
            hideStatusBar = appCtx.getPrefBoolean(PreferKey.hideStatusBar)
            hideNavigationBar = appCtx.getPrefBoolean(PreferKey.hideNavigationBar)
            autoReadSpeed = appCtx.getPrefInt(PreferKey.autoReadSpeed, 46)
        }
        appCtx.toastOnUi(R.string.restore_success)
        withContext(Main) {
            delay(100)
            ThemeConfig.applyDayNight(appCtx)
        }
    }

    // ===================== REQ-05 / 1.2.7 补全的 5 类还原实现 =====================

    /** 高亮规则（`highlightRule.json` + `highlightRuleBg/` 背景图）：原只备份不还原。 */
    private fun restoreHighlightRule(path: String) {
        File(path, HighlightRuleStore.backupFileName).takeIf { it.exists() }?.runCatching {
            GSON.fromJsonObject<HighlightRuleStore.BackupData>(readText()).getOrThrow().let {
                // backupRootPath 供 HighlightRuleStore 从 `highlightRuleBg/` 找回规则背景图
                HighlightRuleStore.restoreBackupData(appCtx, it, path)
            }
        }?.onFailure {
            AppLog.put("恢复高亮规则出错\n${it.localizedMessage}", it)
        }
    }

    /** 书源运行数据（`runtimeSourceCache.json`）：原只备份不还原。 */
    private suspend fun restoreRuntimeSourceCache(path: String) {
        fileToListT<Cache>(path, "runtimeSourceCache.json")?.let {
            withContext(IO) { appDb.cacheDao.insert(*it.toTypedArray()) }
        }
    }

    /**
     * W4-5.1（D4 / U-P0-2）：阅读字体还原（原全链路缺「写回字体本体」⇒ 换机必丢字体）。
     *
     * 与 `Backup.stageFontFiles` 配对：备份根目录下平铺的字体文件（纯文件名）拷回
     * `externalFiles/font/`；随后 `ReadBookConfig.initConfigs()` 用
     * [ReadBookFontResolver.resolve] 把配置里的纯文件名还原为绝对路径。
     */
    private fun restoreReadFonts(path: String) {
        val fontDir = appCtx.externalFiles.getFile(ReadBookConfig.FONT_DIR).createFolderIfNotExist()
        val candidates = File(path).listFiles()
            ?.filter { it.isFile && ReadBookFontResolver.isFontFileName(it.name) }
            .orEmpty()
        if (candidates.isEmpty()) return
        // CT-20 / 9.5：恢复前受字体配额（默认 30）约束；已存在同名不计入、去重后裁剪
        val existing = fontDir.listFiles()
            ?.filter { it.isFile && ReadBookFontResolver.isFontFileName(it.name) }
            ?.map { it.name }?.toSet().orEmpty()
        val allowedNames = FontQuotaPolicy.fitWithinLimit(candidates.map { it.name }, existing).toSet()
        val allowedFiles = candidates.filter { it.name in allowedNames }
        val trimmed = candidates.size - allowedFiles.size
        allowedFiles.forEach { file ->
            copyFileAtomically(file, File(fontDir, file.name))
        }
        if (trimmed > 0) {
            // 超限回告裁剪数（App 侧与 MCP backup_restore 走同一函数，同受 30 配额）
            AppLog.put("字体恢复：已超出配额 ${FontQuotaPolicy.DEFAULT_LIMIT}，裁剪 $trimmed 个字体")
        }
    }

    /**
     * 背景图片（`bg` 条目）：原只备份不还原。
     *
     * 反向映射对齐 `Backup.stageBackgroundImageFiles` 的写出布局：
     * ① **阅读背景**平铺在备份根目录下（按文件名）⇒ 还原到 `externalFiles/bg/`
     *   （`Backup.getReadBackgroundImageFiles()` 对相对名正是从该目录取值）；
     * ② **主题背景 / 主题配置背景**放在备份根目录的 `<prefKey>/` 子目录下
     *   ⇒ 还原到 `externalFiles/<prefKey>/`。
     * 仅处理图片扩展名，避免把根目录下的 JSON/XML 配置一并搬到图片目录。
     */
    private fun restoreBackgroundImages(path: String) {
        val root = File(path)
        val readBgDir = appCtx.externalFiles.getFile(Backup.READ_BG_DIR).createFolderIfNotExist()
        root.listFiles()?.filter { it.isFile && it.isImageFile() }?.forEach { file ->
            copyFileAtomically(file, File(readBgDir, file.name))
        }
        listOf(PreferKey.bgImage, PreferKey.bgImageN).forEach { prefKey ->
            val sourceDir = File(root, prefKey)
            if (!sourceDir.isDirectory) return@forEach
            val targetDir = appCtx.externalFiles.getFile(prefKey).createFolderIfNotExist()
            sourceDir.listFiles()?.filter { it.isFile && it.isImageFile() }?.forEach { file ->
                copyFileAtomically(file, File(targetDir, file.name))
            }
        }
    }

    /**
     * 书籍缓存（`book_cache` 条目）：原只备份不还原。
     *
     * 对齐 `Backup.stageBookCache` / `stageBookChapterForCache`：
     * ① `bookChapterCache.json`（章节表）⇒ `bookChapterDao.insert`（REPLACE 幂等）；
     * ② `book_cache/<folderName>/`（章节正文 `.nb` 缓存）⇒ 复制回 `BookHelp.cachePath/<folderName>/`。
     * 说明：备份侧的 `bookCacheIndex.json` 是**信息性索引**（书名/作者/章节清单），
     * 还原不依赖它（目录名即 `getFolderNameNoCache()`，与读取侧一致），故不再读入。
     */
    private suspend fun restoreBookCache(path: String) {
        fileToListT<BookChapter>(path, "bookChapterCache.json")?.let {
            withContext(IO) { appDb.bookChapterDao.insert(*it.toTypedArray()) }
        }
        val sourceDir = File(path, Backup.bookCacheFolderName)
        if (!sourceDir.isDirectory) return
        withContext(IO) {
            val cacheDir = File(BookHelp.cachePath).createFolderIfNotExist()
            sourceDir.listFiles()?.filter { it.isDirectory }?.forEach { bookDir ->
                bookDir.copyRecursively(File(cacheDir, bookDir.name), overwrite = true)
            }
        }
    }

    /**
     * 封面图集（`封面图集` 条目）：原只备份不还原。
     *
     * 对齐 `Backup.stageCoverGallery`（布局 `封面图集/<分组目录名>/<图片文件>`）：
     * 逐分组目录重建分组 + 图片落回 `externalFiles/covers/`，再插入 `cover_gallery_images`。
     * **幂等**：同名分组已存在则复用其 id（重复恢复不会产生同名分组副本）。
     */
    private suspend fun restoreCoverGallery(path: String) = withContext(IO) {
        val sourceRoot = File(path, CoverGalleryRepository.backupDirName)
        if (!sourceRoot.isDirectory) return@withContext
        val coversDir = appCtx.externalFiles.getFile("covers").createFolderIfNotExist()
        val existingGroups = appDb.coverGalleryDao.allGroups.associateBy { it.name }
        var maxGroupOrder = appDb.coverGalleryDao.getMaxGroupOrder() ?: -1
        sourceRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { groupDir ->
            val imageFiles = groupDir.listFiles()
                ?.filter { it.isFile && it.isImageFile() }
                ?.sortedBy { it.name }
            if (imageFiles.isNullOrEmpty()) return@forEach
            val groupId = existingGroups[groupDir.name]?.id ?: run {
                maxGroupOrder += 1
                appDb.coverGalleryDao.insertGroup(
                    CoverGalleryGroup(name = groupDir.name, order = maxGroupOrder)
                )
            }
            var order = appDb.coverGalleryDao.getMaxImageOrder(groupId)?.plus(1) ?: 0
            imageFiles.forEach { imageFile ->
                val target = File(coversDir, imageFile.name)
                copyFileAtomically(imageFile, target)
                appDb.coverGalleryDao.insertImage(
                    CoverGalleryImage(
                        groupId = groupId,
                        path = target.absolutePath,
                        order = order
                    )
                )
                order += 1
            }
        }
        // 默认封面可能指向刚恢复的图集 ⇒ 刷新默认封面缓存
        BookCover.upDefaultCover()
    }

    /**
     * NEW-51（2026-10-16）：朗读配乐 / 音效（分组 + 曲目 + 音频文件）还原。
     *
     * 反向映射对齐 `Backup.stageReadAloudBgm` 的写出布局：
     * ① `readAloudAudio/<assetType>/`（音频文件）⇒ 整目录复制回 `filesDir/readAloudAudio/`；
     * ② `readAloudBgmGroups.json` / `readAloudBgmTracks.json`（元数据，`@Insert(REPLACE)` ⇒ 幂等）。
     *
     * 顺序不可颠倒：曲目行引用 `groupId` ⇒ 先分组后曲目；音频先落盘再落库，使插入时
     * `filePath` 即指向真实文件。**`filePath` 一律按落盘文件名重算**（备份记录的是原设备绝对
     * 路径，换机 / 多用户下 `filesDir` 可能不同）；未命中则保留原值（预览会提示文件缺失）。
     */
    private suspend fun restoreReadAloudBgm(path: String) = withContext(IO) {
        val audioSrc = File(path, Backup.READ_ALOUD_AUDIO_DIR)
        val audioRoot = File(appCtx.filesDir, Backup.READ_ALOUD_AUDIO_DIR).createFolderIfNotExist()
        if (audioSrc.isDirectory) {
            audioSrc.listFiles()?.filter { it.isDirectory }?.forEach { typeDir ->
                // 朗读音频是用户导入、不可再生的资产：逐文件原子复制，避免「先删后写」半途丢失
                val destDir = File(audioRoot, typeDir.name)
                typeDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val relative = file.relativeTo(typeDir).path
                    copyFileAtomically(file, File(destDir, relative))
                }
            }
        }
        fileToListT<ReadAloudBgmGroup>(path, "readAloudBgmGroups.json")?.let { list ->
            list.forEach { appDb.readAloudBgmDao.insertGroup(it) }
        }
        fileToListT<ReadAloudBgmTrack>(path, "readAloudBgmTracks.json")?.let { list ->
            list.forEach { track ->
                val name = File(track.filePath).name
                val existing = if (name.isBlank()) null else audioRoot.listFiles()
                    ?.asSequence()
                    ?.filter { it.isDirectory }
                    ?.mapNotNull { dir -> File(dir, name).takeIf { it.isFile } }
                    ?.firstOrNull()
                appDb.readAloudBgmDao.insertTrack(
                    if (existing != null) track.copy(filePath = existing.absolutePath) else track
                )
            }
        }
    }

    private fun File.isImageFile(): Boolean =
        extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

    /**
     * 旧格式书源导入的**异常隔离**（纯函数 ⇒ JVM 可测）。
     *
     * 契约：**绝不抛异常**，返回 `null` 表示导入成功，非空表示失败原因（供调用方留痕）。
     * 背景：旧备份的 `bookSource.json` 可能不是数组（单对象）或字段缺失，
     * `ImportOldData.importOldSource` 会抛 `ClassCastException` / `NoStackTraceException`；
     * 恢复流程此时已应用了书架/书签等前半段，抛出去会让整次恢复失败（半恢复）。
     */
    internal fun legacyBookSourceImportOutcome(import: () -> Int): Throwable? =
        kotlin.runCatching { import() }.exceptionOrNull()

    private inline fun <reified T> fileToListT(path: String, fileName: String): List<T>? {
        try {
            val file = File(path, fileName)
            if (file.exists()) {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
                FileInputStream(file).use {
                    return GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                        LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                        // T1-44：单点登记（所有条目都经此解析）⇒ 崩溃后可判断恢复到哪一步
                        RestoreJournal.append(appCtx.filesDir, fileName)
                    }
                }
            } else {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            }
        } catch (e: Exception) {
            AppLog.put("$fileName\n读取解析出错\n${e.localizedMessage}", e)
            appCtx.toastOnUi("$fileName\n读取文件出错\n${e.localizedMessage}")
        }
        return null
    }

}

/**
 * 从备份文件还原单个配置文件：整体读入后**原子替换**目标。
 *
 * 旧写法 `FileUtils.delete(target)` + `copyTo(target)` 在两步之间被杀/失败会让原配置整份消失
 * （换机恢复时最易触发）；这里改为原子安装，失败时保留旧文件，由调用方 runCatching 记录错误。
 */
internal fun restoreConfigFileAtomically(source: File, target: File) {
    target.writeTextAtomically(source.readText())
}

/**
 * 二进制资产（字体 / 背景图 / 封面图）的原子复制。
 *
 * 旧写法 `source.copyTo(target, overwrite = true)` 内部「先删除目标再拷贝」，
 * 恢复中途被杀/写盘失败会让**原有可用资产（同名）直接消失**并留下半截文件；
 * 这里先写同目录 `.part`（fsync），成功后 rename 原子替换，失败时旧文件原样保留。
 */
internal fun copyFileAtomically(source: File, target: File) {
    if (source.canonicalPath == target.canonicalPath) return
    java.io.FileInputStream(source).use { copyStreamToFileAtomically(it, target) }
}

/**
 * 流式资产的原子落盘（云端备份下载等）。
 *
 * 旧写法直接 `FileOutputStream(target)` 会**先截断已有可用文件**，断网/超时/被杀后只剩半截产物
 * （例如恢复备份时把上一份可用备份毁掉）。这里先写同目录 `.part`（fsync），成功后原子替换。
 */
internal fun copyStreamToFileAtomically(source: java.io.InputStream, target: File) {
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, ".${target.name}.part")
    try {
        java.io.FileOutputStream(temp).use { output ->
            source.copyTo(output)
            output.fd.sync()
        }
        // 与 copyFileAtomically 同口径：REPLACE_EXISTING + ATOMIC_MOVE，不支持时退化普通 move
        try {
            java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: java.nio.file.AccessDeniedException) {
            // Windows 上「已存在目标 + ATOMIC_MOVE」会抛 AccessDenied 而非 AtomicMoveNotSupported
            // （JDK 已知差异）；退化为普通替换移动，语义仍是「临时文件就位后替换」。
            java.nio.file.Files.move(
                temp.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        }
    } finally {
        if (temp.exists()) temp.delete()
    }
}

package io.legado.app.data

import androidx.room.DeleteColumn
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType

object DatabaseMigrations {

    val migrations: Array<Migration> by lazy {
        arrayOf(
            migration_10_11, migration_11_12, migration_12_13, migration_13_14,
            migration_14_15, migration_15_17, migration_17_18, migration_18_19,
            migration_19_20, migration_20_21, migration_21_22, migration_22_23,
            migration_23_24, migration_24_25, migration_25_26, migration_26_27,
            migration_27_28, migration_28_29, migration_29_30, migration_30_31,
            migration_31_32, migration_32_33, migration_33_34, migration_34_35,
            migration_35_36, migration_36_37, migration_37_38, migration_38_39,
            migration_39_40, migration_40_41, migration_41_42, migration_42_43,
            migration_89_90, migration_90_91, migration_91_92, migration_92_93,
            migration_93_94, migration_94_95, migration_95_96, migration_96_97,
            migration_97_98, migration_98_99, migration_99_100, migration_100_101,
            migration_101_102, migration_102_103, migration_103_104, migration_104_105,
            migration_105_106, migration_106_107, migration_107_108, migration_108_109,
            migration_109_110, migration_110_111, migration_111_112, migration_112_113,
            migration_113_114, migration_114_115, migration_115_116, migration_116_117,
            migration_117_118, migration_118_119, migration_119_120, migration_120_121,
            migration_121_122, migration_122_123, migration_123_124, migration_124_125,
            migration_125_126
        )
    }

    /**
     * 120 → 121（W4-5.8 / R-NS-07）：新建 `ai_feedback`（AI 提案反馈闭环）。
     *
     * 只 `CREATE TABLE` + `CREATE INDEX`（**无 DROP / 无 RENAME**，零数据风险）。
     * 列默认值必须与实体 `@ColumnInfo(defaultValue = ...)` 逐项一致
     * （`action` 的 `'accept'` 带引号），否则 Room 运行时 schema 校验会报
     * `Migration didn't properly handle`。
     */
    private val migration_120_121 = object : Migration(120, 121) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `ai_feedback` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `targetType` TEXT NOT NULL DEFAULT '',
                        `targetId` TEXT NOT NULL DEFAULT '',
                        `action` TEXT NOT NULL DEFAULT 'accept',
                        `reason` TEXT NOT NULL DEFAULT '',
                        `bookUrl` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL DEFAULT 0
                    )"""
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ai_feedback_bookUrl_targetType_createdAt`" +
                        " ON `ai_feedback` (`bookUrl`, `targetType`, `createdAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_ai_feedback_createdAt`" +
                        " ON `ai_feedback` (`createdAt`)"
                )
                AppLog.put("AppDatabase Migration 120→121: 新建 ai_feedback（AI 提案反馈闭环）完成")
            }.onFailure {
                AppLog.put("migration_120_121 failed", it)
            }
        }
    }

    /**
     * 119 → 120（W4-5.6 / R-NS-05）：新建 `chapter_proofreads`（章节校对正式层）。
     *
     * 只 `CREATE TABLE` + `CREATE INDEX`（**无 DROP / 无 RENAME**，零数据风险）。
     * 列默认值必须与实体 `@ColumnInfo(defaultValue = ...)` 逐项一致
     * （`status` 的 `'active'` 带引号），否则 Room 运行时 schema 校验会报
     * `Migration didn't properly handle`。
     */
    private val migration_119_120 = object : Migration(119, 120) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `chapter_proofreads` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `chapterHash` TEXT NOT NULL DEFAULT '',
                        `version` INTEGER NOT NULL DEFAULT 1,
                        `diffJson` TEXT NOT NULL DEFAULT '',
                        `model` TEXT NOT NULL DEFAULT '',
                        `createdAt` INTEGER NOT NULL DEFAULT 0,
                        `status` TEXT NOT NULL DEFAULT 'active'
                    )"""
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_chapter_proofreads_chapterHash_version`" +
                        " ON `chapter_proofreads` (`chapterHash`, `version`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chapter_proofreads_chapterHash_status`" +
                        " ON `chapter_proofreads` (`chapterHash`, `status`)"
                )
                AppLog.put("AppDatabase Migration 119→120: 新建 chapter_proofreads（章节校对正式层）完成")
            }.onFailure {
                AppLog.put("migration_119_120 failed", it)
            }
        }
    }

    /**
     * 118 → 119（W4-5.2 / R-NS-22）：`books` 新增 `cachePinned`（整本缓存免淘汰）。
     *
     * 只 `ADD COLUMN`（**无 DROP / 无 RENAME**，零数据风险）；`DEFAULT 0` 必须与实体
     * `@ColumnInfo(defaultValue = "0")` 成对，否则 Room 运行时 schema 校验会报
     * `Migration didn't properly handle`。老数据为 0 ⇒ 与改造前一样参与预算淘汰。
     */
    private val migration_118_119 = object : Migration(118, 119) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `books` ADD COLUMN `cachePinned` INTEGER NOT NULL DEFAULT 0")
                AppLog.put("AppDatabase Migration 118→119: books 新增 cachePinned（整本缓存免淘汰）完成")
            }.onFailure {
                AppLog.put("migration_118_119 failed", it)
            }
        }
    }

    /**
     * 117 → 118（W3-4.2 / R-NS-01）：`bookmarks` 新增 `sourcePos`；`highlights` 新增
     * `sourcePos`/`sourcePosEnd`（章内**源坐标**，替换规则生效前、不含段首缩进）。
     *
     * 只 `ADD COLUMN`（**无 DROP / 无 RENAME**，零数据风险）；`DEFAULT -1` 必须与实体
     * `@ColumnInfo(defaultValue = "-1")` 成对，否则 Room 运行时 schema 校验会报
     * `Migration didn't properly handle`。老数据为 `-1` ⇒ 消费侧回退原有渲染坐标，行为不变。
     */
    private val migration_117_118 = object : Migration(117, 118) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `sourcePos` INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE `highlights` ADD COLUMN `sourcePos` INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE `highlights` ADD COLUMN `sourcePosEnd` INTEGER NOT NULL DEFAULT -1")
                AppLog.put("AppDatabase Migration 117→118: bookmarks/highlights 新增源坐标列（书签/划线跨替换规则不漂移）完成")
            }.onFailure {
                AppLog.put("migration_117_118 failed", it)
            }
        }
    }

    /**
     * 116 → 117（W2-3.1 / R-FORK-04）：`auto_task_rules` 新增 `checkpoint` 列（任务级续跑断点）。
     *
     * 只 `ADD COLUMN`（nullable、**无 DROP / 无 RENAME**，零数据风险）；nullable 无默认值 ⇒
     * 老规则读出 `null`，脚本不注入 `__taskCheckpoint`，行为与改造前一致。
     */
    private val migration_116_117 = object : Migration(116, 117) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `auto_task_rules` ADD COLUMN `checkpoint` TEXT")
                AppLog.put("AppDatabase Migration 116→117: auto_task_rules 新增 checkpoint（任务级续跑断点）完成")
            }.onFailure {
                AppLog.put("migration_116_117 failed", it)
            }
        }
    }

    /**
     * 115 → 116（R-04 划线文本锚）：`highlights` 新增 `anchorText` 列。
     *
     * 只 `ADD COLUMN`（**无 DROP / 无 RENAME**，零数据风险）；`DEFAULT ''` 必须与
     * `BookHighlight.anchorText` 的 `@ColumnInfo(defaultValue = "")` 成对，否则 Room
     * 运行时 schema 校验会报 `Migration didn't properly handle`。
     * 老行为空 ⇒ 定位时回退用 `bookText` 作锚；新建划线由
     * `ReadBookActivity.addHighlightFromSelection` 写入快照。
     */
    private val migration_115_116 = object : Migration(115, 116) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    "ALTER TABLE `highlights` ADD COLUMN `anchorText` TEXT NOT NULL DEFAULT ''"
                )
                AppLog.put("AppDatabase Migration 115→116: highlights 新增 anchorText（划线章内文本锚）完成")
            }.onFailure {
                AppLog.put("migration_115_116 failed", it)
            }
        }
    }

    /**
     * 114 → 115（ng-js-source-port）：`book_sources` 新增 `mainJs`（NG 单文件 JS 书源脚本），
     * 并重建 `book_sources_part` 视图：`hasLoginUrl` 并入 JS 源判定、新增 `hasSearchUrl`/`hasJs`。
     *
     * 只 `ADD COLUMN`（nullable，零数据风险）+ DROP/CREATE VIEW；视图 SQL 必须与
     * `BookSourcePart` 的 `@DatabaseView` 注解逐字一致（含反引号与缩进），否则 Room schema 校验失败。
     */
    private val migration_114_115 = object : Migration(114, 115) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `book_sources` ADD COLUMN `mainJs` TEXT")
                db.execSQL("DROP VIEW IF EXISTS `book_sources_part`")
                db.execSQL(
                    """CREATE VIEW `book_sources_part` AS select bookSourceUrl, bookSourceName, bookSourceGroup, customOrder, enabled, enabledExplore,
    (loginUrl is not null and trim(loginUrl) <> ''
     or (mainJs is not null and trim(mainJs) <> ''
         and loginUi is not null
         and replace(replace(replace(replace(loginUi, ' ', ''), char(9), ''), char(10), ''), char(13), '') not in ('', '[]'))) hasLoginUrl,
    lastUpdateTime, respondTime, weight,
    (searchUrl is not null and trim(searchUrl) <> ''
     or mainJs is not null and trim(mainJs) <> '') hasSearchUrl,
    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, eventListener, bookSourceType,
    (mainJs is not null and trim(mainJs) <> '') hasJs, lastHost
    from book_sources"""
                )
                AppLog.put("AppDatabase Migration 114→115: book_sources 新增 mainJs + 重建 book_sources_part view 完成")
            }.onFailure {
                AppLog.put("migration_114_115 failed", it)
            }
        }
    }

    /**
     * 113 → 114（划线持久化修复）：`highlights` 新增 `chapterUrl` 列（跨目录重排的稳定锚）。
     *
     * 只 `ADD COLUMN`（**无 DROP / 无 RENAME**，零数据风险）；`DEFAULT ''` 必须与
     * `BookHighlight.chapterUrl` 的 `@ColumnInfo(defaultValue = "")` 成对，否则 Room
     * 运行时 schema 校验会报 `Migration didn't properly handle`。
     * 老行为空 ⇒ 由 `ReadBook.loadHighlights` 按当前位置一次性回填（自愈）。
     */
    private val migration_113_114 = object : Migration(113, 114) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    "ALTER TABLE `highlights` ADD COLUMN `chapterUrl` TEXT NOT NULL DEFAULT ''"
                )
                AppLog.put("AppDatabase Migration 113→114: highlights 新增 chapterUrl（划线跨目录重排锚）完成")
            }.onFailure {
                AppLog.put("migration_113_114 failed", it)
            }
        }
    }

    /**
     * 112 → 113（web-mcp-productization 一期 3.6）：新建 `mcp_audit` 表（写面调用审计）。
     *
     * 只建表 + 三索引（**无 DROP / 无 RENAME**，零数据风险）；列顺序与 `McpAudit` 实体逐列一致
     * （Room 运行时 schema 校验会对齐）。
     */
    private val migration_112_113 = object : Migration(112, 113) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `mcp_audit` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `time` INTEGER NOT NULL,
                    `source` TEXT NOT NULL,
                    `channel` TEXT NOT NULL,
                    `level` TEXT NOT NULL,
                    `target` TEXT NOT NULL,
                    `method` TEXT NOT NULL,
                    `success` INTEGER NOT NULL,
                    `errorMsg` TEXT NOT NULL,
                    `elapsedMs` INTEGER NOT NULL
                )"""
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_audit_time` ON `mcp_audit` (`time`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_audit_source` ON `mcp_audit` (`source`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_mcp_audit_level` ON `mcp_audit` (`level`)")
            AppLog.put("AppDatabase Migration 112→113: 新建 mcp_audit（写面调用审计）完成")
        }
    }

    private val migration_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE txtTocRules")
            db.execSQL(
                """CREATE TABLE txtTocRules(id INTEGER NOT NULL, 
                    name TEXT NOT NULL, rule TEXT NOT NULL, serialNumber INTEGER NOT NULL, 
                    enable INTEGER NOT NULL, PRIMARY KEY (id))"""
            )
        }
    }

    private val migration_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD style TEXT ")
        }
    }

    private val migration_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD articleStyle INTEGER NOT NULL DEFAULT 0 ")
        }
    }

    private val migration_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `books_new` (`bookUrl` TEXT NOT NULL, `tocUrl` TEXT NOT NULL, `origin` TEXT NOT NULL,
                    `originName` TEXT NOT NULL, `name` TEXT NOT NULL, `author` TEXT NOT NULL, `kind` TEXT, `customTag` TEXT, `coverUrl` TEXT, 
                    `customCoverUrl` TEXT, `intro` TEXT, `customIntro` TEXT, `charset` TEXT, `type` INTEGER NOT NULL, `group` INTEGER NOT NULL, 
                    `latestChapterTitle` TEXT, `latestChapterTime` INTEGER NOT NULL, `lastCheckTime` INTEGER NOT NULL, `lastCheckCount` INTEGER NOT NULL, 
                    `totalChapterNum` INTEGER NOT NULL, `durChapterTitle` TEXT, `durChapterIndex` INTEGER NOT NULL, `durChapterPos` INTEGER NOT NULL, 
                    `durChapterTime` INTEGER NOT NULL, `wordCount` TEXT, `canUpdate` INTEGER NOT NULL, `order` INTEGER NOT NULL, 
                    `originOrder` INTEGER NOT NULL, `useReplaceRule` INTEGER NOT NULL, `variable` TEXT, PRIMARY KEY(`bookUrl`))"""
            )
            db.execSQL("INSERT INTO books_new select * from books ")
            db.execSQL("DROP TABLE books")
            db.execSQL("ALTER TABLE books_new RENAME TO books")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_books_name_author` ON `books` (`name`, `author`) ")
        }
    }

    private val migration_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE bookmarks ADD bookAuthor TEXT NOT NULL DEFAULT ''")
        }
    }

    private val migration_15_17 = object : Migration(15, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `readRecord` (`bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, PRIMARY KEY(`bookName`))")
        }
    }

    private val migration_17_18 = object : Migration(17, 18) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `httpTTS` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, PRIMARY KEY(`id`))")
        }
    }

    private val migration_18_19 = object : Migration(18, 19) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `readRecordNew` (`androidId` TEXT NOT NULL, `bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, 
                    PRIMARY KEY(`androidId`, `bookName`))"""
            )
            db.execSQL("INSERT INTO readRecordNew(androidId, bookName, readTime) select '${AppConst.androidId}' as androidId, bookName, readTime from readRecord")
            db.execSQL("DROP TABLE readRecord")
            db.execSQL("ALTER TABLE readRecordNew RENAME TO readRecord")
        }
    }
    private val migration_19_20 = object : Migration(19, 20) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE book_sources ADD bookSourceComment TEXT")
        }
    }

    private val migration_20_21 = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE book_groups ADD show INTEGER NOT NULL DEFAULT 1")
        }
    }

    private val migration_21_22 = object : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `books_new` (`bookUrl` TEXT NOT NULL, `tocUrl` TEXT NOT NULL, `origin` TEXT NOT NULL, 
                    `originName` TEXT NOT NULL, `name` TEXT NOT NULL, `author` TEXT NOT NULL, `kind` TEXT, `customTag` TEXT, 
                    `coverUrl` TEXT, `customCoverUrl` TEXT, `intro` TEXT, `customIntro` TEXT, `charset` TEXT, `type` INTEGER NOT NULL, 
                    `group` INTEGER NOT NULL, `latestChapterTitle` TEXT, `latestChapterTime` INTEGER NOT NULL, `lastCheckTime` INTEGER NOT NULL, 
                    `lastCheckCount` INTEGER NOT NULL, `totalChapterNum` INTEGER NOT NULL, `durChapterTitle` TEXT, `durChapterIndex` INTEGER NOT NULL, 
                    `durChapterPos` INTEGER NOT NULL, `durChapterTime` INTEGER NOT NULL, `wordCount` TEXT, `canUpdate` INTEGER NOT NULL, 
                    `order` INTEGER NOT NULL, `originOrder` INTEGER NOT NULL, `variable` TEXT, `readConfig` TEXT, PRIMARY KEY(`bookUrl`))"""
            )
            db.execSQL(
                """INSERT INTO books_new select `bookUrl`, `tocUrl`, `origin`, `originName`, `name`, `author`, `kind`, `customTag`, `coverUrl`, 
                    `customCoverUrl`, `intro`, `customIntro`, `charset`, `type`, `group`, `latestChapterTitle`, `latestChapterTime`, `lastCheckTime`, 
                    `lastCheckCount`, `totalChapterNum`, `durChapterTitle`, `durChapterIndex`, `durChapterPos`, `durChapterTime`, `wordCount`, `canUpdate`, 
                    `order`, `originOrder`, `variable`, null
                    from books"""
            )
            db.execSQL("DROP TABLE books")
            db.execSQL("ALTER TABLE books_new RENAME TO books")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_books_name_author` ON `books` (`name`, `author`) ")
        }
    }

    private val migration_22_23 = object : Migration(22, 23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chapters ADD baseUrl TEXT NOT NULL DEFAULT ''")
        }
    }

    private val migration_23_24 = object : Migration(23, 24) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `caches` (`key` TEXT NOT NULL, `value` TEXT, `deadline` INTEGER NOT NULL, PRIMARY KEY(`key`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_caches_key` ON `caches` (`key`)")
        }
    }

    private val migration_24_25 = object : Migration(24, 25) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `sourceSubs` 
                    (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `type` INTEGER NOT NULL, `customOrder` INTEGER NOT NULL, 
                    PRIMARY KEY(`id`))"""
            )
        }
    }

    private val migration_25_26 = object : Migration(25, 26) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `ruleSubs` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `url` TEXT NOT NULL, `type` INTEGER NOT NULL, 
                    `customOrder` INTEGER NOT NULL, `autoUpdate` INTEGER NOT NULL, `update` INTEGER NOT NULL, PRIMARY KEY(`id`))"""
            )
            db.execSQL(" insert into `ruleSubs` select *, 0, 0 from `sourceSubs` ")
            db.execSQL("DROP TABLE `sourceSubs`")
        }
    }

    private val migration_26_27 = object : Migration(26, 27) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(" ALTER TABLE rssSources ADD singleUrl INTEGER NOT NULL DEFAULT 0 ")
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `bookmarks1` (`time` INTEGER NOT NULL, `bookUrl` TEXT NOT NULL, `bookName` TEXT NOT NULL, 
                        `bookAuthor` TEXT NOT NULL, `chapterIndex` INTEGER NOT NULL, `chapterPos` INTEGER NOT NULL, `chapterName` TEXT NOT NULL, 
                        `bookText` TEXT NOT NULL, `content` TEXT NOT NULL, PRIMARY KEY(`time`))"""
            )
            db.execSQL(
                """insert into `bookmarks1` 
                        select `time`, `bookUrl`, `bookName`, `bookAuthor`, `chapterIndex`, `pageIndex`, `chapterName`, '', `content` 
                        from bookmarks"""
            )
            db.execSQL(" DROP TABLE `bookmarks` ")
            db.execSQL(" ALTER TABLE bookmarks1 RENAME TO bookmarks ")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_time` ON `bookmarks` (`time`)")
        }
    }

    private val migration_27_28 = object : Migration(27, 28) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssArticles ADD variable TEXT")
            db.execSQL("ALTER TABLE rssStars ADD variable TEXT")
        }
    }

    private val migration_28_29 = object : Migration(28, 29) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE rssSources ADD sourceComment TEXT")
        }
    }

    private val migration_29_30 = object : Migration(29, 30) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE chapters ADD `startFragmentId` TEXT")
            db.execSQL("ALTER TABLE chapters ADD `endFragmentId` TEXT")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `epubChapters` 
                    (`bookUrl` TEXT NOT NULL, `href` TEXT NOT NULL, `parentHref` TEXT, 
                    PRIMARY KEY(`bookUrl`, `href`), FOREIGN KEY(`bookUrl`) REFERENCES `books`(`bookUrl`) ON UPDATE NO ACTION ON DELETE CASCADE )
                """
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_epubChapters_bookUrl` ON `epubChapters` (`bookUrl`)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_epubChapters_bookUrl_href` ON `epubChapters` (`bookUrl`, `href`)")
        }
    }

    private val migration_30_31 = object : Migration(30, 31) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE readRecord RENAME TO readRecord1")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `readRecord` (`deviceId` TEXT NOT NULL, `bookName` TEXT NOT NULL, `readTime` INTEGER NOT NULL, PRIMARY KEY(`deviceId`, `bookName`))
                """
            )
            db.execSQL("insert into readRecord (deviceId, bookName, readTime) select androidId, bookName, readTime from readRecord1")
        }
    }

    private val migration_31_32 = object : Migration(31, 32) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE `epubChapters`")
        }
    }

    private val migration_32_33 = object : Migration(32, 33) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE bookmarks RENAME TO bookmarks_old")
            db.execSQL(
                """
                    CREATE TABLE IF NOT EXISTS `bookmarks` (`time` INTEGER NOT NULL,
                    `bookName` TEXT NOT NULL, `bookAuthor` TEXT NOT NULL, `chapterIndex` INTEGER NOT NULL, 
                    `chapterPos` INTEGER NOT NULL, `chapterName` TEXT NOT NULL, `bookText` TEXT NOT NULL, 
                    `content` TEXT NOT NULL, PRIMARY KEY(`time`))
                """
            )
            db.execSQL(
                """
                    CREATE INDEX IF NOT EXISTS `index_bookmarks_bookName_bookAuthor` ON `bookmarks` (`bookName`, `bookAuthor`)
                """
            )
            db.execSQL(
                """
                    insert into bookmarks (time, bookName, bookAuthor, chapterIndex, chapterPos, chapterName, bookText, content)
                    select time, ifNull(b.name, bookName) bookName, ifNull(b.author, bookAuthor) bookAuthor, 
                    chapterIndex, chapterPos, chapterName, bookText, content from bookmarks_old o
                    left join books b on o.bookUrl = b.bookUrl
                """
            )
        }
    }

    private val migration_33_34 = object : Migration(33, 34) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_groups` ADD `cover` TEXT")
        }
    }

    private val migration_34_35 = object : Migration(34, 35) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_35_36 = object : Migration(35, 36) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `book_sources` ADD`loginCheckJs` TEXT")
        }
    }

    private val migration_36_37 = object : Migration(36, 37) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `rssSources` ADD `loginUrl` TEXT")
            db.execSQL("ALTER TABLE `rssSources` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `rssSources` ADD `loginCheckJs` TEXT")
        }
    }

    private val migration_37_38 = object : Migration(37, 38) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `book_sources` ADD `respondTime` INTEGER NOT NULL DEFAULT 180000")
        }
    }

    private val migration_38_39 = object : Migration(38, 39) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `rssSources` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_39_40 = object : Migration(39, 40) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `chapters` ADD `isVip` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `chapters` ADD `isPay` INTEGER NOT NULL DEFAULT 0")
        }
    }

    private val migration_40_41 = object : Migration(40, 41) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginUrl` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginUi` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `loginCheckJs` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `header` TEXT")
            db.execSQL("ALTER TABLE `httpTTS` ADD `concurrentRate` TEXT")
        }
    }

    private val migration_41_42 = object : Migration(41, 42) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE 'httpTTS' ADD `contentType` TEXT")
        }
    }

    private val migration_42_43 = object : Migration(42, 43) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `chapters` ADD `isVolume` INTEGER NOT NULL DEFAULT 0")
        }
    }

    /**
     * F-P0-2 备份选择器：新增封面图集（分组+图片）和阅读记录详情表
     */
    private val migration_89_90 = object : Migration(89, 90) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 封面图集分组表
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `cover_gallery_groups` (
                    `id` INTEGER NOT NULL,
                    `name` TEXT NOT NULL,
                    `isDefault` INTEGER NOT NULL,
                    `order` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id` AUTOINCREMENT)
                )""".trimIndent()
            )
            // 封面图集图片表（外键关联分组，删除分组时级联删除图片）
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `cover_gallery_images` (
                    `id` INTEGER NOT NULL,
                    `groupId` INTEGER NOT NULL,
                    `path` TEXT NOT NULL,
                    `order` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id` AUTOINCREMENT),
                    FOREIGN KEY(`groupId`) REFERENCES `cover_gallery_groups`(`id`) ON DELETE CASCADE
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_cover_gallery_images_groupId` ON `cover_gallery_images` (`groupId`)")
            // 阅读记录详情表（复合主键）
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `readRecordDetail` (
                    `deviceId` TEXT NOT NULL,
                    `bookName` TEXT NOT NULL,
                    `bookAuthor` TEXT NOT NULL DEFAULT '',
                    `date` TEXT NOT NULL,
                    `readTime` INTEGER NOT NULL DEFAULT 0,
                    `readWords` INTEGER NOT NULL DEFAULT 0,
                    `firstReadTime` INTEGER NOT NULL DEFAULT 0,
                    `lastReadTime` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`deviceId`, `bookName`, `bookAuthor`, `date`)
                )""".trimIndent()
            )
        }
    }

    /**
     * F-P1-1 自动任务系统：新增 auto_task_rules 表，存储定时任务规则
     * 借鉴自阅读T (skybbk1001/legadoT)
     */
    private val migration_90_91 = object : Migration(90, 91) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `auto_task_rules` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `enable` INTEGER NOT NULL,
                    `cron` TEXT,
                    `loginUrl` TEXT,
                    `loginUi` TEXT,
                    `loginCheckJs` TEXT,
                    `comment` TEXT,
                    `script` TEXT NOT NULL,
                    `header` TEXT,
                    `jsLib` TEXT,
                    `concurrentRate` TEXT,
                    `enabledCookieJar` INTEGER NOT NULL,
                    `lastRunAt` INTEGER NOT NULL,
                    `lastResult` TEXT,
                    `lastError` TEXT,
                    `lastLog` TEXT,
                    PRIMARY KEY(`id`)
                )""".trimIndent()
            )
        }
    }

    /**
     * F-P1-2 高亮规则系统：新增 highlights 表，存储手动划线高亮
     * 借鉴自阅读T (skybbk1001/legadoT)
     */
    private val migration_91_92 = object : Migration(91, 92) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `highlights` (
                    `time` INTEGER NOT NULL,
                    `bookName` TEXT NOT NULL,
                    `bookAuthor` TEXT NOT NULL,
                    `chapterIndex` INTEGER NOT NULL,
                    `chapterPos` INTEGER NOT NULL,
                    `chapterPosEnd` INTEGER NOT NULL,
                    `chapterName` TEXT NOT NULL,
                    `bookText` TEXT NOT NULL,
                    `style` TEXT NOT NULL,
                    `note` TEXT NOT NULL,
                    PRIMARY KEY(`time`)
                )""".trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_highlights_bookName_bookAuthor` ON `highlights` (`bookName`, `bookAuthor`)"
            )
        }
    }

    /**
     * rss-cache-first: 重建 rssSources 表，将 cacheFirst 列默认值从 0 改为 1
     * SQLite 不支持 ALTER COLUMN 修改默认值，需重建表
     * 同时将所有现有源的 cacheFirst 字段同步设为 1（启用缓存优先加载）
     */
    private val migration_92_93 = object : Migration(92, 93) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `rssSources_new` (
                    `sourceUrl` TEXT NOT NULL, `sourceName` TEXT NOT NULL, `sourceIcon` TEXT NOT NULL,
                    `sourceGroup` TEXT, `sourceComment` TEXT, `enabled` INTEGER NOT NULL,
                    `variableComment` TEXT, `jsLib` TEXT, `enabledCookieJar` INTEGER DEFAULT 0,
                    `concurrentRate` TEXT, `header` TEXT, `loginUrl` TEXT, `loginUi` TEXT,
                    `loginCheckJs` TEXT, `coverDecodeJs` TEXT, `sortUrl` TEXT,
                    `singleUrl` INTEGER NOT NULL, `articleStyle` INTEGER NOT NULL DEFAULT 0,
                    `ruleArticles` TEXT, `ruleNextPage` TEXT, `ruleTitle` TEXT, `rulePubDate` TEXT,
                    `ruleDescription` TEXT, `ruleImage` TEXT, `ruleLink` TEXT, `ruleContent` TEXT,
                    `contentWhitelist` TEXT, `contentBlacklist` TEXT, `shouldOverrideUrlLoading` TEXT,
                    `style` TEXT, `enableJs` INTEGER NOT NULL DEFAULT 1, `loadWithBaseUrl` INTEGER NOT NULL DEFAULT 1,
                    `injectJs` TEXT, `preloadJs` TEXT, `startHtml` TEXT, `startStyle` TEXT, `startJs` TEXT,
                    `showWebLog` INTEGER NOT NULL DEFAULT 0, `lastUpdateTime` INTEGER NOT NULL DEFAULT 0,
                    `customOrder` INTEGER NOT NULL DEFAULT 0, `type` INTEGER NOT NULL DEFAULT 0,
                    `preload` INTEGER NOT NULL DEFAULT 0, `cacheFirst` INTEGER NOT NULL DEFAULT 1,
                    `searchUrl` TEXT, PRIMARY KEY(`sourceUrl`))""".trimIndent()
            )
            // 复制数据并将 cacheFirst 全部设为 1（启用缓存优先加载，与 RssSource.kt 默认值一致）
            db.execSQL(
                """INSERT INTO `rssSources_new` (`sourceUrl`, `sourceName`, `sourceIcon`, `sourceGroup`,
                    `sourceComment`, `enabled`, `variableComment`, `jsLib`, `enabledCookieJar`, `concurrentRate`,
                    `header`, `loginUrl`, `loginUi`, `loginCheckJs`, `coverDecodeJs`, `sortUrl`,
                    `singleUrl`, `articleStyle`, `ruleArticles`, `ruleNextPage`, `ruleTitle`, `rulePubDate`,
                    `ruleDescription`, `ruleImage`, `ruleLink`, `ruleContent`, `contentWhitelist`,
                    `contentBlacklist`, `shouldOverrideUrlLoading`, `style`, `enableJs`, `loadWithBaseUrl`,
                    `injectJs`, `preloadJs`, `startHtml`, `startStyle`, `startJs`, `showWebLog`,
                    `lastUpdateTime`, `customOrder`, `type`, `preload`, `cacheFirst`, `searchUrl`)
                    SELECT `sourceUrl`, `sourceName`, `sourceIcon`, `sourceGroup`, `sourceComment`, `enabled`,
                    `variableComment`, `jsLib`, `enabledCookieJar`, `concurrentRate`, `header`, `loginUrl`,
                    `loginUi`, `loginCheckJs`, `coverDecodeJs`, `sortUrl`, `singleUrl`, `articleStyle`,
                    `ruleArticles`, `ruleNextPage`, `ruleTitle`, `rulePubDate`, `ruleDescription`, `ruleImage`,
                    `ruleLink`, `ruleContent`, `contentWhitelist`, `contentBlacklist`, `shouldOverrideUrlLoading`,
                    `style`, `enableJs`, `loadWithBaseUrl`, `injectJs`, `preloadJs`, `startHtml`, `startStyle`,
                    `startJs`, `showWebLog`, `lastUpdateTime`, `customOrder`, `type`, `preload`,
                    1 AS `cacheFirst`, `searchUrl` FROM `rssSources`""".trimIndent()
            )
            db.execSQL("DROP TABLE `rssSources`")
            db.execSQL("ALTER TABLE `rssSources_new` RENAME TO `rssSources`")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_rssSources_sourceUrl` ON `rssSources` (`sourceUrl`)")
        }
    }

    /**
     * rss-parse-optimization: 93→94 新增 rssArticles(origin, sort) 复合索引
     * 优化 RssArticleDao.flowByOriginSort 查询性能（按 origin+sort 排序的文章列表）
     */
    private val migration_93_94 = object : Migration(93, 94) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_origin_sort` ON `rssArticles` (`origin`, `sort`)")
                AppLog.put("AppDatabase Migration 93→94: 创建 idx_origin_sort 索引成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 93→94: 创建索引失败: ${e.message}")
            }
        }
    }

    /**
     * rss-concurrency-and-checksource: 94→95
     * rssSources 表新增 parseConcurrency (解析并发数,默认0=使用全局配置) + weight (权重值,校验后回填) 两个字段
     */
    private val migration_94_95 = object : Migration(94, 95) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE rssSources ADD COLUMN parseConcurrency INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE rssSources ADD COLUMN weight INTEGER NOT NULL DEFAULT 0")
                AppLog.put("AppDatabase Migration 94→95: rssSources 新增 parseConcurrency + weight 字段成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 94→95: 新增字段失败: ${e.message}")
            }
        }
    }

    /**
     * 域名分组优化: 95→96
     * book_sources + rssSources 表新增 lastHost (AnalyzeUrl解析后的真实域名)
     * 解决: sourceUrl含jslib/注释/#规避等复杂情况,getSourceHost(sourceUrl)提取域名不准
     * 校验时回填source.lastHost=URI(analyzeUrl.url).host,UI分组读取此字段优先
     * 注意: BookSourcePart是DatabaseView,修改其SQL后必须在migration中DROP+CREATE重建view
     *       否则Room校验schema不匹配抛IllegalStateException: Migration didn't properly handle
     */
    private val migration_95_96 = object : Migration(95, 96) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                // 1. 给实体表新增 lastHost 字段
                db.execSQL("ALTER TABLE book_sources ADD COLUMN lastHost TEXT")
                db.execSQL("ALTER TABLE rssSources ADD COLUMN lastHost TEXT")
                // 2. 重建 DatabaseView: book_sources_part (新增 lastHost 列)
                //    Room在migration后会校验view的schema,必须手动重建否则抛IllegalStateException
                db.execSQL("DROP VIEW IF EXISTS book_sources_part")
                db.execSQL(
                    """CREATE VIEW book_sources_part AS
                    select bookSourceUrl, bookSourceName, bookSourceGroup, customOrder, enabled, enabledExplore,
                    (loginUrl is not null and trim(loginUrl) <> '') hasLoginUrl, lastUpdateTime, respondTime, weight,
                    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, eventListener, bookSourceType, lastHost
                    from book_sources"""
                )
                AppLog.put("AppDatabase Migration 95→96: book_sources + rssSources 新增 lastHost 字段 + 重建 book_sources_part view 成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 95→96: 失败: ${e.message}")
            }
        }
    }

    /**
     * global-issue-fix Issue-1: 96→97
     * 修复覆盖安装失败问题: 之前发布的某个中间版本96(migration_95_96未包含DROP+CREATE时的版本)
     * 已存在于用户设备。重新安装修复后的96版本时version相同Room不执行migration,但设备上的view
     * 结构是旧的(没有lastHost列),Room schema校验发现不匹配抛IllegalStateException导致App闪退。
     *
     * 解决方案: version 96→97,新增migration_96_97强制重建view。无论之前96是bug版还是修复版,
     * 覆盖安装时都会执行96→97的migration,DROP+CREATE重建view确保结构正确。
     *
     * 同时增强容错: ALTER TABLE前检查列是否存在(防止重复执行报错)
     */
    private val migration_96_97 = object : Migration(96, 97) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                // 1. 检查并补齐 book_sources.lastHost 字段(如果之前bug版没加)
                val hasLastHostBook = db.query("PRAGMA table_info(book_sources)").use { cursor ->
                    val columnIndex = cursor.getColumnIndex("name")
                    var exists = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(columnIndex) == "lastHost") {
                            exists = true
                            break
                        }
                    }
                    exists
                }
                if (!hasLastHostBook) {
                    db.execSQL("ALTER TABLE book_sources ADD COLUMN lastHost TEXT")
                    AppLog.put("AppDatabase Migration 96→97: book_sources 补加 lastHost 字段")
                }

                // 2. 检查并补齐 rssSources.lastHost 字段
                val hasLastHostRss = db.query("PRAGMA table_info(rssSources)").use { cursor ->
                    val columnIndex = cursor.getColumnIndex("name")
                    var exists = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(columnIndex) == "lastHost") {
                            exists = true
                            break
                        }
                    }
                    exists
                }
                if (!hasLastHostRss) {
                    db.execSQL("ALTER TABLE rssSources ADD COLUMN lastHost TEXT")
                    AppLog.put("AppDatabase Migration 96→97: rssSources 补加 lastHost 字段")
                }

                // 3. 强制重建 DatabaseView: book_sources_part (无论之前是否已重建)
                //    Room在migration后会校验view的schema,必须手动重建否则抛IllegalStateException
                db.execSQL("DROP VIEW IF EXISTS book_sources_part")
                db.execSQL(
                    """CREATE VIEW book_sources_part AS
                    select bookSourceUrl, bookSourceName, bookSourceGroup, customOrder, enabled, enabledExplore,
                    (loginUrl is not null and trim(loginUrl) <> '') hasLoginUrl, lastUpdateTime, respondTime, weight,
                    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, eventListener, bookSourceType, lastHost
                    from book_sources"""
                )
                AppLog.put("AppDatabase Migration 96→97: 强制重建 book_sources_part view 成功 (修复覆盖安装失败)")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 96→97: 失败: ${e.message}")
            }
        }
    }


    /**
     * global-issue-fix Issue-1 续修: 97→98
     * 根因: book_sources 表的 weight/eventListener/customButton 字段从未有对应 migration 添加,
     * 从旧版本(89-)覆盖安装时这些字段不存在,但 migration_95_96/96_97 的 view 引用了 weight,
     * 导致 view 创建失败 → Room schema 校验失败 → App 闪退。
     * 全新安装不触发(直接用最新 schema 建表),仅覆盖安装触发。
     *
     * 修复: 全面检查并补齐 book_sources + rssSources 表所有可能缺失的字段,然后强制重建 view。
     * 无论之前 95/96/97 是 bug 版还是修复版,覆盖安装时都会执行 97→98 的 migration。
     */
    private val migration_97_98 = object : Migration(97, 98) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 1. 检查并补齐 book_sources 表缺失字段
            ensureColumn(db, "book_sources", "weight", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "book_sources", "eventListener", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "book_sources", "customButton", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "book_sources", "lastHost", "TEXT")
            // 2. 检查并补齐 rssSources 表缺失字段
            ensureColumn(db, "rssSources", "weight", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "rssSources", "parseConcurrency", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn(db, "rssSources", "lastHost", "TEXT")
            // 3. 强制重建 DatabaseView: book_sources_part
            //    SQL 格式必须与 @DatabaseView 注解完全一致(含反引号和缩进),否则 Room schema 校验失败
            db.execSQL("DROP VIEW IF EXISTS `book_sources_part`")
            db.execSQL(
                """CREATE VIEW `book_sources_part` AS select bookSourceUrl, bookSourceName, bookSourceGroup, customOrder, enabled, enabledExplore,
    (loginUrl is not null and trim(loginUrl) <> '') hasLoginUrl, lastUpdateTime, respondTime, weight,
    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, eventListener, bookSourceType, lastHost
    from book_sources"""
            )
            AppLog.put("AppDatabase Migration 97→98: 补齐缺失字段 + 重建 view 成功")
        }

        private fun ensureColumn(db: SupportSQLiteDatabase, table: String, column: String, definition: String) {
            val exists = db.query("PRAGMA table_info($table)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) {
                        found = true
                        break
                    }
                }
                found
            }
            if (!exists) {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
                AppLog.put("AppDatabase Migration 97→98: $table 补加 $column 字段")
            }
        }
    }

    /**
     * rss-unified-search: 98→99
     *
     * search_keywords 表改为复合主键 (word, type)：
     * - 原 schema：单字段主键 word + UNIQUE INDEX(word)
     * - 新 schema：复合主键 (word, type)，无 UNIQUE INDEX
     *
     * 因 Room 不支持直接修改主键，采用 drop+create 重建表策略：
     * 1. 创建新表 search_keywords_new（复合主键）
     * 2. 从旧表迁移数据（type 默认为 0，兼容旧书源搜索历史）
     * 3. 删除旧表
     * 4. 重命名新表为 search_keywords
     * 5. 创建索引（按 type + lastUseTime 查询优化）
     *
     * 注意：表名 search_keywords（带下划线），不是 searchKeywords
     */
    private val migration_98_99 = object : Migration(98, 99) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 1. 创建新表（复合主键 word + type）
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `search_keywords_new` (
                    `word` TEXT NOT NULL,
                    `usage` INTEGER NOT NULL DEFAULT 0,
                    `lastUseTime` INTEGER NOT NULL DEFAULT 0,
                    `type` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`word`, `type`)
                )""".trimIndent()
            )
            // 2. 从旧表迁移数据（type 默认为 0，兼容旧书源搜索历史）
            db.execSQL(
                """INSERT INTO `search_keywords_new` (`word`, `usage`, `lastUseTime`, `type`)
                   SELECT `word`, `usage`, `lastUseTime`, 0 FROM `search_keywords`""".trimIndent()
            )
            // 3. 删除旧表
            db.execSQL("DROP TABLE `search_keywords`")
            // 4. 重命名新表为 search_keywords
            db.execSQL("ALTER TABLE `search_keywords_new` RENAME TO `search_keywords`")
            // 5. 创建索引（按 type + lastUseTime 查询优化，用于 flowByTime(type) 查询）
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_search_keywords_type_lastUseTime` ON `search_keywords` (`type`, `lastUseTime`)"
            )
            AppLog.put("AppDatabase Migration 98→99: search_keywords 表改为复合主键(word, type) 成功")
        }
    }

    /**
     * multiline-on-demand-extraction: 99→100
     * rssSources 表新增 ruleRoutes (多线路规则) + ruleEpisodes (多集规则) 两个字段
     * 仅 type=2 视频源使用,支持 CSS/JSONPath/XPath/JS 四种写法
     * 用 runCatching 包裹防止重复执行报错(参考 v3.26.0717-bug-fix-batch 经验)
     */
    private val migration_99_100 = object : Migration(99, 100) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE rssSources ADD COLUMN ruleRoutes TEXT")
                AppLog.put("AppDatabase Migration 99→100: rssSources 新增 ruleRoutes 字段成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 99→100: ruleRoutes 已存在或失败: ${e.message}")
            }
            kotlin.runCatching {
                db.execSQL("ALTER TABLE rssSources ADD COLUMN ruleEpisodes TEXT")
                AppLog.put("AppDatabase Migration 99→100: rssSources 新增 ruleEpisodes 字段成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 99→100: ruleEpisodes 已存在或失败: ${e.message}")
            }
        }
    }

    /**
     * AD-04: 100→101 新增 playHistories 表（播放历史跨会话进度恢复）
     */
    private val migration_100_101 = object : Migration(100, 101) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS playHistories(
                        articleUrl TEXT NOT NULL,
                        videoUrl TEXT NOT NULL,
                        position INTEGER NOT NULL DEFAULT 0,
                        duration INTEGER NOT NULL DEFAULT 0,
                        lastPlayTime INTEGER NOT NULL DEFAULT 0,
                        rssSourceId TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY(articleUrl, videoUrl)
                    )"""
                )
                AppLog.put("AppDatabase Migration 100→101: playHistories 表创建成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 100→101: playHistories 表创建失败: ${e.message}")
            }
        }
    }


    /**
     * B7: 101→102 新增 source_recycle_bin 表（回收站）
     */
    private val migration_101_102 = object : Migration(101, 102) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS source_recycle_bin(
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        type TEXT NOT NULL DEFAULT '',
                        key TEXT NOT NULL DEFAULT '',
                        name TEXT NOT NULL DEFAULT '',
                        groupName TEXT,
                        payload TEXT NOT NULL DEFAULT '',
                        deletedAt INTEGER NOT NULL DEFAULT 0,
                        expireAt INTEGER NOT NULL DEFAULT 0
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_source_recycle_bin_type ON source_recycle_bin(type)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_source_recycle_bin_key ON source_recycle_bin(key)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_source_recycle_bin_expireAt ON source_recycle_bin(expireAt)")
                AppLog.put("AppDatabase Migration 101→102: source_recycle_bin 表创建成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 101→102: source_recycle_bin 表创建失败: ${e.message}")
            }
        }
    }

    /**
     * precise-manage: 102→103 新增 url_records 表（网址记录）
     */
    private val migration_102_103 = object : Migration(102, 103) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS url_records(
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        url TEXT NOT NULL,
                        domain TEXT NOT NULL,
                        method TEXT NOT NULL,
                        sourceName TEXT,
                        sourceUrl TEXT,
                        timestamp INTEGER NOT NULL,
                        responseCode INTEGER NOT NULL,
                        duration INTEGER NOT NULL,
                        requestBody TEXT,
                        errorMsg TEXT
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_url_records_timestamp ON url_records(timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_url_records_domain ON url_records(domain)")
                AppLog.put("AppDatabase Migration 102→103: url_records 表创建成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 102→103: url_records 表创建失败: ${e.message}")
            }
        }
    }

    /**
     * source-folder-cover: 103→104 新增 source_group_covers 表（发现/订阅源分组封面）
     *
     * 建表 SQL 必须与 SourceGroupCover 实体导出的 schema 104.json 严格一致：
     * 复合主键 (kind, groupName)，无额外索引（主键已唯一，避免 Room 迁移校验不一致崩溃）。
     */
    private val migration_103_104 = object : Migration(103, 104) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `source_group_covers`(
                        `kind` TEXT NOT NULL,
                        `groupName` TEXT NOT NULL,
                        `cover` TEXT,
                        PRIMARY KEY(`kind`, `groupName`)
                    )"""
                )
                AppLog.put("AppDatabase Migration 103→104: source_group_covers 表创建成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 103→104: source_group_covers 表创建失败: ${e.message}")
            }
        }
    }

    private val migration_104_105 = object : Migration(104, 105) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `readRecordDaily` (
                        `date` TEXT NOT NULL,
                        `readTime` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`date`)
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `readRecentBooks` (
                        `bookUrl` TEXT NOT NULL,
                        `lastRead` INTEGER NOT NULL,
                        PRIMARY KEY(`bookUrl`)
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `paragraph_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL DEFAULT '',
                        `jsLib` TEXT NOT NULL DEFAULT '',
                        `loginUrl` TEXT NOT NULL DEFAULT '',
                        `loginUi` TEXT NOT NULL DEFAULT '',
                        `enabledCookieJar` INTEGER NOT NULL DEFAULT 0,
                        `script` TEXT NOT NULL DEFAULT '',
                        `timeoutMillisecond` INTEGER NOT NULL DEFAULT 3000,
                        `sortOrder` INTEGER NOT NULL DEFAULT 0,
                        `updateTime` INTEGER NOT NULL DEFAULT 0
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_paragraph_rules_id` ON `paragraph_rules` (`id`)")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `book_paragraph_rules` (
                        `bookUrl` TEXT NOT NULL,
                        `ruleId` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL DEFAULT 1,
                        `sortOrder` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`bookUrl`, `ruleId`),
                        FOREIGN KEY(`ruleId`) REFERENCES `paragraph_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_paragraph_rules_bookUrl` ON `book_paragraph_rules` (`bookUrl`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_paragraph_rules_ruleId` ON `book_paragraph_rules` (`ruleId`)")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `paragraph_rule_vars` (
                        `ruleId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        PRIMARY KEY(`ruleId`, `name`),
                        FOREIGN KEY(`ruleId`) REFERENCES `paragraph_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_paragraph_rule_vars_ruleId` ON `paragraph_rule_vars` (`ruleId`)")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `read_menu_custom_buttons` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL DEFAULT '',
                        `iconPath` TEXT NOT NULL DEFAULT '',
                        `jsLib` TEXT NOT NULL DEFAULT '',
                        `loginUrl` TEXT NOT NULL DEFAULT '',
                        `loginUi` TEXT NOT NULL DEFAULT '',
                        `enabledCookieJar` INTEGER NOT NULL DEFAULT 0,
                        `script` TEXT NOT NULL DEFAULT '',
                        `timeoutMillisecond` INTEGER NOT NULL DEFAULT 3000,
                        `sortOrder` INTEGER NOT NULL DEFAULT 0,
                        `updateTime` INTEGER NOT NULL DEFAULT 0
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_read_menu_custom_buttons_id` ON `read_menu_custom_buttons` (`id`)")
                AppLog.put("AppDatabase Migration 104→105: archive-ui 6 张新表创建成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 104→105: 新表创建失败: ${e.message}")
            }
        }
    }

    /**
     * archive-ui P1-F: 105→106 新增 AI 相关能力（共 19 张表，含 2 张 FTS4 虚拟表）
     *
     * - AI 智能体：ai_agent_sessions / ai_agent_jobs / ai_agent_traces
     * - AI 记忆：ai_memory_items / ai_memory_fragments + FTS4（ai_memory_items_fts / ai_memory_fragments_fts）
     * - AI 图片：ai_image_groups / ai_generated_images
     * - 书籍角色：book_characters / book_character_relations
     * - 章节摘要：book_ai_chapter_summaries
     * - 朗读角色与 BGM/SFX：ai_read_aloud_role_caches / read_aloud_bgm_groups / read_aloud_bgm_tracks / read_aloud_bgm_assignment_caches
     * - 朗读发言人分组：read_aloud_speaker_groups / read_aloud_speaker_group_items
     * - 朗读用量记录：ai_read_aloud_usage_records
     *
     * SQL 与 AiXxx/BookXxx/ReadAloudXxx 等实体导出的 schema 106 严格一一对应（列、默认值、主键、索引、外键）。
     * 禁 fallbackToDestructiveMigration；每条 execSQL 均以 runCatching 包裹并记录日志。
     */
    private val migration_105_106 = object : Migration(105, 106) {
        override fun migrate(db: SupportSQLiteDatabase) {
            runCatchingSql(db, "105→106 ai_agent_sessions") {
                """CREATE TABLE IF NOT EXISTS `ai_agent_sessions` (
                    `sessionId` TEXT NOT NULL,
                    `scope` TEXT NOT NULL DEFAULT '',
                    `status` TEXT NOT NULL DEFAULT '',
                    `currentGoal` TEXT NOT NULL DEFAULT '',
                    `currentTask` TEXT NOT NULL DEFAULT '',
                    `currentStep` TEXT NOT NULL DEFAULT '',
                    `contextJson` TEXT NOT NULL DEFAULT '',
                    `pendingConfirmationsJson` TEXT NOT NULL DEFAULT '',
                    `retryStateJson` TEXT NOT NULL DEFAULT '',
                    `lastError` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`sessionId`)
                )"""
            }
            runCatchingSql(db, "105→106 index_ai_agent_sessions_scope_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_sessions_scope_updatedAt` ON `ai_agent_sessions` (`scope`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_agent_sessions_status_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_sessions_status_updatedAt` ON `ai_agent_sessions` (`status`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 ai_agent_jobs") {
                """CREATE TABLE IF NOT EXISTS `ai_agent_jobs` (
                    `jobId` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL DEFAULT '',
                    `type` TEXT NOT NULL DEFAULT '',
                    `status` TEXT NOT NULL DEFAULT '',
                    `inputJson` TEXT NOT NULL DEFAULT '',
                    `checkpointJson` TEXT NOT NULL DEFAULT '',
                    `outputJson` TEXT NOT NULL DEFAULT '',
                    `error` TEXT NOT NULL DEFAULT '',
                    `retryCount` INTEGER NOT NULL DEFAULT 0,
                    `maxRetry` INTEGER NOT NULL DEFAULT 2,
                    `nextRunAt` INTEGER NOT NULL DEFAULT 0,
                    `leaseUntil` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`jobId`)
                )"""
            }
            runCatchingSql(db, "105→106 index_ai_agent_jobs_sessionId_createdAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_jobs_sessionId_createdAt` ON `ai_agent_jobs` (`sessionId`, `createdAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_agent_jobs_status_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_jobs_status_updatedAt` ON `ai_agent_jobs` (`status`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_agent_jobs_type_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_jobs_type_updatedAt` ON `ai_agent_jobs` (`type`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 ai_agent_traces") {
                """CREATE TABLE IF NOT EXISTS `ai_agent_traces` (
                    `traceId` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL DEFAULT '',
                    `jobId` TEXT NOT NULL DEFAULT '',
                    `round` INTEGER NOT NULL DEFAULT 0,
                    `eventType` TEXT NOT NULL DEFAULT '',
                    `payloadJson` TEXT NOT NULL DEFAULT '',
                    `usageJson` TEXT NOT NULL DEFAULT '',
                    `success` INTEGER NOT NULL DEFAULT 1,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`traceId`)
                )"""
            }
            runCatchingSql(db, "105→106 index_ai_agent_traces_jobId_round_createdAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_traces_jobId_round_createdAt` ON `ai_agent_traces` (`jobId`, `round`, `createdAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_agent_traces_sessionId_createdAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_traces_sessionId_createdAt` ON `ai_agent_traces` (`sessionId`, `createdAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_agent_traces_eventType_createdAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_agent_traces_eventType_createdAt` ON `ai_agent_traces` (`eventType`, `createdAt`)"
            }
            runCatchingSql(db, "105→106 ai_memory_items") {
                """CREATE TABLE IF NOT EXISTS `ai_memory_items` (
                    `memoryId` TEXT NOT NULL,
                    `scope` TEXT NOT NULL DEFAULT '',
                    `bookKey` TEXT NOT NULL DEFAULT '',
                    `sessionId` TEXT NOT NULL DEFAULT '',
                    `type` TEXT NOT NULL DEFAULT '',
                    `subject` TEXT NOT NULL DEFAULT '',
                    `predicate` TEXT NOT NULL DEFAULT '',
                    `objectValue` TEXT NOT NULL DEFAULT '',
                    `content` TEXT NOT NULL DEFAULT '',
                    `confidence` INTEGER NOT NULL DEFAULT 50,
                    `importance` INTEGER NOT NULL DEFAULT 50,
                    `sourceIds` TEXT NOT NULL DEFAULT '',
                    `sourceChapterIndex` INTEGER NOT NULL DEFAULT -1,
                    `fingerprint` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    `lastUsedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`memoryId`)
                )"""
            }
            runCatchingSql(db, "105→106 index_ai_memory_items_scope_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_items_scope_updatedAt` ON `ai_memory_items` (`scope`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_items_bookKey_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_items_bookKey_updatedAt` ON `ai_memory_items` (`bookKey`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_items_sessionId_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_items_sessionId_updatedAt` ON `ai_memory_items` (`sessionId`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_items_type_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_items_type_updatedAt` ON `ai_memory_items` (`type`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_items_fingerprint") {
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_ai_memory_items_fingerprint` ON `ai_memory_items` (`fingerprint`)"
            }
            runCatchingSql(db, "105→106 ai_memory_fragments") {
                """CREATE TABLE IF NOT EXISTS `ai_memory_fragments` (
                    `fragmentId` TEXT NOT NULL,
                    `scope` TEXT NOT NULL DEFAULT '',
                    `bookKey` TEXT NOT NULL DEFAULT '',
                    `sessionId` TEXT NOT NULL DEFAULT '',
                    `sourceType` TEXT NOT NULL DEFAULT '',
                    `title` TEXT NOT NULL DEFAULT '',
                    `content` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT -1,
                    `chapterTitle` TEXT NOT NULL DEFAULT '',
                    `paragraphStart` INTEGER NOT NULL DEFAULT -1,
                    `paragraphEnd` INTEGER NOT NULL DEFAULT -1,
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `importance` INTEGER NOT NULL DEFAULT 50,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    `lastUsedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`fragmentId`)
                )"""
            }
            runCatchingSql(db, "105→106 index_ai_memory_fragments_scope_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_fragments_scope_updatedAt` ON `ai_memory_fragments` (`scope`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_fragments_bookKey_chapterIndex") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_fragments_bookKey_chapterIndex` ON `ai_memory_fragments` (`bookKey`, `chapterIndex`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_fragments_sessionId_updatedAt") {
                "CREATE INDEX IF NOT EXISTS `index_ai_memory_fragments_sessionId_updatedAt` ON `ai_memory_fragments` (`sessionId`, `updatedAt`)"
            }
            runCatchingSql(db, "105→106 index_ai_memory_fragments_contentHash") {
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_ai_memory_fragments_contentHash` ON `ai_memory_fragments` (`contentHash`)"
            }
            runCatchingSql(db, "105→106 ai_memory_items_fts") {
                """CREATE VIRTUAL TABLE IF NOT EXISTS `ai_memory_items_fts`
                USING FTS4(`memoryId` TEXT NOT NULL, `subject` TEXT NOT NULL, `predicate` TEXT NOT NULL, `objectValue` TEXT NOT NULL, `content` TEXT NOT NULL)"""
            }
            runCatchingSql(db, "105→106 ai_memory_fragments_fts") {
                """CREATE VIRTUAL TABLE IF NOT EXISTS `ai_memory_fragments_fts`
                USING FTS4(`fragmentId` TEXT NOT NULL, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `chapterTitle` TEXT NOT NULL)"""
            }
            runCatchingSql(db, "105→106 ai_image_groups") {
                """CREATE TABLE IF NOT EXISTS `ai_image_groups` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `sortOrder` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )"""
            }
            runCatchingSql(db, "105→106 ai_generated_images") {
                """CREATE TABLE IF NOT EXISTS `ai_generated_images` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `prompt` TEXT NOT NULL,
                    `providerId` TEXT NOT NULL,
                    `providerName` TEXT NOT NULL,
                    `model` TEXT NOT NULL,
                    `localPath` TEXT NOT NULL,
                    `originalSource` TEXT NOT NULL,
                    `bookKey` TEXT NOT NULL,
                    `bookName` TEXT NOT NULL,
                    `bookAuthor` TEXT NOT NULL,
                    `chapterKey` TEXT NOT NULL,
                    `chapterIndex` INTEGER NOT NULL,
                    `chapterTitle` TEXT NOT NULL,
                    `characterId` INTEGER NOT NULL,
                    `characterName` TEXT NOT NULL,
                    `sourceType` TEXT NOT NULL,
                    `sourceText` TEXT NOT NULL,
                    `favorite` INTEGER NOT NULL,
                    `groupId` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )"""
            }
            runCatchingSql(db, "105→106 ai_generated_images 索引") {
                """CREATE INDEX IF NOT EXISTS `index_ai_generated_images_groupId` ON `ai_generated_images` (`groupId`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_favorite` ON `ai_generated_images` (`favorite`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_createdAt` ON `ai_generated_images` (`createdAt`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_bookKey` ON `ai_generated_images` (`bookKey`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_chapterKey` ON `ai_generated_images` (`chapterKey`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_characterId` ON `ai_generated_images` (`characterId`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_generated_images_sourceType` ON `ai_generated_images` (`sourceType`)"""
            }
            runCatchingSql(db, "105→106 book_characters") {
                """CREATE TABLE IF NOT EXISTS `book_characters` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `name` TEXT NOT NULL DEFAULT '',
                    `avatar` TEXT NOT NULL DEFAULT '',
                    `gender` TEXT NOT NULL DEFAULT '',
                    `identity` TEXT NOT NULL DEFAULT '',
                    `skills` TEXT NOT NULL DEFAULT '',
                    `attributes` TEXT NOT NULL DEFAULT '',
                    `appearance` TEXT NOT NULL DEFAULT '',
                    `personality` TEXT NOT NULL DEFAULT '',
                    `biography` TEXT NOT NULL DEFAULT '',
                    `speechRouteJson` TEXT NOT NULL DEFAULT '',
                    `autoCreated` INTEGER NOT NULL DEFAULT 0,
                    `source` TEXT NOT NULL DEFAULT '',
                    `lastDetectedAt` INTEGER NOT NULL DEFAULT 0,
                    `roleLevel` INTEGER NOT NULL DEFAULT 0,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 book_characters 索引") {
                """CREATE INDEX IF NOT EXISTS `index_book_characters_bookUrl` ON `book_characters` (`bookUrl`)
                ;CREATE UNIQUE INDEX IF NOT EXISTS `index_book_characters_bookUrl_name` ON `book_characters` (`bookUrl`, `name`)"""
            }
            runCatchingSql(db, "105→106 book_character_relations") {
                """CREATE TABLE IF NOT EXISTS `book_character_relations` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `fromCharacterId` INTEGER NOT NULL DEFAULT 0,
                    `toCharacterId` INTEGER NOT NULL DEFAULT 0,
                    `relationName` TEXT NOT NULL DEFAULT '',
                    `relationType` TEXT NOT NULL DEFAULT '',
                    `description` TEXT NOT NULL DEFAULT '',
                    `strength` INTEGER NOT NULL DEFAULT 50,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY(`fromCharacterId`) REFERENCES `book_characters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`toCharacterId`) REFERENCES `book_characters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )"""
            }
            runCatchingSql(db, "105→106 book_character_relations 索引") {
                """CREATE INDEX IF NOT EXISTS `index_book_character_relations_bookUrl` ON `book_character_relations` (`bookUrl`)
                ;CREATE INDEX IF NOT EXISTS `index_book_character_relations_fromCharacterId` ON `book_character_relations` (`fromCharacterId`)
                ;CREATE INDEX IF NOT EXISTS `index_book_character_relations_toCharacterId` ON `book_character_relations` (`toCharacterId`)
                ;CREATE UNIQUE INDEX IF NOT EXISTS `index_book_character_relations_bookUrl_fromCharacterId_toCharacterId_relationName` ON `book_character_relations` (`bookUrl`, `fromCharacterId`, `toCharacterId`, `relationName`)"""
            }
            runCatchingSql(db, "105→106 book_ai_chapter_summaries") {
                """CREATE TABLE IF NOT EXISTS `book_ai_chapter_summaries` (
                    `cacheKey` TEXT NOT NULL,
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `bookName` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `chapterKey` TEXT NOT NULL DEFAULT '',
                    `chapterTitle` TEXT NOT NULL DEFAULT '',
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `modelId` TEXT NOT NULL DEFAULT '',
                    `modelName` TEXT NOT NULL DEFAULT '',
                    `summary` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`cacheKey`)
                )"""
            }
            runCatchingSql(db, "105→106 book_ai_chapter_summaries 索引") {
                """CREATE INDEX IF NOT EXISTS `index_book_ai_chapter_summaries_bookUrl_chapterIndex` ON `book_ai_chapter_summaries` (`bookUrl`, `chapterIndex`)
                ;CREATE INDEX IF NOT EXISTS `index_book_ai_chapter_summaries_bookUrl_contentHash` ON `book_ai_chapter_summaries` (`bookUrl`, `contentHash`)"""
            }
            runCatchingSql(db, "105→106 ai_read_aloud_role_caches") {
                """CREATE TABLE IF NOT EXISTS `ai_read_aloud_role_caches` (
                    `cacheKey` TEXT NOT NULL,
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `chapterKey` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `chapterTitle` TEXT NOT NULL DEFAULT '',
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `mode` TEXT NOT NULL DEFAULT '',
                    `paragraphCount` INTEGER NOT NULL DEFAULT 0,
                    `status` TEXT NOT NULL DEFAULT 'success',
                    `retryCount` INTEGER NOT NULL DEFAULT 0,
                    `lastError` TEXT NOT NULL DEFAULT '',
                    `createdCharacterIdsJson` TEXT NOT NULL DEFAULT '',
                    `characterHash` TEXT NOT NULL DEFAULT '',
                    `voiceHash` TEXT NOT NULL DEFAULT '',
                    `segmentsJson` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`cacheKey`)
                )"""
            }
            runCatchingSql(db, "105→106 ai_read_aloud_role_caches 索引") {
                """CREATE INDEX IF NOT EXISTS `index_ai_read_aloud_role_caches_bookUrl_chapterIndex` ON `ai_read_aloud_role_caches` (`bookUrl`, `chapterIndex`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_read_aloud_role_caches_bookUrl_contentHash` ON `ai_read_aloud_role_caches` (`bookUrl`, `contentHash`)"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_groups") {
                """CREATE TABLE IF NOT EXISTS `read_aloud_bgm_groups` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL DEFAULT '',
                    `assetType` TEXT NOT NULL DEFAULT 'bgm',
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_groups 索引") {
                """CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_groups_sortOrder_id` ON `read_aloud_bgm_groups` (`sortOrder`, `id`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_groups_assetType_sortOrder_id` ON `read_aloud_bgm_groups` (`assetType`, `sortOrder`, `id`)"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_tracks") {
                """CREATE TABLE IF NOT EXISTS `read_aloud_bgm_tracks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `groupId` INTEGER NOT NULL DEFAULT 0,
                    `assetType` TEXT NOT NULL DEFAULT 'bgm',
                    `name` TEXT NOT NULL DEFAULT '',
                    `fileName` TEXT NOT NULL DEFAULT '',
                    `filePath` TEXT NOT NULL DEFAULT '',
                    `tags` TEXT NOT NULL DEFAULT '',
                    `checksum` TEXT NOT NULL DEFAULT '',
                    `durationMs` INTEGER NOT NULL DEFAULT 0,
                    `defaultVolume` REAL NOT NULL DEFAULT 1.0,
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_tracks 索引") {
                """CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_tracks_groupId_sortOrder_id` ON `read_aloud_bgm_tracks` (`groupId`, `sortOrder`, `id`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_tracks_assetType_enabled_groupId_sortOrder_id` ON `read_aloud_bgm_tracks` (`assetType`, `enabled`, `groupId`, `sortOrder`, `id`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_tracks_checksum` ON `read_aloud_bgm_tracks` (`checksum`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_tracks_enabled` ON `read_aloud_bgm_tracks` (`enabled`)"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_assignment_caches") {
                """CREATE TABLE IF NOT EXISTS `read_aloud_bgm_assignment_caches` (
                    `cacheKey` TEXT NOT NULL,
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `chapterKey` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `chapterTitle` TEXT NOT NULL DEFAULT '',
                    `contentHash` TEXT NOT NULL DEFAULT '',
                    `modelId` TEXT NOT NULL DEFAULT '',
                    `catalogHash` TEXT NOT NULL DEFAULT '',
                    `assignmentsJson` TEXT NOT NULL DEFAULT '',
                    `status` TEXT NOT NULL DEFAULT 'success',
                    `lastError` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`cacheKey`)
                )"""
            }
            runCatchingSql(db, "105→106 read_aloud_bgm_assignment_caches 索引") {
                """CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_assignment_caches_bookUrl_chapterIndex` ON `read_aloud_bgm_assignment_caches` (`bookUrl`, `chapterIndex`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_bgm_assignment_caches_bookUrl_contentHash` ON `read_aloud_bgm_assignment_caches` (`bookUrl`, `contentHash`)"""
            }
            runCatchingSql(db, "105→106 read_aloud_speaker_groups") {
                """CREATE TABLE IF NOT EXISTS `read_aloud_speaker_groups` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL DEFAULT '',
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 read_aloud_speaker_groups 索引") {
                """CREATE INDEX IF NOT EXISTS `index_read_aloud_speaker_groups_enabled_sortOrder_id` ON `read_aloud_speaker_groups` (`enabled`, `sortOrder`, `id`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_speaker_groups_sortOrder_id` ON `read_aloud_speaker_groups` (`sortOrder`, `id`)"""
            }
            runCatchingSql(db, "105→106 read_aloud_speaker_group_items") {
                """CREATE TABLE IF NOT EXISTS `read_aloud_speaker_group_items` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `groupId` INTEGER NOT NULL DEFAULT 0,
                    `engineType` TEXT NOT NULL DEFAULT '',
                    `engineValue` TEXT NOT NULL DEFAULT '',
                    `engineName` TEXT NOT NULL DEFAULT '',
                    `speakerName` TEXT NOT NULL DEFAULT '',
                    `toneID` TEXT NOT NULL DEFAULT '',
                    `sourceGroupId` TEXT NOT NULL DEFAULT '',
                    `sourceGroupName` TEXT NOT NULL DEFAULT '',
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `createdAt` INTEGER NOT NULL DEFAULT 0,
                    `updatedAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 read_aloud_speaker_group_items 索引") {
                """CREATE INDEX IF NOT EXISTS `index_read_aloud_speaker_group_items_groupId_sortOrder_id` ON `read_aloud_speaker_group_items` (`groupId`, `sortOrder`, `id`)
                ;CREATE INDEX IF NOT EXISTS `index_read_aloud_speaker_group_items_engineType_engineValue_toneID` ON `read_aloud_speaker_group_items` (`engineType`, `engineValue`, `toneID`)"""
            }
            runCatchingSql(db, "105→106 ai_read_aloud_usage_records") {
                """CREATE TABLE IF NOT EXISTS `ai_read_aloud_usage_records` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `type` TEXT NOT NULL DEFAULT '',
                    `status` TEXT NOT NULL DEFAULT '',
                    `bookUrl` TEXT NOT NULL DEFAULT '',
                    `bookName` TEXT NOT NULL DEFAULT '',
                    `chapterTitle` TEXT NOT NULL DEFAULT '',
                    `chapterIndex` INTEGER NOT NULL DEFAULT 0,
                    `cacheKey` TEXT NOT NULL DEFAULT '',
                    `batchName` TEXT NOT NULL DEFAULT '',
                    `providerName` TEXT NOT NULL DEFAULT '',
                    `modelId` TEXT NOT NULL DEFAULT '',
                    `elapsedMillis` INTEGER NOT NULL DEFAULT 0,
                    `requestCount` INTEGER NOT NULL DEFAULT 0,
                    `inputTokens` INTEGER NOT NULL DEFAULT 0,
                    `cachedInputTokens` INTEGER NOT NULL DEFAULT 0,
                    `outputTokens` INTEGER NOT NULL DEFAULT 0,
                    `totalTokens` INTEGER NOT NULL DEFAULT 0,
                    `summary` TEXT NOT NULL DEFAULT '',
                    `error` TEXT NOT NULL DEFAULT '',
                    `createdAt` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            runCatchingSql(db, "105→106 ai_read_aloud_usage_records 索引") {
                """CREATE INDEX IF NOT EXISTS `index_ai_read_aloud_usage_records_type_createdAt` ON `ai_read_aloud_usage_records` (`type`, `createdAt`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_read_aloud_usage_records_bookUrl_chapterIndex` ON `ai_read_aloud_usage_records` (`bookUrl`, `chapterIndex`)
                ;CREATE INDEX IF NOT EXISTS `index_ai_read_aloud_usage_records_cacheKey` ON `ai_read_aloud_usage_records` (`cacheKey`)"""
            }
            // httpTTS 新增 synthesisThreadCount/speakersJson/emotionsJson 列（speech 引擎配置）
            runCatchingSql(db, "105→106 httpTTS add synthesisThreadCount") {
                """ALTER TABLE `httpTTS` ADD COLUMN `synthesisThreadCount` INTEGER NOT NULL DEFAULT 1"""
            }
            runCatchingSql(db, "105→106 httpTTS add speakersJson") {
                """ALTER TABLE `httpTTS` ADD COLUMN `speakersJson` TEXT NOT NULL DEFAULT ''"""
            }
            runCatchingSql(db, "105→106 httpTTS add emotionsJson") {
                """ALTER TABLE `httpTTS` ADD COLUMN `emotionsJson` TEXT NOT NULL DEFAULT ''"""
            }
            AppLog.put("AppDatabase Migration 105→106: AI 相关 19 张新表创建成功")
        }

        private fun runCatchingSql(
            db: SupportSQLiteDatabase,
            tag: String,
            sql: () -> String
        ) {
            sql().split(";").map { it.trim() }.filter { it.isNotBlank() }
                .forEach { stmt ->
                    kotlin.runCatching { db.execSQL(stmt) }
                        .onFailure { e ->
                            AppLog.put("AppDatabase Migration 105→106: [$tag] 执行失败: ${e.message}")
                        }
                }
        }
    }

    private val migration_106_107 = object : Migration(106, 107) {
        override fun migrate(db: SupportSQLiteDatabase) {
            runCatchingSql(db, "106→107 download_tasks create") {
                """CREATE TABLE IF NOT EXISTS `download_tasks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `url` TEXT NOT NULL,
                    `fileName` TEXT NOT NULL DEFAULT '',
                    `taskType` TEXT NOT NULL DEFAULT 'DIRECT',
                    `headersJson` TEXT,
                    `status` TEXT NOT NULL DEFAULT 'WAITING',
                    `progress` INTEGER NOT NULL DEFAULT 0,
                    `totalSize` INTEGER NOT NULL DEFAULT 0,
                    `downloadedSize` INTEGER NOT NULL DEFAULT 0,
                    `speed` INTEGER NOT NULL DEFAULT 0,
                    `errorCode` TEXT,
                    `errorMsg` TEXT,
                    `localPath` TEXT,
                    `targetDir` TEXT,
                    `resumePointJson` TEXT,
                    `segmentsJson` TEXT,
                    `startTime` INTEGER NOT NULL DEFAULT 0
                )"""
            }
            AppLog.put("AppDatabase Migration 106→107: download_tasks 表创建成功")
        }

        private fun runCatchingSql(
            db: SupportSQLiteDatabase,
            tag: String,
            sql: () -> String
        ) {
            // 简化说明：execSQL 一次仅执行一条语句，分号拼接多条会漏执行；按分号拆分逐条执行（建表/索引导入语句内部无分号，安全）
            sql().split(";").map { it.trim() }.filter { it.isNotBlank() }
                .forEach { stmt ->
                    kotlin.runCatching { db.execSQL(stmt) }
                        .onFailure { e ->
                            AppLog.put("AppDatabase Migration 105→106: [$tag] 执行失败: ${e.message}")
                        }
                }
        }
    }

    /**
     * B8（download-manager-optimize）：download_tasks 删 3 个零写入僵尸列
     * （errorMsg/resumePointJson/segmentsJson，@Update 全量回写有误用风险）。
     * targetDir 列 v107 已存在（仅补代码写入）。SQLite minSdk=23 无 DROP COLUMN，走建新表迁数据。
     * 注意新表 DDL 与实体 Room schema 严格一致（无 DEFAULT 子句）。
     */
    private val migration_107_108 = object : Migration(107, 108) {
        override fun migrate(db: SupportSQLiteDatabase) {
            runCatchingSql(db, "107→108 download_tasks rebuild drop dead columns") {
                """CREATE TABLE IF NOT EXISTS `download_tasks_new` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `url` TEXT NOT NULL,
                    `fileName` TEXT NOT NULL,
                    `taskType` TEXT NOT NULL,
                    `headersJson` TEXT,
                    `status` TEXT NOT NULL,
                    `progress` INTEGER NOT NULL,
                    `totalSize` INTEGER NOT NULL,
                    `downloadedSize` INTEGER NOT NULL,
                    `speed` INTEGER NOT NULL,
                    `errorCode` TEXT,
                    `localPath` TEXT,
                    `targetDir` TEXT,
                    `startTime` INTEGER NOT NULL
                )"""
            }
            runCatchingSql(db, "107→108 copy data") {
                """INSERT INTO `download_tasks_new` (
                    `id`, `url`, `fileName`, `taskType`, `headersJson`, `status`, `progress`,
                    `totalSize`, `downloadedSize`, `speed`, `errorCode`, `localPath`, `targetDir`, `startTime`
                ) SELECT
                    `id`, `url`, `fileName`, `taskType`, `headersJson`, `status`, `progress`,
                    `totalSize`, `downloadedSize`, `speed`, `errorCode`, `localPath`, `targetDir`, `startTime`
                FROM `download_tasks`"""
            }
            runCatchingSql(db, "107→108 drop old") { "DROP TABLE `download_tasks`" }
            runCatchingSql(db, "107→108 rename") {
                "ALTER TABLE `download_tasks_new` RENAME TO `download_tasks`"
            }
            AppLog.put("AppDatabase Migration 107→108: download_tasks 僵尸列清理完成")
        }

        private fun runCatchingSql(
            db: SupportSQLiteDatabase,
            tag: String,
            sql: () -> String
        ) {
            // 简化说明：execSQL 一次仅执行一条语句，分号拼接多条会漏执行；按分号拆分逐条执行（建表/索引导入语句内部无分号，安全）
            sql().split(";").map { it.trim() }.filter { it.isNotBlank() }
                .forEach { stmt ->
                    kotlin.runCatching { db.execSQL(stmt) }
                        .onFailure { e ->
                            AppLog.put("AppDatabase Migration 107→108: [$tag] 执行失败: ${e.message}")
                        }
                }
        }
    }

    /**
     * video-sniff-403-and-rss-classic-fix 4.8e（用户裁决方案A）：playHistories 主键
     * (articleUrl, videoUrl) 扩为 (articleUrl, videoUrl, rssSourceId)，播放进度按订阅源隔离
     * （同一 m3u8 被多线路/多源复用时不再互相覆盖进度）。
     * SQLite 无法直接修改主键，走建新表迁数据；v108 旧表无索引，无需重建索引。
     * 注意：历史遗留 rssSourceId='' 的记录迁移后仍为 ''，同文章同视频经旧逻辑以
     * rssSourceId='' 保存时仍会覆盖该条，属预期（4.8b 起新数据已填充源ID）。
     * 新表 DDL 与实体 Room schema 严格一致（列序/类型/NOT NULL/DEFAULT 子句）。
     */
    /**
     * next-stage-mainline W3（AD-07）：110→111
     * books 增列 `voiceParagraphAnchor` / `voiceParagraphAnchorChapter` —— **仅 ALTER 增列**，
     * 不 DROP 不重建（零数据风险）。用途：朗读进度按「段落」恢复；与 `durChapterPos`
     * （多义：文字首行索引 / 漫画图片序号）**解耦**，避免三方互相覆盖。
     */
    /**
     * next-stage-mainline W8（AD-12）：111→112
     * 新建 `sceneBookmarks`（名场面书签：三路径打标 + AI 描述 + 按书聚合回看）。
     * **仅 CREATE TABLE**，不 DROP 不重建（零数据风险）；列名/类型/非空与 Room 实体 `SceneBookmark`
     * 严格一致（id 自增整数主键 + 12 列，全部 NOT NULL；**不写 SQL DEFAULT** —— 默认值全部由实体侧
     * Kotlin 默认值承担，避免 Room `TableInfo` 校验失配）。
     */
    private val migration_111_112 = object : Migration(111, 112) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS `sceneBookmarks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `time` INTEGER NOT NULL,
                    `bookUrl` TEXT NOT NULL,
                    `bookName` TEXT NOT NULL,
                    `bookAuthor` TEXT NOT NULL,
                    `chapterIndex` INTEGER NOT NULL,
                    `chapterName` TEXT NOT NULL,
                    `contentKind` INTEGER NOT NULL,
                    `anchor` TEXT NOT NULL,
                    `text` TEXT NOT NULL,
                    `desc` TEXT NOT NULL,
                    `tags` TEXT NOT NULL,
                    `style` TEXT NOT NULL
                )"""
            )
            AppLog.put("AppDatabase Migration 111→112: 新建 sceneBookmarks（名场面书签）完成")
        }
    }

    private val migration_110_111 = object : Migration(110, 111) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val statements = listOf(
                "110→111 books add voiceParagraphAnchor" to
                        "ALTER TABLE `books` ADD COLUMN `voiceParagraphAnchor` INTEGER NOT NULL DEFAULT 0",
                "110→111 books add voiceParagraphAnchorChapter" to
                        "ALTER TABLE `books` ADD COLUMN `voiceParagraphAnchorChapter` INTEGER NOT NULL DEFAULT -1"
            )
            statements.forEach { (tag, sql) ->
                kotlin.runCatching { db.execSQL(sql) }
                    .onFailure { e ->
                        AppLog.put("AppDatabase Migration [$tag] 执行失败: ${e.message}")
                    }
            }
            AppLog.put("AppDatabase Migration 110→111: books 增列(voiceParagraphAnchor/voiceParagraphAnchorChapter) 完成")
        }
    }

    /**
     * optimize-tts-engine（AD-04/AD-09）：109→110
     * ①httpTTS 增列 type（1=http 模板/2=script）+ script（JS 源码）——ALTER 增列，不 DROP 不重建
     * ②ttsCastingTemplates 建表（多角色选角模板）——DDL 与 Room schema 严格一致
     */
    private val migration_109_110 = object : Migration(109, 110) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val statements = listOf(
                "109→110 httpTTS add type" to
                        "ALTER TABLE `httpTTS` ADD COLUMN `type` INTEGER NOT NULL DEFAULT 1",
                "109→110 httpTTS add script" to
                        "ALTER TABLE `httpTTS` ADD COLUMN `script` TEXT NOT NULL DEFAULT ''",
                "109→110 create ttsCastingTemplates" to
                        ("""CREATE TABLE IF NOT EXISTS `ttsCastingTemplates` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL DEFAULT '',
                    `builtin` INTEGER NOT NULL DEFAULT 0,
                    `enabled` INTEGER NOT NULL DEFAULT 1,
                    `sortOrder` INTEGER NOT NULL DEFAULT 0,
                    `rulesJson` TEXT NOT NULL DEFAULT '',
                    `fallbackSourceJson` TEXT NOT NULL DEFAULT '',
                    `lastUpdateTime` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )""")
            )
            statements.forEach { (tag, sql) ->
                kotlin.runCatching { db.execSQL(sql) }
                    .onFailure { e ->
                        AppLog.put("AppDatabase Migration [$tag] 执行失败: ${e.message}")
                    }
            }
            AppLog.put("AppDatabase Migration 109→110: httpTTS 增列(type/script)+ttsCastingTemplates 建表完成")
        }
    }

    private val migration_108_109 = object : Migration(108, 109) {
        override fun migrate(db: SupportSQLiteDatabase) {
            runCatchingSql(db, "108→109 playHistories rebuild add rssSourceId to PK") {
                """CREATE TABLE IF NOT EXISTS `playHistories_new` (
                    `articleUrl` TEXT NOT NULL,
                    `videoUrl` TEXT NOT NULL,
                    `position` INTEGER NOT NULL DEFAULT 0,
                    `duration` INTEGER NOT NULL DEFAULT 0,
                    `lastPlayTime` INTEGER NOT NULL DEFAULT 0,
                    `rssSourceId` TEXT NOT NULL DEFAULT '',
                    PRIMARY KEY(`articleUrl`, `videoUrl`, `rssSourceId`)
                )"""
            }
            runCatchingSql(db, "108→109 copy data") {
                """INSERT INTO `playHistories_new` (
                    `articleUrl`, `videoUrl`, `position`, `duration`, `lastPlayTime`, `rssSourceId`
                ) SELECT
                    `articleUrl`, `videoUrl`, `position`, `duration`, `lastPlayTime`, `rssSourceId`
                FROM `playHistories`"""
            }
            runCatchingSql(db, "108→109 drop old") { "DROP TABLE `playHistories`" }
            runCatchingSql(db, "108→109 rename") {
                "ALTER TABLE `playHistories_new` RENAME TO `playHistories`"
            }
            AppLog.put("AppDatabase Migration 108→109: playHistories 主键扩列(rssSourceId)完成")
        }

        private fun runCatchingSql(
            db: SupportSQLiteDatabase,
            tag: String,
            sql: () -> String
        ) {
            // 简化说明：execSQL 一次仅执行一条语句，分号拼接多条会漏执行；按分号拆分逐条执行（建表语句内部无分号，安全）
            sql().split(";").map { it.trim() }.filter { it.isNotBlank() }
                .forEach { stmt ->
                    kotlin.runCatching { db.execSQL(stmt) }
                        .onFailure { e ->
                            AppLog.put("AppDatabase Migration 108→109: [$tag] 执行失败: ${e.message}")
                        }
                }
        }
    }


    @Suppress("ClassName")
    class Migration_54_55 : AutoMigrationSpec {

        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                update books set type = ${BookType.audio}
                where type = ${BookSourceType.audio}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.image}
                where type = ${BookSourceType.image}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.webFile}
                where type = ${BookSourceType.file}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = ${BookType.text}
                where type = ${BookSourceType.default}
            """.trimIndent()
            )
            db.execSQL(
                """
                update books set type = type | ${BookType.local}
                where origin like '${BookType.localTag}%' or origin like '${BookType.webDavTag}%'
            """.trimIndent()
            )
        }

    }


    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "book_sources",
        columnName = "enabledReview"
    )
    class Migration_64_65 : AutoMigrationSpec

    @Suppress("ClassName")
    class Migration_80_81 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
            CREATE TABLE rssArticles_new (
                origin TEXT NOT NULL DEFAULT '',
                sort TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                `order` INTEGER NOT NULL DEFAULT 0,
                link TEXT NOT NULL DEFAULT '',
                pubDate TEXT,
                description TEXT,
                content TEXT,
                image TEXT,
                `group` TEXT NOT NULL DEFAULT '默认分组',
                read INTEGER NOT NULL DEFAULT 0,
                variable TEXT,
                PRIMARY KEY (origin, link, sort)
            )
        """.trimIndent())
            db.execSQL("""
            INSERT INTO rssArticles_new (origin, sort, title, `order`, link, pubDate, description, content, image, `group`, read, variable)
            SELECT origin, sort, title, `order`, link, pubDate, description, content, image, `group`, read, variable FROM rssArticles
        """.trimIndent())
            db.execSQL("DROP TABLE rssArticles")
            db.execSQL("ALTER TABLE rssArticles_new RENAME TO rssArticles")
        }
    }

    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "rssArticles",
        columnName = "ratio"
    )
    class Migration_83_84 : AutoMigrationSpec

    @Suppress("ClassName")
    @DeleteColumn(
        tableName = "chapters",
        columnName = "lyric"
    )
    @DeleteColumn(
        tableName = "chapters",
        columnName = "reviewImg"
    )
    class Migration_84_85 : AutoMigrationSpec

    /**
     * 121 → 122（js-rss-source AD-01）：`rssSources` 新增 `mainJs`（单文件 JS 订阅源脚本）。
     *
     * 只 `ALTER TABLE ADD COLUMN`（无 DROP / 无 RENAME，零数据风险）。
     * 该列为可空 TEXT，无需默认值；JS 判定口径见 `RssJsSourceExtensions.isJsRssSource()`。
     */
    private val migration_121_122 = object : Migration(121, 122) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `rssSources` ADD COLUMN `mainJs` TEXT")
                AppLog.put("AppDatabase Migration 121→122: rssSources 新增 mainJs 字段成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 121→122: rssSources 新增 mainJs 字段失败: ${e.message}")
            }
        }
    }

    /**
     * 122 → 123（N-09 书架搜索 FTS4）：新增 `book_search_fts` 虚拟表。
     *
     * 仅建空表；历史书籍由 `BookSearchIndexer.ensureIndexed()` 在应用启动 IO 线程按字切分后回填
     * （SQL 迁移无法做中文分词）。新建/更新/删除由 BookDao 在同一事务内增量维护。
     */
    private val migration_122_123 = object : Migration(122, 123) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                // 必须与 Room 对 @Fts4 实体生成的结构完全一致（含 TEXT NOT NULL），否则开库校验失败崩溃
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `book_search_fts` USING FTS4(" +
                        "`bookUrl` TEXT NOT NULL, `bookName` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, `pinyin` TEXT NOT NULL)"
                )
                AppLog.put("AppDatabase Migration 122→123: 创建 book_search_fts 成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 122→123: 创建 book_search_fts 失败: ${e.message}")
            }
        }
    }

    /** 123 → 124（N-09 笔记）：FTS4 不支持 ALTER ADD COLUMN，重建表以新增 `noteText` 列；启动时由 indexer 回填。 */
    private val migration_123_124 = object : Migration(123, 124) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("DROP TABLE IF EXISTS `book_search_fts`")
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `book_search_fts` USING FTS4(" +
                        "`bookUrl` TEXT NOT NULL, `bookName` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, `noteText` TEXT NOT NULL, `pinyin` TEXT NOT NULL)"
                )
                AppLog.put("AppDatabase Migration 123→124: 重建 book_search_fts（新增 noteText）成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 123→124: 重建 book_search_fts 失败: ${e.message}")
            }
        }
    }

    /**
     * 124 → 125（R21.1 下载场景）：`download_tasks` 新增 `scene`（VIDEO / APP_UPDATE / OTHER）。
     * 存量任务一律落 `OTHER`，与改造前行为一致。
     */
    private val migration_124_125 = object : Migration(124, 125) {
        override fun migrate(db: SupportSQLiteDatabase) {
            kotlin.runCatching {
                db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `scene` TEXT NOT NULL DEFAULT 'OTHER'")
                AppLog.put("AppDatabase Migration 124→125: download_tasks 新增 scene 成功")
            }.onFailure { e ->
                AppLog.put("AppDatabase Migration 124→125: download_tasks 新增 scene 失败: ${e.message}")
            }
        }
    }

    /**
     * 125 → 126（R24.5 订阅定时刷新）：`rssSources` 新增 4 列（只加列，回退安全）。
     *
     * - `updateInterval`：定时刷新间隔小时（0 = 关闭；存量源默认关闭 ⇒ 零打扰）
     * - `notifyNew`：有新内容时是否提醒（默认 false）
     * - `lastRefreshTime`：上次内容刷新完成时间（0 = 从未；不复用既有 `lastUpdateTime` 规则版本时间）
     * - `lastNotifyTime`：上次新内容提醒时间（同源 24h 去重）
     *
     * 直接 `execSQL` 不吞异常：列没加上会在 Room schema 校验时立刻暴露，避免静默带病上线。
     */
    private val migration_125_126 = object : Migration(125, 126) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `rssSources` ADD COLUMN `updateInterval` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `rssSources` ADD COLUMN `notifyNew` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `rssSources` ADD COLUMN `lastRefreshTime` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `rssSources` ADD COLUMN `lastNotifyTime` INTEGER NOT NULL DEFAULT 0")
            AppLog.put("AppDatabase Migration 125→126: rssSources 新增 4 列（定时刷新/提醒）成功")
        }
    }

}
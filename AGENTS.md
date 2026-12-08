---
id: AGENTS
title: 项目主规范
status: active
owner: human
last_verified: 2026-11-22
implementedBy: manual
topic: project-master-rules
---

# Legado（阅读M）

> 🟥 **临时指令广播（2026-11-24 20:3x，优先级最高，交付后删除）**
> 两个 Goal 窗口**停止按旧指令执行**，下一步必须先读 `docs/specs/short-drama-selfhost-20261123/tasks.md` 顶部「全体窗口必读」+ `Phase 9.7`：
> **短剧窗口** → **P2 已解除**（交付已达成：`112504` 测试 / `112506` 正式，G-53 五项 PASS）：按 `tasks.md` **Phase 9.8** 顺序执行——`8F.8.2`（patch 已备）→ `8F.4.0` → `0b.4` → `0d` → `4.8` → `4.9`；`6.2/6.3/6.6/6.7` 受上游/真机约束，用 MEmu + mock 补验，不可得则记录、**不再整轮停工**。
> **架构演进窗口** → `D1`（registry + R-09 + facts + ae-02 同批提交）→ `D3`（复核 empty_test_allowlist 新增 21 条须为 `type=exception`）；`W2.2~W2.8 / W3/W4` 全部 **P2 后置**。
> 共同：禁止整仓 `git add -A` / 跨窗口混提；每批只提交本窗口本批文件；每批前跑 tasks §9.5.4 三命令；不得 `SKIP_GATES`。

> Android 开源电子书阅读器（fork 自 [legado-E](https://github.com/Luoyacheng/legado-E)，私有仓 `github.com/syq17496152/legado.git`）。核心为自定义书源规则引擎（CSS/JSONPath/XPath/正则/JS 五种解析），含内置视频播放器/订阅源/高亮规则/自动任务等扩展功能。遇到与原版行为不一致的问题，先对比原版代码定位回归原因。

## 工作前置（读取顺序与差异处理）

**资料优先级**（从高到低，冲突时以上者为准）：①用户本次目标/范围与验收 ②仓库不变量（本文件 + `docs/rules/R-01~R-14`）
③与任务匹配的 skill（`.trae/skills/*/SKILL.md`）④`docs/specs|project-flow` 的专项设计 ⑤源码与构建配置的**当前事实**。
同一层内以版本更新、语句更具体者为准；外部资料只作设计参考，涉及会变化的 Android/Kotlin/Compose/库 API 时以当前版本官方文档与源码为准。

**差异先报**：文档与源码不一致时，先指出差异并说明取舍（改文档 or 改代码），**不得为迁就过期文档静默改代码**；
本条与「错误发生后必须沉淀」（R-08）配套：差异若暴露规范过时，同批更新规范并登记。

## 构建与测试（快速命令）

| 操作 | 命令 |
|------|------|
| 一键打包（测试包） | `build-legado.bat` |
| 正式包 | `build-legado.bat release` |
| 一键发布（五阶段：构建→校验→gh release→tag） | `publish.bat`（或 `ai_tests\venv\Scripts\python.exe scripts\publish_release.py`，--dry-run 预览） |
| 底层 Gradle 任务（必须取锁） | `ai_tests\venv\Scripts\python.exe scripts\build_lock.py run -- gradlew.bat assembleAppDebug` / `... assembleAppRelease`（productFlavors 仅 `app`，App 首字母大写，**不是** `assembleDebug`；裸 `gradlew` 会被 PreToolUse hook 直接拦截） |
| 改签名/strings.xml 后强制重打 | `ai_tests\venv\Scripts\python.exe scripts\build_lock.py run -- gradlew.bat assembleAppRelease --rerun-tasks` |
| 单元测试 / Lint | `ai_tests\venv\Scripts\python.exe ai_tests/scripts/run_unit_tests.py`（内部取锁）/ `... scripts\build_lock.py run -- gradlew.bat lint` |
| Vue3 Web 前端 | `pnpm dev` / `pnpm build`（在 **`modules/web/` 目录内**，该目录是**独立 git 仓** `legadoM-web`，**主仓库已 `.gitignore` 并零跟踪**；build 含 type-check + vite build + `sync.js`，本地即可完成） |

> `build-legado.bat` **硬编码本机环境**（`JAVA_HOME=C:\Program Files\AdoptOpenJDK\jdk-17.0.0.20-hotspot`、`ANDROID_HOME=C:\Android\Sdk`、`GRADLE_USER_HOME=F:\gh`、`PROJECT_DIR`），换机器需先改头部。完整打包流程见 `docs/project-flow/build-apk-guide.md`。

> 🔴 **强制（2026-09-15 双包优化铁律）：交付/发布 APK 一律走 `build-legado.bat`，禁止手动 `gradlew assembleXxx` 产出交付包**。原因：脚本内置 ①产物自动拷贝到 `output\apk\{test|release}\`（工作区产物会被同 variant 后续构建 stale 清理，手动 gradlew 的包不在保护范围）②Cronet 动态下载双向门禁 ③瞬态锁自动重试 ④daemon/缓存复用编排。手动 `gradlew` 仅限过程验证（如 R8/依赖排查），其产物不得交付。子规范见 [R-06 构建与发布](docs/rules/R-06-build-release.md)「双包打包模式」与 `docs/project-flow/build-apk-guide.md` §三/§五。

> 🔒 **并发构建铁律（2026-12-06 内存治理）**：任何裸 `gradlew`（含 `--stop`）都会被 `.trae/hooks/trae_hook_gate.ps1` 的 PreToolUse **直接 deny**——多窗口并发时 Gradle 会为第二个请求另起 daemon（各 3~6g 堆），实测打满 32G。统一走 `scripts/build_lock.py run -- gradlew.bat <tasks>`（自动 acquire→执行→释放，异常也释放），打包/交付走 `build-legado.bat`。堆基线：默认 3g/3g；full/release 由 bat 注入 6g/5g；daemon 空闲 15 分钟自退。

## 关键文件速查

| 用途 | 路径 |
|------|------|
| 应用入口 | `app/src/main/java/io/legado/app/App.kt` |
| 规则引擎 | `app/src/main/java/io/legado/app/model/analyzeRule/AnalyzeRule.kt` |
| 阅读核心（全局单例） | `app/src/main/java/io/legado/app/model/ReadBook.kt` |
| 网络书核心 | `app/src/main/java/io/legado/app/model/webBook/WebBook.kt` |
| JS 单文件源（书源+订阅源共用运行时） | `app/src/main/java/io/legado/app/model/jsSource/`（引擎 `JsSourceEngine`、书源契约 `JsSourceBook`、订阅契约 `RssJsSourceBook`/`RssJsSourceConfig`/`RssJsSourceMarshaller`、AST 能力探测 `JsSourceFunctionProbe`）；订阅源字段 `rssSources.mainJs`；规格 `docs/specs/archive/2026-11-26-js-rss-source/` |
| 数据库 | `app/src/main/java/io/legado/app/data/AppDatabase.kt`（Room，legado.db，schema 在 `app/schemas/`；**版本号以 AppDatabase.kt `version` 字段为准，文档禁止硬编码快照**） |
| Web 服务内核（HTTP/WS 宿主） | `app/src/main/java/io/legado/app/web/HttpServer.kt` + `web/api/routes/`（**路由注册表 `ApiRoute`/`ApiRegistry`——新增端点只加一行 `ApiRoute`，禁改 `HttpServer.serve()`**）+ `web/WebAuth.kt` / `web/TokenManager.kt`（三级令牌鉴权） |
| 业务内核层（Web/前端复用源） | `app/src/main/java/io/legado/app/service/kernel/`（结构 = 若干 `object *Kernel` + `SourceStepTracer`；**文件/内核数量以 `docs/facts/facts.generated.md` 为准，禁止手写**；**业务逻辑只放这里** —— Web 控制器 / MCP 工具只调 Kernel，`runBlocking` 命中必须为 0，依赖方向由门禁 **G-22** 守） |
| MCP 协议核与工具目录 | `app/src/main/java/io/legado/app/web/mcp/`（`McpServer` / `McpToolCatalog`（**只聚合，不含实现**）/ `McpToolExecutor`（超时 + 信封 + 1MB 截断 + **端侧确认闸门**）/ `McpConfirmGate` + `tools/` 工具域文件（**域数与 `McpTool(` 声明数以 facts 为准**））；`service/kernel/SourceStepTracer`（三端共用调试步进器）；**L3 调试工具按变体拆**（`src/debug/` 真实 / `src/release/` 空实现，门禁 **G-24**）；**`web/mcp/` 禁 import `api.controller`**（门禁 **G-23**） |
| Web 服务与 MCP 产品化设计 | `docs/specs/archive/2026-11-21-web-mcp-productization/`（1 总纲 + 4 分期；一期已交付；二期 §0–§7 已落地：工具域数见 facts + 内腿 8765（`McpDebugService`）+ L3 调试工具 + 端侧确认闸门；§6 真机联调与 §8 收尾进行中；三/四期未开工） |
| 依赖版本 | `gradle/libs.versions.toml` |
| 顶层目录拓扑（根白名单 / research / temp 可整删） | `docs/specs/repo-topology-governance-20261122/design.md`（G-73/G-74；`ai_tests/config/root_allowlist.json`） |
| 删除三段式（唯一真删点 / protected / manifest） | `scripts/trash_gc.py`（G-76 守直删；R-08 §13）；`scripts/state_gc.py`（`.hook-state` TTL 30 天） |

## 代码约束

### Code Style 核心
- 协程用自定义 `Coroutine.async{}...onError{}.onSuccess{}` 链式封装（非标准 launch+try/catch）
- 异步双版本：`xxx()` 返回 `Coroutine<T>` + `xxxAwait()` 挂起函数
- 核心业务用 `object` 单例（`ReadBook`, `WebBook`, `AppConfig`），不引入 DI 框架
- Room 实体：`data class` + `@Parcelize` + `@Entity`，字段全部有默认值
- 错误处理用 `kotlin.runCatching`（带 `kotlin.` 前缀），字符串判空用 `isNullOrBlank()`
- ❌ 禁用 Timber / `CoroutineExceptionHandler`；日志用 `AppLog.put()`，异常用 `Coroutine.onError`
- **注释规范**：实施代码开发必须添加必要注释（复杂逻辑/非自明意图处），且必须保证注释与代码行为一致的正确性；代码变更导致既有注释过时时，必须同步纠正，禁止残留过时注释

> 完整规范：`docs/project-rules/naming_rules.md` | `checkstyle_rules.md`

### Feature-first（新功能边界，2026-11 起）
- 新增功能页面/模块落 `ui/feature/<name>/`（包 `io.legado.app.ui.feature.<name>`），目录 kebab-case、包名 camelCase。
- 一个 Feature 只装自己的 Contract/State/ViewModel/Screen 与私有组件；跨 Feature 只经导航或稳定契约协作。
- 旧 `ui/**` 是渐进迁移区：**新 owner 建立后，禁止向旧包新增同职责文件**；存量不搬家。
- 阅读器/播放器（R-10 §12.4 永冻区）与 `ui/theme`/`ui/widget` 不适用本条款。

### Landmines（版本锁定，勿升级）
| 依赖 | 版本 | 原因（详见 `gradle/libs.versions.toml` 注释） |
|------|------|------|
| jsoup | 1.16.2 | 新版破坏性变更 jsoup#2017，涉及 AnalyzeByJSoup/JsoupXpath |
| rhino | 1.8.1 | 新版用 API 33 以下的 VarHandle.compareAndExchange（desugaring 不覆盖） |
| commons-text | 1.13.1 | 新版用 API 24 以下的 Arrays.setAll（desugaring 不覆盖），minSdk=23 会崩 |
| hutool | 5.8.22 | 书源加解密依赖 |
| protobuf | 4.26.1 | 兼容性锁定 |

- **ReadBook 全局单例**：多 Activity 共享，改状态需 `@Synchronized` 或 `Mutex` 保护
- **NoStackTraceException**：所有业务异常继承此类，覆写 `fillInStackTrace()`

> 完整陷阱：`docs/project-rules/exception_rules.md` | `logging_rules.md` | `architecture_rules.md`

## 强制规则（任务完成门禁）

> 完整条款见 `docs/rules/R-01~R-14`（唯一权威）；本节只保留门禁号与「不做即停」。事实数字查 `docs/facts/facts.generated.md`。

| # | 规则 | 不做即停 |
|---|---|---|
| 1 | 版本交付同步（updateLog）｜[R-06](docs/rules/R-06-build-release.md) | 编译前未按 `git diff` 更新 updateLog → 停 |
| 2 | AI 端到端测试（步骤 5.5）｜[R-05](docs/rules/R-05-e2e-device.md) | 未做真机/模拟器验证 → 停 |
| 3 | 真机测试包选择｜[R-06](docs/rules/R-06-build-release.md) | 书源/巡检类用落后正式包 → 停 |
| 4 | 完成前检查清单｜[R-08](docs/rules/R-08-openspec-process.md) | 敏感词/调试日志/提交/文档/记忆缺一项 → 停 |
| 5 | 书源/订阅源自测交付｜[R-05](docs/rules/R-05-e2e-device.md) | 未自测通过 → 视为未完成 |
| 6 | 构建 daemon 管理｜[R-06](docs/rules/R-06-build-release.md) | 打包前清场致增量失效/内存爆 → 停 |
| 7 | R8 × Gson 泛型签名（`@Keep` + G-04）｜[R-06](docs/rules/R-06-build-release.md) | 双包审计 exit 1 → 阻断交付 |
| 8 | 测试铁律（G-01 / G-42）｜[R-04](docs/rules/R-04-testing.md) | 改码未配对测试 / 空壳断言 → 阻断提交 |
| 9 | 主题一致性 K1–K4（G-02 / G-03）｜[R-10](docs/rules/R-10-ui-theme.md) | 无 K1 取色记录就编码 → 停 |
| 10 | 流程卡点体系 G1–G6｜[R-09](docs/rules/R-09-gate-architecture.md) | 子规范未登记卡点（裸奔）→ 停 |
| 11 | 素材生产禁令（禁生图模型）｜[R-10](docs/rules/R-10-ui-theme.md) | 素材不可脚本复现 → 不得交付 |
| 12 | 交付必出包 + 冒烟（G-53）｜[R-06](docs/rules/R-06-build-release.md) | 无最新测试包 / 非 0 FATAL → 停 |
| 13 | 开发基线私仓（G-55，上游必须 `gitee/master`）｜[R-07](docs/rules/R-07-git-branch.md) | `check_dev_baseline.py` 有 FAIL → 停 |

> 输出安全（违禁词/脱敏）由全局 `~/.trae-cn/user_rules/output-safety.md` 强制，不在本仓重复。
> 交互约定：需要用户确认时必须用 `AskUserQuestion` 三选项结构；本轮最后一个工具调用必须是它（Goal 模式例外）。


## 记忆系统（memory-mechanism-redesign，AD-11 已启用）
| 配置项 | 值 |
|--------|-----|
| 项目记忆权威源 | `.trae/memory/ai_memory_main.md`（Edit/Write 可编辑） |
| C盘 project_memory.md | Deprecated，不读不写（权限受限） |
| conv_id 机制 | 已废弃（2026-07-27） |
| 多任务并发 | 压缩恢复后读 ai_memory_main → 活跃任务>1 时 AskUserQuestion 询问当前窗口处理哪个 |
| 时间戳工具 | `date '+%Y-%m-%d %H:%M:%S'`（gitbash）或 `Get-Date`（PowerShell），24H 制 |
| 归档规则 | 用户反馈超 7 天 → `.trae/memory/archived/feedback/YYYYMM.md`；主文件 >50KB → `archived/main_history_{YYYYMMDD}.md` |

## 规则族加载表（按任务类型必须加载）

> 唯一权威：`docs/rules/`（**13 族 + R-12 竞品清单原地保留**，共 14 个主题）。旧 `docs/project-rules/*` 已合并，原位仅留跳板页；单页映射见 [docs/project-rules/README.md](./docs/project-rules/README.md)。
> 事实类数字（版本/数量/门禁号）一律查 `docs/facts/facts.generated.md`。

| 任务类型/场景 | 必须加载 |
|---------|----------------|
| 新功能/优化/Bug修复/重构 | [R-08 OpenSpec 流程](docs/rules/R-08-openspec-process.md) |
| **任何代码开发前（开工卡）** | [R-07 Git 与分支](docs/rules/R-07-git-branch.md)（私仓基线 G-55） |
| 代码变更任务 | [R-03 异常与日志](docs/rules/R-03-exception-logging.md) + [R-04 测试](docs/rules/R-04-testing.md) + [R-05 端到端与真机](docs/rules/R-05-e2e-device.md) |
| 复杂任务（50+文件）/ 子代理 | [R-08](docs/rules/R-08-openspec-process.md)（复杂任务流水线、子代理质量） |
| 使用 Agent 子代理 / 加改门禁 | [R-08](docs/rules/R-08-openspec-process.md) + [R-09 门禁体系](docs/rules/R-09-gate-architecture.md) |
| 书源/订阅源/RSS源 | `legado-source-creator/SKILL.md` |
| 阅读页主题包（readerTemplate / 内置或用户主题） | `reader-theme-package-creator/SKILL.md` |
| 网络层/前端/协程/WebView 优化 | **R-12 竞品研究（只读参考）**：`docs/project-rules/forks-reference.md` + `forks_comparison_methodology.md` |
| 前端 UI 改造/样式统一/页面迁移 | [R-10 UI 与主题](docs/rules/R-10-ui-theme.md) + [ui-standards/architecture.md](docs/project-flow/ui-standards/architecture.md) + `compose-ui-engineering` |
| 打包构建/包名/APK发布 | [R-06 构建与发布](docs/rules/R-06-build-release.md) + [build-apk-guide.md](docs/project-flow/build-apk-guide.md) |
| 改动功能前（6 维盘点） | [R-08](docs/rules/R-08-openspec-process.md)（§改动前盘点） |
| 数据库变更 | [R-11 数据库变更](docs/rules/R-11-db-migration.md) |
| **物理 USB 真机接入**（区别于 MEmu 模拟器） | [R-05 端到端与真机](docs/rules/R-05-e2e-device.md)（通道诊断四步/安装四件套） |
| 大型任务（10+文件/多 Issue） | [R-08](docs/rules/R-08-openspec-process.md)（大型任务编排） |
| 错误发生后 | [R-08](docs/rules/R-08-openspec-process.md)（§沉淀机制） |

## 快速入口
- **🔴 二期交接（接手 MCP/Web 服务任务前必读）**：[docs/specs/archive/2026-11-21-web-mcp-productization/HANDOFF-二期交接文档.md](./docs/specs/archive/2026-11-21-web-mcp-productization/HANDOFF-二期交接文档.md)（含当前未编译错误的逐行修复清单 + 剩余任务矩阵 + 关键 API 速查）
- **🔴 四期收口交接（**最新，接手先读**）**：[docs/specs/archive/2026-11-21-web-mcp-productization/HANDOFF-四期收口-20260929.md](./docs/specs/archive/2026-11-21-web-mcp-productization/HANDOFF-四期收口-20260929.md)（导航外壳 IF-09 / 漏接线 IF-12 / 老阅读器桥接 / 体积路线待决策 / 环境与命令速查 / 12 条坑）
- **文档入口**：[docs/00-START.md](./docs/00-START.md)｜**事实快照**：[docs/facts/facts.generated.md](./docs/facts/facts.generated.md)｜**任务导航**：[docs/project-flow/task-navigation.md](./docs/project-flow/task-navigation.md)
- **命令/文件速查**：[docs/project-flow/quick-reference.md](./docs/project-flow/quick-reference.md)｜**规则族目录**：[docs/rules/](./docs/rules/)
- **手机 MCP / Web 连接子规范**：[docs/project-flow/phone-mcp-connect.md](./docs/project-flow/phone-mcp-connect.md)（LAN IP 优先；localhost 需 `adb -s` 转发并复核，避免命中 MEmu）
- **规则引擎详解**：[docs/project-flow/architecture/rule-engine.md](./docs/project-flow/architecture/rule-engine.md)
- **多 AI 并行约束（设备/构建/任务三锁 + 冲突仲裁）**：[docs/specs/short-drama-selfhost-20261123/parallel-ai-coordination.md](./docs/specs/short-drama-selfhost-20261123/parallel-ai-coordination.md)（并行窗口开工前必读）
- **AI 自动化测试**：[ai_tests/README.md](./ai_tests/README.md)
- **Git 规范**：[docs/project-flow/git-repo-management.md](./docs/project-flow/git-repo-management.md)（master 分支，Conventional Commits，`temp/`/`output/`/`*.jks`/`*.log` 不入库）

# baselineProfile 模块（ENG-03 / Phase 3）

> 生成 Startup/Dex baseline profile 与冷启动基准。**默认不纳入构建**，仅在显式开启时启用，
> 以避免未验证的 benchmark 变体拖垮主构建与 release 出包。

## 1. 启用与运行

- 本模块走**降级路径**（`com.android.test` + `BaselineProfileRule`），不依赖 `androidx.baselineprofile` 插件。
- 根 `settings.gradle` 用守卫式注册，需显式开启：

```text
./gradlew -PenableBaselineProfile=true :baselineProfile:connectedBenchmarkAndroidTest
```

- 若报「找不到匹配变体」：`:app` 的 productFlavor 为 `app`（变体 `appDebug/appRelease`），需在
  `baselineProfile/build.gradle.kts` 对齐同名 flavor 与 dimension（以 `./gradlew :app:tasks` 实测为准）。

## 2. 产物与去向

| 命令 | 产物 | 是否交付 |
|---|---|---|
| `:baselineProfile:connectedBenchmarkAndroidTest`（BaselineProfileGenerator） | `baseline-prof.txt` | 否，**手动**复制到 `app/src/main/` |
| `:baselineProfile:connectedBenchmarkAndroidTest`（StartupBenchmarks） | 冷启动 p50/p90（设备内 json） | 否，摘取后落 `output/perf/startup-<ts>.json` |

> 交付仍一律走 `build-legado.bat`（R-06）；本模块产物**不是**交付包。

## 3. 设备要求与复现口径

- 优先**真机**；模拟器测得的启动数据无代表性，报告须标注 `emulator=true`。
- 同一设备连跑 3 次、p50 波动 ≤10% 视为可复现；报告含设备型号、构建类型、`compilationMode`。

## 4. 已知上限 / 回滚

- 已知上限：benchmark 变体的签名/R8 配置与 release 可能不同；资源 id 选择器漂移时降级为固定等待。
- 回滚：移除本模块目录 + `settings.gradle` 守卫注册即恢复；**不影响**签名/包名/更新链。
- 本 Phase 的 3.3（真机生成 baseline-prof.txt）与 3.4（build-legado.bat 可选接入）在无设备环境
  标 **BLOCKED**，待有设备时按本文件复跑。

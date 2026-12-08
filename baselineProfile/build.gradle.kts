// ENG-03 baselineProfile 模块（Phase 3）——**默认不纳入构建**（见根 settings.gradle 守卫）。
//
// 为什么默认关闭：本模块是 `com.android.test`（benchmark 变体），未在设备/模拟器上验证变体对齐前，
// 直接 include 会让**所有** gradle 配置失败、拖垮三窗共享构建与最终 release 出包。
// 启用（需设备/模拟器 + 能拉取 androidx.benchmark 依赖）：
//   ./gradlew -PenableBaselineProfile=true :baselineProfile:connectedBenchmarkAndroidTest
// 生成 baseline-prof.txt 后按「降级路径」手动复制到 app/src/main/（见 README / impl-eng-03 §3）。
//
// 说明：本模块走 com.android.test + BaselineProfileRule 的**降级路径**，不依赖 androidx.baselineprofile 插件，
// 从而不在版本目录里新增插件别名（减少共享文件改动面）。
plugins {
    // 不带版本：AGP / Kotlin 插件已由根 build.gradle 的 `apply false` 放到构建类路径，
    // 再带 version 会触发「already on the classpath with an unknown version」冲突。
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.legado.app.baselineprofile"
    // 复用根工程 ext（Groovy `ext.compile_sdk_version=36`）；.kts 需经 rootProject.extra 取，取不到回落 36。
    compileSdk = (rootProject.extra.get("compile_sdk_version") as? Int) ?: 36
    defaultConfig {
        minSdk = 23                            // 与 app 一致
        targetSdk = 36                         // 与 app 一致
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

dependencies {
    // 内联版本（不写 libs.versions.toml，避免共享文件冲突；与 impl-eng-03 建议版本一致）
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
}

@echo off
:: EnableDelayedExpansion（2026-08-30 修复）：!APK_FOUND!/!VERIFY_OK! 延迟扩展缺失导致
:: libcronet.so 强制校验块（下方 L188 起）为死代码、从未真正执行
setlocal EnableDelayedExpansion

:: ============================================================
::  Legado APK Build Script
::  Usage: build-legado.bat [debug|full|release|clean] [version]
::
::  Build Profiles (2026-12-03 用户裁定：本地验证默认快，发版才完整裁剪):
::  1. fast  (debug 默认): 跳过 R8/shrinkResources/lintVital，约 3~5min → output/apk/test-fast/
::  2. full  (build-legado.bat full / publish 发版): 完整 R8 裁剪 → output/apk/test/
::  3. release (build-legado.bat release): 正式包，恒为 full
::
::  Package Types (2026-09-23 用户裁决：取消共存包，仅保留测试包/正式包):
::  1. Test Package (测试包):
::     - Package: io.legado.miss.app.debug
::     - Usage: Development, quick verification
::     - Command: build-legado.bat
::
::  2. Release Package (正式包):
::     - Package: io.legado.miss.app.release
::     - Usage: Production release
::     - Command: build-legado.bat release
::
::  Examples:
::    build-legado.bat                          (test package, default)
::    build-legado.bat release                  (release package, default)
::    build-legado.bat debug - 3.26.082918     (test package with explicit version, 与正式包版本对齐)
::    build-legado.bat tv                       (TV 测试包 assembleTvDebug → output/apk/tv-test/)
::    build-legado.bat tv release 3.26.082918   (TV 正式包 assembleTvRelease → output/apk/tv-release/)
::    build-legado.bat clean
:: ============================================================

:: ---------- Config ----------
set "JAVA_HOME=C:\Program Files\AdoptOpenJDK\jdk-17.0.0.20-hotspot"
set "ANDROID_HOME=C:\Android\Sdk"
for %%I in ("%~dp0.") do set "PROJECT_DIR=%%~fI"
set "APK_OUTPUT_DIR=%PROJECT_DIR%\app\build\outputs\apk"
set "GRADLE_USER_HOME=F:\gh"
set "DEFAULT_APP_ID=io.legado.miss.app"
:: ----------------------------

if /i "%~1"=="clean" goto DO_CLEAN
if /i "%~1"=="daemon-stop" goto DO_DAEMON_STOP

:: Parse build type
:: 2026-12-08 TV 版：支持 `build-legado.bat tv [debug|release|full] [version]`
set "TV_BUILD=0"
set "ARG_BUILD=%~1"
set "ARG_VERSION=%~2"
if /i "%~1"=="tv" (
    set "TV_BUILD=1"
    set "ARG_BUILD=%~2"
    set "ARG_VERSION=%~3"
    if "%~2"=="" set "ARG_BUILD=debug"
)
set "BUILD_TYPE=debug"
if /i "%ARG_BUILD%"=="release" set "BUILD_TYPE=release"
if /i "%ARG_BUILD%"=="-r" set "BUILD_TYPE=release"

:: 构建档位（2026-12-03）：debug 默认 fast（本地迭代），full=完整 R8（交付/发版）。
:: 发版链路 publish_release.py 显式置 LEGADO_BUILD_PROFILE=full，保证包体积口径不变。
set "BUILD_PROFILE=fast"
if /i "%LEGADO_BUILD_PROFILE%"=="full" set "BUILD_PROFILE=full"
if /i "%LEGADO_BUILD_PROFILE%"=="fast" set "BUILD_PROFILE=fast"
if /i "%ARG_BUILD%"=="full" set "BUILD_PROFILE=full"
if "%LEGADO_FAST_BUILD%"=="1" set "BUILD_PROFILE=fast"
if "%LEGADO_FAST_BUILD%"=="0" set "BUILD_PROFILE=full"
if "%BUILD_TYPE%"=="release" set "BUILD_PROFILE=full"

:: Parse explicit version (2nd arg, e.g. 3.26.082918) - 保证双包同版本发版
set "APP_VERSION="
if not "%ARG_VERSION%"=="" set "APP_VERSION=%ARG_VERSION%"

:: ABI 渠道（offline-tts-llm-productization 1.5 / S1 单 ABI 分包，2026-11-03）
:: 用法：set LEGADO_ABI=arm64|x86_64|arm32|both 再调用本脚本（build_and_smoke.py 会按设备 ABI 自动设置）。
:: 缺省：debug=arm64（真机交付包，单 ABI 省 ~56MB）；release=both（arm64+arm32 保旧机型）。
:: 排障对比才用 both —— 双 ABI 包体积超预算，禁止交付（audit_apk_size.py 会拦）。
set "ABI_TARGET=%LEGADO_ABI%"
if "%ABI_TARGET%"=="" (
    if "%BUILD_TYPE%"=="release" (set "ABI_TARGET=both") else (set "ABI_TARGET=arm64")
)
:: TV：MiTV4 需 armeabi-v7a ⇒ tvDebug 默认也走双 ABI（真实 ABI 由 build.gradle 的 TV 分支决定）
if "%TV_BUILD%"=="1" if "%ABI_TARGET%"=="arm64" set "ABI_TARGET=both"
echo   ABI target : %ABI_TARGET%

:: Final applicationId（2026-09-23 取消共存包，仅 io.legado.miss.app；TV 追加 .tv）
set "FINAL_APP_ID=%DEFAULT_APP_ID%"
if "%TV_BUILD%"=="1" set "FINAL_APP_ID=%DEFAULT_APP_ID%.tv"

echo ============================================================
echo   Legado APK Builder
echo ============================================================
echo   Build type : %BUILD_TYPE%
echo   Profile    : %BUILD_PROFILE%
echo   Package ID : %FINAL_APP_ID%
echo ============================================================
echo.

:: Check JDK
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERROR] JDK not found: %JAVA_HOME%
    pause
    exit /b 1
)
echo [OK] JDK: %JAVA_HOME%

:: Check Android SDK
if not exist "%ANDROID_HOME%\platforms\android-36" (
    echo [ERROR] Android SDK not found: %ANDROID_HOME%
    pause
    exit /b 1
)
echo [OK] Android SDK: %ANDROID_HOME%

:: Check project
if not exist "%PROJECT_DIR%\gradlew.bat" (
    echo [ERROR] gradlew.bat not found in: %PROJECT_DIR%
    pause
    exit /b 1
)
echo [OK] Project: %PROJECT_DIR%
echo.

:: 2026-09-03 local-build-speedup（P1 daemon 复用）：
:: 已移除"每次构建前删除 Kotlin daemon 缓存 + gradlew --stop"逻辑——该逻辑导致
:: Kotlin 增量编译快照每次丢失、compileAppDebugKotlin 准全量重编（增量打包 7m33s 实测根因）。
:: 内存安全由三重保险替代：jvmargs Xmx 限幅 + idletimeout 900000 空闲自退（连带回收 Kotlin daemon）
:: + daemon-stop 手动清场入口。Kotlin daemon 缓存损坏时手动执行:
::   build-legado.bat daemon-stop
::   rd /s /q "%LOCALAPPDATA%\kotlin\daemon"
echo [SKIP] Keeping daemons alive for incremental build (daemon-stop to force cleanup)
echo [MEM-BEFORE]
powershell -NoProfile -Command "$os=Get-CimInstance Win32_OperatingSystem; $t=[math]::Round($os.TotalVisibleMemorySize/1MB,2); $f=[math]::Round($os.FreePhysicalMemory/1MB,2); $j=(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Measure-Object WorkingSetSize -Sum).Sum/1GB; Write-Host ('  system {0}pct used ({1:0.0}/{2:0.0}GB) | java RSS total {3:0.00}GB' -f [math]::Round(($t-$f)/$t*100,1),($t-$f),$t,[math]::Round($j,2))" 2>nul

:: Ensure gradle-home dir exists
if not exist "%GRADLE_USER_HOME%" mkdir "%GRADLE_USER_HOME%"

:: NOTE: 已移除"每次构建前删除 transforms 缓存"逻辑（2026-09-01）
:: 原逻辑导致：①每次构建全量重解压依赖（5-10 分钟）②删除后 Gradle 立即重建时
:: metadata.bin 读取竞态失败（Could not read workspace metadata，实测 f67443882 反复损坏）
:: 缓存损坏时手动执行: rd /s /q "%GRADLE_USER_HOME%\caches\8.14.4\transforms"
echo [SKIP] Keeping transforms cache (incremental build)

echo.
echo ============================================================
echo   Building %BUILD_TYPE% APK...
echo   applicationId = %FINAL_APP_ID%
echo ============================================================
echo.

:: Assemble optional Gradle -P flags (explicit version for 双包同版本发版)
set "P_FLAGS=-PabiTarget=%ABI_TARGET%"
if not "%APP_VERSION%"=="" set "P_FLAGS=%P_FLAGS% -PappVersion=%APP_VERSION%"
:: 版本号显式覆盖（测试/应急）：设备已装更高 versionCode（如历史包/时钟回拨）时，
:: 覆盖安装会报 INSTALL_FAILED_VERSION_DOWNGRADE。用法：set LEGADO_VERSION_CODE=26130102
:: 注意：安装铁律禁止 uninstall（会清空书源/书架），故该钩子是覆盖安装的唯一安全通道。
if not "%LEGADO_VERSION_CODE%"=="" set "P_FLAGS=%P_FLAGS% -PversionCodeOverride=%LEGADO_VERSION_CODE%"
:: 交付用测试包默认关闭 debuggable（R8 optimize 模式，dex 30.3MB→12.5MB）；
:: 仅排障需要 IDE attach 时 set LEGADO_TEST_DEBUGGABLE=true（该产物不得交付）。
if "%BUILD_TYPE%"=="debug" (
    if "%LEGADO_TEST_DEBUGGABLE%"=="" (set "P_FLAGS=%P_FLAGS% -PtestDebuggable=false") else (set "P_FLAGS=%P_FLAGS% -PtestDebuggable=%LEGADO_TEST_DEBUGGABLE%")
)

:: ---------- 构建串行锁（D12 / PC-01）----------
:: 同一时刻只允许一个构建任务；父入口（publish_release.py）通过
:: LEGADO_BUILD_LOCK_TOKEN 传入时，本脚本 acquire 会以 refCount 方式重入，不会自锁。
set "BUILD_LOCK_TOKEN_FILE=%TEMP%\legado_build_lock_token.txt"
if exist "%BUILD_LOCK_TOKEN_FILE%" del /q "%BUILD_LOCK_TOKEN_FILE%" >nul 2>&1
cd /d "%PROJECT_DIR%"
ai_tests\venv\Scripts\python.exe scripts\build_lock.py acquire --scope build --owner build-legado.bat --token-file "%BUILD_LOCK_TOKEN_FILE%"
if errorlevel 1 (
    echo.
    echo [FATAL] 构建锁获取失败：可能存在并发构建，请等待后重试。
    echo         禁止 kill 他人进程或删除锁文件绕过。
    exit /b 2
)
set "LEGADO_BUILD_LOCK_TOKEN="
if exist "%BUILD_LOCK_TOKEN_FILE%" for /f "usebackq delims=" %%t in ("%BUILD_LOCK_TOKEN_FILE%") do set "LEGADO_BUILD_LOCK_TOKEN=%%t"

:: Build with optional Gradle project properties + transient-lock auto-retry
:: 2026-09-03 local-build-speedup（P1/P1b）：
:: ① 移除 --no-daemon：复用 daemon 保住 Kotlin 增量编译快照（VFS/配置缓存同步生效）
:: ② 堆参数按档位注入（-D 覆盖会整体替换 properties 参数串，必须完整复制原串）：
::    fast（跳过 R8/shrinkResources）→ 3g/3g；full / release（R8+lintVital 大包体）→ 6g/5g，
::    后者 3g 实测 GC overhead OOM（2026-09-23）。
:: 2026-09-15 cronet-dynamic-download 增强：transform 瞬态锁自动重试——
::   官方 so/jar 大文件频繁进出 transforms 缓存后，Defender/TGitCache 与 Gradle 的
::   rename 竞争导致 "Could not move temporary workspace" 瞬态失败（实测 10-30s 内快速失败）。
::   策略：失败且耗时 <120s 判定为瞬态锁 → 自动 gradlew --stop 清场重试（最多 3 次，
::   UP-TO-DATE 保住已完成任务，重试成本低）；真实编译/R8 错误耗时 >120s → 立即失败不浪费时间
:: 堆基线（2026-12-07 实测）：app 模块全量重编时 Kotlin 堆 3g/4g/5g 均 OOM
:: （GC overhead limit exceeded，崩点 SourceInterpreter/InsnList），8g 一次通过
:: ⇒ fast=Gradle 4g/Kotlin 5g，full=Gradle 6g/Kotlin 8g；日常增量构建不受影响。
set "HEAP_ARGS="
if /i "%BUILD_PROFILE%"=="fast" (
set HEAP_ARGS=-Dorg.gradle.jvmargs="-XX:+UseParallelGC -Xmx4g -Xms256m -XX:MaxMetaspaceSize=1024m -XX:+HeapDumpOnOutOfMemoryError -Dfile.encoding=UTF-8" -Dkotlin.daemon.jvmargs="-Xmx5g -XX:MaxMetaspaceSize=1024m"
) else (
set HEAP_ARGS=-Dorg.gradle.jvmargs="-XX:+UseParallelGC -Xmx6g -Xms256m -XX:MaxMetaspaceSize=1024m -XX:+HeapDumpOnOutOfMemoryError -Dfile.encoding=UTF-8" -Dkotlin.daemon.jvmargs="-Xmx8g -XX:MaxMetaspaceSize=1536m"
)

set "BUILD_TASK=assembleAppDebug"
if "%BUILD_TYPE%"=="release" set "BUILD_TASK=assembleAppRelease"
if "%TV_BUILD%"=="1" (
    set "BUILD_TASK=assembleTvDebug"
    if "%BUILD_TYPE%"=="release" set "BUILD_TASK=assembleTvRelease"
)

:: 本地迭代快速模式（2026-12-03 起 debug 默认开启）：
::   fast = -PdebugNoMinify=true，跳过测试包 R8/shrinkResources；minify 关闭后 lintVital 不再创建，
::   单次构建约 12min → 3~5min，产物入 output/apk/test-fast/，仅供本地功能验证。
::   ⚠️ 交付/发版必须 full：publish_release.py 显式置 LEGADO_BUILD_PROFILE=full（测试包仍跑 R8）。
if "%BUILD_TYPE%"=="debug" if "%BUILD_PROFILE%"=="fast" (
set "P_FLAGS=%P_FLAGS% -PdebugNoMinify=true"
echo [FAST] Local iteration profile: skip debug R8/shrinkResources (deliver/publish stays full)
)

set /a ATTEMPT=0
set /a MAX_ATTEMPTS=3

:BUILD_LOOP
set /a ATTEMPT+=1
:: 计时用 ToFileTime（毫秒精度、区域无关）：
:: %TIME% 子串 set /a 解析受区域格式影响（毫秒分隔符 "."/","/前导零变体会触发
:: ". was unexpected at this time" 语法崩溃，且炸点在构建成功后导致 output\apk 拷贝失效——
:: 2026-09-15 实证，此前误判为 pause 副作用），故计时全程走 PowerShell ToFileTime
powershell -NoProfile -Command "[int64]((Get-Date).ToFileTime())" > "%TEMP%\legado_build_t0.txt" <nul
call "%PROJECT_DIR%\gradlew.bat" %BUILD_TASK% %HEAP_ARGS% %P_FLAGS%
if errorlevel 1 (
    set "FAST_FAIL=0"
    powershell -NoProfile -Command "$t0=[int64](Get-Content \"$env:TEMP\legado_build_t0.txt\"); $min=((Get-Date).ToFileTime()-$t0)/600000000.0; exit ([int]($min -lt 2.0))" && set "FAST_FAIL=1"
    if !ATTEMPT! LSS !MAX_ATTEMPTS! if "!FAST_FAIL!"=="1" (
        echo.
        echo   [AUTO-RETRY !ATTEMPT!/!MAX_ATTEMPTS!] Fast failure ^<2min = transient transform-lock suspected.
        echo   Stopping daemons and retrying...
        echo.
        call "%PROJECT_DIR%\gradlew.bat" --stop >nul 2>&1
        goto BUILD_LOOP
    )
    echo.
    echo ============================================================
    echo   BUILD FAILED! ^(attempt !ATTEMPT!/!MAX_ATTEMPTS!^)
    echo ============================================================
    echo.
    echo   Fast failure repeatedly = transform-lock contention persists.
    echo     Root fix: add F:\gh to Windows Defender exclusions ^(or exit TGitCache^).
    echo   Slow failure = real compile/R8 error, see error lines above.
    echo   Try: build-legado.bat clean
    echo.
    call :RELEASE_BUILD_LOCK
    call :STOP_DAEMON
    pause
    exit /b 1
)

echo.
echo ============================================================
echo   BUILD SUCCESS!
echo ============================================================
echo   Package: %FINAL_APP_ID%
echo ============================================================
echo.

:: ENG-03 §4 可选：生成 baseline profile（默认关；仅 ENABLE_BASELINE_PROFILE=1 时跑）
:: ⚠️ 需连接设备/模拟器；生成失败 warn-only，绝不改变交付退出码（交付优先）。
:: 产出 baseline-prof.txt 后按降级路径手动复制到 app/src/main/（impl-eng-03 §3）。
if "%ENABLE_BASELINE_PROFILE%"=="1" (
    echo.
    echo [BASELINE] Generating baseline profile ^(device required, warn-only^)...
    call "%PROJECT_DIR%\gradlew.bat" -PenableBaselineProfile=true :baselineProfile:connectedBenchmarkAndroidTest %HEAP_ARGS%
    if errorlevel 1 (
        echo [WARN] baseline profile generation failed - delivery continues
    ) else (
        echo [BASELINE] done; copy baseline-prof.txt to app\src\main\ per impl-eng-03 section 3
    )
)

set "APK_FOUND=0"
:: 根据包类型 + ABI 渠道确定子目录名：release=release；debug 单 ABI 分包 test / test-x86_64 / test-arm32
set "APK_SUBDIR=test"
if "%BUILD_TYPE%"=="release" set "APK_SUBDIR=release"
if "%BUILD_TYPE%"=="debug" (
    if "%ABI_TARGET%"=="x86_64" set "APK_SUBDIR=test-x86_64"
    if "%ABI_TARGET%"=="arm32" set "APK_SUBDIR=test-arm32"
    rem fast 档独立目录，避免发布 --skip-build / 交付冒烟误用 fast 包（2026-12-03）
    if "%BUILD_PROFILE%"=="fast" (
        set "APK_SUBDIR=test-fast"
        if "%ABI_TARGET%"=="x86_64" set "APK_SUBDIR=test-fast-x86_64"
        if "%ABI_TARGET%"=="arm32" set "APK_SUBDIR=test-fast-arm32"
    )
)
set "DIST_DIR=%PROJECT_DIR%\output\apk\%APK_SUBDIR%"
:: TV 产物独立子目录：tv-test / tv-release（发布链路只扫 tv-release，互不污染）
:: 注意：块内必须用 !APK_SUBDIR! 延迟展开——%APK_SUBDIR% 在整块解析时即展开为块外的旧值(relase/test)，
:: 实测导致 TV 包被错拷到 output\apk\{release|test}，发布链路扫描 tv-release 落空（2026-12-09 修复）
if "%TV_BUILD%"=="1" (
    set "APK_SUBDIR=tv-test"
    if "%BUILD_TYPE%"=="release" set "APK_SUBDIR=tv-release"
    set "DIST_DIR=%PROJECT_DIR%\output\apk\!APK_SUBDIR!"
)
set "APK_BUILD_DIR=%APK_OUTPUT_DIR%\app\%BUILD_TYPE%"
if "%TV_BUILD%"=="1" set "APK_BUILD_DIR=%APK_OUTPUT_DIR%\tv\%BUILD_TYPE%"
if not exist "%DIST_DIR%" mkdir "%DIST_DIR%"

for %%f in ("%APK_BUILD_DIR%\*.apk") do (
    echo   %%f
    set "APK_FOUND=1"
    copy /y "%%f" "%DIST_DIR%\" >nul 2>&1
    echo   [COPY] %%f -^> %DIST_DIR%\
    echo [ARTIFACT] %DIST_DIR%\%%~nxf
)

if "!APK_FOUND!"=="0" (
    echo   [WARN] APK not found in %APK_BUILD_DIR%, check build log.
)

:: ============================================================
:: Cronet 动态下载打包验证（强制）[2026-09-15 cronet-dynamic-download 路线反转]
:: 2026-07-30 用户决策: m3u8播放依赖Cronet Native引擎 → 校验 so 必须进 APK
:: 2026-09-15 路线反转: so 运行时按 ABI 动态下载, 不再进 APK(减重~5-11MB) →
::   校验反转为两向门禁:
::     1) APK 内不得含 libcronet*.so (若存在=bundled 依赖泄漏回退, 包体异常)
::     2) APK 内必须含 assets/cronet.json (运行时下载 MD5 清单, 缺失=下载校验必失败)
:: 历史沿革: 2026-08-30 修复解压缺陷改 .NET 流式读取/cronet-bundled 迁移带版本号匹配/
::   校验范围限定本次构建产物; 2026-09-15 反转门禁语义
:: ============================================================
if "!APK_FOUND!"=="1" (
    echo.
    echo ============================================================
    echo   Verifying Cronet dynamic-download packaging...
    echo ============================================================
    set "VERIFY_BAD=0"
    for %%f in ("%APK_BUILD_DIR%\*.apk") do (
        powershell -NoProfile -Command "Add-Type -AssemblyName System.IO.Compression.FileSystem; $z = [System.IO.Compression.ZipFile]::OpenRead('%%f'); $so = $z.Entries | Where-Object { $_.FullName -like 'lib/*/libcronet*.so' }; $manifest = $z.Entries | Where-Object { $_.FullName -eq 'assets/cronet.json' }; $z.Dispose(); if (-not $so -and $manifest) { exit 0 } else { exit 1 }" >nul 2>&1
        if errorlevel 1 (
            echo   [FAIL] %%~nxf: unexpected bundled libcronet*.so OR missing assets/cronet.json!
            set "VERIFY_BAD=1"
        ) else (
            echo   [OK] %%~nxf: no bundled so + cronet.json manifest present
        )
    )
    if "!VERIFY_BAD!"=="1" (
        echo.
        echo ============================================================
        echo   [FAIL] Cronet dynamic-download packaging verification failed!
        echo   - libcronet*.so in APK = bundled dependency leaked ^(check build.gradle deps^)
        echo   - assets/cronet.json missing = run gradlew app:downloadCronet --no-configuration-cache
        echo   Runtime downloads so by ABI; without manifest the download check always fails.
        echo ============================================================
        pause
        exit /b 1
    )
)

:: ============================================================
::  交付溯源清单（G-53，2026-10-30 用户裁定「交付必出包+冒烟」）
::  为每个交付产物写同名旁挂 `<apk>.build.json`：commit / branch / 工作区源码签名 /
::  sha256 / 出包时间。没有这份清单，交付门禁无法证明「这个包对应哪次代码」⇒ 直接判失败。
::  实现见 ai_tests/scripts/delivery_evidence.py（G-53 与 build_and_smoke.py 共用同一口径）。
:: ============================================================
if "!APK_FOUND!"=="1" (
    set "PY_EXE=%PROJECT_DIR%\ai_tests\venv\Scripts\python.exe"
    if exist "!PY_EXE!" (
        set "MANIFEST_COUNT=0"
        set "MANIFEST_SKIP=0"
        for %%f in ("%DIST_DIR%\*.apk") do (
            if exist "%%~f.build.json" (
                set /a MANIFEST_SKIP+=1
            ) else (
                "!PY_EXE!" "%PROJECT_DIR%\ai_tests\scripts\delivery_evidence.py" --write-manifest --apk "%%f" --variant "%BUILD_TYPE%"
                if errorlevel 1 (
                    echo   [WARN] delivery manifest FAILED: %%~nxf
                ) else (
                    set /a MANIFEST_COUNT+=1
                    echo   [MANIFEST] %%~nxf.build.json
                )
            )
        )
        echo   [MANIFEST] new=!MANIFEST_COUNT! skipped=!MANIFEST_SKIP! ^(sidecar exists^)
    ) else (
        echo   [WARN] ai_tests venv python not found, delivery manifest skipped
    )
)

:: 2026-09-03 local-build-speedup：成功路径不再强制清场（原 call :STOP_DAEMON 已移除），
:: daemon 复用是增量提速核心；内存由 idletimeout 空闲自退回收，daemon-stop 可手动清场
echo [MEM-AFTER]
powershell -NoProfile -Command "$os=Get-CimInstance Win32_OperatingSystem; $t=[math]::Round($os.TotalVisibleMemorySize/1MB,2); $f=[math]::Round($os.FreePhysicalMemory/1MB,2); $j=(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Measure-Object WorkingSetSize -Sum).Sum/1GB; Write-Host ('  system {0}pct used ({1:0.0}/{2:0.0}GB) | java RSS total {3:0.00}GB (daemon auto-exits after 15min idle; run daemon-stop to force cleanup)' -f [math]::Round(($t-$f)/$t*100,1),($t-$f),$t,[math]::Round($j,2))" 2>nul

echo.
call :RELEASE_BUILD_LOCK
pause
exit /b 0

:: ============================================================
::  Release the build lock (D12 / PC-01)
:: ============================================================
:RELEASE_BUILD_LOCK
if defined LEGADO_BUILD_LOCK_TOKEN (
    ai_tests\venv\Scripts\python.exe scripts\build_lock.py release >nul 2>&1
    set "LEGADO_BUILD_LOCK_TOKEN="
)
exit /b 0

:: ============================================================
::  Stop build daemons after packaging to free memory
::  (fix 2026-08-21: --no-daemon does NOT stop Kotlin daemon;
::   Gradle/Kotlin daemons auto-shutdown only after 2-3h idle)
:: ============================================================
:STOP_DAEMON
echo.
echo ============================================================
echo   Stopping build daemons to release memory...
echo ============================================================
cd /d "%PROJECT_DIR%"
:: Stop Gradle daemon (also stops the Kotlin daemon it manages)
call "%PROJECT_DIR%\gradlew.bat" --stop >nul 2>&1
:: Fallback: force-kill this project's leftover Kotlin daemon
:: (filtered by marker path containing in-legado, avoid killing others)
powershell -NoProfile -Command "Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'java.exe' -and $_.CommandLine -like '*KotlinCompileDaemon*' -and $_.CommandLine -like '*in-legado*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }" 2>nul
echo [OK] Build daemons stopped.
exit /b 0

:DO_CLEAN
echo ============================================================
echo   Cleaning...
echo ============================================================
cd /d "%PROJECT_DIR%"
call "%PROJECT_DIR%\gradlew.bat" clean
echo.
echo   Done. Run: build-legado.bat [debug^|release] [version]
echo.
pause
exit /b 0

:DO_DAEMON_STOP
echo ============================================================
echo   Manual daemon cleanup (local-build-speedup 2026-09-03)
echo ============================================================
call :STOP_DAEMON
echo.
echo   Daemons stopped. Kotlin daemon cache (if corrupted):
echo     rd /s /q "%LOCALAPPDATA%\kotlin\daemon"
echo.
pause
exit /b 0

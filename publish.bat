@echo off
setlocal
:: ============================================================
::  publish.bat - One-click release entry (thin shell)
::  Usage: publish.bat [--version 3.26.0901] [--dry-run]
::
::  **现行权威链（AD-08 / D-01，2026-11-22）**：私仓先行发版 → promote_to_github.py 复用同 APK 推公仓。
::  详细口径：scripts/publish_pipeline.md；历史链说明见该文件「已废止」一节。
:: ============================================================
set "PY=%~dp0ai_tests\venv\Scripts\python.exe"
if not exist "%PY%" (
    echo [ERROR] Project venv python not found: %PY%
    pause
    exit /b 2
)
"%PY%" "%~dp0scripts\publish_gitee_release.py" %*
set "EC=%ERRORLEVEL%"
echo.
pause
exit /b %EC%

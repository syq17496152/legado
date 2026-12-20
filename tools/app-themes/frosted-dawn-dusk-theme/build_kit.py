#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建「磨砂玻璃晨昏套件」（日/夜主题 + 日/夜顶栏 + 外观套件 zip，R41 精修版）。

产物：
    app/src/main/assets/appearance_kits/frosted_dawn_dusk_kit.zip
        ├── appearance_kit.json   # version=2、preset=default、THEME×2 + TOP_BAR×2
        ├── theme_day.zip         # 晨雨磨砂玻璃（主背景/详情页/卡片壁纸，卡片壁纸 crop）
        ├── theme_night.zip       # 夜雨磨砂玻璃
        ├── top_bar_day.zip       # 晨雨顶栏
        └── top_bar_night.zip     # 夜雨顶栏
校验：
    1) 两个主题包均过 validate_app_theme（build_app_theme 内部调用）；
    2) 主背景 background.jpg 与 source 源底图 SHA-256 完全一致；
    3) 详情页/卡片壁纸素材存在，panelBackgroundScaleType=crop；
    4) 配色统一 6 位 #RRGGBB（无 8 位 ARGB）。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/frosted-dawn-dusk-theme/build_kit.py
"""
from __future__ import annotations

import hashlib
import io
import json
import shutil
import sys
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / "tools/app-themes"))
from build_app_theme import build as build_theme  # noqa: E402

SOURCE = HERE / "source"
ASSETS = HERE / "assets"
SPECS = HERE / "specs"
OUT = ROOT / "app/src/main/assets/appearance_kits/frosted_dawn_dusk_kit.zip"
KIT_ID = "kit_frosted_glass_dawn_dusk"
KIT_NAME = "磨砂玻璃晨昏套件"

COLOR_KEYS = (
    "primaryColor", "accentColor", "backgroundColor", "bottomBackground",
    "cardColor", "mutedColor", "searchFieldBackgroundColor", "tabBackgroundColor",
    "shelfColor", "uiFontColor", "titleFontColor",
)


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def theme_zip(mode: str) -> Path:
    target = Path(tempfile.gettempdir()) / f"frosted_dawn_dusk_{mode}.zip"
    rc = build_theme(str(SPECS / f"theme_{mode}.json"), str(ASSETS / mode), str(target))
    if rc != 0:
        raise SystemExit(f"[FAIL] 主题包构建失败: {mode}")
    return target


def verify_theme_zip(path: Path, mode: str, expect_night: bool) -> dict:
    with zipfile.ZipFile(path) as zf:
        pkg = json.loads(zf.read("theme.json").decode("utf-8"))
        names = set(zf.namelist())
        for required in ("background.jpg", "book_info_background.jpg", "panel_background.jpg"):
            if required not in names:
                raise SystemExit(f"[FAIL] {path.name} 缺素材 {required}")
        # R43.1：背景改为脚本 1080×2400 延展派生（整宽保留+上下镜像模糊融合），校验与派生资产一致及尺寸
        derived_bg = ASSETS / mode / "background.jpg"
        if not derived_bg.is_file():
            raise SystemExit(f"[FAIL] {path.name} 缺派生背景资产 {derived_bg}")
        if sha256(zf.read("background.jpg")) != sha256(derived_bg.read_bytes()):
            raise SystemExit(f"[FAIL] {path.name} 主背景与脚本派生资产不一致")
        from PIL import Image as _PILImage
        import io as _io
        with _PILImage.open(_io.BytesIO(zf.read("background.jpg"))) as _bg:
            if _bg.size != (1080, 2400):
                raise SystemExit(f"[FAIL] {path.name} 主背景尺寸应为 1080×2400（实际 {_bg.size}）")
        cfg = pkg.get("config") or {}
        if cfg.get("isNightTheme") is not expect_night or pkg.get("isNightTheme") is not expect_night:
            raise SystemExit(f"[FAIL] {path.name} 日夜标记不一致")
        if cfg.get("panelBackgroundScaleType") != "crop":
            raise SystemExit(f"[FAIL] {path.name} 卡片壁纸默认不是剪裁填充")
        for key in ("bookInfoBackgroundImgPath", "panelBackgroundImgPath", "backgroundImgPath"):
            if not cfg.get(key):
                raise SystemExit(f"[FAIL] {path.name} 缺字段 {key}")
        for key in COLOR_KEYS:
            value = cfg.get(key)
            if not isinstance(value, str) or len(value) != 7 or not value.startswith("#"):
                raise SystemExit(f"[FAIL] {path.name} {key} 必须为 6 位 #RRGGBB（实际: {value!r}）")
        return pkg


def top_bar_zip(mode: str) -> Path:
    spec = json.loads((SPECS / f"top_bar_{mode}.json").read_text(encoding="utf-8"))
    target = Path(tempfile.gettempdir()) / f"frosted_top_bar_{mode}.zip"
    if target.exists():
        target.unlink()
    with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("top_bar.json", json.dumps(spec, ensure_ascii=False, indent=2) + "\n")
    return target


def main() -> int:
    day_zip = theme_zip("day")
    night_zip = theme_zip("night")
    day_pkg = verify_theme_zip(day_zip, "day", expect_night=False)
    night_pkg = verify_theme_zip(night_zip, "night", expect_night=True)
    if day_pkg["dirName"] != "晨雨磨砂玻璃" or night_pkg["dirName"] != "夜雨磨砂玻璃":
        print("[FAIL] dirName 与预期不一致")
        return 1

    tb_day = top_bar_zip("day")
    tb_night = top_bar_zip("night")

    manifest = {
        "id": KIT_ID,
        "name": KIT_NAME,
        "version": 3,
        "exportedAt": 0,
        "binding": {
            "preset": "default",
            "dayTheme": {"dirName": day_pkg["dirName"], "name": day_pkg["name"]},
            "nightTheme": {"dirName": night_pkg["dirName"], "name": night_pkg["name"]},
            "dayTopBar": {"dirName": "晨雨顶栏", "name": "晨雨顶栏"},
            "nightTopBar": {"dirName": "夜雨顶栏", "name": "夜雨顶栏"},
        },
        "components": [
            {"type": "THEME", "isNight": False, "path": "theme_day.zip"},
            {"type": "THEME", "isNight": True, "path": "theme_night.zip"},
            {"type": "TOP_BAR", "isNight": False, "path": "top_bar_day.zip"},
            {"type": "TOP_BAR", "isNight": True, "path": "top_bar_night.zip"},
        ],
    }

    staging = Path(tempfile.mkdtemp(prefix="frosted_dawn_dusk_kit_"))
    try:
        (staging / "appearance_kit.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        shutil.copy2(day_zip, staging / "theme_day.zip")
        shutil.copy2(night_zip, staging / "theme_night.zip")
        shutil.copy2(tb_day, staging / "top_bar_day.zip")
        shutil.copy2(tb_night, staging / "top_bar_night.zip")
        OUT.parent.mkdir(parents=True, exist_ok=True)
        if OUT.exists():
            OUT.unlink()
        with zipfile.ZipFile(OUT, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for name in (
                "appearance_kit.json",
                "theme_day.zip",
                "theme_night.zip",
                "top_bar_day.zip",
                "top_bar_night.zip",
            ):
                zf.write(staging / name, name)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
        for f in (day_zip, night_zip, tb_day, tb_night):
            f.unlink(missing_ok=True)

    print(f"[PASS] 已生成 {OUT} ({OUT.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建「流光幻境」专属图主题包（日/夜成对 + 配套顶栏 + 外观套件 zip，R43.2 v3）。

产物：
    app/src/main/assets/appearance_kits/flow_image_theme_kit.zip
        ├── appearance_kit.json   # 绑定 dayTheme/nightTheme + dayTopBar/nightTopBar（preset=default 悬浮底栏）
        ├── theme_day.zip         # 流光幻境·日（主背景/详情页/卡片壁纸，卡片壁纸 crop）
        ├── theme_night.zip       # 流光幻境·夜
        ├── top_bar_day.zip       # R43.2 流光幻境顶栏·日（浅紫玻璃 + 珊瑚选中）
        └── top_bar_night.zip     # R43.2 流光幻境顶栏·夜（深紫蓝 + 珊瑚选中）
校验：
    1) 两个主题包均过 validate_app_theme（build_app_theme 内部调用）；
    2) 主背景 background.png 与底图 SHA-256 完全一致（满足「必须是这个图」）；
    3) 详情页/卡片壁纸素材存在，panelBackgroundScaleType=crop。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/flow-image-theme/build_kit.py
"""
from __future__ import annotations

import hashlib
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

BASE = ROOT / "app/src/main/assets/theme_bg/dark_purple_bg.png"
ASSETS = HERE / "assets"
SPECS = HERE / "specs"
OUT = ROOT / "app/src/main/assets/appearance_kits/flow_image_theme_kit.zip"
KIT_ID = "kit_flow_image_theme"
KIT_NAME = "流光幻境"
TOP_BAR_NAME = "流光幻境顶栏"
KIT_VERSION = 3


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def theme_zip(mode: str, theme_name: str, dir_name: str) -> Path:
    target = Path(tempfile.gettempdir()) / f"flow_image_{mode}.zip"
    rc = build_theme(str(SPECS / f"theme_{mode}.json"), str(ASSETS / mode), str(target))
    if rc != 0:
        raise SystemExit(f"[FAIL] 主题包构建失败: {mode}")
    return target


def verify_theme_zip(path: Path, expect_night: bool) -> dict:
    with zipfile.ZipFile(path) as zf:
        pkg = json.loads(zf.read("theme.json").decode("utf-8"))
        names = set(zf.namelist())
        for required in ("background.png", "book_info_background.png", "panel_background.png"):
            if required not in names:
                raise SystemExit(f"[FAIL] {path.name} 缺素材 {required}")
        if sha256(zf.read("background.png")) != sha256(BASE.read_bytes()):
            raise SystemExit(f"[FAIL] {path.name} 主背景与底图不一致")
        cfg = pkg.get("config") or {}
        if cfg.get("isNightTheme") is not expect_night or pkg.get("isNightTheme") is not expect_night:
            raise SystemExit(f"[FAIL] {path.name} 日夜标记不一致")
        if cfg.get("panelBackgroundScaleType") != "crop":
            raise SystemExit(f"[FAIL] {path.name} 卡片壁纸默认不是剪裁填充")
        for key in ("bookInfoBackgroundImgPath", "panelBackgroundImgPath", "backgroundImgPath"):
            if not cfg.get(key):
                raise SystemExit(f"[FAIL] {path.name} 缺字段 {key}")
        return pkg


def top_bar_zip(mode: str) -> Path:
    """R43.2：流光幻境配套顶栏设计包（regular 胶囊：日浅紫玻璃+珊瑚 / 夜深紫蓝+珊瑚）。"""
    night = mode == "night"
    spec_path = SPECS / f"top_bar_{mode}.json"
    if not spec_path.is_file():
        raise SystemExit(f"[FAIL] 缺顶栏配置: {spec_path}")
    spec = json.loads(spec_path.read_text(encoding="utf-8"))
    payload = (json.dumps(spec, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    target = Path(tempfile.gettempdir()) / f"flow_top_bar_{mode}.zip"
    if target.exists():
        target.unlink()
    with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("top_bar.json", payload)
    return target


def verify_top_bar_zip(path: Path, expect_night: bool) -> dict:
    with zipfile.ZipFile(path) as zf:
        cfg = json.loads(zf.read("top_bar.json").decode("utf-8"))
    if cfg.get("name") != TOP_BAR_NAME:
        raise SystemExit(f"[FAIL] {path.name} 顶栏名应为 {TOP_BAR_NAME}（实际 {cfg.get('name')}）")
    if cfg.get("isNightMode") is not expect_night:
        raise SystemExit(f"[FAIL] {path.name} 日夜标记不一致")
    if cfg.get("style") != "regular":
        raise SystemExit(f"[FAIL] {path.name} 顶栏样式应为 regular")
    if not isinstance(cfg.get("tagBarColor"), int) or not isinstance(cfg.get("tagSelectedColor"), int):
        raise SystemExit(f"[FAIL] {path.name} 顶栏缺少显式 tag 配色")
    if abs(float(cfg.get("cornerScale") or 0.0) - 1.1) > 1e-6:
        raise SystemExit(f"[FAIL] {path.name} cornerScale 应为 1.1")
    return cfg


def main() -> int:
    if not BASE.is_file():
        print(f"[FAIL] 底图不存在: {BASE}")
        return 1
    day_zip = theme_zip("day", "流光幻境", "flow_image_day")
    night_zip = theme_zip("night", "流光幻境", "flow_image_night")
    day_pkg = verify_theme_zip(day_zip, expect_night=False)
    night_pkg = verify_theme_zip(night_zip, expect_night=True)
    if day_pkg["dirName"] != "flow_image_day" or night_pkg["dirName"] != "flow_image_night":
        print("[FAIL] dirName 与预期不一致")
        return 1

    tb_day = top_bar_zip("day")
    tb_night = top_bar_zip("night")
    verify_top_bar_zip(tb_day, expect_night=False)
    verify_top_bar_zip(tb_night, expect_night=True)

    manifest = {
        "id": KIT_ID,
        "name": KIT_NAME,
        "version": KIT_VERSION,
        "exportedAt": 0,
        "binding": {
            "preset": "default",
            "dayTheme": {"dirName": day_pkg["dirName"], "name": day_pkg["name"]},
            "nightTheme": {"dirName": night_pkg["dirName"], "name": night_pkg["name"]},
            "dayTopBar": {"dirName": TOP_BAR_NAME, "name": TOP_BAR_NAME},
            "nightTopBar": {"dirName": TOP_BAR_NAME, "name": TOP_BAR_NAME},
        },
        "components": [
            {"type": "THEME", "isNight": False, "path": "theme_day.zip"},
            {"type": "THEME", "isNight": True, "path": "theme_night.zip"},
            {"type": "TOP_BAR", "isNight": False, "path": "top_bar_day.zip"},
            {"type": "TOP_BAR", "isNight": True, "path": "top_bar_night.zip"},
        ],
    }

    staging = Path(tempfile.mkdtemp(prefix="flow_image_kit_"))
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
            for name in ("appearance_kit.json", "theme_day.zip", "theme_night.zip",
                         "top_bar_day.zip", "top_bar_night.zip"):
                zf.write(staging / name, name)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
        day_zip.unlink(missing_ok=True)
        night_zip.unlink(missing_ok=True)
        tb_day.unlink(missing_ok=True)
        tb_night.unlink(missing_ok=True)

    print(f"[PASS] 已生成 {OUT} ({OUT.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

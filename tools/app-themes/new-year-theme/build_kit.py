#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建「新春纳福」新年主题套件（日/夜主题 + 底图 + 配套顶栏 + 4 栏图标 + 封面合集 + 12 生肖文件夹封面集合，R41.4/R42/R43/R45）。

产物：
    app/src/main/assets/appearance_kits/new_year_nanfu_kit.zip
        ├── appearance_kit.json          # id=kit_new_year_nanfu、version=4、preset=default、10 组件
        ├── theme_day.zip / theme_night.zip                     # 新春纳福 日/夜主题（底图 9:20 + 详情 + 面板）
        ├── top_bar_day.zip / top_bar_night.zip                 # R43.2 配套顶栏（日暖米金+朱红 / 夜深酒红+鎏金）
        ├── navigation_bar_day.zip / navigation_bar_night.zip   # 4 栏图标（书架/发现/订阅/我的，矢量化）
        ├── cover_collection_day.zip / cover_collection_night.zip # 6 张竖版封面合集
        └── folder_cover_day.zip / folder_cover_night.zip       # R45 文件夹封面集合（12 生肖顺序 鼠..猪，mode=sequence）
校验：
    1) 两个主题包均过 validate_app_theme（build_app_theme 内部调用）；
    2) 主题三张底图存在、panelBackgroundScaleType=crop、配色为 6 位 #RRGGBB；
    3) 图标包：4 栏 × normal/selected 共 8 张 PNG 全部存在且 navigation.json 映射齐全；
    4) 封面包：6 张图片存在且 collection.json 的 images 与之对应；
    5) 文件夹封面包：folder_cover.json 声明 images 12 张（顺序 01..12）、mode=sequence、labels 12 生肖，且 12 张图存在；
    6) 外层 manifest preset=default。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/new-year-theme/generate_assets.py
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/new-year-theme/build_kit.py
"""
from __future__ import annotations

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

ASSETS = HERE / "assets"
SPECS = HERE / "specs"
OUT = ROOT / "app/src/main/assets/appearance_kits/new_year_nanfu_kit.zip"
KIT_ID = "kit_new_year_nanfu"
KIT_NAME = "新春纳福"
THEME_NAME = "新春纳福"
NAV_NAME = "新春纳福图标"
TOP_BAR_NAME = "新春纳福顶栏"
COVER_NAME = "新春纳福封面"
# R47：12 生肖升为公共只读内置合集（固定目录 builtin_zodiac，任何主题套件可选）
FOLDER_COVER_NAME = "十二生肖"
FOLDER_COVER_DIR = "builtin_zodiac"
ICON_KEYS = ["bookshelf", "discovery", "rss", "my"]
COVER_COUNT = 6
KIT_VERSION = 6
ZODIAC_LABELS = ["鼠", "牛", "虎", "兔", "龙", "蛇", "马", "羊", "猴", "鸡", "狗", "猪"]
FOLDER_COVER_COUNT = len(ZODIAC_LABELS)
COLOR_KEYS = (
    "primaryColor", "accentColor", "backgroundColor", "bottomBackground",
    "cardColor", "mutedColor", "searchFieldBackgroundColor", "tabBackgroundColor",
    "shelfColor", "uiFontColor", "titleFontColor",
)


def argb_int(hex_color: str) -> int:
    """'#RRGGBB' → Kotlin Int（ARGB 不透明，带符号 32 位）。"""
    value = 0xFF000000 | int(hex_color.lstrip("#"), 16)
    return value - 0x100000000 if value >= 0x80000000 else value


def write_zip(out_path: Path, entries: list[tuple[str, bytes | Path]]) -> Path:
    if out_path.exists():
        out_path.unlink()
    with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for arcname, payload in entries:
            if isinstance(payload, Path):
                zf.write(payload, arcname)
            else:
                zf.writestr(arcname, payload)
    return out_path


def theme_zip(mode: str) -> Path:
    target = Path(tempfile.gettempdir()) / f"new_year_nanfu_{mode}.zip"
    rc = build_theme(str(SPECS / f"theme_{mode}.json"), str(ASSETS / "theme" / mode), str(target))
    if rc != 0:
        raise SystemExit(f"[FAIL] 主题包构建失败: {mode}")
    return target


def verify_theme_zip(path: Path, expect_night: bool) -> dict:
    with zipfile.ZipFile(path) as zf:
        pkg = json.loads(zf.read("theme.json").decode("utf-8"))
        names = set(zf.namelist())
        for required in ("background.jpg", "book_info_background.jpg", "panel_background.jpg"):
            if required not in names:
                raise SystemExit(f"[FAIL] {path.name} 缺素材 {required}")
        cfg = pkg.get("config") or {}
        if cfg.get("isNightTheme") is not expect_night or pkg.get("isNightTheme") is not expect_night:
            raise SystemExit(f"[FAIL] {path.name} 日夜标记不一致")
        if cfg.get("panelBackgroundScaleType") != "crop":
            raise SystemExit(f"[FAIL] {path.name} 卡片壁纸默认不是剪裁填充")
        for key in ("backgroundImgPath", "bookInfoBackgroundImgPath", "panelBackgroundImgPath"):
            if not cfg.get(key):
                raise SystemExit(f"[FAIL] {path.name} 缺字段 {key}")
        for key in COLOR_KEYS:
            value = cfg.get(key)
            if not isinstance(value, str) or len(value) != 7 or not value.startswith("#"):
                raise SystemExit(f"[FAIL] {path.name} {key} 必须为 6 位 #RRGGBB（实际: {value!r}）")
        return pkg


def top_bar_zip(mode: str) -> Path:
    """R43.2：新春纳福配套顶栏设计包（regular 胶囊：日暖米金+朱红 / 夜深酒红+鎏金）。"""
    night = mode == "night"
    spec_path = SPECS / f"top_bar_{mode}.json"
    if not spec_path.is_file():
        raise SystemExit(f"[FAIL] 缺顶栏配置: {spec_path}")
    spec = json.loads(spec_path.read_text(encoding="utf-8"))
    payload = (json.dumps(spec, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    target = Path(tempfile.gettempdir()) / f"new_year_top_bar_{mode}.zip"
    return write_zip(target, [("top_bar.json", payload)])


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


def navigation_zip(mode: str) -> Path:
    night = mode == "night"
    icon_dir = ASSETS / "icons" / mode
    icons: dict[str, str] = {}
    entries: list[tuple[str, bytes | Path]] = []
    for key in ICON_KEYS:
        for state in ("normal", "selected"):
            file_name = f"{key}_{state}.png"
            source = icon_dir / file_name
            if not source.is_file():
                raise SystemExit(f"[FAIL] 缺图标素材: {source}")
            icons[f"{key}_{state}"] = file_name
            entries.append((file_name, source))
    config = {
        "name": NAV_NAME,
        "isNightMode": night,
        "layoutMode": "floating",
        "sidebarGravity": "start",
        "effectMode": "glass",
        # R46：金色描边（悬浮玻璃胶囊边界）+ 略降不透明度增强玻璃通透感
        "opacity": 68 if night else 64,
        "borderColor": argb_int("#E8B85C" if night else "#D4A017"),
        "borderAlpha": 45 if night else 55,
        "updatedAt": 0,
        "icons": icons,
    }
    payload = (json.dumps(config, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    target = Path(tempfile.gettempdir()) / f"new_year_nav_{mode}.zip"
    return write_zip(target, [("navigation.json", payload)] + entries)


def cover_collection_zip(mode: str) -> Path:
    night = mode == "night"
    cover_dir = ASSETS / "covers" / mode
    images: list[str] = []
    entries: list[tuple[str, bytes | Path]] = []
    for i in range(COVER_COUNT):
        file_name = f"cover_{i + 1}.jpg"
        source = cover_dir / file_name
        if not source.is_file():
            raise SystemExit(f"[FAIL] 缺封面素材: {source}")
        images.append(f"images/{file_name}")
        entries.append((f"images/{file_name}", source))
    collection = {
        "id": f"new_year_covers_{mode}",
        "name": COVER_NAME,
        "dirName": f"new_year_covers_{mode}",
        "isNight": night,
        "mode": "random",
        "images": images,
        "updatedAt": 0,
    }
    payload = (json.dumps(collection, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    target = Path(tempfile.gettempdir()) / f"new_year_covers_{mode}.zip"
    return write_zip(target, [("collection.json", payload)] + entries)


def folder_cover_zip(mode: str) -> Path:
    """R45：12 生肖文件夹封面集合（顺序=鼠牛虎兔龙蛇马羊猴鸡狗猪；mode=sequence）。"""
    night = mode == "night"
    cover_dir = ASSETS / "folder_covers" / mode
    images: list[str] = []
    entries: list[tuple[str, bytes | Path]] = []
    for idx in range(1, FOLDER_COVER_COUNT + 1):
        source = cover_dir / f"folder_cover_{idx:02d}.jpg"
        if not source.is_file():
            raise SystemExit(f"[FAIL] 缺文件夹封面素材: {source}")
        rel = f"images/folder_cover_{idx:02d}.jpg"
        images.append(rel)
        entries.append((rel, source))
    cover = {
        "id": f"builtin_zodiac_{mode}",
        "name": FOLDER_COVER_NAME,
        "dirName": FOLDER_COVER_DIR,
        "isNight": night,
        "image": images[0],
        "images": images,
        "mode": "sequence",
        "labels": ZODIAC_LABELS,
        "builtin": True,
        "updatedAt": 0,
    }
    payload = (json.dumps(cover, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    target = Path(tempfile.gettempdir()) / f"new_year_folder_cover_{mode}.zip"
    return write_zip(target, [("folder_cover.json", payload)] + entries)


def verify_folder_cover_zip(path: Path, expect_night: bool) -> dict:
    with zipfile.ZipFile(path) as zf:
        cfg = json.loads(zf.read("folder_cover.json").decode("utf-8"))
        names = set(zf.namelist())
        images = cfg.get("images") or []
        expected = [f"images/folder_cover_{idx:02d}.jpg" for idx in range(1, FOLDER_COVER_COUNT + 1)]
        if images != expected:
            raise SystemExit(f"[FAIL] {path.name} images 顺序/数量不符: {images!r}")
        missing = [img for img in images if img not in names]
        if missing:
            raise SystemExit(f"[FAIL] {path.name} 缺图片: {missing}")
        if cfg.get("mode") != "sequence":
            raise SystemExit(f"[FAIL] {path.name} mode 应为 sequence（实际 {cfg.get('mode')!r}）")
        if cfg.get("labels") != ZODIAC_LABELS:
            raise SystemExit(f"[FAIL] {path.name} labels 应为 12 生肖顺序: {cfg.get('labels')!r}")
        if cfg.get("image") != expected[0]:
            raise SystemExit(f"[FAIL] {path.name} image 兼容字段应为首图")
        if cfg.get("isNight") is not expect_night:
            raise SystemExit(f"[FAIL] {path.name} 日夜标记不一致")
        if cfg.get("builtin") is not True or cfg.get("dirName") != FOLDER_COVER_DIR:
            raise SystemExit(f"[FAIL] {path.name} 应为内置只读合集 dirName={FOLDER_COVER_DIR}")
        if cfg.get("name") != FOLDER_COVER_NAME:
            raise SystemExit(f"[FAIL] {path.name} name 应为 {FOLDER_COVER_NAME}")
        return cfg


def main() -> int:
    day_zip = theme_zip("day")
    night_zip = theme_zip("night")
    day_pkg = verify_theme_zip(day_zip, expect_night=False)
    night_pkg = verify_theme_zip(night_zip, expect_night=True)
    if day_pkg["dirName"] != "new_year_nanfu_day" or night_pkg["dirName"] != "new_year_nanfu_night":
        print("[FAIL] dirName 与预期不一致")
        return 1

    tb_day = top_bar_zip("day")
    tb_night = top_bar_zip("night")
    verify_top_bar_zip(tb_day, expect_night=False)
    verify_top_bar_zip(tb_night, expect_night=True)
    nav_day = navigation_zip("day")
    nav_night = navigation_zip("night")
    cover_day = cover_collection_zip("day")
    cover_night = cover_collection_zip("night")
    folder_day = folder_cover_zip("day")
    folder_night = folder_cover_zip("night")
    verify_folder_cover_zip(folder_day, expect_night=False)
    verify_folder_cover_zip(folder_night, expect_night=True)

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
            "dayNavigationBar": {"dirName": NAV_NAME, "name": NAV_NAME},
            "nightNavigationBar": {"dirName": NAV_NAME, "name": NAV_NAME},
            "dayCoverCollection": {"dirName": "new_year_covers_day", "name": COVER_NAME},
            "nightCoverCollection": {"dirName": "new_year_covers_night", "name": COVER_NAME},
            "dayFolderCover": {"dirName": FOLDER_COVER_DIR, "name": FOLDER_COVER_NAME},
            "nightFolderCover": {"dirName": FOLDER_COVER_DIR, "name": FOLDER_COVER_NAME},
        },
        "components": [
            {"type": "THEME", "isNight": False, "path": "theme_day.zip"},
            {"type": "THEME", "isNight": True, "path": "theme_night.zip"},
            {"type": "TOP_BAR", "isNight": False, "path": "top_bar_day.zip"},
            {"type": "TOP_BAR", "isNight": True, "path": "top_bar_night.zip"},
            {"type": "NAVIGATION_BAR", "isNight": False, "path": "navigation_bar_day.zip"},
            {"type": "NAVIGATION_BAR", "isNight": True, "path": "navigation_bar_night.zip"},
            {"type": "COVER_COLLECTION", "isNight": False, "path": "cover_collection_day.zip"},
            {"type": "COVER_COLLECTION", "isNight": True, "path": "cover_collection_night.zip"},
            {"type": "FOLDER_COVER", "isNight": False, "path": "folder_cover_day.zip"},
            {"type": "FOLDER_COVER", "isNight": True, "path": "folder_cover_night.zip"},
        ],
    }

    staging = Path(tempfile.mkdtemp(prefix="new_year_nanfu_kit_"))
    files = {
        "theme_day.zip": day_zip,
        "theme_night.zip": night_zip,
        "top_bar_day.zip": tb_day,
        "top_bar_night.zip": tb_night,
        "navigation_bar_day.zip": nav_day,
        "navigation_bar_night.zip": nav_night,
        "cover_collection_day.zip": cover_day,
        "cover_collection_night.zip": cover_night,
        "folder_cover_day.zip": folder_day,
        "folder_cover_night.zip": folder_night,
    }
    try:
        (staging / "appearance_kit.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        for name, src in files.items():
            shutil.copy2(src, staging / name)
        OUT.parent.mkdir(parents=True, exist_ok=True)
        if OUT.exists():
            OUT.unlink()
        with zipfile.ZipFile(OUT, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for name in ("appearance_kit.json", *files.keys()):
                zf.write(staging / name, name)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
        for src in files.values():
            src.unlink(missing_ok=True)

    print(f"[PASS] 已生成 {OUT} ({OUT.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

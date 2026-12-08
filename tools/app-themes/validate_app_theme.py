#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""validate_app_theme.py — 校验 Legado 软件界面主题包（theme.json / zip）。

用法：
    python tools/app-themes/validate_app_theme.py <theme.json | 主题目录 | .zip>
退出码：
    0 = PASS（允许 WARN）
    1 = FAIL
    2 = 用法/环境错误

契约与源码权威：
    app/src/main/java/io/legado/app/help/config/ThemePackageManager.kt
    app/src/main/java/io/legado/app/help/config/ThemeConfig.kt
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import zipfile
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Tuple

MANIFEST_NAME = "theme.json"
MAX_MANIFEST_BYTES = 512 * 1024
MAX_ENTRIES = 512
MAX_ENTRY_BYTES = 32 * 1024 * 1024
MAX_TOTAL_BYTES = 128 * 1024 * 1024
MAX_COMPRESSION_RATIO = 250
RATIO_CHECK_MIN_BYTES = 4096  # 小文件压缩比天然很高，不参与比例判定

COLOR_RE = re.compile(r"^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

PACKAGE_FIELDS = {"name", "dirName", "isNightTheme", "updatedAt", "config", "preset"}

CONFIG_REQUIRED = [
    "themeName",
    "isNightTheme",
    "primaryColor",
    "accentColor",
    "backgroundColor",
    "bottomBackground",
    "transparentNavBar",
    "backgroundImgPath",
    "backgroundImgBlur",
]

CONFIG_COLORS = [
    "primaryColor",
    "accentColor",
    "backgroundColor",
    "bottomBackground",
    "cardColor",
    "mutedColor",
    "searchFieldBackgroundColor",
    "tabBackgroundColor",
    "shelfColor",
    "panelBorderColor",
    "uiFontColor",
    "titleFontColor",
]

CONFIG_ASSETS = [
    "backgroundImgPath",
    "bookInfoBackgroundImgPath",
    "panelBackgroundImgPath",
    "uiFontPath",
    "titleFontPath",
]

CONFIG_ALL = {
    "themeName", "isNightTheme", "primaryColor", "accentColor", "backgroundColor",
    "bottomBackground", "transparentNavBar", "backgroundImgPath", "backgroundImgBlur",
    "backgroundImgCrop", "bookInfoBackgroundImgPath", "panelBackgroundImgPath",
    "panelBackgroundScaleType", "panelBorderColor", "panelBorderAlpha", "uiCornerScale",
    "uiLayoutAlpha", "dialogAlpha", "cardColor", "mutedColor",
    "searchFieldBackgroundColor", "tabBackgroundColor", "shelfColor", "cardShadow",
    "cardBackgroundBlur", "uiCornerSearchFollow", "fontScale", "uiFontPath",
    "titleFontPath", "uiFontColor", "titleFontColor",
}


@dataclass
class Report:
    errors: List[str] = field(default_factory=list)
    warnings: List[str] = field(default_factory=list)

    def err(self, msg: str) -> None:
        self.errors.append(msg)

    def warn(self, msg: str) -> None:
        self.warnings.append(msg)

    @property
    def ok(self) -> bool:
        return not self.errors


def _is_http(path: str) -> bool:
    return path.lower().startswith("http://") or path.lower().startswith("https://")


def _check_relative_path(path: str) -> Optional[str]:
    """返回错误描述；合法返回 None。"""
    if not path or not isinstance(path, str):
        return None
    if _is_http(path):
        return None
    normalized = path.replace("\\", "/")
    if os.path.isabs(path) or re.match(r"^[A-Za-z]:[\\/]", path):
        return "不允许绝对路径"
    if ".." in normalized.split("/"):
        return "不允许 .. 路径段"
    return None


def _find_asset(assets: List[str], path: str) -> bool:
    target = path.replace("\\", "/").lstrip("./")
    lower = target.lower()
    base = os.path.basename(lower)
    for name in assets:
        n = name.replace("\\", "/").lstrip("./").lower()
        if n == lower or os.path.basename(n) == base:
            return True
    return False


def _validate_manifest(pkg: Dict[str, Any], assets: List[str], manifest_size: int, rep: Report) -> None:
    if manifest_size > MAX_MANIFEST_BYTES:
        rep.err(f"{MANIFEST_NAME} 超过 {MAX_MANIFEST_BYTES} 字节（实际 {manifest_size}）")

    if not isinstance(pkg, dict):
        rep.err(f"{MANIFEST_NAME} 根节点必须是 JSON 对象")
        return

    unknown = set(pkg.keys()) - PACKAGE_FIELDS
    if unknown:
        rep.warn(f"theme.json 存在未知字段（GSON 会忽略）：{sorted(unknown)}")

    name = pkg.get("name")
    if not isinstance(name, str) or not name.strip():
        rep.err("name 必须是非空字符串")

    dir_name = pkg.get("dirName")
    if not isinstance(dir_name, str) or not dir_name.strip():
        rep.err("dirName 必须是非空字符串")
    else:
        d = dir_name.strip()
        if d in (".", "..") or "/" in d or "\\" in d or os.path.isabs(d) or re.match(r"^[A-Za-z]:", d):
            rep.err(f"dirName 必须是单段合法目录名（当前：{dir_name!r}）")

    if not isinstance(pkg.get("isNightTheme"), bool):
        rep.err("isNightTheme 必须是布尔")

    if "updatedAt" not in pkg:
        rep.warn("updatedAt 缺失（导入器会按 0 处理）")
    elif not isinstance(pkg.get("updatedAt"), int):
        rep.err("updatedAt 必须是整数（毫秒）")

    config = pkg.get("config")
    if config is None:
        rep.warn("config 为 null：将使用默认配色，无法体现设计")
        return
    if not isinstance(config, dict):
        rep.err("config 必须是对象")
        return

    cfg_unknown = set(config.keys()) - CONFIG_ALL
    if cfg_unknown:
        rep.warn(f"config 存在未知字段（GSON 会忽略）：{sorted(cfg_unknown)}")

    for key in CONFIG_REQUIRED:
        if key not in config:
            rep.err(f"config 缺少必填字段：{key}")

    if isinstance(name, str) and config.get("themeName") not in (None, ""):
        if config.get("themeName") != name:
            rep.warn("config.themeName 与 name 不一致（应用后以 config.themeName 为准）")

    if isinstance(pkg.get("isNightTheme"), bool) and isinstance(config.get("isNightTheme"), bool):
        if config["isNightTheme"] != pkg["isNightTheme"]:
            rep.err("config.isNightTheme 与包 isNightTheme 不一致")

    for key in CONFIG_COLORS:
        value = config.get(key)
        if value in (None, ""):
            if key in ("primaryColor", "accentColor", "backgroundColor", "bottomBackground"):
                rep.err(f"{key} 不能为空")
            continue
        if not isinstance(value, str) or not COLOR_RE.match(value):
            rep.err(f"{key} 颜色格式非法（需 #RRGGBB 或 #AARRGGBB）：{value!r}")

    for key in CONFIG_ASSETS:
        value = config.get(key)
        if value in (None, ""):
            continue
        if not isinstance(value, str):
            rep.err(f"{key} 必须是字符串或 null")
            continue
        path_err = _check_relative_path(value)
        if path_err:
            rep.err(f"{key} 路径非法：{path_err}（{value!r}）")
            continue
        if _is_http(value):
            rep.warn(f"{key} 使用远程地址，离线包建议内置本地文件")
            continue
        if not _find_asset(assets, value):
            rep.err(f"{key} 指向的资源不存在：{value!r}")

    # 数值范围（宽松校验，越界只告警）
    for key, low, high in (
        ("backgroundImgBlur", 0, 100),
        ("panelBorderAlpha", 0, 100),
        ("uiLayoutAlpha", 0, 100),
        ("dialogAlpha", 0, 100),
        ("fontScale", 0, 16),
    ):
        value = config.get(key)
        if isinstance(value, (int, float)) and not (low <= value <= high):
            rep.warn(f"{key} 超出建议范围 {low}..{high}（当前 {value}）")

    if "preset" in pkg and pkg.get("preset") is not None:
        rep.warn("package.preset 非空：会额外应用阅读预设，请确认这是有意为之")


def _load_from_dir(path: str, rep: Report) -> Tuple[Optional[Dict[str, Any]], List[str], int]:
    manifest = os.path.join(path, MANIFEST_NAME)
    if not os.path.isfile(manifest):
        rep.err(f"目录中缺少 {MANIFEST_NAME}")
        return None, [], 0
    size = os.path.getsize(manifest)
    try:
        with open(manifest, "r", encoding="utf-8-sig") as fh:
            data = json.load(fh)
    except Exception as exc:  # noqa: BLE001
        rep.err(f"{MANIFEST_NAME} 解析失败：{exc}")
        return None, [], size
    assets: List[str] = []
    for root, _dirs, files in os.walk(path):
        for f in files:
            assets.append(os.path.relpath(os.path.join(root, f), path))
    return data, assets, size


def _load_from_zip(path: str, rep: Report) -> Tuple[Optional[Dict[str, Any]], List[str], int]:
    try:
        with zipfile.ZipFile(path) as zf:
            infos = zf.infolist()
            if len(infos) > MAX_ENTRIES:
                rep.err(f"zip 条目数 {len(infos)} 超过上限 {MAX_ENTRIES}")
            total = 0
            manifest_infos = []
            for info in infos:
                if info.is_dir():
                    continue
                total += info.file_size
                if info.file_size > MAX_ENTRY_BYTES:
                    rep.err(f"zip 条目 {info.filename} 超过单条上限 {MAX_ENTRY_BYTES}")
                if info.file_size >= RATIO_CHECK_MIN_BYTES and info.compress_size > 0:
                    ratio = info.file_size / info.compress_size
                    if ratio > MAX_COMPRESSION_RATIO:
                        rep.err(f"zip 条目 {info.filename} 压缩比 {ratio:.0f} 超过 {MAX_COMPRESSION_RATIO}")
                if os.path.basename(info.filename).lower() == MANIFEST_NAME:
                    manifest_infos.append(info)
            if total > MAX_TOTAL_BYTES:
                rep.err(f"zip 解压总量 {total} 超过上限 {MAX_TOTAL_BYTES}")
            if not manifest_infos:
                rep.err(f"zip 中缺少 {MANIFEST_NAME}")
                return None, [], 0
            if len(manifest_infos) > 1:
                rep.err(f"zip 中存在多个 {MANIFEST_NAME}")
                return None, [], 0
            info = manifest_infos[0]
            raw = zf.read(info)
            try:
                data = json.loads(raw.decode("utf-8-sig"))
            except Exception as exc:  # noqa: BLE001
                rep.err(f"{MANIFEST_NAME} 解析失败：{exc}")
                return None, [], info.file_size
            assets = [i.filename for i in infos if not i.is_dir()]
            return data, assets, info.file_size
    except zipfile.BadZipFile:
        rep.err("不是合法 zip 文件")
        return None, [], 0


def validate_path(path: str) -> Report:
    rep = Report()
    if not os.path.exists(path):
        rep.err(f"路径不存在：{path}")
        return rep
    if os.path.isdir(path):
        pkg, assets, size = _load_from_dir(path, rep)
    elif path.lower().endswith(".zip"):
        pkg, assets, size = _load_from_zip(path, rep)
    elif path.lower().endswith(".json"):
        try:
            size = os.path.getsize(path)
            with open(path, "r", encoding="utf-8-sig") as fh:
                pkg = json.load(fh)
            assets = []
            if isinstance(pkg, dict):
                cfg = pkg.get("config") or {}
                for key in CONFIG_ASSETS:
                    v = cfg.get(key)
                    if isinstance(v, str) and v and not _is_http(v):
                        candidate = os.path.join(os.path.dirname(path), v)
                        # 只登记真实存在的文件；缺失由 _find_asset 报错（不得登记自身导致假通过）
                        if os.path.isfile(candidate):
                            assets.append(v)
        except Exception as exc:  # noqa: BLE001
            rep.err(f"JSON 解析失败：{exc}")
            return rep
    else:
        rep.err("仅支持 .json / .zip / 主题目录")
        return rep

    if pkg is not None:
        _validate_manifest(pkg, assets, size, rep)
    return rep


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="校验 Legado 软件界面主题包")
    parser.add_argument("path", help="theme.json / 主题目录 / .zip")
    args = parser.parse_args(argv)
    rep = validate_path(args.path)
    for w in rep.warnings:
        print(f"[WARN] {w}")
    for e in rep.errors:
        print(f"[FAIL] {e}")
    if rep.ok:
        print(f"PASS: {args.path}")
        return 0
    print(f"FAIL: {args.path}（{len(rep.errors)} 个错误）")
    return 1


if __name__ == "__main__":
    sys.exit(main())

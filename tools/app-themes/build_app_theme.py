#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""build_app_theme.py — 由 spec + assets 生成 Legado 软件界面主题包 zip。

用法：
    python tools/app-themes/build_app_theme.py --spec spec.json --assets assets --out out/theme.zip
    python tools/app-themes/build_app_theme.py --spec spec.json --out out/theme.zip   # 无素材

行为：
    1) 读取 spec.json（即 theme.json 内容）；
    2) 规范化：updatedAt 缺省 0；config.themeName/isNightTheme 与包对齐；
    3) 写入 theme.json + 复制 assets；
    4) 打包 zip；
    5) 调用 validate_app_theme 校验，FAIL 则删除产物并退出 1。
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import sys
import tempfile
import zipfile
from typing import Any, Dict, List, Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from validate_app_theme import validate_path  # noqa: E402

MANIFEST_NAME = "theme.json"


def _read_json(path: str) -> Dict[str, Any]:
    with open(path, "r", encoding="utf-8-sig") as fh:
        data = json.load(fh)
    if not isinstance(data, dict):
        raise ValueError("spec.json 根节点必须是对象")
    return data


def _normalize(pkg: Dict[str, Any]) -> Dict[str, Any]:
    name = (pkg.get("name") or "").strip()
    if not name:
        raise ValueError("name 不能为空")
    pkg["name"] = name
    pkg.setdefault("dirName", name)
    pkg.setdefault("isNightTheme", False)
    if not isinstance(pkg.get("updatedAt"), int):
        pkg["updatedAt"] = 0
    config = pkg.get("config")
    if isinstance(config, dict):
        if not config.get("themeName"):
            config["themeName"] = name
        if "isNightTheme" not in config:
            config["isNightTheme"] = bool(pkg.get("isNightTheme"))
    return pkg


def _copy_assets(src: str, dst: str) -> int:
    count = 0
    for root, _dirs, files in os.walk(src):
        for f in files:
            if os.path.abspath(root) == os.path.abspath(src) and f == MANIFEST_NAME:
                # 保护生成的清单，禁止被 assets 里的同名文件覆盖
                continue
            abs_src = os.path.join(root, f)
            rel = os.path.relpath(abs_src, src)
            abs_dst = os.path.join(dst, rel)
            os.makedirs(os.path.dirname(abs_dst), exist_ok=True)
            shutil.copy2(abs_src, abs_dst)
            count += 1
    return count


def _zip_dir(src: str, out_zip: str) -> None:
    os.makedirs(os.path.dirname(os.path.abspath(out_zip)) or ".", exist_ok=True)
    if os.path.exists(out_zip):
        os.remove(out_zip)
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for root, _dirs, files in os.walk(src):
            for f in files:
                abs_path = os.path.join(root, f)
                rel = os.path.relpath(abs_path, src)
                zf.write(abs_path, rel)


def build(spec_path: str, assets_dir: Optional[str], out_zip: str) -> int:
    try:
        pkg = _normalize(_read_json(spec_path))
    except Exception as exc:  # noqa: BLE001
        print(f"[FAIL] 读取 spec 失败：{exc}")
        return 1

    staging = tempfile.mkdtemp(prefix="legado_app_theme_")
    try:
        with open(os.path.join(staging, MANIFEST_NAME), "w", encoding="utf-8") as fh:
            json.dump(pkg, fh, ensure_ascii=False, indent=2)
            fh.write("\n")
        copied = 0
        if assets_dir:
            if not os.path.isdir(assets_dir):
                print(f"[FAIL] assets 目录不存在：{assets_dir}")
                return 1
            copied = _copy_assets(assets_dir, staging)
        _zip_dir(staging, out_zip)
        print(f"[OK] 已生成 {out_zip}（资源 {copied} 个）")
    finally:
        shutil.rmtree(staging, ignore_errors=True)

    rep = validate_path(out_zip)
    for w in rep.warnings:
        print(f"[WARN] {w}")
    for e in rep.errors:
        print(f"[FAIL] {e}")
    if not rep.ok:
        try:
            os.remove(out_zip)
        except OSError:
            pass
        print("[FAIL] 校验未通过，产物已删除")
        return 1
    print("[PASS] 校验通过")
    return 0


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="生成 Legado 软件界面主题包 zip")
    parser.add_argument("--spec", required=True, help="spec.json（theme.json 内容）")
    parser.add_argument("--assets", help="素材目录（可选）")
    parser.add_argument("--out", required=True, help="输出 zip 路径")
    args = parser.parse_args(argv)
    return build(args.spec, args.assets, args.out)


if __name__ == "__main__":
    sys.exit(main())

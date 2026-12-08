#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""check_contract_drift.py — 校验「主题包契约」与 Kotlin 源码字段是否漂移。

比对：
    app/src/main/java/io/legado/app/help/config/ThemeConfig.kt        data class Config
    app/src/main/java/io/legado/app/help/config/ThemePackageManager.kt data class Package
与 validate_app_theme.py 中的 CONFIG_ALL / PACKAGE_FIELDS 列表。

退出码：0=一致；1=漂移（缺字段或多字段）；2=环境错误。
用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/check_contract_drift.py
"""
from __future__ import annotations

import os
import re
import sys
from typing import List, Set

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from validate_app_theme import CONFIG_ALL, PACKAGE_FIELDS  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
THEME_CONFIG = os.path.join(ROOT, "app/src/main/java/io/legado/app/help/config/ThemeConfig.kt")
THEME_MANAGER = os.path.join(ROOT, "app/src/main/java/io/legado/app/help/config/ThemePackageManager.kt")

FIELD_RE = re.compile(r"^\s*(?:var|val)\s+(\w+)\s*:")


def extract_class_fields(path: str, header: str) -> Set[str]:
    if not os.path.isfile(path):
        raise FileNotFoundError(path)
    with open(path, "r", encoding="utf-8") as fh:
        lines = fh.readlines()
    start = None
    for i, line in enumerate(lines):
        if header in line:
            start = i
            break
    if start is None:
        raise ValueError(f"未找到 {header}")
    fields: Set[str] = set()
    for line in lines[start + 1:]:
        stripped = line.strip()
        if stripped.startswith(") {") or stripped == ")":
            break
        match = FIELD_RE.match(line)
        if match:
            fields.add(match.group(1))
    return fields


def diff(name: str, expected: Set[str], actual: Set[str]) -> List[str]:
    problems: List[str] = []
    missing = sorted(expected - actual)
    extra = sorted(actual - expected)
    if missing:
        problems.append(f"{name} 契约缺字段（源码有、校验脚本无）：{missing}")
    if extra:
        problems.append(f"{name} 校验脚本多字段（源码无）：{extra}")
    return problems


def main() -> int:
    try:
        config_fields = extract_class_fields(THEME_CONFIG, "data class Config(")
        package_fields = extract_class_fields(THEME_MANAGER, "data class Package(")
    except Exception as exc:  # noqa: BLE001
        print(f"[FAIL] 读取源码失败：{exc}")
        return 2

    problems = []
    problems += diff("ThemeConfig.Config", set(CONFIG_ALL), config_fields)
    problems += diff("ThemePackageManager.Package", set(PACKAGE_FIELDS), package_fields)

    if problems:
        for p in problems:
            print(f"[FAIL] {p}")
        return 1
    print(f"[PASS] 契约一致：Config={len(config_fields)} 字段，Package={len(package_fields)} 字段")
    return 0


if __name__ == "__main__":
    sys.exit(main())

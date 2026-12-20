#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""R1 i18n 变体生成（简中基准 → values-zh / values-zh-rTW / values-zh-rHK）。

口径（二期 AD-20，2026-12-14 按源码实测校正）：
  · 唯一基准 = `values/strings*.xml` **并集**（工程把字符串拆在 5 个文件里，合计 3758 键；
    只读 `strings.xml` 会漏 154 键 —— 这是 R1 首轮补键「重复定义」事故的根因）
  · `values-zh`：与基准**逐键同值**（同语种，无需翻译）
  · `values-zh-rTW`：简→繁（opencc `s2twp`，含台湾用语替换）
  · `values-zh-rHK`：简→繁（opencc `s2hk`）
  · `values-zh-rTW`/`values-zh-rHK` 已有的译文**保留不覆盖**，只补缺失键
  · `values-en` 不在此脚本内生成（需真实英文译文；脚本仅校验其存在性由 G-86 负责）

用法：
    python scripts/gen_i18n_variants.py            # dry-run：只打印将要变更的键数
    python scripts/gen_i18n_variants.py --apply    # 写入三个变体文件

退出码：0 = 成功；1 = 参数/依赖错误
"""

from __future__ import annotations

import argparse
import os
import re
import sys

RES = os.path.join("app", "src", "main", "res")
BASE_DIR = os.path.join(RES, "values")

VARIANTS = [
    ("values-zh", None),
    ("values-zh-rTW", "s2twp"),
    ("values-zh-rHK", "s2hk"),
]

STRING_RX = re.compile(r'<string\s+name="([^"]+)"(\s+translatable="false")?\s*>(.*?)</string>', re.S)

HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!--
  由 scripts/gen_i18n_variants.py 依据 values/strings.xml 生成（二期 R1 / AD-20）。
  已有译文保留；缺失键按 {how} 补齐。手改本文件后请重跑脚本以免漂移。
-->
<resources>
"""


def read_strings(path):
    if not os.path.isfile(path):
        return []
    with open(path, "r", encoding="utf-8") as fh:
        text = fh.read()
    return [(m.group(1), m.group(3), bool(m.group(2))) for m in STRING_RX.finditer(text)]


def read_base_union():
    """基准 = `values/strings*.xml` 并集（同名键以先出现者为准）。"""
    import glob

    items = []
    seen = set()
    for path in sorted(glob.glob(os.path.join(BASE_DIR, "strings*.xml"))):
        for name, value, translatable in read_strings(path):
            if name in seen:
                continue
            seen.add(name)
            items.append((name, value, translatable))
    return items


def read_variant_values(folder):
    """读取变体目录内**全部** `strings*.xml`（不是只读 strings.xml）。

    否则 `values-zh` 里已由 `strings_uiux_zh_fill.xml` 提供的键会被判为缺失并再次追加到
    `strings.xml` ⇒ aapt 报 `Duplicate resources`（R1 首轮事故）。
    """
    import glob

    out = {}
    for path in sorted(glob.glob(os.path.join(RES, folder, "strings*.xml"))):
        for name, value, _ in read_strings(path):
            out.setdefault(name, value)
    return out


def convert(value, mode, cache):
    if mode is None:
        return value
    import opencc  # 延迟导入：仅繁体变体需要
    cc = cache.get(mode)
    if cc is None:
        cc = opencc.OpenCC(mode)
        cache[mode] = cc
    return cc.convert(value)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true", help="写入变体文件（默认 dry-run）")
    args = parser.parse_args()

    base = read_base_union()
    if not base:
        print("[FAIL] 基准 values/strings*.xml 为空或不存在")
        return 1
    print("基准 values（并集）: %d 键" % len(base))

    cache = {}
    for folder, mode in VARIANTS:
        target = os.path.join(RES, folder, "strings.xml")
        existing = read_variant_values(folder)
        added = 0
        out = []
        for name, value, translatable in base:
            if name in existing:
                out.append((name, existing[name], translatable))
                continue
            out.append((name, convert(value, mode, cache), translatable))
            added += 1
        dropped = sorted(set(existing) - {n for n, _, _ in base})
        print("%-16s %d 键（既有 %d / 新增 %d / 基准外多余 %d）"
              % (folder, len(out), len(out) - added, added, len(dropped)))
        if not args.apply:
            continue
        missing_lines = []
        for name, value, translatable in out:
            if name in existing:
                continue
            attr = ' translatable="false"' if translatable else ""
            missing_lines.append('    <string name="%s"%s>%s</string>\n' % (name, attr, value))
        if not missing_lines:
            print("    -> 无需变更")
            continue
        if os.path.isfile(target):
            # 追加式：保留既有译文与注释，仅在 </resources> 前插入缺失键
            with open(target, "r", encoding="utf-8") as fh:
                text = fh.read()
            idx = text.rfind("</resources>")
            if idx < 0:
                print("[FAIL] %s 缺少 </resources>" % target)
                return 1
            text = text[:idx] + "".join(missing_lines) + text[idx:]
            with open(target, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(text)
            print("    -> 已追加 %d 键到 %s" % (len(missing_lines), target))
        else:
            os.makedirs(os.path.dirname(target), exist_ok=True)
            how = "简→繁（%s）" % mode if mode else "同语种直接复制"
            chunks = [HEADER.format(how=how)]
            chunks.extend(missing_lines)
            chunks.append("</resources>\n")
            with open(target, "w", encoding="utf-8", newline="\n") as fh:
                fh.write("".join(chunks))
            print("    -> 已新建 %s（%d 键）" % (target, len(missing_lines)))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:  # noqa: BLE001
        print("[ERROR] %s" % exc)
        sys.exit(1)

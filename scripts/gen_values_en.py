#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""生成 `values-en/strings.xml`（二期 R1 / AD-20）。

口径：
  · 基准 = `values/strings*.xml` **并集**（工程把字符串拆在 5 个文件里：strings / strings_uiux_a /
    strings_uiux_b / strings_uiux_i18n / strings_video_dual_layout，合计 3758 键；只读 strings.xml 会漏 154 键）
  · 纯拉丁/符号字符串**原样复制**（不调翻译，省额度且避免把 `%1$s` 译坏）
  · 含中文的字符串走 MyMemory 免费 API（批量 + 逐条回退 + 本地缓存，可断点续跑）
  · 占位符（`%1$s`/`%d`/`<b>` 等）先替换为占位 token，译回后还原并校验：
    任一原占位符丢失 ⇒ 该键回退原文并计入 `fallback`
  · 译文含 CJK ⇒ 视为翻译失败（否则 G-86 的「values-en 无中文」会假绿）

接口坑（R1 首轮事故，勿回退）：
  · 匿名请求**不能**带 `&de=`（空值）——接口会返回 403 `INVALID EMAIL PROVIDED`，且该错误串
    会被当成译文写入缓存与资源文件（曾污染 1151 条）。只有非空邮箱才拼 `de`。
  · 错误串统一在 `BAD_MARKERS` 里识别并抛错，绝不落盘。

用法：
    python scripts/gen_values_en.py            # dry-run（只统计，不请求）
    python scripts/gen_values_en.py --apply    # 真跑并写文件（请求有网络与额度成本）
    python scripts/gen_values_en.py --apply --fix        # 逐段重译占位符失败键
    python scripts/gen_values_en.py --apply --reset-cache # 丢弃缓存（缓存被污染时用）

退出码：0 = 成功；1 = 参数/依赖错误；2 = 网络/额度错误（可重跑续传）
"""

from __future__ import annotations

import argparse
import glob
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

BASE_GLOB_DIR = os.path.join("app", "src", "main", "res", "values")
TARGET = os.path.join("app", "src", "main", "res", "values-en", "strings.xml")
CACHE = os.path.join("output", "i18n_en_cache.json")

STRING_RX = re.compile(r'<string\s+name="([^"]+)"(\s+translatable="false")?\s*>(.*?)</string>', re.S)
CJK = re.compile(r"[\u4e00-\u9fff]")
# 保护占位符与富文本标签：%1$s / %d / %s / %1$d / <b> / </b> / <br> / <font ...>
PROTECT_RX = re.compile(r"(%(?:\d+\$)?[a-zA-Z])|(</?[a-zA-Z][^>]*>)|(\\n)")
BATCH_CHARS = 420
API = "https://api.mymemory.translated.net/get?q=%s&langpair=zh-CN|en"
# MyMemory 建议填邮箱以放宽额度；此处留空（匿名）。有空邮箱才拼 `de` 参数（见文件头「接口坑」）
EMAIL = os.environ.get("MYMEMORY_EMAIL", "")
# 接口把错误信息塞进 translatedText 返回，必须显式识别，否则会污染译文
BAD_MARKERS = (
    "INVALID EMAIL",
    "MYMEMORY WARNING",
    "QUERY LENGTH LIMIT",
    "PLEASE SELECT TWO DISTINCT",
    "NO QUERY SPECIFIED",
)

HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!--
  英文资源（二期 R1 / AD-20），由 scripts/gen_values_en.py 依据 values/strings*.xml 并集生成。
  纯拉丁字符串原样复制；中文经机器翻译并做占位符校验（校验失败回退原文）。
  重新生成：python scripts/gen_values_en.py 加 apply 参数。
-->
<resources>
"""


def read_strings(path):
    with open(path, "r", encoding="utf-8") as fh:
        text = fh.read()
    return [(m.group(1), m.group(3), bool(m.group(2))) for m in STRING_RX.finditer(text)]


def read_base_union():
    """基准 = `values/strings*.xml` 的并集（工程把字符串拆在多个文件里，不能只读 strings.xml）。"""
    items = []
    seen = set()
    for path in sorted(glob.glob(os.path.join(BASE_GLOB_DIR, "strings*.xml"))):
        for name, value, translatable in read_strings(path):
            if name in seen:
                continue
            seen.add(name)
            items.append((name, value, translatable))
    return items


def load_cache():
    if os.path.isfile(CACHE):
        with open(CACHE, "r", encoding="utf-8") as fh:
            return json.load(fh)
    return {}


def save_cache(cache):
    os.makedirs(os.path.dirname(CACHE), exist_ok=True)
    with open(CACHE, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(cache, fh, ensure_ascii=False, indent=1, sort_keys=True)


def is_bad(text):
    upper = (text or "").upper()
    return any(marker in upper for marker in BAD_MARKERS)


def protect(text):
    tokens = []

    def repl(match):
        tokens.append(match.group(0))
        return "QX%dQX" % (len(tokens) - 1)

    return PROTECT_RX.sub(repl, text), tokens


def restore(text, tokens):
    for idx, raw in enumerate(tokens):
        text = text.replace("QX%dQX" % idx, raw).replace("Qx%dQx" % idx, raw)
    return text


def translate_batch(batch):
    q = urllib.parse.quote("\n".join(batch))
    url = API % q
    if EMAIL:
        url += "&de=" + urllib.parse.quote(EMAIL)
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8", "replace"))
    if data.get("quotaFinished"):
        raise RuntimeError("quota finished")
    translated = (data.get("responseData") or {}).get("translatedText") or ""
    if is_bad(translated):
        raise RuntimeError("接口返回错误占位：%s" % translated.strip()[:40])
    return translated.split("\n")


def translate_one(text):
    out = translate_batch([text])
    return out[0] if out else ""


def split_segments(text):
    """把字符串切成「占位符/标签」与「可译文本」交替的片段列表。"""
    segments = []
    last = 0
    for match in PROTECT_RX.finditer(text):
        if match.start() > last:
            segments.append(("text", text[last:match.start()]))
        segments.append(("raw", match.group(0)))
        last = match.end()
    if last < len(text):
        segments.append(("text", text[last:]))
    return segments


def translate_segmentwise(value, cache):
    """逐段翻译（占位符原样保留）——用于整句翻译会破坏占位符的键。"""
    out = []
    for kind, chunk in split_segments(value):
        if kind == "raw" or not CJK.search(chunk):
            out.append(chunk)
            continue
        key = "seg::" + chunk
        if key not in cache:
            try:
                cache[key] = translate_one(chunk)
            except Exception:  # noqa: BLE001
                cache[key] = chunk
        out.append(cache[key])
    return "".join(out)


def xml_escape(value):
    """机翻结果写入 Android 资源前的转义（aapt2 要求 `'` 必须转义）。"""
    return (
        value.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace("'", "\\'")
    )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--fix", action="store_true", help="对仍含中文的缓存键做逐段翻译（修占位符回退）")
    parser.add_argument("--reset-cache", action="store_true", help="丢弃缓存重新翻译")
    args = parser.parse_args()

    base = read_base_union()
    print("基准 values（并集）: %d 键" % len(base))
    pending = [(n, v) for n, v, _ in base if CJK.search(v)]
    print("含中文需翻译: %d 键（约 %d 字符）" % (len(pending), sum(len(v) for _, v in pending)))
    if not args.apply:
        print("[DRY-RUN] 未请求网络、未写文件")
        return 0

    if args.reset_cache and os.path.isfile(CACHE):
        os.remove(CACHE)
        print("[RESET] 已丢弃缓存 %s" % CACHE)
    cache = load_cache()
    if args.fix:
        fixed = 0
        for name, value in pending:
            current = cache.get(name)
            if current is None or not CJK.search(current):
                continue
            cache[name] = translate_segmentwise(value, cache)
            fixed += 1
        save_cache(cache)
        print("[FIX] 逐段重译 %d 键" % fixed)
    todo = [(n, v) for n, v in pending if n not in cache]
    print("缓存命中 %d ；待翻译 %d" % (len(pending) - len(todo), len(todo)))

    translated = 0
    fallback = []
    i = 0
    while i < len(todo):
        batch = []
        size = 0
        while i < len(todo) and size < BATCH_CHARS:
            name, value = todo[i]
            protected, tokens = protect(value)
            batch.append((name, value, protected, tokens))
            size += len(protected) + 1
            i += 1
        try:
            results = translate_batch([b[2] for b in batch])
        except Exception as exc:  # noqa: BLE001
            print("[FAIL] 批量失败，改逐条：%s" % exc)
            results = []
            for b in batch:
                try:
                    results.append(translate_one(b[2]))
                except Exception as exc2:  # noqa: BLE001
                    print("[ERROR] 逐条也失败：%s" % exc2)
                    save_cache(cache)
                    return 2
        if len(results) != len(batch):
            # 行数不匹配 ⇒ 逐条重来，保证一一对应
            results = []
            for b in batch:
                try:
                    results.append(translate_one(b[2]))
                except Exception as exc:  # noqa: BLE001
                    print("[ERROR] 逐条失败：%s" % exc)
                    save_cache(cache)
                    return 2
        for (name, value, _protected, tokens), out in zip(batch, results):
            restored = restore(out.strip(), tokens)
            # 三类失败：空、占位符丢失、译文残留中文
            if not restored or any(t not in restored for t in tokens) or CJK.search(restored):
                fallback.append(name)
                cache[name] = value
            else:
                cache[name] = restored
                translated += 1
        print("  进度 %d/%d" % (min(i, len(todo)), len(todo)))
        save_cache(cache)
        time.sleep(0.3)

    chunks = [HEADER]
    copied = 0
    for name, value, translatable in base:
        attr = ' translatable="false"' if translatable else ""
        if CJK.search(value):
            out = xml_escape(cache.get(name, value))
        else:
            out = value
            copied += 1
        chunks.append('    <string name="%s"%s>%s</string>\n' % (name, attr, out))
    chunks.append("</resources>\n")
    os.makedirs(os.path.dirname(TARGET), exist_ok=True)
    with open(TARGET, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("".join(chunks))
    print("[OK] 已写入 %s" % TARGET)
    print("     翻译 %d / 原样复制 %d / 回退原文 %d" % (translated, copied, len(fallback)))
    if fallback:
        print("     回退键（需人工校对或 --fix）：%s" % ", ".join(fallback[:20]))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:  # noqa: BLE001
        print("[ERROR] %s" % exc)
        sys.exit(2)

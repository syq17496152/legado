#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""产物回收（AD-05 / D-04）。

三级目录分别按 `ai_tests/config/retention.json` 保留：
  output/apk 仅留最近 N 版 + 当前交付；output 其余按天；temp/.temp 整体按天。
  `.trash` **不在此回收** —— 回收站真删的唯一入口是 `scripts/trash_gc.py`（AD-02）。

默认 dry-run；`--apply` 才移动到 `.trash/{date}/gc/`（不直接删，AD-23）。
`--purge-draft` 委托 `scripts/safe_delete.py`（强制 manifest，可恢复）。
`--check` 只校验策略硬下限（G-60 使用）。

用法：
    python scripts/artifact_gc.py                 # dry-run
    python scripts/artifact_gc.py --apply
    python scripts/artifact_gc.py --check
"""

import argparse
import datetime as dt
import json
import os
import shutil
import subprocess
import sys

RETENTION = "ai_tests/config/retention.json"


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def load_retention(root):
    with open(os.path.join(root, RETENTION), "r", encoding="utf-8") as fh:
        return json.load(fh)


def floor_problems(cfg):
    """AD-14 硬下限：策略不得被改成"立即全删"。"""
    problems = []
    for key, rule in (cfg.get("output") or {}).items():
        if "keep_versions" in rule and rule["keep_versions"] < rule.get("min_versions", 3):
            problems.append("output/%s keep_versions=%s < min_versions=%s"
                            % (key, rule["keep_versions"], rule["min_versions"]))
        if "keep_days" in rule and rule["keep_days"] < rule.get("min_days", 14):
            problems.append("output/%s keep_days=%s < min_days=%s"
                            % (key, rule["keep_days"], rule["min_days"]))
    for key in ("temp", ".temp", "trash"):
        rule = cfg.get(key) or {}
        if rule and rule.get("keep_days", 0) < rule.get("min_days", 3):
            problems.append("%s keep_days=%s < min_days=%s"
                            % (key, rule.get("keep_days"), rule.get("min_days")))
    return problems


def older_than(path, cutoff_ts):
    try:
        return os.path.getmtime(path) < cutoff_ts
    except OSError:
        return False


def collect(root, cfg):
    """返回 [(abs_path, reason)] 待回收清单。"""
    items = []
    now = dt.date.today()
    out_root = os.path.join(root, "output")
    for key, rule in (cfg.get("output") or {}).items():
        base = os.path.join(out_root, key)
        if not os.path.isdir(base):
            continue
        entries = sorted((os.path.join(base, n) for n in os.listdir(base)), key=lambda p: os.path.getmtime(p), reverse=True)
        if "keep_versions" in rule:
            keep = int(rule["keep_versions"])
            for p in entries[keep:]:
                items.append((p, "output/%s 超出 %d 版" % (key, keep)))
        else:
            days = int(rule.get("keep_days", 30))
            cutoff = now - dt.timedelta(days=days)
            for p in entries:
                mtime = dt.date.fromtimestamp(os.path.getmtime(p))
                if mtime < cutoff:
                    items.append((p, "output/%s 超 %d 天" % (key, days)))
    for key in ("temp", ".temp"):
        rule = cfg.get(key) or {}
        base = os.path.join(root, key)
        if not rule or not os.path.isdir(base):
            continue
        days = int(rule.get("keep_days", 7))
        cutoff = now - dt.timedelta(days=days)
        for n in os.listdir(base):
            p = os.path.join(base, n)
            mtime = dt.date.fromtimestamp(os.path.getmtime(p))
            if mtime < cutoff:
                items.append((p, "%s 超 %d 天" % (key, days)))
    return items


def main():
    ap = argparse.ArgumentParser(description="产物回收（AD-05）")
    ap.add_argument("--apply", action="store_true", help="移动到 .trash（默认 dry-run）")
    ap.add_argument("--check", action="store_true", help="只校验保留策略硬下限")
    ap.add_argument("--purge-draft", action="store_true",
                    help="整目录清空 temp/ 草稿根（移入 .trash/{date}/purge-draft/，保留 temp/README.md）")
    args = ap.parse_args()

    try:
        root = repo_root()
        cfg = load_retention(root)
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] %s" % exc)
        return 2

    if args.purge_draft:
        return purge_draft(root, args.apply)

    if args.check:
        problems = floor_problems(cfg)
        if problems:
            for p in problems:
                print("[FAIL] %s" % p)
            return 1
        print("[OK] 保留策略下限合规")
        return 0

    items = collect(root, cfg)
    total = 0
    print("=" * 78)
    print("产物回收 ｜ 模式=%s ｜ 待回收 %d 项" % ("APPLY" if args.apply else "DRY-RUN", len(items)))
    print("=" * 78)
    for p, why in items:
        size = os.path.getsize(p) if os.path.isfile(p) else 0
        total += size
        print("  %-62s %s" % (os.path.relpath(p, root), why))
    print("-" * 78)
    print("合计约 %.1f MB" % (total / (1024 * 1024)))
    if not items:
        return 0
    if not args.apply:
        print("[DRY-RUN] 未移动（加 --apply 执行；移动目标 .trash/{date}/gc/）")
        return 0

    stamp = dt.date.today().strftime("%Y%m%d")
    dest_root = os.path.join(root, ".trash", stamp, "gc")
    for p, _why in items:
        rel = os.path.relpath(p, root)
        dest = os.path.join(dest_root, rel)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        shutil.move(p, dest)
    print("[OK] 已移动到 %s" % os.path.relpath(dest_root, root).replace("\\", "/"))
    return 0


def purge_draft(root, apply):
    """整目录清空 temp/（AD-03 可整删契约）。

    委托 `scripts/safe_delete.py`：移入 `.trash/{date}/` **并写 manifest**（可恢复），
    不在这里自建第二套移动逻辑（AD-02：删除只剩一条三段式路径）。
    """
    temp = os.path.join(root, "temp")
    if not os.path.isdir(temp):
        print("[OK] temp/ 不存在，无需清空")
        return 0
    names = [n for n in os.listdir(temp) if n != "README.md"]
    total = 0
    for name in names:
        full = os.path.join(temp, name)
        if os.path.isdir(full):
            for dirpath, _dirs, files in os.walk(full):
                for fn in files:
                    try:
                        total += os.path.getsize(os.path.join(dirpath, fn))
                    except OSError:
                        pass
        else:
            try:
                total += os.path.getsize(full)
            except OSError:
                pass
    print("=" * 78)
    print("草稿根清空 ｜ 模式=%s ｜ 条目 %d ｜ 合计 %.1f MB" % (
        "APPLY" if apply else "DRY-RUN", len(names), total / (1024 * 1024)))
    print("=" * 78)
    for name in names[:100]:
        print("  temp/%s" % name)
    if not names:
        print("[OK] temp/ 已为空（仅剩 README.md）")
        return 0
    if not apply:
        print("[DRY-RUN] 未移动（加 --apply；由 safe_delete 移入 .trash/{date}/ 并写 manifest）")
        return 0

    cmd = [sys.executable, os.path.join(root, "scripts", "safe_delete.py")]
    cmd += ["temp/" + n for n in names]
    cmd += ["--apply", "--yes", "--reason", "purge-draft：清空 temp 草稿根"]
    proc = subprocess.run(cmd, cwd=root)
    return proc.returncode


if __name__ == "__main__":
    sys.exit(main())

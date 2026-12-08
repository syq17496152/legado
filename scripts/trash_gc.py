#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""回收站真删（AD-02）：`.trash/` 的**唯一真删点**。

删除三段式：
  1. 业务脚本/人工 → `safe_delete.py` / `artifact_gc.py` / `legacy_sweep.py`：只**移入** `.trash/{YYYYMMDD}/`（写 manifest）
  2. `trash_gc.py`（本脚本）：回收站超过保留期后**真删**，每次真删写审计 manifest
  3. 任何脚本**禁止**直接删业务文件（G-76 守）

规则：
  · 默认 **dry-run**；`--apply` 必须同时带 `--confirm`（防误触）
  · 保留期取 `ai_tests/config/retention.json` 的 `trash.keep_days`，下限 3 天
  · **永不删除**：`manifest-*.json`、当天日期目录、protected（关键资产 / 最新 N 版 APK / 最新交付目录）
  · protected 条目所在的父目录若仍含 protected，则保留该目录（只删非 protected 兄弟）
  · 审计产物：`output/audit/trash-manifest-{YYYYMMDD}.json`（路径/大小/sha256/原因/来源/恢复提示）

用法：
    python scripts/trash_gc.py                    # dry-run 预览
    python scripts/trash_gc.py --apply --confirm  # 真删
退出码：0 = 完成（含无可删项）；1 = 参数错误；2 = 环境错误
"""

import argparse
import datetime as dt
import glob
import hashlib
import json
import os
import shutil
import subprocess
import sys

RETENTION = "ai_tests/config/retention.json"
CRITICAL = "ai_tests/config/critical_assets.json"
TRASH = ".trash"
AUDIT_DIR = "output/audit"
DATE_RX_LEN = 8
MANIFEST_PREFIX = "manifest-"


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def load_json(path, default):
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return json.load(fh)
    except (OSError, ValueError):
        return default


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def dir_size(path):
    total = 0
    for base, _dirs, files in os.walk(path):
        for fn in files:
            try:
                total += os.path.getsize(os.path.join(base, fn))
            except OSError:
                pass
    return total


def parse_date(name):
    if len(name) == DATE_RX_LEN and name.isdigit():
        try:
            return dt.date(int(name[:4]), int(name[4:6]), int(name[6:]))
        except ValueError:
            return None
    return None


def critical_paths(root):
    """G-68 关键资产（D0/D1）—— 在回收站中出现时视为 protected。"""
    data = load_json(os.path.join(root, CRITICAL), {})
    out = set()
    for item in data.get("assets") or []:
        p = (item.get("path") or "").replace("\\", "/").strip("/")
        if p:
            out.add(p)
    return out


def latest_apks(root, keep_versions):
    """最新 N 版 APK 文件名（output/apk/**/*.apk 按 mtime 倒序）。"""
    base = os.path.join(root, "output", "apk")
    if not os.path.isdir(base):
        return set()
    files = glob.glob(os.path.join(base, "**", "*.apk"), recursive=True)
    files.sort(key=lambda p: os.path.getmtime(p), reverse=True)
    return {os.path.basename(p) for p in files[:max(1, keep_versions)]}


def latest_delivery_names(root):
    """最新交付目录名（output/delivery/{最新}）——其内容视为 protected。"""
    base = os.path.join(root, "output", "delivery")
    if not os.path.isdir(base):
        return set()
    entries = [p for p in glob.glob(os.path.join(base, "*")) if os.path.isdir(p)]
    if not entries:
        return set()
    newest = max(entries, key=lambda p: os.path.getmtime(p))
    return {os.path.basename(newest)}


def load_origin_map(trash_root):
    """从 `.trash/{date}/manifest-*.json` 反查「回收站路径 → 原路径」。"""
    mapping = {}
    for mf in glob.glob(os.path.join(trash_root, "*", MANIFEST_PREFIX + "*.json")):
        data = load_json(mf, {})
        for item in data.get("items") or []:
            src = (item.get("src") or "").replace("\\", "/")
            dst = (item.get("trash") or "").replace("\\", "/")
            if src and dst:
                mapping[dst] = src
    return mapping


def is_protected(rel_in_trash, base_name, protected_paths, protected_names, origin_map):
    """判断回收站内条目是否 protected（绝对/相对/文件名/交付目录四类）。"""
    if base_name.startswith(MANIFEST_PREFIX):
        return "审计 manifest（永不删除）"
    if base_name in protected_names:
        return "protected：最新版本/交付目录"
    rel = rel_in_trash.replace("\\", "/")
    for p in protected_paths:
        if rel == p or rel.endswith("/" + p) or rel.startswith(p + "/"):
            return "protected：关键资产 %s" % p
    origin = origin_map.get(rel, "")
    if origin:
        for p in protected_paths:
            if origin == p or origin.startswith(p + "/"):
                return "protected：来源为关键资产 %s" % p
    return ""


def purge_dir(base, rel_root, ctx, deleted, skipped):
    """深度优先删除；遇到 protected 只跳过该条目并保留其父目录。"""
    try:
        names = sorted(os.listdir(base))
    except OSError:
        return False
    kept = False
    for name in names:
        full = os.path.join(base, name)
        rel = (rel_root + "/" + name).replace("\\", "/").strip("/")
        reason = is_protected(rel, name, ctx["paths"], ctx["names"], ctx["origins"])
        if reason:
            skipped.append((rel, reason))
            kept = True
            continue
        if os.path.isdir(full):
            child_kept = purge_dir(full, rel, ctx, deleted, skipped)
            if child_kept:
                kept = True
                continue
            if ctx["apply"]:
                try:
                    os.rmdir(full)
                except OSError:
                    pass
        else:
            try:
                size = os.path.getsize(full)
                digest = sha256(full)
            except OSError:
                size, digest = 0, ""
            if ctx["apply"]:
                os.remove(full)
            deleted.append({
                "path": rel,
                "size": size,
                "sha256": digest,
                "reason": "回收站超保留期（%d 天）" % ctx["keep_days"],
                "origin": ctx["origins"].get(rel, ""),
                "restore": "已从回收站真删，不可原地恢复；如需还原请从备份/构建重建 origin 指向的产物",
            })
    return kept


def main():
    ap = argparse.ArgumentParser(description="回收站真删（唯一真删点）")
    ap.add_argument("--apply", action="store_true", help="执行真删（默认 dry-run）")
    ap.add_argument("--confirm", action="store_true", help="确认真删（与 --apply 同时使用）")
    args = ap.parse_args()

    if args.apply and not args.confirm:
        print("[REFUSE] --apply 必须同时带 --confirm（回收站真删不可原地恢复）")
        return 1

    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] 无法定位仓库: %s" % exc)
        return 2

    retention = load_json(os.path.join(root, RETENTION), {})
    trash_rule = retention.get("trash") or {}
    keep_days = max(3, int(trash_rule.get("keep_days", 7) or 7),
                    int(trash_rule.get("min_days", 3) or 3))
    apk_keep = int(((retention.get("output") or {}).get("apk") or {}).get("keep_versions", 5) or 5)

    trash_root = os.path.join(root, TRASH)
    today = dt.date.today()
    ctx = {
        "apply": args.apply,
        "keep_days": keep_days,
        "paths": critical_paths(root),
        "names": latest_apks(root, apk_keep) | latest_delivery_names(root),
        "origins": load_origin_map(trash_root) if os.path.isdir(trash_root) else {},
    }

    print("=" * 78)
    print("回收站真删 ｜ 模式=%s ｜ 保留期=%d 天 ｜ protected 名 %d / 路径 %d"
          % ("APPLY" if args.apply else "DRY-RUN", keep_days, len(ctx["names"]), len(ctx["paths"])))
    print("=" * 78)

    if not os.path.isdir(trash_root):
        print("[OK] 回收站不存在，无需处理")
        return 0

    deleted, skipped, scanned = [], [], []
    for name in sorted(os.listdir(trash_root)):
        full = os.path.join(trash_root, name)
        if not os.path.isdir(full):
            continue
        day = parse_date(name)
        if day is None:
            skipped.append((name, "非日期目录（人工检查）"))
            continue
        if day >= today:
            skipped.append((name, "当天/未来日期目录（不删）"))
            continue
        age = (today - day).days
        if age < keep_days:
            skipped.append((name, "未到保留期（%d < %d 天）" % (age, keep_days)))
            continue
        scanned.append(name)
        kept = purge_dir(full, name, ctx, deleted, skipped)
        if not kept and ctx["apply"]:
            try:
                os.rmdir(full)
            except OSError:
                pass

    total = sum(it["size"] for it in deleted)
    for it in deleted[:200]:
        print("  [DEL] %-60s %8.1f KB" % (it["path"], it["size"] / 1024.0))
    if len(deleted) > 200:
        print("  ... 另有 %d 条" % (len(deleted) - 200))
    for rel, why in skipped[:40]:
        print("  [KEEP] %-58s %s" % (rel, why))
    print("-" * 78)
    print("超期目录 %d 个 ｜ 待删 %d 项 ｜ 合计 %.1f MB" % (len(scanned), len(deleted), total / (1024 * 1024)))

    if not deleted:
        print("[OK] 无可删项")
        return 0
    if not args.apply:
        print("[DRY-RUN] 未删除（加 --apply --confirm 执行）")
        return 0

    audit_dir = os.path.join(root, AUDIT_DIR)
    os.makedirs(audit_dir, exist_ok=True)
    audit_path = os.path.join(audit_dir, "trash-manifest-%s.json" % today.strftime("%Y%m%d"))
    old = load_json(audit_path, {}) if os.path.isfile(audit_path) else {}
    items = list(old.get("items") or []) + deleted
    with open(audit_path, "w", encoding="utf-8") as fh:
        json.dump({"time": dt.datetime.now().isoformat(timespec="seconds"),
                   "keep_days": keep_days,
                   "count": len(items),
                   "freed_mb": round(sum(i["size"] for i in items) / (1024 * 1024), 2),
                   "items": items}, fh, ensure_ascii=False, indent=2)
    print("[OK] 已真删 %d 项；审计：%s" % (len(deleted),
                                        os.path.relpath(audit_path, root).replace("\\", "/")))
    return 0


if __name__ == "__main__":
    sys.exit(main())

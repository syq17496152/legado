#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""安全删除（AD-23）：分级 + 回收站 + manifest + 恢复命令。

分级：
  D0 禁删：critical_assets.json 登记项 / docs/rules / AGENTS.md / 门禁注册表与 Hook
           ⇒ 直接拒绝（exit 2）；只允许"移动+跳板"，删除需 spec 变更
  D1 备份后动：docs/specs / scripts / ai_tests/lib / ai_tests/scripts / 记忆主文件
           ⇒ 移入 .trash（等价备份）；需显式 --allow-d1
  D2 可自动：output / temp / .temp / __pycache__ / build 产物
           ⇒ 移入 .trash

默认 dry-run；`--apply` 才执行；一次 ≥3 个路径需 `--yes`（批量确认）。
manifest：`.trash/{YYYYMMDD}/manifest-{HHmmss}.json`（路径/大小/sha256/恢复命令）。

用法：
    python scripts/safe_delete.py output/tmp/a.png
    python scripts/safe_delete.py output/tmp/*.png --apply --yes --reason "周清理"
恢复：
    python scripts/safe_delete.py --restore .trash/20261122/manifest-101010.json
"""

import argparse
import datetime as dt
import hashlib
import json
import os
import shutil
import subprocess
import sys

D0_PATHS = (
    "ai_tests/config/gate_registry.json",
    "ai_tests/scripts/run_gates.py",
    "ai_tests/scripts/hooks/pre-commit",
    "scripts/hooks/pre-push",
    ".trae/hooks.json",
    ".trae/hooks/trae_hook_gate.ps1",
    "AGENTS.md",
)
D0_PREFIX = ("docs/rules/",)
D1_PREFIX = ("docs/specs/", "scripts/", "ai_tests/lib/", "ai_tests/scripts/")
D1_EXACT = (".trae/memory/ai_memory_main.md",)
D2_PREFIX = ("output/", "temp/", ".temp/", ".trash/", "build/", "app/build/")


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def classify(rel):
    rel = rel.replace("\\", "/").lstrip("./")
    if rel in D0_PATHS or any(rel.startswith(p) for p in D0_PREFIX):
        return "D0"
    if any(rel.startswith(p) for p in D1_PREFIX) or rel in D1_EXACT:
        return "D1"
    if any(rel.startswith(p) for p in D2_PREFIX) or "__pycache__" in rel:
        return "D2"
    return "D1"  # 未知路径按 D1（保守）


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


def restore(root, manifest_path):
    with open(manifest_path, "r", encoding="utf-8") as fh:
        data = json.load(fh)
    ok = 0
    for item in data.get("items", []):
        src, dest = item.get("trash"), item.get("src")
        if not os.path.exists(src):
            print("  [MISS] %s" % src)
            continue
        os.makedirs(os.path.dirname(dest) or root, exist_ok=True)
        if os.path.isdir(src):
            shutil.move(src, dest)
        else:
            shutil.move(src, dest)
        ok += 1
    print("[OK] 已恢复 %d 项 → %s" % (ok, root))
    return 0


def main():
    ap = argparse.ArgumentParser(description="安全删除（AD-23）")
    ap.add_argument("paths", nargs="*", help="待删除路径（仓库相对或绝对）")
    ap.add_argument("--apply", action="store_true", help="真正移动（默认 dry-run）")
    ap.add_argument("--yes", action="store_true", help="批量确认（≥3 个路径必需）")
    ap.add_argument("--allow-d1", action="store_true", help="允许移动 D1 资产到回收站")
    ap.add_argument("--reason", default="", help="删除原因（写入 manifest）")
    ap.add_argument("--restore", default=None, help="从 manifest 恢复")
    args = ap.parse_args()

    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] 无法定位仓库: %s" % exc)
        return 2

    if args.restore:
        return restore(root, args.restore)

    if not args.paths:
        print("[FATAL] 未指定路径（或使用 --restore <manifest>）")
        return 2
    if len(args.paths) >= 3 and not args.yes:
        print("[REFUSE] 一次删除 ≥3 个路径必须加 --yes（批量确认）")
        return 2

    stamp = dt.date.today().strftime("%Y%m%d")
    trash_root = os.path.join(root, ".trash", stamp)
    items, refused = [], []

    for raw in args.paths:
        rel = os.path.relpath(os.path.abspath(os.path.join(root, raw)), root).replace("\\", "/")
        cls = classify(rel)
        if cls == "D0":
            refused.append((rel, "D0 禁删（关键资产/规范）"))
            continue
        if cls == "D1" and not args.allow_d1:
            refused.append((rel, "D1 需 --allow-d1"))
            continue
        full = os.path.join(root, rel)
        if not os.path.exists(full):
            refused.append((rel, "不存在"))
            continue
        size = dir_size(full) if os.path.isdir(full) else os.path.getsize(full)
        digest = "" if os.path.isdir(full) else sha256(full)
        dest = os.path.join(trash_root, rel)
        items.append({"src": full, "trash": dest, "class": cls, "size": size, "sha256": digest})

    print("=" * 78)
    print("安全删除 ｜ 模式=%s ｜ 可移动 %d / 拒绝 %d" % ("APPLY" if args.apply else "DRY-RUN", len(items), len(refused)))
    print("=" * 78)
    for it in items:
        print("  [%s] %-60s %.1f KB" % (it["class"], os.path.relpath(it["src"], root), it["size"] / 1024))
    for rel, why in refused:
        print("  [SKIP] %-58s %s" % (rel, why))

    if not items:
        print("[INFO] 无可移动项")
        return 0
    if not args.apply:
        print("[DRY-RUN] 未移动（加 --apply 执行）")
        return 0

    os.makedirs(trash_root, exist_ok=True)
    for it in items:
        os.makedirs(os.path.dirname(it["trash"]), exist_ok=True)
        shutil.move(it["src"], it["trash"])

    manifest = os.path.join(trash_root, "manifest-%s.json" % dt.datetime.now().strftime("%H%M%S"))
    with open(manifest, "w", encoding="utf-8") as fh:
        json.dump({"time": dt.datetime.now().isoformat(timespec="seconds"),
                   "reason": args.reason, "items": items}, fh, ensure_ascii=False, indent=2)
    print("[OK] 已移入回收站：%s" % manifest)
    print("     恢复：python scripts/safe_delete.py --restore %s"
          % os.path.relpath(manifest, root).replace("\\", "/"))
    return 0


if __name__ == "__main__":
    sys.exit(main())

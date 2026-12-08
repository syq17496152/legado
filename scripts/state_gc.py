#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Hook 状态卫生（AD-08）：`.trae/.hook-state` 超期文件清理。

背景：Hook 每次会话都写状态文件（`code_changed` / `gate_ran` / `decisions.log` 等），
长期累积会让锁判定与排障误读。本脚本只做**移入回收站**（可恢复），真删由 `trash_gc.py` 负责。

规则：
  · TTL 默认 30 天（`--days` 可调，硬下限 7 天）
  · 默认 dry-run；`--apply` 委托 `scripts/safe_delete.py`（`--allow-d1` + `--yes`，写 manifest）
  · 跳过 `decisions.log`（审计留痕，另行按保留期归档，不在本脚本删除）

用法：
    python scripts/state_gc.py
    python scripts/state_gc.py --apply
"""

import argparse
import datetime as dt
import os
import subprocess
import sys

STATE_DIR = ".trae/.hook-state"
KEEP_ALWAYS = ("decisions.log",)
MIN_DAYS = 7


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def stale_files(base, cutoff):
    out = []
    for dirpath, _dirs, files in os.walk(base):
        for fn in files:
            if fn in KEEP_ALWAYS:
                continue
            full = os.path.join(dirpath, fn)
            try:
                if os.path.getmtime(full) < cutoff:
                    out.append(full)
            except OSError:
                pass
    return sorted(out)


def main():
    ap = argparse.ArgumentParser(description="Hook 状态卫生（AD-08）")
    ap.add_argument("--days", type=int, default=30, help="保留天数（下限 %d）" % MIN_DAYS)
    ap.add_argument("--apply", action="store_true", help="移入回收站（默认 dry-run）")
    args = ap.parse_args()

    days = max(MIN_DAYS, args.days)
    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] 无法定位仓库: %s" % exc)
        return 2

    base = os.path.join(root, STATE_DIR)
    if not os.path.isdir(base):
        print("[OK] %s 不存在，无需清理" % STATE_DIR)
        return 0

    cutoff = (dt.datetime.now() - dt.timedelta(days=days)).timestamp()
    stale = stale_files(base, cutoff)

    print("=" * 78)
    print("Hook 状态清理 ｜ 模式=%s ｜ TTL=%d 天 ｜ 命中 %d"
          % ("APPLY" if args.apply else "DRY-RUN", days, len(stale)))
    print("=" * 78)
    for p in stale[:60]:
        print("  %s" % os.path.relpath(p, root).replace("\\", "/"))
    if len(stale) > 60:
        print("  ... 另有 %d 个" % (len(stale) - 60))
    if not stale:
        print("[OK] 无超期状态文件")
        return 0
    if not args.apply:
        print("[DRY-RUN] 未移动（加 --apply；由 safe_delete 移入 .trash/{date}/ 并写 manifest）")
        return 0

    rels = [os.path.relpath(p, root).replace("\\", "/") for p in stale]
    cmd = [sys.executable, os.path.join(root, "scripts", "safe_delete.py")]
    cmd += rels + ["--apply", "--yes", "--allow-d1", "--reason", "state_gc：Hook 状态超 %d 天" % days]
    return subprocess.run(cmd, cwd=root).returncode


if __name__ == "__main__":
    sys.exit(main())

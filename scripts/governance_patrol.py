#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""治理周巡检（AD-25 / 13.1）。

静态巡检（无设备也可跑），产出 `output/patrol/{YYYYMMDD}/summary.md`：
  · 门禁自检 / 健康 / 文档 lint 的 exit code
  · 产物体积与 GC 可回收量（dry-run 摘要）
  · 新死代码候选（G-14 --all 的零引用数）
  · 新增硬编码路径（G-60 allowlist 之外，由 G-60 自身判定）
  · 记忆结构状态（G-61）
无设备时标记「静态降级」；有设备时可另行 `run_gates.py --stage device`。

用法：
    python scripts/governance_patrol.py            # 静态巡检并写 summary
    python scripts/governance_patrol.py --no-write # 只打印
退出码：0 = 巡检执行完成（不因发现问题而失败）；2 = 环境错误
"""

import argparse
import datetime as dt
import json
import os
import subprocess
import sys

PY = os.path.join("ai_tests", "venv", "Scripts", "python.exe")
STEPS = [
    ("门禁自检 G-15", [PY, "ai_tests/scripts/audit_gate_selfcheck.py"]),
    ("门禁健康 G-69", [PY, "ai_tests/scripts/gate_health.py", "--check"]),
    ("文档 lint G-57", [PY, "ai_tests/scripts/docs_lint.py"]),
    ("注册脚本入库 G-59", [PY, "ai_tests/scripts/audit_gate_scripts_tracked.py"]),
    ("记忆结构 G-61", [PY, "ai_tests/scripts/archive_memory_main.py", "--check"]),
    ("产物路径 G-60", [PY, "ai_tests/scripts/audit_artifact_paths.py"]),
    ("源码树零产物 G-64", [PY, "ai_tests/scripts/audit_repo_clean.py"]),
]


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def run(root, cmd):
    try:
        proc = subprocess.run([sys.executable if c == PY else c for c in cmd], cwd=root,
                              capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=600)
        last = (proc.stdout or "").strip().splitlines()[-1:] or [""]
        return proc.returncode, last[0][:160]
    except (OSError, subprocess.TimeoutExpired) as exc:
        return 127, str(exc)[:160]


def main():
    ap = argparse.ArgumentParser(description="治理周巡检（静态）")
    ap.add_argument("--no-write", action="store_true")
    args = ap.parse_args()

    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] %s" % exc)
        return 2

    rows = []
    for name, cmd in STEPS:
        code, tail = run(root, cmd)
        rows.append((name, code, tail))
        print("[%-4s] %s" % ("PASS" if code == 0 else "FAIL", name))

    # 产物与 GC 摘要
    gc_code, gc_tail = run(root, [PY, "scripts/artifact_gc.py"])
    rows.append(("产物 GC dry-run", gc_code, gc_tail))

    device = run(root, [PY, "ai_tests/scripts/adb360.py", "--version"])[0] == 0

    date = dt.date.today().strftime("%Y%m%d")
    lines = ["# 治理巡检（%s）" % dt.date.today().isoformat(), "",
             "- 模式：%s" % ("真机可用（可另跑 --stage device）" if device else "**静态降级**（无设备）"), "",
             "| 检查 | 结果 | 末行 |", "|---|---|---|"]
    for name, code, tail in rows:
        lines.append("| %s | %s | %s |" % (name, "PASS" if code == 0 else "FAIL(exit=%d)" % code,
                                           tail.replace("|", "｜")))
    fails = [r for r in rows if r[1] != 0]
    lines += ["", "## 结论", "",
              "失败 %d 项；失败项按门禁输出修复，或在候选池 `ai_tests/config/gate_candidates.json` 登记。" % len(fails), ""]

    if not args.no_write:
        out_dir = os.path.join(root, "output", "patrol", date)
        os.makedirs(out_dir, exist_ok=True)
        with open(os.path.join(out_dir, "summary.md"), "w", encoding="utf-8", newline="\n") as fh:
            fh.write("\n".join(lines))
        print("[OK] 已写 output/patrol/%s/summary.md" % date)
    return 0


if __name__ == "__main__":
    sys.exit(main())

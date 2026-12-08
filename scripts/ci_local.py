#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""本地 CI 等效 verify（ENG-04）——一条命令覆盖「文档 + 门禁 + 单测 + 可选组装」。

定位
    只是**编排器**：复用既有脚本，不重写门禁/单测逻辑；判定权威仍是 run_gates.py。
    用退出码回答「到底能不能说已通过」：0 全绿 / 1 有步骤失败 / 2 环境错误。

依据
    docs/specs/engineering-system-evolution-20261124/{spec,design,impl-eng-04}.md

用法
    python scripts/ci_local.py [--stage fast|full] [--dry-run]
                               [--json-out <path>] [--timeout-factor 1.0]

档位
    fast   docs_lint → gen_docs_index --check → run_gates --stage commit           （目标 ≤3min）
    full   fast → run_gates --stage ci（已含 G-08 全量单测，不重复跑）
                → 构建锁内 assembleAppDebug（产物非交付包；交付仍走 build-legado.bat）

退出码
    0 = 全绿 / 1 = 有步骤失败（含组装失败）/ 2 = 环境错误（解释器/脚本缺失、构建锁超时）
"""

import argparse
import datetime
import json
import os
import subprocess
import sys
import time

# 各步骤默认超时（秒）；--timeout-factor 统一放大（慢机用 2.0）
# docs_index：impl-eng-04 原定 60s，但本仓 docs 约 1370 份、全量索引实测 >60s ⇒ 上调 180s，避免慢机假超时。
TIMEOUTS = {
    "docs_lint": 120,
    "docs_index": 180,
    "gates_commit": 900,
    "gates_ci": 3000,
    "assemble": 1800,
}


def repo_root():
    try:
        out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"],
                                      stderr=subprocess.STDOUT)
    except (subprocess.CalledProcessError, FileNotFoundError) as exc:
        raise RuntimeError("无法定位 git 仓库: %s" % exc)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def resolve_py(root):
    """优先用仓库自带 venv（与门禁同解释器）；否则回退当前解释器。"""
    for rel in ("ai_tests/venv/Scripts/python.exe", "ai_tests/venv/bin/python"):
        p = os.path.join(root, rel)
        if os.path.isfile(p):
            return p
    return sys.executable


def git_state(root):
    """返回 (head_sha, dirty_count)。"""
    try:
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root,
                                       stderr=subprocess.DEVNULL).decode("utf-8", "replace").strip()
    except (subprocess.CalledProcessError, FileNotFoundError):
        head = "UNKNOWN"
    try:
        st = subprocess.check_output(["git", "status", "--porcelain"], cwd=root,
                                     stderr=subprocess.DEVNULL).decode("utf-8", "replace")
        dirty = len([x for x in st.splitlines() if x.strip()])
    except (subprocess.CalledProcessError, FileNotFoundError):
        dirty = 0
    return head, dirty


def gradlew(root):
    """平台正确的 gradlew 入口（Windows 用 gradlew.bat）。"""
    return "gradlew.bat" if os.name == "nt" else os.path.join(".", "gradlew")


def build_steps(root, py, stage):
    """返回 [(name, cmd, timeout_s)]；assemble 以特殊标记名 'assemble' 表示。"""
    steps = [
        ("docs_lint", [py, "ai_tests/scripts/docs_lint.py"], TIMEOUTS["docs_lint"]),
        ("docs_index", [py, "ai_tests/scripts/gen_docs_index.py", "--check"], TIMEOUTS["docs_index"]),
        ("gates_commit", [py, "ai_tests/scripts/run_gates.py", "--stage", "commit"], TIMEOUTS["gates_commit"]),
    ]
    if stage == "full":
        steps.append(("gates_ci", [py, "ai_tests/scripts/run_gates.py", "--stage", "ci"], TIMEOUTS["gates_ci"]))
        steps.append(("assemble", [gradlew(root), "assembleAppDebug"], TIMEOUTS["assemble"]))
    return steps


def run_step(name, cmd, timeout, root):
    t0 = time.time()
    try:
        proc = subprocess.run(cmd, cwd=root, capture_output=True, text=True,
                              encoding="utf-8", errors="replace", timeout=timeout)
        code = proc.returncode
        tail = (proc.stdout or proc.stderr or "").splitlines()[-20:]
    except subprocess.TimeoutExpired:
        code = 124
        tail = ["[TIMEOUT] 超过 %ds" % timeout]
    except (OSError, ValueError) as exc:
        code = 127
        tail = ["[ERROR] %s" % exc]
    return {
        "name": name, "cmd": cmd, "exit": code,
        "elapsed_s": round(time.time() - t0, 1), "tail": tail,
    }


def run_assemble(root, py, timeout):
    """full 的组装步骤：必须走构建锁；父进程已持有（LEGADO_BUILD_LOCK_TOKEN）则跳过 acquire/release。"""
    lock_script = os.path.join(root, "scripts", "build_lock.py")
    token_file = os.path.join(root, "output", "ci", "lock.token")
    env_held = os.environ.get("LEGADO_BUILD_LOCK_TOKEN", "")

    if not env_held:
        os.makedirs(os.path.dirname(token_file), exist_ok=True)
        acq = run_step("lock_acquire",
                       [py, lock_script, "acquire", "--scope", "build", "--owner", "ci_local",
                        "--wait", "600", "--token-file", token_file],
                       TIMEOUTS["assemble"], root)
        if acq["exit"] != 0:
            acq["name"] = "assemble"
            acq["exit"] = 2          # 构建锁被占用/等待超时 ⇒ 环境错误
            acq["tail"] = (acq.get("tail") or [])[-20:]
            return acq, 2
        token = ""
        try:
            with open(token_file, "r", encoding="utf-8") as fh:
                token = fh.read().strip()
        except OSError:
            token = ""
        record = run_step("assemble", [gradlew(root), "assembleAppDebug"], timeout, root)
        # 无论构建成败都释放锁（best-effort）
        try:
            run_step("lock_release", [py, lock_script, "release", "--token", token],
                     TIMEOUTS["assemble"], root)
        except Exception:  # noqa: BLE001 - 释放失败不掩盖构建结论
            pass
        return record, (0 if record["exit"] == 0 else 1)

    # 已持有锁：直接组装，不 acquire/release
    record = run_step("assemble", [gradlew(root), "assembleAppDebug"], timeout, root)
    return record, (0 if record["exit"] == 0 else 1)


def check_env(root, py):
    """启动即检查依赖，缺一 ⇒ 环境错误（exit 2）。返回缺失清单。"""
    missing = []
    if not os.path.isfile(py):
        missing.append(py)
    for rel in ("ai_tests/scripts/docs_lint.py", "ai_tests/scripts/gen_docs_index.py",
                "ai_tests/scripts/run_gates.py", "ai_tests/scripts/run_unit_tests.py"):
        if not os.path.isfile(os.path.join(root, rel)):
            missing.append(rel)
    return missing


def main():
    ap = argparse.ArgumentParser(description="本地 CI 等效 verify（ENG-04）")
    ap.add_argument("--stage", choices=["fast", "full"], default="fast")
    ap.add_argument("--dry-run", action="store_true", help="只打印将执行的命令与顺序，不执行")
    ap.add_argument("--json-out", default=None, help="证据落盘路径（默认 output/ci/<ts>.json）")
    ap.add_argument("--timeout-factor", type=float, default=1.0, help="所有超时按倍数放大（慢机用 2.0）")
    args = ap.parse_args()

    try:
        root = repo_root()
    except RuntimeError as exc:
        print("[FATAL] %s" % exc)
        return 2

    py = resolve_py(root)
    missing = check_env(root, py)
    if missing:
        print("[FATAL] 环境缺失（exit 2）：%s" % ", ".join(missing))
        return 2

    factor = max(0.1, float(args.timeout_factor or 1.0))
    steps = build_steps(root, py, args.stage)
    head, dirty_count = git_state(root)
    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")

    print("[ci_local] stage=%s  head=%s  dirty=%d  py=%s"
          % (args.stage, head[:8], dirty_count, os.path.relpath(py, root).replace("\\", "/")))
    if dirty_count > 0:
        print("[WARN] 工作区有 %d 项未提交改动：在脏树上跑绿≠可交付，请先确认归类。" % dirty_count)

    if args.dry_run:
        print("-" * 60)
        for idx, (name, cmd, _to) in enumerate(steps, start=1):
            print("  [%d/%d] %-12s %s" % (idx, len(steps), name, " ".join(cmd)))
        print("[dry-run] 未执行任何步骤，无副作用。")
        return 0

    started = time.time()
    started_at = datetime.datetime.now().astimezone().replace(microsecond=0).isoformat()
    records = []
    overall = 0

    for idx, (name, cmd, base_timeout) in enumerate(steps, start=1):
        timeout = int(base_timeout * factor)
        if name == "assemble":
            record, kind = run_assemble(root, py, timeout)
        else:
            record = run_step(name, cmd, timeout, root)
            kind = 0 if record["exit"] == 0 else 1
        records.append(record)
        status = "PASS" if record["exit"] == 0 else ("ENVERR" if kind == 2 else "FAIL")
        print("[%d/%d] %-12s %-7s %6.1fs" % (idx, len(steps), name, status, record["elapsed_s"]))
        if record["exit"] != 0:
            for line in (record.get("tail") or [])[-6:]:
                print("      | %s" % line)
            overall = 2 if kind == 2 else 1
            break

    total = round(time.time() - started, 1)
    result = "pass" if overall == 0 else ("env" if overall == 2 else "fail")

    json_out = args.json_out or os.path.join(root, "output", "ci", "%s.json" % stamp)
    payload = {
        "schema": "ci-local/v1",
        "startedAt": started_at,
        "stage": args.stage,
        "gitHead": head,
        "dirty": dirty_count > 0,
        "dirtyCount": dirty_count,
        "steps": records,
        "result": result,
        "totalElapsed_s": total,
    }
    try:
        os.makedirs(os.path.dirname(json_out) or ".", exist_ok=True)
        with open(json_out, "w", encoding="utf-8") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=2)
            fh.write("\n")
        rel_out = os.path.relpath(json_out, root).replace("\\", "/")
    except OSError:
        rel_out = json_out

    print("-" * 60)
    if overall == 0:
        print("[OK] 全绿 exit=0  用时 %.1fs  证据: %s" % (total, rel_out))
    else:
        tag = "环境错误" if overall == 2 else "失败"
        print("[%s] exit=%d  用时 %.1fs  证据: %s" % (tag, overall, total, rel_out))
    return overall


if __name__ == "__main__":
    sys.exit(main())

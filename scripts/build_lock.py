#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""构建串行锁（D12 / PC-01）。

同一时刻只允许一个构建/发布/冒烟任务（本地多窗口并行时保护 Gradle daemon、
transforms 缓存与 output/apk 产物）。

    build_lock.py acquire --scope build --owner build-legado.bat [--wait 1800] [--token-file <f>]
    build_lock.py status
    build_lock.py heartbeat --reason "<续期原因>" [--token <t>]
    build_lock.py release [--token <t>]

锁文件：$TEMP/legado_build_lock.json（可用 LEGADO_BUILD_LOCK_DIR 覆盖目录）。
    必须放在仓库目录之外：多个 git worktree（如 temp/verify-*）共享同一 GRADLE_USER_HOME 的
    daemon 池，锁若落在各自仓库内则互不可见，仍会并发抢内存（2026-12-06 实测）。
    {owner, scope, pid, pid_source, session, host, cwd, started_at, heartbeat, token, ref_count, cmd}

锁身份与 stale 口径（2026-12-03 滞留事故后修订）：
    - acquire 未显式 --pid 时自动锚定父进程 pid（build-legado.bat 即其 cmd.exe），
      并记录 session/host/cwd，status 可直接看出「谁持的锁」；
    - pid 不存在 ⇒ stale，立即可接管（不再等 180 分钟 TTL）；
    - pid 存活但 heartbeat 超过 30 分钟未更新 ⇒ BUSY-SUSPECT（告警，不抢占：
      正常出包 ≤30 分钟，超时应排查是否滞留）；
    - pid=0（无进程锚点）且超过 30 分钟无心跳 ⇒ stale，可接管；
    - 锁文件损坏/不可解析 ⇒ 视为 stale 并告警。

父子重入：父进程导出 LEGADO_BUILD_LOCK_TOKEN，子入口带同一 token 时直接放行并
ref_count+1；release 递减到 0 才删除锁文件（覆盖 publish→build-legado.bat 链）。

续期：打包受阻超过 30 分钟时，持锁方可 `heartbeat --reason "<原因>"` 续期，每次续期
重置 30 分钟窗口；**无原因不允许续期**，续期记录写入锁文件 `renewals` 供审计。

安全约束：不 kill 任何进程、不删除他人锁绕过、不提供 --force。
退出码：0=获取成功/空闲；1=被占用或等待超时；2=环境错误。
"""

import argparse
import datetime as dt
import json
import os
import socket
import subprocess
import sys
import time
import uuid

LOCK_DIR = os.environ.get("LEGADO_BUILD_LOCK_DIR") or os.environ.get("TEMP") or "/tmp"
LOCK_NAME = "legado_build_lock.json"
# 用户裁定（2026-12-03）：正常出包 ≤30 分钟；超过 30 分钟无心跳即视为可疑/滞留。
IDLE_WARN_MINUTES = 30
# 会话标识候选（按优先级取第一个非空值），用于定位持锁的 AI 窗口。
SESSION_ENV_KEYS = (
    "LEGADO_SESSION_ID", "TRAE_SESSION_ID", "TRAE_CHAT_SESSION_ID",
    "CLAUDE_SESSION_ID", "CODEX_THREAD_ID", "TERM_SESSION_ID",
)


def repo_root() -> str:
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def now_iso() -> str:
    return dt.datetime.now().isoformat(timespec="seconds")


def load(path: str):
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return json.load(fh)
    except FileNotFoundError:
        return None
    except (OSError, ValueError):
        return {"__corrupt__": True}


def save(path: str, data: dict) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def _win_process_table() -> dict:
    """读取当前进程表 {pid: (ppid, exe_name)}；非 Windows 或失败返回 {}。"""
    if os.name != "nt":
        return {}
    try:
        import ctypes
        from ctypes import wintypes
    except ImportError:
        return {}

    TH32CS_SNAPPROCESS = 0x00000002

    class PROCESSENTRY32W(ctypes.Structure):
        _fields_ = [
            ("dwSize", wintypes.DWORD),
            ("cntUsage", wintypes.DWORD),
            ("th32ProcessID", wintypes.DWORD),
            ("th32DefaultHeapID", ctypes.c_void_p),
            ("th32ModuleID", wintypes.DWORD),
            ("cntThreads", wintypes.DWORD),
            ("th32ParentProcessID", wintypes.DWORD),
            ("pcPriClassBase", ctypes.c_long),
            ("dwFlags", wintypes.DWORD),
            ("szExeFile", wintypes.WCHAR * 260),
        ]

    try:
        k32 = ctypes.WinDLL("kernel32", use_last_error=True)
        k32.CreateToolhelp32Snapshot.restype = wintypes.HANDLE
        k32.CreateToolhelp32Snapshot.argtypes = [wintypes.DWORD, wintypes.DWORD]
        k32.Process32FirstW.restype = wintypes.BOOL
        k32.Process32FirstW.argtypes = [wintypes.HANDLE, ctypes.POINTER(PROCESSENTRY32W)]
        k32.Process32NextW.restype = wintypes.BOOL
        k32.Process32NextW.argtypes = [wintypes.HANDLE, ctypes.POINTER(PROCESSENTRY32W)]
        snap = k32.CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)
        if snap in (0, wintypes.HANDLE(-1).value):
            return {}
        table = {}
        try:
            entry = PROCESSENTRY32W()
            entry.dwSize = ctypes.sizeof(PROCESSENTRY32W)
            ok = k32.Process32FirstW(snap, ctypes.byref(entry))
            while ok:
                table[int(entry.th32ProcessID)] = (int(entry.th32ParentProcessID), entry.szExeFile)
                ok = k32.Process32NextW(snap, ctypes.byref(entry))
        finally:
            k32.CloseHandle(snap)
        return table
    except (OSError, AttributeError, ValueError):
        return {}


# 视为「启动器/中间层」的进程名：venv 的 python.exe 实际是 PyLauncher（py.exe），
# 脚本结束即退出，不能作为持锁锚点，必须继续向上找真正的宿主（cmd.exe / powershell.exe 等）。
LAUNCHER_NAMES = ("python.exe", "pythonw.exe", "py.exe", "pyw.exe")


def anchor_process():
    """从当前进程向上跳过启动器链，锚定真正的宿主进程。

    返回 (pid, ancestry)，ancestry 形如 "python.exe:60504<-cmd.exe:60204"，供 status 排查。
    """
    table = _win_process_table()
    if not table:
        return 0, ""
    chain = []
    pid = os.getpid()
    for _ in range(8):
        node = table.get(pid)
        if not node:
            break
        ppid, _name = node
        parent = table.get(ppid)
        if ppid <= 0 or not parent:
            break
        chain.append("%s:%d" % (parent[1], ppid))
        pid = ppid
        if parent[1].lower() not in LAUNCHER_NAMES:
            return ppid, "<-".join(chain)
    return (pid if pid != os.getpid() else 0), "<-".join(chain)


def pid_alive(pid) -> bool:
    try:
        pid = int(pid)
    except (TypeError, ValueError):
        return False
    if pid <= 0:
        return False
    table = _win_process_table()
    if table:
        return pid in table
    # 非 Windows 或进程表读取失败时回退 tasklist
    try:
        proc = subprocess.run(
            ["tasklist", "/FI", "PID eq %d" % pid, "/NH"],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        return str(pid) in (proc.stdout or "")
    except OSError:
        return True


def describe(holder) -> str:
    if not holder:
        return "（空闲）"
    if holder.get("__corrupt__"):
        return "（锁文件损坏）"
    pid = int(holder.get("pid") or 0)
    if pid > 0:
        pid_desc = "%d(%s)" % (pid, "存活" if pid_alive(pid) else "已退出")
    else:
        pid_desc = "0(无锚点)"
    chain = ""
    if holder.get("ancestry"):
        chain = " chain=%s" % str(holder["ancestry"])[:100]
    return "owner=%s scope=%s pid=%s session=%s host=%s since=%s age=%.0fm idle=%.0fm%s" % (
        holder.get("owner"), holder.get("scope"), pid_desc,
        holder.get("session") or "-", holder.get("host") or "-",
        holder.get("started_at"), age_minutes(holder), idle_minutes(holder), chain)


def age_minutes(holder) -> float:
    """自 started_at 起的持锁时长（分钟）。"""
    if not holder or holder.get("__corrupt__"):
        return 0.0
    raw = holder.get("started_at") or ""
    try:
        started = dt.datetime.fromisoformat(raw)
    except ValueError:
        return 0.0
    return (dt.datetime.now() - started).total_seconds() / 60.0


def idle_minutes(holder) -> float:
    """自最近一次心跳起的空闲时长（分钟）；无心跳回退 started_at。"""
    if not holder or holder.get("__corrupt__"):
        return 0.0
    raw = holder.get("heartbeat") or holder.get("started_at") or ""
    try:
        last = dt.datetime.fromisoformat(raw)
    except ValueError:
        return 0.0
    return (dt.datetime.now() - last).total_seconds() / 60.0


def holder_state(holder) -> str:
    """返回 free / busy / suspect / stale，口径见模块 docstring。"""
    if not holder:
        return "free"
    if holder.get("__corrupt__"):
        return "stale"
    pid = int(holder.get("pid") or 0)
    if pid > 0 and not pid_alive(pid):
        return "stale"
    if idle_minutes(holder) > IDLE_WARN_MINUTES:
        # 有存活进程锚点时只告警不抢占（避免误杀长构建）；无锚点时按 30 分钟判滞留。
        return "suspect" if pid > 0 else "stale"
    return "busy"


def holder_stale(holder) -> bool:
    return holder_state(holder) == "stale"


def write_token_file(path, token) -> None:
    if not path:
        return
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(token)


def do_acquire(root, path, token, scope, owner, wait, pid, token_file):
    """获取构建锁（acquire 子命令与 run 子命令共用）。

    返回 (exit_code, token)：0 表示成功；token 为最终持锁 token（父子重入时沿用传入值）。
    """
    deadline = time.time() + max(0, wait)
    while True:
        holder = load(path)
        if holder and token and holder.get("token") == token and not holder_stale(holder):
            holder["ref_count"] = int(holder.get("ref_count", 1)) + 1
            save(path, holder)
            print("[OK] 父子重入放行：ref_count=%d" % holder["ref_count"])
            return 0, token
        if not holder or holder_stale(holder):
            if holder:
                print("[WARN] 接管 stale 锁：%s（age=%.0fmin）" % (describe(holder), age_minutes(holder)))
            break
        if time.time() >= deadline:
            print("[FAIL] 构建锁被占用且等待超时：%s" % describe(holder))
            return 1, ""
        time.sleep(10)

    new_token = token or uuid.uuid4().hex
    # 未显式指定 pid 时自动锚定宿主进程：跳过 venv 的 python launcher（脚本结束即退出），
    # 锚到 build-legado.bat 的 cmd.exe / ci_local.py / publish_release.py 宿主；
    # 宿主退出锁立即变 stale，不再依赖 30 分钟无心跳阈值。
    pid = int(pid or 0)
    ancestry = ""
    pid_source = "arg"
    if pid <= 0:
        pid, ancestry = anchor_process()
        pid_source = "ancestor"
        if pid <= 0:
            try:
                pid = int(os.getppid())
                pid_source = "parent"
            except OSError:
                pid = 0
                pid_source = "none"
    session = "-"
    for key in SESSION_ENV_KEYS:
        val = os.environ.get(key, "").strip()
        if val:
            session = val
            break
    save(path, {
        "owner": owner,
        "scope": scope,
        "pid": pid,
        "pid_source": pid_source,
        "ancestry": ancestry,
        "session": session,
        "host": socket.gethostname(),
        "cwd": os.getcwd(),
        "started_at": now_iso(),
        "heartbeat": now_iso(),
        "token": new_token,
        "ref_count": 1,
        "cmd": " ".join(sys.argv[1:]),
    })
    write_token_file(token_file, new_token)
    print("[OK] 已获取构建锁：owner=%s scope=%s" % (owner, scope))
    print(new_token)
    return 0, new_token


def main() -> int:
    ap = argparse.ArgumentParser(description="构建串行锁（D12 / PC-01）")
    sub = ap.add_subparsers(dest="cmd", required=True)

    p_acq = sub.add_parser("acquire")
    p_acq.add_argument("--scope", default="build", choices=["build", "publish", "smoke"])
    p_acq.add_argument("--owner", default="unknown")
    p_acq.add_argument("--wait", type=int, default=1800)
    p_acq.add_argument("--token", default="")
    p_acq.add_argument("--token-file", default="")
    p_acq.add_argument("--pid", type=int, default=0, help="可选：持有者 pid；0=自动锚定父进程（推荐）")

    p_run = sub.add_parser("run", help="取锁 → 执行命令 → 释放（门禁三命令统一入口）")
    p_run.add_argument("--scope", default="build", choices=["build", "publish", "smoke"])
    p_run.add_argument("--owner", default="build_lock.run")
    p_run.add_argument("--wait", type=int, default=1800)
    p_run.add_argument("argv", nargs=argparse.REMAINDER,
                       help="要执行的命令，如：run -- gradlew.bat :app:compileAppDebugKotlin")

    p_hb = sub.add_parser("heartbeat")
    p_hb.add_argument("--token", default="")
    p_hb.add_argument("--reason", default="", help="必填：续期原因（打包受阻时说明为什么需要超过 30 分钟）")

    sub.add_parser("status")

    p_rel = sub.add_parser("release")
    p_rel.add_argument("--token", default="")

    args = ap.parse_args()
    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] 无法定位仓库: %s" % exc)
        return 2

    path = os.path.join(LOCK_DIR, LOCK_NAME)
    env_token = os.environ.get("LEGADO_BUILD_LOCK_TOKEN", "")

    if args.cmd == "heartbeat":
        holder = load(path)
        token = args.token or env_token
        if not holder or (token and holder.get("token") != token):
            print("[FAIL] 无锁或 token 不匹配，无法续期")
            return 1
        if holder_state(holder) == "stale":
            print("[FAIL] 锁已判 stale（持有进程已退出或超 %d 分钟无心跳），不能续期；请重新 acquire"
                  % IDLE_WARN_MINUTES)
            return 1
        reason = (args.reason or "").strip()
        if not reason:
            print("[FAIL] 续期必须写明原因：heartbeat --reason \"<为什么需要超过 30 分钟>\"")
            return 1
        reason = reason[:200]
        now = now_iso()
        renewals = holder.get("renewals") or []
        renewals.append({"at": now, "reason": reason, "pid": int(holder.get("pid") or 0)})
        holder["renewals"] = renewals[-20:]
        holder["heartbeat"] = now
        holder["last_renew_reason"] = reason
        save(path, holder)
        print("[OK] 构建锁已续期（累计 %d 次，本次原因：%s）" % (len(renewals), reason))
        return 0

    if args.cmd == "status":
        holder = load(path)
        state = holder_state(holder)
        if state == "free":
            print("[OK] 构建锁空闲")
            return 0
        if holder.get("__corrupt__"):
            print("[STALE] 锁文件损坏：%s（下一次 acquire 自动清理）" % path)
            return 0
        label = {"busy": "BUSY", "suspect": "BUSY-SUSPECT", "stale": "STALE"}[state]
        print("[%s] %s" % (label, describe(holder)))
        if holder.get("last_renew_reason"):
            print("  最近续期：%s（原因：%s）"
                  % (holder.get("heartbeat"), holder["last_renew_reason"]))
        if state == "suspect":
            print("  原因：持有进程仍存活，但已 %.0f 分钟无心跳（阈值 %d 分钟），疑似滞留。"
                  % (idle_minutes(holder), IDLE_WARN_MINUTES))
            print("  处置：①打包受阻时由持锁窗口 heartbeat --reason \"<续期原因>\" 续期（每次延长 %d 分钟）；"
                  "②正常结束则 release --token <t>；③确认窗口已停止后可自行释放；④禁止手删锁文件或 kill 他人进程。"
                  % IDLE_WARN_MINUTES)
        elif state == "stale":
            print("  说明：无存活进程锚点或已超 %d 分钟无心跳，下一次 acquire 会自动接管。"
                  % IDLE_WARN_MINUTES)
        return 0 if state in ("free", "stale") else 1

    if args.cmd == "release":
        holder = load(path)
        if not holder:
            print("[OK] 无锁可释放")
            return 0
        token = args.token or env_token
        if holder.get("__corrupt__"):
            os.remove(path)
            print("[WARN] 锁文件损坏，已清理")
            return 0
        if token and holder.get("token") != token:
            print("[FAIL] token 不匹配，拒绝释放（holder: %s）" % describe(holder))
            return 1
        ref = int(holder.get("ref_count", 1)) - 1
        if ref > 0:
            holder["ref_count"] = ref
            save(path, holder)
            print("[OK] 重入计数递减：ref_count=%d" % ref)
            return 0
        os.remove(path)
        print("[OK] 构建锁已释放（%s）" % describe(holder))
        return 0

    if args.cmd == "run":
        argv = list(args.argv)
        if argv and argv[0] == "--":
            argv = argv[1:]
        if not argv:
            print("[FAIL] run 需要命令：build_lock.py run -- gradlew.bat :app:compileAppDebugKotlin")
            return 2
        code, tok = do_acquire(root, path, env_token, args.scope, args.owner, args.wait, 0, "")
        if code != 0:
            return code
        os.environ["LEGADO_BUILD_LOCK_TOKEN"] = tok
        # .bat/.cmd 需经 cmd /c 才能被 CreateProcess 直接拉起
        if argv[0].lower().endswith((".bat", ".cmd")):
            argv = ["cmd", "/c"] + argv
        try:
            return subprocess.call(argv)
        finally:
            # 无论命令成功/失败/异常都释放本次持有的锁，避免滞留
            holder = load(path)
            if holder and not holder.get("__corrupt__") and holder.get("token") == tok:
                ref = int(holder.get("ref_count", 1)) - 1
                if ref > 0:
                    holder["ref_count"] = ref
                    save(path, holder)
                else:
                    os.remove(path)
                print("[OK] 构建锁已释放（run 结束）")

    # acquire
    code, _token = do_acquire(
        root, path, args.token or env_token, args.scope, args.owner, args.wait,
        args.pid, args.token_file)
    return code


if __name__ == "__main__":
    sys.exit(main())

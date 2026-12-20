#!/usr/bin/env python3
"""私仓发版 → 公仓复用（不重复打包）。

前置：已执行 scripts/publish_gitee_release.py，产出 output/private-release-{version}.json。

做的事：
    1. 校验本地 APK 的 sha256 与私仓发版清单一致（确保「同一份产物」）
    2. 先推送公仓源码快照（scripts/publish_public_snapshot.py），再调用 publish_release.py
       --skip-build --skip-tag 只做校验 + GitHub Release（不重新构建）——GitHub Release 在
       已更新的 public master（快照提交）上自动创建 tag，避免把含私有资产的全量提交当 tag
       推公仓触发 pre-push 门禁拦截；非 dry-run 自动追加 `--confirm-stage build` 与当日
       L2 冒烟证据（output/delivery/smoke-test.json），供定时任务/无人值守非交互执行
    3. 成功后创建本地 tag（仅本地回滚/区间推断锚点，不再推 origin）

用法：
    python scripts/promote_to_github.py --version 3.26.111121 --dry-run
    python scripts/promote_to_github.py --version 3.26.111121
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PY = sys.executable


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def find_local(version: str) -> list[Path]:
    cfg = json.loads((ROOT / "scripts" / "publish_config.json").read_text(encoding="utf-8"))
    out = []
    for _v, d in (cfg.get("apk_dirs") or {}).items():
        base = ROOT / d
        if base.is_dir():
            out.extend(p for p in base.glob("*.apk") if version in p.name)
    return sorted(out)


def build_expected_hashes(manifest: dict) -> dict[str, str]:
    """把私仓清单映射为本地文件名→sha256。

    发布到私仓的 asset `name` 可能与本地文件名不同（如测试包本地带 `_arm64`、上传名带 `_debug`），
    因此同时登记 `name` 与 `local` 的 basename，确保手机测试/正式双包都参与 sha256 校验。
    """
    expected: dict[str, str] = {}
    for a in manifest.get("assets", []):
        sha = a.get("sha256")
        if not sha:
            continue
        name = a.get("name")
        if name:
            expected[str(name)] = sha
        local = a.get("local")
        if local:
            expected[Path(str(local)).name] = sha
    return expected


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True)
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--skip-snapshot", action="store_true", help="不推公仓源码快照")
    args = ap.parse_args()

    manifest_path = ROOT / "output" / f"private-release-{args.version}.json"
    if not manifest_path.exists():
        print(f"[FAIL] 缺少私仓发版清单：{manifest_path}（先跑 publish_gitee_release.py）")
        return 1
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    expected = build_expected_hashes(manifest)
    local = find_local(args.version)
    if not local:
        print(f"[FAIL] 本地无 {args.version} 的 APK")
        return 1

    mismatch = []
    for p in local:
        want = expected.get(p.name)
        if want is None:
            print(f"[WARN] 私仓清单无此产物，跳过校验：{p.name}")
            continue
        got = sha256(p)
        status = "OK" if got == want else "MISMATCH"
        print(f"[{status}] {p.name} sha256={got[:16]}…")
        if got != want:
            mismatch.append(p.name)

    if mismatch:
        print("[FAIL] 本地 APK 与私仓发版产物不一致，禁止复用（请重新打包或重新发私仓）")
        return 1

    env = os.environ.copy()
    env["ALLOW_PUSH"] = "1"

    # 1) 先推送公仓源码快照：让 public master 先指向过滤后的快照提交（tag 才能在快照提交上创建）
    if not args.skip_snapshot:
        snap = [PY, str(ROOT / "scripts" / "publish_public_snapshot.py")]
        if not args.dry_run:
            snap.append("--push")
        print(f"[run] {' '.join(snap)}")
        rc = subprocess.call(snap, cwd=ROOT, env=env)
        if rc != 0:
            print("[FAIL] 公仓源码快照推送失败")
            return rc

    # 2) 复用私仓同一 APK 发 GitHub Release（跳过本地 tag 推送，避免全量提交 tag 被公仓 pre-push 拦）
    cmd = [PY, str(ROOT / "scripts" / "publish_release.py"),
           "--version", args.version, "--skip-build", "--platform", "github", "--skip-tag"]
    if args.dry_run:
        cmd.append("--dry-run")
    else:
        # 无人值守/定时任务：代答 build 确认 + 传当日 L2 冒烟证据；否则 stage1 confirm 与
        # check_l2_evidence 会读 stdin（EOF 默认 N）直接中止发布
        cmd += ["--confirm-stage", "build"]
        l2_evidence = ROOT / "output" / "delivery" / "smoke-test.json"
        if l2_evidence.is_file():
            cmd += ["--l2-evidence", str(l2_evidence)]
        else:
            print(f"[WARN] 缺少 L2 冒烟证据 {l2_evidence}，publish_release 会因 L2 未确认而中止")
    print(f"[run] {' '.join(cmd)}")
    rc = subprocess.call(cmd, cwd=ROOT, env=env, stdin=subprocess.DEVNULL)
    if rc != 0:
        print("[FAIL] 公仓发布失败")
        return rc

    # 3) 成功后创建本地 tag（仅本地锚点；公仓 tag 由 GitHub Release 在快照提交上创建）
    if not args.dry_run:
        tag_proc = subprocess.run(["git", "tag", args.version], cwd=str(ROOT),
                                  capture_output=True, text=True)
        if tag_proc.returncode == 0:
            print(f"[OK] 本地 tag {args.version} 已创建（不推公仓）")
        elif "already exists" in (tag_proc.stderr or ""):
            print(f"[INFO] 本地 tag {args.version} 已存在，复用")
        else:
            print(f"[WARN] 创建本地 tag {args.version} 失败: {(tag_proc.stderr or '').strip()}")

    print(f"[OK] {args.version} 已由私仓复用至公仓（未重复打包）")
    return 0


if __name__ == "__main__":
    sys.exit(main())

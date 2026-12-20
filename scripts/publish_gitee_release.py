#!/usr/bin/env python3
"""Gitee 私仓发版（tag + Release + APK 上传）。

流程定位（2026-11-12 用户裁定，dual-remote-sync v2）：
    私仓先行发版 → 用户审核验证 → scripts/promote_to_github.py 复用同一 APK 推公仓。

用法：
    python scripts/publish_gitee_release.py --version 3.26.111121 --dry-run
    python scripts/publish_gitee_release.py --version 3.26.111121
    python scripts/publish_gitee_release.py --version 3.26.111121 --no-upload   # 只建 Release

依赖：publish_config.json 的 gitee 段（owner/repo/token/api_base），该文件不入库。
"""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import mimetypes
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "scripts" / "publish_config.json"


def load_cfg() -> dict:
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))
    g = cfg.get("gitee") or {}
    for k in ("owner", "repo", "token"):
        if not g.get(k):
            raise SystemExit(f"[FAIL] publish_config.json 缺少 gitee.{k}")
    return cfg


def api(url: str, token: str, method: str = "GET", payload: dict | None = None):
    data = None
    headers = {"Content-Type": "application/json;charset=UTF-8"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    sep = "&" if "?" in url else "?"
    req = urllib.request.Request(f"{url}{sep}access_token={urllib.parse.quote(token)}",
                                 data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            body = r.read().decode("utf-8", "ignore")
            return json.loads(body) if body.strip() else {}
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "ignore")[:400]
        raise SystemExit(f"[FAIL] HTTP {e.code} {url} -> {detail}")


def upload_name(pkg_type: str, version: str) -> str:
    """上传到 Release 的文件名（必须与 AppReleaseInfo 解析规则一致）。

    规则（AppReleaseInfo.parseVersionName / resolveAppVariant）：
    - 版本号 = 文件名去掉 .apk 后「最后一个 _ 之后」的段 → 版本号必须放最后
    - 测试包必须含 "debug" 子串 → 判为 BETA_RELEASE；否则会被误判 OFFICIAL 污染正式渠道
    - ABI 后缀（_arm64/_x86_64）不得出现在文件名中
    - TV 变体（2026-12-08 四包发版）：tv_test → legado_miss_tv_debug_{v}.apk，
      tv_release → legado_miss_tv_{v}.apk；键名与 publish_config.apk_dirs 一致
    """
    if pkg_type == "test":
        return f"legado_miss_app_debug_{version}.apk"
    if pkg_type == "tv_test":
        return f"legado_miss_tv_debug_{version}.apk"
    if pkg_type == "tv_release":
        return f"legado_miss_tv_{version}.apk"
    return f"legado_miss_app_{version}.apk"


def upload_asset(url: str, token: str, file: Path, filename: str | None = None):
    name = filename or file.name
    boundary = "----legado" + hashlib.md5(name.encode()).hexdigest()
    head = (f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="{name}"\r\n'
            f"Content-Type: {mimetypes.guess_type(file.name)[0] or 'application/octet-stream'}\r\n\r\n").encode()
    tail = f"\r\n--{boundary}--\r\n".encode()
    body = head + file.read_bytes() + tail
    sep = "&" if "?" in url else "?"
    req = urllib.request.Request(f"{url}{sep}access_token={urllib.parse.quote(token)}",
                                 data=body, method="POST",
                                 headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    try:
        with urllib.request.urlopen(req, timeout=600) as r:
            return json.loads(r.read().decode("utf-8", "ignore") or "{}")
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "ignore")[:400]
        raise SystemExit(f"[FAIL] 上传失败 {file.name}: HTTP {e.code} -> {detail}")


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def find_apks(cfg: dict, version: str) -> list[tuple[str, Path]]:
    """返回 [(pkg_type, apk)]，pkg_type 取 apk_dirs 的键（test / release）。"""
    out = []
    for variant, d in (cfg.get("apk_dirs") or {}).items():
        base = ROOT / d
        if not base.is_dir():
            continue
        for p in base.glob("*.apk"):
            if version in p.name:
                out.append((variant, p))
    return sorted(out, key=lambda x: x[0])


def build_body(notes: str, plan: list[tuple[str, str]]) -> str:
    """归一化发版正文：剥离手写「安装说明」，改为按实际上传名自动生成。

    根因（2026-11-12）：手写安装说明容易与实际上传名漂移（曾写 _arm64.apk，
    而实际上传名为 legado_miss_app_debug_{v}.apk），导致发版页展示错误文件名。
    """
    idx = notes.find("### 安装说明")
    head = notes[:idx].rstrip() if idx > 0 else notes.rstrip()
    lines = [head, "", "### 安装说明", ""]
    for pkg_type, name in plan:
        if pkg_type == "test":
            lines.append(f"- 测试包：`{name}`（applicationId 带 `.debug`，可与正式包共存）")
        elif pkg_type == "tv_test":
            lines.append(f"- TV 测试包：`{name}`（applicationId 带 `.tv.debug`，需 Android TV / 遥控器）")
        elif pkg_type == "tv_release":
            lines.append(f"- TV 正式包：`{name}`（applicationId 带 `.tv`，含 armeabi-v7a，适配 MiTV4 等旧机型）")
        else:
            lines.append(f"- 正式包：`{name}`")
    return "\n".join(lines) + "\n"


def _load_publish_release():
    """加载 publish_release.py（同目录），复用其「按区间清洗 updateLog」能力。

    为何复用：公仓发版已有成熟的区间截取/去日期/分节合并/去重逻辑，
    gitee 私仓发版不再各自维护一份，避免口径漂移。
    """
    path = ROOT / "scripts" / "publish_release.py"
    spec = importlib.util.spec_from_file_location("publish_release_shared", path)
    mod = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(mod)
    return mod


def extract_notes_since(content: str, version: str, from_version: str) -> str:
    """按「上次发版 → 当前版本」区间清洗 updateLog，返回无日期分节的发版正文。"""
    pr = _load_publish_release()
    body, _stats = pr.clean_release_notes(content, version, from_version)
    return body


def auto_notes_from_log(version: str, since_version: str | None) -> tuple[str, str]:
    """自动生成发版说明。

    区间起点优先用显式 --since-version；否则按本地 git tag 推断「小于当前版本的最大者」。
    无可用 tag 时 fail-fast，提示显式传 --since-version。
    """
    pr = _load_publish_release()
    prev = since_version or pr.infer_prev_version(version)
    if not prev:
        raise SystemExit("[FAIL] 无法推断上次发版版本（本地无可用 git tag），请传 --since-version <版本>")
    log_path = ROOT / "app" / "src" / "main" / "assets" / "updateLog.md"
    content = log_path.read_text(encoding="utf-8")
    return extract_notes_since(content, version, prev), prev


def self_test() -> None:
    """上传命名规则断言：必须与 AppReleaseInfo 的解析/变体判定一致。"""
    test_name = upload_name("test", "3.26.111121")
    rel_name = upload_name("release", "3.26.111121")
    assert test_name == "legado_miss_app_debug_3.26.111121.apk", test_name
    assert rel_name == "legado_miss_app_3.26.111121.apk", rel_name
    # parseVersionName 取最后一个 "_" 之后 → 版本号必须位于末尾
    assert test_name.endswith("_3.26.111121.apk") and rel_name.endswith("_3.26.111121.apk")
    # 测试包必须含 debug（判 BETA_RELEASE），正式包不得含
    assert "debug" in test_name and "debug" not in rel_name
    # 禁止 ABI 后缀混入（否则 parseVersionName 会解析成 arm64）
    assert "_arm64" not in test_name and "_arm64" not in rel_name
    # 发版正文的安装说明必须使用实际上传名，剥离手写漂移内容
    body = build_body(
        "正文\n\n### 安装说明\n\n- 测试包：`legado_miss_app_3.26.111121_arm64.apk`",
        [("release", rel_name), ("test", test_name)],
    )
    assert "### 安装说明" in body
    assert "_arm64.apk" not in body, body
    assert test_name in body and rel_name in body, body
    # TV 四包命名（2026-12-08）：版本号最后、tv 测试包含 debug、ABI 后缀不得混入
    tv_test_name = upload_name("tv_test", "3.26.111121")
    tv_rel_name = upload_name("tv_release", "3.26.111121")
    assert tv_test_name == "legado_miss_tv_debug_3.26.111121.apk", tv_test_name
    assert tv_rel_name == "legado_miss_tv_3.26.111121.apk", tv_rel_name
    assert "debug" in tv_test_name and "debug" not in tv_rel_name
    assert "_arm64" not in tv_test_name and "_arm64" not in tv_rel_name
    tv_body = build_body("正文", [("tv_release", tv_rel_name), ("tv_test", tv_test_name)])
    assert "TV 测试包" in tv_body and "TV 正式包" in tv_body, tv_body
    print("[PASS] self-test（17 条断言）")

def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version")
    ap.add_argument("--notes-file", default=str(ROOT / "output" / "release-notes"))
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--no-upload", action="store_true")
    ap.add_argument("--since-version", default=None,
                    help="上次发版版本（默认按本地 git tag 推断「小于当前版本的最大者」）")
    ap.add_argument("--force-log-notes", action="store_true",
                    help="忽略已有 output/release-notes/<版本>.md，强制从 updateLog 生成")
    ap.add_argument("--self-test", action="store_true", help="只跑上传命名规则断言")
    args = ap.parse_args()

    if args.self_test:
        self_test()
        return 0
    if not args.version:
        ap.error("--version 必需（除非 --self-test）")

    cfg = load_cfg()
    g = cfg["gitee"]
    owner, repo, token = g["owner"], g["repo"], g["token"]
    api_base = g.get("api_base", "https://gitee.com/api/v5").rstrip("/")
    target = g.get("target_commitish", "master")

    apks = find_apks(cfg, args.version)
    if not apks:
        raise SystemExit(f"[FAIL] 未找到版本 {args.version} 的 APK（先跑 build-legado.bat）")

    notes_path = Path(args.notes_file) / f"{args.version}.md"
    if notes_path.exists() and not args.force_log_notes:
        raw_notes = notes_path.read_text(encoding="utf-8")
        print(f"[INFO] 使用已有发版说明 {notes_path.name}")
    else:
        raw_notes, prev = auto_notes_from_log(args.version, args.since_version)
        notes_path.parent.mkdir(parents=True, exist_ok=True)
        notes_path.write_text(raw_notes, encoding="utf-8")
        print(f"[INFO] 已从 updateLog 生成发版说明（{prev} → {args.version}）-> {notes_path}")
    plan = [(pkg_type, upload_name(pkg_type, args.version)) for pkg_type, _ in apks]
    body = build_body(raw_notes, plan)
    tag = f"v{args.version}"

    print(f"[INFO] 私仓 {owner}/{repo} tag={tag} target={target}")
    for pkg_type, p in apks:
        target_name = upload_name(pkg_type, args.version)
        print(f"       APK [{pkg_type}] {p.name} -> {target_name}  "
              f"{p.stat().st_size / 1024 / 1024:.2f} MB  sha256={sha256(p)[:16]}…")
    if args.dry_run:
        print("[OK] 预演完成（未调用 API）")
        return 0

    release = api(f"{api_base}/repos/{owner}/{repo}/releases", token, "POST", {
        "tag_name": tag,
        "name": f"Legado {args.version}",
        "body": body[:60000],
        "target_commitish": target,
        "prerelease": False,
    })
    rid = release.get("id")
    print(f"[OK] 已创建 Gitee Release id={rid} tag={tag}")

    if args.no_upload:
        print("[OK] 跳过附件上传")
        return 0

    assets = []
    for pkg_type, p in apks:
        target_name = upload_name(pkg_type, args.version)
        res = upload_asset(f"{api_base}/repos/{owner}/{repo}/releases/{rid}/attach_files",
                           token, p, target_name)
        print(f"[OK] 已上传 {p.name} -> {target_name} -> {res.get('browser_download_url', '')}")
        assets.append({"name": target_name, "local": p.name,
                       "sha256": sha256(p), "size": p.stat().st_size})

    manifest = {
        "version": args.version,
        "tag": tag,
        "repo": f"{owner}/{repo}",
        "assets": assets,
    }
    out = ROOT / "output" / f"private-release-{args.version}.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[OK] 发版清单：{out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

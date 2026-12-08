#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""存量归位器（AD-04）：把散落在根/`.trae`/`temp` 的中间产物一次性归位。

原则（AD-23）：**只移动，不删除**；每个条目写 manifest（路径/大小/sha256/恢复命令）。
- 草稿类 → `temp/legacy-YYYYMMDD/`（随 temp 可整删）
- 备份类 / 敏感类 → `.trash/YYYYMMDD/`（7 天回收窗口）
- 空目录 / 误创建文件 → 移入 `.trash/YYYYMMDD/empty|quarantine/`（仍可恢复）

用法：
    python scripts/legacy_sweep.py                  # dry-run（默认）
    python scripts/legacy_sweep.py --apply          # 执行
    python scripts/legacy_sweep.py --check-refs     # 检查是否还有旧路径引用
    python scripts/legacy_sweep.py --audit          # temp 子目录是否都已分类
退出码：0 = 完成/无问题；1 = 有未分类或有旧引用；2 = 环境错误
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

# 根目录一次性抓取残留（含敏感页面数据）
ROOT_SITE_GLOBS = ("_site*.html", "_site*.txt")
# 直接进回收站隔离区（敏感导出物 / 系统误创建文件）
QUARANTINE = ("trae_token_export4", "nul", "desktop.ini")
# 备份目录 → 回收站
BACKUP_DIRS = ("bak", "bak-main72060820")
# 空目录（移动到回收站，不删除）
EMPTY_DIRS = ("logs", ".screenshots", "__pycache__")
# 可复用脚本 → 工具目录
TOOL_SCRIPTS = ("ppcat2legado转换器.py",)
TOOL_SCRIPT_DIR = "tools/converters"
# `.trae` 内部存量垃圾目录 → (类别, 目标子路径模板)
TRAE_JUNK_DIRS = {
    ".hook-state": None,  # 运行态，保留不动
    "__pycache__": ("draft", "temp-legacy-trae/__pycache__"),
    "bak": ("draft", "temp-legacy-trae/bak"),
    "documents": ("draft", "temp-legacy-trae/documents"),
    "output": ("draft", "temp-legacy-trae/output"),
    "tmp": ("sensitive", "trash-legacy-trae/tmp"),
}
# 其他工程目录内的草稿残留（相对仓库根 → 归位子目录）
EXTRA_DRAFT_DIRS = {
    "ai_tests/temp": "ai-tests-temp",
}
# temp 根扩展名归类
EXT_GROUPS = {
    "img": (".png", ".jpg", ".jpeg", ".webp", ".gif"),
    "xml": (".xml",),
    "db": (".db", ".sqlite", ".sqlite3"),
    "scripts": (".py", ".ps1", ".sh", ".bat"),
    "data": (".txt", ".json", ".csv", ".epub", ".zip"),
}


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def sha256(path):
    h = hashlib.sha256()
    try:
        with open(path, "rb") as fh:
            for chunk in iter(lambda: fh.read(1 << 20), b""):
                h.update(chunk)
        return h.hexdigest()
    except OSError:
        return ""


def size_of(path):
    if os.path.isfile(path):
        try:
            return os.path.getsize(path)
        except OSError:
            return 0
    total = 0
    for dirpath, _dirs, files in os.walk(path):
        for fn in files:
            try:
                total += os.path.getsize(os.path.join(dirpath, fn))
            except OSError:
                pass
    return total


def plan_entry(root, src_rel, dst_rel, category, is_dir):
    src = os.path.join(root, src_rel)
    return {
        "src": src_rel.replace("\\", "/"),
        "dst": dst_rel.replace("\\", "/"),
        "category": category,
        "is_dir": bool(is_dir),
        "size": size_of(src),
        "sha256": "" if is_dir else sha256(src),
        "restore": 'Move-Item -LiteralPath "%s" -Destination "%s"' % (
            os.path.join(root, dst_rel), os.path.join(root, src_rel)),
    }


def collect(root, date):
    legacy = "temp/legacy-%s" % date
    trash = ".trash/%s" % date
    items = []

    for pattern in ROOT_SITE_GLOBS:
        for full in sorted(glob.glob(os.path.join(root, pattern))):
            if os.path.isfile(full):
                name = os.path.basename(full)
                items.append(plan_entry(root, name, "%s/site-dumps/%s" % (legacy, name), "draft", False))

    for name in QUARANTINE:
        # 用 scandir 的真实条目判断：Windows 上 os.path.exists("nul") 恒为 True（设备名）
        present = {e.name.lower() for e in os.scandir(root)}
        if name.lower() in present:
            items.append(plan_entry(root, name, "%s/quarantine/%s" % (trash, name),
                                    "sensitive" if "token" in name else "junk", False))

    for name in BACKUP_DIRS:
        if os.path.isdir(os.path.join(root, name)):
            items.append(plan_entry(root, name, "%s/legacy-backup/%s" % (trash, name), "backup", True))

    for name in TOOL_SCRIPTS:
        if os.path.isfile(os.path.join(root, name)):
            items.append(plan_entry(root, name, "%s/%s" % (TOOL_SCRIPT_DIR, "ppcat2legado.py"), "tool", False))

    trae = os.path.join(root, ".trae")
    if os.path.isdir(trae):
        for name in sorted(os.listdir(trae)):
            if name.startswith("tmp_") and os.path.isfile(os.path.join(trae, name)):
                items.append(plan_entry(root, ".trae/" + name, "%s/trae-tmp/%s" % (legacy, name), "draft", False))
            if name in TRAE_JUNK_DIRS and os.path.isdir(os.path.join(trae, name)):
                rule = TRAE_JUNK_DIRS[name]
                if rule is None:
                    continue
                kind, sub = rule
                if kind == "sensitive":
                    dst = "%s/legacy-trae/tmp" % trash
                else:
                    dst = "%s/documents-%s" % (legacy, name) if name == "documents" else "%s/trae-junk/%s" % (legacy, name)
                items.append(plan_entry(root, ".trae/" + name, dst, kind, True))

    for rel, sub in EXTRA_DRAFT_DIRS.items():
        if os.path.isdir(os.path.join(root, rel)):
            items.append(plan_entry(root, rel, "%s/%s" % (legacy, sub), "draft", True))

    temp = os.path.join(root, "temp")
    if os.path.isdir(temp):
        for name in sorted(os.listdir(temp)):
            full = os.path.join(temp, name)
            if name == "README.md" or name.startswith("legacy-"):
                continue
            if os.path.isfile(full):
                ext = os.path.splitext(name)[1].lower()
                group = "data"
                for key, exts in EXT_GROUPS.items():
                    if ext in exts:
                        group = key
                        break
                items.append(plan_entry(root, "temp/" + name, "%s/%s/%s" % (legacy, group, name), "draft", False))

    for name in EMPTY_DIRS:
        full = os.path.join(root, name)
        if os.path.isdir(full):
            items.append(plan_entry(root, name, "%s/empty/%s" % (trash, name), "empty", True))

    return items


def move_item(root, item):
    src = os.path.join(root, item["src"])
    dst = os.path.join(root, item["dst"])
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    if os.name == "nt" and os.path.basename(src).lower() == "nul":
        # Windows 保留设备名：os.path.abspath("...\\nul") 会得到 "\\.\nul"，
        # 因此不能用 abspath；直接对绝对根拼接 \\?\ 前缀，并改名为 nul.bin
        dst_bin = dst + ".bin"
        os.makedirs(os.path.dirname(dst_bin), exist_ok=True)
        os.rename("\\\\?\\" + os.path.normpath(src), "\\\\?\\" + os.path.normpath(dst_bin))
        item["dst"] = os.path.relpath(dst_bin, root).replace("\\", "/")
        item["renamed"] = "nul -> nul.bin（Windows 保留设备名）"
        return
    shutil.move(src, dst)


def rebuild_manifest(root, date):
    """按磁盘现状重建 manifest（顶层条目 + 文件数 + 聚合大小，避免逐文件膨胀）。"""
    bases = [
        ("temp/legacy-%s" % date, "draft"),
        (".trash/%s/quarantine" % date, "sensitive"),
        (".trash/%s/legacy-backup" % date, "backup"),
        (".trash/%s/legacy-trae" % date, "sensitive"),
        (".trash/%s/empty" % date, "empty"),
        (".trash/%s/purge-draft" % date, "draft"),
    ]
    items = []
    for rel_base, category in bases:
        base = os.path.join(root, rel_base)
        if not os.path.isdir(base):
            continue
        for name in sorted(os.listdir(base)):
            full = os.path.join(base, name)
            files = 0
            if os.path.isdir(full):
                for _dp, _ds, fs in os.walk(full):
                    files += len(fs)
            else:
                files = 1
            items.append({
                "dst": "%s/%s" % (rel_base, name),
                "category": category,
                "is_dir": os.path.isdir(full),
                "files": files,
                "size": size_of(full),
                "sha256": "" if os.path.isdir(full) else sha256(full),
            })
    return items


def write_manifest(root, date, items, applied, failed=None):
    out_dir = os.path.join(root, "output", "governance-baseline")
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, "legacy-sweep-%s.json" % date)
    data = {
        "generated": dt.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "mode": "apply" if applied else "dry-run",
        "count": len(items),
        "total_bytes": sum(i["size"] for i in items),
        "entries": items,
        "failed": failed or [],
        "note": "草稿类随 temp 可整删；备份/敏感类 7 天后由 .trash 回收。恢复命令见 entries[].restore。",
    }
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    return path


def check_refs(root):
    """已跟踪文件里是否还有旧路径引用（排除冻结归档与本 spec）。"""
    proc = subprocess.run(["git", "grep", "-n", "temp/forks-comparison"], cwd=root,
                          capture_output=True, text=True, check=False)
    lines = []
    for line in proc.stdout.splitlines():
        if "docs/specs/archive/" in line or "repo-topology-governance" in line:
            continue
        lines.append(line)
    print("=" * 78)
    print("旧路径引用检查（temp/forks-comparison）")
    print("=" * 78)
    if lines:
        for line in lines[:20]:
            print("[FAIL] %s" % line)
        print("  处置：改为 research/forks-comparison")
        return 1
    print("[OK] 无残留引用")
    return 0


def audit_temp(root):
    readme = os.path.join(root, "temp", "README.md")
    text = ""
    if os.path.isfile(readme):
        text = open(readme, "r", encoding="utf-8", errors="replace").read()
    temp = os.path.join(root, "temp")
    unclassified = []
    if os.path.isdir(temp):
        for name in sorted(os.listdir(temp)):
            if name.startswith("legacy-") or name == "README.md":
                continue
            if os.path.isdir(os.path.join(temp, name)) and name not in text:
                unclassified.append(name)
    print("=" * 78)
    print("temp 子目录分类审计")
    print("=" * 78)
    if unclassified:
        for name in unclassified:
            print("[FAIL] temp/%s 未在 temp/README.md 分类清单中" % name)
        print("  处置：提升 research/、保留草稿、或迁 .temp/ 后更新 temp/README.md")
        return 1
    print("[OK] temp 子目录均已分类")
    return 0


def main():
    ap = argparse.ArgumentParser(description="存量归位（AD-04）")
    ap.add_argument("--apply", action="store_true", help="执行移动（默认 dry-run）")
    ap.add_argument("--check-refs", action="store_true", help="只检查旧路径引用")
    ap.add_argument("--audit", action="store_true", help="只审计 temp 子目录分类")
    ap.add_argument("--rebuild-manifest", action="store_true", help="按磁盘现状重建 manifest（保留审计链）")
    args = ap.parse_args()

    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] 无法定位仓库: %s" % exc)
        return 2

    if args.check_refs:
        return check_refs(root)
    if args.audit:
        return audit_temp(root)
    if args.rebuild_manifest:
        date = dt.date.today().strftime("%Y%m%d")
        items = rebuild_manifest(root, date)
        path = write_manifest(root, date, items, applied=True)
        print("[OK] 已按磁盘重建 manifest：%d 条 -> %s" % (
            len(items), os.path.relpath(path, root).replace("\\", "/")))
        return 0

    date = dt.date.today().strftime("%Y%m%d")
    items = collect(root, date)
    print("=" * 78)
    print("存量归位 ｜ 模式=%s ｜ 条目 %d ｜ 合计 %.1f MB" % (
        "APPLY" if args.apply else "DRY-RUN", len(items), sum(i["size"] for i in items) / (1024 * 1024)))
    print("=" * 78)
    for item in items[:200]:
        print("  %-46s -> %-40s [%s]" % (item["src"], item["dst"], item["category"]))

    if not args.apply:
        print("[DRY-RUN] 未移动；加 --apply 执行")
        return 0

    if not items:
        print("[OK] 无待归位条目")
        return 0

    ok, failed = [], []
    for item in items:
        try:
            move_item(root, item)
            ok.append(item)
        except OSError as exc:
            failed.append((item, str(exc)))

    manifest = write_manifest(root, date, ok, applied=True,
                              failed=[{"src": i["src"], "error": e} for i, e in failed])
    print("[OK] 已移动 %d 项；失败 %d 项" % (len(ok), len(failed)))
    print("manifest: %s" % os.path.relpath(manifest, root).replace("\\", "/"))
    for item, err in failed:
        print("[FAIL] %s : %s" % (item["src"], err))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())

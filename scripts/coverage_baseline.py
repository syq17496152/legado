#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""覆盖率基线（AD-09 / tasks 5.4-5.5）。

口径：只统计 `service.kernel` / `model` / `help` 三层（由 app/build.gradle 的 kover filters 限定）。
输入：kover XML（`app/build/reports/kover/reportAppDebug.xml`，由 `:app:koverXmlReportAppDebug` 生成）。
产出：`coverage-baseline.json`（首次 `--update`）；`--check` 对比当前报告与基线。

用法：
    python scripts/coverage_baseline.py --update
    python scripts/coverage_baseline.py --check        # 无报告 ⇒ SKIP(0)；低于基线阈值 ⇒ exit 1
退出码：0 = 达标/跳过；1 = 覆盖率下降；2 = 环境错误
"""

import argparse
import datetime as dt
import json
import os
import subprocess
import sys
import xml.etree.ElementTree as ET

XML_CANDIDATES = (
    "app/build/reports/kover/reportAppDebug.xml",
    "app/build/reports/kover/reportDebug.xml",
)
BASELINE = "coverage-baseline.json"
PACKAGES = ("io.legado.app.service.kernel", "io.legado.app.model", "io.legado.app.help")
TOLERANCE_PP = 0.5


def repo_root():
    out = subprocess.check_output(["git", "rev-parse", "--show-toplevel"], stderr=subprocess.STDOUT)
    return out.decode("utf-8", "replace").strip().replace("\\", "/")


def find_xml(root):
    for rel in XML_CANDIDATES:
        path = os.path.join(root, rel)
        if os.path.isfile(path):
            return path
    return None


def parse(xml_path):
    tree = ET.parse(xml_path)
    report = tree.getroot()
    per_pkg = {}
    for pkg in report.findall("package"):
        # kover 的 package name 用斜杠（io/legado/app/help/readaloud）⇒ 归一为点号再匹配
        name = (pkg.get("name", "") or "").replace("/", ".")
        if not any(name == p or name.startswith(p + ".") for p in PACKAGES):
            continue
        for counter in pkg.findall("counter"):
            if counter.get("type") != "LINE":
                continue
            covered = int(counter.get("covered", 0))
            missed = int(counter.get("missed", 0))
            key = next(p for p in PACKAGES if name == p or name.startswith(p + "."))
            cur = per_pkg.setdefault(key, {"covered": 0, "missed": 0})
            cur["covered"] += covered
            cur["missed"] += missed
    total_c = sum(v["covered"] for v in per_pkg.values())
    total_m = sum(v["missed"] for v in per_pkg.values())
    rate = (total_c / (total_c + total_m) * 100) if (total_c + total_m) else 0.0
    return {"packages": per_pkg, "total": {"covered": total_c, "missed": total_m, "rate": round(rate, 2)}}


def main():
    ap = argparse.ArgumentParser(description="覆盖率基线（AD-09）")
    ap.add_argument("--update", action="store_true")
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()

    try:
        root = repo_root()
    except Exception as exc:  # noqa: BLE001
        print("[FATAL] %s" % exc)
        return 2

    xml_path = find_xml(root)
    baseline_path = os.path.join(root, BASELINE)

    if args.update:
        if not xml_path:
            print("[FAIL] 未找到 kover XML；先运行 :app:koverXmlReportAppDebug")
            return 2
        data = parse(xml_path)
        data["date"] = dt.date.today().isoformat()
        data["source"] = os.path.relpath(xml_path, root).replace("\\", "/")
        with open(baseline_path, "w", encoding="utf-8", newline="\n") as fh:
            json.dump(data, fh, ensure_ascii=False, indent=2)
            fh.write("\n")
        print("[OK] 基线已写入 %s：line %.2f%%（covered %d / missed %d）"
              % (BASELINE, data["total"]["rate"], data["total"]["covered"], data["total"]["missed"]))
        return 0

    if args.check:
        if not os.path.isfile(baseline_path):
            print("[SKIP] 无 %s（首次请 --update）" % BASELINE)
            return 0
        if not xml_path:
            print("[SKIP] 无 kover 报告（未跑覆盖率任务）⇒ 不阻断；月度请执行 --update")
            return 0
        with open(baseline_path, "r", encoding="utf-8") as fh:
            baseline = json.load(fh)
        cur = parse(xml_path)
        base_rate = float(baseline.get("total", {}).get("rate", 0))
        cur_rate = float(cur["total"]["rate"])
        print("基线 %.2f%% ｜ 当前 %.2f%% ｜ 容差 %.1fpp" % (base_rate, cur_rate, TOLERANCE_PP))
        if cur_rate + 1e-9 < base_rate - TOLERANCE_PP:
            print("[FAIL] 覆盖率较基线下降超过 %.1fpp" % TOLERANCE_PP)
            return 1
        print("[OK] 覆盖率未低于基线")
        return 0

    print("[INFO] 用 --update 或 --check")
    return 0


if __name__ == "__main__":
    sys.exit(main())

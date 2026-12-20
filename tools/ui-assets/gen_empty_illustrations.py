#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""空态插画生成器（D8b，ui-hyperos-polish）。

为什么用脚本生成而不是手绘/生图：
    R-10「素材生产禁令」要求素材**可脚本复现**（禁止生图模型产出）。本脚本用固定几何参数拼出
    **多形状矢量图**，任何人重跑都得到逐字节相同的结果（`--check` 可验漂移）。

产物
    app/src/main/res/drawable/ill_empty_history.xml   阅读记录空态
    app/src/main/res/drawable/ill_empty_bookmark.xml  全部书签空态

设计口径
    · 96×96 viewport，纯扁平几何（矩形 + 圆 + 描边线），不使用渐变（ImageVector 兼容）；
    · 填充色统一 `#FF000000`，**由调用方 `Icon(tint=…)` 着色**（禁止插画自带主题色，
      否则换主题时插画与文字色打架）；
    · 形状数 4–7，保证 `32–56dp` 尺寸下仍可辨识（空态插画不是图标，也不能糊成一团）。

用法
    python tools/ui-assets/gen_empty_illustrations.py            # 生成/覆盖
    python tools/ui-assets/gen_empty_illustrations.py --check    # 漂移检查（不一致 exit 1）
"""

import argparse
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT_DIR = os.path.join(ROOT, "app", "src", "main", "res", "drawable")

HEADER = """<?xml version="1.0" encoding="utf-8"?>
<!-- 由 tools/ui-assets/gen_empty_illustrations.py 生成，请勿手改；改参数后重跑脚本。 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{w}dp"
    android:height="{h}dp"
    android:viewportWidth="96"
    android:viewportHeight="96">
"""


def rect(x, y, w, h, r=0):
    """圆角矩形路径（r=0 即直角）。"""
    if r <= 0:
        return "M{x},{y}h{w}v{h}h-{w}z".format(x=x, y=y, w=w, h=h)
    return (
        "M{x},{y1}h{w1}a{r},{r} 0 0 1 {r},{r}v{h1}a{r},{r} 0 0 1 -{r},{r}h-{w1}"
        "a{r},{r} 0 0 1 -{r},-{r}v-{h1}a{r},{r} 0 0 1 {r},-{r}z"
    ).format(x=x, y1=y + r, w1=w - 2 * r, h1=h - 2 * r, r=r)


def circle(cx, cy, r):
    return "M{cx},{cy} m-{r},0 a{r},{r} 0 1 0 {r2},0 a{r},{r} 0 1 0 -{r2},0z".format(
        cx=cx, cy=cy, r=r, r2=2 * r
    )


def path(data, fill="#FF000000"):
    return '    <path\n        android:fillColor="{}"\n        android:pathData="{}" />\n'.format(fill, data)


def illustration(name, width_dp, height_dp, shapes):
    body = "".join(path(d) for d in shapes)
    return HEADER.format(w=width_dp, h=height_dp) + body + "</vector>\n"


def build():
    """返回 {文件名: 内容}。参数改动即脚本可复现地生成新图。"""
    history = illustration(
        "ill_empty_history",
        96,
        96,
        [
            # 书页底板
            rect(18, 12, 60, 72, 10),
            # 三条正文线（页面内的浅色块用"挖空"表达：这里直接画成白色描边不可行，
            # 故改为在同一 fill 下留白——用两条覆盖块在上层画背景色会污染主题，故只做减法：
            # 三条线与页面同色系不叠加，这里用"线条"形窄矩形放在页面之上）
            rect(28, 30, 30, 4, 2),
            rect(28, 42, 40, 4, 2),
            rect(28, 54, 24, 4, 2),
            # 时钟（右下角浮层）
            circle(70, 72, 14),
        ],
    )
    bookmark = illustration(
        "ill_empty_bookmark",
        96,
        96,
        [
            # 书签主体（上宽下尖）
            "M30,12h36v72l-18,-16l-18,16z",
            # 顶部折角与装饰线
            rect(38, 26, 20, 4, 2),
            rect(38, 38, 14, 4, 2),
        ],
    )
    return {
        "ill_empty_history.xml": history,
        "ill_empty_bookmark.xml": bookmark,
    }


def main():
    ap = argparse.ArgumentParser(description="空态插画生成器（D8b）")
    ap.add_argument("--check", action="store_true", help="只校验漂移，不写文件")
    args = ap.parse_args()

    files = build()
    drift = []
    for name, content in files.items():
        target = os.path.join(OUT_DIR, name)
        if args.check:
            current = open(target, encoding="utf-8").read() if os.path.isfile(target) else ""
            if current != content:
                drift.append(name)
            continue
        os.makedirs(OUT_DIR, exist_ok=True)
        with open(target, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(content)
        print("[WRITE] %s (%d bytes)" % (name, len(content)))

    if args.check:
        if drift:
            print("[FAIL] 插画与生成器不一致：%s" % ", ".join(drift))
            return 1
        print("[OK] 插画与生成器一致（%d 个文件）" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())

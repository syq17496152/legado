#!/usr/bin/env python3
"""生成「暗夜紫」主题内置底图（folder-glass-page-transparency-20261209）。

素材合规（R-10）：本脚本可重复复现同款底图，禁止生图模型。
参数取自入库版本 `app/src/main/assets/theme_bg/dark_purple_bg.png` 的采样：
- 对角渐变：左上珊瑚 (255,94,98) → 右下靛蓝 (90,88,227)
- 圆块：橙 (236,157,51) @ (270,480)、青 (47,166,237) @ (810,1440)、珊瑚补角 @ 右下
- 高斯模糊 36px，画布 1080×1920

用法：
    python tools/theme-bg/generate_dark_purple_bg.py
    python tools/theme-bg/generate_dark_purple_bg.py --out app/src/main/assets/theme_bg/dark_purple_bg.png
"""
from __future__ import annotations

import argparse
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

W, H = 1080, 1920

# 渐变采样点（小图放大，避免逐像素百万级循环）
GRAD_W, GRAD_H = 64, 114
C_TOP_LEFT = (255, 94, 98)
C_BOTTOM_RIGHT = (90, 88, 227)


def build_gradient() -> Image.Image:
    small = Image.new("RGB", (GRAD_W, GRAD_H))
    px = small.load()
    for y in range(GRAD_H):
        for x in range(GRAD_W):
            t = (x / (GRAD_W - 1)) * 0.45 + (y / (GRAD_H - 1)) * 0.55
            px[x, y] = (
                round(C_TOP_LEFT[0] + (C_BOTTOM_RIGHT[0] - C_TOP_LEFT[0]) * t),
                round(C_TOP_LEFT[1] + (C_BOTTOM_RIGHT[1] - C_TOP_LEFT[1]) * t),
                round(C_TOP_LEFT[2] + (C_BOTTOM_RIGHT[2] - C_TOP_LEFT[2]) * t),
            )
    return small.resize((W, H), Image.BICUBIC)


def build() -> Image.Image:
    base = build_gradient().convert("RGBA")
    dots = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    draw = ImageDraw.Draw(dots)
    draw.ellipse((60, 220, 560, 720), fill=(236, 157, 51, 210))
    draw.ellipse((600, 1180, 1080, 1700), fill=(47, 166, 237, 200))
    draw.ellipse((760, 1480, 1280, 2000), fill=(255, 94, 98, 190))
    merged = Image.alpha_composite(base, dots).convert("RGB")
    return merged.filter(ImageFilter.GaussianBlur(36))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--out",
        default="output/theme_bg_preview.png",
        help="输出路径（默认 preview；入库请显式指定 assets/theme_bg/dark_purple_bg.png）",
    )
    args = parser.parse_args()
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    build().save(out, "PNG", optimize=True)
    print(f"generated: {out} ({out.stat().st_size} bytes)")


if __name__ == "__main__":
    main()

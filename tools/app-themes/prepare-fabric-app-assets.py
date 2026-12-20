#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""prepare-fabric-app-assets.py — 用用户新提供的完整素材制作软件主题底图。

为什么改：旧方案从聊天截图抠小区域再拼接，接缝和材质都不稳定。新素材本身
就是 1152×2048 的完整竖版毛绒+缝线，直接等比缩放为 1080×1920 即可，
不裁切、不拼接、不镜像，也不移除图片原有的 AIGC 标识。

边界：不调用生图模型；day/green 仅等比缩放与轻度锐化，night 仅做亮度
细节重映射。输出可直接作为阅读器底图，同时供软件界面主题 ZIP 引用。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/prepare-fabric-app-assets.py --mode day --out output/app-themes/fabric-assets-day
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/prepare-fabric-app-assets.py --mode night --out output/app-themes/fabric-assets-night
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/prepare-fabric-app-assets.py --mode green --out output/app-themes/fabric-assets-green
"""
import argparse
import hashlib
from pathlib import Path

from PIL import Image, ImageEnhance, ImageOps, ImageStat

ROOT = Path(__file__).resolve().parents[2]
SOURCES = {
    "day": ROOT / ".temp" / "截图_20261209_104619_542.png",
    "night": ROOT / ".temp" / "截图_20261209_104619_542.png",
    "green": ROOT / ".temp" / "截图_20261209_104639_292.png",
}
W, H = 1080, 1920


def tonal_version(image, base=(51, 45, 38), spread=28, detail=1.8):
    """夜间保留原图绒毛与缝线的明暗关系，仅映射到深暖色。"""
    gray = ImageOps.grayscale(image)
    mean = ImageStat.Stat(gray).mean[0]
    centered = gray.point(
        lambda value: max(0, min(255, round(128 + (value - mean) * detail)))
    )
    low = tuple(max(0, channel - spread) for channel in base)
    high = tuple(min(255, channel + spread) for channel in base)
    return ImageOps.colorize(centered, low, high, mid=base, midpoint=128).convert("RGB")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=tuple(SOURCES), required=True)
    parser.add_argument("--source", type=Path, help="可覆盖默认素材路径")
    parser.add_argument("--out", type=Path, required=True, help="输出目录（放 background.png）")
    args = parser.parse_args()
    source = (args.source or SOURCES[args.mode]).resolve()
    if not source.is_file():
        raise SystemExit("素材不存在：%s" % source)
    args.out.mkdir(parents=True, exist_ok=True)

    with Image.open(source) as opened:
        image = opened.convert("RGB")
        if image.size != (1152, 2048):
            raise SystemExit("素材尺寸应为 1152×2048，实测 %s" % (image.size,))
        # 源图与目标均为 9:16，宽高使用同一缩放比例 0.9375。
        image = image.resize((W, H), Image.Resampling.LANCZOS)
        if args.mode == "night":
            image = tonal_version(image)
        else:
            image = ImageEnhance.Sharpness(image).enhance(1.05)

    out = args.out / "background.png"
    image.save(out, format="PNG", optimize=True)
    print("  mode=%s sourceSha256=%s" % (args.mode, hashlib.sha256(source.read_bytes()).hexdigest()))
    print("  outputSha256=%s" % hashlib.sha256(out.read_bytes()).hexdigest())
    print("  background.png %.1f KB (%dx%d)" % (out.stat().st_size / 1024, W, H))
    print("[PASS] 完整缝线毛绒底图就绪 → %s" % out)


if __name__ == "__main__":
    main()

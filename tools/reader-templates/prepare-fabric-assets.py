#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""prepare-fabric-assets.py — 从用户参考图提取「绒绒布艺」真实材质。

为什么改：初版用程序噪声模拟毛绒，材质观感不成立。本版只使用参考图中
经目视复核的纯净区域；裁切、镜像延拓和日夜间调色全部由 Pillow 重放，
不调用生图模型，不生成原图不存在的人物、文字或图案。

边界：原图不复制进主题包；仅入库无文字、无 UI、无头像、无水印的材质区域。
所有输出只做等比操作或原尺寸镜像，不做非等比拉伸。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/reader-templates/prepare-fabric-assets.py
    ai_tests\\venv\\Scripts\\python.exe tools/reader-templates/prepare-fabric-assets.py --source <参考图路径>
"""
import argparse
import hashlib
import json
from pathlib import Path

from PIL import Image, ImageEnhance, ImageOps, ImageStat

HERE = Path(__file__).resolve().parent
OUT = HERE / "fabric" / "assets"
DEFAULT_SOURCE = Path(
    r"E:\Users\shiyq\Documents\Tencent Files\442365450\nt_qq\nt_data\Pic\2026-12\Thumb"
    r"\7f36451609ca6e5ad4bd55f1de7d1ce6_720.jpg"
)

# 原图 960×1920；以下三块均经候选拼图与实际裁切双重目视复核。
CROPS = {
    "felt": (220, 1160, 732, 1672),       # 512×512 奶白短毛绒，无侧缝/UI
    "canvas": (225, 1773, 665, 1847),     # 440×74 棉麻经纬，无按钮/文字
    "green": (530, 1018, 760, 1038),      # 230×20 绿色短毛绒，无文字/emoji
}
LICENSE = "用户提供并授权用于本主题；非官方、不代表原作者；公开分发需另行确认原图授权"


def mirror_tile(image):
    """四象限镜像延拓：不缩放原像素，同时让四边可连续平铺。"""
    image = image.convert("RGB")
    w, h = image.size
    out = Image.new("RGB", (w * 2, h * 2))
    out.paste(image, (0, 0))
    out.paste(image.transpose(Image.Transpose.FLIP_LEFT_RIGHT), (w, 0))
    out.paste(image.transpose(Image.Transpose.FLIP_TOP_BOTTOM), (0, h))
    out.paste(image.transpose(Image.Transpose.ROTATE_180), (w, h))
    return out


def day_version(image):
    """日间仅轻度锐化，保留原图真实绒向、光照与色彩。"""
    return ImageEnhance.Sharpness(image).enhance(1.12)


def tonal_version(image, base, spread, detail):
    """以原图明暗细节重映射三态色调；保留纤维，不叠程序噪声。"""
    gray = ImageOps.grayscale(image)
    mean = ImageStat.Stat(gray).mean[0]
    centered = gray.point(
        lambda value: max(0, min(255, round(128 + (value - mean) * detail)))
    )
    low = tuple(max(0, channel - spread) for channel in base)
    high = tuple(min(255, channel + spread) for channel in base)
    return ImageOps.colorize(
        centered, low, high, mid=base, midpoint=128
    ).convert("RGB")


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, default=DEFAULT_SOURCE, help="用户提供的原始参考图")
    args = parser.parse_args()
    source = args.source.resolve()
    if not source.is_file():
        raise SystemExit("参考图不存在：%s" % source)
    OUT.mkdir(parents=True, exist_ok=True)

    with Image.open(source) as opened:
        image = opened.convert("RGB")
        if image.size != (960, 1920):
            raise SystemExit("参考图尺寸应为 960×1920，实测 %s；请重新核对裁切坐标" % (image.size,))
        materials = {key: mirror_tile(image.crop(box)) for key, box in CROPS.items()}

    variants = [
        ("felt", day_version(materials["felt"]), "日间奶白短毛绒"),
        ("canvas", day_version(materials["canvas"]), "日间米杏棉麻"),
        ("green", day_version(materials["green"]), "日间嫩草绿毛绒"),
        ("felt_night", tonal_version(materials["felt"], (43, 38, 32), 24, 1.8), "夜间短毛绒"),
        ("canvas_night", tonal_version(materials["canvas"], (35, 30, 25), 18, 1.6), "夜间棉麻"),
        ("green_night", tonal_version(materials["green"], (83, 103, 59), 22, 1.2), "夜间绿毛绒"),
        ("felt_eink", tonal_version(materials["felt"], (244, 244, 242), 10, 0.6), "水墨屏短毛绒"),
        ("canvas_eink", tonal_version(materials["canvas"], (228, 228, 225), 16, 0.8), "水墨屏棉麻"),
    ]

    source_sha = sha256(source)
    items = []
    for key, material, purpose in variants:
        path = OUT / (key + ".png")
        material.save(path, format="PNG", optimize=True)
        crop_key = key.split("_")[0]
        operations = ["crop", "mirror-2x2", "no-resampling"]
        if key.endswith("_night") or key.endswith("_eink"):
            operations.append("luminance-recolor")
        else:
            operations.append("sharpness-1.12")
        raw = path.read_bytes()
        items.append({
            "key": key,
            "file": path.name,
            "sourcePath": str(source),
            "sourceSha256": source_sha,
            "crop": list(CROPS[crop_key]),
            "sourceSize": [
                CROPS[crop_key][2] - CROPS[crop_key][0],
                CROPS[crop_key][3] - CROPS[crop_key][1],
            ],
            "storedSize": list(material.size),
            "resampled": False,
            "operations": operations,
            "purpose": purpose,
            "sha256": hashlib.sha256(raw).hexdigest(),
            "bytes": len(raw),
            "license": LICENSE,
        })
        print("  %-14s %7.1f KB  %s" % (key, len(raw) / 1024, items[-1]["sha256"][:16]))

    manifest = {
        "theme": "fabric-warm",
        "root": "tools/reader-templates/fabric/assets",
        "script": "tools/reader-templates/prepare-fabric-assets.py",
        "source": {
            "path": str(source),
            "sha256": source_sha,
            "size": [960, 1920],
            "authorization": LICENSE,
        },
        "note": "仅使用参考图纯净材质区域；裁切、镜像延拓、三态调色均可重放；未调用生图模型。",
        "items": items,
    }
    (OUT / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print("[PASS] 8 张真实材质图片就绪 → %s" % OUT)


if __name__ == "__main__":
    main()

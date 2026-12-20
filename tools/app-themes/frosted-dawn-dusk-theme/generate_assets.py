#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成「磨砂玻璃晨昏套件」素材（可脚本重放，禁生图模型）。

来源（本仓既有自研底图，R41 从原入库 zip 原样提取登记）：
    source/morning_background.jpg  → 晨雨磨砂玻璃 主背景
    source/night_background.jpg    → 夜雨磨砂玻璃 主背景

派生（Pillow，等比缩放/裁切，禁非等比拉伸）：
    assets/day/background.jpg            主背景（逐字节复制源底图）
    assets/day/book_info_background.jpg  详情页背景（放大 1.18 中心裁切 + 深色压层 + 竖向渐变）
    assets/day/panel_background.jpg      卡片/面板壁纸（放大 1.06 + 高斯模糊 10 + 浅色压层）
    assets/night/* 同构（夜间压暗）

并写 assets/manifest.json 记录 SHA-256 供构建期校验可重放性。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/frosted-dawn-dusk-theme/generate_assets.py
"""
from __future__ import annotations

import hashlib
import json
import shutil
from pathlib import Path

from PIL import Image, ImageFilter

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SOURCE = HERE / "source"
OUT = HERE / "assets"


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


# R43.1：磨砂底图源 1080×1440（3:4）在 16:9/20:9 屏 CENTER_CROP 仅显示约 75%/60% 宽度；
# 统一延展到 1080×2400（9:20），上下镜像 + 高斯模糊融合（雾面观感下无缝），整宽保留。
TARGET_W, TARGET_H = 1080, 2400
EXTEND_BLUR = 24.0


def extend_to_tall(art: Image.Image, target_w: int, target_h: int, blur_radius: float) -> Image.Image:
    w, h = art.size
    if h >= target_h:
        top = (h - target_h) // 2
        return art.crop((0, top, w, top + target_h))
    top_pad = (target_h - h) // 2
    bottom_pad = target_h - h - top_pad
    canvas = Image.new("RGB", (target_w, target_h))
    canvas.paste(art, (0, top_pad))

    def _ext_strip(strip: Image.Image) -> Image.Image:
        mirrored = strip.transpose(Image.FLIP_TOP_BOTTOM)
        soft = mirrored.filter(ImageFilter.GaussianBlur(blur_radius))
        sh = strip.height
        mask = Image.new("L", (1, sh))
        px = mask.load()
        for yy in range(sh):
            t = 1.0 - yy / max(1, sh - 1)
            px[0, yy] = int(round((t * t) * 255))
        mask = mask.resize(strip.size)
        return Image.composite(soft, mirrored, mask)

    if top_pad > 0:
        canvas.paste(_ext_strip(art.crop((0, 0, w, top_pad))), (0, 0))
    if bottom_pad > 0:
        canvas.paste(_ext_strip(art.crop((0, h - bottom_pad, w, h))), (0, top_pad + h))
    return canvas


def cover_crop(img: Image.Image, scale: float) -> Image.Image:
    """等比放大后中心裁切回原尺寸（禁止非等比拉伸）。"""
    if scale <= 1.0:
        return img
    w, h = img.size
    zoom = img.resize((int(w * scale), int(h * scale)), Image.LANCZOS)
    left = (zoom.width - w) // 2
    top = (zoom.height - h) // 2
    return zoom.crop((left, top, left + w, top + h))


def overlay(img: Image.Image, color: tuple[int, int, int], alpha: float) -> Image.Image:
    layer = Image.new("RGB", img.size, color)
    return Image.blend(img.convert("RGB"), layer, max(0.0, min(1.0, alpha)))


def vertical_gradient(img: Image.Image, color: tuple[int, int, int], top_alpha: float, bottom_alpha: float) -> Image.Image:
    w, h = img.size
    mask = Image.new("L", (1, h))
    px = mask.load()
    for y in range(h):
        t = y / max(1, h - 1)
        px[0, y] = int(round((top_alpha + (bottom_alpha - top_alpha) * t) * 255))
    mask = mask.resize((w, h))
    layer = Image.new("RGB", img.size, color)
    return Image.composite(layer, img.convert("RGB"), mask)


def build() -> None:
    sources = {
        "day": SOURCE / "morning_background.jpg",
        "night": SOURCE / "night_background.jpg",
    }
    for mode, src in sources.items():
        if not src.is_file():
            raise SystemExit(f"源底图不存在: {src}")

    manifest: dict[str, dict] = {}
    shared = Image.open(sources["day"]).convert("RGB")
    base_size = shared.size

    def _resize_width(img: Image.Image, target_w: int) -> Image.Image:
        h = int(round(img.height * target_w / img.width))
        return img.resize((target_w, h), Image.LANCZOS)

    day_base = extend_to_tall(_resize_width(shared, TARGET_W), TARGET_W, TARGET_H, EXTEND_BLUR)
    night_src = Image.open(sources["night"]).convert("RGB")
    if night_src.size != base_size:
        night_src = night_src.resize(base_size, Image.LANCZOS)
    night_base = extend_to_tall(_resize_width(night_src, TARGET_W), TARGET_W, TARGET_H, EXTEND_BLUR)

    # 详情页：沉浸式 hero 标题固定白字 ⇒ 日/夜详情图都压到中深色，保证白字可读
    day_book = overlay(cover_crop(day_base, 1.18), (10, 16, 12), 0.42)
    day_book = vertical_gradient(day_book, (6, 10, 8), 0.24, 0.56)
    day_panel = cover_crop(day_base, 1.06).filter(ImageFilter.GaussianBlur(10))
    day_panel = overlay(day_panel, (255, 255, 255), 0.46)

    night_book = overlay(cover_crop(night_base, 1.18), (8, 12, 10), 0.56)
    night_book = vertical_gradient(night_book, (4, 6, 5), 0.34, 0.58)
    night_panel = cover_crop(night_base, 1.06).filter(ImageFilter.GaussianBlur(10))
    night_panel = overlay(night_panel, (8, 12, 10), 0.60)

    for mode, images, src, bg in (
        ("day", {
            "background.jpg": day_base,
            "book_info_background.jpg": day_book,
            "panel_background.jpg": day_panel,
        }, sources["day"], day_base),
        ("night", {
            "background.jpg": night_base,
            "book_info_background.jpg": night_book,
            "panel_background.jpg": night_panel,
        }, sources["night"], night_base),
    ):
        mode_dir = OUT / mode
        mode_dir.mkdir(parents=True, exist_ok=True)
        for name, image in images.items():
            target = mode_dir / name
            if name == "background.jpg":
                if image.size != (TARGET_W, TARGET_H):
                    raise SystemExit(f"[FAIL] 磨砂底图尺寸异常 {mode}: {image.size}")
                image.save(target, "JPEG", quality=90, optimize=True)
            else:
                image.save(target, "JPEG", quality=86, optimize=True)
            manifest[f"{mode}/{name}"] = {
                "sha256": sha256(target),
                "size": target.stat().st_size,
                "source": str(src.relative_to(ROOT)).replace("\\", "/"),
                "derived": mode,
                "canvas": list(image.size),
            }

    (OUT / "manifest.json").write_text(
        json.dumps({"base": "tools/app-themes/frosted-dawn-dusk-theme/source", "version": 3,
                    "canvasRule": "1080x1440 -> 1080x2400 镜像模糊融合延展（R43.1）",
                    "files": manifest},
                   ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"[OK] 磨砂套件素材生成完成: {OUT}")


if __name__ == "__main__":
    build()

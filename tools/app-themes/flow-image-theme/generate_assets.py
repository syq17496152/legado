#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成「流光幻境」专属图主题包素材（可脚本重放，禁生图模型）。

底图唯一来源：`app/src/main/assets/theme_bg/dark_purple_bg.png`（用户认可的渐变底图）。
以该图为唯一底图，派生：
- `assets/{day,night}/background.png`     主背景（与底图逐字节一致，满足「必须是这个图」）
- `assets/{day,night}/book_info_background.png` 详情页背景（同图放大裁切 + 明暗压层，保证文字可读）
- `assets/{day,night}/panel_background.png`      界面卡片壁纸（同图柔化 + 明暗压层）
并写 `assets/manifest.json` 记录 SHA-256，供构建期校验可重放性。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/flow-image-theme/generate_assets.py
"""
from __future__ import annotations

import hashlib
import json
import shutil
from pathlib import Path

from PIL import Image, ImageFilter

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / "app/src/main/assets/theme_bg/dark_purple_bg.png"
OUT = Path(__file__).resolve().parent / "assets"


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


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
    """整体压一层纯色（alpha 0..1），降低对比保证文字可读。"""
    layer = Image.new("RGB", img.size, color)
    return Image.blend(img.convert("RGB"), layer, max(0.0, min(1.0, alpha)))


def vertical_gradient(img: Image.Image, color: tuple[int, int, int], top_alpha: float, bottom_alpha: float) -> Image.Image:
    """竖直渐变压层：顶部 → 底部 alpha 线性过渡。"""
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
    if not BASE.is_file():
        raise SystemExit(f"底图不存在: {BASE}")

    base = Image.open(BASE).convert("RGB")
    if base.size != (1080, 1920):
        base = base.resize((1080, 1920), Image.LANCZOS)

    manifest: dict[str, dict] = {}

    # 主背景：与底图完全一致（逐字节，满足「必须是这个图为底图」）
    day_bg = base.copy()
    night_bg = base.copy()
    # 详情页：沉浸式 hero 标题固定白字 ⇒ 日/夜详情图都需压暗到中深色，保证白字对比度。
    day_book = overlay(cover_crop(base, 1.18), (10, 6, 24), 0.42)
    day_book = vertical_gradient(day_book, (5, 3, 14), 0.24, 0.56)
    day_panel = cover_crop(base, 1.06).filter(ImageFilter.GaussianBlur(10))
    day_panel = overlay(day_panel, (255, 255, 255), 0.46)

    # 夜间：详情/卡片同图压暗，浅色文字可读
    night_book = overlay(cover_crop(base, 1.18), (10, 6, 24), 0.56)
    night_book = vertical_gradient(night_book, (5, 3, 14), 0.34, 0.58)
    night_panel = cover_crop(base, 1.06).filter(ImageFilter.GaussianBlur(10))
    night_panel = overlay(night_panel, (10, 6, 24), 0.60)

    for mode, images in {
        "day": {
            "background.png": day_bg,
            "book_info_background.png": day_book,
            "panel_background.png": day_panel,
        },
        "night": {
            "background.png": night_bg,
            "book_info_background.png": night_book,
            "panel_background.png": night_panel,
        },
    }.items():
        mode_dir = OUT / mode
        mode_dir.mkdir(parents=True, exist_ok=True)
        for name, image in images.items():
            target = mode_dir / name
            if name == "background.png":
                # 主背景直接复制底图字节，确保「必须是这个图」
                shutil.copyfile(BASE, target)
            else:
                image.save(target, "PNG", optimize=True)
            manifest[f"{mode}/{name}"] = {
                "sha256": sha256(target),
                "size": target.stat().st_size,
                "source": str(BASE.relative_to(ROOT)).replace("\\", "/"),
                "derived": mode,
            }

    (OUT / "manifest.json").write_text(
        json.dumps({"base": str(BASE.relative_to(ROOT)).replace("\\", "/"), "files": manifest},
                   ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"[OK] 素材生成完成: {OUT}")


if __name__ == "__main__":
    build()

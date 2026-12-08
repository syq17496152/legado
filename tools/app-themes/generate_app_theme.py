#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""generate_app_theme.py — 根据用户诉求一键生成 Legado 软件界面主题包（日/夜）。

示例：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/generate_app_theme.py ^
        --name "晨雾紫" --primary "#7E57C2" --mode both --style clean ^
        --out output/app-themes/generated

    # 带素材（可选）：assets 内放 background.png / ui_font.ttf / title_font.ttf
    ... --assets path/to/assets

输出：
    <out>/<base>_day/theme.json  + <base>_day.zip
    <out>/<base>_night/theme.json + <base>_night.zip
每个 zip 都会走 validate_app_theme 校验；FAIL 则删除产物并退出 1。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
from typing import Any, Dict, List, Optional, Tuple

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build_app_theme import build  # noqa: E402

RGB = Tuple[int, int, int]
WHITE: RGB = (255, 255, 255)
BLACK: RGB = (0, 0, 0)
MUTED_DAY: RGB = (111, 106, 118)
PAPER_DAY: RGB = (243, 235, 221)
PAPER_NIGHT: RGB = (20, 18, 16)

STYLES = {
    "clean":    dict(corner=1.0, layout=100, dialog=100, shadow=4, blur=0.0),
    "contrast": dict(corner=0.5, layout=100, dialog=100, shadow=6, blur=0.0),
    "glass":    dict(corner=1.4, layout=82,  dialog=88,  shadow=8, blur=0.6),
    "paper":    dict(corner=0.8, layout=100, dialog=100, shadow=2, blur=0.0),
}


def parse_color(value: str) -> RGB:
    text = (value or "").strip()
    if not text.startswith("#"):
        raise ValueError(f"颜色必须以 # 开头：{value!r}")
    body = text[1:]
    if len(body) == 8:  # 忽略 alpha
        body = body[2:]
    if len(body) != 6:
        raise ValueError(f"颜色需 #RRGGBB：{value!r}")
    return tuple(int(body[i:i + 2], 16) for i in (0, 2, 4))  # type: ignore[return-value]


def to_hex(rgb: RGB) -> str:
    r, g, b = (max(0, min(255, int(round(c)))) for c in rgb)
    return f"#{r:02X}{g:02X}{b:02X}"


def mix(base: RGB, target: RGB, ratio: float) -> RGB:
    """ratio = target 的权重（0=base，1=target）。"""
    ratio = max(0.0, min(1.0, ratio))
    return tuple(base[i] * (1 - ratio) + target[i] * ratio for i in range(3))  # type: ignore[return-value]


def _linear(channel: float) -> float:
    c = channel / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def luminance(rgb: RGB) -> float:
    r, g, b = (_linear(c) for c in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast_ratio(a: RGB, b: RGB) -> float:
    la, lb = luminance(a), luminance(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def _ensure_contrast(text: RGB, background: RGB, minimum: float = 3.0) -> RGB:
    """逐步把 text 推向黑/白，直到对 background 的对比度达标。"""
    target = BLACK if luminance(background) > 0.5 else WHITE
    current = text
    for step in range(1, 21):
        if contrast_ratio(current, background) >= minimum:
            return current
        current = mix(text, target, step / 20.0)
    return current


def palette(primary: RGB, accent: Optional[RGB], night: bool, style: str) -> Dict[str, RGB]:
    profile = STYLES[style]
    if night:
        background = mix(primary, BLACK, 0.86)
        card = mix(primary, BLACK, 0.76)
        bottom = mix(primary, BLACK, 0.82)
        tab = mix(primary, BLACK, 0.70)
        search = mix(primary, BLACK, 0.78)
        shelf = mix(primary, BLACK, 0.80)
        muted = mix(primary, WHITE, 0.62)
        accent_color = accent or mix(primary, WHITE, 0.45)
    else:
        background = mix(primary, WHITE, 0.94)
        card = WHITE
        bottom = mix(primary, WHITE, 0.90)
        tab = mix(primary, WHITE, 0.86)
        search = mix(primary, WHITE, 0.92)
        shelf = mix(primary, WHITE, 0.89)
        muted = mix(primary, MUTED_DAY, 0.80)
        accent_color = accent or mix(primary, WHITE, 0.30)

    if style == "contrast":
        background = (14, 15, 17) if night else WHITE
        card = (23, 24, 26) if night else WHITE
    elif style == "paper":
        background = mix(primary, PAPER_NIGHT if night else PAPER_DAY, 0.92)
        card = mix(primary, (30, 27, 24) if night else (255, 253, 248), 0.86 if night else 0.08)

    muted = _ensure_contrast(muted, card, 3.0)
    panel_border = mix(primary, WHITE if not night else BLACK, 0.65)
    return {
        "primary": primary,
        "accent": accent_color,
        "background": background,
        "bottom": bottom,
        "card": card,
        "tab": tab,
        "search": search,
        "shelf": shelf,
        "muted": muted,
        "panel_border": panel_border,
        "_corner": profile["corner"],  # type: ignore[dict-item]
        "_layout": profile["layout"],  # type: ignore[dict-item]
        "_dialog": profile["dialog"],  # type: ignore[dict-item]
        "_shadow": profile["shadow"],  # type: ignore[dict-item]
        "_blur": profile["blur"],  # type: ignore[dict-item]
    }


def _find_asset(assets_dir: Optional[str], candidates: List[str]) -> Optional[str]:
    if not assets_dir or not os.path.isdir(assets_dir):
        return None
    names = {n.lower(): n for n in os.listdir(assets_dir)}
    for candidate in candidates:
        hit = names.get(candidate.lower())
        if hit and os.path.isfile(os.path.join(assets_dir, hit)):
            return hit
    return None


def build_spec(name: str, base: str, mode: str, primary: RGB, accent: Optional[RGB],
               style: str, assets_dir: Optional[str]) -> Dict[str, Any]:
    night = mode == "night"
    colors = palette(primary, accent, night, style)
    background_file = _find_asset(assets_dir, ["background.png", "background.jpg", "background.jpeg", "background.webp"])
    ui_font = _find_asset(assets_dir, ["ui_font.ttf", "ui_font.otf", "ui_font.ttc"])
    title_font = _find_asset(assets_dir, ["title_font.ttf", "title_font.otf", "title_font.ttc"])
    config = {
        "themeName": name,
        "isNightTheme": night,
        "primaryColor": to_hex(colors["primary"]),  # type: ignore[arg-type]
        "accentColor": to_hex(colors["accent"]),  # type: ignore[arg-type]
        "backgroundColor": to_hex(colors["background"]),  # type: ignore[arg-type]
        "bottomBackground": to_hex(colors["bottom"]),  # type: ignore[arg-type]
        "transparentNavBar": True,
        "backgroundImgPath": background_file,
        "backgroundImgBlur": 0,
        "backgroundImgCrop": None,
        "bookInfoBackgroundImgPath": None,
        "panelBackgroundImgPath": None,
        "panelBackgroundScaleType": "crop",
        "panelBorderColor": to_hex(colors["panel_border"]),  # type: ignore[arg-type]
        "panelBorderAlpha": 100,
        "uiCornerScale": colors["_corner"],
        "uiLayoutAlpha": colors["_layout"],
        "dialogAlpha": colors["_dialog"],
        "cardColor": to_hex(colors["card"]),  # type: ignore[arg-type]
        "mutedColor": to_hex(colors["muted"]),  # type: ignore[arg-type]
        "searchFieldBackgroundColor": to_hex(colors["search"]),  # type: ignore[arg-type]
        "tabBackgroundColor": to_hex(colors["tab"]),  # type: ignore[arg-type]
        "shelfColor": to_hex(colors["shelf"]),  # type: ignore[arg-type]
        "cardShadow": colors["_shadow"],
        "cardBackgroundBlur": colors["_blur"],
        "uiCornerSearchFollow": True,
        "fontScale": 0,
        "uiFontPath": ui_font,
        "titleFontPath": title_font,
        "uiFontColor": None,
        "titleFontColor": None,
    }
    return {
        "name": name,
        "dirName": f"{base}_{mode}",
        "isNightTheme": night,
        "updatedAt": 0,
        "config": config,
    }


def slug(name: str) -> str:
    digest = hashlib.md5(name.encode("utf-8")).hexdigest()[:8]
    return f"theme_{digest}"


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="一键生成 Legado 软件界面主题包")
    parser.add_argument("--name", required=True, help="主题名称（可中文）")
    parser.add_argument("--primary", required=True, help="主色 #RRGGBB")
    parser.add_argument("--accent", help="强调色 #RRGGBB（缺省由主色推导）")
    parser.add_argument("--mode", choices=["day", "night", "both"], default="both")
    parser.add_argument("--style", choices=sorted(STYLES.keys()), default="clean")
    parser.add_argument("--dir", dest="base", help="目录名前缀（缺省由名称哈希生成）")
    parser.add_argument("--out", required=True, help="输出目录")
    parser.add_argument("--assets", help="素材目录（可选：background / ui_font / title_font）")
    args = parser.parse_args(argv)

    try:
        primary = parse_color(args.primary)
        accent = parse_color(args.accent) if args.accent else None
    except ValueError as exc:
        print(f"[FAIL] {exc}")
        return 2

    base = args.base or slug(args.name)
    modes = ["day", "night"] if args.mode == "both" else [args.mode]
    os.makedirs(args.out, exist_ok=True)

    failed = False
    for mode in modes:
        spec = build_spec(args.name, base, mode, primary, accent, args.style, args.assets)
        spec_path = os.path.join(args.out, f"{base}_{mode}.spec.json")
        with open(spec_path, "w", encoding="utf-8") as fh:
            json.dump(spec, fh, ensure_ascii=False, indent=2)
            fh.write("\n")
        out_zip = os.path.join(args.out, f"{base}_{mode}.zip")
        print(f"\n== 生成 {mode} ==")
        code = build(spec_path, args.assets, out_zip)
        if code != 0:
            failed = True
        cfg = spec["config"]
        print("   palette: primary=%s accent=%s bg=%s card=%s muted=%s" % (
            cfg["primaryColor"], cfg["accentColor"], cfg["backgroundColor"],
            cfg["cardColor"], cfg["mutedColor"],
        ))

    if failed:
        print("\n[FAIL] 至少一个包校验失败")
        return 1
    print(f"\n[PASS] 已生成 {len(modes)} 个主题包 → {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

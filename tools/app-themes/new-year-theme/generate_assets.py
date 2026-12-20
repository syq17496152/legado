#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""R42 生成「新春纳福」新年主题包全套素材（用户素材派生 + 图标矢量化，可脚本重放，禁生图模型）。

输入（随仓入库 `source/`，来自用户提供的素材）：
    source/background.png            红金年节主底图（1152×2048）
    source/folder_cover.png          金马红金框文件夹封面（1024×1024；同时用于封面合集取景）
    source/folder_covers/01_shu..12_zhu.png  12 生肖文件夹封面全套（768×768；团案顺序 鼠牛虎兔龙蛇马羊猴鸡狗猪）
    source/icons/{xin,chun,fu,na}.png  底栏四栏圆形徽章（768×768，白底）

输出（`assets/`）：
    theme/{day,night}/background.jpg             主背景 1080×2400
    theme/{day,night}/book_info_background.jpg   详情页背景（放大裁切 + 纵向渐变压层）
    theme/{day,night}/panel_background.jpg       面板/卡片壁纸（中心裁切强模糊 + 底色融合）
    folder_covers/{day,night}/folder_cover_01..12.jpg  12 生肖文件夹封面集合 512×512（顺序=生肖顺序；日间原彩优化 / 夜间深酒红调色）
    icons/svg/{bookshelf,discovery,rss,my}.svg   四栏图标矢量化源（vtracer 彩色堆叠，圆裁切透明底）
    icons/{day,night}/{key}_{normal,selected}.png  144×144 PNG（resvg 由 SVG 渲染；normal 低饱和暖金重映射）
    covers/{day,night}/cover_1..6.jpg            封面合集 6 张（360×480，源画取景 + 描金题字 + 印章）
    manifest.json                                全部产物 SHA-256 登记

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/app-themes/new-year-theme/generate_assets.py
依赖：Pillow、numpy、vtracer、resvg-py（已在 ai_tests/venv 安装；缺 vtracer/resvg-py 时图标回退为栅格缩放并在日志告警）。
"""
from __future__ import annotations

import hashlib
import io
import json
import math
import shutil
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont

try:
    import vtracer
    import resvg_py
except Exception:  # pragma: no cover - 依赖缺失时降级
    vtracer = None
    resvg_py = None

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SRC = HERE / "source"
OUT = HERE / "assets"

# R43.1：画布 1080×2400（9:20）适配现代长屏，源图按整宽 1080×1920 居中 + 上下镜像模糊融合延展，
# 避免 CENTER_CROP 在 20:9 屏把两侧灯笼/梅花/烟花装饰裁掉；16:9 屏恰好显示原画主体。
W, H = 1080, 2400
COVER_W, COVER_H = 360, 480
ICON = 144
FOLDER_COVER_SIZE = 512
SRC_BG_MIN_SIZE = (1000, 1800)

FONT_TITLE = [
    r"C:\Windows\Fonts\STXINGKA.TTF",
    r"C:\Windows\Fonts\STKAITI.TTF",
    r"C:\Windows\Fonts\simhei.ttf",
    r"C:\Windows\Fonts\msyhbd.ttc",
]
FONT_SEAL = [
    r"C:\Windows\Fonts\STSONG.TTF",
    r"C:\Windows\Fonts\simsun.ttc",
    r"C:\Windows\Fonts\simhei.ttf",
]

# 图标 key -> (源文件, 对应底栏项)
ICON_MAP = {
    "bookshelf": "xin",
    "discovery": "chun",
    "rss": "fu",
    "my": "na",
}

# R45：12 生肖文件夹封面集合固定顺序（文件 key, 中文标签, 输出序号 01..12）
ZODIAC_ORDER = [
    ("01_shu", "鼠"),
    ("02_niu", "牛"),
    ("03_hu", "虎"),
    ("04_tu", "兔"),
    ("05_long", "龙"),
    ("06_she", "蛇"),
    ("07_ma", "马"),
    ("08_yang", "羊"),
    ("09_hou", "猴"),
    ("10_ji", "鸡"),
    ("11_gou", "狗"),
    ("12_zhu", "猪"),
]


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def load_font(candidates: list[str], size: int):
    for path in candidates:
        if Path(path).is_file():
            try:
                return ImageFont.truetype(path, size)
            except Exception:
                continue
    return ImageFont.load_default()


# --------------------------------------------------------------------------- #
# 底图派生：日/夜主背景 + 详情页 + 面板壁纸
# --------------------------------------------------------------------------- #

def _extend_canvas_to_tall(art: Image.Image, target_w: int, target_h: int, blur_radius: float = 20.0) -> Image.Image:
    """把等比缩放到 target_w 的原画居中放入 target_h 画布，上下用镜像+渐变模糊融合无缝延展。

    - 宽不变（整宽保留），只向上下补延展区；
    - 延展区由原画边缘行镜像，再与高斯模糊版本按「离接缝距离」渐融合（接缝处=纯镜像连续，外缘更柔）；
    - 原画区域逐像素保持不动。确定性算法，无随机。
    """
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
        # 靠近接缝权重 0（纯镜像连续），向外线性增到 1（柔和模糊氛围）
        sh = strip.height
        mask = Image.new("L", (1, sh))
        px = mask.load()
        for yy in range(sh):
            # yy=0 外侧，yy=sh-1 接缝处
            t = 1.0 - yy / max(1, sh - 1)
            px[0, yy] = int(round((t * t) * 255))
        mask = mask.resize(strip.size)
        return Image.composite(soft, mirrored, mask)

    if top_pad > 0:
        top_strip = art.crop((0, 0, w, top_pad))
        canvas.paste(_ext_strip(top_strip), (0, 0))
    if bottom_pad > 0:
        bottom_strip = art.crop((0, h - bottom_pad, w, h))
        canvas.paste(_ext_strip(bottom_strip), (0, top_pad + h))
    return canvas


def load_source_background() -> Image.Image:
    src_path = SRC / "background.png"
    if not src_path.is_file():
        raise SystemExit(f"[FAIL] 缺源底图: {src_path}")
    raw = Image.open(src_path).convert("RGB")
    if raw.width < SRC_BG_MIN_SIZE[0] or raw.height < SRC_BG_MIN_SIZE[1]:
        raise SystemExit(f"[FAIL] 源底图尺寸过小: {raw.size}（期望 ≥ {SRC_BG_MIN_SIZE}）")
    art_h = int(round(raw.height * W / raw.width))
    art = raw.resize((W, art_h), Image.LANCZOS)
    return _extend_canvas_to_tall(art, W, H)


def _vignette(arr: np.ndarray, strength: float) -> np.ndarray:
    h, w, _ = arr.shape
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    nx = (xx / max(1, w - 1) - 0.5) * 2.0
    ny = (yy / max(1, h - 1) - 0.5) * 2.0
    dist = np.sqrt(nx * nx + ny * ny) / math.sqrt(2.0)
    mask = 1.0 - strength * np.clip((dist - 0.35) / 0.65, 0.0, 1.0) ** 1.4
    return arr * mask[..., None]


def _mean_luma(img: Image.Image) -> float:
    arr = np.asarray(img.convert("RGB")).astype(np.float32) / 255.0
    return float((arr[..., 0] * 0.299 + arr[..., 1] * 0.587 + arr[..., 2] * 0.114).mean())


def grade_day(bg: Image.Image) -> Image.Image:
    """R43.1 日间调色：提亮暖米（screen 混合 + gamma 提升），保留红金年节气质但整体明亮通透。"""
    img = ImageEnhance.Color(bg).enhance(1.06)
    arr = np.asarray(img).astype(np.float32) / 255.0
    # 与暖米白 #FFF3E0 做 screen 提亮：低/中调抬起、高光不过曝
    ivory = np.array([0xFF, 0xF3, 0xE0], dtype=np.float32) / 255.0
    screened = 1.0 - (1.0 - arr) * (1.0 - ivory[None, None, :] * 0.44)
    out = screened * 0.79 + arr * 0.21
    out = np.clip(out, 1e-5, 1.0) ** 0.87
    arr = out * 255.0
    arr = _vignette(arr, 0.05)
    # 底部轻压暗：底栏悬浮区文字/图标更清晰
    h = arr.shape[0]
    grad = np.linspace(0.0, 1.0, h, dtype=np.float32)
    bottom = np.clip((grad - 0.86) / 0.14, 0.0, 1.0) * 0.08
    arr = arr * (1.0 - bottom[:, None, None])
    return Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")


def grade_night(bg: Image.Image) -> Image.Image:
    arr = np.asarray(bg).astype(np.float32) / 255.0
    # 深酒红夜间调色：压暗 + 去蓝提暖 + 保留金饰高光
    luma = arr[..., 0] * 0.299 + arr[..., 1] * 0.587 + arr[..., 2] * 0.114
    hi = np.clip((luma - 0.55) / 0.45, 0.0, 1.0)[..., None]
    graded = arr * np.array([0.72, 0.50, 0.46], dtype=np.float32)
    graded = graded * (1.0 - hi * 0.18) + arr * (hi * 0.18)
    graded = np.clip(graded * 0.82, 0.0, 1.0)
    # 叠加极深酒红底（#1A0E0E），让整体落入夜间主题色系
    base = np.array([0x1A, 0x0E, 0x0E], dtype=np.float32) / 255.0
    graded = graded * 0.86 + base * 0.14
    graded = np.clip(graded * 255.0, 0, 255)
    graded = _vignette(graded, 0.42)
    return Image.fromarray(graded.astype(np.uint8), "RGB")


def make_book_info(bg: Image.Image, is_night: bool) -> Image.Image:
    """详情页背景：中心放大裁切 + 纵向三段渐变压层（保 hero 白字可读）。"""
    zoom = 1.14
    cw, ch = int(W / zoom), int(H / zoom)
    left, top = (W - cw) // 2, (H - ch) // 2
    img = bg.crop((left, top, left + cw, top + ch)).resize((W, H), Image.LANCZOS)
    arr = np.asarray(img).astype(np.float32)
    top_a, mid_a, bot_a = (0.48, 0.16, 0.60) if is_night else (0.36, 0.12, 0.42)
    yy = np.linspace(0.0, 1.0, H, dtype=np.float32)[:, None, None]
    alpha = np.where(yy < 0.45, top_a + (mid_a - top_a) * (yy / 0.45), mid_a + (bot_a - mid_a) * ((yy - 0.45) / 0.55))
    dark = np.array([10, 4, 4], dtype=np.float32)
    out = arr * (1.0 - alpha) + dark * alpha
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8), "RGB")


def make_panel(bg: Image.Image, is_night: bool) -> Image.Image:
    """面板/卡片壁纸：中心裁切放大 + 强模糊 + 与主题底色融合（低对比、不抢前景）。"""
    zoom = 1.55
    cw, ch = int(W / zoom), int(H / zoom)
    left, top = (W - cw) // 2, int((H - ch) * 0.42)
    img = bg.crop((left, top, left + cw, top + ch)).resize((W, H), Image.LANCZOS)
    img = img.filter(ImageFilter.GaussianBlur(26))
    arr = np.asarray(img).astype(np.float32)
    tint = np.array([26, 14, 14] if is_night else [255, 248, 240], dtype=np.float32)
    mix = 0.62 if is_night else 0.58
    out = arr * (1.0 - mix) + tint * mix
    if not is_night:
        out = out * 0.94 + 255.0 * 0.06
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8), "RGB")


def _enhance_brand_text(img: Image.Image, is_night: bool) -> Image.Image:
    """R46：右上角题字区域局部提亮 + 柔和描边（保留原字形，不重排文字）。

    原图题字为浅金笔画，调色后日间偏粉、夜间偏暗几不可辨；此处仅对区域 805..925 × 295..355
    中高出背景中位亮度的金色笔画做定向提亮（夜间加暖金微光外缘），其余像素保持。
    """
    arr = np.asarray(img).astype(np.float32) / 255.0
    x1, x2, y1, y2 = 805, 925, 295, 355
    region = arr[y1:y2, x1:x2]
    luma = region[..., 0] * 0.299 + region[..., 1] * 0.587 + region[..., 2] * 0.114
    bg_luma = float(np.median(luma))
    soft = np.clip((luma - bg_luma - 0.06) / 0.22, 0.0, 1.0)[..., None]
    target = np.array([1.0, 0.86, 0.55] if is_night else [1.0, 0.94, 0.78], dtype=np.float32)
    strength = 0.88 if is_night else 0.78
    glow_src = (soft[..., 0] * 255).astype(np.uint8)
    glow = np.asarray(
        Image.fromarray(glow_src, "L").filter(ImageFilter.GaussianBlur(2.2))
    ).astype(np.float32) / 255.0
    ring = np.clip(glow - soft[..., 0], 0.0, 1.0)[..., None]
    ring_mix = 0.12 if is_night else 0.18
    ring_color = (
        np.array([1.0, 0.82, 0.55], dtype=np.float32) if is_night
        else np.array([0.85, 0.45, 0.32], dtype=np.float32)
    )
    region_out = region * (1.0 - ring * ring_mix) + ring_color * (ring * ring_mix)
    region_out = region_out * (1.0 - soft * strength) + target * (soft * strength)
    out = arr.copy()
    out[y1:y2, x1:x2] = np.clip(region_out, 0.0, 1.0)
    return Image.fromarray(np.clip(out * 255.0, 0, 255).astype(np.uint8), "RGB")


def build_theme_images() -> None:
    bg = load_source_background()
    day_bg = _enhance_brand_text(grade_day(bg), False)
    night_bg = _enhance_brand_text(grade_night(bg), True)
    for name, img in (("day", day_bg), ("night", night_bg)):
        if img.size != (W, H):
            raise SystemExit(f"[FAIL] 底图尺寸异常 {name}: {img.size}")
    day_l = _mean_luma(day_bg)
    night_l = _mean_luma(night_bg)
    print(f"[STAT] background size={day_bg.size} day_meanL={day_l:.3f} night_meanL={night_l:.3f}")
    if not (0.55 <= day_l <= 0.68):
        raise SystemExit(f"[FAIL] 日间底图亮度超出目标区间 0.55~0.68（实际 {day_l:.3f}）")
    for mode, img, is_night in (("day", day_bg, False), ("night", night_bg, True)):
        out_dir = OUT / "theme" / mode
        out_dir.mkdir(parents=True, exist_ok=True)
        # 摄影派生大图用高质量 JPEG（避免 PNG 照片导致套件包膨胀到 10MB+）
        img.save(out_dir / "background.jpg", quality=92, subsampling=1, optimize=True)
        make_book_info(img, is_night).save(out_dir / "book_info_background.jpg", quality=90, subsampling=1, optimize=True)
        make_panel(img, is_night).save(out_dir / "panel_background.jpg", quality=88, subsampling=1, optimize=True)
    print("[OK] theme backgrounds (day/night × 3)")


# --------------------------------------------------------------------------- #
# 文件夹封面：用户素材优化/日夜调色
# --------------------------------------------------------------------------- #

def _grade_folder_cover(src: Image.Image) -> tuple[Image.Image, Image.Image]:
    """单张生肖封面日/夜调色（R46 精修：夜间保留更多红金饱和度与高光，避免金马变铜马）。"""
    day = ImageEnhance.Color(src).enhance(1.05)
    day = ImageEnhance.Contrast(day).enhance(1.03)
    day = day.filter(ImageFilter.UnsharpMask(radius=1.2, percent=60, threshold=2))
    night_arr = np.asarray(src).astype(np.float32) / 255.0
    luma = night_arr[..., 0] * 0.299 + night_arr[..., 1] * 0.587 + night_arr[..., 2] * 0.114
    hi = np.clip((luma - 0.55) / 0.45, 0.0, 1.0)[..., None]
    graded = night_arr * np.array([0.86, 0.66, 0.50], dtype=np.float32)
    graded = graded * (1.0 - hi * 0.26) + night_arr * (hi * 0.26)
    graded = np.clip(graded * 0.88, 0.0, 1.0)
    base = np.array([0x1A, 0x0E, 0x0E], dtype=np.float32) / 255.0
    graded = np.clip((graded * 0.90 + base * 0.10) * 255.0, 0, 255)
    graded = _vignette(graded, 0.26)
    night = Image.fromarray(graded.astype(np.uint8), "RGB")
    return day, night


def build_folder_covers() -> None:
    """R45：12 生肖文件夹封面集合（顺序固定 鼠..猪；输出 folder_cover_01..12.jpg，日/夜各 12 张）。"""
    src_dir = SRC / "folder_covers"
    missing = [f"{key}.png" for key, _ in ZODIAC_ORDER if not (src_dir / f"{key}.png").is_file()]
    if missing:
        raise SystemExit(f"[FAIL] 缺 12 生肖源图: {missing}")
    for idx, (key, _label) in enumerate(ZODIAC_ORDER, start=1):
        src = Image.open(src_dir / f"{key}.png").convert("RGB").resize(
            (FOLDER_COVER_SIZE, FOLDER_COVER_SIZE), Image.LANCZOS
        )
        day, night = _grade_folder_cover(src)
        for mode, img in (("day", day), ("night", night)):
            out_dir = OUT / "folder_covers" / mode
            out_dir.mkdir(parents=True, exist_ok=True)
            img.save(out_dir / f"folder_cover_{idx:02d}.jpg", quality=92, subsampling=1, optimize=True)
    print(f"[OK] folder covers zodiac collection x{len(ZODIAC_ORDER)} (day/night 512×512)")


# --------------------------------------------------------------------------- #
# 底栏图标矢量化：圆裁切 → vtracer → SVG → resvg(144) + normal 低饱和重映射
# --------------------------------------------------------------------------- #

def _hex_to_rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def _rgb_hex(rgb: tuple[int, int, int]) -> str:
    return "#%02X%02X%02X" % tuple(max(0, min(255, int(round(v)))) for v in rgb)


def _lerp_color(stops: list[tuple[float, tuple[int, int, int]]], luma: float) -> tuple[int, int, int]:
    luma = max(0.0, min(1.0, luma))
    if luma <= stops[0][0]:
        return stops[0][1]
    for i in range(1, len(stops)):
        t0, c0 = stops[i - 1]
        t1, c1 = stops[i]
        if luma <= t1:
            k = (luma - t0) / max(1e-6, t1 - t0)
            return tuple(c0[j] + (c1[j] - c0[j]) * k for j in range(3))
    return stops[-1][1]


# R46：normal 态改为高对比暖铜金渐变（旧浅米色在浅粉胶囊上偏灰、夜间在深红胶囊上发灰难辨字）
NORMAL_RAMP_DAY = [
    (0.00, _hex_to_rgb("#5E2214")),
    (0.35, _hex_to_rgb("#8E3F1F")),
    (0.62, _hex_to_rgb("#BE6A26")),
    (0.85, _hex_to_rgb("#E0A33C")),
    (1.00, _hex_to_rgb("#F7D98E")),
]
NORMAL_RAMP_NIGHT = [
    (0.00, _hex_to_rgb("#8A3A22")),
    (0.35, _hex_to_rgb("#B85E2A")),
    (0.62, _hex_to_rgb("#DC9238")),
    (0.85, _hex_to_rgb("#F3BC5E")),
    (1.00, _hex_to_rgb("#FFE5AC")),
]


def _cut_medallion(src_img: Image.Image) -> Image.Image:
    """白底圆形徽章裁切为透明底 RGBA（按非白像素 bbox 求圆心/半径，2x 超采样抗锯齿）。"""
    rgb = src_img.convert("RGB")
    arr = np.asarray(rgb)
    mask = arr.min(axis=2) < 238
    ys, xs = np.where(mask)
    if len(xs) == 0:
        raise ValueError("icon source has no content")
    x1, x2, y1, y2 = int(xs.min()), int(xs.max()), int(ys.min()), int(ys.max())
    cx, cy = (x1 + x2) / 2.0, (y1 + y2) / 2.0
    r = min(x2 - x1, y2 - y1) / 2.0 - 1.2
    w, h = rgb.size
    m = Image.new("L", (w * 2, h * 2), 0)
    ImageDraw.Draw(m).ellipse(
        ((cx - r) * 2, (cy - r) * 2, (cx + r) * 2, (cy + r) * 2), fill=255
    )
    m = m.resize((w, h), Image.LANCZOS)
    rgba = rgb.convert("RGBA")
    rgba.putalpha(m)
    pad = 6
    box = (
        max(0, int(cx - r - pad)),
        max(0, int(cy - r - pad)),
        min(w, int(cx + r + pad)),
        min(h, int(cy + r + pad)),
    )
    return rgba.crop(box)


def _inject_viewbox(svg: str) -> tuple[str, int, int]:
    import re
    m = re.search(r'<svg[^>]*width="(\d+)"[^>]*height="(\d+)"', svg)
    if not m:
        return svg, 0, 0
    w, h = int(m.group(1)), int(m.group(2))
    if "viewBox=" in svg:
        return svg, w, h
    svg = svg.replace(m.group(0), m.group(0) + f' viewBox="0 0 {w} {h}"', 1)
    return svg, w, h


def _remap_svg_fills(svg: str, ramp: list[tuple[float, tuple[int, int, int]]]) -> str:
    import re

    def repl(match: re.Match) -> str:
        hexv = match.group(1)
        r, g, b = _hex_to_rgb(hexv)
        luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        return 'fill="%s"' % _rgb_hex(_lerp_color(ramp, luma))

    return re.sub(r'fill="(#[0-9A-Fa-f]{6})"', repl, svg)


def _render_svg_png(svg: str, out_path: Path, size: int) -> None:
    png = resvg_py.svg_to_bytes(svg_string=svg, width=size, height=size)
    img = Image.open(io.BytesIO(bytes(png))).convert("RGBA")
    img.save(out_path, optimize=True)


def build_icons() -> None:
    svg_dir = OUT / "icons" / "svg"
    svg_dir.mkdir(parents=True, exist_ok=True)
    tmp_root = Path(tempfile.mkdtemp(prefix="new_year_icons_"))
    try:
        for key, src_key in ICON_MAP.items():
            cut = _cut_medallion(Image.open(SRC / "icons" / f"{src_key}.png"))
            cut_path = tmp_root / f"{key}_cut.png"
            cut.save(cut_path)
            svg_path = svg_dir / f"{key}.svg"
            if vtracer is not None and resvg_py is not None:
                cfg = vtracer.Config(
                    clustering="color-cluster",
                    hierarchical="stacked",
                    mode="spline",
                    filter_speckle=12,
                    color_precision=5,
                    layer_difference=24,
                    corner_threshold=60,
                    length_threshold=6.0,
                    max_iterations=10,
                    splice_threshold=45,
                    path_precision=1,
                )
                vtracer.convert_file(str(cut_path), str(svg_path), cfg)
                svg, _, _ = _inject_viewbox(svg_path.read_text(encoding="utf-8"))
                svg_path.write_text(svg, encoding="utf-8")
                for mode, ramp in (("day", NORMAL_RAMP_DAY), ("night", NORMAL_RAMP_NIGHT)):
                    out_dir = OUT / "icons" / mode
                    out_dir.mkdir(parents=True, exist_ok=True)
                    _render_svg_png(svg, out_dir / f"{key}_selected.png", ICON)
                    normal_svg = _remap_svg_fills(svg, ramp)
                    _render_svg_png(normal_svg, out_dir / f"{key}_normal.png", ICON)
            else:
                # 依赖缺失降级：栅格缩放（不生成矢量，日志告警）
                print("[WARN] vtracer/resvg_py 缺失，图标回退栅格缩放")
                for mode in ("day", "night"):
                    out_dir = OUT / "icons" / mode
                    out_dir.mkdir(parents=True, exist_ok=True)
                    cut.resize((ICON, ICON), Image.LANCZOS).save(out_dir / f"{key}_selected.png", optimize=True)
                    normal = ImageEnhance.Color(cut).enhance(0.25)
                    normal.resize((ICON, ICON), Image.LANCZOS).save(out_dir / f"{key}_normal.png", optimize=True)
    finally:
        shutil.rmtree(tmp_root, ignore_errors=True)
    print("[OK] icons (4 svg vector + day/night normal/selected 144 PNG)")


# --------------------------------------------------------------------------- #
# 封面合集：源画取景 + 描金题字 + 朱印 + 暗角（日/夜）
# --------------------------------------------------------------------------- #

COVER_SPECS = [
    # (标题, 副题, 取景源, crop box in source coords, 是否叠徽章)
    ("纳福", "迎春接福", "bg", (60, 0, 1032, 1376), None),
    ("迎春", "梅开五福", "bg", (0, 540, 960, 1280), None),
    ("新岁", "马到成功", "folder", (128, 0, 768, 1024), None),
    ("年丰", "岁岁有余", "bg", (40, 768, 960, 1280), None),
    ("吉祥", "祥云瑞气", "bg", (192, 240, 960, 1280), None),
    ("团圆", "阖家安康", "bg", (260, 420, 720, 960), "fu"),
]


def _cover_from_crop(src: Image.Image, box: tuple[int, int, int, int]) -> Image.Image:
    x, y, w, h = box
    crop = src.crop((x, y, x + w, y + h)).resize((COVER_W, COVER_H), Image.LANCZOS)
    return crop


def _gold_text(img: Image.Image, text: str, font, cx: int, cy: int) -> None:
    """描金题字：深色描边 + 金渐层填充（确定性绘制）。"""
    d = ImageDraw.Draw(img)
    bbox = d.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    x = cx - tw // 2 - bbox[0]
    y = cy - th // 2 - bbox[1]
    # 阴影 + 深红描边
    for dx, dy, col in ((3, 4, (40, 8, 6, 170)), (0, 0, (92, 22, 12, 235))):
        layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ImageDraw.Draw(layer).text(
            (x + dx, y + dy), text, font=font, fill=col,
            stroke_width=3 if (dx, dy) == (0, 0) else 2, stroke_fill=col,
        )
        img.alpha_composite(layer)
    # 金渐层文字
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).text((x, y), text, font=font, fill=255)
    grad = Image.new("RGBA", img.size)
    gp = grad.load()
    top, mid, bot = _hex_to_rgb("#FFF3C4"), _hex_to_rgb("#F2C873"), _hex_to_rgb("#B97F24")
    y0, y1 = max(0, cy - th // 2), min(img.size[1] - 1, cy + th // 2)
    for yy in range(y0, y1 + 1):
        t = (yy - y0) / max(1, y1 - y0)
        t = max(0.0, min(1.0, t))
        c = _lerp_color([(0.0, top), (0.5, mid), (1.0, bot)], t)
        row = (*[int(v) for v in c], 255)
        for xx in range(img.size[0]):
            gp[xx, yy] = row
    img.paste(grad, (0, 0), mask)


def _seal(img: Image.Image, text: str, cx: int, cy: int, size: int = 42) -> None:
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    r = size // 2
    d.rounded_rectangle((cx - r, cy - r, cx + r, cy + r), radius=6, fill=(176, 32, 24, 235))
    d.rounded_rectangle((cx - r + 3, cy - r + 3, cx + r - 3, cy + r - 3), radius=4,
                        outline=(246, 214, 150, 220), width=1)
    font = load_font(FONT_SEAL, int(size * 0.62))
    bbox = d.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    d.text((cx - tw / 2 - bbox[0], cy - th / 2 - bbox[1]), text, font=font, fill=(252, 236, 204, 245))
    img.alpha_composite(layer)


def _frame(img: Image.Image, inset: int = 12) -> None:
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    w, h = img.size
    d.rectangle((inset, inset, w - inset - 1, h - inset - 1), outline=(240, 200, 120, 165), width=2)
    d.rectangle((inset + 4, inset + 4, w - inset - 5, h - inset - 5), outline=(240, 200, 120, 70), width=1)
    img.alpha_composite(layer)


def build_covers() -> None:
    bg = Image.open(SRC / "background.png").convert("RGB")
    folder = Image.open(SRC / "folder_cover.png").convert("RGB")
    # 圆形徽章（用矢量化渲染的 selected 福 144→放大 256 略显糊，直接用源图标圆裁切 512 渲染）
    badge_src = _cut_medallion(Image.open(SRC / "icons" / "fu.png"))
    title_font = load_font(FONT_TITLE, 74)
    sub_font = load_font(FONT_SEAL, 22)
    for idx, (title, sub, src_kind, box, badge) in enumerate(COVER_SPECS, start=1):
        base = _cover_from_crop(folder if src_kind == "folder" else bg, box).convert("RGBA")
        # 底部渐变压暗（题字可读）
        scrim = Image.new("RGBA", base.size, (0, 0, 0, 0))
        sd = ImageDraw.Draw(scrim)
        for yy in range(base.size[1]):
            t = max(0.0, (yy - base.size[1] * 0.52) / (base.size[1] * 0.48))
            sd.line((0, yy, base.size[0], yy), fill=(24, 6, 6, int(170 * (t ** 1.5))))
        base.alpha_composite(scrim)
        if badge:
            med = badge_src.copy()
            med.thumbnail((250, 250), Image.LANCZOS)
            mx = (base.size[0] - med.size[0]) // 2
            base.alpha_composite(med, (mx, 26))
        _frame(base)
        _gold_text(base, title, title_font, base.size[0] // 2, base.size[1] - 118)
        d = ImageDraw.Draw(base)
        sb = d.textbbox((0, 0), sub, font=sub_font)
        sw = sb[2] - sb[0]
        d.text((base.size[0] // 2 - sw // 2, base.size[1] - 66), sub, font=sub_font, fill=(255, 235, 190, 230))
        _seal(base, title[0], base.size[0] - 38, 38, 44)
        day = base.convert("RGB")
        out_day = OUT / "covers" / "day"
        out_day.mkdir(parents=True, exist_ok=True)
        day.save(out_day / f"cover_{idx}.jpg", quality=90, subsampling=1, optimize=True)

        # 夜间：深酒红调色 + 暗角（保留题字亮度）
        arr = np.asarray(day).astype(np.float32) / 255.0
        luma = arr[..., 0] * 0.299 + arr[..., 1] * 0.587 + arr[..., 2] * 0.114
        hi = np.clip((luma - 0.58) / 0.42, 0.0, 1.0)[..., None]
        night = arr * np.array([0.74, 0.54, 0.50], dtype=np.float32)
        night = night * (1.0 - hi * 0.28) + arr * (hi * 0.28)
        night = np.clip(night * 0.84, 0.0, 1.0)
        base_col = np.array([0x1A, 0x0E, 0x0E], dtype=np.float32) / 255.0
        night = np.clip((night * 0.88 + base_col * 0.12) * 255.0, 0, 255)
        night = _vignette(night, 0.34)
        out_night = OUT / "covers" / "night"
        out_night.mkdir(parents=True, exist_ok=True)
        Image.fromarray(night.astype(np.uint8), "RGB").save(out_night / f"cover_{idx}.jpg", quality=90, subsampling=1, optimize=True)
    print("[OK] covers (day/night × 6)")


# --------------------------------------------------------------------------- #
# manifest
# --------------------------------------------------------------------------- #

def write_manifest() -> None:
    entries = {}
    for path in sorted(OUT.rglob("*")):
        if not path.is_file() or path.name == "manifest.json":
            continue
        rel = path.relative_to(OUT).as_posix()
        entries[rel] = {"bytes": path.stat().st_size, "sha256": sha256(path)}
    manifest = {
        "kit": "new_year_nanfu",
        "version": 4,
        "generatedBy": "tools/app-themes/new-year-theme/generate_assets.py",
        "sourceNote": "source/ 为用户提供的素材（背景 1152×2048 / 12 生肖文件夹封面 12×768 / 图标 768×768）；本脚本确定性派生，禁生图模型",
        "zodiacOrder": [label for _, label in ZODIAC_ORDER],
        "files": entries,
    }
    (OUT / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"[OK] manifest.json ({len(entries)} files)")


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    # 清理旧产物，避免 png/jpg 混存残留
    for sub in ("theme", "covers", "folder_covers", "icons"):
        target = OUT / sub
        if target.exists():
            shutil.rmtree(target)
    build_theme_images()
    build_folder_covers()
    build_icons()
    build_covers()
    write_manifest()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

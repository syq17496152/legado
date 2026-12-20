#!/usr/bin/env python3
"""阅读页预置背景图生成器 v2（R-10 素材合规：脚本可复现，禁生图模型）。

设计约束：
- 1080×2400，单张 ≤250KB（用户选定）；
- 羊皮纸类**只保留 1 张**（用户明确要求），其余为差异化材质；
- 低对比低饱和，文字区无干扰主体；山水/星夜只在底部做柔化剪影；
- 真实感来源：多尺度纤维、浮雕微阴影、斑点、污渍、边缘磨损、轻微色噪。

用法：
    python tools/read-bg/generate_read_bg.py
    python tools/read-bg/generate_read_bg.py --out-dir app/src/main/assets/bg
    python tools/read-bg/build_preview_gallery.py
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

W, H = 1080, 2400
MAX_BYTES = 250 * 1024


# ---------------------------------------------------------------- 噪声与场

def fbm(shape: tuple[int, int], octaves: int, base: tuple[int, int],
        persistence: float, seed: int) -> np.ndarray:
    h, w = shape
    rng = np.random.default_rng(seed)
    total = np.zeros((h, w), np.float32)
    amp, norm = 1.0, 0.0
    for o in range(octaves):
        rh = max(2, base[0] * (2 ** o))
        rw = max(2, base[1] * (2 ** o))
        grid = (rng.random((rh, rw)) * 255).astype(np.uint8)
        up = Image.fromarray(grid, "L").resize((w, h), Image.BICUBIC)
        total += amp * (np.asarray(up, np.float32) / 255.0)
        norm += amp
        amp *= persistence
    return np.clip(total / norm, 0.0, 1.0)


def gradient(stops, h: int, w: int) -> np.ndarray:
    ys = np.linspace(0.0, 1.0, h, dtype=np.float32)
    cols = np.zeros((h, 3), np.float32)
    cols[:] = stops[0][1]
    for i in range(len(stops) - 1):
        p0, c0 = stops[i]
        p1, c1 = stops[i + 1]
        m = (ys >= p0) & (ys <= p1)
        if not m.any():
            continue
        t = ((ys[m] - p0) / (p1 - p0 + 1e-6))[:, None]
        cols[m] = np.array(c0, np.float32) * (1 - t) + np.array(c1, np.float32) * t
    return np.repeat(cols[:, None, :], w, axis=1)


def field(shape, cx, cy, rx, ry, power=1.4):
    h, w = shape
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    xn = (xx / w - cx) / max(rx, 1e-6)
    yn = (yy / h - cy) / max(ry, 1e-6)
    d = np.sqrt(xn * xn + yn * yn)
    return np.clip(1.0 - d, 0.0, 1.0) ** power


def smooth_wave(width: int, seed: int,
                freqs=(0.6, 1.3, 2.1), amps=(1.0, 0.42, 0.16)) -> np.ndarray:
    rng = np.random.default_rng(seed)
    x = np.linspace(0.0, 2.0 * math.pi, width, endpoint=False)
    curve = np.zeros(width, np.float32)
    for f, a in zip(freqs, amps):
        curve += a * np.sin(f * x + rng.uniform(0, 2 * math.pi))
    return curve / (np.max(np.abs(curve)) + 1e-6)


def ridge_curve(width: int, seed: int, octaves: int = 4) -> np.ndarray:
    """1D 分形起伏 → 宽核平滑，得到自然山脊（避免锯齿林）。"""
    rng = np.random.default_rng(seed)
    total = np.zeros(width, np.float32)
    amp, norm = 1.0, 0.0
    for o in range(octaves):
        n = max(3, width // (2 ** (octaves - o)))
        grid = rng.random(n).astype(np.float32)
        up = np.interp(np.linspace(0, 1, width), np.linspace(0, 1, n), grid)
        total += amp * up
        norm += amp
        amp *= 0.5
    curve = (total / norm - 0.5) * 2.0
    k = max(9, width // 10)
    curve = np.convolve(curve, np.ones(k) / k, mode="same")
    return np.clip(curve / (np.max(np.abs(curve)) + 1e-6), -1, 1)


def blur_mask(mask: np.ndarray, radius: float) -> np.ndarray:
    img = Image.fromarray((np.clip(mask, 0, 1) * 255).astype(np.uint8), "L")
    return np.asarray(img.filter(ImageFilter.GaussianBlur(radius)), np.float32) / 255.0


def soften(arr: np.ndarray, radius: float) -> np.ndarray:
    img = Image.fromarray((np.clip(arr, 0, 1) * 255).astype(np.uint8), "RGB")
    return np.asarray(img.filter(ImageFilter.GaussianBlur(radius)), np.float32) / 255.0


def composite(arr, mask, color, alpha):
    m = (np.clip(mask, 0, 1) * alpha)[:, :, None]
    return arr * (1.0 - m) + np.array(color, np.float32) * m


# ---------------------------------------------------------------- 材质合成

def material_tooth(h: int, w: int, seed: int) -> np.ndarray:
    """纸/布表面的“凹凸高度场”（0..1），多尺度叠加。"""
    broad = fbm((h, w), 4, (3, 3), 0.62, seed)
    mid = fbm((h, w), 5, (14, 10), 0.55, seed + 1)
    fine = fbm((h, w), 4, (90, 70), 0.50, seed + 2)
    # 各向异性纤维（横向略强）
    rng = np.random.default_rng(seed + 3)
    fib = (rng.random((h, max(16, w // 3))) * 255).astype(np.uint8)
    fib = Image.fromarray(fib, "L").resize((w, h), Image.BICUBIC)
    fib = np.asarray(fib.filter(ImageFilter.GaussianBlur(0.7)), np.float32) / 255.0
    tooth = (0.5
             + (broad - 0.5) * 0.55
             + (mid - 0.5) * 0.38
             + (fine - 0.5) * 0.24
             + (fib - 0.5) * 0.20)
    return np.clip(tooth, 0, 1)


def smooth1d(width: int, seed: int, cells: int = 48) -> np.ndarray:
    rng = np.random.default_rng(seed)
    g = rng.random(max(3, cells))
    return (np.interp(np.linspace(0, 1, width), np.linspace(0, 1, max(3, cells)), g) - 0.5) * 2.0


def weave_field(h: int, w: int, fx: float, fy: float, seed: int) -> np.ndarray:
    """不规则平纹织物：正弦织线 + 1D 抖动 + 轻微斜纹，避免数字网格感。"""
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    jx = smooth1d(w, seed + 21, 40)[None, :]
    jy = smooth1d(h, seed + 22, 40)[:, None]
    sx = 0.5 + 0.5 * np.sin((xx + 0.05 * yy) * fx * 2 * math.pi / w + jx * 2.2)
    sy = 0.5 + 0.5 * np.sin((yy + 0.03 * xx) * fy * 2 * math.pi / h + jy * 2.2)
    base = (sx * sy) ** 0.8
    jitter = fbm((h, w), 3, (h // 10, w // 10), 0.6, seed)
    field = 0.5 + (base - 0.5) * 0.9 + (jitter - 0.5) * 0.22
    return blur_mask(np.clip(field, 0, 1), 0.6)


def relief(arr: np.ndarray, tooth: np.ndarray, strength: float) -> np.ndarray:
    """把高度场转成微阴影，模拟纸张受光的凹凸感。"""
    t = Image.fromarray((np.clip(tooth, 0, 1) * 255).astype(np.uint8), "L")
    emb = np.asarray(t.filter(ImageFilter.EMBOSS), np.float32) / 255.0 - 0.5
    return np.clip(arr + emb[:, :, None] * strength, 0, 1)


def specks(arr: np.ndarray, count: int, seed: int, color=(0.35, 0.28, 0.2),
           alpha=0.10, rmin=0.6, rmax=2.2) -> np.ndarray:
    rng = np.random.default_rng(seed)
    h, w = arr.shape[:2]
    layer = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(layer)
    for _ in range(count):
        cx, cy = rng.uniform(0, w), rng.uniform(0, h)
        r = rng.uniform(rmin, rmax)
        d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=int(rng.uniform(90, 170)))
    mask = np.asarray(layer.filter(ImageFilter.GaussianBlur(0.5)), np.float32) / 255.0
    return arr * (1 - mask[:, :, None] * alpha) + np.array(color, np.float32) * mask[:, :, None] * alpha


def stains(arr, blobs, seed):
    """blobs: [(cx,cy,rx,ry,color,alpha), ...]"""
    h, w = arr.shape[:2]
    for i, (cx, cy, rx, ry, color, alpha) in enumerate(blobs):
        f = field((h, w), cx, cy, rx, ry, power=1.6)
        arr = composite(arr, f, color, alpha)
    return arr


def hband(h: int, w: int, top: float, bottom: float, feather: float,
          seed: int, wave: float = 0.01) -> np.ndarray:
    """柔和横向雾带。"""
    curve = ridge_curve(w, seed, 3)
    y0 = (top * h + wave * h * curve)[None, :]
    y1 = bottom * h
    yy = np.mgrid[0:h, 0:w][0].astype(np.float32)
    f = max(feather * h, 1.0)
    up = np.clip((yy - y0) / f + 0.5, 0, 1)
    down = np.clip((y1 - yy) / f + 0.5, 0, 1)
    return up * down


def nebula(arr, seed: int, color, alpha: float, contrast: float = 2.0):
    n = fbm(arr.shape[:2], 6, (3, 4), 0.6, seed)
    n = np.clip((n - 0.45) * contrast, 0, 1)
    return composite(arr, blur_mask(n, 4), color, alpha)


def cloud_streaks(arr, seed: int, color, alpha: float, y0: float = 0.25):
    """横向拉长的云层噪声。y0 控制云层起始高度。"""
    h, w = arr.shape[:2]
    rng = np.random.default_rng(seed)
    # 源噪声行多列少 ⇒ 放大后形成横向云带（不是纵向雨丝）
    small = (rng.random((max(8, h // 6), max(6, w // 40))) * 255).astype(np.uint8)
    img = Image.fromarray(small, "L").resize((w, h), Image.BICUBIC)
    img = img.filter(ImageFilter.GaussianBlur(2))
    n = np.asarray(img, np.float32) / 255.0
    n = np.clip((n - 0.4) * 1.8, 0, 1)
    yy = np.mgrid[0:h, 0:w][0].astype(np.float32) / h
    n *= np.clip((yy - y0) * 2.5, 0, 1)
    return composite(arr, n, color, alpha)


def bamboo_leaves(arr, count: int, seed: int, color, alpha: float,
                  scale: float = 1.0):
    """边缘竹叶剪影（低对比装饰元素）。"""
    h, w = arr.shape[:2]
    rng = np.random.default_rng(seed)
    layer = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(layer)
    for _ in range(count):
        left = rng.random() < 0.5
        cx = rng.uniform(-0.05, 0.28) * w if left else rng.uniform(0.72, 1.05) * w
        cy = rng.uniform(0.45, 1.05) * h
        L = rng.uniform(0.07, 0.15) * w * scale
        Wd = L * rng.uniform(0.16, 0.26)
        ang = math.radians(rng.uniform(-75, 75))
        ux, uy = math.cos(ang), math.sin(ang)
        vx, vy = -uy, ux
        pts = []
        for t in np.linspace(0, 1, 18):
            px, py = (t - 0.5) * L, -Wd * math.sin(math.pi * t)
            pts.append((cx + px * ux + py * vx, cy + px * uy + py * vy))
        for t in np.linspace(1, 0, 18):
            px, py = (t - 0.5) * L, Wd * math.sin(math.pi * t)
            pts.append((cx + px * ux + py * vx, cy + px * uy + py * vy))
        d.polygon(pts, fill=int(rng.uniform(120, 210)))
    mask = np.asarray(layer.filter(ImageFilter.GaussianBlur(2.2)), np.float32) / 255.0
    return composite(arr, mask, color, alpha)


def rain_streaks(arr, count: int, seed: int, color, alpha: float):
    """细雨斜线（低对比装饰）。"""
    h, w = arr.shape[:2]
    rng = np.random.default_rng(seed)
    layer = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(layer)
    for _ in range(count):
        x = rng.uniform(0, w)
        y = rng.uniform(0, h * 0.95)
        ln = rng.uniform(h * 0.02, h * 0.06)
        ang = math.radians(rng.uniform(8, 20))
        x2 = x + ln * math.sin(ang)
        y2 = y + ln * math.cos(ang)
        d.line((x, y, x2, y2), fill=int(rng.uniform(90, 190)),
               width=1 if rng.random() < 0.7 else 2)
    mask = np.asarray(layer.filter(ImageFilter.GaussianBlur(0.2)), np.float32) / 255.0
    return composite(arr, mask, color, alpha)


def _leaf_points(cx, cy, L, Wd, ang_rad):
    ux, uy = math.cos(ang_rad), math.sin(ang_rad)
    vx, vy = -uy, ux
    pts = []
    for t in np.linspace(0, 1, 16):
        px, py = (t - 0.5) * L, -Wd * math.sin(math.pi * t)
        pts.append((cx + px * ux + py * vx, cy + px * uy + py * vy))
    for t in np.linspace(1, 0, 16):
        px, py = (t - 0.5) * L, Wd * math.sin(math.pi * t)
        pts.append((cx + px * ux + py * vx, cy + px * uy + py * vy))
    return pts


def moon_disc(arr, cx: float, cy: float, r: float, color=(1.0, 0.98, 0.92),
              alpha: float = 0.92, glow: float = 0.20):
    """明确的月盘 + 柔和月晕。"""
    h, w = arr.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    dx, dy = xx - cx * w, yy - cy * h
    d = np.sqrt(dx * dx + dy * dy)
    rp = max(r * w, 4.0)
    disc = np.clip((rp - d) / (0.12 * rp) + 0.5, 0, 1)
    arr = composite(arr, disc, color, alpha)
    arr = arr + np.exp(-(d ** 2) / (2 * (rp * 2.4) ** 2))[:, :, None] * \
        np.array(color, np.float32) * glow
    return arr


def nebula_band(arr, seed: int, angle_deg: float, color, alpha: float,
                center: float = 0.32, width: float = 0.18):
    """沿某方向的星云带（区分于满屏星云）。"""
    h, w = arr.shape[:2]
    n = fbm((h, w), 6, (4, 3), 0.6, seed)
    n = np.clip((n - 0.45) * 2.1, 0, 1)
    ang = math.radians(angle_deg)
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    xn, yn = xx / w, yy / h
    d = -(xn - 0.5) * math.sin(ang) + (yn - center) * math.cos(ang)
    band = np.exp(-(d ** 2) / (2 * width ** 2))
    return composite(arr, n * band, color, alpha)


def bamboo_grove(arr, stalks: int, seed: int, color, alpha: float,
                 leaf_scale: float = 1.0):
    """左右两侧的竹竿 + 竹叶剪影（竖向构图元素）。"""
    h, w = arr.shape[:2]
    rng = np.random.default_rng(seed)
    layer = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(layer)
    for _ in range(stalks):
        left = rng.random() < 0.5
        x0 = rng.uniform(-0.02, 0.20) * w if left else rng.uniform(0.80, 1.02) * w
        sway = rng.uniform(-0.04, 0.04) * w
        top_y = rng.uniform(0.02, 0.30) * h
        thick = int(rng.uniform(2, 6))
        pts = []
        for t in np.linspace(0, 1, 14):
            x = x0 + sway * math.sin(t * math.pi * 0.85)
            y = h - t * (h - top_y)
            pts.append((x, y))
        d.line(pts, fill=int(rng.uniform(150, 225)), width=thick)
        for _ in range(int(rng.integers(4, 9))):
            t = rng.uniform(0.45, 0.98)
            x = x0 + sway * math.sin(t * math.pi * 0.85)
            y = h - t * (h - top_y)
            L = rng.uniform(0.04, 0.085) * w * leaf_scale
            ang = math.radians(rng.uniform(-80, 80))
            d.polygon(_leaf_points(x, y, L, L * rng.uniform(0.16, 0.24), ang),
                      fill=int(rng.uniform(130, 200)))
    mask = np.asarray(layer.filter(ImageFilter.GaussianBlur(1.6)), np.float32) / 255.0
    return composite(arr, mask, color, alpha)


def bokeh_lights(arr, spots, seed: int, color, alpha: float):
    """柔焦光斑（雨夜街灯）。"""
    h, w = arr.shape[:2]
    layer = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(layer)
    for (cx, cy, r) in spots:
        d.ellipse(((cx - r) * w, (cy - r) * h, (cx + r) * w, (cy + r) * h),
                  fill=255)
    mask = np.asarray(layer.filter(ImageFilter.GaussianBlur(28)), np.float32) / 255.0
    return composite(arr, mask, color, alpha)


def ridge_line(arr, top: np.ndarray, color, alpha: float, width: float = 1.4):
    """山脊亮边（月光轮廓）。"""
    h, w = arr.shape[:2]
    yy = np.mgrid[0:h, 0:w][0].astype(np.float32)
    m = np.exp(-((yy - top[None, :]) ** 2) / (2 * width ** 2))
    return arr + (m * alpha)[:, :, None] * np.array(color, np.float32)


def wood_field(h: int, w: int, seed: int, rings: float = 22) -> np.ndarray:
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    warp = fbm((h, w), 3, (3, 3), 0.6, seed)
    v = (xx * 0.85 + yy * 0.15) / w * rings + warp * 2.6
    ring = 0.5 + 0.5 * np.sin(v * 2 * math.pi)
    fine = fbm((h, w), 4, (70, 70), 0.5, seed + 1)
    return np.clip(0.55 * ring + 0.25 * fine + 0.2, 0, 1)


def folds(arr, lines, seed: int):
    """柔和折痕（羊皮纸/纸的褶）：走向带轻微抖动，避免尺子画线感。"""
    h, w = arr.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    wob = fbm((h, w), 4, (4, 4), 0.6, seed) - 0.5
    for i, (off, ang_deg, width, alpha) in enumerate(lines):
        ang = math.radians(ang_deg)
        dist = (xx * math.cos(ang) + yy * math.sin(ang)) / w - off
        dist = dist + wob * 0.018
        m = np.exp(-(dist ** 2) / (2 * width ** 2))
        arr = composite(arr, m, (0.62, 0.52, 0.38), alpha)
        m2 = np.exp(-(((dist - width * 1.6) ** 2) / (2 * (width * 0.55) ** 2)))
        arr = arr + (m2 * 0.018)[:, :, None]
    return arr


def edge_wear(arr, strength: float, seed: int, color=(0.45, 0.33, 0.2)):
    h, w = arr.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    xn = np.minimum(xx, w - 1 - xx) / w
    yn = np.minimum(yy, h - 1 - yy) / h
    edge = np.minimum(xn, yn) / 0.5
    wob = fbm((h, w), 4, (8, 8), 0.6, seed)
    m = np.clip((0.06 + (wob - 0.5) * 0.05 - edge) / 0.06, 0, 1)
    return composite(arr, m, color, strength)


def chroma_noise(arr, amount: float, seed: int) -> np.ndarray:
    rng = np.random.default_rng(seed)
    h, w = arr.shape[:2]
    return np.clip(arr + rng.normal(0, amount, (h, w, 3)).astype(np.float32), 0, 1)


def apply_material(arr, cfg) -> np.ndarray:
    h, w = arr.shape[:2]
    seed = cfg["seed"]
    tooth = material_tooth(h, w, seed)
    if cfg.get("weave"):
        wv = weave_field(h, w, cfg.get("weave_fx", 80), cfg.get("weave_fy", 130), seed + 9)
        tooth = np.clip(tooth * (0.35 + wv * 0.9), 0, 1)
    arr = arr * (1.0 + (tooth[:, :, None] - 0.5) * cfg.get("tooth", 0.14))
    if cfg.get("relief"):
        arr = relief(arr, tooth, cfg["relief"])
    if cfg.get("stains"):
        arr = stains(arr, cfg["stains"], seed)
    if cfg.get("specks"):
        arr = specks(arr, cfg["specks"], seed + 4, alpha=cfg.get("speck_alpha", 0.10))
    if cfg.get("chroma"):
        arr = chroma_noise(arr, cfg["chroma"], seed + 7)
    if cfg.get("edge"):
        arr = edge_wear(arr, cfg["edge"], seed + 8)
    if cfg.get("grain"):
        rng = np.random.default_rng(seed + 5)
        arr = arr + rng.normal(0, cfg["grain"], (h, w, 1)).astype(np.float32)
        arr = soften(arr, 0.5)
    return arr


# ---------------------------------------------------------------- 场景构建

def build_paper(cfg) -> np.ndarray:
    arr = gradient(cfg["stops"], H, W)
    if cfg.get("light"):
        cx, cy, rx, ry, color, inten = cfg["light"]
        arr = arr + field((H, W), cx, cy, rx, ry)[:, :, None] * np.array(color, np.float32) * inten
    if cfg.get("nebula"):
        arr = nebula(arr, cfg["seed"] + 11, cfg["nebula_color"], cfg.get("nebula_alpha", 0.14))
    if cfg.get("clouds"):
        arr = cloud_streaks(arr, cfg["seed"] + 14, cfg.get("cloud_color", (1.0, 1.0, 0.98)),
                            cfg.get("cloud_alpha", 0.10))
    if cfg.get("folds"):
        arr = folds(arr, cfg["folds"], cfg["seed"] + 12)
    if cfg.get("bamboo"):
        arr = bamboo_leaves(arr, cfg["bamboo"], cfg["seed"] + 13,
                            cfg.get("bamboo_color", (0.45, 0.55, 0.4)),
                            cfg.get("bamboo_alpha", 0.06))
    return apply_material(arr, cfg)


def build_ink(cfg) -> np.ndarray:
    arr = gradient(cfg["stops"], H, W)
    if cfg.get("light"):
        cx, cy, rx, ry, color, inten = cfg["light"]
        arr = arr + field((H, W), cx, cy, rx, ry)[:, :, None] * np.array(color, np.float32) * inten
    for layer in cfg.get("hills", []):
        curve = ridge_curve(W, cfg["seed"] + layer["seed_off"], layer.get("octaves", 4))
        top = (layer["base"] * H) - layer["amp"] * H * (0.5 + 0.5 * curve)
        yy = np.mgrid[0:H, 0:W][0].astype(np.float32)
        mask = (yy >= top[None, :]).astype(np.float32)
        mask = blur_mask(mask, layer.get("blur", 12))
        # 山体带竖向渐变，越往下越实
        depth = np.clip((yy - top[None, :]) / (0.3 * H), 0, 1)
        arr = arr * (1 - (mask * layer["alpha"])[:, :, None]) + \
            np.array(layer["color"], np.float32) * (mask * layer["alpha"])[:, :, None]
        arr = composite(arr, mask * depth * 0.35, layer["color"], 0.25)
    arr = apply_material(arr, cfg)
    return soften(arr, cfg.get("final_blur", 0.0)) if cfg.get("final_blur") else arr


def build_beach(cfg) -> np.ndarray:
    arr = gradient(cfg["stops"], H, W)
    h, w = H, W
    # 海面：柔和上沿 + 横向明暗
    curve = ridge_curve(w, cfg["seed"] + 2, 3)
    y0 = (cfg["horizon"] * h + 0.006 * h * curve)[None, :]
    yy = np.mgrid[0:h, 0:w][0].astype(np.float32)
    sea = np.clip((yy - y0) / (0.05 * h) + 0.35, 0, 1)
    sea *= np.clip((1.02 * h - yy) / (0.30 * h), 0, 1)
    arr = composite(arr, sea * 0.85, cfg["sea_color"], cfg.get("sea_alpha", 0.45))
    # 水面横条纹反光
    refl = (0.5 + 0.5 * np.sin(yy / h * 220 + fbm((h, w), 2, (20, 6), 0.6, cfg["seed"]) * 6))
    arr = arr + (refl * sea)[:, :, None] * 0.02
    # 太阳光晕
    arr = arr + field((h, w), cfg.get("sun_x", 0.5), 0.62, 0.6, 0.4, 2.2)[:, :, None] * \
        np.array(cfg.get("sun_color", (1.0, 0.94, 0.82)), np.float32) * cfg.get("sun", 0.12)
    return apply_material(arr, cfg)


def build_night(cfg) -> np.ndarray:
    arr = gradient(cfg["stops"], H, W)
    h, w = H, W
    if cfg.get("wood"):
        arr = arr * (0.72 + wood_field(h, w, cfg["seed"] + 2,
                                      cfg.get("wood_rings", 22))[:, :, None] * 0.5)
    if cfg.get("nebula"):
        arr = nebula(arr, cfg["seed"] + 11,
                     cfg.get("nebula_color", (0.35, 0.45, 0.75)),
                     cfg.get("nebula_alpha", 0.22))
    if cfg.get("nebula_band"):
        ang, center, width, color, alpha = cfg["nebula_band"]
        arr = nebula_band(arr, cfg["seed"] + 15, ang, color, alpha, center, width)
    if cfg.get("clouds"):
        arr = cloud_streaks(arr, cfg["seed"] + 14,
                            cfg.get("cloud_color", (0.5, 0.55, 0.65)),
                            cfg.get("cloud_alpha", 0.16),
                            cfg.get("cloud_y0", 0.25))
    if cfg.get("light"):
        cx, cy, rx, ry, color, inten = cfg["light"]
        arr = arr + field((h, w), cx, cy, rx, ry, power=2.0)[:, :, None] * \
            np.array(color, np.float32) * inten
    if cfg.get("moon"):
        mx, my, mr, inten = cfg["moon"]
        arr = arr + field((h, w), mx, my, mr, mr, power=2.2)[:, :, None] * \
            np.array((0.95, 0.96, 1.0), np.float32) * inten
    if cfg.get("moon_disc"):
        mx, my, mr, alpha, glow = cfg["moon_disc"]
        arr = moon_disc(arr, mx, my, mr, alpha=alpha, glow=glow)
    # 稀疏星点
    if cfg.get("stars"):
        rng = np.random.default_rng(cfg["seed"] + 31)
        yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
        for _ in range(cfg["stars"]):
            cx, cy = rng.uniform(0, w), rng.uniform(0, h * cfg.get("star_max_y", 0.8))
            r = rng.uniform(0.8, 2.4)
            b = rng.uniform(0.15, 0.5)
            d2 = ((xx - cx) ** 2 + (yy - cy) ** 2) / (2 * r * r)
            arr = arr + np.exp(-d2)[:, :, None] * b * np.array((0.85, 0.9, 1.0), np.float32)
    for layer in cfg.get("hills", []):
        curve = ridge_curve(w, cfg["seed"] + layer["seed_off"], layer.get("octaves", 4))
        top = (layer["base"] * h) - layer["amp"] * h * (0.5 + 0.5 * curve)
        yy = np.mgrid[0:h, 0:w][0].astype(np.float32)
        mask = blur_mask((yy >= top[None, :]).astype(np.float32), layer.get("blur", 10))
        arr = composite(arr, mask, layer["color"], layer["alpha"])
        if layer.get("rim"):
            arr = ridge_line(arr, top, layer.get("rim_color", (0.65, 0.72, 0.85)),
                             layer["rim"], layer.get("rim_width", 1.4))
    if cfg.get("mist"):
        top, bottom, color, alpha = cfg["mist"]
        arr = composite(arr, hband(h, w, top, bottom, 0.06, cfg["seed"] + 17, 0.02),
                        color, alpha)
    if cfg.get("bamboo_grove"):
        arr = bamboo_grove(arr, cfg["bamboo_grove"], cfg["seed"] + 19,
                           cfg.get("bamboo_color", (0.10, 0.20, 0.14)),
                           cfg.get("bamboo_alpha", 0.7),
                           cfg.get("bamboo_scale", 1.0))
    if cfg.get("bamboo"):
        arr = bamboo_leaves(arr, cfg["bamboo"], cfg["seed"] + 13,
                            cfg.get("bamboo_color", (0.10, 0.16, 0.12)),
                            cfg.get("bamboo_alpha", 0.35))
    if cfg.get("bokeh"):
        arr = bokeh_lights(arr, cfg["bokeh"], cfg["seed"] + 20,
                           cfg.get("bokeh_color", (1.0, 0.82, 0.55)),
                           cfg.get("bokeh_alpha", 0.14))
    if cfg.get("rain"):
        arr = rain_streaks(arr, cfg["rain"], cfg["seed"] + 18,
                           cfg.get("rain_color", (0.7, 0.75, 0.85)),
                           cfg.get("rain_alpha", 0.10))
    arr = apply_material(arr, cfg)
    return arr


def build_ruled(cfg) -> np.ndarray:
    arr = gradient(cfg["stops"], H, W)
    h, w = H, W
    yy, xx = np.mgrid[0:h, 0:w]
    period = cfg.get("period", 96)
    d = np.abs(((yy + period / 2) % period) - period / 2)
    jit = fbm((h, w), 3, (h // 30, w // 30), 0.6, cfg["seed"] + 2)
    line = np.clip(1.0 - d, 0, 1) * (0.55 + 0.9 * jit)
    if cfg.get("grid"):
        dx = np.abs(((xx + period / 2) % period) - period / 2)
        line = np.maximum(line, np.clip(1.0 - dx, 0, 1) * (0.55 + 0.9 * jit) * 0.9)
    arr = composite(arr, line, cfg.get("line_color", (0.72, 0.75, 0.78)),
                    cfg.get("line_alpha", 0.30))
    return apply_material(arr, cfg)


# ---------------------------------------------------------------- 预设

def P(name, kind="paper", **kw):
    return {"name": name, "kind": kind, **kw}


C = lambda hx: tuple(int(hx[i:i + 2], 16) / 255.0 for i in (1, 3, 5))  # noqa: E731

PRESETS: list[dict] = [
    # 深夜蓝：密集星空 + 斜向星云带
    P("深夜蓝", kind="night", seed=401,
      stops=[(0.0, C("#070F1C")), (0.5, C("#0A1730")), (1.0, C("#060C16"))],
      tooth=0.05, grain=0.004, vignette=0.16,
      nebula_band=(32, 0.30, 0.20, (0.32, 0.44, 0.82), 0.34),
      stars=420, star_max_y=0.95,
      hills=[{"base": 0.96, "amp": 0.03, "color": C("#04080F"), "alpha": 0.9,
              "blur": 12, "seed_off": 5}]),

    # 2 羊皮纸：唯一一张，做旧、折痕、斑驳、边缘磨损
    P("羊皮纸", seed=302,
      stops=[(0.0, C("#E9D6B1")), (0.5, C("#E2CBA2")), (1.0, C("#D5B98C"))],
      tooth=0.20, relief=0.07, specks=100, speck_alpha=0.13,
      folds=[(0.32, 68, 0.014, 0.06), (0.64, 112, 0.010, 0.045)],
      stains=[(0.3, 0.25, 0.55, 0.4, C("#C9A877"), 0.12),
              (0.75, 0.7, 0.5, 0.45, C("#D6B98B"), 0.10),
              (0.55, 0.4, 0.3, 0.3, C("#C7A472"), 0.08)],
      chroma=0.003, grain=0.005, edge=0.16, vignette=0.12,
      light=(0.35, 0.3, 0.8, 0.7, (1.0, 0.96, 0.86), 0.08)),

    # 墨绿夜：左右竹竿 + 竹叶剪影
    P("墨绿夜", kind="night", seed=402,
      stops=[(0.0, C("#0B1A12")), (0.55, C("#10241A")), (1.0, C("#091410"))],
      tooth=0.07, grain=0.004, vignette=0.14,
      bamboo_grove=16, bamboo_color=(0.08, 0.18, 0.12), bamboo_alpha=0.95,
      bamboo_scale=1.0,
      mist=(0.86, 0.98, (0.14, 0.26, 0.19), 0.28)),

    # 月夜：角落小淡月 + 山峦剪影（不抢正文）
    P("月夜", kind="night", seed=403,
      stops=[(0.0, C("#0B1522")), (0.55, C("#101E2E")), (1.0, C("#081019"))],
      tooth=0.05, grain=0.004, vignette=0.15,
      moon_disc=(0.16, 0.12, 0.032, 0.50, 0.10),
      mist=(0.72, 0.9, (0.22, 0.30, 0.42), 0.26),
      hills=[{"base": 0.82, "amp": 0.07, "color": C("#0A131D"), "alpha": 0.80,
              "blur": 12, "seed_off": 9},
             {"base": 0.95, "amp": 0.04, "color": C("#050B11"), "alpha": 0.92,
              "blur": 8, "seed_off": 4}]),

    # 5 磨砂白：带柔光与云斑的磨砂白
    P("磨砂白", seed=305,
      stops=[(0.0, C("#F5F5F2")), (0.5, C("#F0F0EC")), (1.0, C("#EAEAE5"))],
      tooth=0.10, relief=0.03, grain=0.005, chroma=0.0015,
      nebula_color=(0.94, 0.94, 0.92), nebula_alpha=0.14,
      stains=[(0.7, 0.22, 0.5, 0.4, (0.97, 0.97, 0.95), 0.10)],
      edge=0.03, vignette=0.04,
      light=(0.25, 0.15, 0.75, 0.55, (1.0, 1.0, 0.99), 0.10)),

    # 6 护眼绿：鼠尾草绿 + 边缘竹叶淡影
    P("护眼绿", seed=306,
      stops=[(0.0, C("#E4ECD7")), (0.5, C("#DAE5C9")), (1.0, C("#CDD9BB"))],
      tooth=0.17, relief=0.05,
      bamboo=7, bamboo_color=(0.35, 0.48, 0.32), bamboo_alpha=0.07,
      stains=[(0.3, 0.35, 0.6, 0.5, C("#C6D4B0"), 0.12),
              (0.75, 0.7, 0.5, 0.45, C("#CBd8B6"), 0.09)],
      chroma=0.002, grain=0.004, edge=0.05, vignette=0.05,
      light=(0.25, 0.18, 0.8, 0.6, (0.96, 1.0, 0.9), 0.08)),

    # 夜雨：细雨 + 远处暖色街灯
    P("夜雨", kind="night", seed=404,
      stops=[(0.0, C("#151A22")), (0.55, C("#1A212B")), (1.0, C("#11161D"))],
      tooth=0.06, grain=0.005, vignette=0.14,
      rain=700, rain_color=(0.72, 0.80, 0.94), rain_alpha=0.20,
      bokeh=[(0.18, 0.80, 0.030), (0.42, 0.86, 0.022), (0.74, 0.78, 0.026),
             (0.88, 0.90, 0.018)],
      bokeh_color=(1.0, 0.80, 0.52), bokeh_alpha=0.16,
      mist=(0.84, 0.98, (0.22, 0.26, 0.34), 0.24),
      hills=[{"base": 0.97, "amp": 0.02, "color": C("#0A0E13"), "alpha": 0.8,
              "blur": 12, "seed_off": 7}]),

    # 8 暖阳：暖米色晨光
    P("暖阳", seed=308,
      stops=[(0.0, C("#FCF3E5")), (0.5, C("#F8EAD8")), (1.0, C("#F2DDC7"))],
      tooth=0.12, relief=0.035, specks=30, speck_alpha=0.05,
      chroma=0.002, grain=0.003, edge=0.05, vignette=0.04,
      light=(0.72, 0.12, 0.6, 0.4, (1.0, 0.88, 0.72), 0.16)),

    # 9 海天：柔和海岸线
    P("海天", kind="beach", seed=309,
      stops=[(0.0, C("#F6EBD8")), (0.55, C("#F2E3CD")), (0.88, C("#E9D6B9")),
             (1.0, C("#DCC7A6"))],
      horizon=0.80, sea_color=C("#BFD6DA"), sea_alpha=0.45,
      sun_x=0.5, sun=0.14, tooth=0.10, relief=0.03,
      chroma=0.002, grain=0.004, edge=0.05, vignette=0.05),

    # 10 水墨：宣纸上的墨色远山
    P("水墨", kind="ink", seed=310,
      stops=[(0.0, C("#F5F4EF")), (0.62, C("#F0EFE8")), (1.0, C("#E8E7DF"))],
      tooth=0.15, relief=0.05, specks=35, speck_alpha=0.05,
      chroma=0.002, grain=0.003, edge=0.05, vignette=0.05,
      hills=[{"base": 0.66, "amp": 0.10, "color": C("#C3CBCE"), "alpha": 0.24,
              "blur": 20, "seed_off": 1},
             {"base": 0.79, "amp": 0.09, "color": C("#98A5AA"), "alpha": 0.28,
              "blur": 13, "seed_off": 6},
             {"base": 0.91, "amp": 0.07, "color": C("#67757C"), "alpha": 0.30,
              "blur": 8, "seed_off": 12}]),

    # 11 远山：更淡的雾气山峦
    P("远山", kind="ink", seed=311,
      stops=[(0.0, C("#F7F5EE")), (0.65, C("#F2F0E7")), (1.0, C("#EBE8DD"))],
      tooth=0.13, relief=0.04,
      chroma=0.002, grain=0.003, edge=0.04, vignette=0.04,
      hills=[{"base": 0.72, "amp": 0.08, "color": C("#D4DADD"), "alpha": 0.22,
              "blur": 24, "seed_off": 2},
             {"base": 0.85, "amp": 0.07, "color": C("#B7C1C5"), "alpha": 0.24,
              "blur": 16, "seed_off": 7}]),

    # 12 星夜：深蓝星空
    P("星夜", kind="night", seed=312,
      stops=[(0.0, C("#0C131E")), (0.55, C("#111C2A")), (1.0, C("#0A1119"))],
      tooth=0.06, grain=0.004, vignette=0.16, stars=170, star_max_y=0.7,
      light=(0.78, 0.16, 0.42, 0.30, (0.55, 0.68, 0.95), 0.12),
      hills=[{"base": 0.90, "amp": 0.05, "color": C("#070C13"), "alpha": 0.85,
              "blur": 10, "seed_off": 3}]),

    # 云夜：暗夜云层（无星无月，不抢正文）
    P("云夜", kind="night", seed=313,
      stops=[(0.0, C("#1A2433")), (0.55, C("#222F42")), (1.0, C("#141C28"))],
      tooth=0.07, grain=0.004, vignette=0.12,
      clouds=True, cloud_color=(0.46, 0.53, 0.66), cloud_alpha=0.20,
      cloud_y0=0.02,
      mist=(0.82, 0.98, (0.24, 0.30, 0.40), 0.22)),

    # 14 横线：浅色横线纸
    P("横线", kind="ruled", seed=314,
      stops=[(0.0, C("#FBF8F0")), (0.5, C("#F7F3E9")), (1.0, C("#F2EDE1"))],
      period=96, line_color=C("#BEC3C9"), line_alpha=0.40,
      tooth=0.10, relief=0.03, grain=0.003, edge=0.03, vignette=0.04),
]

BUILDERS = {
    "paper": build_paper,
    "ink": build_ink,
    "beach": build_beach,
    "night": build_night,
    "ruled": build_ruled,
}


# ---------------------------------------------------------------- 编码

def _rel_luminance(rgb01: np.ndarray) -> np.ndarray:
    lin = np.where(rgb01 <= 0.04045, rgb01 / 12.92,
                   ((rgb01 + 0.055) / 1.055) ** 2.4)
    return 0.2126 * lin[..., 0] + 0.7152 * lin[..., 1] + 0.0722 * lin[..., 2]


def contrast_stats(arr: np.ndarray, dark: bool) -> dict:
    lum = _rel_luminance(np.clip(arr, 0, 1))
    ref = 1.0 if dark else 0.0
    ratio = (np.maximum(lum, ref) + 0.05) / (np.minimum(lum, ref) + 0.05)
    return {"lum_mean": round(float(lum.mean()), 4),
            "lum_p05": round(float(np.percentile(lum, 5)), 4),
            "lum_p95": round(float(np.percentile(lum, 95)), 4),
            "contrast_min": round(float(ratio.min()), 2)}


def encode_jpeg(arr: np.ndarray, max_bytes: int) -> tuple[bytes, int]:
    img = Image.fromarray((np.clip(arr, 0, 1) * 255).astype(np.uint8), "RGB")
    data = b""
    q = 64
    for q in (88, 84, 80, 76, 72, 68, 64, 60):
        buf = io.BytesIO()
        img.save(buf, "JPEG", quality=q, optimize=True, progressive=True,
                 subsampling=2)
        data = buf.getvalue()
        if len(data) <= max_bytes:
            return data, q
    return data, q


def _json_ready(v):
    if isinstance(v, tuple):
        return [_json_ready(x) for x in v]
    if isinstance(v, list):
        return [_json_ready(x) for x in v]
    return v


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default="output/read_bg_preview")
    ap.add_argument("--preset", default=None)
    ap.add_argument("--ext", default=".jpg")
    ap.add_argument("--max-bytes", type=int, default=MAX_BYTES)
    args = ap.parse_args()

    out = Path(args.out_dir)
    out.mkdir(parents=True, exist_ok=True)
    manifest_path = out / "manifest.json"
    old = []
    if manifest_path.exists():
        try:
            old = json.loads(manifest_path.read_text(encoding="utf-8"))
        except Exception:
            old = []
    by_file = {m["file"]: m for m in old}

    vision = dict(vignette=0.06)
    for cfg0 in PRESETS:
        cfg = {**vision, **cfg0}
        if args.preset and cfg["name"] != args.preset:
            continue
        arr = BUILDERS[cfg["kind"]](cfg)
        arr = np.clip(arr, 0, 1)
        if cfg.get("vignette"):
            h, w = arr.shape[:2]
            yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
            xn = (xx / w - 0.5) * 2
            yn = (yy / h - 0.5) * 2
            r = np.sqrt(xn * xn + yn * yn) / math.sqrt(2)
            arr = arr * (1.0 - cfg["vignette"] * (r ** 1.7))[:, :, None]
        arr = np.clip(arr, 0, 1)
        dark = cfg["kind"] == "night"
        stats = contrast_stats(arr, dark)
        data, q = encode_jpeg(arr, args.max_bytes)
        fname = f"{cfg['name']}{args.ext}"
        (out / fname).write_bytes(data)
        by_file[fname] = {
            "file": fname, "name": cfg["name"], "w": W, "h": H, "quality": q,
            "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
            "dark": dark, "kind": cfg["kind"], **stats,
        }
        print(f"{fname:<8} {W}x{H} q{q} {len(data)/1024:6.1f}KB "
              f"L={stats['lum_mean']:.3f} Cmin={stats['contrast_min']:.2f}")

    items = list(by_file.values())
    manifest_path.write_text(
        json.dumps(items, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"manifest: {manifest_path} ({len(items)} items)")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""为阅读页背景候选图生成预览：拼版图 + HTML 画廊。

用法：
    python tools/read-bg/build_preview_gallery.py \
        --dir output/read_bg_preview
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

FONT_CANDIDATES = [
    r"C:\Windows\Fonts\msyh.ttc",
    r"C:\Windows\Fonts\msyhbd.ttc",
    r"C:\Windows\Fonts\simhei.ttf",
    r"C:\Windows\Fonts\simsun.ttc",
]


def load_font(size: int):
    for p in FONT_CANDIDATES:
        if Path(p).exists():
            try:
                return ImageFont.truetype(p, size)
            except Exception:
                continue
    return ImageFont.load_default()


def build_sheet(items: list[dict], out: Path, cols: int = 5,
                thumb_w: int = 260, label_h: int = 46) -> None:
    thumb_h = int(thumb_w * 2400 / 1080)
    rows = (len(items) + cols - 1) // cols
    pad, gap = 24, 16
    sheet_w = pad * 2 + cols * thumb_w + (cols - 1) * gap
    sheet_h = pad * 2 + rows * (thumb_h + label_h) + (rows - 1) * gap
    sheet = Image.new("RGB", (sheet_w, sheet_h), (250, 250, 250))
    draw = ImageDraw.Draw(sheet)
    title_font = load_font(24)
    stat_font = load_font(16)
    for i, it in enumerate(items):
        r, c = divmod(i, cols)
        x = pad + c * (thumb_w + gap)
        y = pad + r * (thumb_h + label_h + gap)
        img = Image.open(it["path"]).convert("RGB").resize(
            (thumb_w, thumb_h), Image.LANCZOS)
        sheet.paste(img, (x, y))
        draw.rectangle([x, y, x + thumb_w - 1, y + thumb_h - 1],
                       outline=(210, 210, 210))
        draw.text((x + 2, y + thumb_h + 4), it["name"], fill=(20, 20, 20),
                  font=title_font)
        draw.text((x + 2, y + thumb_h + 24),
                  f"{it['bytes']/1024:.0f}KB  L{it['lum_mean']:.2f}",
                  fill=(110, 110, 110), font=stat_font)
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out, "JPEG", quality=90)
    print(f"sheet: {out} ({sheet_w}x{sheet_h})")


def build_html(items: list[dict], out: Path) -> None:
    cards = []
    for it in items:
        dark = " dark" if it.get("dark") else ""
        cards.append(f"""
    <figure class="card{dark}">
      <img src="{it['file']}" alt="{it['name']}" loading="lazy">
      <figcaption>
        <b>{it['name']}</b>
        <span>{it['w']}×{it['h']} · {it['bytes']/1024:.0f}KB · 亮度 {it['lum_mean']:.2f} · 对比 {it['contrast_min']:.1f}</span>
      </figcaption>
    </figure>""")
    html = f"""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>阅读页背景候选图预览</title>
<style>
  :root {{ color-scheme: light; }}
  * {{ box-sizing: border-box; }}
  body {{ margin:0; padding:28px; background:#f6f6f4; color:#1d1d1f;
        font-family:-apple-system,"Segoe UI","Microsoft YaHei",sans-serif; }}
  header {{ max-width:1500px; margin:0 auto 22px; }}
  h1 {{ font-size:22px; margin:0 0 6px; }}
  p.sub {{ margin:0; color:#666; font-size:13px; }}
  .grid {{ max-width:1500px; margin:0 auto; display:grid; gap:20px;
          grid-template-columns:repeat(auto-fill,minmax(190px,1fr)); }}
  .card {{ margin:0; background:#fff; border-radius:14px; overflow:hidden;
          box-shadow:0 1px 2px rgba(0,0,0,.06),0 8px 24px rgba(0,0,0,.05); }}
  .card img {{ display:block; width:100%; aspect-ratio:9/20; object-fit:cover; }}
  .card figcaption {{ padding:10px 12px 12px; display:flex; flex-direction:column; gap:4px; }}
  .card b {{ font-size:14px; }}
  .card span {{ font-size:11px; color:#777; }}
</style></head>
<body>
<header>
  <h1>阅读页背景候选图（1080×2400，单张 ≤250KB）</h1>
  <p class="sub">原图保留（午后沙滩 / 宁静夜色 / 山水墨影 / 山水画 / 明媚倾城 / 深宫魅影 / 清新时光 / 边彩画布）
  + 新生成补充（护眼绿 / 羊皮纸 / 磨砂白 / 云夜 / 深夜蓝 / 墨绿夜 / 月夜 / 夜雨），羊皮纸只保留 1 张。
  亮度 L 越接近 0.5~0.8 越柔和；对比度 ≥4.5 表示与正文黑字/夜读白字对比足够。</p>
</header>
<div class="grid">{''.join(cards)}
</div>
</body></html>"""
    out.write_text(html, encoding="utf-8")
    print(f"html: {out}")


ALIASES = [
    ("午后沙滩", "海天"), ("宁静夜色", "星夜"), ("山水墨影", "水墨"),
    ("山水画", "远山"), ("护眼漫绿", "护眼绿"), ("新羊皮纸", "羊皮纸"),
    ("明媚倾城", "暖阳"), ("深宫魅影", "墨夜"), ("清新时光", "雾青"),
    ("羊皮纸1", "羊皮纸"), ("羊皮纸2", "羊皮纸"), ("羊皮纸3", "羊皮纸"),
    ("羊皮纸4", "羊皮纸"), ("边彩画布", "磨砂白"), ("麻纹灰", "亚麻灰"),
]


def _rel(path: Path) -> str:
    return path.as_posix()


def build_compare(new_dir: Path, orig_dir: Path, out: Path) -> None:
    import shutil
    orig_copy = new_dir / "orig"
    orig_copy.mkdir(exist_ok=True)
    rows = []
    for old, new in ALIASES:
        old_p = orig_dir / f"{old}.jpg"
        new_p = new_dir / f"{new}.jpg"
        if not old_p.exists() or not new_p.exists():
            continue
        dst = orig_copy / f"{old}.jpg"
        if not dst.exists():
            shutil.copy2(old_p, dst)
        rows.append(f"""
    <div class="row">
      <figure><img src="orig/{old}.jpg" loading="lazy"><figcaption>原：{old}</figcaption></figure>
      <div class="arrow">→</div>
      <figure><img src="{new}.jpg" loading="lazy"><figcaption>新：{new}</figcaption></figure>
    </div>""")
    html = f"""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>阅读背景新旧对比</title>
<style>
  body {{ margin:0; padding:28px; background:#f6f6f4; color:#1d1d1f;
        font-family:-apple-system,"Segoe UI","Microsoft YaHei",sans-serif; }}
  h1 {{ font-size:22px; max-width:1080px; margin:0 auto 6px; }}
  p.sub {{ max-width:1080px; margin:0 auto 22px; color:#666; font-size:13px; }}
  .wrap {{ max-width:1080px; margin:0 auto; display:flex; flex-direction:column; gap:18px; }}
  .row {{ display:grid; grid-template-columns:1fr 36px 1fr; align-items:center; gap:10px; }}
  figure {{ margin:0; background:#fff; border-radius:12px; overflow:hidden;
           box-shadow:0 6px 20px rgba(0,0,0,.06); }}
  img {{ display:block; width:100%; aspect-ratio:9/20; object-fit:cover; }}
  figcaption {{ padding:8px 10px; font-size:12px; color:#666; }}
  .arrow {{ text-align:center; color:#999; font-size:20px; }}
</style></head><body>
<h1>阅读页背景：原图 → 新图</h1>
<p class="sub">左侧为仓库现有 assets/bg 原图，右侧为本次生成的新图；羊皮纸 4 张合并为 1 张。</p>
<div class="wrap">{''.join(rows)}</div>
</body></html>"""
    out.write_text(html, encoding="utf-8")
    print(f"compare: {out}")


OLD_KEEP = ["午后沙滩", "宁静夜色", "山水墨影", "山水画", "明媚倾城",
            "深宫魅影", "清新时光", "边彩画布"]
NEW_USE = ["护眼绿", "羊皮纸", "磨砂白", "云夜",
           "深夜蓝", "墨绿夜", "月夜", "夜雨"]
DARK_NAMES = {"宁静夜色", "深宫魅影", "云夜", "深夜蓝", "墨绿夜", "月夜", "夜雨"}


def _stats(path: Path, dark: bool) -> dict:
    import numpy as np
    img = Image.open(path).convert("RGB")
    a = np.asarray(img, np.float32) / 255.0
    lin = np.where(a <= 0.04045, a / 12.92, ((a + 0.055) / 1.055) ** 2.4)
    lum = 0.2126 * lin[..., 0] + 0.7152 * lin[..., 1] + 0.0722 * lin[..., 2]
    ref = 1.0 if dark else 0.0
    ratio = (np.maximum(lum, ref) + 0.05) / (np.minimum(lum, ref) + 0.05)
    return {"w": img.width, "h": img.height, "bytes": path.stat().st_size,
            "lum_mean": round(float(lum.mean()), 4),
            "contrast_min": round(float(ratio.min()), 2),
            "dark": dark}


def stage_final(new_dir: Path, orig_dir: Path, out_dir: Path) -> None:
    import shutil
    out_dir.mkdir(parents=True, exist_ok=True)
    items = []
    for name in OLD_KEEP:
        src = orig_dir / f"{name}.jpg"
        if not src.exists():
            continue
        dst = out_dir / f"{name}.jpg"
        shutil.copy2(src, dst)
        items.append({"name": name, "file": dst.name, "path": dst,
                      **_stats(dst, name in DARK_NAMES)})
    for name in NEW_USE:
        src = new_dir / f"{name}.jpg"
        if not src.exists():
            continue
        dst = out_dir / f"{name}.jpg"
        shutil.copy2(src, dst)
        items.append({"name": name, "file": dst.name, "path": dst,
                      **_stats(dst, name in DARK_NAMES)})
    # 旧的/新图混排：按 流程顺序 = 先老后新
    build_sheet(items, out_dir / "contact_sheet.jpg", cols=4)
    build_html(items, out_dir / "index.html")
    print(f"final: {out_dir} ({len(items)} items)")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="output/read_bg_preview")
    ap.add_argument("--orig-dir", default="app/src/main/assets/bg")
    ap.add_argument("--final", action="store_true", help="按最终采用名单混排")
    args = ap.parse_args()
    d = Path(args.dir)
    if args.final:
        stage_final(d.resolve(), Path(args.orig_dir).resolve(),
                    Path("output/read_bg_final"))
        return
    manifest = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
    items = []
    for m in manifest:
        p = d / m["file"]
        if p.exists():
            items.append({**m, "name": Path(m["file"]).stem, "path": p})
    build_sheet(items, d / "contact_sheet.jpg")
    build_html(items, d / "index.html")
    build_compare(d.resolve(), Path(args.orig_dir).resolve(), d / "compare.html")


if __name__ == "__main__":
    main()

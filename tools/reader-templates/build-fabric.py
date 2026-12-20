#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""打包「绒绒布艺」阅读页主题：可评审源文件 + 真实图片素材 → readerTemplate.json。

机制照抄 build-dungeon-hud.py（同一套门禁口径）：
  · 素材按 data: URI 内联（走 CSS 变量单源 ⇒ 登记数 == 内联数）；
  · 构建期自检预算（元素 / keyframes / animation / vh / 字段白名单 / 登记闭合 / 占位符），
    超限 fail-fast；
  · 产出 sources.json（登记与内联 SHA 双向闭合）+ 离线预览页。

与 dungeon-hud 的差异：布艺主题无精灵表/角色动画，使用 8 张从用户参考图
纯净区域生成的日/夜/水墨屏材质图；产出到 `output/reader-themes/`，
不写 app/src/main/assets，避免砍/加内置主题连带红 5 个 Kotlin 测试。

用法：
    ai_tests\\venv\\Scripts\\python.exe tools/reader-templates/prepare-fabric-assets.py
    ai_tests\\venv\\Scripts\\python.exe tools/reader-templates/build-fabric.py
"""
import base64
import hashlib
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = HERE / "fabric"
ASSETS = SOURCE / "assets"
REPO = HERE.parents[1]
THEME_ID = "fabric-warm"
THEME_NAME = "绒绒布艺"
DEST = REPO / "output" / "reader-themes" / THEME_ID
PREVIEW = REPO / "output" / "reader-themes" / (THEME_ID + "-preview.html")

SCHEMA_VERSION = 1
TYPE_PAGED = "paged"

# 素材清单：所有图片均来自用户参考图的纯净区域，由 prepare 脚本可重放生成。
PLAIN = ["felt", "canvas", "green", "felt_night", "canvas_night", "green_night", "felt_eink", "canvas_eink"]

MAX_KEYFRAMES = 14
MAX_ANIMATION_DECLARATIONS = 20
MAX_ELEMENTS = 200
MAX_INLINE_DATA_COUNT = 64
MAX_ASSET_BYTES = 8 * 1024 * 1024
ALLOWED_FIELDS = {"bookName", "chapterTitle", "progress", "page", "pageCount", "time", "battery", "percent"}
FORBIDDEN_IP = ["asuka", "eva", "evangelion", "doraemon", "minecraft", "pokemon", "naruto", "hatsune"]

NOTICE = (
    "/*\n"
    "绒绒布艺 · 非官方阅读页主题（真实毛绒纸页 + 棉麻通栏 + 绿色绒面布标）。\n"
    "素材取自用户提供参考图中无文字、无 UI、无头像、无水印的纯净区域，\n"
    "经裁切、镜像延拓与三态调色生成；全部处理可由随仓脚本重放，未调用生图模型。\n"
    "用户提供并授权用于本主题；非官方、不代表原作者；公开分发需另行确认原图授权。\n"
    "逐项来源路径、裁切坐标与 SHA-256 见同目录 sources.json。\n"
    "*/\n"
)


def read_key(manifest):
    return {item["key"]: item for item in manifest["items"]}


def png_data_uri(path):
    raw = path.read_bytes()
    return "data:image/png;base64," + base64.b64encode(raw).decode("ascii"), raw


def budget_report(template):
    """构建期自检（与 ReaderBuiltinTemplateCatalogTest 同口径；布艺主题无精灵表几何门禁）。"""
    css = template["css"]
    source = "\n".join([
        template["firstPageHtml"], template["otherPageHtml"], template.get("scrollHtml", ""),
        template["css"], template["javascript"]])
    keyframes = len(re.findall(r"@keyframes", css))
    animations = len(re.findall(r"animation\s*:", css))
    elements = len(re.findall(r"<[a-zA-Z][^>]*>", source))
    payload = re.compile(r"data:[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=]+")
    plain_css = payload.sub(" ", re.sub(r"/\*.*?\*/", " ", css, flags=re.S))
    vh = [float(v) for v in re.findall(r"(\d+(?:\.\d+)?)vh", plain_css)]
    fields = set(re.findall(r'data-reader-field="([^"]+)"', source))
    stripped = payload.sub(" ", source).lower()
    declared = set(re.findall(r"\.(fw-[a-z0-9_-]+)", plain_css))
    supplied = set(re.findall(r"fw-[a-z0-9_-]+", source))
    dead_rules = sorted(declared - supplied)
    inline_count = len(re.findall(r"data:[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+;base64,", source))
    max_asset_bytes = 0
    for m in re.finditer(r"data:[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+;base64,([A-Za-z0-9+/=]+)", source):
        max_asset_bytes = max(max_asset_bytes, len(m.group(1)) * 3 // 4)

    problems = []
    REF_VP = 854
    REF_VP_SHORT = 533
    HEADER_FOOT_LIMIT = 0.2 * REF_VP

    def clamp_px(expr, vp):
        if not expr:
            return None
        expr = expr.strip()
        m = re.match(r"clamp\(\s*([\d.]+)px\s*,\s*([\d.]+)vh\s*,\s*([\d.]+)px\s*\)", expr)
        if m:
            lo, ratio, hi = float(m.group(1)), float(m.group(2)), float(m.group(3))
            return max(lo, min(hi, ratio * vp / 100.0))
        m2 = re.match(r"([\d.]+)px$", expr)
        return float(m2.group(1)) if m2 else None

    def var_expr(name, scope):
        m = re.search(r"%s:\s*([^;]+);" % re.escape(name), scope)
        return m.group(1) if m else None

    base_scope = re.search(r"\.fw-page\s*\{([^}]*)}", plain_css)
    short_scope = re.search(r"@media\s*\(max-height:\s*600px\)\s*\{\s*\.fw-page\s*\{([^}]*)}", plain_css)
    hdr_foot = None
    short_hdr_foot = None
    if base_scope:
        band = clamp_px(var_expr("--fw-band-h", base_scope.group(1)), REF_VP)
        foot = clamp_px(var_expr("--fw-foot-h", base_scope.group(1)), REF_VP)
        if band is not None and foot is not None:
            hdr_foot = band + foot
    if short_scope:
        band_s = clamp_px(var_expr("--fw-band-h", short_scope.group(1)), REF_VP_SHORT)
        foot_s = clamp_px(var_expr("--fw-foot-h", short_scope.group(1)), REF_VP_SHORT)
        if band_s is not None and foot_s is not None:
            short_hdr_foot = band_s + foot_s

    checks = [
        ("@keyframes ≤ %d" % MAX_KEYFRAMES, keyframes <= MAX_KEYFRAMES, "实有 %d" % keyframes),
        ("animation 声明 ≤ %d" % MAX_ANIMATION_DECLARATIONS, animations <= MAX_ANIMATION_DECLARATIONS, "实有 %d" % animations),
        ("结构元素 ≤ %d" % MAX_ELEMENTS, elements <= MAX_ELEMENTS, "实有 %d" % elements),
        ("vh 仅允许 ≤15 或 100", all(v <= 15 or v == 100 for v in vh), "实测 %s" % vh),
        ("字段白名单", fields <= ALLOWED_FIELDS, "越界 %s" % (fields - ALLOWED_FIELDS)),
        ("正文槽位存在", 'data-reader-flow="body"' in source, ""),
        ("字号/行高变量在", "--md-font-size" in css and "--md-line-height" in css, ""),
        ("减少动效静默分支", "prefers-reduced-motion" in css, ""),
        ("钩子 motionChange/dispose 在", "'motionChange'" in template["javascript"] and "'dispose'" in template["javascript"], ""),
        ("无第三方 IP 关键词", not any(w in stripped for w in FORBIDDEN_IP), "命中 %s" % [w for w in FORBIDDEN_IP if w in stripped]),
        ("无外部网络依赖", "http://" not in source and "https://" not in source, ""),
        ("无 @import", "@import" not in source, ""),
        ("已消费派生字段 page/time", {"page", "time"} <= fields, "实测 %s" % sorted(fields)),
        ("内联 data: 个数 ≤ %d" % MAX_INLINE_DATA_COUNT, inline_count <= MAX_INLINE_DATA_COUNT,
         "实有 %d（余量 %d）" % (inline_count, MAX_INLINE_DATA_COUNT - inline_count)),
        ("单张内联素材 ≤ 8 MiB", max_asset_bytes <= MAX_ASSET_BYTES, "最大 %.2f MiB" % (max_asset_bytes / 1048576)),
        ("页眉/页脚行 ≤ 0.2×视口（正文区 ≥80%）",
         hdr_foot is not None and hdr_foot <= HEADER_FOOT_LIMIT,
         "页眉+页脚=%.1f（上限 %.1f）" % (hdr_foot, HEADER_FOOT_LIMIT) if hdr_foot is not None else "未能解析 --fw-band-h/--fw-foot-h"),
        ("矮屏/横屏档 页眉+页脚 ≤ 0.2×视口（533 参考）",
         short_hdr_foot is not None and short_hdr_foot <= 0.2 * REF_VP_SHORT,
         "页眉+页脚=%.1f（上限 %.1f）" % (short_hdr_foot, 0.2 * REF_VP_SHORT) if short_hdr_foot is not None else "未取到矮屏档变量"),
        ("死规则清零（CSS 类皆有供给）", not dead_rules, "悬空类 %s" % dead_rules),
    ]
    print("\n== 预算自检 ==")
    for name, ok, detail in checks:
        print("  [%s] %-28s %s" % ("OK" if ok else "!!", name, detail))
        if not ok:
            problems.append(name)
    return problems


def render_preview(template, css, script):
    harness = """
* { box-sizing: border-box }
body { margin:0; padding:22px; background:#0b0d12; color:#c9ccd3; min-height:100vh;
  font-family:-apple-system,"Noto Sans CJK SC",system-ui,sans-serif; display:flex; flex-direction:column; align-items:center; gap:18px }
.pv-tb { display:flex; flex-wrap:wrap; gap:10px; align-items:center; padding:10px 16px; border:1px solid #23262d; border-radius:12px; background:#0e1015 }
.pv-tb h1 { margin:0 12px 0 0; font-size:13px; letter-spacing:.2em; color:#c9b98a }
.pv-tb button { cursor:pointer; border:1px solid #23262d; background:#15181f; color:#9aa0ab; border-radius:7px; padding:5px 10px; font-size:11.5px }
.pv-tb button[aria-pressed="true"] { background:#c9b98a; color:#12141a; font-weight:700 }
.pv-stage { display:flex; gap:34px; flex-wrap:wrap; justify-content:center }
.pv-cell { display:flex; flex-direction:column; gap:9px; align-items:center }
.pv-cap { font-size:11px; letter-spacing:.16em; color:#7c828d; text-transform:uppercase }
.pv-phone { position:relative; width:480px; height:854px; overflow:hidden; border-radius:22px;
  box-shadow:0 24px 70px rgba(0,0,0,.7), 0 0 0 1px rgba(255,255,255,.06) inset }
"""
    controls = """
var root = document.documentElement;
root.style.setProperty('--rp-percent', '38');

var SAMPLE = [
  '午后的阳光斜斜落在窗台上，绒面的靠垫被晒得蓬松起来。她把书摊开在膝头，纸页边缘还带着一点微微的卷。',
  '巷口的面包店刚出炉新的一批甜卷，香气隔着半条街飘过来，混着晒暖的木头味道。她数着脚步，忽然想起什么，又把书往怀里拢了拢。',
  '“今天的云很低。”她对窗外说。没有人回答，只有檐下的风铃轻轻响了一声，像是替谁应了一句。',
  '书读到一半，停在一行小字上。她把手指按在那一页的边缘——那里有一道细细的缝线，是装订时留下的。',
  '缝线的一端微微翘起，像一句没说完的话。她想了想，没有把它按下去，只是翻过这一页，继续往下读。',
  '傍晚的时候，光从金黄转成灰蓝。靠垫的绒面渐渐凉下来，她合上书，把那一页折了一个小小的角。',
  '明天还要从这里读起。她把书放进帆布包里，拉链拉好，缝线正好卡在指尖能摸到的地方。'
];
var bodies = document.querySelectorAll('.fw-body');
for (var b = 0; b < bodies.length; b++) {
  var html = '';
  for (var s = 0; s < SAMPLE.length; s++) {
    html += '<p class="reader-paragraph' + (s === 0 ? ' fw-lead' : '') + '">' + SAMPLE[s] + '</p>';
  }
  bodies[b].innerHTML = html;
}

function group(id, attr) {
  var box = document.getElementById(id);
  box.addEventListener('click', function (event) {
    var btn = event.target.closest('button');
    if (!btn) return;
    var all = box.querySelectorAll('button');
    for (var i = 0; i < all.length; i++) all[i].setAttribute('aria-pressed', all[i] === btn ? 'true' : 'false');
    root.setAttribute(attr, btn.dataset.v);
  });
}
group('pv-theme', 'data-reader-theme');
group('pv-deco', 'data-rp-decoration');
group('pv-motion', 'data-reader-motion');

document.getElementById('pv-entry').addEventListener('click', function () {
  var phones = document.querySelectorAll('.pv-phone');
  for (var i = 0; i < phones.length; i++) phones[i].setAttribute('data-reader-entry', 'pending');
  requestAnimationFrame(function () {
    requestAnimationFrame(function () {
      for (var j = 0; j < phones.length; j++) phones[j].setAttribute('data-reader-entry', 'playing');
    });
  });
});
"""
    return (
        "<!DOCTYPE html>\n<html lang=\"zh-CN\" data-reader-theme=\"day\" data-rp-decoration=\"medium\" "
        "data-reader-motion=\"running\">\n<head>\n<meta charset=\"utf-8\" />\n"
        "<title>%s · 离线预览</title>\n<style>%s</style>\n<style>%s</style>\n</head>\n<body>\n"
        "<div class=\"pv-tb\"><h1>%s</h1>"
        "<div id=\"pv-theme\"><button data-v=\"day\" aria-pressed=\"true\">日间</button>"
        "<button data-v=\"night\">夜间</button><button data-v=\"eink\">水墨屏</button></div>"
        "<div id=\"pv-deco\"><button data-v=\"none\">装饰·无</button><button data-v=\"light\">轻</button>"
        "<button data-v=\"medium\" aria-pressed=\"true\">中</button><button data-v=\"strong\">强</button></div>"
        "<div id=\"pv-motion\"><button data-v=\"running\" aria-pressed=\"true\">动效·运行</button>"
        "<button data-v=\"paused\">暂停</button></div>"
        "<button id=\"pv-entry\">重播进页动效</button></div>\n"
        "<div class=\"pv-stage\">\n"
        "<div class=\"pv-cell\"><div class=\"pv-cap\">开篇壳 · first</div>"
        "<div class=\"pv-phone\" data-reader-entry=\"playing\">%s</div></div>\n"
        "<div class=\"pv-cell\"><div class=\"pv-cap\">续页壳 · other</div>"
        "<div class=\"pv-phone\" data-reader-entry=\"playing\">%s</div></div>\n"
        "</div>\n<script>%s</script>\n<script>%s</script>\n</body>\n</html>\n"
    ) % (THEME_NAME, harness, css, THEME_NAME, template["firstPageHtml"], template["otherPageHtml"], script, controls)


def main():
    manifest_path = ASSETS / "manifest.json"
    if not manifest_path.is_file():
        print("[缺素材清单] 请先运行 prepare-fabric-assets.py", file=sys.stderr)
        return 2
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    actual_names = {p.name for p in ASSETS.iterdir() if p.is_file()}
    case_mismatch = [item["file"] for item in manifest["items"] if item["file"] not in actual_names]
    if case_mismatch:
        print("[素材文件名大小写不一致] %s" % case_mismatch, file=sys.stderr)
        return 2
    by_key = read_key(manifest)

    assets = {}
    registered = []
    for key in PLAIN:
        if key not in by_key:
            print("[缺素材] %s（请核对 prepare 清单）" % key, file=sys.stderr)
            return 2
        uri, raw = png_data_uri(ASSETS / by_key[key]["file"])
        assets[key] = uri
        registered.append({
            "alias": key, "type": "png-inline", "kind": "texture",
            "sha256": hashlib.sha256(raw).hexdigest(), "bytes": len(raw),
            "sources": [by_key[key]["sourcePath"]],
            "sourceSha256": by_key[key].get("sourceSha256", ""),
            "crop": by_key[key].get("crop"),
            "operations": by_key[key].get("operations", []),
            "purpose": by_key[key].get("purpose", "绒绒布艺主题真实材质"),
        })
        print("  %-10s %6.1f KB" % (key, len(uri) / 1024))

    def expand(text):
        return re.sub(r"\{\{asset:([a-z0-9_]+)\}\}",
                      lambda m: assets.get(m.group(1), m.group(0)), text)

    footer = (SOURCE / "footer.html").read_text(encoding="utf-8").strip()
    raw_first = (SOURCE / "first.html").read_text(encoding="utf-8").replace("{{footer}}", footer)
    raw_other = (SOURCE / "other.html").read_text(encoding="utf-8").replace("{{footer}}", footer)
    raw_css = ((SOURCE / "style.css").read_text(encoding="utf-8") + "\n"
               + (SOURCE / "live.css").read_text(encoding="utf-8"))
    raw_script = (SOURCE / "script.js").read_text(encoding="utf-8")
    all_raw = raw_first + raw_other + raw_css + raw_script

    referenced = set(re.findall(r"\{\{asset:([a-z0-9_]+)\}\}", all_raw))
    dead_entries = sorted(set(assets) - referenced)
    missing_entries = sorted(referenced - set(assets))
    if dead_entries or missing_entries:
        print("[素材登记不闭合] 死登记=%s 缺失登记=%s" % (dead_entries, missing_entries), file=sys.stderr)
        return 1

    first = expand(raw_first)
    other = expand(raw_other)
    css = NOTICE + expand(raw_css)
    script = raw_script

    inline_occurrences = len(re.findall(r"data:[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+;base64,", first + other + css + script))
    if inline_occurrences != len(registered):
        print("[内联次数 != 登记项数] 内联 %d 次 / 登记 %d 项 ⇒ 同一素材被多处内联（应改走 CSS 变量单源）"
              % (inline_occurrences, len(registered)), file=sys.stderr)
        return 1

    leftover = re.search(r"\{\{(?:asset:|footer|sheet-)", first + other + css + script)
    if leftover:
        print("[占位未替换] %s" % leftover.group(0), file=sys.stderr)
        return 2

    template = {
        "schemaVersion": SCHEMA_VERSION,
        "id": THEME_ID,
        "name": THEME_NAME,
        "description": "毛绒布艺治愈风阅读页：真实奶白短毛绒纸页与页面背景 + 米杏棉麻通栏 "
                       "+ 嫩草绿毛绒布标和进度线；日间/夜间/水墨屏分别使用独立调色图片。"
                       "素材取自用户提供参考图的纯净区域，裁切与调色可由脚本重放，未调用生图模型。",
        "type": TYPE_PAGED,
        "firstPageHtml": first,
        "otherPageHtml": other,
        "scrollHtml": "",
        "css": css,
        "javascript": script,
    }

    problems = budget_report(template)

    DEST.mkdir(parents=True, exist_ok=True)
    out = DEST / "readerTemplate.json"
    out.write_text(json.dumps(template, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    sources = {
        "id": THEME_ID,
        "name": THEME_NAME,
        "note": "非官方阅读页主题。素材取自用户提供参考图的纯净区域，经裁切、镜像延拓与三态调色生成；"
                "全部处理可由 tools/reader-templates/prepare-fabric-assets.py 重放，未调用生图模型。",
        "notice": "用户提供并授权用于本主题；非官方、不代表原作者；公开分发需另行确认原图授权。"
                  "不内置参考图中的聊天文案、人名、头像、Logo 或水印。",
        "provenance": {
            "root": manifest.get("root", ""),
            "script": "tools/reader-templates/prepare-fabric-assets.py",
            "rawCount": len(manifest["items"]),
            "source": manifest.get("source", {}),
        },
        "assets": [
            dict(item, author="用户提供；原作者未核实",
                 source="；".join(item["sources"]),
                 sourceUrl="",
                 license="用户提供并授权用于本主题；非官方、不代表原作者；公开分发需另行确认原图授权",
                 purpose=item.get("purpose", "绒绒布艺主题真实材质"))
            for item in registered
        ],
    }
    (DEST / "sources.json").write_text(json.dumps(sources, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    PREVIEW.write_text(render_preview(template, css, script), encoding="utf-8")

    total = out.stat().st_size
    print("\n== 产物 ==")
    print("  模板 = %s (%.1f KB)" % (out, total / 1024))
    print("  声明 = %s" % (DEST / "sources.json"))
    print("  预览 = %s" % PREVIEW)
    print("  素材内联合计 = %.1f KB" % (sum(len(v) for v in assets.values()) / 1024))
    if problems:
        print("\n[预算超限] %s ⇒ 阻断" % problems, file=sys.stderr)
        return 1
    print("\n  全部门禁 PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

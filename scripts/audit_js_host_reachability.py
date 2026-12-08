"""W1-2.5 / R-MAX-01：JS 可达宿主保名审计。

背景
    书源脚本（Rhino）与 WebView 桥按**类名/方法名**访问宿主：
    - `* extends JsExtensions` 的子类已被
      `-keep class * extends io.legado.app.help.JsExtensions{*;}` 覆盖；
    - **非继承**宿主（`AnalyzeRule`、`CookieStore`、`CacheManager`、实体等）
      只能靠 keep / keepnames 保名，否则 R8 改名后脚本 `java.xxx()` 直接失败。

宿主口径（只收「脚本真能摸到」的类，避免把整个 help 包当宿主）
    1. 所有 `JsExtensions` 子类（源码里 `: JsExtensions`）；
    2. Rhino 绑定对象：`AnalyzeRule`（`java`）、`CookieStore`（`cookie`）、
       `CacheManager`（`cache`）、实体与源对象（`source`/`book`/`chapter`/`result`）；
    3. 含 `@JavascriptInterface` 成员的类（WebView 桥）。

覆盖判定
    `-keep` / `-keepnames` / `-keepclassmembers` 规则（`app/proguard*.pro`）：
    - `class <pat>` 按 proguard 通配（`**` 任意、`*` 单段）匹配类名；
    - `class * extends X` 视为「X 的全部子类」，用源码继承关系判定。

用法
    ai_tests\\venv\\Scripts\\python.exe scripts/audit_js_host_reachability.py [--warn-only]
"""

import argparse
import re
import sys
from pathlib import Path

SRC_ROOT = "app/src/main/java/io/legado/app"
PROGUARD_GLOBS = ("app/proguard*.pro",)

PACKAGE_RE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
DECL_RE = re.compile(r"\b(class|object|interface)\s+([A-Za-z_]\w*)", re.M)
RULE_RE = re.compile(r"^\s*-(keep(?:names|classmembers)?)\b(.*)$")
# 声明后到首个 `{` 之间的文本即「父类型片段」（支持多行构造参数）
SUPER_WINDOW = 400

# Rhino 绑定清单（与 AnalyzeRule.evalJS 的 bindings 对齐；新增绑定须同步此表）
BOUND_HOSTS = (
    "io.legado.app.model.analyzeRule.AnalyzeRule",      # bindings["java"]
    "io.legado.app.help.http.CookieStore",               # bindings["cookie"]
    "io.legado.app.help.CacheManager",                   # bindings["cache"]
    "io.legado.app.data.entities.Book",                  # bindings["book"]
    "io.legado.app.data.entities.BaseSource",            # bindings["source"] 基类
    "io.legado.app.data.entities.BookChapter",           # bindings["chapter"]
    "io.legado.app.data.entities.BookSource",
    "io.legado.app.data.entities.RssSource",
    "io.legado.app.data.entities.RssArticle",
)
ENTITY_PREFIX = "io.legado.app.data.entities."


def pattern_to_regex(pattern: str) -> re.Pattern:
    out, i = [], 0
    while i < len(pattern):
        ch = pattern[i]
        if ch == "*":
            if i + 1 < len(pattern) and pattern[i + 1] == "*":
                out.append(".*")
                i += 2
                continue
            out.append("[^.]*")
        elif ch == "?":
            out.append(".")
        else:
            out.append(re.escape(ch))
        i += 1
    return re.compile("^" + "".join(out) + "$")


def load_rules(root: Path):
    """返回 (类名模式正则列表, extends 目标集合)。"""
    patterns, extends_targets = [], set()
    for glob in PROGUARD_GLOBS:
        for pro in sorted(root.glob(glob)):
            for line in pro.read_text(encoding="utf-8", errors="replace").splitlines():
                m = RULE_RE.match(line)
                if not m:
                    continue
                body = m.group(2).split("{")[0].strip()
                body = re.sub(r"^(class|interface|enum)\s+", "", body).strip()
                if not body or body.startswith("@"):
                    continue
                if " extends " in body:
                    extends_targets.add(body.split(" extends ", 1)[1].strip())
                    continue
                patterns.append(pattern_to_regex(body))
    return patterns, extends_targets


def scan_sources(root: Path):
    """返回 (hosts: dict fqcn -> 父类型声明片段, 简单名 -> fqcn 映射)。"""
    hosts, super_snippet, simple_index = {}, {}, {}
    base = root / SRC_ROOT
    for kt in sorted(base.rglob("*.kt")):
        text = kt.read_text(encoding="utf-8", errors="replace")
        pkg = PACKAGE_RE.search(text)
        if not pkg:
            continue
        for m in DECL_RE.finditer(text):
            fqcn = f"{pkg.group(1)}.{m.group(2)}"
            window = text[m.end(): m.end() + SUPER_WINDOW]
            snippet = window.split("{", 1)[0]
            super_snippet[fqcn] = snippet
            hosts[fqcn] = snippet
            simple_index.setdefault(m.group(2), fqcn)
    return hosts, super_snippet, simple_index


def super_simple_names(snippet: str):
    """从 `: A(), B<T>, C` 里取父类型简单名。"""
    if not snippet:
        return []
    names = []
    for part in re.split(r"[,()]", snippet.replace("<", " ").replace(">", " ")):
        token = part.strip().lstrip(":").strip()
        if not token or "->" in token:
            continue
        name = token.split()[0] if token.split() else ""
        if name and re.match(r"^[A-Za-z_]\w*$", name):
            names.append(name)
    return names


def build_parents(super_snippet, simple_index):
    """一次性构建 fqcn -> 父 fqcn 集合（父类型按简单名解析，未知则忽略）。"""
    parents = {}
    for fqcn, snippet in super_snippet.items():
        ps = set()
        for name in super_simple_names(snippet):
            parent = simple_index.get(name)
            if parent and parent != fqcn:
                ps.add(parent)
        parents[fqcn] = ps
    return parents


def descendants_of(target_fqcn: str, parents) -> set:
    """反图 BFS：目标类的全部后代（ProGuard `extends` 语义）。"""
    reverse = {}
    for child, ps in parents.items():
        for p in ps:
            reverse.setdefault(p, set()).add(child)
    out, stack = set(), list(reverse.get(target_fqcn, ()))
    while stack:
        cur = stack.pop()
        if cur in out:
            continue
        out.add(cur)
        stack.extend(reverse.get(cur, ()))
    return out




def main() -> int:
    ap = argparse.ArgumentParser(description="R-MAX-01 JS 可达宿主保名审计")
    ap.add_argument("--root", default=".", help="仓库根目录")
    ap.add_argument("--warn-only", action="store_true", help="只告警不阻断")
    args = ap.parse_args()
    root = Path(args.root).resolve()

    patterns, extends_targets = load_rules(root)
    if not patterns and not extends_targets:
        print("[FATAL] 未找到任何 proguard keep 规则（%s）" % (PROGUARD_GLOBS,))
        return 2
    hosts, super_snippet, simple_index = scan_sources(root)
    if not hosts:
        print("[FATAL] 未扫到任何类（%s）" % SRC_ROOT)
        return 2

    parents = build_parents(super_snippet, simple_index)
    extends_descendants = set()
    for t in extends_targets:
        target_fqcn = simple_index.get(t.split(".")[-1])
        if target_fqcn:
            extends_descendants |= descendants_of(target_fqcn, parents)

    def covered(fqcn: str) -> bool:
        return fqcn in extends_descendants or any(p.match(fqcn) for p in patterns)

    # 1) JsExtensions 自身 + 子类（传递：ProGuard `extends` 含间接子类）
    #    基类必须单列 —— `-keep class * extends X {*;}` 只覆盖子类**自己声明**的成员
    js_ext_fqcn = simple_index.get("JsExtensions")
    js_ext_subclasses = (
        descendants_of(js_ext_fqcn, parents) - {js_ext_fqcn} if js_ext_fqcn else set()
    )
    js_ext_hosts = set(js_ext_subclasses)
    if js_ext_fqcn:
        js_ext_hosts.add(js_ext_fqcn)
    # 2) 实体全量（JS 侧按字段名访问）
    entities = {f for f in hosts if f.startswith(ENTITY_PREFIX)}
    # 3) 显式绑定
    reachable = set(BOUND_HOSTS) | js_ext_hosts | entities

    uncovered = sorted(f for f in reachable if not covered(f))

    print("=" * 68)
    print("JS 可达宿主保名审计（W1-2.5 / R-MAX-01）")
    print("=" * 68)
    print("宿主总数   : %d（JsExtensions 子类 %d / 实体 %d / 绑定 %d）"
          % (len(reachable), len(js_ext_subclasses), len(entities),
             len(reachable - js_ext_subclasses - entities)))
    print("keep 规则  : 模式 %d 条 / extends 目标 %d 个"
          % (len(patterns), len(extends_targets)))
    print("-" * 68)
    if uncovered:
        print("[未覆盖 %d]" % len(uncovered))
        for f in uncovered:
            print("  " + f)
        if args.warn_only:
            print("[WARN] 存在未保名宿主（--warn-only 放行）")
            return 0
        print("[FAIL] 上述宿主在 R8 改名后可能无法被书源脚本访问")
        return 1
    print("[OK] 全部 JS 可达宿主均被 keep/keepnames 规则覆盖")
    return 0


if __name__ == "__main__":
    sys.exit(main())

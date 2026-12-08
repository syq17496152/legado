#!/usr/bin/env python3
"""对外 API 契约快照与破坏性变更检测（R-KO-02）。

权威源：`app/src/main/java/io/legado/app/web/api/routes/*.kt` 的 `ApiRoute(...)` 声明。
产物：`docs/reference/api-contract.json`（版本化契约基线）+ 可选 `ko-compat-subset.json` 兼容子集断言。

用法：
    python scripts/audit_web_api_contract.py --generate     # 生成/覆盖快照
    python scripts/audit_web_api_contract.py --check        # 与快照比对（门禁用）

`--check` 退出码：
    0  无破坏性变更（新增端点只 WARN）
    1  存在 BREAKING（端点被删、路径改名、level 降级、mcpToolName 改名/置空、兼容子集缺失）
    2  快照缺失或解析失败

为什么需要它：仓库实测 204 条 `ApiRoute`，而旧文档只写了 26 个端点（漂移 7.8x）。
第三方插件（KOReader 生态）按路径与工具名硬编码调用，改名即破坏且无人能发现。
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROUTES_GLOB = "app/src/main/java/io/legado/app/web/api/routes/*.kt"
SNAPSHOT_PATH = "docs/reference/api-contract.json"
COMPAT_PATH = "docs/reference/ko-compat-subset.json"

# 单行与多行声明都要覆盖；path 支持字符串字面量与同文件常量（如 `McpRoutes.PATH`）
API_ROUTE_RE = re.compile(
    r"ApiRoute\(\s*Method\.(?P<method>[A-Z]+)\s*,\s*"
    r'(?P<path>"[^"]+"|[A-Za-z_][\w.]*)\s*,\s*Level\.(?P<level>[A-Z]+)(?P<rest>[^)]*)\)',
    re.S,
)
CONST_RE = re.compile(r'(?:private\s+)?const\s+val\s+(?P<name>[A-Za-z_]\w*)\s*=\s*"(?P<value>[^"]*)"')
MCP_RE = re.compile(r'mcpToolName\s*=\s*"(?P<name>[^"]+)"')

# 数值越大权限越高；降级 = 新的 order 小于旧的 order
LEVEL_ORDER = {"NONE": 0, "READONLY": 1, "MANAGE": 2, "ADMIN": 3}


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def parse_routes(root: Path) -> list[dict]:
    """解析全部路由；常量路径无法解析时抛 ValueError（不静默漏端点）。"""
    routes: list[dict] = []
    for path in sorted(root.glob(ROUTES_GLOB)):
        text = path.read_text(encoding="utf-8")
        consts = {m.group("name"): m.group("value") for m in CONST_RE.finditer(text)}
        for m in API_ROUTE_RE.finditer(text):
            method = m.group("method")
            raw_path = m.group("path")
            if raw_path.startswith('"'):
                route_path = raw_path[1:-1]
            else:
                # 支持 `PATH` 与 `McpRoutes.PATH` 两种引用写法
                key = raw_path.split(".")[-1]
                if key not in consts:
                    line_no = text[: m.start()].count("\n") + 1
                    raise ValueError(
                        f"{path.relative_to(root)}:{line_no} 无法解析路径常量 {raw_path}"
                        f"（只支持同文件 const val）"
                    )
                route_path = consts[key]
            level = m.group("level")
            mcp_match = MCP_RE.search(m.group("rest") or "")
            routes.append(
                {
                    "method": method,
                    "path": route_path,
                    "level": level,
                    "mcpToolName": mcp_match.group("name") if mcp_match else None,
                    "isWrite": method not in ("GET", "OPTIONS"),
                }
            )
    routes.sort(key=lambda r: (r["method"], r["path"]))
    return routes


def route_key(route: dict) -> str:
    return f'{route["method"]} {route["path"]}'


def build_snapshot(routes: list[dict]) -> dict:
    return {
        "schemaVersion": 1,
        "routeCount": len(routes),
        "routes": routes,
    }


def load_json(path: Path) -> dict | None:
    if not path.is_file():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        print(f"[ERROR] 快照 JSON 解析失败：{path}：{exc}", file=sys.stderr)
        return None


def diff(old: dict, new_routes: list[dict]) -> tuple[list[str], list[str]]:
    """返回 (breaking, warn)。"""
    old_routes = {route_key(r): r for r in old.get("routes", [])}
    new_map = {route_key(r): r for r in new_routes}
    breaking: list[str] = []
    warn: list[str] = []

    for key, old_route in old_routes.items():
        if key not in new_map:
            breaking.append(f"BREAKING route_removed: {key}")
            continue
        new_route = new_map[key]
        old_level = old_route.get("level", "NONE")
        new_level = new_route.get("level", "NONE")
        if LEVEL_ORDER.get(new_level, 0) < LEVEL_ORDER.get(old_level, 0):
            breaking.append(f"BREAKING level_downgrade: {key} {old_level} -> {new_level}")
        elif LEVEL_ORDER.get(new_level, 0) > LEVEL_ORDER.get(old_level, 0):
            warn.append(f"WARN level_upgrade: {key} {old_level} -> {new_level}")
        if old_route.get("mcpToolName") != new_route.get("mcpToolName"):
            breaking.append(
                f"BREAKING mcp_tool_name_changed: {key} "
                f"{old_route.get('mcpToolName')} -> {new_route.get('mcpToolName')}"
            )

    for key in new_map:
        if key not in old_routes:
            warn.append(f"WARN new_route: {key}")

    return breaking, warn


def check_compat(root: Path, new_routes: list[dict]) -> list[str]:
    compat = load_json(root / COMPAT_PATH)
    if not compat:
        return []
    new_keys = {route_key(r) for r in new_routes}
    return [
        f"BREAKING compat_subset_missing: {key}"
        for key in compat.get("required", [])
        if key not in new_keys
    ]


def main() -> int:
    parser = argparse.ArgumentParser(description="对外 API 契约快照与破坏性变更检测")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--generate", action="store_true", help="生成/覆盖快照")
    group.add_argument("--check", action="store_true", help="与快照比对（破坏性变更 exit 1）")
    parser.add_argument("--root", default=None, help="仓库根目录（默认脚本上级目录）")
    args = parser.parse_args()

    root = Path(args.root).resolve() if args.root else repo_root()
    try:
        routes = parse_routes(root)
    except ValueError as exc:
        print(f"[ERROR] 路由解析失败：{exc}", file=sys.stderr)
        return 2
    if not routes:
        print(f"[ERROR] 未解析到任何 ApiRoute（检查 {ROUTES_GLOB}）", file=sys.stderr)
        return 2

    snapshot_file = root / SNAPSHOT_PATH

    if args.generate:
        snapshot_file.parent.mkdir(parents=True, exist_ok=True)
        snapshot_file.write_text(
            json.dumps(build_snapshot(routes), ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
        print(f"[OK] 已生成快照：{SNAPSHOT_PATH}（routeCount={len(routes)}）")
        return 0

    old = load_json(snapshot_file)
    if old is None:
        print(f"[ERROR] 快照不存在或损坏：{SNAPSHOT_PATH}（先运行 --generate）", file=sys.stderr)
        return 2

    breaking, warn = diff(old, routes)
    breaking.extend(check_compat(root, routes))

    for line in warn:
        print(line)
    for line in breaking:
        print(line)

    if breaking:
        print(f"[FAIL] {len(breaking)} 项破坏性变更（快照 routeCount={old.get('routeCount')}）")
        return 1

    print(
        f"[OK] 无破坏性变更（routeCount={len(routes)}，新增 {len(warn)} 条 WARN；"
        f"如确认新增，运行 --generate 更新快照）"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

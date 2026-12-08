#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""生成自用短剧源所需的常量片段（SD-04 / Phase 4）。

输入：竞品 Rust 源码（本地 clone，只读）
输出：`docs/specs/short-drama-selfhost-20261123/assets/sd-constants.generated.js`

约束：
- 只做**机械提取**（字符串/数组/整数），不复制任何函数实现；
- 生成物仅本地自用，**不内置进 APK、不随源分发**；
- 日志只打印「常量名 + 数量/长度」，绝不打印常量值（含密钥材料）。
"""

import argparse
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RUST_SRC = REPO / "research" / "forks-comparison" / "novel-sound" / "rust" / "src"
# 生成物含常量/密钥材料：只落 temp/（已 gitignore），**禁止**放进 docs/ 或 assets/
OUT = REPO / "temp" / "sd-local" / "sd-constants.generated.js"
# 9.6.11a：本地 clone 有未提交改动 ⇒ 禁止 checkout/pull，统一按 git ref 只读取证
DEFAULT_RUST_REF = "origin/master"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def read_rust(rust: Path, rel: str, ref: str) -> str:
    """读竞品 Rust 源：ref 非空时按 git 对象读取（不碰工作树），否则读工作树。"""
    if not ref:
        return read(rust / rel)
    repo_root = rust.parent.parent
    proc = subprocess.run(
        ["git", "-C", str(repo_root), "show", "%s:rust/src/%s" % (ref, rel)],
        capture_output=True,
        encoding="utf-8",
    )
    if proc.returncode != 0:
        raise FileNotFoundError("git show %s:rust/src/%s 失败：%s" % (ref, rel, proc.stderr.strip()))
    return proc.stdout


def string_const(text: str, name: str) -> str:
    """提取 `const NAME: &str = "..."`；支持 concat!(...) 多段拼接。"""
    pattern = re.compile(r"const\s+%s\s*:\s*&str\s*=\s*(concat!\(|[^;]+;)" % re.escape(name))
    match = pattern.search(text)
    if not match:
        raise KeyError("缺少字符串常量 %s" % name)
    if match.group(1) == "concat!(":
        start = match.end()
        end = text.index(");", start)
        body = text[start:end]
        parts = re.findall(r'"((?:[^"\\]|\\.)*)"', body)
        return "".join(parts)
    body = match.group(1).rstrip(";").strip()
    parts = re.findall(r'"((?:[^"\\]|\\.)*)"', body)
    return "".join(parts)


def quoted_str_const(text: str, name: str) -> str:
    """提取单段字符串常量 `const NAME: &str = "..."`（值内含 `;` 也安全）。
    UA/URL 这类常量不能用上面的 `[^;]+;` 口径（分号会截断）。"""
    match = re.search(
        r'const\s+%s\s*:\s*&str\s*=\s*"((?:[^"\\]|\\.)*)"\s*;' % re.escape(name), text, re.S
    )
    if not match:
        raise KeyError("缺少字符串常量 %s" % name)
    return match.group(1).replace('\\"', '"').replace("\\\\", "\\")


def int_const(text: str, name: str) -> int:
    match = re.search(r"const\s+%s\s*:\s*[iu](?:32|64)\s*=\s*([0-9_]+)" % re.escape(name), text)
    if not match:
        raise KeyError("缺少整数常量 %s" % name)
    return int(match.group(1).replace("_", ""))


def array_body(text: str, name: str) -> str:
    """提取 `const NAME: [T; N] = [ ... ]` 的方括号内文本（无嵌套数组）。"""
    match = re.search(r"const\s+%s\s*:\s*\[[^\]]*\]\s*=\s*\[" % re.escape(name), text)
    if not match:
        raise KeyError("缺少数组常量 %s" % name)
    start = match.end()
    end = text.index("];", start)
    return text[start:end]


def normalize_numbers(body: str) -> str:
    """Rust 数字（0x.. / 十进制 / 下划线）→ JS 字面量列表。"""
    tokens = re.findall(r"0x[0-9a-fA-F_]+|\d+", body)
    return ", ".join(token.replace("_", "") for token in tokens)


def duration_secs(text: str, name: str) -> int:
    """提取 `const NAME: Duration = Duration::from_secs(<整数表达式>)` 并求值。

    表达式只允许数字/括号/四则运算（机械提取，不执行任意代码）。
    """
    match = re.search(
        r"const\s+%s\s*:\s*Duration\s*=\s*Duration::from_secs\(([0-9\s*+()]+)\)" % re.escape(name),
        text,
    )
    if not match:
        raise KeyError("缺少时长常量 %s" % name)
    expr = match.group(1).strip()
    if not re.fullmatch(r"[0-9\s*+()]+", expr):
        raise ValueError("时长常量 %s 含非数字表达式：%r" % (name, expr))
    return int(eval(expr, {"__builtins__": {}}, {}))  # noqa: S307（白名单字符已校验）


def struct_string_fields(text: str, name: str) -> list:
    """提取 `struct NAME { pub a: String, ... }` 的字段名序列。"""
    match = re.search(r"struct\s+%s\s*\{(.*?)\n\}" % re.escape(name), text, re.S)
    if not match:
        raise KeyError("缺少结构体 %s" % name)
    return re.findall(r"pub\s+(\w+)\s*:\s*String", match.group(1))


def fn_body(text: str, name: str) -> str:
    """取函数体（从 `fn NAME` 到下一个顶层 `}` 之前，粗略但足够机械提取）。"""
    match = re.search(r"fn\s+%s\b" % re.escape(name), text)
    if not match:
        raise KeyError("缺少函数 %s" % name)
    start = match.end()
    # 以 `\n}` （顶层花括号）作为结束；找不到则取到文件尾
    end = text.find("\n}", start)
    return text[start:] if end < 0 else text[start:end]


def proto_field_tags(body: str) -> list:
    """提取 proto 构造里的字段 tag（`(N, Field::..)` 与 `string_field(N` / `bytes_field(N`）。"""
    tags = [int(x) for x in re.findall(r"\((\d+),\s*Field::", body)]
    tags += [int(x) for x in re.findall(r"(?:string|bytes)_field\((\d+)", body)]
    return tags



def main() -> int:
    ap = argparse.ArgumentParser(description="生成短剧源自用常量片段")
    ap.add_argument("--rust-src", default=str(RUST_SRC))
    ap.add_argument("--out", default=str(OUT))
    ap.add_argument(
        "--rust-ref",
        default=DEFAULT_RUST_REF,
        help="按 git ref 读取竞品源（默认 origin/master；传空串则读工作树）",
    )
    args = ap.parse_args()

    rust = Path(args.rust_src)
    out = Path(args.out)
    ref = args.rust_ref or ""
    if not rust.exists():
        print("[FATAL] 竞品源码目录不存在：%s" % rust)
        return 2

    v5 = read_rust(rust, "sign/v5.rs", ref)
    tables = read_rust(rust, "sign/v5_tables.rs", ref)
    video = read_rust(rust, "endpoints/video.rs", ref)
    device_crypto = read_rust(rust, "device/crypto.rs", ref)
    register = read_rust(rust, "device/register.rs", ref)
    # 4.12（9.6.11）：匿名增强 V5 取流所需的三个新增提取源
    identity = read_rust(rust, "upstream/playback_identity.rs", ref)
    gorgon = read_rust(rust, "sign/gorgon.rs", ref)


    # ---- 匿名身份（playback_identity.rs）----
    anon_id_fields = struct_string_fields(identity, "PlaybackDevice")
    anon_ua = quoted_str_const(identity, "MINI_REEL_UA")
    anon_timing = [
        duration_secs(identity, "IDENTITY_TTL"),
        duration_secs(identity, "REGISTER_BACKOFF"),
        duration_secs(identity, "EMPTY_REFRESH_INTERVAL"),
    ]
    anon_profile = [
        string_const(v5, "ANONYMOUS_RESOLUTION"),
        string_const(v5, "ANONYMOUS_DPI"),
        string_const(v5, "ANONYMOUS_ROM_VERSION"),
    ]

    # ---- 端点（endpoints/video.rs）----
    anon_path = quoted_str_const(video, "ANONYMOUS_PLAYER_URL")
    anon_body_fn = fn_body(video, "anonymous_playback_body")
    anon_body_fields = re.findall(r'"(\w+)"\s*:', anon_body_fn)

    # ---- TTEncrypt 头归一化长度（device/crypto.rs）----
    gzip_header = re.search(r"out\[\.\.(\d+)\]\.copy_from_slice", device_crypto)
    if not gzip_header:
        raise KeyError("缺少 TTEncrypt gzip 头归一化长度")
    ttenc_header_len = int(gzip_header.group(1))

    # ---- gorgon 8404 变体（sign/gorgon.rs）----
    gorgon_body = fn_body(gorgon, "generate_v5_gorgon")
    gorgon_magic = re.search(r"&(\d+)u32\.to_le_bytes", gorgon_body)
    if not gorgon_magic:
        raise KeyError("缺少 gorgon 魔数")
    gorgon_key_block = re.search(r"let key = \[(.*?)\];", gorgon_body, re.S)
    if not gorgon_key_block:
        raise KeyError("缺少 gorgon key 数组")
    gorgon_static_key = re.findall(r"0x[0-9a-fA-F]+", gorgon_key_block.group(1))
    if len(gorgon_static_key) != 5:
        raise ValueError("gorgon key 静态字面量数量异常：%d" % len(gorgon_static_key))
    # quirk 断言：KSA 必须是「赋值」而非交换（上游 wire 输出的一部分）
    if "table[index] = table[j];" not in gorgon_body:
        raise ValueError("gorgon KSA quirk（table[index] = table[j]）不存在")

    # ---- 增强 medusa 字段表（sign/v5.rs）----
    anon_medusa_body = fn_body(v5, "anonymous_medusa")
    message_block = re.search(r"let message = proto\(&\[(.*?)\]\);", anon_medusa_body, re.S)
    if not message_block:
        raise KeyError("缺少 anonymous_medusa 的 message 字段块")
    medusa_field_order = proto_field_tags(message_block.group(1))
    if len(medusa_field_order) < 10:
        raise ValueError("medusa 字段数异常：%d" % len(medusa_field_order))

    values = {
        "SBOX_HEX": string_const(tables, "SBOX_HEX"),
        "HASH_TABLE": normalize_numbers(array_body(tables, "HASH_TABLE")),
        "SPADE_CONSTANTS": normalize_numbers(array_body(video, "SPADE_CONSTANTS")),
        "SIGN_KEY": normalize_numbers(array_body(v5, "SIGN_KEY")),
        "MAGIC": normalize_numbers(array_body(v5, "MAGIC")),
        "APP_ID": str(int_const(v5, "APP_ID")),
        "LICENSE": str(int_const(v5, "LICENSE")),
        "VERSION_CODE": string_const(v5, "VERSION_CODE"),
        "VERSION_NAME": string_const(v5, "VERSION_NAME"),
        "CHANNEL": string_const(v5, "CHANNEL"),
        "DEVICE_TYPE": string_const(v5, "DEVICE_TYPE"),
        "OS_VERSION": string_const(v5, "OS_VERSION"),
        "DEVICE_BRAND": string_const(v5, "DEVICE_BRAND"),
        "OS_API": string_const(v5, "OS_API"),
        "RESOLUTION": string_const(v5, "RESOLUTION"),
        "DPI": string_const(v5, "DPI"),
        "USER_AGENT": quoted_str_const(v5, "USER_AGENT"),
        "PKG_NAME": string_const(register, "PKG_NAME"),
        "SDK_VERSION": string_const(register, "SDK_VERSION"),
        "TT_FIXED_STRING_B64": string_const(device_crypto, "TT_FIXED_STRING_B64"),
        "TT_MAGIC": normalize_numbers(array_body(device_crypto, "TT_MAGIC")),
        "REGISTER_KEY_MASTER_HEX": string_const(device_crypto, "REGISTER_KEY_MASTER_HEX"),
        "REGISTER_KEY_REQ_KEY_B64": string_const(device_crypto, "REGISTER_KEY_REQ_KEY_B64"),
        # 4.12（9.6.11b）匿名增强 V5：身份 / 时序 / 画像
        "ANON_UA": anon_ua,
        "ANON_ID_FIELDS": ", ".join(anon_id_fields),
        "ANON_TIMING": ", ".join(str(v) for v in anon_timing),
        "ANON_PROFILE": ", ".join(anon_profile),
        "ANON_PATH": anon_path,
        "ANON_BODY_FIELDS": ", ".join(dict.fromkeys(anon_body_fields)),
        "TTENC_GZIP_HEADER_LEN": str(ttenc_header_len),
        "GORGON_MAGIC": gorgon_magic.group(1),
        "GORGON_STATIC_KEY": ", ".join(gorgon_static_key),
        "MEDUSA_FIELD_ORDER": ", ".join(str(t) for t in medusa_field_order),
    }

    # 4.12 断言（js-anon-impl.md §1.3）：缺一即失败，只打印键名不打印值
    required = [
        "ANON_UA", "ANON_ID_FIELDS", "ANON_TIMING", "ANON_PROFILE", "ANON_PATH",
        "ANON_BODY_FIELDS", "TTENC_GZIP_HEADER_LEN", "GORGON_MAGIC",
        "GORGON_STATIC_KEY", "MEDUSA_FIELD_ORDER",
    ]
    missing = [name for name in required if not values.get(name)]
    if missing:
        print("[FATAL] 缺少必需常量：%s" % ", ".join(missing))
        return 1
    if ttenc_header_len != 10:
        print("[FATAL] TTENC_GZIP_HEADER_LEN != 10（实际 %d）" % ttenc_header_len)
        return 1
    if len(anon_id_fields) != 6:
        print("[FATAL] 匿名身份字段数 != 6（实际 %d）" % len(anon_id_fields))
        return 1
    if len(values["USER_AGENT"]) < 10 or len(values["ANON_UA"]) < 10:
        print("[FATAL] UA 常量提取为空（USER_AGENT/ANON_UA 至少一个长度异常）")
        return 1

    lines = [
        "/* 自动生成：scripts/gen_sd_source_tables.py（本地自用，勿提交/勿内置） */",
        "var SDC = {",
    ]
    array_names = {
        "HASH_TABLE", "SPADE_CONSTANTS", "SIGN_KEY", "MAGIC", "TT_MAGIC",
        "MEDUSA_FIELD_ORDER", "GORGON_STATIC_KEY",
    }
    int_names = {"APP_ID", "LICENSE", "TTENC_GZIP_HEADER_LEN", "GORGON_MAGIC"}

    for name, value in values.items():
        if name in array_names:
            lines.append("  %s: [%s]," % (name, value))
        elif name in int_names:
            lines.append("  %s: %s," % (name, value))
        else:
            escaped = value.replace("\\", "\\\\").replace('"', '\\"')
            lines.append('  %s: "%s",' % (name, escaped))
    lines.append("};")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")

    print("[OK] 已生成 %s" % out.relative_to(REPO))
    for name, value in values.items():
        if name.endswith("_KEY") or name in ("SBOX_HEX", "TT_FIXED_STRING_B64"):
            print("  - %s: len=%d（值不回显）" % (name, len(value) if not value.startswith("[") else value.count(",") + 1))
        else:
            print("  - %s: %s" % (name, "array" if "," in value and any(c.isdigit() for c in value) else "scalar"))
    return 0


if __name__ == "__main__":
    sys.exit(main())

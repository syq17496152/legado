# -*- coding: utf-8 -*-
"""
皮皮喵(ppcat)漫画源 → legado 书源 批量转换器
数据源：comic-forge/store-snapshot/store.json（493 条明文快照）
输出：legado 可导入的 BookSource JSON 数组 + 转换报告
"""
import json, re, io, sys, collections

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')

SRC = r"F:\myself\github\WeAgentChat\temp\legado\research\forks-comparison\comic-forge\store-snapshot\store.json"
DST = r"F:\myself\github\WeAgentChat\temp\legado\temp\converted\皮皮喵漫画书源_legado格式_483条_修复版.json"

# ---------------- 顶层 @ 拆分（引号/花括号感知，复刻 comic-forge _splitTopAt）----------------
def split_top_at(s):
    out, buf = [], []
    depth = 0
    quote = None
    for c in s:
        if quote:
            buf.append(c)
            if c == quote:
                quote = None
            continue
        if c in ('"', "'"):
            quote = c
            buf.append(c)
            continue
        if c in ('{', '['):
            depth += 1
        elif c in ('}', ']'):
            depth -= 1
        if c == '@' and depth == 0:
            out.append(''.join(buf))
            buf = []
            continue
        buf.append(c)
    out.append(''.join(buf))
    return out

def lenient_json_map(raw):
    raw = raw.strip()
    try:
        j = json.loads(raw)
        if isinstance(j, dict):
            return {str(k): str(v) for k, v in j.items()}
    except Exception:
        pass
    s = raw.replace("'", '"')
    s = re.sub(r'([{,]\s*)([A-Za-z0-9_\-]+)\s*:', r'\1"\2":', s)
    try:
        j = json.loads(s)
        if isinstance(j, dict):
            return {str(k): str(v) for k, v in j.items()}
    except Exception:
        pass
    out = {}
    for kv in re.sub(r'^\{|\}$', '', raw).split(','):
        m = re.search(r'[:=]', kv)
        if m:
            k = kv[:m.start()].strip().strip('"\'')
            v = kv[m.start()+1:].strip().strip('"\'')
            if k:
                out[k] = v
    return out

# ---------------- URL 转换 ----------------
def ph_replace(x):
    """ppcat 占位符 → legado 模板
    ① {{...}} 算术模板内：searchPage→page、searchKey→key（裸变量，防嵌套花括号）
    ② 模板外：searchKey→{{key}}、searchPage→{{page}}
    ③ 皮皮喵单花括号页码语法 {,searchPage} → legado <,{{page}}>（首页空、后续页码）
    """
    def inner(m):
        body = m.group(1)
        body = re.sub(r'\bsearchPage\b', 'page', body)
        body = re.sub(r'\bsearchKey\b', 'key', body)
        return '{{' + body + '}}'
    x = re.sub(r'\{\{([^{}]*)\}\}', inner, x)
    # 源数据拼写/括号错误修正
    x = x.replace('srarchPage', 'searchPage')          # 神漫画拼写错误
    x = x.replace('{,searchPage/}', '<,{{page}}>/')    # 168漫画括号错位
    # 皮皮喵通用花括号页码枚举 {,A,B,C} → legado 尖括号枚举 <,A,B,C>
    # （首页空项；内容里的 searchKey/searchPage 由后续替换处理）
    if '{,' in x:
        x = re.sub(r'\{,(.*)\}', r'<,\1>', x, count=1)
    x = re.sub(r'\bsearchKey\b', '{{key}}', x)
    x = re.sub(r'\bsearchPage\b', '{{page}}', x)
    # 下划线粘连形态（searchKey_searchPage / category-4_searchPage 等）
    x = x.replace('searchKey_', '{{key}}_')
    x = x.replace('_searchKey', '_{{key}}')
    x = x.replace('searchPage_', '{{page}}_')
    x = x.replace('_searchPage', '_{{page}}')
    # 字母前缀粘连形态（-psearchPage/ / -ksearchKey.htm）
    x = re.sub(r'([A-Za-z])searchPage', r'\1{{page}}', x)
    x = re.sub(r'([A-Za-z])searchKey', r'\1{{key}}', x)
    return x

def convert_url(raw):
    """ppcat 规则 URL → legado URL（含 @POST 三段式 → option JSON）"""
    if not raw or not raw.strip():
        return raw or ''
    parts = split_top_at(raw.strip())
    url = parts[0].strip()
    headers, json_body, form_body = {}, None, None
    for p in parts[1:]:
        t = p.strip()
        if not t:
            continue
        low = t.lower()
        if low.startswith('header:'):
            headers.update(lenient_json_map(t[7:]))
        elif low == 'postjson':
            headers.setdefault('Content-Type', 'application/json')
        elif low in ('post', 'postform', 'nofetch'):
            pass
        elif t.startswith('{') or t.startswith('['):
            json_body = t
        elif '=' in t:
            form_body = t
    url2 = ph_replace(url)
    if json_body:
        jb = ph_replace(json_body)
        return url2 + ',{"method":"POST","body":' + jb + \
            (',"headers":' + json.dumps(headers, ensure_ascii=False, separators=(',', ':')) if headers else '') + '}'
    if form_body:
        fb = ph_replace(form_body)
        return url2 + ',{"method":"POST","body":' + json.dumps(fb, ensure_ascii=False) + ',"charset":"utf-8"}'
    return url2

def convert_explore(raw):
    """发现页多行 `名称::url`：逐行转换 URL"""
    if not raw:
        return raw
    lines = []
    for line in raw.split('\n'):
        l = line.strip()
        if not l:
            continue
        idx = l.find('::')
        if idx > 0:
            lines.append(l[:idx] + '::' + convert_url(l[idx+2:]))
        else:
            lines.append(convert_url(l))
    return '\n'.join(lines)

# ---------------- 规则转换 ----------------
REVERSE_JS = ("@js:var __o=[];for(var __i=result.size()-1;__i>=0;__i--)"
              "{__o.push(result.get(__i))}__o")

EXTRACT_FNS = {'text', 'textNodes', 'ownText', 'html', 'all', 'href', 'src',
               'content', 'alt', 'title', 'value'}

def _reverse_wrap(code):
    """JS 体反转后缀（Rhino NativeArray 有 reverse()；Java List 走 size/get 逆序）"""
    return ("__ppr instanceof Array?__ppr.reverse():"
            "(function(){var o=[];for(var i=__ppr.size()-1;i>=0;i--)"
            "{o.push(__ppr.get(i))}return o})()")

def _css_reverse(body):
    """CSS 形态倒序：[-1:0] 插在末段选择器后、提取函数前（AnalyzeByJSoup.kt:370 区间反向）"""
    idx = body.rfind('@')
    if idx >= 0 and body[idx+1:] in EXTRACT_FNS:
        return body[:idx] + '[-1:0]' + body[idx:]
    return body + '[-1:0]'
def _protect_js(rule):
    """把 {{...}}、@js:、<js></js> 的 JS 部分用占位符保护"""
    stash = []
    def put(s):
        stash.append(s)
        return '\x00%d\x00' % (len(stash) - 1)

    def repl_braces(m):
        return put(m.group(0))
    r = re.sub(r'\{\{[\s\S]*?\}\}', repl_braces, rule)
    r = re.sub(r'<js>[\s\S]*?</js>', repl_braces, r)

    def repl_js(m):
        return m.group(1) + put(m.group(2))
    r = re.sub(r'(@js:)([\s\S]*)$', repl_js, r)
    return r, stash

def _restore(r, stash):
    for i, s in enumerate(stash):
        r = r.replace('\x00%d\x00' % i, s)
    return r

def convert_rule(rule, is_content=False):
    """ppcat 规则 → legado 规则"""
    if not rule or not rule.strip():
        return rule
    r = rule.strip()

    # 0) 皮皮喵 - 前缀列表倒序（legado 无此前缀，AnalyzeByJSoup 只认区间反向）
    if r.startswith('-'):
        body = r[1:].strip()
        # 皮皮喵双保险写法：段内可能残留字面 ' reverse'（先于其他处理删除，防双词类名）
        at0 = body.find('@')
        head0 = body[:at0] if at0 > 0 else body
        if head0.endswith(' reverse'):
            body = head0[:-len(' reverse')] + (body[at0:] if at0 > 0 else '')
        low = body.lower()
        if body.startswith(('$.', '$[')):
            r = body + REVERSE_JS                    # jsonpath：追加 @js 反转段
        elif low.startswith('@json:'):
            r = body + REVERSE_JS                    # @Json: 前缀同 jsonpath
        elif low.startswith('@js:'):
            r = '@js:var __ppr=(function(){' + body[4:] + "})();" + _reverse_wrap('')
        elif body.startswith('<js>'):
            inner = body[4:-6] if body.endswith('</js>') else body[4:]
            r = ('<js>var __ppr=(function(){' + inner + "})();" + _reverse_wrap('') + '</js>')
        else:
            r = _css_reverse(body)                   # CSS 简写：末段区间反向

    r, stash = _protect_js(r)

    # 1) `-xxx reverse` → `-xxx`（legado - 前缀已表达倒序；兜底：首段反向标记）
    if ' reverse' in r and '@' in r:
        at0 = r.find('@')
        head0 = r[:at0]
        if head0.endswith(' reverse'):
            r = head0[:-len(' reverse')] + r[at0:]

    # 2) 单 # 升级为 ##（皮皮喵 `#正则` 删除 / `#正则#替换`）
    if '#' in r and '##' not in r:
        singles = [m.start() for m in re.finditer(r'(?<!#)#(?!#)', r)]
        if len(singles) == 1:
            i = singles[0]
            r = r[:i] + '##' + r[i+1:]
        elif len(singles) == 2:
            a, b = singles
            # 确认 a<b 且 a 前非 $（排除十六进制等误伤风险较低）
            r = r[:a] + '##' + r[a+1:b] + '##' + r[b+1:]
        # >=3 个保守不转，留待人工

    # 3) jsonpath 单 | 备选升级为 ||（仅 $. 开头的 jsonpath 段内）
    def fix_pipe(m):
        seg = m.group(0)
        return re.sub(r'(?<!\|)\|(?!\|)', '||', seg)
    r = re.sub(r'\$\.[^@\s#]*', fix_pipe, r)

    r = _restore(r, stash)

    # 4) 取图规则 $ 前缀纯 JS（legado 无此语法，$: 后非 ./[ 会掉进 CSS 分支）
    #    → 剥离 $ 后用 <js></js> 包裹；JS 体 html→result（词边界，防误伤 text/html 等字符串）
    if is_content:
        rs = r.strip()
        if rs.startswith('$') and not rs.startswith(('$.', '$[', '${')):
            js = rs[1:]
            js = re.sub(r'\bhtml\b', 'result', js)
            if 'function getImgList' in js:
                calls = len(re.findall(r'getImgList\s*\(\s*(?:html|result)?\s*\)', js))
                if calls == 1:  # 仅定义无调用 → 补调用（皮皮喵 getImgList 契约）
                    js = js + '\ngetImgList(result)'
            r = '<js>' + js + '</js>'

    # 5) 目标引擎「规则模式」适配（NEW-67，真机引擎实证）
    r = _strip_ppcat_disable_filter(r)
    r = _js_get_literal_to_var(r)
    r = _braces_only_to_js(r)
    r = _get_var_to_js(r)

    # 6) 皮皮喵宿主专属 JS API 可移植化（NEW-68）
    r = _port_ppcat_host_api(r)

    # 7) 皮皮喵 URL 选项指令清理（NEW-69 / NEW-78：剥离 `@Header:` 并收集语义至 `_PENDING_HEADERS`）
    #    + JS 体内裸 `@get:{x}` 映射
    #    说明：非 JS 模式下 `_get_var_to_js` 已把 `@get:{x}` 消费成 `@js:` 拼接 ⇒ 此处只对
    #    **JS 模式规则**（`@js:`/`<js>`/`$` 等，`_get_var_to_js` 对它早退）里残留的裸占位生效。
    r = _extract_ppcat_headers(r)
    r = _bare_get_in_code_to_var(r)
    return r

# ---------------- 目标引擎（legado）规则模式适配 ----------------
# 背景（2026-10-16 真机引擎实证，NEW-67）：目标引擎 `AnalyzeRule.SourceRule.init`（AnalyzeRule.kt:683-689）
# 在规则**含 `{{…}}` 或 `@get:{…}` 且其前文没有 `##`** 时把模式切成 `Mode.Regex`，随后整条规则被当
# **正则**编译（AnalyzeByRegex.kt:14）⇒ 两类必崩：
#   ① 规则值整体为 `{{JS 表达式}}`（皮皮喵「用 JS 决定属性」写法）⇒ PatternSyntaxException
#   ② URL 模板里含 `@get:{var}`（目标引擎变量读取语法）⇒ 整条 URL 被当正则 ⇒ 同崩
# 另：皮皮喵 `java.fns.*` 命名空间在目标引擎**不存在**（`java` = AnalyzeRule，只暴露 get/put/ajax…）
# ⇒ 皮皮喵「远程禁用清单」过滤器（149 条源）抛 TypeError；且它依赖**皮皮喵自有的远程服务**
# （第三方外呼 + 可用性不可保证）⇒ 转换时**整体剥离**，保留其兜底语义（直接返回 result）。
_DISABLE_LIST_RE = re.compile(
    r"java\.fns\.(?P<n>[A-Za-z0-9_]+)\s*=\s*java\.fns\.(?P=n)\s*\|\|\s*JSON\.parse\(java\.ajax\([^)]*\)\)\s*;"
    r"\s*java\.fns\.(?P=n)\.indexOf\(\(result\|\|''\)\.replace\(/\\n/g,''\)\.trim\(\)\)\s*==\s*-1\s*\?\s*result\s*:\s*''"
)


def _strip_ppcat_disable_filter(rule):
    """剥离皮皮喵「远程禁用清单」过滤器（第三方外呼 + 目标引擎无 java.fns）⇒ 保留 result 兜底。"""
    return _DISABLE_LIST_RE.sub("result", rule)


def _braces_only_to_js(rule):
    """规则值整体为 {{expr}} ⇒ @js:expr（否则会被目标引擎切成 Regex 模式而崩）。"""
    s = rule.strip()
    if len(s) > 4 and s.startswith("{{") and s.endswith("}}"):
        inner = s[2:-2]
        if "{{" not in inner and "}}" not in inner:
            return "@js:" + inner.strip()
    return rule


def _get_var_to_js(rule):
    """非 JS 前缀规则里的 `@get:{x}` ⇒ `@js:` 字符串拼接（防被切成 Regex 模式）。"""
    if "@get:{" not in rule:
        return rule
    low = rule.lstrip().lower()
    if low.startswith(("@js:", "@json:", "@css:", "<js>", "$.", "$[", "/")):
        return rule  # 已是 JS/JSON/XPath 模式（前文含标记不触发切换），保持原样
    parts = re.split(r"@get:\{([^}]+)\}", rule)
    if len(parts) < 3:
        return rule
    js = []
    for i, seg in enumerate(parts):
        if i % 2 == 0:
            if seg:
                js.append(json.dumps(seg, ensure_ascii=False))
        else:
            js.append("java.get(%s)" % json.dumps(seg, ensure_ascii=False))
    return "@js:" + "+".join(js)


# JS 体里被当成**字面量**写的皮皮喵变量占位（皮皮喵在跑 JS 前会先替换；目标引擎不替换 ⇒ 既取不到值，
# 又会让 `@get:` 标记把整条规则切成 Regex 模式）⇒ 改成目标引擎的变量读取 `java.get("x")`。
_JS_GET_LITERAL_RE = re.compile(r'unescape\(\s*"@get:\{([^}]+)\}"\s*\)')


def _js_get_literal_to_var(rule):
    return _JS_GET_LITERAL_RE.sub(lambda m: 'unescape(java.get("%s"))' % m.group(1), rule)


# ---------------- 皮皮喵「URL 选项指令」清理（NEW-69 / NEW-78，真机引擎 + JS 编译实证） ----------------
# 皮皮喵把请求选项写成**规则后缀指令**：`规则@Header:{K:V}@NoFetch@PostJson@{json}`。
# 目标引擎的等价语法只在 **URL 字段**上支持（`,{"method":…,"headers":…,"body":…}`），且转换器的
# `convert_url` 已对 searchUrl/exploreUrl 做完该转换；但指令落在**抽取规则 / JS 体内**时不会被消掉：
#   · 代码位（如 `<js>…@Header:{Referer:none} getImgList(result)</js>`）⇒ JS **语法错**（`@` 不在
#     合法 token 位）⇒ 整条规则失效（实测 21 个 JS 体编译不过，`node --check` 判据）
#   · 字符串位（如 `item+'@NoFetch'`、`…'@PostJson'`）⇒ JS 能编译，但**产出的 URL 被污染**，
#     目标引擎拿 `URL@NoFetch` 当真实地址去请求 ⇒ 图片/详情必失败
#
# NEW-69（可证等价子集）：`@Header:{…Referer:none…}` ⇒ 整体剥离：皮皮喵 `none` 的语义是「不发
#   Referer」，而目标引擎**未配置 Referer 时本就不发送** ⇒ 剥离与语义等价（与既有 `noPicReffer`
#   空 Referer 的处置同源）。`@NoFetch` ⇒ 整体剥离：皮皮喵该指令语义是「此 URL 不做请求/不走代理」，
#   而目标引擎对图片/正文地址默认就是「取到即输出」无代理 ⇒ 剥离等价；**字符串位同样剥离**
#   （否则污染 URL）。
#
# NEW-78（本批）：**其余 `@Header:` 指令同样剥离，并把其语义落到目标引擎唯一可用的「源级 header」**。
#   源码依据（本轮核实，非经验臆测）：
#     ① `BaseSource.getHeaderMap()`（BaseSource.kt:106）解析源级 `header` 字段（支持纯 JSON / `@js:` /
#        `<js>` 动态求值），`AnalyzeUrl` 构造时无条件注入（AnalyzeUrl.kt:145-153）；
#     ② 图片加载走 `OkHttpStreamFetcher.loadData ⇒ AnalyzeUrl(url, source).getGlideUrl()`
#        （OkHttpStreamFetcher.kt:142-149）⇒ **同样吃到源级 header**；
#     ③ 抽取规则（ruleContent.content / ruleSearch.coverUrl / ruleToc.chapterUrl …）在目标引擎**没有**
#        逐请求注入头的位置（URL 选项只在 URL 字段生效，且取值静态、不解析模板）。
#     ⇒ 源级 `header` 是把这些指令语义**唯一可落地**的通道（同时覆盖抽取规则、图片加载与 URL 请求）。
#   映射口径（产物形态实测 117 处 / 91 源）：
#     · 字面值（User-Agent / Cookie / accept / 字面 Referer 等）⇒ 原样并入源级 header（**不覆盖**源级
#       已显式配置的键）
#     · `Referer:none` ⇒ 丢弃（等价于目标引擎未配置即不发）
#     · `Referer:host` ⇒ 源级 `Referer=https://<源域>`（**精确等价**：皮皮喵 `host` 即「当前页主域」）
#     · `Referer:thisPage` ⇒ 同 `https://<源域>`（**近似映射·已知上限**：本意是「当前页完整 URL」，
#       静态通道只能给出同域 Referer；对只校验 Referer 主域的防盗链站点等价，对校验完整路径的站点不等价）
#     · `Host:` ⇒ **不下沉**（该键是「虚拟主机覆盖」，源级下发会把图片 CDN 的 Host 带给站点 API 请求
#       ⇒ 必然打挂站点请求）⇒ 仅留痕
#   `@PostJson`（1 处，落在规则串）本批仍留痕：POST 语义需要 URL 选项的 `method/body`，而指令不含 body。
_HEADER_ANY_RE = re.compile(r'@Header\s*:\s*\{[^{}]*\}', re.I)
_NOFETCH_ANY_RE = re.compile(r'@NoFetch\b', re.I)
# 注：`@Header:` 后紧跟 `{`（非词字符）⇒ **不能用 `\b`**（`: → {` 之间无词边界，`\b` 恒不成立，
# 会让残留判据静默漏报；本轮实测踩到过 `\b` 版本把 90 源残留报成 1 源）。
_URL_DIRECTIVE_RESID_RE = re.compile(r'@(?:Header\s*:|PostJson\b|NoFetch\b)', re.I)
_SELF_REFERER = '__SELF_REFERER__'          # `host` / `thisPage` 的哨兵，落库时按源域还原
_HDR_CANON = {
    'referer': 'Referer', 'referrer': 'Referer', 'ua': 'User-Agent',
    'user-agent': 'User-Agent', 'useragent': 'User-Agent',
    'cookie': 'Cookie', 'accept': 'Accept', 'host': 'Host',
}
# 不下沉的键（源级下发会反噬站点请求，见上方口径说明）
_HDR_NO_SINK = {'host'}
# 单源转换期间的指令 header 收集槽（main 单线程；convert_item 进入时清空、收尾时下沉）
_PENDING_HEADERS: list = []


def _parse_ppcat_header_body(inner):
    """解析 `@Header:{…}` 的内层 `K:V` 列表（兼容裸/带引号两种书写，值内允许 `,;=:/`）。

    实测两种书写并存：`{Referer:host,Cookie:__cfduid=xxx,User-Agent:Android}`（裸）与
    `{"accept":"image/webp,image/*,*/*;q=0.8","referer":thisPage}`（带引号且值内含 `,`）。
    因此**不能**简单按 `[;,]` 切分（会把带引号的值切碎 ⇒ 历史实现曾把 21 片段报成 `<malformed>`）。
    键/值分别用不同终止条件：
      · 键：到 `:` / `=` / `,` 即止（键内不会出现这些字符）
      · 值：带引号⇒读到配对标点；裸值⇒扫到下一个『`,` + `key:`』之前（避开 `a=1,b=2` 这类值）
    """
    out, i, n = {}, 0, len(inner)

    def read_quoted(j):
        q, j, buf = inner[j], j + 1, []
        while j < n:
            if inner[j] == '\\':
                buf.append(inner[j + 1] if j + 1 < n else '')
                j += 2
                continue
            if inner[j] == q:
                return ''.join(buf), j + 1
            buf.append(inner[j])
            j += 1
        return ''.join(buf), j

    def read_key(j):
        while j < n and inner[j] in ' \t\r\n':
            j += 1
        if j < n and inner[j] in '"\'':
            return read_quoted(j)
        buf = []
        while j < n and inner[j] not in ':=,':
            buf.append(inner[j])
            j += 1
        return ''.join(buf).strip(), j

    def read_value(j):
        while j < n and inner[j] in ' \t\r\n':
            j += 1
        if j < n and inner[j] in '"\'':
            return read_quoted(j)
        buf, depth = [], 0
        while j < n:
            c = inner[j]
            if c in '{[':
                depth += 1
            elif c in '}]':
                depth -= 1
            if c == ',' and depth == 0:
                k = j + 1
                while k < n and inner[k] in ' \t':
                    k += 1
                if re.match(r'[A-Za-z0-9_\-]+\s*:', inner[k:]):   # 仅当后继是 `key:` 才断
                    break
            buf.append(c)
            j += 1
        return ''.join(buf).strip(), j

    while i < n:
        while i < n and inner[i] in ' \t\r\n,':
            i += 1
        key, i = read_key(i)
        while i < n and inner[i] in ' \t\r\n':
            i += 1
        if not key or i >= n or inner[i] not in ':=':
            continue                                          # 无分隔符片段 ⇒ 丢弃（如 `{Referer host}`）
        i += 1
        val, i = read_value(i)
        low = val.strip().lower()
        if low in ('', 'none', 'null'):
            continue                                  # `Referer:none` 等 ⇒ 等价于不发
        kk = _HDR_CANON.get(key.lower(), key)
        out[kk] = _SELF_REFERER if (kk == 'Referer' and low in ('thispage', 'host')) else val
    return out


def _extract_ppcat_headers(rule):
    """剥离 `@Header:{…}` 指令并收集其语义（NEW-78）；返回剥离后的规则。

    ⚠️ 判据必须**大小写不敏感**（实测产物里 `@header:{…}` 小写书写 4 源）：历史实现用
    `if '@Header' in rule` 做前置守卫 ⇒ 小写形态被整体跳过（既不剥离也不收集）⇒ 本次由门禁
    K2 段正反双向自检当场抓到（新产物残留 4 源 / 旧产物 91 源），已改为正则守卫。
    """
    if _HEADER_ANY_RE.search(rule):
        for m in _HEADER_ANY_RE.finditer(rule):
            body = m.group(0)
            inner = body[body.find('{') + 1:body.rfind('}')] if '{' in body else ''
            hd = _parse_ppcat_header_body(inner)
            if hd:
                _PENDING_HEADERS.append(hd)
        rule = _HEADER_ANY_RE.sub('', rule)
    # NEW-69（保留）：`@NoFetch` 整体剥离（含字符串位，否则 `URL@NoFetch` 会被当真实地址请求）
    if _NOFETCH_ANY_RE.search(rule):
        rule = _NOFETCH_ANY_RE.sub('', rule)
    return rule


def _sink_pending_headers(h, url, notes):
    """把本源收集到的 `@Header:` 语义下沉到源级 header（NEW-78）。"""
    if not _PENDING_HEADERS:
        return h
    merged = dict(h or {})
    m = re.match(r'[A-Za-z][\w+.-]*://([^/?#]+)', url or '')
    host = m.group(1) if m else ''
    added = selfref = no_sink = skipped = 0
    for hd in _PENDING_HEADERS:
        for k, v in hd.items():
            if k.lower() in _HDR_NO_SINK:
                no_sink += 1
                continue
            if k in merged:
                skipped += 1                              # 源级已显式配置 ⇒ 不覆盖
                continue
            if v == _SELF_REFERER:
                if not host:
                    skipped += 1
                    continue
                merged[k] = 'https://' + host
                selfref += 1
            else:
                merged[k] = v
            added += 1
    notes.append('NEW-78：规则内 `@Header:` → 源级 header（新增 %d 项/Referer 同域近似 %d 项/'
                 '跳过 %d 项/未下沉 Host %d 项）' % (added, selfref, skipped, no_sink))
    return merged


def _replace_outside_strings(text, pattern, repl):
    """把 text 中**不在引号内**的 pattern 命中替换为 repl（引号体原样拷贝，防改坏字符串）。"""
    out, i = [], 0
    while i < len(text):
        c = text[i]
        if c in ('"', "'"):
            q = c
            j = i + 1
            while j < len(text):
                if text[j] == '\\':
                    j += 2
                    continue
                if text[j] == q:
                    break
                j += 1
            out.append(text[i:j + 1])
            i = j + 1
            continue
        m = pattern.match(text, i)
        if m:
            out.append(repl(m))
            i = m.end()
            continue
        out.append(c)
        i += 1
    return ''.join(out)


# JS 体内被误当**代码**写的皮皮喵变量占位（裸 `@get:{x}`，未加引号）：皮皮喵在跑 JS 前会把它
# 文本替换成变量值；目标引擎不替换 ⇒ 既是**语法错**（`@` 非法 token）又取不到值。
# 目标引擎等价写法＝`java.get("x")`（与 `_js_get_literal_to_var` 同语义）。
_BARE_GET_RE = re.compile(r'@get:\{([^{}]+)\}')


def _bare_get_in_code_to_var(rule):
    return _replace_outside_strings(
        rule, _BARE_GET_RE, lambda m: 'java.get(%s)' % json.dumps(m.group(1), ensure_ascii=False))


# ---------------- 源级转换 ----------------
# 背景：皮皮喵系 legado 派生应用，其 JS 运行时**额外**暴露了一批目标引擎不存在的宿主 API：
#   java.atob / java.aJax（大小写变体）/ java.postForm / java.getHostObj / java.curl /
#   java.fetch / java.getdirecturl / java.fns.{CryptoJS,AES_Decrypt,CryptStr,plugin,getdirecturl}
# 这些符号在 legado 全不存在（`java` = AnalyzeRule 实例，方法表见
# app/src/main/java/io/legado/app/help/{JsExtensions,JsEncodeUtils}.kt）⇒ 命中即 TypeError，
# 整条规则失效。故按「语义可证等价 + 目标引擎有实现」逐类改写；无法等价者**只留痕不臆造**：
#
#   已映射（可证等价）
#     ① java.atob(x)                        → java.base64Decode(x)（hutool Base64.decodeStr，UTF-8）
#     ② java.aJax(u)                        → java.ajax(u)（实测恒单参形态，见 483 产物样本）
#     ③ java.postForm(u, body)              → java.post(u, body, {表单头}).body（jsoup Response#body()）
#     ④ java.fns.plugin                     → "ppcat"（该命名空间由 ppcat 插件注入，恒为该值）
#     ⑤ java.fns.CryptoJS.MD5(x).toString() → java.md5Encode(x)（小写 hex，与 .toString() 同值）
#     ⑥ java.fns.AES_Decrypt(d,cfg,b64)     → java.aesBase64DecodeToString(d,(cfg).key,(cfg).iv,"AES/CBC/PKCS7Padding")
#     ⑦ java.fns.CryptStr('decrypt',d,cfg)  → java.aesBase64DecodeToString(d,(cfg).key,(cfg).iv,(cfg).cipher)
#     ⑧ java[.fns].getdirecturl(b,u)        → 内联 JS 等价式（语义取自 comic-forge 兼容层
#        `app/lib/services/js_hook_flutterjs.dart`：u 为绝对 http(s) 直返；否则补 base 尾斜杠 + 去 u 首斜杠后拼接）
#     ⑨ java.fns.CryptoJS 整段样板（base64→IV=前16B、密文=其余，AES-CBC+UTF-8）→ createSymmetricCrypto 改写
#        （按 CryptoJS 语义先解码为**字节**，故走 base64DecodeToByteArray + Arrays.copyOfRange，
#          不能按 UTF-8 文本处理，否则二进制 IV/密文会被损坏）
#
#   ⑩ java.fetch(u, opt) → `java.connect(u, JSON.stringify(opt.headers))`（**同步形状适配** + 链尾
#        `.body().string()` ⇒ `.body()`；仅 method=GET + headers 为对象字面量形态；2026-10-17 新增）
#   ⑪ `(java.getHostObj(x) || {}).versionCode > N` → `false`（**判定分支降级**：宿主专用分支在目标引擎
#        不可实现 ⇒ 取源侧 fallback，为「唯一可执行语义」；精确形态 4 处；2026-10-17 新增）
#
#   不映射（目标引擎无等价面，**留痕不改写**）
#     java.getHostObj(x) 的**其余子形态** → 目标引擎无「宿主对象」概念：同一名字按参数多态
#        （宿主注入库 / 带 `.modules.curl` 的宿主模块 / **函数**（cookie getter）/ 版本对象），**不可按名映射**
#     java.curl({...})   → ppcat 原生请求，**返回 Promise**（消费侧 `.then(function(res){…res.result…})` 实证）
#        ⇒ 目标引擎 Rhino **无 Promise/微任务** ⇒ 该语义**根本不可执行**（不是「返回形状不同」而已）
#     java.fns.（混淆下标）→ `CryptoJS["x"]["y"]["z"](…)`，下标不可静态解析
_GDU_FN = ('(function(b,u){u=String(u==null?"":u);'
           'if(/^https?:\\/\\//.test(u))return u;'
           'b=String(b);if(b.charAt(b.length-1)!=="/")b+="/";'
           'return b+u.replace(/^\\//,"")})')

# 宿主版本门控的**精确形态**（大小写/空白容忍）：`(java.getHostObj(<str>) || {}).versionCode > <n>`
# 2026-10-17 实测 4 处（含 `||{}` 与 `|| {}`、`>` 与 ` > ` 两种书写）⇒ 归一到 `false`（见 _port_ppcat_host_api ⑪）
_HOST_VERSION_GATE_RE = re.compile(
    r'\(\s*java\.getHostObj\(\s*[^()]*\)\s*\|\|\s*\{\}\s*\)\s*\.\s*versionCode\s*>\s*[0-9]+')

# 正则字面量起始的「前导字符」判定集（扫括号配对/切分参数时跳过正则体，防其中的括号/逗号误判）
_REGEX_PREV = set('(,=:!&|?{[;+-*%<>~^') | {''}

# CryptoJS 样板块（18 处同构；仅 key 字面量与输出变量名不同），逐组捕获后整体改写
# 注：IV 取「前 4 个 word（=16 字节）」或「前 N 个 word」两种写法并存（CryptoJS 的 CBC 只取前 4 个
# word 作为 IV），故 slice 上界放宽为 `\d+`；密文一律从第 4 个 word 起（即第 16 字节起）。
_CRYPTOJS_BLOCK_RE = re.compile(
    r"var\s+(\w+)\s*=\s*java\.fns\.CryptoJS\s*;\s*"
    r"var\s+(\w+)\s*=\s*\1\.enc\.Base64\.parse\(\s*([^;]+?)\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\1\.lib\.WordArray\.create\(\s*\2\.words\.slice\(\s*0\s*,\s*\d+\s*\)\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\2\.words\.slice\(\s*4\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\1\.enc\.Hex\.stringify\(\s*\1\.lib\.WordArray\.create\(\s*\5\s*\)\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\1\.enc\.Utf8\.parse\(\s*('[^']*'|\"[^\"]*\")\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\1\.AES\.decrypt\(\s*\{\s*ciphertext:\s*\1\.enc\.Hex\.parse\(\s*\6\s*\)\s*\}\s*,"
    r"\s*\7\s*,\s*\{\s*iv:\s*\4\s*\}\s*\)\s*;\s*"
    r"var\s+(\w+)\s*=\s*\9\.toString\(\s*\1\.enc\.Utf8\s*\)\s*;",
    re.S)

# 同一算法的「括号成员访问 + 逗号连声明」写法变体：先规格化为上面的规范形态，再复用主正则。
# （括号键均为标识符 ⇒ 与点访问语义等价；仅在命中 java.fns.CryptoJS 时对本块做局部规格化，避免误伤他处）
_CRYPTOJS_BRACKET_WRAP_RE = re.compile(
    r"var\s+(\w+)\s*=\s*java\.fns\.CryptoJS\s*;"
    r"([\s\S]*?\w+\s*=\s*\w+\[\"toString\"\]\(\s*\1\[\"enc\"\]\[\"Utf8\"\]\s*\)\s*(?:;|,[\s\S]{0,200}?;))",
    re.S)


def _normalize_bracket_block(m):
    cj, body = m.group(1), m.group(2)
    body = re.sub(r'\[[\'"]([A-Za-z_]\w*)[\'"]\]', r'.\1', body)   # ["enc"] → .enc
    body = re.sub(r'\n\s*,\s*', ';\nvar ', body)                   # 逗号连声明 → 独立 var 语句
    return 'var %s=java.fns.CryptoJS;%s' % (cj, body)


def _match_paren(s, i):
    """s[i] == '(' 时返回配对 ')' 下标；失败返回 -1。引号/正则/括号三层感知。"""
    depth = 0
    j = i
    prev = ''
    while j < len(s):
        c = s[j]
        if c in ('"', "'"):
            q = c
            j += 1
            while j < len(s):
                if s[j] == '\\':
                    j += 2
                    continue
                if s[j] == q:
                    break
                j += 1
        elif c == '/' and prev in _REGEX_PREV:
            j += 1
            in_cls = False
            while j < len(s):
                if s[j] == '\\':
                    j += 2
                    continue
                if s[j] == '[':
                    in_cls = True
                elif s[j] == ']':
                    in_cls = False
                elif s[j] == '/' and not in_cls:
                    break
                j += 1
        elif c == '(':
            depth += 1
        elif c == ')':
            depth -= 1
            if depth == 0:
                return j
        if c not in ' \t\n\r':
            prev = c
        j += 1
    return -1


def _split_args(s):
    """按顶层逗号切分实参（引号/正则/嵌套括号感知）。"""
    out, buf, depth = [], [], 0
    i, prev = 0, ''
    while i < len(s):
        c = s[i]
        if c in ('"', "'"):
            q = c
            buf.append(c)
            i += 1
            while i < len(s):
                buf.append(s[i])
                if s[i] == '\\':
                    i += 1
                    if i < len(s):
                        buf.append(s[i])
                elif s[i] == q:
                    i += 1
                    break
                i += 1
            prev = q
            continue
        if c == '/' and prev in _REGEX_PREV:
            buf.append(c)
            i += 1
            in_cls = False
            while i < len(s):
                buf.append(s[i])
                if s[i] == '\\':
                    i += 1
                    if i < len(s):
                        buf.append(s[i])
                elif s[i] == '[':
                    in_cls = True
                elif s[i] == ']':
                    in_cls = False
                elif s[i] == '/' and not in_cls:
                    i += 1
                    break
                i += 1
            prev = '/'
            continue
        if c in '([{':
            depth += 1
        elif c in ')]}':
            depth -= 1
        if c == ',' and depth == 0:
            out.append(''.join(buf))
            buf = []
            if c not in ' \t\n\r':
                prev = c
            i += 1
            continue
        buf.append(c)
        if c not in ' \t\n\r':
            prev = c
        i += 1
    out.append(''.join(buf))
    return out


def _map_calls(rule, name, build):
    """把 rule 中全部 `name(...)` 调用按实参列表交给 build(args) 重建；解析失败则原样保留。"""
    res, i = [], 0
    token = name + '('
    while True:
        idx = rule.find(token, i)
        if idx < 0:
            res.append(rule[i:])
            break
        open_i = idx + len(token) - 1
        close_i = _match_paren(rule, open_i)
        if close_i < 0:
            res.append(rule[i:])
            break
        args = [a.strip() for a in _split_args(rule[open_i + 1:close_i])]
        res.append(rule[i:idx])
        res.append(build(args))
        i = close_i + 1
    return ''.join(res)


def _cryptojs_block_repl(m):
    """CryptoJS 样板块 → 目标引擎 createSymmetricCrypto 等价改写（IV=前16B、密文=其余）。

    捕获组：1 CryptoJS / 2 parsedData / 3 输入表达式 / 4 iv / 5 encryptedWords / 6 encryptedHex /
            7 key 变量 / 8 key 字面量 / 9 解密结果变量 / 10 输出变量
    """
    _cj, _parsed, data, _iv, _ew, _eh, _keyvar, keylit, _dec, outvar = m.groups()
    return ('var __cjRaw=java.base64DecodeToByteArray(%s);'
            'var __cjIv=Packages.java.util.Arrays.copyOfRange(__cjRaw,0,16);'
            'var __cjCt=Packages.java.util.Arrays.copyOfRange(__cjRaw,16,__cjRaw.length);'
            'var %s=java.bytesToStr(java.createSymmetricCrypto("AES/CBC/PKCS5Padding",'
            'java.strToBytes(%s),__cjIv).decrypt(__cjCt));' % (data, outvar, keylit))


def _port_ppcat_host_api(rule):
    """皮皮喵宿主专属 JS API → 目标引擎可执行等价式（未能等价者原样保留，由 convert_item 留痕）。"""
    if not rule or not any(t in rule for t in (
            'java.fns.', 'java.atob', 'java.aJax', 'java.postForm', 'java.getHostObj',
            'java.getdirecturl', 'java.curl', 'java.fetch')):
        return rule
    r = rule

    # ⑨ CryptoJS 整段样板（须先于 ⑤/① 等细粒度替换，否则样板内的 CryptoJS 引用会被拆散）
    #   先规格化「括号访问 + 逗号连声明」变体，再统一走规范形态正则
    r = _CRYPTOJS_BRACKET_WRAP_RE.sub(_normalize_bracket_block, r)
    r = _CRYPTOJS_BLOCK_RE.sub(_cryptojs_block_repl, r)

    # ⑤ MD5：CryptoJS.MD5(x).toString() → java.md5Encode(x)
    r = r.replace('java.fns.CryptoJS.MD5(', 'java.md5Encode(')

    # ⑥ AES_Decrypt(data, {key,iv}, base64?) —— 目标引擎无 java.fns，改调 aesBase64DecodeToString
    def _aes(args):
        if len(args) < 2:
            return 'java.fns.AES_Decrypt(' + ','.join(args) + ')'
        cfg = args[1]
        raw = not (len(args) > 2 and args[2].lower() == 'false')
        fn = 'java.aesBase64DecodeToString' if raw else 'java.aesDecodeToString'
        return '%s(%s,(%s).key,(%s).iv,"AES/CBC/PKCS7Padding")' % (fn, args[0], cfg, cfg)
    r = _map_calls(r, 'java.fns.AES_Decrypt', _aes)

    # ⑦ CryptStr(op, data, cfg) —— 仅 decrypt 方向有目标引擎等价（encrypt 无对应，保留原样）
    def _cryptstr(args):
        if len(args) != 3 or args[0].strip().strip('"\'') != 'decrypt':
            return 'java.fns.CryptStr(' + ','.join(args) + ')'
        cfg = args[2]
        return 'java.aesBase64DecodeToString(%s,(%s).key,(%s).iv,(%s).cipher)' % (args[1], cfg, cfg, cfg)
    r = _map_calls(r, 'java.fns.CryptStr', _cryptstr)

    # ④ plugin 命名空间恒为 ppcat
    r = r.replace('java.fns.plugin', '"ppcat"')

    # ③ postForm(url, body) → java.post(url, body, {表单头}).body（jsoup Response#body() 取文本）
    def _postform(args):
        if len(args) != 2:
            return 'java.postForm(' + ','.join(args) + ')'
        return ('java.post(%s,%s,{"Content-Type":"application/x-www-form-urlencoded"}).body'
                % (args[0], args[1]))
    r = _map_calls(r, 'java.postForm', _postform)

    # ② aJax（大小写变体）→ ajax
    r = r.replace('java.aJax(', 'java.ajax(')

    # ① atob → base64Decode
    r = r.replace('java.atob(', 'java.base64Decode(')

    # ⑧ getdirecturl(base, path) → 内联等价式（先 fns 变体，再裸调用）
    def _gdu(args):
        if len(args) < 1:
            return 'java.getdirecturl(' + ','.join(args) + ')'
        return '%s(%s,%s)' % (_GDU_FN, args[0], args[1] if len(args) > 1 else '""')
    r = _map_calls(r, 'java.fns.getdirecturl', _gdu)
    r = _map_calls(r, 'java.getdirecturl', _gdu)

    # ⑩ fetch(url, {method, headers}) → java.connect(url, headerJson)（**同步形状适配**，2026-10-17 新增）
    #     实证（脱敏脚本 .temp/ppcat_js_err/usage.py）：该 1 处调用**同步**，结果为 Response 形状
    #     `java.fetch(u,{method:'GET',headers:{…}}).body().string()`（method 经白名单取证＝GET）。
    #     目标引擎等价面：`java.connect(urlStr, header)` 的 header 为 **JSON 串**（`JsExtensions.kt:211-212`
    #     走 `GSON.fromJsonObject<Map<String,String>>`），返回 `StrResponse`，其 `body()` **直返 String**
    #     （`help/http/StrResponse.kt:65`）⇒ ①调用改写为 `java.connect(u, JSON.stringify(headers))`；
    #     ②链尾 `.body().string()` ⇒ `.body()`（legado 无二级 `.string()`）。
    #     仅在 method=GET + headers 为对象字面量时改写（其余形态原样保留并留痕）。
    def _fetch(args):
        if len(args) != 2:
            return 'java.fetch(' + ','.join(args) + ')'
        m = re.match(r'^\s*\{\s*method\s*:\s*[\'"]([A-Za-z]+)[\'"]\s*,\s*headers\s*:\s*(\{.*\})\s*\}\s*$',
                     args[1], re.S)
        if not m or m.group(1).upper() != 'GET':
            return 'java.fetch(' + ','.join(args) + ')'
        return 'java.connect(%s, JSON.stringify(%s))' % (args[0], m.group(2))
    if 'java.fetch(' in r:
        r = _map_calls(r, 'java.fetch', _fetch)
        # 链尾适配（仅在该规则确实含 fetch 时执行，避免误伤他处）：`.body().string()` ⇒ `.body()`
        r = r.replace('.body().string()', '.body()')

    # ⑪ 宿主版本门控 `(java.getHostObj(x)||{}).versionCode > N` → `false`（**判定分支降级**，2026-10-17 新增）
    #     实证：该形态 4 处，语义＝「宿主 App 版本够新则走**宿主专用**解密/取图分支」。
    #     目标引擎**无宿主对象** ⇒ 该分支**根本不可实现**；而源侧均存在 fallback 分支（门控本身即为此设）
    #     ⇒ 令门控恒 false ＝ **取 fallback**，这是目标引擎下**唯一可执行的语义**（优于原样保留而整条规则
    #       因 TypeError 全废）。判为**语义近似**（非字节等价），故仅对该**精确形态**改写并在此留痕。
    if 'java.getHostObj' in r:
        r = _HOST_VERSION_GATE_RE.sub('false', r)

    # 不映射项：java.getHostObj（其余子形态）/ java.curl / java.fns.（混淆）原样保留（由 convert_item 留痕）
    return r


# 皮皮喵宿主专属 API 中「已映射」的符号（转换后应全部清零，供自检断言）
_PPCAT_PORTED_TOKENS = ('java.atob', 'java.aJax(', 'java.postForm(', 'java.getdirecturl', 'java.fetch(')
# 「残留但已留痕」的符号（无等价面，或个别源为**混淆书写变体**：如 AES 用 WordArray 直传 +
# hex 字面量、RC4+MD5 派生密钥等）。单源特化改写收益低于回归风险，故显式留痕而不臆造。
#
# NEW-106（2026-10-17）**调用形态取证**（脱敏脚本 ai_tests/scripts/ppcat_hostapi_shapes.py）
# ⇒ 确认下列三项**不可做「符号级 rename 映射」**，须逐源人工改写（勿再尝试自动映射）：
#   · `java.getHostObj(<str>)`：**同名异构宿主桥** —— 实测返回值随参数而异：宿主注入的库对象
#     （`window.JSZip || java.getHostObj(<str>)`，紧接 `eval(ajax(...))`）/ 带 `.modules.curl` 的
#     宿主模块 / **函数**（`var getCookie = java.getHostObj(<str>); getCookie(url, cb)`）/
#     宿主 App 版本对象（`(java.getHostObj(<str>) || {}).versionCode`）⇒ 其中 `versionCode`
#     属宿主 App 信息，**根本性无等价面**；**版本门控这一精确形态已在 ⑪ 归一为 `false`**（其余仍留痕）。
#   · `java.curl({url,header,nativeres,login,…})`：单 options 对象、常包在 `new Promise(...)` 内；
#     **消费侧实证返回 Promise**（`.then(function(res){…res.result…})`）⇒ Rhino 无 Promise ⇒ 不可执行。
#   · `java.fetch(url,{method,headers})`：**已由 ⑩ 改写**（同步形态 + GET），不再属残留。
_PPCAT_UNPORTABLE = (
    ('java.fns.', '残留 ppcat 宿主插件 API（无等价面，或源为混淆书写变体，需人工改写）'),
    ('java.getHostObj', '残留 ppcat 宿主对象 getHostObj（同名异构宿主桥：库/模块/函数/cookie getter，无等价面；版本门控形态已归一 false）'),
    ('java.curl', '残留 ppcat 原生请求 curl（返回 Promise，目标引擎 Rhino 无 Promise ⇒ 语义不可执行）'),
)


# ---------------- 源级转换 ----------------
def convert_headers(item):
    h = {}

    hd = item.get('headers')
    if isinstance(hd, dict):
        h.update({str(k): str(v) for k, v in hd.items()})
    hs = item.get('header')  # 单数："k:v\n" 行格式
    if isinstance(hs, str):
        for line in hs.split('\n'):
            line = line.strip()
            if not line:
                continue
            m = re.search(r'[:=]', line)
            if m:
                h[line[:m.start()].strip()] = line[m.start()+1:].strip()
    ck = item.get('httpCookie')
    if isinstance(ck, str) and ck.strip():
        h['Cookie'] = ck.strip()
    # 修复（2026-10-15）：原实现对 ppcat `extra.noPicReffer==true` 写入 `Referer:""`，
    # 但 ppcat 该标记语义是「**图片**请求不带 Referer」，而 legado/OkHttp 在未设置 Referer 时
    # 本就**不发送** Referer 头 ⇒ 全局写空 Referer 反而会让搜索/详情等 API 请求带上空 Referer，
    # 存在被站方 403/空响应的风险（离线 A/B 未证其益、删除严格更正确）。故**删除该 hack**。
    return h

def convert_item(item):
    """单条皮皮喵源 → legado BookSource dict。返回 (source, notes)"""
    notes = []
    _PENDING_HEADERS.clear()          # NEW-78：每次转换前清空指令 header 收集槽
    name = (item.get('bookSourceName') or item.get('sourceName') or '').strip()
    url = (item.get('bookSourceUrl') or item.get('sourceUrl') or '').strip()
    if not name or not url:
        return None, ['missing name/url']

    src = {
        'bookSourceName': name,
        'bookSourceUrl': url,
        'bookSourceType': 2,  # 漫画 = 图片类型
        'bookSourceGroup': item.get('bookSourceGroup') or '皮皮喵转换',
        'enabled': True,
        'enabledExplore': True,
    }
    h = convert_headers(item)
    if h:
        src['header'] = json.dumps(h, ensure_ascii=False)
    if item.get('loginUrl'):
        src['loginUrl'] = item['loginUrl']
    if item.get('ruleBookUrlPattern'):
        # NEW-67：`bookUrlPattern` 在目标引擎里**按正则编译**（不是规则）；皮皮喵该字段常是
        # 「URL 模板 + @get:{var}」形态（如 `…/m/detail/mc@get:{pid}`）⇒ 直接搬会 PatternSyntaxException。
        # 处置：含模板占位或非合法正则一律**丢弃**（legado 缺省 bookUrlPattern 视为"不限定"）。
        pat = str(item['ruleBookUrlPattern'])
        if '@get:{' in pat or '{{' in pat or '}}' in pat:
            notes.append('ruleBookUrlPattern 含模板占位 ⇒ 丢弃（目标引擎按正则编译，必崩）')
        else:
            try:
                re.compile(pat)
                src['bookUrlPattern'] = pat
            except re.error:
                notes.append('ruleBookUrlPattern 非合法正则 ⇒ 丢弃')

    # 搜索
    raw_su = item.get('ruleSearchUrl') or item.get('searchUrl') or ''
    if raw_su.strip() == '-':
        # 源数据用 '-' 占位表示无搜索功能：不设置 searchUrl，避免 legado 拿 '-' 当 URL 解析
        notes.append("源无搜索功能（原始 searchUrl='-'）")
    else:
        su = convert_url(raw_su)
        if su:
            src['searchUrl'] = su
            if '{,' in raw_su:
                notes.append('源数据缺陷：searchUrl 含皮皮喵花括号页码枚举/未知占位，转换后需人工复核')
    rs = {}
    m = {
        'ruleSearchList': 'bookList', 'ruleSearchName': 'name', 'ruleSearchAuthor': 'author',
        'ruleSearchCoverUrl': 'coverUrl', 'ruleSearchIntroduce': 'intro', 'ruleSearchIntro': 'intro',
        'ruleSearchKind': 'kind', 'ruleSearchLastChapter': 'lastChapter',
        'ruleSearchUpdateTime': 'updateTime', 'ruleSearchNoteUrl': 'bookUrl',
    }
    for k, v in m.items():
        if item.get(k):
            rs[v] = convert_rule(item[k])
    if rs:
        src['ruleSearch'] = rs
    if item.get('ruleSearchUrlNext'):
        notes.append('drop ruleSearchUrlNext(搜索下一页规则,legado靠{{page}}翻页)')
    if item.get('ruleSearchInit'):
        notes.append('drop ruleSearchInit')

    # 发现
    raw_eu = item.get('ruleFindUrl') or item.get('exploreUrl') or ''
    eu = convert_explore(raw_eu)
    if eu:
        src['exploreUrl'] = eu
        if '{,' in raw_eu:
            notes.append('源数据缺陷：exploreUrl 含皮皮喵花括号页码枚举/未知占位，转换后需人工复核')
        rexp = {}
        for k, v in {
            'ruleFindList': 'bookList', 'ruleFindName': 'name', 'ruleFindAuthor': 'author',
            'ruleFindCoverUrl': 'coverUrl', 'ruleFindIntroduce': 'intro', 'ruleFindKind': 'kind',
            'ruleFindLastChapter': 'lastChapter', 'ruleFindUpdateTime': 'updateTime',
            'ruleFindNoteUrl': 'bookUrl',
        }.items():
            if item.get(k):
                rexp[v] = convert_rule(item[k])
        if rexp:
            src['ruleExplore'] = rexp

    # 详情
    bi = {}
    for k, v in {
        'ruleBookInit': 'init', 'ruleBookName': 'name', 'ruleBookAuthor': 'author',
        'ruleBookKind': 'kind', 'ruleCoverUrl': 'coverUrl', 'ruleIntroduce': 'intro',
        'ruleBookIntroduce': 'intro', 'ruleBookLastChapter': 'lastChapter',
        'ruleBookUpdateTime': 'updateTime', 'ruleChapterUrl': 'tocUrl',
    }.items():
        if item.get(k):
            bi[v] = convert_rule(item[k])
    if bi:
        src['ruleBookInfo'] = bi

    # 目录
    toc = {}
    for k, v in {
        'ruleChapterList': 'chapterList', 'ruleChapterName': 'chapterName',
        'ruleContentUrl': 'chapterUrl', 'ruleChapterUrlNext': 'nextTocUrl',
        'ruleChapterTime': 'updateTime',
    }.items():
        if item.get(k):
            toc[v] = convert_rule(item[k])
    if toc:
        src['ruleToc'] = toc
    for drop_key, drop_name in [('ruleChapterCoverUrl', '章节封面'), ('ruleChapterGroup', '章节分卷'),
                                 ('ruleChapterInit', '章节init'), ('ruleBookPageContent', '分页取图')]:
        if item.get(drop_key):
            notes.append('drop %s(%s)' % (drop_key, drop_name))

    # 正文（取图）
    ct = {}
    if item.get('ruleBookContent'):
        ct['content'] = convert_rule(item['ruleBookContent'], is_content=True)
    if item.get('ruleContentUrlNext'):
        ct['nextContentUrl'] = convert_rule(item['ruleContentUrlNext'])
    if ct:
        src['ruleContent'] = ct

    for k in ('ruleContentInit', 'ruleContentWebUrl', 'xruleContentWebUrl', 'ruleWebUrl', 'xruleWebUrl',
              'isNSFW', 'bookSourceIcon', 'bookSourceNav', 'ruleSearchOther', 'ruleFindOther', 'ruleBookOther'):
        if item.get(k):
            notes.append('drop %s' % k)
    # 检测（NEW-69，改为对**转换产物**判定，避免把已剥离的 `Referer:none` 也报成待复核）：
    # 残留在产物里的皮皮喵 URL 选项语法 ⇒ 目标引擎不认（`@Header:{…}`/`@NoFetch`/`@PostJson`/
    # `@{json}`），需人工改写；`@data`/`@src` 等正常规则 token 不在本判据内（防假阳性）。
    dump = json.dumps(src, ensure_ascii=False)
    for k in ('ruleSearch', 'ruleExplore', 'ruleBookInfo', 'ruleToc', 'ruleContent'):
        g = src.get(k)
        if not isinstance(g, dict):
            continue
        for kk, v in g.items():
            if isinstance(v, str) and (_URL_DIRECTIVE_RESID_RE.search(v)
                                       or '@PostJson' in v or re.search(r'@\{\s*["\w]', v)):
                notes.append('残留 ppcat URL 选项语法(%s.%s)需人工改写' % (k, kk))
                break
        else:
            continue
        break
    for k in item:
        if k.startswith('ruleComment'):
            notes.append('drop %s(评论规则)' % k)
            break
    if item.get('extra') and isinstance(item['extra'], dict) and item['extra'].get('noPicReffer') is True:
        # 修复（2026-10-15）：不再写空 Referer（见 convert_headers 注释），仅留痕
        notes.append('noPicReffer=true → 不写 Referer（保持 legado 默认：不设置即不发 Referer）')
    # NEW-78：把本源规则里收集到的 `@Header:` 指令语义下沉到源级 header（唯一可落地通道）。
    # 必须放在**全部规则转换完成之后**（`_PENDING_HEADERS` 由 `convert_rule` 在转换过程中累积）。
    h_all = _sink_pending_headers(json.loads(src['header']) if 'header' in src else {}, url, notes)
    if h_all:
        src['header'] = json.dumps(h_all, ensure_ascii=False)
    # NEW-68：宿主专属 API 可移植性留痕 —— 已映射符号本应清零（残留即转换器缺陷，必须修）；
    # 「无等价面/混淆变体」符号允许残留，但逐条留痕，供人工改写或废弃决策。
    dump = json.dumps(src, ensure_ascii=False)
    for tok in _PPCAT_PORTED_TOKENS:
        if tok in dump:
            notes.append('转换器缺陷：宿主 API 未映射 %s' % tok)
    for tok, label in _PPCAT_UNPORTABLE:
        if tok in dump:
            notes.append(label)
    src['bookSourceComment'] = '由皮皮喵源自动转换生成（comic-forge 快照）'
    return src, notes

# ---------------- 主流程 ----------------
def main():
    with open(SRC, encoding='utf-8') as f:
        items = json.load(f)['sources']

    out, failed, all_notes = [], [], collections.Counter()
    note_by_src = {}
    for idx, item in enumerate(items):
        try:
            src, notes = convert_item(item)
            if src is None:
                failed.append((idx, item.get('bookSourceName', '?'), notes))
                continue
            out.append(src)
            if notes:
                note_by_src[src['bookSourceName']] = notes
                for n in notes:
                    all_notes[n.split('(')[0]] += 1
        except Exception as e:
            failed.append((idx, item.get('bookSourceName', '?'), ['EXC: %r' % e]))

    # 修复（2026-10-15）：按 bookSourceUrl 去重 —— legado 以 bookSourceUrl 为 @PrimaryKey
    # （`data/entities/BookSource.kt:35`），同 URL 重复条目落库会互相覆盖、导入计数错乱。
    # 保留「规则字段更全」者（以序列化长度作完备度近似）。
    def _richness(s):
        return len(json.dumps(s, ensure_ascii=False))

    dedup, dup_removed = {}, 0
    for s in out:
        u = s['bookSourceUrl']
        if u not in dedup:
            dedup[u] = s
        elif _richness(s) > _richness(dedup[u]):
            dedup[u] = s
            dup_removed += 1
        else:
            dup_removed += 1
    print("去重: 移除重复 bookSourceUrl %d 条 ⇒ 产出 %d 条" % (dup_removed, len(dedup)))
    out = list(dedup.values())

    with open(DST, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, indent=1)

    # 回读验证
    with open(DST, encoding='utf-8') as f:
        back = json.load(f)
    ok_struct = sum(1 for s in back if s.get('bookSourceUrl') and s.get('bookSourceName'))
    has_search = sum(1 for s in back if s.get('searchUrl'))
    has_content = sum(1 for s in back if (s.get('ruleContent') or {}).get('content'))
    has_post = sum(1 for s in back if '"method":"POST"' in (s.get('searchUrl') or ''))
    has_tpl = sum(1 for s in back if '{{key}}' in (s.get('searchUrl') or ''))
    bad_ph = sum(1 for s in back if 'searchKey' in json.dumps(s, ensure_ascii=False) or 'searchPage' in json.dumps(s, ensure_ascii=False))
    bad_nest = sum(1 for s in back if re.search(r'\{\{[^}]*\{\{', json.dumps(s, ensure_ascii=False)))
    bad_curly = sum(1 for s in back if '{,' in json.dumps(s, ensure_ascii=False))

    # NEW-68 宿主 API 可移植化自检（只出计数，不回显规则正文）
    dumps = [json.dumps(s, ensure_ascii=False) for s in back]
    ported_left = {t: sum(1 for d in dumps if t in d) for t in _PPCAT_PORTED_TOKENS}
    unportable = {t: sum(1 for d in dumps if t in d) for t, _ in _PPCAT_UNPORTABLE}
    n_cryptojs_left = sum(1 for d in dumps if 'java.fns.CryptoJS' in d)
    n_aesdec = sum(1 for d in dumps if 'aesBase64DecodeToString(' in d)
    n_md5 = sum(1 for d in dumps if 'java.md5Encode(' in d)
    n_gdu_inline = sum(1 for d in dumps if 'function(b,u){' in d)
    # NEW-69：URL 选项指令与裸 @get 占位残留（已剥离/已映射后仅剩「无对应面」项）
    n_urldir = sum(1 for d in dumps if _URL_DIRECTIVE_RESID_RE.search(d) or '@PostJson' in d)
    n_bareget = sum(1 for d in dumps if '@get:{' in d)
    n_noheader_none = sum(1 for d in dumps if 'Referer:none' in d or 'Referer: none' in d)

    print("=== 转换结果 ===")
    print("输入: %d 条 | 成功: %d 条 | 失败: %d 条" % (len(items), len(out), len(failed)))
    print("回读验证: %d 条结构完整 | 含searchUrl: %d | 含取图规则: %d" % (ok_struct, has_search, has_content))
    print("searchUrl 含POST option: %d 条 | 含{{key}}模板: %d 条" % (has_post, has_tpl))
    print("残留未替换占位符(searchKey/searchPage)的源: %d 条" % bad_ph)
    print("嵌套花括号残留({{...{{): %d 条" % bad_nest)
    print("皮皮喵单花括号语法残留({,x}): %d 条" % bad_curly)
    print("--- NEW-68 宿主专属 API 可移植化 ---")
    print("已映射符号残留（应全为 0）: " + ", ".join("%s=%d" % (k, v) for k, v in ported_left.items()))
    print("无等价面符号残留（允许>0，已留痕）: " + ", ".join("%s=%d" % (k, v) for k, v in unportable.items()))
    print("CryptoJS 命名空间残留: %d 条 | 新用 aesBase64DecodeToString: %d 条 | md5Encode: %d 条 | getdirecturl 内联化: %d 条"
          % (n_cryptojs_left, n_aesdec, n_md5, n_gdu_inline))
    print("--- NEW-69 URL 选项指令 / 裸占位 ---")
    print("剥离后残留 URL 选项指令（无对应面，需人工改写）: %d 条 | Referer:none 残留: %d 条 | 裸 @get:{ 残留: %d 条"
          % (n_urldir, n_noheader_none, n_bareget))
    print("输出文件: %s (%d 字节)" % (DST, len(json.dumps(out, ensure_ascii=False))))

    print("\n=== 降级/丢弃字段统计（涉及源数）===")
    for k, v in all_notes.most_common():
        print("%-40s %4d" % (k, v))

    if failed:
        print("\n=== 失败明细（脱敏：只输出索引与原因，不输出源名）===")
        for idx, name, notes in failed[:10]:
            print("  #%d len(name)=%d notes=%s" % (idx, len(str(name or '')), notes))

    # 抽查对比（脱敏：只输出结构事实，不输出源名/URL/域名）
    def _mask(u):
        u = str(u or '')
        return '(len=%d, POST=%s, {{key}}=%s, {{page}}=%s)' % (
            len(u), '"method":"POST"' in u, '{{key}}' in u, '{{page}}' in u)

    print("\n=== 抽查：POST 三段式样本（脱敏）===")
    for item in items:
        if item.get('ruleSearchUrl') and '@PostJson' in str(item.get('ruleSearchUrl')):
            src, _ = convert_item(item)
            print("searchUrl:", _mask(src.get('searchUrl')))
            print("ruleSearch keys:", sorted((src.get('ruleSearch') or {}).keys()))
            print("exploreUrl 行数:", len((src.get('exploreUrl') or '').split('\n')))
            break
    print("\n=== 抽查：相对路径样本（脱敏）===")
    for item in items:
        su = str(item.get('ruleSearchUrl') or '')
        if su and '://' not in su:
            src, _ = convert_item(item)
            print("searchUrl:", _mask(src.get('searchUrl')))
            print("ruleToc keys:", sorted((src.get('ruleToc') or {}).keys()))
            print("ruleBookInfo.tocUrl 存在:", bool((src.get('ruleBookInfo') or {}).get('tocUrl')))
            break

if __name__ == '__main__':
    main()

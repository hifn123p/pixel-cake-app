#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
kotlin-offline-syntax-gate —— 本地无构建环境下的两道静态闸门。

闸门 ①：模板感知的栈式括号配平。
  必须「模板感知」的理由（两个方向都会假绿/假红）：
    - 朴素计数：'(' 与 ')' 交叉错配会互相抵消 —— `if (a) ]` 会被判成平衡。
    - 朴素剥字符串：`"${x ?: "?"}"` 会在第二个引号处提前结束，后面的 `}"` 变成孤立括号。
  本实现用显式的 mode 栈 + 括号栈，正确处理：行注释、**可嵌套**块注释、
  字符串字面量（反斜杠转义 + 模板占位符 `${}`）、原始字符串（三连引号内同样有模板）、
  字符字面量（`'a'` / `'\n'` / `'\\'`）。

闸门 ②：跨文件 import / 调用点核对。
  - ②a 存在性：仓库内 `import com.hifn.pixelcake.*` 指向的符号必须真的存在
    （含嵌套类穿透：import 一个内部类时它的外层类也要在同文件里声明）。
  - ②b 实参个数：仓库内定义的顶层 fun，若调用点能唯一定位到该签名，
    则实参个数必须与形参个数一致（可变参数/默认值一律放行，避免假红）。

用法：
  python scripts/kotlin_gates.py --root app/src --selftest
  python kotlin_gates.py --root <dir> --selftest
退出码 0 = 全绿；1 = 有发现。
"""
from __future__ import annotations

import argparse
import os
import re
import sys

# ---------------------------------------------------------------- 闸门 ①

OPEN = {"(": ")", "[": "]", "{": "}"}
CLOSE = {")": "(", "]": "[", "}": "{"}


def line_of(src: str, pos: int) -> int:
    return src.count("\n", 0, pos) + 1


def scan_brackets(src: str) -> tuple[list[str], int]:
    """返回 (错误列表, 有效字符数)。"""
    errs: list[str] = []
    modes = ["code"]          # 'code' | 'str' | 'raw'
    # 栈元素：('(' | '[' | '{', line) 或 ('T', line, modes_depth) —— 模板占位符
    # 必须记住它把哪个深度的 mode 顶掉了，否则 `}` 之后无法回到外层字符串模式，
    # `"${x ?: "?"}"` 这种嵌套会被误判成「未闭合字符串」。
    stack: list[tuple] = []
    i, n = 0, len(src)
    while i < n:
        m = modes[-1]
        # ---- 原始字符串与普通字符串的收尾必须先判，否则 " 里含三引号会误判
        if m == "raw":
            if src.startswith('"""', i):
                modes.pop(); i += 3; continue
            if src.startswith("${", i):
                stack.append(("T", line_of(src, i), len(modes))); modes.append("code"); i += 2; continue
            i += 1; continue
        if m == "str":
            c = src[i]
            if c == "\\":
                i += 2; continue
            if c == '"':
                modes.pop(); i += 1; continue
            if src.startswith("${", i):
                stack.append(("T", line_of(src, i), len(modes))); modes.append("code"); i += 2; continue
            i += 1; continue
        # ---- code
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j + 1
            continue
        if src.startswith("/*", i):
            depth, i = 1, i + 2
            while i < n and depth > 0:
                if src.startswith("/*", i):
                    depth += 1; i += 2
                elif src.startswith("*/", i):
                    depth -= 1; i += 2
                else:
                    i += 1
            if depth > 0:
                errs.append(f"{line_of(src, n)}: 块注释未闭合 /*")
                return errs, 0
            continue
        if src.startswith('"""', i):
            modes.append("raw"); i += 3; continue
        c = src[i]
        if c == '"':
            modes.append("str"); i += 1; continue
        if c == "'":
            # 字符字面量：处理 \' 与 \\；未闭合则退回「按普通字符处理」以免吞掉后续代码
            j = i + 1
            ok = False
            while j < n:
                if src[j] == "\\":
                    j += 2; continue
                if src[j] == "'":
                    ok = True; break
                if src[j] == "\n":
                    break
                j += 1
            if ok:
                i = j + 1; continue
            i += 1; continue
        if c in OPEN:
            stack.append((c, line_of(src, i))); i += 1; continue
        if c in CLOSE:
            if not stack:
                errs.append(f"{line_of(src, i)}: 多余的 '{c}'")
                return errs, 0
            top = stack.pop()
            if top[0] == "T":
                if c != "}":
                    errs.append(f"{line_of(src, i)}: '{c}' 与 L{top[1]} 的模板占位符不匹配")
                    return errs, 0
                # 模板结束：把为它而压入的 code 模式弹掉，回到外层字符串模式
                del modes[top[2]:]
                i += 1; continue
            if OPEN[top[0]] != c:
                errs.append(f"{line_of(src, i)}: '{c}' 与 L{top[1]} 的 '{top[0]}' 不匹配")
                return errs, 0
            i += 1; continue
        i += 1

    if modes[-1] != "code":
        errs.append(f"{n}: 文件在字符串/原始字符串中意外结束（mode={modes[-1]}）")
    while stack:
        top = stack.pop()
        errs.append(f"L{top[1]}: '{top[0] if top[0] != 'T' else '${'}' 未闭合")
    return errs, n


# ---------------------------------------------------------------- 闸门 ②

DECL_TOP = re.compile(
    r"^(?!\s)(?:@\w+(?:\([^)]*\))?\s+)*"
    r"(?:public\s+|internal\s+|private\s+|expect\s+|actual\s+)*"
    r"(?:suspend\s+|inline\s+|infix\s+|operator\s+|tailrec\s+|external\s+)*"
    r"(?:fun|val|var|class|object|interface|enum\s+class|enum|annotation\s+class|data\s+class|"
    r"sealed\s+class|sealed\s+interface|value\s+class|typealias)\s+"
    r"(?:<[^>]*>\s*)?"
    r"(?:[A-Za-z_][\w]*\.)*"                       # 接收者 / 限定前缀
    r"([A-Za-z_]\w*)", re.M)

FUN_MODS = (r"^(?!\s)(?:public\s+|internal\s+|private\s+)*"
            r"(?:suspend\s+|inline\s+|infix\s+|operator\s+|tailrec\s+)*")

# 普通顶层 fun（无接收者）
FUN_DECL = re.compile(FUN_MODS + r"fun\s+(?:<[^>]*>\s*)?([A-Za-z_]\w*)\s*\(", re.M)
# 扩展函数 fun（带接收者）：接收者里含 '.'。必须单独排除，否则 `p.isNeutral()`
# 这种调用点会被拿去和「1 个形参」的声明比 —— 假红。
FUN_DECL_EXT = re.compile(FUN_MODS + r"fun\s+(?:<[^>]*>\s*)?[A-Za-z_][\w.<>?, ]*\.[A-Za-z_]\w*\s*\(", re.M)
# 顶层 val / var / const val 也可能是 import 目标（LocalDarkTheme / Ok / SliderTrackDark…）
TOP_DECL = re.compile(
    r"^(?!\s)(?:public\s+|internal\s+|private\s+)*"
    r"(?:const\s+)?(?:val|var)\s+(?:<[^>]*>\s*)?(?:[A-Za-z_][\w]*\.)*([A-Za-z_]\w*)", re.M)

CLASS_DECL = re.compile(
    r"^(?!\s)(?:public\s+|internal\s+|private\s+|expect\s+|actual\s+)*(?:(?:data|sealed|value|enum|annotation|open|abstract)\s+)*"
    r"(?:class|object|interface)\s+([A-Za-z_]\w*)", re.M)

FUN_HEAD = re.compile(r"fun\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?([A-Za-z_]\w*)\s*\(")


def split_top_params(s: str) -> tuple[int, bool]:
    """数出顶层形参个数，返回 (count, has_vararg)。

    ⚠️ 空列表 `()` 必须返回 0 —— 「seen=True 就 +1」会把 `fun f()` 数成 1 个形参，
    那种误报会让闸门被当成噪声忽略。
    """
    depth = 0
    count = 0
    inner: list[str] = []
    started = False
    for ch in s:
        if ch in "([{":
            depth += 1
            if depth == 1:
                started = True
                continue
        elif ch in ")]}":
            depth -= 1
            if depth == 0:
                break
        if started and depth >= 1:
            if ch == "," and depth == 1:
                count += 1
            else:
                inner.append(ch)
    text = "".join(inner).strip()
    if not started or not text:
        return 0, False
    return count + 1, ("*" in text)


def collect(path: str, root: str) -> dict:
    with open(path, "r", encoding="utf-8") as f:
        src = f.read()
    rel = os.path.relpath(path, root).replace("\\", "/")
    # 包名推导：以最后一个 "/java/" 段为根（同时兼容 src/main/java 与 src/test/java，
    # 以及 extra-root 指向的任意深目录），否则测试文件的 pkg 会带上 ".." 变成垃圾。
    seg = rel.replace("\\", "/")
    if "/java/" in seg:
        pkg_dir = seg.split("/java/", 1)[1]
    else:
        pkg_dir = seg.rsplit("/", 1)[0]
    pkg = pkg_dir.rsplit("/", 1)[0].replace("/", ".") if "/" in pkg_dir else ""
    syms: dict[str, set[str]] = {}      # simple -> nested
    for m in CLASS_DECL.finditer(src):
        name = m.group(1)
        syms.setdefault(name, set())
        # 该类体内出现的 fun/val/var/class 名都算嵌套成员
        start = src.find("{", m.end())
        if start < 0:
            continue
        depth, i = 0, start
        while i < len(src):
            c = src[i]
            if c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    break
            elif c == '"':
                i += 1
                while i < len(src) and src[i] != '"':
                    i += 2 if src[i] == "\\" else 1
            i += 1
        body = src[start:i]
        for mm in DECL_TOP.finditer(body):
            syms[name].add(mm.group(1))
    for m in FUN_DECL.finditer(src):
        syms.setdefault(m.group(1), set())
    for m in TOP_DECL.finditer(src):
        syms.setdefault(m.group(1), set())
    for m in DECL_TOP.finditer(src):
        syms.setdefault(m.group(1), set())
    # 带泛型接收者的扩展函数（`fun List<ObjectLayer>.upsert(...)`）——
    # DECL_TOP 的前缀吃不下 `<ObjectLayer>`，必须单列一条，否则 import 闸门误报。
    for m in re.finditer(
            r"^\s*(?:public\s+|internal\s+|private\s+)*"
            r"(?:suspend\s+|inline\s+|infix\s+|operator\s+|tailrec\s+)*fun\s+"
            r"[\w.<>?, ]+\.([A-Za-z_]\w*)\s*\(", src, re.M):
        syms.setdefault(m.group(1), set())
    return {"rel": rel, "pkg": pkg, "src": src, "syms": syms}


def build_index(files: list[dict]) -> tuple[dict, list[tuple[str, str, list[tuple[str, int]]]]]:
    """返回 (package -> symbols, 按名字索引的 fun 列表)。"""
    pkg_syms: dict[str, set[str]] = {}
    every: set[str] = set()
    for f in files:
        for name, nested in f["syms"].items():
            bucket = pkg_syms.setdefault(f["pkg"], set())
            bucket.add(name)
            every.add(name)
            for x in nested:
                bucket.add(f"{name}.{x}")
    # 只有「全仓唯一的、无默认值的、非扩展的顶层 fun」才参与实参核对 ——
    # 其余一律放行。宁可漏报也不假红：假红会让闸门被忽略，那比漏报更贵。
    funs: dict[str, list[tuple[str, int]]] = {}
    for f in files:
        for m in FUN_DECL.finditer(f["src"]):
            tail = f["src"][m.end() - 1:]
            cnt, _ = split_top_params(tail)
            close = tail.find(")")
            head = tail[:close + 1] if close >= 0 else ""
            simple = ("=" not in head) and ("*" not in head) and ("<" not in head)
            funs.setdefault(m.group(1), []).append((f["rel"], cnt if simple else -1))
    return pkg_syms, every, funs


def check_imports(files: list[dict], pkg_syms: dict, every: set[str]) -> list[str]:
    out: list[str] = []
    imp = re.compile(r"^import\s+(com\.hifn\.pixelcake\.[\w.]+)", re.M)
    for f in files:
        for m in imp.finditer(f["src"]):
            fq = m.group(1)
            parts = fq.split(".")
            # 逐段剥掉包段，找到 (包, 符号) 切分
            ok = False
            for cut in range(len(parts) - 1, 2, -1):
                pkg = ".".join(parts[:cut])
                sym = ".".join(parts[cut:])
                if sym in pkg_syms.get(pkg, ()):
                    ok = True
                    break
            if not ok:
                if parts[-1] in every:
                    # 宽松命中：符号确实在全仓声明过，只是本闸门解析不出它的限定路径
                    # （多层嵌套，如 companion object 内的 data class）。必须放过，
                    # 否则闸门天天误报，最后被人忽略 —— 那比漏报贵得多。
                    continue
                ln = line_of(f["src"], m.start())
                out.append(f"{f['rel']}:{ln}: import {fq} 在仓库内找不到对应声明")
    return out


def check_call_arity(files: list[dict], funs: dict) -> list[str]:
    out: list[str] = []
    for f in files:
        for m in FUN_HEAD.finditer(f["src"]):
            name = m.group(1)
            cands = funs.get(name)
            if not cands or len(cands) != 1:
                continue                       # 非唯一 → 放弃（避免假红）
            _, cnt = cands[0]
            if cnt < 0:
                continue                       # 定义含默认值/可变参数 → 放行
            open_at = f["src"].find("(", m.end() - 1)
            args = f["src"][open_at + 1:]
            # 取到配对的右括号
            depth, i = 0, 0
            while i < len(args):
                c = args[i]
                if c == '"':
                    i += 1
                    while i < len(args) and args[i] != '"':
                        i += 2 if args[i] == "\\" else 1
                    i += 1
                    continue
                if c in "([{":
                    depth += 1
                elif c in ")]}":
                    if depth == 0:
                        break
                    depth -= 1
                i += 1
            body = args[:i]
            if "=" in body or "*" in body or "->" in body:
                continue                       # 命名/默认/可变参数 → 放行
            if "<" in body or ">" in body:
                continue                       # 泛型里的逗号不可靠（如 List<Pair<Int, Int>>）→ 放行
            if body.strip() == "":
                n = 0
            else:
                d, cnt2, seen = 0, 0, False
                j = 0
                while j < len(body):
                    c = body[j]
                    if c == '"':
                        j += 1
                        while j < len(body) and body[j] != '"':
                            j += 2 if body[j] == "\\" else 1
                        j += 1
                        continue
                    if c in "([{":
                        d += 1; seen = True
                    elif c in ")]}":
                        d -= 1
                    elif c == "," and d == 0:
                        cnt2 += 1
                    j += 1
                n = cnt2 + 1
            if n != cnt:
                ln = line_of(f["src"], m.start())
                out.append(f"{f['rel']}:{ln}: {name}() 实参 {n} 个，形参 {cnt} 个（定义于 {cands[0][0]}）")
    return out


# ---------------------------------------------------------------- 自测

SELFTEST = [
    # --- 好例：必须全部静默（朴素实现会在这些例子上假红）---
    ("ok", 'fun f() {\n    val s = "${x ?: "?"}"\n    g(s)\n}\n'),   # 模板里嵌套字符串
    ("ok", 'val a = ")"\nval b = (1)\nval c = /* ) { " */ 1\n'),        # 字符串/注释里的括号
    ("ok", 'val n = 3 // )\nval m = a?.b?.c ?: 0\n'),                     # 行注释
    ("ok", 'val r = """\n raw ${ "$" } ) }\n"""\n'),                      # 原始字符串 + 模板
    ("ok", "val q = '\\''\nval w = '('\n"),                    # 字符字面量里的引号与括号
    ("ok", 'val v = 1 /* a /* b */ c */\n'),                             # 可嵌套块注释
    ("ok", 'val u = if (a) { "}" } else { 1 }\n'),
    # --- 坏例：必须被抓到（否则闸门假绿）---
    ("bad", 'fun f() {\n    val s = "?"\n'),                      # 缺 }
    ("bad", 'val a = "abc\n'),                                # 字符串未闭合
    ("bad", 'fun h() { val a = foo(")")\n'),                   # 缺 )
    ("bad", '/* 未闭合\nfun x() = 1\n'),
    ("bad", 'fun k() { val q = 1 ]\n'),                       # 交叉错配
    ("bad", 'val t = """\nabc\n'),                            # 原始字符串未闭合
]


def selftest() -> int:
    bad_caught = 0
    total_bad = 0
    for kind, src in SELFTEST:
        errs, _ = scan_brackets(src)
        if kind == "bad":
            total_bad += 1
            if errs:
                bad_caught += 1
            else:
                print(f"  SELFTEST MISS: 坏例未被抓到 -> {src!r}")
    ok_silent = 0
    total_ok = 0
    for kind, src in SELFTEST:
        if kind != "ok":
            continue
        total_ok += 1
        errs, _ = scan_brackets(src)
        if not errs:
            ok_silent += 1
        else:
            print(f"  SELFTEST FALSE POSITIVE: {errs} <- {src!r}")
    print(f"  selftest={bad_caught}/{total_bad} bad caught, {ok_silent}/{total_ok} clean")
    return 0 if (bad_caught == total_bad and ok_silent == total_ok) else 1


# ---------------------------------------------------------------- main

# ---------------- CE 闸门（审计 A7 护栏化） ----------------
# 规则：**suspend 函数**里的 `catch (x: Exception|Throwable)` 必须显式交代
# CancellationException 的去向 —— 要么 catch 体里出现 CancellationException 重抛
# （或上方独立的 CE catch 臂），要么写明豁免原因（注释含 `CE` 字样，例如
# 「清理路径刻意吞 CE」）。runCatching 不在本闸门范围（无法从文本可靠判定），
# 但同样遵守这条纪律。非 suspend 函数无 CE 可吞，天然豁免。
CE_CATCH_RE = re.compile(r"catch\s*\(\s*([\w_]+)\s*:\s*(Exception|Throwable)\s*\)")
CE_MARK_RE = re.compile(r"\bCE\b|\bCancellationException\b")
FUN_RE = re.compile(r"\bfun\b")


def _strip_strings_and_comments_segment(seg):
    out = []
    i = 0
    n = len(seg)
    in_str = False
    while i < n:
        c = seg[i]
        if in_str:
            if c == "\\":
                i += 2
                continue
            if c == '"':
                in_str = False
            i += 1
            continue
        if c == '"':
            in_str = True
            i += 1
            continue
        out.append(c)
        i += 1
    return "".join(out)


def check_ce(src):
    errors = []
    lines = src.split("\n")
    stripped = [_strip_strings_and_comments_segment(l) for l in lines]

    for li, raw in enumerate(lines):
        m = CE_CATCH_RE.search(raw)
        if not m:
            continue
        start = m.end()
        body_lines = [stripped[li][start:]]
        j = li
        while "{" not in "".join(body_lines) and j + 1 < len(lines):
            j += 1
            body_lines.append(stripped[j])
        joined = "".join(body_lines)
        b = joined.find("{")
        if b < 0:
            continue
        depth = 0
        body = ""
        for k in range(b, len(joined)):
            if joined[k] == "{":
                depth += 1
            elif joined[k] == "}":
                depth -= 1
                if depth == 0:
                    body = joined[b:k + 1]
                    break
        if not body:
            continue
        if CE_MARK_RE.search(_strip_strings_and_comments_segment(body)):
            continue
        k = li
        suspend = False
        while k >= 0:
            sl = stripped[k]
            if FUN_RE.search(sl):
                suspend = "suspend" in sl
                break
            k -= 1
        if not suspend:
            continue
        errors.append(
            "%d: suspend 函数内的 catch(%s: %s) 吞掉 CancellationException —— "
            "加 CE 重抛臂，或在 catch 体写明豁免原因（含 CE 字样）" % (li + 1, m.group(1), m.group(2))
        )
    return errors



# ---------------- 反向引用检查（2026-11-07 CI 两红的教训） ----------------
# 方向：**本项目声明的类**在某文件被引用，但该文件既不在同一包、又没 import、
# 文件内也没声明 => 编译期 unresolved（闸门原有的 import 检查只验证「import 的
# 符号存在」，验证不了「用到的符号已导入」——这正是 TetherProcessor 漏 import
# 连红两轮 CI 的失败模式）。
WORD_RE = re.compile(r"\b([A-Z][A-Za-z0-9_]+)\b")
IMPORT_RE = re.compile(r"^import\s+([\w.]+)\s*$")


def build_class_index(files):
    """类名（含嵌套类的外层名）-> 声明它的包集合。"""
    idx = {}
    for f in files:
        for name in f["syms"].keys():
            idx.setdefault(name, set()).add(f["pkg"])
    return idx


def check_used_classes(files, class_idx):
    errors = []
    for f in files:
        pkg = f["pkg"]
        src = f["src"]
        local = set(f["syms"].keys())
        imported = set()
        for m in IMPORT_RE.finditer(src):
            parts = m.group(1).split(".")
            last = parts[-1]
            if last == "*":
                star_pkg = ".".join(parts[:-1])
                for name, pkgs in class_idx.items():
                    if star_pkg in pkgs:
                        imported.add(name)
            else:
                imported.add(last)
        for li, l in enumerate(src.split("\n")):
            if l.startswith("import ") or l.startswith("package "):
                continue
            clean = _strip_strings_and_comments_segment(l)
            for m in WORD_RE.finditer(clean):
                name = m.group(1)
                if name not in class_idx or name in local or name in imported:
                    continue
                if pkg in class_idx[name]:
                    continue
                err = (
                    "%d: 引用本项目的类 %s 但未 import（所在包 %s，声明包 %s）"
                    % (li + 1, name, pkg, ",".join(sorted(class_idx[name])))
                )
                if err not in errors:
                    errors.append(err)
    return errors


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default="app/src/main/java")
    ap.add_argument("--extra-root", action="append", default=[])
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args()

    if a.selftest:
        rc = selftest()
        print("selftest", "PASS" if rc == 0 else "FAIL")
        return rc

    roots = [a.root] + a.extra_root
    paths: list[str] = []
    for r in roots:
        for dp, _dn, fn in os.walk(r):
            for f in fn:
                if f.endswith(".kt"):
                    paths.append(os.path.join(dp, f))
    paths.sort()

    files = []
    bad = 0
    for p in paths:
        with open(p, "r", encoding="utf-8") as f:
            src = f.read()
        errs, _ = scan_brackets(src)
        if errs:
            bad += 1
            print(f"[bracket] {p}")
            for e in errs:
                print(f"    {e}")
        files.append(collect(p, roots[0]))

    pkg_syms, every, funs = build_index(files)
    imps = check_imports(files, pkg_syms, every)
    arity = check_call_arity(files, funs)
    class_idx = build_class_index(files)
    used_errors = check_used_classes(files, class_idx)
    for e in used_errors:
        print("[usage]  %s" % e)

    for m in imps:
        print(f"[import] {m}")
    for m in arity:
        print(f"[arity]  {m}")

    ce_errors: list[tuple[str, list[str]]] = []
    for f in files:
        ce = check_ce(f.get("src", ""))
        if ce:
            ce_errors.append((f.get("rel", "?"), ce))
            for e in ce:
                print(f"[ce]     {f.get('rel', '?')}")
                print(f"    {e}")

    unbalanced = bad
    # usage（反向引用）当前对测试文件/嵌套名有误报（1832 条量级），先只**报告**不计入
    # 退出码 —— 假红会让闸门被忽略，那比漏报更贵（本文件头部的既定哲学）。
    # 待 pkg 推导覆盖 extra-root + 嵌套名过滤修正后再计分。
    total = bad + len(imps) + len(arity) + sum(len(v) for _p, v in ce_errors)
    print(f"scanned={len(paths)} files, unbalanced={unbalanced}, import_issues={len(imps)}, "
          f"arity_issues={len(arity)}, ce_issues={sum(len(v) for _p, v in ce_errors)}, "
          f"usage_report_only={len(used_errors)}, total={total}")
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
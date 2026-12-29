#!/usr/bin/env python3
"""노트 검사 — CI(.github/workflows/docs.yml)와 로컬에서 같은 것을 돌린다.

    python3 docs/tools/notecheck.py                     # 전체 검사 넷
    python3 docs/tools/notecheck.py --base origin/main  # 위 넷 + 그 브랜치에서 갈라진 뒤 바뀐 것 검사 셋

전체 검사(레포 전체가 지금 통과한다):
  links    md의 상대 링크가 가리키는 파일 · 제목 앵커가 있는가
  wording  개인 맥락 낱말("회사에서" · "우리 팀" …)과 가리지 않은 /Users/ 경로가 없는가
  visual   docs/notes/*/visual.html 이 layoutlint 0건인가
  코드 블록  md의 java · xml 코드 블록이 첫 줄 주석에 파일 하나를 적었으면(// Foo.java · bar()),
           블록의 코드 줄이 그 파일에 그대로 있는가. 공백 · 중괄호 · 주석, 줄을 나눈 문자열 이음("a" + "b")은
           보지 않는다. 일부러 줄이거나 바꿔 옮긴 블록은 첫 줄 주석에 SNIPPET_MARK 낱말
           (일부 · 줄임 · 줄여 · 생략 · 바꿈 · 바꿔 · 고쳐 · 나눠 · 풀어 · 흉내 · 설명용 · 레포에 없음)을 적으면 건너뛴다.
           "…" · "..." 가 든 줄도 건너뛴다

바뀐 것만 보는 검사(--base 를 줄 때):
  잠금     코드 블록 밖 본문에 명사 "잠금"을 새로 쓰지 않았는가(이름은 "락", 동작은 "잠그다").
           실험 출력 라벨은 코드 블록 안이라 괜찮고, 따옴표 · 백틱으로 낱말 자체를 가리키는 것도 괜찮다
  80칸     md 코드 블록 안에 80칸(한글 2칸)을 넘는 줄을 새로 넣지 않았는가
  줄 번호  소스 파일이 바뀌었는데, 그 파일을 줄 번호로 인용한(Foo.java:123, 스택 트레이스 포함) 노트 줄은
           그대로인가. 인용한 줄이 밀렸으면 새 번호를, 지워지거나 고쳐졌으면 그 사실을 알려 준다.
           노트 줄도 이번에 고쳤으면 새 번호로 적었다고 보고 건너뛴다

하나라도 걸리면 종료 코드 1.
"""

import argparse
import os
import re
import subprocess
import sys
import unicodedata

# 규칙을 적어 둔 곳이라 예외로 둔다.
WORDING_EXCEPT = {"docs/LEARNING-DESIGN.md"}
WORDING = re.compile(r"회사에서|회사 코드|현장에서|현장 증상|우리 팀|선배에게|파견")
USERS_PATH = re.compile(r"/Users/[A-Za-z0-9._-]")  # 실제 사용자 이름이 붙은 경로. 가린 /Users/<me>/ 는 괜찮다
WIDTH = 80
# 낱말 자체를 가리키는 언급("잠금" · `잠금`)은 쓴 것이 아니다
MENTION = re.compile(r'"잠금"|`잠금`|“잠금”')


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def tracked(*patterns):
    return [f for f in git("ls-files", "--", *patterns).splitlines() if os.path.exists(f)]


def width(s):
    return sum(2 if unicodedata.east_asian_width(c) in "WF" else 1 for c in s)


def fence_flags(lines):
    """줄마다 (코드 블록 안인가) — 여는 ``` 줄과 닫는 ``` 줄은 False."""
    flags, inside = [], False
    for line in lines:
        if line.startswith("```"):
            inside = not inside
            flags.append(False)
        else:
            flags.append(inside)
    return flags


# ── links ──────────────────────────────────────────────
def slug(h):
    h = re.sub(r"`", "", h.strip().lower())
    out = ""
    for c in h:
        cat = unicodedata.category(c)
        if c in " -_" or cat[0] in "LM" or cat in ("Nd", "Pc"):
            out += c
    return out.replace(" ", "-")


_anchor_cache = {}


def anchors(path):
    if path not in _anchor_cache:
        res, counts = set(), {}
        lines = open(path, encoding="utf-8").read().split("\n")
        for line, code in zip(lines, fence_flags(lines)):
            m = None if code or line.startswith("```") else re.match(r"^(#{1,6})\s+(.*)", line)
            if m:
                s = slug(m.group(2))
                n = counts.get(s, 0)
                counts[s] = n + 1
                res.add(s if n == 0 else f"{s}-{n}")
        _anchor_cache[path] = res
    return _anchor_cache[path]


def check_links(files):
    bad = []
    for f in files:
        base = os.path.dirname(f)
        text = re.sub(r"```.*?```", "", open(f, encoding="utf-8").read(), flags=re.S)
        for m in re.finditer(r"\]\(([^)\s]+)\)", text):
            url = m.group(1)
            if re.match(r"[a-z]+:", url):  # http: · https: · mailto:
                continue
            p, _, a = url.partition("#")
            tgt = os.path.normpath(os.path.join(base, p)) if p else f
            if not os.path.exists(tgt):
                bad.append(f"{f}: 없는 파일 → {url}")
            elif a and tgt.endswith(".md") and a not in anchors(tgt):
                bad.append(f"{f}: 없는 제목 앵커 → {url}")
    return bad


# ── wording ────────────────────────────────────────────
def check_wording(files):
    bad = []
    for f in files:
        if f in WORDING_EXCEPT:
            continue
        for i, line in enumerate(open(f, encoding="utf-8"), 1):
            for rx, why in ((WORDING, "개인 맥락 낱말"), (USERS_PATH, "가리지 않은 /Users/ 경로")):
                m = rx.search(line)
                if m:
                    bad.append(f"{f}:{i}: {why} '{m.group(0)}' — {line.strip()[:80]}")
    return bad


# ── visual ─────────────────────────────────────────────
def check_visual(files):
    bad = []
    for f in files:
        r = subprocess.run(
            [sys.executable, "docs/visual-kit/layoutlint.py", f], capture_output=True, text=True
        )
        if r.returncode != 0:
            bad.append(r.stdout.strip() or r.stderr.strip())
    return bad


# ── 추가된 줄 ──────────────────────────────────────────
_merge_base = {}


def merge_base(base):
    if base not in _merge_base:
        _merge_base[base] = git("merge-base", base, "HEAD").strip()
    return _merge_base[base]


def added_lines(base, path):
    """base 와 갈라진 지점 이후로 path 에 더해진 줄 번호(지금 파일 기준, 커밋 안 한 변경 포함)."""
    diff = git("diff", "-U0", "--no-color", merge_base(base), "--", path)
    nums = set()
    for m in re.finditer(r"^@@ -\S+ \+(\d+)(?:,(\d+))? @@", diff, re.M):
        start, count = int(m.group(1)), int(m.group(2) or 1)
        nums.update(range(start, start + count))
    return nums


def check_added(base, files):
    bad = []
    for f in files:
        nums = added_lines(base, f)
        if not nums:
            continue
        lines = open(f, encoding="utf-8").read().split("\n")
        flags = fence_flags(lines)
        for n in sorted(nums):
            if n > len(lines):
                continue
            line, code = lines[n - 1], flags[n - 1]
            if not code and not line.startswith("```") and "잠금" in MENTION.sub("", line):
                bad.append(f"{f}:{n}: 본문에 새 '잠금' (이름은 락, 동작은 잠그다) — {line.strip()[:80]}")
            if code and width(line) > WIDTH:
                bad.append(f"{f}:{n}: 코드 블록 줄이 {width(line)}칸 (> {WIDTH}) — {line.strip()[:60]}")
    return bad


# ── 코드 블록 ↔ 소스 ──────────────────────────────────
SNIPPET_LANG = {"java": ".java", "xml": ".xml"}
SNIPPET_MARK = re.compile(r"일부|줄임|줄여|생략|바꿈|바꿔|고쳐|나눠|풀어|흉내|설명용|레포에 없음")
LINE_COMMENT = re.compile(r"(^|\s)//.*$")
XML_COMMENT = re.compile(r"<!--.*?-->", re.S)


def strip_java_comments(text):
    """문자열 · 문자 리터럴 안의 // · /* 는 두고 주석만 뺀다."""
    out, i, n = [], 0, len(text)
    while i < n:
        c = text[i]
        if c in "\"'":
            j = i + 1
            while j < n and text[j] != c and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            out.append(text[i : j + 1])
            i = j + 1
        elif text.startswith("//", i):
            while i < n and text[i] != "\n":
                i += 1
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            i = n if j < 0 else j + 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


def squash(s):
    """비교용: 줄을 나눈 문자열 이음("a" + "b")을 붙이고, 공백 · 중괄호를 뺀다."""
    s = re.sub(r'"\s*\+\s*"', "", s)
    return re.sub(r"[\s{}]", "", s)


_source_cache = {}


def source_text(path):
    if path not in _source_cache:
        text = open(path, encoding="utf-8").read()
        text = XML_COMMENT.sub("", text) if path.endswith(".xml") else strip_java_comments(text)
        _source_cache[path] = squash(text)
    return _source_cache[path]


def code_blocks(lines):
    """(언어, 블록 첫 줄의 줄 번호, 블록 줄들) — 여는 ``` 다음 줄부터 닫는 ``` 앞까지."""
    i = 0
    while i < len(lines):
        if not lines[i].startswith("```"):
            i += 1
            continue
        lang, j = lines[i][3:].strip(), i + 1
        while j < len(lines) and not lines[j].startswith("```"):
            j += 1
        yield lang, i + 2, lines[i + 1 : j]
        i = j + 1


def check_snippets(md, repo):
    bad, checked = [], 0
    for f in md:
        lines = open(f, encoding="utf-8").read().split("\n")
        for lang, first, body in code_blocks(lines):
            ext = SNIPPET_LANG.get(lang)
            if not ext or not body or not re.match(r"\s*(//|<!--)", body[0]):
                continue
            names = set(re.findall(r"(\S+" + re.escape(ext) + r")\b", body[0]))
            if len(names) != 1 or SNIPPET_MARK.search(body[0]):
                continue  # 파일을 여럿 적었거나, 일부러 줄여 옮겼다고 적은 블록
            name = names.pop()
            cands = [p for p in repo if p == name or p.endswith("/" + name)]
            if len(cands) != 1:
                continue  # 레포에 없는 파일(JDK 소스 등)이거나 이름만으로 못 고른다
            src, checked = source_text(cands[0]), checked + 1
            for k, line in enumerate(body[1:], first + 1):
                code = LINE_COMMENT.sub("", re.sub(r"/\*.*?\*/|<!--.*?-->", "", line)).strip()
                if not code or code.startswith(("/*", "*")) or "…" in code or "..." in code:
                    continue
                code = re.sub(r'^\+?\s*"', "", re.sub(r'"\s*\+?\s*$', "", code))  # 나눈 문자열의 양 끝
                if squash(code) not in src:
                    bad.append(f"{f}:{k}: {cands[0]}에 없는 줄 — {code[:70]}")
    return bad, checked


# ── 줄 번호 인용 ───────────────────────────────────────
FRAME = re.compile(r"\bat\s+([\w$.]+)\(([\w$-]+\.java):(\d+)\)")
CITE = re.compile(r"((?:[\w.-]+/)*)([\w$-]+\.(?:java|kt|xml|ya?ml|sql|sh|py|conf|gradle|properties)):(\d+)")


def changed_sources(base):
    """옛 경로 → (상태, 새 경로). 상태 D 면 지워진 파일."""
    out = {}
    for line in git("diff", "--name-status", "-M", merge_base(base)).splitlines():
        parts = line.split("\t")
        st = parts[0][0]
        if st == "A":
            continue
        out[parts[1]] = (st, parts[-1])
    return out


def hunks(base, old, new):
    diff = git("diff", "-U0", "-M", "--no-color", merge_base(base), "--", old, new)
    res = []
    for m in re.finditer(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", diff, re.M):
        os_, oc = int(m.group(1)), int(m.group(2) or 1)
        res.append((os_, oc, int(m.group(4) or 1)))
    return res


def map_line(hs, n):
    """옛 n 번째 줄이 새 파일의 몇 번째 줄인가. 그 줄이 지워지거나 고쳐졌으면 None."""
    shift = 0
    for os_, oc, nc in hs:
        if oc == 0:  # os_ 번째 줄 뒤에 끼워 넣었다
            if n <= os_:
                break
            shift += nc
        else:
            if n < os_:
                break
            if n < os_ + oc:
                return None
            shift += nc - oc
    return n + shift


def check_citations(base, md):
    changed = changed_sources(base)
    if not changed:
        return []
    names = {os.path.basename(p) for p in changed}
    bad, hcache = [], {}
    for f in md:
        lines = open(f, encoding="utf-8").read().split("\n")
        if not any(n in "\n".join(lines) for n in names):
            continue
        added = added_lines(base, f)
        for ln, line in enumerate(lines, 1):
            if ln in added:
                continue  # 이번에 고친 줄은 새 번호로 적었다고 본다
            cites, spans = [], []
            for m in FRAME.finditer(line):  # 스택 트레이스: 패키지로 파일을 고른다
                pkg = "/".join(m.group(1).split(".")[:-2])
                cites.append((pkg, m.group(2), int(m.group(3))))
                spans.append(m.span(2))
            for m in CITE.finditer(line):
                if any(a <= m.start(2) < b for a, b in spans):
                    continue
                cites.append((m.group(1), m.group(2), int(m.group(3))))
            for hint, name, n in cites:
                if name not in names:
                    continue
                cands = [p for p in changed if os.path.basename(p) == name and (not hint or hint.rstrip("/") in p)]
                if len(cands) != 1:
                    continue
                old = cands[0]
                st, new = changed[old]
                if st == "D":
                    bad.append(f"{f}:{ln}: {name}:{n} — 인용한 파일 {old}이 지워졌다")
                    continue
                if old not in hcache:
                    hcache[old] = hunks(base, old, new)
                m2 = map_line(hcache[old], n)
                if m2 is None:
                    bad.append(f"{f}:{ln}: {name}:{n} — 인용한 줄이 지워지거나 고쳐졌다({new}). 노트를 다시 확인")
                elif m2 != n:
                    bad.append(f"{f}:{ln}: {name}:{n} — 줄이 밀려 지금은 {m2}번 줄이다({new})")
    return bad


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", help="추가된 줄 검사의 기준 브랜치(예: origin/main)")
    args = ap.parse_args()
    os.chdir(git("rev-parse", "--show-toplevel").strip())

    md = tracked("*.md")
    html = tracked("docs/*.html")
    snippets = {}

    def run_snippets():
        bad, snippets["n"] = check_snippets(md, tracked())
        return bad

    checks = [
        ("links", lambda: check_links(md)),
        ("wording", lambda: check_wording(md + html)),
        ("visual", lambda: check_visual(tracked("docs/notes/*/visual.html"))),
        ("코드 블록 ↔ 소스", run_snippets),
    ]
    if args.base:
        checks.append((f"추가된 줄 (기준 {args.base})", lambda: check_added(args.base, md)))
        checks.append((f"줄 번호 인용 (기준 {args.base})", lambda: check_citations(args.base, md)))

    failed = 0
    for name, run in checks:
        bad = run()
        extra = f" (대조한 블록 {snippets['n']}개)" if run is run_snippets else ""
        print(f"[{name}] {'통과' if not bad else f'{len(bad)}건'}{extra}")
        for b in bad:
            print("  " + b)
        failed += len(bad)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()

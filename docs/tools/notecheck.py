#!/usr/bin/env python3
"""노트 검사 — CI(.github/workflows/docs.yml)와 로컬에서 같은 것을 돌린다.

    python3 docs/tools/notecheck.py                     # 전체 검사 셋
    python3 docs/tools/notecheck.py --base origin/main  # 위 셋 + 그 브랜치에서 갈라진 뒤 추가된 줄 검사 둘

전체 검사(레포 전체가 지금 통과한다):
  links    md의 상대 링크가 가리키는 파일 · 제목 앵커가 있는가
  wording  개인 맥락 낱말("회사에서" · "우리 팀" …)과 가리지 않은 /Users/ 경로가 없는가
  visual   docs/notes/*/visual.html 이 layoutlint 0건인가

추가된 줄만 보는 검사(옛 글에는 이미 있어서 새로 늘지 않게만 막는다):
  잠금     코드 블록 밖 본문에 명사 "잠금"을 새로 쓰지 않았는가(이름은 "락", 동작은 "잠그다").
           실험 출력 라벨은 코드 블록 안이라 괜찮고, 따옴표 · 백틱으로 낱말 자체를 가리키는 것도 괜찮다
  80칸     md 코드 블록 안에 80칸(한글 2칸)을 넘는 줄을 새로 넣지 않았는가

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


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", help="추가된 줄 검사의 기준 브랜치(예: origin/main)")
    args = ap.parse_args()
    os.chdir(git("rev-parse", "--show-toplevel").strip())

    md = tracked("*.md")
    html = tracked("docs/*.html")
    checks = [
        ("links", lambda: check_links(md)),
        ("wording", lambda: check_wording(md + html)),
        ("visual", lambda: check_visual(tracked("docs/notes/*/visual.html"))),
    ]
    if args.base:
        checks.append((f"추가된 줄 (기준 {args.base})", lambda: check_added(args.base, md)))

    failed = 0
    for name, run in checks:
        bad = run()
        print(f"[{name}] {'통과' if not bad else f'{len(bad)}건'}")
        for b in bad:
            print("  " + b)
        failed += len(bad)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()

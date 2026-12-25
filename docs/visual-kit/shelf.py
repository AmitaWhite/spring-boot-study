"""visual 책장 만들기 — 주제별 visual.html을 폰에서 보기 좋게 한 폴더로 모아요.

  python3 docs/visual-kit/shelf.py        # 레포 루트에서 실행 → build/shelf/

- 폴더 구조는 docs/ 그대로라서 ../../visual-kit/ 상대 경로가 그대로 돌아요.
- .md 링크는 GitHub 원문(main 브랜치)으로 바꿔요. artifact 안에는 .md가 없어서요.
- 각 페이지 맨 위에 '← 전체 노트' 링크를 하나 넣어요.
- 심화 노트는 폴더는 나란히(docs/notes/<심화>/) 두지만, 책장에서는 부모 카드 아래에 '└ 심화'로 들여 써요.
- 맨 위 '공부 현황'은 docs/README.md의 공부 상태 표를 그대로 읽어요(원본은 그 표 한 곳).
  표에 있는 노트 카드에는 상태 이름표가, study.md가 있는 노트 카드에는 '학습판'이 붙어요.
- build/는 .gitignore에 들어 있어요. 결과물은 비공개 artifact로 올립니다.
"""
import html, pathlib, re, shutil

ROOT = pathlib.Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs"
OUT = ROOT / "build" / "shelf"
GH = "https://github.com/AmitaWhite/spring-boot-study/blob/main/"

# 읽는 순서: Spring → 서버 안 → DB → 밖 → JVM 성능
# 줄기 → 기본 노트(번호를 매겨요). 줄기 제목은 책장에 소제목으로 나와요.
GROUPS = [
    ("요청 처리", ["spring-fundamentals", "thread-model", "resilience", "latency", "observability"]),
    ("데이터 정합성", ["transactions", "jpa", "dual-write", "replication", "cache"]),
    ("DB 운영", ["mysql-query-tuning", "ddl"]),
    ("배포 · 운영", ["deploy", "container-jvm", "profiling"]),
    ("코드 · 테스트", ["legacy-seams"]),
]
ORDER = [t for _, ts in GROUPS for t in ts]

# 심화 노트: 부모 → [폴더]. 번호를 매기지 않고 부모 카드 바로 아래에 들여 써요.
CHILDREN = {"resilience": ["tcp"], "spring-fundamentals": ["security-chain", "jwt", "error-response"], "thread-model": ["jmm"], "transactions": ["failure-signals", "commit", "durability"], "cache": ["sieve"], "jpa": ["mybatis", "datetime"], "mysql-query-tuning": ["write-path", "paging"], "deploy": ["scheduling"], "legacy-seams": ["test-speed"],
            "profiling": ["one-billion-rows", "false-sharing"]}

# 더 깊이 가는 게 아니라 부모 주제를 실무 코드에 적용한 노트. 들여 쓰는 건 같고 이름표만 "실무"예요.
APPLIED = {"failure-signals", "commit", "security-chain", "mybatis", "datetime", "error-response", "paging", "scheduling", "test-speed", "jwt"}

# 부모가 될 기본 노트가 아직 없는 심화 노트. 맨 끝 "부모 없는 심화"에 들여 써요.
ORPHANS = []   # 1BRC는 2026-12-23 프로파일링 노트 아래로 옮겼다


STATES = ["공부 중", "끝", "점검함"]   # README 공부 상태 표의 상태 이름 (이 순서로 나아가요)


def study_status():
    """README 공부 상태 표 → [(이름, 문서 경로, 상태, 날짜, 기록 경로 또는 None)]"""
    rows = []
    for line in (DOCS / "README.md").read_text().splitlines():
        cells = [c.strip() for c in line.lstrip("> ").strip().strip("|").split("|")]
        if len(cells) != 4 or cells[1] not in STATES:
            continue
        m = re.match(r"\[(.+?)\]\((.+?)\)", cells[0])
        if not m:
            continue
        log = re.match(r"\[.+?\]\((.+?)\)", cells[3])
        rows.append((m.group(1), "docs/" + m.group(2), cells[1], cells[2], "docs/" + log.group(1) if log else None))
    return rows


def topic_of(path):
    """docs/notes/<주제>/... → <주제>"""
    parts = path.split("/")
    return parts[2] if len(parts) > 3 and parts[1] == "notes" else None


def board(rows):
    if not rows:
        return '  <div class="board"><h2>공부 현황</h2><p class="small">아직 시작한 노트가 없어요.</p></div>'
    count = " · ".join(f"{st} {sum(1 for r in rows if r[2] == st)}" for st in STATES)
    items = []
    for name, path, st, date, log in rows:
        log_a = f' · <a href="{GH}{log}">점검 기록</a>' if log else ""
        items.append(f'    <li><span class="state s{STATES.index(st)}">{st}</span> '
                     f'<a href="{GH}{path}">{html.escape(name)}</a>'
                     f'<span class="when">{html.escape(date)}{log_a}</span></li>')
    return (f'  <div class="board"><h2>공부 현황 <span class="count">{count}</span></h2>\n'
            f'  <ul>\n' + "\n".join(items) + '\n  </ul>\n'
            f'  <p class="small">상태는 <a href="{GH}docs/README.md">노트 목차</a>의 공부 상태 표에서 와요. '
            f'표에 없는 노트는 아직 시작 전이에요.</p></div>')


def md_link(page_dir: pathlib.Path):
    def fix(m):
        href = m.group(1)
        path, _, frag = href.partition("#")
        target = (page_dir / path).resolve().relative_to(ROOT).as_posix()
        return f'href="{GH}{target}{"#" + frag if frag else ""}"'
    return fix


def build():
    if OUT.exists():
        shutil.rmtree(OUT)
    (OUT / "visual-kit").mkdir(parents=True)
    for f in ("kit.css", "kit.js"):
        shutil.copy(DOCS / "visual-kit" / f, OUT / "visual-kit" / f)

    rows = study_status()
    by_topic = {topic_of(r[1]): r[2] for r in rows if topic_of(r[1])}
    cards = []
    pages = []
    i = 0
    for group, topics in GROUPS + ([("부모 없는 심화", [])] if ORPHANS else []):
        pages.append((group, None))
        for topic in topics:
            i += 1
            pages.append((topic, str(i)))
            pages += [(child, "└") for child in CHILDREN.get(topic, [])]
    pages += [(t, "└") for t in ORPHANS]
    for topic, no in pages:
        if no is None:
            cards.append(f'  <h2 class="group">{html.escape(topic)}</h2>')
            continue
        src = DOCS / "notes" / topic / "visual.html"
        h = src.read_text()
        h = re.sub(r'href="((?!https?:|#)[^"]*\.md(?:#[^"]*)?)"', md_link(src.parent), h)
        up = "../" * (topic.count("/") + 2)
        h = h.replace("<main>", f'<main>\n<p class="small"><a href="{up}index.html">← 전체 노트</a></p>', 1)
        dst = OUT / "notes" / topic / "visual.html"
        dst.parent.mkdir(parents=True, exist_ok=True)
        dst.write_text(h)

        title = re.search(r"<title>([^<]*)</title>", h).group(1)
        name, _, sub = title.partition(" — ")
        lede = re.search(r'<p class="lede">(.*?)</p>', h, re.S).group(1)
        lede = html.escape(re.sub(r"<[^>]+>", "", lede))
        sub_note = no == "└"
        tag = "실무" if topic in APPLIED else "심화"
        label = f"{tag}: {html.escape(name)}" if sub_note else html.escape(name)
        marks = ""
        if topic in by_topic:
            st = by_topic[topic]
            marks += f' <span class="state s{STATES.index(st)}">{st}</span>'
        if (src.parent / "study.md").exists():
            marks += ' <span class="state study">학습판</span>'
        if marks:
            label += f'<span class="marks">{marks}</span>'
        cards.append(f"""  <a class="note{' sub' if sub_note else ''}" href="notes/{topic}/visual.html">
    <span class="no">{no}</span>
    <span class="body"><strong>{label}</strong>
      <em>{html.escape(sub)}</em>
      <span class="sum">{lede}</span></span>
  </a>""")

    n_app = sum(1 for t, no in pages if no == "└" and t in APPLIED)
    n_sub = sum(1 for _, no in pages if no == "└") - n_app
    more = " · ".join(f"{k} {v}" for k, v in (("심화", n_sub), ("실무", n_app)) if v)
    n = f"{len(ORDER)}개({more} 더)" if more else f"{len(ORDER)}개"
    (OUT / "index.html").write_text(INDEX.replace("{board}", board(rows))
                                    .replace("{cards}", "\n".join(cards))
                                    .replace("{n}", n))
    print(OUT)


INDEX = """<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>스프링부트 학습 노트 visual</title>
<meta name="claude:search" content="스프링부트 학습 노트의 그림 설명 페이지를 모아 둔 목차예요. 주제 카드를 누르면 스레드 모델, 트랜잭션, JPA, MySQL 튜닝 같은 노트의 인터랙티브 visual이 열려요. 휴대폰에서 읽기 좋은 한 열 목록이에요.">
<link rel="stylesheet" href="visual-kit/kit.css">
<style>
  .shelf { display: grid; gap: var(--gap); margin-top: 28px; }
  .note {
    display: grid; grid-template-columns: 2.2em 1fr; gap: 4px 12px;
    padding: 16px var(--pad); border: 1px solid var(--line);
    border-radius: var(--radius); background: var(--surface);
    color: var(--text); text-decoration: none; box-shadow: var(--shadow);
  }
  .note:hover, .note:focus-visible { border-color: var(--accent); }
  .note:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
  .no { color: var(--accent); font-weight: 700; font-variant-numeric: tabular-nums; line-height: 1.6; }
  .body { display: grid; gap: 2px; }
  .body strong { font-size: 18px; line-height: 1.5; }
  .body em { font-style: normal; color: var(--muted); font-size: 15px; line-height: 1.5; }
  .sum { font-size: 15px; line-height: 1.65; margin-top: 6px; }
  .note.sub { margin-left: 2.2em; margin-top: calc(var(--gap) * -0.5); }
  .note.sub .no { color: var(--muted); font-weight: 400; }
  .board { margin-top: 24px; padding: 16px var(--pad); border: 1px solid var(--line);
    border-radius: var(--radius); background: var(--surface); }
  .board h2 { font-size: 17px; margin: 0 0 10px; }
  .board .count { font-size: 14px; font-weight: 400; color: var(--muted); margin-left: 6px; }
  .board ul { list-style: none; margin: 0 0 10px; padding: 0; display: grid; gap: 10px; }
  .board li { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 8px; font-size: 16px; }
  .board li > a { min-height: 32px; display: inline-flex; align-items: center; }
  .board .when { flex-basis: 100%; font-size: 14px; color: var(--muted); }
  .board .when a { display: inline-block; padding: 6px 0; }
  .board > p:last-child { margin-bottom: 0; }
  .state { display: inline-block; font-size: 12px; font-weight: 700; line-height: 1.5;
    padding: 1px 8px; border-radius: 999px; border: 1px solid currentColor; white-space: nowrap; }
  .state.s0 { color: var(--wait-text, var(--wait)); }            /* 공부 중: 테두리만 */
  .state.s0::before { content: "◐ "; }
  .state.s1, .state.s2 { color: var(--ok); }
  .state.s1::before { content: "✓ "; }
  .state.s2::before { content: "✓✓ "; }
  .state.study { color: var(--muted); border-style: dashed; font-weight: 400; }
  .marks { display: inline-flex; gap: 6px; margin-left: 8px; vertical-align: 2px; }
  .group { font-size: 15px; color: var(--muted); margin: 18px 0 0; font-weight: 700; }
</style>
</head>
<body>
<main>
  <header class="cover">
    <h1>스프링부트 학습 노트</h1>
    <p class="lede">주제별 visual {n}를 한곳에 모았어요. 글로 된 노트(concept · runbook)로 가는 링크는 GitHub 원문으로 열려요.</p>
  </header>
{board}
  <nav class="shelf">
{cards}
  </nav>
</main>
</body>
</html>
"""

if __name__ == "__main__":
    build()

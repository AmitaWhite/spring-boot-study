"""visual 책장 만들기 — 주제별 visual.html을 폰에서 보기 좋게 한 폴더로 모아요.

  python3 docs/visual-kit/shelf.py        # 레포 루트에서 실행 → build/shelf/

- 폴더 구조는 docs/ 그대로라서 ../../visual-kit/ 상대 경로가 그대로 돌아요.
- .md 링크는 GitHub 원문(main 브랜치)으로 바꿔요. artifact 안에는 .md가 없어서요.
- 각 페이지 맨 위에 '← 전체 노트' 링크를 하나 넣어요.
- 심화 · 실무 노트는 폴더는 나란히(docs/notes/<심화>/) 두지만, 책장에서는 부모 노트에서 내려오는 줄에 색 점으로 매달아요.
- 기본 노트 번호 둘레의 링이 공부 상태예요(빈 링 시작 전 · 반 채움 공부 중 · 채움 끝 · 겹 링 점검함).
- 맨 위는 '이어서 공부하기'와 '한눈에'(줄기마다 링 · 점 한 줄, 누르면 그 줄기로)예요.
  상태는 docs/README.md의 공부 상태 표를 그대로 읽어요(원본은 그 표 한 곳). study.md가 있으면 '학습판'이 붙어요.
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
    ("데이터 정합성", ["transactions", "jpa", "dual-write", "replication", "sharding", "cache"]),
    ("DB 운영", ["mysql-query-tuning", "ddl"]),
    ("배포 · 운영", ["deploy", "container-jvm", "profiling"]),
    ("코드 · 테스트", ["legacy-seams"]),
]
ORDER = [t for _, ts in GROUPS for t in ts]

# 심화 노트: 부모 → [폴더]. 번호를 매기지 않고 부모 노트 아래 줄에 매달아요.
<<<<<<< HEAD
CHILDREN = {"dual-write": ["kafka"], "resilience": ["tcp"], "spring-fundamentals": ["security-chain", "jwt", "error-response", "validation-custom", "annotation-aop"], "thread-model": ["jmm", "reverse-proxy"], "transactions": ["failure-signals", "commit", "durability"], "cache": ["sieve"], "jpa": ["mybatis", "datetime", "same-object"], "mysql-query-tuning": ["write-path", "paging"], "deploy": ["scheduling"], "legacy-seams": ["test-speed"],
            "profiling": ["one-billion-rows", "false-sharing"]}

# 더 깊이 가는 게 아니라 부모 주제를 실무 코드에 적용한 노트. 담는 자리는 같고 이름표만 "실무"예요.
APPLIED = {"failure-signals", "commit", "security-chain", "mybatis", "datetime", "error-response", "paging", "scheduling", "test-speed", "jwt", "validation-custom", "annotation-aop", "same-object", "reverse-proxy", "kafka"}
=======
CHILDREN = {"resilience": ["tcp"], "spring-fundamentals": ["security-chain", "jwt", "error-response", "validation-custom", "annotation-aop"], "thread-model": ["jmm", "reverse-proxy"], "transactions": ["failure-signals", "commit", "durability"], "cache": ["sieve", "redis"], "jpa": ["mybatis", "datetime", "same-object"], "mysql-query-tuning": ["write-path", "paging"], "deploy": ["scheduling"], "legacy-seams": ["test-speed"],
            "profiling": ["one-billion-rows", "false-sharing"]}

# 더 깊이 가는 게 아니라 부모 주제를 실무 코드에 적용한 노트. 담는 자리는 같고 이름표만 "실무"예요.
APPLIED = {"failure-signals", "commit", "security-chain", "mybatis", "datetime", "error-response", "paging", "scheduling", "test-speed", "jwt", "validation-custom", "annotation-aop", "same-object", "reverse-proxy", "redis"}
>>>>>>> origin/main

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
    """맨 위 '이어서 공부하기'. 공부 중인 노트가 먼저 와요."""
    src = f'<p class="src">상태는 <a href="{GH}docs/README.md">노트 목차</a>의 공부 상태 표에서 와요.</p>'
    if not rows:
        return (f'  <div class="next" role="region" aria-label="이어서 공부하기"><h2>이어서 공부하기</h2>'
                f'<p class="empty">아직 시작한 노트가 없어요. 아래 1번부터 열어 보세요.</p>{src}</div>')
    items = []
    for name, path, st, date, log in sorted(rows, key=lambda r: STATES.index(r[2])):
        log_a = f'<a class="log" href="{GH}{log}">점검 기록</a>' if log else ""
        items.append(f'    <li><a class="go" href="{GH}{path}"><i class="ring s{STATES.index(st)}" aria-hidden="true"></i>'
                     f'<span><b>{html.escape(name)}</b><small>{st}, {html.escape(date)}</small></span></a>{log_a}</li>')
    return (f'  <div class="next" role="region" aria-label="이어서 공부하기"><h2>이어서 공부하기</h2>\n'
            f'  <ul>\n' + "\n".join(items) + f'\n  </ul>\n  {src}</div>')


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

    def copy_page(topic):
        """노트 페이지를 옮기고 카드에 쓸 (제목, 부제, 요약)을 돌려줘요."""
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
        return html.escape(name), html.escape(sub), html.escape(re.sub(r"<[^>]+>", "", lede))

    def study_mark(topic):
        return '<span class="study">학습판</span>' if (DOCS / "notes" / topic / "study.md").exists() else ""

    count = {"심화": 0, "실무": 0}

    def kid(child):
        """심화 · 실무 노트: 부모 레일에 매달린 한 줄(색 점 = 종류)"""
        cname, _, _ = copy_page(child)
        kind = ("app", "실무") if child in APPLIED else ("deep", "심화")
        count[kind[1]] += 1
        st = by_topic.get(child)
        mark = f'<span class="vh">, {st}</span>' if st else ""
        row = (f'        <li class="{kind[0]}"><a href="notes/{child}/visual.html">'
               f'<span class="vh">{kind[1]}: </span>{cname}{mark}{study_mark(child)}</a></li>')
        return row, f'<i class="pip {kind[0]}"></i>'

    maps, sections = [], []
    i = 0
    groups = list(GROUPS) + ([("부모 없는 심화", [])] if ORPHANS else [])
    for gi, (group, topics) in enumerate(groups, 1):
        notes, pips = [], []
        for topic in topics:
            i += 1
            name, sub, _ = copy_page(topic)
            st = by_topic.get(topic)
            ring = f" s{STATES.index(st)}" if st else ""
            kids = [kid(c) for c in CHILDREN.get(topic, [])]
            pips.append(f'<i class="ring{ring}">{i}</i>' + "".join(k[1] for k in kids))
            kid_ul = ('\n      <ul class="kids">\n' + "\n".join(k[0] for k in kids) + '\n      </ul>') if kids else ""
            notes.append(f'''    <li class="note{' has-kids' if kids else ''}">
      <a class="base" href="notes/{topic}/visual.html">
        <span class="ring{ring}" aria-hidden="true">{i}</span>
        <span class="t"><b>{name}</b>{study_mark(topic)}<small>{sub}</small></span>
        <span class="vh">, {st or "시작 전"}</span>
      </a>{kid_ul}
    </li>''')
        if not topics:   # 부모 없는 심화
            kids = [kid(t) for t in ORPHANS]
            pips = ["".join(k[1] for k in kids)]
            notes.append('    <li class="note has-kids orphan">\n      <ul class="kids">\n'
                         + "\n".join(k[0] for k in kids) + '\n      </ul>\n    </li>')
        maps.append(f'    <li><a href="#g{gi}"><span class="g">{html.escape(group)}</span>'
                    f'<span class="pips" aria-hidden="true">{"".join(pips)}</span></a></li>')
        sections.append(f'''  <section class="grp" id="g{gi}" aria-labelledby="g{gi}h">
  <h2 id="g{gi}h">{html.escape(group)}</h2>
  <ol class="notes">
''' + "\n".join(notes) + "\n  </ol>\n  </section>")

    n_all = len(ORDER) + count["심화"] + count["실무"]
    (OUT / "index.html").write_text(INDEX.replace("{board}", board(rows))
                                    .replace("{map}", "\n".join(maps))
                                    .replace("{sections}", "\n".join(sections))
                                    .replace("{n_all}", str(n_all))
                                    .replace("{n_base}", str(len(ORDER)))
                                    .replace("{n_sub}", str(count["심화"]))
                                    .replace("{n_app}", str(count["실무"])))
    print(OUT, f"기본 {len(ORDER)} · 심화 {count['심화']} · 실무 {count['실무']}")


INDEX = """<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>스프링부트 학습 노트 visual</title>
<meta name="claude:search" content="스프링부트 학습 노트의 그림 설명 페이지를 모아 둔 목차예요. 주제 카드를 누르면 스레드 모델, 트랜잭션, JPA, MySQL 튜닝 같은 노트의 인터랙티브 visual이 열려요. 휴대폰에서 읽기 좋은 한 열 목록이에요.">
<link rel="stylesheet" href="visual-kit/kit.css">
<style>
  /* 책장 전용. 색은 kit.css 토큰만 써요.
     모양 말: 링 = 기본 노트(번호 = 읽는 차례, 채움 = 공부 상태) · 작은 점 = 심화(c2) · 실무(c1) */
  .vh { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
  .cover { padding-bottom: 0; }
  .cover h1 { margin-bottom: 6px; }

  /* 링 · 점 */
  .ring { flex: none; display: inline-grid; place-items: center; border-radius: 50%;
    border: 1.5px solid var(--quiet); color: var(--text); font-style: normal; font-weight: 700;
    font-variant-numeric: tabular-nums; letter-spacing: -.02em; }
  .ring.s0 { border-color: var(--wait); background: linear-gradient(to top, var(--wait) 50%, transparent 50%); }
  .ring.s1, .ring.s2 { border-color: var(--ok); background: var(--ok); color: var(--on-accent); }
  .ring.s2 { box-shadow: 0 0 0 2px var(--bg), 0 0 0 3.5px var(--ok); }
  .pip { flex: none; width: 7px; height: 7px; border-radius: 50%; }
  .pip.deep { background: var(--c2); }
  .pip.app { background: var(--c1); }

  /* 이어서 공부하기 */
  .next { margin-top: 28px; padding: 16px var(--pad) 12px; border-radius: 18px; background: var(--surface);
    box-shadow: var(--shadow); }
  .next h2 { margin: 0 0 4px; font-size: 14px; font-weight: 600; color: var(--muted); letter-spacing: 0; scroll-margin-top: 0; }
  .next ul { list-style: none; margin: 0; padding: 0; }
  .next li { display: flex; align-items: center; gap: 12px; margin: 0; }
  .next .go { flex: 1; display: flex; align-items: center; gap: 14px; min-height: 56px; color: var(--text); text-decoration: none; }
  .next .go .ring { width: 30px; height: 30px; }
  .next .go b { display: block; font-size: 19px; line-height: 1.35; letter-spacing: -.01em; }
  .next .go small { font-size: 14px; color: var(--muted); }
  .next .log { font-size: 14px; padding: 12px 0; }
  .next .empty { margin: 6px 0; }
  .next .src { margin: 6px 0 0; padding-top: 10px; border-top: 1px solid var(--line); font-size: 13px; color: var(--muted); }
  .next .src a { display: inline-block; padding: 12px 0; margin: -12px 0; }

  /* 한눈에: 줄기마다 한 줄, 링과 점으로 전체를 보여 줘요 */
  .map { list-style: none; margin: 28px 0 0; padding: 0; }
  .map li { margin: 0; }
  .map a { display: grid; grid-template-columns: 6.6em 1fr; align-items: center; gap: 10px;
    min-height: 44px; color: var(--text); text-decoration: none; border-radius: 10px; }
  .map a:hover .g { color: var(--accent); }
  .map .g { font-size: 15px; font-weight: 600; }
  .map .pips { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
  .map .ring { width: 24px; height: 24px; font-size: 12px; margin-right: 1px; }
  .key { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 10px 0 0; font-size: 13px; color: var(--muted); }
  .key span { display: inline-flex; align-items: center; gap: 6px; }
  .key .ring { width: 13px; height: 13px; }

  /* 줄기 */
  .grp { scroll-margin-top: 12px; }
  .grp h2 { margin: 56px 0 14px; font-size: 22px; }
  .notes { list-style: none; margin: 0; padding: 0; }
  .note { position: relative; margin: 0; padding: 0 0 18px; }
  /* 기본 노트 → 심화 · 실무로 이어지는 레일 */
  .note.has-kids::before { content: ""; position: absolute; left: 19px; top: 52px; bottom: 30px;
    width: 1.5px; background: var(--line); }
  .base { display: flex; align-items: flex-start; gap: 14px; padding: 6px 0; color: var(--text); text-decoration: none; }
  .base .ring { width: 40px; height: 40px; font-size: 16px; background-color: var(--bg); }
  .base .t { display: block; padding-top: 1px; }
  .base b { font-size: 18px; line-height: 1.45; letter-spacing: -.01em; }
  .base small { display: block; font-size: 15px; line-height: 1.5; color: var(--muted); }
  .base:hover b, .kids a:hover { color: var(--accent); }
  .base:focus-visible, .kids a:focus-visible { outline-offset: 2px; border-radius: 8px; }
  .study { display: inline-block; margin-left: 8px; padding: 0 7px; font-size: 12px; font-weight: 500; line-height: 1.6;
    color: var(--muted); border: 1px dashed var(--quiet); border-radius: 999px; vertical-align: 2px; }
  .kids { list-style: none; margin: 0; padding: 0 0 0 54px; }
  .kids li { position: relative; margin: 0; }
  .kids li::before { content: ""; position: absolute; left: -38px; top: 50%; width: 9px; height: 9px;
    margin-top: -4.5px; border-radius: 50%; background: var(--c1); box-shadow: 0 0 0 3px var(--bg); }
  .kids li.deep::before { background: var(--c2); }
  .kids a { display: flex; align-items: center; min-height: 44px; font-size: 15.5px; line-height: 1.4;
    color: var(--text); text-decoration: none; }
  .orphan .kids { padding-left: 54px; }

  .foot { margin-top: 48px; font-size: 13px; color: var(--muted); }
</style>
</head>
<body>
<main>
  <header class="cover">
    <h1>스프링부트 학습 노트</h1>
    <p class="lede">그림으로 따라가는 노트 {n_all}편이에요. 기본 {n_base}편을 차례로 읽고, 궁금하면 심화 · 실무로 이어 가요.</p>
  </header>
{board}
  <nav aria-label="줄기로 이동">
  <ul class="map">
{map}
  </ul>
  <p class="key"><span><i class="ring"></i>시작 전</span><span><i class="ring s0"></i>공부 중</span><span><i class="ring s1"></i>끝</span><span><i class="ring s2"></i>점검함</span><span><i class="pip deep"></i>심화</span><span><i class="pip app"></i>실무</span></p>
  </nav>
{sections}
  <p class="foot">글로 된 노트(concept · runbook)로 가는 링크는 GitHub 원문으로 열려요.</p>
</main>
</body>
</html>
"""

if __name__ == "__main__":
    build()

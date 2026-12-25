"""visual 책장 만들기 — 주제별 visual.html을 폰에서 보기 좋게 한 폴더로 모아요.

  python3 docs/visual-kit/shelf.py        # 레포 루트에서 실행 → build/shelf/

- 폴더 구조는 docs/ 그대로라서 ../../visual-kit/ 상대 경로가 그대로 돌아요.
- .md 링크는 GitHub 원문(main 브랜치)으로 바꿔요. artifact 안에는 .md가 없어서요.
- 각 페이지 맨 위에 '← 전체 노트' 링크를 하나 넣어요.
- 심화 · 실무 노트는 폴더는 나란히(docs/notes/<심화>/) 두지만, 책장에서는 부모 카드 안 아래 칸에 한 줄씩 담아요.
- 기본 노트 번호 둘레의 링이 공부 상태예요(빈 링 시작 전 · 반 채움 공부 중 · 채움 끝 · 겹 링 점검함).
- 맨 위 '이어서 공부하기'는 docs/README.md의 공부 상태 표를 그대로 읽어요(원본은 그 표 한 곳).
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

# 심화 노트: 부모 → [폴더]. 번호를 매기지 않고 부모 카드 안 아래 칸에 담아요.
CHILDREN = {"resilience": ["tcp"], "spring-fundamentals": ["security-chain", "jwt", "error-response"], "thread-model": ["jmm"], "transactions": ["failure-signals", "commit", "durability"], "cache": ["sieve"], "jpa": ["mybatis", "datetime"], "mysql-query-tuning": ["write-path", "paging"], "deploy": ["scheduling"], "legacy-seams": ["test-speed"],
            "profiling": ["one-billion-rows", "false-sharing"]}

# 더 깊이 가는 게 아니라 부모 주제를 실무 코드에 적용한 노트. 담는 자리는 같고 이름표만 "실무"예요.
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
    """맨 위 '이어서 공부하기' 카드. 상태 링 범례도 여기에 둬요."""
    legend = ('  <p class="key small"><span><i class="ring"></i>시작 전</span>'
              '<span><i class="ring s0"></i>공부 중</span><span><i class="ring s1"></i>끝</span>'
              '<span><i class="ring s2"></i>점검함</span></p>')
    src = f'  <p class="small src">상태는 <a href="{GH}docs/README.md">노트 목차</a>의 공부 상태 표에서 와요.</p>'
    if not rows:
        return (f'  <div class="board" role="region" aria-label="이어서 공부하기"><h2>이어서 공부하기</h2>\n'
                f'  <p class="small">아직 시작한 노트가 없어요.</p>\n{legend}\n{src}</div>')
    count = " · ".join(f"{st} {sum(1 for r in rows if r[2] == st)}" for st in STATES)
    items = []
    for name, path, st, date, log in rows:
        log_a = f' · <a href="{GH}{log}">점검 기록</a>' if log else ""
        items.append(f'    <li><span class="state s{STATES.index(st)}">{st}</span> '
                     f'<a class="go" href="{GH}{path}">{html.escape(name)}</a>'
                     f'<span class="when">{html.escape(date)}{log_a}</span></li>')
    return (f'  <div class="board" role="region" aria-label="이어서 공부하기"><h2>이어서 공부하기 <span class="count">{count}</span></h2>\n'
            f'  <ul>\n' + "\n".join(items) + '\n  </ul>\n'
            f'{legend}\n{src}</div>')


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

    def badges(topic, ring):
        """상태 이름표(기본 노트는 링으로 보여 줘서 생략) + 학습판"""
        out = ""
        if topic in by_topic and not ring:
            st = by_topic[topic]
            out += f'<span class="state s{STATES.index(st)}">{st}</span>'
        if (DOCS / "notes" / topic / "study.md").exists():
            out += '<span class="state study">학습판</span>'
        return f'<span class="marks">{out}</span>' if out else ""

    count = {"심화": 0, "실무": 0}

    def kid_row(child):
        """심화 · 실무 노트 한 줄(부모 카드 안 아래 칸)"""
        cname, csub, _ = copy_page(child)
        tag = ("app", "실무") if child in APPLIED else ("deep", "심화")
        count[tag[1]] += 1
        return (f'        <li><a class="kid" href="notes/{child}/visual.html">'
                f'<span class="tag {tag[0]}">{tag[1]}</span>'
                f'<span class="kt"><b>{cname}</b><small>{csub}</small></span>'
                f'{badges(child, False)}<i aria-hidden="true"></i></a></li>')

    chips, sections = [], []
    i = 0
    for gi, (group, topics) in enumerate(GROUPS, 1):
        cards = []
        first = i + 1
        kids_in_group = 0
        for topic in topics:
            i += 1
            name, sub, lede = copy_page(topic)
            st = by_topic.get(topic)
            ring = f" s{STATES.index(st)}" if st else ""
            label = st or "시작 전"
            kid_rows = []
            for child in CHILDREN.get(topic, []):
                kid_rows.append(kid_row(child))
            kids_in_group += len(kid_rows)
            kids = (f'\n      <ul class="kids" aria-label="{name}에서 이어지는 노트">\n'
                    + "\n".join(kid_rows) + '\n      </ul>') if kid_rows else ""
            cards.append(f'''    <article class="fam">
      <a class="top" href="notes/{topic}/visual.html">
        <span class="no{ring}" title="{label}"><span class="vh">{label} · </span>{i}</span>
        <span class="head"><strong>{name}</strong>{badges(topic, True)}<em>{sub}</em></span>
        <span class="sum">{lede}</span>
      </a>{kids}
    </article>''')
        span = f"{first}–{i}" if i > first else f"{i}"
        more = f" · 더 {kids_in_group}" if kids_in_group else ""
        chips.append(f'<a href="#g{gi}" data-g="g{gi}">{html.escape(group)}<span>{len(topics) + kids_in_group}</span></a>')
        sections.append(f'''  <section class="grp" id="g{gi}" aria-labelledby="g{gi}h">
    <h2 id="g{gi}h"><span>{html.escape(group)}</span><small>{span}{more}</small></h2>
''' + "\n".join(cards) + "\n  </section>")
    if ORPHANS:   # 부모 없는 심화: 맨 끝 줄기에 아래 칸만 있는 카드 하나
        gi = len(GROUPS) + 1
        rows_ = "\n".join(kid_row(t) for t in ORPHANS)
        chips.append(f'<a href="#g{gi}" data-g="g{gi}">부모 없는 심화<span>{len(ORPHANS)}</span></a>')
        sections.append(f'''  <section class="grp" id="g{gi}" aria-labelledby="g{gi}h">
    <h2 id="g{gi}h"><span>부모 없는 심화</span><small>{len(ORPHANS)}</small></h2>
    <article class="fam"><ul class="kids">
{rows_}
    </ul></article>
  </section>''')

    (OUT / "index.html").write_text(INDEX.replace("{board}", board(rows))
                                    .replace("{chips}", "\n    ".join(chips))
                                    .replace("{sections}", "\n".join(sections))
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
  /* 책장 전용. 색은 kit.css 토큰만 써요. color-mix 앞줄은 옛 브라우저용 단색이에요. */
  .vh { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
  .cover h1 { margin-bottom: 10px; }
  .stats { display: flex; gap: 8px; margin: 0; padding: 0; list-style: none; }
  .stats li { flex: 1; margin: 0; padding: 10px 12px; border-radius: var(--r-in); background: var(--surface-2); line-height: 1.3; }
  .stats b { display: block; font: 600 22px/1.2 var(--mono); font-variant-numeric: tabular-nums; }
  .stats span { font-size: 13px; color: var(--muted); }
  .stats .deep b { color: var(--c2); }
  .stats .app b { color: var(--c1); }

  /* 이어서 공부하기 */
  .board { margin-top: 16px; padding: 14px var(--pad); border: 1px solid var(--line);
    border-radius: var(--radius); background: var(--surface); }
  .board h2 { font-size: 15px; margin: 0 0 6px; display: flex; justify-content: space-between;
    align-items: baseline; gap: 4px 8px; flex-wrap: wrap; scroll-margin-top: 0; }
  .board .count { font-size: 13px; font-weight: 400; color: var(--muted); }
  .board ul { list-style: none; margin: 0 0 4px; padding: 0; display: grid; gap: 2px; }
  .board li { display: flex; flex-wrap: wrap; align-items: center; gap: 0 8px; margin: 0; }
  .board .go { min-height: 44px; display: inline-flex; align-items: center; font-size: 18px; font-weight: 700;
    color: var(--text); text-decoration: none; }
  .board .when { flex-basis: 100%; font-size: 13px; color: var(--muted); margin-top: -6px; }
  .board .when a, .board .src a { display: inline-block; padding: 12px 0; margin: -12px 0; }
  .board .key { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 8px 0 0; padding-top: 10px;
    border-top: 1px solid var(--line); color: var(--muted); font-size: 13px; }
  .board .key span { display: inline-flex; align-items: center; gap: 6px; }
  .board .src { margin: 6px 0 0; font-size: 13px; color: var(--muted); }

  .state { display: inline-block; font-size: 12px; font-weight: 700; line-height: 1.5; padding: 1px 8px;
    border-radius: 999px; border: 1px solid currentColor; white-space: nowrap; }
  .state.s0 { color: var(--wait-text, var(--wait)); } .state.s0::before { content: "◐ "; }
  .state.s1, .state.s2 { color: var(--ok); }
  .state.s1::before { content: "✓ "; } .state.s2::before { content: "✓✓ "; }
  .state.study { color: var(--muted); border-style: dashed; font-weight: 400; }
  .marks { display: inline-flex; flex-wrap: wrap; gap: 6px; }

  /* 상태 링: 기본 노트 번호 둘레 · 범례 */
  .ring, .no { border: 2px solid var(--line); border-radius: 50%; }
  .ring { display: inline-block; width: 14px; height: 14px; }
  :is(.ring, .no).s0 { border-color: var(--wait); background: linear-gradient(to top, var(--wait) 50%, transparent 50%); }
  :is(.ring, .no):is(.s1, .s2) { border-color: var(--ok); background: var(--ok); }
  :is(.ring, .no).s2 { box-shadow: 0 0 0 2px var(--surface), 0 0 0 4px var(--ok); }
  .ring.s2 { margin: 0 4px; }

  /* 줄기 이동 막대(붙어 다님) */
  .jump { position: sticky; top: 0; z-index: 5; margin-top: 24px; padding: 6px 0; background: var(--bg);
    /* 막대 상자는 본문 열에 두고, 바탕만 화면 끝까지 칠해요(한 열 원칙) */
    box-shadow: 0 0 0 100vmax var(--bg), 0 1px 0 100vmax var(--line); clip-path: inset(0 -100vmax -1px); }
  .jump div { display: flex; gap: 6px; overflow-x: auto; scrollbar-width: none;
    margin: 0 calc(var(--gutter) * -1); padding: 0 var(--gutter); }
  .jump div::-webkit-scrollbar { display: none; }
  .jump a { flex: none; display: inline-flex; align-items: center; gap: 6px; min-height: 44px; padding: 0 14px;
    border-radius: 999px; font-size: 15px; font-weight: 600; color: var(--muted); text-decoration: none; white-space: nowrap; }
  .jump a span { font: 500 12px var(--mono); color: var(--quiet-text); }
  .jump a:hover { color: var(--text); background: var(--surface-2); }
  .jump a.on { color: var(--text); background: var(--surface); box-shadow: inset 0 0 0 1px var(--line); }

  /* 줄기 */
  .grp { scroll-margin-top: 60px; padding-top: 28px; display: grid; gap: var(--gap); }
  .grp h2 { display: flex; align-items: baseline; justify-content: space-between; gap: 12px;
    margin: 0 0 2px; font-size: 20px; }
  .grp h2 small { font: 500 13px var(--mono); color: var(--quiet-text); white-space: nowrap; }

  /* 가족 카드: 기본 노트 + 안쪽 아래 칸에 심화 · 실무 */
  .fam { background: var(--surface); border: 1px solid var(--line); border-radius: var(--radius);
    box-shadow: var(--shadow); overflow: hidden; }
  .fam:hover { border-color: var(--accent); }
  .top { display: grid; grid-template-columns: auto 1fr; gap: 2px 14px; align-items: start;
    padding: 16px var(--pad); color: var(--text); text-decoration: none; }
  .top:focus-visible, .kid:focus-visible { outline-offset: -2px; }
  .no { grid-row: 1 / span 2; width: 44px; height: 44px; display: grid; place-items: center;
    font: 600 17px/1 var(--mono); font-variant-numeric: tabular-nums; color: var(--accent); }
  .no.s0 { color: var(--text); }
  .no.s1, .no.s2 { color: var(--on-accent); }
  .head { display: flex; flex-wrap: wrap; align-items: center; gap: 2px 8px; padding-top: 2px; }
  .head strong { font-size: 18px; line-height: 1.45; }
  .head em { flex-basis: 100%; font-style: normal; font-size: 15px; line-height: 1.5; color: var(--muted); }
  .sum { grid-column: 2; font-size: 15px; line-height: 1.65; margin-top: 6px;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; line-clamp: 2; overflow: hidden; }
  .top:hover strong { color: var(--accent); }

  .kids { list-style: none; margin: 0; padding: 4px 0; border-top: 1px solid var(--line);
    background: var(--surface-2); background: color-mix(in srgb, var(--surface-2) 50%, var(--surface)); }
  .kids li { margin: 0; }
  .kids li + li .kid::before { content: ""; position: absolute; top: 0; left: calc(var(--pad) + 52px); right: 0;
    border-top: 1px solid var(--line); }
  .kid { position: relative; display: grid; grid-template-columns: 40px 1fr auto auto; align-items: center;
    gap: 0 12px; min-height: 56px; padding: 8px var(--pad); color: var(--text); text-decoration: none; }
  .kid:hover { background: var(--surface-2); }
  .tag { justify-self: start; font-size: 12px; font-weight: 700; line-height: 1; padding: 5px 6px;
    border-radius: 6px; border: 1px solid currentColor; white-space: nowrap; }
  .tag.deep { color: var(--c2); }
  .tag.app { color: var(--c1); }
  .kt { display: grid; line-height: 1.4; }
  .kt b { font-size: 15.5px; font-weight: 600; }
  .kt small { font-size: 13px; color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .kid i { width: 8px; height: 8px; border-right: 1.5px solid var(--quiet); border-top: 1.5px solid var(--quiet);
    transform: rotate(45deg); margin-right: 3px; }
  .kid:hover b { color: var(--accent); }

  .foot { margin-top: 36px; font-size: 13px; color: var(--muted); text-align: center; }
  @media (min-width: 700px) {
    .kt { grid-auto-flow: column; grid-template-columns: auto 1fr; align-items: baseline; gap: 10px; }
  }
</style>
</head>
<body>
<main>
  <header class="cover">
    <h1>스프링부트 학습 노트</h1>
    <p class="lede">주제별 visual을 한곳에 모았어요. 글로 된 노트(concept · runbook)로 가는 링크는 GitHub 원문으로 열려요.</p>
    <ul class="stats" aria-label="노트 수">
      <li><b>{n_base}</b><span>기본</span></li>
      <li class="deep"><b>{n_sub}</b><span>심화</span></li>
      <li class="app"><b>{n_app}</b><span>실무</span></li>
    </ul>
  </header>
{board}
  <nav class="jump" aria-label="줄기로 이동"><div>
    {chips}
  </div></nav>
{sections}
  <p class="foot">카드를 누르면 기본 노트가, 아래 줄을 누르면 심화 · 실무 노트가 열려요.</p>
</main>
<script>
/* 없어도 되는 보탬: 지금 보고 있는 줄기를 이동 막대에 표시하고, 막대 밖이면 보이게 밀어요 */
(() => {
  const links = [...document.querySelectorAll('.jump a')];
  const strip = document.querySelector('.jump div');
  if (!('IntersectionObserver' in window) || !links.length) return;
  const io = new IntersectionObserver(es => {
    es.forEach(e => {
      if (!e.isIntersecting) return;
      links.forEach(a => a.classList.toggle('on', a.dataset.g === e.target.id));
      const on = links.find(a => a.dataset.g === e.target.id);
      const r = on.getBoundingClientRect(), s = strip.getBoundingClientRect();
      if (r.left < s.left || r.right > s.right) strip.scrollBy({ left: r.left - s.left - 20, behavior: 'smooth' });
    });
  }, { rootMargin: '-70px 0px -70% 0px' });
  document.querySelectorAll('.grp').forEach(s => io.observe(s));
})();
</script>
</body>
</html>
"""

if __name__ == "__main__":
    build()

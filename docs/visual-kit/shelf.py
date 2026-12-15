"""visual 책장 만들기 — 주제별 visual.html을 폰에서 보기 좋게 한 폴더로 모아요.

  python3 docs/visual-kit/shelf.py        # 레포 루트에서 실행 → build/shelf/

- 폴더 구조는 docs/ 그대로라서 ../../visual-kit/ 상대 경로가 그대로 돌아요.
- .md 링크는 GitHub 원문(main 브랜치)으로 바꿔요. artifact 안에는 .md가 없어서요.
- 각 페이지 맨 위에 '← 전체 노트' 링크를 하나 넣어요.
- build/는 .gitignore에 들어 있어요. 결과물은 비공개 artifact로 올립니다.
"""
import html, pathlib, re, shutil

ROOT = pathlib.Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs"
OUT = ROOT / "build" / "shelf"
GH = "https://github.com/AmitaWhite/spring-boot-study/blob/main/"

# 읽는 순서: Spring → 서버 안 → DB → 밖 → JVM 성능
ORDER = ["spring-fundamentals", "thread-model", "transactions", "jpa",
         "durability", "mysql-query-tuning", "resilience", "dual-write",
         "latency", "replication", "write-path", "deploy", "observability", "container-jvm",
         "cache", "ddl",
         "one-billion-rows"]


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

    cards = []
    for i, topic in enumerate(ORDER, 1):
        src = DOCS / "notes" / topic / "visual.html"
        h = src.read_text()
        h = re.sub(r'href="((?!https?:|#)[^"]*\.md(?:#[^"]*)?)"', md_link(src.parent), h)
        h = h.replace("<main>", '<main>\n<p class="small"><a href="../../index.html">← 전체 노트</a></p>', 1)
        dst = OUT / "notes" / topic / "visual.html"
        dst.parent.mkdir(parents=True)
        dst.write_text(h)

        title = re.search(r"<title>([^<]*)</title>", h).group(1)
        name, _, sub = title.partition(" — ")
        lede = re.search(r'<p class="lede">(.*?)</p>', h, re.S).group(1)
        lede = html.escape(re.sub(r"<[^>]+>", "", lede))
        cards.append(f"""  <a class="note" href="notes/{topic}/visual.html">
    <span class="no">{i}</span>
    <span class="body"><strong>{html.escape(name)}</strong>
      <em>{html.escape(sub)}</em>
      <span class="sum">{lede}</span></span>
  </a>""")

    (OUT / "index.html").write_text(INDEX.replace("{cards}", "\n".join(cards))
                                    .replace("{n}", str(len(ORDER))))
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
</style>
</head>
<body>
<main>
  <header class="cover">
    <h1>스프링부트 학습 노트</h1>
    <p class="lede">주제별 visual {n}개를 한곳에 모았어요. 글로 된 노트(concept · runbook)로 가는 링크는 GitHub 원문으로 열려요.</p>
  </header>
  <nav class="shelf">
{cards}
  </nav>
</main>
</body>
</html>
"""

if __name__ == "__main__":
    build()

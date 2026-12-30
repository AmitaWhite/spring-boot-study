# visual-kit — 부품 목록과 사용법

모든 노트(기본 · 심화 · 실무)의 `docs/notes/<주제>/visual.html`이 함께 쓰는 디자인 킷이에요.
색 · 글꼴 · 레이아웃 · 부품 모양을 여기서 한 번만 정하고, 페이지는 불러다 쓰기만 해요.
규칙은 [SPEC.md](SPEC.md), 실제 모습은 [example.html](example.html)에서 볼 수 있어요.

| 파일 | 하는 일 |
| --- | --- |
| `kit.css` | 색 토큰 · 글꼴 · 레이아웃 · 부품 모양 |
| `kit.js` | 캔버스 · 재생 화면 · 끌 수 있는 숫자 · 예측/공개 · 단계 넘기기 · 차트 (전역 `Kit` 하나) |

무게는 kit.css + kit.js 합쳐 약 68KB(압축 전, 2026-12-25 실측)예요. 페이지마다 한 번만 받아요.
| `example.html` | 모든 부품을 한 번씩 쓴 견본 |
| `shelf.py` | 폰에서 볼 비공개 artifact용 책장 빌드 → `build/shelf/` (아래 참고) |

**폰에서 보기** — `python3 docs/visual-kit/shelf.py`로 빌드해서 비공개 artifact
"스프링부트 학습 노트 visual"(slug `99686756-b38d-4d07-a7fd-f9ea33fbde79`)에 다시 올려요.
새 기본 노트는 `shelf.py`의 `GROUPS`(줄기)에, 심화 · 실무 노트는 `CHILDREN`(부모 노트에서 내려오는 줄)에 넣어요. 실무 노트는 `APPLIED`에도 적어요.
기본 노트 번호 둘레의 링이 공부 상태예요. 상태는 docs/README.md의 공부 상태 표에서 읽어요. `.md` 링크는 GitHub 원문으로 바뀌어요.

외부 라이브러리 · 웹 폰트 · CDN은 없어요. `file://`로 열어도 그대로 돌아가요.

## 목차

1. [새 visual.html 시작하기](#1-새-visualhtml-시작하기)
2. [색 토큰](#2-색-토큰)
3. [글과 레이아웃](#3-글과-레이아웃)
4. [표지 · 상단 막대](#4-표지--상단-막대)
5. [그림 틀 · 범례 · 버튼](#5-그림-틀--범례--버튼)
6. [예측과 공개](#6-예측과-공개)
7. [출처 태그](#7-출처-태그)
8. [끌 수 있는 숫자](#8-끌-수-있는-숫자)
9. [재생 화면 (Kit.Stage)](#9-재생-화면-kitstage)
10. [단계 넘기기 (Kit.Stepper)](#10-단계-넘기기-kitstepper)
11. [캔버스 그림 부품 — 칸 · 대기열 · 시간 줄](#11-캔버스-그림-부품--칸--대기열--시간-줄)
12. [차트 — 가로 막대 · 선 그래프](#12-차트--가로-막대--선-그래프)
13. [나란히 보기 · 슬라이더 · 펼침 · 표 · 정리](#13-나란히-보기--슬라이더--펼침--표--정리)
14. [날것의 글 — 예외 · 로그 · 실행 계획](#14-날것의-글--예외--로그--실행-계획)
15. [정거장 줄 · 빈 칩](#15-정거장-줄--빈-칩)
16. [유리 효과](#16-유리-효과)
17. [작은 도우미 함수](#17-작은-도우미-함수)
18. [점검표](#18-점검표)

## 1. 새 visual.html 시작하기

아래를 복사해서 시작하면 돼요. 경로는 `docs/notes/<주제>/`에서 본 상대 경로예요.

```html
<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>주제 — 한 줄 제목</title>
<link rel="stylesheet" href="../../visual-kit/kit.css">
<style>
  /* 페이지 전용 CSS. 색은 var(--c1) 같은 토큰만 */
</style>
</head>
<body>
<main>
  <header class="cover">
    <h1>제목</h1>
    <p class="lede">한 줄 요약이에요.</p>
    <nav class="chips" data-auto></nav>
    <p class="readtime" data-readtime></p>
  </header>

  <h2 id="q"><span class="step">질문</span>먼저 예측해 봐요</h2>
  <p>…</p>
</main>
<script src="../../visual-kit/kit.js"></script>
<script>
'use strict';
const M = { /* 실측 숫자는 여기 한곳에 (SPEC 6절) */ };
const C = Kit.C;   // 캔버스 색은 여기서 읽어요
</script>
</body>
</html>
```

- `kit.js`는 `</main>` 뒤, 페이지 스크립트보다 **먼저** 불러요.
- `h2`에 `id`를 달면 장 칩 · 상단 목차에 저절로 들어가요.
  칩 글자를 줄이려면 `data-short="짧은 제목"`, 목차에서 빼려면 `data-toc="no"`.
- 페이지에서 색 값(`#fff`, `rgb(…)`)을 직접 쓰면 안 돼요.
  CSS는 `var(--…)`, 캔버스는 `Kit.C.…`, 투명도는 `Kit.alpha(Kit.C.c1, .3)`.

## 2. 색 토큰

| 토큰 | 라이트 | 다크 | 뜻 · 쓰임 |
| --- | --- | --- | --- |
| `--bg` | `#fbfaf7` | `#15171b` | 페이지 바탕 |
| `--surface` | `#ffffff` | `#1c1f24` | 그림 · 카드 바탕 |
| `--surface-2` | `#f1eee7` | `#252930` | 코드 · 막대 트랙 · 옅은 칸 |
| `--line` | `#e3dfd6` | `#2f343b` | 테두리 · 구분선 |
| `--text` | `#1f2328` | `#e8e6e1` | 본문 글자 |
| `--muted` | `#5f6670` | `#9ca2ab` | 보조 글자 |
| `--hl` | `#fff1bf` | `#3d3520` | 형광펜(`.mark`) |
| `--c1` | `#2563d6` | `#6d9bf1` | 중심 대상 1 (요청 · 행 · 트랜잭션 A) |
| `--c2` | `#b03a85` | `#e07ab8` | 중심 대상 2 (트랜잭션 B · /local) |
| `--ok` | `#1a8048` | `#4cc283` | 성공 · 정상 |
| `--bad` | `#cf3636` | `#f06b6b` | 실패 · 위험 |
| `--wait` | `#9a6300` | `#e0a93a` | 대기 · 줄 · 락 대기 |
| `--quiet` | `#8e8a81` | `#6a6f77` | 비활성 · 지난 것 · 빈 칸 테두리 |
| `--accent` | `#2563d6` | `#6d9bf1` | 버튼 · 끌 수 있는 숫자 · 링크 |
| `--on-accent` | `#ffffff` | `#0f1115` | accent · c1 바탕 위 글자 |

- 글자색 대비: `--quiet`를 뺀 모든 색이 바탕 위에서 4.5:1 이상이에요.
  `--quiet`는 3:1 정도라 그림(테두리 · 지난 것)에만 써요. 흐린 **글자**는 `--quiet-text`(4.5:1)를 써요.
  `.quiet` 클래스 · 레일의 `.quiet` 줄 · `.tag.fig`는 이미 `--quiet-text`예요.
- `--accent`는 지금 `--c1`과 같은 파랑이에요(기준 시안 그대로).
  끌 수 있는 숫자는 점선 밑줄로, c1 대상은 모양(공 · 칸)으로 구분해요.
- `--c2`(자홍)와 `--ok`(초록)는 색상이 확실히 달라요(기준 시안의 “/local도 초록,
  성공도 초록” 문제를 고쳤어요).
- 색약이면 비슷해 보이는 쌍이 있어요. 적록 색약에서 `--ok` ↔ `--bad`, `--wait` ↔
  `--bad`, 제1색약에서 `--c1` ↔ `--c2`가 가까워요. 그래서 **색만으로 구분하지 않아요**.
  - 성공 · 실패에는 모양이나 글자를 같이 붙여요: ✓ · ×, 꽉 찬 공 · 빈 공, “성공 18”.
  - 중심 대상 1 · 2에는 이름(“/dep”, “A”)이나 모양(공 · 칸)을 같이 붙여요.

**JS에서**: `Kit.C`에 같은 이름이 들어 있어요. 이름의 `-`는 낙타 표기로 바뀌어요.

```js
Kit.C.c1         // '#2563d6' (다크 모드면 '#6d9bf1')
Kit.C.surface2   // --surface-2
Kit.C.onAccent   // --on-accent
Kit.onScheme(() => myRedraw());  // 다크 ↔ 라이트가 바뀌면 불림
```

`Kit.canvas` · `Kit.Stage`로 만든 캔버스는 모드가 바뀌면 알아서 다시 그려요.

**색 이름 클래스** — 글자색을 바꿔요. `.sw` · 막대 · 빈 칩도 이 색을 따라가요.

```html
<b class="c1">/dep</b> <b class="c2">/local</b> <b class="ok">성공</b>
<b class="bad">실패</b> <b class="wait">대기열</b>
<span class="quiet">지난 것</span>
```

**SVG용** — `fill`은 `f-…`, `stroke`는 `s-…`. SVG 속성에 색을 직접 쓰지 않아요.

```html
<circle class="f-c1" r="6"/>  <line class="s-line" …/>  <path class="s-bad" …/>
```

있는 것: `f-c1 f-c2 f-ok f-bad f-wait f-quiet f-text f-muted f-surface`,
`s-c1 s-c2 s-ok s-bad s-wait s-quiet s-line s-muted`. SVG 안 `text`는
저절로 본문 글꼴 · 글자색이에요.

## 3. 글과 레이아웃

| 클래스 · 요소 | 모양 |
| --- | --- |
| `main` | 본문 열(글 · 그림 · 카드 공통 720px). **모든 블록이 이 열 안에** 들어가요 |
| `.wide` | (폐지) 본문 열과 같아요. 새 페이지에서는 쓰지 않아요 |
| `.sentence` | 끌 수 있는 숫자가 든 문장. 본문보다 한 단계 커요 |
| `h2 > .step` | 장 이름표 (“질문”, “장면 1”) — 파란 작은 글자 |
| `.lede` | 표지의 한 줄 요약 |
| `.mark` | 형광펜 |
| `.muted` · `.small` · `.num` | 흐린 글자 · 작은 글자 · 고정폭 숫자 |
| `code` | 인라인 코드 |

```html
<h2 id="slow"><span class="step">장면 2</span>외부 API가 3초로 느려지면</h2>
<p>바뀐 건 <span class="mark">붙잡는 시간 하나</span>뿐이에요.</p>
<div class="multiples"> … 나란히 보는 칸 … </div>
```

글꼴은 시스템 글꼴만 써요(`-apple-system`, `Apple SD Gothic Neo`, `Noto Sans KR`).
`word-break: keep-all`이라 한글 낱말이 중간에서 끊기지 않아요.

## 4. 표지 · 상단 막대

```html
<header class="cover">
  <h1>느린 API 하나가<br>서버 전체를 멈추는 과정</h1>
  <p class="lede">한 줄 요약이에요.</p>
  <nav class="chips" data-auto></nav>       <!-- h2[id]로 장 칩을 채움 -->
  <p class="readtime" data-readtime></p>    <!-- "읽는 데 약 N분" -->
</header>
```

- **장 칩**: `data-auto`면 Kit이 `h2[id]`마다 `a.chip`을 만들어요.
  손으로 쓰려면 `<a class="chip" href="#q"><small>질문</small>제목</a>`.
- **읽는 시간**: 본문 글자 500자에 1분 + 그림 하나에 30초로 어림해요.
- **상단 막대**: 첫 `h2`가 화면 가운데쯤 오면 위에서 내려와요.
  지금 장 이름 · “목차” 펼침 · 읽은 만큼 차는 선이 있어요. 따로 쓸 건 없어요.
  끄려면 `<body data-topbar="off">`.
- 전부 끄고 직접 부르려면 `<body data-kit="manual">` 뒤 `Kit.page(); Kit.glass();`.

## 5. 그림 틀 · 범례 · 버튼

```html
<figure>
  <div class="actions">
    <button class="primary" data-play="slow">▶ 재생</button>
    <button data-speed="slow">2배속</button>
    <button data-reset="slow">처음으로</button>
  </div>
  <canvas id="slow"></canvas>
  <div class="readout" id="slow-r"></div>   <!-- 재생 화면이 숫자를 적는 줄 -->
  <figcaption>그림 설명이에요. <span class="tag model">모형</span></figcaption>
</figure>
```

| 클래스 | 모양 |
| --- | --- |
| `figure` · `figcaption` | 흰 카드 + 아래 설명 |
| `.actions` | 버튼 한 줄 |
| `button` · `button.primary` | 알약 버튼(높이 36px). primary는 accent 바탕 |
| `.readout` | 그림 아래 작은 숫자 줄 |
| `.formula` · `.verdict` | 가운데 정렬 식 · 그 아래 판정 문장 |
| `.result` · `.cost` | small multiples 아래 결과 숫자 줄 · “대가” 문단 |

**조건 바꾸기 단추 묶음** — 장면 안에서 조건을 고를 때(격리 수준, 설정 A/B).

```html
<div class="seg" id="iso">
  <button data-v="rc" aria-pressed="true">READ COMMITTED</button>
  <button data-v="rr">REPEATABLE READ</button>
</div>
```

```js
const iso = Kit.seg('#iso', { onChange: (v) => view.redraw() });
iso.value;  iso.set('rr');   // 'kit:change' 이벤트도 나와요
```

←→ 키로 옮겨 다녀요(고른 단추에만 Tab이 멈춰요).

`data-play="a b c"`처럼 띄어 쓰면 재생 화면 여러 개를 한 번에 재생해요.
`data-speed` 버튼은 글자가 “2배속” ↔ “보통 속도”로 바뀌어요.

**범례**

```html
<div class="legend">
  <span class="sw c1"></span><span><b class="c1">파란 공</b> — /dep 요청</span>
  <span class="sw cell quiet"></span><span><b>칸</b> — 워커 스레드</span>
  <span class="sw wait"></span><span><b class="wait">대기열</b></span>
</div>
<div class="legend row"> <span><i class="sw line c1"></i>3초</span> … </div>
```

`.sw` 모양: 기본(꽉 찬 공) · `.cell`(빈 칸) · `.box`(꽉 찬 칸) · `.ring`(빈 공) ·
`.line`(선). 색은 색 이름 클래스로 정해요. `.legend.row`는 한 줄로 늘어놓아요.

## 6. 예측과 공개

```html
<div class="choices" id="predict">
  <button data-v="ok">괜찮다 — /local은 외부 API를 안 부르니까</button>
  <button data-v="fail">대부분 실패한다</button>
</div>
<p class="readout" id="predictNote">골라 두면 뒤에서 맞춰 볼 수 있어요.</p>
…
<div class="reveal" id="reveal">
  <div class="kicker">실제로 돌려 본 결과
    <span class="tag real">실측</span></div>
  <div class="big"><span class="bad">80번 중 70번</span> 실패</div>
  <p data-verdict></p>
</div>
```

```js
const q = Kit.predict('#predict', {
  answer: 'fail',                 // 정답 data-v
  note: '#predictNote',           // 고른 뒤 안내 문장을 바꿀 곳
  picked: '좋아요. 장면 2에서 확인해요.',
});
slow.onEnd = () => q.reveal('#reveal', '설명 <b>HTML</b>');
```

- `q.reveal(카드, html)`은 `[data-verdict]`에 “예측한 “대부분 실패한다”가
  맞았어요.” 같은 비교 문장 + `html`을 넣고 카드를 보여 줘요.
  안 골랐으면 비교 문장 없이 `html`만 나와요.
- 버튼 글자의 ` — ` 앞부분이 예측 이름이에요. 바꾸려면 `data-label`.
- 문장을 바꾸려면 `right` · `wrong`(문자열 또는 `(q) => 문자열`).
- 그냥 보여 주기만: `Kit.reveal('#reveal')`. `q.value` · `q.label`로 고른 것을 읽어요.
- `.big`은 큰 숫자 **하나**. 긴 영어 낱말(`LazyInitializationException`,
  `ProductRepository$$SpringCGLIB$$0`)은 `.big.word` — 좁은 화면에서
  글자가 줄고 어디서든 줄을 바꿔요.

## 7. 출처 태그

모든 숫자 · 그림 옆에 붙여요. **실측만 진하게 꽉 찬 칸**이고, 나머지는 테두리
모양으로 구분해요.

| 클래스 | 글자 | 모양 | 뜻 |
| --- | --- | --- | --- |
| `.tag.real` | 실측 | 진한 바탕 | 이 노트 실험에서 직접 잰 값 |
| `.tag.calc` | 계산 | 실선 | 식으로 낸 값 |
| `.tag.model` | 모형 | 파선 | 페이지 안 시뮬레이션 |
| `.tag.fig` | 그림 | 점선 · 흐림 | 개념 설명용, 값 없음 |
| `.tag.est` | 추정 | 옅은 바탕 · 테두리 없음 | concept.md가 “추정”이라 적은 결론 |
| `.tag.lit` | 문헌 | 왼쪽 굵은 막대 | 논문 · 문서 · 남이 잰 값 |

```html
<span class="tag real">실측 · 3회 중앙값</span>
<span class="tag est" data-conf="중간">추정</span>   <!-- 추정 · 확신도 중간 -->
<a class="tag lit" href="https://…">문헌</a>         <!-- 링크면 ↗ 가 붙음 -->
```

## 8. 끌 수 있는 숫자

```html
<p>초당 <span class="knob" id="kL" data-min="5" data-max="100" data-step="5"
  data-label="초당 요청">40</span>건</p>
<p>행 수 <span class="knob" id="kR" data-values="70,500,1700">500</span></p>
```

```js
const kL = Kit.knob('#kL', { onChange: (v) => redraw() });
const kR = Kit.knob('#kR', { format: (v) => Kit.num(v) + '행' });
kL.value;  kL.set(60);  kR.index;  kR.setIndex(2);
```

| 옵션 | 뜻 |
| --- | --- |
| `min` `max` `step` | 범위 (`data-*`로도 됨) |
| `values` | 이 값들만 고르기 — 잰 값만 보여 줄 때 (`data-values="70,500,1700"`) |
| `value` | 처음 값 (없으면 글자 그대로) |
| `digits` · `format(v)` | 소수 자리 · 보이는 글자 |
| `onChange(v, api)` | 바뀔 때마다 |
| `label` | 화면 읽기 프로그램용 이름 (`data-label`) |
| `hint: false` | 페이지 첫 knob에 붙는 “◂ 끌기 ▸” 안내 끄기 |

좌우로 끌거나, 포커스 뒤 ←→↑↓ · PageUp/Down(10칸) · Home/End로 바꿔요.
누르는 영역은 글자보다 위아래로 8px씩 넓어요.

## 9. 재생 화면 (Kit.Stage)

시간에 따라 움직이는 캔버스 그림이에요. 재생 · 배속 · 처음으로 · 끝 알림 ·
선명한 화면(HiDPI) · 폭 변화 · 다크 모드를 재생 화면이 맡아요.
페이지는 **모형 다섯 가지**만 채우면 돼요.

```js
const st = new Kit.Stage('#calm', {
  dt: 0.005,           // 한 걸음의 모형 시간(초)
  rate: 1,             // 실제 1초에 흐르는 모형 시간
  autoplay: true,      // 화면에 보이면 한 번 재생 (장의 첫 장면만)
  init() { this.sim = new Sim(); },          // 처음 상태
  step(dt) { this.sim.step(dt); },           // dt초 진행
  done() { return this.sim.t >= 13; },       // 끝났나
  height(W) { return 220; },                 // 폭 W일 때 높이
  draw(g, W, H) {                            // g = 2D 컨텍스트
    g.fillStyle = Kit.C.c1; g.fillRect(0, 0, 40, 40);
    this.say(`${this.t.toFixed(1)}초`);      // #calm-r 에 적기
  },
  onEnd(st) { /* 끝나면 */ },
});
```

상속으로 써도 돼요(example.html의 `Cascade`). 상속할 때 `init()`은 부모
생성자 안에서 불리니, 필요한 값은 **옵션으로 넘기고 `this.opts`에서** 읽어요.

| 멤버 | 뜻 |
| --- | --- |
| `play()` · `reset()` · `finish()` | 처음부터 재생 · 처음 상태로 · 끝까지 바로 |
| `toggleSpeed()` | 1배 ↔ 2배 |
| `t` · `playing` · `speed` | 흐른 모형 시간 · 재생 중인가 · 배속 |
| `say(text)` | `#<캔버스id>-r` (또는 `readout` 옵션) 줄에 글 쓰기 |
| `onStart` · `onEnd` | 시작 · 끝 콜백. 끝나면 캔버스에 `kit:end` 이벤트도 |
| `Kit.stages[id]` | 만든 재생 화면 찾기 |

움직임 줄이기(`prefers-reduced-motion`)면 `play()`가 애니메이션 없이 마지막
상태를 바로 그려요.

**움직이지 않는 캔버스**는 `Kit.canvas`로 충분해요.
`Kit.canvas`는 **만드는 즉시 한 번 그려요.** 그래서 그리기 함수가 읽는 `const` 변수는 `Kit.canvas(...)` 호출보다 위에 선언해야 해요(아래에 두면 초기화 전 접근 오류가 나요).

```js
const view = Kit.canvas('#little', (g, W, H) => { … }, { height: (W) => 120 });
view.redraw();   // 값이 바뀌면
```

## 10. 단계 넘기기 (Kit.Stepper)

크래시 지점 · 두 트랜잭션의 시간표처럼 **여러 단계로 나뉜 장면**에 써요.
⏮ 처음 · ◀ 이전 · n / N · 다음 ▶ · ▶ 재생(멈춤) 버튼을 만들어 줘요.

```html
<figure id="tx">
  <canvas id="txCv"></canvas>
</figure>
```

```js
const sp = new Kit.Stepper('#tx', {
  steps: ['A가 읽어요', 'B가 고쳐요', 'A가 다시 읽어요'],  // 또는 개수(3)
  onStep(i) { txView.redraw(); },   // i = 0부터
  list: true,       // 단계 목록(지난 것 · 지금)을 아래에 펼쳐 보이기
  auto: 1500,       // 재생 간격 ms. false면 재생 버튼 없음
});
sp.i;  sp.next();  sp.prev();  sp.go(2);  sp.reset();
document.querySelector('#tx').addEventListener('kit:step', (e) => e.detail.i);
```

- `list`가 없으면 지금 단계 글을 버튼 옆 한 줄로 보여 줘요.
  `list: '#어딘가'`면 목록을 그곳에 넣어요. `controls: '#어딘가'`면 버튼 줄을 그곳에.
- 장면 안 아무 곳에 포커스가 있으면 ← → (Home · End)로 넘겨요.
- 움직임 줄이기면 “재생”이 마지막 단계로 바로 가요.

## 11. 캔버스 그림 부품 — 칸 · 대기열 · 시간 줄

기준 시안의 **칸(워커 스레드) + 대기열 공** 모양과 **시간 줄(간트)**을
캔버스에 그려 줘요. 색은 `'c1'` 같은 토큰 이름이나 `Kit.C.c1` 둘 다 돼요.

```js
const r = Kit.slots(g, {
  x: 0, y: 0, w: W, n: 20,                    // 칸 20개
  label: '워커 칸  12 / 20',
  cells: [
    { color: 'c1', progress: 0.4 },           // 아래부터 40% 참
    { color: 'c2' },                          // 꽉 참
    { color: 'c1', hollow: true },            // 점선 = 잠든 · 파킹
    { color: 'c1', locked: true },            // 빗금 = 자리를 쥔 채 기다림(락 · I/O · 핀)
  ],
  queue: ['c1', 'c2', { color: 'c1', hollow: true }, { gone: true }],
});
r.h;   // 쓴 높이. 높이만 미리 재려면 Kit.slots(null, 같은옵션).h
```

- 칸이 많으면(100개 이상) 폭에 맞춰 칸이 저절로 작아져요(최소 7px). `cell`로 고정.
- `queue` 공: 문자열(색) 또는 `{ color, hollow, gone }`. 넘치면 “+N”. 이름은 `queueLabel`.
- 공 하나만: `Kit.ball(g, x, y, r, 색, hollow)`.
- 실패 표시 ×: `Kit.cross(g, x, y, r, 색)`(색 기본 bad). 대기열 공을 `{ x: true }`로 주면 공 대신 ×예요(이미 포기한 요청이 줄에 남은 것).
- 모양마다 뜻이 하나예요(SPEC 7-1절 기호 사전): 빗금 = 자리를 쥔 채 기다림, 점선 · 빈 공 = 아무것도 차지하지 않음, × = 실패. 범례 견본은 `.sw.cell`(칸) · `.sw.ring`(빈 공) · `.sw.hatch`(빗금)예요.

```js
const L = Kit.lanes(g, {
  x: 0, y: 0, w: W, tMax: 10, unit: '초', now: 3.5,   // now = 세로 “지금” 선
  rows: [
    { label: 'A',
      segs: [[0, 2, 'c1', 'SELECT'], [2, 6, 'wait', '락 대기', 'hatch']],
      marks: [[6, 'ok']] },                            // 마름모 = 한순간 사건
    { label: 'B', segs: [[1, 4, 'c2', 'UPDATE'], [4, 9, 'c2', '', 'ghost']] },
  ],
});
L.h;  L.X(5);   // 높이 · 시간 → x 좌표
```

구간 모양: 기본(꽉 참) · `'hatch'`(빗금, 기다림) · `'ghost'`(옅음, 지난 것 · 예정).

더 넣을 수 있는 것:

```js
Kit.lanes(g, {
  w: W, tMax: 10, unit: '초',
  bands: [[2, 7, 'bad', '외부 서버 멈춤']],     // 옅은 배경 띠 + 축 아래 이름
  values: [[0, '100'], [3, '90'], [6, '80']],  // 맨 위 값 칸 줄 (DB 행 값)
  valuesLabel: 'DB 값',
  rows: [{ label: 'A', sub: 'REPEATABLE READ', segs: [[0, 4, 'c1']] }],
});
```

`sub`가 있는 줄은 이름 아래 작은 글자가 붙고 줄 높이가 34px로 늘어요.
`labelW`(이름 칸 폭) · `rowH`(줄 높이)로 고칠 수 있어요.
폭이 300px 미만(작은 그림 묶음의 한 칸 등)이면 **저절로 줄임 모드**가 돼요: 부제를 숨기고, 이름 칸을 44px로 줄이고, 눈금을 3개만 그리고, 값 줄 이름은 "값"이 돼요. `compact: false`로 끌 수 있어요.

## 12. 차트 — 가로 막대 · 선 그래프

**가로 막대** — HTML이라 글자가 선명하고, 좁은 화면에서 이름이 위로 올라가요.

```js
Kit.bars('#bars', [
  { label: '타임아웃 없음', value: 5002, color: 'bad', text: '5002ms' },
  { label: '벌크헤드 5', sub: '자리 5개', value: 3.41, color: 'ok', hl: true },
  { label: '가상 스레드', value: 175, ghost: 300 },   // ghost = 옅은 최대치
], { log: true, min: 1, max: 10000 });                // 로그 눈금
```

행에 더 넣을 수 있는 것:

| 키 | 모양 | 쓰임 |
| --- | --- | --- |
| `ghost` | 옅은 막대 | 최대치 · 이전 값 |
| `lo` · `hi` | 최소–최대 수염 | 3회 범위 |
| `parts: [{ value, color }]` | 쌓은 막대(2단 이상) | user + sys 시간 |
| `fail: true` | × 표시 · 값 칸에 “실패” | 실패 · OOM으로 시간이 없음 (`text`로 글자 바꾸기) |
| `hl: true` | 굵은 글자 | 강조할 행 |

```js
Kit.bars('#gc', [
  { label: 'V0', parts: [{ value: 41, color: 'c1' }, { value: 6, color: 'c2' }],
    lo: 44, hi: 52, text: '47초' },
  { label: 'V2 · 힙 256MB', fail: true, text: 'OOM' },
], { ref: { value: 30, label: '목표 30초' } });   // ref = 세로 기준선
```

옵션: `max` · `min` · `log` · `format(v)` · `ref: { value, label }`.
돌려받은 객체의 `update(rows)`로 바꿔요.

**선 그래프** — SVG. 선 끝에 이름을 바로 붙여요(좁으면 아래 범례로).

```js
Kit.line('#chart', [
  { name: 'W = 3초', color: 'c1', points: [[5, 15], [100, 300]] },
  { name: '칸 20개', color: 'quiet', dash: true, points: [[5, 20], [100, 20]] },
], { height: 230, xLabel: '초당 요청', yLabel: '칸', ylog: false });
```

옵션: `height` `xLabel` `yLabel` `xlog` `ylog` `xMin` `xMax` `yMin` `yMax`
`xTicks` `yTicks` `fmtX` `fmtY` `dots`(false면 점 없음) `label`(화면 읽기용).

상태 그림(상태 기계 · 기다림 그래프)은 페이지에서 SVG로 직접 그리고,
색은 `f-…` · `s-…` 클래스로 칠해요.

## 13. 나란히 보기 · 슬라이더 · 펼침 · 표 · 정리

```html
<!-- 기본 3칸. cols-2 · cols-4 로 바꿀 수 있어요 -->
<div class="wide"><div class="multiples cols-4">
  <figure><h3>① 타임아웃</h3><p class="sub">짧은 설명</p> …
    <div class="result"><div><strong>0 / 80</strong>실패</div></div>
    <p class="cost"><b>대가</b> — …</p></figure>
</div></div>
```

칸 수: 3칸은 860px 아래에서 1칸. 2칸 · 4칸은 860px 아래에서 2칸, 560px 아래에서 1칸.

```html
<!-- 이름 | 슬라이더 | 값. 좁으면 슬라이더가 아래 줄로 내려가요 -->
<div class="controls">
  <label for="xL">초당 요청</label>
  <input id="xL" type="range" min="5" max="80" step="5" value="40">
  <output id="xLo" for="xL"></output>
</div>

<details><summary>실측 원본 표</summary>
  <table> … <td class="r">숫자는 오른쪽</td> … </table>
</details>

<ul class="take"><li><b>한 줄 결론.</b> 덧붙임.</li></ul>
<div class="links"><a class="chip" href="concept.md">노트 본문</a></div>
```

`main` 안의 `table`은 Kit이 `.table-wrap`으로 감싸서 좁은 화면에서 가로로 밀려요.

## 14. 날것의 글 — 예외 · 로그 · 실행 계획

```html
<pre class="err">org.hibernate.LazyInitializationException: …</pre>
<pre class="warn">HHH000104: firstResult/maxResults specified …</pre>
<pre>-> Index lookup on o  (rows=1 <mark>loops=1700</mark>)</pre>
```

`<mark>`는 형광펜 + 밑줄.

`pre`가 줄을 바꾸는지는 내용에 따라 달라요.

| 블록 | 375px에서 |
| --- | --- |
| `pre.err` · `pre.warn` · `pre.wrap` | 띄어쓰기에서 줄을 바꿔요(긴 낱말만 안에서 끊음) |
| 들여쓰기 없는 `pre` (로그 · 안내 글) | kit.js가 `.flow`를 붙여 위와 같이 바꿔요 |
| 들여쓰기 있는 `pre` (코드) | 줄을 지키고 옆으로 밀어요. 늘 밀게 하려면 `pre.nowrap` |

코드 줄은 40자 안팎으로 써야 폰에서 덜 밀려요(SPEC 8-2절).

**여러 줄 로그** — 줄마다 왼쪽 색 막대(`data-k`), 강조 줄 `.hl`.

```html
<ol class="log" id="boot">
  <li data-k="quiet">Starting DemoApplication</li>
  <li data-k="c1">Creating bean 'orderService'</li>
  <li data-k="bad" class="hl">APPLICATION FAILED TO START</li>
</ol>
```

```js
const log = Kit.log('#boot');
new Kit.Stepper('#bootFig', {
  steps: log.n,
  onStep: (i) => log.show(i + 1, i),
});
```

`show(n, hl)`: 앞에서 n줄만 보이고(자리는 그대로) `hl`번째 줄을 강조해요.
`data-k`: `c1 c2 ok bad wait quiet`. 움직임 줄이기면 줄은 전부 보이고 강조만 움직여요.

## 15. 정거장 줄 · 빈 칩

**정거장 줄** — 부팅 순서 · 빈 생명주기 · 요청 파이프라인. 넓으면 가로, 600px
아래면 세로예요.

```html
<ol class="rail">
  <li class="done">필터</li>
  <li class="done">DispatcherServlet</li>
  <li class="rail-cut"><span>웹 서버 경계</span></li>
  <li class="on">컨트롤러</li>
  <li class="quiet">뷰</li>
</ol>
```

상태: `.done`(지남) · `.on`(지금) · `.bad`(실패) · `.quiet`(건너뜀). 상태를 바꿀 땐
클래스만 바꾸면 돼요(`Kit.Stepper`의 `onStep`에서).

**빈 칩** — 스프링 빈 하나. (`.chip`은 목차 칩이라 이름을 달리했어요.)

```html
<span class="bean">orderService</span>            <!-- 완성된 빈 (c1) -->
<span class="bean c2">paymentClient</span>       <!-- 두 번째 대상 -->
<span class="bean hollow">orderService</span>    <!-- 껍데기 · 설계도 -->
<span class="bean proxied">orderService</span>   <!-- 바깥 점선 = 프록시 -->
```

## 16. 유리 효과

**떠 있는 요소에만** 써요: 상단 막대(저절로), 공개 카드(`.reveal`, 저절로),
그 밖에 떠 있는 상자에는 `.glass`. 본문 글 상자에는 쓰지 않아요.

```html
<div class="glass" style="position: sticky; top: 64px">떠 있는 안내</div>
```

| 브라우저 | 보이는 모습 |
| --- | --- |
| 크롬 · 엣지 (데스크톱 · 안드로이드) | 반투명 + 흐림 + **굴절**(SVG 필터) |
| 사파리 · 파이어폭스 | 반투명 + 흐림 (굴절 없음) |
| 흐림을 지원하지 않음 | 단색 카드 |
| “투명도 줄이기” 설정 | 단색 카드 |

- 굴절은 SVG `feDisplacementMap`을 `backdrop-filter: url(#kit-lg)`로 쓰는 방식이에요.
  사파리 · 파이어폭스는 이 문법을 받아들이지만 그리지 않아서(`@supports`로 구분 불가)
  Kit이 브라우저 이름으로 확인한 뒤 `html.lg` 클래스를 붙여요.
- 무게는 CSS 30줄 + JS 15줄 정도예요. 외부 라이브러리는 쓰지 않았어요(이유는 킷 팀 보고).
- 공개 카드 뒤에는 accent · c2 빛이 옅게 번져서 유리가 비춰 보여요.

## 17. 작은 도우미 함수

| 함수 | 하는 일 | 예 |
| --- | --- | --- |
| `Kit.$(sel)` · `Kit.$$(sel)` | `querySelector` · 배열로 | `Kit.$$('.knob')` |
| `Kit.num(n, d)` | 천 단위 쉼표 · 소수 d자리 | `Kit.num(12345.6, 1)` → `12,345.6` |
| `Kit.dur(ms)` | ms를 사람 말로 | `Kit.dur(300)` → `300ms`, `Kit.dur(3000)` → `3초` |
| `Kit.josa(낱말, 받침O, 받침X)` | 조사 고르기 | `Kit.josa('스레드', '이에요', '예요')` → `예요` |
| `Kit.alpha(색, a)` | 투명도 | `Kit.alpha(Kit.C.c1, .25)` |
| `Kit.font(px, 굵기)` | 캔버스 글꼴 문자열 | `g.font = Kit.font(13, 600)` |
| `Kit.text(g, 글, x, y, 최대폭, px, 굵기)` | 캔버스 글자를 폭에 맞춰 그리기(10px까지 줄이고 넘치면 …) — **캔버스 글자는 모두 이걸로** | `Kit.text(g, '대기열 12', 0, y, W)` |
| `Kit.reduced()` | 움직임 줄이기 설정인가 | |
| `Kit.whenVisible(el, fn)` | 화면에 60% 보이면 한 번 | |
| `Kit.ticks(min, max, n)` | 보기 좋은 눈금 | `Kit.ticks(0, 97)` → `[0, 20, 40, 60, 80]` |
| `Kit.clamp(v, a, b)` | 범위 안으로 | |

## 18. 점검표

- 색 값 직접 쓰지 않기: `grep -nE '#[0-9a-fA-F]{3,6}\b|rgb\(' visual.html`이 비어야 해요.
- 스크립트 문법: 페이지 `<script>`를 파일로 빼서 `node --check`.
- 브라우저에서 콘솔 에러 0, 라이트 · 다크 · 375px 폭 확인.
- 소스 검사: `python3 docs/visual-kit/layoutlint.py docs/notes/<주제>/visual.html` 0건. 경고는 실패가 아니에요: `WARN-SVG-VIEWBOX`(viewBox 폭 400 초과) · `WARN-MIXED-INLINE`(범례 한 칸에 요소가 여럿 — 줄바꿈이 어긋나는지 스크린숏으로 봐요).
- 그려 보는 검사: `node docs/visual-kit/rendercheck.mjs docs/notes/<주제>/visual.html --dark` [오류] 0건. 폰 폭 375px로 실제로 그려서 가로 넘침 · 12px 미만 글자 · 화면에서 11px 미만인 SVG 글자 · 32px 미만 누르는 영역 · 대비 · 본문 열 가장자리 · 콘솔 오류 · 네트워크 요청을 재요. `--all`은 모든 노트, `--shots <폴더>`는 폰 화면 조각 PNG를 남겨요. Node 22 이상과 설치된 Chrome만 있으면 돼요(SPEC 8-2절). [참고]에는 기호 사전(SPEC 7-1절)과 어긋날 수 있는 곳도 나와요: ✗ · ✕ 글자, 속이 찬 점선 모양.
- SVG는 viewBox 폭 340 이하로 그려요. 폰 본문 열(343px)에 1:1로 들어가요.
- 킷에 필요한 부품이 없으면 페이지에서 따로 만들지 말고 킷 PR을 먼저 올려요(SPEC 11절).

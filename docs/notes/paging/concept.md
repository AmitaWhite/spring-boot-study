# 페이지를 넘길수록 느려질 때 — OFFSET · keyset · 중복과 누락 · COUNT

> **실무 노트** — [MySQL 쿼리 튜닝 노트](../mysql-query-tuning/concept.md)의 실행 계획 · 커버링 인덱스가 목록 API에서 **사고로 터지는 장면**을 판다. 바탕은 [labs/01 4절](../mysql-query-tuning/labs/01-explain.md#4-일한-양을-세는-법--handler-카운터)(Handler 카운터로 읽은 행 세기)과 [labs/02 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다)(커버링 인덱스)이다. 1년 차 추천 경로에는 없다. 목록 · 게시판 · 검색 결과 API를 만들거나 리뷰할 때, 또는 "뒤 페이지가 느리다", "같은 글이 두 번 보인다"는 말을 들었을 때 본다.

게시판 목록 API를 `LIMIT 20 OFFSET ?`로 만들었다. 1페이지는 2ms다. 3만 페이지째도 2ms일까?
`OFFSET`을 버리고 "앞 페이지 마지막 글보다 오래된 것"을 묻도록 바꿨다. 조건은 `WHERE board_id = ? AND (created_at, id) < (?, ?)`처럼 짧게도, OR로 풀어서 길게도 쓸 수 있다. 뒤 페이지에서 둘 다 빨라질까?
작성 시각순 목록에서 게시판 하나를 고르면 멀쩡하다. 같은 화면에서 게시판 둘을 고르면 앞 페이지에서 본 글이 다음 페이지에 또 나온다. 그사이에 새 글은 없었다. 왜일까?
Spring Data JPA의 `Page<T>`를 돌려주는 메서드를 하나 불렀다. DB에는 쿼리가 몇 개 갈까? 그중 무엇이 가장 비쌀까?

모두 **페이지 하나를 만들려고 DB가 실제로 몇 행을 거치는가**의 문제다. 쿼리 문장만 봐서는 답이 안 나온다. 이 노트는 MySQL 서버 쪽에서 센다. 쿼리 한 번이 거친 행은 세션 상태 변수 `Handler_read_*`의 차이로, 실행 계획은 `EXPLAIN` · `EXPLAIN ANALYZE`로, Spring Data가 보낸 SQL은 general log(서버가 받은 문장을 그대로 남기는 로그, [MySQL 8.0 The General Query Log](https://dev.mysql.com/doc/refman/8.0/en/query-log.html))로 본다.

예제는 처음부터 끝까지 게시판 글 테이블 `posts` 하나다(게시판 다섯, 100만 행, [2절 실험 데이터](#2-실험-데이터--게시판-다섯-100만-행)). 3 ~ 7절은 이 테이블에 SQL을 직접 보내고, 8절 뒷부분만 같은 테이블을 Spring Data JPA 엔티티 `Post`로 읽는다.

실무와의 거리: 다섯 장면 모두 목록 API에서 바로 만난다. 가져갈 것은 넷이다. 뒤 페이지가 느린 이유를 읽은 행 수로 말하는 법(3절). 고치는 두 방법의 효과와 한계(4 · 5절). 정렬 키에 무엇을 더해야 페이지가 겹치지 않는지(6 · 7절). `Page`와 `Slice` 중 무엇을 고르나(8절).

나눠 읽는 예: **1일차** 1 ~ 5절, **2일차** 6 ~ 10절. 명령 하나가 몇 초 ~ 3분 걸린다(6절 정렬 키 실험이 가장 길다).

명령은 레포 루트에서 [런북 "준비"](runbook.md#준비)의 `env JAVA_HOME=…` 꼴로 친다. 이 노트에서는 짧게 `./gradlew -q pageLab …`으로 적는다. 절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/page`](../../../src/page/java/com/example/demo/notes/page/README.md). 용어가 막히면 [용어집 데이터베이스](../basics/glossary.md#데이터베이스)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [MySQL 튜닝 labs/02 1 · 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다) **(가장 중요)** — 테이블은 PK 순서의 B+Tree이고, 보조 인덱스에는 PK가 들어 있다. 보조 인덱스만으로 답하면 테이블에 가지 않는다(커버링). 이 노트의 3 · 4절(`OFFSET` · 지연 조인)이 이 그림 위에 선다
> - [MySQL 튜닝 labs/01 4절](../mysql-query-tuning/labs/01-explain.md#4-일한-양을-세는-법--handler-카운터) — `FLUSH STATUS`와 `Handler_read_key` · `_next` · `_prev`. 이 노트의 "읽은 행" 칸이 모두 이것이다
> - [기초 05 5-5절 클러스터드 인덱스](../basics/05-database.md#5-5-클러스터드-인덱스-innodb) — 위 둘이 어려우면 여기부터

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · Docker(OrbStack) · MySQL 8.0.46(이미지 `mysql:8.0`, 데이터는 컨테이너 메모리, 버퍼 풀 512MB) · MySQL Connector/J 9.7.0 · Spring Boot 3.5.15 · Spring Data JPA 3.5.12 · JDK 21. 2026-12-25에 쟀다. `posts` 100만 행. 시간은 **예열 1회 뒤 3회**를 모두 적는다. 읽은 행은 실행마다 같았다. 앱과 MySQL이 같은 맥 안에 있어 왕복이 짧다. 실제 서버에서는 쿼리마다 네트워크 시간이 더해진다. 테이블 전체(약 240MB)가 버퍼 풀에 들어가는 크기라, 시간은 디스크가 아니라 **거친 행 수**를 반영한다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [실험 데이터 — 게시판 다섯, 100만 행](#2-실험-데이터--게시판-다섯-100만-행)
3. [`OFFSET n` — 뒤 페이지에서 서버는 무엇을 하나](#3-offset-n--뒤-페이지에서-서버는-무엇을-하나)
4. [지연 조인 — 건너뛰기를 인덱스에서](#4-지연-조인--건너뛰기를-인덱스에서)
5. [keyset — 건너뛰지 않고 이어서 읽기](#5-keyset--건너뛰지-않고-이어서-읽기)
6. [정렬 키가 유일하지 않으면](#6-정렬-키가-유일하지-않으면)
7. [넘기는 사이에 글이 들어오면](#7-넘기는-사이에-글이-들어오면)
8. [전체 건수 — COUNT · `Page` · `Slice`](#8-전체-건수--count--page--slice)
9. [할 수 있다 · PR에서 물어볼 것](#9-할-수-있다--pr에서-물어볼-것)
10. [핵심 정리 · 지금은 건너뛰어도 되는 것](#10-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 숫자 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [10절 핵심 정리](#10-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다. 고르는 문제의 보기는 ① ② ③으로, 예측 하나에 질문이 여럿이면 (가) (나) (다)로 적었다.

1. `ORDER BY id LIMIT 20 OFFSET 990000`에서 서버가 거치는 행은? ① 20(PK 인덱스로 바로 간다) ② 약 99만 ③ 100만 전부(풀 스캔) (3절)
2. 같은 `OFFSET`이라도 PK 순서와 보조 인덱스 순서 중 어느 쪽이 더 느릴까? 왜? (3절)
3. 지연 조인(안쪽 쿼리로 `id`만 골라 건너뛰고, 바깥에서 남은 20개만 행 전체를 읽는 꼴)으로 바꾸면 `OFFSET 590000`이 몇 배 빨라질까? ① 거의 그대로 ② 약 5배 ③ 첫 페이지처럼 2ms 근처 (4절)
4. `(board_id, created_at)` 인덱스에서 `WHERE board_id = ? AND (created_at, id) < (?, ?)`(행 생성자)와 `WHERE board_id = ? AND (created_at < ? OR (created_at = ? AND id < ?))`(OR 꼴) 중 인덱스 범위 읽기로 쓰이는 것은? ① 둘 다 ② 행 생성자만 ③ OR 꼴만 (5절)
5. keyset(쪽 번호 대신 "앞 페이지 마지막 글보다 뒤의 20개"를 묻는 방식)으로 "37페이지로 바로 가기" 버튼을 만들 수 있을까? (5절)
6. 같은 `created_at`이 많은 열로만 정렬한 목록을 size 20으로 50페이지 넘긴다. `WHERE board_id IN (1)`이면 중복이 0개였다. 같은 코드에 `IN (1, 2)`를 넘기면 중복은? ① 0 ② 1 ~ 10개 ③ 20개 넘게 (6절)
7. 같은 쿼리 · 같은 페이지를 두 번 요청하면 두 번 다 같은 순서일까? (6절)
8. 1페이지를 본 뒤 새 글 3개가 들어오고 2페이지를 요청하면, `OFFSET` 방식에서 무엇이 보일까? keyset이면? (7절)
9. 60만 행 게시판에서 `COUNT(*)`는 목록 1페이지보다 몇 배 느릴까? ① 비슷 ② 약 5배 ③ 50배 넘게 (8절)
10. `Page<T>`를 돌려주는 메서드 한 번에 SELECT는 몇 개? `Slice<T>`면? `Slice`로 바꾸면 무한 스크롤의 중복(8번 질문)도 사라질까? (8절)

---

## 2. 실험 데이터 — 게시판 다섯, 100만 행

`posts` 한 테이블이다. 행은 산술식으로 만들어 언제 만들어도 같다(`DataLab.java`).

```sql
-- sc/DataLab.java · build() · 일부
CREATE TABLE posts (
  id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  board_id   INT          NOT NULL,
  author_id  INT          NOT NULL,
  title      VARCHAR(100) NOT NULL,
  content    VARCHAR(500) NOT NULL,   -- 150자
  created_at DATETIME(6)  NOT NULL,
  KEY idx_board_created (board_id, created_at)
);
```

- `id`는 1 ~ 1,000,000이다. 넣은 순서 = id 순서 = 시간 순서다.
- `board_id`는 1 ~ 5다. 게시판 1이 60만, 2가 30만, 3이 9만, 4가 9천, 5가 1천 행이다.
- `created_at`은 1초에 10행씩 같은 값이다. 마이크로초는 0이다. 일괄 이관이나 배치로 들어온 글이 같은 초를 갖는 경우를 흉내 냈다. 게시판 1만 보면 같은 초에 5 ~ 8행이다.

```bash
# PageLab.java → sc/DataLab.java · run()
./gradlew -q pageLab -Pscenario=data
```

```text
만드는 데 걸린 시간: 8602 ms (CREATE + INSERT … SELECT 10번, 1회)
행 수: 1000000
크기(통계 기준, MB): 테이블(클러스터드 인덱스) 212 · 보조 인덱스 27
created_at: 2026-01-01 00:00:00 ~ 2026-01-02 03:46:39, 서로 다른 값 100000개
같은 created_at 을 가진 행 수(board_id=1): 5 ~ 8, 평균 6.0
```

다른 시나리오는 데이터가 없으면 먼저 이것을 만든다. 따로 칠 필요는 없다.

---

## 3. `OFFSET n` — 뒤 페이지에서 서버는 무엇을 하나

목록 쿼리 두 개를 `n`만 바꿔 가며 잰다.

```sql
-- sc/OffsetLab.java · byId() · byBoard()
-- (1) PK 순서: 클러스터드 인덱스를 앞에서부터
SELECT * FROM posts ORDER BY id LIMIT 20 OFFSET n;
-- (2) 보조 인덱스 순서: 게시판 1의 최신 글부터
SELECT * FROM posts WHERE board_id = 1
 ORDER BY created_at DESC LIMIT 20 OFFSET n;
```

"읽은 행" 칸은 쿼리 하나 앞에서 `FLUSH STATUS`로 내 세션 카운터를 0으로 만들고([MySQL 8.0 FLUSH Statement](https://dev.mysql.com/doc/refman/8.0/en/flush.html#flush-status)), 쿼리 뒤에 `SHOW SESSION STATUS LIKE 'Handler_read%'`로 읽은 값이다. 세션 값이라 다른 연결이 섞이지 않는다. `key`는 인덱스에서 첫 위치를 찾은 횟수, `next` · `prev`는 인덱스를 따라 다음 · 이전 항목으로 간 횟수다([MySQL 8.0 Server Status Variables](https://dev.mysql.com/doc/refman/8.0/en/server-status-variables.html#statvar_Handler_read_key)). `first`는 인덱스 맨 앞에서 시작했다는 표시다.

거친 행은 `key` + `next`(또는 `prev`)로 센다. 첫 행은 `key`가 읽으니 20행이면 `key=1 next=19`다. `first`는 그 첫 행을 `key`와 함께 센 것이라 더하지 않는다(`ORDER BY id LIMIT 1`이면 `first=1 key=1 next=0`, 런북 "내 DB에서 직접 세기"). 범위 끝까지 읽는 쿼리([8절 전체 건수](#8-전체-건수--count--page--slice)의 COUNT)는 끝을 확인하는 `next`가 1번 더 붙는다.

**실험 준비** — 테이블은 2절의 `posts` 100만 행 그대로이고, 이 실험은 읽기만 한다. (1)은 `n` = 0 · 1만 · 10만 · 50만 · 99만, (2)는 게시판 1이 60만 행이라 `n` = 0 · 1만 · 10만 · 30만 · 50만 · 59만에서 돌린다. `n`마다 예열 1회 뒤 3회 시간을 재고, 그다음 한 번 더 돌려 읽은 행을 센다. 끝으로 `n`마다 `EXPLAIN`, `n = 100000`에서 `EXPLAIN ANALYZE`를 찍는다.

**출력 읽는 법** — 실제 출력은 맨 위에 실행 환경 두 줄(`# pageLab offset · 날짜`, `# MySQL 8.0.46 · … · 반복 3회(예열 1회 뒤)`)이 먼저 찍힌다. 아래 답에서는 이 두 줄을 뺐다. `##`로 시작하는 줄이 쿼리 제목이고, 그 아래 한 줄이 `n` 하나다. 첫 칸은 `OFFSET` 값 `n`, 둘째 칸은 예열 뒤 3회의 시간(ms)을 잰 순서대로, 셋째 칸은 따로 한 번 돌려 센 `Handler_read_*` 가운데 0이 아닌 것이다. 원본에는 표마다 `n`별 계획 줄이 더 있는데, 아래에서는 문장 한 줄로 줄였다(전체는 [런북의 OFFSET n 절](runbook.md#-offset-n--offset)). 다른 실험의 출력도 같은 모양이다. 환경 두 줄, `##` 제목, 한 줄에 경우 하나.

> **예측.** 두 가지를 적는다. (가) (1)에서 `n = 990000`일 때 `Handler_read_next`는 20 근처일까, 99만 근처일까? (나) 같은 `n`에서 (2)는 (1)보다 빠를까, 느릴까? 몇 배쯤일까?

```bash
# PageLab.java → sc/OffsetLab.java · run()
./gradlew -q pageLab -Pscenario=offset
```

<details>
<summary>답 펼치기</summary>

```text
## (1) SELECT * FROM posts ORDER BY id LIMIT 20 OFFSET n
n       ms (예열 뒤 3회)        읽은 행(Handler_read_*)
0       2.8 / 2.3 / 2.1         first=1 key=1 next=19
10000   5.2 / 5.1 / 5.0         first=1 key=1 next=10019
100000  36.3 / 35.3 / 35.6      first=1 key=1 next=100019
500000  168 / 189 / 169         first=1 key=1 next=500019
990000  328 / 330 / 336         first=1 key=1 next=990019

## (2) … WHERE board_id = 1 ORDER BY created_at DESC LIMIT 20 OFFSET n
n       ms (예열 뒤 3회)        읽은 행(Handler_read_*)
0       1.3 / 1.9 / 1.5         key=1 prev=19
10000   14.5 / 14.5 / 14.1      key=1 prev=10019
100000  133 / 130 / 131         key=1 prev=100019
300000  440 / 428 / 433         key=1 prev=300019
500000  775 / 801 / 776         key=1 prev=500019
590000  976 / 957 / 956         key=1 prev=590019
```

계획은 모든 `n`에서 같았다. (1)은 `index | PRIMARY`, (2)는 `ref | idx_board_created | Backward index scan`이다. `EXPLAIN ANALYZE`(n = 100000)도 같은 것을 말한다.

```text
-> Limit/Offset: 20/100000 row(s)  (rows=20 loops=1)
    -> Index lookup on posts using idx_board_created (board_id=1)
       (reverse)  (rows=100020 loops=1)
```

| n       | (1) PK 순서     | (2) 보조 인덱스 순서 | 읽은 행 |
| ------- | --------------- | -------------------- | ------- |
| 0       | 2.1 ~ 2.8ms     | 1.3 ~ 1.9ms          | 20      |
| 100,000 | 35 ~ 36ms       | 130 ~ 133ms          | 100,020 |
| 590,000 | -               | **956 ~ 976ms**      | 590,020 |
| 990,000 | **328 ~ 336ms** | -                    | 990,020 |

- 서버는 `n`개를 **읽고 버린다.** 읽은 행이 정확히 `n + 20`이다. `OFFSET`은 "n번째로 바로 가기"가 아니라 "앞에서부터 세며 n개 지나가기"다. 시간도 `n`에 거의 비례해 늘었다.
- 같은 10만 행을 버려도 (2)가 (1)보다 3.6 ~ 3.8배 느렸다(130 ~ 133 ÷ 35 ~ 36ms). (1)은 테이블 자체(클러스터드 인덱스)를 순서대로 읽는다. (2)는 보조 인덱스 항목마다 PK로 **테이블에 한 번 더 가서** 행 전체를 꺼낸다. 버릴 행인데도 그렇다. 이 방문이 차이의 원인이라는 것은 방문만 없앤 [4절 지연 조인](#4-지연-조인--건너뛰기를-인덱스에서)에서 확인한다.
- (2)는 테이블에 10만 번 갔는데도 `key=1`이다. 보조 인덱스에서 테이블로 가는 일은 InnoDB 안에서 일어나 `Handler_read_*`에 **잡히지 않는다.** 카운터는 서버 층이 엔진에게 "다음 행"을 달라고 한 횟수다. 테이블 방문의 값은 시간으로 본다.

</details>

**왜 버릴 행까지 읽나.** `LIMIT` · `OFFSET`은 MySQL 서버 층(SQL 층)이 처리한다. 스토리지 엔진(InnoDB)은 인덱스 순서대로 행을 넘겨줄 뿐, "몇 번째인가"를 모른다. 그래서 서버는 엔진에게서 행을 하나씩 받아 세다가 `n`개가 지나야 내보내기 시작한다(`Limit/Offset` 노드 아래 `rows=100020`). B+Tree에는 "n번째 항목"으로 바로 가는 길이 없다(추론: InnoDB 인덱스 페이지에는 하위 트리의 행 수가 적혀 있지 않다).

실무 감각: 사용자가 마지막 페이지 버튼을 누르거나, 크롤러가 `?page=30000`을 부르면 이 1초가 난다. 그런 요청이 동시에 몇 개만 와도 DB CPU를 차지한다.

---

## 4. 지연 조인 — 건너뛰기를 인덱스에서

3절 `OFFSET` 실험에서 (2) 보조 인덱스 순서 쿼리의 비용 대부분은 **버릴 행의 테이블 방문**이었다. 그렇다면 건너뛰기는 PK만 담긴 보조 인덱스에서 하고, 행 전체는 남은 20개만 읽으면 된다. 이것이 **지연 조인**(deferred join)이다. 안쪽 쿼리가 `id`만 고르면 보조 인덱스만으로 답할 수 있다. 이렇게 인덱스만으로 답하는 것을 **커버링 인덱스**(covering index)라 한다. 보조 인덱스에는 PK(`id`)가 늘 들어 있기 때문이다([MySQL 8.0 Clustered and Secondary Indexes](https://dev.mysql.com/doc/refman/8.0/en/innodb-index-types.html), [labs/02 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다)).

```sql
-- sc/DeferredLab.java · board()
SELECT p.* FROM posts p
  JOIN (SELECT id FROM posts WHERE board_id = 1
         ORDER BY created_at DESC, id DESC LIMIT 20 OFFSET n) t
    ON t.id = p.id
 ORDER BY p.created_at DESC, p.id DESC;
```

안쪽과 바깥에 같은 `ORDER BY created_at DESC, id DESC`를 쓴다. 안쪽은 "어느 20개를 고르나"를 정하고, 바깥은 조인 결과의 순서를 다시 세운다. 조인 결과의 순서는 보장되지 않아서 바깥 `ORDER BY`는 지울 수 없다. `id`까지 쓰는 것은 같은 `created_at`끼리의 순서를 정하려는 것이다(이유와 실험은 [6절 정렬 키가 유일하지 않으면](#6-정렬-키가-유일하지-않으면)). `WHERE p.id IN (SELECT … LIMIT 20)`이 더 짧아 보이지만 MySQL은 받지 않는다(`ERROR 1235 … doesn't yet support 'LIMIT & IN/ALL/ANY/SOME subquery'`, [런북 ③ 지연 조인](runbook.md#-지연-조인--deferred) · [MySQL 8.0 Restrictions on Subqueries](https://dev.mysql.com/doc/refman/8.0/en/subquery-restrictions.html)). 그래서 `JOIN (…) t`로 쓴다.

**실험 준비** — 테이블은 2절의 `posts` 그대로이고 읽기만 한다. (1)은 3절 (2) 보조 인덱스 순서 쿼리를, (2)는 PK 순서인 3절 (1)을 같은 꼴로 바꾼 것이고, `n`은 3절과 같은 값이다. `n`마다 시간 · 읽은 행을 3절처럼 재고, 결과 20행의 id가 같은 `n`의 3절 쿼리 결과와 순서까지 같은지 비교한다. 출력의 "3절과 같나" 칸이 그 판정(같다 · 다르다)이다. 끝의 (3)은 지연 조인이 아니라 PK 순서 `OFFSET 990000` 쿼리 하나를 SELECT 목록만 다섯 가지로 바꿔 시간만 잰다.

> **예측.** (가) 보조 인덱스 순서에서 `n = 590000`은 3절 (2)의 956 ~ 976ms보다 몇 배 빨라질까? ① 거의 그대로 ② 약 5배 ③ 첫 페이지처럼 2ms 근처. (나) 3절 (1) PK 순서 쿼리를 지연 조인으로 바꾸면 빨라질까? PK 순서는 이미 테이블을 직접 읽는다.

```bash
# PageLab.java → sc/DeferredLab.java · run()
./gradlew -q pageLab -Pscenario=deferred
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 보조 인덱스 순서 — 3절 (2)를 지연 조인으로
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       2.5 / 2.2 / 2.0       같다        key=21 prev=19 rnd_next=21
10000   5.2 / 4.6 / 4.6       같다        key=21 prev=10019 rnd_next=21
100000  29.2 / 29.6 / 30.4    같다        key=21 prev=100019 rnd_next=21
300000  84.0 / 83.9 / 84.7    같다        key=21 prev=300019 rnd_next=21
500000  139 / 139 / 141       같다        key=21 prev=500019 rnd_next=21
590000  163 / 163 / 163       같다        key=21 prev=590019 rnd_next=21

## (2) PK 순서 — 3절 (1)을 지연 조인으로
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       1.6 / 1.5 / 1.5       같다        first=1 key=21 next=19 rnd_next=21
10000   3.1 / 3.2 / 3.0       같다        first=1 key=21 next=10019 …
100000  19.7 / 19.2 / 19.1    같다        first=1 key=21 next=100019 …
500000  87.6 / 90.6 / 87.5    같다        first=1 key=21 next=500019 …
990000  177 / 166 / 164       같다        first=1 key=21 next=990019 …
```

(`…`은 `rnd_next=21`. 칸이 넘쳐 줄였다. 시간은 실행마다 조금씩 달랐다. 범위는 [런북 ③ 지연 조인](runbook.md#-지연-조인--deferred).) 안쪽 쿼리의 계획은 `Covering index lookup on posts using idx_board_created (board_id=1) (reverse) (rows=100020)`이다. 테이블은 바깥에서 `Single-row index lookup on p using PRIMARY`로 20번만 갔다(`key=21` = 안쪽 1 + 바깥 20, `rnd_next=21` = 안쪽 결과 임시 테이블 20행 + 끝 확인 1).

| n       | 3절 (2)     | 지연 조인     | 배     |
| ------- | ----------- | ------------- | ------ |
| 100,000 | 130 ~ 133ms | 29.2 ~ 30.4ms | 약 4.4 |
| 590,000 | 956 ~ 976ms | 163ms         | 약 6   |

| n       | 3절 (1)       | 지연 조인     | 배     |
| ------- | ------------- | ------------- | ------ |
| 100,000 | 35.3 ~ 36.3ms | 19.1 ~ 19.7ms | 약 1.9 |
| 990,000 | 328 ~ 336ms   | 164 ~ 177ms   | 약 1.9 |

- **읽은 행은 그대로 `n + 20`이다.** 지연 조인은 건너뛰기를 없애지 않는다. 한 행을 건너뛰는 값을 싸게 만들 뿐이다. 그래서 시간은 여전히 `n`에 비례한다.
- PK 순서도 약 1.9배 빨라졌다. 테이블 방문은 원래 없었는데도 그렇다. 같은 실행의 (3) SELECT 목록 비교가 이유를 보인다. PK 순서로 99만 20행을 읽는 쿼리에서 SELECT 목록만 바꿨다.

```text
## (3) 안쪽 SELECT 목록만 바꾸면 — SELECT <목록> FROM posts ORDER BY id LIMIT
    20 OFFSET 990000
(읽은 행은 모두 같다: 테이블을 PK 순서로 99만 20행)
SELECT 목록                           ms (예열 뒤 3회)
*                                     324 / 328 / 327
id                                    173 / 167 / 207
id, content                           212 / 211 / 213
id, title, content                    235 / 238 / 237
id, board_id, author_id, created_at   270 / 269 / 268
```

읽은 행은 모두 같은데 칸 수에 따라 시간이 늘었다. `id`만이면 한 칸, `*`이면 여섯 칸이다. 150자 `content` 하나(212ms)보다 숫자 · 시각 세 칸(270ms)이 비쌌다. 바이트 수보다 **칸 수**가 컸다. InnoDB가 버릴 행에서도 요청받은 칸을 하나씩 서버 층 형식으로 옮겨 적기 때문으로 본다(추론, 소스는 보지 않았다).

</details>

지연 조인은 쿼리만 바꾸면 되고, 화면의 "페이지 번호"를 그대로 둘 수 있다. 대신 뒤 페이지는 여전히 느려진다. 59만 행을 넘기는 데 0.16초면, 600만 행 게시판에서는 1초대다(추론, 비례로 계산). 테이블이 버퍼 풀보다 크면 이득은 더 커진다. 검토자가 버퍼 풀을 32MB(테이블의 약 1/7)로 줄인 별도 서버에서 재 보니, `OFFSET 590000`은 2.1 ~ 3.0초(첫 회 4.2초)로 늘었고 지연 조인은 165 ~ 177ms로 거의 그대로였다(검토 실측, 13 ~ 17배). 건너뛰는 보조 인덱스는 작아서 버퍼 풀에 남기 때문으로 본다.

---

## 5. keyset — 건너뛰지 않고 이어서 읽기

건너뛰기를 아예 없애려면 질문을 바꾼다. "앞에서 n개를 지나간 다음 20개"가 아니라 **"앞 페이지 마지막 글보다 뒤에 오는 20개"**를 묻는다. 앞 페이지 마지막 행의 정렬 키 값(커서)을 다음 요청에 실어 보낸다. 이것을 **keyset 페이징**(seek 방식, "no offset"이라고도 부른다)이라 한다([Markus Winand, Use The Index, Luke "Paging Through Results"](https://use-the-index-luke.com/sql/partial-results/fetch-next-page)). 인덱스에서 커서 위치를 바로 찾고 거기서부터 20개만 읽는다는 생각이다.

커서는 `(created_at, id)` 둘이다. `created_at`만으로는 같은 초에 글이 여럿이라 "그 글 다음"을 가리킬 수 없다(아래 `id`를 뺀 꼴 W에서 같은 초의 3행이 빠진다. 같은 값끼리의 순서 문제는 [6절 정렬 키가 유일하지 않으면](#6-정렬-키가-유일하지-않으면)). 같은 뜻의 조건을 세 꼴로 쓴다.

```sql
-- sc/KeysetLab.java · rowCtor() · or() · orRange()
-- A: 행 생성자(row constructor) 비교. 괄호로 묶은 값 여러 개를 한 번에 비교한다
WHERE board_id = 1 AND (created_at, id) < (?, ?)
-- B: OR로 풀어 쓴 꼴
WHERE board_id = 1 AND (created_at < ? OR (created_at = ? AND id < ?))
-- C: B 앞에 범위 조건을 하나 더 쓴 꼴
WHERE board_id = 1 AND created_at <= ? AND (created_at < ? OR id < ?)
-- 셋 다 뒤에
ORDER BY created_at DESC, id DESC LIMIT 20
```

세 꼴은 같은 행을 고른다. A가 가장 짧고 읽기 쉽다. `(a, b) < (x, y)`는 "a < x이거나, a = x이면서 b < y"라는 뜻이다(사전순 비교, [MySQL 8.0 Comparison Operators](https://dev.mysql.com/doc/refman/8.0/en/comparison-operators.html#operator_less-than)).

**실험 준비** — 테이블은 2절의 `posts` 그대로이고 읽기만 한다. 실험은 3절 (2) 보조 인덱스 순서 쿼리의 `n`번째 자리에 해당하는 커서를 미리 구해 두고(게시판 1을 `created_at DESC, id DESC`로 줄 세운 `OFFSET n - 1`의 한 행, 이 쿼리는 재지 않는다), 세 꼴이 `OFFSET n`과 같은 20행을 순서까지 돌려주는지와 거친 행을 잰다. `n`은 1만 · 10만 · 50만 · 59만이다. 출력 순서는 계획(10만 자리 커서), `n`마다 세 꼴, `EXPLAIN ANALYZE`(50만 자리), 다른 꼴 D · W, PK 순서의 keyset이다. 출력의 "OFFSET과 같나" 칸은 같은 `n`의 `OFFSET` 결과와 id 20개가 순서까지 같은지다.

> **예측.** `n = 590000` 자리의 커서로 세 꼴을 돌린다. 1 ~ 2ms에 끝나는 것은? ① 셋 다 ② B · C만 ③ A만. 근거를 하나 적는다(EXPLAIN의 `type` 칸에 무엇이 나올지).

```bash
# PageLab.java → sc/KeysetLab.java · run()
./gradlew -q pageLab -Pscenario=keyset
```

<details>
<summary>답 펼치기</summary>

계획(n = 100000 자리의 커서):

```text
꼴  type   key                rows    Extra
A   ref    idx_board_created  493261  Using where; Backward index scan
B   range  idx_board_created  493264  Using index condition; Backward …
C   range  idx_board_created  493261  Using index condition; Backward …
```

```text
n       꼴  ms (예열 뒤 3회)    OFFSET과 같나 읽은 행
10000   A   15.9 / 15.4 / 15.0  같다          key=1 prev=10019
10000   B   2.4 / 1.6 / 1.7     같다          key=2 prev=19
10000   C   1.6 / 1.6 / 1.5     같다          key=1 prev=19
100000  A   135 / 137 / 135     같다          key=1 prev=100019
100000  B   1.8 / 1.6 / 1.4     같다          key=2 prev=19
100000  C   1.4 / 1.3 / 1.3     같다          key=1 prev=19
500000  A   798 / 795 / 801     같다          key=1 prev=500019
500000  B   1.4 / 1.2 / 1.2     같다          key=2 prev=19
500000  C   1.2 / 1.2 / 1.3     같다          key=1 prev=19
590000  A   987 / 1009 / 1000   같다          key=1 prev=590019
590000  B   1.4 / 1.3 / 1.3     같다          key=2 prev=19
590000  C   1.3 / 1.2 / 1.2     같다          key=1 prev=19
```

`EXPLAIN ANALYZE`(n = 500000 자리)에서 A는 이렇다.

```text
-> Limit: 20 row(s)  (rows=20 loops=1)
    -> Filter: ((posts.created_at,posts.id) <
               ('2026-01-01 04:37:47.000000',166673))  (rows=20 loops=1)
        -> Index lookup on posts using idx_board_created (board_id=1)
           (reverse)  (rows=500020 loops=1)
```

C는 `Index range scan on posts using idx_board_created over (board_id = 1 AND created_at <= '2026-01-01 04:37:47.000000') (reverse)`이고 `rows=20`이다.

- **A(행 생성자)는 범위 읽기로 쓰이지 않았다.** 인덱스는 `board_id = 1`까지만 쓰고(`ref`), 게시판 1의 맨 앞(최신)부터 거꾸로 읽으며 한 행씩 조건을 걸렀다(`Using where`). 거친 행이 `OFFSET`과 똑같이 `n + 20`이고, 시간도 3절 (2)와 같은 급이다(590000에서 987 ~ 1009ms 대 956 ~ 976ms). 결과는 맞으니 기능 테스트로는 못 잡는다.
- B · C는 `range`로 커서 위치를 바로 찾았다. 어느 `n`에서든 20행만 거쳐 1.2 ~ 2.4ms였다. B의 `key=2`는 계획의 `over (…) OR (…)`, 즉 범위 둘을 각각 찾은 것이다. `Using index condition`([ICP](https://dev.mysql.com/doc/refman/8.0/en/index-condition-pushdown-optimization.html))은 조건을 인덱스 항목에서 먼저 걸러 테이블에 가는 행을 줄인다는 표시다. 이렇게 걸러진 항목은 카운터에 잡히지 않는다.
- 옵티마이저 트레이스(검토자가 확인)를 보면 A로 만든 범위는 `board_id = 1` 하나뿐이다. 행 비교 `<`는 범위로 바뀌지 않는다. MySQL 8.0 문서([Row Constructor Expression Optimization](https://dev.mysql.com/doc/refman/8.0/en/row-constructor-optimization.html))는 같은 꼴의 예(`c1 = 1 AND (c2, c3) > (1, 1)`)에서 앞 열만 인덱스로 쓰인다고 보이고, OR로 풀어 쓰라고 권한다. 문서는 원인을 "행 생성자가 인덱스 앞부분을 덮지 않아서"라고 쓰지만, 앞 열까지 넣어도 범위가 되지 않았다(아래 D).
- PK 순서의 keyset(`WHERE id > ? ORDER BY id LIMIT 20`)은 n = 1만 ~ 99만에서 모두 `next=19`, 1.0 ~ 1.6ms였다.

같은 실행의 끝에는 1년 차가 흔히 쓰는 다른 꼴 둘이 있다. 커서는 n = 100000 자리(id 833339)다. 이 커서는 같은 초 묶음(833340 · 833339 · 833333 · 833332 · 833331)의 **중간**에 걸린다.

```text
D: 인덱스 앞 열까지 넣은 행 생성자 (board_id, created_at, id) < (1, ?, ?)
   type=ref · OFFSET과 같나 같다 · 읽은 행 key=1 prev=100019
W: created_at < ? 만 (id 를 뺀 커서)
   type=range · OFFSET과 같나 다르다 (빠진 id [833333, 833332, 833331])
   · 읽은 행 key=1 prev=19
```

- D는 문서의 "앞부분을 덮으면"을 따라 고친 꼴이다. 여전히 `ref`이고 `n + 20`행을 읽는다. 행 생성자를 손보는 것은 헛걸음이다. OR 꼴로 쓴다.
- W는 `range`이고 빠르다. 그런데 같은 초의 뒤쪽 3행이 사라졌다. `EXPLAIN`만 보면 통과한다. **빠른지는 `type`으로, 맞는지는 같은 자리의 `OFFSET` 결과와 순서까지 비교해서** 본다. 커서가 같은 초 묶음 중간에 걸린 자리에서 봐야 W 같은 꼴이 걸린다.

이 실험 데이터는 id 순서 = 시간 순서다. 그래서 `created_at <= ? AND id < ?`처럼 틀린 조건도 여기서는 같은 20행을 돌려준다(검토 실측). 이관한 글처럼 id와 시각의 순서가 어긋나는 행이 있으면 빠진다. 조건은 B · C 꼴 그대로 쓴다.

</details>

**keyset으로 못 하는 것.** keyset은 "다음 · 이전"만 안다. 37페이지로 바로 가려면 36페이지의 마지막 행을 알아야 하는데, 그것을 알려면 앞을 다 읽어야 한다. 그래서 페이지 번호 줄과 "마지막 페이지" 버튼을 둘 수 없다. 무한 스크롤 · "더 보기" · 모바일 피드 · 내보내기 배치처럼 순서대로만 넘기는 화면에 맞는다. 페이지 번호가 꼭 필요하면 지연 조인으로 뒤 페이지를 싸게 하고, 갈 수 있는 페이지 수에 상한을 둔다([8절 전체 건수](#8-전체-건수--count--page--slice) 끝의 "고르는 법").

**커서를 API로 넘길 때.** 커서는 서버가 만든 **불투명한 문자열 하나**로 응답에 싣는다(예: 값을 JSON으로 묶어 Base64URL([RFC 4648 5절](https://www.rfc-editor.org/rfc/rfc4648#section-5))로). 안에는 `created_at` · `id`와 함께 정렬 · 필터(게시판 등)를 넣고, 다음 요청에서 정렬 · 필터가 다르면 거절한다. 다른 정렬의 커서로 읽으면 오류 없이 엉뚱한 목록이 나온다. 시각은 DB 값 그대로(마이크로초까지) 넣는다. 클라이언트가 시각을 해석해 돌려보내면 밀리초로 잘리거나 반올림된다. 검토자가 마이크로초가 다른 5행으로 재 보니, 잘린 커서는 다음 페이지가 0행(남은 3행이 사라짐), 반올림한 커서는 이미 본 행을 다시 줬다(검토 실측). 이 노트의 데이터는 마이크로초가 0이라 드러나지 않는다.

**필터가 인덱스와 안 맞으면.** keyset이 20행만 읽는 것은 **필터 + 정렬 열이 인덱스 한 줄기로 이어질 때**다. `board_id IN (1, 2)`처럼 정렬 순서로 읽을 수 없는 필터가 붙으면 OR 꼴이어도 커서 아래를 다 읽어 정렬한다. 검토자 실측으로 0.6초였고, 앞 페이지일수록 느렸다(커서 아래가 많아서). `EXPLAIN`에 `Using filesort`가 있으면 keyset의 이득이 없다. 처방(값마다 나눠 `LIMIT`을 걸고 `UNION ALL`로 합치기 등)은 [10절](#10-핵심-정리--지금은-건너뛰어도-되는-것)의 "지금은 건너뛰어도 되는 것"에 둔다.

---

## 6. 정렬 키가 유일하지 않으면

3 ~ 5절(`OFFSET` · 지연 조인 · keyset)의 정렬은 늘 인덱스 순서로 읽혔다. 이번에는 같은 값이 많은 열(`created_at`)로**만** 정렬하고, 앞 1,000행을 페이지로 넘기며 id를 모은다. 중복은 모은 1,000개에서 이미 나온 id가 또 나온 횟수, 누락은 `(created_at DESC, id DESC)` 상위 1,000행 가운데 한 번도 안 나온 id 수다.

| 계획 이름             | 쿼리                                                                                      |
| --------------------- | ----------------------------------------------------------------------------------------- |
| IN (1), created_at 만 | `WHERE board_id IN (1) ORDER BY created_at DESC LIMIT size OFFSET k`                      |
| IN (1, 2), …          | 같은 쿼리에 게시판 값만 둘. 코드는 같고 파라미터 개수만 다르다(`IN (:ids)` · `<foreach>`) |
| 전체, created_at 만   | `ORDER BY created_at DESC LIMIT size OFFSET k` (정렬에 쓸 인덱스가 없다)                  |
| … + id                | 위 쿼리의 `ORDER BY`에 `, id DESC`를 더한 것                                              |

"여러 게시판 모아 보기", "구독한 카테고리", `status IN ('OPEN', 'PENDING')` 같은 목록이 이 꼴이다.

**실험 준비** — 테이블은 2절의 `posts` 그대로이고 읽기만 한다. 위 표의 계획마다 앞 1,000행을 size씩 `OFFSET k`(k = 0, size, 2 × size, …)로 넘긴다(size 20이면 50페이지). 계획과 size의 조합은 출력 표의 10줄이 전부다. 정답 집합은 같은 `WHERE`를 `(created_at DESC, id DESC)`로 줄 세운 상위 1,000행이다. 출력의 "예" 칸은 중복된 id 하나와 그 id가 나온 두 페이지다. 표 뒤에는 같은 페이지를 두 번 요청한 비교, `LIMIT`만 바꾼 비교, 옵티마이저 트레이스가 이어진다.

> **예측.** `IN (1)`은 size 10 · 20 · 50 모두 중복 0이다. 같은 코드에 `IN (1, 2)`를 넘겨 size 20으로 50페이지 넘기면 중복은? ① 0(같은 코드니까) ② 1 ~ 10개 ③ 20개 넘게. size를 10 · 50으로 바꾸면 달라질까?

```bash
# PageLab.java → sc/TieLab.java · run()
./gradlew -q pageLab -Pscenario=ties
```

<details>
<summary>답 펼치기</summary>

약 3분 30초 걸렸다. 인덱스 순서로 못 읽는 계획은 페이지마다 90만 ~ 100만 행을 다시 정렬한다.

```text
계획                        size  중복  누락  예
IN (1), created_at 만       10    0     0
IN (1), created_at 만       20    0     0
IN (1), created_at 만       50    0     0
IN (1, 2), created_at 만    10    41    41    id 999647 → [32, 33]페이지
IN (1, 2), created_at 만    20    27    27    id 999647 → [16, 17]페이지
IN (1, 2), created_at 만    50    12    12    id 999663 → [6, 7]페이지
IN (1, 2), + id             20    0     0
전체, created_at 만         20    0     0
전체, created_at 만         25    30    30    id 999525 → [19, 20]페이지
전체, + id                  25    0     0
```

계획: `IN (1)`은 `ref | idx_board_created | Backward index scan`, `IN (1, 2)`는 `ALL | Using where; Using filesort`다. **filesort**는 인덱스 순서를 못 써서 서버가 따로 정렬한다는 표시다. 파일을 쓰지 않아도 이 이름이다([MySQL 8.0 ORDER BY Optimization](https://dev.mysql.com/doc/refman/8.0/en/order-by-optimization.html#order-by-filesort)).

- **같은 코드인데 파라미터 개수만 바뀌어 중복이 0에서 27이 됐다.** 값이 하나면 옵티마이저가 `=`로 바꿔 인덱스를 거꾸로 읽는다. 같은 초 안에서도 늘 인덱스 순서(id 역순)라 겹치지 않는다. 값이 둘이면 두 게시판의 인덱스 범위를 정렬 순서로 이어 읽을 수 없어 정렬(filesort)로 바뀐다. 그러자 페이지마다 같은 초의 순서가 달라져, 한 글이 16 · 17페이지에 둘 다 나오고 다른 글은 어디에도 안 나왔다.
- **page size(`LIMIT`)에 따라서도 달랐다**(41 · 27 · 12개).
- `id DESC`를 더하면 0이었다.
- "전체" size 20이 0인 것은 데이터의 우연이다. 1초에 정확히 10행이라 20행 경계가 같은 초 묶음을 자르지 않는다. 경계가 묶음을 자르는 size 25에서는 30개가 겹쳤다. 정렬 계획이어도 동률 묶음이 **페이지 경계에 걸칠 때만** 사고가 난다.

같은 실행의 뒷부분이다. 같은 페이지를 두 번 요청하면(`IN (1, 2)`, size 20, 1 ~ 10페이지) 10페이지 모두 두 번 다 같은 순서였다. 그래서 새로 고침으로는 재현이 안 된다. 같은 자리를 `LIMIT`만 다르게 읽으면 이렇다.

```text
## 같은 페이지를 두 번 요청하면 (IN (1, 2), created_at 만, size=20)
1 ~ 10페이지를 두 번씩: 10/10 페이지가 두 번 다 같은 id 순서

## 같은 자리를 LIMIT 만 다르게 (IN (1, 2), created_at 만)
LIMIT 20 OFFSET 20 의 앞 6개       : [999971, 999972, 999980, 999977, …
LIMIT 40 의 21 ~ 40번째           : [999971, 999972, 999980, 999977, … 같다
LIMIT 41 의 21 ~ 40번째           : [999978, 999977, 999975, 999971, … 다르다
LIMIT 20 OFFSET 180 의 20개 = LIMIT 200 의 181 ~ 200번째  (같다)
LIMIT 20 OFFSET 180 의 20개 ≠ LIMIT 300 의 181 ~ 200번째  (다르다)
```

`OFFSET + LIMIT`(정렬이 남겨야 하는 행 수)가 같으면 같은 순서였고, 하나만 달라도 같은 초 안의 순서가 바뀌었다. 옵티마이저 트레이스(`optimizer_trace`)로 정렬 방법을 보면 이렇다.

```text
OFFSET+LIMIT  우선순위 큐   정렬(filesort_summary)
40            골랐다        std::sort, 디스크 조각 0, 버퍼에 든 행 41
100           골랐다        std::stable_sort, 디스크 조각 0, 버퍼에 든 행 101
120           안 골랐다     std::stable_sort, 디스크 조각 733, 버퍼에 든 행 107
1000          안 골랐다     std::stable_sort, 디스크 조각 733, 버퍼에 든 행 107
```

앞 몇 페이지(`OFFSET + LIMIT` 100까지)는 상위 몇 개만 담는 우선순위 큐로, 그 뒤는 정렬 버퍼에 107행씩 정렬해 디스크에 쓴 조각 733개를 합쳐서 골랐다. 행 하나를 최대 길이(VARCHAR를 다 채운 크기)로 잡아 256KB 정렬 버퍼(`sort_buffer_size` 기본값, [MySQL 8.0.46 소스 `sys_vars.cc`](https://github.com/mysql/mysql-server/blob/mysql-8.0.46/sql/sys_vars.cc#L157))에 107행만 들어가기 때문이다. 16 · 17페이지 중복은 큐가 아닌 쪽에서 났다. 어느 경로든 같은 값끼리의 순서는 `OFFSET + LIMIT`에 따라 달라졌다. 왜 그 순서가 되는지는 정렬 구현의 몫이고, 문서는 보장하지 않는다.

</details>

MySQL 8.0 문서([LIMIT Query Optimization](https://dev.mysql.com/doc/refman/8.0/en/limit-optimization.html))는 이렇게 적는다. `ORDER BY` 값이 같은 행은 서버가 아무 순서로나 돌려줄 수 있고, 실행 계획에 따라 다르게 돌려줄 수 있다. `LIMIT`도 계획을 바꾸는 요인이다. 해결도 문서에 있다. 순서가 정해지도록 `ORDER BY`에 유일한 열(예: `id`)을 더한다.

실무 규칙: **페이징하는 `ORDER BY`의 마지막에는 유일한 열을 둔다.** 인덱스도 그 순서를 따르게 만든다. InnoDB 보조 인덱스는 끝에 PK를 품고 있어서, `(board_id, created_at)` 인덱스로 `ORDER BY created_at DESC, id DESC`도 정렬 없이 읽힌다(5절 keyset의 계획에 `filesort`가 없다). 지금 인덱스 순서로 읽혀 멀쩡한 쿼리도, 필터 값이 늘거나 옵티마이저가 계획을 바꾸는 날 위 표처럼 된다.

---

## 7. 넘기는 사이에 글이 들어오면

6절 정렬 키 실험은 데이터가 그대로일 때의 사고다. 이번에는 정렬을 `(created_at DESC, id DESC)`로 고정하고, 사용자가 1페이지를 본 뒤 **다른 연결**이 쓰고 지운다. 연결 A가 읽는 사용자, 연결 B가 다른 사용자다. B는 자동 커밋이다.

1. A가 게시판 1의 1페이지(20행)를 읽는다.
2. B가 게시판 1에 새 글 3개를 쓴다. 또는 A가 본 1페이지의 5번째 글을 지운다.
3. A가 2페이지를 읽는다. `OFFSET 20`으로 한 번, 1페이지 마지막 행을 커서로 쓴 keyset으로 한 번.

**실험 준비** — 테이블은 2절의 `posts`이고, 한 페이지는 20행, 정렬은 `WHERE board_id = 1 ORDER BY created_at DESC, id DESC`다. 1페이지는 두 방식 모두 `OFFSET 0`으로 읽는다. keyset의 2페이지는 1페이지 마지막 행의 `(created_at, id)`를 커서로 5절의 C 꼴(`created_at <= ? AND (created_at < ? OR id < ?)`)로 읽는다. B가 쓰는 새 글의 `created_at`은 `NOW(6)`(실행한 시각)이라 기존 글 모두보다 최신이다. 지운 글은 경우가 끝날 때마다 같은 id와 값으로 되돌리고, 새 글은 지운다. 실험이 끝나면 `AUTO_INCREMENT`도 1,000,001로 되돌린다. 각 경우의 2페이지는 맨 위 "아무 일 없을 때의 2페이지"와 비교한다. 출력의 `A`는 연결 A가 읽은 것, `B`는 연결 B가 쓰거나 지운 것이다.

> **예측.** (가) `OFFSET` 방식에서 새 글 3개 뒤의 2페이지 첫 3개는 무엇일까? (나) 1페이지 글 하나가 지워진 뒤라면 2페이지에서 무엇이 달라질까? (다) keyset이면 두 경우에 무엇이 보일까?

```bash
# PageLab.java → sc/ShiftLab.java · run()
./gradlew -q pageLab -Pscenario=shift
```

<details>
<summary>답 펼치기</summary>

```text
아무 일 없을 때의 2페이지 앞 5개: [999970, 999969, 999968, 999962, 999961]

## OFFSET — 1페이지를 본 뒤 B가 새 글 3개를 쓴다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 새 글 id       : [1000001, 1000002, 1000003]
A 2페이지 앞 5개 : [999973, 999972, 999971, 999970, 999969]

## OFFSET — 1페이지를 본 뒤 B가 1페이지의 5번째 글을 지운다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 지운 id        : 999996
A 2페이지 앞 5개 : [999969, 999968, 999962, 999961, 999960]

## keyset — 1페이지를 본 뒤 B가 새 글 3개를 쓴다
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]

## keyset — 1페이지를 본 뒤 B가 1페이지의 5번째 글을 지운다
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]

## keyset — B가 1페이지의 마지막 글(커서로 쓴 행)을 지우면
B 지운 id        : 999971
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]
```

- **`OFFSET`, 새 글:** 1페이지 끝 3개(999973 · 999972 · 999971)가 2페이지 맨 앞에 **다시** 나왔다. 새 글 3개가 앞에 끼어 모두가 세 칸씩 밀렸고, `OFFSET 20`은 "20개 지나가기"라 밀린 3개를 또 준다.
- **`OFFSET`, 삭제:** 원래 2페이지 첫 글 999970이 **어디에도 안 나왔다.** 한 칸씩 당겨져 999970이 1페이지 마지막 자리로 갔는데, A는 1페이지를 이미 지났다.
- **keyset:** 세 경우 모두 원래 2페이지와 같았다. 커서는 "몇 번째"가 아니라 "이 값보다 뒤"라서 앞쪽의 쓰기 · 지우기에 밀리지 않는다. 커서로 쓴 행 자체가 지워져도 값 비교라 그대로 동작한다.

</details>

keyset도 공짜는 아니다. 새 글 3개는 A가 처음부터 다시 읽기 전까지 보이지 않는다. 피드에서는 보통 그게 맞다. 다만 같은 정렬 키 값으로 커서보다 "앞"에 끼어든 글(예: 과거 시각으로 이관된 글)은 이미 지난 자리라 보이지 않는다(추론, 재지 않았다).

`OFFSET` 화면에서 중복은 사용자가 참을 만하다. 사고는 같은 방식으로 **전체를 훑는 배치**에서 난다. `OFFSET`으로 1,000행씩 넘기며 처리하는 동안 앞쪽 행이 지워지면 몇 행을 건너뛰고, 처리한 행이 정렬 키를 바꾸면 같은 행을 두 번 처리한다. 배치는 keyset(대개 `WHERE id > ? ORDER BY id LIMIT 1000`)으로 넘긴다.

---

## 8. 전체 건수 — COUNT · `Page` · `Slice`

페이지 번호 줄을 그리려면 전체 건수가 필요하다. 게시판 크기별로 목록 1페이지와 `COUNT(*)`를 잰다.

```sql
-- sc/CountLab.java · run() · 일부
SELECT * FROM posts WHERE board_id = ?
 ORDER BY created_at DESC LIMIT 20;              -- 목록 1페이지
SELECT COUNT(*) FROM posts WHERE board_id = ?;   -- 건수
```

다음으로 Spring Data JPA 리포지토리에 반환 타입만 다른 메서드 둘을 두고, 서버가 받은 SQL을 general log로 본다. `Post`는 `posts` 한 행을 옮긴 JPA 엔티티다(열 이름은 `boardId` → `board_id`처럼 기본 이름 규칙으로 맞고, 읽기만 한다).

```java
// app/PostRepository.java
public interface PostRepository extends JpaRepository<Post, Long> {
    Page<Post> findByBoardId(int boardId, Pageable pageable);
    Slice<Post> findSliceByBoardId(int boardId, Pageable pageable);
}
```

`Page<T>`는 목록과 전체 건수 · 전체 페이지 수를 준다. `Slice<T>`는 목록과 "다음 페이지가 있나"(`hasNext()`)만 준다([Spring Data JPA 3.5 레퍼런스 Paging, Iterating Large Results, Sorting & Limiting](https://docs.spring.io/spring-data/jpa/reference/3.5/repositories/query-methods-details.html#repositories.special-parameters)).

**실험 준비** — 테이블은 2절의 `posts` 그대로이고 읽기만 한다. `count`는 게시판 5 · 4 · 3 · 2 · 1 순서로 목록 1페이지와 `COUNT(*)`를 3절처럼 재고(읽은 행은 건수 쪽만 센다), 끝에 조건 없는 전체 `COUNT(*)`와 상한 count를 잰다. `spring`은 웹 서버 없는 Spring Boot 앱(`PageApp`)을 띄워 리포지토리를 부른다. 테이블은 고치지 않는다(`ddl-auto=none`). 호출마다 직전에 general log를 비우고 켜며 직후에 끄고, `posts`가 든 문장만 찍는다. 출력은 경우마다 `## (번호) 제목`, `결과:` 한 줄, 서버가 받은 문장 순이다. 끝의 `Page` · `Slice` 시간 표는 general log를 끄고 쟀다.

> **예측.** 세 가지를 적는다. (가) 게시판 1(60만 행)에서 `COUNT(*)`는 목록 1페이지보다 몇 배 느릴까? ① 비슷 ② 약 5배 ③ 50배 넘게. (나) `findByBoardId(1, PageRequest.of(0, 20, 정렬))` 한 번에 서버가 받는 SELECT는 몇 개? `findSliceByBoardId`는? 정렬은 `Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))`다. (다) 1,000행 게시판에서 `PageRequest.of(33, 30)`(내용 10행)과 `PageRequest.of(60, 20)`(내용 0행) 중 count를 보내는 것은?

```bash
# PageLab.java → sc/CountLab.java · run(), sc/SpringLab.java · run()
./gradlew -q pageLab -Pscenario=count
./gradlew -q pageLab -Pscenario=spring
```

<details>
<summary>답 펼치기 — (가) COUNT</summary>

```text
게시판(행 수)   목록 ms             건수 ms               건수의 읽은 행
5 (1000)        2.8 / 2.6 / 2.1     1.3 / 1.4 / 1.4       key=1 next=1000
4 (9000)        2.5 / 2.4 / 1.9     2.8 / 2.8 / 2.5       key=1 next=9000
3 (90000)       1.7 / 1.8 / 1.6     15.7 / 15.5 / 15.6    key=1 next=90000
2 (300000)      1.9 / 1.8 / 1.7     49.1 / 48.8 / 50.7    key=1 next=300000
1 (600000)      1.7 / 1.6 / 1.4     98.8 / 100 / 95.9     key=1 next=600000
전체 (1000000)  -                   160 / 144 / 141       first=1 key=1 next=…
```

(시간은 예열 1회 뒤 3회.) 건수의 계획은 `ref | idx_board_created | Using index`(커버링)다. 그래도 **게시판의 모든 행을 센다**(`key` 1 + `next` = 행 수 + 끝 확인 1). 목록 1페이지는 게시판 크기와 상관없이 2ms 안팎인데, 건수는 행 수에 비례했다. 게시판 1에서 56 ~ 71배다(95.9 ~ 100 ÷ 1.4 ~ 1.7ms). InnoDB는 MVCC(트랜잭션마다 보이는 행이 다른 구조) 때문에 행 수를 따로 들고 있지 않는다. 그래서 `COUNT(*)`는 매번 센다([MySQL 8.0 문서 `COUNT(*)`](https://dev.mysql.com/doc/refman/8.0/en/aggregate-functions.html#function_count)의 설명, 이 노트는 따로 확인하지 않았다).

</details>

<details>
<summary>답 펼치기 — (나) Page와 Slice</summary>

서버가 받은 문장(`posts`가 든 것만. 열 목록 6개는 줄였다):

```text
## (1) Page — findByBoardId(1, PageRequest.of(0, 20, 정렬))
결과: 내용 20행 · getTotalElements()=600000 · getTotalPages()=30000
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1
    order by p1_0.created_at desc,p1_0.id desc limit 20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=1

## (2) Slice — findSliceByBoardId(1, PageRequest.of(0, 20, 정렬))
결과: 내용 20행 · hasNext()=true (Slice 에는 전체 건수가 없다)
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1
    order by p1_0.created_at desc,p1_0.id desc limit 21
```

| 페이지 (게시판 1)     | `Page` ms     | `Slice` ms    |
| --------------------- | ------------- | ------------- |
| 0 (OFFSET 0)          | **113 ~ 115** | **4.4 ~ 5.4** |
| 5000 (OFFSET 100000)  | 240 ~ 283     | 135 ~ 136     |
| 25000 (OFFSET 500000) | 891 ~ 918     | 779 ~ 782     |

(리포지토리 호출 한 번의 시간, 예열 1회 뒤 3회, general log는 끄고 쟀다.)

- `Page`는 목록 + `count` **SELECT 2개**, `Slice`는 **1개**다. `Slice`는 `size + 1` = 21행을 달라고 해서, 21번째가 오면 다음이 있다고 판단한다([Spring Data JPA 3.5.12 `JpaQueryExecution.SlicedExecution` 소스](https://github.com/spring-projects/spring-data-jpa/blob/3.5.12/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/query/JpaQueryExecution.java#L170-L191)와 같다).
- 첫 페이지에서 `Page`의 시간 대부분은 count였다. 뒤 페이지로 가면 둘 다 `OFFSET` 비용이 커진다. **`Slice`도 `OFFSET`이다.** 25000페이지에서 779 ~ 782ms였다.
- 정렬에 `id`를 넣으니 SQL에도 `order by p1_0.created_at desc,p1_0.id desc`가 찍혔다. `Sort.by("createdAt")`만 넘기면 6절에서 본 동률 문제(같은 값끼리 순서가 바뀌어 페이지가 겹치고 빠진다)가 그대로 생긴다.

</details>

<details>
<summary>답 펼치기 — (다) count를 건너뛰는 경우</summary>

같은 `spring` 실행의 (3) ~ (5)다.

```text
## (3) 마지막 페이지가 덜 찼을 때 — 게시판 5(1000행), of(33, 30)
결과: 내용 10행 · getTotalElements()=1000
  select … where p1_0.board_id=5 order by … limit 990,30
## (4) 첫 페이지가 덜 찼을 때 — 글이 없는 게시판 9, of(0, 20)
결과: 내용 0행 · getTotalElements()=0
  select … where p1_0.board_id=9 order by … limit 20
## (5) 끝을 넘은 페이지 — 게시판 5(1000행), of(60, 20)
결과: 내용 0행 · getTotalElements()=1000
  select … where p1_0.board_id=5 order by … limit 1200,20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=5
```

이 규칙은 [Spring Data Commons 3.5.12의 `PageableExecutionUtils.getPage` 소스](https://github.com/spring-projects/spring-data-commons/blob/3.5.12/src/main/java/org/springframework/data/support/PageableExecutionUtils.java#L52-L72)에 있다(줄였다).

```java
// PageableExecutionUtils.java · getPage() · 일부 (Spring Data Commons)
if (isPartialPage(content, pageable)) {          // 내용이 size보다 적다
    if (isFirstPage(pageable))                    // 첫 페이지면
        return new PageImpl<>(content, pageable, content.size());
    else if (!content.isEmpty())                  // 뒤 페이지인데 몇 행 있으면
        return new PageImpl<>(content, pageable,
                pageable.getOffset() + content.size());
}
return new PageImpl<>(content, pageable, totalSupplier.getAsLong());
```

내용이 덜 찼으면 전체 건수를 계산할 수 있으니 count를 건너뛴다. 끝을 넘어 내용이 0행인 뒤 페이지는 계산할 수 없어 count를 보낸다(5).

</details>

그러니 count를 건너뛰는 것은 **덜 찬 페이지**뿐이다. 전체가 한 페이지도 안 되는 첫 페이지, 또는 마지막 페이지다. 큰 게시판의 꽉 찬 페이지는 매번 count를 보낸다. 같은 메서드 맨 앞에는 `Pageable.unpaged()`면 count 없이 받은 것을 그대로 쓰는 분기도 있다(대신 전부 읽는다).

**상한까지만 세기.** 화면에 "10,000+"까지만 그리면 된다면 그만큼만 센다. 같은 `count` 실행의 끝에 찍힌다.

```text
## 상한까지만 세기 — SELECT COUNT(*) FROM (SELECT 1 FROM posts
##                    WHERE board_id = 1 LIMIT k) t
LIMIT 1001      결과 1001   3.3 / 2.9 / 2.6       key=1 next=1000 …
LIMIT 10001     결과 10001  3.9 / 3.9 / 3.7       key=1 next=10000 …
```

(`…`은 `rnd_next=1002` · `10002`, 안쪽 결과 임시 테이블 읽기.)

전체 count(95.9 ~ 100ms) 대신 3.7 ~ 3.9ms로 "10,000건 넘음"을 안다. 결과가 10001이면 "10,000+"를 그리고, 페이지 번호는 500페이지(size 20)까지만 그린다. Spring Data에서는 목록을 직접 받은 뒤 `PageableExecutionUtils.getPage(content, pageable, () -> 상한 count)`로 `Page`를 만들면 덜 찬 페이지의 건너뛰기 규칙도 그대로 따라온다(소스 기준, 이 조합은 재지 않았다).

**고르는 법.** `Slice`는 **count만 없앤다.** 여전히 `OFFSET`이라 깊이 내릴수록 느려지고(위 표의 779 ~ 782ms), 넘기는 사이 새 글이 들어오면 7절 새 글 실험의 `OFFSET`처럼 겹친다. 새 글이 자주 들어오는 피드 · 무한 스크롤 · 알림은 keyset(5절)으로 읽고, 응답 꼴만 `Slice`처럼 "목록 + 다음이 있나"로 만든다(`size + 1`개를 달라고 해서 다음 유무를 안다). 검색 · 관리자 목록처럼 페이지 번호가 필요하면 `Page`를 쓰되, 갈 수 있는 페이지에 상한을 두고(예: 100페이지까지, 그 뒤는 "조건을 좁혀 주세요") 큰 결과의 count는 상한까지만 센다.

---

## 9. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** 내 DB에서(또는 [런북](runbook.md#내-db에서-직접-세기)의 접속 명령으로 실험 컨테이너에서) 목록 쿼리 하나에 `FLUSH STATUS` → 쿼리 → `SHOW SESSION STATUS LIKE 'Handler_read%'`를 돌려, `OFFSET`을 키울 때 `key` + `next`(또는 `prev`)가 `n + size`로 느는 것을 보인다(3).
- [ ] 보조 인덱스 순서의 목록 쿼리를 **노트를 닫고** 지연 조인으로 다시 쓴다. 결과 id가 원래 쿼리와 **순서까지** 같은지 확인한다. 바깥 `ORDER BY`가 있는지는 **눈으로** 본다. 빼도 이 버전에서는 같은 순서로 나와서 결과 비교로는 못 잡는다(검토 실측)(4).
- [ ] `(created_at, id) < (?, ?)` 커서 조건을 **노트를 닫고** OR 꼴로 다시 쓴다. 세 가지를 본다. 첫째, `EXPLAIN`의 `type`이 `range`이고 `Extra`에 `Using filesort`가 없다. 둘째, 같은 자리의 `OFFSET` 결과와 20행이 **순서까지** 같다. 셋째, 둘째 비교를 커서가 같은 초 묶음 **중간**에 걸린 자리에서 본다(게시판 1의 `OFFSET 100000`, 커서 833339). `created_at < ?`만 쓴 꼴도 `range`는 나온다. 둘째 비교에서만 걸린다(5).
- [ ] 동률이 있는 정렬에서 페이지 경계에 같은 값이 걸칠 때만 중복이 생기는 이유를, 6절 "전체" size 20과 25의 차이로 설명한다(6).
- [ ] `Page`가 count를 보내는 경우와 건너뛰는 경우를 `PageableExecutionUtils` 소스로 짚고, 피드에 `Slice`만으로는 안 되는 이유를 7절 새 글 실험 결과로 말한다(7, 8).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                                 | 물어볼 것                                                                                                                                                                                                                                                                                         |
| -------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ORDER BY created_at DESC LIMIT ? OFFSET ?`                          | 정렬 키가 유일한가? `, id DESC`를 더했나? 인덱스도 그 순서인가?(6)                                                                                                                                                                                                                                |
| `IN (:ids)` · `<foreach>` · `findByBoardIdIn`으로 고른 목록 + 페이징 | 값이 둘 이상이면 인덱스 순서로 못 읽고 정렬(filesort)로 바뀐다. 정렬 키가 유일한가?(6)                                                                                                                                                                                                            |
| `Sort.by("createdAt")` · `@PageableDefault(sort = "createdAt")`      | 동률이면 페이지가 겹친다. `Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))`, `@PageableDefault(sort = {"createdAt", "id"}, direction = Sort.Direction.DESC)`로 쓰나?(6, 8)                                                                                                           |
| 게시판 · 검색 목록의 `OFFSET` 페이징                                 | 페이지 번호에 상한이 있나? 웹 인자 해석기는 음수 page를 0으로, size를 최대 2000으로 막지만 page 상한은 없다([소스](https://github.com/spring-projects/spring-data-commons/blob/3.5.12/src/main/java/org/springframework/data/web/PageableHandlerMethodArgumentResolverSupport.java#L195-L292), 3) |
| 피드 · 무한 스크롤 · "더 보기"에 `Slice`                             | `Slice`는 count만 없앨 뿐 `OFFSET`이라, 새 글이 들어오면 겹친다. keyset으로 되나?(5, 7, 8)                                                                                                                                                                                                        |
| keyset 커서 조건 `(a, b) < (?, ?)`                                   | `EXPLAIN`의 `type`이 `range`인가? `ref`면 OFFSET만큼 읽는다. 인덱스 앞 열을 넣어도 마찬가지다(5)                                                                                                                                                                                                  |
| keyset + `IN` · 선택 필터                                            | `type`과 함께 `Extra`의 `Using filesort`도 보나? 있으면 커서 아래를 다 읽어 정렬한다(5)                                                                                                                                                                                                           |
| 커서에 `created_at`만 담음 · 클라이언트가 시각을 만들어 보냄         | 같은 시각의 글이 빠진다. 시각이 밀리초로 잘리면 빠지거나 다시 나온다. 서버가 만든 불투명 커서에 `id`와 정렬 · 필터까지 담나?(5)                                                                                                                                                                   |
| nullable 열로 keyset 정렬                                            | `col < ?`는 NULL 행에서 참이 아니라 NULL 행 앞에서 목록이 끝난다. `NOT NULL`로 두나, `OR col IS NULL`로 이어 읽나?(검토 실측)                                                                                                                                                                     |
| 큰 테이블의 `Page<T>`                                                | count가 목록보다 비싸다. 전체 건수가 꼭 필요한가? 상한 count나 `Slice` 꼴 응답은?(8)                                                                                                                                                                                                              |
| 전체를 훑는 배치가 `OFFSET`으로 넘김                                 | 도는 동안 행이 지워지거나 정렬 키가 바뀌면 건너뛰거나 두 번 처리한다. `WHERE id > ?`로 넘기나?(7)                                                                                                                                                                                                 |
| MyBatis `LIMIT ${offset}, ${size}` · 손으로 쓴 keyset                | `#{}`로 쓰나?([MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나)) XML에서 `<`는 `&lt;`나 `<![CDATA[ ]]>`로([XML 1.0 2.4절](https://www.w3.org/TR/xml/#syntax)), 첫 페이지는 `<if test="cursorId != null">`로 조건을 빼나? 행 생성자로 쓰지 않았나?(5)                            |
| 서비스 코드의 `PageRequest.of(page - 1, size)`                       | 1페이지 아래 값이 오면 `IllegalArgumentException`이다(page < 0, [소스](https://github.com/spring-projects/spring-data-commons/blob/3.5.12/src/main/java/org/springframework/data/domain/AbstractPageRequest.java#L45-L46)). 컨트롤러에서 막나?                                                    |
| 컬렉션 fetch join + 페이징                                           | 메모리에서 자른다([JPA 노트 7-1절](../jpa/concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징))                                                                                                                                                                                           |

---

## 10. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. `OFFSET 990000`은 99만 20행을 거쳤다(`key=1` + `next=990019`). 서버는 앞에서부터 세며 지나간다. 시간도 `n`에 비례했다(2.1 ~ 2.8ms → 328 ~ 336ms, 예열 뒤 3회).
2. 보조 인덱스 순서가 PK 순서보다 같은 `n`에서 3.6 ~ 3.8배 느렸다. 버릴 행마다 테이블에 한 번 더 간다(이 방문은 Handler 카운터에 안 잡힌다). 게시판 1의 59만 번째는 956 ~ 976ms.
3. 지연 조인은 거친 행을 줄이지 않았다(그대로 `n + 20`). 테이블 방문만 20번으로 줄여 약 4.4 ~ 6배 빨라졌다(59만에서 163ms). PK 순서도 약 1.9배 빨라졌다. 버릴 행에서 옮겨 적는 칸이 여섯에서 하나로 줄어서다(SELECT 목록만 바꿔 324ms → 167 ~ 207ms).
4. 행 생성자 `(created_at, id) < (?, ?)`는 `ref`로 쓰여 `OFFSET`과 똑같이 `n + 20`행을 거쳤다(59만 자리 987 ~ 1009ms). 앞 열을 넣은 `(board_id, created_at, id) < (1, ?, ?)`도 같았다. OR로 풀어 쓴 꼴은 `range`, 어느 자리든 20행 · 1.2 ~ 2.4ms. `created_at < ?`만 쓴 커서는 `range`로 빠르지만 같은 초 3행을 빠뜨렸다.
5. keyset은 다음 · 이전만 안다. 37페이지로 바로 가려면 앞을 다 읽어야 한다.
6. 같은 코드에서 `IN (1)`은 중복 0, `IN (1, 2)`는 size 10 · 20 · 50에서 41 · 27 · 12개였다. 값이 둘이면 인덱스 순서로 못 읽고 정렬(filesort)로 바뀐다. 경계가 동률 묶음을 자를 때만 생긴다. `id`를 더하면 0.
7. 같은 페이지를 두 번 요청하면 같았다(10/10). 같은 초 안의 순서는 `OFFSET + LIMIT`이 바뀔 때 달라졌다. 정렬 방법(앞 페이지는 우선순위 큐, 뒤 페이지는 조각 병합)과 남기는 행 수가 `OFFSET + LIMIT`에 따라 바뀐다.
8. `OFFSET`은 새 글 3개 뒤에 1페이지 끝 3개를 2페이지에서 또 보였고, 삭제 뒤에는 한 글을 건너뛰었다. keyset은 둘 다 원래 2페이지 그대로였다.
9. 60만 행 게시판의 `COUNT(*)`는 95.9 ~ 100ms, 목록 1페이지(1.4 ~ 1.7ms)의 56 ~ 71배. 커버링 인덱스여도 모든 행을 센다. 상한 10001까지만 세면 3.7 ~ 3.9ms.
10. `Page`는 SELECT 2개(목록 + count), `Slice`는 1개(`limit size+1`). 첫 페이지에서 113 ~ 115ms 대 4.4 ~ 5.4ms. 덜 찬 페이지에서만 count를 건너뛴다. `Slice`도 `OFFSET`이라 무한 스크롤의 중복(8번 질문)은 그대로다. 피드는 keyset으로 읽는다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                  | 언제 볼까                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| ---------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 사용자가 정렬 기준을 고르는 목록의 keyset                  | 인기순 · 가격순 같은 정렬을 keyset으로 만들 때. 정렬마다 커서 열과 인덱스가 따로 필요하다. 방향이 섞인 정렬(가격 ASC, 최신 DESC)은 행 생성자로는 아예 못 쓰고, OR 꼴에서 열마다 `<` · `>`를 바꾸고 내림차순 인덱스로 맞춘다([문서 기준](https://dev.mysql.com/doc/refman/8.0/en/descending-indexes.html), 재지 않았다)                                                                                                                                                                                                                                                                                         |
| keyset + `IN` · 선택 필터                                  | 필터가 인덱스 줄기와 안 맞아 `Using filesort`가 뜰 때. 값마다 나눠 `LIMIT`을 걸고 `UNION ALL`로 합치면 각 쪽이 20행씩만 읽었다(검토 실측 0.3ms). 필터 조합마다 맞는 인덱스를 두는 방법도 있다                                                                                                                                                                                                                                                                                                                                                                                                                  |
| NULL이 있는 정렬 키의 keyset                               | 마감일 · 마지막 답변 시각처럼 nullable 열로 정렬할 때. `col < ?`는 NULL 행에서 참이 아니라 NULL 행 앞에서 목록이 끝났다. `OR col IS NULL`, NULL 묶음 안에서는 `col IS NULL AND id < ?`로 이어 읽는다(검토 실측)                                                                                                                                                                                                                                                                                                                                                                                                |
| 이전 페이지 keyset(`>`로 뒤집어 읽고 다시 뒤집기)          | "이전" 버튼이 있는 keyset 화면을 만들 때                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 커서 서명(HMAC)                                            | 커서 안에 다른 사용자의 범위를 가리킬 값이 들어갈 때. 고친 커서를 서버가 알아채야 한다                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| count를 줄이는 다른 방법(건수 캐시 · 집계 테이블)          | 상한 count로도 모자랄 때. 게시판별 건수를 쓰기 때 올리거나 주기적으로 센다                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| `@Query`의 `countQuery`                                    | `@Query`에 조인이 붙은 `Page` 메서드에서 count에도 조인이 따라갈 때. 조인 없는 count를 따로 준다([`@Query.countQuery`](https://docs.spring.io/spring-data/jpa/docs/3.5.x/api/org/springframework/data/jpa/repository/Query.html#countQuery%28%29))                                                                                                                                                                                                                                                                                                                                                             |
| `information_schema.TABLES.table_rows` · `EXPLAIN`의 rows  | "대략 몇 건"이면 될 때. [추정값](https://dev.mysql.com/doc/refman/8.0/en/information-schema-tables-table.html)이라 이 노트에서도 49만(실제 60만)으로 나왔다. 필터가 붙으면 쓸 수 없다                                                                                                                                                                                                                                                                                                                                                                                                                          |
| `SQL_CALC_FOUND_ROWS` · `FOUND_ROWS()`                     | 옛 코드에서 볼 때. MySQL 8.0.17부터 폐기 예정이다. [문서](https://dev.mysql.com/doc/refman/8.0/en/information-functions.html#function_found-rows)는 `LIMIT` 쿼리와 따로 `COUNT(*)`를 쓰라고 한다                                                                                                                                                                                                                                                                                                                                                                                                               |
| Spring Data `ScrollPosition` · `Window`(keyset 스크롤 API) | Spring Data로 keyset을 직접 짜지 않고 쓰고 싶을 때. 소스(Spring Data JPA 3.5.12)로 보면 커서 조건을 OR 꼴로 만들고([`KeysetScrollDelegate`](https://github.com/spring-projects/spring-data-jpa/blob/3.5.12/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/query/KeysetScrollDelegate.java#L122)), 정렬에 id가 없으면 끝에 더한다([`KeysetScrollSpecification.createSort`](https://github.com/spring-projects/spring-data-jpa/blob/3.5.12/spring-data-jpa/src/main/java/org/springframework/data/jpa/repository/query/KeysetScrollSpecification.java#L62-L83)). 나가는 SQL은 재지 않았다 |
| 컨트롤러에서 `Page<T>`를 그대로 JSON으로                   | "Serializing PageImpl instances as-is is not supported" 경고를 볼 때. `@EnableSpringDataWebSupport(pageSerializationMode = VIA_DTO)`나 응답 DTO로 내보낸다([Spring Data Commons 3.5.12 소스](https://github.com/spring-projects/spring-data-commons/blob/3.5.12/src/main/java/org/springframework/data/web/config/SpringDataJacksonConfiguration.java#L140-L141))                                                                                                                                                                                                                                              |
| PostgreSQL의 행 생성자 비교                                | PostgreSQL에서 keyset을 쓸 때. MySQL과 달리 인덱스 범위로 쓰인다고 알려져 있다([Markus Winand, Use The Index, Luke](https://use-the-index-luke.com/sql/partial-results/fetch-next-page), 재지 않았다)                                                                                                                                                                                                                                                                                                                                                                                                          |
| `prefer_ordering_index` 등 옵티마이저 스위치               | `LIMIT`이 붙으면 계획이 바뀌어 느려지는 쿼리를 만났을 때([MySQL 8.0 Switchable Optimizations](https://dev.mysql.com/doc/refman/8.0/en/switchable-optimizations.html#optflag_prefer-ordering-index))                                                                                                                                                                                                                                                                                                                                                                                                            |

**이 노트가 확인하지 못한 것**

- **실제 네트워크와 디스크.** 앱과 DB가 같은 맥에 있고, 테이블 전체가 버퍼 풀에 들어 있었다. 버퍼 풀을 테이블의 1/7로 줄인 검토 실측(4절 지연 조인 끝)은 결론을 바꾸지 않고 더 강하게 했다. OrbStack VM의 디스크라 실제 디스크 · 네트워크 스토리지는 더 느릴 것이다(추론).
- **옵티마이저가 통계로 계획을 바꾸는 경우.** 6절 정렬 키 실험은 파라미터 개수로 계획이 바뀌는 경우만 쟀다. 같은 쿼리의 계획이 통계 변화로 바뀌는 때는 재지 않았다.
- **정렬 조각 병합에서 순서가 바뀌는 이유.** 같은 `OFFSET + LIMIT`면 같고 다르면 다르다는 것까지 봤다. 정렬 구현 안에서 왜 그 순서가 되는지는 닫지 못했다.
- **동시 요청.** 뒤 페이지 요청 여럿이 한꺼번에 올 때 다른 요청이 얼마나 느려지는지는 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서
- 실험 코드: [`src/page/java/com/example/demo/notes/page/`](../../../src/page/java/com/example/demo/notes/page/README.md)
- 관련: [MySQL 튜닝 labs/01 4절](../mysql-query-tuning/labs/01-explain.md#4-일한-양을-세는-법--handler-카운터) — Handler 카운터 · [JPA 노트 7-1절](../jpa/concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징) — fetch join과 페이징 · [MyBatis 노트 4-3절](../mybatis/concept.md#4-3-조인--limit은-주문을-자른다) — 조인 + `LIMIT`

**이전 / 다음**

- 이전: [MySQL 8 쿼리 튜닝](../mysql-query-tuning/concept.md) — 부모 노트. 실행 계획 · 인덱스. 목차에서는 그 아래 심화 [쓰기 경로](../write-path/concept.md)가 먼저 나온다. 1년 차 범위 밖이라 건너뛰어도 된다
- 다음: [DDL — 메타데이터 락 대기열](../ddl/concept.md) — 같은 줄기의 다음 기본 노트

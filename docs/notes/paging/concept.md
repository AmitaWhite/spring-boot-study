# 페이지를 넘길수록 느려질 때 — OFFSET · keyset · 중복과 누락 · COUNT

> **실무 노트** — [MySQL 쿼리 튜닝 노트](../mysql-query-tuning/concept.md)의 실행 계획 · 커버링 인덱스가 목록 API에서 **사고로 터지는 장면**을 판다. 바탕은 [labs/01 4절](../mysql-query-tuning/labs/01-explain.md#4-일한-양을-세는-법--handler-카운터)(Handler 카운터로 읽은 행 세기)과 [labs/02 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다)(커버링 인덱스)이다. 1년 차 추천 경로에는 없다. 목록 · 게시판 · 검색 결과 API를 만들거나 리뷰할 때, 또는 "뒤 페이지가 느리다", "같은 글이 두 번 보인다"는 말을 들었을 때 본다.

게시판 목록 API를 `LIMIT 20 OFFSET ?`로 만들었다. 1페이지는 2ms다. 3만 페이지째도 2ms일까?
`OFFSET`을 버리고 "앞 페이지 마지막 글보다 오래된 것"을 묻도록 바꿨다. `WHERE (created_at, id) < (?, ?)`라고 썼다. 이것으로 빨라질까?
작성 시각순으로 정렬한 목록을 넘기는데, 앞 페이지에서 본 글이 다음 페이지에 또 나온다. 그사이에 새 글은 없었다. 왜일까?
Spring Data JPA의 `Page<T>`를 돌려주는 메서드를 하나 불렀다. DB에는 쿼리가 몇 개 갈까? 그중 무엇이 가장 비쌀까?

모두 **페이지 하나를 만들려고 DB가 실제로 몇 행을 거치는가**의 문제다. 쿼리 문장만 봐서는 답이 안 나온다. 이 노트는 MySQL 서버 쪽에서 센다. 쿼리 한 번이 거친 행은 세션 상태 변수 `Handler_read_*`의 차이로, 실행 계획은 `EXPLAIN` · `EXPLAIN ANALYZE`로, Spring Data가 보낸 SQL은 general log(서버가 받은 문장을 그대로 남기는 로그)로 본다.

실무와의 거리: 다섯 장면 모두 목록 API에서 바로 만난다. 가져갈 것은 넷이다. 뒤 페이지가 느린 이유를 읽은 행 수로 말하는 법(3절). 고치는 두 방법의 효과와 한계(4 · 5절). 정렬 키에 무엇을 더해야 페이지가 겹치지 않는지(6 · 7절). `Page`와 `Slice` 중 무엇을 고르나(8절).

나눠 읽는 예: **1일차** 1 ~ 5절, **2일차** 6 ~ 10절. 명령 하나가 몇 초 ~ 3분 걸린다(6절이 가장 길다).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/page`](../../../src/page/java/com/example/demo/notes/page/README.md). 용어가 막히면 [용어집 데이터베이스](../basics/glossary.md#데이터베이스)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [MySQL 튜닝 labs/02 1 · 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다) **(가장 중요)** — 테이블은 PK 순서의 B+Tree이고, 보조 인덱스에는 PK가 들어 있다. 보조 인덱스만으로 답하면 테이블에 가지 않는다(커버링). 3 · 4절이 이 그림 위에 선다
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

읽기 전에 아래 질문에 답을 적는다. 숫자 하나, 단어 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [10절](#10-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. `ORDER BY id LIMIT 20 OFFSET 990000`에서 서버가 거치는 행은? ① 20 ② 약 99만 ③ 100만 전부 (3절)
2. 같은 `OFFSET`이라도 PK 순서와 보조 인덱스 순서 중 어느 쪽이 더 느릴까? 왜? (3절)
3. 지연 조인으로 바꾸면 뒤 페이지에서 거치는 행이 20개 근처로 줄까? (4절)
4. `WHERE (created_at, id) < (?, ?)`는 `(board_id, created_at)` 인덱스의 범위 읽기로 쓰일까? (5절)
5. keyset으로 "37페이지로 바로 가기" 버튼을 만들 수 있을까? (5절)
6. 같은 `created_at`이 많은 열로만 정렬해 50페이지를 넘기면 중복이 생길까? ① 늘 0 ② 실행 계획에 따라 다르다 ③ 늘 생긴다 (6절)
7. 같은 쿼리 · 같은 페이지를 두 번 요청하면 두 번 다 같은 순서일까? (6절)
8. 1페이지를 본 뒤 새 글 3개가 들어오고 2페이지를 요청하면, `OFFSET` 방식에서 무엇이 보일까? keyset이면? (7절)
9. 60만 행 게시판에서 `COUNT(*)`는 목록 1페이지보다 몇 배 느릴까? ① 비슷 ② 약 5배 ③ 50배 넘게 (8절)
10. `Page<T>`를 돌려주는 메서드 한 번에 SELECT는 몇 개? `Slice<T>`면? (8절)

---

## 2. 실험 데이터 — 게시판 다섯, 100만 행

`posts` 한 테이블이다. 행은 산술식으로 만들어 언제 만들어도 같다(`DataLab.java`).

```sql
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
-- (1) PK 순서: 클러스터드 인덱스를 앞에서부터
SELECT * FROM posts ORDER BY id LIMIT 20 OFFSET n;
-- (2) 보조 인덱스 순서: 게시판 1의 최신 글부터
SELECT * FROM posts WHERE board_id = 1
 ORDER BY created_at DESC LIMIT 20 OFFSET n;
```

"읽은 행" 칸은 쿼리 하나 앞에서 `FLUSH STATUS`로 내 세션 카운터를 0으로 만들고, 쿼리 뒤에 `SHOW SESSION STATUS LIKE 'Handler_read%'`로 읽은 값이다. 세션 값이라 다른 연결이 섞이지 않는다. `key`는 인덱스에서 첫 위치를 찾은 횟수, `next` · `prev`는 인덱스를 따라 다음 · 이전 항목으로 간 횟수다.

> **예측.** 두 가지를 적는다. ① (1)에서 `n = 990000`일 때 `Handler_read_next`는 20 근처일까, 99만 근처일까? ② 같은 `n`에서 (2)는 (1)보다 빠를까, 느릴까? 몇 배쯤일까?

```bash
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
- 같은 10만 행을 버려도 (2)가 (1)보다 3.6 ~ 3.8배 느렸다(130 ~ 133 ÷ 35 ~ 36ms). (1)은 테이블 자체(클러스터드 인덱스)를 순서대로 읽는다. (2)는 보조 인덱스 항목마다 PK로 **테이블에 한 번 더 가서** 행 전체를 꺼낸다. 버릴 행인데도 그렇다. 이 차이는 4절에서 확인한다.

</details>

**왜 버릴 행까지 읽나.** `LIMIT` · `OFFSET`은 MySQL 서버 층(SQL 층)이 처리한다. 스토리지 엔진(InnoDB)은 인덱스 순서대로 행을 넘겨줄 뿐, "몇 번째인가"를 모른다. 그래서 서버는 엔진에게서 행을 하나씩 받아 세다가 `n`개가 지나야 내보내기 시작한다(`Limit/Offset` 노드 아래 `rows=100020`). B+Tree에는 "n번째 항목"으로 바로 가는 길이 없다(추론: InnoDB 인덱스 페이지에는 하위 트리의 행 수가 적혀 있지 않다).

실무 감각: 사용자가 마지막 페이지 버튼을 누르거나, 크롤러가 `?page=30000`을 부르면 이 1초가 난다. 그런 요청이 동시에 몇 개만 와도 DB CPU를 차지한다.

---

## 4. 지연 조인 — 건너뛰기를 인덱스에서

3절 (2)의 비용 대부분은 **버릴 행의 테이블 방문**이었다. 그렇다면 건너뛰기는 PK만 담긴 보조 인덱스에서 하고, 행 전체는 남은 20개만 읽으면 된다. 이것이 **지연 조인**(deferred join)이다. 안쪽 쿼리가 `id`만 고르면 보조 인덱스만으로 답할 수 있다. 이렇게 인덱스만으로 답하는 것을 **커버링 인덱스**(covering index)라 한다. 보조 인덱스에는 PK(`id`)가 늘 들어 있기 때문이다([labs/02 2절](../mysql-query-tuning/labs/02-innodb-index.md#2-커버링-인덱스--테이블에-안-간다)).

```sql
SELECT p.* FROM posts p
  JOIN (SELECT id FROM posts WHERE board_id = 1
         ORDER BY created_at DESC LIMIT 20 OFFSET n) t
    ON t.id = p.id
 ORDER BY p.created_at DESC, p.id DESC;
```

바깥 `ORDER BY`는 지울 수 없다. 조인 결과의 순서는 보장되지 않는다. 안쪽 쿼리의 같은 초끼리 순서(인덱스 안에서는 id 역순)를 바깥에서도 지키려고 `p.id DESC`를 더했다. 실험은 결과 20행의 id가 3절 결과와 같은지도 확인한다. PK 순서인 3절 (1)도 같은 꼴로 바꿔 잰다.

> **예측.** ① 지연 조인에서 `n = 590000`일 때 `Handler_read_prev`는 20 근처로 줄까, 59만 근처 그대로일까? ② 3절 (1) PK 순서 쿼리를 지연 조인으로 바꾸면 빨라질까? PK 순서는 이미 테이블을 직접 읽는다.

```bash
./gradlew -q pageLab -Pscenario=deferred
```

<details>
<summary>답 펼치기</summary>

```text
## (1) 보조 인덱스 순서 — 3절 (2)를 지연 조인으로
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       2.4 / 2.4 / 2.0       같다        key=21 prev=19 rnd_next=21
10000   5.0 / 5.0 / 5.0       같다        key=21 prev=10019 rnd_next=21
100000  29.6 / 30.8 / 29.8    같다        key=21 prev=100019 rnd_next=21
300000  84.8 / 94.9 / 82.8    같다        key=21 prev=300019 rnd_next=21
500000  138 / 173 / 140       같다        key=21 prev=500019 rnd_next=21
590000  179 / 164 / 175       같다        key=21 prev=590019 rnd_next=21

## (2) PK 순서 — 3절 (1)을 지연 조인으로
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       1.8 / 1.9 / 1.5       같다        first=1 key=21 next=19 rnd_next=21
10000   3.0 / 2.9 / 2.9       같다        first=1 key=21 next=10019 …
100000  19.4 / 18.8 / 19.0    같다        first=1 key=21 next=100019 …
500000  85.4 / 86.4 / 88.2    같다        first=1 key=21 next=500019 …
990000  180 / 177 / 169       같다        first=1 key=21 next=990019 …
```

(`…`은 `rnd_next=21`. 칸이 넘쳐 줄였다. 두 번 돌렸고 이것은 두 번째다. 첫 번째는 59만에서 161 ~ 170ms, 99만에서 170 ~ 180ms였다.) 안쪽 쿼리의 계획은 `Covering index lookup on posts using idx_board_created (board_id=1) (reverse) (rows=100020)`이다. 테이블은 바깥에서 `Single-row index lookup on p using PRIMARY`로 20번만 갔다(`key=21` = 안쪽 1 + 바깥 20, `rnd_next=21` = 안쪽 결과 임시 테이블 읽기).

| n       | 3절 (2)     | 지연 조인     | 배     |
| ------- | ----------- | ------------- | ------ |
| 100,000 | 130 ~ 133ms | 29.6 ~ 30.8ms | 약 4.4 |
| 590,000 | 956 ~ 976ms | 164 ~ 179ms   | 약 5.6 |

| n       | 3절 (1)       | 지연 조인     | 배     |
| ------- | ------------- | ------------- | ------ |
| 100,000 | 35.3 ~ 36.3ms | 18.8 ~ 19.4ms | 약 1.9 |
| 990,000 | 328 ~ 336ms   | 169 ~ 180ms   | 약 1.9 |

- **읽은 행은 그대로 `n + 20`이다.** 지연 조인은 건너뛰기를 없애지 않는다. 한 행을 건너뛰는 값을 싸게 만들 뿐이다. 그래서 시간은 여전히 `n`에 비례한다.
- PK 순서도 약 1.9배 빨라졌다. 테이블 방문은 원래 없었는데도 그렇다. 안쪽 `SELECT id`는 버릴 행에서 `id` 한 칸만 꺼내고, `SELECT *`는 150자 본문까지 모든 칸을 서버 층으로 옮긴다. 그 옮기는 값이 줄어든 것으로 본다(추론, 칸 단위로는 재지 않았다).

</details>

지연 조인은 쿼리만 바꾸면 되고, 화면의 "페이지 번호"를 그대로 둘 수 있다. 대신 뒤 페이지는 여전히 느려진다. 59만 행을 넘기는 데 0.16 ~ 0.18초면, 600만 행 게시판에서는 1초대다(추론, 비례로 계산).

---

## 5. keyset — 건너뛰지 않고 이어서 읽기

건너뛰기를 아예 없애려면 질문을 바꾼다. "앞에서 n개를 지나간 다음 20개"가 아니라 **"앞 페이지 마지막 글보다 뒤에 오는 20개"**를 묻는다. 앞 페이지 마지막 행의 정렬 키 값(커서)을 다음 요청에 실어 보낸다. 이것을 **keyset 페이징**(seek 방식, "no offset"이라고도 부른다)이라 한다. 인덱스에서 커서 위치를 바로 찾고 거기서부터 20개만 읽는다는 생각이다.

커서는 `(created_at, id)` 둘이다. `created_at`만으로는 같은 초에 글이 여럿이라 "그 글 다음"을 가리킬 수 없다(이유는 6절). 같은 뜻의 조건을 세 꼴로 쓴다.

```sql
-- A: 행 생성자(row constructor) 비교. 괄호로 묶은 값 여러 개를 한 번에 비교한다
WHERE board_id = 1 AND (created_at, id) < (?, ?)
-- B: OR로 풀어 쓴 꼴
WHERE board_id = 1 AND (created_at < ? OR (created_at = ? AND id < ?))
-- C: B 앞에 범위 조건을 하나 더 쓴 꼴
WHERE board_id = 1 AND created_at <= ? AND (created_at < ? OR id < ?)
-- 셋 다 뒤에
ORDER BY created_at DESC, id DESC LIMIT 20
```

세 꼴은 같은 행을 고른다. A가 가장 짧고 읽기 쉽다. `(a, b) < (x, y)`는 "a < x이거나, a = x이면서 b < y"라는 뜻이다(사전순 비교). 실험은 3절 (2)의 `n`번째 자리에 해당하는 커서를 미리 구해 두고, 세 꼴이 `OFFSET n`과 같은 20행을 돌려주는지와 거친 행을 잰다.

> **예측.** `n = 590000` 자리의 커서로 세 꼴을 돌린다. 1 ~ 2ms에 끝나는 것은? ① 셋 다 ② B · C만 ③ A만. 근거를 하나 적는다(EXPLAIN의 `type` 칸에 무엇이 나올지).

```bash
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
10000   A   15.7 / 15.3 / 15.5  같다          key=1 prev=10019
10000   B   1.7 / 1.6 / 1.7     같다          key=2 prev=19
10000   C   1.7 / 1.5 / 1.4     같다          key=1 prev=19
100000  A   137 / 135 / 130     같다          key=1 prev=100019
100000  B   1.9 / 1.9 / 1.8     같다          key=2 prev=19
100000  C   1.5 / 1.3 / 1.3     같다          key=1 prev=19
500000  A   795 / 832 / 793     같다          key=1 prev=500019
500000  B   2.1 / 1.5 / 1.8     같다          key=2 prev=19
500000  C   1.4 / 1.4 / 2.1     같다          key=1 prev=19
590000  A   975 / 976 / 974     같다          key=1 prev=590019
590000  B   1.6 / 1.7 / 1.5     같다          key=2 prev=19
590000  C   1.4 / 1.4 / 1.3     같다          key=1 prev=19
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

- **A(행 생성자)는 범위 읽기로 쓰이지 않았다.** 인덱스는 `board_id = 1`까지만 쓰고(`ref`), 게시판 1의 맨 앞(최신)부터 거꾸로 읽으며 한 행씩 조건을 걸렀다. 거친 행이 `OFFSET`과 똑같이 `n + 20`이고, 시간도 3절 (2)와 같다(590000에서 974 ~ 976ms 대 956 ~ 976ms). 결과는 맞으니 기능 테스트로는 못 잡는다.
- B · C는 `range`로 커서 위치를 바로 찾았다. 어느 `n`에서든 20행만 거쳐 1.3 ~ 2.1ms였다. B의 `key=2`는 OR의 두 범위를 각각 찾아서로 보인다(추론, 계획의 `over (…) OR (…)`가 범위 둘이다).
- MySQL 8.0 문서(Row Constructor Expression Optimization)도 같은 꼴의 예(`c1 = 1 AND (c2, c3) > (1, 1)`)에서 앞 열만 인덱스로 쓰인다고 보이고, OR로 풀어 쓰라고 권한다.
- PK 순서의 keyset(`WHERE id > ? ORDER BY id LIMIT 20`)은 n = 1만 ~ 99만에서 모두 `next=19`, 1.0 ~ 1.8ms였다(99만의 첫 회 7.0ms 하나만 튀었다).

</details>

**keyset으로 못 하는 것.** keyset은 "다음 · 이전"만 안다. 37페이지로 바로 가려면 36페이지의 마지막 행을 알아야 하는데, 그것을 알려면 앞을 다 읽어야 한다. 그래서 페이지 번호 줄과 "마지막 페이지" 버튼을 둘 수 없다. 무한 스크롤 · "더 보기" · 모바일 피드 · 내보내기 배치처럼 순서대로만 넘기는 화면에 맞는다. 페이지 번호가 꼭 필요하면 지연 조인으로 뒤 페이지를 싸게 하고, 갈 수 있는 페이지 수에 상한을 둔다(9절).

커서를 응답에 실을 때는 `created_at`과 `id`를 둘 다 담는다. 정렬 기준이 바뀌면(인기순 등) 커서의 열과 인덱스도 바뀐다.

---

## 6. 정렬 키가 유일하지 않으면

3 ~ 5절의 정렬에는 늘 인덱스가 있었다. 이번에는 같은 값이 많은 열(`created_at`)로**만** 정렬하고, 앞 1,000행을 페이지로 넘기며 id를 모은다. 중복은 두 번 이상 나온 id 수, 누락은 `(created_at DESC, id DESC)` 상위 1,000행 가운데 한 번도 안 나온 id 수다.

| 계획 이름               | 쿼리                                                                                       |
| ----------------------- | ------------------------------------------------------------------------------------------ |
| 게시판 1, created_at 만 | `WHERE board_id = 1 ORDER BY created_at DESC LIMIT size OFFSET k` (인덱스를 거꾸로 읽는다) |
| 게시판 1, 인덱스 끔     | 같은 쿼리에 `IGNORE INDEX (idx_board_created)`. 실행 계획만 바뀐다                         |
| 전체, created_at 만     | `ORDER BY created_at DESC LIMIT size OFFSET k` (정렬에 쓸 인덱스가 없다)                   |
| … + id                  | 위 쿼리의 `ORDER BY`에 `, id DESC`를 더한 것                                               |

`IGNORE INDEX`는 실험용이다. 실제로는 옵티마이저가 통계를 보고 같은 쿼리의 계획을 바꿀 수 있다. 이 실험은 그때 무엇이 달라지는지를 흉내 낸다.

> **예측.** "게시판 1, 인덱스 끔"을 size 20으로 50페이지 넘긴다. 중복은? ① 0 ② 1 ~ 10개 ③ 100개 넘게. 같은 쿼리를 인덱스를 쓰는 계획으로 넘기면?

```bash
./gradlew -q pageLab -Pscenario=ties
```

<details>
<summary>답 펼치기</summary>

약 3분 걸렸다. 인덱스를 못 쓰는 계획은 페이지마다 100만 행을 다시 정렬한다. 경우를 조금 달리해 두 번 돌렸고, 겹치는 경우의 중복 · 누락 수는 두 번 다 같았다.

```text
계획                        size  중복  누락  예
게시판 1, created_at 만     10    0     0
게시판 1, created_at 만     20    0     0
게시판 1, created_at 만     50    0     0
게시판 1, 인덱스 끔         10    13    15    id 999686 → [19, 20]페이지
게시판 1, 인덱스 끔         20    5     7     id 999701 → [9, 10]페이지
게시판 1, 인덱스 끔         50    2     4     id 999834 → [2, 3]페이지
게시판 1, 인덱스 끔, + id   20    0     0
전체, created_at 만         20    0     0
전체, created_at 만         25    30    30    id 999525 → [19, 20]페이지
전체, + id                  25    0     0
```

계획: 인덱스를 쓰면 `ref | idx_board_created | Backward index scan`, 끄면 `ALL | Using where; Using filesort`(전체 읽기 + 정렬)다.

- **같은 쿼리인데 실행 계획에 따라 중복이 0개도, 13개도 됐다.** 인덱스를 거꾸로 읽는 계획은 같은 초 안에서도 늘 인덱스 순서(id 역순)라 겹치지 않았다. 정렬(filesort) 계획에서는 페이지마다 같은 초의 순서가 달라져, 한 글이 9 · 10페이지에 둘 다 나오고 다른 글은 어디에도 안 나왔다.
- **page size(`LIMIT`)에 따라서도 달랐다**(13 · 5 · 2개).
- `id DESC`를 더하면 모든 계획에서 0이었다.
- "전체" size 20이 0인 것은 데이터의 우연이다. 1초에 정확히 10행이라 20행 경계가 같은 초 묶음을 자르지 않는다. 경계가 묶음을 자르는 size 25에서는 30개가 겹쳤다. 동률 묶음이 **페이지 경계에 걸칠 때만** 사고가 난다.
- 누락이 중복보다 2개 많은 줄은 1,000번째와 1,001번째 행이 같은 초여서다. 정답 집합 경계에서도 같은 일이 일어난 것이다.

같은 페이지를 두 번 요청하면(전체, size 20, 1 ~ 10페이지) 10페이지 모두 두 번 다 같은 순서였다. 그래서 새로 고침으로는 재현이 안 된다. 순서가 바뀐 것은 `LIMIT` · `OFFSET`이 달라질 때다.

```text
LIMIT 20 OFFSET 20       : [999977, 999979, 999972, 999971, 999974, …
LIMIT 1000 의 21 ~ 30번째: [999971, 999972, 999973, 999974, 999975, …
```

같은 21 ~ 30번째 자리인데 순서가 다르다. 옵티마이저 트레이스(`optimizer_trace`)에는 `"filesort_priority_queue_optimization": {"limit": 40, "chosen": true}`가 찍혔다. `LIMIT 20 OFFSET 20`이면 정렬 전체 대신 상위 40개만 담는 우선순위 큐(힙)로 고른다. 큐 크기가 `OFFSET + LIMIT`라서 페이지마다 다르다. 힙은 같은 값끼리 순서를 지키지 않으니(불안정 정렬), 큐 크기가 바뀌면 같은 초 안의 순서도 바뀐다(추론: 트레이스로는 큐를 골랐다는 것까지만 봤다).

</details>

MySQL 8.0 문서(LIMIT Query Optimization)는 이렇게 적는다. `ORDER BY` 값이 같은 행은 서버가 아무 순서로나 돌려줄 수 있고, 실행 계획에 따라 다르게 돌려줄 수 있다. `LIMIT`도 계획을 바꾸는 요인이다. 해결도 문서에 있다. 순서가 정해지도록 `ORDER BY`에 유일한 열(예: `id`)을 더한다.

실무 규칙: **페이징하는 `ORDER BY`의 마지막에는 유일한 열을 둔다.** 인덱스도 그 순서를 따르게 만든다. InnoDB 보조 인덱스는 끝에 PK를 품고 있어서, `(board_id, created_at)` 인덱스로 `ORDER BY created_at DESC, id DESC`도 정렬 없이 읽힌다(5절의 계획에 `filesort`가 없다).

---

## 7. 넘기는 사이에 글이 들어오면

6절은 데이터가 그대로일 때의 사고다. 이번에는 정렬을 `(created_at DESC, id DESC)`로 고정하고, 사용자가 1페이지를 본 뒤 **다른 연결**이 쓰고 지운다. 연결 A가 읽는 사용자, 연결 B가 다른 사용자다. B는 자동 커밋이다.

1. A가 게시판 1의 1페이지(20행)를 읽는다.
2. B가 게시판 1에 새 글 3개를 쓴다. 또는 A가 본 1페이지의 5번째 글을 지운다.
3. A가 2페이지를 읽는다. `OFFSET 20`으로 한 번, 1페이지 마지막 행을 커서로 쓴 keyset으로 한 번.

실험은 끝나면 데이터를 되돌린다.

> **예측.** ① `OFFSET` 방식에서 새 글 3개 뒤의 2페이지 첫 3개는 무엇일까? ② 1페이지 글 하나가 지워진 뒤라면 2페이지에서 무엇이 달라질까? ③ keyset이면 두 경우에 무엇이 보일까?

```bash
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
SELECT * FROM posts WHERE board_id = ?
 ORDER BY created_at DESC LIMIT 20;              -- 목록 1페이지
SELECT COUNT(*) FROM posts WHERE board_id = ?;   -- 건수
```

다음으로 Spring Data JPA 리포지토리에 반환 타입만 다른 메서드 둘을 두고, 서버가 받은 SQL을 general log로 본다.

```java
public interface PostRepository extends JpaRepository<Post, Long> {
    Page<Post> findByBoardId(int boardId, Pageable pageable);
    Slice<Post> findSliceByBoardId(int boardId, Pageable pageable);
}
```

`Page<T>`는 목록과 전체 건수 · 전체 페이지 수를 준다. `Slice<T>`는 목록과 "다음 페이지가 있나"(`hasNext()`)만 준다.

> **예측.** 두 가지를 적는다. (가) 게시판 1(60만 행)에서 `COUNT(*)`는 목록 1페이지보다 몇 배 느릴까? ① 비슷 ② 약 5배 ③ 50배 넘게. (나) `findByBoardId(1, PageRequest.of(0, 20))` 한 번에 서버가 받는 SELECT는 몇 개? `findSliceByBoardId`는?

```bash
./gradlew -q pageLab -Pscenario=count
./gradlew -q pageLab -Pscenario=spring
```

<details>
<summary>답 펼치기</summary>

```text
게시판(행 수)   목록 ms             건수 ms               건수의 읽은 행
5 (1000)        2.3 / 2.4 / 1.9     1.3 / 1.2 / 1.2       key=1 next=1000
4 (9000)        2.2 / 2.0 / 2.0     2.8 / 2.5 / 2.4       key=1 next=9000
3 (90000)       1.7 / 1.5 / 1.4     16.1 / 15.7 / 15.7    key=1 next=90000
2 (300000)      2.0 / 2.0 / 1.9     49.0 / 52.7 / 49.3    key=1 next=300000
1 (600000)      1.8 / 1.7 / 1.6     95.3 / 96.0 / 96.5    key=1 next=600000
전체 (1000000)  -                   138 / 136 / 139       first=1 key=1 next=…
```

(시간은 예열 1회 뒤 3회.) 건수의 계획은 `ref | idx_board_created | Using index`(커버링)다. 그래도 **게시판의 모든 행을 센다**(`next` = 행 수). 목록 1페이지는 게시판 크기와 상관없이 2ms 안팎인데, 건수는 행 수에 비례했다. 게시판 1에서 53 ~ 60배다(95.3 ~ 96.5 ÷ 1.6 ~ 1.8ms). InnoDB는 MVCC(트랜잭션마다 보이는 행이 다른 구조) 때문에 행 수를 따로 들고 있지 않는다. 그래서 `COUNT(*)`는 매번 센다(MySQL 문서의 설명, 이 노트는 행 수 카운터가 없다는 것을 따로 확인하지 않았다).

Spring Data(서버가 받은 문장, `posts`가 든 것만. 열 목록 6개는 줄였다):

```text
## (1) Page — findByBoardId(1, PageRequest.of(0, 20, createdAt DESC))
결과: 내용 20행 · getTotalElements()=600000 · getTotalPages()=30000
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1
    order by p1_0.created_at desc limit 20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=1

## (2) Slice — findSliceByBoardId(1, PageRequest.of(0, 20, createdAt DESC))
결과: 내용 20행 · hasNext()=true (Slice 에는 전체 건수가 없다)
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1
    order by p1_0.created_at desc limit 21
```

| 페이지 (게시판 1)     | `Page` ms     | `Slice` ms    |
| --------------------- | ------------- | ------------- |
| 0 (OFFSET 0)          | **114 ~ 116** | **5.0 ~ 6.5** |
| 5000 (OFFSET 100000)  | 241 ~ 246     | 135 ~ 136     |
| 25000 (OFFSET 500000) | 892 ~ 899     | 784 ~ 785     |

(리포지토리 호출 한 번의 시간, 예열 1회 뒤 3회, general log는 끄고 쟀다.)

- `Page`는 목록 + `count` **SELECT 2개**, `Slice`는 **1개**다. `Slice`는 `size + 1` = 21행을 달라고 해서, 21번째가 오면 다음이 있다고 판단한다.
- 첫 페이지에서 `Page`의 시간 대부분은 count였다. 뒤 페이지로 가면 `OFFSET` 비용이 커져 둘의 차이(약 110ms = count 한 번)는 그대로인데 비율이 줄었다.
- 정렬은 `created_at desc` 하나다. `Sort.by("createdAt")`만 넘기면 6절의 동률 문제가 그대로 생긴다. `Sort.by(desc("createdAt"), desc("id"))`로 넘긴다.

</details>

**count를 건너뛰는 경우.** `Page`가 늘 count를 보내지는 않는다. 같은 실험의 (3) ~ (5)다.

```text
## (3) 마지막 페이지가 덜 찼을 때 — 게시판 5(1000행), PageRequest.of(33, 30)
결과: 내용 10행 · getTotalElements()=1000
  select … where p1_0.board_id=5 order by p1_0.created_at desc limit 990,30
## (4) 첫 페이지가 덜 찼을 때 — 글이 없는 게시판 9, PageRequest.of(0, 20)
결과: 내용 0행 · getTotalElements()=0
  select … where p1_0.board_id=9 order by p1_0.created_at desc limit 20
## (5) 끝을 넘은 페이지 — 게시판 5(1000행), PageRequest.of(60, 20)
결과: 내용 0행 · getTotalElements()=1000
  select … where p1_0.board_id=5 order by p1_0.created_at desc limit 1200,20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=5
```

이 규칙은 Spring Data Commons 3.5.12의 `PageableExecutionUtils.getPage` 소스에 있다(줄였다).

```java
if (isPartialPage(content, pageable)) {          // 내용이 size보다 적다
    if (isFirstPage(pageable))                    // 첫 페이지면
        return new PageImpl<>(content, pageable, content.size());
    else if (!content.isEmpty())                  // 뒤 페이지인데 몇 행 있으면
        return new PageImpl<>(content, pageable,
                pageable.getOffset() + content.size());
}
return new PageImpl<>(content, pageable, totalSupplier.getAsLong());
```

내용이 덜 찼으면 전체 건수를 계산할 수 있으니 count를 건너뛴다. 끝을 넘어 내용이 0행인 뒤 페이지는 계산할 수 없어 count를 보낸다(5). 그러니 **count를 건너뛰는 것은 작은 결과뿐**이다. 큰 게시판의 꽉 찬 페이지는 매번 count를 보낸다.

고르는 법: "더 보기"나 무한 스크롤이면 `Slice`. 페이지 번호가 꼭 필요하면 `Page`를 쓰되, 큰 테이블이면 count를 줄이는 방법(건수 캐시, "10,000+"처럼 상한까지만 세기, 별도 집계 테이블)을 PR에서 묻는다. 이 노트는 그 방법들을 재지 않았다.

---

## 9. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** 내 DB에서 목록 쿼리 하나에 `FLUSH STATUS` → 쿼리 → `SHOW SESSION STATUS LIKE 'Handler_read%'`를 돌려, `OFFSET`을 키울 때 읽은 행이 `n + size`로 느는 것을 보인다(3).
- [ ] 보조 인덱스 순서의 목록 쿼리를 **노트를 닫고** 지연 조인으로 다시 쓰고, 결과 id가 원래 쿼리와 같은지 확인한다(4).
- [ ] `(created_at, id) < (?, ?)` 커서 조건을 `EXPLAIN`으로 보고 `ref`면 OR 꼴로 다시 써서 `range`가 되게 한다(5).
- [ ] 동률이 있는 정렬에서 페이지 경계에 같은 값이 걸칠 때만 중복이 생기는 이유를, 6절 "전체" size 20과 25의 차이로 설명한다(6).
- [ ] `Page`가 count를 보내는 경우와 건너뛰는 경우를 `PageableExecutionUtils` 소스로 짚는다(8).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                            | 물어볼 것                                                                                                                       |
| --------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| `ORDER BY created_at DESC LIMIT ? OFFSET ?`                     | 정렬 키가 유일한가? `, id DESC`를 더했나? 인덱스도 그 순서인가?(6)                                                              |
| `Sort.by("createdAt")` · `@PageableDefault(sort = "createdAt")` | 동률이면 페이지가 겹친다. 마지막에 `id`를 더하나?(6, 8)                                                                         |
| 게시판 · 검색 목록의 `OFFSET` 페이징                            | 페이지 번호에 상한이 있나? 웹 인자 해석기는 음수 page를 0으로, size를 최대 2000으로 막지만 page 상한은 없다(소스, 3)            |
| 페이지 번호가 필요 없는 피드 · "더 보기"                        | keyset이나 `Slice`로 되나?(5, 8)                                                                                                |
| keyset 커서 조건 `(a, b) < (?, ?)`                              | `EXPLAIN`의 `type`이 `range`인가? `ref`면 OFFSET만큼 읽는다(5)                                                                  |
| 커서에 `created_at`만 담음                                      | 같은 시각의 글이 여럿이면 다음 페이지에서 빠진다. `id`도 담나?(5, 6)                                                            |
| 큰 테이블의 `Page<T>`                                           | count가 목록보다 비싸다. 전체 건수가 꼭 필요한가? `Slice`나 상한 count는?(8)                                                    |
| 전체를 훑는 배치가 `OFFSET`으로 넘김                            | 도는 동안 행이 지워지거나 정렬 키가 바뀌면 건너뛰거나 두 번 처리한다. `WHERE id > ?`로 넘기나?(7)                               |
| MyBatis `LIMIT ${offset}, ${size}`                              | `#{}`로 쓰나? 숫자 칸이라도 `${}`는 문자열을 그대로 붙인다([MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나)) |
| 서비스 코드의 `PageRequest.of(page - 1, size)`                  | 1페이지 아래 값이 오면 `IllegalArgumentException`이다(page < 0, 소스). 컨트롤러에서 막나?                                       |
| 컬렉션 fetch join + 페이징                                      | 메모리에서 자른다([JPA 노트 7-1절](../jpa/concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징))                         |

---

## 10. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. `OFFSET 990000`은 99만 20행을 거쳤다(`Handler_read_next=990019`). 서버는 앞에서부터 세며 지나간다. 시간도 `n`에 비례했다(2.1 ~ 2.8ms → 328 ~ 336ms, 예열 뒤 3회).
2. 보조 인덱스 순서가 PK 순서보다 같은 `n`에서 3.6 ~ 3.8배 느렸다. 버릴 행마다 테이블에 한 번 더 간다. 게시판 1의 59만 번째는 956 ~ 976ms.
3. 지연 조인은 거친 행을 줄이지 않았다(그대로 `n + 20`). 테이블 방문만 20번으로 줄여 약 4.4 ~ 5.6배 빨라졌다. PK 순서도 약 1.9배 빨라졌다(추론: 버릴 행에서 옮기는 칸이 줄어서).
4. 행 생성자 `(created_at, id) < (?, ?)`는 `ref`로 쓰여 `OFFSET`과 똑같이 `n + 20`행을 거쳤다(59만 자리 974 ~ 976ms). OR로 풀어 쓴 꼴은 `range`, 어느 자리든 20행 · 1.3 ~ 2.1ms.
5. keyset은 다음 · 이전만 안다. 37페이지로 바로 가려면 앞을 다 읽어야 한다.
6. 동률이 많은 열로만 정렬하면 실행 계획에 따라 달랐다. 인덱스를 읽는 계획은 0, 정렬(filesort) 계획은 size 10 · 20 · 50에서 중복 13 · 5 · 2개. 경계가 동률 묶음을 자를 때만 생긴다. `id`를 더하면 모두 0.
7. 같은 페이지를 두 번 요청하면 같았다(10/10). 순서는 `LIMIT` · `OFFSET`이 바뀔 때 달라졌다(우선순위 큐 크기 = `OFFSET + LIMIT`).
8. `OFFSET`은 새 글 3개 뒤에 1페이지 끝 3개를 2페이지에서 또 보였고, 삭제 뒤에는 한 글을 건너뛰었다. keyset은 둘 다 원래 2페이지 그대로였다.
9. 60만 행 게시판의 `COUNT(*)`는 95 ~ 97ms, 목록 1페이지(1.6 ~ 1.8ms)의 53 ~ 60배. 커버링 인덱스여도 모든 행을 센다.
10. `Page`는 SELECT 2개(목록 + count), `Slice`는 1개(`limit size+1`). 첫 페이지에서 114 ~ 116ms 대 5.0 ~ 6.5ms. 내용이 덜 찬 페이지에서만 count를 건너뛴다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                  | 언제 볼까                                                                                   |
| ---------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| 사용자가 정렬 기준을 고르는 목록의 keyset                  | 인기순 · 가격순 같은 정렬을 keyset으로 만들 때. 정렬마다 커서 열과 인덱스가 따로 필요하다   |
| 이전 페이지 keyset(`>`로 뒤집어 읽고 다시 뒤집기)          | "이전" 버튼이 있는 keyset 화면을 만들 때                                                    |
| 커서 인코딩(Base64 · 서명)                                 | 커서를 API 응답에 실어 외부에 줄 때. 사용자가 커서를 고쳐 보낼 수 있다                      |
| count를 줄이는 방법(캐시 · 상한 count · 집계 테이블)       | 큰 테이블에서 `Page`가 느리다는 보고를 받았을 때                                            |
| `information_schema.TABLES.table_rows` · `EXPLAIN`의 rows  | "대략 몇 건"이면 될 때. 추정값이라 이 노트에서도 49만(실제 60만)으로 나왔다                 |
| `SQL_CALC_FOUND_ROWS` · `FOUND_ROWS()`                     | 옛 코드에서 볼 때. MySQL 8.0.17부터 쓰지 말라고 안내된 기능이다(재지 않았다)                |
| Spring Data `ScrollPosition` · `Window`(keyset 스크롤 API) | Spring Data로 keyset을 직접 짜지 않고 쓰고 싶을 때. 어떤 SQL이 나가는지는 재지 않았다       |
| PostgreSQL의 행 생성자 비교                                | PostgreSQL에서 keyset을 쓸 때. MySQL과 달리 인덱스 범위로 쓰인다고 알려져 있다(재지 않았다) |
| `prefer_ordering_index` 등 옵티마이저 스위치               | `LIMIT`이 붙으면 계획이 바뀌어 느려지는 쿼리를 만났을 때                                    |

**이 노트가 확인하지 못한 것**

- **실제 네트워크와 디스크.** 앱과 DB가 같은 맥에 있고, 테이블 전체가 버퍼 풀에 들어 있었다. 버퍼 풀보다 큰 테이블에서는 버릴 행을 디스크에서 읽어 3절의 뒤 페이지가 훨씬 느려질 것이다(추론).
- **옵티마이저가 스스로 계획을 바꾸는 경우.** 6절은 `IGNORE INDEX`로 계획을 바꿨다. 통계 변화로 같은 일이 실제로 언제 일어나는지는 재지 않았다.
- **동시 요청.** 뒤 페이지 요청 여럿이 한꺼번에 올 때 다른 요청이 얼마나 느려지는지는 재지 않았다.
- **지연 조인이 PK 순서에서 빨라진 이유.** "옮기는 칸이 줄어서"는 추론이다. 칸 수를 바꿔 가며 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서
- 실험 코드: [`src/page/java/com/example/demo/notes/page/`](../../../src/page/java/com/example/demo/notes/page/README.md)
- 관련: [MySQL 튜닝 labs/01 4절](../mysql-query-tuning/labs/01-explain.md#4-일한-양을-세는-법--handler-카운터) — Handler 카운터 · [JPA 노트 7-1절](../jpa/concept.md#7-1-컬렉션-fetch-join--페이징--메모리에서-페이징) — fetch join과 페이징 · [MyBatis 노트 4-3절](../mybatis/concept.md#4-3-조인--limit은-주문을-자른다) — 조인 + `LIMIT`

**이전 / 다음**

- 이전: [MySQL 8 쿼리 튜닝](../mysql-query-tuning/concept.md) — 실행 계획 · 인덱스
- 다음: [DDL — 메타데이터 락 대기열](../ddl/concept.md) — 같은 줄기의 다음 노트

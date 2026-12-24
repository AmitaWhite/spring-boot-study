# 페이지를 넘길수록 느려질 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 00:09 ~ 00:29에 이 맥에서 얻은 출력이다. 시간 값은 기계와 그날의 부하에 따라 달라진다. **모양**을 본다. 읽은 행이 `n + 20`인가 20인가, 계획이 `ref`인가 `range`인가, 중복이 0인가.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 데이터 — data](#-데이터--data)
- [② OFFSET n — offset](#-offset-n--offset)
- [③ 지연 조인 — deferred](#-지연-조인--deferred)
- [④ keyset — keyset](#-keyset--keyset)
- [⑤ 동률과 중복 — ties](#-동률과-중복--ties)
- [⑥ 넘기는 사이의 쓰기 — shift](#-넘기는-사이의-쓰기--shift)
- [⑦ COUNT — count](#-count--count)
- [⑧ Page와 Slice — spring](#-page와-slice--spring)
- [내 DB에서 직접 세기](#내-db에서-직접-세기)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)
- [정리](#정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 이미 받아 둔 이미지 `mysql:8.0`(이 노트는 8.0.46)만 쓴다. `docker run --pull=never`라 이미지가 없으면 받지 않고 실패한다.
- 새 의존성은 없다. 소스 세트 `page`(`src/page`)는 레포 앱이 이미 쓰는 `spring-boot-starter-data-jpa`와 MySQL 드라이버를 같은 버전으로 쓴다.
- 포트는 `127.0.0.1:18310`만 쓴다. 맥의 8080은 건드리지 않는다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q pageLab -Pscenario=offset
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q pageLab ...`으로 적는다.

**`pageLab`이 하는 일**

1. 컨테이너 `page-lab-mysql`이 없으면 띄운다. 데이터는 컨테이너 메모리(tmpfs)에 둔다. binlog는 끄고, 버퍼 풀은 512MB로 테이블 전체(약 240MB)가 들어가게 한다. 이미 떠 있으면 다시 쓴다.
2. `posts`가 100만 행이 아니면 만든다(① 참고, 약 9초).
3. 시나리오를 돌린다. 시간은 예열 1회 뒤 `--page.reps`회(기본 3)다. 결과 행을 끝까지 읽은 시간까지 잰다.

**서버 쪽에서 세는 법**

| 무엇                | 어떻게                                                                                                              |
| ------------------- | ------------------------------------------------------------------------------------------------------------------- |
| 쿼리 하나가 거친 행 | `FLUSH STATUS` → 쿼리 → `SHOW SESSION STATUS LIKE 'Handler_read%'`. 세션 값이라 다른 연결이 섞이지 않는다           |
| 실행 계획           | `EXPLAIN`(type · key · rows · Extra), `EXPLAIN ANALYZE`(실제로 실행해 노드마다 실제 행 수). 시간 칸은 지우고 찍는다 |
| 서버가 받은 SQL     | general log를 테이블(`mysql.general_log`)로 켜고 읽는다(⑧만)                                                        |

general log는 서버 전체의 것이다. ⑧을 도는 동안 다른 연결이 `posts`를 읽으면 그 문장도 섞인다. 검토 중에 여럿이 같은 컨테이너를 쓰면 ⑧의 문장 수가 늘 수 있다. 그때는 `SHOW PROCESSLIST`로 다른 연결을 본다. 시간도 다른 연결이 무거운 쿼리를 돌리면 흔들린다. 읽은 행(세션 값)은 흔들리지 않는다.

## 명령과 옵션

```bash
./gradlew -q pageLab -Pscenario=data
./gradlew -q pageLab -Pscenario=offset
./gradlew -q pageLab -Pscenario=deferred
./gradlew -q pageLab -Pscenario=keyset
./gradlew -q pageLab -Pscenario=ties
./gradlew -q pageLab -Pscenario=shift
./gradlew -q pageLab -Pscenario=count
./gradlew -q pageLab -Pscenario=spring
```

옵션은 `--page.이름=값`을 `-Pargs='...'` 안에 넣는다. 지금은 반복 횟수 하나다.

```bash
./gradlew -q pageLab -Pscenario=offset -Pargs='--page.reps=5'
```

시나리오와 파일은 [`src/page` README](../../../src/page/java/com/example/demo/notes/page/README.md)에 있다.

## ① 데이터 — data

concept 2절. `DROP` 뒤 다시 만든다. 다른 시나리오는 데이터가 없을 때만 이것을 부른다. 만드는 시간은 1회 쟀다.

```text
# pageLab data · 2026-12-25 00:09:56
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## posts 만들기
만드는 데 걸린 시간: 8602 ms (CREATE + INSERT … SELECT 10번, 1회)
행 수: 1000000
크기(통계 기준, MB): 테이블(클러스터드 인덱스) 212 · 보조 인덱스 27

게시판별 행 수:
  board_id=1  600000
  board_id=2  300000
  board_id=3  90000
  board_id=4  9000
  board_id=5  1000

created_at: 2026-01-01 00:00:00 ~ 2026-01-02 03:46:39, 서로 다른 값 100000개
같은 created_at 을 가진 행 수(전체): 10 ~ 10
같은 created_at 을 가진 행 수(board_id=1): 5 ~ 8, 평균 6.0

맨 뒤(가장 최근) 5행:
  1000000 | board 1 | 글 1000000 | 2026-01-02 03:46:39
  999999 | board 1 | 글 999999 | 2026-01-02 03:46:39
  999998 | board 1 | 글 999998 | 2026-01-02 03:46:39
  999997 | board 1 | 글 999997 | 2026-01-02 03:46:39
  999996 | board 1 | 글 999996 | 2026-01-02 03:46:39
```

## ② OFFSET n — offset

concept 3절. Gradle까지 약 35초.

```text
# pageLab offset · 2026-12-25 00:10:17
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## (1) SELECT * FROM posts ORDER BY id LIMIT 20 OFFSET n
n       ms (예열 뒤 3회)        읽은 행(Handler_read_*)
0       2.8 / 2.3 / 2.1         first=1 key=1 next=19
10000   5.2 / 5.1 / 5.0         first=1 key=1 next=10019
100000  36.3 / 35.3 / 35.6      first=1 key=1 next=100019
500000  168 / 189 / 169         first=1 key=1 next=500019
990000  328 / 330 / 336         first=1 key=1 next=990019
계획(EXPLAIN type | key | Extra):
  n=0      index | PRIMARY | null
  n=10000  index | PRIMARY | null
  n=100000 index | PRIMARY | null
  n=500000 index | PRIMARY | null
  n=990000 index | PRIMARY | null

## (2) SELECT * FROM posts WHERE board_id = 1 ORDER BY created_at DESC LIMIT 20
    OFFSET n
n       ms (예열 뒤 3회)        읽은 행(Handler_read_*)
0       1.3 / 1.9 / 1.5         key=1 prev=19
10000   14.5 / 14.5 / 14.1      key=1 prev=10019
100000  133 / 130 / 131         key=1 prev=100019
300000  440 / 428 / 433         key=1 prev=300019
500000  775 / 801 / 776         key=1 prev=500019
590000  976 / 957 / 956         key=1 prev=590019
계획(EXPLAIN type | key | Extra):
  n=0      ref | idx_board_created | Backward index scan
  n=10000  ref | idx_board_created | Backward index scan
  n=100000 ref | idx_board_created | Backward index scan
  n=300000 ref | idx_board_created | Backward index scan
  n=500000 ref | idx_board_created | Backward index scan
  n=590000 ref | idx_board_created | Backward index scan

## (3) EXPLAIN ANALYZE, n = 100000 (시간 칸은 지움)
-- (1)
-> Limit/Offset: 20/100000 row(s)  (rows=20 loops=1)
    -> Index scan on posts using PRIMARY  (rows=100020 loops=1)
-- (2)
-> Limit/Offset: 20/100000 row(s)  (rows=20 loops=1)
    -> Index lookup on posts using idx_board_created (board_id=1) (reverse)
        (rows=100020 loops=1)
```

`Handler_read_first`는 인덱스 맨 앞으로 간 횟수다. (1)은 PK를 앞에서부터 읽어 1, (2)는 `board_id = 1`의 끝을 찾아(`key=1`) 거꾸로(`prev`) 읽는다.

## ③ 지연 조인 — deferred

concept 4절. 두 번 돌렸다. 아래는 두 번째(00:28)다. 첫 번째(00:10)는 보조 인덱스 순서가 2.1 ~ 2.6 · 4.8 ~ 5.2 · 28.8 ~ 29.2 · 82.7 ~ 83.4 · 137 ~ 154 · 161 ~ 170ms, PK 순서가 1.3 ~ 1.4 · 2.9 ~ 3.0 · 18.7 ~ 19.9 · 85.2 ~ 87.4 · 170 ~ 180ms였다. 읽은 행은 두 번 다 같았다.

```text
# pageLab deferred · 2026-12-25 00:28:48
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## (1) 보조 인덱스 순서 — 3절 (2)를 지연 조인으로
SELECT p.* FROM posts p JOIN (SELECT id FROM posts WHERE board_id = 1 ORDER BY
  created_at DESC LIMIT 20 OFFSET n) t ON t.id = p.id ORDER BY p.created_at
  DESC, p.id DESC
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       2.4 / 2.4 / 2.0       같다        key=21 prev=19 rnd_next=21
10000   5.0 / 5.0 / 5.0       같다        key=21 prev=10019 rnd_next=21
100000  29.6 / 30.8 / 29.8    같다        key=21 prev=100019 rnd_next=21
300000  84.8 / 94.9 / 82.8    같다        key=21 prev=300019 rnd_next=21
500000  138 / 173 / 140       같다        key=21 prev=500019 rnd_next=21
590000  179 / 164 / 175       같다        key=21 prev=590019 rnd_next=21
계획(n=100000, EXPLAIN table | type | key | rows | Extra):
  <derived2> | ALL | null | 100020 | Using temporary; Using filesort
  p | eq_ref | PRIMARY | 1 | null
  posts | ref | idx_board_created | 493261 | Backward index scan; Using index
EXPLAIN ANALYZE(n=100000, 시간 칸은 지움):
-> Sort: p.created_at DESC, p.id DESC  (rows=20 loops=1)
    -> Stream results  (rows=20 loops=1)
        -> Nested loop inner join  (rows=20 loops=1)
            -> Table scan on t  (rows=20 loops=1)
                -> Materialize  (rows=20 loops=1)
                    -> Limit/Offset: 20/100000 row(s)  (rows=20 loops=1)
                        -> Covering index lookup on posts using
                            idx_board_created (board_id=1) (reverse)
                            (rows=100020 loops=1)
            -> Single-row index lookup on p using PRIMARY (id=t.id)  (rows=1
                loops=20)

## (2) PK 순서 — 3절 (1)을 지연 조인으로
SELECT p.* FROM posts p JOIN (SELECT id FROM posts ORDER BY id LIMIT 20 OFFSET
  n) t ON t.id = p.id ORDER BY p.id
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       1.8 / 1.9 / 1.5       같다        first=1 key=21 next=19 rnd_next=21
10000   3.0 / 2.9 / 2.9       같다        first=1 key=21 next=10019 rnd_next=21
100000  19.4 / 18.8 / 19.0    같다        first=1 key=21 next=100019 rnd_next=21
500000  85.4 / 86.4 / 88.2    같다        first=1 key=21 next=500019 rnd_next=21
990000  180 / 177 / 169       같다        first=1 key=21 next=990019 rnd_next=21
계획(n=100000):
  <derived2> | ALL | null | 100020 | Using temporary; Using filesort
  p | eq_ref | PRIMARY | 1 | null
  posts | index | PRIMARY | 100020 | Using index
```

`rnd_next=21`은 안쪽 결과(20행)를 담은 임시 테이블을 읽은 것이다. 계획의 `Using temporary; Using filesort`는 그 20행을 바깥 `ORDER BY`로 다시 정렬한 것이라 값이 작다.

## ④ keyset — keyset

concept 5절. 커서는 실험이 미리 구한다(`OFFSET n - 1`의 한 행). 그 구하는 쿼리는 재지 않는다.

```text
# pageLab keyset · 2026-12-25 00:11:32
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## 세 가지 꼴 (커서 = 앞 페이지 마지막 행의 created_at, id)
A SELECT * FROM posts WHERE board_id = 1 AND (created_at, id) < (?, ?) ORDER
  BY created_at DESC, id DESC LIMIT 20
B SELECT * FROM posts WHERE board_id = 1 AND (created_at < ? OR (created_at =
  ? AND id < ?)) ORDER BY created_at DESC, id DESC LIMIT 20
C SELECT * FROM posts WHERE board_id = 1 AND created_at <= ? AND (created_at <
  ? OR id < ?) ORDER BY created_at DESC, id DESC LIMIT 20

## 계획 (n=100000 자리의 커서, EXPLAIN table | type | key | rows | Extra)
커서: created_at=2026-01-01 23:08:53.000000, id=833339
A posts | ref | idx_board_created | 493261 | Using where; Backward index scan
B posts | range | idx_board_created | 493264 | Using index condition; Backward
    index scan
C posts | range | idx_board_created | 493261 | Using index condition; Backward
    index scan

## n 자리마다 (OFFSET n 과 같은 20행을 keyset 으로)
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

## EXPLAIN ANALYZE (n=500000 자리, 시간 칸은 지움)
-- A
-> Limit: 20 row(s)  (rows=20 loops=1)
    -> Filter: ((posts.created_at,posts.id) < ('2026-01-01 04:37:47.
        000000',166673))  (rows=20 loops=1)
        -> Index lookup on posts using idx_board_created (board_id=1) (reverse)
            (rows=500020 loops=1)
-- B
-> Limit: 20 row(s)  (rows=20 loops=1)
    -> Index range scan on posts using idx_board_created over (board_id = 1 AND
        created_at < '2026-01-01 04:37:47.000000') OR (board_id = 1 AND
        created_at = '2026-01-01 04:37:47.000000' AND id < 166673) (reverse),
        with index condition: ((posts.board_id = 1) and ((posts.created_at <
        TIMESTAMP'2026-01-01 04:37:47') or ((posts.created_at =
        TIMESTAMP'2026-01-01 04:37:47') and (posts.id < 166673))))  (rows=20
        loops=1)
-- C
-> Limit: 20 row(s)  (rows=20 loops=1)
    -> Index range scan on posts using idx_board_created over (board_id = 1 AND
        created_at <= '2026-01-01 04:37:47.000000') (reverse), with index
        condition: ((posts.board_id = 1) and (posts.created_at <=
        TIMESTAMP'2026-01-01 04:37:47') and ((posts.created_at <
        TIMESTAMP'2026-01-01 04:37:47') or (posts.id < 166673)))  (rows=20
        loops=1)

## PK 순서의 keyset: SELECT * FROM posts WHERE id > ? ORDER BY id LIMIT 20
n       ms (예열 뒤 3회)    OFFSET과 같나 읽은 행
10000   1.3 / 1.3 / 1.3     같다          key=1 next=19
100000  1.3 / 1.2 / 1.8     같다          key=1 next=19
500000  1.1 / 1.0 / 1.1     같다          key=1 next=19
990000  7.0 / 1.3 / 1.0     같다          key=1 next=19
```

## ⑤ 동률과 중복 — ties

concept 6절. 약 3분 16초. 인덱스를 못 쓰는 계획은 페이지마다 100만 행을 읽어 정렬한다.

```text
# pageLab ties · 2026-12-25 00:20:24
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## 쿼리 꼴: SELECT * FROM posts [WHERE …] ORDER BY … LIMIT size OFFSET k
앞 1000행을 size 씩 넘기며 id 를 모은다(size 20 이면 50페이지).

## 계획 (size=20, k=20, EXPLAIN type | key | Extra)
게시판 1, created_at 만     ref | idx_board_created | Backward index scan
게시판 1, 인덱스 끔         ALL | null | Using where; Using filesort
게시판 1, 인덱스 끔, + id   ALL | null | Using where; Using filesort
전체, created_at 만         ALL | null | Using filesort
전체, + id                  ALL | null | Using filesort

## 중복 · 누락 (앞 1000행 기준)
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
(게시판 1의 1000번째와 1001번째 행이 같은 created_at 인가: 같다. 같으면 그
    묶음은 정답 집합 경계에 걸쳐 누락이 중복보다 클 수 있다)

## 같은 페이지를 두 번 요청하면 (전체, created_at 만, size=20)
1 ~ 10페이지를 두 번씩: 10/10 페이지가 두 번 다 같은 id 순서

## 2페이지(size=20, OFFSET 20)의 id, LIMIT 만 다르게 (전체, created_at 만)
LIMIT 20 OFFSET 20      : [999977, 999979, 999972, 999971, 999974, 999973,
    999980, 999976, 999978, 999975] …
LIMIT 1000 의 21 ~ 30번째: [999971, 999972, 999973, 999974, 999975, 999976,
    999977, 999978, 999979, 999980] …

## 옵티마이저 트레이스: filesort 가 우선순위 큐(힙)를 골랐나 (전체, created_at
    만, size=20, k=20)
[
  {
    "limit": 40,
    "chosen": true
  }
]
```

첫 실행(00:12, 약 6분)은 경우가 달랐다. 겹치는 경우는 같은 값이었다. 첫 실행에만 있던 경우: "전체, created_at 만" size 10 · 50 → 중복 0 · 누락 0(1초 10행이라 경계가 묶음을 자르지 않는다), "게시판 1, 인덱스 끔, + id" size 10 · 50 → 0 · 0, "전체, + id" size 10 · 20 · 50 → 0 · 0.

## ⑥ 넘기는 사이의 쓰기 — shift

concept 7절. 연결 둘(A 읽기, B 쓰기 · 자동 커밋)을 한 프로세스에서 번갈아 쓴다. 새 글의 `created_at`은 `NOW(6)`(실행한 시각)이라 기존 글 모두보다 최신이다. 끝나면 새 글을 지우고, 지운 글을 같은 id와 값으로 되돌리고, `AUTO_INCREMENT`를 1,000,001로 되돌린다. 두 번째 새 글이 1000004부터인 것은 첫 번째 새 글을 지운 뒤에도 `AUTO_INCREMENT`가 내려가지 않아서다.

```text
# pageLab shift · 2026-12-25 00:23:56
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

정렬: WHERE board_id = 1 ORDER BY created_at DESC, id DESC, 한 페이지 20행
아무 일 없을 때의 2페이지 앞 5개: [999970, 999969, 999968, 999962, 999961]

## OFFSET — 1페이지를 본 뒤 B가 새 글 3개를 쓴다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 새 글 id       : [1000001, 1000002, 1000003]
A 2페이지 앞 5개 : [999973, 999972, 999971, 999970, 999969]
→ 1페이지에서 본 글이 2페이지에 또: 3개 · 원래 2페이지 첫 글(999970)을 못 봄:
    아니오 · 원래 2페이지와 같다: 아니오

## OFFSET — 1페이지를 본 뒤 B가 1페이지의 5번째 글을 지운다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 지운 id        : 999996
A 2페이지 앞 5개 : [999969, 999968, 999962, 999961, 999960]
→ 1페이지에서 본 글이 2페이지에 또: 0개 · 원래 2페이지 첫 글(999970)을 못 봄:
    예 · 원래 2페이지와 같다: 아니오

## keyset — 1페이지를 본 뒤 B가 새 글 3개를 쓴다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 새 글 id       : [1000004, 1000005, 1000006]
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]
→ 1페이지에서 본 글이 2페이지에 또: 0개 · 원래 2페이지 첫 글(999970)을 못 봄:
    아니오 · 원래 2페이지와 같다: 예

## keyset — 1페이지를 본 뒤 B가 1페이지의 5번째 글을 지운다
A 1페이지 끝 3개 : [999973, 999972, 999971]
B 지운 id        : 999996
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]
→ 1페이지에서 본 글이 2페이지에 또: 0개 · 원래 2페이지 첫 글(999970)을 못 봄:
    아니오 · 원래 2페이지와 같다: 예

## keyset — B가 1페이지의 마지막 글(커서로 쓴 행)을 지우면
B 지운 id        : 999971
A 2페이지 앞 5개 : [999970, 999969, 999968, 999962, 999961]
→ 1페이지에서 본 글이 2페이지에 또: 0개 · 원래 2페이지 첫 글(999970)을 못 봄:
    아니오 · 원래 2페이지와 같다: 예

(데이터를 되돌렸다: 행 수 1000000, 2페이지 앞 5개 [999970, 999969, 999968,
    999962, 999961])
```

## ⑦ COUNT — count

concept 8절 앞부분.

```text
# pageLab count · 2026-12-25 00:24:05
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

목록 = SELECT * FROM posts WHERE board_id = ? ORDER BY created_at DESC LIMIT 20
건수 = SELECT COUNT(*) FROM posts WHERE board_id = ?

게시판(행 수)   목록 ms             건수 ms               건수의 읽은 행
5 (1000)        2.3 / 2.4 / 1.9     1.3 / 1.2 / 1.2       key=1 next=1000
4 (9000)        2.2 / 2.0 / 2.0     2.8 / 2.5 / 2.4       key=1 next=9000
3 (90000)       1.7 / 1.5 / 1.4     16.1 / 15.7 / 15.7    key=1 next=90000
2 (300000)      2.0 / 2.0 / 1.9     49.0 / 52.7 / 49.3    key=1 next=300000
1 (600000)      1.8 / 1.7 / 1.6     95.3 / 96.0 / 96.5    key=1 next=600000
전체 (1000000)  -                   138 / 136 / 139       first=1 key=1
    next=1000000
(시간은 예열 1회 뒤 3회)

## 계획 (EXPLAIN type | key | rows | Extra)
건수, board_id = 1 : ref | idx_board_created | 493261 | Using index
건수, 전체         : index | idx_board_created | 986522 | Using index
EXPLAIN ANALYZE 건수, board_id = 1 (시간 칸은 지움):
-> Aggregate: count(0)  (rows=1 loops=1)
    -> Covering index lookup on posts using idx_board_created (board_id=1)
        (rows=600000 loops=1)
EXPLAIN ANALYZE 건수, 전체:
-> Count rows in posts  (rows=1 loops=1)
```

전체 `COUNT(*)`(조건 없음)의 계획은 `Count rows in posts`다. 조건이 있을 때와 달리 InnoDB에 행 수 세기를 통째로 맡기는 경로다. 그래도 138ms로, 100만 행을 센다는 점은 같다(`next=1000000`).

## ⑧ Page와 Slice — spring

concept 8절 뒷부분. 웹 서버 없는 Spring Boot 앱(`PageApp`)을 띄운다. 자동 설정 기본값이고, 테이블은 고치지 않는다(`ddl-auto=none`). 각 경우 직전에 general log를 비우고 켜며, 직후에 끈다. `posts`가 든 문장만 찍는다. 트랜잭션 문장(`SET autocommit` · `commit` 등)은 뺐다. 열 목록 여섯 개는 길어서 `…(열 6개)`로 줄였다.

```text
# pageLab spring · 2026-12-25 00:24:09
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## (1) Page — findByBoardId(1, PageRequest.of(0, 20, createdAt DESC))
결과: 내용 20행 · getTotalElements()=600000 · getTotalPages()=30000 ·
    hasNext()=true
서버가 받은 문장 2개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1 order by
    p1_0.created_at desc limit 20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=1

## (2) Slice — findSliceByBoardId(1, PageRequest.of(0, 20, createdAt DESC))
결과: 내용 20행 · hasNext()=true (Slice 에는 전체 건수가 없다)
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1 order by
    p1_0.created_at desc limit 21

## (3) Page, 마지막 페이지가 덜 찼을 때 — 게시판 5(1000행), PageRequest.of(33,
    30)
결과: 내용 10행 · getTotalElements()=1000 · getTotalPages()=34
      · hasNext()=false
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=5 order by
    p1_0.created_at desc limit 990,30

## (4) Page, 첫 페이지가 덜 찼을 때 — 글이 없는 게시판 9, PageRequest.of(0, 20)
결과: 내용 0행 · getTotalElements()=0 · getTotalPages()=0 · hasNext()=false
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=9 order by
    p1_0.created_at desc limit 20

## (5) Page, 끝을 넘은 페이지 — 게시판 5(1000행), PageRequest.of(60, 20)
결과: 내용 0행 · getTotalElements()=1000 · getTotalPages()=50
      · hasNext()=false
서버가 받은 문장 2개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=5 order by
    p1_0.created_at desc limit 1200,20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=5

## (6) 시간: Page 와 Slice, 게시판 1(60만 행) (general log 끔, 예열 1회 뒤 3회)
페이지                Page ms               Slice ms
0 (OFFSET 0)          114 / 116 / 114       6.5 / 5.1 / 5.0
5000 (OFFSET 100000)  241 / 246 / 243       136 / 135 / 135
25000 (OFFSET 500000) 899 / 895 / 892       784 / 784 / 785
```

(6)의 시간은 general log를 끄고 쟀다. 리포지토리 호출 한 번이라 Hibernate가 엔티티를 만드는 시간까지 들어 있다.

## 내 DB에서 직접 세기

MySQL 클라이언트에서 그대로 친다. `FLUSH STATUS`는 내 세션 카운터만 0으로 만든다. 다른 세션에는 영향이 없다. 쿼리 자체는 실제로 실행되니, 운영 DB에서는 무거운 뒤 페이지를 함부로 돌리지 않는다.

```sql
FLUSH STATUS;
SELECT * FROM posts WHERE board_id = 1
 ORDER BY created_at DESC LIMIT 20 OFFSET 100000;
SHOW SESSION STATUS LIKE 'Handler_read%';
```

keyset 조건이 범위로 쓰이는지는 `EXPLAIN`의 `type`만 보면 된다. `range`면 커서 위치로 바로 간다. `ref`이고 `Extra`가 `Using where`면 앞에서부터 거른다.

## 단서 — 확인한 것과 추론

| 문장                                                                    | 근거                                                                           |
| ----------------------------------------------------------------------- | ------------------------------------------------------------------------------ |
| `OFFSET n`은 `n + size`행을 거친다                                      | 확인: Handler 카운터 · `EXPLAIN ANALYZE`의 `rows=n+20`                         |
| 보조 인덱스 순서가 느린 것은 버릴 행의 테이블 방문 때문                 | 확인에 가깝다: 지연 조인으로 방문만 없애자 4.4 ~ 5.6배 빨라졌다                |
| PK 순서에서 지연 조인이 빨라진 것은 옮기는 칸이 줄어서                  | 추론. 칸 수를 바꿔 가며 재지 않았다                                            |
| 행 생성자 비교는 인덱스 범위로 쓰이지 않는다                            | 확인: 이 버전(8.0.46) · 이 인덱스에서 `ref` · `n + 20`. MySQL 8.0 문서와 같다  |
| filesort 계획의 동률 순서가 `LIMIT`에 따라 바뀌는 것은 우선순위 큐 때문 | 일부 확인: 트레이스에서 큐를 골랐다(`limit 40, chosen true`). 그다음은 추론    |
| `Page`가 count를 건너뛰는 규칙                                          | 소스: Spring Data Commons 3.5.12 `PageableExecutionUtils` + general log        |
| `Slice`는 `size + 1`행을 읽는다                                         | 소스: Spring Data JPA 3.5.12 `JpaQueryExecution.SlicedExecution` + general log |
| 웹 인자 해석기는 음수 page를 0, size를 최대 2000으로 바꾼다             | 소스: `PageableHandlerMethodArgumentResolverSupport` (재지 않았다)             |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 데이터는 컨테이너 메모리에 있어서 지우면 남지 않는다.

```bash
./gradlew -q pageLab -Pscenario=down
```

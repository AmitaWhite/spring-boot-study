# 페이지를 넘길수록 느려질 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 00:09 ~ 00:29에 이 맥에서 얻은 출력이다. 검토를 반영하며 deferred · keyset · ties · count · spring을 고쳐 01:46 ~ 01:53에 다시 돌렸고, 그 출력으로 바꿨다. 시간 값은 기계와 그날의 부하에 따라 달라진다. **모양**을 본다. 읽은 행이 `n + 20`인가 20인가, 계획이 `ref`인가 `range`인가, 중복이 0인가.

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

concept 4절. 검토를 반영해 안쪽 `ORDER BY`에 `id DESC`를 더하고 (3) SELECT 목록 비교를 넣은 뒤 두 번 돌렸다(01:47 · 01:52). 아래는 두 번째다. 첫 번째(01:47)는 시간이 흔들렸다(59만 172 ~ 225ms, PK 99만 196 ~ 299ms, `*` 349 ~ 396ms). 읽은 행 · "같다" 판정은 두 번 다 같았다. 고치기 전(00:10 · 00:28, 안쪽 `ORDER BY created_at DESC`만)에도 읽은 행과 결과 id는 같았고, 시간은 59만에서 161 ~ 179ms, PK 99만에서 169 ~ 180ms였다.

```text
# pageLab deferred · 2026-12-25 01:52:09
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## (1) 보조 인덱스 순서 — 3절 (2)를 지연 조인으로
SELECT p.* FROM posts p JOIN (SELECT id FROM posts WHERE board_id = 1 ORDER BY
  created_at DESC, id DESC LIMIT 20 OFFSET n) t ON t.id = p.id ORDER BY
  p.created_at DESC, p.id DESC
n       ms (예열 뒤 3회)      3절과 같나  읽은 행(Handler_read_*)
0       2.5 / 2.2 / 2.0       같다        key=21 prev=19 rnd_next=21
10000   5.2 / 4.6 / 4.6       같다        key=21 prev=10019 rnd_next=21
100000  29.2 / 29.6 / 30.4    같다        key=21 prev=100019 rnd_next=21
300000  84.0 / 83.9 / 84.7    같다        key=21 prev=300019 rnd_next=21
500000  139 / 139 / 141       같다        key=21 prev=500019 rnd_next=21
590000  163 / 163 / 163       같다        key=21 prev=590019 rnd_next=21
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
0       1.6 / 1.5 / 1.5       같다        first=1 key=21 next=19 rnd_next=21
10000   3.1 / 3.2 / 3.0       같다        first=1 key=21 next=10019 rnd_next=21
100000  19.7 / 19.2 / 19.1    같다        first=1 key=21 next=100019 rnd_next=21
500000  87.6 / 90.6 / 87.5    같다        first=1 key=21 next=500019 rnd_next=21
990000  177 / 166 / 164       같다        first=1 key=21 next=990019 rnd_next=21
계획(n=100000):
  <derived2> | ALL | null | 100020 | Using temporary; Using filesort
  p | eq_ref | PRIMARY | 1 | null
  posts | index | PRIMARY | 100020 | Using index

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

`rnd_next=21`은 안쪽 결과(20행)를 담은 임시 테이블을 읽은 것이다(20행 + 끝 확인 1). 계획의 `Using temporary; Using filesort`는 그 20행을 바깥 `ORDER BY`로 다시 정렬한 것이라 값이 작다.

`IN`으로 쓴 지연 조인은 MySQL이 받지 않는다(01:50, 클라이언트로 직접).

```text
SELECT p.id FROM posts p WHERE p.id IN (SELECT id FROM posts
 WHERE board_id = 1 ORDER BY created_at DESC, id DESC LIMIT 20 OFFSET 100)
ERROR 1235 (42000) at line 1: This version of MySQL doesn't yet support
'LIMIT & IN/ALL/ANY/SOME subquery'
```

## ④ keyset — keyset

concept 5절. 커서는 실험이 미리 구한다(`OFFSET n - 1`의 한 행). 그 구하는 쿼리는 재지 않는다. 검토를 반영해 끝에 D · W 두 꼴을 더한 뒤 01:51에 다시 돌렸다. 첫 실행(00:11)과 읽은 행 · 계획 · 판정이 같았다. 시간은 A 59만이 974 ~ 976ms(첫 실행) · 987 ~ 1009ms(이번), B · C는 1.2 ~ 2.4ms 안이었다.

```text
# pageLab keyset · 2026-12-25 01:51:19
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

## 다른 꼴 둘 (n=100000 자리 커서)
커서: created_at=2026-01-01 23:08:53.000000, id=833339. 게시판 1에서 같은 초의
    id: [833340, 833339, 833333, 833332, 833331]
D: 인덱스 앞 열까지 넣은 행 생성자 (board_id, created_at, id) < (1, ?, ?)
   type=ref · OFFSET과 같나 같다 · 읽은 행 key=1 prev=100019
W: created_at < ? 만 (id 를 뺀 커서)
   type=range · OFFSET과 같나 다르다 (빠진 id [833333, 833332, 833331]) · 읽은
       행 key=1 prev=19

## PK 순서의 keyset: SELECT * FROM posts WHERE id > ? ORDER BY id LIMIT 20
n       ms (예열 뒤 3회)    OFFSET과 같나 읽은 행
10000   1.0 / 1.0 / 1.0     같다          key=1 next=19
100000  1.4 / 1.5 / 1.1     같다          key=1 next=19
500000  1.4 / 1.5 / 1.2     같다          key=1 next=19
990000  1.6 / 1.2 / 1.1     같다          key=1 next=19
```

## ⑤ 동률과 중복 — ties

concept 6절. 약 3분 31초. 인덱스 순서로 못 읽는 계획은 페이지마다 90만 ~ 100만 행을 읽어 정렬한다. 검토를 반영해 `IGNORE INDEX`로 계획을 바꾸던 경우를 `board_id IN (1, 2)`로 바꾸고, 같은 `OFFSET + LIMIT` 비교와 트레이스 표를 더한 뒤 01:46에 돌렸다.

```text
# pageLab ties · 2026-12-25 01:46:46
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

## 쿼리 꼴: SELECT * FROM posts [WHERE …] ORDER BY … LIMIT size OFFSET k
앞 1000행을 size 씩 넘기며 id 를 모은다(size 20 이면 50페이지).

## 계획 (size=20, k=20, EXPLAIN type | key | Extra)
IN (1), created_at 만       ref | idx_board_created | Backward index scan
IN (1, 2), created_at 만    ALL | null | Using where; Using filesort
IN (1, 2), + id             ALL | null | Using where; Using filesort
전체, created_at 만         ALL | null | Using filesort
전체, + id                  ALL | null | Using filesort

## 중복 · 누락 (앞 1000행 기준)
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
(IN (1): 1000번째와 1001번째 행의 created_at 이 같다)
(IN (1, 2): 1000번째와 1001번째 행의 created_at 이 다르다)
(전체: 1000번째와 1001번째 행의 created_at 이 다르다)
(같으면 그 묶음은 정답 집합 경계에 걸쳐, 정답 밖 같은 초 행이 들어와 누락이
    중복보다 클 수 있다)

## 같은 페이지를 두 번 요청하면 (IN (1, 2), created_at 만, size=20)
1 ~ 10페이지를 두 번씩: 10/10 페이지가 두 번 다 같은 id 순서

## 같은 자리를 LIMIT 만 다르게 (IN (1, 2), created_at 만)
LIMIT 20 OFFSET 20 의 앞 6개       : [999971, 999972, 999980, 999977, 999973,
    999978]
LIMIT 40 의 21 ~ 40번째           : [999971, 999972, 999980, 999977, 999973,
    999978] · 같나 같다
LIMIT 41 의 21 ~ 40번째           : [999978, 999977, 999975, 999971, 999974,
    999972] · 같나 다르다
LIMIT 20 OFFSET 180 의 앞 6개      : [999799, 999798, 999797, 999796, 999795,
    999794]
LIMIT 200 의 181 ~ 200번째        : [999799, 999798, 999797, 999796, 999795,
    999794] · 같나 같다
LIMIT 300 의 181 ~ 200번째        : [999799, 999798, 999797, 999796, 999795,
    999794] · 같나 다르다

## 옵티마이저 트레이스: 정렬을 어떻게 했나 (IN (1, 2), created_at 만, OFFSET +
    LIMIT 별)
OFFSET+LIMIT  우선순위 큐   정렬(filesort_summary)
40            골랐다        std::sort, 디스크 조각 0, 버퍼에 든 행 41
100           골랐다        std::stable_sort, 디스크 조각 0, 버퍼에 든 행 101
120           안 골랐다     std::stable_sort, 디스크 조각 733, 버퍼에 든 행 107
200           안 골랐다     std::stable_sort, 디스크 조각 733, 버퍼에 든 행 107
1000          안 골랐다     std::stable_sort, 디스크 조각 733, 버퍼에 든 행 107
```

`LIMIT 300`의 줄은 앞 6개는 같지만 20개 전체로는 달랐다. 고치기 전 실행(00:12 · 00:20)은 `IGNORE INDEX (idx_board_created)`로 게시판 1의 계획을 정렬로 바꿨다. 그때 중복 · 누락은 size 10 · 20 · 50에서 13 · 5 · 2개(누락 15 · 7 · 4, 게시판 1의 1000번째와 1001번째가 같은 초라 누락이 2씩 많았다)였고, 두 실행이 같은 값이었다. "전체" 경우는 이번과 같았다.

트레이스의 "버퍼에 든 행 107"은 정렬 버퍼(`sort_buffer_size` 기본 256KB)에 행이 107개 들어간다는 뜻이다. 행 크기를 VARCHAR의 최대 길이로 잡아서다. 그보다 많이 남겨야 하면 107행씩 정렬해 디스크에 조각으로 쓰고 합친다.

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

concept 8절 앞부분. 검토를 반영해 상한 count를 더한 뒤 01:51에 다시 돌렸다. 첫 실행(00:24)과 읽은 행이 같았고, 게시판 1의 건수는 95.3 ~ 96.5ms(첫 실행) · 95.9 ~ 100ms(이번)였다.

```text
# pageLab count · 2026-12-25 01:51:37
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

목록 = SELECT * FROM posts WHERE board_id = ? ORDER BY created_at DESC LIMIT 20
건수 = SELECT COUNT(*) FROM posts WHERE board_id = ?

게시판(행 수)   목록 ms             건수 ms               건수의 읽은 행
5 (1000)        2.8 / 2.6 / 2.1     1.3 / 1.4 / 1.4       key=1 next=1000
4 (9000)        2.5 / 2.4 / 1.9     2.8 / 2.8 / 2.5       key=1 next=9000
3 (90000)       1.7 / 1.8 / 1.6     15.7 / 15.5 / 15.6    key=1 next=90000
2 (300000)      1.9 / 1.8 / 1.7     49.1 / 48.8 / 50.7    key=1 next=300000
1 (600000)      1.7 / 1.6 / 1.4     98.8 / 100 / 95.9     key=1 next=600000
전체 (1000000)  -                   160 / 144 / 141       first=1 key=1
    next=1000000

## 상한까지만 세기 — SELECT COUNT(*) FROM (SELECT 1 FROM posts WHERE board_id =
    1 LIMIT k) t
LIMIT 1001      결과 1001   3.3 / 2.9 / 2.6       key=1 next=1000 rnd_next=1002
LIMIT 10001     결과 10001  3.9 / 3.9 / 3.7       key=1 next=10000
    rnd_next=10002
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

전체 `COUNT(*)`(조건 없음)의 계획은 `Count rows in posts`다. 조건이 있을 때와 달리 InnoDB에 행 수 세기를 통째로 맡기는 경로다. 그래도 141 ~ 160ms로, 100만 행을 센다는 점은 같다(`next=1000000`). 안에서 병렬로 읽는지는 이 카운터로 알 수 없다.

상한 count의 `rnd_next`는 안쪽 결과를 담은 임시 테이블을 읽은 것이다.

## ⑧ Page와 Slice — spring

concept 8절 뒷부분. 웹 서버 없는 Spring Boot 앱(`PageApp`)을 띄운다. 자동 설정 기본값이고, 테이블은 고치지 않는다(`ddl-auto=none`). 각 경우 직전에 general log를 비우고 켜며, 직후에 끈다. `posts`가 든 문장만 찍는다. 트랜잭션 문장(`SET autocommit` · `commit` 등)은 뺐다. 열 목록 여섯 개는 길어서 `…(열 6개)`로 줄였다. 검토를 반영해 정렬에 `id`를 더한 뒤 01:51에 다시 돌렸다. 문장 수(2 · 1 · 1 · 1 · 2)는 첫 실행(00:24, 정렬 `createdAt`만)과 같았다.

```text
# pageLab spring · 2026-12-25 01:51:43
# MySQL 8.0.46 · Connector/J 9.7.0 · JDK 21 · 반복 3회(예열 1회 뒤)

정렬 = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))

## (1) Page — findByBoardId(1, PageRequest.of(0, 20, 정렬))
결과: 내용 20행 · getTotalElements()=600000 · getTotalPages()=30000 ·
    hasNext()=true
서버가 받은 문장 2개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1 order by
    p1_0.created_at desc,p1_0.id desc limit 20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=1

## (2) Slice — findSliceByBoardId(1, PageRequest.of(0, 20, 정렬))
결과: 내용 20행 · hasNext()=true (Slice 에는 전체 건수가 없다)
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=1 order by
    p1_0.created_at desc,p1_0.id desc limit 21

## (3) Page, 마지막 페이지가 덜 찼을 때 — 게시판 5(1000행), PageRequest.of(33,
    30)
결과: 내용 10행 · getTotalElements()=1000 · getTotalPages()=34
      · hasNext()=false
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=5 order by
    p1_0.created_at desc,p1_0.id desc limit 990,30

## (4) Page, 첫 페이지가 덜 찼을 때 — 글이 없는 게시판 9, PageRequest.of(0, 20)
결과: 내용 0행 · getTotalElements()=0 · getTotalPages()=0
      · hasNext()=false
서버가 받은 문장 1개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=9 order by
    p1_0.created_at desc,p1_0.id desc limit 20

## (5) Page, 끝을 넘은 페이지 — 게시판 5(1000행), PageRequest.of(60, 20)
결과: 내용 0행 · getTotalElements()=1000 · getTotalPages()=50
      · hasNext()=false
서버가 받은 문장 2개 (general log, posts 가 든 것만):
  select p1_0.id, …(열 6개) from posts p1_0 where p1_0.board_id=5 order by
    p1_0.created_at desc,p1_0.id desc limit 1200,20
  select count(p1_0.id) from posts p1_0 where p1_0.board_id=5

## (6) 시간: Page 와 Slice, 게시판 1(60만 행) (general log 끔, 예열 1회 뒤 3회)
페이지                Page ms               Slice ms
0 (OFFSET 0)          113 / 115 / 114       5.4 / 5.0 / 4.4
5000 (OFFSET 100000)  283 / 240 / 252       135 / 136 / 135
25000 (OFFSET 500000) 918 / 912 / 891       779 / 782 / 782
```

(6)의 시간은 general log를 끄고 쟀다. 리포지토리 호출 한 번이라 Hibernate가 엔티티를 만드는 시간까지 들어 있다.

## 내 DB에서 직접 세기

실험 컨테이너에서는 이렇게 들어간다.

```bash
docker exec -it page-lab-mysql mysql -uroot -plab pagelab
```

MySQL 클라이언트에서 그대로 친다. `FLUSH STATUS`는 내 세션 카운터만 0으로 만든다. 다른 세션에는 영향이 없다. 쿼리 자체는 실제로 실행되니, 운영 DB에서는 무거운 뒤 페이지를 함부로 돌리지 않는다.

```sql
FLUSH STATUS;
SELECT * FROM posts WHERE board_id = 1
 ORDER BY created_at DESC LIMIT 20 OFFSET 100000;
SHOW SESSION STATUS LIKE 'Handler_read%';
```

거친 행은 `key` + `next`(또는 `prev`)다. `first`는 더하지 않는다. `ORDER BY id LIMIT 1`이면 이렇게 나온다(01:49).

```text
Handler_read_first	1
Handler_read_key	1
Handler_read_next	0
```

`FLUSH STATUS`는 `RELOAD`나 `FLUSH_STATUS` 권한이 있어야 한다. 없으면 `ERROR 1227`이 난다(별도 실측). 그때는 쿼리 앞뒤로 `SHOW SESSION STATUS LIKE 'Handler_read%'`를 읽어 뺀다.

keyset 조건은 두 가지로 본다. **빠른지는** `EXPLAIN`의 `type`과 `Extra`로 본다. `range`이고 `Using filesort`가 없으면 커서 위치로 바로 간다. `ref`이고 `Extra`가 `Using where`면 앞에서부터 거른다. **맞는지는** 같은 자리의 `OFFSET` 결과와 순서까지 비교한다. 커서가 같은 초 묶음 중간에 걸린 자리(게시판 1의 `OFFSET 100000`)에서 본다. `created_at < ?`만 쓴 꼴은 `range`이면서 틀린다(④의 W).

## 단서 — 확인한 것과 추론

"별도 실측"은 노트를 만들며 따로 잰 값이다. 이 레포의 시나리오 명령으로 다시 돌릴 수 있는 것은 아니다.

| 문장                                                            | 근거                                                                                                                                                                   |
| --------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `OFFSET n`은 `n + size`행을 거친다                              | 확인: Handler 카운터(`key` + `next`/`prev`) · `EXPLAIN ANALYZE`의 `rows=n+20`                                                                                          |
| 보조 인덱스에서 테이블로 가는 방문은 Handler 카운터에 안 잡힌다 | 확인: ②(2)는 테이블에 10만 번 갔는데 `key=1`. ICP가 걸러 낸 항목도 안 잡힌다(별도 실측: C 꼴 `SELECT *`는 `prev=19`, `SELECT id`는 `prev=21`)                          |
| 보조 인덱스 순서가 느린 것은 버릴 행의 테이블 방문 때문         | 확인에 가깝다: 지연 조인으로 방문만 없애자 4.4 ~ 6배 빨라졌다                                                                                                          |
| PK 순서에서 지연 조인이 빨라진 것은 옮겨 적는 칸이 줄어서       | 확인: ③(3) SELECT 목록만 바꿔 쟀다. 칸 수에 따라 늘었다                                                                                                                |
| 행 생성자 비교는 인덱스 범위로 쓰이지 않는다                    | 확인: 이 버전(8.0.46) · 이 인덱스에서 `ref` · `n + 20`. 앞 열을 넣은 꼴(D)도 같다. 트레이스의 범위가 `board_id = 1` 하나뿐인 것은 다시 확인했다. MySQL 8.0 문서와 같다 |
| 동률 순서는 같은 `OFFSET + LIMIT`면 같고, 다르면 달라진다       | 확인: ⑤의 LIMIT 비교. 정렬 방법(큐 · 조각 병합)이 `OFFSET + LIMIT`에 따라 바뀌는 것은 트레이스로 확인. 조각 병합 안에서 순서가 왜 그렇게 되는지는 닫지 못했다          |
| `IN`에 값이 둘 이상이면 정렬(filesort)로 바뀐다                 | 확인: ⑤의 계획. 값 하나(`IN (1)`)는 `ref`                                                                                                                              |
| `Page`가 count를 건너뛰는 규칙                                  | 소스: Spring Data Commons 3.5.12 `PageableExecutionUtils` + general log                                                                                                |
| `Slice`는 `size + 1`행을 읽는다                                 | 소스: Spring Data JPA 3.5.12 `JpaQueryExecution.SlicedExecution` + general log                                                                                         |
| 웹 인자 해석기는 음수 page를 0, size를 최대 2000으로 바꾼다     | 소스: `PageableHandlerMethodArgumentResolverSupport` (재지 않았다)                                                                                                     |
| 버퍼 풀이 작으면 지연 조인의 이득이 커진다                      | 별도 실측: 버퍼 풀 32MB 별도 서버. 이 레포 시나리오로는 재지 않았다                                                                                                    |
| 커서 시각의 밀리초 잘림 · NULL 정렬 키 · keyset + `IN`          | 별도 실측(따로 만든 테이블). 이 레포 시나리오로는 재지 않았다                                                                                                          |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 데이터는 컨테이너 메모리에 있어서 지우면 남지 않는다.

```bash
./gradlew -q pageLab -Pscenario=down
```

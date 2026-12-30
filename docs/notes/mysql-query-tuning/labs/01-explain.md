# 01. 실행 계획 읽기

> SQL 파일: [`sql/01_explain.sql`](../sql/01_explain.sql) · 배경: [concept.md §4](../concept.md#4-쿼리-한-줄이-실행되는-길)
>
> 실행 계획은 옵티마이저가 쿼리를 어떻게 실행할지 정한 계획서다.
> 이번 실습에서는 그 계획서를 읽는 법, 그리고 "예상"과 "실제"를 구분하는 법을 익힌다.

## 이 실습에서 볼 것

- EXPLAIN 표에서 먼저 볼 네 칸: `type` · `key` · `rows` · `Extra`
- `type` 사다리: const → eq_ref → ref → range → index → ALL
- `FORMAT=TREE`는 예상이고 `EXPLAIN ANALYZE`는 실제로 돌려 본 값이다
- 일하는 양을 숫자로 세는 법: `Handler_read_*` 카운터
- **`EXPLAIN ANALYZE`는 쿼리를 실제로 실행한다** — 운영 DB에서 왜 위험한가

## 먼저 예측해 보기

| #   | 질문                                                                    |
| --- | ----------------------------------------------------------------------- |
| Q1  | 1-1 ~ 1-5 쿼리의 `type`은 각각 무엇일까? 좋은 순서로 줄 세우면?         |
| Q2  | `status = 'REFUND'`의 `rows` 추정은 실제 건수(4,969)와 비슷할까?        |
| Q3  | `COUNT(*)`는 테이블(PK)을 읽을까, 다른 인덱스를 읽을까?                 |
| Q4  | `EXPLAIN ANALYZE SELECT SLEEP(1) ...`(3행)은 몇 초 걸릴까?              |
| Q5  | 부수 효과(INSERT)가 있는 함수를 `EXPLAIN ANALYZE`하면 그 효과가 남을까? |
| Q6  | 조인 UPDATE에 `EXPLAIN ANALYZE`를 걸면 데이터가 바뀔까? 락은 잡을까?    |

답을 종이에 적은 다음 실행한다.

```bash
./mysql.sh < sql/01_explain.sql
```

블록 하나씩 보고 싶으면 `./mysql.sh`로 접속해서 붙여 넣는다.

---

## 1. EXPLAIN 표 — 먼저 볼 네 칸

EXPLAIN 표는 12칸이다. 처음에는 넷만 보면 된다.

| 칸         | 뜻                                                  |
| ---------- | --------------------------------------------------- |
| `type`     | 테이블에 **어떻게** 접근하나 (아래 사다리)          |
| `key`      | 실제로 고른 인덱스. `NULL`이면 인덱스를 쓰지 않음   |
| `rows`     | 읽을 것으로 **추정한** 행 수 (실제 값이 아니다)     |
| `filtered` | 읽은 행 가운데 WHERE를 통과할 것으로 추정한 비율(%) |
| `Extra`    | 덧붙는 동작 — 정렬, 임시 테이블, 커버링 등          |

`rows × filtered / 100`이 이 테이블에서 다음 단계로 넘어갈 것으로 **추정한** 행 수다.

### type 사다리 — 실측

여기서부터 EXPLAIN 표는 필요한 칸만 남기고 잘라서 싣는다.

```text
쿼리 (WHERE)                         type   key                  rows
-----------------------------------  -----  -------------------  ------
order_id = 12345 (PK)                const  PRIMARY                   1
customer_id = 777                    ref    idx_orders_customer      31
order_date 하루 범위                 range  idx_orders_date         471
COUNT(*) 전체                        index  idx_orders_customer  497908
status = 'REFUND' (인덱스 없음)      ALL    NULL                 497908
```

조인 안쪽 테이블을 PK로 한 건씩 찾을 때 나오는 것이 `eq_ref`다.

```text
table  type    key                  ref                  rows
-----  ------  -------------------  -------------------  ----
o      ref     idx_orders_customer  const                  31
p      eq_ref  PRIMARY              tuning.o.product_id     1
```

```text
좋음                                                      나쁨
 const ─ eq_ref ─ ref ─ range ─ index ─ ALL
 PK/UK    조인에서   같은 값   범위     인덱스     테이블
 =값      PK 하나   여러 건   스캔     전체 훑기  전체 훑기
```

- **`index`도 실제로는 전부 읽는다.** 테이블 대신 그보다 작은 인덱스를 처음부터 끝까지 읽을 뿐이다.
  `COUNT(*)`가 PK 대신 `idx_orders_customer`를 고른 이유도 크기다.
  가장 작은 인덱스는 16.5MB이고 PK(테이블 본체)는 36.6MB다(02 실습).
- `ALL`이라고 해서 언제나 나쁜 것도 아니다. 1년치처럼 많이 읽어야 할 때는 풀 스캔이 더 빠르다(02 실습).

### Extra — 자주 보는 것

```text
쿼리                                       Extra
-----------------------------------------  ---------------------
SELECT order_id WHERE customer_id = 777    Using index
SELECT * WHERE customer_id = 777           (NULL)
  ... ORDER BY amount DESC                 Using filesort
SELECT status, COUNT(*) GROUP BY status    Using temporary
order_date 하루 범위 SELECT *              Using index condition
```

| Extra                   | 뜻                                            | 좋은가                |
| ----------------------- | --------------------------------------------- | --------------------- |
| `Using index`           | 인덱스만 읽고 끝 (커버링). 테이블에 가지 않음 | 좋음                  |
| `Using where`           | 읽은 뒤 서버에서 조건으로 거름                | 보통 (rows와 같이 봄) |
| `Using index condition` | 조건 일부를 스토리지 엔진에서 미리 거름 (ICP) | 좋음                  |
| `Using filesort`        | 인덱스 순서를 쓰지 못해 따로 정렬             | 건수가 많으면 나쁨    |
| `Using temporary`       | GROUP BY · DISTINCT 등에 임시 테이블을 씀     | 건수가 많으면 나쁨    |
| `Backward index scan`   | 인덱스를 거꾸로 읽음 (DESC 정렬)              | 좋음                  |

> **filesort ≠ 파일.** 이름만 그럴 뿐, 메모리(`sort_buffer_size`)에 들어가면 메모리에서 정렬한다.
> "인덱스 순서로 해결하지 못하고 정렬을 따로 했다"는 뜻으로 읽으면 된다.

---

## 2. 추정은 틀린다 — `filtered 10.00`

```text
EXPLAIN SELECT * FROM orders WHERE status = 'REFUND';
type  key   rows    filtered  Extra
ALL   NULL  497908  10.00     Using where
```

추정은 497,908 × 10% ≈ **49,800건**인데 실제는 **4,969건**이다. 10배 차이다.
`status`에는 인덱스도 히스토그램도 없다. 그래서 옵티마이저는 "같다(=) 조건이면 대충 10%"라는 기본값을 쓴다.
`rows` 497,908도 정확한 값이 아니라 통계에서 나온 추정치다. 실제로는 500,000건이다.

이 오차가 조인 순서를 잘못 고르게 만들 수 있다. [08 실습](08-stats-hints.md)에서 실제로 1.15초와 0.17초로 갈린다.

---

## 3. 같은 쿼리, 세 가지 형식

"제주 고객의 12월 이후 주문"을 세 형식으로 본다.

**① 전통 형식** — 위가 먼저 읽힌다(드라이빙).

```text
table  type  key                  rows   filtered  Extra
c      ALL   NULL                 20114  10.00     Using where
o      ref   idx_orders_customer     24   5.26     Using where
```

**② `FORMAT=TREE`** — 실행 순서가 나무 모양으로 보인다. 안쪽(들여쓴 쪽)부터 읽는다.

```text
-> Nested loop inner join  (cost=19440 rows=2613)
    -> Filter: (c.region = '제주')  (rows=2011)
        -> Table scan on c  (rows=20114)
    -> Filter: (o.order_date >= '2025-12-01')  (rows=1.3)
        -> Index lookup on o using idx_orders_customer
           (customer_id=c.customer_id)  (rows=24.7)
```

**③ `EXPLAIN ANALYZE`** — 실제로 실행하고 `actual`을 붙인다.

```text
-> Nested loop inner join
     (rows=2613) (actual time=0.769..22.6 rows=138 loops=1)
    -> Filter: (c.region = '제주')
         (rows=2011) (actual time=0.695..8.78 rows=202 loops=1)
        -> Table scan on c  (actual ... rows=20000 loops=1)
    -> Filter: (o.order_date >= ...)
         (rows=1.3) (actual ... rows=0.683 loops=202)
        -> Index lookup on o using idx_orders_customer
             (rows=24.7) (actual ... rows=25.1 loops=202)
```

(가독성을 위해 줄을 나누고 cost 일부를 생략했다.)

### actual 읽는 법

```text
(actual time=0.695..8.78 rows=202 loops=1)
              │      │        │       └ 이 노드가 몇 번 실행됐나
              │      │        └ 1회 실행당 평균 행 수
              │      └ 마지막 행까지 걸린 시간(ms, 1회 평균)
              └ 첫 행이 나오기까지 걸린 시간(ms)
```

- **`loops`를 먼저 본다.** 안쪽 `Index lookup`은 `loops=202`, 곧 제주 고객 수만큼 실행됐다.
  이 노드가 일한 총량은 **rows × loops = 25.1 × 202 ≈ 5,070건**이다.
- `rows=0.683`처럼 소수가 나오는 건 "평균"이라서다. 202번 돌았고 그중 일부만 한 건씩 나왔다.
- 추정 2,011명 vs 실제 202명. 여기서도 `region`에 근거 통계가 없어 10%로 잡았다.

> **04 실습 미리 보기.** LATERAL이 느려지는 이유가 바로 이 `loops`다.
> 바깥 행이 1,700개면 안쪽이 1,700번 돈다.

---

## 4. 일한 양을 세는 법 — Handler 카운터

시간은 캐시 상태에 따라 흔들린다. "몇 건을 읽었나"는 흔들리지 않는다.
`performance_schema`를 꺼 둔 이 환경에서도 세션 카운터는 쓸 수 있다.

```sql
FLUSH STATUS;                         -- 내 세션 카운터 0으로
SELECT COUNT(*) FROM orders WHERE status = 'REFUND';
SHOW SESSION STATUS LIKE 'Handler_read%';
```

```text
                       status='REFUND'   customer_id=777
Handler_read_key                     1                 1
Handler_read_next                    0                31
Handler_read_rnd_next           500001                 0
```

| 카운터                  | 뜻                                                  |
| ----------------------- | --------------------------------------------------- |
| `Handler_read_key`      | 인덱스로 "첫 위치 찾기" 횟수                        |
| `Handler_read_next`     | 인덱스를 따라 **다음 항목** 읽기 (range · ref)      |
| `Handler_read_prev`     | 인덱스를 거꾸로 읽기 (DESC)                         |
| `Handler_read_rnd_next` | 테이블을 **순서대로 한 행씩** 읽기 (풀 스캔의 증거) |

`rnd_next`가 테이블 행 수만큼 나오면 풀 스캔이다. 그 쿼리는 4,969건을 찾으려고 50만 행을 읽었다.

> 운영 DB에서도 `FLUSH STATUS`는 내 세션 카운터만 0으로 만든다. 다른 세션에는 영향이 없다.
> 다만 쿼리 자체는 실제로 실행된다는 점을 잊지 말자.

---

## 5. EXPLAIN ANALYZE는 실제로 실행한다

### 5-1. SLEEP — 시간이 그대로 걸린다

```text
EXPLAIN SELECT SLEEP(1) FROM customer WHERE customer_id <= 3;
→ 1 row in set (0.00 sec)

EXPLAIN ANALYZE SELECT SLEEP(1) FROM customer WHERE customer_id <= 3;
→ 1 row in set (3.01 sec)
```

### 5-2. 부수 효과가 남는다

호출될 때마다 `touch_log`에 한 줄을 INSERT하는 함수 `touch()`를 만들어서 확인했다.

```text
EXPLAIN         SELECT touch() FROM product WHERE product_id <= 5;
SELECT COUNT(*) FROM touch_log;    → 0

EXPLAIN ANALYZE SELECT touch() FROM product WHERE product_id <= 5;
SELECT COUNT(*) FROM touch_log;    → 5
```

SELECT라도 그 안에서 부르는 함수가 데이터를 쓰면, `EXPLAIN ANALYZE`가 실제로 쓴다.

### 5-3. 단일 테이블 UPDATE — 거부

```text
EXPLAIN ANALYZE UPDATE orders SET amount = amount WHERE order_id = 1;
→ <not executable by iterator executor>
```

### 5-4. 조인 UPDATE — 돌아간다, 락도 잡는다

```sql
START TRANSACTION;
EXPLAIN ANALYZE
UPDATE orders o JOIN customer c ON c.customer_id = o.customer_id
SET o.amount = o.amount + 1
WHERE c.customer_id = 777 AND o.order_date >= '2025-07-01';
-- 락 수 확인 (information_schema.innodb_trx)
ROLLBACK;
```

```text
-> Update o (buffered)  (actual ... rows=0 loops=1)
    -> Filter: (o.order_date >= ...)  (actual ... rows=6)
        -> Index lookup on o using idx_orders_customer
             (customer_id=777)  (actual ... rows=31)

                     EXPLAIN ANALYZE   EXPLAIN
trx_lock_structs                  36         2
trx_rows_locked                   64         1
trx_rows_modified                  0         0
```

- 데이터는 바뀌지 않았다(`rows_modified 0`).
- 그런데 **읽는 부분을 실제로 실행하면서 64행에 락을 잡았다.**
  자동 커밋이면 문장이 끝날 때 풀리지만, 그동안 같은 행을 고치려는 다른 트랜잭션은 기다린다.
- 그냥 EXPLAIN도 1행을 잠갔다. 옵티마이저는 `customer_id = 777`(PK 상수 조건)인 테이블을 계획 단계에서 미리 읽어 상수로 바꾸는데(`const`), 그 읽기가 잠그는 읽기(locking read)였기 때문이다.

> **정리: 운영 DB에서 `EXPLAIN ANALYZE`는 가벼운 SELECT에만 쓴다.**
> 무거운 쿼리는 그냥 `EXPLAIN`(+ `FORMAT=TREE`)까지만 보고, ANALYZE는 개발 · 검증 DB에서 한다.

---

## 예측 채점

| #   | 답                                                                               |
| --- | -------------------------------------------------------------------------------- |
| Q1  | const(PK) → ref(customer) → range(하루) → index(COUNT) → ALL(status)             |
| Q2  | 아니다. 추정 약 49,800건(10%) vs 실제 4,969건. 근거 통계가 없으면 10%로 가정한다 |
| Q3  | 가장 작은 보조 인덱스(`idx_orders_customer`, `type=index`, `Using index`)        |
| Q4  | 3.01초. 실제로 실행한다                                                          |
| Q5  | 남는다. `touch_log` 0 → 5                                                        |
| Q6  | 데이터는 바뀌지 않는다(`rows_modified 0`). 락은 64행에 잡힌다                    |

## 다른 엔진에서는

| 엔진       | 실행 계획 보기                                 | 실제 실행 통계                                    |
| ---------- | ---------------------------------------------- | ------------------------------------------------- |
| Oracle     | `EXPLAIN PLAN FOR` + `DBMS_XPLAN.DISPLAY`      | `DBMS_XPLAN.DISPLAY_CURSOR(..., 'ALLSTATS LAST')` |
| PostgreSQL | `EXPLAIN`                                      | `EXPLAIN (ANALYZE, BUFFERS)` — 역시 실제 실행     |
| Impala     | `EXPLAIN` (fragment · exchange 단위 분산 계획) | 실행 후 `PROFILE`, `SUMMARY`                      |

- PostgreSQL의 `EXPLAIN ANALYZE`도 실제로 실행한다. 그래서 DML은 `BEGIN; EXPLAIN ANALYZE ...; ROLLBACK;`으로 감싸는 것이 관례다.
- Oracle의 `EXPLAIN PLAN`은 "예상"이다. 실제로 쓰인 계획은 커서 캐시(`DISPLAY_CURSOR`)에서 본다. MySQL에서 이와 비슷한 것이 `EXPLAIN ANALYZE`다.
- Impala는 단일 서버 DB와 달리 계획이 **여러 노드에 나뉜 조각(fragment)** 으로 나온다.
  그래서 "어느 노드에서 데이터가 얼마나 오갔나(exchange)"가 중요하다. 자세한 비교는 [concept.md §9](../concept.md#9-엔진-지도--oltp-dbms와-하둡-계열은-무엇이-다른가)에 있다.

## 실제로 쓸 때

- [ ] 느린 쿼리를 받으면 **EXPLAIN부터**. `type` · `key` · `rows` · `Extra`를 먼저 본다
- [ ] `ALL`, `index`, `Using filesort`, `Using temporary`가 나오면 그 테이블의 `rows`부터 확인한다
- [ ] 운영에서 `EXPLAIN ANALYZE`는 가벼운 SELECT에만. **DML · 함수 호출이 섞인 쿼리에는 쓰지 않는다**
- [ ] 도움을 청할 때는 EXPLAIN 결과를 **텍스트로**(캡처 말고) 붙인다. 전체 목록은 [checklist.md](../checklist.md)

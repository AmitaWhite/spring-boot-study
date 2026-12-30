# 08. 통계와 힌트 — 옵티마이저는 추정으로 고른다

> SQL 파일: [`sql/08_stats_hints.sql`](../sql/08_stats_hints.sql) · 배경: [concept.md §8](../concept.md#8-옵티마이저--비용-통계-추정)
>
> 원래 요청에 없던 보충 실습이다. 01~07에서 "옵티마이저가 왜 이걸 골랐지?"가 여러 번 나왔다.
> 그 답이 **추정(통계)과 비용**이다. 추정이 틀리면 결과는 맞지만 **느려진다.**

## 이 실습에서 볼 것

- 인덱스가 없는 컬럼의 조건은 근거 없이 **10%** 등으로 추정된다
- **히스토그램**으로 추정을 고치면 조인 순서가 바뀌고, 시간이 7배 바뀐다
- 옵티마이저가 인덱스를 "안 쓴" 이유를 **비용 숫자로** 확인하는 법
- 힌트 문법, 오타가 **에러 없이 무시되는** 문제, 운영 안전장치 `MAX_EXECUTION_TIME`

## 먼저 예측해 보기

| #   | 질문                                                                                   |
| --- | -------------------------------------------------------------------------------------- |
| Q1  | `grade = 'N'`은 실제로 고객의 85%다. 히스토그램이 없으면 옵티마이저는 몇 %로 추정할까? |
| Q2  | 추정이 틀리면 결과가 틀릴까, 느려질까?                                                 |
| Q3  | 히스토그램을 만들면 인덱스가 생기는 걸까?                                              |
| Q4  | 옵티마이저가 고른 풀 스캔을 `FORCE INDEX`로 바꾸면 빨라질까?                           |
| Q5  | 힌트에 쓴 인덱스 이름에 오타가 있으면 에러가 날까?                                     |

```bash
./mysql.sh < sql/08_stats_hints.sql
```

실제 분포(채점용):

```text
grade  COUNT(*)          status='REFUND'
N         16969          4969 / 500000 (1%)
G          2439
V           592
```

---

## 1. 히스토그램 없이 — 추정 vs 실제

질문: 일반 등급(`N`) 고객의 환불 주문 합계. `grade`에도 `status`에도 인덱스가 없다.

```text
table  type  key                  rows   filtered
c      ALL   NULL                 20114  10.00    ← grade='N' 10%로 추정
o      ref   idx_orders_customer     24  10.00    ← REFUND 10%로 추정
```

```text
-> Nested loop inner join  (actual time=0.396..1328 rows=4171)
    -> Filter: (c.grade = 'N')
         (rows=2011) (actual ... rows=16969 loops=1)       ← 8배 틀림
        -> Table scan on c
    -> Filter: (o.status = 'REFUND')  (actual ... loops=16969)
        -> Index lookup on o using idx_orders_customer
             (actual time=0.0652..0.0736 rows=25 loops=16969)

시간: 1.15초, 1.14초
```

옵티마이저의 계산은 이랬다. "N 등급은 2,011명쯤이니 고객부터 읽고, 한 명당 주문 25건씩 인덱스로 찾자."
실제로는 16,969명이었다. **인덱스 조회를 8배 더 많이**(약 42만 번) 했다.

## 2. 히스토그램 만들기 (8.0+)

```sql
ANALYZE TABLE orders   UPDATE HISTOGRAM ON status WITH 16 BUCKETS;  -- 5.25초
ANALYZE TABLE customer UPDATE HISTOGRAM ON grade  WITH 16 BUCKETS;  -- 1.25초
```

```text
TABLE_NAME  COLUMN_NAME  type       buckets  sampling
orders      status       singleton        5  0.152
customer    grade        singleton        3  1.0
```

- **인덱스가 아니다.** 컬럼 값의 분포표를 데이터 사전에 저장할 뿐이다. 검색에는 쓰이지 않고 **추정에만** 쓰인다.
- 값 종류가 버킷 수 이하면 `singleton`(값마다 정확한 비율), 많으면 `equi-height`(구간별 비율)다.
- orders는 메모리 한도(`histogram_generation_max_mem_size`) 때문에 15%만 샘플링했다.
- **자동 갱신되지 않는다.** 분포가 바뀌면 다시 만들어야 한다.
- 만들 때 테이블을 읽는다(50만 건에 5초). 운영에서는 DBA 영역이다.

## 3. 같은 쿼리, 히스토그램 있음 — 조인 순서가 뒤집힌다

```text
table  type    key      rows    filtered
o      ALL     NULL     497908   1.02     ← REFUND 1%
c      eq_ref  PRIMARY       1  84.85     ← grade='N' 85%
```

```text
-> Nested loop inner join  (actual time=0.243..209 rows=4171)
    -> Filter: (o.status = 'REFUND')
         (rows=5065) (actual ... rows=4969 loops=1)       ← 거의 정확
        -> Table scan on o  (actual rows=500000)
    -> Filter: (c.grade = 'N')  (actual ... loops=4969)
        -> Single-row index lookup on c using PRIMARY

시간: 0.18초, 0.17초
```

```text
히스토그램 없음                      히스토그램 있음
c 2만 스캔 → N 16,969명             o 50만 스캔 → REFUND 4,969건
  └ 명마다 orders 인덱스 조회          └ 건마다 customer PK 조회
    16,969 × 25 = 약 42만 행             4,969 × 1 = 4,969 행
1.15초                               0.17초
```

**결과는 같고(4,171건) 시간만 7배 차이 난다.** Q2의 답이다. 추정이 틀리면 결과는 맞고, 느려진다.

### 힌트로 옛 순서를 강제하면

```sql
SELECT /*+ JOIN_ORDER(c, o) */ COUNT(*), SUM(o.amount) ...
-- 1.21초
```

히스토그램이 있어도 힌트가 이긴다. 힌트는 **"쓴 시점의 데이터"에 맞춘 고정값**이다.
데이터 분포가 바뀌면 그때는 맞았던 힌트가 발목을 잡는다.

## 4. 인덱스를 "안 쓴" 이유 — 비용으로 보기

02 실습의 수수께끼: 반년치 `SUM(amount)`는 날짜 인덱스가 있는데도 풀 스캔이었다.

### 4-1. Last_query_cost

```text
                                  Last_query_cost   시간
옵티마이저 선택 (ALL)                   50,375.8      0.14초
FORCE INDEX (idx_orders_date)           78,124.8      0.23초
```

`SHOW SESSION STATUS LIKE 'Last_query_cost'`는 **직전 쿼리**의 추정 비용이다. `performance_schema` 없이도 된다.

### 4-2. 옵티마이저 트레이스 — 후보별 비용

```sql
SET optimizer_trace = 'enabled=on';
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SELECT JSON_EXTRACT(trace, '$**.table_scan') ...
FROM information_schema.optimizer_trace\G
SET optimizer_trace = 'enabled=off';
```

```text
table_scan: [{"cost": 50377.9, "rows": 497908}]
       idx: ["idx_orders_date"]
  idx_rows: [173610]
  idx_cost: [60763.8]
     cause: ["cost"]          ← 비용에서 져서 탈락
```

인덱스로 17만 행(추정)을 하나씩 원본에 찾아가는 비용(60,764)이 통째로 읽는 비용(50,378)보다 크다.
실제 시간도 그 판단과 맞았다. **옵티마이저가 틀린 게 아니라, 질문이 넓은 것이다.**

> 트레이스는 세션 단위이고 마지막 쿼리 하나만 남는다. 운영에서도 SELECT의 `EXPLAIN`에 걸어 볼 수 있다(실행 없이 계획만).

## 5. 힌트 — 문법과 주의할 점

### 한눈에

```text
[인덱스 힌트] 테이블 이름 바로 뒤 (옛 문법)
  USE INDEX (ix)       이것들 중에서만 골라라 (풀 스캔은 여전히 후보)
  FORCE INDEX (ix)     풀 스캔은 아주 비싼 것으로 쳐라
  IGNORE INDEX (ix)    이건 없는 셈 쳐라

[옵티마이저 힌트] SELECT 바로 뒤 /*+ ... */ (8.0)
  INDEX(t ix) / NO_INDEX(t ix)         8.0.20+, 인덱스 힌트의 새 문법
  JOIN_ORDER(a, b) / JOIN_PREFIX(a)    조인 순서
  JOIN_FIXED_ORDER()                   FROM에 쓴 순서대로 (STRAIGHT_JOIN)
  MERGE(cte) / NO_MERGE(cte)           CTE·파생 테이블 병합 (05 실습)
  SET_VAR(변수 = 값)                   이 문장에만 세션 변수 적용
  MAX_EXECUTION_TIME(ms)               SELECT 시간 상한
```

### 5-1. 오타는 에러 없이 무시된다

```text
EXPLAIN SELECT /*+ INDEX(o idx_nope) */ COUNT(*)
FROM orders o WHERE customer_id = 1;
→ 계획은 정상 (idx_orders_customer). 에러 없음

SHOW WARNINGS;
Warning 3128  Unresolved name `o`@`select#1` `idx_nope` for INDEX hint
```

옛 문법은 반대로 에러를 낸다.

```text
EXPLAIN SELECT COUNT(*) FROM orders o FORCE INDEX (idx_nope) ...
ERROR 1176 (42000): Key 'idx_nope' doesn't exist in table 'o'
```

옵티마이저 힌트는 **주석 문법**이다. 그래서 이해하지 못하면 무시한다. 힌트를 썼다면 `EXPLAIN` 다음에 **`SHOW WARNINGS`까지** 보는 것을 한 세트로 한다.
05 실습의 `NO_MERGE` 별칭 문제도 이 경고로 찾았다.

### 5-2. 운영 안전장치 — MAX_EXECUTION_TIME

```text
SELECT /*+ MAX_EXECUTION_TIME(200) */ COUNT(*)
FROM orders a JOIN orders b ON a.amount = b.amount
WHERE a.order_id < 3000;

ERROR 3024 (HY000): Query execution was interrupted,
                    maximum statement execution time exceeded
```

0.2초에 끊겼다. 운영에서 처음 보는 무거운 SELECT를 확인해야 할 때 **상한을 걸어 두는** 용도로 쓴다.
SELECT(읽기 전용)에만 적용된다. UPDATE · DELETE에는 걸리지 않는다.

### 5-3. SET_VAR — 이 문장 하나에만

```text
EXPLAIN SELECT * FROM orders WHERE order_date (하루 범위);
→ range  idx_orders_date  Using index condition

EXPLAIN SELECT /*+ SET_VAR(optimizer_switch =
                 'index_condition_pushdown=off') */ * ...;
→ range  idx_orders_date  Using where
```

세션 전체를 바꾸지 않고 비교 실험을 할 때 편하다. `sort_buffer_size`처럼 정렬이 디스크로 넘칠 때 그 쿼리만 키우는 용도로도 쓴다.

---

## 언제 힌트를 쓰나

```text
1순위  쿼리를 고친다 (03 패턴, 04 ORDER BY, 05 구조)
2순위  통계를 고친다 (ANALYZE TABLE, 히스토그램 — DBA와 협의)
3순위  인덱스를 제안한다 (근거 첨부)
4순위  힌트 (위가 다 막혔을 때, 이유를 주석으로 남기고)
```

힌트는 데이터가 바뀌어도 그대로 남는다. 쓴다면 **왜 썼는지, 어떤 데이터 분포를 가정했는지**를 주석으로 남긴다.

## 예측 채점

| #   | 답                                                                       |
| --- | ------------------------------------------------------------------------ |
| Q1  | 10% (2,011명). 실제 16,969명                                             |
| Q2  | 결과는 맞고 느려진다. 1.15초 vs 0.17초                                   |
| Q3  | 아니다. 분포표만 저장한다. 추정에만 쓰이고 검색에는 쓰이지 않는다        |
| Q4  | 아니다. 0.14초 → 0.23초. 비용 50,378 vs 78,125                           |
| Q5  | 옵티마이저 힌트는 경고 3128만 내고 무시한다. 옛 인덱스 힌트는 ERROR 1176 |

## 다른 엔진에서는

| 주제       | MySQL 8.0                                  | Oracle                           | PostgreSQL                              |
| ---------- | ------------------------------------------ | -------------------------------- | --------------------------------------- |
| 통계 수집  | InnoDB 자동(10% 변경 시) + `ANALYZE TABLE` | `DBMS_STATS` (야간 자동 작업)    | autovacuum의 auto-analyze               |
| 히스토그램 | 수동(`UPDATE HISTOGRAM`)                   | 자동 수집 가능(`METHOD_OPT`)     | `ANALYZE`가 항상 수집(`pg_stats`)       |
| 힌트       | `/*+ */` + 인덱스 힌트                     | `/*+ */` 매우 풍부, 업계 표준 격 | **공식 힌트 없음**(확장 `pg_hint_plan`) |
| 계획 고정  | 없음(힌트로)                               | SQL Plan Baseline, SQL Profile   | 없음                                    |
| 시간 상한  | `MAX_EXECUTION_TIME`                       | Resource Manager                 | `statement_timeout`                     |

- MySQL은 히스토그램이 **자동이 아니다.** Oracle · PG에서 당연하던 컬럼 분포 통계가 기본으로 없다는 뜻이다. 그래서 인덱스 없는 컬럼 조건의 추정이 자주 틀린다(01의 `filtered 10.00`).
- **Impala**는 `COMPUTE STATS`를 하지 않으면 행 수를 모른다(-1). 그러면 조인 순서와 **브로드캐스트/셔플 선택**이 엉망이 된다. 분산 엔진에서는 작은 테이블을 모든 노드에 복사(broadcast)할지, 양쪽을 키로 재분배(shuffle)할지가 통계로 정해진다. Impala에서 "통계 먼저"가 MySQL보다 훨씬 중요한 이유다. 힌트는 `/* +BROADCAST */`, `/* +SHUFFLE */`, `STRAIGHT_JOIN`.

## 실제로 쓸 때

- [ ] EXPLAIN의 `rows × filtered`(추정)와 실제 건수가 **10배 이상** 다르면 통계 문제를 의심한다
- [ ] 인덱스 없는 컬럼 조건(`filtered 10.00`, `33.33` 같은 딱 떨어지는 값)은 "근거 없음" 신호다
- [ ] 인덱스를 왜 안 쓰는지 궁금하면 `optimizer_trace`의 `range_scan_alternatives` → `cause`를 본다
- [ ] 힌트를 썼다면 `SHOW WARNINGS`. 3128이 있으면 무시된 것이다
- [ ] 운영에서 처음 보는 무거운 SELECT는 `/*+ MAX_EXECUTION_TIME(ms) */`로 상한을 건다
- [ ] 히스토그램·`ANALYZE TABLE`은 **DBA와 협의**한다. 테이블을 읽고, 실행 계획이 일제히 바뀔 수 있다

# 05. WITH(CTE)와 구체화

> SQL 파일: [`sql/05_cte.sql`](../sql/05_cte.sql) · 앞 실습: [04 LATERAL](04-lateral.md)
>
> "WITH로 미리 걸러 두면 빠르겠지?" — MySQL에서는 꼭 그렇지 않다.
> CTE가 **병합**되면 손해가 없다. 그런데 **구체화**되면 원본 인덱스와 끊어진다.
> 특히 04처럼 반복 조회(LATERAL) 안에서 구체화된 CTE를 읽으면, 좋은 인덱스를 만들어 둬도 쓰이지 않는다.

## 용어 두 개

```text
 병합 (merge)                         구체화 (materialize)
 ────────────                         ────────────────────
 WITH r AS (SELECT .. FROM orders ..)  WITH r AS (SELECT .. GROUP BY ..)
 SELECT .. FROM r WHERE ..             SELECT .. FROM r ..

 → 풀어 쓴 것처럼 바깥 쿼리에 녹임     → 결과를 내부 임시 테이블로 한 번 만듦
 → orders의 인덱스를 그대로 씀         → 이후엔 임시 테이블을 읽음
                                       → 원본 인덱스 X, <auto_key0>만
```

`<auto_key0>`는 MySQL이 임시 테이블에 **조인 컬럼 하나짜리 인덱스**를 자동으로 붙인 것이다.
있으면 찾기는 되지만 정렬 순서까지 갖춘 복합 인덱스는 아니다.

## 먼저 예측해 보기

| #   | 질문                                                                                 |
| --- | ------------------------------------------------------------------------------------ |
| Q1  | 한 번만 참조하는 단순 CTE는 병합될까 구체화될까?                                     |
| Q2  | 두 번 참조하면? GROUP BY가 있으면? UNION ALL이면?                                    |
| Q3  | 구체화된 CTE를 LATERAL 안에서 읽으면 CTE는 바깥 행마다 다시 만들어질까, 한 번만일까? |
| Q4  | 그때 orders의 `(product_id, order_date)` 인덱스가 쓰일까?                            |
| Q5  | 바깥 70건과 1,700건일 때 구체화 비용은 어떻게 보일까?                                |

```bash
./mysql.sh < sql/05_cte.sql
```

---

## 1. 병합되는 CTE

`FORMAT=TREE`에 `Materialize`가 없으면 병합된 것이다.

```text
-- 1-1. 한 번 참조
WITH recent AS (SELECT .. FROM orders WHERE order_date >= '2025-07-01')
SELECT * FROM recent WHERE product_id = 5;

-> Filter: (orders.order_date >= '2025-07-01')  (rows=81.3)
    -> Index lookup on orders using idx_orders_product (product_id=5)
```

`product_id = 5`는 CTE 바깥에 쓴 조건인데, 원본 `orders`의 인덱스로 바로 찾았다.

```text
-- 1-2. 두 번 참조 (자기 자신과 조인)
-> Nested loop inner join
    -> Index lookup on orders using idx_orders_product (product_id=5)
    -> Single-row index lookup on orders using uk_order_no
```

8.0은 두 번 참조해도 **각 자리에 따로 병합**할 수 있다. 두 자리 모두 원본 인덱스를 쓴다.

## 2. 구체화되는 CTE

```text
-- 2-1. GROUP BY
WITH ps AS (SELECT product_id, COUNT(*), MAX(order_date)
            FROM orders GROUP BY product_id)
SELECT .. FROM product p JOIN ps ON ps.product_id = p.product_id
WHERE p.product_id <= 10;

-> Nested loop inner join
    -> Index range scan on p using PRIMARY  (rows=10)
    -> Index lookup on ps using <auto_key0> (product_id=p.product_id)
        -> Materialize CTE ps  (rows=2033)
            -> Group aggregate: count(0), max(orders.order_date)
                -> Index scan on orders using idx_orders_product
                     (rows=497908)
```

상품 10개만 필요한데 **2,000개 상품 전부의 집계를 먼저 만들었다**(50만 행 스캔).
집계는 병합할 수 없기 때문이다.
그 밖에 병합되지 않는 경우: `DISTINCT`, `LIMIT`, `UNION`/`UNION ALL`, 윈도 함수, 재귀 CTE, 그리고 `NO_MERGE` 힌트.

> 이 경우의 고침: 필요한 상품 범위를 CTE **안에** 넣는다(`WHERE product_id <= 10 GROUP BY ...`).
> 또는 LATERAL로 "상품마다 집계"를 하게 한다. 바깥 조건이 CTE 안으로 들어가지 않으면 전체를 집계한다.

### 힌트로 강제 구체화 — 그리고 조건 밀어 넣기

```text
WITH recent AS (...)
SELECT /*+ NO_MERGE(recent) */ * FROM recent WHERE product_id = 5;

-> Table scan on recent
    -> Materialize CTE recent  (rows=81.3)
        -> Filter: (orders.order_date >= '2025-07-01')
            -> Index lookup on orders using idx_orders_product
                 (product_id=5)
```

구체화됐지만 바깥의 `product_id = 5`가 **CTE 안으로 밀려 들어갔다**(8.0.22+ derived condition pushdown).
그래서 81행짜리 임시 테이블만 만들었다. 이 최적화는 바깥 조건이 **상수**일 때 된다.
LATERAL처럼 **바깥 행마다 값이 바뀌면** 밀어 넣을 수 없다. 그게 다음 절의 문제다.

> **힌트 이름 규칙.** `NO_MERGE(이름)`은 그 CTE를 **읽는 쿼리 블록**에 쓰고, FROM에 별칭을 붙였다면 **별칭**을 쓴다.
> 틀리면 에러 없이 무시되고 경고 3128(`Unresolved name`)만 남는다. 힌트를 쓴 뒤에는 `SHOW WARNINGS`로 확인한다([08 실습](08-stats-hints.md)).

## 3. 구체화된 CTE + LATERAL = 원본 인덱스와 단절

04의 제안 인덱스 `(product_id, order_date)`를 만들어 둔 상태다. 같은 LATERAL 쿼리에서 CTE만 병합/구체화로 바꿔 본다.

**3-1. 병합** (70건, 11ms)

```text
-> Nested loop inner join  (actual time=0.174..11.3 rows=210)
    -> Index range scan on p using PRIMARY  (rows=70)
    -> Table scan on r  (actual ... loops=70)
        -> Limit: 3 row(s)
            -> Index lookup on orders using idx_orders_product_date
                 (product_id=p.product_id) (reverse)
                 (actual time=0.153..0.154 rows=3 loops=70)
```

04의 C′와 같다. 1회 3행, 정렬 없음.

**3-2. 구체화** (`NO_MERGE`, 70건, 414ms)

```text
-> Nested loop inner join  (actual time=412..414 rows=210)
    -> Index range scan on p using PRIMARY  (rows=70)
    -> Table scan on r  (actual time=5.91..5.91 rows=3 loops=70)
        -> Limit: 3 row(s)
            -> Sort: recent.product_id DESC, recent.order_date DESC,
                 limit input to 3 row(s) per chunk     ← 정렬이 돌아옴
                -> Index lookup on recent using <auto_key0>
                     (product_id=p.product_id)
                     (actual rows=42.2 loops=70)
                    -> Materialize CTE recent
                         (actual time=412..412 rows=83382 loops=1)
                        -> Table scan on orders  (rows=500000)
```

```text
병합                               구체화
p(70) ─loop─▶ orders 인덱스         orders 50만 ─▶ [CTE 임시 테이블 8.3만]
              (product_id,date)     (1번, 약 0.4초)        │
              거꾸로 3행                                     │ <auto_key0>
                                    p(70) ─loop─▶ product_id로 42행 찾고
                                                  매번 정렬해서 3행
```

- **Q3의 답: 한 번만 만든다**(`loops=1`). 바깥 행마다 다시 만들지는 않는다.
- 하지만 그 한 번이 **조건 밀어 넣기 없이 7월 이후 전체(83,382행)** 를 만드느라 0.41초가 걸렸다.
- 그리고 매 루프마다 `<auto_key0>`로 42행을 찾아 **다시 정렬**한다. 원본의 좋은 인덱스는 계획에서 사라졌다.

**3-3. 현실에서 구체화되는 이유 — UNION ALL** (70건, 582ms)

완료 주문과 환불 주문(음수)을 합친 "순매출 목록" CTE다. 힌트 없이도 `UNION ALL` 때문에 구체화된다.

```text
-> Materialize union CTE recent  (actual time=580..580 rows=67522)
    -> Filter: (status = 'DONE' and ...)   -> Table scan on orders
    -> Filter: (status = 'REFUND' and ...) -> Table scan on orders
```

50만 행 풀 스캔을 **두 번** 했다. 실무에서 CTE가 구체화되는 흔한 모양이다.

### 측정 정리

```text
                               70건     1,700건
───────────────────────────  ───────  ────────
3-1 병합 CTE                   0.01초    0.18초
3-2 구체화 CTE (NO_MERGE)      0.41초    0.41초
3-3 UNION ALL CTE              0.58초      -
4   CTE는 바깥 목록에만          -       0.16초
```

- 구체화 비용(0.36~0.41초)은 **건수와 상관없이 고정**으로 붙는다. 70건이면 병합의 40배, 1,700건이면 2.3배다.
- 1,700건에서 전체 시간을 건수로 나눈 평균은 구체화 약 0.24ms(0.41초 ÷ 1,700), 병합 약 0.1ms(0.18초 ÷ 1,700)다. 구체화 쪽 평균에는 고정 비용이 나뉘어 들어 있어서, 건수가 늘면 평균은 내려간다. 루프 한 번의 순수 비용끼리 비교하는 것은 이 측정으로는 갈라내지 못했다.

## 4. CTE를 바깥(목록) 쪽에 두기

CTE로는 **작은 목록**을 정의하고, 큰 테이블은 LATERAL 안에서 **원본을 직접** 읽는다.

```sql
WITH target AS (                      -- 목록: 작다
  SELECT product_id, product_name FROM product WHERE product_id <= @n
)
SELECT /*+ NO_MERGE(t) */ ...         -- 일부러 구체화해도
FROM target t
JOIN LATERAL (
  SELECT o.order_no, o.order_date FROM orders o      -- 원본 직접
  WHERE o.product_id = t.product_id AND o.order_date >= '2025-07-01'
  ORDER BY o.product_id DESC, o.order_date DESC LIMIT 3
) AS r ON TRUE;
```

```text
-> Nested loop inner join  (actual time=1.19..163 rows=5100)
    -> Table scan on t
        -> Materialize CTE target  (actual time=1.03..1.03 rows=1700)
    -> Table scan on r  (loops=1700)
        -> Limit: 3 row(s)
            -> Index lookup on o using idx_orders_product_date
                 (product_id=t.product_id) (reverse)
                 (actual rows=3 loops=1700)
```

목록 CTE는 구체화돼도 1ms다. 안쪽은 원본 인덱스로 3행씩 읽는다. 1,700건 0.16초.

## 정리 — CTE는 읽기 좋게 이름 붙이는 도구다

- **병합되면** 풀어 쓴 것과 같다. 손해도 이득도 없다.
- **구체화되면** 원본 인덱스와 끊어진다. **큰 집합을 CTE로 만들어 놓고 반복 조회**(LATERAL · 상관 서브쿼리)하는 모양은 피한다.
- 반복 조회할 큰 테이블은 원본을 직접 읽고, CTE는 작은 목록 쪽에 둔다.
- 집계 CTE는 필요한 범위를 **CTE 안에** 넣는다.

---

## 예측 채점

| #   | 답                                                                 |
| --- | ------------------------------------------------------------------ |
| Q1  | 병합. `Materialize`가 없고 원본 인덱스를 쓴다                      |
| Q2  | 두 번 참조 → 여전히 병합(8.0). GROUP BY · UNION ALL → 구체화       |
| Q3  | 한 번만(`loops=1`). 다만 조건 밀어 넣기가 안 돼서 큰 집합을 만든다 |
| Q4  | 안 쓰인다. `<auto_key0>` 조회 + 매번 Sort                          |
| Q5  | 고정 비용 약 0.4초가 붙는다. 70건이면 0.01초 → 0.41초              |

## 다른 엔진에서는

| 엔진       | CTE 기본 동작                                                                                                                   |
| ---------- | ------------------------------------------------------------------------------------------------------------------------------- |
| PostgreSQL | 11 이하: **항상 구체화**(최적화 장벽). 12+: 한 번 참조 · 부작용 없으면 인라인. `AS MATERIALIZED` / `AS NOT MATERIALIZED`로 지정 |
| Oracle     | 인라인이 기본. 여러 번 참조하면 임시 테이블로 바꿀 수 있음. `/*+ MATERIALIZE */`, `/*+ INLINE */` 힌트                          |
| MySQL 8.0  | 병합이 기본. 병합 불가 구문이면 구체화. `MERGE` / `NO_MERGE` 힌트                                                               |
| Impala     | 인라인(뷰처럼 펼침). 분산 엔진이라 "임시 테이블"보다 **같은 스캔을 두 번 하는지**가 관심사                                      |

- PG 11 이전 경험이 있다면 "CTE = 최적화 장벽"으로 기억하고 있을 수 있다. MySQL 8.0은 기본이 병합이라 다르다.
- 어느 엔진이든 **실행 계획에서 Materialize/CTE Scan이 보이는지** 확인하는 것이 출발점이다.

## 실제로 쓸 때

- [ ] 느린 쿼리에 WITH가 있으면 `FORMAT=TREE`에서 **`Materialize CTE`** 가 있는지 먼저 본다
- [ ] 구체화된 CTE의 `rows`가 크고, 그것을 **반복 조회**(loops > 1)한다면 구조를 바꾼다
- [ ] 바꾸는 방향: 큰 테이블은 원본 직접 읽기, CTE는 작은 목록 쪽으로, 집계는 범위를 CTE 안에
- [ ] 힌트를 썼다면 `SHOW WARNINGS`로 3128(무시됨)이 없는지 확인한다

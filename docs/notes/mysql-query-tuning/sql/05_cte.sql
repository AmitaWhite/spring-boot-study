-- ===========================================================================
-- 05. WITH(CTE) 와 구체화(Materialize)
-- ===========================================================================
-- 용어
--   병합(merge)     : CTE 를 "그 자리에 풀어 쓴 것"처럼 바깥 쿼리에 녹인다.
--                    원본 테이블의 인덱스를 그대로 쓸 수 있다.
--   구체화(materialize): CTE 결과를 내부 임시 테이블로 한 번 만들어 둔다.
--                    그 뒤로는 원본이 아니라 임시 테이블을 읽는다.
--                    → 원본 인덱스는 못 쓰고, MySQL 이 임시로 만든
--                      <auto_key0> 인덱스(조인 컬럼 하나짜리)만 쓸 수 있다.
--
-- (1) 무엇을 보려는가
--   - 어떤 CTE 가 병합되고, 어떤 CTE 가 구체화되는지 FORMAT=TREE 로 확인
--   - 구체화된 CTE 를 LATERAL 안쪽에서 조회하면, 원본의 좋은 인덱스
--     (04 의 제안 인덱스)를 못 쓴다
--   - CTE 를 바깥(구동, 목록) 쪽에 두고 안쪽은 원본을 직접 읽으면?
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. 한 번만 참조하는 단순 CTE 는 병합될까 구체화될까?
--   Q2. 두 번 참조하면? GROUP BY 가 있으면? UNION ALL 이면?
--   Q3. 구체화된 CTE 를 LATERAL 안에서 읽을 때, CTE 는 바깥 행마다
--       다시 만들어질까, 한 번만 만들어질까?
--   Q4. 그 경우 orders 의 (product_id, order_date) 인덱스가 쓰일까?
--   Q5. 바깥 건수가 70건일 때와 1700건일 때, 구체화 비용은 어떻게 보일까?
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. 병합되는 CTE
-- ---------------------------------------------------------------------------
-- 1-1. 한 번 참조, 단순 필터 → 병합. TREE 에 "Materialize" 가 없다.
--      원본 orders 의 idx_orders_product 를 그대로 쓴다.
EXPLAIN FORMAT=TREE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT * FROM recent WHERE product_id = 5;

-- 1-2. 두 번 참조해도 8.0 은 각 자리에 병합할 수 있다
EXPLAIN FORMAT=TREE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT a.order_no
FROM recent a JOIN recent b ON b.order_no = a.order_no
WHERE a.product_id = 5;

-- ---------------------------------------------------------------------------
-- 2. 구체화되는 CTE
-- ---------------------------------------------------------------------------
-- 2-1. GROUP BY (집계) → 병합 불가. "Materialize CTE" + <auto_key0>
EXPLAIN FORMAT=TREE
WITH ps AS (
  SELECT product_id, COUNT(*) AS cnt, MAX(order_date) AS last_at
  FROM orders GROUP BY product_id
)
SELECT p.product_name, ps.cnt, ps.last_at
FROM product p JOIN ps ON ps.product_id = p.product_id
WHERE p.product_id <= 10;
-- 그 밖에 병합이 안 되는 것: DISTINCT, LIMIT, UNION / UNION ALL,
-- 윈도우 함수, 재귀 CTE, 집계 함수. 그리고 힌트 NO_MERGE.

-- 2-2. 힌트로 강제: NO_MERGE(이름) — 그 CTE 를 "읽는" 쿼리 블록에 쓴다
--      별칭을 붙였으면 별칭으로. 잘못 쓰면 경고(3128)만 남기고 무시된다
EXPLAIN FORMAT=TREE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT /*+ NO_MERGE(recent) */ * FROM recent WHERE product_id = 5;

-- ---------------------------------------------------------------------------
-- 3. 구체화된 CTE 를 LATERAL 안쪽에서 — 원본 인덱스를 못 쓴다
-- ---------------------------------------------------------------------------
-- 04 의 제안 인덱스가 있는 상태로 비교한다
CREATE INDEX idx_orders_product_date ON orders (product_id, order_date);

-- 3-1. 병합되는 CTE + LATERAL (04 의 C' 와 같은 계획이 나와야 한다)
SET @n = 70;
EXPLAIN ANALYZE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT p.product_id, p.product_name, r.order_no, r.order_date
FROM product p
JOIN LATERAL (
  SELECT order_no, order_date FROM recent
  WHERE recent.product_id = p.product_id
  ORDER BY recent.product_id DESC, recent.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄: Index lookup on orders using idx_orders_product_date (reverse)

-- 3-2. 같은 쿼리, CTE 만 구체화 (LATERAL 블록에 NO_MERGE)
EXPLAIN ANALYZE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT p.product_id, p.product_name, r.order_no, r.order_date
FROM product p
JOIN LATERAL (
  SELECT /*+ NO_MERGE(recent) */ order_no, order_date FROM recent
  WHERE recent.product_id = p.product_id
  ORDER BY recent.product_id DESC, recent.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄:
--   -> Materialize CTE recent ... rows=83382 loops=1   ← 한 번만 만든다
--        -> Table scan on orders ... rows=500000
--   -> Index lookup on recent using <auto_key0> (product_id=...) loops=70
--   -> Sort: ... per chunk                               ← 정렬이 돌아왔다
--   orders 의 (product_id, order_date) 인덱스는 더 이상 안 보인다

-- 3-3. 현실적인 구체화 사유: 두 출처를 UNION ALL 로 합친 CTE
--      (완료 주문 + 환불 주문을 음수로 — 순매출 목록 같은 모양)
EXPLAIN ANALYZE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01' AND status = 'DONE'
  UNION ALL
  SELECT product_id, order_no, order_date, -amount
  FROM orders WHERE order_date >= '2025-07-01' AND status = 'REFUND'
)
SELECT p.product_id, p.product_name, r.order_no, r.order_date
FROM product p
JOIN LATERAL (
  SELECT order_no, order_date FROM recent
  WHERE recent.product_id = p.product_id
  ORDER BY recent.product_id DESC, recent.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- 1700건에서도 비교 (3-1 vs 3-2)
SET @n = 1700;
EXPLAIN ANALYZE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT p.product_id, p.product_name, r.order_no, r.order_date
FROM product p
JOIN LATERAL (
  SELECT order_no, order_date FROM recent
  WHERE recent.product_id = p.product_id
  ORDER BY recent.product_id DESC, recent.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

EXPLAIN ANALYZE
WITH recent AS (
  SELECT product_id, order_no, order_date, amount
  FROM orders WHERE order_date >= '2025-07-01'
)
SELECT p.product_id, p.product_name, r.order_no, r.order_date
FROM product p
JOIN LATERAL (
  SELECT /*+ NO_MERGE(recent) */ order_no, order_date FROM recent
  WHERE recent.product_id = p.product_id
  ORDER BY recent.product_id DESC, recent.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- ---------------------------------------------------------------------------
-- 4. CTE 를 바깥(구동) 쪽에 두기
-- ---------------------------------------------------------------------------
-- CTE 로는 "목록(바깥 행)"을 정의하고, 큰 테이블(orders)은 LATERAL 안에서
-- 원본을 직접 읽는다. 목록 CTE 가 구체화되든 말든 작으니 상관없고,
-- 안쪽은 원본 인덱스를 그대로 쓴다.
SET @n = 1700;
EXPLAIN ANALYZE
WITH target AS (                      -- 목록: 상품 중 일부 (작다)
  SELECT product_id, product_name
  FROM product WHERE product_id <= @n
)
SELECT /*+ NO_MERGE(t) */             -- 일부러 구체화. 힌트엔 별칭(t)을 쓴다
       t.product_id, t.product_name, r.order_no, r.order_date
FROM target t
JOIN LATERAL (
  SELECT o.order_no, o.order_date FROM orders o
  WHERE o.product_id = t.product_id
    AND o.order_date >= '2025-07-01'
  ORDER BY o.product_id DESC, o.order_date DESC LIMIT 3
) AS r ON TRUE;
-- 볼 줄:
--   -> Materialize CTE target ... rows=1700        (작은 목록을 한 번)
--   -> Index lookup on o using idx_orders_product_date (...) (reverse) rows=3

DROP INDEX idx_orders_product_date ON orders;

-- 정리
--   CTE 는 "읽기 좋게 이름 붙이는 도구"지 성능 도구가 아니다.
--   - 병합되면 풀어 쓴 것과 같다 (손해 없음)
--   - 구체화되면 원본 인덱스와 단절된다 → 큰 집합을 CTE 로 만들어 놓고
--     반복 조회(LATERAL · 상관 서브쿼리)하는 모양을 피한다
--   - 반복 조회할 큰 테이블은 원본을 직접, CTE 는 작은 목록 쪽에

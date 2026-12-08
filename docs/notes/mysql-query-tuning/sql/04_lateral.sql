-- ===========================================================================
-- 04. LATERAL 과 건수 비례 지연
-- ===========================================================================
-- 현장 상황(재현 대상)
--   기존 목록 쿼리에 "항목마다 최근 N건" 을 붙이려고 LATERAL 을 추가했다.
--   목록이 70건일 때 0.8초, 1,700건일 때 20초 — 시간이 건수에 거의 정비례.
--
-- 이 실습의 모델
--   기존 쿼리 : 상품 목록 (product, product_id <= @n 으로 건수 조절)
--   추가 부분 : 상품마다 최근 주문 3건 (orders, 상품당 약 250건)
--
-- (1) 무엇을 보려는가
--   - LATERAL 안쪽 서브쿼리는 바깥 "행마다" 한 번씩 다시 실행된다
--     (EXPLAIN ANALYZE 의 loops = 바깥 행 수)
--   - 그래서 전체 시간 ≈ 기존 쿼리 시간 + 바깥 행 수 × 1회 비용
--   - 1회 비용은 안쪽에서 "몇 건을 읽느냐"가 결정한다
--       A1. 연결 컬럼 인덱스 없음, 정렬 컬럼(order_date) 인덱스만 있음
--           → 최근 주문부터 거꾸로 훑으며 이 상품 주문 3건이 나올 때까지
--       A2. 쓸 인덱스가 전혀 없음 → 1회마다 50만 건 풀 스캔 + 정렬
--       B.  연결 컬럼만 (product_id)  → 1회마다 ~250건 읽고 정렬
--       C.  (연결 컬럼, 정렬 컬럼) 제안 → 3건만 읽고 끝 ... 일까?
--   - 같은 결과를 ROW_NUMBER() 로 쓰면?
--   - "기존 쿼리 탓인가, 내가 추가한 부분 탓인가"를 가르는 절차
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. @n = 70 일 때 EXPLAIN ANALYZE 에서 안쪽 노드의 loops 는?
--   Q2. B 에서 @n 을 70 → 500 → 1700 으로 늘리면 시간은 몇 배씩?
--   Q3. A1 에서 70 · 500 · 1700건은 각각 몇 초? (현장 수치와 비교)
--   Q4. C 인덱스를 만들면 1회 비용은 몇 분의 1 이 될까?
--       만들기만 하면 끝일까? 실행 계획의 Sort 줄이 사라질까?
--   Q5. ROW_NUMBER() 버전은 LATERAL 보다 빠를까 느릴까?
--
-- 시간 재기: 결과가 수천 행이라 화면이 넘치므로 EXPLAIN ANALYZE 로 잰다.
--   맨 윗줄 (actual time=첫행..마지막행) 의 마지막 값(ms) = 전체 시간.
--   그냥 실행해 보고 싶으면 EXPLAIN ANALYZE 를 지우고 돌리면
--   "5100 rows in set (x.xx sec)" 로 나온다.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 0. 기존 쿼리 — LATERAL 붙이기 전
-- ---------------------------------------------------------------------------
SET @n = 70;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, p.category, p.price
FROM product p
WHERE p.product_id <= @n;

-- ---------------------------------------------------------------------------
-- 1. LATERAL 추가 — 안쪽 인덱스는 기존 그대로 (B: product_id 단일)
-- ---------------------------------------------------------------------------
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o
  WHERE o.product_id = p.product_id        -- 연결 컬럼
  ORDER BY o.order_date DESC               -- 정렬 컬럼
  LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄:
--   -> Materialize (invalidate on row from p) ... loops=70
--        바깥 행이 바뀔 때마다 안쪽 결과를 버리고 다시 만든다
--   -> Index lookup on o using idx_orders_product ... rows=252 loops=70
--        1회에 252건씩, 70번
--   -> Sort: o.order_date DESC, limit input to 3 row(s) per chunk
--        252건을 매번 정렬해서 3건만 쓴다

-- 건수 늘려 가며 (B)
SET @n = 500;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

SET @n = 1700;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- ---------------------------------------------------------------------------
-- 2. A — 연결 컬럼(product_id) 인덱스가 없다면 (IGNORE INDEX 로 흉내)
-- ---------------------------------------------------------------------------
-- A1. order_date 인덱스는 있다 → 옵티마이저는 "최근 주문부터 거꾸로 훑으며
--     product_id 가 맞는 3건을 찾으면 멈춘다"를 고른다.
--     !! 1700건은 20초 넘게 걸린다
SET @n = 70;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o IGNORE INDEX (idx_orders_product)
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄:
--   -> Index scan on o using idx_orders_date (reverse) ... rows=6501 loops=70
--   1회에 6,501건을 훑어야 이 상품 주문 3건이 나온다

SET @n = 500;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o IGNORE INDEX (idx_orders_product)
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

SET @n = 1700;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o IGNORE INDEX (idx_orders_product)
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- A2. 쓸 인덱스가 아예 없다면 → 1회마다 50만 건 풀 스캔. 10건 · 30건만.
SET @n = 10;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o IGNORE INDEX (idx_orders_product, idx_orders_date)
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

SET @n = 30;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount
  FROM orders o IGNORE INDEX (idx_orders_product, idx_orders_date)
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- ---------------------------------------------------------------------------
-- 3. C — 제안 인덱스 (연결 컬럼, 정렬 컬럼)
-- ---------------------------------------------------------------------------
CREATE INDEX idx_orders_product_date ON orders (product_id, order_date);

SET @n = 70;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄: 기대와 달리 Sort 가 그대로 남는다!
--   -> Sort: o.order_date DESC, limit input to 3 row(s) per chunk
--   -> Index lookup on o using idx_orders_product ... rows=252
--   새 인덱스를 두고 옛 (product_id) 인덱스로 250건을 읽어 정렬한다.
--   상수로 찾으면(WHERE product_id = 5) 새 인덱스로 3건만 거꾸로 읽는데,
--   바깥 행 값으로 찾는 LATERAL 안에서는 8.0 옵티마이저가
--   "인덱스 순서 = 정렬 순서"를 알아보지 못한다.
--   FORCE INDEX (idx_orders_product_date) 를 줘도 Sort 는 남는다.
EXPLAIN ANALYZE
SELECT o.order_no, o.order_date, o.amount FROM orders o
WHERE o.product_id = 5 ORDER BY o.order_date DESC LIMIT 3;

-- C'. 쿼리 한 줄 수정: ORDER BY 에 연결 컬럼을 앞에 붙인다.
--     product_id 는 어차피 한 값이라 결과 순서는 똑같다.
--     인덱스 (product_id, order_date) 와 ORDER BY 모양이 같아져서
--     옵티마이저가 "거꾸로 3건만" 을 고른다.
SET @n = 70;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id
  ORDER BY o.product_id DESC, o.order_date DESC     -- ← 여기만 바뀜
  LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;
-- 볼 줄: Sort 가 사라지고
--   -> Index lookup on o using idx_orders_product_date (...) (reverse) rows=3

SET @n = 500;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id
  ORDER BY o.product_id DESC, o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

SET @n = 1700;
EXPLAIN ANALYZE
SELECT p.product_id, p.product_name, r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id
  ORDER BY o.product_id DESC, o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

-- ---------------------------------------------------------------------------
-- 4. D — 같은 결과를 ROW_NUMBER() 로
-- ---------------------------------------------------------------------------
-- 바깥 행마다 반복하지 않고, 한 번에 "상품별로 줄 세워 번호 매기기".
-- 주문을 먼저 상품 범위로 좁히고(orders 쪽 조건), 번호를 매긴 뒤 3건만.
SET @n = 1700;
EXPLAIN ANALYZE
SELECT x.product_id, p.product_name, x.order_no, x.order_date, x.amount
FROM (
  SELECT o.product_id, o.order_no, o.order_date, o.amount,
         ROW_NUMBER() OVER (PARTITION BY o.product_id
                            ORDER BY o.order_date DESC) AS rn
  FROM orders o
  WHERE o.product_id <= @n
) x
JOIN product p ON p.product_id = x.product_id
WHERE x.rn <= 3;
-- 볼 줄:
--   -> Table scan on o ... rows=500000           (1700개 상품 = 85% → 풀 스캔)
--   -> Sort: o.product_id, o.order_date DESC ... rows=425090
--   상품마다 3건만 필요해도 "전부 읽고 전부 정렬한 뒤" 번호를 매긴다

SET @n = 70;
EXPLAIN ANALYZE
SELECT x.product_id, p.product_name, x.order_no, x.order_date, x.amount
FROM (
  SELECT o.product_id, o.order_no, o.order_date, o.amount,
         ROW_NUMBER() OVER (PARTITION BY o.product_id
                            ORDER BY o.order_date DESC) AS rn
  FROM orders o
  WHERE o.product_id <= @n
) x
JOIN product p ON p.product_id = x.product_id
WHERE x.rn <= 3;

DROP INDEX idx_orders_product_date ON orders;

-- ---------------------------------------------------------------------------
-- 5. "기존 쿼리 문제인가, 내가 추가한 부분 문제인가" — 가르는 절차
-- ---------------------------------------------------------------------------
-- 1) 같은 조건 · 같은 건수로 "추가 부분을 뺀 원래 쿼리"를 잰다   → t0
-- 2) 추가 부분을 넣은 쿼리를 잰다                                → t1
--    t1 - t0 이 대부분이면 추가 부분이 범인
-- 3) 건수를 2~3단계로 바꿔(예: 70 · 500 · 1700) t1 을 잰다
--    t1 이 건수에 정비례 → "바깥 행마다 반복되는" 부분이 있다
--    기울기(늘어난 시간 / 늘어난 건수) = 1회 비용
-- 4) EXPLAIN ANALYZE 에서 loops = 바깥 건수 인 노드를 찾는다
--    그 노드의 (actual time 끝값 × loops) 가 전체 시간 대부분이면 확정
-- 5) 그 노드의 1회 비용을 줄일 방법을 고른다
--    - 안쪽에 (연결 컬럼, 정렬 컬럼) 인덱스 제안 + ORDER BY 에 연결
--      컬럼 붙이기 → 1회 비용 ↓ (이 실습: 약 14ms → 0.07ms)
--    - ROW_NUMBER() 로 바꿔 반복 자체를 없애기 → 바깥 건수가 많고
--      그룹당 행이 적을 때 유리. 여기처럼 그룹당 250건 중 3건이면 불리
--    - 추가 컬럼이 정말 행마다 필요한지 (화면 · 요구 재확인)
--
-- 아래는 1)·2) 를 한 번에 보는 예 (건수 1700)
SET @n = 1700;
EXPLAIN ANALYZE                                     -- t0: 원래 쿼리
SELECT p.product_id, p.product_name, p.category, p.price
FROM product p WHERE p.product_id <= @n;

EXPLAIN ANALYZE                                     -- t1: 추가 후
SELECT p.product_id, p.product_name, p.category, p.price,
       r.order_no, r.order_date, r.amount
FROM product p
JOIN LATERAL (
  SELECT o.order_no, o.order_date, o.amount FROM orders o
  WHERE o.product_id = p.product_id ORDER BY o.order_date DESC LIMIT 3
) AS r ON TRUE
WHERE p.product_id <= @n;

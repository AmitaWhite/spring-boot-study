-- ===========================================================================
-- 02. InnoDB 인덱스 구조
-- ===========================================================================
-- (1) 무엇을 보려는가
--   - 테이블 자체가 PK 순서로 정렬된 B+Tree 다 (클러스터드 인덱스)
--   - 보조 인덱스의 리프에는 "PK 값"이 들어 있다 → 테이블로 한 번 더 간다
--   - 필요한 컬럼이 인덱스에 다 있으면 테이블에 안 간다 (커버링)
--   - 범위가 넓어지면 옵티마이저가 인덱스를 버리고 풀 스캔을 고른다
--   - 복합 인덱스는 컬럼 순서가 성능을 가른다
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. PK 를 5, 1, 3 순서로 넣고 SELECT * 하면 어떤 순서로 나올까?
--   Q2. 인덱스가 (customer_id) 하나뿐인데
--       SELECT order_id ... WHERE customer_id = ? 는 테이블에 갈까?
--   Q3. 같은 기간 조건에서 SELECT order_date, order_id 와
--       SELECT order_date, amount 는 속도가 얼마나 다를까?
--   Q4. 기간을 하루 → 한 달 → 반년 → 1년으로 넓히면, 어디서부터
--       인덱스를 안 쓸까?
--   Q5. WHERE status = 'CANCEL' AND order_date 가 12월 인 쿼리에
--       (status, order_date) 와 (order_date, status) 중 어느 쪽이 나을까?
--       각각 인덱스 항목을 몇 개나 읽을까?
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. 클러스터드 인덱스 — 테이블 = PK 순서로 정렬된 B+Tree
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS t_cluster;
CREATE TABLE t_cluster (id INT PRIMARY KEY, memo VARCHAR(10));
INSERT INTO t_cluster VALUES (5, '다섯'), (1, '하나'), (3, '셋');
SELECT * FROM t_cluster;          -- 넣은 순서가 아니라 PK 순서로 나온다
DROP TABLE t_cluster;

-- PK 범위 조건은 "이미 정렬된 테이블의 한 구간"을 읽는 것
EXPLAIN SELECT * FROM orders WHERE order_id BETWEEN 1000 AND 1100;

-- ---------------------------------------------------------------------------
-- 2. 보조 인덱스는 PK 를 들고 있다
-- ---------------------------------------------------------------------------
-- idx_orders_customer 의 실제 모양 = (customer_id, order_id) 정렬 목록
-- 2-1. order_id 는 인덱스에 이미 있으니 테이블에 안 간다 → Using index
EXPLAIN SELECT customer_id, order_id FROM orders WHERE customer_id = 777;

-- 2-2. amount 는 인덱스에 없다 → 31건 각각 PK 로 테이블을 다시 찾아간다
EXPLAIN SELECT customer_id, amount FROM orders WHERE customer_id = 777;

-- 2-3. 같은 customer_id 안에서는 order_id 순으로 정렬돼 있다
--      → ORDER BY order_id 에 정렬(filesort)이 필요 없다
EXPLAIN SELECT order_id FROM orders WHERE customer_id = 777
ORDER BY order_id DESC LIMIT 5;

-- ---------------------------------------------------------------------------
-- 3. 커버링 vs 테이블 재방문 — 반년치(약 8만 건)
-- ---------------------------------------------------------------------------
-- 3-1. 커버링: idx_orders_date = (order_date, order_id) 만 읽는다
FLUSH STATUS;
SELECT COUNT(*), MAX(order_id) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SHOW SESSION STATUS LIKE 'Handler_read%';

-- 3-2. amount 가 필요하다 → 옵티마이저는 어떻게 할까?
EXPLAIN SELECT COUNT(*), SUM(amount) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';

-- 3-3. 인덱스를 억지로 쓰게 하면? (FORCE INDEX 는 08 실습에서 자세히)
SELECT COUNT(*), SUM(amount) FROM orders FORCE INDEX (idx_orders_date)
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SELECT COUNT(*), SUM(amount) FROM orders IGNORE INDEX (idx_orders_date)
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';

-- ---------------------------------------------------------------------------
-- 4. 어디서부터 인덱스를 버리나 — 기간을 넓혀 가며 type 확인
-- ---------------------------------------------------------------------------
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-06-01' AND order_date < '2025-06-02'; -- 하루
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-06-01' AND order_date < '2025-07-01'; -- 한 달
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-06-01' AND order_date < '2025-09-01'; -- 석 달
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2026-01-01'; -- 1년

-- ---------------------------------------------------------------------------
-- 5. 복합 인덱스 컬럼 순서
-- ---------------------------------------------------------------------------
-- "12월 취소 주문" — 등치(=) 조건 1개 + 범위 조건 1개
-- 제안 후보 두 개를 만들어 놓고 하나씩 강제로 써 본다
CREATE INDEX idx_status_date ON orders (status, order_date);
CREATE INDEX idx_date_status ON orders (order_date, status);

-- 5-1. (status, order_date): status='CANCEL' 구간으로 바로 가서 12월만
FLUSH STATUS;
SELECT COUNT(*) FROM orders FORCE INDEX (idx_status_date)
WHERE status = 'CANCEL'
  AND order_date >= '2025-12-01' AND order_date < '2026-01-01';
SHOW SESSION STATUS LIKE 'Handler_read_next';

-- 5-2. (order_date, status): 12월 전체를 훑으며 status 를 하나씩 확인
FLUSH STATUS;
SELECT COUNT(*) FROM orders FORCE INDEX (idx_date_status)
WHERE status = 'CANCEL'
  AND order_date >= '2025-12-01' AND order_date < '2026-01-01';
SHOW SESSION STATUS LIKE 'Handler_read_next';

-- 5-3. 옵티마이저에게 맡기면 무엇을 고를까?
EXPLAIN SELECT COUNT(*) FROM orders
WHERE status = 'CANCEL'
  AND order_date >= '2025-12-01' AND order_date < '2026-01-01';

-- 5-4. 선두 컬럼(status) 없이 order_date 만으로 (status, order_date) 를?
--      - 원칙: 왼쪽부터 순서대로만 쓸 수 있다 (leftmost prefix)
--      - 8.0.13+: 선두 컬럼 종류가 적으면 "건너뛰며" 쓰는 skip scan
EXPLAIN SELECT COUNT(*) FROM orders
IGNORE INDEX (idx_orders_date, idx_date_status)
WHERE order_date >= '2025-12-01' AND order_date < '2026-01-01';

-- 5-5. 인덱스 크기 (페이지 = 16KB)
SELECT index_name, stat_value AS pages,
       ROUND(stat_value * 16 / 1024, 1) AS mb
FROM mysql.innodb_index_stats
WHERE database_name = 'tuning' AND table_name = 'orders'
  AND stat_name = 'size'
ORDER BY stat_value DESC;

-- 정리 (실습용 인덱스 삭제)
DROP INDEX idx_status_date ON orders;
DROP INDEX idx_date_status ON orders;

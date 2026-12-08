-- ===========================================================================
-- 01. 실행 계획 읽기
-- ===========================================================================
-- (1) 무엇을 보려는가
--   - EXPLAIN 표의 type · key · rows · Extra 가 무슨 뜻인지
--   - type 이 const → ref → range → index → ALL 로 갈수록 왜 나빠지는지
--   - EXPLAIN FORMAT=TREE(예상) 와 EXPLAIN ANALYZE(실제) 의 차이
--   - EXPLAIN ANALYZE 는 쿼리를 "진짜로 실행"한다는 것
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. 아래 1-1 ~ 1-5 쿼리의 type 은 각각 무엇일까? 좋은 순서로 줄 세우면?
--   Q2. 1-4(status = 'REFUND')의 rows 는 실제 결과 건수(4,969)와 비슷할까?
--   Q3. COUNT(*) 는 테이블(PK)을 읽을까, 다른 인덱스를 읽을까?
--   Q4. EXPLAIN ANALYZE SELECT SLEEP(1) ... 은 몇 초 걸릴까?
--   Q5. 부수 효과가 있는 함수를 EXPLAIN ANALYZE 하면 그 효과가 남을까?
--
-- 실행: ./mysql.sh 로 접속해 블록 하나씩 붙여 넣는다
--       (통째로: ./mysql.sh < sql/01_explain.sql)
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. type 사다리 — 같은 테이블, 조건만 바꿔 가며
-- ---------------------------------------------------------------------------

-- 1-1. PK 로 한 건  →  const
EXPLAIN SELECT * FROM orders WHERE order_id = 12345;

-- 1-2. 보조 인덱스로 같은 값 여러 건  →  ref
EXPLAIN SELECT * FROM orders WHERE customer_id = 777;

-- 1-3. 보조 인덱스로 범위  →  range
EXPLAIN SELECT * FROM orders
WHERE order_date >= '2025-12-01' AND order_date < '2025-12-02';

-- 1-4. 인덱스 없는 컬럼  →  ALL (풀 테이블 스캔)
EXPLAIN SELECT * FROM orders WHERE status = 'REFUND';

-- 1-5. 인덱스 전체를 처음부터 끝까지  →  index (풀 인덱스 스캔)
EXPLAIN SELECT COUNT(*) FROM orders;

-- ---------------------------------------------------------------------------
-- 2. 조인에서의 type — eq_ref
-- ---------------------------------------------------------------------------
-- 주문 하나마다 상품을 PK 로 정확히 1건씩 찾는다 → product 쪽이 eq_ref
EXPLAIN
SELECT o.order_no, p.product_name
FROM orders o
JOIN product p ON p.product_id = o.product_id
WHERE o.customer_id = 777;

-- ---------------------------------------------------------------------------
-- 3. Extra 에 자주 나오는 것들
-- ---------------------------------------------------------------------------
-- Using index : 인덱스만 읽고 끝 (테이블 안 감) — 커버링 인덱스, 02 실습
EXPLAIN SELECT order_id FROM orders WHERE customer_id = 777;

-- Using filesort : 인덱스 순서로 못 꺼내서 따로 정렬
EXPLAIN SELECT * FROM orders WHERE customer_id = 777 ORDER BY amount DESC;

-- Using temporary : GROUP BY 를 위해 내부 임시 테이블을 만든다
EXPLAIN SELECT status, COUNT(*) FROM orders GROUP BY status;

-- ---------------------------------------------------------------------------
-- 4. 같은 쿼리를 세 가지 형식으로
-- ---------------------------------------------------------------------------
-- 4-1. 전통 표 형식 — 한 줄 = 테이블 하나
EXPLAIN
SELECT c.name, o.order_no, o.amount
FROM customer c
JOIN orders o ON o.customer_id = c.customer_id
WHERE c.region = '제주' AND o.order_date >= '2025-12-01';

-- 4-2. 트리 형식 — 실행 순서와 "예상" 비용 · 행 수 (실행 안 함)
EXPLAIN FORMAT=TREE
SELECT c.name, o.order_no, o.amount
FROM customer c
JOIN orders o ON o.customer_id = c.customer_id
WHERE c.region = '제주' AND o.order_date >= '2025-12-01';

-- 4-3. ANALYZE — 실제로 실행하고 노드마다 "실제" 시간 · 행 수 · 반복 횟수
EXPLAIN ANALYZE
SELECT c.name, o.order_no, o.amount
FROM customer c
JOIN orders o ON o.customer_id = c.customer_id
WHERE c.region = '제주' AND o.order_date >= '2025-12-01';

-- ---------------------------------------------------------------------------
-- 5. "실제로 읽은 행 수" 를 세는 다른 방법 — Handler 카운터
-- ---------------------------------------------------------------------------
-- 세션 카운터를 0 으로 → 쿼리 → 카운터 확인.
--   Handler_read_key      : 인덱스로 "위치를 찾아 들어간" 횟수
--   Handler_read_next     : 인덱스를 따라 다음 행으로 넘어간 횟수
--   Handler_read_rnd_next : 테이블을 순서대로 훑은 행 수 (풀 스캔의 증거)
FLUSH STATUS;
SELECT COUNT(*) FROM orders WHERE status = 'REFUND';
SHOW SESSION STATUS LIKE 'Handler_read%';

FLUSH STATUS;
SELECT COUNT(*) FROM orders WHERE customer_id = 777;
SHOW SESSION STATUS LIKE 'Handler_read%';

-- ---------------------------------------------------------------------------
-- 6. EXPLAIN ANALYZE 는 진짜로 실행한다 — 운영 DB 에서 조심할 이유
-- ---------------------------------------------------------------------------
-- 6-1. 3건 × SLEEP(1). EXPLAIN 은 즉시, EXPLAIN ANALYZE 는 3초.
EXPLAIN SELECT SLEEP(1) FROM customer WHERE customer_id <= 3;
EXPLAIN ANALYZE SELECT SLEEP(1) FROM customer WHERE customer_id <= 3;

-- 6-2. 부르면 로그 테이블에 한 줄씩 쓰는 함수
DROP TABLE IF EXISTS touch_log;
CREATE TABLE touch_log (id INT AUTO_INCREMENT PRIMARY KEY,
                        at DATETIME(3) NOT NULL);
DROP FUNCTION IF EXISTS touch;
DELIMITER //
CREATE FUNCTION touch() RETURNS INT NOT DETERMINISTIC MODIFIES SQL DATA
BEGIN
  INSERT INTO touch_log (at) VALUES (NOW(3));
  RETURN 1;
END //
DELIMITER ;

EXPLAIN SELECT touch() FROM product WHERE product_id <= 5;
SELECT COUNT(*) AS after_explain FROM touch_log;            -- 0

EXPLAIN ANALYZE SELECT touch() FROM product WHERE product_id <= 5;
SELECT COUNT(*) AS after_explain_analyze FROM touch_log;    -- ?

-- 6-3. UPDATE · DELETE 에도 쓸 수 있을까?
EXPLAIN UPDATE orders SET amount = amount WHERE order_id = 1;
EXPLAIN ANALYZE UPDATE orders SET amount = amount WHERE order_id = 1;

-- 6-4. 조인이 들어간 UPDATE 는 EXPLAIN ANALYZE 가 "돌아간다"
--   데이터는 안 바뀌지만, 읽는 부분을 실제로 실행하면서 행 잠금을 잡는다.
--   트랜잭션 안에서 해 보고 잠금 수를 센다 (performance_schema 없이 됨)
START TRANSACTION;
EXPLAIN ANALYZE
UPDATE orders o JOIN customer c ON c.customer_id = o.customer_id
SET o.amount = o.amount + 1
WHERE c.customer_id = 777 AND o.order_date >= '2025-07-01';
DO SLEEP(0.2);  -- innodb_trx 는 최대 0.1초 묵은 캐시라 잠깐 기다린다
SELECT trx_lock_structs, trx_rows_locked, trx_rows_modified
FROM information_schema.innodb_trx
WHERE trx_mysql_thread_id = CONNECTION_ID();
ROLLBACK;
-- 비교: 그냥 EXPLAIN 은? (const 테이블은 최적화 중에 실제로 1행 읽는다)
START TRANSACTION;
EXPLAIN
UPDATE orders o JOIN customer c ON c.customer_id = o.customer_id
SET o.amount = o.amount + 1
WHERE c.customer_id = 777 AND o.order_date >= '2025-07-01';
DO SLEEP(0.2);  -- innodb_trx 는 최대 0.1초 묵은 캐시라 잠깐 기다린다
SELECT trx_lock_structs, trx_rows_locked, trx_rows_modified
FROM information_schema.innodb_trx
WHERE trx_mysql_thread_id = CONNECTION_ID();
ROLLBACK;
-- 결과: EXPLAIN ANALYZE 64행 잠금 vs EXPLAIN 1행 (customer 777 const 읽기)
-- 운영 DB 에서 EXPLAIN ANALYZE 는 SELECT 에만, 그것도 가벼운 것만

-- 정리
DROP FUNCTION touch;
DROP TABLE touch_log;

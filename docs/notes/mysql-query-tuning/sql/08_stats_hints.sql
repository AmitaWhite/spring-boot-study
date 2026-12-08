-- ===========================================================================
-- 08. 통계와 힌트 — 옵티마이저는 "추정"으로 고른다
-- ===========================================================================
-- (1) 무엇을 보려는가
--   - 옵티마이저는 실행 전에 "몇 행일까"를 추정하고, 비용이 싼 계획을 고른다
--   - 인덱스가 없는 컬럼의 조건은 추정 근거가 없어 대충(10% 등) 잡는다
--   - 히스토그램이 그 추정을 고치면 조인 순서가 바뀌고 시간이 바뀐다
--   - 옵티마이저가 인덱스를 "안 쓴" 이유를 비용 숫자로 확인하는 법
--   - 힌트: 쓰는 법, 틀렸을 때 조용히 무시되는 문제, 운영 안전장치
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. grade='N' 은 실제로 고객의 85%. 히스토그램이 없을 때
--       옵티마이저는 몇 %로 추정할까?
--   Q2. 추정이 틀리면 결과가 틀릴까, 느려질까?
--   Q3. 히스토그램을 만들면 인덱스가 생기는 걸까?
--   Q4. 옵티마이저가 고른 풀 스캔을 FORCE INDEX 로 바꾸면 빨라질까?
--   Q5. 힌트에 인덱스 이름을 오타 내면 에러가 날까?
-- ===========================================================================

-- 깨끗한 출발: 히스토그램이 남아 있으면 지운다 (없으면 "없다"는 메시지만)
ANALYZE TABLE orders   DROP HISTOGRAM ON status;
ANALYZE TABLE customer DROP HISTOGRAM ON grade;

-- 실제 분포부터 확인 (예측 채점용)
SELECT grade, COUNT(*) FROM customer GROUP BY grade;
SELECT COUNT(*) FROM orders WHERE status = 'REFUND';

-- ---------------------------------------------------------------------------
-- 1. 히스토그램 없이 — 추정 vs 실제
-- ---------------------------------------------------------------------------
-- 일반 등급 고객의 환불 주문 합계
EXPLAIN
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
-- filtered 10.00 = "근거 없음, 10% 로 가정". grade 도 status 도 인덱스가 없다

EXPLAIN ANALYZE
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
-- 볼 것: Filter (c.grade='N') 의 rows 추정 vs actual rows
--        안쪽 Index lookup 의 loops — 추정보다 몇 배 많이 돌았나

-- 시간만 (두 번)
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';

-- ---------------------------------------------------------------------------
-- 2. 히스토그램 만들기 (8.0+)
-- ---------------------------------------------------------------------------
-- 인덱스가 아니다. "이 컬럼 값의 분포표"를 사전(data dictionary)에 저장할 뿐.
-- 검색에 쓰이지 않고, 추정에만 쓰인다. 자동 갱신도 안 된다(다시 만들어야 함).
-- 만들 때 테이블을 읽는다 → 운영에선 DBA 영역 (시간을 보자)
ANALYZE TABLE orders   UPDATE HISTOGRAM ON status WITH 16 BUCKETS;
ANALYZE TABLE customer UPDATE HISTOGRAM ON grade  WITH 16 BUCKETS;

SELECT table_name, column_name,
       histogram ->> '$."histogram-type"'          AS type,
       JSON_LENGTH(histogram -> '$.buckets')       AS buckets,
       histogram ->> '$."sampling-rate"'           AS sampling
FROM information_schema.column_statistics;
-- singleton: 값 종류가 버킷 수 이하 → 값마다 정확한 비율을 저장

-- ---------------------------------------------------------------------------
-- 3. 같은 쿼리, 히스토그램 있음
-- ---------------------------------------------------------------------------
EXPLAIN
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
-- 볼 것: 테이블 순서(id 같은 행은 위가 먼저 = 드라이빙)와 filtered

EXPLAIN ANALYZE
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';

SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
SELECT COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';

-- 3-1. 힌트로 옛 순서를 강제하면? (히스토그램은 그대로)
SELECT /*+ JOIN_ORDER(c, o) */ COUNT(*), SUM(o.amount)
FROM customer c JOIN orders o ON o.customer_id = c.customer_id
WHERE c.grade = 'N' AND o.status = 'REFUND';
-- 힌트는 "그때 데이터"에 맞춘 고정값이다. 분포가 바뀌면 힌트가 발목을 잡는다

-- ---------------------------------------------------------------------------
-- 4. 옵티마이저가 인덱스를 "안 쓴" 이유 — 비용으로 보기
-- ---------------------------------------------------------------------------
-- 02 실습: 반년치 SUM(amount) 은 날짜 인덱스가 있는데도 풀 스캔(ALL)
-- 4-1. 마지막 쿼리의 비용 (performance_schema 없이 됨)
SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SHOW SESSION STATUS LIKE 'Last_query_cost';

SELECT SUM(amount) FROM orders FORCE INDEX (idx_orders_date)
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SHOW SESSION STATUS LIKE 'Last_query_cost';

-- 4-2. 옵티마이저 트레이스: 후보별 비용을 직접 본다
SET optimizer_trace = 'enabled=on';
EXPLAIN SELECT SUM(amount) FROM orders
WHERE order_date >= '2025-01-01' AND order_date < '2025-07-01';
SELECT JSON_EXTRACT(trace, '$**.table_scan') AS table_scan,
       JSON_EXTRACT(trace, '$**.range_scan_alternatives[*].index') AS idx,
       JSON_EXTRACT(trace, '$**.range_scan_alternatives[*].rows')  AS idx_rows,
       JSON_EXTRACT(trace, '$**.range_scan_alternatives[*].cost')  AS idx_cost,
       JSON_EXTRACT(trace, '$**.range_scan_alternatives[*].cause') AS cause
FROM information_schema.optimizer_trace\G
SET optimizer_trace = 'enabled=off';
-- 읽는 법: 인덱스로 17만 행을 하나씩 원본에 찾아가는 비용 > 통째 읽기 비용
--   → cause "cost" 로 탈락. 시간도 실제로 풀 스캔이 더 빨랐다 (02 실습)

-- ---------------------------------------------------------------------------
-- 5. 힌트 문법 한눈에 — 그리고 오타의 함정
-- ---------------------------------------------------------------------------
-- 인덱스 힌트 (옛 문법, 테이블 이름 바로 뒤):
--   USE INDEX (ix)     이것들 중에서만 골라라 (풀 스캔은 여전히 가능)
--   FORCE INDEX (ix)   풀 스캔은 아주 비싼 것으로 쳐라
--   IGNORE INDEX (ix)  이건 없는 셈 쳐라
-- 옵티마이저 힌트 (SELECT 바로 뒤 /*+ ... */):
--   INDEX(t ix) / NO_INDEX(t ix)     8.0.20+, 인덱스 힌트의 새 문법
--   JOIN_ORDER(a, b) / JOIN_PREFIX / JOIN_SUFFIX / JOIN_FIXED_ORDER()
--   MERGE(cte) / NO_MERGE(cte)       05 실습
--   SET_VAR(sort_buffer_size = 1M)   이 문장에만 세션 변수 적용
--   MAX_EXECUTION_TIME(ms)           SELECT 시간 제한

-- 5-1. 없는 인덱스 이름 → 에러 없이 무시, 경고만
EXPLAIN SELECT /*+ INDEX(o idx_nope) */ COUNT(*)
FROM orders o WHERE customer_id = 1;
SHOW WARNINGS;
-- 옛 문법은 반대로 에러를 낸다
EXPLAIN SELECT COUNT(*) FROM orders o FORCE INDEX (idx_nope)
WHERE customer_id = 1;
-- 교훈: 옵티마이저 힌트를 썼으면 EXPLAIN 후 SHOW WARNINGS 까지 본다

-- 5-2. 운영 안전장치: MAX_EXECUTION_TIME
--   처음 보는 무거운 SELECT 를 운영에서 돌려야 한다면 시간 상한을 걸어 둔다
SELECT /*+ MAX_EXECUTION_TIME(200) */ COUNT(*)
FROM orders a JOIN orders b ON a.amount = b.amount
WHERE a.order_id < 3000;
-- ERROR 3024 로 0.2초에 끊긴다. SELECT 에만 적용 (UPDATE/DELETE 는 안 됨)

-- 5-3. SET_VAR: 이 문장 하나에만 변수 변경 (세션은 그대로)
EXPLAIN SELECT * FROM orders
WHERE order_date >= '2025-12-01' AND order_date < '2025-12-02';
EXPLAIN SELECT /*+ SET_VAR(optimizer_switch = 'index_condition_pushdown=off') */
       * FROM orders
WHERE order_date >= '2025-12-01' AND order_date < '2025-12-02';
-- Extra 의 Using index condition 이 사라지는지 보자

-- ---------------------------------------------------------------------------
-- 정리: 다른 실습(01의 filtered 10.00 등)이 재현되도록 히스토그램을 지운다
-- ---------------------------------------------------------------------------
ANALYZE TABLE orders   DROP HISTOGRAM ON status;
ANALYZE TABLE customer DROP HISTOGRAM ON grade;

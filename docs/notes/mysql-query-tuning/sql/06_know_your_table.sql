-- ===========================================================================
-- 06. 처음 보는 테이블 파악하기
-- ===========================================================================
-- (1) 무엇을 보려는가
--   쿼리를 짜기 전에 "이 테이블의 한 행은 무엇을 뜻하나"를 확인하는 순서.
--     ① SHOW CREATE TABLE   — PK · 인덱스 · 타입 · NULL 여부
--     ② 대략 크기            — 통계 추정치로 먼저 (COUNT(*) 는 나중에)
--     ③ 샘플 조회            — 실제 값 모양
--     ④ 코드값 분포          — 상태 · 구분 컬럼에 어떤 값이 몇 개씩
--     ⑤ 조인 키 중복         — 1:1 인가 1:N 인가
--     ⑥ 날짜 범위            — 언제부터 언제까지, 얼마나 쌓이나
--   그리고 ⑤를 건너뛰었을 때 생기는 사고(1:N 조인 뻥튀기)를 재현한다.
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. customer_address 의 "한 행"은 고객 한 명일까?
--   Q2. information_schema 의 table_rows 는 COUNT(*) 와 정확히 같을까?
--   Q3. 12월 주문 매출 합계에 고객 배송지를 조인해 붙이면 합계가 달라질까?
--       달라진다면 몇 배쯤?
--   Q4. 50만 건 테이블에서 상태 분포를 볼 때, 전체로 보는 것과
--       한 달로 좁혀 보는 것은 얼마나 차이 날까?
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- ① 구조 — PK, 인덱스, 타입
-- ---------------------------------------------------------------------------
SHOW CREATE TABLE customer_address;
-- 볼 것: PRIMARY KEY 가 address_id → 한 행 = 배송지 하나 (고객 하나가 아님)
--        customer_id 는 UNIQUE 가 아닌 그냥 KEY → 같은 고객이 여러 행 가능

SHOW INDEX FROM customer_address;
-- Non_unique = 1 이면 그 인덱스 값이 중복될 수 있다

-- ---------------------------------------------------------------------------
-- ② 크기 — 추정치로 먼저
-- ---------------------------------------------------------------------------
-- 통계 기반 추정. 즉시 나온다. 정확하지 않다(±수십 %).
SELECT table_name, table_rows,
       ROUND(data_length / 1024 / 1024, 1) AS data_mb
FROM information_schema.tables
WHERE table_schema = DATABASE();

-- 정확한 값. 큰 테이블에선 전체를 읽으니 운영 DB 에서 함부로 하지 않는다.
SELECT COUNT(*) FROM orders;

-- ---------------------------------------------------------------------------
-- ③ 샘플
-- ---------------------------------------------------------------------------
-- ORDER BY 없는 LIMIT 은 "아무 행"이 아니라 대개 PK 앞쪽 행이다(02 실습).
-- 최근 데이터가 궁금하면 PK 나 날짜 역순으로
SELECT * FROM customer_address ORDER BY address_id LIMIT 6;
SELECT * FROM orders ORDER BY order_id DESC LIMIT 3;

-- ---------------------------------------------------------------------------
-- ④ 코드값 분포
-- ---------------------------------------------------------------------------
SELECT is_default, COUNT(*) FROM customer_address GROUP BY is_default;

-- 큰 테이블은 기간으로 좁혀서 (아래 ⑦ 에서 시간 비교)
SELECT status, COUNT(*) AS cnt
FROM orders
WHERE order_date >= '2025-12-01' AND order_date < '2026-01-01'
GROUP BY status ORDER BY cnt DESC;

-- ---------------------------------------------------------------------------
-- ⑤ 조인 키 중복 — 1:1 인가 1:N 인가
-- ---------------------------------------------------------------------------
-- 5-1. 키 하나에 몇 행씩 붙어 있나 — "몇 행짜리 키가 몇 개" 분포
SELECT per_customer, COUNT(*) AS customers
FROM (
  SELECT customer_id, COUNT(*) AS per_customer
  FROM customer_address GROUP BY customer_id
) x
GROUP BY per_customer ORDER BY per_customer;

-- 5-2. 한 줄 요약: 전체 행 수 vs 고유 키 수. 다르면 1:N
SELECT COUNT(*) AS row_cnt, COUNT(DISTINCT customer_id) AS key_cnt
FROM customer_address;

-- 5-3. 조건을 붙이면 1:1 이 되는가? (기본 배송지만)
SELECT COUNT(*) AS row_cnt, COUNT(DISTINCT customer_id) AS key_cnt
FROM customer_address WHERE is_default = 1;

-- ---------------------------------------------------------------------------
-- ⑥ 날짜 범위
-- ---------------------------------------------------------------------------
-- MIN/MAX 는 날짜 인덱스 양 끝만 보면 되니 즉시 나온다
EXPLAIN SELECT MIN(order_date), MAX(order_date) FROM orders;
SELECT MIN(order_date), MAX(order_date) FROM orders;

-- 월별로 얼마나 쌓이나 (최근 3개월만)
SELECT DATE_FORMAT(order_date, '%Y-%m') AS ym, COUNT(*)
FROM orders
WHERE order_date >= '2025-10-01'
GROUP BY ym ORDER BY ym;

-- ---------------------------------------------------------------------------
-- 사고 재현: 1:N 조인으로 SUM 이 부풀기
-- ---------------------------------------------------------------------------
-- 요청: "12월 매출 합계와 주문 건수. 고객 주소도 같이 보고 싶다"
-- 6-1. 기준값 — orders 만으로
SELECT COUNT(*) AS order_cnt, SUM(o.amount) AS revenue
FROM orders o
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01';

-- 6-2. 사고 — 주소를 붙이는 순간 주문 한 건이 주소 수만큼 복제된다
SELECT COUNT(*) AS order_cnt, SUM(o.amount) AS revenue
FROM orders o
JOIN customer_address a ON a.customer_id = o.customer_id
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01';

-- 6-3. 알아채는 법: 건수를 "고유 주문 수"와 나란히 본다
SELECT COUNT(*) AS joined_rows, COUNT(DISTINCT o.order_id) AS orders
FROM orders o
JOIN customer_address a ON a.customer_id = o.customer_id
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01';

-- 고침 1: 조인을 1:1 로 만드는 조건을 건다 (기본 배송지 하나)
SELECT COUNT(*) AS order_cnt, SUM(o.amount) AS revenue
FROM orders o
JOIN customer_address a
  ON a.customer_id = o.customer_id AND a.is_default = 1
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01';

-- 고침 2: 양쪽을 같은 단위(고객 1명 = 1행)로 먼저 집계한 뒤 붙인다
--   "주소가 여러 개인 고객의 매출" 같은 질문은 이 방식이 정답
SELECT COUNT(*) AS customers, SUM(t.revenue) AS revenue,
       SUM(CASE WHEN a.addr_cnt > 1 THEN t.revenue END) AS multi_addr_rev
FROM (SELECT customer_id, SUM(amount) AS revenue
      FROM orders
      WHERE order_date >= '2025-12-01' AND order_date < '2026-01-01'
      GROUP BY customer_id) t
JOIN (SELECT customer_id, COUNT(*) AS addr_cnt
      FROM customer_address GROUP BY customer_id) a
  ON a.customer_id = t.customer_id;

-- 하지 말 것: SUM(DISTINCT amount) 로 "때우기" — 금액이 같은 다른 주문까지
--   하나로 합쳐 버린다. 아래로 확인:
SELECT SUM(DISTINCT o.amount) AS wrong_fix
FROM orders o
JOIN customer_address a ON a.customer_id = o.customer_id
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01';

-- 고침 3: 주소는 "있는지"만 필요하다면 조인 대신 EXISTS
SELECT COUNT(*) AS order_cnt, SUM(o.amount) AS revenue
FROM orders o
WHERE o.order_date >= '2025-12-01' AND o.order_date < '2026-01-01'
  AND EXISTS (SELECT 1 FROM customer_address a
              WHERE a.customer_id = o.customer_id);

-- ---------------------------------------------------------------------------
-- ⑦ 큰 테이블은 기간부터 좁힌다 — 시간 비교
-- ---------------------------------------------------------------------------
-- 7-1. 전체
SELECT status, COUNT(*) FROM orders GROUP BY status;
-- 7-2. 한 달
SELECT status, COUNT(*) FROM orders
WHERE order_date >= '2025-12-01' AND order_date < '2026-01-01'
GROUP BY status;
-- 운영 DB 에서 처음 보는 큰 테이블이라면
--   - 먼저 EXPLAIN 으로 rows 를 보고, 기간 조건이 인덱스를 타는지 확인
--   - 그 다음 좁은 기간(하루 → 한 주)부터 실행

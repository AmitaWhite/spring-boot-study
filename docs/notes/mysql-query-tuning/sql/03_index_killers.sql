-- ===========================================================================
-- 03. 인덱스를 못 타는 쿼리 패턴과 고쳐 쓰기
-- ===========================================================================
-- (1) 무엇을 보려는가
--   인덱스가 "있는데도" 못 쓰는 대표 패턴 6가지를 나쁜 쿼리 → 고친 쿼리로.
--   공통 원리: 인덱스는 "컬럼 원래 값"으로 정렬돼 있다. 컬럼 값을 가공하거나
--   다른 타입 · 문자셋으로 바꿔 비교하면, 그 정렬을 쓸 수 없다.
--
-- (2) 실행 전에 예측해 볼 질문
--   Q1. DATE(order_date) = '2025-06-15' 는 인덱스를 탈까?
--   Q2. 문자 컬럼 phone 에 숫자 01071974160 을 비교하면? 결과는 맞을까?
--       반대로 숫자 컬럼 customer_id 에 문자 '777' 을 비교하면?
--   Q3. 문자셋이 다른 두 테이블을 조인하면, 어느 쪽 인덱스가 죽을까?
--       조인 순서를 바꾸면 달라질까?
--   Q4. LIKE 'ORD20251201%' 와 LIKE '%0012345' 는 각각?
--   Q5. 인덱스가 각각 있는 두 컬럼을 OR 로 묶으면? 한쪽만 인덱스가 있으면?
--       서로 다른 테이블의 컬럼을 OR 로 묶으면?
--
-- 인덱스를 직접 만들 수 없을 때가 많으니 "고친 쿼리"가 1순위,
-- 쿼리를 못 고칠 때만 "제안 인덱스(함수 인덱스 · 생성 컬럼)"를 근거와 함께.
-- ===========================================================================

-- ---------------------------------------------------------------------------
-- 1. 컬럼에 함수 적용 — DATE(), YEAR(), SUBSTR() ...
-- ---------------------------------------------------------------------------
-- 나쁨: order_date 를 하나하나 DATE() 로 바꿔 봐야 하니 인덱스 정렬을 못 쓴다
EXPLAIN SELECT COUNT(*) FROM orders WHERE DATE(order_date) = '2025-06-15';
SELECT COUNT(*) FROM orders WHERE DATE(order_date) = '2025-06-15';

-- 고침: 같은 뜻을 "컬럼 원래 값의 범위"로
EXPLAIN SELECT COUNT(*) FROM orders
WHERE order_date >= '2025-06-15' AND order_date < '2025-06-16';
SELECT COUNT(*) FROM orders
WHERE order_date >= '2025-06-15' AND order_date < '2025-06-16';

-- 나쁨: 연 · 월을 함수로 쪼개기
EXPLAIN SELECT COUNT(*) FROM orders
WHERE YEAR(order_date) = 2025 AND MONTH(order_date) = 6;
-- 고침
EXPLAIN SELECT COUNT(*) FROM orders
WHERE order_date >= '2025-06-01' AND order_date < '2025-07-01';

-- 나쁨: 앞자리 비교를 SUBSTR 로
EXPLAIN SELECT * FROM customer WHERE SUBSTR(phone, 1, 7) = '0107197';
-- 고침: 앞부분 일치는 LIKE '...%' 로 (뒤에만 % 면 범위 검색이 된다)
EXPLAIN SELECT * FROM customer WHERE phone LIKE '0107197%';

-- 쿼리를 못 고친다면(화면 · 프레임워크가 생성) → 함수 인덱스 제안 (8.0.13+)
--   CREATE INDEX idx_orders_day ON orders ((DATE(order_date)));
-- 주의: 쿼리의 식이 인덱스 식과 "글자 그대로" 같아야 쓰인다.
CREATE INDEX idx_orders_day ON orders ((DATE(order_date)));
EXPLAIN SELECT COUNT(*) FROM orders WHERE DATE(order_date) = '2025-06-15';
DROP INDEX idx_orders_day ON orders;

-- ---------------------------------------------------------------------------
-- 2. 타입 불일치 — 암묵적 형변환
-- ---------------------------------------------------------------------------
-- 2-1. 나쁨: 문자 컬럼 = 숫자 리터럴
--      MySQL 은 "문자 컬럼 쪽"을 숫자로 바꿔 비교 → 모든 행을 변환해야 함
EXPLAIN SELECT * FROM customer WHERE phone = 01071974160;
SHOW WARNINGS;       -- 옵티마이저가 왜 인덱스를 못 썼는지 직접 말해 준다
SELECT customer_id, phone FROM customer WHERE phone = 01071974160;

-- 고침: 리터럴을 컬럼 타입(문자)에 맞춘다
EXPLAIN SELECT * FROM customer WHERE phone = '01071974160';

-- 숫자 비교는 느릴 뿐 아니라 "틀린 결과"도 낸다
--   '010-1234-5678' → 숫자로 바꾸면 앞의 '010' 까지만 읽혀 10
--   '01012345678'   → 앞의 0 이 사라져 1012345678
SELECT '010-1234-5678' = 10 AS str_vs_num,
       '01012345678' = 1012345678 AS leading_zero_lost;

-- 2-2. 반대 방향(숫자 컬럼 = 문자 리터럴)은 괜찮다.
--      리터럴 한 개만 숫자로 바꾸면 되니까
EXPLAIN SELECT * FROM orders WHERE customer_id = '777';

-- ---------------------------------------------------------------------------
-- 3. 문자셋 · 콜레이션이 다른 컬럼끼리 조인
-- ---------------------------------------------------------------------------
-- 옛 시스템에서 넘어온 테이블이 utf8mb3(= 예전 이름 utf8) 인 상황
DROP TABLE IF EXISTS customer_legacy;
CREATE TABLE customer_legacy (
  customer_code VARCHAR(20) CHARACTER SET utf8mb3
                COLLATE utf8mb3_general_ci NOT NULL,
  legacy_point  INT NOT NULL,
  PRIMARY KEY (customer_code)
) DEFAULT CHARSET = utf8mb3;
INSERT INTO customer_legacy
SELECT customer_code, CRC32(customer_code) % 10000 FROM customer;
ANALYZE TABLE customer_legacy;

-- 3-1. 같은 문자셋에 콜레이션만 다르면 → 아예 에러 (조용히 느려지지 않음)
DROP TABLE IF EXISTS t_collate;
CREATE TABLE t_collate (customer_code VARCHAR(20)
                        COLLATE utf8mb4_general_ci PRIMARY KEY);
INSERT INTO t_collate SELECT customer_code FROM customer;
SELECT COUNT(*) FROM customer c
JOIN t_collate t ON t.customer_code = c.customer_code;   -- ERROR 1267
-- 흔한 "해결": COLLATE 를 붙여 에러만 없앤다 → 그 쪽 인덱스는 죽는다
EXPLAIN
SELECT COUNT(*) FROM customer c
JOIN t_collate t
  ON t.customer_code = c.customer_code COLLATE utf8mb4_general_ci;
EXPLAIN
SELECT COUNT(*) FROM customer c
JOIN t_collate t
  ON t.customer_code COLLATE utf8mb4_0900_ai_ci = c.customer_code;
DROP TABLE t_collate;

-- 3-2. 문자셋이 다르면(utf8mb3 ↔ utf8mb4) 에러 없이 조용히 변환한다.
--      항상 "작은 쪽(utf8mb3)을 큰 쪽(utf8mb4)으로" 바꾼다.
--      → utf8mb3 컬럼(legacy)의 인덱스는 못 쓴다
--
-- 나쁨: customer 를 먼저 읽고 legacy 를 코드로 찾아가는 계획
EXPLAIN FORMAT=TREE
SELECT c.customer_code, l.legacy_point
FROM customer c STRAIGHT_JOIN customer_legacy l
  ON l.customer_code = c.customer_code
WHERE c.region = '제주';
SHOW WARNINGS;

EXPLAIN ANALYZE
SELECT c.customer_code, l.legacy_point
FROM customer c STRAIGHT_JOIN customer_legacy l
  ON l.customer_code = c.customer_code
WHERE c.region = '제주';

-- 반대 방향(legacy → customer)은 customer 의 인덱스(uk)를 쓸 수 있다
EXPLAIN FORMAT=TREE
SELECT c.customer_code, l.legacy_point
FROM customer_legacy l STRAIGHT_JOIN customer c
  ON c.customer_code = l.customer_code
WHERE l.legacy_point < 10;

-- 고침(쿼리): customer 쪽 값을 legacy 문자셋으로 맞춰 준다.
--   코드값이 영문 · 숫자뿐이라 utf8mb3 로 바꿔도 잃는 글자가 없다는 것을
--   확인한 뒤에만 쓸 수 있다 (이모지 등 4바이트 문자는 utf8mb3 에 없다).
EXPLAIN ANALYZE
SELECT c.customer_code, l.legacy_point
FROM customer c STRAIGHT_JOIN customer_legacy l
  ON l.customer_code = CONVERT(c.customer_code USING utf8mb3)
WHERE c.region = '제주';

-- 근본 해결(제안): 컬럼 문자셋 · 콜레이션 통일 — DBA 작업
--   ALTER TABLE customer_legacy CONVERT TO CHARACTER SET utf8mb4
--     COLLATE utf8mb4_0900_ai_ci;
-- 확인용: 두 테이블의 조인 컬럼 문자셋 · 콜레이션 비교
SELECT table_name, column_name, character_set_name, collation_name
FROM information_schema.columns
WHERE table_schema = 'tuning' AND column_name = 'customer_code';

DROP TABLE customer_legacy;

-- ---------------------------------------------------------------------------
-- 4. LIKE 앞부분 와일드카드
-- ---------------------------------------------------------------------------
-- 좋음: 앞이 고정 → 인덱스 범위 검색
EXPLAIN SELECT COUNT(*) FROM orders WHERE order_no LIKE 'ORD20251201%';
-- 나쁨: 앞이 % → 처음부터 끝까지 다 봐야 함
EXPLAIN SELECT COUNT(*) FROM orders WHERE order_no LIKE '%0012345';
SELECT COUNT(*) FROM orders WHERE order_no LIKE '%0012345';

-- 고침 1(쿼리): 앞부분을 알 수 있는지부터 본다. order_no 는 'ORD+주문일+번호'
--   라서 주문일을 알면 앞이 고정된다 → 범위 검색 + 나머지 조건
EXPLAIN SELECT COUNT(*) FROM orders
WHERE order_no LIKE 'ORD20251221%' AND order_no LIKE '%0012345';
-- 고침 2(제안): 뒤에서 찾는 일이 잦다면 뒤집은 값의 생성 컬럼 + 인덱스
--   ALTER TABLE orders ADD order_no_rev VARCHAR(20)
--     AS (REVERSE(order_no)) STORED, ADD INDEX (order_no_rev);
--   ... WHERE order_no_rev LIKE CONCAT(REVERSE('0012345'), '%')
-- 고침 3(제안): 메일 도메인처럼 "뒷부분 조각"으로 찾는다면 그 조각을
--   함수 인덱스로. 단, 쿼리도 같은 식으로 바꿔야 쓰인다.
CREATE INDEX idx_email_domain ON customer ((SUBSTRING_INDEX(email, '@', -1)));
EXPLAIN SELECT COUNT(*) FROM customer WHERE email LIKE '%@kakao.com';
EXPLAIN SELECT COUNT(*) FROM customer
WHERE SUBSTRING_INDEX(email, '@', -1) = 'kakao.com';
DROP INDEX idx_email_domain ON customer;

-- ---------------------------------------------------------------------------
-- 5. OR 조건
-- ---------------------------------------------------------------------------
-- 5-1. 두 컬럼 모두 인덱스 → index_merge(union) 로 둘 다 쓸 수 있다
EXPLAIN SELECT * FROM orders WHERE customer_id = 777 OR product_id = 1234;

-- 5-2. 한쪽(status)에 인덱스가 없으면 → 그 한쪽 때문에 전체가 풀 스캔
EXPLAIN SELECT * FROM orders WHERE customer_id = 777 OR status = 'REFUND';

-- 5-3. 서로 다른 테이블의 컬럼을 OR → 어느 인덱스로도 시작할 수 없다
--      "고객 코드로 찾거나, 주문번호로 찾거나" — 검색 화면에서 흔한 모양
EXPLAIN ANALYZE
SELECT o.order_no, c.customer_code
FROM orders o
JOIN customer c ON c.customer_id = o.customer_id
WHERE c.customer_code = 'C000777' OR o.order_no = 'ORD202512210012345';

-- 고침: 각각 인덱스를 타는 두 쿼리로 나눠 UNION
--   (두 조건에 동시에 걸리는 행이 있을 수 있으면 UNION, 없으면 UNION ALL)
EXPLAIN ANALYZE
SELECT o.order_no, c.customer_code
FROM orders o JOIN customer c ON c.customer_id = o.customer_id
WHERE c.customer_code = 'C000777'
UNION
SELECT o.order_no, c.customer_code
FROM orders o JOIN customer c ON c.customer_id = o.customer_id
WHERE o.order_no = 'ORD202512210012345';

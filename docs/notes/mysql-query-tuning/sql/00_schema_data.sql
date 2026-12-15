-- ===========================================================================
-- 00. 스키마와 실습 데이터
-- ===========================================================================
-- 실행:  ./mysql.sh < sql/00_schema_data.sql      (처음 한 번, 1분 안쪽)
--
-- 쇼핑몰 축소판 테이블 4개.
--
--   product          2,000건   상품
--   customer        20,000건   고객
--   customer_address ~40,000건 고객 배송지 (고객 1명에 1~3개 → 1:N)
--   orders         500,000건   주문 (고객 1명당 평균 25건, 상품당 250건)
--
-- 값은 RAND() 대신 CRC32(문자열) 로 만든다. CRC32 는 같은 입력이면 항상
-- 같은 숫자를 내므로, 누가 몇 번을 만들어도 데이터가 똑같다 → 실습 문서의
-- 건수와 내 결과가 정확히 일치한다. (시간은 머신마다 다르다)
-- 단, AUTO_INCREMENT 번호(order_id)는 배치 INSERT 의 번호 예약 때문에
-- 빈 번호가 생기고 실행마다 조금 다를 수 있다. 실습은 order_no 등으로 찾는다.
--
-- 인덱스는 "운영 테이블에 이미 있을 법한 것"만 만든다. 실습에서 더 필요한 인덱스는
-- 각 실습 파일이 "제안 인덱스"로 만들어 보고, 끝에서 지운다.
-- ===========================================================================

DROP TABLE IF EXISTS orders, customer_address, customer, product;

-- 재귀 CTE 는 기본 1,000단계까지만 돈다 (무한 루프 방지 장치).
-- 50만 단계가 필요하니 이 세션에서만 한도를 올린다.
SET SESSION cte_max_recursion_depth = 1000000;

-- ---------------------------------------------------------------------------
-- product : 2,000건
-- ---------------------------------------------------------------------------
CREATE TABLE product (
  product_id   INT          NOT NULL,
  product_name VARCHAR(100) NOT NULL,
  category     VARCHAR(20)  NOT NULL,
  price        INT          NOT NULL,
  PRIMARY KEY (product_id)
);

INSERT INTO product
WITH RECURSIVE seq (n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 2000
)
SELECT n,
       CONCAT('상품-', LPAD(n, 4, '0')),
       ELT(1 + CRC32(CONCAT('cat', n)) % 10,
           '가전', '의류', '식품', '도서', '가구',
           '화장품', '완구', '스포츠', '문구', '반려'),
       (1 + CRC32(CONCAT('price', n)) % 500) * 100
FROM seq;

-- ---------------------------------------------------------------------------
-- customer : 20,000건
-- ---------------------------------------------------------------------------
-- phone 은 숫자처럼 생긴 "문자" 컬럼 (03 실습: 암묵적 형변환)
-- region · grade 는 일부러 치우치게 (08 실습: 통계와 히스토그램)
CREATE TABLE customer (
  customer_id   INT          NOT NULL,
  customer_code VARCHAR(20)  NOT NULL,
  name          VARCHAR(50)  NOT NULL,
  phone         VARCHAR(20)  NOT NULL,
  email         VARCHAR(100) NOT NULL,
  region        VARCHAR(10)  NOT NULL,
  grade         CHAR(1)      NOT NULL,
  joined_at     DATETIME     NOT NULL,
  PRIMARY KEY (customer_id),
  UNIQUE KEY uk_customer_code (customer_code),
  KEY idx_customer_phone (phone)
);

INSERT INTO customer
WITH RECURSIVE seq (n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 20000
)
SELECT n,
       CONCAT('C', LPAD(n, 6, '0')),
       CONCAT('고객', n),
       CONCAT('010', LPAD(CRC32(CONCAT('ph', n)) % 100000000, 8, '0')),
       CONCAT('user', n, '@',
              ELT(1 + n % 4, 'gmail.com', 'naver.com', 'daum.net',
                  'kakao.com')),
       -- 서울 40% · 경기 25% · 부산 10% · ... · 제주 1%
       CASE
         WHEN CRC32(CONCAT('rg', n)) % 100 < 40 THEN '서울'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 65 THEN '경기'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 75 THEN '부산'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 83 THEN '인천'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 90 THEN '대구'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 95 THEN '대전'
         WHEN CRC32(CONCAT('rg', n)) % 100 < 99 THEN '광주'
         ELSE '제주'
       END,
       -- 일반(N) 85% · 우수(G) 12% · VIP(V) 3%
       CASE
         WHEN CRC32(CONCAT('gr', n)) % 100 < 85 THEN 'N'
         WHEN CRC32(CONCAT('gr', n)) % 100 < 97 THEN 'G'
         ELSE 'V'
       END,
       '2020-01-01' + INTERVAL CRC32(CONCAT('jd', n)) % (365 * 4) DAY
FROM seq;

-- ---------------------------------------------------------------------------
-- customer_address : 고객당 1~3개 (06 실습: 1:N 조인 뻥튀기)
-- ---------------------------------------------------------------------------
CREATE TABLE customer_address (
  address_id  INT          NOT NULL AUTO_INCREMENT,
  customer_id INT          NOT NULL,
  is_default  TINYINT      NOT NULL,   -- 1 = 기본 배송지 (고객당 정확히 1개)
  address     VARCHAR(200) NOT NULL,
  PRIMARY KEY (address_id),
  KEY idx_address_customer (customer_id)
);

INSERT INTO customer_address (customer_id, is_default, address)
WITH RECURSIVE seq (n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 20000
),
k (i) AS (SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3)
SELECT s.n, IF(k.i = 1, 1, 0), CONCAT('주소-', s.n, '-', k.i)
FROM seq s
JOIN k ON k.i <= 1 + CRC32(CONCAT('ad', s.n)) % 3
ORDER BY s.n, k.i;

-- ---------------------------------------------------------------------------
-- orders : 500,000건
-- ---------------------------------------------------------------------------
-- 외래 키(FK)는 일부러 걸지 않는다. InnoDB 는 FK 를 걸면 그 컬럼에 인덱스를
-- 자동으로 만들어서, "인덱스가 없을 때"를 재현할 수 없게 된다.
CREATE TABLE orders (
  order_id    BIGINT        NOT NULL AUTO_INCREMENT,
  order_no    VARCHAR(20)   NOT NULL,   -- 'ORD' + 주문일 + 일련번호
  customer_id INT           NOT NULL,
  product_id  INT           NOT NULL,
  order_date  DATETIME      NOT NULL,   -- 2023-01-01 ~ 2025-12-31
  status      VARCHAR(10)   NOT NULL,   -- DONE 80% · SHIPPED 10% · PAID 5%
                                        -- CANCEL 4% · REFUND 1%
  amount      DECIMAL(12,2) NOT NULL,
  PRIMARY KEY (order_id),
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_orders_customer (customer_id),
  KEY idx_orders_product (product_id),
  KEY idx_orders_date (order_date)
);

-- 50만 건은 한 번에 넣으면 임시 테이블이 커지므로 10만 건씩 5번
SET @start := '2023-01-01 00:00:00';

DROP PROCEDURE IF EXISTS fill_orders;
DELIMITER //
CREATE PROCEDURE fill_orders()
BEGIN
  DECLARE b INT DEFAULT 0;
  WHILE b < 5 DO
    INSERT INTO orders (order_no, customer_id, product_id, order_date,
                        status, amount)
    WITH RECURSIVE seq (n) AS (
      SELECT b * 100000 + 1
      UNION ALL
      SELECT n + 1 FROM seq WHERE n < (b + 1) * 100000
    ),
    d AS (
      SELECT n,
             @start + INTERVAL CRC32(CONCAT('od', n)) % (3 * 365 * 24 * 60)
                      MINUTE AS od,
             CRC32(CONCAT('st', n)) % 100 AS st
      FROM seq
    )
    SELECT CONCAT('ORD', DATE_FORMAT(od, '%Y%m%d'), LPAD(n, 7, '0')),
           1 + CRC32(CONCAT('cu', n)) % 20000,
           1 + CRC32(CONCAT('pr', n)) % 2000,
           od,
           CASE WHEN st < 80 THEN 'DONE'   WHEN st < 90 THEN 'SHIPPED'
                WHEN st < 95 THEN 'PAID'   WHEN st < 99 THEN 'CANCEL'
                ELSE 'REFUND' END,
           (1 + CRC32(CONCAT('am', n)) % 2000) * 100
    FROM d;
    SET b = b + 1;
  END WHILE;
END //
DELIMITER ;

CALL fill_orders();
DROP PROCEDURE fill_orders;

-- 옵티마이저 통계 갱신 (인덱스별 고유값 개수 등). 대량 적재 직후엔 필수.
ANALYZE TABLE product, customer, customer_address, orders;

-- ---------------------------------------------------------------------------
-- 확인
-- ---------------------------------------------------------------------------
SELECT 'product' AS tbl, COUNT(*) AS cnt FROM product
UNION ALL SELECT 'customer', COUNT(*) FROM customer
UNION ALL SELECT 'customer_address', COUNT(*) FROM customer_address
UNION ALL SELECT 'orders', COUNT(*) FROM orders;

-- 테이블 · 인덱스가 디스크에서 차지하는 크기 (MB)
SELECT table_name,
       ROUND(data_length / 1024 / 1024, 1)  AS data_mb,
       ROUND(index_length / 1024 / 1024, 1) AS index_mb
FROM information_schema.tables
WHERE table_schema = DATABASE()
ORDER BY data_length DESC;

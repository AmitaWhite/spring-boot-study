-- 03_fix.sql — 연습을 위해 "손본 것"
-- TPC-H 원본에는 실무 DB에서 흔한 모양 몇 가지가 없습니다.
-- 패턴 연습에 필요한 것만 더하고, 무엇을 왜 바꿨는지 여기에 모두 적습니다.
-- 어느 패턴이 쓰는지는 tutorial/02-setup.md 의 "손본 것" 표에 있습니다.

-- ① 숫자처럼 생긴 문자열 주문번호 (o_orderno)
--    실무의 주문번호 · 사번 · 우편번호처럼 숫자만 들어 있는 VARCHAR 입니다.
ALTER TABLE orders ADD COLUMN o_orderno VARCHAR(12) NULL AFTER o_orderkey;
UPDATE orders SET o_orderno = LPAD(o_orderkey, 10, '0');
ALTER TABLE orders MODIFY o_orderno VARCHAR(12) NOT NULL,
                   ADD UNIQUE KEY uk_orders_no (o_orderno);

-- ② 비회원 주문: 주문의 약 3%는 고객이 없습니다 (o_custkey = NULL)
--    CRC32 로 고르면 매번 같은 주문이 골라집니다.
UPDATE orders SET o_custkey = NULL WHERE CRC32(o_orderkey) % 100 < 3;

-- ③ 고객 이메일 (c_email, UNIQUE)
ALTER TABLE customer ADD COLUMN c_email VARCHAR(40) NULL AFTER c_name;
UPDATE customer SET c_email = CONCAT('cust', c_custkey, '@example.test');
ALTER TABLE customer MODIFY c_email VARCHAR(40) NOT NULL,
                     ADD UNIQUE KEY uk_customer_email (c_email);

-- ④ 부품 코드 (p_code, UNIQUE) — 예전 시스템과 맞춰 보는 키
ALTER TABLE part ADD COLUMN p_code VARCHAR(10) NULL AFTER p_partkey;
UPDATE part SET p_code = CONCAT('P', LPAD(p_partkey, 7, '0'));
ALTER TABLE part MODIFY p_code VARCHAR(10) NOT NULL,
                 ADD UNIQUE KEY uk_part_code (p_code);

-- ⑤ 예전 시스템에서 넘어온 재고 테이블 — 문자셋이 utf8mb3 (나머지는 utf8mb4)
DROP TABLE IF EXISTS legacy_stock;
CREATE TABLE legacy_stock (
  ls_id        INT         NOT NULL AUTO_INCREMENT,
  ls_p_code    VARCHAR(10) NOT NULL,
  ls_warehouse CHAR(2)     NOT NULL,
  ls_qty       INT         NOT NULL,
  PRIMARY KEY (ls_id),
  KEY idx_stock_code (ls_p_code)
) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci;
-- 부품 10개 중 6개만 재고 행이 있습니다.
INSERT INTO legacy_stock (ls_p_code, ls_warehouse, ls_qty)
SELECT p_code, 'W1', p_size * 3 FROM part WHERE p_partkey % 10 < 6;

-- ⑥ 실무 DB처럼 두는 보조 인덱스 (원본은 기본 키만 있습니다)
ALTER TABLE orders   ADD KEY idx_orders_cust_date   (o_custkey, o_orderdate),
                     ADD KEY idx_orders_date        (o_orderdate),
                     ADD KEY idx_orders_status_date (o_orderstatus, o_orderdate);
ALTER TABLE lineitem ADD KEY idx_lineitem_part (l_partkey);
ALTER TABLE customer ADD KEY idx_customer_phone (c_phone);
ALTER TABLE part     ADD KEY idx_part_brand (p_brand);

-- 통계를 새로 모읍니다(옵티마이저가 쓰는 행 수 추정).
ANALYZE TABLE region, nation, part, supplier, partsupp, customer, orders,
              lineitem, legacy_stock;

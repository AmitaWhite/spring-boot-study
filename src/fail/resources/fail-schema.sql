-- docs/notes/failure-signals — 주문서 하나를 테이블 다섯에 나눠 저장한다.
-- H2 · MySQL 둘 다에서 돈다.
DROP TABLE IF EXISTS orders;
DROP TABLE IF EXISTS order_item;
DROP TABLE IF EXISTS delivery;
DROP TABLE IF EXISTS point_log;
DROP TABLE IF EXISTS coupon;

CREATE TABLE orders (
    id    BIGINT PRIMARY KEY,
    memo  VARCHAR(100)
);
CREATE TABLE order_item (
    order_id BIGINT      NOT NULL,
    sku      VARCHAR(20) NOT NULL,
    PRIMARY KEY (order_id, sku)
);
CREATE TABLE delivery (
    order_id BIGINT PRIMARY KEY,
    addr     VARCHAR(100) NOT NULL
);
CREATE TABLE point_log (
    order_id BIGINT PRIMARY KEY,
    amount   INT NOT NULL
);
CREATE TABLE coupon (
    code VARCHAR(20) PRIMARY KEY,
    used INT NOT NULL
);

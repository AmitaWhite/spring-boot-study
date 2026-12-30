-- 01_schema.sql — TPC-H 여덟 테이블 (원본 그대로)
-- 열 이름과 타입은 TPC-H 명세의 정의를 따릅니다. 키는 기본 키만 둡니다.
-- 실무 DB처럼 더하는 인덱스 · 열은 03_fix.sql 에 따로 있습니다.
DROP TABLE IF EXISTS lineitem, orders, partsupp, customer, part, supplier,
                     nation, region;

CREATE TABLE region (
  r_regionkey INT         NOT NULL,
  r_name      CHAR(25)    NOT NULL,
  r_comment   VARCHAR(152),
  PRIMARY KEY (r_regionkey)
);

CREATE TABLE nation (
  n_nationkey INT         NOT NULL,
  n_name      CHAR(25)    NOT NULL,
  n_regionkey INT         NOT NULL,
  n_comment   VARCHAR(152),
  PRIMARY KEY (n_nationkey)
);

CREATE TABLE part (
  p_partkey     INT           NOT NULL,
  p_name        VARCHAR(55)   NOT NULL,
  p_mfgr        CHAR(25)      NOT NULL,
  p_brand       CHAR(10)      NOT NULL,
  p_type        VARCHAR(25)   NOT NULL,
  p_size        INT           NOT NULL,
  p_container   CHAR(10)      NOT NULL,
  p_retailprice DECIMAL(15,2) NOT NULL,
  p_comment     VARCHAR(23)   NOT NULL,
  PRIMARY KEY (p_partkey)
);

CREATE TABLE supplier (
  s_suppkey   INT           NOT NULL,
  s_name      CHAR(25)      NOT NULL,
  s_address   VARCHAR(40)   NOT NULL,
  s_nationkey INT           NOT NULL,
  s_phone     CHAR(15)      NOT NULL,
  s_acctbal   DECIMAL(15,2) NOT NULL,
  s_comment   VARCHAR(101)  NOT NULL,
  PRIMARY KEY (s_suppkey)
);

CREATE TABLE partsupp (
  ps_partkey    INT           NOT NULL,
  ps_suppkey    INT           NOT NULL,
  ps_availqty   INT           NOT NULL,
  ps_supplycost DECIMAL(15,2) NOT NULL,
  ps_comment    VARCHAR(199)  NOT NULL,
  PRIMARY KEY (ps_partkey, ps_suppkey)
);

CREATE TABLE customer (
  c_custkey    INT           NOT NULL,
  c_name       VARCHAR(25)   NOT NULL,
  c_address    VARCHAR(40)   NOT NULL,
  c_nationkey  INT           NOT NULL,
  c_phone      CHAR(15)      NOT NULL,
  c_acctbal    DECIMAL(15,2) NOT NULL,
  c_mktsegment CHAR(10)      NOT NULL,
  c_comment    VARCHAR(117)  NOT NULL,
  PRIMARY KEY (c_custkey)
);

CREATE TABLE orders (
  o_orderkey      INT           NOT NULL,
  o_custkey       INT,          -- 원본은 늘 값이 있습니다. NULL 허용은 03_fix.sql 때문
  o_orderstatus   CHAR(1)       NOT NULL,
  o_totalprice    DECIMAL(15,2) NOT NULL,
  o_orderdate     DATE          NOT NULL,
  o_orderpriority CHAR(15)      NOT NULL,
  o_clerk         CHAR(15)      NOT NULL,
  o_shippriority  INT           NOT NULL,
  o_comment       VARCHAR(79)   NOT NULL,
  PRIMARY KEY (o_orderkey)
);

CREATE TABLE lineitem (
  l_orderkey      INT           NOT NULL,
  l_partkey       INT           NOT NULL,
  l_suppkey       INT           NOT NULL,
  l_linenumber    INT           NOT NULL,
  l_quantity      DECIMAL(15,2) NOT NULL,
  l_extendedprice DECIMAL(15,2) NOT NULL,
  l_discount      DECIMAL(15,2) NOT NULL,
  l_tax           DECIMAL(15,2) NOT NULL,
  l_returnflag    CHAR(1)       NOT NULL,
  l_linestatus    CHAR(1)       NOT NULL,
  l_shipdate      DATE          NOT NULL,
  l_commitdate    DATE          NOT NULL,
  l_receiptdate   DATE          NOT NULL,
  l_shipinstruct  CHAR(25)      NOT NULL,
  l_shipmode      CHAR(10)      NOT NULL,
  l_comment       VARCHAR(44)   NOT NULL,
  PRIMARY KEY (l_orderkey, l_linenumber)
);

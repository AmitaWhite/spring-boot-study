-- 02_load.sql — 생성기가 만든 .tbl(| 로 나눈 글자) 파일을 테이블에 넣습니다.
-- 줄 끝에도 | 가 하나 더 있어서, 마지막 빈 칸은 @skip 으로 버립니다.
-- 컨테이너 안 mysql 클라이언트가 파일을 읽어 보냅니다(LOCAL). 파일 위치는 lab.sh 가 SF 에 맞춰 바꿔 넣습니다(__DIR__).
SET unique_checks = 0;
SET foreign_key_checks = 0;

LOAD DATA LOCAL INFILE '__DIR__/region.tbl'   INTO TABLE region
  FIELDS TERMINATED BY '|' (r_regionkey, r_name, r_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/nation.tbl'   INTO TABLE nation
  FIELDS TERMINATED BY '|' (n_nationkey, n_name, n_regionkey, n_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/part.tbl'     INTO TABLE part
  FIELDS TERMINATED BY '|'
  (p_partkey, p_name, p_mfgr, p_brand, p_type, p_size, p_container,
   p_retailprice, p_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/supplier.tbl' INTO TABLE supplier
  FIELDS TERMINATED BY '|'
  (s_suppkey, s_name, s_address, s_nationkey, s_phone, s_acctbal, s_comment,
   @skip);
LOAD DATA LOCAL INFILE '__DIR__/partsupp.tbl' INTO TABLE partsupp
  FIELDS TERMINATED BY '|'
  (ps_partkey, ps_suppkey, ps_availqty, ps_supplycost, ps_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/customer.tbl' INTO TABLE customer
  FIELDS TERMINATED BY '|'
  (c_custkey, c_name, c_address, c_nationkey, c_phone, c_acctbal,
   c_mktsegment, c_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/orders.tbl'   INTO TABLE orders
  FIELDS TERMINATED BY '|'
  (o_orderkey, o_custkey, o_orderstatus, o_totalprice, o_orderdate,
   o_orderpriority, o_clerk, o_shippriority, o_comment, @skip);
LOAD DATA LOCAL INFILE '__DIR__/lineitem.tbl' INTO TABLE lineitem
  FIELDS TERMINATED BY '|'
  (l_orderkey, l_partkey, l_suppkey, l_linenumber, l_quantity,
   l_extendedprice, l_discount, l_tax, l_returnflag, l_linestatus,
   l_shipdate, l_commitdate, l_receiptdate, l_shipinstruct, l_shipmode,
   l_comment, @skip);

SET unique_checks = 1;
SET foreign_key_checks = 1;

-- 05 고치기 전 — 검색 화면: 고객 번호는 17081, 상태는 비움, 1996년부터, 최근 50건
SELECT o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice
  FROM orders
 WHERE o_custkey     = IFNULL(17081, o_custkey)
   AND o_orderstatus = IFNULL(NULL,  o_orderstatus)
   AND o_orderdate  >= '1996-01-01'
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 50;

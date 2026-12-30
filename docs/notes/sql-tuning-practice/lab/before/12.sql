-- 12 고치기 전 — 자동차(AUTOMOBILE) 업종 고객의 최근 주문 20건
SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice, c.c_custkey, c.c_name
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE c.c_mktsegment = 'AUTOMOBILE'
 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
 LIMIT 20;

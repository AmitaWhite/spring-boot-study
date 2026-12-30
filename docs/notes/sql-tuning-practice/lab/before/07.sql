-- 07 고치기 전 — 1998년 7월 이후 Brand#13 부품을 산 적이 있는 고객
SELECT DISTINCT c.c_custkey, c.c_name
  FROM customer c
  JOIN orders   o ON o.o_custkey  = c.c_custkey
  JOIN lineitem l ON l.l_orderkey = o.o_orderkey
  JOIN part     p ON p.p_partkey  = l.l_partkey
 WHERE p.p_brand = 'Brand#13'
   AND o.o_orderdate >= '1998-07-01'
 ORDER BY c.c_custkey;

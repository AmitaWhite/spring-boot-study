-- 09 고치기 전 — 나라 7 고객마다 마지막 주문 1건 (같은 날이면 주문 키가 큰 것)
SELECT c.c_custkey, o.o_orderkey, o.o_orderdate, o.o_totalprice
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE c.c_nationkey = 7
   AND o.o_orderdate = (SELECT MAX(o2.o_orderdate) FROM orders o2
                         WHERE o2.o_custkey = c.c_custkey)
 ORDER BY c.c_custkey;

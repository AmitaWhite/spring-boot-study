-- 08 고치기 전 — 나라 7 고객마다 주문 수와 마지막 주문일
SELECT c.c_custkey, c.c_name,
       (SELECT COUNT(*) FROM orders o
         WHERE o.o_custkey = c.c_custkey) AS orders_n,
       (SELECT MAX(o.o_orderdate) FROM orders o
         WHERE o.o_custkey = c.c_custkey) AS last_date
  FROM customer c
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;

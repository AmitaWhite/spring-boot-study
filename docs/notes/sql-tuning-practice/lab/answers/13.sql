-- 13 답안 — orders 만 먼저 집계해 10명을 고른 뒤 고객 정보를 붙입니다
SELECT c.c_custkey, c.c_name, c.c_address, c.c_phone, t.orders_n, t.amount
  FROM (SELECT o_custkey, COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         WHERE o_orderdate >= '1998-01-01' AND o_custkey IS NOT NULL
         GROUP BY o_custkey
         ORDER BY amount DESC, o_custkey
         LIMIT 10) t
  JOIN customer c ON c.c_custkey = t.o_custkey
 ORDER BY t.amount DESC, c.c_custkey;

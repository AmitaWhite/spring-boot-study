-- 08 답안 — 같은 테이블을 보는 서브쿼리 둘을 LATERAL 하나로 (반례: 시간은 비슷)
SELECT c.c_custkey, c.c_name, x.orders_n, x.last_date
  FROM customer c,
       LATERAL (SELECT COUNT(*) AS orders_n, MAX(o.o_orderdate) AS last_date
                  FROM orders o
                 WHERE o.o_custkey = c.c_custkey) x
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;

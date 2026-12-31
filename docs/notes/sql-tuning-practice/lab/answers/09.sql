-- 09 답안 — 고객마다 그 고객의 주문만 정렬해 1건을 고릅니다 (LATERAL + LIMIT 1)
SELECT c.c_custkey, x.o_orderkey, x.o_orderdate, x.o_totalprice
  FROM customer c,
       LATERAL (SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice
                  FROM orders o
                 WHERE o.o_custkey = c.c_custkey
                 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
                 LIMIT 1) x
 WHERE c.c_nationkey = 7
 ORDER BY c.c_custkey;

-- 07 답안 — "산 적이 있는가"를 EXISTS 로 씁니다
SELECT c.c_custkey, c.c_name
  FROM customer c
 WHERE EXISTS (SELECT 1
                 FROM orders   o
                 JOIN lineitem l ON l.l_orderkey = o.o_orderkey
                 JOIN part     p ON p.p_partkey  = l.l_partkey
                WHERE o.o_custkey = c.c_custkey
                  AND p.p_brand = 'Brand#13'
                  AND o.o_orderdate >= '1998-07-01')
 ORDER BY c.c_custkey;

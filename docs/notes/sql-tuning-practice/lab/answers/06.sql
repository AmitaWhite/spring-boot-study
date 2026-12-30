-- 06 답안 — NOT EXISTS 는 서브쿼리 쪽 NULL 에 흔들리지 않습니다
SELECT c.c_custkey, c.c_name
  FROM customer c
 WHERE c.c_mktsegment = 'AUTOMOBILE'
   AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.o_custkey = c.c_custkey)
 ORDER BY c.c_custkey;

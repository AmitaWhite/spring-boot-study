-- 13 고치기 전 — 1998년 주문 금액 합계 상위 10명 (고객 정보 포함)
SELECT c.c_custkey, c.c_name, c.c_address, c.c_phone,
       COUNT(*) AS orders_n, SUM(o.o_totalprice) AS amount
  FROM customer c
  JOIN orders o ON o.o_custkey = c.c_custkey
 WHERE o.o_orderdate >= '1998-01-01'
 GROUP BY c.c_custkey, c.c_name, c.c_address, c.c_phone
 ORDER BY amount DESC, c.c_custkey
 LIMIT 10;

-- 01 답안 — 열은 그대로 두고, 바꿀 것은 상수 쪽에서 범위로 바꿉니다
SELECT COUNT(*) AS orders_n, SUM(o_totalprice) AS total
  FROM orders
 WHERE o_orderdate >= '1996-03-01'
   AND o_orderdate <  '1996-04-01';

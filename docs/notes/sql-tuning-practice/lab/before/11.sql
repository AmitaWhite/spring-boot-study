-- 11 고치기 전 — Clerk#000000123 의 1997년 이후 주문이 있는가
-- (앱은 count > 0 만 봄)
SELECT COUNT(*) > 0 AS has_row
  FROM orders
 WHERE o_clerk = 'Clerk#000000123'
   AND o_orderdate >= '1997-01-01';

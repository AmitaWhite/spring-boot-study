-- 15 고치기 전 — 고객 1 ~ 15000번의 1997년 이후 주문 목록
-- (파일은 주문 키 · 고객 · 날짜만 씀)
SELECT *
  FROM orders
 WHERE o_custkey BETWEEN 1 AND 15000
   AND o_orderdate >= '1997-01-01'
 ORDER BY o_custkey, o_orderdate, o_orderkey;

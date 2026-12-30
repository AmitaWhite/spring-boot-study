-- 02 고치기 전 — 주문번호 123456의 주문 (번호를 숫자로 넘긴 경우)
SELECT o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderno = 123456;

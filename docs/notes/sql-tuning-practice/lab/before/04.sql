-- 04 고치기 전 — 고객 이메일이나 주문번호, 둘 중 하나로 주문 찾기
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_email = 'cust17081@example.test'
    OR o.o_orderno = '0001234567'
 ORDER BY o.o_orderkey;

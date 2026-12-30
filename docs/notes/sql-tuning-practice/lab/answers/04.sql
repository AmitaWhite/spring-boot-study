-- 04 답안 — 테이블마다 자기 인덱스를 쓰도록 둘로 나눠 합칩니다
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_email = 'cust17081@example.test'
UNION
SELECT o.o_orderkey, o.o_orderno, c.c_email, o.o_orderdate
  FROM orders o
  JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE o.o_orderno = '0001234567'
 ORDER BY o_orderkey;

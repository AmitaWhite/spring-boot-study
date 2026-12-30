-- 12 답안 — 정렬 열이 있는 orders 부터 읽게 합니다 (STRAIGHT_JOIN)
-- 이유: 고객 업종에 인덱스가 없고 자동차 업종이 20%라,
--       최근 주문부터 보면 금방 20건이 찹니다
SELECT o.o_orderkey, o.o_orderdate, o.o_totalprice, c.c_custkey, c.c_name
  FROM orders o
  STRAIGHT_JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE c.c_mktsegment = 'AUTOMOBILE'
 ORDER BY o.o_orderdate DESC, o.o_orderkey DESC
 LIMIT 20;

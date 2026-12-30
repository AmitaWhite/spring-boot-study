-- 00 — check.sh 연습용 (튜토리얼 02의 6절)
-- 요구: 고객 7번의 주문을 날짜순으로 보여 주세요. 같은 날이면 주문 키 순서입니다.
SELECT o_orderkey, o_orderdate, o_totalprice
  FROM orders
 WHERE o_custkey = 7
 ORDER BY o_orderdate, o_orderkey;

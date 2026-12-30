-- 05 답안 — 값이 들어온 조건만 SQL에 넣습니다(동적 SQL)
SELECT o_orderkey, o_orderno, o_orderstatus, o_orderdate, o_totalprice
  FROM orders
 WHERE o_custkey    = 17081
   AND o_orderdate >= '1996-01-01'
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 50;

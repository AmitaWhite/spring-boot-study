-- 10 답안 — 앞 페이지의 마지막 행(1994-03-16, 1037413) 바로 다음부터 읽습니다 (키셋)
SELECT o_orderkey, o_orderno, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderdate < '1994-03-16'
    OR (o_orderdate = '1994-03-16' AND o_orderkey < 1037413)
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 20;

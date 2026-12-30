-- 10 고치기 전 — 최근 주문 목록의 25,001번째 페이지 (한 페이지 20건)
SELECT o_orderkey, o_orderno, o_orderdate, o_totalprice
  FROM orders
 ORDER BY o_orderdate DESC, o_orderkey DESC
 LIMIT 500000, 20;

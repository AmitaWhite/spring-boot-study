-- 15 답안 — idx_orders_cust_date 에 다 들어 있는 열만 읽습니다 (커버링)
SELECT o_orderkey, o_custkey, o_orderdate
  FROM orders
 WHERE o_custkey BETWEEN 1 AND 15000
   AND o_orderdate >= '1997-01-01'
 ORDER BY o_custkey, o_orderdate, o_orderkey;

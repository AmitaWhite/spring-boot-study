-- 튜토리얼 04 — orders 열마다 값 종류 수와 선택도(값 종류 ÷ 전체 행)
--   bash docs/notes/sql-tuning-practice/lab/lab.sh run 04_selectivity
SELECT 'o_orderstatus' AS col, COUNT(DISTINCT o_orderstatus) AS distinct_n,
       ROUND(COUNT(DISTINCT o_orderstatus) / COUNT(*), 4) AS ratio
  FROM orders
UNION ALL
SELECT 'o_orderpriority', COUNT(DISTINCT o_orderpriority),
       ROUND(COUNT(DISTINCT o_orderpriority) / COUNT(*), 4)
  FROM orders
UNION ALL
SELECT 'o_clerk', COUNT(DISTINCT o_clerk),
       ROUND(COUNT(DISTINCT o_clerk) / COUNT(*), 4)
  FROM orders
UNION ALL
SELECT 'o_orderdate', COUNT(DISTINCT o_orderdate),
       ROUND(COUNT(DISTINCT o_orderdate) / COUNT(*), 4)
  FROM orders
UNION ALL
SELECT 'o_custkey', COUNT(DISTINCT o_custkey),
       ROUND(COUNT(DISTINCT o_custkey) / COUNT(*), 4)
  FROM orders
UNION ALL
SELECT 'o_orderno', COUNT(DISTINCT o_orderno),
       ROUND(COUNT(DISTINCT o_orderno) / COUNT(*), 4)
  FROM orders;

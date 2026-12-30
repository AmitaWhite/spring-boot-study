-- 튜토리얼 04 — 그레인이 다른 테이블을 조인하면 합계가 부풉니다
--   bash docs/notes/sql-tuning-practice/lab/lab.sh run 04_fanout
-- 1998-07-01 이후 주문의 금액 합계를 세 가지로 구합니다.
SELECT '① orders만' AS how, COUNT(*) AS rows_n,
       SUM(o_totalprice) AS total
  FROM orders
 WHERE o_orderdate >= '1998-07-01'
UNION ALL
SELECT '② lineitem과 조인', COUNT(*), SUM(o.o_totalprice)
  FROM orders o
  JOIN lineitem l ON l.l_orderkey = o.o_orderkey
 WHERE o.o_orderdate >= '1998-07-01'
UNION ALL
SELECT '③ 줄 수를 먼저 세고 조인', COUNT(*), SUM(o.o_totalprice)
  FROM orders o
  JOIN (SELECT l_orderkey, COUNT(*) AS lines_n
          FROM lineitem GROUP BY l_orderkey) l
    ON l.l_orderkey = o.o_orderkey
 WHERE o.o_orderdate >= '1998-07-01';

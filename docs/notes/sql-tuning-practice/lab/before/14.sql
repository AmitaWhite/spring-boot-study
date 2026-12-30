-- 14 고치기 전 — 월별 집계 뷰에서 1996년 3월만 꺼내기
SELECT ym, orders_n, amount
  FROM (SELECT DATE_FORMAT(o_orderdate, '%Y-%m') AS ym,
               COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         GROUP BY ym) t
 WHERE ym = '1996-03';

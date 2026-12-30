-- 14 답안 — 가공된 열(ym)에 건 조건은 밀려 들어가도 함수입니다
-- 가공하지 않은 날짜 범위를 안쪽에 직접 씁니다
SELECT ym, orders_n, amount
  FROM (SELECT DATE_FORMAT(o_orderdate, '%Y-%m') AS ym,
               COUNT(*) AS orders_n, SUM(o_totalprice) AS amount
          FROM orders
         WHERE o_orderdate >= '1996-03-01' AND o_orderdate < '1996-04-01'
         GROUP BY ym) t;

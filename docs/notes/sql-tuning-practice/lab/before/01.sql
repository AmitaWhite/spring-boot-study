-- 01 고치기 전 — 1996년 3월 주문의 건수와 금액 합계
SELECT COUNT(*) AS orders_n, SUM(o_totalprice) AS total
  FROM orders
 WHERE DATE_FORMAT(o_orderdate, '%Y%m') = '199603';

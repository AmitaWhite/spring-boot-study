-- 06 고치기 전 — 자동차(AUTOMOBILE) 업종 고객 중 주문이 한 번도 없는 고객
SELECT c_custkey, c_name
  FROM customer
 WHERE c_mktsegment = 'AUTOMOBILE'
   AND c_custkey NOT IN (SELECT o_custkey FROM orders)
 ORDER BY c_custkey;

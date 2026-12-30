-- 튜토리얼 03 — 부모 한 행에 자식이 몇 개 붙나(최소 · 평균 · 최대 · 자식 없는 부모)
--   bash docs/notes/sql-tuning-practice/lab/lab.sh run 03_cardinality
SELECT '고객 1명의 주문' AS what, MIN(n) mn, ROUND(AVG(n),1) avg_n, MAX(n) mx,
       SUM(n = 0) AS zero_parents
  FROM (SELECT c.c_custkey, COUNT(o.o_orderkey) n
          FROM customer c LEFT JOIN orders o ON o.o_custkey = c.c_custkey
         GROUP BY c.c_custkey) t
UNION ALL
SELECT '주문 1건의 주문 줄', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT o.o_orderkey, COUNT(l.l_linenumber) n
          FROM orders o LEFT JOIN lineitem l ON l.l_orderkey = o.o_orderkey
         GROUP BY o.o_orderkey) t
UNION ALL
SELECT '부품 1개의 공급사', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT p.p_partkey, COUNT(ps.ps_suppkey) n
          FROM part p LEFT JOIN partsupp ps ON ps.ps_partkey = p.p_partkey
         GROUP BY p.p_partkey) t
UNION ALL
SELECT '공급사 1곳의 부품', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT s.s_suppkey, COUNT(ps.ps_partkey) n
          FROM supplier s LEFT JOIN partsupp ps ON ps.ps_suppkey = s.s_suppkey
         GROUP BY s.s_suppkey) t
UNION ALL
SELECT '나라 1곳의 고객', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT n.n_nationkey, COUNT(c.c_custkey) n
          FROM nation n LEFT JOIN customer c ON c.c_nationkey = n.n_nationkey
         GROUP BY n.n_nationkey) t
UNION ALL
SELECT '지역 1곳의 나라', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT r.r_regionkey, COUNT(n.n_nationkey) n
          FROM region r LEFT JOIN nation n ON n.n_regionkey = r.r_regionkey
         GROUP BY r.r_regionkey) t
UNION ALL
SELECT '부품 1개의 레거시 재고 행', MIN(n), ROUND(AVG(n),1), MAX(n), SUM(n = 0)
  FROM (SELECT p.p_partkey, COUNT(s.ls_id) n
          FROM part p LEFT JOIN legacy_stock s ON s.ls_p_code = p.p_code
         GROUP BY p.p_partkey) t;

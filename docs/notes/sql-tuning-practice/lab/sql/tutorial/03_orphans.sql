-- 튜토리얼 03 — 관계마다 고아 행(가리키는 값이 저쪽에 없는 행)을 셉니다
--   bash docs/notes/sql-tuning-practice/lab/lab.sh run 03_orphans
SELECT 'orders→customer' AS rel, COUNT(*) AS orphans
  FROM orders o LEFT JOIN customer c ON c.c_custkey = o.o_custkey
 WHERE o.o_custkey IS NOT NULL AND c.c_custkey IS NULL
UNION ALL
SELECT 'lineitem→orders', COUNT(*)
  FROM lineitem l LEFT JOIN orders o ON o.o_orderkey = l.l_orderkey
 WHERE o.o_orderkey IS NULL
UNION ALL
SELECT 'lineitem→partsupp', COUNT(*)
  FROM lineitem l LEFT JOIN partsupp ps
    ON ps.ps_partkey = l.l_partkey AND ps.ps_suppkey = l.l_suppkey
 WHERE ps.ps_partkey IS NULL
UNION ALL
SELECT 'partsupp→part', COUNT(*)
  FROM partsupp ps LEFT JOIN part p ON p.p_partkey = ps.ps_partkey
 WHERE p.p_partkey IS NULL
UNION ALL
SELECT 'partsupp→supplier', COUNT(*)
  FROM partsupp ps LEFT JOIN supplier s ON s.s_suppkey = ps.ps_suppkey
 WHERE s.s_suppkey IS NULL
UNION ALL
SELECT 'customer→nation', COUNT(*)
  FROM customer c LEFT JOIN nation n ON n.n_nationkey = c.c_nationkey
 WHERE n.n_nationkey IS NULL
UNION ALL
SELECT 'legacy_stock→part', COUNT(*)
  FROM legacy_stock s LEFT JOIN part p ON p.p_code = s.ls_p_code
 WHERE p.p_code IS NULL;

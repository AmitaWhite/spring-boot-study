-- 03 고치기 전 — Brand#13 부품의 예전 시스템 재고
SELECT p.p_code, p.p_name, s.ls_warehouse, s.ls_qty
  FROM part p
  JOIN legacy_stock s ON s.ls_p_code = p.p_code
 WHERE p.p_brand = 'Brand#13'
 ORDER BY p.p_code;

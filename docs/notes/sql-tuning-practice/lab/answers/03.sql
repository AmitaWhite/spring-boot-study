-- 03 답안 — 변환을 utf8mb4 쪽(part) 값에 걸어 legacy_stock 인덱스를 살립니다
SELECT p.p_code, p.p_name, s.ls_warehouse, s.ls_qty
  FROM part p
  JOIN legacy_stock s ON s.ls_p_code = CONVERT(p.p_code USING utf8mb3)
 WHERE p.p_brand = 'Brand#13'
 ORDER BY p.p_code;

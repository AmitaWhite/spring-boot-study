-- 02 답안 — 열의 타입(문자열)과 저장된 모양(10자리, 앞을 0으로 채움)에 맞춥니다
SELECT o_orderkey, o_orderno, o_custkey, o_orderdate, o_totalprice
  FROM orders
 WHERE o_orderno = '0000123456';

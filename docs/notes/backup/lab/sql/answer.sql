-- 정답 표를 만드는 프로시저. 새 서버의 answer DB 에 둔다(binlog 에 안 남긴다).
SET SESSION sql_log_bin = 0;
CREATE DATABASE IF NOT EXISTS answer;
USE answer;

DELIMITER //

-- 정답 표: "사고가 없었다면" 있어야 할 주문. 계산으로 만든다(binlog 에 안 남긴다).
-- 처음 데이터 1..n_seed 는 seed 규칙, 쓰기 부하 n_seed+1..last 는 writer 규칙.
DROP PROCEDURE IF EXISTS make_answer //
CREATE PROCEDURE make_answer(n_seed BIGINT, last_id BIGINT)
BEGIN
  SET SESSION sql_log_bin = 0;
  SET SESSION cte_max_recursion_depth = 10000000;
  CREATE DATABASE IF NOT EXISTS answer;
  DROP TABLE IF EXISTS answer.orders;
  CREATE TABLE answer.orders (
    id BIGINT PRIMARY KEY, user_id INT, amount INT, status VARCHAR(10));
  INSERT INTO answer.orders
    WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < last_id)
    SELECT k, k % 1000, (k % 50 + 1) * 1000,
           CASE
             WHEN k <= n_seed THEN IF(k % 10 = 0, 'CANCELLED', 'PAID')
             WHEN k % 2 = 0 AND k + 10 <= last_id THEN 'PAID'
             ELSE 'NEW'
           END
    FROM s;
  SET SESSION sql_log_bin = 1;
END //

DELIMITER ;

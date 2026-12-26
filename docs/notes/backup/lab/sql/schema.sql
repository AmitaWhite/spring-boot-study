-- 백업 노트 실험용 표와 프로시저. lab/*.sh 가 shop DB 에 붓는다.
DROP TABLE IF EXISTS orders;
DROP TABLE IF EXISTS order_items;
CREATE TABLE orders (
  id         BIGINT      PRIMARY KEY,
  user_id    INT         NOT NULL,
  amount     INT         NOT NULL,
  status     VARCHAR(10) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
);
-- 주문 하나에 상품 한 줄(단순하게)
CREATE TABLE order_items (
  order_id BIGINT      PRIMARY KEY,
  product  VARCHAR(20) NOT NULL,
  qty      INT         NOT NULL
);

-- 실험 장치용(백업 대상이 아닌 다른 DB): 쓰기 부하를 멈추는 깃발, 실패한 쓰기 기록
CREATE DATABASE IF NOT EXISTS lab;
DROP TABLE IF EXISTS lab.ctl;
DROP TABLE IF EXISTS lab.writer_errors;
CREATE TABLE lab.ctl (stop TINYINT NOT NULL);
INSERT INTO lab.ctl VALUES (0);
CREATE TABLE lab.writer_errors (at DATETIME(3), order_id BIGINT, code INT);

DELIMITER //

-- 처음 데이터: 주문 1..n. 열 줄에 한 줄은 취소(CANCELLED), 나머지는 결제(PAID)
DROP PROCEDURE IF EXISTS seed //
CREATE PROCEDURE seed(n BIGINT)
BEGIN
  DECLARE done BIGINT DEFAULT 0;
  DECLARE step BIGINT;
  SET SESSION cte_max_recursion_depth = 100000;
  WHILE done < n DO
    SET step = LEAST(100000, n - done);
    INSERT INTO orders (id, user_id, amount, status)
      WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < step)
      SELECT done + k, (done + k) % 1000, ((done + k) % 50 + 1) * 1000,
             IF((done + k) % 10 = 0, 'CANCELLED', 'PAID')
      FROM s;
    INSERT INTO order_items
      WITH RECURSIVE s (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM s WHERE k < step)
      SELECT done + k, CONCAT('p', (done + k) % 100), (done + k) % 3 + 1 FROM s;
    SET done = done + step;
  END WHILE;
END //

-- 쓰기 부하: 주문 from_id 부터 n 건. 한 건 = 주문 + 상품을 한 트랜잭션으로.
-- 짝수 번째마다 10건 전 주문을 결제(PAID)로 바꾼다. 건마다 pause 초 쉰다.
-- 데드락(1213)으로 실패한 건은 lab.writer_errors 에 적고 다음 건으로 간다.
-- lab.ctl.stop 을 1로 바꾸면 멈춘다.
DROP PROCEDURE IF EXISTS writer //
CREATE PROCEDURE writer(from_id BIGINT, n INT, pause DOUBLE)
BEGIN
  DECLARE i BIGINT DEFAULT from_id;
  UPDATE lab.ctl SET stop = 0;
  WHILE i < from_id + n AND (SELECT stop FROM lab.ctl) = 0 DO
    BEGIN
      DECLARE EXIT HANDLER FOR 1213
        INSERT INTO lab.writer_errors VALUES (NOW(3), i, 1213);
      START TRANSACTION;
      INSERT INTO orders (id, user_id, amount, status)
        VALUES (i, i % 1000, (i % 50 + 1) * 1000, 'NEW');
      INSERT INTO order_items VALUES (i, CONCAT('p', i % 100), i % 3 + 1);
      COMMIT;
      IF i % 2 = 0 AND i - 10 >= from_id THEN
        UPDATE orders SET status = 'PAID' WHERE id = i - 10;
      END IF;
    END;
    IF pause > 0 THEN DO SLEEP(pause); END IF;
    SET i = i + 1;
  END WHILE;
END //

-- 2-2절 데드락 실험용: writer 와 같은 쓰기를 하되, 실패를 받아 주는 장치(핸들러 · 멈춤 깃발)가 없다.
-- 1213 을 받으면 프로시저가 그 자리에서 끝난다. 멈출 때는 KILL 한다.
DROP PROCEDURE IF EXISTS writer_plain //
CREATE PROCEDURE writer_plain(from_id BIGINT, n INT)
BEGIN
  DECLARE i BIGINT DEFAULT from_id;
  WHILE i < from_id + n DO
    START TRANSACTION;
    INSERT INTO orders (id, user_id, amount, status)
      VALUES (i, i % 1000, (i % 50 + 1) * 1000, 'NEW');
    INSERT INTO order_items VALUES (i, CONCAT('p', i % 100), i % 3 + 1);
    COMMIT;
    IF i % 2 = 0 AND i - 10 >= from_id THEN
      UPDATE orders SET status = 'PAID' WHERE id = i - 10;
    END IF;
    SET i = i + 1;
  END WHILE;
END //

DELIMITER ;

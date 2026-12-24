DROP TABLE IF EXISTS orders;
CREATE TABLE orders (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  item       VARCHAR(40)  NOT NULL,
  qty        INT          NOT NULL,
  note       VARCHAR(100) NOT NULL,
  created_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);

-- 6절 (라) (마): 커밋 뒤 리스너가 남기는 "메일 보냄" 기록
DROP TABLE IF EXISTS mail_log;
CREATE TABLE mail_log (
  id   BIGINT AUTO_INCREMENT PRIMARY KEY,
  item VARCHAR(40) NOT NULL
);

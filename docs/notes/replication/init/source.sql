-- 원본: 레플리카가 binlog 를 받아 갈 계정 (로컬 실습 전용 비밀번호)
CREATE USER 'repl'@'%' IDENTIFIED WITH mysql_native_password BY 'repl';
GRANT REPLICATION SLAVE ON *.* TO 'repl'@'%';

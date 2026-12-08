# 데드락 — A는 1→2, B는 2→1 순서로 잠근다
#   MySQL: 즉시 감지(innodb_deadlock_detect) → 한쪽 ERROR 1213, 그 트랜잭션 전체 롤백
#   PostgreSQL: deadlock_timeout(기본 1초) 기다린 뒤 검사 → 한쪽 ERROR deadlock detected
TITLE="데드락 — 서로 상대가 잠근 행을 기다림"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100), (2, 100);"
}
A() {
  q "BEGIN;"
  q "UPDATE account SET balance = balance - 10 WHERE id = 1;"
  at 1
  q "UPDATE account SET balance = balance + 10 WHERE id = 2;"
  q "COMMIT;"
}
B() {
  at 0.5
  q "BEGIN;"
  q "UPDATE account SET balance = balance - 30 WHERE id = 2;"
  at 1.5
  q "UPDATE account SET balance = balance + 30 WHERE id = 1;"
  q "COMMIT;"
}

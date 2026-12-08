# 갱신 손실(lost update) — 두 트랜잭션이 같은 값을 읽고 각자 계산해서 쓴다.
# 같은 REPEATABLE READ 에서 MySQL 과 PostgreSQL 의 결과가 다르다.
#   ./lab.sh sql/x01_lost_update.sh
#   ENGINE=pg ./lab.sh sql/x01_lost_update.sh
TITLE="갱신 손실 — 둘 다 100을 읽고 각자 -10, -20"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100);"
}
A() {
  begin REPEATABLE READ
  q "SELECT balance FROM account WHERE id = 1;"
  at 1
  q "UPDATE account SET balance = 90 WHERE id = 1;"   # 앱이 계산한 100 - 10
  at 2
  q "COMMIT;"
  at 3.5
  q "SELECT balance AS final FROM account WHERE id = 1;"
}
B() {
  at 0.5
  begin REPEATABLE READ
  q "SELECT balance FROM account WHERE id = 1;"
  at 1.5
  q "UPDATE account SET balance = 80 WHERE id = 1;"   # 앱이 계산한 100 - 20
  q "COMMIT;"
}

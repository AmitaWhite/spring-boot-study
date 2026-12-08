# 비관적 잠금 — SELECT ... FOR UPDATE 로 읽으면 B는 A가 끝날 때까지 기다린다
TITLE="SELECT FOR UPDATE — 읽는 순간 잠가서 갱신 손실 막기"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100);"
}
A() {
  q "BEGIN;"
  q "SELECT balance FROM account WHERE id = 1 FOR UPDATE;"
  at 1
  q "UPDATE account SET balance = 90 WHERE id = 1;"
  at 2
  q "COMMIT;"
  at 3
  q "SELECT balance AS final FROM account WHERE id = 1;"
}
B() {
  at 0.5
  q "BEGIN;"
  q "SELECT balance FROM account WHERE id = 1 FOR UPDATE;"   # A 커밋까지 대기
  q "UPDATE account SET balance = balance - 20 WHERE id = 1;"
  q "COMMIT;"
}

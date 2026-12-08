# 반복 불가능한 읽기 — 같은 트랜잭션에서 같은 행을 두 번 읽는 사이 B가 커밋
#   LEVEL 기본 READ COMMITTED.  LEVEL="REPEATABLE READ" 로 바꿔 비교
TITLE="반복 불가능한 읽기 — 두 번 읽는 사이 커밋 (${LEVEL:=READ COMMITTED})"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100);"
}
A() {
  begin "$LEVEL"
  q "SELECT balance AS first_read FROM account WHERE id = 1;"
  at 1.5
  q "SELECT balance AS second_read FROM account WHERE id = 1;"
  q "COMMIT;"
}
B() {
  at 0.5
  q "UPDATE account SET balance = 50 WHERE id = 1;"   # 자동 커밋
}

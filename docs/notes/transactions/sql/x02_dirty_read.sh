# 더티 리드 — 커밋 안 된 값을 읽는가?  LEVEL 기본 READ UNCOMMITTED
#   ./lab.sh sql/x02_dirty_read.sh            MySQL: 읽는다
#   ENGINE=pg ./lab.sh sql/x02_dirty_read.sh  PostgreSQL: RU 를 RC 로 취급 → 못 읽는다
TITLE="더티 리드 — 커밋 전 값이 보이나 (${LEVEL:=READ UNCOMMITTED})"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100);"
}
A() {
  begin "$LEVEL"
  at 1
  q "SELECT balance AS during_b FROM account WHERE id = 1;"
  at 2
  q "SELECT balance AS after_rollback FROM account WHERE id = 1;"
  q "COMMIT;"
}
B() {
  at 0.5
  q "BEGIN;"
  q "UPDATE account SET balance = 0 WHERE id = 1;"
  at 1.5
  q "ROLLBACK;"
}

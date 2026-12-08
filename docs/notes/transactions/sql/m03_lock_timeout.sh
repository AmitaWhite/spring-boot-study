# 잠금 대기 시간 초과(1205)는 "그 문장만" 되돌린다 — 트랜잭션은 살아 있다 (MySQL 기본값)
# B가 앞 문장(id=2 갱신)을 그대로 커밋해 버리는 함정. innodb_rollback_on_timeout=OFF 가 기본.
TITLE="잠금 대기 타임아웃 — 1205 뒤 COMMIT 하면 앞 문장은 남는다"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS account;"
  q "CREATE TABLE account (id int PRIMARY KEY, balance int NOT NULL);"
  q "INSERT INTO account VALUES (1, 100), (2, 100);"
}
A() {
  q "BEGIN;"
  q "UPDATE account SET balance = balance - 10 WHERE id = 1;"
  at 3
  q "ROLLBACK;"
  at 3.5
  q "SELECT * FROM account ORDER BY id;"
}
B() {
  at 0.5
  q "SET SESSION innodb_lock_wait_timeout = 1;"
  q "BEGIN;"
  q "UPDATE account SET balance = balance + 10 WHERE id = 2;"   # 송금 받는 쪽 먼저
  q "UPDATE account SET balance = balance - 10 WHERE id = 1;"   # 보내는 쪽: A가 잠금 중
  q "COMMIT;"                                                    # 에러를 무시하고 커밋하면?
}

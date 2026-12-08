# 갭 락 · 넥스트키 락 — 범위를 잠그면 "행이 없는 틈"도 잠긴다 (MySQL InnoDB)
#   LEVEL 기본 REPEATABLE READ: B의 INSERT 15 가 막힌다
#   LEVEL="READ COMMITTED": 갭 락을 쓰지 않는다 → INSERT 가 바로 된다
# B가 performance_schema.data_locks 로 A가 잡은 잠금을 직접 본다.
TITLE="갭 락 — 10~20 을 잠그면 15·25·35 가 들어가나 (${LEVEL:=REPEATABLE READ})"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS seats;"
  q "CREATE TABLE seats (id int PRIMARY KEY, holder varchar(10));"
  q "INSERT INTO seats VALUES (10, NULL), (20, NULL), (30, NULL);"
}
A() {
  begin "$LEVEL"
  q "SELECT id FROM seats WHERE id BETWEEN 10 AND 20 FOR UPDATE;"
  at 4
  q "COMMIT;"
}
B() {
  at 0.5
  q "SELECT index_name, lock_type, lock_mode, lock_data FROM performance_schema.data_locks WHERE object_name = 'seats' ORDER BY lock_type, lock_data;"
  q "SET SESSION innodb_lock_wait_timeout = 1;"
  q "INSERT INTO seats VALUES (15, 'b');"
  q "INSERT INTO seats VALUES (25, 'b');"
  q "INSERT INTO seats VALUES (35, 'b');"
}

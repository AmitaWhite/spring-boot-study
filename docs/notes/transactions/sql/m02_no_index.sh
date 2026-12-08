# 인덱스 없는 조건으로 UPDATE 하면 — 훑은 행을 전부 잠근다 (MySQL InnoDB)
# A는 status='VIP' 인 한 행만 바꾸려 했는데, B가 전혀 다른 행을 못 바꾼다.
#   INDEX=1 이면 status 에 인덱스를 만들고 같은 실험 → B가 막히지 않는다
TITLE="인덱스 없는 UPDATE — 다른 행까지 잠긴다 (INDEX=${INDEX:=0})"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS members;"
  q "CREATE TABLE members (id int PRIMARY KEY, status varchar(10), point int);"
  q "INSERT INTO members VALUES (1,'NORMAL',0),(2,'VIP',0),(3,'NORMAL',0);"
  if [ "$INDEX" = 1 ]; then q "CREATE INDEX ix_status ON members(status);"; fi
}
A() {
  q "BEGIN;"
  q "UPDATE members SET point = point + 100 WHERE status = 'VIP';"
  at 0.6
  q "SELECT count(*) AS locks_held FROM performance_schema.data_locks WHERE object_name = 'members' AND lock_type = 'RECORD';"
  at 3
  q "COMMIT;"
}
B() {
  at 0.5
  q "SET SESSION innodb_lock_wait_timeout = 2;"
  q "UPDATE members SET point = point + 1 WHERE id = 3;"   # A와 상관없는 행
}

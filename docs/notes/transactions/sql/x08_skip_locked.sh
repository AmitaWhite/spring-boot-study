# 작업 큐 — 워커 둘이 "아직 안 집힌 작업"을 하나씩 가져간다
#   FOR UPDATE SKIP LOCKED: 남이 잠근 행은 건너뛰고 다음 행을 잡는다 (MySQL 8.0+, PG 9.5+)
TITLE="SKIP LOCKED — 워커 둘이 서로 다른 작업 집기"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS jobs;"
  q "CREATE TABLE jobs (id int PRIMARY KEY, state varchar(10) NOT NULL);"
  q "INSERT INTO jobs VALUES (1,'READY'),(2,'READY'),(3,'READY');"
}
A() {
  q "BEGIN;"
  q "SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED;"
  at 1.5
  q "COMMIT;"
}
B() {
  at 0.5
  q "BEGIN;"
  q "SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED;"
  q "COMMIT;"
  q "BEGIN;"
  q "SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR UPDATE NOWAIT;"
  q "COMMIT;"
}

# 쓰기 왜곡(write skew) — 당직 의사가 최소 1명은 남아야 한다.
# 둘이 동시에 "2명이니 나 하나 빠져도 되겠지" 하고 각자 자기 행만 바꾼다.
#   LEVEL 기본 REPEATABLE READ → 두 엔진 모두 둘 다 빠진다(규칙 위반)
#   LEVEL=SERIALIZABLE → MySQL: 공유 잠금끼리 교착 → 한쪽 1213
#                        PostgreSQL: SSI 가 감지 → 한쪽 직렬화 실패
TITLE="쓰기 왜곡 — 당직 2명이 동시에 빠지기 (${LEVEL:=REPEATABLE READ})"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS doctors;"
  q "CREATE TABLE doctors (name varchar(10) PRIMARY KEY, on_call boolean NOT NULL);"
  q "INSERT INTO doctors VALUES ('alice', true), ('bob', true);"
}
A() {
  begin "$LEVEL"
  q "SELECT count(*) AS on_call FROM doctors WHERE on_call;"
  at 1
  q "UPDATE doctors SET on_call = false WHERE name = 'alice';"
  at 2
  q "COMMIT;"
  at 3.5
  q "SELECT * FROM doctors ORDER BY name;"
}
B() {
  at 0.5
  begin "$LEVEL"
  q "SELECT count(*) AS on_call FROM doctors WHERE on_call;"
  at 1.5
  q "UPDATE doctors SET on_call = false WHERE name = 'bob';"
  at 2.5
  q "COMMIT;"
}

# 팬텀과 "현재 읽기" — REPEATABLE READ 에서 SELECT 는 스냅숏을 보는데 UPDATE 는?
#   MySQL: UPDATE 는 최신 커밋 데이터(현재 읽기)로 동작 → 스냅숏에 없던 행까지 바꾼다
#   PostgreSQL: UPDATE 도 스냅숏 기준 → 새 행은 건드리지 않는다
TITLE="팬텀 — 스냅숏에 없는 행을 UPDATE 가 건드리나 (REPEATABLE READ)"
ENGINE=mysql
setup() {
  q "DROP TABLE IF EXISTS orders;"
  q "CREATE TABLE orders (id int PRIMARY KEY, status varchar(10) NOT NULL);"
  q "INSERT INTO orders VALUES (1, 'NEW'), (2, 'NEW');"
}
A() {
  begin REPEATABLE READ
  q "SELECT count(*) AS new_orders FROM orders WHERE status = 'NEW';"
  at 1.5
  q "SELECT count(*) AS new_orders_again FROM orders WHERE status = 'NEW';"
  q "UPDATE orders SET status = 'SENT' WHERE status = 'NEW';"
  q "SELECT id, status FROM orders ORDER BY id;"
  q "COMMIT;"
}
B() {
  at 0.5
  q "INSERT INTO orders VALUES (3, 'NEW');"            # 자동 커밋
}

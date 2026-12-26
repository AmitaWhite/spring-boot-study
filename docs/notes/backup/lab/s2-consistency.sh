# 2절: 쓰기가 계속 들어오는 중에 덤프를 세 가지로 뜨면 — 표 사이가 맞나, 쓰기는 멈추나
#   bash docs/notes/backup/lab/s2-consistency.sh
source "$(dirname "$0")/common.sh"
N=${1:-1000000}

fresh_db
db shop -e "CALL seed($N)"
fresh_restore
echo "주문 · 상품 각 ${N}건, 쓰기 부하를 켠 채로 덤프 세 가지"
db shop -e "CALL writer($((N + 1)), 10000000, 0)" &
WRITER=$!
sleep 3

dump_and_check() {   # $1 = 이름, $2 = mysqldump 옵션
  local before after took
  before=$(db -N shop -e "SELECT MAX(id) FROM orders")
  took=$(dbsh "TIMEFORMAT=%R; { time mysqldump -uroot --set-gtid-purged=OFF $2 shop \
                 > /backup/c.sql 2>/dev/null; } 2>&1")
  after=$(db -N shop -e "SELECT MAX(id) FROM orders")
  echo "== ($1) mysqldump $2"
  echo "  백업 ${took}초, 그동안 들어온 주문 $((after - before))건"
  db -N -e "SELECT CONCAT('  그동안 데드락(1213)으로 실패한 주문 트랜잭션 ', COUNT(*), '건')
            FROM lab.writer_errors WHERE order_id > $before"
  db -N shop -e "
    SELECT CONCAT('  그동안 쓰기가 가장 오래 멈춘 시간 ',
                  ROUND(MAX(TIMESTAMPDIFF(MICROSECOND, prev, created_at)) / 1e6, 2), '초')
    FROM (SELECT created_at, LAG(created_at) OVER (ORDER BY id) prev
          FROM orders WHERE id BETWEEN $before AND $((after + 1))) t"
  rs -e "DROP DATABASE IF EXISTS c; CREATE DATABASE c"
  rssh 'mysql -uroot c < /backup/c.sql'
  rs -N c -e "
    SELECT CONCAT('  되살린 주문 ', (SELECT COUNT(*) FROM orders),
                  '건, 주문 상품 ', (SELECT COUNT(*) FROM order_items), '건');
    SELECT CONCAT('  상품 없는 주문 ', COUNT(*), '건') FROM orders o
      LEFT JOIN order_items i ON i.order_id = o.id WHERE i.order_id IS NULL;
    SELECT CONCAT('  주문 없는 상품 ', COUNT(*), '건') FROM order_items i
      LEFT JOIN orders o ON o.id = i.order_id WHERE o.id IS NULL;"
}

dump_and_check 가 ""                       # 기본값(--opt 안의 --lock-tables)
dump_and_check 나 "--skip-lock-tables"     # 아무 락도 없이
dump_and_check 다 "--single-transaction"   # 한 트랜잭션의 스냅숏으로

db -e "UPDATE lab.ctl SET stop = 1"
wait "$WRITER"
echo "쓰기 부하 멈춤"

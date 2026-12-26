# 4절: 새 서버에 사고 직전까지 되살리고, 지워진 주문만 운영 DB 로 옮긴다
#   bash docs/notes/backup/lab/s4-move.sh      (s1-scene.sh 다음에)
source "$(dirname "$0")/common.sh"

restore_dump
find_accident
dbsh "mysqlbinlog --start-position=$START --stop-position=$ACC_START $BINLOG \
      | mysql -h restore -uroot"
read -r LO HI < <(rs -N -e "SELECT MIN(id), MAX(id) FROM shop.orders")
echo "== 새 서버: 사고 직전 상태 주문 id $LO ~ $HI"
db -N shop -e "SELECT CONCAT('== 운영 DB: 지금 주문 ', COUNT(*), '건 (id ', MIN(id), ' ~ ', MAX(id),
               ') — 사고 뒤에 들어온 것') FROM orders"

echo
echo "== (가) 옮길 덤프 두 가지 — DROP TABLE 이 들어 있나"
rssh "mysqldump -uroot --set-gtid-purged=OFF --where='id <= $HI' shop orders \
        > /backup/move-plain.sql"
rssh "mysqldump -uroot --set-gtid-purged=OFF --no-create-info --insert-ignore \
        --where='id <= $HI' shop orders > /backup/move.sql"
for f in move-plain move; do
  echo "  $f.sql: DROP TABLE $(dbsh "grep -c '^DROP TABLE' /backup/$f.sql || true")줄," \
       "INSERT 문 $(dbsh "grep -c '^INSERT' /backup/$f.sql")개," \
       "첫 INSERT 는 '$(dbsh "grep -m1 -oE '^INSERT[A-Z ]*INTO' /backup/$f.sql")'"
done

echo
echo "== (나) --no-create-info --insert-ignore 덤프를 운영 DB 에 붓는다"
dbsh 'mysql -uroot shop < /backup/move.sql'
db -N shop -e "SELECT CONCAT('  운영 DB 주문 ', COUNT(*), '건') FROM orders"
db < "$LAB/sql/answer.sql"
scene
db -e "CALL answer.make_answer($N_SEED, $LAST)"
db -N -e "
  SELECT CONCAT('  정답에 있는데 없는 주문 ', COUNT(*), '건')
    FROM answer.orders a LEFT JOIN shop.orders o USING (id) WHERE o.id IS NULL;
  SELECT CONCAT('  상태가 다른 주문 ', COUNT(*), '건 (id ', GROUP_CONCAT(a.id ORDER BY a.id), ')')
    FROM answer.orders a JOIN shop.orders o USING (id) WHERE o.status <> a.status;"
db -N -e "SELECT CONCAT('  order_items ', COUNT(*), '건 — DELETE 는 orders 만 지웠다') FROM shop.order_items"

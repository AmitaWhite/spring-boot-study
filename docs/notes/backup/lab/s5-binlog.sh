# 5절: binlog 보관 — 기본값, 그리고 백업 뒤의 binlog 가 지워졌을 때
#   bash docs/notes/backup/lab/s5-binlog.sh
source "$(dirname "$0")/common.sh"

fresh_db
echo "== (가) 8.0 기본값"
db -e "SELECT @@binlog_expire_logs_seconds AS expire_s,
              @@binlog_expire_logs_seconds / 86400 AS days,
              @@binlog_expire_logs_auto_purge AS auto_purge,
              @@max_binlog_size AS max_size, @@sync_binlog AS sync_binlog,
              @@binlog_format AS format, @@binlog_row_image AS row_image\G" \
  | sed 's/^ *//' | grep -v '^\*'

echo
echo "== (나) 백업 → 쓰기 → (며칠 지나) binlog 가 넘어가고 → 오래된 것이 지워지면"
db shop -e "CALL seed(10000)"
dbsh 'mysqldump -uroot --single-transaction --source-data=2 shop orders order_items \
        > /backup/full.sql 2>/dev/null'
dbsh 'grep -oE "MASTER_LOG_FILE=.*" /backup/full.sql'
for day in 1 2 3; do                      # 하루에 주문 100건, 하루 끝에 binlog 를 넘긴다
  db shop -e "CALL writer($((10000 + day * 1000)), 100, 0)"
  db -e "FLUSH BINARY LOGS"
done
db -N -e "SHOW BINARY LOGS" | awk '{ printf "  %s %s바이트\n", $1, $2 }'
FILE=$(dbsh 'grep -oE "MASTER_LOG_FILE=.[a-z0-9.]+" /backup/full.sql' | cut -c18-)
POS=$(dbsh 'grep -oE "MASTER_LOG_POS=[0-9]+" /backup/full.sql' | cut -d= -f2)
LAST=$(db -N -e "SHOW BINARY LOGS" | tail -1 | cut -f1)
echo "  -- 보관 기간이 지나 백업 위치($FILE)와 다음 파일이 지워졌다고 치고:"
NEXT=$(db -N -e "SHOW BINARY LOGS" | awk -v f="$FILE" '$1 > f { print $1 }' | sed -n 2p)
db -e "PURGE BINARY LOGS TO '$NEXT'"
db -N -e "SHOW BINARY LOGS" | awk '{ printf "  %s %s바이트\n", $1, $2 }'

echo
echo "== (다) 백업 위치부터 이어 붙이려 하면"
set +e
dbsh "mysqlbinlog --start-position=$POS /var/lib/mysql/$FILE > /dev/null" 2>&1 | cut -c1-76
echo "  mysqlbinlog 종료 코드 ${PIPESTATUS[0]}"
set -e
echo "  백업에 적힌 GTID  = …$(dbsh 'grep -oE ":1-[0-9]+" /backup/full.sql')"
db -N -e "SELECT CONCAT('  gtid_purged   = …', RIGHT(@@global.gtid_purged, 8))"
db -N -e "SELECT CONCAT('  gtid_executed = …', RIGHT(@@global.gtid_executed, 8))"

echo
echo "== (라) 그래도 남은 binlog 만 새 서버에 이어 붙이면"
fresh_restore
rs -e "CREATE DATABASE shop"
rssh 'mysql -uroot shop < /backup/full.sql'
REST=$(db -N -e "SHOW BINARY LOGS" | cut -f1 | sed 's|^|/var/lib/mysql/|' | tr '\n' ' ')
set +e
dbsh "mysqlbinlog $REST | mysql -h restore -uroot"
echo "  mysql 종료 코드 $?"
set -e
OPS=$(db -N shop -e "SELECT COUNT(*) FROM orders")
rs -N -e "SELECT CONCAT('  되살린 주문 ', COUNT(*), '건 (운영 DB 는 $OPS건)')
          FROM shop.orders"
rs -N -e "SELECT CONCAT('  날마다 들어온 주문: ', GROUP_CONCAT(CONCAT(d, '일째 ', c, '건')
          ORDER BY d SEPARATOR ', ')) FROM (SELECT FLOOR((id - 10000) / 1000) d, COUNT(*) c
          FROM shop.orders WHERE id > 10000 GROUP BY d) t"

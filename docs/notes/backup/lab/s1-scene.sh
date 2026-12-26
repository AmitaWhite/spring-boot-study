# 1절 · 3절의 무대: 쓰기가 계속 들어오는 중에 백업 → 사고(WHERE 없는 DELETE) → 쓰기 계속
#   bash docs/notes/backup/lab/s1-scene.sh
# 끝나면 운영 DB(backup-lab-db)를 띄워 둔 채로 둔다. 3절 스크립트가 이어서 쓴다.
source "$(dirname "$0")/common.sh"

N_SEED=10000   # 처음 주문 수
N_WRITE=400    # 쓰기 부하가 넣을 주문 수(약 0.07초에 한 건)

say "운영 DB를 새로 띄운다"
fresh_db
db shop -e "CALL seed($N_SEED)"
say "처음 주문 $N_SEED건을 넣었다"
# 자정에 binlog 를 새 파일로 넘긴 것처럼(실제로는 크기 · 재시작 · FLUSH 때 넘어간다)
db -e "FLUSH BINARY LOGS"
db -N -e "SHOW BINARY LOGS" | awk '{ printf "  %s %s바이트\n", $1, $2 }'

say "쓰기 부하 시작: 주문 $((N_SEED + 1))번부터 $N_WRITE건"
db shop -e "CALL writer($((N_SEED + 1)), $N_WRITE, 0.05)" &
WRITER=$!

sleep 5
say "새벽 백업: mysqldump --single-transaction --source-data=2"
dbsh 'mysqldump -uroot --single-transaction --source-data=2 shop orders order_items \
        > /backup/full.sql'
say "백업 끝"
dbsh 'grep -E "^-- CHANGE (MASTER|REPLICATION)|GTID_PURGED" /backup/full.sql | cut -c1-76'
dbsh 'tail -1 /backup/full.sql'
db -N shop -e "SELECT CONCAT('  백업 직후 운영 DB 주문 ', COUNT(*), '건') FROM orders"

sleep 8
say "오후 사고: WHERE 를 빠뜨린 DELETE"
db -N shop -e "DELETE FROM orders; SELECT CONCAT('  지워진 주문 ', ROW_COUNT(), '건')"

wait "$WRITER"
say "쓰기 부하 끝"
db -N shop -e "SELECT CONCAT('  지금 운영 DB 주문 ', COUNT(*), '건 (id ',
                IFNULL(MIN(id), '-'), ' ~ ', IFNULL(MAX(id), '-'), ')') FROM orders"
dbsh "echo 'N_SEED=$N_SEED LAST=$((N_SEED + N_WRITE))' > /backup/scene.env"

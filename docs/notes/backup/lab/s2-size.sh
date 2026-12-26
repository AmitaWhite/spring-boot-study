# 2절: 주문 수별 백업 시간 · 크기 · 되살리는 시간 (쓰기 없이, 3회)
# 같은 새 서버에 세 번 붓느라 GTID 줄은 뺐다(--set-gtid-purged=OFF, 3-1절)
#   bash docs/notes/backup/lab/s2-size.sh 100000
#   bash docs/notes/backup/lab/s2-size.sh 1000000
source "$(dirname "$0")/common.sh"
N=${1:-100000}

fresh_db
db shop -e "CALL seed($N)"
fresh_restore
echo "주문 · 주문 상품 각 ${N}건"
printf '  %-4s %-10s %-12s %-12s\n' 회차 백업 파일 되살리기
for run in 1 2 3; do
  DUMP=$(dbsh 'TIMEFORMAT=%R; { time mysqldump -uroot --single-transaction --set-gtid-purged=OFF shop \
                 > /backup/size.sql 2>/dev/null; } 2>&1')
  SIZE=$(dbsh 'du -m /backup/size.sql | cut -f1')
  rs -e "DROP DATABASE IF EXISTS r; CREATE DATABASE r"
  LOAD=$(rssh 'TIMEFORMAT=%R; { time mysql -uroot r < /backup/size.sql; } 2>&1')
  printf '  %-4s %-10s %-12s %-12s\n' "$run" "${DUMP}초" "${SIZE}MB" "${LOAD}초"
done
rs -N -e "SELECT CONCAT('  되살린 주문 ', COUNT(*), '건') FROM r.orders"

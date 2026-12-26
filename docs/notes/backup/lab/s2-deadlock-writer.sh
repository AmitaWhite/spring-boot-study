# 2-2절 대조군: s2-deadlock.sh 와 같되 쓰기 부하가 writer(1213 핸들러 · 멈춤 깃발)
#   bash docs/notes/backup/lab/s2-deadlock-writer.sh    (20번, 약 2분)
# writer 는 1213 을 받으면 lab.writer_errors 에 적고 다음 건으로 간다
source "$(dirname "$0")/common.sh"
TRIES=${1:-20}

fresh_db
db shop -e "CALL seed(10000)"
for t in $(seq 1 "$TRIES"); do
  db shop -e "CALL writer($((t * 1000000)), 1000000, 0)" > /dev/null 2>&1 &
  W=$!
  sleep 2
  dbsh 'mysqldump -uroot --set-gtid-purged=OFF shop > /backup/d.sql'
  sleep 1
  db -e "UPDATE lab.ctl SET stop = 1"
  wait "$W" 2>/dev/null || true
  n=$(db -N -e "SELECT COUNT(*) FROM lab.writer_errors")
  if [ "$n" != "${prev:-0}" ]; then echo "  $t번째: 1213 누적 ${n}건"; fi
  prev=$n
done
db -N -e "SELECT CONCAT('writer(핸들러) 덤프 $TRIES번 동안 1213 ', COUNT(*), '건')
          FROM lab.writer_errors"

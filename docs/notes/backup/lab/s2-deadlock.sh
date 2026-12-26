# 2-2절: 기본값(--lock-tables) 덤프가 앱 트랜잭션을 데드락으로 실패시키나
#   bash docs/notes/backup/lab/s2-deadlock.sh        (20번, 약 2분)
# 매번: 쓰기 부하(writer_plain)를 켜고 2초 뒤 기본값으로 덤프 → 쓰기 부하가 1213 으로 끝났나 본다
source "$(dirname "$0")/common.sh"
TRIES=${1:-20}
OUT=$(mktemp)

fresh_db
db shop -e "CALL seed(10000)"
hit=0
for t in $(seq 1 "$TRIES"); do
  db shop -e "CALL writer_plain($((t * 1000000)), 1000000)" > "$OUT" 2>&1 &
  W=$!
  sleep 2
  dbsh 'mysqldump -uroot --set-gtid-purged=OFF shop > /backup/d.sql'
  sleep 1
  for id in $(db -N -e "SELECT id FROM information_schema.processlist
                        WHERE command = 'Query' AND id <> CONNECTION_ID()"); do
    db -e "KILL $id" 2>/dev/null || true
  done
  wait "$W" 2>/dev/null || true
  if grep -q 1213 "$OUT"; then
    hit=$((hit + 1))
    echo "  $t번째: $(cut -c1-60 "$OUT")"
  fi
done
echo "기본값 덤프 $TRIES번 중 쓰기 부하가 데드락(1213)으로 실패한 것 ${hit}번"
rm -f "$OUT"

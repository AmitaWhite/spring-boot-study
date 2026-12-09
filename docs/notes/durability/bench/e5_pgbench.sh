#!/usr/bin/env bash
# E5 · PostgreSQL 커밋 TPS — synchronous_commit × 동시 클라이언트 × commit_delay
# pgbench -N (simple-update: 트랜잭션 = UPDATE accounts + SELECT + INSERT history, 커밋 1회).
# 런마다 pg_stat_wal 을 리셋하고 끝에 읽어 "커밋 수 / wal_sync" = fsync 1회에 실린 커밋 수(그룹 커밋 크기)를 낸다.
# /sys/block/vdb/stat 의 flush 카운터 차이도 같이 (WAL 은 named volume → vdb).
#
#   ./bench/e5_pgbench.sh matrix [초=20] [반복=3]        synchronous_commit {on,off} × c {1,4,16}
#   ./bench/e5_pgbench.sh delay  [초=20] [반복=3] µs...  synchronous_commit=on, commit_delay 값들 × c {4,16}
source "$(dirname "$0")/_lib.sh"
WHAT=${1:-matrix}
SECS=${2:-20}
REPS=${3:-3}
shift $(( $# < 3 ? $# : 3 ))
DELAYS=("$@")
REP0=${REP0:-1}   # 파일 이름의 반복 번호 시작값 (나눠서 돌릴 때)
cd "$NOTE"
docker compose up -d postgres >/dev/null
until docker exec dur-postgres pg_isready -U postgres -q; do sleep 1; done
sleep 2
PSQL=(docker exec -i dur-postgres psql -U postgres -d dur -X -q -At)

# 초기화는 한 번만 (scale 10 = accounts 100만 행, 약 150MB)
if ! "${PSQL[@]}" -c "select 1 from pgbench_accounts limit 1" >/dev/null 2>&1; then
  docker exec dur-postgres pgbench -U postgres -i -s 10 -q dur
fi

setconf() {  # setconf <synchronous_commit> <commit_delay>
  "${PSQL[@]}" -c "ALTER SYSTEM SET synchronous_commit = '$1'" \
               -c "ALTER SYSTEM SET commit_delay = $2" -c "SELECT pg_reload_conf()" >/dev/null
  sleep 1
}

one_run() {  # one_run <sc> <delay> <clients>
  local sc=$1 delay=$2 c=$3
  setconf "$sc" "$delay"
  "${PSQL[@]}" -c "CHECKPOINT" -c "SELECT pg_stat_reset_shared('wal')" >/dev/null
  local x0 v0
  x0=$("${PSQL[@]}" -c "SELECT xact_commit FROM pg_stat_database WHERE datname='dur'")
  v0=$(docker exec dur-postgres cat /sys/block/vdb/stat)
  docker exec dur-postgres pgbench -U postgres -n -N -c "$c" -j "$c" -T "$SECS" dur
  local x1 v1
  v1=$(docker exec dur-postgres cat /sys/block/vdb/stat)
  x1=$("${PSQL[@]}" -c "SELECT xact_commit FROM pg_stat_database WHERE datname='dur'")
  echo "--- 설정: synchronous_commit=$sc commit_delay=${delay}us commit_siblings=$("${PSQL[@]}" -c 'show commit_siblings') wal_sync_method=$("${PSQL[@]}" -c 'show wal_sync_method')"
  echo "--- pg_stat_wal (런 시작 시 리셋):"
  "${PSQL[@]}" -F' ' -c "SELECT 'wal_records='||wal_records, 'wal_write='||wal_write, 'wal_sync='||wal_sync,
                                'wal_sync_time_ms='||round(wal_sync_time::numeric,1), 'wal_buffers_full='||wal_buffers_full FROM pg_stat_wal"
  local sync
  sync=$("${PSQL[@]}" -c "SELECT wal_sync FROM pg_stat_wal")
  awk -v x0="$x0" -v x1="$x1" -v s="$sync" -v a="$v0" -v b="$v1" 'BEGIN{
      split(a,A," "); split(b,B," "); n=x1-x0; fl=B[16]-A[16];
      printf "--- 커밋(xact_commit 차이)=%d  wal_sync=%d  커밋/wal_sync=%.2f  vdb flush=%d  커밋/flush=%.2f  flush 평균 %.2f ms\n",
        n, s, (s>0? n/s : 0), fl, (fl>0? n/fl : 0), (fl>0? (B[17]-A[17])/fl : 0) }'
}

for r in $(seq "$REP0" $((REP0 + REPS - 1))); do
  if [ "$WHAT" = matrix ]; then
    for sc in on off; do
      for c in 1 4 16; do
        record "e5_sc-${sc}_c${c}_r$r" one_run "$sc" 0 "$c"
      done
    done
  else
    for d in "${DELAYS[@]}"; do
      for c in 4 16; do
        record "e5_delay-${d}_c${c}_r$r" one_run on "$d" "$c"
      done
    done
  fi
done
setconf on 0
# 다음 실험의 디스크 카운터를 오염시키지 않게 멈춘다 (지우는 건 정리 단계에서 down -v)
docker compose stop postgres >/dev/null

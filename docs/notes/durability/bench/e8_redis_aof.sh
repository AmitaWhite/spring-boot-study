#!/usr/bin/env bash
# E8 · Redis AOF — appendfsync {always, everysec, no} × redis-benchmark 클라이언트 {1, 16} 의 SET 처리량
# Redis 7 은 리눅스에서 AOF 를 fdatasync 로 내린다(macOS 라면 F_FULLFSYNC). always 는 이벤트 루프 1회마다
# write+fdatasync 1회라서, 동시 클라이언트가 많으면 fsync 한 번에 여러 SET 이 실린다(사실상 그룹 커밋).
# /sys/block/vdb/stat flush 카운터 차이로 "SET 당 FLUSH 수"를 같이 본다.
#
#   ./bench/e8_redis_aof.sh [요청 수=20000] [반복=3]
source "$(dirname "$0")/_lib.sh"
REQS=${1:-20000}
REPS=${2:-3}
cd "$NOTE"
docker compose up -d redis >/dev/null
until docker exec dur-redis redis-cli ping >/dev/null 2>&1; do sleep 1; done

one_run() {  # one_run <appendfsync> <clients>
  docker exec dur-redis redis-cli config set appendfsync "$1" >/dev/null
  docker exec dur-redis redis-cli config get appendfsync | tr '\n' ' '; echo
  local a b
  a=$(docker exec dur-redis cat /sys/block/vdb/stat)
  docker exec dur-redis redis-benchmark -t set -c "$2" -n "$REQS" -r 100000 -d 64 -q 2>&1 | tr '\r' '\n' | grep -v '^$' | tail -1
  b=$(docker exec dur-redis cat /sys/block/vdb/stat)
  awk -v a="$a" -v b="$b" -v n="$REQS" 'BEGIN{split(a,A," ");split(b,B," ");f=B[16]-A[16];
    printf "vdb flush=%d  SET 당 flush=%.3f  flush 평균 %.2f ms\n", f, f/n, (f>0?(B[17]-A[17])/f:0)}'
  docker exec dur-redis redis-cli info persistence | grep -E 'aof_enabled|aof_last_write_status|aof_delayed_fsync' | tr -d '\r'
}

for r in $(seq "$REPS"); do
  for mode in always everysec no; do
    for c in 1 16; do
      record "e8_${mode}_c${c}_r$r" one_run "$mode" "$c"
    done
  done
done
docker exec dur-redis redis-cli config set appendfsync always >/dev/null
docker compose stop redis >/dev/null

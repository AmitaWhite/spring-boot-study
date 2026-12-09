#!/usr/bin/env bash
# E4 · pg_test_fsync — PostgreSQL 이 WAL 에 쓸 수 있는 sync 방식별 초당 횟수, 경로 3종
#   named volume(/vol, btrfs on vdb) / bind mount(/bind, virtiofs) / tmpfs
# 실행 전후로 /sys/block/vdb/stat 의 flush 카운터도 남긴다.
# "8kB 1회 쓰기 후 fdatasync" 평균의 절반이 E5 commit_delay 의 후보값 (PG 문서 권고).
#
#   ./bench/e4_pg_test_fsync.sh [테스트당 초=3] [반복=3]
source "$(dirname "$0")/_lib.sh"
SECS=${1:-3}
REPS=${2:-3}
cd "$NOTE"
export BIND_DIR="${BIND_DIR:-/tmp/durability-bind}"
mkdir -p "$BIND_DIR"

for path in vol bind tmpfs; do
  for r in $(seq "$REPS"); do
    record "e4_${path}_r$r" docker run --rm --name dur-ptf \
      -v durability_benchvol:/vol -v "$BIND_DIR":/bind --tmpfs /tmpfs:size=256m \
      postgres:16-alpine sh -c "
        before=\$(cat /sys/block/vdb/stat)
        pg_test_fsync -f /$path/ptf.out -s $SECS
        after=\$(cat /sys/block/vdb/stat)
        echo \"vdb stat before: \$before\"
        echo \"vdb stat after : \$after\"
        rm -f /$path/ptf.out"
  done
done

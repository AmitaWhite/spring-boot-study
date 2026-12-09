#!/usr/bin/env bash
# E2 · 같은 마이크로벤치를 OrbStack 컨테이너 안에서, 경로 3종으로
#   /vol   named volume   → VM 가상 디스크 /dev/vdb1 (btrfs)  → virtio-blk FLUSH → 호스트
#   /bind  호스트 디렉터리 → virtiofs                          → FUSE FSYNC → 호스트
#   /tmpfs RAM             → 백킹 디바이스 없음 (fsync 는 사실상 no-op)
# 방식: none / fsync / fdatasync / O_DSYNC / O_SYNC / O_DIRECT / O_DIRECT+fsync
# 방식마다 /sys/block/vdb/stat 의 flush 카운터 차이 → "sync 1회당 디바이스 FLUSH 수"
# (bind·tmpfs 는 vdb 를 안 지나므로 0 이 나와야 한다)
#
#   ./bench/e2_container_paths.sh [N=1000] [반복=3]
#   BIND_DIR=/호스트/경로  bind mount 할 호스트 디렉터리 (기본 /tmp/durability-bind)
source "$(dirname "$0")/_lib.sh"
N=${1:-1000}
REPS=${2:-3}
cd "$NOTE"
export BIND_DIR="${BIND_DIR:-/tmp/durability-bind}"
mkdir -p "$BIND_DIR"

run_bench() { docker compose run --rm -T --name dur-bench bench python3 /bench/fsync_bench.py "$@"; }

# 블록 디바이스 구성부터 기록
record e2_layout docker compose run --rm -T --name dur-bench bench sh -c '
  uname -r
  grep -E " /vol | /bind | /tmpfs " /proc/mounts
  for d in vda vdb vdc; do echo "$d write_cache=$(cat /sys/block/$d/queue/write_cache) fua=$(cat /sys/block/$d/queue/fua) rotational=$(cat /sys/block/$d/queue/rotational)"; done'

for path in vol bind tmpfs; do
  for mode in overwrite append; do
    for r in $(seq "$REPS"); do
      record "e2_${path}_${mode}_r$r" run_bench "/$path/fb" "$mode" "$N" 2>/dev/null
    done
  done
done

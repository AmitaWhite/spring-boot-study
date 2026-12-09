#!/usr/bin/env bash
# E1 · 호스트 macOS 마이크로벤치
# 4KiB 쓰기 1회 + 내구화 호출 1회의 지연(p50/p90/p99/max)과 초당 횟수를 방식별로 잰다.
#   C   : none / fsync / fdatasync / F_FULLFSYNC / F_BARRIERFSYNC / O_DSYNC / O_SYNC / F_NOCACHE
#   Java: none / FileDescriptor.sync / FileChannel.force(false|true) / RandomAccessFile rwd|rws
# 질문: Java 의 sync() 와 force() 는 macOS 에서 같은 일을 하나? (JDK 소스: fsync vs F_FULLFSYNC)
#
#   ./bench/e1_host.sh [N=1000] [반복=3]
#   env OUT=build/durability-out ./bench/e1_host.sh   원문 출력을 파일로도 남긴다
source "$(dirname "$0")/_lib.sh"
N=${1:-1000}
REPS=${2:-3}
WORK=${WORK:-$(mktemp -d)}
mkdir -p "$WORK"
clang -O2 -Wall -o "$WORK/fsync_bench" "$HERE/fsync_bench.c"

for mode in overwrite append; do
  for r in $(seq "$REPS"); do
    record "e1_c_${mode}_r$r" "$WORK/fsync_bench" "$WORK" "$mode" "$N"
  done
done

cd "$REPO"
./gradlew -q classes   # 컴파일을 측정 밖으로
for mode in overwrite append; do
  for r in $(seq "$REPS"); do
    record "e1_java_${mode}_r$r" ./gradlew -q runMain -Pmain=com.example.demo.notes.durability.FsyncBench \
      -Pargs="$WORK $mode $N"
  done
done
rm -f "$WORK"/fsync_bench "$WORK"/*.dat
rmdir "$WORK" 2>/dev/null || true   # 비었으면 임시 디렉터리도 지운다

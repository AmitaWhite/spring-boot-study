#!/usr/bin/env bash
# E7 · 안전한 파일 교체 4패턴의 비용 — 덮어쓰기 / write+rename / write+fsync+rename / +디렉터리 fsync
# 크래시는 못 내므로 "올바름의 가격"(지연)과 컨테이너에서의 디바이스 FLUSH 수만 본다.
#   호스트 macOS: --sync fsync (파이썬 os.fsync) 와 --sync fullfsync (F_FULLFSYNC) 두 번
#   컨테이너   : named volume(/vol, btrfs) 와 bind mount(/bind, virtiofs), flush 카운터 포함
#
#   ./bench/e7_replace.sh [N=200] [반복=3]
source "$(dirname "$0")/_lib.sh"
N=${1:-200}
REPS=${2:-3}
WORK=${WORK:-$(mktemp -d)}
cd "$NOTE"
export BIND_DIR="${BIND_DIR:-/tmp/durability-bind}"
mkdir -p "$BIND_DIR" "$WORK"

for r in $(seq "$REPS"); do
  record "e7_host_fsync_r$r"     python3 "$HERE/replace_bench.py" "$WORK/rep" "$N" --sync fsync
  record "e7_host_fullfsync_r$r" python3 "$HERE/replace_bench.py" "$WORK/rep" "$N" --sync fullfsync
  for path in vol bind; do
    record "e7_${path}_r$r" docker compose run --rm -T --name dur-bench bench \
      python3 /bench/replace_bench.py "/$path/rep" "$N"
  done
done
rm -rf "$WORK/rep"
rmdir "$WORK" 2>/dev/null || true   # 비었으면 임시 디렉터리도 지운다

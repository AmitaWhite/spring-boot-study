#!/usr/bin/env bash
# 버전 하나를 여러 번 돌려 시간 · CPU · 최대 메모리를 잰다.
#   docs/notes/one-billion-rows/bench.sh V5Swar build/obrc/m100m.txt 3
#   JAVA_OPTS="-XX:+UseSerialGC" bench.sh V2Parallel ...       (JVM 옵션)
#   JAVA=~/.sdkman/candidates/java/21.0.2-graal/bin/java bench.sh ...
#                                                              (Graal JIT)
#   NATIVE=build/obrc/v6-native bench.sh native ...   (네이티브 이미지)
# 출력이 기준 답(V0 결과, build/obrc/<파일>.expected)과 같은지도 확인한다.
set -euo pipefail
cd "$(dirname "$0")/../../.."                     # 프로젝트 루트
ver=$1; file=$2; runs=${3:-3}
JAVA=${JAVA:-$HOME/.sdkman/candidates/java/21.0.10-amzn/bin/java}
CP=build/classes/java/main
expected="${file%.txt}.expected"
# shellcheck disable=SC2206  # JAVA_OPTS 는 일부러 단어로 쪼갠다
cmd=("$JAVA" ${JAVA_OPTS:-} -cp "$CP" "com.example.demo.notes.obrc.$ver"
     "$file")
[ "$ver" = native ] && cmd=("${NATIVE:-build/obrc/v5-native}" "$file")

for i in $(seq 1 "$runs"); do
  out=$(mktemp); err=$(mktemp)
  /usr/bin/time -l "${cmd[@]}" > "$out" 2> "$err"
  real=$(awk '/ real /{print $1}' "$err")
  user=$(awk '/ real /{print $3}' "$err")
  sys=$(awk '/ real /{print $5}' "$err")
  rss=$(awk '/maximum resident set size/{printf "%d", $1/1024/1024}' "$err")
  if [ -f "$expected" ]; then
    cmp -s "$out" "$expected" && ok=OK || ok=DIFF
  else
    ok="(기준 없음)"
  fi
  printf '%-14s #%d  real %5ss  user %6ss  sys %5ss  rss %5sMB  %s\n' \
    "$ver" "$i" "$real" "$user" "$sys" "$rss" "$ok"
  rm -f "$out" "$err"
done

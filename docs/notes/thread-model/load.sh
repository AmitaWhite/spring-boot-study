#!/usr/bin/env bash
# 동시 요청을 한꺼번에 쏘고, "몇 초에 끝났는지"를 막대로 그린다 — 스레드가 모자라면 막대가 계단(파도)이 된다.
#
#   ./load.sh URL [동시요청수=10] [curl 추가옵션...]
#   ./load.sh 'localhost:8081/threads/slow?ms=2000' 6
#   ./load.sh 'localhost:8081/threads/slow?ms=2000' 10 --connect-timeout 3 -m 15
#
# 출력 열: 걸린 시간(가장 가까운 초) / 응답 수 / 막대 (█ 성공, x 실패).  실패는 curl 오류 메시지별로 따로 센다.
set -euo pipefail

URL=${1:?URL 이 필요합니다}
N=${2:-10}
shift $(( $# >= 2 ? 2 : 1 ))

out=$(mktemp)
trap 'rm -f "$out"' EXIT

begin=$(perl -MTime::HiRes=time -e 'printf "%.3f", time')
# -P N: N개를 동시에. 각 줄 = 상태코드 · curl 종료코드 · 걸린 시간 · 오류 메시지
seq "$N" | xargs -P "$N" -I{} curl -s -o /dev/null "$@" \
  -w '%{http_code}\t%{exitcode}\t%{time_total}\t%{errormsg}\n' "$URL" >>"$out" || true
end=$(perl -MTime::HiRes=time -e 'printf "%.3f", time')

awk -F'\t' -v n="$N" -v wall="$(echo "$end - $begin" | bc)" '
  { t = int($3 + 0.5); if (t > max) max = t   # 가장 가까운 초로 반올림 — xargs 가 curl 을 순서대로 띄워 출발이 조금씩 어긋나므로
    if ($1 == "200") { ok[t]++; okc++ } else { fail[t]++; m = ($4 == "" ? "HTTP " $1 : $4); gsub(/[0-9]+ ms/, "N ms", m); err[m]++ } }
  END {
    printf "요청 %d개 동시 발사 → 성공 %d, 실패 %d, 전체 %.1fs\n", n, okc, n - okc, wall
    for (s = 0; s <= max; s++) {
      if (!(s in ok) && !(s in fail)) continue
      bar = ""; for (i = 0; i < ok[s]; i++) bar = bar "█"
      for (i = 0; i < fail[s]; i++) bar = bar "x"
      printf "  ≈%3ds %4d  %s\n", s, ok[s] + fail[s], bar
    }
    for (e in err) printf "  실패 원인: %s (%d건)\n", e, err[e]
  }' "$out"

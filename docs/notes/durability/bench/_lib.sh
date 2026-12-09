#!/usr/bin/env bash
# 공용 함수. 각 실험 스크립트가 source 한다.
#   OUT  : 원문 출력을 남길 디렉터리 (없으면 화면에만)
#   WORK : 호스트 쪽 테스트 파일 디렉터리 (기본: 임시 디렉터리, 끝나면 지운다)
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NOTE="$(cd "$HERE/.." && pwd)"
REPO="$(cd "$NOTE/../../.." && pwd)"
OUT="${OUT:-}"
# 상대 경로로 줘도 되게 절대 경로로 바꾼다 (스크립트들이 중간에 cd 한다)
if [ -n "$OUT" ]; then mkdir -p "$OUT"; OUT="$(cd "$OUT" && pwd)"; fi

# 출력에서 사용자 홈 경로를 가린다
mask() { sed -e "s#${HOME}#<me>#g" -e "s#/Users/[^/ ]*#/Users/<me>#g"; }

# record <이름> <명령...> : 명령 줄을 맨 위에 적고 결과를 화면과 $OUT/<이름>.txt 에 남긴다
record() {
  local name=$1; shift
  {
    echo "\$ $*"
    echo "# $(date '+%F %T')"
    "$@" 2>&1
  } | mask | if [ -n "$OUT" ]; then tee "$OUT/$name.txt"; else cat; fi
}


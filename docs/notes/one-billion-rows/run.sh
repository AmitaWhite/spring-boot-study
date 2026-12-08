#!/usr/bin/env bash
# 클래스 하나를 JDK 21 로 바로 실행한다.
# Gradle 을 거치지 않아 시간 측정에 Gradle 데몬 시간이 섞이지 않는다.
#   run.sh V5Swar build/obrc/m1m.txt [스레드 수]
#   run.sh CreateMeasurements 1000000 build/obrc/m1m.txt
#   JAVA_OPTS="-Xlog:gc" run.sh V2Parallel ...
# 경로는 프로젝트 루트 기준이다.
set -euo pipefail
cd "$(dirname "$0")/../../.."                     # 프로젝트 루트
JAVA=${JAVA:-$HOME/.sdkman/candidates/java/21.0.10-amzn/bin/java}
cls=$1; shift
# shellcheck disable=SC2086  # JAVA_OPTS 는 일부러 단어로 쪼갠다
exec "$JAVA" ${JAVA_OPTS:-} -cp build/classes/java/main \
  "com.example.demo.notes.obrc.$cls" "$@"

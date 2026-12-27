#!/usr/bin/env bash
# 5-3 — 외부 호출 노트의 KeepAliveLab 을 TLS 디버그 로그와 함께 다시 돌려, 줄마다 재개 횟수를 센다.
# 레포 루트에서: bash docs/notes/tls/lab/keepalive-debug.sh  (맥, JDK 21. 약 2분, 로그는 지운다)
# 원래 코드는 고치지 않는다. compileJava 로 만든 클래스를 그대로 쓴다.
set -euo pipefail
cd "$(dirname "$0")/../../../.."
JAVA=${JAVA:-$HOME/.sdkman/candidates/java/21.0.10-amzn/bin/java}
env JAVA_HOME="$HOME/.sdkman/candidates/java/17.0.18-amzn" ./gradlew -q --offline compileJava
G=$HOME/.gradle/caches/modules-2/files-2.1
jar() { find "$G/$1" -name "$2-$3.jar" | head -1; }
CP=build/classes/java/main
CP=$CP:$(jar org.slf4j/slf4j-api slf4j-api 2.0.18)
CP=$CP:$(jar ch.qos.logback/logback-classic logback-classic 1.5.34)
CP=$CP:$(jar ch.qos.logback/logback-core logback-core 1.5.34)
LOG=$(mktemp)
"$JAVA" -Djavax.net.debug=ssl:handshake -cp "$CP" \
  com.example.demo.notes.resilience.NetLab --scenario=keepalive >"$LOG" 2>&1
# 클라이언트 쪽 줄만: "Resuming session"(ServerHello 를 받은 뒤) · "No session to resume" · "has no PSK"
awk '/PreSharedKeyExtension.java:[0-9]+\|Resuming session/ && /\|main\|/ {r++}
     /No session to resume|Existing session has no PSK/ {f++}
     /^(HTTP|TLS:)/ {print $0 "   [재개 " r+0 ", 재개 아님 " f+0 "]"; r=0; f=0}' "$LOG"
rm -f "$LOG"

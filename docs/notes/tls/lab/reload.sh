#!/usr/bin/env bash
# 8절 — 실행 중인 JVM 의 신뢰 저장소 파일 바꾸기. tls-lab-client 안에서: bash reload.sh
set -u
cd /lab
rm -f /tmp/swapped /tmp/ts.p12 /tmp/other.p12
cp out/trust.p12 /tmp/ts.p12                       # 실습 루트만
keytool -importcert -noprompt -alias other -file out/other.pem \
  -keystore /tmp/other.p12 -storetype PKCS12 -storepass changeit >/dev/null
java -Djavax.net.ssl.trustStore=/tmp/ts.p12 -Djavax.net.ssl.trustStorePassword=changeit \
  Reload.java &
pid=$!
sleep 6                                            # 첫 GET 이 끝날 때까지
cp /tmp/other.p12 /tmp/ts.p12                      # 같은 경로에 Other 루트만 든 파일
touch /tmp/swapped
wait $pid

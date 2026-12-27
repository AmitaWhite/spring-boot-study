#!/usr/bin/env bash
# 3절 거절 장면을 curl · openssl · 자바(실습 루트를 넣은 trust.p12) 로 한 번씩 찍는다.
# tls-lab-client 안에서 돈다: docker exec tls-lab-client bash scenes.sh [장면]
set -u
cd /lab
IP=$(getent hosts api.lab.test | awk '{print $1}')
JAVA=(java -Djavax.net.ssl.trustStore=out/trust.p12
      -Djavax.net.ssl.trustStorePassword=changeit Fetch.java)
declare -A URL=(
  [ok]="https://api.lab.test:4430/"
  [leaf-only]="https://api.lab.test:4431/"
  [wrong-name]="https://wrong.lab.test:4430/"
  [ip]="https://$IP:4430/"
  [cn-only]="https://api.lab.test:4435/"
  [expired]="https://api.lab.test:4432/"
  [future]="https://api.lab.test:4433/"
  [self-signed]="https://api.lab.test:4434/"
  [other-ca]="https://api.lab.test:4436/"
)
ORDER=(ok leaf-only wrong-name ip cn-only expired future self-signed other-ca)
[ $# -gt 0 ] && ORDER=("$@")
for s in "${ORDER[@]}"; do
  u=${URL[$s]}
  hp=${u#https://}; hp=${hp%/}; host=${hp%:*}
  echo "### $s  $u"
  echo "[curl]";    curl -sS "$u" 2>&1 | head -3
  echo "[openssl]"
  openssl s_client -connect "$hp" -servername "$host" -verify_hostname "$host" \
    -verify_return_error </dev/null 2>&1 \
    | grep -E '^(verify error|Verify return code|.*:error:)' | head -3
  echo "[java]";    "${JAVA[@]}" "$u"
done

#!/usr/bin/env bash
# 8절 — JDK가 막는 것: TLS 1.1만 받는 서버, 키가 너무 짧은(RSA 768, 기준은 1024 미만 금지) 서버 인증서.
# tls-lab-client 안에서: bash jdk-limits.sh   (openssl s_server 를 잠깐 띄웠다 내린다)
set -u
cd /lab
JT="-Djavax.net.ssl.trustStore=out/trust.p12 -Djavax.net.ssl.trustStorePassword=changeit"
W=/tmp/weak && rm -rf $W && mkdir $W
# RSA 768 비트 리프(실습 중간 CA가 서명). OpenSSL 기본 보안 수준은 이 키를 거부해 @SECLEVEL=0 으로 낮춘다
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:768 -out $W/weak.key 2>/dev/null
openssl req -new -key $W/weak.key -subj /CN=localhost -out $W/weak.csr
printf 'subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\n' > $W/ext
openssl x509 -req -in $W/weak.csr -CA out/int.pem -CAkey out/int.key -CAcreateserial \
  -extfile $W/ext -days 30 -out $W/weak.pem 2>/dev/null
run() { # 이름 "자바 옵션" s_server인자…
  local name=$1 jopt=$2; shift 2
  openssl s_server -accept 4443 -www "$@" >/dev/null 2>&1 &
  local pid=$!; sleep 1
  echo "### $name"
  java $JT $jopt Fetch.java https://localhost:4443/
  kill $pid; wait $pid 2>/dev/null
}
run "TLS 1.1만 받는 서버" "" -tls1_1 -cert out/api.pem -cert_chain out/int.pem -key out/api.key \
  -cipher 'DEFAULT:@SECLEVEL=0'
run "RSA 768 비트 키" "" -cert $W/weak.pem -cert_chain out/int.pem -key $W/weak.key \
  -cipher 'DEFAULT:@SECLEVEL=0'
run "TLS 1.1만 받는 서버 + 자바도 1.1만 켬" "-Djdk.tls.client.protocols=TLSv1.1" \
  -tls1_1 -cert out/api.pem -cert_chain out/int.pem -key out/api.key \
  -cipher 'DEFAULT:@SECLEVEL=0'

#!/usr/bin/env bash
# 실습 CA(루트 → 중간 → 서버)와 변형 인증서를 out/ 에 새로 만든다.
# up.sh 가 eclipse-temurin:21-jdk 컨테이너 안에서 부른다(openssl 3.5 · GNU date).
# 키는 전부 EC P-256. 비밀번호는 실습용 changeit.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out && mkdir out && cd out

ts() { date -u -d "$1" +%Y%m%d%H%M%SZ; } # openssl 이 받는 시각 형식
key() { openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$1.key" 2>/dev/null; }

# 확장 묶음. 서버 인증서는 SAN · 용도 · AIA(중간 인증서를 받을 주소)를 넣는다.
cat > ext.cnf <<'EOF'
[x_ca]
basicConstraints = critical, CA:TRUE
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid
[x_int]
basicConstraints = critical, CA:TRUE, pathlen:0
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid
[x_api]
basicConstraints = CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = serverAuth
subjectAltName = DNS:api.lab.test
authorityInfoAccess = caIssuers;URI:http://aia.lab.test:9000/int.der
[x_default]
basicConstraints = CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = serverAuth
subjectAltName = DNS:default.lab.test
[x_cnonly]
basicConstraints = CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = serverAuth
[x_backend]
basicConstraints = CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = serverAuth
subjectAltName = DNS:backend.lab.test
[x_client]
basicConstraints = CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = clientAuth
EOF

# 자체 서명 CA: root(실습 루트) · other(아무도 믿지 않는 루트)
selfca() { # 이름 CN
  key "$1"
  openssl req -x509 -new -key "$1.key" -subj "/CN=$2" -days 3650 \
    -extensions x_ca -config <(printf '[req]\ndistinguished_name=dn\n[dn]\n'; cat ext.cnf) -out "$1.pem"
}
# CA로 서명. sign 이름 CN 확장 발급자 [notBefore notAfter]
sign() {
  key "$1"
  openssl req -new -key "$1.key" -subj "/CN=$2" -out "$1.csr"
  local dates=(-days 30)
  if [ $# -ge 6 ]; then dates=(-not_before "$5" -not_after "$6"); fi
  openssl x509 -req -in "$1.csr" -CA "$4.pem" -CAkey "$4.key" -CAcreateserial \
    -extfile ext.cnf -extensions "x_$3" "${dates[@]}" -out "$1.pem" 2>/dev/null
  rm "$1.csr"
}

selfca root "TLS Lab Root CA"
selfca other "Other Lab Root CA"
sign int "TLS Lab Intermediate CA" int root

sign api api.lab.test api int
sign default default.lab.test default int
sign expired api.lab.test api int "$(ts '-60 days')" "$(ts '-1 day')"
sign future api.lab.test api int "$(ts '+10 days')" "$(ts '+40 days')"
sign cnonly api.lab.test cnonly int
sign otherca api.lab.test api other
sign client lab-client client int
# 자체 서명 서버 인증서(발급자 = 자기). 3절의 "자체 서명"과 6절의 뒤쪽 서버가 쓴다
key self
openssl req -x509 -new -key self.key -subj "/CN=api.lab.test" -days 30 \
  -addext "subjectAltName=DNS:api.lab.test" -out self.pem
key backend
openssl req -x509 -new -key backend.key -subj "/CN=backend.lab.test" -days 30 \
  -addext "subjectAltName=DNS:backend.lab.test" -out backend.pem

# 서버가 보낼 묶음: 리프 + 중간 (루트는 넣지 않는다)
for n in api default expired future cnonly; do cat "$n.pem" int.pem > "$n-chain.pem"; done
cp otherca.pem otherca-chain.pem
cat client.pem int.pem > client-chain.pem
# AIA 주소가 내줄 중간 인증서(DER)
openssl x509 -in int.pem -outform DER -out int.der
# 자바용 신뢰 저장소: 실습 루트 하나만
keytool -importcert -noprompt -alias lab-root -file root.pem \
  -keystore trust.p12 -storetype PKCS12 -storepass changeit >/dev/null
# 자바 서버(5절 Resume)용 키 저장소: api 키 + 사슬
openssl pkcs12 -export -inkey api.key -in api-chain.pem -name api \
  -out api.p12 -passout pass:changeit
chmod 644 ./*
echo "만들었다: $(ls | wc -l)개 파일 ($(date -u +%FT%TZ))"

# TLS/HTTPS — 인증서가 거절될 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-27에 이 맥에서 얻은 원본 출력이다. 인증서는 `up.sh`를 띄울 때마다 새로 만든다. 08:10과 08:42에 두 번 새로 만들어 돌렸고, 아래 출력은 08:42 회차다. 3절 장면 표(`scenes.sh`)는 08:42 인증서로 세 번 돌려 오류 글자가 모두 같았다(openssl 오류 줄 앞의 16진수 스레드 값만 다르다). 08:10 회차의 글자도 같았다. 날짜 · 시각 · 일련번호 · 컨테이너 IP는 띄울 때마다 바뀐다. 검토를 반영하며 09:10에 한 번 더 새로 만들어 돌린 출력(3-1 발급자 확인 · 5-2 · 5-3 nodelay · 8절)은 그 회차라고 적었다.

출력 블록에서 80칸을 넘는 줄은 접었다. 줄 끝의 ` \`는 "다음 줄(앞의 공백 넷을 뺀 것)에 이어진다"는 표시이고 원래 출력에는 없다.

## 목차

- [준비](#준비)
- [파일](#파일)
- [1. 먼저 찍어 보기](#1-먼저-찍어-보기)
- [2. 사슬 읽기](#2-사슬-읽기)
- [3. 거절 장면들](#3-거절-장면들)
- [4. 신뢰 저장소](#4-신뢰-저장소)
- [5. 왕복 · 세션 재개](#5-왕복--세션-재개)
- [6. 프록시에서 TLS 종료](#6-프록시에서-tls-종료)
- [7. mTLS](#7-mtls)
- [8. 운영 — 만료 · 교체 · JDK 제약](#8-운영--만료--교체--jdk-제약)
- [출처](#출처)
- [정리](#정리)

## 준비

- Docker(이 맥은 OrbStack). 이미지 넷을 쓴다. 모두 이 맥에 이미 있었고, 이 노트를 위해 받은 것은 없다.

  | 이미지                   | 크기   | 쓰는 곳                                   |
  | ------------------------ | ------ | ----------------------------------------- |
  | `eclipse-temurin:21-jdk` | 477MB  | 인증서 만들기 · 클라이언트(curl · openssl · java) |
  | `nginx:alpine`           | 69.1MB | 서버                                      |
  | `python:3-alpine`        | 47.8MB | 뒤쪽 서버 · AIA 주소                       |

- 버전: MacBook Pro 2018(Intel i5-8259U, RAM 8GB) · macOS 15.8.3 · OrbStack(Docker 29.8.2, Linux 7.2.12). 클라이언트 컨테이너는 Temurin 21.0.13.1 · OpenSSL 3.5.5 · curl 8.18.0, 서버는 nginx 1.31.10, 뒤쪽 서버는 Python 3.14.7이다.
- 컨테이너 · 네트워크 이름은 모두 `tls-lab-`로 시작한다. 맥으로 포트를 열지 않는다(컨테이너끼리만 붙는다). 맥의 8080은 건드리지 않는다.
- 새 의존성 · Gradle 소스 세트는 없다. 자바는 컨테이너 안에서 `java X.java`(단일 파일 실행)로 돌린다. 5-3의 맥 측정만 맥의 JDK 21(Corretto 21.0.10, sdkman)로 같은 파일을 돌렸다.
- 명령은 레포 루트에서 친다. `bash …sh` 형태라 fish · zsh 모두에서 같다.

```bash
bash docs/notes/tls/lab/up.sh            # 인증서 새로 만들기 + 컨테이너 셋
docker exec -it tls-lab-client bash      # 이후 명령은 이 안(bash, /lab)에서
bash docs/notes/tls/lab/down.sh          # 끝나면 (tls-lab-* 만 지운다)
```

`up.sh` 출력:

```text
Certificate was added to keystore
만들었다: 38개 파일 (2026-12-27T08:42:12Z)
nginx: configuration file /etc/nginx/nginx.conf test is successful
tls-lab-client  Up 3 seconds
tls-lab-nginx  Up 3 seconds
tls-lab-backend  Up 3 seconds
```

컨테이너 안에서 쓰는 변수(자바가 실습 루트를 믿게 하는 옵션 · openssl 공통 인자 · HTTP 요청 한 줄):

```bash
JT="-Djavax.net.ssl.trustStore=out/trust.p12"
JT="$JT -Djavax.net.ssl.trustStorePassword=changeit"
S="-connect api.lab.test:443 -servername api.lab.test"   # openssl 공통
R='GET / HTTP/1.1\r\nHost: api.lab.test\r\nConnection: close\r\n\r\n'
```

## 파일

모두 [`lab/`](lab/) 아래에 있다. 만든 인증서는 `lab/out/`(git에 넣지 않는다, `.gitignore`의 `out/`)에 생긴다.

| 파일                  | 하는 일                                                                                   |
| --------------------- | ----------------------------------------------------------------------------------------- |
| `up.sh` · `down.sh`   | 실험장 띄우기 · 지우기                                                                    |
| `make-certs.sh`       | 실습 루트 → 중간 → 서버 인증서와 변형(만료 · 미래 · CN만 · 자체 서명 · 모르는 CA · 클라이언트) |
| `nginx.conf`          | 443(SNI 둘) · 4430 ~ 4436(장면) · 4437(mTLS) · 4438(TLS 종료)                             |
| `backend.py`          | 9000 평문(받은 헤더를 돌려줌, `/int.der`) · 9443 자체 서명 TLS                             |
| `scenes.sh`           | 3절 장면마다 curl · openssl · 자바                                                        |
| `Fetch.java`          | `HttpClient` GET 한 번. `trust-all`을 붙이면 검사를 비운 TrustManager                     |
| `Resume.java`         | 5-3. 같은 JVM의 `HttpsServer`에 새 연결 n번, host 세 가지, 인증서 검사 횟수로 재개를 센다   |
| `NewClient.java`      | 5-3 끝. `HttpClient`를 요청마다 새로 만들 때의 재개                                       |
| `keepalive-debug.sh`  | 5-3. 외부 호출 노트의 `KeepAliveLab`을 디버그 로그와 함께 다시 돌려 재개를 센다(맥)          |
| `jdk-limits.sh`       | 8절. TLS 1.1만 받는 서버 · RSA 768비트 키 서버를 `openssl s_server`로 잠깐 띄워 자바로 붙는다 |
| `Reload.java` · `reload.sh` | 8절. 실행 중인 JVM에서 신뢰 저장소 파일을 바꾼 뒤 새 연결이 무엇을 믿는지 |

인증서 변형(`make-certs.sh`):

| 파일                  | 주체 · 발급자                              | 유효 기간                | 확장                                  |
| --------------------- | ------------------------------------------ | ------------------------ | ------------------------------------- |
| `root.pem`            | `TLS Lab Root CA` (자체 서명)              | 3650일                   | CA:TRUE                               |
| `int.pem`             | `TLS Lab Intermediate CA` ← root           | 30일                     | CA:TRUE, pathlen:0                    |
| `api.pem`             | `api.lab.test` ← int                       | 30일                     | SAN `DNS:api.lab.test`, AIA caIssuers |
| `default.pem`         | `default.lab.test` ← int                   | 30일                     | SAN `DNS:default.lab.test`            |
| `expired.pem`         | `api.lab.test` ← int                       | -60일 ~ -1일             | api와 같음                            |
| `future.pem`          | `api.lab.test` ← int                       | +10일 ~ +40일            | api와 같음                            |
| `cnonly.pem`          | `api.lab.test` ← int                       | 30일                     | **SAN 없음**                          |
| `self.pem`            | `api.lab.test` (자체 서명)                 | 30일                     | SAN `DNS:api.lab.test`                |
| `otherca.pem`         | `api.lab.test` ← `Other Lab Root CA`       | 30일                     | api와 같음                            |
| `client.pem`          | `lab-client` ← int                         | 30일                     | EKU clientAuth                        |
| `backend.pem`         | `backend.lab.test` (자체 서명)             | 30일                     | SAN `DNS:backend.lab.test`            |

날짜는 GNU `date`로 계산해 `openssl x509 -req -not_before … -not_after …`(OpenSSL 3.4부터 있는 옵션)로 넣었다. `faketime`은 쓰지 않았다.

## 1. 먼저 찍어 보기

```bash
curl -sS https://api.lab.test/
java Fetch.java https://api.lab.test/
java $JT Fetch.java https://api.lab.test/
```

```text
api.lab.test ok
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  sun.security.validator.ValidatorException: PKIX path building failed: sun.se \
    curity.provider.certpath.SunCertPathBuilderException: unable to find valid \
     certification path to requested target
  sun.security.provider.certpath.SunCertPathBuilderException: unable to find v \
    alid certification path to requested target
OK 200 TLSv1.3 api.lab.test ok
```

첫 두 줄이 같은 `SSLHandshakeException`인 것은 `HttpClient`가 안쪽 예외를 한 번 더 감싸 던지기 때문이다.

## 2. 사슬 읽기

```bash
openssl s_client $S </dev/null 2>/dev/null \
  | sed -n '/^Certificate chain/,/^---$/p;/^Verify return/p'
```

```text
Certificate chain
 0 s:CN=api.lab.test
   i:CN=TLS Lab Intermediate CA
   a:PKEY: EC, (prime256v1); sigalg: ecdsa-with-SHA256
   v:NotBefore: Dec 27 08:42:12 2026 GMT; NotAfter: Jan 26 08:42:12 2027 GMT
 1 s:CN=TLS Lab Intermediate CA
   i:CN=TLS Lab Root CA
   a:PKEY: EC, (prime256v1); sigalg: ecdsa-with-SHA256
   v:NotBefore: Dec 27 08:42:12 2026 GMT; NotAfter: Jan 26 08:42:12 2027 GMT
---
Verify return code: 0 (ok)
```

```bash
openssl s_client $S </dev/null 2>/dev/null \
  | openssl x509 -noout -subject -issuer -dates \
      -ext subjectAltName,authorityInfoAccess
openssl verify -CAfile out/root.pem out/api.pem
openssl verify -CAfile out/root.pem -untrusted out/int.pem out/api.pem
```

```text
subject=CN=api.lab.test
issuer=CN=TLS Lab Intermediate CA
notBefore=Dec 27 08:42:12 2026 GMT
notAfter=Jan 26 08:42:12 2027 GMT
X509v3 Subject Alternative Name:
    DNS:api.lab.test
Authority Information Access:
    CA Issuers - URI:http://aia.lab.test:9000/int.der
CN=api.lab.test
error 20 at 0 depth lookup: unable to get local issuer certificate
error out/api.pem: verification failed
out/api.pem: OK
```

`s_client`에 `-showcerts`를 붙이면 사슬의 PEM이 모두 찍힌다. `grep -c 'BEGIN CERTIFICATE'`로 세면 443은 2, 4431은 1이다(08:10 회차).

## 3. 거절 장면들

```bash
bash scenes.sh
```

`scenes.sh`는 장면마다 `curl -sS URL` · `openssl s_client -connect … -servername 호스트 -verify_hostname 호스트 -verify_return_error`(오류 줄만 grep) · `java $JT Fetch.java URL`을 부른다. 1회차 원본이다(2 · 3회차와 같다).

```text
### ok  https://api.lab.test:4430/
[curl]
port 4430 ok
[openssl]
Verify return code: 0 (ok)
[java]
OK 200 TLSv1.3 port 4430 ok
### leaf-only  https://api.lab.test:4431/
[curl]
curl: (60) SSL certificate OpenSSL verify result: unable to get local issuer c \
    ertificate (20)
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=20:unable to get local issuer certificate
40D7DA75847F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 20 (unable to get local issuer certificate)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  sun.security.validator.ValidatorException: PKIX path building failed: sun.se \
    curity.provider.certpath.SunCertPathBuilderException: unable to find valid \
     certification path to requested target
  sun.security.provider.certpath.SunCertPathBuilderException: unable to find v \
    alid certification path to requested target
### wrong-name  https://wrong.lab.test:4430/
[curl]
curl: (60) SSL: no alternative certificate subject name matches target hostnam \
    e 'wrong.lab.test'
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=62:hostname mismatch
40D7E197A27F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 62 (hostname mismatch)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative DNS name matching wrong.lab.test found.
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative DNS name matching wrong.lab.test found.
  java.security.cert.CertificateException: No subject alternative DNS name mat \
    ching wrong.lab.test found.
### ip  https://192.168.156.3:4430/
[curl]
curl: (60) SSL: no alternative certificate subject name matches target ipv4 ad \
    dress '192.168.156.3'
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=62:hostname mismatch
408793C7C27F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 62 (hostname mismatch)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative names matching IP address 192.168.156.3 found
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative names matching IP address 192.168.156.3 found
  java.security.cert.CertificateException: No subject alternative names matchi \
    ng IP address 192.168.156.3 found
### cn-only  https://api.lab.test:4435/
[curl]
port 4435 cn-only
[openssl]
Verify return code: 0 (ok)
[java]
OK 200 TLSv1.3 port 4435 cn-only
### expired  https://api.lab.test:4432/
[curl]
curl: (60) SSL certificate OpenSSL verify result: certificate has expired (10)
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=10:certificate has expired
4067E309357F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 10 (certificate has expired)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_expired) PKIX path validat \
    ion failed: java.security.cert.CertPathValidatorException: validity check  \
    failed
  javax.net.ssl.SSLHandshakeException: (certificate_expired) PKIX path validat \
    ion failed: java.security.cert.CertPathValidatorException: validity check  \
    failed
  sun.security.validator.ValidatorException: PKIX path validation failed: java \
    .security.cert.CertPathValidatorException: validity check failed
  java.security.cert.CertPathValidatorException: validity check failed
  java.security.cert.CertificateExpiredException: NotAfter: Sat Dec 26 08:42:1 \
    2 UTC 2026
### future  https://api.lab.test:4433/
[curl]
curl: (60) SSL certificate OpenSSL verify result: certificate is not yet valid \
     (9)
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=9:certificate is not yet valid
40B79BD8537F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 9 (certificate is not yet valid)
[java]
  javax.net.ssl.SSLHandshakeException: (bad_certificate) PKIX path validation  \
    failed: java.security.cert.CertPathValidatorException: validity check failed
  javax.net.ssl.SSLHandshakeException: (bad_certificate) PKIX path validation  \
    failed: java.security.cert.CertPathValidatorException: validity check failed
  sun.security.validator.ValidatorException: PKIX path validation failed: java \
    .security.cert.CertPathValidatorException: validity check failed
  java.security.cert.CertPathValidatorException: validity check failed
  java.security.cert.CertificateNotYetValidException: NotBefore: Wed Jan 06 08 \
    :42:12 UTC 2027
### self-signed  https://api.lab.test:4434/
[curl]
curl: (60) SSL certificate OpenSSL verify result: self-signed certificate (18)
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=18:self-signed certificate
40A741F2797F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 18 (self-signed certificate)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  (자바 넷째 줄까지 leaf-only와 같다)
### other-ca  https://api.lab.test:4436/
[curl]
curl: (60) SSL certificate OpenSSL verify result: unable to get local issuer c \
    ertificate (20)
More details here: https://curl.se/docs/sslcerts.html

[openssl]
verify error:num=20:unable to get local issuer certificate
40772740567F0000:error:0A000086:SSL routines:tls_post_process_server_certifica \
    te:certificate verify failed:../ssl/statem/statem_clnt.c:2124:
Verify return code: 20 (unable to get local issuer certificate)
[java]
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path buildin \
    g failed: sun.security.provider.certpath.SunCertPathBuilderException: unab \
    le to find valid certification path to requested target
  (자바 넷째 줄까지 leaf-only와 같다)
```

### 3-1. 리프만 보낼 때 · AIA

```bash
openssl s_client -connect api.lab.test:4431 -servername api.lab.test \
  </dev/null 2>/dev/null | sed -n '/^Certificate chain/,/^---$/p'
java $JT -Dcom.sun.security.enableAIAcaIssuers=true \
  -Djava.security.debug=certpath \
  Fetch.java https://api.lab.test:4431/ 2>&1 | grep allowedAIALocations
java $JT -Dcom.sun.security.enableAIAcaIssuers=true \
  -Dcom.sun.security.allowedAIALocations=http://aia.lab.test:9000/int.der \
  Fetch.java https://api.lab.test:4431/
```

```text
Certificate chain
 0 s:CN=api.lab.test
   i:CN=TLS Lab Intermediate CA
   a:PKEY: EC, (prime256v1); sigalg: ecdsa-with-SHA256
   v:NotBefore: Dec 27 08:42:12 2026 GMT; NotAfter: Jan 26 08:42:12 2027 GMT
---
certpath: allowedAIALocations: Warning: No valid filters found. Deny-all URI f \
    iltering is active.
certpath: allowedAIALocations: Warning - The caIssuer URI http://aia.lab.test: \
    9000/int.der in the AuthorityInfoAccess extension is denied access. Use th \
    e com.sun.security.allowedAIALocations security/system property to allow a \
    ccess.
certpath: allowedAIALocations: Warning - The caIssuer URI http://aia.lab.test: \
    9000/int.der in the AuthorityInfoAccess extension is denied access. Use th \
    e com.sun.security.allowedAIALocations security/system property to allow a \
    ccess.
OK 200 TLSv1.3 port 4431 leaf-only
```

`enableAIAcaIssuers`만 켠 둘째 명령은 그 뒤에 1절과 같은 `PKIX path building failed`로 끝난다. 셋째 명령 뒤 뒤쪽 서버 로그(`docker logs tls-lab-backend`):

```text
backend: 9000 http, 9443 https
192.168.156.4 GET /int.der
```

`java.security`의 설정값과 주석(컨테이너 JDK 21.0.13):

```bash
grep -n '^com.sun.security.allowedAIALocations' \
  /opt/java/openjdk/conf/security/java.security
# 1661:com.sun.security.allowedAIALocations=
```

**마지막 `i:`가 중간인지 루트인지 이름 말고 가르기**(09:10 회차). 리프의 AIA 주소로 발급자를 받아, 그 인증서의 발급자와 주체를 본다.

```bash
openssl s_client -connect api.lab.test:4431 -servername api.lab.test \
  </dev/null 2>/dev/null | openssl x509 -noout -ext authorityInfoAccess
curl -sS -o /tmp/issuer.der http://aia.lab.test:9000/int.der
openssl x509 -inform der -in /tmp/issuer.der -noout -subject -issuer \
  -ext basicConstraints
openssl x509 -in out/root.pem -noout -subject -issuer -ext basicConstraints
```

```text
Authority Information Access:
    CA Issuers - URI:http://aia.lab.test:9000/int.der
subject=CN=TLS Lab Intermediate CA
issuer=CN=TLS Lab Root CA
X509v3 Basic Constraints: critical
    CA:TRUE, pathlen:0
subject=CN=TLS Lab Root CA
issuer=CN=TLS Lab Root CA
X509v3 Basic Constraints: critical
    CA:TRUE
```

받은 것은 발급자 ≠ 주체이니 중간이다(서버가 보냈어야 했다). 루트는 발급자 = 주체다. `CA:TRUE`는 둘 다라 "CA다"까지만 알려 준다. 이 실습의 `otherca.pem`은 확장을 api와 같이 써서 AIA가 실습 중간을 가리킨다. 받은 것의 주체(`TLS Lab Intermediate CA`)가 리프의 발급자(`Other Lab Root CA`)와 달라 이 방법으로는 가를 수 없다. 실제 인증서는 AIA가 원래 발급자를 가리킨다.

출처 메모: AIA 기본값 · 허용 목록의 소스 위치(concept 3-1에서 옮김). `enableAIAcaIssuers` 기본값은 맥 JDK 21.0.10의 `lib/src.zip` 안 `java.base/sun/security/provider/certpath/Builder.java`에서 확인했다. `USE_AIA = GetBooleanAction.privilegedGetProperty("com.sun.security.enableAIAcaIssuers")`이고, 주석은 "Currently disabled by default for compatibility reasons"다. 맥의 Corretto 21.0.10 소스(`URICertStore.java`)에도 `com.sun.security.allowedAIALocations`가 있다.

### 3-2. SNI · IP로 붙기 · CN만

```bash
openssl s_client -connect api.lab.test:443 -noservername </dev/null \
  2>/dev/null | grep -E '^(subject|issuer)'
openssl s_client $S </dev/null 2>/dev/null | grep -E '^(subject|issuer)'
IP=$(getent hosts api.lab.test | awk '{print $1}')      # 컨테이너 안 bash
curl -sS https://$IP/
curl -sv -k https://$IP/ 2>&1 | grep 'subject:'
curl -sS --resolve api.lab.test:443:$IP https://api.lab.test/
curl -sS https://$IP:4435/
java $JT Fetch.java https://$IP:4435/
```

```text
subject=CN=default.lab.test
issuer=CN=TLS Lab Intermediate CA
subject=CN=api.lab.test
issuer=CN=TLS Lab Intermediate CA
curl: (60) SSL: no alternative certificate subject name matches target ipv4 ad \
    dress '192.168.156.3'
(curl 안내 줄 생략: More details here… · 빈 줄 · curl failed to verify…)
*   subject: CN=default.lab.test
api.lab.test ok
curl: (60) SSL: certificate subject name 'api.lab.test' does not match target  \
    hostname '192.168.156.3'
(curl 안내 줄 생략)
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative names present
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative names present
  java.security.cert.CertificateException: No subject alternative names present
```

IP로 붙은 curl은 SNI를 보내지 않아 기본 블록(`default.lab.test`)의 인증서를 받았다.

## 4. 신뢰 저장소

```bash
ls -l /opt/java/openjdk/lib/security/cacerts
keytool -list -cacerts -storepass changeit | grep -c trustedCertEntry
keytool -list -keystore out/trust.p12 -storepass changeit \
  | grep -c trustedCertEntry
grep -c BEGIN /etc/ssl/certs/ca-certificates.crt     # OS 묶음 (실습 루트 포함)
cp /opt/java/openjdk/lib/security/cacerts /tmp/cacerts-copy
keytool -importcert -noprompt -alias tls-lab-root -file out/root.pem \
  -keystore /tmp/cacerts-copy -storepass changeit
keytool -list -keystore /tmp/cacerts-copy -storepass changeit \
  | grep -c trustedCertEntry
java -Djavax.net.ssl.trustStore=/tmp/cacerts-copy \
  -Djavax.net.ssl.trustStorePassword=changeit Fetch.java https://api.lab.test/
```

```text
-rw-r--r-- 1 root root 152820 Nov 17 22:43 /opt/java/openjdk/lib/security/cace \
    rts
117
1
114
Certificate was added to keystore
118
OK 200 TLSv1.3 api.lab.test ok
```

OS 묶음은 실습 루트를 넣기 전 113개다(새 컨테이너에서 `docker run --rm eclipse-temurin:21-jdk sh -c 'grep -c BEGIN /etc/ssl/certs/ca-certificates.crt'` → `113`).

concept 4-1에서 옮긴 것: Temurin 이미지는 컨테이너를 띄울 때 `USE_SYSTEM_CA_CERTS=1`을 주면 OS 신뢰 저장소를 자바 cacerts에 넣어 준다. 1절의 "OS에는 있는데 자바에는 없는" 어긋남을 이미지 수준에서 맞추는 장치다. 이 `USE_SYSTEM_CA_CERTS`는 이미지 안의 `/__cacert_entrypoint.sh`를 읽어 확인했다(켜 보지는 않았다). 변수가 있으면 OS 신뢰 저장소를 `trust extract --format=java-cacerts`로 뽑아 `keytool -importkeystore`로 JDK cacerts에 넣고, `/certificates/*crt`를 하나씩 `keytool -import`한다.

```bash
grep -n 'USE_SYSTEM_CA_CERTS\|/certificates' /__cacert_entrypoint.sh
```

Spring Boot SSL bundle 관련은 jar · 소스 jar만 확인했다(Boot 3.5.15, Gradle 캐시).

```text
spring-boot-3.5.15-sources.jar  org/springframework/boot/ssl/SslBundle.java    \
         @since 3.1.0
spring-boot-autoconfigure-3.5.15-sources.jar
  org/springframework/boot/autoconfigure/web/client/RestClientSsl.java         \
        @since 3.2.0
  (주석 예: restClientBuilder.apply(ssl.fromBundle("mybundle")).build())
```

4.x 문서는 `RestClientSsl`을 `org.springframework.boot.restclient.autoconfigure` 패키지로 옮겨 적고 있다(문서만 봤다).

`spring.ssl.bundle.*.reload-on-update`가 어디에 반영되는지는 Boot 3.5.15 소스 jar에서 `addBundleUpdateHandler`를 부르는 곳으로 찾았다(8절이 기댄다).

```bash
grep -rl addBundleUpdateHandler 소스jar를_푼_곳
```

```text
org/springframework/boot/ssl/SslBundles.java
org/springframework/boot/ssl/DefaultSslBundleRegistry.java
org/springframework/boot/web/embedded/tomcat/TomcatReactiveWebServerFactory.java
org/springframework/boot/web/embedded/tomcat/TomcatServletWebServerFactory.java
org/springframework/boot/web/embedded/netty/NettyReactiveWebServerFactory.java
org/springframework/boot/actuate/autoconfigure/ssl/SslMeterBinder.java
```

앞의 둘은 인터페이스와 등록소다. 부르는 쪽은 Tomcat · Netty 웹 서버와 지표뿐이다. RestClient · WebClient의 신뢰 저장소, Jetty · Undertow는 목록에 없다.

### 4-2. 모두 믿기

```bash
for u in https://api.lab.test:4434/ https://api.lab.test:4436/ \
         https://api.lab.test:4432/ https://wrong.lab.test:4430/; do
  echo "-- $u"; curl -sSk $u; java Fetch.java $u trust-all
done
java -Djdk.internal.httpclient.disableHostnameVerification \
  Fetch.java https://wrong.lab.test:4430/ trust-all
```

```text
-- https://api.lab.test:4434/
port 4434 self-signed
OK 200 TLSv1.3 port 4434 self-signed
-- https://api.lab.test:4436/
port 4436 other-ca
OK 200 TLSv1.3 port 4436 other-ca
-- https://api.lab.test:4432/
port 4432 expired
OK 200 TLSv1.3 port 4432 expired
-- https://wrong.lab.test:4430/
port 4430 ok
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative DNS name matching wrong.lab.test found.
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) No subject altern \
    ative DNS name matching wrong.lab.test found.
  java.security.cert.CertificateException: No subject alternative DNS name mat \
    ching wrong.lab.test found.
OK 200 TLSv1.3 port 4430 ok
```

이름 확인이 남는 이유는 JDK 소스 `sun/security/ssl/SSLContextImpl.java`의 `AbstractTrustManagerWrapper`다. 그냥 `X509TrustManager`를 받으면 이 클래스로 감싸고, `checkAdditionalTrust`에서 엔진(`SSLEngine`)의 식별 알고리즘(`HttpClient`는 SSLEngine을 쓰고, 값은 HTTPS)이 있으면 `X509TrustManagerImpl.checkIdentity`를 부른다.

## 5. 왕복 · 세션 재개

### 5-1. 메시지 순서

```bash
for v in tls1_2 tls1_3; do
  echo "-- $v"
  printf "$R" | openssl s_client $S -$v -msg -ign_eof 2>/dev/null \
    | grep -E '^(>>>|<<<).*(Handshake|ChangeCipherSpec)'
done
openssl s_client $S </dev/null 2>/dev/null | grep -E 'Negotiated|^New'
```

```text
-- tls1_2
>>> TLS 1.2, Handshake [length 00cf], ClientHello
<<< TLS 1.2, Handshake [length 0045], ServerHello
<<< TLS 1.2, Handshake [length 03bf], Certificate
<<< TLS 1.2, Handshake [length 0073], ServerKeyExchange
<<< TLS 1.2, Handshake [length 0004], ServerHelloDone
>>> TLS 1.2, Handshake [length 0025], ClientKeyExchange
>>> TLS 1.2, ChangeCipherSpec [length 0001]
>>> TLS 1.2, Handshake [length 0010], Finished
<<< TLS 1.2, Handshake [length 00da], NewSessionTicket
<<< TLS 1.2, Handshake [length 0010], Finished
-- tls1_3
>>> TLS 1.3, Handshake [length 05c4], ClientHello
<<< TLS 1.3, Handshake [length 04ba], ServerHello
<<< TLS 1.3, ChangeCipherSpec [length 0001]
<<< TLS 1.3, Handshake [length 000a], EncryptedExtensions
<<< TLS 1.3, Handshake [length 03c4], Certificate
<<< TLS 1.3, Handshake [length 004e], CertificateVerify
<<< TLS 1.3, Handshake [length 0034], Finished
>>> TLS 1.3, ChangeCipherSpec [length 0001]
>>> TLS 1.3, Handshake [length 0034], Finished
<<< TLS 1.3, Handshake [length 0109], NewSessionTicket
<<< TLS 1.3, Handshake [length 0109], NewSessionTicket
Negotiated TLS1.3 group: X25519MLKEM768
New, TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384
```

1.2에서 서버의 두 번째 ChangeCipherSpec은 `-msg`의 이 필터에 나타나지 않았다(`RecordHeader` 줄만 있다). 1.3 ClientHello가 0x5c4(1,476)바이트로 큰 것은 키 공유에 `X25519MLKEM768`(양자 내성 혼합 그룹)을 실었기 때문으로 보인다. 08:10 회차도 같은 순서였다. `[length …]`는 회차마다 1 ~ 2바이트 다를 수 있다(ECDSA 서명 길이가 매번 조금씩 달라서). 순서는 같았다.

### 5-2. openssl로 재개

```bash
for v in tls1_2 tls1_3; do
  echo "-- $v"
  printf "$R" | openssl s_client $S -$v -sess_out /tmp/s.$v -ign_eof \
    2>/dev/null | grep -E '^(New|Reused)'
  printf "$R" | openssl s_client $S -$v -sess_in /tmp/s.$v -msg -ign_eof \
    2>/dev/null \
    | grep -E '^(New|Reused)|^(>>>|<<<).*(Handshake|ChangeCipherSpec)'
done
```

1.2 · 1.3 모두 같은 명령을 세 번 돌려 세 번 모두 `Reused`였다(09:10 회차, 08:42 회차도 같음). 1.3 출력 한 회:

```text
New, TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384
>>> TLS 1.3, Handshake [length 06f3], ClientHello
<<< TLS 1.3, Handshake [length 04c0], ServerHello
<<< TLS 1.3, ChangeCipherSpec [length 0001]
<<< TLS 1.3, Handshake [length 000a], EncryptedExtensions
<<< TLS 1.3, Handshake [length 0034], Finished
>>> TLS 1.3, ChangeCipherSpec [length 0001]
>>> TLS 1.3, Handshake [length 0034], Finished
Reused, TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384
<<< TLS 1.3, Handshake [length 0109], NewSessionTicket
```

1.2:

```text
New, TLSv1.2, Cipher is ECDHE-ECDSA-AES256-GCM-SHA384
>>> TLS 1.2, Handshake [length 01bf], ClientHello
<<< TLS 1.2, Handshake [length 0055], ServerHello
<<< TLS 1.2, Handshake [length 0010], Finished
>>> TLS 1.2, ChangeCipherSpec [length 0001]
>>> TLS 1.2, Handshake [length 0010], Finished
Reused, TLSv1.2, Cipher is ECDHE-ECDSA-AES256-GCM-SHA384
```

**주의할 점 하나.** 첫 연결을 `</dev/null`로 바로 끊으면 1.3 티켓을 받기 전에 닫힐 수 있다. `2>/dev/null`을 빼고 다섯 번 돌렸다(09:10 회차).

```bash
for i in 1 2 3 4 5; do
  rm -f /tmp/t13
  openssl s_client $S -tls1_3 -sess_out /tmp/t13 </dev/null >/dev/null 2>&1
  ls /tmp/t13 2>&1 | head -1
  openssl s_client $S -tls1_3 -sess_in /tmp/t13 </dev/null 2>&1 \
    | grep -E "^(New|Reused)|Can.t open" | head -2
done
```

```text
ls: cannot access '/tmp/t13': No such file or directory
Can't open session file /tmp/t13
/tmp/t13
Reused, TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384
ls: cannot access '/tmp/t13': No such file or directory
Can't open session file /tmp/t13
ls: cannot access '/tmp/t13': No such file or directory
Can't open session file /tmp/t13
/tmp/t13
Reused, TLSv1.3, Cipher is TLS_AES_256_GCM_SHA384
```

다섯 번 중 세 번은 첫 연결이 티켓을 못 받아 세션 파일이 아예 생기지 않았다. 두 번째 연결은 그 파일을 열지 못한다. 매번 같지는 않다. 검토 회차에서는 8번 모두 실패했고, 같은 날 다른 묶음에서는 3번 모두 재개했다. 위처럼 요청을 보내고 `-ign_eof`로 답을 기다리는 형태는 매번 재개했다.

### 5-3. 자바 — Resume.java

```bash
java Resume.java TLSv1.3 2000 1000          # 컨테이너
java Resume.java TLSv1.2 2000 1000
```

맥에서는 레포 루트가 아니라 `docs/notes/tls/lab`에서 맥 JDK로 같은 파일을 돌린다(`out/`을 상대 경로로 읽는다).

```bash
cd docs/notes/tls/lab
~/.sdkman/candidates/java/21.0.10-amzn/bin/java Resume.java TLSv1.3 2000 1000
```

맥 TLS 1.3, 3회:

```text
21.0.10+7-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 4.10ms  p50 4.03ms  p99 5.51ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 2.60ms  p50 2.55ms  p99 3.67ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 2.58ms  p50 2.44ms  p99 4.62ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.10+7-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 4.63ms  p50 4.28ms  p99 8.99ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 2.87ms  p50 2.64ms  p99 5.07ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 2.57ms  p50 2.43ms  p99 4.25ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.10+7-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 4.39ms  p50 4.20ms  p99 6.83ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 2.74ms  p50 2.60ms  p99 4.38ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 2.82ms  p50 2.52ms  p99 4.78ms  인증서 검사 0번 → 재개 20 \
    00/2000
```

08:42 인증서로 한 번 더(4회차): 매번 다른 이름 p50 4.09ms · `null` 2.64ms · `127.0.0.1` 2.53ms. 재개 횟수는 같았다.

맥 TLS 1.2, 3회:

```text
21.0.10+7-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 3.63ms  p50 3.46ms  p99 5.46ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 1.63ms  p50 1.47ms  p99 2.85ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 1.50ms  p50 1.34ms  p99 2.65ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.10+7-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 3.67ms  p50 3.51ms  p99 5.40ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 1.65ms  p50 1.38ms  p99 3.95ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 1.25ms  p50 1.21ms  p99 1.99ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.10+7-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 3.70ms  p50 3.60ms  p99 5.56ms  인증서 검사 2000번 → \
     재개 0/2000
host=null     평균 1.68ms  p50 1.50ms  p99 3.28ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 1.50ms  p50 1.37ms  p99 2.54ms  인증서 검사 0번 → 재개 20 \
    00/2000
```

컨테이너(Temurin 21.0.13.1), TLS 1.3 · 1.2 각 3회:

```text
21.0.13.1+2-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 5.38ms  p50 3.90ms  p99 48.33ms  인증서 검사 2000번  \
    → 재개 0/2000
host=null     평균 3.71ms  p50 2.32ms  p99 45.17ms  인증서 검사 0번 → 재개 20 \
    00/2000
host=127.0.0.1 평균 3.51ms  p50 2.14ms  p99 44.74ms  인증서 검사 0번 → 재개 2 \
    000/2000
21.0.13.1+2-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 5.71ms  p50 3.92ms  p99 47.99ms  인증서 검사 2000번  \
    → 재개 0/2000
host=null     평균 3.80ms  p50 2.34ms  p99 45.35ms  인증서 검사 0번 → 재개 20 \
    00/2000
host=127.0.0.1 평균 3.58ms  p50 2.20ms  p99 45.03ms  인증서 검사 0번 → 재개 2 \
    000/2000
21.0.13.1+2-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 5.45ms  p50 3.89ms  p99 48.32ms  인증서 검사 2000번  \
    → 재개 0/2000
host=null     평균 3.77ms  p50 2.31ms  p99 45.38ms  인증서 검사 0번 → 재개 20 \
    00/2000
host=127.0.0.1 평균 3.44ms  p50 2.22ms  p99 44.66ms  인증서 검사 0번 → 재개 2 \
    000/2000
21.0.13.1+2-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 48.31ms  p50 48.99ms  p99 52.58ms  인증서 검사 2000번 \
     → 재개 0/2000
host=null     평균 0.98ms  p50 0.89ms  p99 2.99ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 0.86ms  p50 0.80ms  p99 1.57ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.13.1+2-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 48.74ms  p50 49.31ms  p99 52.51ms  인증서 검사 2000번 \
     → 재개 0/2000
host=null     평균 0.93ms  p50 0.89ms  p99 1.67ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 0.84ms  p50 0.79ms  p99 1.62ms  인증서 검사 0번 → 재개 20 \
    00/2000
21.0.13.1+2-LTS TLSv1.2 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 49.15ms  p50 49.61ms  p99 53.05ms  인증서 검사 2000번 \
     → 재개 0/2000
host=null     평균 0.96ms  p50 0.89ms  p99 2.32ms  인증서 검사 0번 → 재개 200 \
    0/2000
host=127.0.0.1 평균 0.81ms  p50 0.76ms  p99 1.40ms  인증서 검사 0번 → 재개 20 \
    00/2000
```

컨테이너의 TLS 1.2 전체 핸드셰이크 48 ~ 49ms는 40ms 계단이다. 서버 소켓에 `TCP_NODELAY`를 켜면(`HttpServer`의 `-Dsun.net.httpserver.nodelay=true`) 사라졌다(300번 + 워밍업 300번, 1회).

```text
21.0.13.1+2-LTS TLSv1.2 연결 300번 (워밍업 300)
host=매번 다른 이름 평균 8.02ms  p50 6.82ms  p99 24.29ms  인증서 검사 300번 → \
     재개 0/300
host=null     평균 2.44ms  p50 2.25ms  p99 5.99ms  인증서 검사 0번 → 재개 300 \
    /300
host=127.0.0.1 평균 1.86ms  p50 1.77ms  p99 4.58ms  인증서 검사 0번 → 재개 30 \
    0/300
```

TLS 1.3의 p99 45 ~ 48ms도 같은 계단으로 보인다. 같은 옵션으로 1.3을 돌리고, 옵션 없이 바로 한 번 더 돌렸다(09:10 회차, 300번 + 워밍업 300번, 각 1회).

```bash
java -Dsun.net.httpserver.nodelay=true Resume.java TLSv1.3 300 300
java Resume.java TLSv1.3 300 300
```

```text
21.0.13.1+2-LTS TLSv1.3 연결 300번 (워밍업 300)
host=매번 다른 이름 평균 5.18ms  p50 5.00ms  p99 9.31ms  인증서 검사 300번 → \
     재개 0/300
host=null     평균 3.06ms  p50 2.95ms  p99 5.62ms  인증서 검사 0번 → 재개 300 \
    /300
host=127.0.0.1 평균 2.99ms  p50 2.78ms  p99 5.97ms  인증서 검사 0번 → 재개 30 \
    0/300
21.0.13.1+2-LTS TLSv1.3 연결 300번 (워밍업 300)
host=매번 다른 이름 평균 7.88ms  p50 5.10ms  p99 51.10ms  인증서 검사 300번 → \
     재개 0/300
host=null     평균 5.54ms  p50 3.18ms  p99 45.93ms  인증서 검사 0번 → 재개 30 \
    0/300
host=127.0.0.1 평균 4.65ms  p50 2.69ms  p99 48.59ms  인증서 검사 0번 → 재개 3 \
    00/300
```

p99가 46 ~ 51ms에서 5.6 ~ 9.3ms로 내려갔다. 서버의 작은 쓰기 둘이 Nagle에 묶이고 클라이언트의 지연 ACK(Linux 약 40ms)를 기다린 것으로 보인다. 계단 크기로 본 **추론**이고 패킷은 보지 않았다(뜨는 법은 [패킷 직접 보기 2절](../packets/concept.md#2-tcpdump-한-줄-읽기)).

**재개를 세는 방법이 맞는지.** 같은 파일을 디버그 로그와 함께 10번씩 돌려, 클라이언트 쪽 `PreSharedKeyExtension` 줄을 셌다(컨테이너).

```bash
java -Djavax.net.debug=ssl:handshake Resume.java TLSv1.3 10 0 2>&1 \
  | grep -E 'host=|PreSharedKeyExtension.java:(654|905)' \
  | sed -E 's/.*(PreSharedKeyExtension[^(]*).*/  \1/' | uniq -c
```

```text
     10   PreSharedKeyExtension.java:654|No session to resume.
      1 host=매번 다른 이름 평균 67.70ms  p50 40.32ms  p99 302.27ms  인증서 검 \
    사 10번 → 재개 0/10
      1   PreSharedKeyExtension.java:654|No session to resume.
      9   PreSharedKeyExtension.java:905|Resuming session:
      1 host=null     평균 31.62ms  p50 33.14ms  p99 42.41ms  인증서 검사 1번  \
    → 재개 9/10
     10   PreSharedKeyExtension.java:905|Resuming session:
      1 host=127.0.0.1 평균 26.00ms  p50 26.37ms  p99 29.67ms  인증서 검사 0번 \
     → 재개 10/10
```

로그 줄 수와 인증서 검사 횟수가 셋 다 맞는다. (디버그 로그를 켜면 시간은 수십 배로 늘어 쓸 수 없다. `:905`는 이 JDK의 줄 번호이고 맥 21.0.10에서는 `:903`이다.) 같은 로그의 ClientHello에서:

```text
    "psk_key_exchange_modes (45)": {
      "ke_modes": [psk_dhe_ke]
```

`psk_dhe_ke`는 [RFC 8446 4.2.9](https://www.rfc-editor.org/rfc/rfc8446#section-4.2.9)에서 PSK에 더해 (EC)DHE 키 공유를 매번 하는 모드다. 키 공유 없이 PSK만 쓰는 `psk_ke`는 JDK가 제안하지 않았다(concept 5-4에서 옮김).

`host`가 `null`일 때 재개되는 이유는 맥 JDK 21.0.10 소스 `sun/security/ssl/SSLSocketImpl.java`의 `doneConnect` → `useImplicitHost`다. peerHost가 비어 있으면 소켓의 `InetAddress`로 채운다. 원래 이름(`originalHostName`)이 있으면 그것을 쓰는데, `"127.0.0.1"` 같은 IP 문자열로 만든 주소에는 원래 이름이 없다. 그다음은 역방향 DNS를 믿을지(`jdk.tls.trustNameService`, 기본 false)인데 기본이 꺼져 있어 `getHostAddress()`, 곧 `"127.0.0.1"`이 된다. 세션 캐시는 `SSLSessionContextImpl.get(hostname, port)`로 찾는다.

**원래 `KeepAliveLab`을 다시 세기.** 레포 루트에서(맥, 약 2분):

```bash
bash docs/notes/tls/lab/keepalive-debug.sh
```

`compileJava`로 만든 클래스를 디버그 로그와 함께 돌리고, 측정 줄이 찍힐 때마다 그 앞까지의 클라이언트 쪽 재개 · 재개 아님 줄 수를 붙인다(워밍업 1,000번 + 측정 2,000번). 원래 코드는 고치지 않는다.

```text
TLS: 자체 서명 인증서 (EC P-256), 프로토콜 TLSv1.3   [재개 0, 재개 아님 1]
HTTP  · 요청마다 새 연결            0.29ms    0.57ms    2000   [재개 0, 재개  \
    아님 0]
HTTP  · keep-alive (연결 1개)       0.10ms    0.18ms    1   [재개 0, 재개 아 \
    님 0]
HTTPS · 새 연결, 전체 핸드셰이크    10.4ms    14.9ms    2000   [재개 2999, 재 \
    개 아님 1]
HTTPS · 새 연결, 세션 재개          10.6ms    18.5ms    2000   [재개 3000, 재 \
    개 아님 0]
HTTPS · keep-alive (연결 1개)       0.25ms    0.37ms    1   [재개 2, 재개 아 \
    님 0]
```

`[재개 2999, 재개 아님 1]`은 워밍업 포함 그 줄의 연결 3,000번 중 클라이언트 스레드가 `Resuming session`을 찍은 수와 `No session to resume`을 찍은 수다. 남은 1번은 그 줄의 첫 연결이다. 맨 처음 프로토콜을 찍는 `protocolOf`(`KeepAliveLab.java` 204줄)가 핸드셰이크만 하고 데이터를 읽지 않은 채 닫아, 핸드셰이크 뒤에 오는 1.3 티켓을 못 받은 것으로 보인다. 그래서 첫 연결 때 캐시가 비어 있었다(추론, 개수는 맞는다). 두 번 돌려 재개 횟수가 같았다(첫 회는 같은 셈을 손으로 한 awk, 위는 스크립트로 한 둘째 회). 디버그 로그 때문에 시간(10.4ms 등)은 부모 노트 표와 비교할 수 없다. 재개 횟수만 본다.

### 5-4. HttpClient를 요청마다 새로 만들면

```bash
for m in "" new; do
  echo "-- ${m:-default}"
  java $JT -Djavax.net.debug=ssl:handshake NewClient.java $m 2>&1 \
    | grep -oE '(Resuming session|No session to resume)' | sort | uniq -c
done
```

```text
-- default
      1 No session to resume
      4 Resuming session
-- new
      5 No session to resume
```

## 6. 프록시에서 TLS 종료

```bash
for p in plain plain-xfp reencrypt reencrypt-verify; do
  echo "-- /$p"
  curl -sS -o /tmp/b -w '%{http_code}\n' https://api.lab.test:4438/$p
  head -3 /tmp/b
done
```

```text
-- /plain
200
backend saw: http /plain
  Host: backend.lab.test:9000
  X-Forwarded-Proto: (없음)
-- /plain-xfp
200
backend saw: http /plain-xfp
  Host: backend.lab.test:9000
  X-Forwarded-Proto: https
-- /reencrypt
200
backend saw: https /reencrypt
  Host: backend.lab.test:9443
  X-Forwarded-Proto: (없음)
-- /reencrypt-verify
502
<html>
<head><title>502 Bad Gateway</title></head>
<body>
```

nginx 오류 로그(맥에서 `docker logs tls-lab-nginx 2>&1 | grep 'upstream SSL'`):

```text
2026/12/27 08:43:10 [error] 29#29: *129 upstream SSL certificate verify error: \
     (18:self-signed certificate) while SSL handshaking to upstream, client: 1 \
    92.168.156.4, server: , request: "GET /reencrypt-verify HTTP/1.1", upstrea \
    m: "https://192.168.156.2:9443/reencrypt-verify", host: "api.lab.test:4438"
```

nginx alpine의 `/var/log/nginx/error.log`는 표준 오류로 이어진 링크라 `tail`로 읽으면 끝나지 않는다. `docker logs`로 읽는다.

## 7. mTLS

```bash
U=https://api.lab.test:4437/
curl -sS -o /tmp/b -w '%{http_code} ' $U; grep -o '<title>.*</title>' /tmp/b
java $JT Fetch.java $U | head -1
curl -sS --cert out/otherca.pem --key out/otherca.key \
  -o /tmp/b -w '%{http_code} ' $U; grep -o '<title>.*</title>' /tmp/b
curl -sS --cert out/client-chain.pem --key out/client.key $U
```

```text
400 <title>400 No required SSL certificate was sent</title>
OK 400 TLSv1.3 <html>
400 <title>400 The SSL certificate error</title>
port 4437 mtls ok: CN=lab-client
```

concept 7절에서 옮긴 것: nginx 문서는 이 둘을 내부 코드 496(인증서를 안 냄) · 495(검증 실패)로 구분하고, `error_page`로 바꿀 수 있다고 적었다.

## 8. 운영 — 만료 · 교체 · JDK 제약

**만료 감시.**

```bash
for d in 604800 2592000; do
  openssl x509 -in out/api.pem -noout -checkend $d; echo "exit=$?"
done
openssl s_client $S </dev/null 2>/dev/null \
  | openssl x509 -noout -enddate -checkend 604800; echo "exit=$?"
```

```text
Certificate will not expire
exit=0
Certificate will expire
exit=1
notAfter=Jan 26 08:42:12 2027 GMT
Certificate will not expire
exit=0
```

`s_client | x509`는 첫 인증서(리프)만 읽는다. 서버가 보낸 사슬 전부에 `-checkend`를 걸려면 `-showcerts`로 받아 인증서마다 파일로 나눈다(09:10 회차).

```bash
openssl s_client $S -showcerts </dev/null 2>/dev/null \
  | awk '/BEGIN CERT/{c++; on=1} on{print > ("/tmp/chain-" c ".pem")}
         /END CERT/{on=0}'
for f in /tmp/chain-*.pem; do
  openssl x509 -in $f -noout -subject -enddate -checkend 604800
done
```

```text
subject=CN=api.lab.test
notAfter=Jan 26 09:10:32 2027 GMT
Certificate will not expire
subject=CN=TLS Lab Intermediate CA
notAfter=Jan 26 09:10:32 2027 GMT
Certificate will not expire
```

**실행 중인 JVM에서 신뢰 저장소 파일 바꾸기.** [Reload.java](lab/Reload.java)는 `-Djavax.net.ssl.trustStore=/tmp/ts.p12`(실습 루트만)로 떠서 443에 한 번 붙는다. 그사이 [reload.sh](lab/reload.sh)가 같은 경로의 파일을 `Other Lab Root CA`만 든 것으로 바꾼다. 그 뒤 기본 `SSLContext`와 새로 만든 `SSLContext`(`init(null, null, null)`)로 443(실습 루트가 필요)과 4436(Other 루트가 필요)에 붙는다. 3회 같음(09:10 회차).

```bash
bash reload.sh
```

```text
Certificate was added to keystore
바꾸기 전 · 기본 SSLContext · 443 → OK 200
바꾼 뒤 · 기본 SSLContext · 443 → OK 200
바꾼 뒤 · 기본 SSLContext · 4436 → SunCertPathBuilderException: unable to f \
    ind valid certification path to requested target
바꾼 뒤 · 새 SSLContext · 443 → SunCertPathBuilderException: unable to find \
     valid certification path to requested target
바꾼 뒤 · 새 SSLContext · 4436 → OK 200
```

기본 `SSLContext`는 처음 읽은 파일 내용을 계속 쓴다(새 `HttpClient`여도 같다). 새 `SSLContext`를 만들 때만 파일을 다시 읽었다.

**JDK가 막는 것.** 컨테이너 JDK 21.0.13의 기본값:

```bash
F=/opt/java/openjdk/conf/security/java.security
grep -n -A3 '^jdk.certpath.disabledAlgorithms=\|^jdk.tls.disabledAlgorithms=' \
  $F | tr -s ' ' | sed 's/ \\$//'      # 공백을 줄이고 줄 이음 \ 를 지운다
```

```text
675:jdk.certpath.disabledAlgorithms=MD2, MD5, SHA1 jdkCA & usage TLSServer,
676- RSA keySize < 1024, DSA keySize < 1024, EC keySize < 224,
677- SHA1 usage SignedJAR & denyAfter 2019-01-01
678-
--
807:jdk.tls.disabledAlgorithms=SSLv3, TLSv1, TLSv1.1, DTLSv1.0, RC4, DES,
808- MD5withRSA, DH keySize < 1024, EC keySize < 224, 3DES_EDE_CBC, anon, NULL,
809- ECDH, TLS_RSA_*, rsa_pkcs1_sha1 usage HandshakeSignature,
810- ecdsa_sha1 usage HandshakeSignature, dsa_sha1 usage HandshakeSignature
```

[jdk-limits.sh](lab/jdk-limits.sh)는 `openssl s_server`를 4443에 잠깐 띄우고 자바로 붙는다. TLS 1.1만 받는 서버, 실습 중간 CA가 서명한 RSA 768비트 리프(1024 미만이라 막힘), 그리고 자바에서도 `-Djdk.tls.client.protocols=TLSv1.1`로 1.1만 켠 경우다. OpenSSL 기본 보안 수준이 이런 서버를 띄우지 못하게 해서 `-cipher 'DEFAULT:@SECLEVEL=0'`으로 낮췄다. 3회 같음(09:10 회차).

```bash
bash jdk-limits.sh
```

```text
### TLS 1.1만 받는 서버
  javax.net.ssl.SSLHandshakeException: (protocol_version) Received fatal alert \
    : protocol_version
  javax.net.ssl.SSLHandshakeException: (protocol_version) Received fatal alert \
    : protocol_version
### RSA 768 비트 키
  javax.net.ssl.SSLHandshakeException: (unsupported_certificate) PKIX path val \
    idation failed: java.security.cert.CertPathValidatorException: Algorithm c \
    onstraints check failed on keysize limits: RSA 768 bit key used with certi \
    ficate: CN=localhost
  …(같은 원인 4줄 더)
### TLS 1.1만 받는 서버 + 자바도 1.1만 켬
  javax.net.ssl.SSLHandshakeException: No appropriate protocol (protocol is di \
    sabled or cipher suites are inappropriate)
  javax.net.ssl.SSLHandshakeException: No appropriate protocol (protocol is di \
    sabled or cipher suites are inappropriate)
```

첫 장면의 `Received fatal alert`는 상대가 보낸 경고를 받았다는 뜻이다. 자바가 1.2 · 1.3만 제안하자 1.1만 아는 서버가 `protocol_version`으로 끊었다. 둘째는 사슬은 이었지만(building이 아니라 **validation**) 키 길이 제약에 걸렸다. 처음 이 스크립트는 리프만 보내서 `PKIX path building failed`가 먼저 났다. `-cert_chain out/int.pem`으로 중간을 같이 보내게 고친 뒤의 출력이다.

## 출처

| 무엇                                                         | 어디                                                                                                                           |
| ------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------ |
| TLS 1.3 전체 핸드셰이크 · 재개 · PSK 모드 · 트러스트 앵커 생략 | [RFC 8446](https://www.rfc-editor.org/rfc/rfc8446) 2절 Figure 1 · 2.2 · 4.2.9 · 4.4.2. 2026-12 기준 이 RFC 머리에는 RFC 9846이 대체한다고 적혀 있다(9846은 읽지 않았다) |
| SNI, IP 주소 금지                                            | [RFC 6066 3절](https://www.rfc-editor.org/rfc/rfc6066#section-3)                                                               |
| AIA · 유효 기간                                              | [RFC 5280](https://www.rfc-editor.org/rfc/rfc5280) 4.2.2.1 · 4.1.2.5                                                           |
| CN으로 서비스 식별 금지                                      | [RFC 9525 2절](https://www.rfc-editor.org/rfc/rfc9525#section-2)                                                               |
| nginx `ssl_session_tickets`(on) · `ssl_session_cache`(none) · `ssl_protocols`(TLSv1.2 TLSv1.3) · 495 · 496 | [ngx_http_ssl_module](https://nginx.org/en/docs/http/ngx_http_ssl_module.html)                         |
| nginx `proxy_ssl_verify`(off) · `proxy_ssl_server_name`(off) | [ngx_http_proxy_module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)                                             |
| cacerts 기본 비밀번호 · `-cacerts`                           | [keytool (JDK 21)](https://docs.oracle.com/en/java/javase/21/docs/specs/man/keytool.html)                                      |
| 기본 신뢰 저장소 순서                                        | [JSSE 참조 안내서 (JDK 21)](https://docs.oracle.com/en/java/javase/21/security/java-secure-socket-extension-jsse-reference-guide.html) |
| SSL bundle · `RestClientSsl`                                 | [Spring Boot SSL](https://docs.spring.io/spring-boot/reference/features/ssl.html) · [RestClient](https://docs.spring.io/spring-boot/reference/io/rest-client.html) (4.2.0 문서), 3.5.15 소스 jar의 `@since` |
| JDK 동작                                                     | 맥 Corretto 21.0.10 `lib/src.zip`: `Builder.java`(AIA) · `URICertStore.java` · `SSLSocketImpl.java` · `SSLSessionContextImpl.java` · `ClientHello.java` · `SSLContextImpl.java`. 컨테이너 JDK의 `conf/security/java.security` |
| Temurin CA 장치                                              | 이미지 안 `/__cacert_entrypoint.sh`                                                                                            |
| `reload-on-update`를 받는 곳 | Boot 3.5.15 소스 jar의 `addBundleUpdateHandler` 호출(4절) |
| 알고리즘 · 프로토콜 제약 | 컨테이너 JDK의 `conf/security/java.security` 675 · 807줄 |

## 정리

```bash
bash docs/notes/tls/lab/down.sh
# 남은 tls-lab 컨테이너: 0
```

`lab/out/`의 인증서는 `up.sh`가 다음에 지우고 새로 만든다. 지금 지우려면 `rm -r docs/notes/tls/lab/out`.

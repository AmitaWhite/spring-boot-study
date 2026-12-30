# TLS/HTTPS — 인증서가 거절될 때

> **실무 노트** — 부모는 [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)(연결은 비싸다)이다. 그 절은 TLS를 "왕복이 한 번 더 들고 CPU를 쓴다"로만 다뤘고, 세션 재개가 실제로 일어났는지는 빈칸으로 남겼다. 이 노트는 HTTPS 연결이 **거절되는 장면**을 하나씩 만들어 보고, 그 빈칸을 채운다([5-3 자바에서 재개가 정말 일어났나](#5-3-자바에서-재개가-정말-일어났나--외부-호출-노트의-빈칸)).

외부 API를 부르는데 로그에 `PKIX path building failed`가 찍혔다. 브라우저로 열면 멀쩡하다. 누가 고쳐야 할까? 상대 서버일까, 내 쪽 설정일까?
`curl`로는 붙는데 자바 앱만 거절한다. 그런 서버가 있을까?
`No subject alternative DNS name matching …`, `certificate_expired`는 각각 무엇이 틀렸다는 뜻일까?
급해서 "모든 인증서를 믿는" 코드를 붙였다. 무엇을 잃었을까?
HTTPS 새 연결은 왕복이 몇 번일까? 세션 재개는 정말 일어나고 있을까?

모두 **"서버가 보낸 인증서 사슬"과 "클라이언트가 가진 신뢰 저장소"를 맞대 보는 일**에서 나온다. 이 노트는 실습 CA(루트 → 중간 → 서버)를 직접 만들고, 일부러 틀린 인증서를 단 nginx에 curl · openssl · 자바로 붙어서 오류 글자를 모은다. 5-3 · 5-4의 시간 측정만 nginx 없이, 한 JVM 안에 서버와 클라이언트를 같이 띄우는 [Resume.java](lab/Resume.java)로 한다.

실무와의 거리: [1](#1-먼저-찍어-보기--같은-서버-두-클라이언트) ~ [4절](#4-신뢰-저장소--고치는-법과-위험한-고치기)은 외부 API를 붙이는 첫 주에 만나고, [3절](#3-거절-장면들--오류-글자-한-표)의 오류 글자 표와 [4절](#4-신뢰-저장소--고치는-법과-위험한-고치기)의 "위험한 고치기"는 PR 리뷰에서 바로 쓴다. [5절](#5-핸드셰이크-왕복과-세션-재개)은 연결 재사용의 값을 숫자로 본다. [6](#6-프록시에서-tls를-풀-때) ~ [7절](#7-mtls-맛보기--클라이언트도-인증서를-낼-때)은 nginx 뒤에 앱을 둘 때와 상대가 클라이언트 인증서를 요구할 때, [8절](#8-운영에서-확인할-것)은 인증서를 교체할 때 읽는다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 파일은 [lab/](lab/) (인증서 스크립트 · nginx 설정 · 자바 단일 파일들). 용어가 막히면 [용어집 TLS · 인증서](../basics/glossary.md#tls--인증서)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) **(가장 중요)** — 새 연결 · keep-alive · TLS의 비용. 이 노트의 [5절 핸드셰이크 왕복과 세션 재개](#5-핸드셰이크-왕복과-세션-재개)가 그 표의 "세션 재개" 줄을 확인한다
> - [기초 04 4-2 3-way handshake](../basics/04-network.md#4-2-연결-맺기--3-way-handshake) — TCP 왕복. TLS 왕복은 그 위에 더해진다
> - [기초 11 4-2 HTTPS가 지켜 주는 것](../basics/11-security.md#4-2-https가-지켜-주는-것--못-지켜-주는-것) — "접속한 서버가 진짜 그 도메인인지"가 이 노트의 주제다
> - [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유) ③ SSL 종료 · [리버스 프록시 5절](../reverse-proxy/concept.md#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나) — [6절 프록시에서 TLS를 풀 때](#6-프록시에서-tls를-풀-때)에서 다시 설명하지 않는다

환경: 맥(OrbStack) 위 컨테이너 셋(클라이언트 Temurin 21 · nginx · Python, 버전은 runbook 준비). 5절의 자바 시간은 맥(Corretto 21.0.10)과 컨테이너에서 쟀다. 2026-12-27에 쟀고, 오류 글자는 세 번 같았으며 시간은 세 번의 범위다. 외부 사이트에는 붙지 않는다. 그날 그 사이트 설정에 따라 결과가 바뀌기 때문이다.

## 목차

1. [먼저 찍어 보기 — 같은 서버, 두 클라이언트](#1-먼저-찍어-보기--같은-서버-두-클라이언트)
2. [인증서 사슬 읽기 — 서버가 보내는 것, 클라이언트가 가진 것](#2-인증서-사슬-읽기--서버가-보내는-것-클라이언트가-가진-것)
3. [거절 장면들 — 오류 글자 한 표](#3-거절-장면들--오류-글자-한-표)
4. [신뢰 저장소 — 고치는 법과 위험한 고치기](#4-신뢰-저장소--고치는-법과-위험한-고치기)
5. [핸드셰이크 왕복과 세션 재개](#5-핸드셰이크-왕복과-세션-재개)
6. [프록시에서 TLS를 풀 때](#6-프록시에서-tls를-풀-때)
7. [mTLS 맛보기 — 클라이언트도 인증서를 낼 때](#7-mtls-맛보기--클라이언트도-인증서를-낼-때)
8. [운영에서 확인할 것](#8-운영에서-확인할-것)
9. [다 했다면](#9-다-했다면)

---

## 1. 먼저 찍어 보기 — 같은 서버, 두 클라이언트

실험장은 컨테이너 넷이다. 맥으로 포트를 열지 않는다.

```text
tls-lab-net (컨테이너끼리만 쓰는 네트워크)
├─ tls-lab-client   curl · openssl · java 를 치는 곳
├─ tls-lab-nginx    api.lab.test · default.lab.test · wrong.lab.test
│                   443(SNI 둘) · 4430 ~ 4436(장면마다 인증서 하나)
│                   4437(mTLS) · 4438(TLS 종료 → 뒤쪽 서버)
└─ tls-lab-backend  backend.lab.test · aia.lab.test  9000 · 9443
```

`up.sh`는 띄울 때마다 [make-certs.sh](lab/make-certs.sh)로 인증서를 **새로** 만든다. 실습 루트 CA(`TLS Lab Root CA`) → 중간 CA → 서버 인증서의 3단이다.

```bash
# lab/up.sh (안에서 lab/make-certs.sh로 인증서부터 만든다)
bash docs/notes/tls/lab/up.sh
docker exec -it tls-lab-client bash     # 이후 명령은 이 안에서 친다
```

컨테이너 안의 작업 디렉터리는 `/lab`이다. 레포의 `docs/notes/tls/lab/`이 그대로 보이는 곳이라 `Fetch.java` 같은 파일과 만든 인증서 `out/`이 여기 있다.

**출력 읽는 법** — curl은 응답 본문을 그대로 찍는다. nginx의 `api.lab.test` 서버 블록은 `api.lab.test ok`를 돌려준다([nginx.conf](lab/nginx.conf)). [Fetch.java](lab/Fetch.java)는 `HttpClient`로 GET 한 번을 하고, 성공이면 `OK 상태 프로토콜 본문` 한 줄, 실패면 예외와 원인(cause)을 바깥 예외부터 한 줄씩, 두 칸 들여 찍는다.

**예측.** 아래 둘은 같은 서버(`https://api.lab.test/`)에 붙는다. 인증서는 실습 CA가 정상으로 서명했다. 결과는?

```bash
# 둘째 줄: lab/Fetch.java · main()
curl -sS https://api.lab.test/
java Fetch.java https://api.lab.test/
```

1. 둘 다 붙는다. 인증서가 멀쩡하니까
2. 둘 다 거절한다. 실습 CA는 공인 CA가 아니니까
3. curl만 붙는다
4. 자바만 붙는다

<details>
<summary>결과 (인증서를 새로 만든 두 회차에서 같음)</summary>

```text
api.lab.test ok
  javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path
  building failed: sun.security.provider.certpath.SunCertPathBuilderExcep
  tion: unable to find valid certification path to requested target
  …(원인 사슬 3줄 더, runbook 1 먼저 찍어 보기)
```

**3번이다.** 서버는 하나인데 결과가 갈린다. 인증서가 틀린 게 아니다. **누구를 믿는지가 다르다.** `up.sh`는 실습 루트를 클라이언트 컨테이너의 **OS 신뢰 저장소에만** 넣었고, 자바의 신뢰 저장소(`cacerts`)는 건드리지 않았다. curl은 OS의 신뢰 저장소(`/etc/ssl/certs/ca-certificates.crt`)를 읽고, 자바는 JDK에 딸린 `cacerts`를 읽는다. 이 컨테이너에서 OS 쪽에는 공인 루트 113개 + 실습 루트가, 자바 쪽에는 Temurin의 117개만 있다.

실습 루트를 넣은 신뢰 저장소를 자바에 주면 붙는다(자세히는 [4-1 자바가 믿는 곳](#4-1-자바가-믿는-곳)).

```bash
# lab/Fetch.java · main()
java -Djavax.net.ssl.trustStore=out/trust.p12 \
     -Djavax.net.ssl.trustStorePassword=changeit \
     Fetch.java https://api.lab.test/
# OK 200 TLSv1.3 api.lab.test ok
```

실무에서는 내부 CA가 서명한 내부 API, 프록시가 인증서를 바꿔 끼우는 망에서 나온다. "curl은 되는데"는 두 클라이언트의 신뢰 저장소가 다르다는 증거일 뿐이다.

</details>

이후 자바 명령은 실습 루트를 믿는 쪽으로 친다. 길어서 변수에 담는다(컨테이너 안은 bash다).

```bash
# lab/Fetch.java · main()
JT="-Djavax.net.ssl.trustStore=out/trust.p12"
JT="$JT -Djavax.net.ssl.trustStorePassword=changeit"
java $JT Fetch.java https://api.lab.test/
```

---

## 2. 인증서 사슬 읽기 — 서버가 보내는 것, 클라이언트가 가진 것

**인증서**(certificate)는 "이 공개 키의 주인은 `api.lab.test`다"라는 문서에, 발급자(issuer)가 서명한 것이다. 발급자의 인증서는 또 그 위 발급자가 서명한다. 이렇게 이어진 것이 **인증서 사슬**(certificate chain)이다. 맨 아래가 서버 인증서(**리프**, leaf), 중간이 **중간 CA**, 맨 위가 스스로 서명한 **루트 CA**다.

서버가 보낸 사슬은 `openssl s_client`로 본다.

```bash
openssl s_client -connect api.lab.test:443 -servername api.lab.test </dev/null
```

```text
Certificate chain
 0 s:CN=api.lab.test
   i:CN=TLS Lab Intermediate CA
   a:PKEY: EC, (prime256v1); sigalg: ecdsa-with-SHA256
   v:NotBefore: Dec 27 08:42:12 2026 GMT; NotAfter: Jan 26 08:42:12 2027 GMT
 1 s:CN=TLS Lab Intermediate CA
   i:CN=TLS Lab Root CA
   …
---
Verify return code: 0 (ok)
```

`s:`는 주체(subject, 이 인증서의 주인), `i:`는 발급자다. **0번의 `i:`가 1번의 `s:`와 같아야** 사슬이 이어진다. 1번의 발급자인 루트는 목록에 없다. 서버가 보내지 않았다.

| 누가 가지나 | 무엇을 | 어디서 |
| --- | --- | --- |
| 서버가 보냄 | 리프 + 중간 | nginx `ssl_certificate` 파일(이어 붙인 것) |
| 클라이언트 | 루트(신뢰의 시작점, 트러스트 앵커) | 신뢰 저장소: OS 묶음 · 자바 `cacerts` |

루트를 보내지 않아도 되는 이유는 이렇다. 클라이언트는 어차피 **자기가 가진** 루트로만 끝을 맺는다. 서버가 보낸 루트는 믿을 근거가 못 된다. TLS 1.3 명세도 트러스트 앵커는 사슬에서 빼도 된다고 적었다([RFC 8446 4.4.2](https://www.rfc-editor.org/rfc/rfc8446#section-4.4.2)).

인증서 하나를 자세히 볼 때는 `openssl x509`를 쓴다. `s_client`가 찍는 리프의 **PEM**(`-----BEGIN CERTIFICATE-----`로 시작하는 글자 형식)을 바로 넘긴다. 중간까지 하나씩 보려면 `-showcerts`로 사슬 전부를 PEM으로 받아 나눈다([8절 운영에서 확인할 것](#8-운영에서-확인할-것)).

```bash
openssl s_client -connect api.lab.test:443 -servername api.lab.test \
  </dev/null 2>/dev/null \
  | openssl x509 -noout -subject -issuer -dates \
      -ext subjectAltName,authorityInfoAccess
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
```

줄마다 [3절 거절 장면들](#3-거절-장면들--오류-글자-한-표)의 장면 표와 짝이 된다.

| 줄 | 틀리면 | 3절 |
| --- | --- | --- |
| `issuer` | 사슬이 안 이어진다 | 표의 leaf-only · self-signed · other-ca, 3-1 |
| `notBefore/notAfter` | 만료 · 아직 유효 기간 전 | 표의 expired · future |
| `Subject Alternative Name` (SAN) | 이름 불일치 | 표의 wrong-name · ip · cn-only |
| `Authority Information Access` (AIA) | 중간을 받으러 갈 주소. 3-1에서 쓰인다 | 3-1 |

**SAN**(subject alternative name, 주체 대체 이름)은 이 인증서로 증명할 수 있는 이름 목록이다. 옛날에는 주체의 `CN=`(Common Name)으로 이름을 맞췄다. 지금 표준([RFC 9525](https://www.rfc-editor.org/rfc/rfc9525#section-2), 그 전의 RFC 6125)은 SAN을 쓰라 하고 CN으로 물러서는 것을 권하지 않는다. 실제 클라이언트가 SAN 없는 인증서를 어떻게 다루는지는 [3절 거절 장면들](#3-거절-장면들--오류-글자-한-표)의 결과 표에서 본다.

사슬이 맞는지는 서버 없이도 확인할 수 있다. 중간을 주지 않으면 실패하고, `-untrusted`(검증에 쓸 중간, 믿지는 않는다)로 주면 통과한다.

```bash
openssl verify -CAfile out/root.pem out/api.pem
# error 20 at 0 depth lookup: unable to get local issuer certificate
openssl verify -CAfile out/root.pem -untrusted out/int.pem out/api.pem
# out/api.pem: OK
```

---

## 3. 거절 장면들 — 오류 글자 한 표

nginx의 4430 ~ 4436 포트에 장면마다 인증서 하나씩을 달았다([nginx.conf](lab/nginx.conf)). [scenes.sh](lab/scenes.sh)가 장면마다 curl · openssl · 자바를 한 번씩 부른다.

```bash
# lab/scenes.sh (장면마다 curl · openssl · lab/Fetch.java)
bash scenes.sh                 # 전부
bash scenes.sh cn-only ip      # 골라서
```

**출력 읽는 법** — `scenes.sh`는 장면마다 `### 장면 주소` 한 줄을 찍고, 그 아래 `[curl]` · `[openssl]` · `[java]` 머리 뒤에 각 클라이언트의 결과를 찍는다. curl은 출력의 앞 세 줄, openssl은 `verify error` · `Verify return code` 줄, 자바는 1절의 `Fetch` 출력 그대로다. 자바는 1절 끝의 `$JT`처럼 실습 루트를 믿는 `out/trust.p12`로 친다. 전부 돌리면 아래 여덟 장면 앞에 정상 장면 `ok`(4430)가 먼저 나온다.

**예측.** 표를 보기 전에, 아래 여덟 장면 중 **세 클라이언트가 모두 통과시키는 것**이 있을지 적는다. 있다면 무엇일까?

| 장면 | 포트 | 서버가 보내는 것 |
| --- | --- | --- |
| leaf-only | 4431 | 리프만(중간 빠짐) |
| wrong-name | 4430 | 정상 사슬인데 `wrong.lab.test`로 붙는다(SAN엔 api만) |
| ip | 4430 | 정상 사슬인데 IP로 붙는다 |
| cn-only | 4435 | `CN=api.lab.test`만 있고 SAN이 없는 리프 + 중간 |
| expired | 4432 | 어제 만료된 리프 + 중간 |
| future | 4433 | 열흘 뒤부터 유효한 리프 + 중간 |
| self-signed | 4434 | 스스로 서명한 리프 하나 |
| other-ca | 4436 | 모르는 루트(`Other Lab Root CA`)가 서명한 리프 |

<details>
<summary>결과 (3회 같음. 자바는 맨 안쪽 원인만, 전체는 runbook 3 거절 장면들)</summary>

curl은 모두 `curl: (60) …`, openssl은 `Verify return code`, 자바는 원인 사슬의 주요 줄만 옮겼다.

| 장면 | curl | openssl | 자바 `HttpClient` |
| --- | --- | --- | --- |
| leaf-only | `unable to get local issuer certificate (20)` | `20` | `PKIX path building failed` |
| wrong-name | `no alternative certificate subject name matches target hostname 'wrong.lab.test'` | `62 (hostname mismatch)` | `No subject alternative DNS name matching wrong.lab.test found.` |
| ip | `… matches target ipv4 address '192.168.156.3'` | `62` | `No subject alternative names matching IP address 192.168.156.3 found` |
| **cn-only** | **통과** | **`0 (ok)`** | **`OK 200`** |
| expired | `certificate has expired (10)` | `10` | `(certificate_expired) … CertificateExpiredException: NotAfter: Sat Dec 26 …` |
| future | `certificate is not yet valid (9)` | `9` | `(bad_certificate) … CertificateNotYetValidException: NotBefore: Wed Jan 06 …` |
| self-signed | `self-signed certificate (18)` | `18` | `PKIX path building failed` |
| other-ca | `unable to get local issuer certificate (20)` | `20` | `PKIX path building failed` |

IP 주소는 컨테이너 네트워크가 정한 값이라 바뀔 수 있다.

**cn-only가 셋 다 통과했다.** SAN이 없으면 curl(OpenSSL)과 자바 모두 옛 규칙대로 `CN`을 이름으로 쓴다. RFC 9525 2절은 이를 금지(MUST NOT)하고, 크롬 같은 브라우저는 거절한다고 알려져 있다(확인하지 않았다). 서버끼리는 되고 브라우저에선 안 되는 인증서다. 같은 인증서에 IP로 붙으면 자바는 "SAN이 아예 없다"는 `No subject alternative names present`를 낸다.

읽는 법은 세 갈래다.

- **PKIX path building failed** = 사슬을 신뢰 저장소의 루트까지 **잇지 못했다**(PKIX는 사슬을 잇고 검사하는 표준 규칙, RFC 5280). 중간 빠짐 · 자체 서명 · 모르는 루트가 모두 이 글자다. openssl로 가른다. 18이면 자체 서명이다. 20이면 사슬의 마지막 `i:`를 본다. 모르는 루트면 신뢰 저장소 쪽(other-ca), 중간 CA면 서버가 중간을 빠뜨렸다(leaf-only). 이름으로 모르겠으면 리프의 AIA 주소로 발급자를 받아, 그 발급자 = 주체면 루트, 다르면 중간이다. `CA:TRUE`는 둘 다라 가르지 못한다([runbook 3-1 리프만 보낼 때 · AIA](runbook.md#3-1-리프만-보낼-때--aia)).
- **No subject alternative … matching** = 사슬은 믿을 만한데 **이름이 다르다**. 붙은 주소와 SAN을 맞대 본다.
- **날짜** = 자바는 맨 안쪽 원인에 `NotAfter` · `NotBefore` 시각을 적는다. 만료는 `certificate_expired`, 아직 전은 `bad_certificate`다.

</details>

### 3-1. 중간이 빠지면 — 브라우저는 되고 서버는 안 되는 이유

leaf-only는 셋 다 거절했다. 그런데 실무에서는 "브라우저로 열면 되는데요"가 붙어 온다. 브라우저는 빠진 중간을 리프의 AIA 주소로 받아 오거나 전에 본 것을 기억해 **스스로 채우는** 경우가 많다(이름만 적는다. 브라우저로 확인하지 않았다).

자바도 AIA로 중간을 받아 오는 기능이 있다. **기본으로 꺼져 있다**(JDK 소스 주석: 호환성 때문). 시스템 속성 `com.sun.security.enableAIAcaIssuers`가 `true`일 때만 켜진다.

**실험 준비** — 4431은 리프만 보내는 서버 블록이다. 리프의 AIA 주소 `http://aia.lab.test:9000/int.der`(2절 `x509` 출력의 마지막 줄)는 뒤쪽 서버 `tls-lab-backend`의 [backend.py](lab/backend.py)가 받아 중간 인증서를 내준다. 붙으면 4431의 본문 `port 4431 leaf-only`가 찍힌다.

**예측.** 그 속성만 켜면 leaf-only가 통과할까?

```bash
# lab/Fetch.java · main()
java $JT -Dcom.sun.security.enableAIAcaIssuers=true \
  Fetch.java https://api.lab.test:4431/
```

<details>
<summary>결과</summary>

통과하지 않는다. 같은 `PKIX path building failed`다. `-Djava.security.debug=certpath`를 붙이면 "caIssuer URI … is denied access"라는 경고가 찍힌다([runbook 3-1 리프만 보낼 때 · AIA](runbook.md#3-1-리프만-보낼-때--aia)).

이 JDK(21.0.13)는 AIA 주소를 **허용 목록**(`com.sun.security.allowedAIALocations`)에 있는 것만 받아 온다. `conf/security/java.security`의 기본값은 빈 값, 곧 전부 막기다. 둘 다 켜야 받아 온다.

```bash
# lab/Fetch.java · main()
java $JT -Dcom.sun.security.enableAIAcaIssuers=true \
  -Dcom.sun.security.allowedAIALocations=http://aia.lab.test:9000/int.der \
  Fetch.java https://api.lab.test:4431/
# OK 200 TLSv1.3 port 4431 leaf-only
```

뒤쪽 서버 로그에 `GET /int.der`가 한 줄 찍힌다. 자바가 실제로 중간을 받으러 갔다. 맥의 Corretto 21.0.10에도 같은 속성이 있다([runbook 3-1 리프만 보낼 때 · AIA](runbook.md#3-1-리프만-보낼-때--aia)).

</details>

**고치는 쪽은 서버다.** 서버가 리프 + 중간을 보내면 모든 클라이언트가 붙는다. 클라이언트의 AIA는 상대의 실수를 내 쪽에서 메우는 것이고, 검증 중에 외부로 HTTP 요청이 나간다. 상대에게 "중간 인증서를 사슬에 넣어 달라"고 한다. 근거는 `s_client`의 `Certificate chain`이 한 줄뿐인 출력이다.

### 3-2. SNI — 이름을 먼저 말하지 않으면 다른 인증서

nginx 443에는 서버 블록이 둘이다. `default.lab.test`(기본)와 `api.lab.test`. 한 IP · 한 포트에서 이름마다 다른 인증서를 내려면, 서버가 **인증서를 보내기 전에** 클라이언트가 원하는 이름을 알아야 한다. 그 이름을 ClientHello(첫 메시지)에 실어 보내는 것이 **SNI**(Server Name Indication, [RFC 6066 3절](https://www.rfc-editor.org/rfc/rfc6066#section-3))다.

```bash
openssl s_client -connect api.lab.test:443 -noservername </dev/null \
  2>/dev/null | grep -E '^(subject|issuer)'
```

```text
subject=CN=default.lab.test      ← SNI 없이: 기본 서버 블록의 인증서
issuer=CN=TLS Lab Intermediate CA
```

`-servername api.lab.test`로 바꾸면 `subject=CN=api.lab.test`가 온다. RFC 6066은 SNI에 IP 주소를 넣지 못하게 해서, IP로 붙으면 기본 블록의 인증서가 온다. curl로 IP에 붙으면 이름 불일치, `--resolve api.lab.test:443:<IP>`로 이름을 주면 붙는다([runbook 3-2 SNI · IP로 붙기 · CN만](runbook.md#3-2-sni--ip로-붙기--cn만)). 실무에서는 "IP로 붙으니 엉뚱한 인증서가 온다"로 만난다.

---

## 4. 신뢰 저장소 — 고치는 법과 위험한 고치기

### 4-1. 자바가 믿는 곳

```bash
keytool -list -cacerts -storepass changeit | grep -c trustedCertEntry
# 117   (파일은 /opt/java/openjdk/lib/security/cacerts, 152,820바이트)
```

JDK의 기본 신뢰 저장소는 `$JAVA_HOME/lib/security/cacerts`이고, 기본 비밀번호는 `changeit`이다([keytool 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/keytool.html)). [1절 먼저 찍어 보기](#1-먼저-찍어-보기--같은-서버-두-클라이언트)에서처럼 `-Djavax.net.ssl.trustStore`로 다른 파일을 줄 수 있다.

**예측.** 1절에서 쓴 `out/trust.p12`에는 실습 루트 하나만 있다. 이 옵션을 운영 앱에 그대로 주면 어떻게 될까?

<details>
<summary>답</summary>

`keytool -list -keystore out/trust.p12 -storepass changeit`의 항목은 1개다. `-Djavax.net.ssl.trustStore`를 주면 **그 파일만** 쓴다. 기본 cacerts에 **더하는 게 아니라 바꾼다**([JSSE 참조 안내서](https://docs.oracle.com/en/java/javase/21/security/java-secure-socket-extension-jsse-reference-guide.html)의 기본 신뢰 저장소 순서: `javax.net.ssl.trustStore` → `jssecacerts` → `cacerts`). 실습 서버에는 붙지만, **공인 CA가 서명한 다른 모든 외부 API가 PKIX로 거절된다.** 루트 117개를 하나로 바꿔 끼웠기 때문이다. 이 노트는 외부 사이트에 붙지 않아 실패를 직접 찍지는 않았다. 목록이 1개라는 것까지가 실측이다.

게다가 이 옵션은 **JVM 전체**에 걸린다. 기본 `SSLContext`를 쓰는 것은 모두 같이 바뀐다. JDBC 드라이버의 SSL, Redis 클라이언트, 외부 SDK도 그 라이브러리가 기본 `SSLContext`를 쓴다면 함께 끊긴다(라이브러리별로 돌려 보지는 않았다). 아래 표의 ③ SSL bundle이 나은 이유가 이것이다.

</details>

고치는 길은 셋이다. 위에서부터 고른다.

| 방법                                               | 무엇을                                                                   | 주의                                                                                                                                                                                        |
| -------------------------------------------------- | ------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| ① 상대 서버가 고친다                               | 중간 빠짐 · 만료 · 이름은 서버의 잘못이다(3절)                           | 클라이언트에서 메우지 않는다                                                                                                                                                                |
| ② cacerts **사본**에 루트를 더해 그 사본을 쓴다    | `keytool -importcert`로 내부 CA 루트를 넣는다. 공인 루트도 그대로 남는다 | 사본은 만든 날의 루트에 **얼어붙는다**. JDK를 올려도 새 루트 · 불신 처리가 들어오지 않는다. 레포에 커밋하지 말고 이미지 빌드 때 그 이미지의 cacerts에서 새로 만든다(8절 운영에서 확인할 것) |
| ③ 그 연결에만 쓰는 신뢰 저장소 (Spring SSL bundle) | 특정 클라이언트 하나에만 내부 루트를 준다. 나머지 JVM은 그대로다         | 그 클라이언트는 번들의 루트만 믿는다(추론, 9절 "이 노트가 확인하지 못한 것"). 상대가 CA를 바꾸면 번들도 같이 갱신한다                                                                       |

②는 이렇게 했다.

```bash
# 마지막 java 줄: lab/Fetch.java · main()
cp /opt/java/openjdk/lib/security/cacerts /tmp/cacerts-copy
keytool -importcert -noprompt -alias tls-lab-root -file out/root.pem \
  -keystore /tmp/cacerts-copy -storepass changeit
keytool -list -keystore /tmp/cacerts-copy -storepass changeit \
  | grep -c trustedCertEntry                         # 118
java -Djavax.net.ssl.trustStore=/tmp/cacerts-copy \
  -Djavax.net.ssl.trustStorePassword=changeit Fetch.java https://api.lab.test/
# OK 200 TLSv1.3 api.lab.test ok
```


③은 Spring Boot의 **SSL bundle**(3.1부터, `SslBundle`의 `@since 3.1.0`)이다. 이 레포의 Boot 3.5.15 기준으로 이렇게 쓴다([Spring Boot SSL 문서](https://docs.spring.io/spring-boot/reference/features/ssl.html)).

```yaml
# 설명용 예시 (레포에 없음). partner-* 는 예로 든 이름
spring:
  ssl:
    bundle:
      pem:
        partner-api:              # 번들 이름
          truststore:
            certificate: "classpath:certs/partner-root.pem"
```

```java
// 설명용 예시 (레포에 없음)
// RestClientSsl 은 3.2부터 (org.springframework.boot.autoconfigure.web.client)
RestClient client = builder
        .baseUrl("https://partner.example")
        .apply(ssl.fromBundle("partner-api"))
        .build();
```

이 노트는 Spring Boot 앱으로 돌려 보지 않았다. 문서와 jar 안의 클래스(`RestClientSsl`, `SslPropertiesBundleRegistrar`)까지만 확인했다(4.x의 패키지 이동은 [runbook 4 신뢰 저장소](runbook.md#4-신뢰-저장소)).

### 4-2. "모두 믿기"는 무엇을 잃나

인터넷에서 흔히 보는 고치기는 둘이다. `curl -k`(`--insecure`)와, 검사를 비워 둔 `X509TrustManager`([Fetch.java](lab/Fetch.java)의 `trust-all`)다.

**예측.** `trust-all`로 아래 넷에 붙으면 몇 개가 통과할까? 자체 서명(4434) · 모르는 CA(4436) · 만료(4432) · 이름 불일치(`wrong.lab.test:4430`).

```bash
# lab/Fetch.java · main() · trustAll()
java Fetch.java https://api.lab.test:4434/ trust-all
```

<details>
<summary>결과</summary>

| 대상 | `curl -k` | 자바 `trust-all` |
| --- | --- | --- |
| 자체 서명 | 통과 | 통과 |
| 모르는 CA | 통과 | 통과 |
| 만료 | 통과 | 통과 |
| 이름 불일치 | 통과 | **거절** `No subject alternative DNS name matching wrong.lab.test found.` |

자바는 셋이 통과하고 이름 불일치만 남았다. `X509ExtendedTrustManager`는 인증서와 함께 연결 정보(붙은 이름 · 소켓)까지 받아 검사하는 TrustManager이고, 그냥 `X509TrustManager`는 인증서만 받는다. JDK는 그냥 `X509TrustManager`를 받으면 감싸서(`SSLContextImpl`의 `AbstractTrustManagerWrapper`) **이름 확인을 따로 한다.** 그런데 이것도 오래 버티지 못한다. 흔히 같이 붙는 `-Djdk.internal.httpclient.disableHostnameVerification`을 주면 이름 불일치도 `OK 200`이 된다([runbook 4-2 모두 믿기](runbook.md#4-2-모두-믿기)).

</details>

잃은 것은 **"상대가 진짜 그 서버인가"** 하나다. 그런데 TLS가 지켜 주는 것은 거의 그것이다. 암호화는 남는다. 다만 **중간자**(man-in-the-middle, 클라이언트와 서버 사이에 끼어 양쪽과 따로 TLS를 맺는 공격자)와 암호화된다. 4434 · 4436은 아무 인증서나 들고 `api.lab.test`라고 주장한 중간자 역할인데, `trust-all`과 `-k`는 의심 없이 요청을 보냈다. 요청의 API 키 · 토큰도 그대로 넘어간다.

손으로 한 번 진단할 때 `curl -k`를 치는 것까지는 괜찮다. **코드 · 스크립트 · 설정에는 남기지 않는다.** 테스트용이라도 설정 하나로 운영에 딸려 간다. 대신 [4-1](#4-1-자바가-믿는-곳) 표의 ② 사본 · ③ SSL bundle처럼 **그 루트만 더 믿는다.**

---

## 5. 핸드셰이크 왕복과 세션 재개

### 5-1. 핸드셰이크는 왕복 몇 번인가

**예측.** TCP 연결이 맺어진 뒤, 클라이언트가 첫 요청을 보낼 수 있을 때까지 TLS가 쓰는 왕복은? TLS 1.2와 1.3 각각 (0 · 1 · 2 · 3).

```bash
printf 'GET / HTTP/1.1\r\nHost: api.lab.test\r\nConnection: close\r\n\r\n' \
  | openssl s_client -connect api.lab.test:443 -servername api.lab.test \
      -tls1_2 -msg -ign_eof 2>/dev/null \
  | grep -E '^(>>>|<<<).*(Handshake|ChangeCipherSpec)'
```

<details>
<summary>결과 (`-tls1_3`도 같은 방법, 3회 같음)</summary>

`>>>`는 클라이언트가 보낸 것, `<<<`는 받은 것이다. 방향이 바뀌는 곳에서 끊으면 왕복이 보인다. 메시지 길이(`[length …]`, 아래 그림에서는 뺐다)는 회차마다 1 ~ 2바이트 다를 수 있다. 순서는 같았다.

```text
TLS 1.2                                   TLS 1.3
>>> ClientHello                           >>> ClientHello
<<< ServerHello                           <<< ServerHello
<<< Certificate                           <<< ChangeCipherSpec
<<< ServerKeyExchange                     <<< EncryptedExtensions
<<< ServerHelloDone      ← 왕복 1         <<< Certificate
>>> ClientKeyExchange                     <<< CertificateVerify
>>> ChangeCipherSpec                      <<< Finished     ← 왕복 1
>>> Finished                              >>> ChangeCipherSpec
<<< NewSessionTicket                      >>> Finished  + 바로 요청
<<< Finished             ← 왕복 2         <<< NewSessionTicket (×2)
(이제 요청)
```

**TLS 1.2는 2왕복, 1.3은 1왕복**이다. 1.3은 ClientHello에 키 공유(key_share)를 미리 실어 보내서, 서버가 첫 답에 키 교환 · 인증서 · 서명 · Finished를 한꺼번에 보낸다([RFC 8446 2절](https://www.rfc-editor.org/rfc/rfc8446#section-2) Figure 1). 1.3의 `ChangeCipherSpec`은 옛 중간 장비를 위한 흉내다. 부모 노트 5절(연결은 비싸다)의 "TCP 1왕복 + TLS 1.3 1왕복"이 이것이다. 왕복 150ms인 곳이면 1.2에서는 요청 전에 450ms(TCP 1 + TLS 2)다.

</details>

### 5-2. 세션 재개 — openssl로 먼저

**세션 재개**(session resumption)는 지난 연결에서 받은 **세션 티켓**(위 `NewSessionTicket`)을 다음 연결의 ClientHello에 실어, 인증서 교환을 건너뛰는 것이다. TLS 1.3에서는 티켓이 **PSK**(pre-shared key, 미리 나눈 키)가 된다([RFC 8446 2.2](https://www.rfc-editor.org/rfc/rfc8446#section-2.2)). openssl은 세션을 파일에 저장(`-sess_out`)하고 다음에 꺼내 쓸(`-sess_in`) 수 있다.

```bash
R='GET / HTTP/1.1\r\nHost: api.lab.test\r\nConnection: close\r\n\r\n'
O="-connect api.lab.test:443 -servername api.lab.test -tls1_3"
printf "$R" | openssl s_client $O -sess_out /tmp/s13 -ign_eof 2>/dev/null \
  | grep -E '^(New|Reused)'
printf "$R" | openssl s_client $O -sess_in /tmp/s13 -msg -ign_eof 2>/dev/null \
  | grep -E '^(New|Reused)|^(>>>|<<<).*(Handshake|ChangeCipherSpec)'
```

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

TLS 1.3의 티켓은 핸드셰이크가 **끝난 뒤에** 온다([5-1 핸드셰이크 왕복](#5-1-핸드셰이크는-왕복-몇-번인가) 그림의 맨 아래). 그래서 첫 연결은 요청을 보내고 답을 기다린다(`-ign_eof`). `</dev/null`로 바로 끊으면 다섯 번 중 세 번은 티켓을 못 받아, 두 번째 연결이 `Can't open session file`을 냈다(매번 같지는 않다, [runbook 5-2 openssl로 재개](runbook.md#5-2-openssl로-재개)).

`Reused`가 재개의 증거다. **Certificate · CertificateVerify가 빠졌다.** 왕복 수는 그대로 1이다. TLS 1.2 재개도 `Reused`가 찍히고 ServerHello · Finished만 남아 **1왕복**이 된다([runbook 5-2 openssl로 재개](runbook.md#5-2-openssl로-재개)). nginx는 따로 설정하지 않아도 티켓을 준다(`ssl_session_tickets` 기본 `on`).

### 5-3. 자바에서 재개가 정말 일어났나 — 외부 호출 노트의 빈칸

부모 노트 5절 표는 `KeepAliveLab`(부모 노트가 HTTP 라이브러리 없이 소켓에 GET을 직접 써서 연결 비용을 잰 자바 프로그램)에서 TLS 소켓을 만들 때 host를 **`null`로 준 줄을 "전체 핸드셰이크"**, **`"127.0.0.1"`을 준 줄을 "세션 재개"**로 보았고, 재개 여부는 확인하지 않았다.

여기서부터는 nginx 실험장 대신 자바 파일 하나로 잰다. 부모 노트와 조건을 맞추려면 서버도 클라이언트와 같은 JVM 안에 있어야 하기 때문이다. [Resume.java](lab/Resume.java)는 같은 조건(같은 JVM 안의 `HttpsServer`, EC P-256, TLS 1.3, 연결마다 GET 하나 후 닫기, 2,000번 + 워밍업 1,000번)에서 세 가지 host를 비교한다. 재개 여부는 **클라이언트가 서버 인증서를 검사한 횟수**로 센다. 재개는 인증서를 받지 않기 때문이다. 이 셈은 디버그 로그의 `Resuming session` 줄 수와 맞았다([runbook 5-3 자바 — Resume.java](runbook.md#5-3-자바--resumejava)).

**실험 준비** — 인자는 프로토콜 · 연결 수 · 워밍업 수다. 서버 키와 신뢰 저장소는 `out/api.p12` · `out/trust.p12`를 상대 경로로 읽는다. 그래서 컨테이너에서는 `/lab`에서, 맥에서는 `docs/notes/tls/lab`에서 맥 JDK로 같은 파일을 돌린다. host는 매번 다른 이름(`h0` · `h1` · …) → `null` → `"127.0.0.1"` 순서로, 각각 워밍업 뒤 2,000번을 잰다.

**출력 읽는 법** — 첫 줄은 JVM 버전 · 프로토콜 · 연결 수다. 그다음 host마다 한 줄이다. `평균` · `p50` · `p99`는 연결 하나(새 TCP 연결 → 핸드셰이크 → GET → 닫기)에 걸린 시간이고, `인증서 검사 N번 → 재개 M/2000`의 M은 2,000에서 N을 뺀 수다.

**예측.** host를 `null`로 준 줄은 2,000번 중 몇 번 재개될까? (0 · 1,000 언저리 · 2,000)

```bash
# lab/Resume.java · main()
java Resume.java TLSv1.3 2000 1000
```

<details>
<summary>결과 (맥 Corretto 21.0.10, 3회)</summary>

1회차 출력이다. 한 줄이 길어 `인증서 검사`부터 다음 줄로 내렸다.

```text
21.0.10+7-LTS TLSv1.3 연결 2000번 (워밍업 1000)
host=매번 다른 이름 평균 4.10ms  p50 4.03ms  p99 5.51ms
  인증서 검사 2000번 → 재개 0/2000
host=null     평균 2.60ms  p50 2.55ms  p99 3.67ms
  인증서 검사 0번 → 재개 2000/2000
host=127.0.0.1 평균 2.58ms  p50 2.44ms  p99 4.62ms
  인증서 검사 0번 → 재개 2000/2000
```

세 번을 모으면 이렇다.

| host | 인증서 검사 | 재개 | 평균 | p50 |
| --- | --- | --- | --- | --- |
| 매번 다른 이름 | 2,000 | **0** | 4.10 ~ 4.63ms | 4.03 ~ 4.28ms |
| **`null`** | 0 | **2,000** | 2.60 ~ 2.87ms | 2.55 ~ 2.64ms |
| `"127.0.0.1"` | 0 | **2,000** | 2.57 ~ 2.82ms | 2.43 ~ 2.52ms |

**`null`도 전부 재개됐다.** JDK는 host가 비어 있으면 소켓이 붙은 주소의 문자열을 쓴다(`SSLSocketImpl.useImplicitHost`. IP로 만든 주소라 원래 이름이 없고, 역방향 DNS는 기본으로 믿지 않는다. [runbook 5-3 자바 — Resume.java](runbook.md#5-3-자바--resumejava)). `new InetSocketAddress("127.0.0.1", port)`로 붙었으니 "127.0.0.1"이 들어가고, 세션 캐시의 열쇠(호스트:포트)가 두 줄에서 같아진다. 실제 전체 핸드셰이크를 보려면 캐시에 없는 이름을 매번 줘야 했다(첫 줄, `h0` · `h1` · …).

원래 `KeepAliveLab`도 디버그 로그를 켜고 워밍업 포함 연결 3,000번 가운데 재개된 수를 셌다(맥, 2회 같음, [keepalive-debug.sh](lab/keepalive-debug.sh)). "전체 핸드셰이크" 줄은 **2,999번이 재개**, "세션 재개" 줄은 **3,000번** 모두 재개였다. 남은 1번은 그 줄의 첫 연결이다. 맨 처음 프로토콜을 찍는 `protocolOf`가 1.3 티켓을 받기 전에 닫아 캐시가 비어 있었던 것으로 보인다(추론). 두 줄의 시간 차이(3.18ms · 2.80ms)는 전체 대 재개의 차이가 아니었다.

컨테이너(Temurin 21.0.13)에서도 재개 횟수는 같았다. p99(45 ~ 48ms)의 40ms 계단은 서버에 `TCP_NODELAY`를 켜면 5.6 ~ 9.3ms로 사라졌다([runbook 5-3 자바 — Resume.java](runbook.md#5-3-자바--resumejava)). Nagle × 지연 ACK([TCP 노트 2절 작은 쓰기 두 번](../tcp/concept.md#2-작은-쓰기-두-번이면-왕복은-몇-ms일까))로 본 **추론**이다. 패킷으로 확인하려면 [패킷 직접 보기 2절 tcpdump 한 줄 읽기](../packets/concept.md#2-tcpdump-한-줄-읽기)처럼 떠 보면 된다(이 장면은 그 노트에 없다).

</details>

### 5-4. 1.3의 재개는 왜 덜 줄어드나

부모 노트는 "1.3 재개도 키 교환(ECDHE)은 새로 하기 때문"이라고 **추론**했다. 두 가지로 확인한다.

첫째, JDK 클라이언트의 ClientHello는 PSK에 더해 **키 공유를 매번 하는 모드**(`psk_dhe_ke`) 하나만 제안한다(디버그 로그, 근거는 [runbook 5-3 자바 — Resume.java](runbook.md#5-3-자바--resumejava)). 그래서 빠지는 것은 인증서 전송 · 검사와 서버의 서명뿐이다.

둘째, TLS 1.2로 같은 실험(`java Resume.java TLSv1.2 2000 1000`)을 하면 재개가 훨씬 싸다. 1.2의 재개는 지난 세션의 키를 그대로 이어 써서 키 교환이 없다.

| 맥, 3회 p50 | 전체 (매번 다른 이름) | 재개 (`127.0.0.1`) | 재개 / 전체 (회차별) |
| --- | --- | --- | --- |
| TLS 1.3 | 4.03 ~ 4.28ms | 2.43 ~ 2.52ms | 0.57 ~ 0.62 |
| TLS 1.2 | 3.46 ~ 3.60ms | 1.21 ~ 1.37ms | 0.34 ~ 0.39 |

추론은 맞았다. 다만 이 표는 같은 기계 안의 **CPU 일**이다. 실제 네트워크에서는 왕복 수가 더 크다. 1.2 전체만 2왕복이고 나머지 셋은 1왕복이다([5-1 핸드셰이크 왕복](#5-1-핸드셰이크는-왕복-몇-번인가)).

**결론.** 세션 재개는 JDK 기본 설정에서 저절로 일어난다. 세션 캐시는 `SSLContext`(신뢰 저장소 · 키 저장소 · 프로토콜을 묶은 TLS 설정. 연결은 여기서 만든다)마다 하나다. [NewClient.java](lab/NewClient.java)로 `HttpClient`를 요청마다 새로 만들어 다섯 번 부르면, 기본 `SSLContext`를 함께 쓸 때 4번 재개했고 `SSLContext`까지 새로 만들면 0번이었다([runbook 5-4 HttpClient를 요청마다 새로 만들면](runbook.md#5-4-httpclient를-요청마다-새로-만들면)). 그래도 재개(2.6ms 안팎)는 keep-alive(부모 노트 0.10ms)를 대신하지 못한다. 클라이언트는 빈 하나로 재사용한다.

---

## 6. 프록시에서 TLS를 풀 때

nginx가 TLS를 풀고(**TLS 종료**, TLS termination) 뒤쪽에는 평문 HTTP로 넘기는 구성은 [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유) 표의 ③ SSL 종료 줄에서 쟀다. 여기서는 뒤쪽 서버가 무엇을 보는지와, 뒤쪽도 TLS일 때의 기본값만 본다. 뒤쪽 서버([backend.py](lab/backend.py))는 받은 요청을 그대로 찍어 돌려준다.

**실험 준비** — nginx 4438 서버 블록([nginx.conf](lab/nginx.conf))에는 location이 넷이다. `/plain`은 뒤쪽 9000에 평문 HTTP로 넘기고, `/plain-xfp`는 거기에 `X-Forwarded-Proto`를 붙인다. `/reencrypt` · `/reencrypt-verify`는 뒤쪽 9443에 다시 TLS로 넘긴다(아래 예측).

**출력 읽는 법** — 뒤쪽 서버가 돌려준 본문이다. 첫 줄 `backend saw: <scheme> <경로>`는 뒤쪽이 받은 연결의 scheme과 경로, 그 아래는 뒤쪽이 받은 헤더다. backend.py는 헤더를 넷 찍지만, 아래는 runbook처럼 요청마다 앞 세 줄만 옮겼다.

```bash
curl -sS https://api.lab.test:4438/plain
curl -sS https://api.lab.test:4438/plain-xfp
```

```text
backend saw: http /plain
  Host: backend.lab.test:9000
  X-Forwarded-Proto: (없음)
backend saw: http /plain-xfp
  Host: backend.lab.test:9000
  X-Forwarded-Proto: https
```

클라이언트는 `https`로 붙었는데 뒤쪽은 `http`로 받았다. 뒤쪽이 원래 scheme을 아는 길은 nginx가 붙여 주는 `X-Forwarded-Proto`뿐이다. 그 헤더 없이 Spring이 리다이렉트 주소를 만들면 `http://…`로 나간다. 그 장면과 `server.forward-headers-strategy`는 [리버스 프록시 5절 진짜 클라이언트 IP](../reverse-proxy/concept.md#5-진짜-클라이언트-ip--x-forwarded-for를-누가-믿나)에서 쟀다.

**예측.** 뒤쪽도 TLS(9443)이고, 뒤쪽 인증서는 **아무도 서명하지 않은 자체 서명**이다. nginx에 `proxy_pass https://backend.lab.test:9443;`만 적었다. 요청은 어떻게 될까?

<details>
<summary>결과</summary>

| location | 설정 | 결과 |
| --- | --- | --- |
| `/reencrypt` | `proxy_pass https://…` 만 | **200** `backend saw: https /reencrypt` |
| `/reencrypt-verify` | + `proxy_ssl_verify on` · 실습 루트 · `proxy_ssl_name` · `proxy_ssl_server_name on` | **502 Bad Gateway** |

```text
upstream SSL certificate verify error: (18:self-signed certificate)
while SSL handshaking to upstream
```

nginx는 뒤쪽 인증서를 **기본으로 검사하지 않는다**(`proxy_ssl_verify`의 기본값 `off`, [nginx proxy 모듈](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)). 암호화는 되지만 [4-2 "모두 믿기"](#4-2-모두-믿기는-무엇을-잃나)의 `trust-all`과 같은 상태다. 뒤쪽 구간이 믿을 수 없는 망을 지난다면 `proxy_ssl_verify on`과 `proxy_ssl_trusted_certificate`를 같이 적는다. 뒤쪽으로 SNI를 보내는 `proxy_ssl_server_name`도 기본 `off`라, 뒤쪽이 이름마다 다른 인증서를 낸다면 켠다.

이 기본값은 nginx의 것이다(ingress-nginx는 확인하지 않았다). 다른 프록시 · 서비스 메시는 다를 수 있으니 그 제품 문서에서 뒤쪽 검증의 기본값을 본다.

</details>

---

## 7. mTLS 맛보기 — 클라이언트도 인증서를 낼 때

보통의 TLS는 서버만 인증서를 낸다. **mTLS**(mutual TLS, 상호 TLS)는 클라이언트도 인증서를 내서, 서버가 "누가 불렀는지"를 TLS 단계에서 확인한다. 은행 · 결제 같은 기관 사이 API에서 만난다. 4437은 `ssl_verify_client on`과 실습 루트를 단 nginx다.

**실험 준비** — 낼 인증서는 `make-certs.sh`가 `out/`에 만들어 둔다. 실습 중간 CA가 서명한 클라이언트 인증서(`CN=lab-client`)와 중간을 이어 붙인 `client-chain.pem` · 키 `client.key`, 그리고 "모르는 CA의 인증서"로 쓸 other-ca 장면의 `otherca.pem` · `otherca.key`다. 붙으면 nginx가 `port 4437 mtls ok: <클라이언트 인증서의 주체>`를 돌려준다.

**예측.** 인증서 없이 붙으면 어디서 실패할까? (가) TLS 핸드셰이크가 깨진다 (나) 핸드셰이크는 되고 HTTP 오류가 온다.

```bash
curl -sS -o /dev/null -w '%{http_code}\n' https://api.lab.test:4437/
```

<details>
<summary>결과</summary>

| 클라이언트 | 결과 |
| --- | --- |
| curl, 인증서 없이 | `400` `<title>400 No required SSL certificate was sent</title>` |
| 자바 `Fetch`, 인증서 없이 | `OK 400 TLSv1.3` + 같은 HTML |
| curl, 모르는 CA의 인증서 | `400` `<title>400 The SSL certificate error</title>` |
| curl `--cert client-chain.pem --key client.key` | `port 4437 mtls ok: CN=lab-client` |

**(나)다.** nginx는 핸드셰이크를 끝까지 하고 **HTTP 400**으로 답했다. 자바도 예외 없이 상태 400을 받았다(nginx 안에서의 구분 코드는 [runbook 7 mTLS](runbook.md#7-mtls)). 그래서 mTLS 상대가 400을 주면 요청 본문보다 **클라이언트 인증서를 먼저** 의심한다. 다른 서버(예: 자바 서버의 `needClientAuth`)는 핸드셰이크 자체를 끊을 수도 있다. 이 노트는 nginx만 쟀다.

</details>

자바 클라이언트에서 인증서를 내려면 키와 인증서를 **키 저장소**(keystore, 내 신분증. 신뢰 저장소는 남의 신분을 확인할 명단)에 담아 `-Djavax.net.ssl.keyStore`나 SSL bundle의 `keystore.*`로 준다. 이 노트는 자바로 내 보지는 않았다.

---

## 8. 운영에서 확인할 것

**만료를 미리 안다.** 인증서는 반드시 만료된다. `-checkend 초`는 그 시간 안에 만료되면 종료 코드 1을 낸다. 감시 스크립트에 그대로 쓴다.

```bash
openssl x509 -in out/api.pem -noout -checkend 604800    # 7일
# Certificate will not expire          (종료 코드 0)
openssl x509 -in out/api.pem -noout -checkend 2592000   # 30일
# Certificate will expire              (종료 코드 1, 이 인증서는 30일짜리)
```

서버에 붙어 `s_client | openssl x509 -checkend`로 보면 **리프만** 본다. 중간 CA도 만료된다(이 실습의 중간도 30일짜리다). 중간까지 보려면 `-showcerts`로 사슬을 받아 인증서마다 `-checkend`를 건다([runbook 8 운영 — 만료 · 교체 · JDK 제약](runbook.md#8-운영--만료--교체--jdk-제약)). 내가 부르는 외부 상대의 인증서도 같은 식으로 본다.

**교체는 한 묶음으로 한다.**

1. 리프 + 중간을 이어 붙인 파일을 건다. 리프만 든 파일을 `ssl_certificate`에 걸면 3-1의 leaf-only가 된다.
2. 반영한다. nginx는 `nginx -s reload`로 새 파일을 읽는다. 실행 중인 자바 앱은 **재시작**을 전제로 한다. 실행 중에 신뢰 저장소 파일을 바꿔 봤더니 기본 `SSLContext`는 처음 읽은 내용을 계속 썼고, 새 `SSLContext`만 새 파일을 읽었다([runbook 8 운영 — 만료 · 교체 · JDK 제약](runbook.md#8-운영--만료--교체--jdk-제약)). Spring Boot의 `spring.ssl.bundle.*.reload-on-update`는 Boot 3.5.15 소스에서 Tomcat · Netty 웹 서버의 **서버 쪽 인증서**에만 걸려 있다. RestClient 같은 클라이언트의 신뢰 저장소는 다시 읽지 않는다([runbook 4 신뢰 저장소](runbook.md#4-신뢰-저장소)).
3. `openssl s_client`로 `Certificate chain`이 두 줄 이상인지, `Verify return code: 0`인지 본다. 브라우저로 확인하면 빠진 중간을 메워 멀쩡해 보일 수 있다([3-1 중간이 빠지면](#3-1-중간이-빠지면--브라우저는-되고-서버는-안-되는-이유)).
4. 이 모두를 옛 인증서가 만료되기 전에 끝낸다.

관리형 로드밸런서는 공인 인증서와 사슬을 대신 관리해 주는 경우가 많다고 알려져 있다(확인하지 않았다). 그래서 3-1의 중간 빠짐 같은 사슬 사고는 주로 nginx · ingress를 직접 운영할 때 만난다.

**JDK와 이미지를 바꾸면 신뢰 저장소도 바뀐다.** JDK 안의 cacerts에 손으로 넣은 루트는 JDK를 갈아 끼우면 사라진다. 이미지를 올리면 JDK의 cacerts와 OS의 CA 묶음이 **따로** 바뀐다(117개 · 113개였다). 거꾸로 4-1 ②의 사본을 레포에 커밋하면 옛 목록에 얼어붙는다. 사본은 **레포에 커밋하지 말고 이미지 빌드 때 그 이미지의 cacerts에서 새로 만들거나**, 4-1 ③의 SSL bundle처럼 내부 루트만 앱 쪽에 둔다.

JDK를 올리면 막히는 것도 생긴다. 이 JDK(21.0.13)의 `java.security`는 `jdk.tls.disabledAlgorithms`로 TLS 1.0 · 1.1을, `jdk.certpath.disabledAlgorithms`로 1024비트 미만 RSA 키 · SHA-1 서명 등을 막는다. 아래 표의 마지막 세 줄이 그때의 글자다([runbook 8 운영 — 만료 · 교체 · JDK 제약](runbook.md#8-운영--만료--교체--jdk-제약)).

**로그의 예외 글자로 원인을 가른다.**

| 로그의 글자 | 뜻 | 먼저 볼 것 → 고치는 쪽 |
| --- | --- | --- |
| `PKIX path building failed` | 사슬을 루트까지 못 이었다 | `s_client`의 사슬 줄 · 번호. 리프 한 줄 + 20 → 서버(중간). 18 · 모르는 루트 → 신뢰 저장소 |
| `No subject alternative DNS name matching X` | 붙은 이름이 SAN에 없다 | `x509 -ext subjectAltName` → 부르는 주소 또는 인증서 |
| `No subject alternative names matching IP address` | IP로 붙었다 | 이름으로 붙을 수 있나 → 대개 클라이언트 |
| `No subject alternative names present` | SAN이 아예 없다 | 서버(재발급) |
| `certificate_expired` · `CertificateExpiredException` | 만료 | `x509 -dates` → 서버. 클라이언트 시계도 본다 |
| `bad_certificate` · `CertificateNotYetValidException` | 아직 유효 기간 전 | `x509 -dates` → 대개 어느 한쪽의 시계 |
| mTLS 상대의 HTTP 400 `No required SSL certificate was sent` | 클라이언트 인증서를 안 냈다 | `curl --cert … --key …` → 클라이언트(키 저장소) |
| `PKIX path validation failed` + `Algorithm constraints check failed` | 사슬은 이었는데 JDK가 막은 알고리즘 · 키 길이다(실측: RSA 768비트) | 메시지의 알고리즘 · 키 → 서버(재발급). JDK를 올린 직후라면 그 탓 |
| `Received fatal alert: protocol_version` | 상대가 끊었다. 실측은 TLS 1.1만 받는 서버 | `s_client -tls1_1`로 상대 프로토콜 → 상대 서버 |
| `No appropriate protocol (protocol is disabled …)` | 내 쪽에서 켠 프로토콜이 모두 막혔다(실측: 자바를 1.1로만 제한) | `jdk.tls.client.protocols` · 설정 → 클라이언트 |

---

## 9. 다 했다면

### 할 수 있다

- [ ] **노트를 닫고** `openssl s_client -connect 호스트:포트 -servername 호스트`로 상대가 보낸 사슬을 찍어, 리프 · 중간이 이어지는지(`s:` · `i:`)와 `Verify return code`를 읽는다. 확인: 4431과 4436에 붙어 둘 다 사슬이 한 줄인데 `i:`가 다른 것(중간 CA · 모르는 루트)을 직접 찾는다(2 · 3).
- [ ] 자바 로그의 `PKIX path building failed`를 보고, openssl 번호와 사슬의 마지막 `i:`로 "서버가 중간을 빠뜨렸다" · "자체 서명이다" · "내 신뢰 저장소에 루트가 없다"를 가른다. 확인: `bash scenes.sh leaf-only self-signed other-ca`의 결과를 표 없이 설명한다(3).
- [ ] `-Djavax.net.ssl.trustStore`가 cacerts를 **바꾼다**는 것을 `keytool -list … | grep -c trustedCertEntry`로 보이고, 내부 루트를 넣는 안전한 길 둘(사본 · SSL bundle)을 말한다(4-1).
- [ ] `trust-all` · `curl -k`가 PR에 올라오면 무엇을 잃는지(중간자) 한 문단으로 쓰고, 자바에서 이름 확인만 남는 이유와 그것도 꺼지는 옵션을 말한다. 확인: `java Fetch.java https://wrong.lab.test:4430/ trust-all`(4-2).
- [ ] `openssl s_client -sess_out` · `-sess_in`으로 `Reused`를 찍고, 자바 클라이언트에서 재개가 언제 일어나고 언제 안 일어나는지(같은 `SSLContext` · 캐시 열쇠 호스트:포트) 설명한다. 확인: `java Resume.java TLSv1.3 300 300`(5).

### PR · 운영 리뷰에서 물어볼 것

| 코드 · 설정 | 물어볼 것 |
| --- | --- |
| 검사를 비운 `X509TrustManager` · 늘 `true`인 `HostnameVerifier` · `curl -k` | 중간자를 막는 장치를 껐다. 상대의 루트만 더 믿으면 되나?(4-2) |
| `-Djavax.net.ssl.trustStore=내부루트만.jks` | JVM 전체에 걸려 공인 CA를 쓰는 다른 외부 API · 드라이버가 끊긴다. 그 클라이언트에만 번들을 줄 수 있나?(4-1) |
| Dockerfile에서 JDK 안의 `cacerts`에 `keytool -importcert` · 레포에 커밋한 cacerts 사본 | 올리면 사라지거나, 사본이 옛 목록에 얼어붙는다. 빌드마다 그 이미지의 cacerts에서 만드나?(4-1 · 8) |
| `com.sun.security.enableAIAcaIssuers=true` | 상대가 빠뜨린 중간을 내 쪽에서 메우나? 상대에게 고쳐 달라고 했나?(3-1) |
| 요청마다 `HttpClient` · `SSLContext`를 새로 만든다 | 세션 캐시도 새로 생겨 재개가 없다. 빈 하나로 재사용하면?(5-3) |
| nginx `proxy_pass https://…`만 있다 | 뒤쪽 인증서를 검사하지 않는다(기본 off). 그 구간을 믿을 수 있나?(6) |
| 인증서 교체 확인이 "브라우저로 열어 봄"뿐 · 만료 감시가 없다 | 브라우저는 빠진 중간을 메울 수 있다. reload · 재시작을 했나? `s_client`로 사슬을 보고, 리프 · 중간에 `-checkend`를 거나?(8) |

### 핵심 정리 (복습용)

1. 검증은 **서버가 보낸 사슬(리프 + 중간)**을 **클라이언트가 가진 루트**까지 잇는 일이다. curl과 자바는 신뢰 저장소가 달라(OS 묶음 · cacerts) 같은 서버에 다른 답을 낼 수 있다.
2. `PKIX path building failed`는 중간 빠짐 · 자체 서명 · 모르는 루트를 가르지 못한다. openssl 번호와 사슬의 마지막 `i:`로 가르고, 중간 빠짐은 서버가 고친다. 자바의 AIA는 기본으로 꺼져 있다.
3. 이름은 SAN으로 맞춘다. SAN이 없으면 curl · 자바는 CN을 썼지만 RFC 9525는 금지하고 브라우저는 거절한다. 날짜 오류는 `certificate_expired` · `bad_certificate`로 갈린다.
4. `-Djavax.net.ssl.trustStore`는 JVM 전체의 cacerts를 **바꾼다**. 내부 루트는 빌드 때 만든 cacerts 사본이나 SSL bundle로 더한다. `trust-all` · `-k`는 중간자를 막는 장치를 끈다. 바꾼 뒤에는 reload · 재시작하고 `s_client`로 사슬을 본다.
5. TLS 1.2는 2왕복, 1.3은 1왕복이다. 자바는 같은 `SSLContext`면 host를 `null`로 줘도 저절로 재개한다(외부 호출 노트 5절의 두 줄이 모두 재개였다). 1.3 재개는 키 교환을 다시 해서 덜 줄어든다(회차별 p50, 전체의 0.57 ~ 0.62배. 1.2는 0.34 ~ 0.39배).

### 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것 | 언제 볼까 |
| --- | --- |
| OCSP · CRL (폐기 확인), OCSP 스테이플링 | 만료 전에 폐기된 인증서를 막아야 할 때 |
| CT (Certificate Transparency) | 내 도메인으로 몰래 발급된 인증서를 찾을 때 |
| HSTS | 웹 서비스의 첫 http 요청을 막을 때 |
| 인증서 고정 (pinning) | 모바일 앱이 특정 키만 믿게 할 때. 교체 사고가 잦다 |
| ACME (Let's Encrypt · Caddy 자동 HTTPS) | 공개 도메인 인증서를 자동 발급할 때 → [기초 13](../basics/13-scale.md#3-앞에-서는-것--리버스-프록시--로드밸런서--api-게이트웨이) |
| 암호 스위트 · 키 공유 그룹 | 보안 점검에서 지적받을 때. 이 openssl은 1.3에서 `X25519MLKEM768`을 골랐다 |
| 0-RTT (TLS 1.3 early data) | 재개 연결의 첫 왕복까지 없애고 싶을 때. 멱등 요청만 |
| JKS · PKCS12 · PEM 변환 | 받은 인증서 파일 형식이 맞지 않을 때 |
| 앱이 직접 받는 HTTPS (`server.ssl.*`) | nginx 없이 앱이 HTTPS를 받아야 할 때 |
| 패킷으로 핸드셰이크 보기 | `-msg`로 모자랄 때. 뜨는 법은 [패킷 직접 보기 2절](../packets/concept.md#2-tcpdump-한-줄-읽기)(TLS 장면은 그 노트에 없다) |
| Temurin `USE_SYSTEM_CA_CERTS=1` (OS 묶음 · `/certificates/*crt`를 cacerts에) | 1절의 어긋남을 이미지에서 맞출 때 → runbook 4 |

### 이 노트가 확인하지 못한 것

- **브라우저.** 빠진 중간을 메우는 것, CN만 있는 인증서를 거절하는 것은 알려진 내용으로만 적었다.
- **Spring Boot SSL bundle을 실제 앱에서.** 문서 · jar의 클래스까지만 봤다. 번들이 기본 cacerts를 대신하는지도 돌려 보지 않았다(4-1 표는 추론).
- **실제 네트워크의 왕복 시간.** 5절의 시간 측정은 같은 기계 안이다. 왕복 수에 RTT를 곱한 값은 계산이다.
- **공인 CA의 외부 사이트.** 4-1의 "다른 외부 API가 끊긴다"는 목록 개수까지만 쟀다.
- **Temurin `USE_SYSTEM_CA_CERTS`와 자바 클라이언트 인증서.** 스크립트를 읽었을 뿐 켜 보지 않았고, 7절 mTLS 실험은 curl로만 인증서를 냈다.
- **쿠버네티스 Secret · cert-manager의 자동 갱신.** 마운트된 파일이 바뀌어도 8절에서 신뢰 저장소 파일을 바꿔 본 실험처럼 실행 중인 JVM은 다시 읽지 않을 것으로 보인다. 쿠버네티스에서 돌려 보지는 않았다.
- **JDK가 특정 CA를 불신 처리한 실제 예.** 릴리스 노트로 확인하지 않아 적지 않았다.

**더 보기**: [runbook.md](runbook.md) · 실험 파일 [lab/](lab/) · [TCP 노트](../tcp/concept.md) · [리버스 프록시](../reverse-proxy/concept.md) · [기초 11 보안](../basics/11-security.md)

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)
- 다음: [측정을 믿을 수 있나](../latency/concept.md) — 부모 노트의 다음 노트

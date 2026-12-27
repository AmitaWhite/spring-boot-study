# HTTP/2 · HTTP/3 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-27에 이 맥에서 얻은 출력이다. 18:53 ~ 19:08에 돌렸다(① 18:58, ④ 18:59, ⑤ 19:00 ~ 19:03, Spring Boot 19:04 ~ 19:05, ⑦ 19:06 ~ 19:08). ②만 nc가 요청을 못 받는 경우를 고친 뒤 22:08 ~ 22:09에 다시 돌렸다. 시간 값은 기계와 그날의 부하에 따라 달라진다. **모양**을 본다. 연결이 몇 개인가, 어느 쪽이 몇 배인가, 예외 메시지가 무엇인가.

80칸을 넘는 출력 줄은 끝에 `\`를 붙여 다음 줄로 접었다. 접은 것 말고는 원본 그대로다.

## 목차

- [준비](#준비)
- [파일](#파일)
- [명령](#명령)
- [① 먼저 찍어 보기](#-먼저-찍어-보기)
- [② 어느 버전으로 붙었나](#-어느-버전으로-붙었나)
- [③ 다중화와 연결 수](#-다중화와-연결-수)
- [④ 손실이 있으면](#-손실이-있으면)
- [⑤ HTTP/3](#-http3)
- [⑥ 프록시 뒤에서 · Spring Boot](#-프록시-뒤에서--spring-boot)
- [⑦ 끊김 — RST_STREAM · GOAWAY · 죽이기](#-끊김--rst_stream--goaway--죽이기)
- [⑧ 헤더 · 동시 스트림 상한](#-헤더--동시-스트림-상한)
- [확인 실험](#확인-실험)
- [검증 재실행](#검증-재실행)
- [정리](#정리)

## 준비

- 환경: MacBook Pro 2018(Intel i5-8259U, 4코어, RAM 8GB) · macOS 15.8.3 · OrbStack(Docker 29.8.2, Linux 커널 7.2.12) · nginx 1.31.10(`nginx:alpine`, `--with-http_v2_module` · `--with-http_v3_module`) · Caddy v2.11.4 · 자바 클라이언트 Temurin 21.0.13.1(`eclipse-temurin:21-jdk`, 컨테이너 안) · curl 8.23.0 · nghttp2 1.70.0 · aioquic 1.3.0(컨테이너 안) · 맥 curl 8.7.1 · Spring Boot 3.5.15(Tomcat 10.1.55, JDK 21.0.10). JDK 소스 행 번호는 맥의 21.0.10 `src.zip` 기준이다(컨테이너 이미지에는 `src.zip`이 없다).
- Docker. 이 맥은 OrbStack이다. 로컬에 있던 이미지 `eclipse-temurin:21-jdk` · `nginx:alpine`(1.31.10) · `caddy:2-alpine`(v2.11.4) · `python:3-alpine`을 쓴다. 새로 받은 이미지는 없다.
- `run.sh setup`이 이미지 둘을 **만든다**(apk로 패키지를 받는다, 인터넷 필요).

| 이미지               | 바탕               | apk로 더한 것                                             | 크기             |
| -------------------- | ------------------ | --------------------------------------------------------- | ---------------- |
| `h2-lab-tools:local` | `python:3-alpine`  | `nghttp2`(h2load · nghttp) · `py3-aioquic`(HTTP/3 클라이언트) · `iproute2` · `openssl` · `curl` | 114MB (바탕 47.8MB) |
| `h2-lab-nginx:local` | `nginx:alpine`     | `iproute2-tc`(netem) · `iproute2-ss`(연결 세기)           | 70MB (바탕 69.1MB) |

  왜 받나: alpine `curl`(8.23.0)과 맥 curl(8.7.1)은 HTTP/3 없이 빌드됐다(`curl -V`의 Features에 `HTTP3`가 없다). 그래서 HTTP/3 클라이언트로 aioquic을 받았다. `py3-aioquic`이 alpine의 `python3`(22MiB)와 `py3-cryptography`(3.5MiB)를 같이 끌어와 tools 이미지가 커졌다. `nginx:alpine`에는 `tc` · `ss`가 없다.
- 포트: 맥 `127.0.0.1`의 18440(TCP · UDP) · 18441 · 18442 · 18444(TCP · UDP), Spring Boot 18445. 맥의 8080은 쓰지 않는다. 컨테이너 · 네트워크 · 볼륨 이름은 모두 `h2-lab-`으로 시작한다.
- netem은 `--cap-add NET_ADMIN`을 준 nginx 컨테이너 **자기 `eth0`** 에만 건다. 맥이나 Docker VM의 인터페이스는 건드리지 않는다. 시나리오가 끝나면 `tc qdisc del`로 지운다.
- 인증서는 `setup`이 `openssl req -x509`로 만든 실험용 자체 서명(P-256, 30일, SAN `h2-lab-nginx` · `h2-lab-caddy` · `localhost` · `127.0.0.1`)이다. 볼륨 `h2-lab-certs`에만 있고 레포에는 넣지 않는다. 클라이언트(자바 · curl · aioquic)는 이 인증서를 신뢰 목록에 넣어서 쓴다. 검증을 끄지 않는다. nghttp만 경고(`Certificate verification failed`)를 찍고 계속한다(⑧).
- 명령은 레포 루트에서 친다. fish · zsh 모두 `bash docs/notes/http2/lab/run.sh <시나리오>`로 부른다.

```text
sha256:64f225c374e4ca1cc4c95ada7afb832de8e7fa795df2924830184b63cdf90e5b
sha256:29cf96c11ae51f0ee09fee5f11272c0620decace026767535a8f948520e18fbc
certs: cert.pem key.pem  img: 100  obj: 100
h2-lab-caddy Up 2 seconds
h2-lab-nginx Up 2 seconds
h2-lab-backend Up 2 seconds
```

## 파일

모두 `docs/notes/http2/lab/` 아래에 있다. Spring Boot 앱만 `src/http2/`다.

| 파일                | 하는 일                                                                                         |
| ------------------- | ----------------------------------------------------------------------------------------------- |
| `run.sh`            | 시나리오 실행. 인자 없이 부르면 목록을 찍는다                                                    |
| `nginx.conf`        | 18440(TLS h2 · h1 + QUIC) · 18441(평문 + `http2 on`) · 18442(평문). 로그 형식 `h2lab`            |
| `Caddyfile`         | 18444(TLS, 기본 h1 h2 h3). `/h2c/*` · `/h1/*`를 nginx 18441로 넘긴다                             |
| `backend.py`        | nginx 뒤 HTTP/1.1 백엔드. `/slow?ms=` · `/fast` · `/cut`(본문 1,000바이트 뒤 끊기) · `/echo` · `/inflight` |
| `Fetch.java`        | 자바 21 `HttpClient` 클라이언트. `get` · `many` · `hol` · `multi` · `hdr`, 끝에 `warm`            |
| `h3get.py`          | aioquic HTTP/3 클라이언트. `one` · `many`                                                        |
| `Dockerfile.tools` · `Dockerfile.nginx` | 위 표의 이미지 둘                                                           |
| `src/http2/.../H2cApp.java` | `server.http2.enabled=true`인 Spring Boot. `GET /proto`가 `request.getProtocol()`을 돌려준다 |

`Fetch.java many <url> <h1\|h2> <n> <상한>`의 출력은 `n=개수 limit=상한 total=전체 p50 p99 max {버전/상태=개수}`이다. 시간은 요청 하나를 보낸 때부터 응답 본문을 다 받을 때까지다. 상한(세마포어)에 막혀 기다린 시간은 `many`에서는 빠지고(보낸 뒤부터 잰다) `hol`에서는 들어간다. `warm`을 붙이면 같은 서버의 `/`를 한 번 받은 뒤 시작한다. `total`에 그 한 번은 들어가지 않는다. "nginx가 본 연결 수"는 그 시나리오 동안 nginx 로그에 찍힌 서로 다른 `c=` 수다(`warm` 요청도 들어간다).

## 명령

```bash
bash docs/notes/http2/lab/run.sh setup     # 한 번
bash docs/notes/http2/lab/run.sh first     # ① (약 1분)
bash docs/notes/http2/lab/run.sh version   # ②
bash docs/notes/http2/lab/run.sh hol       # ③
bash docs/notes/http2/lab/run.sh loss      # ④ (약 3분 15초)
bash docs/notes/http2/lab/run.sh h3        # ⑤ (약 3분, UDP 막기에서 61초)
bash docs/notes/http2/lab/run.sh proxy     # ⑥
bash docs/notes/http2/lab/run.sh boot      # ⑥ Spring Boot, 아래 참고
bash docs/notes/http2/lab/run.sh cut       # ⑦
bash docs/notes/http2/lab/run.sh streams   # ⑧
bash docs/notes/http2/lab/run.sh down      # 컨테이너 · 네트워크 · 볼륨 지우기
bash docs/notes/http2/lab/run.sh down images   # 만든 이미지 둘도 지우기
```

`run.sh`가 도는 동안 그 파일을 고치지 않는다. bash는 스크립트를 읽어 가며 돌려서, 고치면 중간에 문법 오류로 멈춘다(이 노트를 만들 때 한 번 겪었다).

## ① 먼저 찍어 보기

2KB 파일 100개. `h1 100 6`은 HTTP/1.1 연결 6개 상한, `h2 100 0`은 HTTP/2 상한 없음, `warm`은 연결을 먼저 맺어 둔 것. 지연 0과 100ms, 3회씩.

```text

== 지연 0ms (nginx 쪽 eth0)
-- h1 100 6 | 1회: n=100 limit=6 total=433ms p50=3ms p99=339ms max=357ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 2회: n=100 limit=6 total=432ms p50=3ms p99=348ms max=364ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 3회: n=100 limit=6 total=446ms p50=3ms p99=360ms max=375ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2 100 0 | 1회: n=100 limit=0 total=728ms p50=614ms p99=695ms max=705ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 2회: n=100 limit=0 total=854ms p50=681ms p99=830ms max=835ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 3회: n=100 limit=0 total=752ms p50=628ms p99=730ms max=749ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 warm | 1회: (warm) n=100 limit=0 total=217ms p50=113ms \
    p99=136ms max=138ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 2회: (warm) n=100 limit=0 total=153ms p50=74ms p99=94ms \
    max=94ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 3회: (warm) n=100 limit=0 total=117ms p50=60ms p99=73ms \
    max=73ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1

== 지연 100ms (nginx 쪽 eth0)
-- h1 100 6 | 1회: n=100 limit=6 total=2473ms p50=106ms p99=735ms max=754ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 2회: n=100 limit=6 total=2342ms p50=106ms p99=608ms max=624ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 3회: n=100 limit=6 total=2346ms p50=104ms p99=652ms max=669ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2 100 0 | 1회: n=100 limit=0 total=1034ms p50=854ms p99=977ms \
    max=1008ms {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 2회: n=100 limit=0 total=981ms p50=837ms p99=952ms max=954ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 3회: n=100 limit=0 total=1024ms p50=859ms p99=971ms max=978ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 warm | 1회: (warm) n=100 limit=0 total=617ms p50=398ms \
    p99=588ms max=590ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 2회: (warm) n=100 limit=0 total=523ms p50=404ms \
    p99=495ms max=495ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 3회: (warm) n=100 limit=0 total=615ms p50=409ms \
    p99=581ms max=581ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
```

## ② 어느 버전으로 붙었나

1회차 출력이다. 2 · 3회차는 nginx 연결 번호(`c=`)만 달랐다.

```text

== curl --http1.1 / --http2 (TLS 18440)
-- curl --http1.1
* ALPN: curl offers http/1.1
* ALPN: server accepted http/1.1
* using HTTP/1.x
> GET / HTTP/1.1
< HTTP/1.1 200 OK
-- curl --http2
* ALPN: curl offers h2,http/1.1
* ALPN: server accepted h2
* using HTTP/2
> GET / HTTP/2
< HTTP/2 200

== openssl s_client -alpn
-- 제안: h2
ALPN protocol: h2
Verify return code: 0 (ok)
-- 제안: http/1.1
ALPN protocol: http/1.1
Verify return code: 0 (ok)
-- 제안: none
No ALPN negotiated
Verify return code: 0 (ok)

== Java HttpClient (TLS)
-- h1
version=HTTP_1_1 status=200 body=hello
-- h2
version=HTTP_2 status=200 body=hello

== nginx 로그
c=55 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=56 r=1 HTTP/2.0 h2="h2" h3="" "GET / HTTP/2.0" 200 6 rt=0.000

== 평문(h2c): 18441 은 http2 on, 18442 는 아님
-- 18441 curl --http1.1: 1.1 200
-- 18441 curl --http2: 1.1 200
-- 18441 curl --http2-prior-knowledge: 2 200
-- 18442 curl --http1.1: 1.1 200
-- 18442 curl --http2: 1.1 200
-- 18442 curl --http2-prior-knowledge: 0 000
실패(exit 16)
-- 18441 Java h2(평문): version=HTTP_1_1 status=200 body=hello
-- 18442 Java h2(평문): version=HTTP_1_1 status=200 body=hello

== curl --http2 평문이 보낸 헤더
> GET / HTTP/1.1
> Host: h2-lab-nginx:18441
> User-Agent: curl/8.23.0
> Accept: */*
> Upgrade: h2c
> HTTP2-Settings: AAMAAABkAAQAAQAAAAIAAAAA
> Connection: Upgrade, HTTP2-Settings
>

== Java h2 가 평문에서 보내는 요청 (nc 로 받아 본다)
GET / HTTP/1.1
Connection: Upgrade, HTTP2-Settings
Host: h2-lab-nc:18449
HTTP2-Settings: AAEAAEAAAAIAAAAAAAMAAAAAAAQBAAAAAAUAAEAAAAYABgAA
Upgrade: h2c
User-Agent: Java-http-client/21.0.13.1


== nginx 로그
c=57 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=58 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=59 r=1 HTTP/2.0 h2="h2c" h3="" "GET / HTTP/2.0" 200 6 rt=0.000
c=60 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=61 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=62 r=1 - h2="" h3="" "PRI * HTTP/2.0" 400 158 rt=0.002
c=63 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=64 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
c=65 r=1 HTTP/1.1 h2="" h3="" "GET / HTTP/1.1" 200 6 rt=0.000
```

마지막 nginx 로그 9줄은 평문 실험의 순서대로다. curl 6번(18441 · 18442 각각 `--http1.1` · `--http2` · `--http2-prior-knowledge`), 자바 2번(18441 · 18442), 헤더를 보려고 다시 부른 `curl -v --http2` 1번. `PRI * HTTP/2.0 400`은 http2를 켜지 않은 18442에 사전 지식으로 붙은 줄이다. nc 앞의 자바 예외는 버렸다. nc는 요청을 받기만 하고 답하지 않고 닫는다.

## ③ 다중화와 연결 수

3회 출력이다.

```text
### 1회
== h1: 느린 요청(2초) 6개 + 0.2초 뒤 빠른 요청 1개, 연결 6개 상한 \
    (브라우저처럼)
fast   HTTP_1_1 2140ms (보낸 시각 338ms)
slow0  HTTP_1_1 2329ms (보낸 시각 136ms)
slow1  HTTP_1_1 2329ms (보낸 시각 136ms)
slow2  HTTP_1_1 2329ms (보낸 시각 136ms)
slow3  HTTP_1_1 2329ms (보낸 시각 136ms)
slow4  HTTP_1_1 2328ms (보낸 시각 137ms)
slow5  HTTP_1_1 2328ms (보낸 시각 137ms)
  nginx가 본 연결 수: 6
      7 HTTP/1.1

== h2: 같은 7개를 연결 하나에 (상한 없음, 연결을 먼저 맺어 둠)
(warm) fast   HTTP_2 5ms (보낸 시각 764ms)
slow0  HTTP_2 2009ms (보낸 시각 560ms)
slow1  HTTP_2 2006ms (보낸 시각 561ms)
slow2  HTTP_2 2009ms (보낸 시각 561ms)
slow3  HTTP_2 2009ms (보낸 시각 562ms)
slow4  HTTP_2 2011ms (보낸 시각 562ms)
slow5  HTTP_2 2009ms (보낸 시각 564ms)
  nginx가 본 연결 수: 1
      8 HTTP/2.0

== h1: Java 에 상한 없이
fast   HTTP_1_1 149ms (보낸 시각 332ms)
slow0  HTTP_1_1 2325ms (보낸 시각 128ms)
slow1  HTTP_1_1 2325ms (보낸 시각 128ms)
slow2  HTTP_1_1 2324ms (보낸 시각 128ms)
slow3  HTTP_1_1 2321ms (보낸 시각 129ms)
slow4  HTTP_1_1 2325ms (보낸 시각 129ms)
slow5  HTTP_1_1 2321ms (보낸 시각 129ms)
  nginx가 본 연결 수: 7
      7 HTTP/1.1
### 2회
== h1: 느린 요청(2초) 6개 + 0.2초 뒤 빠른 요청 1개, 연결 6개 상한 \
    (브라우저처럼)
fast   HTTP_1_1 2144ms (보낸 시각 331ms)
slow0  HTTP_1_1 2336ms (보낸 시각 129ms)
slow1  HTTP_1_1 2336ms (보낸 시각 129ms)
slow2  HTTP_1_1 2336ms (보낸 시각 129ms)
slow3  HTTP_1_1 2335ms (보낸 시각 130ms)
slow4  HTTP_1_1 2335ms (보낸 시각 130ms)
slow5  HTTP_1_1 2336ms (보낸 시각 130ms)
  nginx가 본 연결 수: 6
      7 HTTP/1.1

== h2: 같은 7개를 연결 하나에 (상한 없음, 연결을 먼저 맺어 둠)
(warm) fast   HTTP_2 8ms (보낸 시각 696ms)
slow0  HTTP_2 2018ms (보낸 시각 491ms)
slow1  HTTP_2 2012ms (보낸 시각 491ms)
slow2  HTTP_2 2015ms (보낸 시각 492ms)
slow3  HTTP_2 2010ms (보낸 시각 494ms)
slow4  HTTP_2 2017ms (보낸 시각 493ms)
slow5  HTTP_2 2016ms (보낸 시각 494ms)
  nginx가 본 연결 수: 1
      8 HTTP/2.0

== h1: Java 에 상한 없이
fast   HTTP_1_1 107ms (보낸 시각 344ms)
slow0  HTTP_1_1 2294ms (보낸 시각 131ms)
slow1  HTTP_1_1 2296ms (보낸 시각 131ms)
slow2  HTTP_1_1 2296ms (보낸 시각 131ms)
slow3  HTTP_1_1 2296ms (보낸 시각 132ms)
slow4  HTTP_1_1 2292ms (보낸 시각 132ms)
slow5  HTTP_1_1 2295ms (보낸 시각 132ms)
  nginx가 본 연결 수: 7
      7 HTTP/1.1
### 3회
== h1: 느린 요청(2초) 6개 + 0.2초 뒤 빠른 요청 1개, 연결 6개 상한 \
    (브라우저처럼)
fast   HTTP_1_1 2167ms (보낸 시각 337ms)
slow0  HTTP_1_1 2358ms (보낸 시각 134ms)
slow1  HTTP_1_1 2358ms (보낸 시각 134ms)
slow2  HTTP_1_1 2357ms (보낸 시각 135ms)
slow3  HTTP_1_1 2359ms (보낸 시각 135ms)
slow4  HTTP_1_1 2357ms (보낸 시각 135ms)
slow5  HTTP_1_1 2355ms (보낸 시각 136ms)
  nginx가 본 연결 수: 6
      7 HTTP/1.1

== h2: 같은 7개를 연결 하나에 (상한 없음, 연결을 먼저 맺어 둠)
(warm) fast   HTTP_2 4ms (보낸 시각 634ms)
slow0  HTTP_2 2007ms (보낸 시각 426ms)
slow1  HTTP_2 2006ms (보낸 시각 427ms)
slow2  HTTP_2 2008ms (보낸 시각 428ms)
slow3  HTTP_2 2008ms (보낸 시각 429ms)
slow4  HTTP_2 2009ms (보낸 시각 430ms)
slow5  HTTP_2 2008ms (보낸 시각 432ms)
  nginx가 본 연결 수: 1
      8 HTTP/2.0

== h1: Java 에 상한 없이
fast   HTTP_1_1 147ms (보낸 시각 339ms)
slow0  HTTP_1_1 2330ms (보낸 시각 135ms)
slow1  HTTP_1_1 2327ms (보낸 시각 135ms)
slow2  HTTP_1_1 2326ms (보낸 시각 135ms)
slow3  HTTP_1_1 2327ms (보낸 시각 135ms)
slow4  HTTP_1_1 2328ms (보낸 시각 136ms)
slow5  HTTP_1_1 2328ms (보낸 시각 136ms)
  nginx가 본 연결 수: 7
      7 HTTP/1.1
```

## ④ 손실이 있으면

32KB 파일 100개, 지연 20ms에 손실 0 · 1 · 5%. 버전 둘 × 연결 수 둘을 3회씩 잰다(검토를 반영해 22:39 ~ 22:43에 다시 돌린 출력).

| 이름     | `Fetch.java many` 인자 | 연결                          |
| -------- | ---------------------- | ----------------------------- |
| `h1-6`   | `h1 100 6`             | HTTP/1.1 6개(상한 6)          |
| `h2-1`   | `h2 100 0 warm`        | HTTP/2 1개(맺어 둔 뒤)        |
| `h1-1`   | `h1 100 1 warm`        | HTTP/1.1 1개(상한 1, 맺어 둔 뒤) |
| `h2-100` | `h2 100 0`             | HTTP/2 100개(①의 B와 같다)    |

`h1-1` · `h2-100`은 "HTTP 버전 탓인가, 연결 수 탓인가"를 가르는 대조다. 각 줄 아래의 "nginx가 본 연결 수"는 그 회차의 로그를 비우고 센 것이다. 시나리오 전체가 약 3분 15초 걸린다.

```text

== 지연 20ms 손실 0% — 32KB × 100
-- h1-6 1회: n=100 limit=6 total=963ms p50=29ms p99=470ms max=490ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 2회: n=100 limit=6 total=1015ms p50=28ms p99=540ms max=560ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 3회: n=100 limit=6 total=907ms p50=29ms p99=416ms max=432ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2-1 1회: (warm) n=100 limit=0 total=271ms p50=198ms p99=233ms max=234ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 2회: (warm) n=100 limit=0 total=251ms p50=174ms p99=203ms max=204ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 3회: (warm) n=100 limit=0 total=339ms p50=221ms p99=305ms max=306ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h1-1 1회: (warm) n=100 limit=1 total=2779ms p50=27ms p99=30ms max=49ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 2회: (warm) n=100 limit=1 total=2766ms p50=27ms p99=30ms max=50ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 3회: (warm) n=100 limit=1 total=2774ms p50=27ms p99=30ms max=51ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h2-100 1회: n=100 limit=0 total=876ms p50=755ms p99=852ms max=868ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 2회: n=100 limit=0 total=820ms p50=681ms p99=780ms max=783ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 3회: n=100 limit=0 total=853ms p50=712ms p99=797ms max=828ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100

== 지연 20ms 손실 1% — 32KB × 100
-- h1-6 1회: n=100 limit=6 total=1006ms p50=26ms p99=431ms max=510ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 2회: n=100 limit=6 total=1098ms p50=26ms p99=445ms max=530ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 3회: n=100 limit=6 total=1180ms p50=26ms p99=459ms max=583ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2-1 1회: (warm) n=100 limit=0 total=3232ms p50=1675ms p99=3177ms \
    max=3195ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 2회: (warm) n=100 limit=0 total=3364ms p50=1839ms p99=3324ms \
    max=3326ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 3회: (warm) n=100 limit=0 total=261ms p50=186ms p99=225ms max=225ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h1-1 1회: (warm) n=100 limit=1 total=4549ms p50=46ms p99=90ms max=112ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 2회: (warm) n=100 limit=1 total=5282ms p50=48ms p99=89ms max=139ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 3회: (warm) n=100 limit=1 total=4884ms p50=47ms p99=89ms max=298ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h2-100 1회: n=100 limit=0 total=1173ms p50=836ms p99=883ms max=1119ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 2회: n=100 limit=0 total=812ms p50=641ms p99=766ms max=785ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 3회: n=100 limit=0 total=888ms p50=726ms p99=850ms max=859ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100

== 지연 20ms 손실 5% — 32KB × 100
-- h1-6 1회: n=100 limit=6 total=1902ms p50=85ms p99=416ms max=512ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 2회: n=100 limit=6 total=1876ms p50=66ms p99=490ms max=630ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1-6 3회: n=100 limit=6 total=1474ms p50=65ms p99=420ms max=436ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2-1 1회: (warm) n=100 limit=0 total=9970ms p50=5363ms p99=9893ms \
    max=9936ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 2회: (warm) n=100 limit=0 total=6976ms p50=2769ms p99=6895ms \
    max=6937ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2-1 3회: (warm) n=100 limit=0 total=9798ms p50=4773ms p99=9723ms \
    max=9766ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h1-1 1회: (warm) n=100 limit=1 total=11590ms p50=90ms p99=381ms \
    max=670ms {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 2회: (warm) n=100 limit=1 total=11724ms p50=110ms p99=340ms \
    max=380ms {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h1-1 3회: (warm) n=100 limit=1 total=11329ms p50=90ms p99=387ms \
    max=427ms {HTTP_1_1/200=100}
  nginx가 본 연결 수: 1
-- h2-100 1회: n=100 limit=0 total=2385ms p50=664ms p99=1268ms max=2341ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 2회: n=100 limit=0 total=1443ms p50=721ms p99=1232ms max=1443ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2-100 3회: n=100 limit=0 total=1579ms p50=708ms p99=1242ms max=1539ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
```

처음 쓴 회차(18:59, `h1-6` · `h2-1`만)의 전체 시간은 이랬다. 0%: 884 ~ 925ms · 267 ~ 555ms, 1%: 932 ~ 1,045ms · 275 ~ 3,552ms, 5%: 1,430 ~ 2,164ms · 6,454 ~ 9,207ms. 모양은 이번과 같다.

`many`의 시간 잣대: 세마포어 상한을 둔 쪽(`h1-6` · `h1-1`)은 자리를 얻은 뒤부터 요청 하나를 잰다. 상한이 없는 쪽은 요청을 모두 한꺼번에 내보내서, 연결 안에서 기다린 시간까지 들어간다. 그래서 p50 · p99는 쪽끼리 비교하지 않고 `total`만 비교한다.

보내는 쪽 TCP 설정(nginx 컨테이너, 1회 확인):

```text
$ docker exec h2-lab-nginx cat /proc/sys/net/ipv4/tcp_congestion_control \
    /proc/sys/net/ipv4/tcp_slow_start_after_idle
cubic
1
```

## ⑤ HTTP/3

`Alt-Svc` · aioquic 한 번 · UDP 막기는 1회, 손실 비교는 3회. HTTP/2(자바)는 `warm`, HTTP/3(aioquic)은 QUIC 연결이 맺어진 뒤부터 잰다.

```text

== TLS 응답의 Alt-Svc (nginx · Caddy)
HTTP/2 200
alt-svc: h3=":18440"; ma=60
HTTP/2 200
alt-svc: h3=":18444"; ma=2592000

== HTTP/3 로 요청 하나 (aioquic)
alpn=h3
:status: 200
alt-svc: h3=":18440"; ma=60
size=6 took=1ms
alpn=h3
:status: 200
size=14 took=1ms
c=716 r=1 HTTP/3.0 h2="" h3="h3" "GET / HTTP/3.0" 200 6 rt=0.000

== UDP 를 막으면 (nginx eth0 에서 UDP 를 버린다)
-- h3: 실패 61초
-- h2: 2 200 0.009707s

== 지연 20ms 손실 0% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=265ms p50=191ms p99=227ms \
    max=228ms {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=493ms p50=343ms p99=481ms max=482ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=280ms p50=205ms p99=240ms \
    max=241ms {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=502ms p50=347ms p99=489ms max=490ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=274ms p50=199ms p99=241ms \
    max=242ms {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=529ms p50=338ms p99=499ms max=504ms

== 지연 20ms 손실 1% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=2751ms p50=1199ms p99=2700ms \
    max=2720ms {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=4084ms p50=2302ms p99=4062ms max=4062ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=3071ms p50=1871ms p99=3033ms \
    max=3034ms {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=1501ms p50=385ms p99=1477ms max=1478ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=3551ms p50=1899ms p99=3511ms \
    max=3513ms {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=2609ms p50=842ms p99=2592ms max=2593ms

== 지연 20ms 손실 5% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=10396ms p50=5247ms p99=10299ms \
    max=10363ms {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=11136ms p50=10809ms p99=11102ms max=11115ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=8865ms p50=4415ms p99=8807ms \
    max=8829ms {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=10805ms p50=10341ms p99=10787ms max=10787ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=8463ms p50=3778ms p99=8409ms \
    max=8430ms {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=11030ms p50=10610ms p99=11017ms max=11017ms

docs/notes/http2/lab/run.sh: line 313: syntax error near unexpected token \
    `done'
```

UDP 막기는 nginx `eth0`에 `prio` qdisc를 걸고 `u32` 필터로 IP 프로토콜 17(UDP)을 버린다(`run.sh`의 `h3`). "실패 61초"는 aioquic이 핸드셰이크를 기다리다 자기 유휴 시간(`QuicConfiguration`의 기본 60초)을 다 쓰고 `ConnectionError`로 끝난 것이다. 이 출력을 얻은 회차의 `run.sh`에는 `timeout 20`이 붙어 있었는데, 컨테이너의 첫 프로세스(PID 1)로 돈 `timeout`이 파이썬을 끝내지 못했다(`sh -c` 안에서 부르면 5초에 끝났다, 1회 확인). 그래서 지금 `run.sh`에서는 `timeout`을 뺐다. 결과는 같다.

## ⑥ 프록시 뒤에서 · Spring Boot

1회차 출력이다. 2 · 3회차는 nginx 연결 번호만 달랐고, Caddy → nginx 줄은 `r=2` · `r=3`이었다(Caddy가 위로 맺은 연결을 다시 썼다).

```text

== nginx(h2) → 백엔드: proxy_http_version 기본
backend saw HTTP/1.1
Host: backend
user-agent: curl/8.23.0
accept: */*

== nginx → 위(upstream)도 HTTP/2: proxy_http_version 2
upstream saw HTTP/2.0

== grpc_pass (위가 h2c)
grpc-like via HTTP/2.0

== Caddy reverse_proxy: h2c:// 와 http://
upstream saw HTTP/2.0
upstream saw HTTP/1.1

== nginx 로그
c=42 r=1 HTTP/2.0 h2="h2c" h3="" "GET /up2/x HTTP/2.0" 200 22 rt=0.000
c=40 r=1 HTTP/2.0 h2="h2" h3="" "GET /up2/x HTTP/2.0" 200 22 rt=0.001
c=45 r=1 HTTP/2.0 h2="h2c" h3="" "GET /grpc HTTP/2.0" 200 23 rt=0.000
c=43 r=1 HTTP/2.0 h2="h2" h3="" "GET /grpc HTTP/2.0" 200 23 rt=0.000
c=46 r=1 HTTP/2.0 h2="h2c" h3="" "GET /h2c/x HTTP/2.0" 200 22 rt=0.000
c=47 r=1 HTTP/1.1 h2="" h3="" "GET /h1/x HTTP/1.1" 200 22 rt=0.000
```

Spring Boot는 다른 터미널에서 띄워 둔 뒤 `boot`를 부른다. 끈 상태는 `-Pargs='--server.http2.enabled=false'`로 띄운다. 켠 상태 3회 · 끈 상태 3회를 돌렸고, 회차마다 같았다. 아래는 각 1회차다. Gradle은 JAVA_HOME 17로 띄우고 앱은 툴체인 JDK 21로 돈다(레포 규칙, fish · zsh 공용 `env` 형태는 [컨테이너 JVM 런북 0절](../container-jvm/runbook.md#0-준비)).

```bash
./gradlew -q --offline http2Lab                # 켠 상태 (기본)
./gradlew -q --offline http2Lab -Pargs='--server.http2.enabled=false'
```

```text
##### server.http2.enabled=on
### 1회

== 맥 curl → Spring Boot(Tomcat)
-- curl --http1.1: tomcat saw HTTP/1.1[1.1]
-- curl --http2: tomcat saw HTTP/2.0[2]
-- curl --http2-prior-knowledge: tomcat saw HTTP/2.0[2]
< HTTP/1.1 101
< HTTP/2 200

== Java HttpClient(컨테이너) → host.docker.internal:18445
-- h1: version=HTTP_1_1 status=200 body=tomcat saw HTTP/1.1
-- h2: version=HTTP_2 status=200 body=tomcat saw HTTP/2.0
##### server.http2.enabled=off
### 1회

== 맥 curl → Spring Boot(Tomcat)
-- curl --http1.1: tomcat saw HTTP/1.1[1.1]
-- curl --http2: tomcat saw HTTP/1.1[1.1]
-- curl --http2-prior-knowledge: curl: (16) Error in the HTTP2 framing \
    layer[0]
< HTTP/1.1 200

== Java HttpClient(컨테이너) → host.docker.internal:18445
-- h1: version=HTTP_1_1 status=200 body=tomcat saw HTTP/1.1
-- h2: version=HTTP_1_1 status=200 body=tomcat saw HTTP/1.1
```

## ⑦ 끊김 — RST_STREAM · GOAWAY · 죽이기

`/cut`은 `Content-Length: 100000`을 보내고 본문 1,000바이트 뒤에 연결을 끊는다. reload · kill은 백엔드에 느린 요청 5개가 다 들어온 것(`/inflight`)을 확인하고 0.5초 뒤에 한다. 1회차 출력이다.

```text

== h1: 느린 요청(1초) 3개 + 중간에 끊기는 요청 1개
cut    예외 600ms java.io.IOException: fixed content-length: 100000, bytes \
    received: 1000 <- java.io.EOFException: EOF reached while reading
slow0  HTTP_1_1 200 1286ms
slow1  HTTP_1_1 200 1276ms
slow2  HTTP_1_1 200 1275ms

== h2: 같은 4개를 연결 하나에 (연결을 먼저 맺어 둠)
(warm) cut    예외 1007ms java.io.IOException: Received RST_STREAM: \
    Internal error
slow0  HTTP_2 200 1016ms
slow1  HTTP_2 200 1011ms
slow2  HTTP_2 200 1013ms
  nginx가 본 연결 수: 1

== nghttp: 느린 요청(3초) 하나가 도는 동안 nginx reload — 받은 프레임
[  1.043] recv GOAWAY frame <length=8, flags=0x00, stream_id=0>
          (last_stream_id=1, error_code=NO_ERROR(0x00), opaque_data(0)=[])
[  3.021] recv (stream_id=1) :status: 200
[  3.022] recv HEADERS frame <length=72, flags=0x04, stream_id=1>
[  3.022] recv DATA frame <length=5, flags=0x01, stream_id=1>

== h2: 느린 요청(4초) 5개가 도는 동안 nginx reload
  (reload 보냄)
(warm) slow0  HTTP_2 200 4010ms
slow1  HTTP_2 200 4009ms
slow2  HTTP_2 200 4011ms
slow3  HTTP_2 200 4014ms
slow4  HTTP_2 200 4013ms
  nginx가 본 연결 수: 1
      6 HTTP/2.0

== h1: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
  (kill 보냄)
slow0  예외 1034ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow1  예외 1021ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow2  예외 1022ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow3  예외 1021ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow4  예외 1020ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException

== h2: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
  (kill 보냄)
(warm) slow0  예외 755ms java.io.EOFException: EOF reached while reading
slow1  예외 754ms java.io.EOFException: EOF reached while reading
slow2  예외 755ms java.io.EOFException: EOF reached while reading
slow3  예외 756ms java.io.EOFException: EOF reached while reading
slow4  예외 757ms java.io.EOFException: EOF reached while reading
```

2 · 3회차에서 달랐던 것은 시간뿐이다. 회차별 예외 시각은 이렇다.

```text
### 2회
== h1: 느린 요청(1초) 3개 + 중간에 끊기는 요청 1개
cut    예외 605ms java.io.IOException: fixed content-length: 100000, bytes \
    received: 1000 <- java.io.EOFException: EOF reached while reading
slow0  HTTP_1_1 200 1300ms
slow1  HTTP_1_1 200 1288ms
slow2  HTTP_1_1 200 1288ms
== h2: 같은 4개를 연결 하나에 (연결을 먼저 맺어 둠)
(warm) cut    예외 1006ms java.io.IOException: Received RST_STREAM: \
    Internal error
slow0  HTTP_2 200 1012ms
slow1  HTTP_2 200 1011ms
slow2  HTTP_2 200 1013ms
== nghttp: 느린 요청(3초) 하나가 도는 동안 nginx reload — 받은 프레임
          (last_stream_id=1, error_code=NO_ERROR(0x00), opaque_data(0)=[])
== h2: 느린 요청(4초) 5개가 도는 동안 nginx reload
(warm) slow0  HTTP_2 200 4009ms
slow1  HTTP_2 200 4008ms
slow2  HTTP_2 200 4015ms
slow3  HTTP_2 200 4008ms
slow4  HTTP_2 200 4012ms
== h1: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
slow0  예외 1112ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow1  예외 1098ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow2  예외 1097ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow3  예외 1097ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow4  예외 1096ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
== h2: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
(warm) slow0  예외 812ms java.io.EOFException: EOF reached while reading
slow1  예외 810ms java.io.EOFException: EOF reached while reading
slow2  예외 811ms java.io.EOFException: EOF reached while reading
slow3  예외 813ms java.io.EOFException: EOF reached while reading
slow4  예외 812ms java.io.EOFException: EOF reached while reading
### 3회
== h1: 느린 요청(1초) 3개 + 중간에 끊기는 요청 1개
cut    예외 656ms java.io.IOException: fixed content-length: 100000, bytes \
    received: 1000 <- java.io.EOFException: EOF reached while reading
slow0  HTTP_1_1 200 1348ms
slow1  HTTP_1_1 200 1335ms
slow2  HTTP_1_1 200 1335ms
== h2: 같은 4개를 연결 하나에 (연결을 먼저 맺어 둠)
(warm) cut    예외 1007ms java.io.IOException: Received RST_STREAM: \
    Internal error
slow0  HTTP_2 200 1016ms
slow1  HTTP_2 200 1011ms
slow2  HTTP_2 200 1015ms
== nghttp: 느린 요청(3초) 하나가 도는 동안 nginx reload — 받은 프레임
          (last_stream_id=1, error_code=NO_ERROR(0x00), opaque_data(0)=[])
== h2: 느린 요청(4초) 5개가 도는 동안 nginx reload
(warm) slow0  HTTP_2 200 4013ms
slow1  HTTP_2 200 4012ms
slow2  HTTP_2 200 4016ms
slow3  HTTP_2 200 4012ms
slow4  HTTP_2 200 4016ms
== h1: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
slow0  예외 1110ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow1  예외 1099ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow2  예외 1099ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow3  예외 1099ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow4  예외 1097ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
== h2: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
(warm) slow0  예외 847ms java.io.EOFException: EOF reached while reading
slow1  예외 845ms java.io.EOFException: EOF reached while reading
slow2  예외 846ms java.io.EOFException: EOF reached while reading
slow3  예외 847ms java.io.EOFException: EOF reached while reading
slow4  예외 846ms java.io.EOFException: EOF reached while reading
```

## ⑧ 헤더 · 동시 스트림 상한

1회차 출력이다. 2 · 3회차는 nghttp의 시각(`[  0.0xx]`)과 시간 값만 달랐다. nghttp의 `recv SETTINGS`와 `send HEADERS`처럼 서로 다른 방향의 줄은 순서가 회차마다 바뀔 수 있다(검토 때 다시 돌린 회차에서는 반대였다). 300개의 `200=128` · `예외 … =172`는 3회 같았다.

```text

== nghttp -nv: 클라이언트가 보낸 HEADERS 와 서버가 보낸 SETTINGS
[  0.021] send HEADERS frame <length=49, flags=0x05, stream_id=1>
          ; END_STREAM | END_HEADERS
          :method: GET
          :path: /
          :scheme: https
          :authority: h2-lab-nginx:18440
          priority: u=3
          accept: */*
          accept-encoding: gzip, deflate
          user-agent: nghttp2/1.70.0
[  0.021] recv SETTINGS frame <length=24, flags=0x00, stream_id=0>
          (niv=4)
          [SETTINGS_MAX_CONCURRENT_STREAMS(0x03):128]
          [SETTINGS_INITIAL_WINDOW_SIZE(0x04):65536]
          [SETTINGS_MAX_FRAME_SIZE(0x05):16777215]
          [SETTINGS_NO_RFC7540_PRIORITIES(0x09):1]

== HTTP/2 요청에 connection 헤더를 넣으면 (nghttp · Java)
[  0.019] recv (stream_id=1) :status: 400
java.lang.IllegalArgumentException: restricted header name: "Connection"

== Java h2, 느린 요청(1초) 100개를 한꺼번에
(warm) n=100 limit=0 total=1095ms p50=1033ms p99=1040ms max=1041ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
    101 HTTP/2.0

== Java h2, 느린 요청(1초) 300개를 한꺼번에
(warm) n=300 limit=0 total=1109ms p50=1032ms p99=1060ms max=1060ms \
    {HTTP_2/200=128, 예외 too many concurrent streams=172}
  nginx가 본 연결 수: 1
    129 HTTP/2.0
```

```text
### 2회
[  0.016] recv (stream_id=1) :status: 400
(warm) n=100 limit=0 total=1089ms p50=1035ms p99=1049ms max=1050ms \
    {HTTP_2/200=100}
(warm) n=300 limit=0 total=1111ms p50=1037ms p99=1063ms max=1063ms \
    {HTTP_2/200=128, 예외 too many concurrent streams=172}
### 3회
[  0.020] recv (stream_id=1) :status: 400
(warm) n=100 limit=0 total=1084ms p50=1021ms p99=1037ms max=1038ms \
    {HTTP_2/200=100}
(warm) n=300 limit=0 total=1097ms p50=1022ms p99=1042ms max=1042ms \
    {HTTP_2/200=128, 예외 too many concurrent streams=172}
```

## 확인 실험

**curl은 연결 하나로 보낸다.** ①의 B와 같은 상황(연결 없이 100개 한꺼번에)을 curl로. `%{num_connects}`는 그 전송이 새로 맺은 연결 수다. 3회 같았다.

```bash
docker run --rm --network h2-lab-net -v h2-lab-certs:/certs:ro \
  h2-lab-tools:local sh -c 'curl -s --parallel --parallel-max 100 --http2 \
  --cacert /certs/cert.pem -o /dev/null -w "%{num_connects}\n" \
  "https://h2-lab-nginx:18440/img/[0-99].bin"' | sort | uniq -c
```

```text
     99 0
      1 1
```

**자바 HTTP/1.1을 상한 없이 — 연결 수.** ③의 "상한 없이"를 100개로. 3회.

```bash
docker run --rm --network h2-lab-net -v h2-lab-certs:/certs:ro \
  -v "$PWD/docs/notes/http2/lab":/lab:ro eclipse-temurin:21-jdk \
  java /lab/Fetch.java many 'https://h2-lab-nginx:18440/img/{i}.bin' h1 100 0
```

```text
n=100 limit=0 total=674ms p50=538ms p99=636ms max=651ms {HTTP_1_1/200=100}
n=100 limit=0 total=617ms p50=496ms p99=593ms max=612ms {HTTP_1_1/200=100}
n=100 limit=0 total=630ms p50=498ms p99=598ms max=628ms {HTTP_1_1/200=100}
```

nginx가 본 연결 수는 3회 모두 100이었다(시작 전 로그를 비우고 `c=`를 셌다).

**h2load `--h3`는 이 빌드에서 안 된다.** alpine `nghttp2` 1.70.0의 h2load는 `--h3` 옵션을 보여 주지만 ngtcp2 없이 빌드돼 요청이 모두 실패했다.

```text
requests: 2 total, 0 started, 0 done, 0 succeeded, 2 failed, 2 errored, \
    0 timeout
```

**동시 수에 상한을 두면 — concept 할 수 있다 4번.** `run.sh` 302행 `streams`의 `jfetch many … h2 "$n" 0 warm`에서 `0`을 서버 값(128)보다 작은 100으로 바꿔 `run.sh streams`를 1회 돌리고 되돌렸다(22:45). 300개 줄만 옮긴다.

```text
== Java h2, 느린 요청(1초) 300개를 한꺼번에
(warm) n=300 limit=100 total=3182ms p50=1043ms p99=1054ms max=1056ms \
    {HTTP_2/200=300}
  nginx가 본 연결 수: 1
```

실패 0이다. 앞서 128로 준 2회도 300개 모두 `HTTP_2/200`(3,147 · 3,150ms)이었다. 다만 128은 서버 값에 딱 맞춘 것이라, concept 8-3은 넉넉히 작게 두라고 적는다.

**HTTP/1.1에서 죽였을 때 `ConnectException`인 이유(⑦).** `-Djdk.httpclient.HttpClient.log=requests,errors`를 켜고 HTTP/1.1 요청 2개로 1회 돌렸다. 끊긴 순간 `ConnectionExpiredException`(원인 `HTTP/1.1 header parser received no bytes` ← `EOFException`)이 찍히고, 마지막에 자바 코드가 받은 예외는 `ConnectException`이었다. `HttpClient`가 끊긴 GET을 새 연결로 다시 보내려다 연결을 못 한 것으로 읽는다. 다시 보낸 요청 줄(`REQUEST:`)은 로그에 두 번째로 찍히지 않았다(연결 전에 실패해서로 보인다). 추론이다.

```text
INFO: REQUEST: https://h2-lab-nginx:18440/slow?ms=4000 GET
INFO: REQUEST: https://h2-lab-nginx:18440/slow?ms=4000 GET
INFO: ERROR: HTTP/1 read subscriber recorded error: ... GET - \
    jdk.internal.net.http.common.ConnectionExpiredException: subscription is \
    finished
Caused by: java.io.IOException: HTTP/1.1 header parser received no bytes
Caused by: java.io.EOFException: EOF reached while reading
slow1  예외 1164ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
slow0  예외 1178ms java.net.ConnectException <- \
    java.nio.channels.ClosedChannelException
```

**처음 잘못 잰 것 — 백엔드 대기열 5.** 처음 ⑧을 돌렸을 때 1초 요청 100개가 8.6초(p50 1,021ms, max 8,625ms) 걸렸다. HTTP/2 문제가 아니었다. 파이썬 `ThreadingHTTPServer`의 `listen` 대기열 기본값이 5라서, nginx가 위로 한꺼번에 연 연결 100개가 SYN 재전송(1초 · 3초 …)으로 밀렸다([TCP 노트 4절](../tcp/concept.md#4-서버가-accept를-미루면)의 그 장면). `request_queue_size = 1024`로 고친 뒤 1.1초가 됐다. 위 출력은 모두 고친 뒤다.

**처음 잘못 잰 것 — 동시 상한을 HTTP/2에도 건 것.** 처음에는 HTTP/2에도 세마포어 6을 걸었다. 그러자 연결이 6개 생겼고(①의 B와 같은 이유), `/fast`도 2초를 기다렸다. 브라우저의 "6개"는 HTTP/1.1의 **연결** 수 상한이지 HTTP/2 스트림 상한이 아니다. 그래서 ③의 HTTP/2는 상한 없이 `warm`으로 잰다.

## 검증 재실행

노트를 다 쓴 뒤(22:12 ~ 22:22) 모든 시나리오를 한 번 더 돌렸다(① · ④ · ⑤는 안에서 3회씩). 줄이려고 `p50`과 일부 줄을 뺐다. ②는 curl · 자바의 `Upgrade: h2c` 두 줄이 그대로 나왔다. 위 원본과 다른 점은 셋이다. ③의 HTTP/1.1 `/fast`가 2,184ms로 위 범위(2,140 ~ 2,167ms)보다 조금 길었다. ④의 HTTP/1.1 5%가 1,665 ~ 2,296ms였다. ⑤의 손실 5% 1회차에서 **HTTP/3(9,482ms)가 HTTP/2(10,231ms)보다 빨랐다**. 2 · 3회차는 다시 HTTP/2가 빨랐다. 모양(연결 수, 어느 쪽이 몇 배, 예외 메시지)은 같았다.

**PR 점검 때 메인 세션이 다시 돌린 ①(따로 뽑은 worktree, 1회 안에서 3회).** 지연 0에서 A(HTTP/1.1, 연결 6개) 567 · 435 · 418ms, C(HTTP/2, 맺어 두고) 124 · 115 · 105ms. concept 1절 표의 범위는 이 값까지 넣었다.

**검토 때 다시 돌린 회차(같은 날, 검토자가 돌림)에서 범위를 벗어난 값.** ⑤ 시나리오의 손실 5% 2회차에 HTTP/2(연결 1개)가 **3,707ms**였다(p50 231ms). ④ · ⑤의 범위(6,454 ~ 10,396ms)보다 훨씬 짧다. 연결 1개는 어느 패킷을 잃느냐에 따라 크게 흔들린다. 같은 회차의 HTTP/3는 11.6 ~ 12.5초로 3회 모두 HTTP/2보다 느렸다. 같은 검토에서 ④의 대조(`h1 100 1 warm` · `h2 100 0`)를 손실 5%로 1회씩 재어 10,747ms · 1,917ms를 얻었고, 그래서 ④에 대조를 넣었다.

```text
### first
== 지연 0ms (nginx 쪽 eth0)
-- h1 100 6 | 1회: n=100 limit=6 total=445ms p99=361ms max=379ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 2회: n=100 limit=6 total=398ms p99=317ms max=333ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 3회: n=100 limit=6 total=396ms p99=313ms max=328ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2 100 0 | 1회: n=100 limit=0 total=734ms p99=717ms max=727ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 2회: n=100 limit=0 total=786ms p99=762ms max=786ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 3회: n=100 limit=0 total=758ms p99=731ms max=751ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 warm | 1회: (warm) n=100 limit=0 total=119ms p99=79ms max=80ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 2회: (warm) n=100 limit=0 total=119ms p99=74ms max=76ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 3회: (warm) n=100 limit=0 total=121ms p99=83ms max=83ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 1
== 지연 100ms (nginx 쪽 eth0)
-- h1 100 6 | 1회: n=100 limit=6 total=2462ms p99=722ms max=738ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 2회: n=100 limit=6 total=2349ms p99=612ms max=627ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h1 100 6 | 3회: n=100 limit=6 total=2333ms p99=596ms max=611ms \
    {HTTP_1_1/200=100}
  nginx가 본 연결 수: 6
-- h2 100 0 | 1회: n=100 limit=0 total=1038ms p99=1004ms max=1008ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 2회: n=100 limit=0 total=1084ms p99=1038ms max=1046ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 | 3회: n=100 limit=0 total=988ms p99=957ms max=963ms \
    {HTTP_2/200=100}
  nginx가 본 연결 수: 100
-- h2 100 0 warm | 1회: (warm) n=100 limit=0 total=511ms p99=477ms \
    max=477ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 2회: (warm) n=100 limit=0 total=516ms p99=483ms \
    max=483ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
-- h2 100 0 warm | 3회: (warm) n=100 limit=0 total=536ms p99=489ms \
    max=493ms {HTTP_2/200=100}
  nginx가 본 연결 수: 1
### hol
== h1: 느린 요청(2초) 6개 + 0.2초 뒤 빠른 요청 1개, 연결 6개 상한 \
    (브라우저처럼)
fast   HTTP_1_1 2184ms (보낸 시각 335ms)
  nginx가 본 연결 수: 6
== h2: 같은 7개를 연결 하나에 (상한 없음, 연결을 먼저 맺어 둠)
(warm) fast   HTTP_2 8ms (보낸 시각 642ms)
  nginx가 본 연결 수: 1
== h1: Java 에 상한 없이
fast   HTTP_1_1 124ms (보낸 시각 345ms)
  nginx가 본 연결 수: 7
### loss
== 지연 20ms 손실 0% — 32KB × 100
-- h1 1회: n=100 limit=6 total=920ms p99=412ms max=427ms {HTTP_1_1/200=100}
-- h1 2회: n=100 limit=6 total=889ms p99=416ms max=428ms {HTTP_1_1/200=100}
-- h1 3회: n=100 limit=6 total=892ms p99=439ms max=456ms {HTTP_1_1/200=100}
-- h2 1회: (warm) n=100 limit=0 total=471ms p99=434ms max=434ms \
    {HTTP_2/200=100}
-- h2 2회: (warm) n=100 limit=0 total=294ms p99=255ms max=256ms \
    {HTTP_2/200=100}
-- h2 3회: (warm) n=100 limit=0 total=261ms p99=227ms max=228ms \
    {HTTP_2/200=100}
== 지연 20ms 손실 1% — 32KB × 100
-- h1 1회: n=100 limit=6 total=1259ms p99=432ms max=1242ms {HTTP_1_1/200=100}
-- h1 2회: n=100 limit=6 total=951ms p99=414ms max=429ms {HTTP_1_1/200=100}
-- h1 3회: n=100 limit=6 total=1124ms p99=434ms max=436ms {HTTP_1_1/200=100}
-- h2 1회: (warm) n=100 limit=0 total=3249ms p99=3209ms max=3209ms \
    {HTTP_2/200=100}
-- h2 2회: (warm) n=100 limit=0 total=634ms p99=596ms max=597ms \
    {HTTP_2/200=100}
-- h2 3회: (warm) n=100 limit=0 total=262ms p99=231ms max=233ms \
    {HTTP_2/200=100}
== 지연 20ms 손실 5% — 32KB × 100
-- h1 1회: n=100 limit=6 total=2060ms p99=439ms max=441ms {HTTP_1_1/200=100}
-- h1 2회: n=100 limit=6 total=1665ms p99=401ms max=408ms {HTTP_1_1/200=100}
-- h1 3회: n=100 limit=6 total=2296ms p99=512ms max=1376ms {HTTP_1_1/200=100}
-- h2 1회: (warm) n=100 limit=0 total=7590ms p99=7512ms max=7554ms \
    {HTTP_2/200=100}
-- h2 2회: (warm) n=100 limit=0 total=7977ms p99=7904ms max=7945ms \
    {HTTP_2/200=100}
-- h2 3회: (warm) n=100 limit=0 total=7939ms p99=7847ms max=7907ms \
    {HTTP_2/200=100}
### h3
== TLS 응답의 Alt-Svc (nginx · Caddy)
== HTTP/3 로 요청 하나 (aioquic)
== UDP 를 막으면 (nginx eth0 에서 UDP 를 버린다)
-- h3: 실패 61초
-- h2: 2 200 0.008003s
== 지연 20ms 손실 0% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=271ms p99=230ms max=231ms \
    {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=512ms p99=502ms max=502ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=253ms p99=213ms max=213ms \
    {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=623ms p99=611ms max=613ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=364ms p99=334ms max=336ms \
    {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=541ms p99=530ms max=531ms
== 지연 20ms 손실 1% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=1629ms p99=1575ms max=1594ms \
    {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=3933ms p99=3907ms max=3908ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=694ms p99=662ms max=664ms \
    {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=3699ms p99=3682ms max=3683ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=241ms p99=205ms max=207ms \
    {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=3618ms p99=3602ms max=3604ms
== 지연 20ms 손실 5% — 32KB × 100, 연결 하나
-- h2(Java) 1회: (warm) n=100 limit=0 total=10231ms p99=10171ms max=10196ms \
    {HTTP_2/200=100}
-- h3(aioquic) 1회: h3 n=100 total=9482ms p99=9471ms max=9471ms
-- h2(Java) 2회: (warm) n=100 limit=0 total=9440ms p99=9344ms max=9407ms \
    {HTTP_2/200=100}
-- h3(aioquic) 2회: h3 n=100 total=11183ms p99=11162ms max=11164ms
-- h2(Java) 3회: (warm) n=100 limit=0 total=6837ms p99=6792ms max=6794ms \
    {HTTP_2/200=100}
-- h3(aioquic) 3회: h3 n=100 total=10753ms p99=10730ms max=10731ms
### cut
== h1: 느린 요청(1초) 3개 + 중간에 끊기는 요청 1개
== h2: 같은 4개를 연결 하나에 (연결을 먼저 맺어 둠)
(warm) cut    예외 1006ms java.io.IOException: Received RST_STREAM: \
    Internal error
  nginx가 본 연결 수: 1
== nghttp: 느린 요청(3초) 하나가 도는 동안 nginx reload — 받은 프레임
          (last_stream_id=1, error_code=NO_ERROR(0x00), opaque_data(0)=[])
== h2: 느린 요청(4초) 5개가 도는 동안 nginx reload
  nginx가 본 연결 수: 1
== h1: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
== h2: 느린 요청(4초) 5개가 도는 동안 nginx 컨테이너를 죽이면
### streams
== nghttp -nv: 클라이언트가 보낸 HEADERS 와 서버가 보낸 SETTINGS
== HTTP/2 요청에 connection 헤더를 넣으면 (nghttp · Java)
== Java h2, 느린 요청(1초) 100개를 한꺼번에
  nginx가 본 연결 수: 1
== Java h2, 느린 요청(1초) 300개를 한꺼번에
(warm) n=300 limit=0 total=1102ms p99=1045ms max=1046ms {HTTP_2/200=128, \
    예외 too many concurrent streams=172}
  nginx가 본 연결 수: 1
### proxy
== nginx(h2) → 백엔드: proxy_http_version 기본
backend saw HTTP/1.1
== nginx → 위(upstream)도 HTTP/2: proxy_http_version 2
upstream saw HTTP/2.0
== grpc_pass (위가 h2c)
== Caddy reverse_proxy: h2c:// 와 http://
upstream saw HTTP/2.0
upstream saw HTTP/1.1
== nginx 로그
```

## 정리

```bash
bash docs/notes/http2/lab/run.sh down
# 아무것도 안 나오면 끝
docker ps -a --filter name=h2-lab- --format '{{.Names}}'
```

`down`은 netem을 지우고 컨테이너 셋(`h2-lab-backend` · `h2-lab-nginx` · `h2-lab-caddy`) · 네트워크 `h2-lab-net` · 볼륨 `h2-lab-certs` · `h2-lab-www`를 지운다. 이미지까지 지우려면 `down images`.

[concept.md](concept.md) · [목차](../../README.md)

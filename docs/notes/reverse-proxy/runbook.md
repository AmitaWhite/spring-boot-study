# 리버스 프록시 앞에서 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-26에 이 맥에서 얻은 출력이다. ⑩ `wait`는 오전 11:44, ⑪ `serve`는 12:14, 나머지는 12:05 ~ 12:13에 돌렸다. 시나리오마다 명령을 2번 돌렸다(⑪은 손으로 친 것이라 한 번, 그 안의 설정 파일 반영 확인만 2번). 아래는 1번째 출력이다. 2번째와 다른 것은 실행 시각 · 로그 시각 · 원격 포트 번호 · 시나리오 안의 경과 시각(`[+0.12s]`, 0.01초 단위) · 걸린 시간의 끝자리 · nginx 연결 번호(`*3`) · 컨테이너 IP(`192.168.215.2`와 `.3`)뿐이었다(숫자를 지운 뒤 `diff`로 확인). 세 곳은 따로 적는다. `chain`과 `reload`는 동시에 도는 요청의 로그 줄 순서가 바뀌었고(`reload` (2)는 15초 · 5초 요청의 도착 순서), `restart`는 graceful의 502 요청 수가 17 · 16번, immediate의 다시 뜬 뒤 200 수가 13 · 12번으로 달랐다. ⑦ (2)의 15초 요청은 11.35 · 11.11초에 끊겼다.

출력은 원본 그대로다. nginx가 돌려준 HTML 본문의 줄 끝 CR(`\r`)은 실험 코드가 지우고 찍었다. 뺀 것은 셋이다. Java 스택 프레임(`at …` 줄), 컨테이너가 뜰 때의 `docker-entrypoint` 안내 줄, 같은 모양으로 이어지는 nginx error 줄(첫 줄만 두고 "같은 줄 N개 더"로 적었다). 긴 줄은 접지 않았다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 502 · 504 — gateway](#-502--504--gateway)
- [② 타임아웃 사슬 — chain](#-타임아웃-사슬--chain)
- [③ 진짜 IP — ip](#-진짜-ip--ip)
- [④ 재시도 — retry](#-재시도--retry)
- [⑤ keepalive — keepalive](#-keepalive--keepalive)
- [⑥ 업로드 크기 — body](#-업로드-크기--body)
- [⑦ nginx reload — reload](#-nginx-reload--reload)
- [⑧ 앱 재시작 — restart](#-앱-재시작--restart)
- [⑨ Caddy — caddy](#-caddy--caddy)
- [⑩ 기본 타임아웃 65초 — wait](#-기본-타임아웃-65초--wait)
- [⑪ 손으로 해 보기 — serve](#-손으로-해-보기--serve)
- [단서 — 확인한 것과 문서 · 추론](#단서--확인한-것과-문서--추론)

## 준비

- **새로 받은 것은 없다.** 소스 세트 `proxy`(`src/proxy`)는 `spring-boot-starter-web`만 쓰고, 캐시에 있던 것이다(`--offline`으로 빌드했다). 프록시 이미지 `nginx:alpine`(nginx/1.31.10) · `caddy:2-alpine`(v2.11.4)도 이 맥에 있던 것이다. 버전은 `docker run --rm nginx:alpine nginx -v` · `docker run --rm caddy:2-alpine caddy version`으로 확인했다.
- 컨테이너 런타임은 OrbStack(Docker 29.8.2)이다. 꺼져 있으면 `orb start`.
- 레포 앱(`DemoApplication`)과 기본 `./gradlew test`에는 들어가지 않는다.
- 포트는 `18360 ~ 18369`만 쓴다. 맥의 8080은 건드리지 않는다.

| 포트    | 누가                                                      |
| ------- | --------------------------------------------------------- |
| `18360` | nginx 컨테이너 `proxy-nginx`(→ 컨테이너 80)               |
| `18361` | Spring 앱(`ProxyApp`). `127.0.0.1`에만 뜬다               |
| `18362` | 두 번째 Spring 앱(재시도 · off2 장면의 B)                 |
| `18364` | Caddy 컨테이너 `proxy-caddy`(→ :80, 기본값)               |
| `18365` | Caddy(→ :81, `trusted_proxies private_ranges`)            |
| `18366` | 끊는 백엔드(`RawBackend`)                                 |
| `18368` | 아무도 듣지 않는 포트(꺼진 백엔드 흉내)                   |

- **컨테이너에서 앱에 닿는 길**: 앱은 `127.0.0.1`에만 띄우고, 컨테이너는 `host.docker.internal`로 부른다. OrbStack에서는 이 이름이 `0.250.250.254`이고 맥의 `127.0.0.1`로 이어진다(작은 HTTP 서버를 `127.0.0.1:18369`에 띄우고 컨테이너 안에서 `wget`으로 닿는 것을 먼저 확인했다). Docker Desktop · Linux Docker에서는 이 길이 다를 수 있다. 닿지 않으면 앱을 `--server.address=0.0.0.0`으로 띄운다(이 맥에서는 재지 않았다).
- 시나리오가 컨테이너를 [run-proxy.sh](run-proxy.sh)로 띄우고, 끝나면(예외가 나도) `run-proxy.sh stop`으로 내린다. 남아 있으면 `docs/notes/reverse-proxy/run-proxy.sh stop`.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q proxyLab -Pscenario=gateway
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q proxyLab ...`으로 적는다.

## 명령과 옵션

```bash
./gradlew -q proxyLab -Pscenario=gateway    # 3절 502 · 504 · 처리 중 끊기
./gradlew -q proxyLab -Pscenario=chain      # 4절 504 뒤의 앱 · 499
./gradlew -q proxyLab -Pscenario=ip         # 5절 X-Forwarded-For × forward-headers-strategy
./gradlew -q proxyLab -Pscenario=retry      # 6절 GET · POST · PUT 재시도
./gradlew -q proxyLab -Pscenario=keepalive  # 7절 요청 20개에 연결 몇 개
./gradlew -q proxyLab -Pscenario=body       # 8절 413
./gradlew -q proxyLab -Pscenario=reload     # 9-1 nginx -s reload
./gradlew -q proxyLab -Pscenario=restart    # 9-2 graceful · immediate
./gradlew -q proxyLab -Pscenario=caddy      # 10절 Caddy 기본값
./gradlew -q proxyLab -Pscenario=wait       # 10절 65초 요청 (70초쯤 걸린다)
./gradlew -q proxyLab -Pscenario=serve -Pargs='--server.forward-headers-strategy=native'  # ⑪
```

출력 읽는 법:

- `[+ 1.23s]`: 그 장면을 시작한 뒤 흐른 시간. 앱 로그 · curl 결과가 한 시계로 찍힌다.
- `curl → 502 (0.00s)`: 손님(curl)이 받은 상태 코드와 걸린 시간. `000`은 응답을 못 받았다는 뜻이고 뒤에 curl의 종료 코드가 붙는다.
- `app:18361 <- GET /x (원격 포트 51364)`: 요청이 앱에 **도착**했다(필터에서 찍는다, 본문을 읽기 전). 원격 포트는 앱이 본 연결의 상대 포트다.
- `access|`: nginx access 로그. 형식은 `상태 걸린초 "요청" up=간 upstream들 ust=upstream이 준 코드들 urt=upstream 응답 시간들`([nginx/nginx.conf](nginx/nginx.conf)의 `log_format lab`). 다시 보낸 요청은 쉼표로 여럿이 찍힌다.
- `error |`: nginx error 로그. 기본 수준은 `warn`, `/chain/`만 `info`다.
- `caddy |`: Caddy의 JSON 로그에서 `level` · `msg` · `error` · `status` · `duration` · `upstream`만 뽑았다.

| 실험 앱 주소(`ProxyApp`)  | 하는 일                                                                             |
| ------------------------- | ----------------------------------------------------------------------------------- |
| `GET /work?ms=`           | ms 동안 일한다. 1초(10초 넘는 일은 10초)마다 한 줄, 끝에 응답을 쓴 결과를 찍는다    |
| `GET /whoami`             | `getRemoteAddr()` · `getScheme()` · 서버 이름:포트 · 받은 `X-Forwarded-For`         |
| `GET /created`            | 201 + `ServletUriComponentsBuilder.fromCurrentContextPath()`로 만든 Location        |
| `GET /go`                 | `sendRedirect("/done")`                                                             |
| `/count`(아무 메서드)     | 카운터 +1, 이 서버가 몇 번째로 처리했는지                                            |
| `GET /port`               | 원격 포트                                                                           |
| `POST /upload`            | 본문을 그대로 읽어 바이트 수                                                        |
| `POST /multipart`         | `@RequestParam MultipartFile file`의 크기                                           |

| 끊는 백엔드(`RawBackend`) | 하는 일                                                                      |
| ------------------------- | ---------------------------------------------------------------------------- |
| `/close`                  | 요청을 다 읽고 아무것도 안 보낸 채 닫는다(FIN)                                |
| `/reset`                  | 요청을 다 읽고 `SO_LINGER 0`으로 닫는다(RST)                                  |
| `/half`                   | `200` · `Content-Length: 100`을 보내고 본문 10바이트만 쓴 뒤 0.2초 있다 닫는다 |
| `/count`                  | 카운터 +1 뒤 응답 없이 닫는다                                                 |

## ① 502 · 504 — gateway

nginx 위치: `/off/`(18368, 아무도 없음) · `/off2/`(18368 → 18362 `backup`) · `/t2/`(`proxy_read_timeout 2s`) · `/raw/`(끊는 백엔드) · `/blackhole/`(`10.255.255.1:18369`, `proxy_connect_timeout 2s`). `10.255.255.1`은 이 맥에서 아무 대답도 오지 않는 주소라 "패킷이 버려지는 서버" 흉내로 썼다.

```text
# 실행 2026-12-26 12:05:44 · scenario=gateway
nginx: http://localhost:18360
## (1) 백엔드가 꺼져 있다 — 18368 에는 아무도 없다
[+ 0.06s] curl → 502 (0.01s) 본문: <html> ⏎ <head><title>502 Bad Gateway</title></head> ⏎ <body…
  access| 502 0.001 "GET /off/whoami HTTP/1.1" up=0.250.250.254:18368 ust=502 urt=0.001
  error | 2026/12/26 03:05:54 [error] 29#29: *3 connect() failed (111: Connection refused) while connecting to upstream, client: 192.168.215.1, server: , request: "GET /off/whoami HTTP/1.1", upstream: "http://0.250.250.254:18368/whoami", host: "127.0.0.1:18360"
## (2) 꺼진 A 다음에 살아 있는 B 가 있으면 (A 먼저, B 는 backup)
[+ 1.64s] app:18362 <- GET /whoami (원격 포트 56516)
[+ 2.13s] curl → 200 (1.31s) 본문: remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18360 xff=…
  access| 200 1.299 "GET /off2/whoami HTTP/1.1" up=0.250.250.254:18368, 0.250.250.254:18362 ust=502, 200 urt=0.001, 1.298
  error | 2026/12/26 03:05:54 [error] 29#29: *5 connect() failed (111: Connection refused) while connecting to upstream, client: 192.168.215.1, server: , request: "GET /off2/whoami HTTP/1.1", upstream: "http://0.250.250.254:18368/whoami", host: "127.0.0.1:18360"
## (3) 앱이 4초 걸린다 — proxy_read_timeout 2s
[+ 2.74s] app:18361 <- GET /work?ms=4000 (원격 포트 56518)
[+ 2.79s] app:18361 일 시작 (4000ms 걸리는 일)
[+ 3.80s] app:18361 일하는 중 1s
[+ 4.76s] curl → 504 (2.02s) 본문: <html> ⏎ <head><title>504 Gateway Time-out</title></head> ⏎ …
[+ 4.81s] app:18361 일하는 중 2s
[+ 5.81s] app:18361 일하는 중 3s
[+ 6.90s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  access| 504 2.009 "GET /t2/work?ms=4000 HTTP/1.1" up=0.250.250.254:18361 ust=504 urt=2.009
  error | 2026/12/26 03:05:58 [error] 29#29: *8 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /t2/work?ms=4000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=4000", host: "127.0.0.1:18360"
## (4) 백엔드가 처리 중 끊는다 — /close
[+ 7.71s] raw:18366 GET /close — 응답 없이 닫음(FIN)
[+ 7.72s] curl → 502 (0.02s) 본문: <html> ⏎ <head><title>502 Bad Gateway</title></head> ⏎ <body…
  access| 502 0.013 "GET /raw/close HTTP/1.1" up=0.250.250.254:18366 ust=502 urt=0.013
  error | 2026/12/26 03:06:01 [error] 29#29: *10 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /raw/close HTTP/1.1", upstream: "http://0.250.250.254:18366/close", host: "127.0.0.1:18360"
## (4) 백엔드가 처리 중 끊는다 — /reset
[+ 8.23s] raw:18366 GET /reset — RST 로 끊음
[+ 8.25s] curl → 502 (0.03s) 본문: <html> ⏎ <head><title>502 Bad Gateway</title></head> ⏎ <body…
  access| 502 0.025 "GET /raw/reset HTTP/1.1" up=0.250.250.254:18366 ust=502 urt=0.025
  error | 2026/12/26 03:06:02 [error] 29#29: *12 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /raw/reset HTTP/1.1", upstream: "http://0.250.250.254:18366/reset", host: "127.0.0.1:18360"
## (4) 백엔드가 처리 중 끊는다 — /half
[+ 9.02s] raw:18366 GET /half — 헤더 + 본문 10/100바이트만 쓰고 닫음
[+ 9.25s] curl → 200 (0.22s) curl exit 18 curl: (18) transfer closed with 90 bytes remaining to read 본문: 0123456789
  access| 200 0.216 "GET /raw/half HTTP/1.1" up=0.250.250.254:18366 ust=200 urt=0.215
  error | 2026/12/26 03:06:03 [error] 29#29: *14 upstream prematurely closed connection while reading upstream, client: 192.168.215.1, server: , request: "GET /raw/half HTTP/1.1", upstream: "http://0.250.250.254:18366/half", host: "127.0.0.1:18360"
## (5) 대답이 오지 않는 주소(10.255.255.1) — proxy_connect_timeout 2s
[+11.65s] curl → 504 (2.01s) 본문: <html> ⏎ <head><title>504 Gateway Time-out</title></head> ⏎ …
  access| 504 2.002 "GET /blackhole/whoami HTTP/1.1" up=10.255.255.1:18369 ust=504 urt=2.002
  error | 2026/12/26 03:06:05 [error] 29#29: *16 upstream timed out (110: Operation timed out) while connecting to upstream, client: 192.168.215.1, server: , request: "GET /blackhole/whoami HTTP/1.1", upstream: "http://10.255.255.1:18369/whoami", host: "127.0.0.1:18360"
```

## ② 타임아웃 사슬 — chain

`/chain/`은 `proxy_read_timeout 2s`이고 error 로그가 `info` 수준이다. (1)은 curl `-m 10`, (2)는 `-m 1`. 장면마다 앱이 끝날 때까지 기다린 뒤 로그를 찍는다.

```text
# 실행 2026-12-26 12:06:59 · scenario=chain
nginx: http://localhost:18360
## (1) 클라이언트 10s > 프록시 2s < 앱 5s
[+ 0.09s] app:18361 <- GET /work?ms=5000 (원격 포트 56697)
[+ 0.14s] app:18361 일 시작 (5000ms 걸리는 일)
[+ 1.14s] app:18361 일하는 중 1s
[+ 2.03s] curl → 504 (2.00s) 본문: <html> ⏎ <head><title>504 Gateway Time-out</title></head> ⏎ …
[+ 2.03s] 클라이언트는 응답을 받았다. 앱이 끝날 때까지 기다린다
[+ 2.14s] app:18361 일하는 중 2s
[+ 3.20s] app:18361 일하는 중 3s
[+ 4.23s] app:18361 일하는 중 4s
[+ 5.57s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  access| 504 2.003 "GET /chain/work?ms=5000 HTTP/1.1" up=0.250.250.254:18361 ust=504 urt=2.003
  error | 2026/12/26 03:07:06 [error] 29#29: *3 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /chain/work?ms=5000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=5000", host: "127.0.0.1:18360"
  error | 2026/12/26 03:07:06 [info] 29#29: *3 client 192.168.215.1 closed keepalive connection
## (2) 클라이언트 1s < 프록시 2s < 앱 5s
[+ 0.25s] app:18361 <- GET /work?ms=5000 (원격 포트 56734)
[+ 0.28s] app:18361 일 시작 (5000ms 걸리는 일)
[+ 1.20s] curl → 000 (1.02s) curl exit 28 curl: (28) Operation timed out after 1016 milliseconds with 0 bytes received
[+ 1.29s] app:18361 일하는 중 1s
[+ 2.32s] app:18361 일하는 중 2s
[+ 3.32s] app:18361 일하는 중 3s
[+ 4.33s] app:18361 일하는 중 4s
[+ 5.40s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  access| 499 1.021 "GET /chain/work?ms=5000 HTTP/1.1" up=0.250.250.254:18361 ust=- urt=1.021
  error | 2026/12/26 03:07:14 [info] 29#29: *5 epoll_wait() reported that client prematurely closed connection, so upstream connection is closed too while sending request to upstream, client: 192.168.215.1, server: , request: "GET /chain/work?ms=5000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=5000", host: "127.0.0.1:18360"
```

## ③ 진짜 IP — ip

앱을 전략마다 다시 띄운다(18361). nginx는 `/`에서 `X-Forwarded-For $proxy_add_x_forwarded_for`(덧붙임), `/xff-remote/`에서 `$remote_addr`(덮어씀)를 보내고, 두 곳 모두 `X-Forwarded-Proto: https`를 붙인다. "앱 직접" 줄은 nginx를 건너뛰고 `127.0.0.1:18361`에 curl이 헤더를 직접 넣었다. 첫 줄은 `new ServerProperties().getTomcat().getRemoteip().getInternalProxies()`를 찍은 것이다. 전략마다 끝의 네 줄은 호스트 위조다. `X-Forwarded-Host: evil.example`을 `/`(nginx는 이 헤더를 건드리지 않는다)와 `/xfh/`(`X-Forwarded-Host $host`로 덮어씀)에, `Host: evil.example`을 `/`(`Host $http_host`)와 `/host/`(`Host $host`)에 보냈다. 마지막 두 묶음은 `forward-headers-strategy`를 **적지 않은** 앱을 다른 JVM(`ProxyApp.main`)으로 띄운 것이다. 하나는 환경 변수 없이, 하나는 `KUBERNETES_SERVICE_HOST=x KUBERNETES_SERVICE_PORT=1`을 넣어 띄웠다.

```text
# 실행 2026-12-26 12:08:09 · scenario=ip
nginx: http://localhost:18360
## Tomcat RemoteIpValve 가 믿는 프록시(internal-proxies) 기본값
  10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|169\.254\.\d{1,3}\.\d{1,3}|127\.\d{1,3}\.\d{1,3}\.\d{1,3}|100\.6[4-9]{1}\.\d{1,3}\.\d{1,3}|100\.[7-9]{1}\d{1}\.\d{1,3}\.\d{1,3}|100\.1[0-1]{1}\d{1}\.\d{1,3}\.\d{1,3}|100\.12[0-7]{1}\.\d{1,3}\.\d{1,3}|172\.1[6-9]{1}\.\d{1,3}\.\d{1,3}|172\.2[0-9]{1}\.\d{1,3}\.\d{1,3}|172\.3[0-1]{1}\.\d{1,3}\.\d{1,3}|0:0:0:0:0:0:0:1|::1|fe[89ab]\p{XDigit}:.*|f[cd]\p{XDigit}{2}+:.*
## forward-headers-strategy=none
  nginx 경유, X-Forwarded-For 없음
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18360 xff=[192.168.215.1]
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18360 xff=[1.2.3.4, 192.168.215.1]
  nginx 경유, 위조 1.2.3.4 (덮어씀)
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18360 xff=[192.168.215.1]
  앱 직접, 위조 1.2.3.4 + Proto https
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18361 xff=[1.2.3.4]
  앱 직접, '1.2.3.4, 203.0.113.7' (공인 IP 손님 + 덧붙임 흉내)
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18361 xff=[1.2.3.4, 203.0.113.7]
  nginx 경유 201 Location
    Location: http://127.0.0.1:18360/items/1
  nginx 경유 302 Location
    Location: http://127.0.0.1:18360/done
  위조 X-Forwarded-Host: evil.example → 201 Location
    Location: http://127.0.0.1:18360/items/1
  같은 위조, nginx 가 X-Forwarded-Host $host 로 덮어씀
    Location: http://127.0.0.1:18360/items/1
  위조 Host: evil.example (nginx Host $http_host)
    Location: http://evil.example/items/1
  위조 Host: evil.example (nginx Host $host)
    Location: http://evil.example/items/1
## forward-headers-strategy=native
  nginx 경유, X-Forwarded-For 없음
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유, 위조 1.2.3.4 (덮어씀)
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, 위조 1.2.3.4 + Proto https
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, '1.2.3.4, 203.0.113.7' (공인 IP 손님 + 덧붙임 흉내)
    remoteAddr=203.0.113.7 scheme=https server=127.0.0.1:443 xff=[1.2.3.4]
  nginx 경유 201 Location
    Location: https://127.0.0.1/items/1
  nginx 경유 302 Location
    Location: https://127.0.0.1/done
  위조 X-Forwarded-Host: evil.example → 201 Location
    Location: https://evil.example/items/1
  같은 위조, nginx 가 X-Forwarded-Host $host 로 덮어씀
    Location: https://127.0.0.1/items/1
  위조 Host: evil.example (nginx Host $http_host)
    Location: https://evil.example/items/1
  위조 Host: evil.example (nginx Host $host)
    Location: https://evil.example/items/1
## forward-headers-strategy=framework
  nginx 경유, X-Forwarded-For 없음
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유, 위조 1.2.3.4 (덮어씀)
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, 위조 1.2.3.4 + Proto https
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, '1.2.3.4, 203.0.113.7' (공인 IP 손님 + 덧붙임 흉내)
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유 201 Location
    Location: https://127.0.0.1/items/1
  nginx 경유 302 Location
    Location: https://127.0.0.1/done
  위조 X-Forwarded-Host: evil.example → 201 Location
    Location: https://evil.example/items/1
  같은 위조, nginx 가 X-Forwarded-Host $host 로 덮어씀
    Location: https://127.0.0.1/items/1
  위조 Host: evil.example (nginx Host $http_host)
    Location: https://evil.example/items/1
  위조 Host: evil.example (nginx Host $host)
    Location: https://evil.example/items/1
## forward-headers-strategy=native+127만
  nginx 경유, X-Forwarded-For 없음
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[1.2.3.4]
  nginx 경유, 위조 1.2.3.4 (덮어씀)
    remoteAddr=192.168.215.1 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, 위조 1.2.3.4 + Proto https
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  앱 직접, '1.2.3.4, 203.0.113.7' (공인 IP 손님 + 덧붙임 흉내)
    remoteAddr=203.0.113.7 scheme=https server=127.0.0.1:443 xff=[1.2.3.4]
  nginx 경유 201 Location
    Location: https://127.0.0.1/items/1
  nginx 경유 302 Location
    Location: https://127.0.0.1/done
  위조 X-Forwarded-Host: evil.example → 201 Location
    Location: https://evil.example/items/1
  같은 위조, nginx 가 X-Forwarded-Host $host 로 덮어씀
    Location: https://127.0.0.1/items/1
  위조 Host: evil.example (nginx Host $http_host)
    Location: https://evil.example/items/1
  위조 Host: evil.example (nginx Host $host)
    Location: https://evil.example/items/1
## forward-headers-strategy 를 적지 않음 — 설정 없음, 환경 변수 없음 (다른 JVM)
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18360 xff=[1.2.3.4, 192.168.215.1]
  nginx 경유 201 Location
    Location: http://127.0.0.1:18360/items/1
## forward-headers-strategy 를 적지 않음 — 설정 없음, KUBERNETES_SERVICE_HOST=x KUBERNETES_SERVICE_PORT=1 (다른 JVM)
  nginx 경유, 위조 1.2.3.4 (덧붙임)
    remoteAddr=1.2.3.4 scheme=https server=127.0.0.1:443 xff=[null]
  nginx 경유 201 Location
    Location: https://127.0.0.1/items/1
```

## ④ 재시도 — retry

upstream `pair`: A = 끊는 백엔드 18366(`max_fails=0`), B = Spring 18362(`backup`). `/retry/`는 기본 `proxy_next_upstream error timeout`, `/retry-ni/`는 `non_idempotent`를 더했다. POST · PUT은 `-d x=1`을 실어 보냈다. 끝의 두 장면은 upstream `slow2`(Spring 18361 · 18362, 둘 다 `max_fails=0`)에 3초 걸리는 GET을 보낸다. `/slow2/`는 `proxy_read_timeout 2s`, `/slow2-t1/`은 거기에 `proxy_next_upstream_tries 1`을 더했다.

```text
# 실행 2026-12-26 12:08:55 · scenario=retry
nginx: http://localhost:18360
## GET  /retry/count (기본 proxy_next_upstream)
[+ 0.03s] raw:18366 GET /count 처리 (이 서버 1번째) — 응답 없이 닫음
[+ 0.13s] app:18362 <- GET /count (원격 포트 57053)
[+ 0.17s] app:18362 GET /count 처리 (이 서버 1번째)
[+ 0.21s] curl → 200 (0.19s) 본문: app:18362 count=1
[+ 0.42s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
  access| 200 0.185 "GET /retry/count HTTP/1.1" up=0.250.250.254:18366, 0.250.250.254:18362 ust=502, 200 urt=0.012, 0.172
  error | 2026/12/26 03:09:01 [error] 29#29: *3 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /retry/count HTTP/1.1", upstream: "http://0.250.250.254:18366/count", host: "127.0.0.1:18360"
## POST /retry/count (기본 proxy_next_upstream)
[+ 0.74s] raw:18366 POST /count 처리 (이 서버 2번째) — 응답 없이 닫음
[+ 0.75s] curl → 502 (0.00s) 본문: <html> ⏎ <head><title>502 Bad Gateway</title></head> ⏎ <body…
[+ 0.95s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  access| 502 0.003 "POST /retry/count HTTP/1.1" up=0.250.250.254:18366 ust=502 urt=0.003
  error | 2026/12/26 03:09:01 [error] 29#29: *6 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "POST /retry/count HTTP/1.1", upstream: "http://0.250.250.254:18366/count", host: "127.0.0.1:18360"
## POST /retry-ni/count (non_idempotent 추가)
[+ 1.26s] raw:18366 POST /count 처리 (이 서버 3번째) — 응답 없이 닫음
[+ 1.26s] app:18362 <- POST /count (원격 포트 57066)
[+ 1.26s] app:18362 POST /count 처리 (이 서버 2번째)
[+ 1.27s] curl → 200 (0.01s) 본문: app:18362 count=2
[+ 1.48s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
  access| 200 0.010 "POST /retry-ni/count HTTP/1.1" up=0.250.250.254:18366, 0.250.250.254:18362 ust=502, 200 urt=0.004, 0.006
  error | 2026/12/26 03:09:02 [error] 29#29: *8 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "POST /retry-ni/count HTTP/1.1", upstream: "http://0.250.250.254:18366/count", host: "127.0.0.1:18360"
## PUT  /retry/count (기본, PUT 은 멱등 메서드)
[+ 1.79s] raw:18366 PUT /count 처리 (이 서버 4번째) — 응답 없이 닫음
[+ 1.80s] app:18362 <- PUT /count (원격 포트 57053)
[+ 1.80s] app:18362 PUT /count 처리 (이 서버 3번째)
[+ 1.80s] curl → 200 (0.01s) 본문: app:18362 count=3
[+ 2.01s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
  access| 200 0.010 "PUT /retry/count HTTP/1.1" up=0.250.250.254:18366, 0.250.250.254:18362 ust=502, 200 urt=0.003, 0.007
  error | 2026/12/26 03:09:02 [error] 29#29: *11 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "PUT /retry/count HTTP/1.1", upstream: "http://0.250.250.254:18366/count", host: "127.0.0.1:18360"
## GET /slow2/work?ms=3000 — 서버 둘(18361 · 18362) 다 3초, proxy_read_timeout 2s
[+ 2.47s] app:18361 <- GET /work?ms=3000 (원격 포트 57076)
[+ 2.50s] app:18361 일 시작 (3000ms 걸리는 일)
[+ 3.51s] app:18361 일하는 중 1s
[+ 4.46s] app:18362 <- GET /work?ms=3000 (원격 포트 57087)
[+ 4.47s] app:18362 일 시작 (3000ms 걸리는 일)
[+ 4.51s] app:18361 일하는 중 2s
[+ 5.48s] app:18362 일하는 중 1s
[+ 5.57s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+ 6.47s] curl → 504 (4.01s) 본문: <html> ⏎ <head><title>504 Gateway Time-out</title></head> ⏎ …
[+ 6.48s] app:18362 일하는 중 2s
[+ 7.49s] app:18362 일 끝 — 응답을 썼다(예외 없음)
  access| 504 4.005 "GET /slow2/work?ms=3000 HTTP/1.1" up=0.250.250.254:18361, 0.250.250.254:18362 ust=504, 504 urt=2.002, 2.004
  error | 2026/12/26 03:09:05 [error] 29#29: *13 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /slow2/work?ms=3000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=3000", host: "127.0.0.1:18360"
  error | 2026/12/26 03:09:07 [error] 29#29: *13 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /slow2/work?ms=3000 HTTP/1.1", upstream: "http://0.250.250.254:18362/work?ms=3000", host: "127.0.0.1:18360"
## GET /slow2-t1/work?ms=3000 — 서버 둘(18361 · 18362) 다 3초, proxy_read_timeout 2s, proxy_next_upstream_tries 1
[+10.26s] app:18362 <- GET /work?ms=3000 (원격 포트 57121)
[+10.27s] app:18362 일 시작 (3000ms 걸리는 일)
[+11.28s] app:18362 일하는 중 1s
[+12.26s] curl → 504 (2.01s) 본문: <html> ⏎ <head><title>504 Gateway Time-out</title></head> ⏎ …
[+12.29s] app:18362 일하는 중 2s
[+13.29s] app:18362 일 끝 — 응답을 썼다(예외 없음)
  access| 504 2.004 "GET /slow2-t1/work?ms=3000 HTTP/1.1" up=0.250.250.254:18362 ust=504 urt=2.004
  error | 2026/12/26 03:09:13 [error] 29#29: *16 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /slow2-t1/work?ms=3000 HTTP/1.1", upstream: "http://0.250.250.254:18362/work?ms=3000", host: "127.0.0.1:18360"
```

## ⑤ keepalive — keepalive

장면마다 curl을 20번 차례로 보내고, 앱이 본 원격 포트의 종류를 센다. 끝에 앱 쪽(`lsof`)과 nginx 컨테이너 안(`netstat`)의 열린 연결을 찍었다. 마지막 묶음은 끊는 백엔드의 `/echo`(받은 요청 머리를 그대로 본문으로 돌려준다)를 `/raw/`(기본값)와 `/old-raw/`(`proxy_http_version 1.0`)로 불러, nginx가 upstream에 보낸 요청 줄 · 헤더를 그대로 찍었다.

```text
# 실행 2026-12-26 12:09:46 · scenario=keepalive
nginx: http://localhost:18360
## nginx 1.31.10 기본값 (아무것도 안 적음)
  요청 20개 → 앱이 본 원격 포트(연결) 1개 [57239]
## proxy_http_version 1.0 (1.29.7 전의 기본값)
  요청 20개 → 앱이 본 원격 포트(연결) 20개 [57260, 57262, 57264, 57266, 57268] …
## proxy_http_version 1.0 + upstream keepalive 8
  요청 20개 → 앱이 본 원격 포트(연결) 20개 [57300, 57302, 57304, 57306, 57308] …
## keepalive 8 + proxy_http_version 1.1 + Connection ""
  요청 20개 → 앱이 본 원격 포트(연결) 1개 [57341]
## 끝난 뒤 앱(18361) 쪽에 열려 있는 연결 (lsof ESTABLISHED)
  127.0.0.1:18361->127.0.0.1:57239
  127.0.0.1:18361->127.0.0.1:57341
## nginx 컨테이너 안에서 본 연결 (netstat, 18361 쪽)
tcp        0      0 192.168.215.2:45620     0.250.250.254:18361     ESTABLISHED 
tcp        0      0 192.168.215.2:45980     0.250.250.254:18361     ESTABLISHED 
  마지막 access 줄: 200 0.001 "GET /ka/port HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
## nginx 가 upstream 에 보낸 요청 줄 · 헤더 (RawBackend /echo 가 받은 그대로)
  -- 기본값(/raw/echo)
    GET /echo HTTP/1.1
    Host: 127.0.0.1:18360
    X-Forwarded-For: 192.168.215.1
    X-Forwarded-Proto: https
    User-Agent: curl/8.7.1
    Accept: */*
  -- proxy_http_version 1.0 (/old-raw/echo)
    GET /echo HTTP/1.0
    Host: 127.0.0.1:18360
    X-Forwarded-For: 192.168.215.1
    X-Forwarded-Proto: https
    User-Agent: curl/8.7.1
    Accept: */*
```

## ⑥ 업로드 크기 — body

파일은 `build/proxy-work/`에 0바이트로 채워 만든다(`1MiB.bin` 1,048,576B · `1MiB+1.bin` · `2MiB.bin` 2,097,152B). 본문 그대로는 `--data-binary @파일 -H 'Content-Type: application/octet-stream'`, 멀티파트는 `-F file=@파일`. "앱에 도착한 요청"은 필터가 센 수다. 장면마다 Spring의 `WARN` 줄이 두 번씩 찍혔다(원인은 보지 않았다). 끝에 앱에 직접 멀티파트 1,048,576B · 1,048,577B 파일을 보내 Spring 경계를 보고, `DataSize.parse("1MB").toBytes()`를 찍고, 2MiB 업로드를 `curl -v`로 보내 요청 헤더의 `Expect`와 응답 상태 줄만 골랐다.

```text
# 실행 2026-12-26 12:10:02 · scenario=body
nginx: http://localhost:18360
## Spring 의 1MB 는 몇 바이트인가 — DataSize.parse("1MB").toBytes()
  1048576
## nginx 기본 → /upload 1MiB(1048576B)
[+ 0.15s] app:18361 <- POST /upload (원격 포트 57517)
[+ 0.20s] app:18361 /upload 본문 1048576바이트 읽음
[+ 0.23s] curl → 200 (0.20s) 본문: read 1048576 bytes
[+ 0.43s] 앱에 도착한 요청 1개
  access| 200 0.196 "POST /upload HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.190
  error | 2026/12/26 03:10:06 [warn] 29#29: *3 a client request body is buffered to a temporary file /var/cache/nginx/client_temp/0000000001, client: 192.168.215.1, server: , request: "POST /upload HTTP/1.1", host: "127.0.0.1:18360"
## nginx 기본 → /upload 1MiB+1B
[+ 0.75s] curl → 413 (0.00s) 본문: <html> ⏎ <head><title>413 Request Entity Too Large</title></…
[+ 0.96s] 앱에 도착한 요청 0개
  access| 413 0.001 "POST /upload HTTP/1.1" up=- ust=- urt=-
  error | 2026/12/26 03:10:07 [error] 29#29: *5 client intended to send too large body: 1048577 bytes, client: 192.168.215.1, server: , request: "POST /upload HTTP/1.1", host: "127.0.0.1:18360"
## nginx 기본 → /upload 2MiB
[+ 1.22s] curl → 413 (0.00s) 본문: <html> ⏎ <head><title>413 Request Entity Too Large</title></…
[+ 1.43s] 앱에 도착한 요청 0개
  access| 413 0.001 "POST /upload HTTP/1.1" up=- ust=- urt=-
  error | 2026/12/26 03:10:08 [error] 29#29: *6 client intended to send too large body: 2097152 bytes, client: 192.168.215.1, server: , request: "POST /upload HTTP/1.1", host: "127.0.0.1:18360"
## nginx 20m  → /upload 2MiB
[+ 1.69s] app:18361 <- POST /upload (원격 포트 57521)
[+ 1.69s] app:18361 /upload 본문 2097152바이트 읽음
[+ 1.69s] curl → 200 (0.02s) 본문: read 2097152 bytes
[+ 1.90s] 앱에 도착한 요청 1개
  access| 200 0.018 "POST /big/upload HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.009
  error | 2026/12/26 03:10:08 [warn] 29#29: *7 a client request body is buffered to a temporary file /var/cache/nginx/client_temp/0000000002, client: 192.168.215.1, server: , request: "POST /big/upload HTTP/1.1", host: "127.0.0.1:18360"
## nginx 20m  → /multipart 2MiB 파일
[+ 2.15s] app:18361 <- POST /multipart (원격 포트 57521)
12:10:09.058 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
12:10:09.066 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
[+ 2.21s] curl → 413 (0.06s)
[+ 2.41s] 앱에 도착한 요청 1개
  access| 413 0.061 "POST /big/multipart HTTP/1.1" up=0.250.250.254:18361 ust=413 urt=0.054
  error | 2026/12/26 03:10:09 [warn] 29#29: *9 a client request body is buffered to a temporary file /var/cache/nginx/client_temp/0000000003, client: 192.168.215.1, server: , request: "POST /big/multipart HTTP/1.1", host: "127.0.0.1:18360"
## nginx 기본 → /multipart 2MiB 파일
[+ 2.69s] curl → 413 (0.00s) 본문: <html> ⏎ <head><title>413 Request Entity Too Large</title></…
[+ 2.90s] 앱에 도착한 요청 0개
  access| 413 0.001 "POST /multipart HTTP/1.1" up=- ust=- urt=-
  error | 2026/12/26 03:10:09 [error] 29#29: *10 client intended to send too large body: 2097364 bytes, client: 192.168.215.1, server: , request: "POST /multipart HTTP/1.1", host: "127.0.0.1:18360"
## 앱 직접    → /multipart 2MiB 파일
[+ 3.13s] app:18361 <- POST /multipart (원격 포트 57524)
12:10:10.005 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
12:10:10.006 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
[+ 3.15s] curl → 413 (0.01s)
[+ 3.35s] 앱에 도착한 요청 1개
## 앱 직접    → /multipart 1MiB(1048576B) 파일
[+ 3.59s] app:18361 <- POST /multipart (원격 포트 57525)
[+ 3.62s] app:18361 /multipart 파일 1048576바이트
[+ 3.62s] curl → 200 (0.03s) 본문: file 1048576 bytes
[+ 3.82s] 앱에 도착한 요청 1개
## 앱 직접    → /multipart 1MiB+1B 파일
[+ 4.07s] app:18361 <- POST /multipart (원격 포트 57526)
12:10:10.941 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
12:10:10.942 WARN  o.s.w.s.m.s.DefaultHandlerExceptionResolver - Resolved [org.springframework.web.multipart.MaxUploadSizeExceededException: Maximum upload size exceeded]
[+ 4.08s] curl → 413 (0.01s)
[+ 4.29s] 앱에 도착한 요청 1개
## curl -v 로 본 2MiB 업로드(nginx 기본) — 보낸 Expect · 받은 상태 줄
> POST /upload HTTP/1.1
> Content-Length: 2097152
> Expect: 100-continue
< HTTP/1.1 413 Request Entity Too Large
```

## ⑦ nginx reload — reload

긴 요청(5초)을 보내고 1초 뒤 `docker exec proxy-nginx nginx -s reload`. 프로세스 목록은 `docker exec proxy-nginx ps -o pid,args`. (2)는 비교용으로 `docker restart proxy-nginx`를 1초에 보낸다. 5초 요청과 15초 요청을 따로 보냈고, 멈춤 신호는 `docker inspect`로 찍었다. `docker restart`의 기본 대기 시간은 10초다(그 뒤 강제 종료).

```text
# 실행 2026-12-26 12:10:24 · scenario=reload
nginx: http://localhost:18360
## 긴 요청(5초) 도중에 nginx -s reload
[+ 0.08s] app:18361 <- GET /work?ms=5000 (원격 포트 57569)
[+ 0.12s] app:18361 일 시작 (5000ms 걸리는 일)
[+ 1.13s] app:18361 일하는 중 1s
[+ 1.22s] reload 전 프로세스:
    1 nginx: master process nginx -g daemon off;
    29 nginx: worker process
[+ 1.46s] nginx -s reload → 2026/12/26 03:10:29 [notice] 35#35: signal process started
[+ 2.08s] reload 직후 프로세스:
    1 nginx: master process nginx -g daemon off;
    29 nginx: worker process is shutting down
    40 nginx: worker process
[+ 2.11s] app:18361 <- GET /count (원격 포트 57574)
[+ 2.11s] app:18361 GET /count 처리 (이 서버 1번째)
[+ 2.13s] curl → 200 (0.03s) 본문: app:18361 count=1
[+ 2.14s] app:18361 일하는 중 2s
[+ 3.15s] app:18361 일하는 중 3s
[+ 4.16s] app:18361 일하는 중 4s
[+ 5.21s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+ 5.23s] 긴 요청 결과
[+ 5.23s] curl → 200 (5.21s) 본문: done 5000ms
[+ 6.49s] 긴 요청이 끝난 뒤 프로세스:
    1 nginx: master process nginx -g daemon off;
    40 nginx: worker process
  access| 200 0.023 "GET /count HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.023
  access| 200 5.206 "GET /work?ms=5000 HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=5.206
## (2) 긴 요청 5초 · 15초 도중에 docker restart proxy-nginx (stop 한도 기본 10초)
[+ 0.11s] 이미지의 StopSignal: SIGQUIT
[+ 0.18s] app:18361 <- GET /work?ms=15000 (원격 포트 57598)
[+ 0.18s] app:18361 <- GET /work?ms=5000 (원격 포트 57574)
[+ 0.19s] app:18361 일 시작 (15000ms 걸리는 일)
[+ 0.19s] app:18361 일 시작 (5000ms 걸리는 일)
[+ 1.12s] docker restart 시작
[+ 1.20s] app:18361 일하는 중 1s
[+ 2.21s] app:18361 일하는 중 2s
[+ 3.22s] app:18361 일하는 중 3s
[+ 4.23s] app:18361 일하는 중 4s
[+ 5.24s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+10.20s] app:18361 일하는 중 10s
[+12.17s] docker restart 끝
[+12.18s] 5초 요청 결과
[+12.18s] curl → 200 (5.09s) 본문: done 5000ms
[+12.18s] 15초 요청 결과
[+12.21s] curl → 000 (11.35s) curl exit 52 curl: (52) Empty reply from server
[+15.21s] app:18361 일 끝 — 응답을 썼다(예외 없음)
```

## ⑧ 앱 재시작 — restart

`server.shutdown`을 `graceful` · `immediate`로 바꿔 두 번. 0초에 3초짜리 요청, 1초에 `context.close()`, 꺼진 뒤 2초 있다 다시 띄운다. 그동안 0.25초마다 `/whoami`를 `-m 3`으로 보낸다. Tomcat 로그를 보려고 `org.springframework.boot.web.embedded.tomcat`만 `info`로 올렸다.

```text
# 실행 2026-12-26 12:11:22 · scenario=restart
nginx: http://localhost:18360
12:11:25.164 INFO  o.s.b.w.e.tomcat.TomcatWebServer - Tomcat initialized with port 18361 (http)
12:11:26.219 INFO  o.s.b.w.e.tomcat.TomcatWebServer - Tomcat started on port 18361 (http) with context path '/'
## server.shutdown=graceful — 긴 요청 3초 도중 앱을 끄고, 2초 뒤 다시 켠다
[+ 0.26s] app:18361 일 시작 (3000ms 걸리는 일)
[+ 1.01s] 앱 종료 시작 (context.close)
12:11:27.250 INFO  o.s.b.w.e.tomcat.GracefulShutdown - Commencing graceful shutdown. Waiting for active requests to complete
[+ 1.27s] app:18361 일하는 중 1s
[+ 2.28s] app:18361 일하는 중 2s
[+ 3.32s] app:18361 일 끝 — 응답을 썼다(예외 없음)
12:11:29.573 INFO  o.s.b.w.e.tomcat.GracefulShutdown - Graceful shutdown complete
[+ 3.39s] 앱 종료 끝
[+ 5.40s] 앱 다시 시작
[+ 5.86s] 앱 다시 뜸
[+ 7.15s] 긴 요청 결과
[+ 7.15s] curl → 200 (3.28s) 본문: done 3000ms
[+ 7.15s] 0.25초마다 보낸 짧은 요청(보낸 시각 · 코드 · 걸린 초), 같은 코드는 묶음:
    +0.00s ~ +0.82s  200 ×3  (가장 오래 걸린 것 0.23s)
    +1.10s ~ +5.74s  502 ×17  (가장 오래 걸린 것 0.00s)
    +6.02s ~ +6.87s  200 ×4  (가장 오래 걸린 것 0.01s)
  access| 200 0.221 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.222
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.003
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 502 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361, 0.250.250.254:18361 ust=502, 502 urt=0.001, 0.001
  access| 502 0.000 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.000
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 200 3.269 "GET /work?ms=3000 HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=3.269
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.002
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.000 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.000
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 200 0.012 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.011
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.001
  error | 2026/12/26 03:11:27 [error] 29#29: *9 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /whoami HTTP/1.1", upstream: "http://0.250.250.254:18361/whoami", host: "127.0.0.1:18360"
  error | 2026/12/26 03:11:27 [error] 29#29: *9 connect() failed (111: Connection refused) while connecting to upstream, client: 192.168.215.1, server: , request: "GET /whoami HTTP/1.1", upstream: "http://0.250.250.254:18361/whoami", host: "127.0.0.1:18360"
  error | (바로 위와 같은 줄 16개 더 — 시각 · 연결 번호만 다르다)
12:11:33.901 INFO  o.s.b.w.e.tomcat.TomcatWebServer - Tomcat initialized with port 18361 (http)
12:11:34.019 INFO  o.s.b.w.e.tomcat.TomcatWebServer - Tomcat started on port 18361 (http) with context path '/'
## server.shutdown=immediate — 긴 요청 3초 도중 앱을 끄고, 2초 뒤 다시 켠다
[+ 0.03s] app:18361 일 시작 (3000ms 걸리는 일)
[+ 1.01s] 앱 종료 시작 (context.close)
12:11:35.038 ERROR o.a.c.c.C.[.[.[.[dispatcherServlet] - Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Request processing failed: java.lang.InterruptedException: sleep interrupted] with root cause
java.lang.InterruptedException: sleep interrupted
[+ 1.09s] 앱 종료 끝
[+ 3.10s] 앱 다시 시작
[+ 3.28s] 앱 다시 뜸
[+ 7.09s] 긴 요청 결과
[+ 7.09s] curl → 502 (0.99s) 본문: <html> ⏎ <head><title>502 Bad Gateway</title></head> ⏎ <body…
[+ 7.09s] 0.25초마다 보낸 짧은 요청(보낸 시각 · 코드 · 걸린 초), 같은 코드는 묶음:
    +0.00s ~ +0.85s  200 ×4  (가장 오래 걸린 것 0.01s)
    +1.13s ~ +3.10s  502 ×8  (가장 오래 걸린 것 0.00s)
    +3.38s ~ +6.79s  200 ×13  (가장 오래 걸린 것 0.01s)
  access| 200 0.004 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.005
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 502 0.983 "GET /work?ms=3000 HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.983
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.000 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.001
  access| 502 0.001 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=502 urt=0.000
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.003
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.003
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.002 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.002
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.003
  access| 200 0.003 "GET /whoami HTTP/1.1" up=0.250.250.254:18361 ust=200 urt=0.003
  error | 2026/12/26 03:11:35 [error] 29#29: *48 upstream prematurely closed connection while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /work?ms=3000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=3000", host: "127.0.0.1:18360"
  error | 2026/12/26 03:11:35 [error] 29#29: *55 connect() failed (111: Connection refused) while connecting to upstream, client: 192.168.215.1, server: , request: "GET /whoami HTTP/1.1", upstream: "http://0.250.250.254:18361/whoami", host: "127.0.0.1:18360"
  error | (바로 위와 같은 줄 7개 더 — 시각 · 연결 번호만 다르다)
(스택 프레임 54줄은 뺐다)
```

## ⑨ Caddy — caddy

[caddy/Caddyfile](caddy/Caddyfile). 재시도 장면은 `lb_policy first`로 A(18366)를 먼저 고르게 했고, `fail_duration 1s`가 풀리도록 장면마다 1.5초 쉰다. Caddy는 재시도에 성공한 요청은 로그를 남기지 않았다. 끝의 (8)은 꺼진 A(18368) 다음 B(18362)를 GET · POST로 보낸다. `/off2r/`는 `lb_retries 1`, `/off2rf/`는 거기에 `fail_duration 1s`를 더했다.

```text
# 실행 2026-12-26 12:12:08 · scenario=caddy
caddy: http://localhost:18364 · http://localhost:18365
## (1) 백엔드가 꺼져 있다
[+ 0.02s] curl → 502 (0.00s)
  caddy | level="error" msg="dial tcp 0.250.250.254:18368: connect: connection refused" duration=0.001477873 status=502
## (2) 꺼진 A 다음에 살아 있는 B (lb_policy first, 그 밖은 기본값)
[+ 0.20s] curl → 502 (0.00s)
  caddy | level="error" msg="dial tcp 0.250.250.254:18368: connect: connection refused" duration=0.001269964 status=502
## (3) 앱이 4초 걸린다 — response_header_timeout 2s
[+ 0.45s] app:18361 <- GET /work?ms=4000 (원격 포트 58021)
[+ 0.50s] app:18361 일 시작 (4000ms 걸리는 일)
[+ 1.51s] app:18361 일하는 중 1s
[+ 2.40s] curl → 504 (2.01s)
[+ 2.52s] app:18361 일하는 중 2s
[+ 3.53s] app:18361 일하는 중 3s
[+ 4.54s] app:18361 일 끝 — 응답을 썼다(예외 없음)
  caddy | level="error" msg="net/http: timeout awaiting response headers" duration=2.004314787 status=504
## (4) 백엔드가 처리 중 끊는다 — /close
[+ 5.29s] raw:18366 GET /close — 응답 없이 닫음(FIN)
[+ 5.29s] curl → 502 (0.01s)
  caddy | level="error" msg="EOF" duration=0.006021978 status=502
## (4) 백엔드가 처리 중 끊는다 — /reset
[+ 5.50s] raw:18366 GET /reset — RST 로 끊음
[+ 5.50s] curl → 502 (0.01s)
  caddy | level="error" msg="EOF" duration=0.003795455 status=502
## (4) 백엔드가 처리 중 끊는다 — /half
[+ 5.77s] raw:18366 GET /half — 헤더 + 본문 10/100바이트만 쓰고 닫음
[+ 5.99s] curl → 000 (0.22s) curl exit 52 curl: (52) Empty reply from server
  caddy | level="warn" msg="aborting with incomplete response" upstream="host.docker.internal:18366" duration=0.005208081 error="reading: unexpected EOF"
## (5) X-Forwarded-For — 앱은 forward-headers-strategy=none
  Caddy 기본, X-Forwarded-For 없음
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18364 xff=[192.168.215.1]
  Caddy 기본, 위조 1.2.3.4
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18364 xff=[192.168.215.1]
  trusted_proxies private_ranges, 위조 1.2.3.4
    remoteAddr=127.0.0.1 scheme=http server=127.0.0.1:18365 xff=[1.2.3.4, 192.168.215.1]
## (6) 업로드 2MiB (크기 제한 설정 없음)
[+ 6.29s] app:18361 <- POST /upload (원격 포트 58037)
[+ 6.31s] app:18361 /upload 본문 2097152바이트 읽음
[+ 6.31s] curl → 200 (0.02s) 본문: read 2097152 bytes
## (7) GET  /retry/count (기본값)
[+ 8.02s] raw:18366 GET /count 처리 (이 서버 1번째) — 응답 없이 닫음
[+ 8.02s] curl → 502 (0.01s)
[+ 8.23s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  caddy | level="error" msg="EOF" duration=0.005100607 status=502
## (7) POST /retry/count (기본값)
[+ 9.93s] raw:18366 POST /count 처리 (이 서버 2번째) — 응답 없이 닫음
[+ 9.93s] curl → 502 (0.00s)
[+10.14s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  caddy | level="error" msg="EOF" duration=0.003285673 status=502
## (7) GET  /retry1/count (lb_retries 1)
[+11.85s] raw:18366 GET /count 처리 (이 서버 3번째) — 응답 없이 닫음
[+11.85s] raw:18366 GET /count 처리 (이 서버 4번째) — 응답 없이 닫음
[+11.85s] curl → 502 (0.01s)
[+12.06s] 처리 횟수: A(끊는 서버) +2 · B(Spring) +0
  caddy | level="error" msg="EOF" duration=0.004826738 status=502
## (7) POST /retry1/count (lb_retries 1)
[+13.93s] raw:18366 POST /count 처리 (이 서버 5번째) — 응답 없이 닫음
[+13.94s] curl → 502 (0.00s)
[+14.14s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  caddy | level="error" msg="EOF" duration=0.002324316 status=502
## (7) GET  /retry2/count (lb_retries 1 + fail_duration 1s)
[+16.01s] raw:18366 GET /count 처리 (이 서버 6번째) — 응답 없이 닫음
[+16.11s] app:18362 <- GET /count (원격 포트 58111)
[+16.13s] app:18362 GET /count 처리 (이 서버 1번째)
[+16.16s] curl → 200 (0.16s) 본문: app:18362 count=1
[+16.36s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +1
## (7) POST /retry2/count (lb_retries 1 + fail_duration 1s)
[+18.12s] raw:18366 POST /count 처리 (이 서버 7번째) — 응답 없이 닫음
[+18.12s] curl → 502 (0.01s)
[+18.32s] 처리 횟수: A(끊는 서버) +1 · B(Spring) +0
  caddy | level="error" msg="EOF" duration=0.006990837 status=502
## (8) GET  /off2r/count — 꺼진 A + B (lb_retries 1)
[+20.03s] curl → 502 (0.00s)
[+20.24s] 처리 횟수: A(끊는 서버) +0 · B(Spring) +0
  caddy | level="error" msg="dial tcp 0.250.250.254:18368: connect: connection refused" duration=0.002772215 status=502
## (8) POST /off2r/count — 꺼진 A + B (lb_retries 1)
[+21.93s] curl → 502 (0.00s)
[+22.14s] 처리 횟수: A(끊는 서버) +0 · B(Spring) +0
  caddy | level="error" msg="dial tcp 0.250.250.254:18368: connect: connection refused" duration=0.002262429 status=502
## (8) GET  /off2rf/count — 꺼진 A + B (lb_retries 1 + fail_duration 1s)
[+23.91s] app:18362 <- GET /count (원격 포트 58165)
[+23.91s] app:18362 GET /count 처리 (이 서버 2번째)
[+23.92s] curl → 200 (0.01s) 본문: app:18362 count=2
[+24.12s] 처리 횟수: A(끊는 서버) +0 · B(Spring) +1
## (8) POST /off2rf/count — 꺼진 A + B (lb_retries 1 + fail_duration 1s)
[+25.82s] app:18362 <- POST /count (원격 포트 58165)
[+25.82s] app:18362 POST /count 처리 (이 서버 3번째)
[+25.82s] curl → 200 (0.01s) 본문: app:18362 count=3
[+26.03s] 처리 횟수: A(끊는 서버) +0 · B(Spring) +1
```

## ⑩ 기본 타임아웃 65초 — wait

nginx(`/`, 타임아웃 기본값)와 Caddy(`handle`, 기본값)에 65초 요청을 동시에 보낸다. 앱 로그가 두 줄씩인 것은 두 요청이 함께 돌기 때문이다.

```text
# 실행 2026-12-26 11:44:20 · scenario=wait
nginx: http://localhost:18360
caddy: http://localhost:18364 · http://localhost:18365
## 앱이 65초 걸리는 요청을 nginx · Caddy 기본값으로 동시에
[+ 0.09s] app:18361 <- GET /work?ms=65000 (원격 포트 53176)
[+ 0.09s] app:18361 <- GET /work?ms=65000 (원격 포트 53177)
[+ 0.13s] app:18361 일 시작 (65000ms 걸리는 일)
[+ 0.13s] app:18361 일 시작 (65000ms 걸리는 일)
[+10.15s] app:18361 일하는 중 10s
[+10.15s] app:18361 일하는 중 10s
[+20.16s] app:18361 일하는 중 20s
[+20.16s] app:18361 일하는 중 20s
[+30.16s] app:18361 일하는 중 30s
[+30.16s] app:18361 일하는 중 30s
[+40.17s] app:18361 일하는 중 40s
[+40.17s] app:18361 일하는 중 40s
[+50.18s] app:18361 일하는 중 50s
[+50.18s] app:18361 일하는 중 50s
[+60.05s] nginx 쪽 결과
[+60.05s] curl → 504 (60.03s) 본문: <html>
 ⏎ <head><title>504 Gateway Time-out</title></head>
 …
[+60.19s] app:18361 일하는 중 60s
[+60.19s] app:18361 일하는 중 60s
[+65.23s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+65.24s] app:18361 일 끝 — 응답을 썼다(예외 없음)
[+65.26s] Caddy 쪽 결과
[+65.26s] curl → 200 (65.23s) 본문: done 65000ms
  access| 504 60.026 "GET /work?ms=65000 HTTP/1.1" up=0.250.250.254:18361 ust=504 urt=60.026
  error | 2026/12/26 02:45:25 [error] 29#29: *3 upstream timed out (110: Operation timed out) while reading response header from upstream, client: 192.168.215.1, server: , request: "GET /work?ms=65000 HTTP/1.1", upstream: "http://0.250.250.254:18361/work?ms=65000", host: "127.0.0.1:18360"
```

## ⑪ 손으로 해 보기 — serve

앱(18361)과 nginx만 띄우고 Enter를 기다린다. 앱 설정은 `-Pargs`로 넘긴다. 터미널 A:

```bash
./gradlew -q proxyLab -Pscenario=serve \
  -Pargs='--server.forward-headers-strategy=native --server.tomcat.remoteip.internal-proxies=127\.0\.0\.1'
```

```text
# 실행 2026-12-26 12:14:02 · scenario=serve
nginx: http://localhost:18360
앱 127.0.0.1:18361 [server.forward-headers-strategy=native, server.tomcat.remoteip.internal-proxies=127\.0\.0\.1] · 끊는 백엔드 127.0.0.1:18366 · nginx 127.0.0.1:18360
다른 터미널에서 curl 한다. 끝내려면 이 터미널에서 Enter
[+ 4.72s] app:18361 <- GET /whoami (원격 포트 58445)
```

(nginx가 떴는지 보려고 먼저 보낸 `curl` 하나의 도착 줄은 뺐다. 남은 `<- GET /whoami` 줄이 아래 터미널 B의 요청이다.)

터미널 B:

```bash
curl -s -H 'X-Forwarded-For: 1.2.3.4' localhost:18360/whoami
```

```text
remoteAddr=192.168.215.1 scheme=https server=localhost:443 xff=[1.2.3.4]
```

(`localhost`로 보내서 ③의 `127.0.0.1`과 서버 이름이 다르다.) nginx가 앱 쪽에 보내는 요청 머리는 끊는 백엔드의 `/echo`로 본다.

```bash
curl -s -H 'X-Forwarded-For: 1.2.3.4' localhost:18360/raw/echo
curl -s localhost:18360/old-raw/echo
```

```text
GET /echo HTTP/1.1
Host: localhost:18360
X-Forwarded-For: 1.2.3.4, 192.168.215.1
X-Forwarded-Proto: https
User-Agent: curl/8.7.1
Accept: */*
GET /echo HTTP/1.0
Host: localhost:18360
X-Forwarded-For: 192.168.215.1
X-Forwarded-Proto: https
User-Agent: curl/8.7.1
Accept: */*
```

터미널 A에서 Enter를 치면 앱 · 끊는 백엔드(18366) · 컨테이너가 내려간다. 그 밖에 해 볼 것:

- `-Pargs`를 빼고(전략 none) 같은 curl을 친다. `remoteAddr`와 `xff=[…]`를 ③의 표와 맞춰 본다.
- `curl -i localhost:18360/off/`, `curl -i 'localhost:18360/t2/work?ms=3000'`을 치고 `docker logs proxy-nginx 2>&1 | tail -3`으로 error 줄을 읽는다.
- `docs/notes/reverse-proxy/nginx/nginx.conf`의 `location /` 안에 `client_max_body_size 5m;`를 넣고 `docker exec proxy-nginx nginx -s reload` 뒤, 2MiB 업로드(`curl -s -o /dev/null -w '%{http_code}\n' --data-binary @build/proxy-work/2MiB.bin -H 'Content-Type: application/octet-stream' localhost:18360/upload`, 파일은 ⑥이 만든 것)가 413에서 200으로 바뀌는지 본다. reload 전에 설정이 컨테이너에 들어갔는지 `docker exec proxy-nginx nginx -T | grep client_max`로 본다. 끝나면 그 줄을 지운다.

  [run-proxy.sh](run-proxy.sh)는 `nginx.conf` **파일 하나**를 컨테이너에 붙인다(`-v …/nginx.conf:/etc/nginx/nginx.conf:ro`). 그래서 저장하는 방식에 따라 결과가 갈렸다(2번 확인).

  | 저장 방식                                              | 컨테이너 안 `nginx.conf`                                 | reload 뒤 2MiB 업로드 |
  | ------------------------------------------------------ | -------------------------------------------------------- | --------------------- |
  | 같은 파일에 덮어쓰기(`python3`의 `open(p, 'w')`)       | 바뀐 줄이 보였다                                         | 200                   |
  | 새 파일을 쓰고 이름 바꾸기(`sed … > tmp && mv tmp 원래`) | `open() "/etc/nginx/nginx.conf" failed (2: No such file or directory)` | 413 그대로(옛 설정으로 계속 돈다) |

  편집기 중에는 뒤의 방식으로 저장하는 것이 있다(vim의 일부 설정 · IDE의 "안전 저장"). 바뀐 줄이 안 보이면 `run-proxy.sh nginx`로 컨테이너를 다시 만든다. 한 번 끊긴 뒤에는 같은 파일에 덮어써도 보이지 않았다.

## 단서 — 확인한 것과 문서 · 추론

| 무엇                                                         | 근거                                                                                                                                                                                                                       |
| ------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| nginx 1.29.7부터 upstream keepalive · HTTP/1.1이 기본        | 실측(⑤) + [nginx CHANGES](https://nginx.org/en/CHANGES) 1.29.7(2026-03-24) 항목 둘. upstream 문서의 기본값 `keepalive 32 local`. proxy 문서는 "1.29.7부터 1.1이 기본, 그 전에는 1.0"이라고 적는다                          |
| nginx가 `Connection` 헤더를 upstream에 보내지 않는다(HTTP/1.0에서도) | 실측(⑤ 끝 echo). `/raw/echo`는 `GET /echo HTTP/1.1`, `/old-raw/echo`는 `GET /echo HTTP/1.0`이었고 둘 다 `Host` · `X-Forwarded-For` · `X-Forwarded-Proto` · `User-Agent` · `Accept`뿐이었다. 다시 보기: ⑪ `serve`로 띄운 뒤(끊는 백엔드도 함께 뜬다) `curl -s localhost:18360/raw/echo` · `curl -s localhost:18360/old-raw/echo`. 같은 문서의 `proxy_set_header` 기본값 칸에는 아직 `Connection close`가 적혀 있다(문서끼리 어긋난다). 1.29.7 전의 `Connection: close` 기본은 **문서로만** 안다 |
| POST는 이미 보냈으면 다음 서버로 안 간다(1.9.13~)            | 실측(④) + [proxy 문서](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_next_upstream)의 `non_idempotent` 설명                                                                                                |
| `max_fails=1 fail_timeout=10s` 기본                          | upstream 문서. 이 실험은 장면이 섞이지 않게 A에 `max_fails=0`을 붙여 재지 않았다                                                                                                                                             |
| RST가 nginx 로그에 `prematurely closed`로 찍혔다             | 실측(①). OrbStack 포워딩이 RST를 FIN으로 바꿔 전한 것으로 본다 — **추론**. Caddy도 `/close` · `/reset` 모두 `EOF`였다                                                                                                       |
| 원격 포트가 2씩 는다                                         | 실측(⑤). OrbStack 포워딩이 맥 쪽 포트를 하나 더 쓰는 것으로 본다 — **추론**                                                                                                                                                 |
| 504 뒤 앱이 응답을 쓸 때 예외가 없다                         | 실측(②). 작은 응답이 커널 송신 버퍼에 들어가며 쓰기가 끝난 것으로 본다 — **추론**. 큰 응답이면 `IOException`이 날 수 있다(재지 않았다)                                                                                     |
| `RemoteIpValve` 기본 `internal-proxies`에 사설 대역 전부     | 실측(③ 첫 줄, Spring Boot 3.5.15 `ServerProperties`)                                                                                                                                                                      |
| `server.shutdown` 기본 `graceful`, 단계 한도 30초            | spring-boot-autoconfigure 3.5.15 jar의 `META-INF/spring-configuration-metadata.json`(`server.shutdown` 기본값 `graceful`, `spring.lifecycle.timeout-per-shutdown-phase` `30s`). 멀티파트 한도 `1MB` · `10MB`도 같은 파일 |
| graceful 중 새 연결은 거절된다                               | 실측(⑧ error 줄 `connect() failed (111: Connection refused)`)                                                                                                                                                              |
| Caddy 재시도 기본 0, 처리 중 실패는 GET만, 연결 실패는 메서드와 상관없이 | [reverse_proxy 문서](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)의 `lb_retries` · `lb_try_duration` · `lb_retry_match`. 실측(⑨): 기본은 연결 실패도 다시 안 갔다(횟수 0). (8) `/off2rf/`에서 POST도 B로 가서 200. `/off2r/`(`fail_duration` 없음)는 GET · POST 모두 502였고 로그는 한 줄이라, 같은 A로 다시 갔다는 것은 **추론** |
| Caddy는 받은 `X-Forwarded-*`를 기본으로 무시                 | 같은 문서("스푸핑을 막으려고 들어온 값을 무시한다"는 취지) + 실측(⑨ (5))                                                                                                                                                   |
| Caddy `response_header_timeout` 기본 없음, `dial_timeout` 3s | 같은 문서. 실측은 ⑩(65초 200)                                                                                                                                                                                              |
| Caddy가 헤더 뒤 끊김에서 손님 연결을 끊었다                  | 실측(⑨ `/half`, curl `(52) Empty reply`, Caddy `aborting with incomplete response`). 손님에게 헤더를 쓰기 전이었다는 해석은 **추론**                                                                                       |
| HTTP/1.0에서 연결이 요청마다 생기는 이유                    | 헤더에 `Connection`이 없는데도 20개였다(⑤). HTTP/1.0은 따로 말하지 않으면 연결을 응답 하나로 끝내는 규칙이라 Tomcat이 닫은 것으로 본다 — **추론**(Tomcat 쪽을 보지 않았다) |
| `proxy_read_timeout`은 두 읽기 사이 간격                     | [proxy 문서](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_read_timeout)("응답 전체가 아니라 연속한 두 읽기 사이에만"). 이 노트의 504는 모두 첫 바이트(헤더)가 오지 않은 경우다 |
| `while connecting` 504                                       | 실측(① (5), `proxy_connect_timeout 2s` 뒤 504 2.01초). 기본값 60초는 문서 |
| 느린 GET은 서버마다 다시 간다                                | 실측(④ `/slow2/` 4.01초 504, 두 서버 모두 처리 · `/slow2-t1/` 2.01초, 한 서버). `proxy_next_upstream_tries` 기본 0(제한 없음)은 문서 |
| upstream 이름은 시작 때 한 번 푼다 · `no live upstreams`     | [upstream 문서](https://nginx.org/en/docs/http/ngx_http_upstream_module.html#resolve)의 `resolve`(1.27.3부터 무료 버전). `no live upstreams` 구절은 이 실험에서 보지 못했다 — 문서 · 경험 문장, 재지 않았다 |
| upstream `keepalive_timeout` 기본 60초 · keepalive 경합      | upstream 문서. 경합은 재지 않았다. Tomcat 쪽 keep-alive 기본값은 설정 메타데이터에 비어 있어 확인하지 못했다 |
| 전략을 적지 않아도 쿠버네티스에서는 native                   | 실측(③ 끝 두 묶음). 팀장이 Spring Boot 3.5.15 소스로 확인: `CloudPlatform.isUsingForwardHeaders()`는 `NONE`만 false, 전략이 없으면 감지된 플랫폼을 따른다(`TomcatWebServerFactoryCustomizer`). 쿠버네티스 감지는 `KUBERNETES_SERVICE_HOST` · `KUBERNETES_SERVICE_PORT` |
| `Host` 위조는 `$host`로도 막히지 않는다                      | 실측(③ 각 전략 끝 줄). `server_name` · `default_server`로 막는 것은 재지 않았다 |
| `nginx:alpine`의 멈춤 신호는 `SIGQUIT`                        | 실측(⑦ (2) `docker inspect`). 5초 요청 200, 15초 요청은 10초 대기 뒤 강제 종료로 `Empty reply` |
| Spring `1MB` = 1,048,576바이트                               | 실측(⑥ `DataSize`, 앱 직접 1,048,577B 파일 413) |
| curl이 큰 업로드에 `Expect: 100-continue`를 붙인다           | 실측(⑥ `curl -v`). 붙지 않는 클라이언트에서 413이 어떻게 보이는지는 재지 않았다 |
| Pingora                                                      | 재지 않았다. [quick start](https://github.com/cloudflare/pingora/blob/main/docs/quick_start.md) · [failover](https://github.com/cloudflare/pingora/blob/main/docs/user_guide/failover.md) 문서만 읽었다                     |

# 04. 네트워크 — 요청 하나가 서버에 닿기까지

웹 서버는 하루 종일 네트워크로 말을 주고받는다. 브라우저와, DB와, Redis와, 다른 회사 API와.
이 문서는 "연결이 거부됐다", "타임아웃", "502", "백로그" 같은 말을 이해하는 데 필요한 만큼만 다룬다.
직접 해 보는 실험은 모두 3절에서 띄우는 파이썬 내장 웹 서버(`127.0.0.1:8099`) 하나에 `lsof` · `netstat` · `curl`을 대 보는 식이고, 5절만 아무도 없는 8098번을 쓴다. 1절 그림의 `shop.example.com` · `GET /orders/1`은 흐름을 보이려는 예시 이름이다.

> 이 문서가 받쳐 주는 노트: [스레드 모델](../thread-model/concept.md) (백로그 · nginx · 느린 클라이언트), [트랜잭션](../transactions/concept.md) (DB 커넥션 · 타임아웃), [배포 생명주기](../deploy/concept.md) (소켓 · 연결 끊기 · 백로그).

## 목차

1. [큰 그림 — 브라우저에서 DB까지](#1-큰-그림--브라우저에서-db까지)
2. [IP 주소와 포트](#2-ip-주소와-포트)
3. [소켓 — 연결의 양 끝](#3-소켓--연결의-양-끝)
4. [TCP — 연결을 맺고 끊는 법](#4-tcp--연결을-맺고-끊는-법)
5. [백로그 — 서버가 아직 못 받은 연결](#5-백로그--서버가-아직-못-받은-연결)
6. [HTTP — 요청과 응답의 모양](#6-http--요청과-응답의-모양)
7. [프록시 — 중간에 서는 서버](#7-프록시--중간에-서는-서버)
8. [타임아웃 — 언제까지 기다릴 건가](#8-타임아웃--언제까지-기다릴-건가)
9. [정리](#9-정리)

---

## 1. 큰 그림 — 브라우저에서 DB까지

```text
브라우저                  서버 (Spring Boot)               DB (MySQL)
 │ ① DNS 조회: shop.example.com → 203.0.113.10
 │ ② TCP 연결 ──────────▶ Tomcat 이 연결 수락
 │ ③ GET /orders/1 ─────▶ 워커 스레드가 컨트롤러 실행
 │                         │ ④ 풀에서 DB 커넥션 빌림
 │                         │ ⑤ SQL 전송 (이것도 TCP) ──────▶ 실행
 │                         │ ⑥ 결과 받음 ◀──────────────────
 │                         │ ⑦ 커넥션 반납
 │ ⑧ 200 OK + JSON ◀──────
```

웹 요청 하나 안에 **네트워크 왕복이 여러 번** 있다. [01. 컴퓨터 구조 4-4 시간 감각](01-computer.md#4-4-시간-감각--1ns를-1초로-늘리면)에서 본 것처럼 왕복 한 번이 CPU 계산 수백만 번에 해당하니, 서버 성능은 대부분 여기서 결정된다.

→ ①의 DNS 조회가 어디서 답을 얻고(JVM 캐시 · 리졸버 · 권한 서버), 레코드를 바꾼 뒤에도 왜 한동안 옛 주소로 가는지는 실무 [DNS 노트](../dns/concept.md)에서 직접 잰다.

---

## 2. IP 주소와 포트

- **IP 주소** = 컴퓨터(정확히는 네트워크 카드)의 주소. `203.0.113.10` 같은 숫자 4개(IPv4. 주소는 32비트 = 4바이트다 — [RFC 791 2.3절](https://www.rfc-editor.org/rfc/rfc791#section-2.3)).
- **포트** = 그 컴퓨터 안에서 **어느 프로그램**인지 고르는 번호(0~65535, 16비트 — [RFC 9293 3.1절](https://www.rfc-editor.org/rfc/rfc9293#section-3.1)). 건물 주소와 호수 같은 관계다.

| 주소                          | 뜻                                                                                                             |
| ----------------------------- | -------------------------------------------------------------------------------------------------------------- |
| `127.0.0.1` · `localhost`     | 나 자신. 네트워크 카드를 안 거치고 OS 안에서 돈다([man 7 ip](https://man7.org/linux/man-pages/man7/ip.7.html)) |
| `0.0.0.0` (서버가 bind 할 때) | "이 컴퓨터의 모든 주소로 오는 연결을 받겠다"                                                                   |

자주 보는 포트:

| 포트     | 누가                                                                                                                                                                    | 이 레포에서                                                    |
| -------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------- |
| 80 · 443 | HTTP · HTTPS ([RFC 9110 4.2절](https://www.rfc-editor.org/rfc/rfc9110#section-4.2))                                                                                     | nginx 실습                                                     |
| 8080     | Tomcat(Spring Boot) 기본 ([`server.port`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.port)) | 평소 앱. 실습용 프로필은 8081 · 8082 · 8083                    |
| 3306     | MySQL ([MySQL 8.0 6.2.4절](https://dev.mysql.com/doc/refman/8.0/en/connecting.html))                                                                                    | Docker 로 띄운 MySQL 은 **호스트 3307 · 3308** → 컨테이너 3306 |
| 5432     | PostgreSQL ([`port`](https://www.postgresql.org/docs/16/runtime-config-connection.html#GUC-PORT))                                                                       | 호스트 5433 → 컨테이너 5432                                    |
| 6379     | Redis ([RESP 문서](https://redis.io/docs/latest/develop/reference/protocol-spec/#network-layer))                                                                        | 호스트 6380 → 컨테이너 6379                                    |

`docker-compose.yml`의 `ports: ["3308:3306"]`은 "내 맥의 3308번으로 오면 컨테이너의 3306번으로 넘겨라"라는 뜻이다([Compose 파일 `ports` 짧은 문법](https://docs.docker.com/reference/compose-file/workload-spec/): `호스트:컨테이너`). 포트를 바꿔 둔 이유는 다른 프로젝트의 DB와 충돌하지 않게 하려는 것이다.

---

## 3. 소켓 — 연결의 양 끝

**소켓**은 프로그램이 네트워크 연결을 다루는 손잡이다. OS 입장에서는 파일 디스크립터 하나다([man 2 socket](https://man7.org/linux/man-pages/man2/socket.2.html) · [02. 운영체제 8절 파일 디스크립터](02-os.md#8-파일-디스크립터--열린-것마다-붙는-번호)).

서버에는 소켓이 두 종류 있다.

```text
서버 프로세스
  ├─ 리슨 소켓 (127.0.0.1:8099)    ← 연결을 기다리는 소켓. 하나뿐
  ├─ 연결 소켓 (클라이언트 A 전용) ← accept() 할 때마다 하나씩 생김
  ├─ 연결 소켓 (클라이언트 B 전용)
  └─ ...
```

연결 하나는 **(내 IP, 내 포트, 상대 IP, 상대 포트)** 네 값으로 구분된다([RFC 9293 3.4.1절](https://www.rfc-editor.org/rfc/rfc9293#section-3.4.1)). 클라이언트 쪽 포트는 OS가 아무 빈 번호나 골라 준다(임시 포트. [4-3 TIME_WAIT 실측](#4-3-연결-끊기와-time_wait)에서는 63374였다. `connect` 때 빈 포트에 자동으로 묶인다 — [man 7 ip](https://man7.org/linux/man-pages/man7/ip.7.html)).

**직접 해 보기** — 파이썬 내장 웹 서버를 8099번에 띄우고 본다(아무 빈 포트나 된다).

실험 준비: 빈 폴더를 하나 만들어 그 안에서 `echo hello > index.html`로 파일 하나를 만들고, 같은 폴더에서 아래 명령으로 서버를 띄운다. 이 서버는 띄운 폴더의 파일을 그대로 내준다. 4-3 · 6-1 · 8절의 실험도 이 서버와 `index.html`을 그대로 쓰니 8절까지 띄워 둔다.

```bash
python3 -m http.server 8099 --bind 127.0.0.1
```

다른 터미널에서:

```bash
lsof -nP -iTCP:8099 -sTCP:LISTEN
```

```text
COMMAND     PID USER FD   TYPE  ... NODE NAME
python3.1 71673 <me> 3u   IPv4  ... TCP  127.0.0.1:8099 (LISTEN)
```

(가운데 열 몇 개를 `...`로 줄이고 사용자 이름을 가렸다.) COMMAND는 프로그램 이름인데 9글자에서 잘려 `python3.1`로 보인다. FD의 `3u`는 fd 3번을 읽기 · 쓰기(`u`)로 열었다는 뜻이다.

PID 71673인 파이썬이 fd 3번으로 8099번을 `LISTEN`(연결 대기) 중이다. "이 포트를 누가 쓰고 있지?"를 알아낼 때 쓰는 명령이다.

---

## 4. TCP — 연결을 맺고 끊는 법

### 4-1. TCP가 해 주는 것

네트워크는 원래 믿을 수 없다. 데이터 조각(패킷)이 사라지기도, 순서가 바뀌기도, 두 번 오기도 한다.
**TCP**는 그 위에서 "보낸 순서대로, 빠짐없이, 한 번씩" 도착하게 해 준다(번호 붙이기, 받았다는 확인, 안 오면 다시 보내기 — [RFC 9293 2.2절](https://www.rfc-editor.org/rfc/rfc9293#section-2.2)).
HTTP · MySQL · PostgreSQL · Redis 프로토콜이 전부 TCP 위에서 돈다.

(**UDP**는 그런 보장 없이 그냥 던진다([RFC 768](https://www.rfc-editor.org/rfc/rfc768)). 빠르고 단순하다. DNS 조회([RFC 1035 4.2.1절](https://www.rfc-editor.org/rfc/rfc1035#section-4.2.1)), 동영상 · 게임, HTTP/3([RFC 9114](https://www.rfc-editor.org/rfc/rfc9114))가 쓴다.)

### 4-2. 연결 맺기 — 3-way handshake

TCP는 데이터를 보내기 전에 먼저 **연결**을 맺는다([RFC 9293 3.5절](https://www.rfc-editor.org/rfc/rfc9293#section-3.5)).

```text
클라이언트                          서버 (LISTEN 중)
    │ ── SYN (연결하자) ──────────────▶ │
    │ ◀──────── SYN+ACK (좋아) ──────── │
    │ ── ACK (확인) ──────────────────▶ │   ← 커널이 백로그(5절)에 넣는다
    │        연결 완료 (ESTABLISHED)     │
    │ ── 데이터 ─────────────────────▶  │
```

그림의 백로그는 맺어진 연결이 애플리케이션에게 꺼내지기를 기다리는 커널의 대기열이다([5절 백로그](#5-백로그--서버가-아직-못-받은-연결)).

**왕복 한 번(1 RTT)이 그냥 사라진다.** HTTPS면 암호화 협상(TLS)으로 왕복이 한두 번 더 든다.
그래서 매번 새로 연결하지 않고 **연결을 재사용**한다.

- HTTP keep-alive([RFC 9112 9.3절](https://www.rfc-editor.org/rfc/rfc9112#section-9.3)): 한 연결로 요청 여러 개 (차례로. 동시에 싣는 HTTP/2, UDP 위의 HTTP/3 → [HTTP/2 · HTTP/3 노트](../http2/concept.md))
- DB **커넥션 풀**(HikariCP): DB 연결을 미리 열어 두고 빌려 쓴다 → [05. 데이터베이스 7절 커넥션과 커넥션 풀](05-database.md#7-커넥션과-커넥션-풀)

→ HTTPS의 왕복(TLS 1.2는 2번, 1.3은 1번)을 직접 세고, 인증서가 거절되는 장면을 보는 곳: [TLS 노트](../tls/concept.md)

### 4-3. 연결 끊기와 TIME_WAIT

끊을 때는 양쪽이 각각 "나 그만 보낼게(FIN)"를 주고받는다. **먼저 끊은 쪽**은 잠깐(macOS 기본 약 30초 = [MSL 15초](https://github.com/apple-oss-distributions/xnu/blob/xnu-11215.81.4/bsd/netinet/tcp_timer.h#L175)의 두 배, Linux 60초 — [`TCP_TIMEWAIT_LEN`](https://github.com/torvalds/linux/blob/v6.12/include/net/tcp.h#L126)) `TIME_WAIT` 상태로 남는다([RFC 9293 3.6.1절](https://www.rfc-editor.org/rfc/rfc9293#section-3.6.1)). 늦게 도착한 패킷이 새 연결에 섞이지 않게 하려는 것이다.

실험 준비: [3절](#3-소켓--연결의-양-끝)에서 띄운 8099번 서버에 `curl`로 요청을 한 번 보내고, macOS의 `TIME_WAIT`는 약 30초라 그 안에 바로 `netstat`을 본다. 맞는 결과는 8099번 쪽 연결 하나가 `TIME_WAIT`로 남는 것이다.

```bash
curl -s -o /dev/null http://127.0.0.1:8099/index.html
```

```bash
netstat -an -p tcp | grep -E "Proto|8099"
```

```text
Proto Recv-Q Send-Q  Local Address          Foreign Address        (state)
tcp4       0      0  127.0.0.1.8099         *.*                    LISTEN
tcp4       0      0  127.0.0.1.8099         127.0.0.1.63374        TIME_WAIT
```

macOS `netstat`은 주소와 포트를 `.`으로 잇는다(`127.0.0.1.8099` = 127.0.0.1의 8099번). 첫 줄은 리슨 소켓이라 상대 주소가 `*.*`(아직 없음)이고, 둘째 줄이 방금 끝난 연결이다.
파이썬 서버(HTTP/1.0)가 응답 후 먼저 끊었으니 서버 쪽 연결이 `TIME_WAIT`로 남았다. 상대(curl)의 임시 포트가 63374였다.
요청마다 연결을 새로 맺고 끊으면 `TIME_WAIT`가 수만 개 쌓여 포트가 바닥나는 일도 생긴다(Linux 기본 임시 포트는 32768 ~ 60999 — [커널 문서 `ip_local_port_range`](https://docs.kernel.org/networking/ip-sysctl.html)). 이것도 연결을 재사용하는 이유다.

더 깊이: [패킷 직접 보기 1절 먼저 찍어 보기](../packets/concept.md#1-먼저-찍어-보기--요청-하나는-패킷-몇-개인가) · [3절 끊기는 장면](../packets/concept.md#3-끊기는-장면--예외-글자와-패킷-짝짓기) — 맺기 세 줄과 끊기(FIN · RST)를 `tcpdump`로 직접 찍고, 예외 글자와 짝짓는다.

---

## 5. 백로그 — 서버가 아직 못 받은 연결

3-way handshake는 **커널**이 처리한다. 애플리케이션(Tomcat)은 다 맺어진 연결을 나중에 `accept()`로 꺼내 갈 뿐이다.
그 사이 연결이 기다리는 커널의 대기열이 **백로그(backlog)** 다([man 2 listen](https://man7.org/linux/man-pages/man2/listen.2.html) NOTES).

```text
클라이언트들 ── SYN ──▶ [커널] handshake 완료 ──▶ 백로그 [연결][연결][연결]
                                                         │
                                                 Tomcat 이 accept() 로 꺼냄
```

- 백로그 크기는 서버가 `listen()` 할 때 정한다. Tomcat은 [`server.tomcat.accept-count`](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.tomcat.accept-count)(기본 100). OS 상한도 있다(macOS `kern.ipc.somaxconn` 기본 128 — [XNU 소스](https://github.com/apple-oss-distributions/xnu/blob/xnu-11215.81.4/bsd/kern/uipc_socket.c#L262)).
- 백로그가 꽉 차면 커널은 새 SYN을 **무시한다**. 클라이언트는 응답이 없으니 SYN을 다시 보내며 기다리다 결국 타임아웃이 난다.

**연결 거부 vs 타임아웃** — 둘은 원인이 다르다([man 2 connect](https://man7.org/linux/man-pages/man2/connect.2.html#ERRORS)의 `ECONNREFUSED` · `ETIMEDOUT`).

| 증상                          | 뜻                                                                   |
| ----------------------------- | -------------------------------------------------------------------- |
| `Connection refused` (즉시)   | 그 포트에 **아무도 LISTEN 하지 않는다**. 서버가 죽었거나 포트가 틀림 |
| `connect timed out` (한참 뒤) | SYN에 대답이 없다. 백로그가 꽉 찼거나, 방화벽이 막거나, 주소가 틀림  |

실험 준비: 8098번에는 아무것도 띄우지 않는다(`lsof -nP -iTCP:8098 -sTCP:LISTEN`이 아무것도 찍지 않으면 된다). 맞는 결과는 기다리지 않고 바로 연결에 실패하는 것이다.

```bash
curl -sS http://127.0.0.1:8098/
```

```text
curl: (7) Failed to connect to 127.0.0.1 port 8098 after 0 ms:
Couldn't connect to server
```

(한 줄로 나오는 메시지를 두 줄로 끊었다.) `(7)`은 curl의 종료 코드로 "서버에 연결하지 못했다"는 뜻이다.

8098번엔 아무도 없으니 **0ms 만에** 거부됐다. 백로그가 찼을 때의 모습은 [스레드 모델 5절 — acceptCount까지 차면](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일)에서 실측했다.

---

## 6. HTTP — 요청과 응답의 모양

### 6-1. 그냥 텍스트다

HTTP/1.1은 사람이 읽을 수 있는 텍스트 형식이다([RFC 9112 2.1절](https://www.rfc-editor.org/rfc/rfc9112#section-2.1)). `curl -v`로 실제로 오가는 내용을 본다. [3절](#3-소켓--연결의-양-끝)에서 띄운 8099번 서버에 그대로 보낸다.

```bash
curl -v http://127.0.0.1:8099/index.html
```

```text
*   Trying 127.0.0.1:8099...
* Connected to 127.0.0.1 (127.0.0.1) port 8099
> GET /index.html HTTP/1.1
> Host: 127.0.0.1:8099
> User-Agent: curl/8.7.1
> Accept: */*
>
* Request completely sent off
* HTTP 1.0, assume close after body
< HTTP/1.0 200 OK
< Server: SimpleHTTP/0.6 Python/3.13.11
< Date: Tue, 08 Dec 2026 15:36:00 GMT
< Content-type: text/html
< Content-Length: 6
< Last-Modified: Tue, 08 Dec 2026 15:35:58 GMT
<
hello
```

(진행률 표시 줄은 지웠다.) `*`는 curl의 설명, `>`는 보낸 것, `<`는 받은 것이다. 마지막 `hello`는 3절에서 만든 `index.html`의 내용이다(줄바꿈까지 6바이트라 `Content-Length: 6`).

```text
요청                                   응답
┌──────────────────────────────┐      ┌──────────────────────────────┐
│ GET /index.html HTTP/1.1     │ 줄 1 │ HTTP/1.0 200 OK              │ 상태 줄
│ Host: 127.0.0.1:8099         │ 헤더 │ Content-type: text/html      │ 헤더
│ Accept: */*                  │      │ Content-Length: 6            │
│ (빈 줄)                      │      │ (빈 줄)                      │
│ (본문 — GET 은 보통 없음)    │      │ hello                        │ 본문
└──────────────────────────────┘      └──────────────────────────────┘
```

Spring의 `@GetMapping`, `@RequestHeader`, `@RequestBody`, `ResponseEntity`는 전부 이 텍스트의 각 부분을 자바 객체로 바꿔 주는 장치다.

### 6-2. 메서드와 멱등성

| 메서드   | 뜻            | 멱등? | 같은 요청을 두 번 보내면        |
| -------- | ------------- | ----- | ------------------------------- |
| `GET`    | 조회          | O     | 결과 같음                       |
| `PUT`    | 통째로 바꾸기 | O     | 두 번 바꿔도 결과는 같음        |
| `DELETE` | 삭제          | O     | 이미 지워졌을 뿐                |
| `POST`   | 만들기 · 처리 | **X** | **주문이 두 번 들어갈 수 있다** |

**멱등(idempotent)** = 여러 번 해도 한 번 한 것과 결과가 같다([RFC 9110 9.2.2절](https://www.rfc-editor.org/rfc/rfc9110#section-9.2.2)). 네트워크는 실패하면 재시도하는 게 기본인데, 응답만 유실된 경우 재시도하면 같은 요청이 두 번 처리된다.
`POST /orders`를 안전하게 재시도하려면 "이 요청 ID는 이미 처리했다"를 서버가 기억해야 한다(멱등 키. 헤더 이름을 정하는 [IETF 초안 `Idempotency-Key`](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)도 있다). 트랜잭션 노트의 Redis 락 · 중복 방지와 이어진다.

### 6-3. 상태 코드

첫 자리가 응답의 종류를 정한다([RFC 9110 15절](https://www.rfc-editor.org/rfc/rfc9110#section-15)).

| 코드 | 뜻                  | 자주 보는 것                                                                       |
| ---- | ------------------- | ---------------------------------------------------------------------------------- |
| 2xx  | 성공                | 200 OK, 201 Created, 204 No Content                                                |
| 3xx  | 다른 데로 가라      | 301 · 302 리다이렉트, 304 Not Modified(캐시 그대로 써라)                           |
| 4xx  | **클라이언트** 잘못 | 400 잘못된 요청, 401 로그인 필요, 403 권한 없음, 404 없음, 409 충돌, 429 너무 많이 |
| 5xx  | **서버** 잘못       | 500 서버 예외, 502 Bad Gateway, 503 과부하 · 점검, 504 Gateway Timeout             |

502와 504는 **프록시(nginx 등)가 말하는 것**이다([RFC 9110 15.6.3절](https://www.rfc-editor.org/rfc/rfc9110#section-15.6.3) · [15.6.5절](https://www.rfc-editor.org/rfc/rfc9110#section-15.6.5)). 502는 "내 뒤의 서버(Tomcat)가 연결을 거부했거나(죽었거나 재시작 중) 이상한 응답을 받았다", 504는 "뒤의 서버가 제때 대답을 안 했다"는 뜻이다(nginx는 연결 시도가 시간 안에 안 끝나도 504다 — [nginx 1.31.11 `ngx_http_upstream.c`](https://github.com/nginx/nginx/blob/release-1.31.11/src/http/ngx_http_upstream.c#L4658-L4689)). 배포 중에 502가 잠깐 튀는 건 앞의 경우다. nginx 로그에 504가 쌓이면 Tomcat 쪽이 느린 것이다.

---

## 7. 프록시 — 중간에 서는 서버

```text
브라우저 ──▶ [ 로드 밸런서 / nginx ] ──▶ Tomcat 1
               (리버스 프록시)        ──▶ Tomcat 2
                                      ──▶ Tomcat 3
```

**리버스 프록시**는 클라이언트 대신 요청을 받아 뒤의 서버로 넘기는 서버다([RFC 9110 3.7절](https://www.rfc-editor.org/rfc/rfc9110#section-3.7)의 gateway). 하는 일:

- **분산**: 여러 Tomcat에 나눠 보냄([로드 밸런싱](https://nginx.org/en/docs/http/load_balancing.html))
- **HTTPS 처리**: 암호화는 nginx가 풀고 뒤로는 평문
- **느린 클라이언트 막아 주기**: 느린 휴대폰이 요청을 천천히 보내도 nginx가 다 받아 둔 뒤 Tomcat에 한 번에 넘긴다([`proxy_request_buffering`](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_request_buffering), 기본 on). Tomcat 워커가 느린 클라이언트를 기다리느라 묶이지 않는다.
- 정적 파일, 압축, 접속 제한

실측은 [스레드 모델 6절 — nginx를 Tomcat 앞에 세우는 이유](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유).

---

## 8. 타임아웃 — 언제까지 기다릴 건가

네트워크 너머의 상대는 언제든 느려지거나 사라질 수 있다. **타임아웃이 없으면 스레드는 영원히 기다린다**(JDK [`Socket.setSoTimeout`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/Socket.html#setSoTimeout(int)): 0은 무한). 그 스레드가 쥔 DB 커넥션 · 락도 영원히 안 풀린다.

| 타임아웃                | 무엇을 기다리나                         | 예                                                                                                                                             |
| ----------------------- | --------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
| connect timeout         | TCP 연결이 맺어지기까지                 | 상대 기계가 응답하지 않을 때(꺼짐 · 방화벽) 빨리 포기                                                                                          |
| read(socket) timeout    | 연결 후 응답 바이트가 오기까지          | 외부 API가 30초째 대답이 없을 때                                                                                                               |
| 커넥션 풀 대기 timeout  | 풀에서 빈 커넥션이 나기까지             | HikariCP `connection-timeout` ([기본 30초](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/README.md))                         |
| DB 락 대기 timeout      | 다른 트랜잭션이 잡은 행 락이 풀리기까지 | MySQL `innodb_lock_wait_timeout` ([기본 50초](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_lock_wait_timeout)) |
| 트랜잭션 · 쿼리 timeout | 쿼리 · 트랜잭션 전체                    | `@Transactional(timeout = 5)`, JDBC `setQueryTimeout`                                                                                          |

**직접 해 보기** — curl로 단계별 시간을 잰다. 이번에도 3절의 8099번 서버에 보낸다.

```bash
curl -s -o /dev/null http://127.0.0.1:8099/index.html \
  -w 'dns=%{time_namelookup} connect=%{time_connect} '\
'first-byte=%{time_starttransfer} total=%{time_total}\n'
```

```text
dns=0.000178 connect=0.000420 first-byte=0.001087 total=0.001188
```

네 숫자는 초 단위이고, 요청을 시작한 때부터 그 단계가 끝날 때까지 쌓인 시간이다([curl `-w`](https://curl.se/docs/manpage.html#-w)). 실험이 끝났으면 3절의 서버는 Ctrl+C로 끈다.
같은 기계라 연결 0.4ms, 첫 바이트 1.1ms다. 다른 대륙의 서버라면 `connect`만 150ms 안팎이다(미국 ↔ 유럽 왕복 150ms — [Norvig의 시간표](https://norvig.com/21-days.html#answers)).
"API가 느리다"고 할 때 이렇게 나눠 보면 연결이 느린지(네트워크) 첫 바이트가 느린지(상대 서버의 처리) 구분된다.

기본값을 믿지 말 것: 많은 HTTP 클라이언트는 기본으로 **끝없이** 기다린다. JDK `HttpClient`는 요청 타임아웃을 따로 걸지 않으면 없고([`HttpRequest.Builder.timeout`](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html#timeout(java.time.Duration))), `URLConnection`의 read timeout 기본 0은 무한대라는 뜻이다([`URLConnection.getReadTimeout`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/URLConnection.html#getReadTimeout())). 외부 호출에는 항상 타임아웃을 건다. 그리고 외부 호출을 **DB 트랜잭션 안에서 하지 않는다**(커넥션을 쥔 채 기다리게 된다) → [트랜잭션 노트](../transactions/concept.md).

더 깊이: [외부 호출과 장애 전파 노트](../resilience/concept.md) — 클라이언트별 기본 타임아웃 실측, "read timeout"이 실제로 재는 것, 재시도 · 서킷 브레이커 · 벌크헤드까지 실험으로 확인한다.

---

## 9. 정리

| 개념               | 한 줄                                                         |
| ------------------ | ------------------------------------------------------------- |
| IP · 포트          | 컴퓨터 주소 · 그 안의 프로그램 번호                           |
| 소켓               | 연결의 손잡이. OS에겐 fd 하나. 리슨 소켓 하나 + 연결마다 하나 |
| TCP                | 순서대로 빠짐없이. 연결 맺기에 왕복 한 번 → 연결을 재사용한다 |
| TIME_WAIT          | 먼저 끊은 쪽이 잠깐 남는 상태. 연결을 남발하면 쌓인다         |
| 백로그             | handshake는 끝났지만 아직 accept 안 된 연결의 커널 대기열     |
| refused vs timeout | 즉시 거부 = 아무도 안 듣는다. 한참 뒤 타임아웃 = 대답이 없다  |
| HTTP               | 요청 줄 + 헤더 + 빈 줄 + 본문. 텍스트다                       |
| 멱등               | 여러 번 해도 같음. POST는 아니다 → 재시도 시 중복 주의        |
| 502 · 504          | 프록시 뒤 서버에 못 닿음 · 이상한 응답 / 늦은 응답            |
| 타임아웃           | 없으면 스레드 · 커넥션 · 락이 영원히 묶인다. 외부 호출엔 항상 |

### 할 수 있다

- [ ] `python3 -m http.server`를 띄우고 `lsof -nP -iTCP:<포트> -sTCP:LISTEN`으로 그 포트를 누가 쓰는지 찾을 수 있다
- [ ] `curl`을 한 번 보낸 뒤 `netstat`에서 `TIME_WAIT`를 찾고, 어느 쪽이 먼저 끊었는지 말할 수 있다
- [ ] 아무도 없는 포트에 `curl`을 보내 `Connection refused`를 보고, 연결 타임아웃과 원인이 어떻게 다른지 말할 수 있다
- [ ] `curl -v` 출력에서 요청 줄 · 헤더 · 빈 줄 · 본문과 응답의 상태 줄을 짚을 수 있다
- [ ] `curl -w`로 connect와 first-byte 시간을 나눠 재고, 연결이 느린지 상대 서버의 처리가 느린지 가를 수 있다

### 지금은 건너뛰어도 되는 것

| 주제                                              | 이런 일이 생기면 펼친다                                                 | 어디서                                                                                                                                                               |
| ------------------------------------------------- | ----------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `TIME_WAIT`가 쌓여 포트가 바닥나는 일 (4-3)       | 요청마다 연결을 새로 맺는 코드에서 연결 오류가 쌓일 때                  | [TCP 노트 3절](../tcp/concept.md#3-요청마다-새-연결을-열면)                                                                                                          |
| 백로그가 찼을 때 커널이 하는 일 (5절)             | 부하가 몰릴 때 `Connection refused`가 아니라 연결 타임아웃이 날 때      | [스레드 모델 5절](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일), [TCP 노트 4-1절](../tcp/concept.md#4-1-대기열이-차면-connect는-어떻게-되나) |
| 멱등 키 (6-2)                                     | `POST`를 재시도하는 코드를 짜거나, 같은 주문 · 결제가 두 번 들어갔을 때 | [두 번 쓰기 6절](../dual-write/concept.md#6-api-멱등-키--같은-결제-요청이-두-번-오면)                                                                                |
| 리버스 프록시가 느린 클라이언트를 막는 원리 (7절) | nginx 설정을 만지거나, 느린 클라이언트 때문에 Tomcat 스레드가 묶일 때   | [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유)                                                                                       |
| 재시도 · 서킷 브레이커 · 벌크헤드 (8절 끝)        | 외부 API 하나가 느려졌는데 내 서버까지 응답을 못 할 때                  | [외부 호출 · 장애 전파 노트](../resilience/concept.md)                                                                                                               |

다음: [05. 데이터베이스](05-database.md).

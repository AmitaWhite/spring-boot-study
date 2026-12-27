# HTTP/2 · HTTP/3 — 연결 하나에 요청 여럿

> **심화 노트** — [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유)에서 갈라졌다. [리버스 프록시 앞에서](../reverse-proxy/concept.md)와 [외부 호출 6절](../resilience/concept.md#6-커넥션-풀--상한과-대기열)이 미룬 HTTP/2를 받는다. 1년 차 추천 경로에는 없다. 아래 질문 중 하나를 들었을 때 연다.

"HTTP/2로 바꾸면 빨라지나요?"
"브라우저에서 이미지 요청이 줄을 서요."
"gRPC가 nginx 뒤에서 안 돼요."
"자바 `HttpClient`가 `HTTP_2`로 설정돼 있는데, 실제로 HTTP/2로 붙고 있나요?"

모두 **연결 하나에 요청을 몇 개 싣느냐**에서 나온다. HTTP/1.1은 연결 하나에 한 번에 요청 하나다. HTTP/2는 연결 하나에 요청 여럿을 동시에 싣는다(다중화). HTTP/3는 그 연결을 TCP 대신 UDP 위의 QUIC으로 바꾼다. 이 노트는 nginx 컨테이너를 서버로 두고, 자바 `HttpClient` · curl · nghttp로 붙어 본다. 지연과 손실은 `tc netem`(리눅스가 패킷을 늦추거나 버리게 하는 기능)으로 만든다.

실무와의 거리: 무엇으로 붙었는지 확인하는 법(3 · 9절)은 바로 쓴다. 자바 `HttpClient`의 함정(1 · 8-3절)은 외부 API를 부르는 코드에서 만난다. 5 · 6절은 "HTTP/2 · 3로 바꾸면 빨라진다"는 말을 들었을 때의 근거다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 파일은 [lab/](lab/)(서버 설정 · 자바 클라이언트 `Fetch.java` · 실행 스크립트 `run.sh`). 용어는 [용어집 HTTP/2 · HTTP/3](../basics/glossary.md#http2--http3)에 있다.

> **먼저 읽으면 좋은 것**
>
> - [외부 호출 5절 연결은 비싸다](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) **(가장 중요)** — keep-alive, 연결을 새로 맺는 비용(TCP · TLS 왕복)
> - [기초 04의 4절 TCP](../basics/04-network.md#4-tcp--연결을-맺고-끊는-법) · [6절 HTTP](../basics/04-network.md#6-http--요청과-응답의-모양) — TCP가 순서를 지켜 준다는 것, HTTP 요청의 모양
> - [리버스 프록시 7절](../reverse-proxy/concept.md#7-프록시--앱-연결--기본값이-바뀌었다) — nginx → 앱 연결과 keepalive. 7절에서 그 연결의 버전을 본다

환경: 맥(OrbStack) 위의 컨테이너들 · nginx 1.31.10 · Caddy v2.11.4 · 자바 Temurin 21.0.13.1 · Spring Boot 3.5.15. 도구 버전 전체는 [runbook 준비](runbook.md#준비)에 있다. 2026-12-27에 쟀다. 시간이 흔들리는 실험은 **3회** 돌려 범위로 적었다. 다 쓴 뒤 모든 시나리오를 한 번 더 돌려 모양이 같은지 확인했다([runbook 검증 재실행](runbook.md#검증-재실행)). 범위는 그 재실행 값까지 넣었다. 지연 · 손실은 nginx 컨테이너 자기 `eth0`의 나가는 쪽(응답 방향)에만 걸었다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [실험 무대](#2-실험-무대)
3. [어느 버전으로 붙었나 — ALPN과 h2c](#3-어느-버전으로-붙었나--alpn과-h2c)
4. [다중화와 연결 수 — 느린 응답 하나가 막는 것](#4-다중화와-연결-수--느린-응답-하나가-막는-것)
5. [손실이 있으면 — 버전 탓인가, 연결 수 탓인가](#5-손실이-있으면--버전-탓인가-연결-수-탓인가)
6. [HTTP/3 — UDP 위의 QUIC](#6-http3--udp-위의-quic)
7. [프록시 뒤에서 — 위로는 무엇으로 가나](#7-프록시-뒤에서--위로는-무엇으로-가나)
8. [HTTP/2에서 바뀌는 것 · 함정](#8-http2에서-바뀌는-것--함정)
9. [운영에서 확인할 것](#9-운영에서-확인할-것)
10. [할 수 있다 · PR · 운영 리뷰에서 물어볼 것](#10-할-수-있다--pr--운영-리뷰에서-물어볼-것)
11. [점검 표 · 핵심 정리 · 지금은 건너뛰어도 되는 것](#11-점검-표--핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

2KB짜리 파일 100개(작은 이미지 조각이라고 치자)를 받는다. 클라이언트는 자바 21 `HttpClient`이고, 100개를 `sendAsync`로 한꺼번에 보낸다. 세 가지로 받는다.

- **A** HTTP/1.1, 연결 6개까지만(브라우저처럼 세마포어로 6개씩). 이 동시 수 상한은 `Fetch.java`의 `many` 모드가 받는 인자다(`0`이면 상한 없음). 8-3과 할 수 있다 4번에서 다시 쓴다
- **B** HTTP/2(`HttpClient.Version.HTTP_2`), 상한 없이 그냥
- **C** B와 같은데, 먼저 요청 하나를 보내 연결을 맺어 둔 뒤 100개

답을 적는다.

1. A · B · C에서 nginx가 본 TCP 연결은 각각 몇 개일까? B는 1개 · 6개 · 100개 중에서 고른다.
2. 지연이 0일 때 A · B · C 중 무엇이 가장 빠를까? 무엇이 가장 느릴까?
3. 응답에 100ms 지연을 걸면 C는 얼마나 걸릴까? 100ms 남짓(왕복 한 번) · 300 ~ 600ms · 2초 넘게 중에서.

```bash
bash docs/notes/http2/lab/run.sh setup   # 이미지 · 인증서 · 컨테이너 (한 번)
bash docs/notes/http2/lab/run.sh first
```

<details>
<summary>결과 (3회)</summary>

| 방식                        | 연결 수 | 지연 0          | 지연 100ms       |
| --------------------------- | ------- | --------------- | ---------------- |
| A HTTP/1.1, 연결 6개        | 6       | 418 ~ 567ms     | 2,342 ~ 2,473ms  |
| B HTTP/2, 그냥              | **100** | 728 ~ 854ms     | 981 ~ 1,034ms    |
| C HTTP/2, 연결을 맺어 두고  | **1**   | **105 ~ 217ms** | **523 ~ 617ms**  |

- **B가 연결 100개를 맺었다.** 응답은 전부 `HTTP_2`였다. 연결이 아직 없을 때 100개가 동시에 출발하자 `HttpClient`가 요청마다 새 연결을 열었다. TLS 핸드셰이크 100번 때문에 지연 0에서는 A보다 느렸다. 지연 100ms에서는 핸드셰이크 100개가 **동시에** 돌아 왕복 몇 번 값만 냈고, 왕복을 열일곱 번쯤 한 A(아래 줄)를 이겼다. JDK 21.0.10 소스 `Http2ClientImpl.getConnectionFor`(100 ~ 160행)도 풀에 연결이 없으면 요청마다 새 연결을 만들고, 맺는 중인 연결을 기다리지 않는다(컨테이너의 21.0.13.1에는 소스가 없다).
- C는 연결 1개에 100개를 실어 지연 0에서 가장 빨랐다.
- 지연 100ms에서 A는 2.3초 넘게 걸렸다. 연결 6개로 100개를 나르면 왕복이 열일곱 번쯤이다(100 ÷ 6).
- C도 100ms가 아니라 **0.5 ~ 0.6초 남짓**이었다. 요청은 한 번에 다 나갔지만, 응답 200KB를 새 TCP 연결이 한 번에 못 보낸다. TCP는 처음에 조금 보내고 왕복마다 보내는 양을 늘린다(느린 시작, slow start). 다중화는 **왕복 수를 줄이지, TCP의 규칙을 없애지 않는다.**

실무 규칙: `HttpClient`로 같은 서버에 한꺼번에 여러 요청을 보낼 때는, 클라이언트를 하나 만들어 계속 쓰고(요청마다 새로 만들지 않는다), **동시 수에 상한을 둔다**(세마포어, 8-3). "첫 요청 뒤에 몰아 보내기"는 보조다. 맺어 둔 연결은 유휴 타임아웃 · 배포 때의 GOAWAY(8-2) · nginx `keepalive_requests`(기본 1000번)로 닫히고, 그 뒤 몰아 보내면 다시 여러 개가 열린다. curl은 같은 상황(`--parallel`)에서 연결 1개로 100개를 보냈다([runbook 확인 실험](runbook.md#확인-실험)).

</details>

---

## 2. 실험 무대

```text
 클라이언트 컨테이너     h2-lab-nginx (1.31.10)              h2-lab-backend
 ------------------     -----------------------------       --------------
 java Fetch.java --+    18440 TLS: h2, http/1.1 (ALPN)
 curl, nghttp -----+--> 18440 UDP: HTTP/3          ---->   python HTTP/1.1
 aioquic (h3) -----+    18441 평문, http2 on (h2c)         /slow /fast
                        18442 평문, http2 없음             /cut /echo
                        h2-lab-caddy (v2.11.4) 18444: h1 h2 h3
```

- 파일은 `/img/0.bin` ~ `/img/99.bin`(2KB) · `/obj/0.bin` ~ `/obj/99.bin`(32KB)이다.
- nginx 로그에 연결 번호(`c=`) · 그 연결의 몇 번째 요청(`r=`) · 프로토콜(`$server_protocol`) · ALPN 결과(`$http2`)를 남겼다. "nginx가 본 연결 수"는 서로 다른 `c=` 값의 수다.
- 자바 클라이언트는 `/certs/cert.pem`(실험용 자체 서명)을 신뢰 목록에 넣어서 쓴다. 인증서 검증은 끄지 않았다.
- `nghttp`는 HTTP/2 프레임을 찍어 주는 클라이언트, `h2load`는 nghttp2의 부하 도구, aioquic은 파이썬 HTTP/3 라이브러리다.
- 포트 18440 ~ 18442 · 18444는 맥의 `127.0.0.1`에도 열려 있어(`docker port`로 확인) 맥 curl로도 붙는다.
- 시나리오 목록은 `bash docs/notes/http2/lab/run.sh`(인자 없이)가 보여 준다. 끝나면 `run.sh down`.

---

## 3. 어느 버전으로 붙었나 — ALPN과 h2c

TLS 위의 HTTP/2는 **ALPN**(Application-Layer Protocol Negotiation, 응용 계층 프로토콜 협상, [RFC 7301](https://www.rfc-editor.org/rfc/rfc7301.html))으로 정한다. TLS 핸드셰이크 안에서 클라이언트가 "`h2`, `http/1.1` 할 줄 안다"고 내밀고, 서버가 하나를 고른다. 연결이 맺어진 뒤에 바꾸는 게 아니다.

TLS 없는 HTTP/2를 **h2c**(cleartext)라 한다. 시작하는 법이 둘이다.

- **사전 지식(prior knowledge)** — 처음부터 HTTP/2 연결 머리말(`PRI * HTTP/2.0`)을 보낸다. 서버가 h2c를 안다고 이미 알 때만 된다.
- **Upgrade** — HTTP/1.1 요청에 `Upgrade: h2c`를 붙여 보내고, 서버가 `101 Switching Protocols`(프로토콜을 바꾸겠다는 응답)로 받으면 바꾼다. [RFC 9113](https://www.rfc-editor.org/rfc/rfc9113.html) 3.1절은 이 방식을 "널리 쓰이지 않았다"며 폐기(deprecated)했다.

답을 적는다.

1. `curl --http2`로 TLS 서버(18440)에 붙으면 ALPN으로 무엇을 내밀까? 서버는 무엇을 고를까?
2. 자바 `HttpClient`를 `HTTP_2`로 두고 **평문** `http://` 주소의 nginx(`http2 on`)를 부르면, 응답의 `version()`은 무엇일까?
3. 같은 클라이언트로 `server.http2.enabled=true`인 Spring Boot(TLS 없음)를 부르면?

```bash
bash docs/notes/http2/lab/run.sh version
```

<details>
<summary>결과 (3회 같았다)</summary>

TLS(18440):

```text
-- curl --http2
* ALPN: curl offers h2,http/1.1
* ALPN: server accepted h2
< HTTP/2 200
-- openssl s_client -alpn h2       → ALPN protocol: h2
-- openssl s_client -alpn http/1.1 → ALPN protocol: http/1.1
-- openssl s_client (ALPN 없이)    → No ALPN negotiated
-- Java h1: version=HTTP_1_1   Java h2: version=HTTP_2
nginx 로그:
c=55 r=1 HTTP/1.1 h2="" ... "GET / HTTP/1.1" 200
c=56 r=1 HTTP/2.0 h2="h2" ... "GET / HTTP/2.0" 200
```

평문:

| 클라이언트                      | 18441 (`http2 on`)   | 18442 (http2 없음)        |
| ------------------------------- | -------------------- | ------------------------- |
| `curl --http1.1`                | 1.1                  | 1.1                       |
| `curl --http2` (Upgrade 시도)   | **1.1**              | 1.1                       |
| `curl --http2-prior-knowledge`  | **2** (`h2="h2c"`)   | 실패, 로그 `"PRI * HTTP/2.0" 400` |
| Java `HTTP_2`                   | **`HTTP_1_1`**       | `HTTP_1_1`                |

`run.sh version`이 찍는 자바 줄과, 자바가 평문에서 보낸 요청을 `nc`(받은 바이트를 그대로 찍는 작은 도구, 포트 18449)로 받아 본 것:

```text
-- 18441 Java h2(평문): version=HTTP_1_1 status=200 body=hello
-- 18442 Java h2(평문): version=HTTP_1_1 status=200 body=hello
== Java h2 가 평문에서 보내는 요청 (nc 로 받아 본다)
GET / HTTP/1.1
Connection: Upgrade, HTTP2-Settings
HTTP2-Settings: AAEAAEAAAAIAAAAAAAMAAAAAAAQBAAAAAAUAAEAAAAYABgAA
Upgrade: h2c
```

- **nginx는 h2c를 사전 지식으로만 받는다.** `Upgrade: h2c`는 못 본 척하고 HTTP/1.1로 답했다.
- 자바 `HttpClient`는 평문에서 Upgrade만 한다(위 `nc` 출력). JDK 21.0.10 소스 `Http2ClientImpl.getConnectionFor` 130 ~ 134행도 평문이면 "Attempt upgrade" 주석과 함께 돌아가고, 사전 지식 경로는 없다. nginx가 Upgrade를 안 받으니 예외도 경고도 없이 HTTP/1.1로 계속했다. JDK 문서도 업그레이드가 실패하면 HTTP/1.1로 처리한다고 적는다([`HttpClient.Builder.version`](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpClient.Builder.html#version(java.net.http.HttpClient.Version))).
- Spring Boot(Tomcat)는 Upgrade를 받아서 자바도 `HTTP_2`였다(7절 끝).

</details>

**`HTTP_2`로 설정했다는 것은 "할 수 있으면 HTTP/2"라는 뜻이다.** 실제로 무엇으로 붙었는지는 응답의 `version()`, 서버 로그, curl `-v`로 확인한다(9절).

---

## 4. 다중화와 연결 수 — 느린 응답 하나가 막는 것

HTTP/1.1은 연결 하나에서 요청을 보내고 응답을 다 받아야 다음 요청을 보낸다. 앞 응답이 늦으면 뒤 요청이 그 연결에서 기다린다. 이것을 **HOL 블로킹**(head-of-line blocking, 줄 맨 앞이 막혀 뒤가 다 서는 것)이라 한다. 응답을 기다리지 않고 요청을 이어 보내는 파이프라이닝(pipelining)이 HTTP/1.1에 있지만, 응답은 여전히 순서대로 와야 해서 같은 문제가 남는다. 브라우저는 기본으로 켜지 않는다([MDN](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Connection_management_in_HTTP_1.x)).

그래서 클라이언트는 연결을 여러 개 연다. 브라우저는 도메인 하나에 보통 6개까지다(같은 MDN 문서). HTTP/2는 요청마다 **스트림**(stream, 연결 안의 요청 하나에 붙는 번호)을 주고, 응답 조각(프레임)을 섞어 보낸다. 늦은 응답이 있어도 다른 스트림의 프레임은 지나간다.

2초 걸리는 `/slow` 6개를 보낸다. 0.2초 기다렸다가 `/fast` 하나를 보낸다(`/fast`는 서버가 기다리지 않고 바로 답하는 경로다). `/fast`가 받을 때까지 걸린 시간(줄 선 시간 포함)을 잰다. 답을 적는다.

1. HTTP/1.1, 연결 6개 상한(브라우저처럼)이면 `/fast`는 몇 ms일까?
2. HTTP/2, 연결 하나면?
3. 자바 `HttpClient`(HTTP/1.1)를 상한 없이 쓰면? 연결은 몇 개가 될까?

```bash
bash docs/notes/http2/lab/run.sh hol
```

<details>
<summary>결과 (3회)</summary>

| 방식                               | `/fast` 걸린 시간   | nginx가 본 연결 수 |
| ---------------------------------- | ------------------- | ------------------ |
| HTTP/1.1, 연결 6개 상한            | **2,140 ~ 2,167ms** | 6                  |
| HTTP/2, 연결 하나                  | **4 ~ 8ms**         | 1                  |
| HTTP/1.1, 자바에 상한 없이         | 107 ~ 149ms         | 7                  |

- 연결 6개가 모두 `/slow`에 묶여 `/fast`는 하나가 빌 때까지 2초를 기다렸다. 이것이 **HTTP 단 HOL 블로킹**이다.
- HTTP/2에서는 일곱 번째 스트림으로 바로 나갔다.
- 자바 `HttpClient`(HTTP/1.1)는 상한이 없어서 7번째 연결을 새로 열었다. 줄은 안 섰지만 TLS 핸드셰이크 값을 냈다(107 ~ 149ms). 1절의 HTTP/1.1 100개를 상한 없이 보내면 연결도 **100개**였다([runbook 확인 실험](runbook.md#확인-실험)).

</details>

정리하면, HTTP/1.1의 HOL은 **연결 수 상한이 있는 클라이언트**(브라우저 · 커넥션 풀)에서 보이고, 상한이 없으면 대신 연결 수가 는다([외부 호출 6절](../resilience/concept.md#6-커넥션-풀--상한과-대기열)의 "연결 200개"). HTTP/2는 그것을 연결 하나로 줄인다.

---

## 5. 손실이 있으면 — 버전 탓인가, 연결 수 탓인가

TCP는 바이트 순서를 지킨다. 패킷 하나가 사라지면, 그 뒤에 도착한 바이트는 사라진 패킷이 다시 올 때까지 앱에 넘어가지 않는다. HTTP/2 스트림 100개가 TCP 연결 하나에 섞여 있으면, 패킷 하나를 잃을 때 **그 패킷과 상관없는 스트림까지** 기다린다. 이것이 **TCP 단 HOL 블로킹**이다. RFC 9113 1절도 "TCP 단 HOL 블로킹은 이 프로토콜이 다루지 않는다"고 적는다.

TCP는 손실을 보면 그 연결이 한 번에 보내는 양(**혼잡 창**, congestion window)도 줄인다. 연결이 여럿이면 창도 여럿이다.

32KB 파일 100개를 받는다. 응답 방향에 지연 20ms와 손실 0 · 1 · 5%를 건다. 먼저 HTTP/1.1 연결 6개와 HTTP/2 연결 1개(맺어 둔 뒤)를 비교한다. 답을 적는다.

1. 손실 0%에서 어느 쪽이 빠를까?
2. 손실 5%에서는? 차이가 몇 배쯤일까?
3. 이번에는 버전과 연결 수를 엇갈리게 한다. HTTP/1.1을 연결 1개로(상한 1), HTTP/2를 연결 100개로(맺어 두지 않고 몰아 보내기, 1절의 B) 받으면, 손실 5%에서 각각 위의 어느 쪽과 비슷할까?

```bash
bash docs/notes/http2/lab/run.sh loss
```

<details>
<summary>결과 (3회, 전체 시간)</summary>

| 손실 | HTTP/1.1 연결 6개 | HTTP/2 연결 1개   | HTTP/1.1 연결 1개   | HTTP/2 연결 100개 |
| ---- | ----------------- | ----------------- | ------------------- | ----------------- |
| 0%   | 907 ~ 1,015ms     | **251 ~ 339ms**   | 2,766 ~ 2,779ms     | 820 ~ 876ms       |
| 1%   | 1,006 ~ 1,180ms   | 261 ~ 3,364ms     | 4,549 ~ 5,282ms     | 812 ~ 1,173ms     |
| 5%   | **1,474 ~ 1,902ms** | **6,976 ~ 9,970ms** | **11,329 ~ 11,724ms** | **1,443 ~ 2,385ms** |

★ 손실 5%에서 **느린 둘은 연결 1개, 빠른 둘은 연결 여럿이었다.** HTTP/2 연결 1개는 HTTP/1.1 연결 6개보다 3.7 ~ 6.6배(회차끼리) 느렸다. 그런데 HTTP/1.1도 연결 1개로 줄이면 더 느렸고, HTTP/2도 연결 100개로 늘리면 HTTP/1.1 연결 6개와 같은 급이었다. 차이를 만든 것은 HTTP 버전이 아니라 **TCP 연결 수**다. **연결 하나에 몰면 손실에서 처리량이 준다 — HTTP/1.1도 연결 하나면 같다.**

- 연결 6개면 혼잡 창이 6개라, 하나가 줄어도 나머지가 계속 나른다. 연결 1개면 하나뿐인 창이 줄어 100개 전부가 느려진다. 어림(Mathis 식, 크기만 본다)으로 흐름 하나가 손실 5% · RTT 20ms에서 초당 400KB쯤을 나른다. 3.2MB면 8초쯤, 6개면 1.4초쯤으로 실측과 크기가 맞는다.
- TCP 단 HOL은 **스트림마다의 지연**을 설명한다. 100개를 다 받아야 끝나는 전체 시간은 주로 처리량(혼잡 창)이 정했다.
- HTTP/1.1 연결 1개는 손실 0%에서도 2.8초였다. 요청을 하나씩 주고받아 왕복 100번이 든다(4절의 HTTP 단 HOL).
- 1%에서 HTTP/2 연결 1개는 0.26초인 회차와 3.4초인 회차가 있었다. 어느 패킷을 잃느냐에 따라 전체가 함께 멈춘다.
- 연결 1개인 두 쪽은 맺어 둔 뒤부터 쟀다(나머지는 TLS 핸드셰이크 6번 · 100번 포함). 비교는 전체 시간(total)으로만 한다. 함께 찍히는 p50 · p99(요청 하나하나의 시간을 줄 세웠을 때 50% · 99% 자리 값)는 상한을 둔 쪽이 자리(세마포어)를 얻은 뒤부터 재서 잣대가 다르다. 0%에서 HTTP/1.1 연결 6개의 p50(29ms쯤)이 "빨라" 보이는 까닭이다.
- 6절의 같은 조건 HTTP/2와 범위가 다른 것은 따로 돌린 시나리오이고, 연결 1개는 회차마다 크게 흔들리기 때문이다(3.7초인 회차도 있었다, [runbook](runbook.md#검증-재실행)).

</details>

이 결과는 **이 실험 조건**(균일 랜덤 손실 5% · RTT 20ms · 응답 방향만)의 이야기다. 잃은 패킷은 재전송 타이머(TLP · RTO, 바닥 200ms — RTT의 10배)를 기다려 하나의 값이 크게 나온다. 그러니 "HTTP/2를 끄자"로 읽지 않는다. 브라우저 쪽 구간은 보통 CDN · 로드밸런서가 정하고, 바꿀지는 실사용자 쪽에서 잰 값으로 정한다. **"HTTP/2로 바꾸면 빨라진다"는 손실이 적은 망에서, 지연이 큰 곳의 작은 요청이 많을 때 가장 잘 맞는다.** 연결 하나의 TCP 단 HOL을 없애려고 나온 것이 HTTP/3다.

---

## 6. HTTP/3 — UDP 위의 QUIC

HTTP/3([RFC 9114](https://www.rfc-editor.org/rfc/rfc9114.html))는 TCP 대신 **QUIC**([RFC 9000](https://www.rfc-editor.org/rfc/rfc9000.html), UDP 위에서 연결 · 재전송 · 암호화를 직접 하는 전송 프로토콜) 위에서 돈다. QUIC은 순서를 **스트림마다** 지킨다. 한 스트림의 패킷을 잃어도 다른 스트림은 기다리지 않는다(RFC 9114 1.2 · 2절). TLS 1.3도 QUIC 안에 들어 있다.

클라이언트는 보통 TCP(HTTP/2 · 1.1)로 먼저 붙고, 응답의 **`Alt-Svc`** 헤더([RFC 7838](https://www.rfc-editor.org/rfc/rfc7838.html), "같은 내용을 이 프로토콜 · 포트로도 준다")를 본 뒤 다음 요청부터 QUIC으로 옮긴다. `ma`(max-age)는 그 정보를 기억할 초다(없으면 24시간). UDP가 막혀 QUIC이 안 되면 "TCP 버전으로 시도해야 한다(SHOULD)"고 RFC 9114 3.1절이 적는다.

답을 적는다.

1. nginx(`listen 18440 quic` + `add_header Alt-Svc`)와 Caddy(설정 없이)는 각각 `Alt-Svc`를 보낼까?
2. 서버 쪽에서 UDP를 버리면 HTTP/3 클라이언트는 몇 초 만에 포기할까? 그동안 HTTP/2는?
3. 5절과 같은 손실 5%에서 HTTP/3는 HTTP/2보다 빠를까?

```bash
bash docs/notes/http2/lab/run.sh h3
```

<details>
<summary>결과 (3회)</summary>

```text
nginx  HTTP/2 200 · alt-svc: h3=":18440"; ma=60
Caddy  HTTP/2 200 · alt-svc: h3=":18444"; ma=2592000
aioquic → nginx: alpn=h3 · :status: 200
nginx 로그: c=716 r=1 HTTP/3.0 h2="" h3="h3" "GET / HTTP/3.0" 200
UDP 를 버리면: h3 실패 61초 · h2 "2 200 0.009707s"
```

- Caddy는 아무것도 적지 않아도 HTTP/3를 켜고 `Alt-Svc`(`ma=2592000`, 30일)를 보냈다. 기본 `protocols`가 `h1 h2 h3`다([Caddy 전역 옵션](https://caddyserver.com/docs/caddyfile/options)). nginx는 `quic` 리슨과 헤더를 직접 적어야 하고, 문서는 HTTP/3 모듈을 아직 **실험적**이라고 적는다([ngx_http_v3_module](https://nginx.org/en/docs/http/ngx_http_v3_module.html)).
- 클라이언트는 `ma` 동안 "HTTP/3도 된다"고 기억할 수 있어, HTTP/3를 꺼도 기억한 손님에게는 남는다. 처음엔 `ma`를 짧게 시작한다.
- UDP를 버리자 aioquic(파이썬으로 짠 QUIC · HTTP/3 라이브러리)은 혼자서 TCP로 넘어가지 않았다. 자기 유휴 시간(60초)을 다 쓰고 61초 만에 실패했다. 그 뒤 UDP를 막은 그대로 HTTP/2(TCP)로 부르니 10ms 안에 받았다. **TCP로 넘어가기는 클라이언트(브라우저)의 일**이다. 그래서 서버는 TCP를 끄지 않고 HTTP/3를 "덤"으로 알린다.

손실 조건(지연 20ms, 32KB × 100, 연결 하나, 연결을 맺은 뒤부터 잼):

| 손실 | HTTP/2 (자바)       | HTTP/3 (aioquic)      |
| ---- | ------------------- | --------------------- |
| 0%   | 265 ~ 280ms         | 493 ~ 529ms           |
| 1%   | 2,751 ~ 3,551ms     | 1,501 ~ 4,084ms       |
| 5%   | 8,463 ~ 10,396ms    | **10,805 ~ 11,136ms** |

★ **이 실험에서는 HTTP/3가 빠르지 않았다.** 손실 5%에서도 3회 모두 HTTP/2보다 느렸다. 검증 재실행 3회 중 1회만 HTTP/3가 빨랐다(9.5초 대 10.2초). 끝나는 모양도 달랐다. 5%에서 HTTP/3는 p50(5절)이 total과 거의 같아(10.3 ~ 10.8초 대 10.8 ~ 11.1초) 100개가 거의 함께 끝났고, HTTP/2는 p50이 total의 절반쯤이었다(3.8 ~ 5.2초 대 8.5 ~ 10.4초).

- 내려받기에서 혼잡 제어 · 손실 복구는 **보내는 쪽, 곧 서버**가 한다. HTTP/2는 리눅스 커널의 TCP가 보낸다(nginx 컨테이너의 `net.ipv4.tcp_congestion_control`은 `cubic`). HTTP/3는 nginx가 사용자 공간에서 직접 구현한(실험적) QUIC이 보낸다. 차이는 프로토콜보다 **이 두 전송 구현의 차이**일 수 있다. 가르지 못했다(11절).
- 클라이언트(ACK · 흐름 제어 쪽)도 자바 대 aioquic으로 다르다. curl은 HTTP/3 없이 빌드됐고 h2load의 `--h3`도 실패해서, 같은 클라이언트로 비교하지 못했다.

</details>

자바는 JDK 21 `HttpClient`에 HTTP/3가 없다(`Version`은 `HTTP_1_1` · `HTTP_2`). JDK 26에 [JEP 517](https://openjdk.org/jeps/517)로 들어왔고, 직접 `HTTP_3`를 골라야 쓴다(기본은 그대로 HTTP/2). (openjdk.org가 403이라 원문을 못 열고 웹 검색 요약으로 봤다.) 1년 차가 만나는 HTTP/3는 주로 **브라우저 ↔ CDN · 앞단 프록시** 구간이다.

---

## 7. 프록시 뒤에서 — 위로는 무엇으로 가나

손님 ↔ nginx가 HTTP/2여도 nginx → 앱은 따로 정한다. 프록시에서 앱 쪽을 **위(upstream)**라 부른다(nginx 설정의 `upstream` 블록과 같은 말). [리버스 프록시 7절](../reverse-proxy/concept.md#7-프록시--앱-연결--기본값이-바뀌었다)이 그 연결의 keepalive를 쟀다. 여기서는 버전을 본다.

답을 적는다.

1. 손님이 HTTP/2로 붙은 nginx가 `proxy_pass`로 앱에 넘길 때, 앱이 받는 요청 줄의 버전은?
2. gRPC는 HTTP/2 위에서만 돈다. nginx 뒤에 gRPC 서버를 두려면 무엇을 바꿔야 할까?

```bash
bash docs/notes/http2/lab/run.sh proxy
```

<details>
<summary>결과 (3회 같았다)</summary>

| 앞단 설정                                    | 위(upstream)가 받은 버전 |
| -------------------------------------------- | ------------------------ |
| nginx `proxy_pass` (기본)                    | **HTTP/1.1**             |
| nginx `proxy_http_version 2`                 | HTTP/2.0                 |
| nginx `grpc_pass grpc://…`                   | HTTP/2.0                 |
| Caddy `reverse_proxy h2c://…`                | HTTP/2.0                 |
| Caddy `reverse_proxy http://…` (기본)        | HTTP/1.1                 |

첫 줄의 실제 출력(백엔드가 받은 요청 줄의 버전과 헤더를 그대로 돌려준다):

```text
== nginx(h2) → 백엔드: proxy_http_version 기본
backend saw HTTP/1.1
Host: backend
user-agent: curl/8.23.0
accept: */*
```

- 손님 ↔ nginx가 HTTP/2여도 **앱은 HTTP/1.1을 받는다.** 앱 쪽에서 `request.getProtocol()`을 찍으면 `HTTP/1.1`이다. 손님이 무엇으로 붙었는지는 nginx 로그(`$server_protocol`)에서 본다.
- `proxy_http_version 2`는 nginx 1.29.4에 생겼다. 예전 글에서 "nginx는 upstream으로 HTTP/2를 못 한다"고 본 것은 그 전 이야기다. 그리고 1.29.4 ~ 1.30.0에는 이 경로의 보안 권고(CVE-2026-42926)가 있다. 버전 이력과 권고는 9절에 모았다.
- gRPC는 `grpc_pass`를 쓴다. 이 실험의 위는 진짜 gRPC 서버가 아니라 h2c를 받는 nginx다. "끝까지 HTTP/2로 가는가"만 확인했다.
- 백엔드가 받은 헤더 이름은 위 출력의 `user-agent`처럼 **소문자**였다(8절).

</details>

**Spring Boot의 `server.http2.enabled`**: TLS를 켜면 `h2`, 안 켜면 `h2c`가 된다(Spring Boot 3.5 문서 ["Configure HTTP/2"](https://docs.spring.io/spring-boot/3.5/how-to/webserver.html)). 앱이 nginx 뒤에 있으면 이 설정은 **nginx가 위로 HTTP/2를 쓸 때**(`proxy_http_version 2` · `grpc_pass`)에만 의미가 있다. 소스 세트 `src/http2`로 확인했다.

```bash
./gradlew -q --offline http2Lab          # 다른 터미널, 127.0.0.1:18445
bash docs/notes/http2/lab/run.sh boot
```

결과(켰을 때 · 끔, 3회 같았다): 맥 curl `--http2` → `HTTP/1.1 101` 다음 `HTTP/2 200` · 끄면 1.1. `--http2-prior-knowledge` → `tomcat saw HTTP/2.0` · 끄면 `(16) Error in the HTTP2 framing layer`. 자바 `HTTP_2` → `version=HTTP_2` · 끄면 `HTTP_1_1`. **Tomcat은 nginx와 달리 Upgrade를 받았다.**

---

## 8. HTTP/2에서 바뀌는 것 · 함정

### 8-1. 헤더 — 소문자 · 의사 헤더 · 금지된 헤더

HTTP/2는 헤더를 글자가 아니라 이진 프레임으로 보내고, 압축한다(HPACK, 이름만). 요청 줄(`GET / HTTP/1.1`)은 없고 **의사 헤더**(pseudo-header, `:`로 시작하는 특별한 헤더) 넷이 대신한다. 헤더 이름은 **소문자여야** 한다(RFC 9113 8.2절). 연결에 딸린 헤더 `Connection` · `Keep-Alive` · `Proxy-Connection` · `Transfer-Encoding` · `Upgrade`는 쓰면 안 된다(8.2.2절).

```bash
bash docs/notes/http2/lab/run.sh streams
```

```text
send HEADERS frame <length=49, flags=0x05, stream_id=1>
          :method: GET
          :path: /
          :scheme: https
          :authority: h2-lab-nginx:18440
          user-agent: nghttp2/1.70.0
nghttp -H 'connection: close'  → :status: 400
Java .header("Connection", …)  → IllegalArgumentException:
                                  restricted header name: "Connection"
```

- 금지된 헤더를 실어 보내면 nginx가 400으로 거절했다. 자바는 버전과 상관없이 `Connection` 헤더를 못 넣게 막는다.
- HTTP/2로 받은 소문자 헤더는 nginx를 지나 HTTP/1.1 앱에도 **소문자 그대로** 간다(7절). 헤더 이름은 원래 대소문자를 가리지 않는다. 필터 · 로깅 코드에서 `"User-Agent".equals(name)`처럼 대소문자를 가려 비교하면 HTTP/2 손님에게서만 깨진다. `equalsIgnoreCase`나 프레임워크의 헤더 API를 쓴다.

### 8-2. 연결 하나의 운명 — RST_STREAM · GOAWAY · 끊김

[오류 응답 노트 5-2](../error-response/concept.md#5-2-응답-커밋-전과-뒤)는 응답 중간에 연결이 끊길 때를 HTTP/1.1로만 쟀다. 요청 여럿이 한 연결에 실린 HTTP/2에서는 어떻게 되는지 잰다.

답을 적는다.

1. 연결 하나에 요청 4개가 돌고, 그중 하나의 백엔드가 응답 중간에 끊었다. 나머지 셋은?
2. 요청 5개가 도는 동안 `nginx -s reload`를 하면?
3. nginx를 아예 죽이면?

<details>
<summary>결과 (`run.sh cut`, 3회 같았다 — 시간만 조금씩 달랐다)</summary>

| 장면                         | HTTP/1.1                                                              | HTTP/2 (연결 1개)                                              |
| ---------------------------- | --------------------------------------------------------------------- | -------------------------------------------------------------- |
| 백엔드가 응답 중간에 끊음    | `IOException: fixed content-length: 100000, bytes received: 1000`     | **`IOException: Received RST_STREAM: Internal error`**         |
| 나머지 요청                  | 셋 다 200                                                             | 셋 다 200 (같은 연결)                                          |
| 도는 중 `nginx -s reload`    | (재지 않음)                                                           | 5개 다 200. nghttp는 `GOAWAY last_stream_id=1, NO_ERROR`를 받음 |
| 도는 중 nginx를 죽임         | 5개 다 `ConnectException`(← `ClosedChannelException`)                 | 5개 다 `EOFException: EOF reached while reading`               |

- HTTP/2에서는 끊는 단위가 둘이다. 스트림 하나만 닫는 **RST_STREAM**과, 연결을 정리하는 **GOAWAY**("이 번호까지만 처리한다, 새 스트림은 새 연결로", RFC 9113 6.8절)다. nginx는 끊긴 스트림 하나만 RST_STREAM으로 닫았고, 다른 스트림은 멀쩡했다. 로그에서 찾을 문자열도 달라진다(9절).
- reload 때 nginx는 GOAWAY를 보내고 이미 받은 스트림은 끝까지 처리했다. 자바는 예외 없이 5개를 다 받았다.
- 프로세스가 죽으면 그 연결에 실린 요청이 **한꺼번에** 실패했다. HTTP/1.1의 `ConnectException` 까닭(추론)은 [runbook 확인 실험](runbook.md#확인-실험)에.

</details>

### 8-3. 동시 스트림 상한 — 자바 `HttpClient`가 넘치면

서버는 SETTINGS 프레임으로 "연결 하나에 동시에 스트림 몇 개까지"(`SETTINGS_MAX_CONCURRENT_STREAMS`)를 알린다. RFC 9113 6.5.2절은 처음에는 제한이 없고, 100 아래로 두지 말라고 권한다. nginx 기본은 128이다(`http2_max_concurrent_streams`, [ngx_http_v2_module](https://nginx.org/en/docs/http/ngx_http_v2_module.html)).

답을 적는다. 연결 하나를 맺어 둔 자바 `HttpClient`로 1초 걸리는 요청 300개를 한꺼번에 보낸다. 서버 상한은 128이다. 어떻게 될까? 클라이언트가 129번째부터 줄을 세운다 · 연결을 하나 더 연다 · 실패한다 중에서.

<details>
<summary>결과 (`run.sh streams`, 3회 같았다)</summary>

```text
recv SETTINGS ... [SETTINGS_MAX_CONCURRENT_STREAMS(0x03):128]
Java h2, 100개: {HTTP_2/200=100}                       연결 1
Java h2, 300개: {HTTP_2/200=128,
                 예외 too many concurrent streams=172}  연결 1
```

★ **172개가 실패했다.** JDK 21의 `HttpClient`는 줄을 세우지도, 연결을 더 열지도 않고 `IOException: too many concurrent streams`를 던졌다. 100개는 문제없었다. `many`는 실패한 요청의 시간을 재지 않아서, "곧바로" 실패한다는 근거는 소스다. JDK 21.0.10 `Http2Connection.reserveStream` 617 ~ 618행이 스트림 수가 상한 이상이면 이 예외를 던지고, `Http2ClientImpl.getConnectionFor` 124 ~ 126행이 그대로 실패로 돌려준다(컨테이너의 21.0.13.1에는 소스가 없다).

</details>

실무 규칙: `HttpClient`로 HTTP/2 서버에 동시 요청을 보내는 코드는 **동시 수를 직접 묶는다**(세마포어 · 작업 큐).

- 상한은 **클라이언트가 직접 붙는 홉**(CDN · 로드밸런서 · 사이드카 등)이 알린 값이라 경로마다 다르다. 딱 맞추지 말고 넉넉히 작게 둔다.
- 이 예외는 `IOException`이라, 범용 재시도가 곧바로 다시 보내면 더 넘친다. 따로 다루거나 백오프(점점 늦게 다시 보내기)를 건다.
- 서버의 `http2_max_concurrent_streams`를 올려서 풀지 않는다(9절의 Rapid Reset 안내).

### 8-4. 로드밸런싱이 한쪽으로 쏠린다 (추론)

L4 로드밸런서(TCP 연결 단위로 서버를 고르는 장치. L7은 요청 단위로 고른다, [기초 13 3절](../basics/13-scale.md#3-앞에-서는-것--리버스-프록시--로드밸런서--api-게이트웨이))는 **연결**을 나눈다. HTTP/2 클라이언트가 연결 하나로 모든 요청을 보내면, 그 클라이언트의 요청은 전부 서버 한 대로 간다. 서비스끼리 gRPC로 부를 때 "서버를 늘렸는데 한 대만 바쁘다"는 말이 여기서 나온다. [gRPC 블로그](https://grpc.io/blog/grpc-load-balancing/)는 대안으로 한 클라이언트의 스트림을 여러 백엔드로 나누는 L7 프록시, 클라이언트 쪽 분배, 서비스 메시를 든다. 이 노트는 실험하지 않았다(4절에서 이어지는 추론).

---

## 9. 운영에서 확인할 것

**지금 무엇으로 붙었나**

| 어디서                      | 명령 · 필드                                                         | 보이는 것                          |
| --------------------------- | ------------------------------------------------------------------- | ---------------------------------- |
| 내 터미널                   | `curl -sv --http2 -o /dev/null https://…`                           | `ALPN: server accepted h2`         |
| 내 터미널                   | `curl -s -o /dev/null -w '%{http_version}\n' https://…`             | `2` · `1.1`                        |
| 내 터미널                   | `curl -sI https://… \| grep -i alt-svc`                             | HTTP/3를 알리나                    |
| 인증서 · ALPN만             | `openssl s_client -connect 호스트:443 -alpn h2 </dev/null`          | `ALPN protocol: h2`                |
| 자바 코드                   | `response.version()`                                                | `HTTP_2` · `HTTP_1_1`              |
| nginx 로그                  | `$server_protocol` · `$http2` · `$http3` · `$connection_requests`   | `HTTP/2.0` · `h2` · `h2c` · `h3`   |
| 앱(nginx 뒤)                | `request.getProtocol()`                                             | 보통 `HTTP/1.1` (7절)              |
| 브라우저                    | 개발자 도구 Network 탭의 Protocol 열                                | `h2` · `h3`                        |

**켜기 전 확인할 것** (이 순서로)

1. **홉을 그린다.** 손님 ↔ 앞단(CDN · 로드밸런서 · nginx) ↔ 앱의 홉마다 버전을 따로 적는다. 손님 쪽 HTTP/2는 앞단 설정이고, 앱이 받는 버전은 따로 정한다(7절).
2. **버전과 보안 권고.** `nginx -v`로 버전을 보고 [nginx 보안 권고](https://nginx.org/en/security_advisories.html)를 확인한다. 2026-12-27에 본 것 중 이 노트와 닿는 둘:
   - CVE-2026-42926 "HTTP/2 request injection in the ngx_http_proxy_module" — 취약 1.29.4 ~ 1.30.0, 안전 1.31.0+ · 1.30.1+. `proxy_set_body`를 쓸 때 HTTP/2 upstream으로 가는 요청에 끼워 넣기 — `proxy_http_version 2`(7절)가 생긴 버전부터다.
   - CVE-2026-141135 "Use-after-free in HTTP/3 with OCSP" — 취약 1.25.0 ~ 1.31.10, 안전 1.31.11+ · 1.30.9+. **이 실험의 1.31.10이 이 범위에 든다.** 실험은 맥 안에서만 열었지만, 운영이라면 올린다.

   예전 글의 설정을 복사할 때는 버전 차이를 본다(nginx 문서). `http2 on`은 1.25.1부터(그 전은 `listen … http2`). `http2_idle_timeout` · `http2_max_requests`는 1.19.7부터 `keepalive_timeout` · `keepalive_requests`로 바뀌었다. `proxy_http_version`의 기본은 1.29.7부터 1.1(그 전은 1.0), 값 `2`는 1.29.4부터다.
3. **동시 스트림 · 타임아웃.** 자바 클라이언트 쪽이면 클라이언트 재사용과 동시 수 상한(1절 · 8-3). 서버 쪽은 nginx를 만드는 F5의 [HTTP/2 Rapid Reset(CVE-2023-44487) 안내](https://www.f5.com/company/blog/nginx/http-2-rapid-reset-attack-impacting-f5-nginx-products)대로 `http2_max_concurrent_streams`(128) · `keepalive_requests`(1000)를 기본값으로 두고, 손님 하나의 연결 · 요청 수는 `limit_conn` · `limit_req`로 묶는다.
4. **연결 하나가 끊길 때.** 8-2에서 연결이 죽자 실린 요청이 한꺼번에 실패했다. 셋을 본다.
   - 로드밸런서 유휴 타임아웃과 클라이언트 keep-alive 중 누가 먼저 끊나(GOAWAY 없이 끊길 수 있다).
   - POST처럼 두 번 가면 결과가 달라지는 요청을 다시 보낼지는 앱이 정한다.
   - 배포 때 GOAWAY를 받으면 다음 요청이 새 연결로 가는가(8-2의 reload에서는 갔다).
5. **쏠림.** 서비스끼리 HTTP/2 · gRPC로 부르면 연결 단위 로드밸런서 뒤에서 한 서버로 쏠리지 않는가(8-4).
6. **헤더.** 헤더 이름을 대소문자로 가려 비교하는 코드가 없는가(8-1).
7. **손실.** 바꾼 뒤 p99(5절)를 실사용자 쪽에서 다시 잰다. 손실에서는 버전보다 연결 수가 컸다(5절).
8. **HTTP/3.** UDP 포트(보통 443/udp)를 방화벽 · 보안 그룹에서 연다. UDP가 완전히 막히면 TCP로 받는 것은 클라이언트의 일이다(6절). `Alt-Svc`의 `ma`는 짧게 시작한다(6절).

**오류 글자 → 원인** (이 노트에서 실제로 본 문자열)

- `IOException: too many concurrent streams` → 연결의 동시 스트림 상한을 넘겼다 (8-3절)
- `IOException: Received RST_STREAM: Internal error` → 프록시 · 백엔드가 그 응답 하나를 중간에 끊었다 (8-2절)
- `EOFException: EOF reached while reading` → HTTP/2 연결이 통째로 끊겼다 (8-2절)
- `curl: (16) Error in the HTTP2 framing layer` → h2c를 모르는 서버에 사전 지식으로 보냈다 (3 · 7절)
- nginx 로그 `"PRI * HTTP/2.0" 400` → `http2`가 없는 평문 포트에 h2c 사전 지식이 왔다 (3절)
- `restricted header name: "Connection"` · nginx `400` → HTTP/2에서 금지된 연결 헤더를 넣었다 (8-1절)
- `GOAWAY … NO_ERROR` → 정상 정리(reload 등). 오류가 아니다 (8-2절)
- 예외 없이 `version()=HTTP_1_1` → 평문 Upgrade가 안 받아들여져 조용히 1.1로 갔다 (3절)

---

## 10. 할 수 있다 · PR · 운영 리뷰에서 물어볼 것

**할 수 있다** — 노트를 닫고 해 본다.

- [ ] 어떤 HTTPS 주소가 HTTP/2로 붙는지 명령 하나로 확인할 수 있다. 확인: 맥에서 `curl -sk -o /dev/null -w '%{http_version}\n' --http2 https://127.0.0.1:18440/`가 `2`를 찍는다(`-k`는 실험용 인증서라 검증을 끈 것, 실제 주소에는 붙이지 않는다).
- [ ] 자바 `HttpClient`가 평문에서 HTTP/2를 쓰지 않는 이유를 설명하고, 직접 보여 줄 수 있다. 확인: `run.sh version`의 `Java h2(평문)` 줄이 `HTTP_1_1`이고, nc가 받은 요청(3절 결과)에 `Upgrade: h2c`가 있다.
- [ ] 연결 6개 상한에서 느린 응답이 빠른 응답을 막는 장면을 재현하고, HTTP/2에서 사라지는 것을 보일 수 있다. 확인: `run.sh hol`의 `/fast`가 2초대 → 한 자리 ms.
- [ ] 자바 `HttpClient` HTTP/2로 1초 요청 300개를 보내도 실패가 0개가 되게 할 수 있다. 확인: `run.sh`의 `streams`에서 300개 줄의 동시 수 상한 인자(1절 A의 상한, `"$n" 0`의 `0`)를 8-3의 실무 규칙대로 바꿔 돌리면 `예외`가 없다(실패 0). 바꾼 것은 되돌린다.
- [ ] nginx 뒤의 앱이 받는 버전과 손님이 붙은 버전이 다를 수 있음을, 둘을 찍어서 보여 줄 수 있다. 확인: `run.sh proxy`의 `backend saw HTTP/1.1`(7절)과 nginx 로그의 `HTTP/2.0`.

**PR · 운영 리뷰에서 물어볼 것**

- "HTTP/2로 빨라진다"는 근거가 손실 있는 망에서도, 같은 연결 수로 재 본 것인가? p99도 봤나?
- `HttpClient`를 재사용하고 동시 요청 수에 상한을 두었나? `too many concurrent streams`를 곧바로 재시도하지 않는가?
- 헤더 이름을 대소문자로 가려 비교하는 필터 · 인터셉터가 있는가?
- gRPC · HTTP/2 백엔드를 nginx 뒤에 둔다면 `grpc_pass` · `proxy_http_version 2`를 썼는가? 로드밸런서가 연결 단위라 한 서버로 쏠리지 않는가?
- HTTP/3를 켠다면 UDP 포트를 열고, 안 열렸을 때 TCP로 받는지 봤나? `ma`는 짧게 시작했나?
- nginx 버전이 보안 권고의 범위 밖인가(9절)?

---

## 11. 점검 표 · 핵심 정리 · 지금은 건너뛰어도 되는 것

**점검 표** — 1 · 3 · 4 · 5 · 6 · 7 · 8절에서 적은 예측과 맞춰 본다. 틀린 줄에 표시하고, 일주일 뒤 그 줄만 다시 본다.

| 질문                                                  | 내 예측 | 결과                                     |
| ----------------------------------------------------- | ------- | ---------------------------------------- |
| 자바 `HTTP_2`로 100개를 한꺼번에(연결 없음), 연결 수  |         | 100                                      |
| 지연 100ms, 연결 하나에 100개                         |         | 0.5 ~ 0.6초 남짓 (느린 시작)             |
| 자바 `HTTP_2` → 평문 nginx(`http2 on`)                |         | `HTTP_1_1` (Upgrade를 nginx가 무시)      |
| 연결 6개 상한, 느린 6개 뒤의 빠른 요청                |         | 2초대 (HTTP/2는 한 자리 ms)              |
| 손실 5%, HTTP/1.1 연결 6개 vs HTTP/2 연결 1개         |         | HTTP/2가 4 ~ 7배쯤 느림                  |
| 손실 5%, HTTP/1.1 연결 1개 · HTTP/2 연결 100개        |         | 앞은 느림 · 뒤는 빠름 (연결 수가 정함)   |
| Caddy(설정 없이)가 `Alt-Svc`를 보내나                 |         | 보냄 (`ma` 30일)                         |
| UDP를 막으면 aioquic이 포기하기까지                   |         | 61초, 혼자 TCP로 안 넘어감               |
| 손실 5%, HTTP/2 vs HTTP/3(이 실험)                    |         | HTTP/3도 빠르지 않음                     |
| HTTP/2 손님 뒤의 앱이 받는 버전                       |         | HTTP/1.1                                 |
| 연결 하나의 스트림 하나가 끊기면 나머지 셋은          |         | 셋 다 200 (RST_STREAM)                   |
| 요청 5개 도는 중 `nginx -s reload`                    |         | 5개 다 200 (GOAWAY)                      |
| 동시 스트림 128인 서버에 자바로 300개                 |         | 172개 실패                               |

**핵심 정리 (복습용)**

1. HTTP/2는 연결 하나에 요청 여럿을 동시에 싣는다. HTTP 단 HOL(느린 응답 뒤의 줄)과 연결 수를 줄인다.
2. 연결 하나에 몰면 손실에서 처리량이 준다 — HTTP/1.1도 연결 하나면 같다. 손실 5%에서 느린 쪽은 버전과 상관없이 연결 1개였다(혼잡 창이 하나). TCP 단 HOL은 스트림마다의 지연을 설명한다.
3. HTTP/3는 QUIC(UDP)으로 스트림마다 순서를 지킨다. 이 실험에서는 빠르지 않았다(보내는 쪽 구현이 달라 이유는 못 가렸다). UDP가 막히면 TCP로 넘어가기는 클라이언트의 일이다.
4. 무엇으로 붙었는지는 ALPN이 정하고, `curl -v` · `version()` · `$server_protocol`로 확인한다. 평문의 자바 `HttpClient`는 Upgrade를 시도하고 안 되면 조용히 1.1이다.
5. 프록시 뒤의 앱은 보통 HTTP/1.1을 받는다. gRPC는 `grpc_pass`로 끝까지 HTTP/2.
6. 자바 `HttpClient` HTTP/2: 연결이 없을 때 몰아 보내면 연결이 요청 수만큼, 스트림 상한을 넘기면 넘친 만큼 예외. 대책은 동시 수 상한.

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                    | 언제 볼까                                                                 |
| ------------------------------------------------------------ | ------------------------------------------------------------------------- |
| 서버 푸시(server push)                                       | 예전 자료에서 "푸시로 빠르게"를 봤을 때                                   |
| 우선순위 — RFC 7540 트리와 [RFC 9218](https://www.rfc-editor.org/rfc/rfc9218.html)(`priority` 헤더) | 큰 페이지에서 중요한 리소스가 늦게 올 때 |
| HPACK · QPACK 압축 세부                                      | 헤더가 아주 큰 요청(쿠키 · 토큰)의 크기를 줄여야 할 때                      |
| 흐름 제어 창(`INITIAL_WINDOW_SIZE` · `WINDOW_UPDATE`)        | 큰 파일 하나를 HTTP/2로 받는데 대역폭을 못 채울 때                          |
| QUIC 0-RTT · 연결 이동(connection migration)                 | 모바일 앱에서 와이파이 ↔ LTE 전환 때 끊김을 줄여야 할 때(RFC 9000 9절)       |
| WebTransport · WebSocket over HTTP/2                         | 브라우저와 실시간 양방향 통신을 설계할 때                                   |
| gRPC 자체(프로토콜 버퍼 · 스트리밍 · 데드라인)               | 서비스 간 호출을 gRPC로 만들 때 → [gRPC Deadlines](https://grpc.io/docs/guides/deadlines/) |
| JDK 26 `HttpClient`의 HTTP/3([JEP 517](https://openjdk.org/jeps/517)) | JDK 26 이상에서 HTTP/3를 써야 할 때                                       |

**이 노트가 확인하지 못한 것**

- **같은 클라이언트 · 같은 보내는 쪽으로 h2 vs h3**(6절). 자바 + 커널 TCP 대 aioquic + nginx QUIC이었다.
- **브라우저의 Alt-Svc 전환**과, UDP가 막혔을 때 브라우저가 TCP로 넘어가는 시간.
- **다른 JDK 버전의 `HttpClient`.** 1절 · 8-3은 Temurin 21.0.13.1에서만 쟀다.
- **진짜 gRPC 서버.** `grpc_pass`의 위는 h2c를 받는 nginx였다.
- **로드밸런서 쏠림(8-4)**, 그리고 쿠버네티스 Service · 관리형 로드밸런서 · 인그레스의 HTTP/2 · gRPC 분배와 버전 설정(공식 문서를 열어 보지 않았다).
- **다른 손실.** 요청 · ACK 쪽 손실, 몰려서 나는 손실, 실제 모바일 망(5절은 응답 방향의 고른 랜덤 손실).
- **UDP가 일부만 막히거나 큰 UDP 패킷이 버려질 때(MTU)** 클라이언트가 얼마나 늦어지는지(6절은 통째로 막았다).

**더 보기**

- [runbook.md](runbook.md) — 명령 · 회차별 원본 출력
- 인증서 거절 · TLS → [TLS/HTTPS — 인증서가 거절될 때](../tls/concept.md)(이 노트는 실험용 자체 서명 인증서를 클라이언트가 믿게 해서 쓴다)
- 부모 · 이전 노트 → [스레드 모델 6절](../thread-model/concept.md#6-nginx--tomcat-앞에-세우는-이유) · 실무 [리버스 프록시 앞에서](../reverse-proxy/concept.md)
- 연결 비용 → [외부 호출 5 · 6절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) · 심화 [TCP 연결이 느릴 때](../tcp/concept.md)
- RFC: [9113 HTTP/2](https://www.rfc-editor.org/rfc/rfc9113.html) · [9114 HTTP/3](https://www.rfc-editor.org/rfc/rfc9114.html) · [9000 QUIC](https://www.rfc-editor.org/rfc/rfc9000.html) · [7301 ALPN](https://www.rfc-editor.org/rfc/rfc7301.html) · [7838 Alt-Svc](https://www.rfc-editor.org/rfc/rfc7838.html) · [9218 우선순위](https://www.rfc-editor.org/rfc/rfc9218.html)
- 문서: nginx [v2](https://nginx.org/en/docs/http/ngx_http_v2_module.html) · [v3](https://nginx.org/en/docs/http/ngx_http_v3_module.html) · [proxy_http_version](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_http_version) · Caddy [reverse_proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy) · [전역 옵션](https://caddyserver.com/docs/caddyfile/options) · [Spring Boot 3.5 HTTP/2](https://docs.spring.io/spring-boot/3.5/how-to/webserver.html) · [JDK 21 HttpClient.Builder](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpClient.Builder.html) · [MDN HTTP/1.x 연결 관리](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Connection_management_in_HTTP_1.x)

[목차](../../README.md)

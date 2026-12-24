# 외부 호출과 장애 전파 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 처음부터 다시 돌리는 절차다. 명령, 전체 출력, 데이터가 어떻게 만들어지고 어떻게 지우는지를 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문
> - [04. 네트워크](../basics/04-network.md) — 소켓 · TCP · TIME_WAIT · 타임아웃
> - 용어가 막히면 [용어집](../basics/glossary.md)

## 목차

- [0. 준비](#0-준비)
- [1. 출력 읽는 법](#1-출력-읽는-법)
- [2. defaults · 설정 없는 클라이언트](#2-defaults--설정-없는-클라이언트)
- [3. timeout · 타임아웃이 재는 것](#3-timeout--타임아웃이-재는-것)
- [4. keepalive · 연결 비용과 TIME_WAIT](#4-keepalive--연결-비용과-time_wait)
- [5. pool · 커넥션 풀](#5-pool--커넥션-풀)
- [6. cascade · 장애 전파](#6-cascade--장애-전파)
- [7. retry · 재시도](#7-retry--재시도)
- [8. breaker · 서킷 브레이커](#8-breaker--서킷-브레이커)
- [9. 한 번에 전부 돌리기](#9-한-번에-전부-돌리기)
- [10. 데이터는 어떻게 만들어지나](#10-데이터는-어떻게-만들어지나)
- [11. 정리](#11-정리)
- [12. 더 해 볼 것](#12-더-해-볼-것)

---

## 0. 준비

**필요한 것**

- JDK는 Gradle 툴체인이 알아서 쓴다 (JDK 21). Gradle 자체는 JDK 17로 띄운다 — 이 프로젝트의 공통 규칙이다.
- **Docker도, 추가 다운로드도 필요 없다.** 가짜 외부 서버는 JDK에 들어 있는 `com.sun.net.httpserver`와 소켓으로 만들고, TLS 인증서는 JDK의 `keytool`로 실험 중에 만든다.
- 외부 네트워크로는 아무것도 나가지 않는다. 모든 서버는 `127.0.0.1`의 **빈 포트**(운영체제가 골라 주는 번호)에 뜬다. 그래서 8080 같은 포트를 쓰고 있어도 겹치지 않는다.

이 문서의 명령은 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 실행한다. 매번 `JAVA_HOME`을 붙이기 번거로우면 fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn ./gradlew -q netLab
```

아래에서는 짧게 `./gradlew -q netLab ...`으로 적는다. `JAVA_HOME`이 이미 17을 가리키면 그대로 된다.

**파일 구성**

```text
src/main/java/com/example/demo/notes/resilience/
├── NetLab.java              진입점 (-Pscenario=... 로 실험 고르기)
├── lab/
│   ├── Downstream.java      가짜 외부 서버 (느리게 · 503 · 멈춤 · 용량 제한)
│   ├── RawServers.java      소켓으로 만든 고장 난 서버
│   │                        (무응답 · 조금씩 · 백로그 꽉 참)
│   ├── Probe.java           "이 호출이 언제 어떻게 끝나나" 관찰
│   ├── Stats.java           p50 · p99 계산
│   ├── CircuitBreaker.java  직접 만든 서킷 브레이커
│   └── DefaultsLab · TimeoutLab · KeepAliveLab · PoolLab
│       · RetryLab · BreakerLab   실험별 코드
└── cascade/
    ├── CascadeApp.java      장애 전파 실험용 Spring MVC 앱
    ├── CascadeController.java   /dep · /local
    └── CascadeLab.java      앱을 띄우고 부하를 건다
```

Gradle 태스크 `netLab`은 [build.gradle](../../../build.gradle)에 있다.

| 옵션               | 뜻                                                                 | 예                                    |
| ------------------ | ------------------------------------------------------------------ | ------------------------------------- |
| `-Pscenario=`      | 실험 이름. 쉼표로 여럿, `all`이면 전부(가상 스레드판 cascade 제외) | `-Pscenario=timeout,pool`             |
| `-Pargs=--wait=N`  | defaults 실험의 관찰 시간(초). 기본 10                             | `-Pargs=--wait=120`                   |
| `-Pargs=--virtual` | cascade 실험을 가상 스레드로                                       | `-Pscenario=cascade -Pargs=--virtual` |

## 1. 출력 읽는 법

- 맨 첫 줄은 환경이다: `java 21.0.10 · Mac OS X x86_64 · 코어 8`.
- **ms 값**은 그 요청 하나가 시작부터 끝(성공이든 예외든)까지 걸린 시간이다. `-`는 관찰 시간 안에 끝나지 않았다는 뜻이다.
- **예외 이름**은 예외 체인의 **가장 안쪽 원인**이다. 예를 들어 JDK `HttpClient`는 `HttpConnectTimeoutException`을 던지지만, 그 안쪽 원인인 `ConnectException: HTTP connect timed out`이 찍힌다.
- **p50 · p99**: 요청을 시간 순으로 줄 세웠을 때 50% · 99% 위치의 값. p99는 "100개 중 가장 느린 1개 바로 앞"이다.
- **연결 수**는 가짜 서버가 본 "서로 다른 클라이언트 포트 수"다. 짧은 실험에서는 새로 맺은 TCP 연결 수와 거의 같다(OS가 같은 포트를 다시 내주면 조금 적게 센다).
- 출력 중 80칸을 넘는 줄은 `↩`로 접었다. 실제 출력은 한 줄이다.
- 아래 출력은 2026-12-10에 3번 돌린 것 중 **2번째**다. 다른 회차와의 차이는 각 절에 적었다.

---

## 2. defaults · 설정 없는 클라이언트

> 본문: [concept 3절](concept.md#3-기본값은-영원히-기다린다)

```bash
./gradlew -q netLab -Pscenario=defaults -Pargs=--wait=120
```

약 4분 걸린다(관찰 120초 × 2). 기본값(`--wait=10`)으로 돌리면 20초에 끝나지만, 10초 안에 안 끝나는 것은 모두 "대기 중"으로 찍힌다. 그래서 (가)의 JDK `HttpClient`(15.7초)와 (나)의 `RestClient.create()`(10초 타임아웃, 10초 관찰 창과 경주한다)의 결과를 볼 수 없다. 아래 출력은 `--wait=120`으로 돌린 것이다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== defaults ====
Spring Boot 가 이 클래스패스에서 고르는 요청 팩토리: ↩
  ReactorClientHttpRequestFactory
RestClient.create() 가 쓰는 요청 팩토리:        ReactorClientHttpRequestFactory

(가) 연결 단계에서 막힌 서버 — backlog 꽉 참, 120초 관찰
    (backlog 를 채운 연결 1개)
  HttpURLConnection                  7791ms     예외: ConnectException: ↩
    Operation timed out
  JDK HttpClient                     15686ms    예외: ClosedChannelException
  RestClient.create()                8503ms     예외: ConnectException: ↩
    Operation timed out
  new RestTemplate()                 7829ms     예외: ConnectException: ↩
    Operation timed out
  RestClient + Boot 기본 팩토리      8503ms     예외: ConnectException: ↩
    Operation timed out
  WebClient.create()                 8507ms     예외: ConnectException: ↩
    Operation timed out

(나) 응답 단계에서 막힌 서버 — 응답을 안 보냄, 120초 관찰
  HttpURLConnection                  -          대기 중 — 120초가 지나도 ↩
    끝나지 않음
  JDK HttpClient                     -          대기 중 — 120초가 지나도 ↩
    끝나지 않음
  RestClient.create()                10048ms    예외: ReadTimeoutException
  new RestTemplate()                 -          대기 중 — 120초가 지나도 ↩
    끝나지 않음
  RestClient + Boot 기본 팩토리      -          대기 중 — 120초가 지나도 ↩
    끝나지 않음
  WebClient.create()                 -          대기 중 — 120초가 지나도 ↩
    끝나지 않음
```

- (나)에서 `RestClient.create()`만 10초에 끝난다. Spring이 기본 생성자에 넣어 둔 응답 타임아웃 10초다. 나머지 다섯은 120초가 지나도 기다린다.
- (가)의 7.8초 · 8.5초는 클라이언트가 아니라 macOS 커널이 연결 시도를 포기한 시간이다 ([concept 3-3절](concept.md#3-3-연결-단계-8초와-75초)). 3회 모두 7.8~8.7초였다. JDK `HttpClient`만 15.6~15.7초에 다른 예외로 끝났다.
- 관찰이 끝나도 끝나지 않은 호출은 그대로 남겨 두고, 프로그램이 `System.exit`으로 정리한다.

## 3. timeout · 타임아웃이 재는 것

> 본문: [concept 4절](concept.md#4-타임아웃은-무엇을-재나)

```bash
./gradlew -q netLab -Pscenario=timeout
```

약 50초 걸린다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== timeout ====
모든 타임아웃 = 1000ms

① 연결 단계에서 막힌 서버 (backlog 꽉 참)
  HttpURLConnection connect=1s       1003ms     예외: SocketTimeoutException: ↩
    Connect timed out
  JDK HttpClient connectTimeout=1s   1004ms     예외: ConnectException: HTTP ↩
    connect timed out

② 응답을 안 보내는 서버
  HttpURLConnection read=1s          1006ms     예외: SocketTimeoutException: ↩
    Read timed out
  JDK HttpClient request.timeout=1s  1004ms     예외: HttpTimeoutException: ↩
    request timed out
  WebClient responseTimeout=1s       1017ms     예외: ReadTimeoutException

③-a 헤더는 바로, 본문만 500ms마다 1바이트 (20바이트 ≈ 10초)
  HttpURLConnection read=1s          10087ms    완료: ....................
  JDK HttpClient request.timeout=1s  10116ms    완료: ....................
  WebClient responseTimeout=1s       10131ms    완료: ....................

③-b 상태줄·헤더부터 100ms마다 1바이트 (헤더 83바이트 ≈ 8.3초)
  HttpURLConnection read=1s          9286ms     완료: ....
  JDK HttpClient request.timeout=1s  1002ms     예외: HttpTimeoutException: ↩
    request timed out
  WebClient responseTimeout=1s       9235ms     완료: ....

④ 요청 전체에 마감 시간(deadline)을 건다 — ③-a 서버 상대로
  JDK sendAsync + get(1s) + cancel   1003ms     예외: TimeoutException
  WebClient + Mono.timeout(1s)       1023ms     예외: TimeoutException: Did ↩
    not observe any item or terminal signal within 1000ms …
```

- ③-a에서 1초 타임아웃 세 개가 모두 10초를 기다리고 **성공**으로 끝난다. 읽기 타임아웃은 "바이트와 바이트 사이"를 잰다.
- ③-b에서는 JDK `HttpClient`만 1초에 끊는다. 이 타임아웃은 "응답 헤더가 올 때까지"를 재기 때문이다.
- ④는 요청 전체에 마감 시간을 건 결과다. 3회 모두 1.00~1.02초.

## 4. keepalive · 연결 비용과 TIME_WAIT

> 본문: [concept 5절](concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)

```bash
./gradlew -q netLab -Pscenario=keepalive
```

약 1분 걸린다(마지막 40초는 TIME_WAIT가 사라지길 기다리는 시간).

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== keepalive ====
요청 2000번씩, 순서대로 (앞에 같은 방식으로 1000번 워밍업). 서버는 같은 JVM 의 ↩
  127.0.0.1
TLS: 자체 서명 인증서 (EC P-256), 프로토콜 TLSv1.3

방식                                평균      p99       서버가 본 연결 수
HTTP  · 요청마다 새 연결            0.32ms    0.70ms    2000
HTTP  · keep-alive (연결 1개)       0.14ms    0.31ms    1
HTTPS · 새 연결, 전체 핸드셰이크    3.18ms    4.93ms    2000
HTTPS · 새 연결, 세션 재개          2.82ms    4.36ms    2000
HTTPS · keep-alive (연결 1개)       0.11ms    0.22ms    1

클라이언트가 먼저 끊은 연결 1000개 → 클라이언트 쪽 TIME_WAIT 개수
  0초:1000  5초:1000  10초:1000  15초:1000  20초:1000
  25초:1000  30초:1000  35초:0  40초:0
```

- 각 방식은 같은 방식으로 1000번 워밍업한 뒤 2000번을 잰다. JIT 컴파일 전후가 섞이지 않게 하려는 것이다.
- TIME_WAIT는 **클라이언트 쪽**(상대 포트 = 서버 포트)만 센다. 클라이언트가 먼저 끊었기 때문이다.
- 실험이 끝난 뒤 30초 동안은 `netstat -an -p tcp | grep -c TIME_WAIT`로 직접 세어 볼 수 있다.

## 5. pool · 커넥션 풀

> 본문: [concept 6절](concept.md#6-커넥션-풀--상한과-대기열)

```bash
./gradlew -q netLab -Pscenario=pool
```

약 10초 걸린다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== pool ====
외부 서버: 요청당 200ms · 동시 요청 200개를 두 번
(클라이언트마다 외부 서버를 새로 띄운다 — 앞 실험의 유휴 연결이 섞이지 않게)

클라이언트                    1회차 시간  새 연결  2회차 시간  새 연결
JDK HttpClient                0.25초      200      0.24초      0
HttpURLConnection             0.28초      200      0.23초      195
WebClient.create()            0.26초      200      0.26초      0

풀 크기 10 · 대기열 50 · 대기 1초로 제한한 WebClient
  1.06초 · 서버가 본 연결 10개 · 서버 동시 처리 최대 10
  140개 PoolAcquirePendingLimitException: Pending acquire queue has reached ↩
    its maximum size of 50
  10개  PoolAcquireTimeoutException: Pool#acquire(Duration) has been pending ↩
    for more than the …
  50개  성공
```

- 클라이언트마다 가짜 서버를 새로 띄운다. 처음에는 서버 하나를 같이 썼는데, 앞 클라이언트가 남긴 유휴 연결 200개 때문에 뒤 클라이언트가 연결을 재사용하지 못하는 오염이 생겼다 ([concept 6절 곁가지](concept.md#6-커넥션-풀--상한과-대기열)).
- 제한된 풀의 결과(성공 50 · 대기 타임아웃 10 · 즉시 거절 140)는 3회 모두 같았다.

## 6. cascade · 장애 전파

> 본문: [concept 7절](concept.md#7-장애는-어떻게-번지나--리틀의-법칙과-tomcat)

```bash
./gradlew -q netLab -Pscenario=cascade
```

```bash
./gradlew -q netLab -Pscenario=cascade -Pargs=--virtual
```

각각 약 40초 · 20초 걸린다. Spring Boot 앱을 **빈 포트**에 띄웠다가 끝나면 내린다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== cascade ====
우리 앱: Tomcat 워커 스레드 20개 · 외부 서버 응답 3000ms
/dep 초당 40건 × 8초, 그동안 0.1초마다 /local 1건 (클라이언트는 5초까지 기다림)

  설정                        /local p50  /local p99  /local 실패 /dep 결과 ↩
    외부 동시 최대
  타임아웃 없음               5000ms      5002ms      70/80       성공 20 · ↩
    5초 초과 300    20
  타임아웃 300ms              1.80ms      4.33ms      0/80        504 320 ↩
    121
  벌크헤드 5 (타임아웃 없음)  2.06ms      3.20ms      0/80        성공 15 · ↩
    503 305         5
```

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== cascade ====
우리 앱: Tomcat 가상 스레드 · 외부 서버 응답 3000ms
/dep 초당 40건 × 8초, 그동안 0.1초마다 /local 1건 (클라이언트는 5초까지 기다림)

  설정                        /local p50  /local p99  /local 실패 /dep 결과 ↩
    외부 동시 최대
  타임아웃 없음               3.70ms      175ms       0/80        성공 320 ↩
    128
```

- 앱 설정은 코드에서 넣는다: `server.tomcat.threads.max=20`, `server.port=0`. `application.properties`의 학습용 로그(DispatcherServlet TRACE)는 명령줄 인자로 덮어써서 끈다.
- 설정 하나가 끝날 때마다 가짜 서버를 다시 빠르게 만들고, 밀린 요청이 다 빠질 때까지 기다린 뒤 다음 설정으로 넘어간다.
- `/local 실패`는 5초 안에 응답을 못 받은 횟수다.

## 7. retry · 재시도

> 본문: [concept 8절](concept.md#8-재시도--돕는-경우와-불을-키우는-경우)

```bash
./gradlew -q netLab -Pscenario=retry
```

약 1분 30초 걸린다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== retry ====
(가) 잠깐 끊김 — 초당 100건 × 5초, 2.0~3.0초 사이에만 외부 서버가 503
    요청 타임아웃 1초 · 백오프 상한 = 1초(×3) / 2초(×5)

  정책                        사용자 실패  p99      외부 서버가 받은 요청 그중 ↩
    끊긴 1초 동안
  재시도 없음                 100 (20.0%)  2.84ms   500                   100
  즉시 재시도 ×3              100 (20.0%)  5.23ms   800                   400
  백오프+지터 ×3 (100ms부터)  62 (12.4%)   522ms    773                   335
  백오프+지터 ×5 (200ms부터)  1 (0.2%)     1800ms   794                   295

(나) 과부하 — 외부 서버는 동시에 10개 · 건당 100ms (= 초당 100건이 한계)
    못 받은 요청은 줄을 세운다(최대 2초). 클라이언트 타임아웃 500ms
    여기에 초당 120건(한계의 1.2배) × 6초 = 720건을 보낸다

  정책                          사용자 성공 서버가 받은 서버가 처리 그중 헛일
  재시도 없음                   181/720     720         720         539 (75%)
  즉시 재시도 ×3                197/720     2297        917         720 (79%)
  백오프+지터 ×3                197/720     2291        971         774 (80%)
  백오프+지터 ×3, 예산 10%      181/720     792         766         585 (76%)
  서버 대기 300ms · 재시도 없음 610/720     720         610         0 (0%)
  서버 대기 300ms · 예산 10%    617/720     791         617         0 (0%)

(다) 중복 — POST /orders 는 처리에 800ms, 클라이언트 타임아웃은 500ms
    사용자가 '주문' 버튼을 10번(서로 다른 주문 10건) 누른다. 재시도 최대 2번

  키 없음                사용자가 본 성공 0건 · 서버가 받은 요청 30번 · ↩
    만들어진 주문 30건
  Idempotency-Key 있음   사용자가 본 성공 0건 · 서버가 받은 요청 30번 · ↩
    만들어진 주문 10건
```

- 지터는 무작위라 회차마다 숫자가 조금씩 다르다. (가)의 "백오프+지터 ×5"는 3회 모두 실패 1건, (나)의 "서버 대기 300ms" 두 줄은 성공 600건대였다.
- (나)의 "그중 헛일" = 서버가 처리한 요청 − 사용자가 받은 성공.

## 8. breaker · 서킷 브레이커

> 본문: [concept 9절](concept.md#9-서킷-브레이커--죽은-서버를-계속-두드리지-않기)

```bash
./gradlew -q netLab -Pscenario=breaker
```

약 25초 걸린다.

```text
java 21.0.10 · Mac OS X x86_64 · 코어 8

==== breaker ====
외부 서버: 2~7초 구간에 응답 없이 멈춤 · 클라이언트 타임아웃 500ms
초당 50건 × 10초. 브레이커: 최근 20건 중 실패 ≥50%(최소 10건) → 열림 1초 → ↩
  시험 호출 3건

[서킷 브레이커 없음]
  구간    외부 호출 성공  타임아웃  즉시 차단 평균 지연  동시에 기다린 최대
  0~1초   50        50    0         0         1.64ms     1
  1~2초   50        50    0         0         1.23ms     2
  2~3초 ✕ 50        0     50        0         500ms      26
  3~4초 ✕ 50        0     50        0         500ms      26
  4~5초 ✕ 50        0     50        0         500ms      26
  5~6초 ✕ 50        0     50        0         500ms      26
  6~7초 ✕ 50        0     50        0         500ms      26
  7~8초   50        50    0         0         0.90ms     25
  8~9초   50        50    0         0         0.89ms     1
  9~10초  50        50    0         0         0.95ms     1
  외부 서버까지 간 호출 합계: 500 / 500

[서킷 브레이커 있음]
  구간    외부 호출 성공  타임아웃  즉시 차단 평균 지연  동시에 기다린 최대
  0~1초   50        50    0         0         1.12ms     1
  1~2초   50        50    0         0         1.02ms     1
  2~3초 ✕ 35        0     35        15        350ms      26
  3~4초 ✕ 3         0     3         47        30.0ms     3
  4~5초 ✕ 0         0     0         50        0.01ms     0
  5~6초 ✕ 3         0     3         47        30.0ms     3
  6~7초 ✕ 3         0     3         47        30.0ms     3
  7~8초   0         0     0         50        0.00ms     0
  8~9초   39        39    0         11        0.65ms     1
  9~10초  50        50    0         0         0.97ms     1
  외부 서버까지 간 호출 합계: 233 / 500
```

- `✕`는 외부 서버가 멈춘 구간이다.
- "동시에 기다린 최대"는 그 1초 구간에서 외부 서버의 응답을 동시에 기다린 호출 수의 최댓값이다.

## 9. 한 번에 전부 돌리기

```bash
./gradlew -q netLab -Pscenario=all
```

가상 스레드판 cascade를 뺀 전부를 차례로 돈다. 약 5분. defaults는 관찰 10초로 돈다.

## 10. 데이터는 어떻게 만들어지나

- **저장되는 데이터가 없다.** 모든 요청과 응답은 메모리 안에서 만들어지고 프로그램이 끝나면 사라진다.
- 가짜 서버의 응답 본문은 `"ok"`, `"down"`, `"busy"` 같은 짧은 문자열이다. 조금씩 흘리는 서버는 `.`을 1바이트씩 보낸다.
- TLS 인증서: `KeepAliveLab`이 실행될 때마다 JDK의 `keytool`로 임시 디렉터리에 자체 서명 인증서를 만들고, 읽어 들인 즉시 파일을 지운다. 유효 기간은 2일, 비밀번호는 `changeit`(실험용).
- 부하: 별도 부하 도구 없이 자바 가상 스레드로 만든다. 요청은 **열린 루프**로 보낸다 — 정해진 간격마다 앞 요청의 완료와 상관없이 새 요청을 출발시킨다.

## 11. 정리

- 지울 파일이 없다. 컨테이너도 쓰지 않는다.
- 실험 직후 30초 동안은 TIME_WAIT 상태의 연결이 남아 있다(정상이고 저절로 사라진다).
- Gradle 데몬을 내리고 싶으면:

```bash
./gradlew --stop
```

## 12. 더 해 볼 것

- `PoolLab`의 `CONCURRENCY`를 1000으로 올려 보자. 풀 상한이 없는 클라이언트는 연결 1000개를 연다.
- `CascadeLab`의 `SLOW_MS`를 3000 → 300으로 줄이면 리틀의 법칙으로 `40 × 0.3 = 12 < 20`이 되어, 타임아웃 없이도 `/local`이 멀쩡해야 한다. 예측하고 돌려 보자.
- `BreakerLab`에서 브레이커의 열림 시간을 1초 → 3초로 바꾸면 외부 호출 수와 회복 지연이 어떻게 바뀌는지.
- `RetryLab`의 (가)에서 끊김을 1초 → 3초로 늘리면, 몇 번 · 얼마부터의 백오프가 필요할까?
- 본문 끝의 [이 노트가 확인하지 못한 것](concept.md#이-노트가-확인하지-못한-것)과 [지금은 건너뛰어도 되는 것](concept.md#지금은-건너뛰어도-되는-것).

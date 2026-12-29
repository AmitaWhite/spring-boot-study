# 스레드 모델 — 자바 스레드에서 Tomcat · nginx · WebFlux · 가상 스레드까지

"요청이 몰리면 서버 안에서 실제로 무슨 일이 일어나는가"를 스레드 하나에서 시작해 OS 커널, 리버스 프록시, 실행 모델 선택까지 따라간다.
모든 숫자는 이 프로젝트에서 직접 돌려 얻은 값이다. 절차는 [runbook.md](runbook.md), 움직이는 그림은 [visual.html](visual.html).
실험에는 저장 데이터가 없다. 3 ~ 8절은 실험 앱 하나(`threads` 프로필, 포트 8081, Tomcat 워커 2개)에 `load.sh`로 동시 요청을 보낸다. 이 앱의 `/threads/slow?ms=N`은 N밀리초 잠들었다 응답해 DB · 외부 API를 기다리는 요청을 흉내 낸다. 2 · 9절은 Spring 없는 main 예제이고, 7절에는 비교용 WebFlux 앱(포트 8082)이 더해진다.

> 측정 환경: MacBook (Intel i5-8259U, 4코어 8스레드) · macOS 15 · JDK 21.0.10 (Corretto) · Spring Boot 3.5.15 (Tomcat 10.1 / Reactor Netty).
> 숫자 자체보다 **모양**(계단이 생기는가, 스레드 수가 요청 수를 따라가는가)을 보면 된다.

<!-- 인용 블록 구분 -->

> **먼저 읽으면 좋은 것** — 이 노트는 아래 기초를 안다고 치고 진행한다. 낯선 단어가 나오면 건너가 보자.
>
> - [02. 운영체제](../basics/02-os.md) — 프로세스 · 스레드 · 컨텍스트 스위치 · 블로킹 (3~5절 프로세스와 스레드 · 스케줄링과 컨텍스트 스위치 · 블로킹, **가장 중요**)
> - [04. 네트워크](../basics/04-network.md) — 소켓, TCP 연결, 백로그, HTTP, 프록시, 타임아웃
> - [06. 동시성 2절](../basics/06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까) — 경쟁 조건 — 이 노트 2절 자바 스레드 기초의 `synchronized`가 왜 필요한지
> - 용어가 막히면 [용어집](../basics/glossary.md)

## 보는 순서 (추천)

| 순서 | 무엇을                                                                                        | 어디서                                       | 시간 |
| ---- | --------------------------------------------------------------------------------------------- | -------------------------------------------- | ---- |
| 1    | 그림으로 전체 감 잡기 — 시뮬레이터 프리셋 ⓐ~ⓓ 눌러 보기                                       | `open docs/notes/thread-model/visual.html`   | 10분 |
| 2    | 1~4절: 스레드 기초 → Tomcat 구조 → 대기열 세 개                                               | 이 문서                                      | 15분 |
| 3    | 직접 돌리기 ①②③④ — 계단과 Timeout 을 내 터미널에서                                            | [runbook.md](runbook.md)                     | 20분 |
| 4    | 5~6절: 커널이 SYN 을 버리는 이유, nginx 의 역할                                               | 이 문서 + visual 「nginx 역할」 탭           | 10분 |
| 5    | 직접 돌리기 ⑤ — OrbStack 으로 nginx 띄워 비교                                                 | runbook ⑤                                    | 15분 |
| 6    | 7~9절: MVC vs WebFlux vs 가상 스레드, C10K(동시 연결 1만 개 문제)                             | 이 문서 + visual 「MVC · 가상 · WebFlux」 탭 | 15분 |
| 7    | 직접 돌리기 ⑥⑦ — jstack/jcmd 로 스레드 수 세기, pinning(가상 스레드가 OS 스레드를 못 놓는 것) | runbook ⑥⑦                                   | 25분 |
| 8    | 10절 핵심 정리 표로 복습, 끝의 「할 수 있다」 해 보기                                         | 이 문서                                      | 5분  |

표의 ① ~ ⑦은 runbook의 절 번호다: ① 자바 스레드 기초 · ② C10K · ③ 스레드 풀 고갈 · ④ acceptCount 넘치기 · ⑤ 느린 클라이언트와 nginx · ⑥ MVC · 가상 스레드 · WebFlux 비교 · ⑦ 가상 스레드 pinning. ⓐ ~ ⓓ는 visual.html 시뮬레이터의 프리셋 버튼 이름이다.

시간이 없으면 **순서 1(그림) → 10절 핵심 정리 → runbook ③ 스레드 풀 고갈 · ④ acceptCount 넘치기 · ⑥ MVC · 가상 스레드 · WebFlux 비교** 만 봐도 뼈대는 잡힌다.

## 목차

1. [한 장 요약 — 요청 하나가 지나가는 길](#1-한-장-요약--요청-하나가-지나가는-길)
2. [자바 스레드 기초](#2-자바-스레드-기초)
3. [Tomcat — 요청 하나 = 스레드 하나](#3-tomcat--요청-하나--스레드-하나)
4. [대기열은 세 개다 — maxThreads · maxConnections · acceptCount](#4-대기열은-세-개다--maxthreads--maxconnections--acceptcount)
5. [acceptCount까지 차면 — OS 커널이 하는 일](#5-acceptcount까지-차면--os-커널이-하는-일)
6. [nginx — Tomcat 앞에 세우는 이유](#6-nginx--tomcat-앞에-세우는-이유)
7. [블로킹 vs 논블로킹 — Spring MVC와 WebFlux](#7-블로킹-vs-논블로킹--spring-mvc와-webflux)
8. [가상 스레드 — Java 21](#8-가상-스레드--java-21)
9. [C10K — 문제와 세 가지 답](#9-c10k--문제와-세-가지-답)
10. [핵심 정리](#10-핵심-정리)

---

## 1. 한 장 요약 — 요청 하나가 지나가는 길

```text
 클라이언트
    │  SYN
    ▼
┌─ OS 커널 ─────────────────────────────────────────────┐
│  listen 대기열 (backlog = server.tomcat.accept-count) │
│  [conn][conn]  ← handshake는 끝, accept() 전인 연결   │
└────────────────────┬──────────────────────────────────┘
                     │ accept()  ← 연결 수가 max-connections 미만일 때만
┌─ Tomcat (NIO) ─────▼──────────────────────────────────┐
│  Acceptor 스레드 1개   연결을 받아 Poller 에 넘김     │
│  Poller 스레드 1개     수천 개 연결을 지켜보다가      │
│                        "요청이 다 도착한" 것만 꺼냄   │
│          │                                            │
│          ▼                                            │
│  executor 큐 (TaskQueue)  ← 워커가 다 바쁘면 여기서 대기 │
│          │                                            │
│          ▼                                            │
│  워커 스레드 풀 (threads.max = 200)                   │
│   exec-1  exec-2  …   → DispatcherServlet → 컨트롤러  │
│   여기서 DB/외부 API 를 기다리면 스레드는 그동안 묶임 │
└───────────────────────────────────────────────────────┘
```

이 그림의 세 칸(커널 대기열 · executor 큐 · 워커 풀)이 각각 다른 설정으로 조절되고, **꽉 찼을 때 증상이 전부 다르다**는 것이 이 문서의 뼈대다.
그림의 NIO는 논블로킹 I/O(Non-blocking I/O)다. 연결마다 스레드를 붙이지 않고, 스레드 하나(Poller)가 많은 연결을 한꺼번에 지켜본다([3절 NIO 커넥터의 스레드 3종](#nio-커넥터의-스레드-3종)).

---

## 2. 자바 스레드 기초

> **기초:** [02 3-2 스레드](../basics/02-os.md#3-2-스레드--프로세스-안의-실행-흐름) · [06 2 경쟁 조건](../basics/06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까)

### Thread vs Runnable

| 방법            | 코드                                      | 특징                                                                                                                                                    |
| --------------- | ----------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Thread` 상속   | `class MyThread extends Thread { run() }` | "할 일"과 "실행 수단"이 한 덩어리. 단일 상속을 써 버린다([Java 튜토리얼](https://docs.oracle.com/javase/tutorial/essential/concurrency/runthread.html)) |
| `Runnable` 구현 | `new Thread(new MyTask())`                | 할 일만 정의하고 실행은 맡긴다 → 스레드 풀에 그대로 넘김                                                                                                |
| 람다            | `new Thread(() -> ...)`                   | [`Runnable`이 함수형 인터페이스](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Runnable.html)라 가능. 실무 기본형              |

실무에서는 `Thread`를 직접 만들 일이 거의 없다. `Runnable`(또는 `Callable`)을 만들어 **스레드 풀(`ExecutorService`)에 제출**한다([Java 튜토리얼 Executors](https://docs.oracle.com/javase/tutorial/essential/concurrency/executors.html)).
Tomcat의 워커 풀도, WebFlux의 스케줄러도, 가상 스레드 executor도 전부 이 모양이다.

**`start()` vs `run()`** — `run()`을 직접 부르면 새 스레드가 생기지 않고 현재 스레드에서 그냥 메서드가 실행된다.
실측(Spring 없는 main 예제 `ThreadCreationDemo`, runbook ① 자바 스레드 기초): `run() 직접 호출 → 실행 스레드: main`, 그 뒤 상태는 여전히 `NEW`. 같은 스레드를 두 번 `start()` 하면 `IllegalThreadStateException`.

### 생명주기 6상태

```text
        start()                run() 끝
NEW ───────────▶ RUNNABLE ──────────────▶ TERMINATED
                  │  ▲
 synchronized     │  │  락 획득
 진입 대기  ──────┤  ├────── BLOCKED
                  │  │
 wait() join()    │  │  notify() / countDown()
 park()   ────────┤  ├────── WAITING
                  │  │
 sleep(ms)        │  │  시간 경과
 wait(ms) ────────┘  └────── TIMED_WAITING
```

- **RUNNABLE은 "CPU에서 실행 중"과 "실행 대기"를 구분하지 않는다.** 소켓 읽기에서 블로킹된 스레드도 자바에선 RUNNABLE로 보인다([JDK 21 `Thread.State` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Thread.State.html#RUNNABLE)).
- 스레드 덤프(`jstack`)에서 `TIMED_WAITING (sleeping)`이 잔뜩 보이면 "일은 안 하고 기다리면서 스레드를 쥐고 있다"는 뜻 — 뒤에 나오는 모든 문제의 출발점.

### synchronized — 경쟁 조건 막기

`count++`는 한 줄이지만 **읽기 → 더하기 → 쓰기** 세 단계다. 두 스레드가 같은 값을 읽고 각자 +1 해서 쓰면 증가분 하나가 사라진다.

**실험 준비** — main 예제 `RaceConditionDemo`가 스레드 4개로 공유 변수 하나를 각자 100만 번 올린다. 보호 없음 · `synchronized` · `AtomicInteger`를 차례로 한 번씩 돌리는 것을 3회 반복했고, 표의 결과 · 시간은 그 3회의 범위다. 맞는 결과는 4,000,000이다.

| 4스레드 × 100만 번 증가 | 결과                                     | 시간      | 원리                                                                                                                                      |
| ----------------------- | ---------------------------------------- | --------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| 보호 없음               | 95만 ~ 189만 (매번 다름, 절반 이상 증발) | 15~17ms   | —                                                                                                                                         |
| `synchronized`          | 4,000,000                                | 212~267ms | 모니터 락: 한 번에 한 스레드만                                                                                                            |
| `AtomicInteger`         | 4,000,000                                | 72~75ms   | CPU 원자 명령(x86은 [`lock xadd`](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/cpu/x86/x86_64.ad#L8373-L8382)): 락 없이 증가 |

`synchronized`는 정확하지만 비싸다(줄 세우기). 단순 카운터라면 `Atomic*`, 컬렉션이라면 `ConcurrentHashMap` 같은 동시성 자료구조가 먼저다.
그리고 **Spring 빈은 [기본이 싱글톤](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/beans/factory-scopes.adoc)이라 모든 요청 스레드가 같은 객체를 공유한다** — 빈에 변경 가능한 필드를 두면 바로 이 표의 첫 줄이 된다.
(→ [spring-fundamentals 7. 스코프](../spring-fundamentals/concept.md#7-스코프))

---

## 3. Tomcat — 요청 하나 = 스레드 하나

> **기초:** [02 5 블로킹](../basics/02-os.md#5-블로킹--스레드가-기다린다는-것) · [04 3 소켓](../basics/04-network.md#3-소켓--연결의-양-끝)

Spring MVC(서블릿)는 **thread-per-request** 모델이다([Spring Framework 6.2 레퍼런스 Concurrency Model](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webflux/new-framework.adoc)). 요청이 들어오면 워커 스레드 하나가 배정되고, 응답을 다 쓸 때까지 그 스레드는 그 요청 전용이다.
컨트롤러가 DB나 외부 API를 2초 기다리면 스레드도 2초 동안 아무것도 못 한다.

### 실측: 워커 2개에 2초짜리 요청 6개

**실험 준비** — 여기서부터 8절까지는 서문의 실험 앱(`threads` 프로필, 포트 8081)을 쓴다. 이 프로필이 `server.tomcat.threads.max=2`로 워커를 2개만 두고, 나머지 Tomcat 설정은 기본값이다. 이렇게 띄우고 `load.sh`로 `/threads/slow?ms=2000` 6개를 동시에 보내면, 워커가 2개뿐이니 2초마다 2개씩 끝나야 한다:

```text
요청 6개 동시 발사 → 성공 6, 실패 0, 전체 6.1s
  ≈  2s    2  ██
  ≈  4s    2  ██
  ≈  6s    2  ██
```

**출력 읽는 법** — `load.sh`는 요청이 다 끝난 뒤 결과를 한꺼번에 찍는다. 첫 줄은 보낸 수 · 성공 · 실패 · 전체 걸린 시간이다. 그 아래 한 줄은 걸린 시간(가장 가까운 초로 반올림), 그 시간에 끝난 요청 수, 막대(`█` 성공, `x` 실패)다. 막대가 계단이면 스레드가 모자라 줄을 선 것이다.

**2개씩 계단(파도)이 진다.** 같은 순간 서버 로그:

```text
23:30:49.715 [nio-8081-exec-2] slow   start  2000ms  on http-nio-8081-exec-2
23:30:49.716 [nio-8081-exec-1] slow   start  2000ms  on http-nio-8081-exec-1
23:30:49.871 [pool-monitor] [pool] busy=2/2  queued=4  connections=7/8192
```

로그 한 줄은 시각 · `[스레드 이름]`(앞이 잘려 `nio-8081-exec-2`로 찍힌다) · 메시지다. `slow start 2000ms on …`은 `/threads/slow`가 잠들기 직전에 찍는다. `[pool-monitor]` 줄은 실험 앱의 `TomcatPoolMonitor`가 0.2초마다 Tomcat을 들여다보다 값이 바뀔 때만 찍는다. `busy`는 일하는 워커 / `threads.max`, `queued`는 executor 큐에서 기다리는 요청 수, `connections`는 Tomcat이 받아 든 연결 / `max-connections`다.

- 처리는 `exec-1`, `exec-2` 두 스레드뿐. 나머지 4개는 **`queued=4`** — Tomcat executor 큐에서 대기 중이다.
- 그 순간 `jstack`을 뜨면 두 스레드 모두 `TIMED_WAITING (sleeping) at SlowController.slow(...)`(`/threads/slow`를 처리하는 컨트롤러 메서드).
- `connections=7`인데 요청은 6개 — Tomcat의 Acceptor가 **다음 연결을 받기 전에 연결 카운터를 먼저 하나 올려 두기** 때문이다(`LimitLatch`, [Tomcat 10.1.55 `Acceptor`](https://github.com/apache/tomcat/blob/10.1.55/java/org/apache/tomcat/util/net/Acceptor.java#L114-L127)). 한도에 닿으면 그 "+1"이 사라진다(→ [4절 실측(연결 한도 2)](#실측-max-connections2-accept-count2에-4초짜리-요청-10개)의 `connections=2/2`).

### NIO 커넥터의 스레드 3종

| 스레드                   | 개수                | 하는 일                                                                                                   |
| ------------------------ | ------------------- | --------------------------------------------------------------------------------------------------------- |
| `http-nio-8081-Acceptor` | 1                   | `accept()`로 연결을 받는다. `max-connections`에 닿으면 받기를 멈춘다                                      |
| `http-nio-8081-Poller`   | 1                   | 수천 개 연결을 `Selector`로 감시. 데이터가 온 연결을 워커에 넘기고, 헤더가 덜 왔으면 워커는 바로 돌려준다 |
| `http-nio-8081-exec-N`   | `threads.max` (200) | 서블릿 → DispatcherServlet → 컨트롤러 실행. 응답을 다 쓸 때까지 묶인다                                    |

**연결 수(8192)와 스레드 수(200)가 다른 이유가 Poller다**([Tomcat 10.1 HTTP 커넥터 문서](https://tomcat.apache.org/tomcat-10.1-doc/config/http.html)). keep-alive로 놀고 있는 연결, 헤더를 아직 덜 보낸 연결은 Poller가 들고 있고 워커를 차지하지 않는다(헤더가 덜 오면 워커는 소켓을 연 채 손을 뗀다 — [Tomcat 10.1.55 `Http11Processor`](https://github.com/apache/tomcat/blob/10.1.55/java/org/apache/coyote/http11/Http11Processor.java#L295-L300)).
그래서 "헤더를 느리게 보내는 클라이언트"는 스레드를 못 잡지만, **본문(body)을 느리게 보내는 클라이언트는 잡는다** — 컨트롤러가 `getInputStream()`을 읽는 순간부터는 워커 스레드가 블로킹되기 때문이다. 느린 본문은 앞에 세운 nginx가 끝까지 받아 준 뒤 넘겨서 막는다(→ [6절 ④ 느린 클라이언트](#-느린-클라이언트--숫자-차이가-가장-크다)).

---

## 4. 대기열은 세 개다 — maxThreads · maxConnections · acceptCount

> **기초:** [04 5 백로그](../basics/04-network.md#5-백로그--서버가-아직-못-받은-연결)

### 흔한 오해와 정정

> ❌ "워커 200개가 다 차면 그다음 요청 100개가 acceptCount 대기열에서 기다린다"

Spring Boot의 공식 설명조차 이렇게 읽힌다 — `server.tomcat.accept-count`의 [메타데이터 설명](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.tomcat.accept-count)은 _"모든 요청 처리 스레드가 사용 중일 때 들어오는 연결 요청의 최대 대기열 길이"_.
하지만 NIO 커넥터에서 실제 순서는 이렇다.

> ✅ 워커가 다 차면 → **Tomcat executor 큐**에서 기다린다 (기본 크기 `Integer.MAX_VALUE`, 사실상 무제한 — [Tomcat 10.1 Executor 문서](https://tomcat.apache.org/tomcat-10.1-doc/config/executor.html) `maxQueueSize`)
> ✅ **연결 수가 `max-connections`(8192)에 닿아야** Tomcat이 `accept()`를 멈추고, 그때부터 연결이 **OS 커널의 listen 대기열(= acceptCount)** 에 쌓인다([Tomcat 10.1 HTTP 커넥터 문서](https://tomcat.apache.org/tomcat-10.1-doc/config/http.html) `acceptCount`)

3절 실측(워커 2개에 2초짜리 요청 6개)이 증거다. 워커 2개가 다 찼을 때 대기 중인 4개는 `queued=4`(executor 큐)에 있었고, 커널 대기열은 비어 있었다.

| 칸                 | 설정                                       | 기본값        | 어디 있나    | 꽉 차면                                         |
| ------------------ | ------------------------------------------ | ------------- | ------------ | ----------------------------------------------- |
| 워커 풀            | `server.tomcat.threads.max`                | 200           | Tomcat (JVM) | executor 큐로                                   |
| executor 큐        | `server.tomcat.threads.max-queue-capacity` | 2,147,483,647 | Tomcat (JVM) | (사실상 안 참) — 응답이 느려질 뿐               |
| 연결               | `server.tomcat.max-connections`            | 8192          | Tomcat (JVM) | `accept()` 중단 → 커널 대기열로                 |
| 커널 listen 대기열 | `server.tomcat.accept-count`               | 100           | **OS 커널**  | **새 연결을 받지 않음** → 5절 OS 커널이 하는 일 |

### 실측: max-connections=2, accept-count=2에 4초짜리 요청 10개

**실험 준비** — 3절의 실험 앱을 `--server.tomcat.max-connections=2 --server.tomcat.accept-count=2`로 띄운다(워커는 그대로 2개). `load.sh`로 `/threads/slow?ms=4000` 10개를 connect timeout 3초(`--connect-timeout 3`)로 보내면서, 0.5초마다 `netstat -Lan`으로 8081의 커널 대기열을 찍는다. 위 표대로라면 Tomcat이 2개, 커널 대기열이 2개를 들고, 나머지 6개는 연결조차 못 해야 한다.

```text
t+0.0s  0/0/2        ← netstat -Lan  (qlen/incqlen/maxqlen)
t+0.5s  2/0/2        ← 커널 대기열에 2개가 꽉 참 (maxqlen = accept-count)
 …
t+4.0s  0/0/2        ← 첫 2개가 끝나자 Tomcat 이 대기열의 2개를 accept()

요청 10개 동시 발사 → 성공 4, 실패 6, 전체 8.1s
  ≈  3s    6  xxxxxx
  ≈  4s    2  ██
  ≈  8s    2  ██
  실패 원인: Failed to connect to localhost port 8081 after N ms:
             Timeout was reached (6건)
```

위 덩어리는 `netstat -Lan`의 8081 줄을 시간순으로 추린 것이다. `2/0/2`는 대기열에 지금 있는 연결 / 아직 handshake 중인 연결 / 대기열 최대 길이(qlen/incqlen/maxqlen)다. 아래 덩어리는 3절과 같은 `load.sh` 결과이고, 실패는 curl 오류 메시지별로 `실패 원인`에 센다(메시지 속 밀리초는 `N ms`로 바꿔 찍는다).

같은 순간 서버 로그(runbook ④ acceptCount 넘치기의 첫 세 줄):

```text
23:31:04.734 [nio-8081-exec-2] slow   start  4000ms  on http-nio-8081-exec-2
23:31:04.734 [nio-8081-exec-1] slow   start  4000ms  on http-nio-8081-exec-1
23:31:04.765 [pool-monitor] [pool] busy=2/2  queued=0  connections=2/2
```

10개가 정확히 세 부류로 나뉜다.

| 몇 개 | 어디서                                        | 결과                                        |
| ----- | --------------------------------------------- | ------------------------------------------- |
| 2     | Tomcat이 연결을 들고 처리 (`connections=2/2`) | 4초에 성공                                  |
| 2     | 커널 대기열 (`qlen=2`)                        | 연결은 "성공"한 상태로 기다리다 8초에 성공  |
| 6     | 아무 데도 못 들어감                           | **연결 자체가 안 됨** → 3초 connect timeout |

`maxqlen=2`는 `accept-count` 값이 그대로 `listen(fd, backlog)`의 backlog로 커널에 넘어갔다는 증거다.
macOS는 `kern.ipc.somaxconn`(기본 128)보다 큰 값은 잘라 버리니([XNU 소스](https://github.com/apple-oss-distributions/xnu/blob/xnu-11215.81.4/bsd/kern/uipc_socket.c#L1071-L1072)), accept-count를 1000으로 올려도 소용없다(Linux는 `net.core.somaxconn` — [man 2 listen](https://man7.org/linux/man-pages/man2/listen.2.html)).

### 그래서 어떤 값을 만지나

- **대부분은 `threads.max`만 본다.** 대기열 두 개(executor 큐, 커널 대기열)는 "느려진 걸 버티는" 장치지 처리량을 늘리지 않는다.
- `threads.max`를 무작정 올리면 스레드 하나당 스택 메모리(기본 1MB 예약, x64 기준 — [JDK 21 `java` 문서](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html) `-Xss`) · 컨텍스트 스위치 비용이 늘고, 무엇보다 **뒷단(DB 커넥션 풀)이 먼저 바닥난다.** 스레드 200개가 커넥션 10개를 두고 줄 서면 병목만 옮겨 간 것이다.
- 응답이 느려지면 executor 큐가 무제한이라 **요청이 거절되지 않고 계속 쌓인다** → 클라이언트 타임아웃이 먼저 터진다. 빠르게 실패시키고 싶으면 `max-queue-capacity`를 줄이거나 앞단(nginx, 게이트웨이)에서 제한한다.

---

## 5. acceptCount까지 차면 — OS 커널이 하는 일

> **기초:** [04 4-2 3-way handshake](../basics/04-network.md#4-2-연결-맺기--3-way-handshake) · [04 5 백로그](../basics/04-network.md#5-백로그--서버가-아직-못-받은-연결)

listen 대기열이 꽉 찬 상태에서 새 SYN이 오면, macOS(BSD 계열)는 **SYN을 조용히 버린다**([XNU 소스 `tcp_input.c`](https://github.com/apple-oss-distributions/xnu/blob/xnu-11215.81.4/bsd/netinet/tcp_input.c#L2690-L2701)). 거절(RST)도 응답(SYN-ACK)도 보내지 않는다.

- 클라이언트 입장: "서버가 대답이 없다" → SYN을 재전송하며 기다린다 → connect timeout.
- 그래서 4절 실측의 실패 메시지가 `Connection refused`가 아니라 **`Timeout was reached`** 였다.
- `Connection refused`는 **아무도 그 포트를 listen하지 않을 때** 나는 에러다([man 2 connect](https://man7.org/linux/man-pages/man2/connect.2.html#ERRORS) `ECONNREFUSED`, 서버가 죽었거나 아직 안 떴을 때). 증상만 보고 둘을 구분할 수 있어야 한다.

### 타임아웃을 안 걸면? — 늦게라도 들어간다, 대신 손해를 본다

**실험 준비** — 4절 실측과 같은 앱(연결 한도 2, 커널 대기열 2)에 같은 4초짜리 요청 10개를 보내되, connect timeout을 빼고 curl 전체 제한만 60초(`-m 60`)로 둔다.

이렇게 connect timeout 없이 돌리면 10개 모두 성공한다. 버려진 SYN을 클라이언트가 계속 재전송하다가, 대기열에 자리가 나는 순간 들어가기 때문이다.

```text
요청 10개 동시 발사 → 성공 10, 실패 0, 전체 23.1s
  ≈  4s    2  ██
  ≈  8s    2  ██
  ≈ 12s    2  ██
  ≈ 16s    2  ██
  ≈ 23s    2  ██      ← 16초에 서버가 비었는데 19초에야 다음 요청이 들어왔다
```

16초 · 19초는 서버 로그에서 `slow start` 시각만 추린 것이다(runbook ④ acceptCount 넘치기의 "타임아웃 없이 다시"):

```text
23:31:15.460 slow start   ← 0s
23:31:19.492 slow start   ← 4s
23:31:23.508 slow start   ← 8s
23:31:27.522 slow start   ← 12s
23:31:31.560 [pool] busy=0/2  queued=0  connections=1/2 ← 16s: 서버가 놀기 시작
23:31:34.452 slow start   ← 19s: 3초 동안 아무도 안 들어왔다
```

16초에 서버가 놀기 시작했는데 마지막 두 개는 19초에야 시작했다. **SYN 재전송 간격이 재시도할수록 벌어지기 때문에**(지수 백오프, 이 맥에서) 서버에 자리가 나도 클라이언트는 다음 재시도 때까지 모른다.
즉 커널 대기열이 넘치면 "조금 늦는" 게 아니라 **수 초 단위로 튀는 지연**이 생긴다.

> Linux도 기본값(`net.ipv4.tcp_abort_on_overflow=0`, [커널 문서](https://docs.kernel.org/networking/ip-sysctl.html))에서 비슷하게 패킷을 버린다. 다만 Linux 컨테이너(커널 7.2)에서 재 보니 재전송 간격은 처음 다섯 번이 1초로 같았고, `1`로 바꿔도 대기열이 이미 찬 상태에서 온 SYN은 그냥 버려져 RST가 오지 않았다 — [TCP 노트 4절 서버가 accept를 미루면](../tcp/concept.md#4-서버가-accept를-미루면). 위 그림의 벌어지는 간격은 이 맥에서 잰 것이다.
> 운영 환경에서 이 상황을 보려면 Linux는 `ss -lnt`의 `Recv-Q`(현재)/`Send-Q`(한도)([Linux v6.12 `tcp_diag.c`](https://github.com/torvalds/linux/blob/v6.12/net/ipv4/tcp_diag.c#L23-L25)), macOS는 `netstat -Lan`.

---

## 6. nginx — Tomcat 앞에 세우는 이유

> **기초:** [04 7 프록시](../basics/04-network.md#7-프록시--중간에-서는-서버) · [04 8 타임아웃](../basics/04-network.md#8-타임아웃--언제까지-기다릴-건가)

nginx는 **이벤트 루프 기반**이라 연결 수만 개를 워커 프로세스 몇 개로 버틴다([nginx Beginner's Guide](https://nginx.org/en/docs/beginners_guide.html)). 그래서 "스레드가 비싼" Tomcat 앞에서 비싼 일을 대신 맡는다.
OrbStack의 `nginx:alpine` 컨테이너를 실제로 앞에 세워 네 가지를 확인했다([nginx/nginx.conf](nginx/nginx.conf)).

**실험 준비** — 이 절은 실험 앱을 둘 띄운다(같은 `threads` 프로필, 포트 8081 · 8083, 워커 각 2개). 그 앞에 nginx 컨테이너(호스트 포트 8090 http · 8443 https)가 서서 두 앱에 번갈아 넘긴다. ② 로드밸런싱 줄은 `/threads/slow?ms=2000` 8개를 8081에 직접, 그리고 8090(nginx)으로 보낸 `load.sh` 결과다.

| 역할                   | 실측                                                                                                                            |
| ---------------------- | ------------------------------------------------------------------------------------------------------------------------------- |
| ① 정적 파일            | `/static/hello.txt` → `Server: nginx`, Tomcat 로그 0줄. 이미지·JS·CSS로 Tomcat 스레드를 쓸 이유가 없다                          |
| ② 로드밸런싱           | 8081 ↔ 8083 번갈아(round-robin). 2초 요청 8개: Tomcat 직접 8.1s(2씩 4파도) → nginx 경유 4.1s(4씩 2파도)                         |
| ③ SSL 종료             | 클라이언트 ↔ nginx는 TLSv1.3, nginx → Tomcat은 평문. Tomcat은 `http://`로 받고 `X-Forwarded-Proto=https`로 원래 프로토콜을 안다 |
| ④ 느린 클라이언트 방어 | 아래                                                                                                                            |

### ④ 느린 클라이언트 — 숫자 차이가 가장 크다

1초에 1바이트씩 10바이트 본문을 보내는 클라이언트 2개(모바일 저속 회선 흉내) + 빠른 요청 1개, 워커 2개:

**실험 준비** — 느린 클라이언트는 `slowclient.py`다. `body`는 `POST /threads/upload`의 헤더를 바로 보내고 본문만 찔끔찔끔 보낸다. `/threads/upload`는 본문을 끝까지 읽고, 읽는 데 걸린 시간을 로그에 남긴다. 느린 클라이언트 둘을 먼저 보내고 1.5초 뒤 빠른 요청(`/threads/slow?ms=0`) 하나를 `curl`로 보낸다. `header`는 헤더(`GET /threads/slow?ms=0`)를 1초에 한 줄씩 보내는 판이다. 표의 둘째 열은 `/threads/upload` 로그의 본문 읽기 시간, 셋째 열은 `curl`이 잰 빠른 요청의 응답 시간이다. nginx 경유는 포트만 8090으로, 가상 스레드 줄은 Tomcat 직접에 `spring.threads.virtual.enabled=true`를 켠 것이다.

| 경로                              | 워커가 본문 읽기에 묶인 시간              | 빠른 요청 응답 시간 |
| --------------------------------- | ----------------------------------------- | ------------------- |
| Tomcat 직접                       | **10,032ms** (×2)                         | **8.6초**           |
| nginx 경유                        | **1~2ms**                                 | **0.005초**         |
| (참고) 느린 _헤더_                | 워커 안 잡음                              | 0.003초             |
| (참고) 가상 스레드 켜고 느린 본문 | OS 스레드 안 잡음 (가상 스레드가 unmount) | 0.002초             |

nginx는 기본값 [`proxy_request_buffering on`](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_request_buffering)이라 **본문을 끝까지 다 받은 뒤에야** Tomcat에 넘긴다. 느린 건 nginx가 대신 견디고, Tomcat 스레드는 다 받아진 요청을 1ms 만에 처리한다.
응답도 마찬가지([`proxy_buffering on`](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_buffering)) — Tomcat은 응답을 nginx에 빠르게 던지고 다음 요청으로 가고, 느린 클라이언트에게 천천히 내려 주는 건 nginx 몫이다.
느린 _헤더_ 줄은 3절 NIO 커넥터의 스레드 3종에서 본 Poller 덕분이다: Tomcat NIO도 헤더 단계는 혼자 막지만, 본문 단계는 못 막는다.
가상 스레드 줄은 [8절 가상 스레드](#8-가상-스레드--java-21)에서 볼 unmount 그대로 — 본문을 기다리는 동안 캐리어(가상 스레드를 태워 실행하는 OS 스레드)를 놓는다. 다만 연결 · 메모리는 계속 쥐고 있고, 나머지 세 역할은 여전히 nginx 몫이다.

---

## 7. 블로킹 vs 논블로킹 — Spring MVC와 WebFlux

> **기초:** [02 5 블로킹 · 논블로킹](../basics/02-os.md#5-블로킹--스레드가-기다린다는-것)

|               | Spring MVC                       | Spring WebFlux                                                                                                                                                                     |
| ------------- | -------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 서버          | Tomcat (서블릿)                  | Netty (이벤트 루프)                                                                                                                                                                |
| 요청 ↔ 스레드 | 요청 하나가 스레드 하나를 끝까지 | 스레드 몇 개가 모든 요청을 돌아가며                                                                                                                                                |
| 기다리는 동안 | 스레드가 묶여 있음               | 스레드를 놓고, 결과가 오면 콜백으로 이어서                                                                                                                                         |
| 스레드 수     | 200 (`threads.max`)              | [CPU 코어 수](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webflux/new-framework.adoc) (여기선 `reactor-http-nio-*` 8개) |
| 코드          | 평범한 `return value`            | `Mono` / `Flux` 체인                                                                                                                                                               |
| 금기          | (없음 — 블로킹이 기본)           | **이벤트 루프에서 블로킹** (`Thread.sleep`, JDBC 등)                                                                                                                               |

### 실측: 1초 기다리는 요청 100개 동시 — 일곱 가지 설정

**실험 준비** — 이 절에서 비교용 WebFlux 앱이 더해진다. MVC 줄은 지금까지의 실험 앱(8081, `/threads/slow?ms=1000`)을 `threads.max`나 `spring.threads.virtual.enabled=true`만 바꿔 띄운 것이다. WebFlux 줄은 따로 띄우는 앱(`ReactiveThreadsApplication`, Netty, 포트 8082)이고, 같은 "N밀리초 기다렸다 응답"이 세 방식으로 있다: `/reactive/delay`(논블로킹 `Mono.delay`) · `/reactive/blocking`(이벤트 루프에서 `Thread.sleep`) · `/reactive/offload`(`sleep`을 `boundedElastic`으로 넘김). 줄마다 `load.sh`로 1초짜리 요청 100개를 동시에 보내고, 0.7초 뒤 `jstack`으로 스레드를 이름별로 센다(마지막 열). OS 스레드 수는 부하가 끝난 뒤 앱의 `/stats`(이름별 OS 스레드 수와 최고값)로 읽었다.

| 방식                                    | 전체 시간 | 모양           | 부하 중 OS 스레드 | 부하 중 잠든 스레드                      |
| --------------------------------------- | --------- | -------------- | ----------------- | ---------------------------------------- |
| MVC, `threads.max=200`                  | 1.4s      | 100 한 번에    | 116               | 100 (`http-nio-8081-exec-*`)             |
| MVC, `threads.max=20`                   | 5.2s      | 20씩 5파도     | 35                | 20                                       |
| MVC, `threads.max=2`                    | 50.6s     | 2씩 50파도     | 16                | 2                                        |
| MVC + 가상 스레드                       | 1.4s      | 100 한 번에    | 25                | 0 (캐리어 `ForkJoinPool-1-worker-*` 7개) |
| WebFlux `Mono.delay` (논블로킹)         | 1.5s      | 100 한 번에    | 26                | 0                                        |
| WebFlux, 이벤트 루프에서 `Thread.sleep` | **13.2s** | 4 → 8씩 12파도 | 26                | 이벤트 루프 8개 전부                     |
| WebFlux, `boundedElastic`으로 넘김      | 2.1s      | 80 → 20        | 105               | 80 (`boundedElastic-*`)                  |

읽는 법:

- **MVC 200과 WebFlux delay는 시간이 같다.** 100개 정도는 스레드 100개로 충분히 버틴다. 차이는 스레드 수(116 vs 26)고, 이 차이는 동시 요청이 수천 개가 될 때 결정적이 된다 (→ [9절 C10K](#9-c10k--문제와-세-가지-답)).
- **WebFlux에서 블로킹하면 MVC보다 훨씬 나쁘다.** 이벤트 루프는 8개뿐이라 "워커 8개짜리 Tomcat"이 된 셈이다. 게다가 한 루프에 붙은 다른 연결까지 전부 멈춘다.
- `boundedElastic`은 블로킹 코드를 위한 탈출구지만, 결국 **스레드 풀로 되돌아간 것**이다(상한 = 코어 × 10 = 80, [Reactor 3.7.19 `Schedulers`](https://projectreactor.io/docs/core/3.7.19/api/reactor/core/scheduler/Schedulers.html#DEFAULT_BOUNDED_ELASTIC_SIZE) → 100개 중 20개는 두 번째 파도).
- WebFlux 응답(`/reactive/delay`)에서 스레드가 바뀌는 게 보인다: `accepted on reactor-http-nio-4, resumed on parallel-1` — 요청을 받은 스레드와 이어서 처리한 스레드가 다르다. 그래서 `ThreadLocal`(MDC 로그 추적, 트랜잭션 컨텍스트)이 자연스럽게 따라오지 않는다(MDC가 로그 한 줄에 붙는 과정은 [관측 비용 노트 2-2절 로그 한 줄이 지나는 길](../observability/concept.md#2-2-로그-한-줄이-지나는-길)).

**WebFlux의 진짜 비용은 "끝까지 논블로킹"이어야 한다는 것이다.** JDBC · JPA는 블로킹이라([Spring Framework 6.2 레퍼런스 Applicability](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webflux/new-framework.adoc)) R2DBC로 바꿔야 하고, 쓰는 라이브러리가 하나라도 블로킹이면 위 표의 13.2초가 된다.

---

## 8. 가상 스레드 — Java 21

> **기초:** [02 3-4 스레드가 비싼 이유](../basics/02-os.md#3-4-스레드가-비싼-이유) · [02 4 컨텍스트 스위치](../basics/02-os.md#4-스케줄링과-컨텍스트-스위치)

가상 스레드는 **JVM이 관리하는 가벼운 스레드**다([JEP 444](https://openjdk.org/jeps/444)). 플랫폼 스레드(= OS 스레드)를 "캐리어"로 빌려 타고 실행되다가, 블로킹 지점(`sleep`, 소켓 읽기, `Lock` 대기)을 만나면 **캐리어에서 내려(unmount)** 힙에 스택을 저장해 두고 캐리어를 다른 가상 스레드에 넘긴다.

```text
캐리어(OS 스레드) 8개 = CPU 코어 수
 worker-1 ─ [VT#1 실행] ─ [VT#9 실행] ─ [VT#1 재개] ─ …
 worker-2 ─ [VT#2 실행] ─ [VT#10 실행] ─ …
                 │
                 └─ VT#1 이 sleep → unmount (스택은 힙으로)
                    캐리어는 바로 다음 VT 를 태움
```

- **코드는 MVC 그대로**다. `spring.threads.virtual.enabled=true` 한 줄이면 Tomcat이 요청마다 가상 스레드를 새로 만든다(`tomcat-handler-N`). 풀이 없으니 `threads.max`도 [의미가 없어진다](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html#application-properties.server.server.tomcat.threads.max).
- 실측(7절 표의 MVC + 가상 스레드 줄): MVC 코드 그대로 100개를 1.4초에, OS 스레드 25개로 처리. WebFlux의 장점(적은 스레드)을 블로킹 코드 그대로 얻는다.
- `toString()`에 캐리어가 보인다(7절 실험의 서버 로그): `VirtualThread[#258,tomcat-handler-206]/runnable@ForkJoinPool-1-worker-3`.

### 관찰할 때 주의

- **`jstack`에는 가상 스레드가 안 나온다.** 부하 중 `jstack`엔 캐리어 `ForkJoinPool-1-worker-*` 7개뿐이었다. `jcmd <pid> Thread.dump_to_file -format=text <파일>`을 쓰면 `"tomcat-handler-204" virtual` 100개가 전부 `SlowController.slow`에서 잠든 게 보인다.
- [`ThreadMXBean.getThreadCount()`](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/ThreadMXBean.html#getThreadCount())도 가상 스레드를 세지 않는다(그래서 7절 표의 OS 스레드 숫자 = 순수 OS 스레드 수).

### pinning — 가상 스레드가 캐리어에서 못 내리는 경우

JDK 21에서는 **`synchronized` 블록 안에서 블로킹하면** 가상 스레드가 캐리어에 고정(pin)된다([JEP 444 Pinning](https://openjdk.org/jeps/444#Pinning)). 캐리어가 8개뿐이니 동시에 8개까지만 진행된다.

**실험 준비** — 실험 앱을 가상 스레드로 켜고(`spring.threads.virtual.enabled=true`), pinning을 찍는 `-Djdk.tracePinnedThreads=short` 옵션을 주려고 jar로 띄운다. `/threads/pinned`는 요청마다 새 락 객체로 `synchronized` 안에서 `ms`만큼 자고, `/threads/locked`는 같은 일을 요청마다 새 `ReentrantLock`으로 한다. 각각 1초짜리 20개를 `load.sh`로 동시에 보낸다. 락을 나눠 쓰지 않으니 pinning이 없다면 둘 다 1초쯤에 한 번에 끝나야 한다.

| 20개 동시, 1초 대기                                          | 결과                |
| ------------------------------------------------------------ | ------------------- |
| `synchronized` 안에서 `sleep` (요청마다 다른 락 → 경쟁 없음) | 3.1s, **8 → 8 → 4** |
| `ReentrantLock` 안에서 `sleep`                               | 1.1s, 20 한 번에    |

락 경쟁이 없는데도 8개씩 줄을 선다 = 원인은 pinning. `-Djdk.tracePinnedThreads=short`로 띄우면 범인이 찍힌다:

```text
VirtualThread[#47,tomcat-handler-2]/runnable@ForkJoinPool-1-worker-4
  reason:MONITOR
    …threads.web.SlowController.pinned(SlowController.java:49) <== monitors:1
```

첫 줄은 캐리어에 고정된 가상 스레드와 그 캐리어(`@` 뒤)다. `reason:MONITOR`는 고정된 까닭이 모니터(`synchronized`)라는 뜻이고, `<== monitors:1`은 그 프레임이 모니터 하나를 쥐고 있다는 표시다.

해결은 `ReentrantLock`으로 바꾸거나 **JDK 24 이상**으로 올리는 것([JEP 491](https://openjdk.org/jeps/491)로 `synchronized` pinning 제거). 내 코드보다 **라이브러리 안의 `synchronized`**(오래된 JDBC 드라이버 등 — MySQL Connector/J는 [9.0.0](https://dev.mysql.com/doc/relnotes/connector-j/en/news-9-0-0.html)에서 `ReentrantLock`으로 바꿨다)가 더 흔한 원인이다.

### 가상 스레드가 해결하지 않는 것

- **CPU를 쓰는 일**은 빨라지지 않는다([JEP 444](https://openjdk.org/jeps/444#Using-virtual-threads-Example-1): "not faster threads"). 캐리어는 코어 수만큼이다. 가상 스레드는 "기다리는 일"을 싸게 만들 뿐.
- **뒷단 한도**는 그대로다. 요청 1만 개가 동시에 들어오면 가상 스레드 1만 개가 DB 커넥션 10개를 두고 줄 선다 — 이제 Tomcat이 아니라 커넥션 풀에서 막힌다. 동시성 제한(세마포어 등)은 여전히 필요하다([JEP 444 Do not pool virtual threads](https://openjdk.org/jeps/444#Do-not-pool-virtual-threads)). 느린 외부 API 앞에서 이 일이 실제로 어떻게 벌어지는지는 [외부 호출과 장애 전파 노트 7-3절 가상 스레드는 해결책인가](../resilience/concept.md#7-3-가상-스레드는-해결책인가)에서 잰다.
- **스레드 풀처럼 재사용하지 않는다.** 만들고 버리는 게 정상이다. 풀링하면 장점이 사라진다.

---

## 9. C10K — 문제와 세 가지 답

> **기초:** [02 8 파일 디스크립터](../basics/02-os.md#8-파일-디스크립터--열린-것마다-붙는-번호)

**C10K** = 동시 클라이언트 1만(10K) — 1999년 [Dan Kegel이 던진 질문](http://www.kegel.com/c10k.html): _서버 한 대가 동시 연결 1만 개를 어떻게 다룰 것인가._
연결 하나에 스레드 하나를 주는 방식으로는 스레드 1만 개가 필요하고, 그게 OS 한계에 걸린다.

### 실측: "동시에 기다리는 작업 N개" 만들기

**실험 준비** — 다시 Spring 없는 main 예제다(`PlatformVsVirtualDemo`, runbook ② C10K). 플랫폼 스레드 판은 N개를 만들어 모두 래치(`CountDownLatch`)에서 기다리게 하고, 다 만들기까지 걸린 시간을 잰다. 가상 스레드 판은 N개가 각자 1초 잠들었다 깨고, 생성 시간과 전부 끝날 때까지의 시간을 잰다. OS 스레드 수는 `ThreadMXBean`(가상 스레드는 안 센다)으로, 캐리어 수는 가상 스레드가 탄 캐리어 이름을 모아 센다. 작업마다 OS 스레드가 하나씩 필요하다면 플랫폼 스레드 판은 어딘가에서 막혀야 한다.

| 방식          | N         | 결과                                                                                      |
| ------------- | --------- | ----------------------------------------------------------------------------------------- |
| 플랫폼 스레드 | 1,000     | 성공, 99ms                                                                                |
| 플랫폼 스레드 | 10,000    | **2,021번째에서 `OutOfMemoryError: unable to create native thread`** (JVM 스레드 2,026개) |
| 가상 스레드   | 10,000    | 성공, 1,096ms — OS 스레드 15개, 캐리어 8개                                                |
| 가상 스레드   | 100,000   | 성공, 생성 421ms · 완료 1,491ms — OS 스레드 15개, 캐리어 8개                              |
| 가상 스레드   | 1,000,000 | 성공, 생성 1,362ms · 완료 12,228ms — OS 스레드 15개, 캐리어 8개                           |

- 플랫폼 스레드 실패는 힙 부족이 아니다. macOS의 **프로세스당 스레드 한도 `kern.num_taskthreads=2048`** 에 걸려 `pthread_create`가 `EAGAIN`을 돌려준 것. Linux는 `ulimit -u`, `threads-max`, 메모리(스레드당 스택)에 걸린다([man 3 pthread_create](https://man7.org/linux/man-pages/man3/pthread_create.3.html#ERRORS)).
- 가상 스레드 100만 개는 OS 스레드 수를 하나도 늘리지 않았다. 100만 개 완료가 12초인 건 생성 · 스케줄 · GC 비용이 쌓인 것 — "공짜"는 아니지만 차원이 다르다.

### 세 가지 답

| 접근                       | 대표                            | 아이디어                                                                                             | 대가                                       |
| -------------------------- | ------------------------------- | ---------------------------------------------------------------------------------------------------- | ------------------------------------------ |
| 이벤트 루프 + 논블로킹 I/O | nginx, Node.js, Netty/WebFlux   | 스레드 몇 개가 [epoll](https://man7.org/linux/man-pages/man7/epoll.7.html)/kqueue로 수만 연결을 돌봄 | 코드 전체가 논블로킹(콜백/`Mono`)이어야 함 |
| 경량 스레드                | Go 고루틴, **Java 가상 스레드** | 스레드를 OS가 아니라 [런타임](https://go.dev/doc/effective_go#goroutines)이 관리해 싸게              | pinning, 뒷단 한도는 여전                  |
| 앞단에서 흡수              | nginx 앞에 + Tomcat 뒤에        | 연결 · 느린 클라이언트는 nginx, 처리만 Tomcat                                                        | 처리 중 블로킹 자체는 그대로               |

Tomcat의 NIO 커넥터(Poller) 자체가 이미 첫 번째 답(이벤트 루프 + 논블로킹 I/O)의 일부다 — 연결 8192개를 스레드 200개로 받는다. 남은 문제는 **처리 단계의 블로킹**이고, Java가 내놓은 최신 답이 가상 스레드다.

---

## 10. 핵심 정리

| 질문                          | 답                                                                                                                   |
| ----------------------------- | -------------------------------------------------------------------------------------------------------------------- |
| Thread vs Runnable?           | Runnable(할 일)을 만들어 풀에 넘긴다. `run()` 직접 호출은 새 스레드가 아니다                                         |
| Spring 빈 필드가 위험한 이유? | 싱글톤 = 모든 요청 스레드가 공유. 보호 없는 `count++`는 절반 넘게 증발했다                                           |
| Tomcat 기본 스레드?           | 워커 200, 연결 8192, 커널 대기열 100                                                                                 |
| 워커 200이 다 차면?           | **executor 큐**에서 대기 (acceptCount 아님). 응답이 파도처럼 늦어진다                                                |
| acceptCount는 언제 쓰이나?    | 연결 수가 `max-connections`에 닿아 Tomcat이 `accept()`를 멈췄을 때. OS 커널의 listen backlog다                       |
| acceptCount까지 차면?         | 커널이 SYN을 버린다 → 클라이언트는 `Connection refused`가 아니라 **connect timeout**. 재시도 간격 때문에 지연이 튄다 |
| nginx를 앞에 두는 이유?       | 정적 파일, 로드밸런싱, SSL 종료, **느린 클라이언트 흡수**(워커 점유 10초 → 1ms)                                      |
| WebFlux가 빠른가?             | 같은 시간에 **스레드를 적게** 쓴다. 블로킹이 하나라도 섞이면 MVC보다 훨씬 나빠진다(1.4s → 13.2s)                     |
| 가상 스레드는?                | MVC 코드 그대로 WebFlux 수준의 스레드 효율. JDK 21에선 `synchronized` pinning 주의, 뒷단 한도는 그대로               |
| C10K?                         | 연결당 OS 스레드는 수천에서 막힌다(여기선 2,021). 이벤트 루프 · 경량 스레드 · 앞단 흡수로 푼다                       |

### 선택 가이드 (요즘 기준)

1. **기본은 Spring MVC**([Spring Framework 6.2 레퍼런스 Applicability](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/web/webflux/new-framework.adoc)). 대부분의 서비스는 스레드 200개로 충분하고, 병목은 보통 DB다.
2. 동시 대기 요청이 많아 스레드가 모자라면(외부 API 호출 위주 등) **먼저 가상 스레드**(`spring.threads.virtual.enabled=true`). 코드 변경이 거의 없다. JDK 21이면 `synchronized` + 블로킹 지점을 점검.
3. **WebFlux**는 스트리밍 · SSE · 게이트웨이처럼 논블로킹이 본질인 곳, 그리고 의존 라이브러리까지 전부 리액티브로 갈 수 있을 때.
4. 어느 쪽이든 운영에서는 **nginx(또는 로드 밸런서)를 앞에** 둔다.

---

## 할 수 있다

이 노트를 끝내면 손으로 할 수 있는 것. 명령은 [runbook.md](runbook.md)에 있다.

- [ ] 워커 2개로 띄운 서버에 `load.sh`로 2초짜리 요청 6개를 보내 계단 세 개를 만들고, 모니터 로그의 `queued=4`를 보고 나머지 4개가 커널 대기열이 아니라 executor 큐에 있다고 짚는다(3 · 4절 · runbook ③ 스레드 풀 고갈).
- [ ] `max-connections=2`, `accept-count=2`로 띄워 `netstat -Lan`에서 `2/0/2`를 보고, **노트를 닫고** 실패 6건이 `Connection refused`가 아니라 `Timeout was reached`인 이유를 설명한다(4 · 5절 · runbook ④ acceptCount 넘치기).
- [ ] `slowclient.py body` 두 개와 빠른 `curl` 하나로 빠른 요청이 8초 넘게 기다리는 것을 재현하고, `header`로 바꾸면 바로 끝나는 차이를 Poller로 설명한다(3 · 6절 · runbook 5-1 nginx 없이).
- [ ] 부하 중 `jstack` 출력을 스레드 이름별로 세어 MVC(`http-nio-8081-exec-*` 100개)와 가상 스레드(캐리어 `ForkJoinPool-1-worker-*`만)를 구분하고, 가상 스레드 수는 `jcmd … Thread.dump_to_file`로 센다(7 · 8절 · runbook ⑥ MVC · 가상 스레드 · WebFlux 비교).
- [ ] `/threads/pinned`와 `/threads/locked`에 20개씩 보내 8 → 8 → 4 계단과 한 번에 끝나는 차이를 재현하고, `-Djdk.tracePinnedThreads=short` 출력에서 범인 줄을 찾는다(8절 · runbook ⑦ 가상 스레드 pinning).

---

## 더 보기

- 직접 실행하며 확인 → [runbook.md](runbook.md)
- 그림으로 보기 → [visual.html](visual.html) (브라우저로 열기)
- 이전 노트 → [Spring 기초](../spring-fundamentals/concept.md) — 싱글톤 빈 하나를 여러 요청 스레드가 같이 쓴다
- 다음 노트 → 심화 [Java 메모리 모델](../jmm/concept.md) — 한 스레드가 쓴 값이 다른 스레드에 언제 보이나. 1년 차 범위 밖이니 이 노트를 끝낸 뒤 궁금할 때만 연다. 줄기의 다음 기본 노트는 [외부 호출과 장애 전파](../resilience/concept.md) — 느린 외부 API 하나가 워커 풀을 비우고 장애가 번지는 길
- 실무 [리버스 프록시 앞에서](../reverse-proxy/concept.md) — 6절처럼 nginx를 앞에 세운 뒤, 프록시의 기본값이 앱에 하는 일(502 · 504 · 진짜 클라이언트 IP · 재시도 · keepalive · 413 · reload). 프록시 뒤에서 일하게 됐을 때 연다
- 심화 [HTTP/2 · HTTP/3](../http2/concept.md) — nginx 앞의 손님이 HTTP/2로 붙을 때 바뀌는 것(연결 하나에 요청 여럿 · 손실에서는 버전보다 연결 수 · 프록시 뒤의 앱은 1.1). "HTTP/2로 바꾸면 빨라지나요?"를 들었을 때 연다
- [측정을 믿을 수 있나 노트 6절 이용률의 벽](../latency/concept.md#6-이용률의-벽--바쁠수록-기다림은-곡선으로-는다) — 스레드가 바쁠수록 기다림이 곡선으로 느는 이유
- [배포 생명주기 노트](../deploy/concept.md) — 내려갈 때 처리 중 요청을 마치는 graceful(3절 처리 중 요청), 가상 스레드의 `@Async` 작업이 소리 없이 사라지는 문제([6-3절 가상 스레드 — 소리 없이 0개](../deploy/concept.md#6-3-가상-스레드--소리-없이-0개))

아래는 **지금은 건너뛰어도 되는 것**이다. 이런 일이 생기면 그때 펼친다.

| 지금은 건너뛰어도 되는 것                                                                                   | 언제 볼까                                                                                 |
| ----------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| SYN 재전송 간격 · `tcp_abort_on_overflow` · `somaxconn` ([5절](#5-acceptcount까지-차면--os-커널이-하는-일)) | 서버가 `Connection refused` 없이 수 초씩 응답을 안 할 때                                  |
| SSL 종료 · `X-Forwarded-*` 헤더 ([6절](#6-nginx--tomcat-앞에-세우는-이유) ③, runbook 5-4 나머지 역할 3가지) | 프록시 뒤에서 리다이렉트 URL이 http로 나오거나 클라이언트 IP가 127.0.0.1로 찍힐 때        |
| WebFlux `boundedElastic` · R2DBC ([7절](#7-블로킹-vs-논블로킹--spring-mvc와-webflux))                       | WebFlux 프로젝트를 맡았을 때, 이벤트 루프에서 블로킹하는 코드를 찾아야 할 때              |
| JEP 491 — JDK 24의 `synchronized` pinning 제거 ([8절](#8-가상-스레드--java-21))                             | JDK 버전을 올릴지 정할 때, 가상 스레드를 켠 서비스에 `synchronized` 블로킹이 남아 있을 때 |
| 프로세스당 스레드 한도 `kern.num_taskthreads` · `ulimit -u` ([9절](#9-c10k--문제와-세-가지-답))             | `unable to create native thread`를 만났을 때                                              |

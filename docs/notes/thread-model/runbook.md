# 스레드 모델 실습 런북

[concept.md](concept.md)의 내용을 **직접 돌려서 눈으로 확인**하는 절차다. 기대 출력은 전부 이 프로젝트에서 실제로 실행해 받은 값이다.
타임스탬프 · 스레드 번호는 실행할 때마다 달라지지만, **모양**(파도 개수, 스레드 수, 실패 개수)은 같게 나와야 한다.

## 목차

<!-- GitHub 앵커는 ①② 같은 원문자를 뺀다. markdownlint 의 앵커 규칙과 달라서 이 목차만 검사를 끈다. -->
<!-- markdownlint-disable MD051 -->

- [사전 준비](#사전-준비)
- [① 자바 스레드 기초](#-자바-스레드-기초)
- [② C10K — 플랫폼 스레드 vs 가상 스레드](#-c10k--플랫폼-스레드-vs-가상-스레드)
- [③ 스레드 풀 고갈 — 워커 2개](#-스레드-풀-고갈--워커-2개)
- [④ acceptCount 넘치기 — OS 커널 대기열](#-acceptcount-넘치기--os-커널-대기열)
- [⑤ 느린 클라이언트와 nginx](#-느린-클라이언트와-nginx)
- [⑥ MVC · 가상 스레드 · WebFlux 비교](#-mvc--가상-스레드--webflux-비교)
- [⑦ 가상 스레드 pinning](#-가상-스레드-pinning)
- [정리](#정리)

<!-- markdownlint-enable MD051 -->

---

## 사전 준비

### 이 실습이 추가한 것

| 파일                                       | 역할                                                               |
| ------------------------------------------ | ------------------------------------------------------------------ |
| `notes/threads/basics/*`                   | ① Spring 없는 main 예제 3개                                        |
| `notes/threads/c10k/PlatformVsVirtualDemo` | ② 스레드 한계 실험                                                 |
| `notes/threads/web/SlowController`         | ③④⑤⑥⑦ 일부러 느린 엔드포인트 (`threads` 프로필에서만 뜸)           |
| `notes/threads/web/TomcatPoolMonitor`      | Tomcat 내부 상태를 로그로 (`[pool] busy=… queued=… connections=…`) |
| `notes/threads/web/ProxyEchoController`    | ⑤ nginx 뒤에서 받은 헤더 확인용 `/threads/whoami`                  |
| `notes/threads/reactive/*`                 | ⑥ WebFlux(Netty) 비교 앱, 포트 8082                                |
| `application-threads.properties`           | 포트 8081, Tomcat 워커 **2개**                                     |
| `docs/notes/thread-model/load.sh`          | 동시 요청 + 결과 막대그래프                                        |
| `docs/notes/thread-model/slowclient.py`    | ⑤ 느린 클라이언트 흉내                                             |
| `docs/notes/thread-model/nginx/`           | ⑤ nginx 설정 + 띄우는 스크립트                                     |

평소 `./gradlew bootRun`(8080)에는 아무 영향이 없다. 실험용 코드는 전부 `threads` / `reactive` 프로필에서만 등록된다.

### JDK — 이번부터 21

가상 스레드 때문에 `build.gradle`의 toolchain을 **17 → 21**로 올렸다. Gradle을 띄우는 JDK는 여전히 17이어도 되고, 컴파일 · 실행은 Gradle이 SDKMAN의 21을 찾아 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn ./gradlew -q javaToolchains
```

목록에 `Amazon Corretto JDK 21.0.10` · `Detected by: SDKMAN!`이 보이면 된다.
아래 명령은 전부 **프로젝트 루트**에서, 터미널에 `JAVA_HOME`이 잡혀 있다고 가정한다. fish라면:

```bash
set -gx JAVA_HOME $HOME/.sdkman/candidates/java/17.0.18-amzn
```

zsh라면 `export JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn`. 이후 명령은 fish · zsh 어느 쪽에 붙여 넣어도 돈다.

`jstack` · `jcmd`는 **대상 JVM과 같은 버전**이어야 붙는다. 이 문서에서는 21의 것을 전체 경로로 쓴다.

```text
~/.sdkman/candidates/java/21.0.10-amzn/bin/jstack
~/.sdkman/candidates/java/21.0.10-amzn/bin/jcmd
```

### 포트

| 포트        | 무엇                                     |
| ----------- | ---------------------------------------- |
| 8080        | 평소 앱 (건드리지 않는다)                |
| 8081        | `threads` 프로필 — MVC 실험의 주인공     |
| 8082        | WebFlux 앱 (`./gradlew bootRunReactive`) |
| 8083        | ⑤ 로드밸런싱용 두 번째 인스턴스          |
| 8090 · 8443 | ⑤ nginx 컨테이너 (http · https)          |

### 터미널 두 개

- **터미널 A** — 서버를 띄워 두고 로그를 본다
- **터미널 B** — 요청을 쏜다

### load.sh 읽는 법

```bash
docs/notes/thread-model/load.sh 'URL' 동시요청수 [curl 옵션…]
```

```text
요청 6개 동시 발사 → 성공 6, 실패 0, 전체 6.1s
  ≈  2s    2  ██          ← 약 2초 걸린 요청 2개
  ≈  4s    2  ██
  ≈  6s    2  ██
```

`█` 성공, `x` 실패. 막대가 **계단**이면 스레드가 모자라서 줄을 선 것이다. URL에 `?`가 들어가니 **작은따옴표로 감싼다**(fish는 안 감싸면 와일드카드로 읽는다).

---

## ① 자바 스레드 기초

**무엇을 확인하나** — 스레드 만드는 법, 6가지 상태, `synchronized`가 왜 필요한가.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.ThreadCreationDemo
```

```text
main 시작                                → 실행 스레드: main
Thread 상속                              → 실행 스레드: extends-Thread
Runnable 구현                            → 실행 스레드: implements-Runnable
람다(Runnable 은 함수형 인터페이스)               → 실행 스레드: lambda
---- start() 대신 run() 을 직접 호출하면? ----
run() 직접 호출                            → 실행 스레드: main
wrong.getState() = NEW  (start() 한 적이 없으니 여전히 NEW)
---- 같은 Thread 를 두 번 start() 하면? ----
IllegalThreadStateException — 스레드는 한 번만 시작할 수 있다 (t1 상태: TERMINATED)
```

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.ThreadStateDemo
```

```text
new Thread() 직후          worker   → NEW
start() 후 계산 중           worker   → RUNNABLE
Thread.sleep(1000) 중     sleeper  → TIMED_WAITING
latch.await() 중          waiter   → WAITING
synchronized 진입 대기       blocked  → BLOCKED
run() 종료 후               worker   → TERMINATED
run() 종료 후               waiter   → TERMINATED
```

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.threads.basics.RaceConditionDemo
```

```text
스레드 4개 × 1,000,000번 증가 → 기대값 4,000,000

[1회차]
  보호 없음        1,886,347  (잃어버린 증가 2,113,653)    17ms
  synchronized    4,000,000   212ms
  AtomicInteger   4,000,000    75ms
[2회차]
  보호 없음          954,534  (잃어버린 증가 3,045,466)    15ms
  synchronized    4,000,000   267ms
  AtomicInteger   4,000,000    72ms
[3회차]
  보호 없음        1,042,244  (잃어버린 증가 2,957,756)    16ms
  synchronized    4,000,000   266ms
  AtomicInteger   4,000,000    72ms
```

**왜 이런 결과인가**

- `run()`은 그냥 메서드다. 새 스레드는 `start()`가 OS에 요청해서 만든다.
- 보호 없는 결과는 **매번 다르다** — 스레드가 언제 끼어드는지가 매번 달라서. 이게 경쟁 조건이 무서운 이유다(테스트에서 안 걸리고 운영에서 터진다).
- `synchronized`는 정확하지만 줄을 세우니 느리고, `AtomicInteger`는 CPU의 CAS 명령 하나로 끝나 3배 빠르다.

---

## ② C10K — 플랫폼 스레드 vs 가상 스레드

**무엇을 확인하나** — OS 스레드를 몇 개까지 만들 수 있나, 가상 스레드는 몇 개까지 되나.

> 플랫폼 스레드 실험은 일부러 OS 한도까지 스레드를 만든다. 이 JVM 프로세스만 실패하고(맥 전체 한도 `kern.num_threads=10240`은 여유) 바로 정리되니 안전하다.

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.threads.c10k.PlatformVsVirtualDemo -Pargs='platform 10000'
```

```text
모드=platform, 목표 동시 작업 수=10,000, CPU 코어=8
     500개 생성 (JVM 스레드 506)
   1,000개 생성 (JVM 스레드 1,006)
   1,500개 생성 (JVM 스레드 1,506)
   2,000개 생성 (JVM 스레드 2,006)
[0.341s][warning][os,thread] Failed to start thread "Unknown thread" - pthread_create failed (EAGAIN) for attributes: stacksize: 1024k, guardsize: 4k, detached.
실패: 2,021개째에서 OutOfMemoryError
  → unable to create native thread: possibly out of memory or process/resource limits reached
  그 순간 JVM 스레드 수 2,026 (macOS 프로세스당 한도 kern.num_taskthreads=2048)
```

(경고 아래로 JVM이 찍는 스택 트레이스가 몇 줄 더 나온다.)

```bash
./gradlew -q runMain -Pmain=com.example.demo.notes.threads.c10k.PlatformVsVirtualDemo -Pargs='virtual 100000'
```

```text
모드=virtual, 목표 동시 작업 수=100,000, CPU 코어=8
성공: 가상 스레드 100,000개 (생성 421ms, 전부 끝날 때까지 1491ms)
  그동안 JVM 의 플랫폼(OS) 스레드 수 15, 실제로 쓰인 캐리어 스레드 8개
  실행 중인 가상 스레드의 toString() 예: VirtualThread[#23]/runnable@ForkJoinPool-1-worker-3
```

더 해 볼 것: `-Pargs='platform 1000'`(성공, 99ms), `-Pargs='virtual 1000000'`(성공, 생성 1,362ms · 완료 12,228ms, OS 스레드 여전히 15).

**왜 이런 결과인가**

- 플랫폼 스레드 = OS 스레드. macOS는 프로세스당 2048개(`sysctl kern.num_taskthreads`)가 한도라 JVM 내부 스레드 몇 개를 빼고 2,021번째에서 막힌다. 에러 이름이 `OutOfMemoryError`라 힙을 의심하기 쉽지만 **OS가 거절한 것**이다.
- 가상 스레드는 1초 자는 동안 캐리어(OS 스레드)를 놓아 주므로 10만 개가 OS 스레드 8개(= 코어 수) 위에서 돈다.

---

## ③ 스레드 풀 고갈 — 워커 2개

**무엇을 확인하나** — 워커 스레드가 다 차면 요청이 어디서 기다리는가.

터미널 A:

```bash
./gradlew bootRun --args='--spring.profiles.active=threads'
```

`Tomcat started on port 8081` 다음에 모니터 로그가 한 줄 뜬다.

```text
[pool] busy=0/2  queued=0  connections=1/8192
```

터미널 B:

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=2000' 6
```

```text
요청 6개 동시 발사 → 성공 6, 실패 0, 전체 6.1s
  ≈  2s    2  ██
  ≈  4s    2  ██
  ≈  6s    2  ██
```

터미널 A(로그 앞부분 생략):

```text
23:30:49.715 [nio-8081-exec-2] slow   start  2000ms  on http-nio-8081-exec-2
23:30:49.716 [nio-8081-exec-1] slow   start  2000ms  on http-nio-8081-exec-1
23:30:49.871 [pool-monitor] [pool] busy=2/2  queued=4  connections=7/8192
23:30:51.720 [nio-8081-exec-2] slow   end          on http-nio-8081-exec-2
23:30:51.721 [nio-8081-exec-1] slow   end          on http-nio-8081-exec-1
23:30:51.730 [nio-8081-exec-2] slow   start  2000ms  on http-nio-8081-exec-2
23:30:51.730 [nio-8081-exec-1] slow   start  2000ms  on http-nio-8081-exec-1
23:30:51.869 [pool-monitor] [pool] busy=2/2  queued=2  connections=5/8192
23:30:53.738 [nio-8081-exec-2] slow   end          on http-nio-8081-exec-2
23:30:53.738 [nio-8081-exec-1] slow   end          on http-nio-8081-exec-1
23:30:53.742 [nio-8081-exec-2] slow   start  2000ms  on http-nio-8081-exec-2
23:30:53.742 [nio-8081-exec-1] slow   start  2000ms  on http-nio-8081-exec-1
23:30:53.868 [pool-monitor] [pool] busy=2/2  queued=0  connections=3/8192
23:30:55.751 [nio-8081-exec-1] slow   end          on http-nio-8081-exec-1
23:30:55.751 [nio-8081-exec-2] slow   end          on http-nio-8081-exec-2
23:30:55.872 [pool-monitor] [pool] busy=0/2  queued=0  connections=1/8192
```

### 스레드 덤프로 보기

요청이 도는 동안(4초 여유를 주려고 `ms=3000`) 터미널 B에서:

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=3000' 4 & sleep 1; ~/.sdkman/candidates/java/21.0.10-amzn/bin/jstack $(lsof -tiTCP:8081 -sTCP:LISTEN) | grep -A5 '^"http-nio-8081-exec'
```

```text
"http-nio-8081-exec-1" #37 [30215] daemon prio=5 … waiting on condition
   java.lang.Thread.State: TIMED_WAITING (sleeping)
    at java.lang.Thread.sleep0(java.base@21.0.10/Native Method)
    at java.lang.Thread.sleep(java.base@21.0.10/Thread.java:509)
    at com.example.demo.notes.threads.web.SlowController.slow(SlowController.java:36)
"http-nio-8081-exec-2" #38 [35331] daemon prio=5 … waiting on condition
   java.lang.Thread.State: TIMED_WAITING (sleeping)
    …
    at com.example.demo.notes.threads.web.SlowController.slow(SlowController.java:36)
```

**왜 이런 결과인가**

- 처리하는 스레드는 `exec-1`, `exec-2` 둘뿐이라 2초마다 2개씩 끝난다 → 계단 3개.
- 대기 중인 4개는 **`queued=4` — Tomcat executor 큐**에 있다. acceptCount(OS 대기열)가 아니다. 연결은 이미 Tomcat이 받아 둔 상태(`connections`)다.
- 덤프에서 두 스레드 모두 `TIMED_WAITING (sleeping)` — **일은 안 하는데 스레드를 쥐고 있다.** 실무에선 이 자리에 JDBC · HTTP 클라이언트 호출이 찍힌다.
- `connections=7`(요청 6 + 1): Acceptor가 다음 연결을 받기 전에 카운터를 미리 올려 둔다. ④에서 한도에 닿을 땐 이 +1이 없다.

터미널 A에서 `Ctrl+C`로 끈다.

---

## ④ acceptCount 넘치기 — OS 커널 대기열

**무엇을 확인하나** — Tomcat이 더는 연결을 안 받을 때 OS는 어떻게 하나. `Connection refused`일까?

연결 한도를 2, 커널 대기열을 2로 줄여 띄운다. 터미널 A:

```bash
./gradlew bootRun --args='--spring.profiles.active=threads --server.tomcat.max-connections=2 --server.tomcat.accept-count=2'
```

터미널 B — 먼저 커널 대기열 확인:

```bash
netstat -Lan | grep -E 'Listen|\.8081 '
```

```text
Listen         Local Address
0/0/2          *.8081
```

`현재 대기/미완료/최대` — 최대(maxqlen)가 `accept-count` 값 2다.

4초짜리 요청 10개를 **connect timeout 3초**로 쏘면서, 0.5초마다 대기열을 찍는다:

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=4000' 10 --connect-timeout 3 -m 30 & seq 10 | xargs -I{} sh -c "netstat -Lan | grep '\.8081 '; sleep 0.5"
```

```text
0/0/2          *.8081
2/0/2          *.8081            ← 대기열 꽉 참
2/0/2          *.8081
2/0/2          *.8081
2/0/2          *.8081
2/0/2          *.8081
2/0/2          *.8081
2/0/2          *.8081
0/0/2          *.8081            ← 4초: Tomcat 이 대기열의 2개를 accept()
0/0/2          *.8081
요청 10개 동시 발사 → 성공 4, 실패 6, 전체 8.1s
  ≈  3s    6  xxxxxx
  ≈  4s    2  ██
  ≈  8s    2  ██
  실패 원인: Failed to connect to localhost port 8081 after N ms: Timeout was reached (6건)
```

터미널 A:

```text
23:31:04.734 [nio-8081-exec-2] slow   start  4000ms  on http-nio-8081-exec-2
23:31:04.734 [nio-8081-exec-1] slow   start  4000ms  on http-nio-8081-exec-1
23:31:04.765 [pool-monitor] [pool] busy=2/2  queued=0  connections=2/2
23:31:08.743 [nio-8081-exec-2] slow   end          on http-nio-8081-exec-2
23:31:08.744 [nio-8081-exec-1] slow   end          on http-nio-8081-exec-1
23:31:08.754 [nio-8081-exec-2] slow   start  4000ms  on http-nio-8081-exec-2
23:31:08.754 [nio-8081-exec-1] slow   start  4000ms  on http-nio-8081-exec-1
23:31:12.760 [nio-8081-exec-2] slow   end          on http-nio-8081-exec-2
23:31:12.760 [nio-8081-exec-1] slow   end          on http-nio-8081-exec-1
23:31:12.961 [pool-monitor] [pool] busy=0/2  queued=0  connections=1/2
```

### 타임아웃 없이 다시

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=4000' 10 -m 60
```

```text
요청 10개 동시 발사 → 성공 10, 실패 0, 전체 23.1s
  ≈  4s    2  ██
  ≈  8s    2  ██
  ≈ 12s    2  ██
  ≈ 16s    2  ██
  ≈ 23s    2  ██
```

터미널 A의 시작 시각만 보면:

```text
23:31:15.460 slow start   ← 0s
23:31:19.492 slow start   ← 4s
23:31:23.508 slow start   ← 8s
23:31:27.522 slow start   ← 12s
23:31:31.560 [pool] busy=0/2  queued=0  connections=1/2      ← 16s: 서버가 놀기 시작
23:31:34.452 slow start   ← 19s: 3초 동안 아무도 안 들어왔다
```

**왜 이런 결과인가**

- 10개가 세 부류로 갈린다: Tomcat이 처리(`connections=2/2`) 2개 · 커널 대기열(`qlen 2`) 2개 · **아무 데도 못 들어간 6개**.
- 못 들어간 6개는 `Connection refused`가 아니라 **Timeout**이다. macOS는 대기열이 차면 SYN을 **조용히 버린다**(응답도 거절도 안 함). 클라이언트는 SYN을 재전송하며 기다리다 3초에 포기했다.
- 타임아웃이 없으면 재전송하다 결국 들어가지만, 재전송 간격이 점점 벌어져서 **서버가 비어도 3초를 놀렸다**(16s → 19s). 커널 대기열이 넘치면 지연이 "조금"이 아니라 초 단위로 튄다.
- `connections=2/2` — 한도에 닿으면 ③의 "+1"이 없다. Acceptor가 세 번째 자리를 잡으려다 막혀서다.

`Ctrl+C`로 끈다.

---

## ⑤ 느린 클라이언트와 nginx

**무엇을 확인하나** — 본문을 느리게 보내는 클라이언트가 Tomcat 스레드를 얼마나 잡아 두는가, nginx가 그걸 어떻게 막는가. 덤으로 nginx의 나머지 역할 3가지.

### 5-1. nginx 없이

터미널 A:

```bash
./gradlew bootRun --args='--spring.profiles.active=threads'
```

터미널 B — 느린 본문 2개(1초에 1바이트, 10바이트)를 먼저 보내고, 1.5초 뒤 빠른 요청 하나:

```bash
python3 docs/notes/thread-model/slowclient.py body & python3 docs/notes/thread-model/slowclient.py body & sleep 1.5; curl -s -o /dev/null -w "[fast] %{time_total}s\n" 'localhost:8081/threads/slow?ms=0'
```

```text
[fast] 8.621006s
[slow-body] 10.0s 후 응답: read 10 bytes in 10032ms
[slow-body] 10.0s 후 응답: read 10 bytes in 10032ms
```

터미널 A:

```text
upload start (본문 읽는 중) on http-nio-8081-exec-2
upload start (본문 읽는 중) on http-nio-8081-exec-1
[pool] busy=2/2  queued=0  connections=3/8192
[pool] busy=2/2  queued=1  connections=4/8192          ← 빠른 요청이 큐에서 대기
upload end   10 bytes, 본문 읽기에 10032ms 묶여 있었음
upload end   10 bytes, 본문 읽기에 10032ms 묶여 있었음
slow   start  0ms  on http-nio-8081-exec-1             ← 이제야 빠른 요청 처리
```

같은 실험을 **헤더**를 느리게 보내는 클라이언트로:

```bash
python3 docs/notes/thread-model/slowclient.py header & python3 docs/notes/thread-model/slowclient.py header & sleep 1.5; curl -s -o /dev/null -w "[fast] %{time_total}s\n" 'localhost:8081/threads/slow?ms=0'
```

```text
[fast] 0.002789s
[slow-header] 9.0s 후 응답: slept 0ms on http-nio-8081-exec-1
[slow-header] 9.0s 후 응답: slept 0ms on http-nio-8081-exec-2
```

헤더 단계는 Tomcat의 Poller가 워커 없이 들고 있어서 빠른 요청이 바로 처리된다. **본문 단계는 컨트롤러가 읽기 시작한 뒤라 워커가 묶인다.**

> **덤 — 가상 스레드라면?** `--spring.threads.virtual.enabled=true`로 띄우고 느린 _본문_ 실험을 다시 하면 `[fast] 0.002310s` —
> 본문을 기다리는 동안 가상 스레드가 캐리어에서 내려오니 OS 스레드가 묶이지 않는다(업로드 자체는 여전히 `10056ms`).
> 그래도 연결 · 메모리는 계속 쥐고 있고, nginx의 나머지 역할(정적 파일 · 로드밸런싱 · SSL)은 그대로 필요하다.

터미널 A는 `Ctrl+C`.

### 5-2. nginx 띄우기 (OrbStack)

OrbStack이 꺼져 있으면 켠다.

```bash
orb start
```

Spring 앱 두 개를 띄운다(로드밸런싱용). 터미널 A, 그리고 터미널 C(새로):

```bash
./gradlew bootRun --args='--spring.profiles.active=threads'
```

```bash
./gradlew bootRun --args='--spring.profiles.active=threads --server.port=8083'
```

> 두 번째 `bootRun`이 Gradle 잠금으로 기다리면 jar로 띄운다:
> `./gradlew -q bootJar` 후 `~/.sdkman/candidates/java/21.0.10-amzn/bin/java -jar build/libs/demo-0.0.1-SNAPSHOT.jar --spring.profiles.active=threads --server.port=8083`

터미널 B — nginx 컨테이너(처음 한 번 `nginx:alpine` 이미지를 받고, self-signed 인증서를 만든다):

```bash
docs/notes/thread-model/nginx/run-nginx.sh
```

```text
nginx: http://localhost:8090  https://localhost:8443
```

설정은 [nginx/nginx.conf](nginx/nginx.conf) — 역할별로 주석을 달아 두었다.

### 5-3. 느린 클라이언트를 nginx 경유로

5-1과 똑같이, 포트만 8090:

```bash
python3 docs/notes/thread-model/slowclient.py body 8090 & python3 docs/notes/thread-model/slowclient.py body 8090 & sleep 1.5; curl -s -o /dev/null -w "[fast] %{time_total}s\n" 'localhost:8090/threads/slow?ms=0'
```

```text
[fast] 0.005460s
[slow-body] 10.1s 후 응답: read 10 bytes in 1ms
[slow-body] 10.1s 후 응답: read 10 bytes in 2ms
```

Spring 로그(8081 · 8083에 하나씩 갔다):

```text
23:17:39.221 [nio-8081-exec-2] slow   start  0ms  on http-nio-8081-exec-2      ← 빠른 요청 즉시
23:17:47.869 [nio-8081-exec-1] upload start (본문 읽는 중) on http-nio-8081-exec-1
23:17:47.870 [nio-8081-exec-1] upload end   10 bytes, 본문 읽기에 1ms 묶여 있었음
23:17:47.873 [nio-8083-exec-1] upload start (본문 읽는 중) on http-nio-8083-exec-1
23:17:47.875 [nio-8083-exec-1] upload end   10 bytes, 본문 읽기에 2ms 묶여 있었음
```

업로드 요청은 10초 뒤에야 Tomcat에 **도착**했다 — nginx가 본문을 다 받을 때까지 쥐고 있었다(`proxy_request_buffering on`).

### 5-4. 나머지 역할 3가지

**로드밸런싱** — 번갈아 간다:

```bash
seq 4 | xargs -I{} curl -s localhost:8090/threads/whoami
```

```text
instance=:8081  tomcatSaw=http://localhost  remoteAddr=127.0.0.1  X-Forwarded-For=192.168.215.1  X-Forwarded-Proto=http
instance=:8083  tomcatSaw=http://localhost  remoteAddr=127.0.0.1  X-Forwarded-For=192.168.215.1  X-Forwarded-Proto=http
instance=:8081  tomcatSaw=http://localhost  remoteAddr=127.0.0.1  X-Forwarded-For=192.168.215.1  X-Forwarded-Proto=http
instance=:8083  tomcatSaw=http://localhost  remoteAddr=127.0.0.1  X-Forwarded-For=192.168.215.1  X-Forwarded-Proto=http
```

`remoteAddr`는 nginx(컨테이너 → 호스트)라 127.0.0.1, 진짜 클라이언트 주소는 `X-Forwarded-For`로 온다. 처리량 차이:

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=2000' 8
```

```text
요청 8개 동시 발사 → 성공 8, 실패 0, 전체 8.1s
  ≈  2s    2  ██
  ≈  4s    2  ██
  ≈  6s    2  ██
  ≈  8s    2  ██
```

```bash
docs/notes/thread-model/load.sh 'localhost:8090/threads/slow?ms=2000' 8
```

```text
요청 8개 동시 발사 → 성공 8, 실패 0, 전체 4.1s
  ≈  2s    4  ████
  ≈  4s    4  ████
```

**SSL 종료** — https로 보내도 Tomcat은 http로 받는다:

```bash
curl -sk https://localhost:8443/threads/whoami
```

```text
instance=:8081  tomcatSaw=http://localhost  remoteAddr=127.0.0.1  X-Forwarded-For=192.168.215.1  X-Forwarded-Proto=https
```

```bash
curl -skv https://localhost:8443/threads/whoami 2>&1 | grep -E 'SSL connection|subject:|Server:'
```

```text
* SSL connection using TLSv1.3 / AEAD-AES256-GCM-SHA384 / [blank] / UNDEF
*  subject: CN=localhost
< Server: nginx/1.31.10
```

**정적 파일** — Tomcat까지 안 간다:

```bash
curl -si localhost:8090/static/hello.txt
```

```text
HTTP/1.1 200 OK
Server: nginx/1.31.10
…
static file served by nginx — Tomcat 은 이 요청을 모른다
```

이때 터미널 A · C의 Spring 로그에는 아무것도 안 찍힌다.

**왜 이런 결과인가**

- 느린 클라이언트는 Tomcat 입장에서 "스레드를 10초 쥐고 놓지 않는 요청"이다. 워커 200개라도 느린 업로드 200개면 서버가 멈춘다. nginx는 이벤트 루프라 느린 연결 수천 개를 들고 있어도 비용이 거의 없다.
- 로드밸런싱은 결국 **워커 수를 더한 것**이라 2+2 = 4씩 처리 → 시간이 절반.
- SSL 종료로 Tomcat은 인증서 · 암호화를 몰라도 된다. 대신 원래 https였다는 걸 `X-Forwarded-Proto`로 알려 줘야 리다이렉트 URL 등이 맞게 나온다(Spring은 `server.forward-headers-strategy=native`로 이 헤더를 반영).

정리: `docker rm -f thread-nginx`, 두 앱은 `Ctrl+C`.

---

## ⑥ MVC · 가상 스레드 · WebFlux 비교

**무엇을 확인하나** — 같은 "1초 기다렸다 응답" 100개 동시를 여섯 가지 방식으로 돌려 **시간**과 **OS 스레드 수**를 비교한다.

각 방식마다 같은 3단계를 반복한다.

1. 터미널 A에서 서버를 띄운다
2. 터미널 B에서 부하를 걸면서 0.7초 뒤 스레드 덤프를 뜬다
3. 끝난 뒤 `/stats`로 peak 스레드 수를 본다

### 6-1. MVC — Tomcat 워커 200개 (기본값)

```bash
./gradlew bootRun --args='--spring.profiles.active=threads --server.tomcat.threads.max=200'
```

```bash
curl -s 'localhost:8081/threads/stats?reset=true' > /dev/null; docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=1000' 100 & sleep 0.7; ~/.sdkman/candidates/java/21.0.10-amzn/bin/jstack $(lsof -tiTCP:8081 -sTCP:LISTEN) | grep '^"' | sed -E 's/^"([^"]*)".*/\1/; s/[0-9]+$/*/' | sort | uniq -c | sort -rn | head -3
```

```text
 100 http-nio-8081-exec-*
   8 GC Thread#*
   2 G1 Conc#*
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 1.4s
  ≈  1s  100  ████████████████████████████████████████████████████████████████████████████████████████████████████
```

```bash
curl -s localhost:8081/threads/stats
```

```text
platformThreads=116 peak=116
  …
  http-nio-8081-exec-*               100
```

### 6-2. MVC — 워커 20개

```bash
./gradlew bootRun --args='--spring.profiles.active=threads --server.tomcat.threads.max=20'
```

같은 부하 명령:

```text
  20 http-nio-8081-exec-*
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 5.2s
  ≈  1s   20  ████████████████████
  ≈  2s   20  ████████████████████
  ≈  3s   20  ████████████████████
  ≈  4s   20  ████████████████████
  ≈  5s   20  ████████████████████
```

`platformThreads=35 peak=36`. (워커 2개인 기본 `threads` 프로필로 돌리면 2씩 50파도, **50.6s**.)

### 6-3. MVC — 가상 스레드

```bash
./gradlew bootRun --args='--spring.profiles.active=threads --spring.threads.virtual.enabled=true'
```

같은 부하 명령:

```text
   8 GC Thread#*
   7 ForkJoinPool-1-worker-*
   2 G1 Conc#*
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 1.4s
  ≈  1s  100  ████████████████████████████████████████████████████████████████████████████████████████████████████
```

`platformThreads=25 peak=25`. 캐리어 수(5~8)는 실행마다 다르다. jstack에 `http-nio-*-exec`가 하나도 없고 캐리어 `ForkJoinPool-1-worker-*`만 보인다. 서버 로그:

```text
slow   start  1000ms  on VirtualThread[#258,tomcat-handler-206]/runnable@ForkJoinPool-1-worker-3
```

**가상 스레드는 jstack에 안 나온다** — `jcmd`로 본다(요청이 도는 3초 동안 덤프):

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/slow?ms=3000' 100 > /dev/null & sleep 1; ~/.sdkman/candidates/java/21.0.10-amzn/bin/jcmd $(lsof -tiTCP:8081 -sTCP:LISTEN) Thread.dump_to_file -format=text /tmp/vt-dump.txt; grep -c '" virtual' /tmp/vt-dump.txt
```

```text
47954:
Created /tmp/vt-dump.txt
100
```

```bash
grep -m1 -A6 '" virtual' /tmp/vt-dump.txt
```

```text
#256 "tomcat-handler-204" virtual
      java.base/java.lang.VirtualThread.parkNanos(VirtualThread.java:635)
      java.base/java.lang.VirtualThread.sleepNanos(VirtualThread.java:807)
      java.base/java.lang.Thread.sleep(Thread.java:507)
      com.example.demo.notes.threads.web.SlowController.slow(SlowController.java:36)
      …
```

(파일이 이미 있으면 `jcmd`가 덮어쓰지 않으니 다시 뜰 땐 `rm /tmp/vt-dump.txt` 먼저.)

### 6-4. WebFlux — 세 가지 방식

MVC 앱을 끄고, 터미널 A:

```bash
./gradlew bootRunReactive
```

```text
The following 1 profile is active: "reactive"
Netty started on port 8082 (http)
Started ReactiveThreadsApplication in 2.347 seconds
```

`Tomcat`이 아니라 **`Netty started`** 가 나와야 한다. 스레드가 바뀌는 것부터 보자:

```bash
curl -s 'localhost:8082/reactive/delay?ms=500'
```

```text
delayed 500ms (accepted on reactor-http-nio-4, resumed on parallel-1)
```

부하 명령은 MVC와 같고 포트 · 경로만 바꾼다(`/reactive/stats`, `/reactive/{delay|blocking|offload}`):

```bash
curl -s 'localhost:8082/reactive/stats?reset=true' > /dev/null; docs/notes/thread-model/load.sh 'localhost:8082/reactive/delay?ms=1000' 100 & sleep 0.7; ~/.sdkman/candidates/java/21.0.10-amzn/bin/jstack $(lsof -tiTCP:8082 -sTCP:LISTEN) | grep '^"' | sed -E 's/^"([^"]*)".*/\1/; s/[0-9]+$/*/' | sort | uniq -c | sort -rn | head -3
```

**delay** (논블로킹 `Mono.delay`):

```text
   8 reactor-http-nio-*
   8 parallel-*
   8 GC Thread#*
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 1.5s
  ≈  1s  100  ████████████████████████████████████████████████████████████████████████████████████████████████████
```

`platformThreads=26`, 덤프에서 `Thread.sleep` 중인 스레드 **0개**.

**blocking** (이벤트 루프에서 `Thread.sleep`) — 경로를 `/reactive/blocking`으로:

```text
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 13.2s
  ≈  1s    4  ████
  ≈  2s    8  ████████
  ≈  3s    8  ████████
  …                        (8씩 계속)
  ≈ 13s    8  ████████
```

**offload** (`subscribeOn(Schedulers.boundedElastic())`) — 경로를 `/reactive/offload`로:

```text
  80 boundedElastic-*
   8 reactor-http-nio-*
   8 parallel-*
요청 100개 동시 발사 → 성공 100, 실패 0, 전체 2.1s
  ≈  1s   80  ████████████████████████████████████████████████████████████████████████████████
  ≈  2s   20  ████████████████████
```

`platformThreads=105 peak=105`.

### 한눈에

| 방식                       | 전체  | 모양       | OS 스레드 | 1초 동안 잠든 스레드 |
| -------------------------- | ----- | ---------- | --------- | -------------------- |
| MVC 워커 200               | 1.4s  | 100        | 116       | 100                  |
| MVC 워커 20                | 5.2s  | 20 × 5     | 35        | 20                   |
| MVC 워커 2                 | 50.6s | 2 × 50     | 16        | 2                    |
| MVC + 가상 스레드          | 1.4s  | 100        | 25        | 0 (캐리어 7)         |
| WebFlux delay              | 1.5s  | 100        | 26        | 0                    |
| WebFlux 이벤트 루프 블로킹 | 13.2s | 4 → 8 × 12 | 26        | 8 (루프 전부)        |
| WebFlux boundedElastic     | 2.1s  | 80 → 20    | 105       | 80                   |

**왜 이런 결과인가**

- MVC는 "동시에 기다리는 요청 수 = 필요한 스레드 수". 모자라면 계단이 생긴다.
- 가상 스레드와 WebFlux delay는 기다리는 동안 OS 스레드를 놓아 주니 요청 100개에도 OS 스레드가 늘지 않는다. 둘의 차이는 **코드 모양**(평범한 블로킹 코드 vs `Mono` 체인)뿐이다.
- WebFlux의 이벤트 루프는 코어 수(8)만큼이라, 거기서 블로킹하면 **워커 8개짜리 Tomcat**이 된다. 첫 파도가 4인 건 루프 스레드가 연결이 올 때 하나씩 만들어지기 때문.
- `boundedElastic` 상한은 코어 × 10 = 80. 블로킹 코드의 탈출구지만 스레드 풀로 되돌아간 것이다.

---

## ⑦ 가상 스레드 pinning

**무엇을 확인하나** — JDK 21에서 `synchronized` 안에서 블로킹하면 가상 스레드가 캐리어에서 못 내린다.

`-Djdk.tracePinnedThreads=short`를 주려고 jar로 띄운다. 터미널 A:

```bash
./gradlew -q bootJar
```

```bash
~/.sdkman/candidates/java/21.0.10-amzn/bin/java -Djdk.tracePinnedThreads=short -jar build/libs/demo-0.0.1-SNAPSHOT.jar --spring.profiles.active=threads --spring.threads.virtual.enabled=true
```

터미널 B — `synchronized`(요청마다 **다른** 락 객체라 서로 기다릴 이유가 없다):

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/pinned?ms=1000' 20
```

```text
요청 20개 동시 발사 → 성공 20, 실패 0, 전체 3.1s
  ≈  1s    8  ████████
  ≈  2s    8  ████████
  ≈  3s    4  ████
```

`ReentrantLock`으로 같은 일:

```bash
docs/notes/thread-model/load.sh 'localhost:8081/threads/locked?ms=1000' 20
```

```text
요청 20개 동시 발사 → 성공 20, 실패 0, 전체 1.1s
  ≈  1s   20  ████████████████████
```

터미널 A에 범인이 찍혀 있다:

```text
VirtualThread[#47,tomcat-handler-2]/runnable@ForkJoinPool-1-worker-4 reason:MONITOR
    com.example.demo.notes.threads.web.SlowController.pinned(SlowController.java:49) <== monitors:1
```

pinned 요청이 탄 캐리어를 세 보면 `ForkJoinPool-1-worker-1` ~ `-8`, 딱 8개다.

**왜 이런 결과인가**

- 락 경쟁이 없는데 8개씩 줄을 선다 → 가상 스레드가 `sleep` 동안 캐리어를 놓지 못해서(pinning). 캐리어 = 코어 수 = 8.
- `ReentrantLock`은 JDK가 가상 스레드를 알고 만든 락이라 기다리는 동안 unmount된다.
- JDK 24부터(JEP 491)는 `synchronized`도 pinning이 없다. 이 프로젝트는 21이라 재현된다.

`Ctrl+C`로 끈다.

---

## 정리

```bash
lsof -nP -iTCP:8081,8082,8083 -sTCP:LISTEN
```

아무것도 안 나오면 다 꺼진 것. 남아 있으면 해당 터미널에서 `Ctrl+C`(또는 `kill <PID>`). 8080은 평소 앱이니 건드리지 않는다.

```bash
docker rm -f thread-nginx
```

OrbStack 자체를 끄려면 `orb stop`. 받은 `nginx:alpine` 이미지(약 20MB)를 지우려면 `docker rmi nginx:alpine`.

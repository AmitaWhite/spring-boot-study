# TCP 연결이 느릴 때 — Nagle · TIME_WAIT · accept 대기열 (Linux 컨테이너)

> **심화 노트** — [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)(연결은 비싸다)에서 갈라졌다. 그 절이 맥에서 하지 못한 두 가지(Linux에서 재기, 포트를 실제로 바닥내기)를 하고, 작은 쓰기 두 번이 느려지는 장면을 더한다. 1년 차 추천 경로에는 없다. 그 절을 읽고, 궁금할 때 펼친다.

요청을 "머리 100바이트 + 몸 100바이트"로 나눠 소켓에 `write`를 두 번 한다. 같은 기계 안의 연결이다. 한 번 주고받는 데 몇 ms 걸릴까?
외부 서버를 부를 때마다 연결을 새로 열고 닫는다. 초당 몇 번까지 될까? 무엇이 먼저 바닥날까?
서버가 바빠서 연결을 꺼내 가지(`accept`) 못하는 사이에 새 연결이 오면, 클라이언트는 바로 `Connection refused`를 받을까?
그러다 서버에 자리가 나면, 기다리던 연결은 그 순간 들어갈까?

모두 TCP 연결을 맺고, 주고받고, 끊는 단계에서 **커널이 정한 타이머와 한도** 때문에 생기는 일이다. 부모 노트는 맥에서 쟀다. 이 노트는 운영 서버처럼 **Linux**에서 잰다. 맥 위의 Linux 컨테이너 안에서 서버와 클라이언트를 같이 띄운다.

실무와의 거리: 소켓 코드를 직접 짤 일은 드물다. 가져갈 것은 셋이다. 응답 시간이 **특정 값 근처에 계단처럼** 몰리면 무엇을 의심할지([2절](#2-작은-쓰기-두-번이면-왕복은-몇-ms일까)). 클라이언트 객체 재사용 · 커넥션 풀이 왜 필요한지를 포트 수로 계산하는 법([3절](#3-요청마다-새-연결을-열면)). connect 타임아웃이 없을 때 스레드가 얼마나 붙잡히는지([4절](#4-서버가-accept를-미루면)).

예제는 DB나 테이블 없이 작은 자바 프로그램 넷이다. 모두 한 JVM 안에 서버 소켓과 클라이언트 소켓을 같이 띄운다. `Nagle`(2절, 200바이트 요청을 200번 왕복) · `Churn`(3절, 1바이트 요청을 n번) · `PerDest`(3-4, 목적지 둘에 번갈아 연결) · `Backlog`(4절, accept를 미루는 서버에 차례로 연결)이다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/tcp`](../../../src/tcp/java/com/example/demo/notes/tcp/README.md). 용어가 막히면 [용어집 네트워크](../basics/glossary.md#네트워크)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) **(가장 중요)** — keep-alive, TIME_WAIT, 임시 포트, 맥에서 잰 30초. 이 노트의 부모다
> - [기초 04의 5절 백로그](../basics/04-network.md#5-백로그--서버가-아직-못-받은-연결) — [4절 서버가 accept를 미루면](#4-서버가-accept를-미루면)의 accept 대기열
> - [스레드 모델 5절](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일) — 맥에서 accept 대기열이 찼을 때. [4절](#4-서버가-accept를-미루면)에서 비교한다

환경: 맥(Intel i5-8259U) 위의 OrbStack(맥에서 Linux 컨테이너를 띄우는 도구), Linux 커널 7.2.12, 이미지 `eclipse-temurin:21-jdk`. 맥에서 바로 돌린 비교(`tcpLocal`)는 레포 툴체인 JDK 21이다. 2026-12-24에 쟀다. 주 측정은 **세 번씩** 돌렸고, 오래 걸리는 몇 개는 한 번이다(표마다 적는다). 검토자가 따로 돌린 확인 실험은 "검토자 실험"이라고 적는다([review.md](review.md)). 모두 같은 기계 안(루프백) 연결이라 왕복 시간이 거의 0이다. 실제 네트워크에서는 여기에 왕복 시간이 더해진다.

## 목차

1. [왜 Linux 컨테이너에서 재나](#1-왜-linux-컨테이너에서-재나)
2. [작은 쓰기 두 번이면 왕복은 몇 ms일까](#2-작은-쓰기-두-번이면-왕복은-몇-ms일까)
3. [요청마다 새 연결을 열면](#3-요청마다-새-연결을-열면)
4. [서버가 accept를 미루면](#4-서버가-accept를-미루면)
5. [할 수 있다 · PR에서 물어볼 것](#5-할-수-있다--pr에서-물어볼-것)
6. [핵심 정리 · 지금은 건너뛰어도 되는 것](#6-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 왜 Linux 컨테이너에서 재나

이유는 둘이다.

**타이머가 다르다.** TCP의 시간 값은 운영체제마다 다르다. 부모 노트의 숫자는 맥의 값이다. 끊은 연결이 남는 TIME_WAIT만 해도 macOS에서 30초였다(부모 5절 연결은 비싸다). 서버가 실제로 도는 곳은 대개 Linux다.

**바닥내도 안전하다.** 부모 노트는 **임시 포트**(ephemeral port, 클라이언트가 연결마다 OS에서 빌리는 포트, [3-3 포트 범위를 1,000개로 줄이면](#3-3-포트-범위를-1000개로-줄이면))를 실제로 바닥내지 않았다. 맥 **전체의** 바깥 연결이 30초 동안 막히기 때문이다([부모 5절 TIME_WAIT](../resilience/concept.md#time_wait--끊은-연결의-흔적)). 컨테이너는 다르다. 컨테이너마다 **네트워크 공간**(network namespace, 줄여서 netns)이 따로 있다. netns는 루프백 주소 · 포트 · TCP 설정을 자기 것으로 따로 가진 칸이다([man 7 network_namespaces](https://man7.org/linux/man-pages/man7/network_namespaces.7.html)). 그 안에서 포트를 다 써도 맥의 다른 프로그램은 모른다. `docker run --sysctl`로 바꾼 커널 설정도 그 컨테이너 안에서만 산다([Docker `docker container run` 문서](https://docs.docker.com/reference/cli/docker/container/run/) "Configure namespaced kernel parameters").

실험은 이렇게 돈다.

```text
맥
└─ 컨테이너 (eclipse-temurin:21-jdk, 끝나면 지운다)
   ├─ 서버 소켓 127.0.0.1:9090 ◀─┐
   └─ 클라이언트 소켓 ───────────┘  같은 JVM, 같은 netns
      포트는 컨테이너 밖으로 열지 않는다
```

`./gradlew -q tcpLab -Pmain=…`이 컴파일한 클래스를 읽기 전용으로 붙여 컨테이너를 띄운다. `tcpLocal`은 같은 코드를 맥에서 바로 돌린다. 쓰는 커널 설정값은 나오는 절에서 하나씩 꺼낸다. 전부 모은 표는 [runbook "환경값"](runbook.md#환경값)에 있다.

명령을 처음 친다면 [runbook "준비"](runbook.md#준비)부터 본다. Docker가 켜져 있고 이미지가 받아져 있어야 한다.

---

## 2. 작은 쓰기 두 번이면 왕복은 몇 ms일까

클라이언트가 요청을 머리 100바이트와 몸 100바이트로 나눠 **`write`를 두 번** 하고, 1바이트 답을 기다린다. 서버는 200바이트를 다 받아야 답한다. 머리만 보고는 답할 수 없는 서버다. 이것을 200번 되풀이해 한 번 왕복의 시간을 잰다(`Nagle.java`, 줄였다).

```java
// Nagle.java · main() · 일부(줄임)
for (int i = 0; i < 200; i++) {
    long s = System.nanoTime();
    if (mode.equals("one")) {
        out.write(both);          // 200바이트를 한 번에
    } else {
        out.write(head);          // 100바이트
        out.write(body);          // 100바이트
    }
    out.flush();
    in.read();                    // 1바이트 답
    t[i] = System.nanoTime() - s;
}
```

| 모드       | 하는 일                                                 |
| ---------- | ------------------------------------------------------- |
| `split`    | `write` 두 번. 소켓 설정은 기본값                       |
| `nodelay`  | `write` 두 번 + `setTcpNoDelay(true)`                   |
| `one`      | 머리와 몸을 한 배열로 합쳐 `write` 한 번                |
| `buffered` | `BufferedOutputStream`에 `write` 두 번, `flush()` 한 번 |

**실험 준비** — 명령 한 줄이 컨테이너 하나다. 모드는 `-Pargs`로 고른다. 서버는 같은 JVM의 스레드 하나이고, 클라이언트와 연결 하나로 200번 주고받는다. 예열 없이 첫 왕복부터 다 센다. Linux 쪽은 모드마다 세 번씩 돌렸다. 맥 쪽은 아래 마지막 줄처럼 `tcpLocal`로 `split` · `nodelay` · `one`을 돌렸다([runbook ① 작은 쓰기 두 번 — Nagle](runbook.md#-작은-쓰기-두-번--nagle)).

**출력 읽는 법** — 명령마다 한 줄이 찍힌다. `모드  왕복 200번  p50 …ms  p90 …ms  최대 …ms` 모양이다. p50 · p90은 200번을 줄 세운 101번째 · 181번째 값, 최대는 가장 느린 한 번이다. 다른 실험의 출력 모양은 그 절에서 한 줄로 밝힌다.

> **예측.** Linux 컨테이너에서 왕복 시간의 중앙값(p50, 200번을 줄 세운 가운데 값)은 어디쯤일까? 가. 넷 다 0.1ms 안쪽(같은 기계 안이니까) 나. `split` · `buffered`만 1ms 안팎(둘 다 `write`가 두 번이니까) 다. `split`만 수십 ms 라. `split` · `buffered` 둘 다 수십 ms. 맥과 Linux 중 어느 쪽이 느릴까?

```bash
# build.gradle tcpLab · tcpLocal → Nagle.java · main()
./gradlew -q tcpLab -Pmain=Nagle -Pargs=split
./gradlew -q tcpLab -Pmain=Nagle -Pargs=nodelay
./gradlew -q tcpLab -Pmain=Nagle -Pargs=one
./gradlew -q tcpLab -Pmain=Nagle -Pargs=buffered
./gradlew -q tcpLocal -Pmain=Nagle -Pargs=split
```

<details>
<summary>답 펼치기</summary>

1회차 Linux `split`의 출력 그대로다.

```text
split    왕복 200번  p50  41.70ms  p90  42.99ms  최대  44.06ms
```

세 번씩 돌린 p50을 모으면 이렇다(단위 ms). `buffered`는 나중에 따로 세 번 쟀다(runbook ①).

| 모드       | Linux 컨테이너            | 맥                 |
| ---------- | ------------------------- | ------------------ |
| `split`    | **41.70 · 41.62 · 41.75** | 0.09 · 0.05 · 0.05 |
| `nodelay`  | 0.04 · 0.04 · 0.04        | 0.06 · 0.11 · 0.07 |
| `one`      | 0.03 · 0.03 · 0.03        | 0.05 · 0.05 · 0.05 |
| `buffered` | 0.04 · 0.03 · 0.04        | (재지 않음)        |

Linux의 `split`만 **41.6 ~ 41.8ms**다. 나머지보다 1,000배 넘게 느리다. 가끔 느린 게 아니라 **매번** 느리다. 검토자가 200번을 하나하나 찍어 보니(검토자 실험, 3회) 첫 왕복만 0.2 ~ 0.4ms였고, 나머지 199번은 모두 40.5ms 이상이었다. p90(200번 중 느린 쪽 10%가 시작되는 값)은 42.73 ~ 42.99ms다.

`buffered`도 `write`를 두 번 하지만 빠르다. 버퍼가 두 조각을 모아 두었다가 `flush()` 때 한 번에 내보내기 때문이다.

같은 `split`이 이 맥 루프백에서는 0.05 ~ 0.09ms였다(세 번). 이유는 확인하지 못했다. 그래서 이 노트의 숫자는 Linux에서 잰다(1절 "타이머가 다르다").

</details>

### 2-1. 무엇이 무엇을 기다렸나

먼저 단어 셋.

- **ACK**(acknowledgment): "여기까지 받았다"는 확인 신호다. 보낸 쪽은 ACK를 받아야 그 데이터가 도착했다고 안다.
- **Nagle 알고리즘**: 보낸 쪽의 규칙이다. 앞서 보낸 데이터의 ACK가 아직 안 왔으면, 작은 조각은 바로 보내지 않고 **ACK가 올 때까지 모아 둔다.** 몇 바이트짜리 패킷이 네트워크를 뒤덮지 않게 하려고 만들었다([RFC 9293 3.7.4절](https://www.rfc-editor.org/rfc/rfc9293#section-3.7.4)). 소켓의 기본값은 켜짐이다([man 7 tcp](https://man7.org/linux/man-pages/man7/tcp.7.html) `TCP_NODELAY`).
- **지연 ACK**(delayed ACK): 받은 쪽의 규칙이다. ACK를 바로 보내지 않고 잠깐 미룬다. 곧 보낼 답 데이터가 있으면 거기에 ACK를 얹어 패킷 하나를 아끼려는 것이다([RFC 9293 3.8.6.3절](https://www.rfc-editor.org/rfc/rfc9293#section-3.8.6.3)). Linux에서 이 미룸은 최소 40ms다([`TCP_DELACK_MIN`](https://github.com/torvalds/linux/blob/v7.2/include/net/tcp.h#L154) = `HZ/25`).

둘이 만나면 이렇게 된다.

```text
클라이언트                        서버
write(머리) ───────────────────▶ 100바이트 받음. 답 못 함
write(몸)                        보낼 답이 없으니 ACK를 미룬다
  머리의 ACK가 아직 없다            (지연 ACK)
  → Nagle이 몸을 붙잡는다
              …… 서로 기다린다 ……
            ◀──────────────── ACK  미룸 타이머가 울림 (약 40ms)
몸 ────────────────────────────▶ 200바이트 다 모임
            ◀──────────────── 답 1바이트 (ACK도 같이 실린다)
```

첫 `write`는 바로 나간다. 앞에 ACK를 기다리는 데이터가 없기 때문이다. 둘째 `write`는 Nagle이 붙잡는다. 서버는 머리만으로는 답할 수 없으니 실어 보낼 답이 없고, 그래서 ACK를 타이머가 울릴 때까지 미룬다. **서로 상대가 먼저 움직이기를 기다리다가**, 서버의 40ms 타이머가 끝을 낸다. 맨 아래 값이 40.5ms에 붙어 있는 것이 그 타이머다.

고치는 길은 셋이다. 표의 나머지 세 줄이 그것이다.

| 고치는 법                        | 왜 풀리나                                                 |
| -------------------------------- | --------------------------------------------------------- |
| 한 배열로 합쳐 쓴다 (`one`)      | 200바이트가 한 번에 간다. 서버가 바로 답하고 ACK를 얹는다 |
| 버퍼에 모아 한 번에 (`buffered`) | 코드는 두 번 쓰지만 소켓에는 `flush()` 때 한 번 나간다    |
| `TCP_NODELAY` 켜기 (`nodelay`)   | Nagle을 끈다. 둘째 `write`도 바로 나간다                  |

먼저 고를 것은 **한 번에 쓰기**(`one` · `buffered`)다. 쓰기 횟수 자체가 줄어서 시스템 호출도 준다.

### 2-2. 실무에서는 어디서 만나나

이 장면이 생기려면 조건이 셋 다 맞아야 한다. 작은 쓰기를 **연달아** 하고, `TCP_NODELAY`가 꺼져 있고, 상대가 **다 받아야** 답한다.

- 맨 `java.net.Socket`은 `TCP_NODELAY`가 꺼져 있다([JDK 21 `StandardSocketOptions.TCP_NODELAY`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/StandardSocketOptions.html#TCP_NODELAY)). 노트의 `split`이 바로 그것이다.
- 검토자가 라이브러리 소스에서 찾아본 기본값은 모두 **켜짐**이었다(소스로 확인, 실행은 안 함). Tomcat 10.1.55([Tomcat 10.1 HTTP 커넥터 문서](https://tomcat.apache.org/tomcat-10.1-doc/config/http.html#Attributes_Standard%20Implementation_tcpNoDelay) `tcpNoDelay`), JDK `HttpURLConnection` · `java.net.http.HttpClient`, Apache HttpClient 5, Netty(NIO 채널), Lettuce, MySQL Connector/J, pgjdbc.
- 그래서 의심할 곳은 직접 만든 소켓 코드(길이 헤더를 `write`하고 본문을 따로 `write`하는 식)와, 누군가 `TCP_NODELAY`를 끈 설정이다.

단서는 숫자의 모양이다.

- 응답 시간이 요청 크기와 상관없이 **40ms 남짓에 계단처럼** 몰린다(Linux의 지연 ACK 타이머).
- 이 노트에서는 맥 **루프백**에서 이 계단이 안 보였다. 로컬에서 재현이 안 된다고 Nagle을 후보에서 지우지 않는다.

---

## 3. 요청마다 새 연결을 열면

짧은 요청(1바이트 보내고 1바이트 받기)을 n번 보낸다. 요청마다 연결을 새로 열고 닫는 `new`, 연결 하나로 n번 보내는 `keep`이 있다. 인자로 누가 먼저 닫을지(`client` · `server`)와 초당 요청 수도 고를 수 있다(`Churn.java`, 줄였다).

```java
// Churn.java · main() · 일부(줄임)
for (int i = 0; i < n; i++) {
    if (c == null) c = new Socket("127.0.0.1", 9090);
    c.getOutputStream().write(1);
    c.getInputStream().read();                // 1바이트 답
    if (!keep) {
        if (serverCloses) c.getInputStream().read(); // 서버가 닫기를 기다림
        c.close();
        c = null;
    }
}
```

끝나면 커널의 연결 목록(`/proc/net/tcp`, [man 5 proc_pid_net](https://man7.org/linux/man-pages/man5/proc_pid_net.5.html))에서 TIME_WAIT 상태인 소켓을 센다. 내 포트가 9090이면 서버 쪽, 아니면 클라이언트 쪽으로 나눈다. TIME_WAIT는 끊은 연결을 바로 지우지 않고 잠시 남겨 두는 상태다([RFC 9293 3.3.2절](https://www.rfc-editor.org/rfc/rfc9293#section-3.3.2), [부모 5절 TIME_WAIT](../resilience/concept.md#time_wait--끊은-연결의-흔적)).

**출력 읽는 법**(3절 공통) — `Churn`은 끝나면 요약 두세 줄을 찍는다. `요청 N번 성공 · 걸린 초 · 초당 N번 (방식, 누가 먼저 닫음)`, 예외로 멈췄으면 `멈춘 이유: 예외`, 그리고 `TIME_WAIT 소켓: 합계 (서버 쪽 · 클라이언트 쪽)`이다. TIME_WAIT는 요청을 다 보내고 0.2초 쉰 뒤 센다. runbook의 1 ~ 3회차 출력은 쪽을 나누기 전 코드라 합계만 찍혔다.

### 3-1. TIME_WAIT는 어느 쪽에 남나

**실험 준비** — 서버 소켓은 127.0.0.1:9090(대기열 4096)이다. 서버 스레드는 1바이트를 받을 때마다 1바이트로 답한다. `server`면 답한 뒤 서버가 먼저 닫는다. 명령 한 줄이 새 컨테이너라 TIME_WAIT 0개에서 시작한다. 세 명령을 차례로 돌린 것이 한 회차다.

> **예측.** 요청 20,000번을 보낸다. `new`와 `keep`은 초당 각각 몇 번쯤 될까(천 단위 · 만 단위 · 십만 단위)? `new`가 끝난 뒤 TIME_WAIT는 어디에 남을까? 가. 양쪽 모두 나. 늘 클라이언트 쪽 다. 먼저 닫은 쪽

```bash
# build.gradle tcpLab → Churn.java · main()
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new client'
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 new server'
./gradlew -q tcpLab -Pmain=Churn -Pargs='20000 keep'
```

<details>
<summary>답 펼치기</summary>

세 번 돌렸다([runbook ② 요청마다 새 연결 — 20,000번](runbook.md#-요청마다-새-연결--20000번)). 걸린 시간은 runbook에 있다.

| 방식                      | 초당            | TIME_WAIT                |
| ------------------------- | --------------- | ------------------------ |
| `new` · 클라이언트가 닫음 | 1.3만 안팎      | 14,119 · 14,122 · 14,163 |
| `new` · 서버가 닫음       | 1.8만 안팎      | 11,302 · 11,242 · 11,213 |
| `keep`                    | 10.8만 ~ 12.8만 | 1 · 1 · 1                |

어느 쪽에 남았는지는 지금 코드로 따로 세 번 쟀다(runbook ② 아래). 첫 회차 출력이다(괄호는 다음 줄로 내렸다).

```text
요청 20,000번 성공 · 1.52초 · 초당 13,183번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
TIME_WAIT 소켓: 14,125개 (서버 쪽 0 · 클라이언트 쪽 14,125)
요청 20,000번 성공 · 1.07초 · 초당 18,691번
  (요청마다 새 연결, 서버 먼저 닫음)
TIME_WAIT 소켓: 11,246개 (서버 쪽 11,246 · 클라이언트 쪽 0)
```

| 먼저 닫은 쪽 | 서버 쪽                  | 클라이언트 쪽            |
| ------------ | ------------------------ | ------------------------ |
| 클라이언트   | 0 · 0 · 0                | 14,125 · 14,122 · 14,199 |
| 서버         | 11,246 · 11,234 · 11,249 | 0 · 0 · 0                |

- **연결 하나로 보내면 8 ~ 10배 빠르다**(같은 회차끼리 나눈 값). 1바이트만 주고받으니, 차이는 거의 연결을 맺고 끊는 비용이다.
- **TIME_WAIT는 먼저 닫은 쪽에만 남는다.** 세 번 모두 반대쪽은 0이었다.
- 20,000번 열고 닫았는데 TIME_WAIT는 20,000개가 아니다. 이 컨테이너의 기본 설정은 루프백 연결에서 1초 지난 TIME_WAIT 포트를 새 연결에 다시 쓰기 때문이다. 자세한 것은 [3-4 천천히 보내면](#3-4-천천히-보내면-그리고-목적지가-둘이면)에서 본다.

</details>

### 3-2. TIME_WAIT는 언제 사라지나

> **예측.** 클라이언트가 먼저 닫는 연결 1,000개를 만들고, 10초마다 TIME_WAIT를 센다. 맥에서는 30 ~ 35초 사이에 한꺼번에 사라졌다(부모 5절). 이 Linux 컨테이너에서는 언제 0이 될까? 가. 30초 무렵(맥과 같다) 나. 60초 무렵 다. 2분 넘게 라. 하나씩 조금씩 줄어든다

**실험 준비** — 3절의 `Churn`에 넷째 인자(지켜볼 초)로 70을 준다. 1,000번을 최대한 빨리 열고 닫은 뒤, 요약 줄을 찍고 10초마다 TIME_WAIT를 다시 세어 `N초 뒤 TIME_WAIT` 줄을 덧붙인다. N은 첫 세기에서 지난 시간이다. 70초 남짓 걸린다.

```bash
# build.gradle tcpLab → Churn.java · main()
./gradlew -q tcpLab -Pmain=Churn -Pargs='1000 new client 70'
```

<details>
<summary>답 펼치기</summary>

한 번 돌렸다([runbook ③ TIME_WAIT 지켜보기](runbook.md#-time_wait-지켜보기)). 앞의 요약 줄은 빼고 `N초 뒤` 줄만 옮겼다.

```text
   10초 뒤 TIME_WAIT: 1,000개
   20초 뒤 TIME_WAIT: 1,000개
   30초 뒤 TIME_WAIT: 1,000개
   40초 뒤 TIME_WAIT: 1,000개
   50초 뒤 TIME_WAIT: 1,000개
   60초 뒤 TIME_WAIT: 1,000개
   70초 뒤 TIME_WAIT: 0개
```

**60 ~ 70초 사이**에 한꺼번에 사라졌다. [기초 04 4-3 연결 끊기와 TIME_WAIT](../basics/04-network.md#4-3-연결-끊기와-time_wait)의 "Linux 60초"와 맞는다. 맥의 두 배다.

</details>

### 3-3. 포트 범위를 1,000개로 줄이면

클라이언트가 연결을 열 때 쓰는 포트는 OS가 **임시 포트** 범위에서 하나씩 빌려준다. 이 컨테이너의 범위는 `32768 ~ 60999`, **28,232개**다([`net.ipv4.ip_local_port_range`](https://docs.kernel.org/networking/ip-sysctl.html#ip-variables), 커널 기본값과 같다). 부모 5절의 맥은 16,384개였다.

범위를 `50000 ~ 50999`(1,000개)로 줄여 보자. 이 설정은 이 컨테이너 안에서만 바뀐다(1절 netns).

**실험 준비** — 3-1과 같은 `Churn`이다. 다른 것은 `-Psysctl`로 이 컨테이너의 임시 포트 범위를 1,000개로 줄인 것뿐이다. 클라이언트는 예외가 나면 그 자리에서 멈추고 `멈춘 이유:` 줄을 찍는다. 같은 범위로 `5000 keep`도 돌렸다([runbook ④ 포트 범위 1,000개](runbook.md#-포트-범위-1000개)).

> **예측.** 1,000개 범위로 5,000번을 최대한 빨리 보낸다. 클라이언트가 먼저 닫으면 어떻게 될까? 가. 5,000번 다 된다(포트가 풀리길 기다리느라 느려질 뿐) 나. 1,000번 언저리에서 예외로 멈춘다 다. 처음부터 안 된다. 서버가 먼저 닫으면?

```bash
# build.gradle tcpLab → Churn.java · main()
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new client' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='5000 new server' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
```

<details>
<summary>답 펼치기</summary>

세 번 모두 같았다(runbook ④). 1회차의 `5000 new client` 출력이다(괄호는 다음 줄로 내렸다).

```text
요청 1,000번 성공 · 0.16초 · 초당 6,098번
  (요청마다 새 연결, 클라이언트 먼저 닫음)
멈춘 이유: java.net.BindException: Cannot assign requested address
TIME_WAIT 소켓: 1,000개
```

| 먼저 닫은 쪽 | 성공         | TIME_WAIT            |
| ------------ | ------------ | -------------------- |
| 클라이언트   | **1,000번**  | 1,000개              |
| 서버         | 5,000번 모두 | 500개 (모두 서버 쪽) |
| (`keep`)     | 5,000번 모두 | 1개                  |

클라이언트가 먼저 닫으면 **정확히 1,000번째 뒤에** `BindException: Cannot assign requested address`로 멈췄다. 1,000번은 0.16 ~ 0.19초 만에 끝났다. 서서히 느려진 게 아니라 벽에 부딪혀 바로 실패했다.

- 예외 이름이 `BindException`이다. 코드는 `bind`를 부른 적이 없다. 연결을 열 때 커널이 빌려줄 포트를 못 찾아서 난 오류다([man 2 connect](https://man7.org/linux/man-pages/man2/connect.2.html#ERRORS) `EADDRNOTAVAIL`).
- 부모 5절에서 본 맥의 문구는 `Can't assign requested address`, Linux는 `Cannot assign requested address`다. 로그에서 찾을 때 둘 다 기억해 둔다.
- 서버가 먼저 닫으면 TIME_WAIT는 **서버 쪽**에 남는다. 클라이언트 쪽에는 TIME_WAIT가 없으니, 클라이언트 커널은 그 포트를 닫자마자 다시 빌려준다. 그래서 5,000번이 다 됐다. 서버 쪽 500개는 클라이언트가 실제로 돌려 쓴 포트 수다([runbook 단서 ② 서버가 먼저 닫을 때의 TIME_WAIT 수](runbook.md#단서--확인한-것과-추론)).

</details>

그럼 서버가 먼저 닫게 바꾸면 해결일까? TIME_WAIT가 서버로 **옮겨 갔다**(3-1 TIME_WAIT는 어느 쪽에 남나의 둘째 표). 서버 쪽 TIME_WAIT는 서버가 듣는 포트(9090) 하나에 붙어 있어 서버의 임시 포트를 쓰지 않는다. 그래서 해는 작다. 다만 클라이언트가 연결을 매번 새로 여는 비용(3-1에서 잰 8 ~ 10배)은 그대로다.

먼저 할 일은 **닫을 일을 줄이는 것**, 즉 연결 재사용이다. `keep`은 5,000번에 TIME_WAIT 1개였다. HTTP 클라이언트 객체를 한 번 만들어 재사용하고(부모 5절), 커넥션 풀을 쓰는 이유다([부모 6절 커넥션 풀](../resilience/concept.md#6-커넥션-풀--상한과-대기열)). 재사용이 조용히 깨지는 흔한 곳도 있다. `HttpURLConnection`(`new RestTemplate()`의 기본, [Spring 6.2 `HttpAccessor.setRequestFactory`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/http/client/support/HttpAccessor.html#setRequestFactory(org.springframework.http.client.ClientHttpRequestFactory)))은 쉬는 연결을 목적지마다 5개까지만 보관한다([JDK 21 네트워크 속성](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/doc-files/net-properties.html) `http.maxConnections` 기본 5, 부모 6절). 같은 곳을 동시에 그보다 많이 부르면 넘친 연결은 쓰고 닫힌다.

### 3-4. 천천히 보내면, 그리고 목적지가 둘이면

3-2에서 잰 TIME_WAIT 60초와 3-3에서 줄인 포트 1,000개를 합치면, 이 범위로는 클라이언트가 먼저 닫을 때 초당 약 17개(1,000 ÷ 60)가 한계여야 한다.

**실험 준비** — 3-3과 같은 `Churn` · 같은 1,000개 범위다. 넷째 인자(지켜볼 초)는 0, 다섯째 인자로 초당 요청 수를 400에 맞춘다. 둘째 명령은 `-Psysctl`에 쉼표로 `tcp_tw_reuse=0`을 더해 TIME_WAIT 포트 다시 쓰기를 끈다(이 설정은 답에서 설명한다).

> **예측.** 같은 1,000개 범위에서 이번에는 **초당 400번** 속도로 3,000번 보낸다(`Churn`의 다섯째 인자). 계산대로라면 2.5초 만에 1,000번째에서 멈춰야 한다. 어떻게 될까? 가. 2.5초 무렵 1,000번째에서 멈춘다 나. 3,000번 다 된다

```bash
# build.gradle tcpLab → Churn.java · main()
./gradlew -q tcpLab -Pmain=Churn -Pargs='3000 new client 0 400' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999'
./gradlew -q tcpLab -Pmain=Churn -Pargs='3000 new client 0 400' \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50999,net.ipv4.tcp_tw_reuse=0'
```

<details>
<summary>답 펼치기</summary>

세 번씩 돌려 모두 같았다([runbook ⑤ 천천히 보내기 — 초당 400번](runbook.md#-천천히-보내기--초당-400번)).

| `tcp_tw_reuse` | 성공                              | TIME_WAIT |
| -------------- | --------------------------------- | --------- |
| 2 (기본)       | **3,000번 모두** (7.50초)         | 500개     |
| 0              | 1,000번, 2.50초에 `BindException` | 1,000개   |

기본 설정에서는 **다 됐다.** 이 컨테이너의 기본값 `net.ipv4.tcp_tw_reuse=2`는 **루프백 연결에 한해** 1초 지난 TIME_WAIT 포트를 새 연결에 다시 쓴다([커널 문서 `tcp_tw_reuse` · `tcp_tw_reuse_delay`](https://docs.kernel.org/networking/ip-sysctl.html#tcp-variables)). 초당 400번이면 1초 전 포트가 계속 풀린다. 이 설정을 0으로 끄면 계산대로 1,000번째에서 멈춘다.

3-3 포트 범위 실험이 1,000번에서 멈춘 것은 1,000번을 0.2초 안에 몰아서 1초 지난 TIME_WAIT가 하나도 없었기 때문이다. 3-1 실험의 TIME_WAIT가 20,000개가 아니라 14,1xx개였던 것도 같은 이유다. 커널은 범위의 짝수 포트(14,116개)부터 쓰고, 1초 지난 것을 돌려 썼다(포트 홀짝은 검토자 실험에서 셌다). `tcp_tw_reuse=0`이면 20,000개가 다 남는다(runbook ② 요청마다 새 연결, 세 번).

</details>

그럼 계산은 틀렸을까? **루프백이 아니면** `tcp_tw_reuse=2`가 적용되지 않는다. 클라이언트와 서버가 다른 기계인 운영 환경이 그쪽이다. 거기서는 이 계산이 맞는 쪽에 가깝다.

```text
28,232개 ÷ 60초 ≈ 초당 470개   ← 계산값
  조건: 루프백이 아닌 연결, 목적지(IP:포트) 하나, 클라이언트가 먼저 닫음
16,384개 ÷ 30초 ≈ 초당 546개   ← 부모 5절의 계산값 (macOS)
```

"목적지 하나"라는 조건은 직접 확인했다.

**실험 준비** — 예제가 바뀐다. 목적지가 둘 있어야 해서 `Churn` 대신 `PerDest.java`를 쓴다. 한 JVM에 서버 소켓을 둘(9090 · 9091) 띄우고, 클라이언트가 먼저 닫는 연결을 목적지마다 최대 300번까지 열고 닫는다. 출력은 목적지마다 한 줄로, 성공 수와 멈춘 예외를 찍는다.

> **예측.** 포트 범위를 100개로 줄이고, 9090으로 실패할 때까지 연결을 열고 닫는다. 그다음 9091로, 다시 9090으로. 9091에서는 몇 번 될까? 가. 0번(포트 100개를 이미 다 썼다) 나. 100번

```bash
# build.gradle tcpLab → PerDest.java · main()
./gradlew -q tcpLab -Pmain=PerDest \
  -Psysctl='net.ipv4.ip_local_port_range=50000 50099'
```

<details>
<summary>답 펼치기</summary>

세 번 모두 같았다([runbook ⑥ 목적지마다 따로인가 — PerDest](runbook.md#-목적지마다-따로인가--perdest)).

```text
9090: 100번 성공, 101번째 BindException: Cannot assign requested address
9091: 100번 성공, 101번째 BindException: Cannot assign requested address
9090: 0번 성공, 1번째 BindException: Cannot assign requested address
```

9091에서는 **다시 100번** 됐다. 연결은 (내 IP, 내 포트, 상대 IP, 상대 포트) 네 값으로 구분된다([RFC 9293 3.4.1절](https://www.rfc-editor.org/rfc/rfc9293#section-3.4.1)). 커널은 네 값이 겹치지만 않으면 같은 임시 포트를 다시 빌려준다. 그래서 임시 포트 한도는 기계 하나에 하나가 아니라 **목적지(IP:포트)마다** 따로다.

</details>

실무에서 이 벽에 닿는 것은 대개 **목적지 하나로 몰리는 호출**이다. 로드 밸런서의 가상 주소 하나, 서비스 주소 하나, DB 프록시 하나처럼 뒤에 서버가 여럿이어도 클라이언트 커널이 보는 목적지가 하나면, 그 하나에 한도가 다 걸린다.

---

## 4. 서버가 accept를 미루면

커널은 3-way handshake를 혼자 끝내고, 다 맺어진 연결을 **accept 대기열**(backlog)에 세워 둔다. 애플리케이션은 나중에 `accept()`로 하나씩 꺼내 간다([기초 04 5절 백로그](../basics/04-network.md#5-백로그--서버가-아직-못-받은-연결)). 대기열의 길이는 `new ServerSocket(port, backlog)`의 둘째 인자로 정한다. 실제 길이는 `min(backlog, net.core.somaxconn)`이다([man 2 listen](https://man7.org/linux/man-pages/man2/listen.2.html#NOTES), 이 컨테이너의 `somaxconn`은 4096). Spring Boot에서는 `server.tomcat.accept-count`가 이 값이다([스레드 모델 4절 대기열은 세 개다](../thread-model/concept.md#4-대기열은-세-개다--maxthreads--maxconnections--acceptcount)).

실험 서버는 대기열을 작게 잡고 `accept()`를 안 하거나 아주 느리게 한다. 클라이언트는 `backlog + 4`번 차례로 연결을 시도하고, 각 `connect`가 얼마나 걸렸는지 찍는다(`Backlog.java`, 줄였다).

```java
// Backlog.java · main() · 일부(줄임)
try (ServerSocket ss = new ServerSocket(9090, backlog)) {
    // acceptEveryMs가 0이면 accept()를 아예 안 한다
    for (int i = 1; i <= backlog + 4; i++) {
        Socket c = new Socket();
        c.connect(new InetSocketAddress("127.0.0.1", 9090), timeoutMs);
    }
}
```

인자는 `backlog  connect타임아웃ms(0이면 안 건다)  accept간격ms(0이면 안 받는다)` 순서다.

**출력 읽는 법**(4절 공통) — 연결마다 한 줄이다. `연결 N:  …ms에 시작 → connect  …ms  결과` 모양에서 앞 숫자는 프로그램이 시작한 뒤 이 연결을 시도한 시각, 뒤 숫자는 그 `connect` 하나에 걸린 시간이다. 결과는 `성공` 또는 `예외 이름: 메시지`다. 연결은 하나씩 차례로 시도하므로, 앞 연결이 끝나야 다음 연결이 시작한다. 성공한 연결은 닫지 않고 들고 있다. 서버가 `accept()`하면 `(서버: …ms에 accept 하나)` 줄이 끼어든다.

### 4-1. 대기열이 차면 connect는 어떻게 되나

**실험 준비** — 대기열 2, connect 타임아웃 3초(3000ms), accept 안 함(0)이다. 연결은 2 + 4 = 6개를 시도한다.

> **예측.** 대기열 2, 서버는 `accept()`를 안 한다, connect 타임아웃 3초. 연결 여섯 개 중 몇 개가 성공할까(2개 · 3개 · 6개)? 나머지는 어떻게 될까? 가. 바로 `Connection refused` 나. 3초 기다리다 타임아웃

```bash
# build.gradle tcpLab → Backlog.java · main()
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 3000 0'
```

<details>
<summary>답 펼치기</summary>

세 번 모두 같은 모양이었다([runbook ⑦ accept 대기열 — 타임아웃 3초](runbook.md#-accept-대기열--타임아웃-3초)). 1회차 출력이다(80칸에 맞추려고 예외를 다음 줄로 내렸다).

```text
연결 1:     13ms에 시작 → connect      2ms  성공
연결 2:     34ms에 시작 → connect      0ms  성공
연결 3:     35ms에 시작 → connect      0ms  성공
연결 4:     37ms에 시작 → connect  3,021ms
        SocketTimeoutException: Connect timed out
연결 5:  3,059ms에 시작 → connect  3,006ms
        SocketTimeoutException: Connect timed out
연결 6:  6,066ms에 시작 → connect  3,004ms
        SocketTimeoutException: Connect timed out
```

- **세 개**가 바로 성공했다. 대기열 2보다 하나 많다(3회 모두). 커널이 "가득 찼나"를 `>`로 비교해서, backlog개가 차 있어도 하나가 더 들어간다(커널 소스 [`sk_acceptq_is_full()`](https://github.com/torvalds/linux/blob/v7.2/include/net/sock.h#L1102), 검토자가 확인).
- 넷째부터는 거절이 아니라 **3초 동안 아무 대답이 없다가** 타임아웃이 났다.

맥에서 본 [스레드 모델 5절 acceptCount까지 차면](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일)과 같은 모양이다. 대기열이 차면 커널은 새 **SYN**(연결하자는 첫 패킷)을 조용히 버린다([커널 문서 snmp_counter](https://docs.kernel.org/networking/snmp_counter.html#tcpextlistenoverflows-and-tcpextlistendrops)). **RST**(연결을 거절하거나 끊는 신호)도 보내지 않는다. `Connection refused`는 RST를 받았다는 뜻이다. 그 포트에서 아무도 listen하지 않거나([man 2 connect](https://man7.org/linux/man-pages/man2/connect.2.html#ERRORS) `ECONNREFUSED`), 중간에서 누가 거절했을 때 난다. 둘을 헷갈리면 "서버가 없다"와 "서버가 바쁘다"를 헷갈린다.

</details>

### 4-2. 타임아웃을 안 걸면

> **예측.** 이번에는 대기열 1에 connect 타임아웃을 **안 건다.** 대기열이 찬 뒤의 연결은 얼마나 기다릴까? 가. 몇 초 안에 커널이 실패시킨다 나. 75초 무렵(맥에서 응답 없는 원격 주소가 그랬다, [부모 노트 3-3절 연결 단계 8초와 75초](../resilience/concept.md#3-3-연결-단계-8초와-75초)) 다. 2분 넘게 라. 자리가 날 때까지 영원히

**실험 준비** — 대기열 1, 타임아웃 없음(0), accept 안 함(0)이다. 연결은 1 + 4 = 5개를 시도한다. 연결은 차례로 시도하니, 기다리는 연결이 포기해야 다음 연결이 시작한다. 그래서 이 명령은 **약 6분 45초** 걸린다([runbook ⑧ 타임아웃 없이](runbook.md#-타임아웃-없이)). 중간에 끊었다면 [runbook "걸린 시간 · 정리"](runbook.md#걸린-시간--정리)를 본다.

```bash
# build.gradle tcpLab → Backlog.java · main()
./gradlew -q tcpLab -Pmain=Backlog -Pargs='1 0 0'
```

<details>
<summary>답 펼치기</summary>

한 번 돌렸다. 대기열 1이라 두 개가 성공했고, 셋째부터 각각 이만큼 걸렸다(runbook ⑧).

| 연결 | connect에 걸린 시간 |
| ---- | ------------------- |
| 3    | **136.1초**         |
| 4    | 135.1초             |
| 5    | 135.2초             |

연결 하나가 **2분 15초** 넘게 붙잡혔다. 맥의 75초보다 길다.

예외도 4-1(타임아웃 3초)과 다르다.

- 4-1 `SocketTimeoutException: Connect timed out` — 자바가 건 타이머([`connect`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/net/Socket.html#connect(java.net.SocketAddress,int))의 둘째 인자)가 끊었다.
- 4-2 `ConnectException: Connection timed out` — 커널이 SYN을 여러 번 다시 보내다가 포기했다([man 2 connect](https://man7.org/linux/man-pages/man2/connect.2.html#ERRORS) `ETIMEDOUT`).

커널은 SYN을 처음 다섯 번은 1초 간격, 그 뒤로는 두 배씩 벌려 모두 10번 다시 보낸 뒤 포기한다. 시각표는 [4-3 자리가 나면 바로 들어갈까](#4-3-자리가-나면-바로-들어갈까)의 끝에서 본다.

</details>

실무로 옮기면 [부모 노트 4절 타임아웃은 무엇을 재나](../resilience/concept.md#4-1-연결-타임아웃과-읽기-타임아웃)의 결론이 Linux에서 더 세진다. **connect 타임아웃이 없으면, SYN에 아무도 답하지 않는 상대 하나에 스레드가 2분 넘게 붙잡힌다.** 값은 SYN 재전송 시각(처음 다섯 번은 1초 간격)에 딱 맞추지 말고 조금 넉넉하게 잡는다. 이유는 바로 아래 [4-3](#4-3-자리가-나면-바로-들어갈까)에서 본다.

### 4-3. 자리가 나면 바로 들어갈까

> **예측.** 대기열 2, 타임아웃 15초. 이번에는 서버가 **2.5초마다 하나씩** `accept()`한다. 연결 4는 0.04초쯤 시작하고, 서버는 2.52초에 첫 자리를 낸다. 연결 4의 `connect`는 몇 초 걸릴까? 가. 약 2.5초(자리가 난 순간 들어간다) 나. 약 3초 다. 5초 넘게(다음 자리까지 밀린다)

**실험 준비** — 대기열 2, 타임아웃 15초(15000ms), accept 간격 2.5초(2500ms)다. 서버 스레드는 2.5초 자고 `accept()` 하나를 되풀이하고, 할 때마다 `(서버: …)` 줄을 찍는다. 연결 1 ~ 3은 바로 성공하고, 연결 4 ~ 6이 자리를 기다린다.

```bash
# build.gradle tcpLab → Backlog.java · main() · slowAccept()
./gradlew -q tcpLab -Pmain=Backlog -Pargs='2 15000 2500'
```

<details>
<summary>답 펼치기</summary>

1회차 출력의 뒷부분이다(앞의 연결 1 ~ 3은 0 ~ 2ms에 성공).

```text
   (서버: 2,520ms에 accept 하나)
연결 4:     42ms에 시작 → connect  3,073ms  성공
   (서버: 5,021ms에 accept 하나)
연결 5:  3,117ms에 시작 → connect  2,045ms  성공
   (서버: 7,522ms에 accept 하나)
연결 6:  5,163ms에 시작 → connect  3,072ms  성공
```

같은 명령을 여섯 번 돌려([runbook ⑩ 2.5초마다 accept](runbook.md#-25초마다-accept)) 모두 이 모양이었다. 서버가 자리를 낸 때는 2.52 · 5.02 ~ 5.03 · 7.52 ~ 7.53초였다.

| 연결 | 시작          | connect (6회)     |
| ---- | ------------- | ----------------- |
| 4    | 0.04 ~ 0.06초 | **3.06 ~ 3.11초** |
| 5    | 3.12 ~ 3.17초 | **2.04 ~ 2.05초** |
| 6    | 5.16 ~ 5.21초 | 3.07초            |

자리가 난 순간에 들어가지 않았다. 연결 4는 자리가 나고 0.6초쯤 더 기다렸다.

</details>

클라이언트는 대기열에 자리가 났는지 알 길이 없다. 버려진 SYN을 **다시 보낼 때가 돼야** 자리가 있는지 알게 된다. 그래서 들어가는 때는 "자리가 난 때"가 아니라 "자리가 난 뒤 첫 재전송"이다.

> **해 볼 거리.** 재전송 간격이 1초 → 2초 → 4초처럼 **두 배씩 벌어진다고**(지수 백오프, exponential backoff) 치자. 1회차의 연결 5(3.12초 시작, 5.02초에 자리)는 몇 초 걸려야 할까? 매번 **1초 간격**이라면? 위 표의 2.04초는 어느 쪽일까?

<details>
<summary>답 펼치기</summary>

시작 시각에 간격을 더해 재전송 시각을 계산한 값이다.

```text
연결 5 (3.12초 시작, 자리는 5.02초)
  두 배씩:  4.12 ✗  6.12 ✓          → 약 3.0초 걸려야 한다
  1초씩:    4.12 ✗  5.12 ✓          → 약 2.0초 걸려야 한다  ← 실측 2.04초
```

**1초 간격**이다. 연결 4와 6은 두 방식 모두 3초 무렵이 나와 갈라 주지 못하고, 연결 5가 갈라 준다.

</details>

그럼 1초 간격이 끝까지 갈까? 검토자가 SYN을 다시 보낸 시각을 직접 찍었다(검토자 실험, 1회). 처음 다섯 번은 1초 간격, 그 뒤로는 두 배씩 벌어진다. 이 커널의 기본값([커널 문서](https://docs.kernel.org/networking/ip-sysctl.html#tcp-variables) `tcp_syn_retries` 6, `tcp_syn_linear_timeouts` 4)에서는 모두 **10번**을 다시 보내고 포기한다.

```text
SYN      간격    보낸 시각(초)
첫 SYN    -       0
재전송 1  1초     1.04
재전송 2  1초     2.06
재전송 3  1초     3.09
재전송 4  1초     4.11
재전송 5  1초     5.13     ← 여기까지 1초 계단 다섯 번
재전송 6  2초     7.18
재전송 7  4초    11.21
재전송 8  8초    (19)
재전송 9  16초   (35)
재전송 10 32초   (67)      ← 마지막 재전송
포기      64초   (131)     ← 4-2의 "Connection timed out"
```

괄호 안은 간격을 더한 계산값이고, 67초와 131초는 커널 문서([ip-sysctl](https://docs.kernel.org/networking/ip-sysctl.html#tcp-variables) `tcp_syn_retries`)에 적힌 값과 같다. 이 노트의 실측은 132.7 ~ 136.1초(runbook ⑧ 타임아웃 없이 · ⑨ tcp_abort_on_overflow=1)로 131초보다 1.7 ~ 5.1초 늦다. 긴 타이머가 반올림되어 늦게 울린 것으로 본다(**추정**). 연결 셋을 끝까지 기다린 실험에서 서버가 버린 SYN이 33개(= 3 × 11)로 셌다(검토자 실험, 1회). 첫 SYN 1번 + 재전송 10번과 맞는다.

[스레드 모델 5절 "타임아웃을 안 걸면?"](../thread-model/concept.md#타임아웃을-안-걸면--늦게라도-들어간다-대신-손해를-본다)은 맥에서 "재전송 간격이 재시도할수록 벌어져서" 서버가 빈 뒤 3초나 늦게 들어갔다. 그 장면은 간격이 이미 벌어진 뒤쪽 재전송에서 났을 수 있다. 맥 쪽 간격은 이 노트에서 재지 않았다. 어느 쪽이든 결론은 같다. SYN이 버려지면 지연은 "조금 늦는" 게 아니라 **초 단위로 튄다.**

connect 타임아웃도 이 시각표에 맞춰 본다. 4-3의 연결 4는 셋째 재전송으로 **3.06 ~ 3.11초에 성공**했다. 4-1 실험처럼 정확히 3초로 걸었다면 막 들어가려던 연결을 잘랐을 것이다. 타임아웃을 재전송 시각(1 · 2 · 3 · 4 · 5초 …)에 딱 맞추지 말고, 기다려 줄 재전송 다음으로 조금 넉넉하게 잡는다.

connect가 1초 · 2초 · 3초 근처에 몰려 있다면 **SYN이 어딘가에서 버려지고 있다**는 뜻이다. 서버의 accept 대기열 넘침은 그 후보 중 하나다. 네트워크의 패킷 유실, NAT, SYN을 버리는 방화벽도 같은 모양을 만든다. 대기열 넘침인지는 **서버에서** 버린 SYN 수를 보고 가른다. 실험 이미지에는 `ss` · `nstat`이 없어서, 커널 카운터 파일 `/proc/net/netstat`을 직접 읽는다.

```bash
# tcp/runbook.md ⑦ "서버가 버린 SYN 세기"의 awk 부분
awk '/^TcpExt:/ && n++ {
  for (i = 2; i <= NF; i++) if (h[i] ~ /^Listen/) print h[i], $i; next }
  /^TcpExt:/ { split($0, h) }' /proc/net/netstat
```

`ListenOverflows`가 늘고 있으면 대기열이 넘친 것이다([커널 문서 snmp_counter](https://docs.kernel.org/networking/snmp_counter.html#tcpextlistenoverflows-and-tcpextlistendrops)). 4-1과 같은 실험(대기열 2 · 타임아웃 3초) 전후에 읽으니 세 번 모두 0에서 9가 됐다(연결 셋 × 3초 동안 SYN 세 번, runbook ⑦ 아래 "서버가 버린 SYN 세기"). 운영 서버에 `ss`가 있다면 `ss -lnt`의 listen 소켓 줄에서 `Recv-Q`(지금 쌓인 수)와 `Send-Q`(한도)도 볼 수 있다(스레드 모델 5절, 커널 소스 [`tcp_diag.c`](https://github.com/torvalds/linux/blob/v7.2/net/ipv4/tcp_diag.c#L26)).

> **메모 — `tcp_abort_on_overflow=1`이어도 RST가 오지 않았다.** [스레드 모델 5절 acceptCount까지 차면](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일)은 이 값을 `1`로 바꾸면 RST로 즉시 실패한다고 적었다. 같은 실험에 이 값만 바꿨더니 연결 셋 모두 2분 넘게 기다린 뒤 `Connection timed out`이었다(1회, 해석은 [runbook ⑨ tcp_abort_on_overflow=1](runbook.md#-tcp_abort_on_overflow1)).

---

## 5. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** `split`이 Linux에서 40ms 넘게 걸리는 이유를 두 타이머(Nagle · 지연 ACK)로 설명한다. 40ms를 없애는 세 방법(`nodelay` · `one` · `buffered`)을 `Nagle.java`에서 찾아, 각각 무엇을 바꾸는지 말한다(2).
- [ ] "초당 470개"에 붙는 조건 셋(루프백이 아님 · 목적지 하나 · 클라이언트가 먼저 닫음)을 말하고, 루프백 실험에서 초당 400번 × 3,000번이 왜 다 됐는지 설명한다(3).
- [ ] "서버가 먼저 닫게 바꾸면 해결인가?"에 3-1 TIME_WAIT는 어느 쪽에 남나의 표로 답하고, 서버 쪽 TIME_WAIT가 왜 덜 아픈지 말한다(3).
- [ ] 로그의 `Connection refused` · `SocketTimeoutException: Connect timed out` · `ConnectException: Connection timed out` · `BindException: Cannot assign requested address`를 보고 각각 무엇을 의심할지 말한다(3 · 4).
- [ ] `Backlog`의 `2 15000 2500` 결과에서 연결 5의 2.04초를 SYN 재전송 시각으로 설명하고, connect 타임아웃을 정확히 3초로 걸면 연결 4가 어떻게 될지 말한다(4).

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                    | 물어볼 것                                                                                                                                                                              |
| ------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 맨 `Socket` 스트림에 헤더 · 본문을 따로 `write`         | 메시지 하나를 한 번에 쓰나? `BufferedOutputStream` + `flush()` 한 번은? 그래도 안 되면 `TCP_NODELAY`                                                                                   |
| 메서드 안에서 `HttpClient` · `RestClient`를 매번 만든다 | 연결을 재사용하지 못한다. 빈으로 한 번 만들면?(부모 5절)                                                                                                                               |
| `HttpURLConnection` 기본으로 한 곳을 동시에 많이 부른다 | 쉬는 연결 보관이 목적지당 5개다. 넘친 연결은 쓰고 닫힌다(3-3)                                                                                                                          |
| 외부 호출에 connect 타임아웃이 없다                     | SYN에 답이 없으면 Linux에서 2분 넘게 붙잡힌다(4-2). 걸 때는 재전송 시각과 겹치지 않게(4-3)                                                                                             |
| "TIME_WAIT가 많으니 커널 설정을 바꾸자"                 | 먼저 연결을 재사용하나? 목적지가 하나로 몰리나?(3-4)                                                                                                                                   |
| `server.tomcat.accept-count`를 크게 올린다              | 대기열은 느려진 걸 버틸 뿐 처리량을 늘리지 않는다([스레드 모델 4절](../thread-model/concept.md#4-대기열은-세-개다--maxthreads--maxconnections--acceptcount)). `somaxconn`에서도 잘린다 |
| 장애 보고에 "Connection refused 났으니 서버가 바빴다"   | refused는 listen하는 쪽이 없거나 누가 거절했다는 뜻이다. 바쁜 서버는 타임아웃으로 보인다(4-1)                                                                                          |
| "connect가 3초씩 걸리니 대기열이 넘쳤다"                | 후보 중 하나다. 서버의 `ListenOverflows`가 늘었나?(4-3)                                                                                                                                |

---

## 6. 핵심 정리 · 지금은 건너뛰어도 되는 것

**핵심** (복습용)

1. 커널의 TCP 타이머와 한도는 운영체제마다 다르다. 맥에서 잰 숫자를 Linux 서버에 그대로 가져가지 않는다. 컨테이너는 netns가 따로라 포트를 바닥내는 실험도 안전하게 할 수 있다.
2. 작은 `write` 두 번 + 다 받아야 답하는 상대 = Nagle과 지연 ACK가 서로 기다려, Linux에서 왕복이 **41.6 ~ 41.8ms**(3회)였다. 한 번에 쓰거나(`one` · `buffered`) `TCP_NODELAY`면 0.03 ~ 0.04ms. 이 맥 루프백에서는 안 보였다.
3. 요청마다 새 연결은 연결 하나보다 **8 ~ 10배** 느렸다. TIME_WAIT는 **먼저 닫은 쪽**에만 남고, Linux에서 **60 ~ 70초** 사이에 사라졌다(맥은 30 ~ 35초).
4. 클라이언트가 먼저 닫으면 TIME_WAIT가 임시 포트를 붙잡는다. 한도는 **목적지(IP:포트)마다** 따로다. 루프백이 아닌 연결이면 기본 범위로 목적지 하나에 초당 약 470개가 계산상 한계다. 이 컨테이너의 루프백은 1초 뒤 다시 써서(`tcp_tw_reuse=2`) 몰아칠 때만 벽이 보였다. 답은 연결 재사용이다.
5. accept 대기열이 차면 거절이 아니라 **무응답**이다. 이 커널은 SYN을 처음 다섯 번 1초 간격, 그 뒤 두 배씩 모두 10번 다시 보내고, 타임아웃이 없으면 **약 135초** 뒤 포기한다. 자리가 나도 다음 재전송 때 들어간다. 대기열 넘침인지는 서버의 `ListenOverflows`로 가른다.

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                                                                          | 언제 볼까                                                                                                                                       |
| ---------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| 커널이 임시 포트를 고르는 순서(짝수부터)                                                                                           | TIME_WAIT 개수가 계산과 안 맞을 때. [runbook 단서 ① TIME_WAIT가 20,000개가 아닌 이유](runbook.md#단서--확인한-것과-추론)                        |
| SYN 큐와 accept 큐가 따로라는 것, `tcp_abort_on_overflow`                                                                          | 4절 메모의 "RST가 안 왔다"를 끝까지 따질 때(runbook ⑨ tcp_abort_on_overflow=1)                                                                  |
| SYN cookie                                                                                                                         | SYN 홍수 공격을 막는 설정을 볼 때([커널 문서 `tcp_syncookies`](https://docs.kernel.org/networking/ip-sysctl.html#tcp-variables))                |
| TCP keepalive (HTTP keep-alive와 다른 것)                                                                                          | 오래 쉬던 연결이 방화벽 · NAT 뒤에서 말없이 끊길 때([RFC 9293 3.8.4절](https://www.rfc-editor.org/rfc/rfc9293#section-3.8.4))                   |
| 재사용하던 연결을 상대가 먼저 닫을 때                                                                                              | 풀에서 꺼낸 연결로 보낸 요청이 `Connection reset` · 502로 산발적으로 실패할 때                                                                  |
| Kubernetes에서는 Pod마다 netns가 따로라는 것([Kubernetes 네트워킹 문서](https://kubernetes.io/docs/concepts/services-networking/)) | Pod에서 서비스 주소 하나로 연결이 몰리거나, 이 노트의 실험을 Pod에서 다시 해 볼 때                                                              |
| `SO_LINGER`로 RST를 보내며 닫기                                                                                                    | TIME_WAIT를 피하려는 코드를 리뷰할 때. 먼저 연결 재사용을 묻는다                                                                                |
| `tcp_max_tw_buckets` (이 컨테이너 16,384)                                                                                          | TIME_WAIT가 수만 개 쌓인 서버를 볼 때([커널 문서](https://docs.kernel.org/networking/ip-sysctl.html#tcp-variables))                             |
| `TCP_QUICKACK` · `TCP_CORK`                                                                                                        | Nagle · 지연 ACK를 끄고 켜는 다른 손잡이가 필요할 때. 2절의 "첫 왕복만 빠름"이 궁금할 때                                                        |
| 혼잡 제어(BBR 등)                                                                                                                  | 먼 거리 · 큰 파일 전송의 처리량을 볼 때                                                                                                         |
| `tcpdump`로 SYN · ACK를 직접 찍기                                                                                                  | 이 노트의 "추정"을 확인하고 싶을 때 → [패킷 직접 보기 3-4](../packets/concept.md#3-4-syn에-대답이-없을-때)에서 19 · 35 · 67초를 패킷으로 찍었다 |
| HTTP/2 다중화                                                                                                                      | 연결 하나에 요청 여러 개를 동시에 싣는 구조를 고를 때 → [HTTP/2 노트](../http2/concept.md) 4 · 5절                                              |

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 환경값 · 단서
- [review.md](review.md) — 검토 셋과 확인 실험, 뒤집힌 것
- 실험 코드: [`src/tcp/java/com/example/demo/notes/tcp/`](../../../src/tcp/java/com/example/demo/notes/tcp/README.md)
- 관련: [스레드 모델 4 · 5절](../thread-model/concept.md#5-acceptcount까지-차면--os-커널이-하는-일) — Tomcat의 대기열 셋과 맥의 accept 대기열 · [기초 04](../basics/04-network.md) — handshake · TIME_WAIT · 백로그
- 부모 노트의 [「이 노트가 확인하지 못한 것」](../resilience/concept.md#이-노트가-확인하지-못한-것) "임시 포트 고갈" · "Linux 수치"를 이 노트가 맡았다

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [외부 호출과 장애 전파 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait) — 이 노트가 갈라져 나온 곳
- 다음: [측정을 믿을 수 있나](../latency/concept.md) — 꼬리 지연 · 조정된 누락 · 이용률의 벽 · 헤지 요청

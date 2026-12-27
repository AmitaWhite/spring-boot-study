# 패킷 직접 보기 — tcpdump · ss · tc netem

> **실무 노트** — [외부 호출과 장애 전파](../resilience/concept.md) 2 · 4 · 5절에서 갈라졌다. 그 노트는 "연결 · 읽기 타임아웃이 어디서 멈추나"를 자바 쪽 시간으로만 쟀다. 이 노트는 같은 장면을 **선 위의 패킷**으로 본다. [TCP 심화](../tcp/concept.md)가 건너뛴 "`tcpdump`로 SYN · ACK를 직접 찍기"도 여기서 한다.

"외부 API가 느려요." 느린 게 네트워크일까, 상대 서버일까? 패킷 몇 줄로 가를 수 있을까?
로그에 `Connection reset`이 찍혔다. 누가 먼저 끊었을까? 상대가 끊으면 늘 `reset`이 찍힐까?
connect 타임아웃이 없으면 스레드가 2분 넘게 붙잡힌다([TCP 심화 4-2](../tcp/concept.md#4-2-타임아웃을-안-걸면)). 그동안 선 위에서는 무슨 일이 일어날까?
패킷이 5%쯤 사라지는 길이면 읽기 타임아웃 1초가 터질까?

답은 패킷에 있다. 패킷을 뜨는 `tcpdump`, 지금 연결을 보는 `ss`, 느리고 잃는 네트워크를 만드는 `tc netem`을 손에 익힌다.

실무와의 거리: 운영에서 패킷을 뜨려면 권한이 필요해 1년 차가 혼자 뜰 일은 드물다(6절). 가져갈 것은 셋이다. 예외 글자에서 선 위의 일을 떠올리는 표(3절), 200ms · 400ms 계단을 보면 재전송을 의심하는 눈(5절), 남이 떠 준 출력을 읽는 법(2절).

절차와 회차별 원본 출력은 [runbook.md](runbook.md), 실험 파일은 [`lab/`](lab/)에 있다. 용어가 막히면 [용어집 패킷 보기](../basics/glossary.md#패킷-보기)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [기초 04 4-2 3-way handshake](../basics/04-network.md#4-2-연결-맺기--3-way-handshake) **(가장 중요)**
> - [외부 호출 2절](../resilience/concept.md#2-외부-호출-한-번의-일생--어디서-멈출-수-있나) — 3절의 표가 이것을 패킷으로 옮긴다
> - [TCP 심화 4-3](../tcp/concept.md#4-3-자리가-나면-바로-들어갈까) — SYN 재전송 시각(3-4에서 확인)
> - [리버스 프록시 3절](../reverse-proxy/concept.md#3-502와-504--프록시가-무엇을-못-받았나) — 같은 FIN · RST 끊김을 nginx 쪽에서 본 것

환경: 맥(Intel i5-8259U) 위의 OrbStack, Linux 커널 7.2.12, 이미지 `pkt-lab:local`(`eclipse-temurin:21-jdk` + tcpdump 4.99.6 · iproute2 6.19.0, runbook 0절), JDK 21.0.13. 컨테이너 둘을 Docker 네트워크 하나에 붙였다(왕복 0.1ms 안쪽). 2026-12-27에 쟀고 횟수는 표마다 적었다(대개 3회).

## 목차

1. [먼저 찍어 보기 — 요청 하나는 패킷 몇 개인가](#1-먼저-찍어-보기--요청-하나는-패킷-몇-개인가)
2. [tcpdump 한 줄 읽기](#2-tcpdump-한-줄-읽기)
3. [끊기는 장면 — 예외 글자와 패킷 짝짓기](#3-끊기는-장면--예외-글자와-패킷-짝짓기)
4. [ss로 지금 연결 보기](#4-ss로-지금-연결-보기)
5. [tc netem — 느리고 잃는 네트워크 흉내](#5-tc-netem--느리고-잃는-네트워크-흉내)
6. [운영에서 뜰 때](#6-운영에서-뜰-때)
7. [다 했다면](#7-다-했다면)

---

## 1. 먼저 찍어 보기 — 요청 하나는 패킷 몇 개인가

서버 [`Srv.java`](lab/Srv.java)는 포트마다 다르게 군다(3절). 클라이언트 [`Call.java`](lab/Call.java)는 HTTP 요청을 소켓에 직접 쓴다. 라이브러리의 연결 풀 · 재시도를 빼고 패킷만 보려는 것이다.

```text
맥
└─ Docker 네트워크 pkt-lab-net (포트는 맥으로 열지 않는다)
   ├─ pkt-lab-srv   java Srv.java   18410 · 18412 · 18413 · 18414 · 18415
   └─ pkt-lab-cli   tcpdump + java Call.java · Bench.java
```

레포 루트에서 띄운다. 처음 한 번은 이미지를 만든다(apt로 약 8MB를 받는다, runbook 0절).

```bash
bash docs/notes/packets/lab/pkt.sh build
bash docs/notes/packets/lab/pkt.sh up
```

[`cap.sh`](lab/cap.sh)는 클라이언트 컨테이너에서 `tcpdump`를 띄워 두고 명령 하나를 돌린 뒤, 뜬 것을 80칸 표로 줄여 보인다(원래 모양은 2절).

> **예측.** `Connection: close`를 붙인 GET 하나를 보낸다. 응답 본문은 `hello\n` 6바이트다. 이 요청 하나에 선 위로 오가는 TCP 패킷은 몇 개일까? ① 2개(요청 · 응답) ② 6개 ③ 10개 ④ 14개. 연결 하나로 GET을 **두 번** 보내면, 둘째 요청은 몇 개를 더할까?

```bash
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java keep
```

<details>
<summary>답 펼치기</summary>

`ok`의 2회차다. 세 번 모두 **10개**, 같은 순서였다(runbook ①).

```text
      16ms  connect pkt-lab-srv:18410
      34ms  연결됨 (내 포트 58546)
      39ms  요청 보냄 (56바이트)
      42ms  응답 63바이트: HTTP/1.1 200 OK

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:58546 → srv:18410 [S]    2755243436               64240     0
     0.045  srv:18410 → cli:58546 [S.]   2481960088  2755243437   65160     0
     0.054  cli:58546 → srv:18410 [.]                1              126     0
     4.573  cli:58546 → srv:18410 [P.]   1:57        1              126    56
     4.605  srv:18410 → cli:58546 [.]                57             128     0
     5.033  srv:18410 → cli:58546 [P.]   1:64        57             128    63
     5.044  cli:58546 → srv:18410 [.]                64             126     0
     5.100  srv:18410 → cli:58546 [F.]   64          57             128     0
     9.105  cli:58546 → srv:18410 [F.]   57          65             126     0
    10.187  srv:18410 → cli:58546 [.]                58             128     0
```

| 줄    | 무엇                                       |
| ----- | ------------------------------------------ |
| 1 ~ 3 | 연결 맺기(SYN → SYN-ACK → ACK)             |
| 4 · 5 | 요청 56바이트와 그 ACK                     |
| 6 · 7 | 응답 63바이트(머리 57 + 몸 6)와 그 ACK     |
| 8     | **서버가 먼저** FIN (`Connection: close`)  |
| 9     | 클라이언트 FIN. 서버 FIN의 ACK도 같이 실림 |
| 10    | 서버가 클라이언트 FIN에 ACK                |

요청 · 응답은 4개뿐이고 **6개는 맺고 끊는 데** 썼다. 끊기는 셋이었다(서버 FIN의 ACK를 클라이언트 FIN에 얹었다). 첫 FIN을 보낸 서버가 먼저 끊은 쪽이고, TIME_WAIT도 서버에 남는다(4-3).

`keep`은 세 번 모두 12개였다. **둘째 요청은 2개만 더했다.** 요청 `[P.]` 하나, 응답 `[P.]` 하나다.

```text
     9.376  cli:58532 → srv:18410 [P.]   38:75       45             126    37
     9.746  srv:18410 → cli:58532 [P.]   45:89       75             128    44
    11.475  cli:58532 → srv:18410 [F.]   75          89             126     0
```

ACK도 따로 오지 않았다. 서버는 응답에 "요청 받았다(ack 75)"를, 클라이언트는 FIN에 "응답 받았다(ack 89)"를 얹었다. 첫 요청에는 서버가 ACK만 담은 패킷을 먼저 보냈는데 둘째에는 없었다(3회 모두). Linux가 연결 초반에만 ACK를 바로 보내고(quickack) 그 뒤로는 미루기 때문으로 본다(**추정**). 미루는 ACK는 [TCP 심화 2-1](../tcp/concept.md#2-1-무엇이-무엇을-기다렸나)의 지연 ACK다.

</details>

[외부 호출 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait)의 "연결은 비싸다"를 패킷으로 센 값이다. 왕복이 긴 길에서는 이 줄 수가 그대로 시간이 된다(5-1).

---

## 2. tcpdump 한 줄 읽기

`cap.sh`의 표는 줄인 것이다. `tcpdump`가 실제로 찍는 한 줄은 이렇다. 1절 `ok`의 SYN-ACK 줄을 칸마다 끊어 보였다(runbook ①의 원본).

```text
 00:00:00.000045                         ← 첫 패킷부터 지난 시간(-ttttt)
 IP 192.168.155.2.18410 > 192.168.155.3.58546:  ← 보낸 쪽 > 받는 쪽
 Flags [S.],                             ← 플래그
 seq 2481960088, ack 2755243437,         ← 내 번호, 상대에게 받은 끝+1
 win 65160,                              ← 받을 수 있는 양
 options [mss 1460,sackOK,TS val 1813553624 ecr 1437689510,nop,wscale 9],
 length 0                                ← 데이터 바이트 수
```

### 칸 하나씩

**주소와 포트.** `192.168.155.2.18410`은 IP의 포트 18410이다(마지막 점 뒤). `-nn`이 없으면 주소 · 포트를 이름으로 바꾸려 해서 느리고 헷갈린다.

**플래그.** 대괄호 안의 글자다.

| 글자  | 이름 | 뜻                                                     |
| ----- | ---- | ------------------------------------------------------ |
| `S`   | SYN  | 연결하자. 내 번호는 이것부터                           |
| `.`   | ACK  | 여기까지 받았다. 홀로 오면 "데이터 없는 확인"          |
| `P`   | PSH  | 데이터가 있다. 받는 쪽은 쌓아 두지 말고 앱에 넘겨라    |
| `F`   | FIN  | 나는 보낼 것을 다 보냈다(정상 종료)                    |
| `R`   | RST  | 이 연결은 없던 것으로(거절 · 강제 종료)                |

붙어 나오면 둘 다 켜진 것이다(`[S.]` = SYN + ACK). 연결이 맺어진 뒤에는 거의 모든 패킷이 `.`를 단다.

**seq · ack.** TCP는 바이트마다 번호를 매긴다. SYN의 시작 번호는 무작위라 큰 수(2481960088)이고, 그 뒤 줄은 tcpdump가 시작 번호를 뺀 **상대 번호**로 보인다(`-S`면 큰 수 그대로).

- `seq 1:57, length 56` — 1번부터 56바이트(57 앞까지)를 보낸다
- `ack 57` — 56번째 바이트까지 받았다. 다음엔 57번을 달라
- SYN과 FIN은 데이터가 없어도 번호 하나를 쓴다. 그래서 서버 FIN(`seq 64`) 뒤 클라이언트는 `ack 65`를 보냈다

**win.** 받는 쪽이 더 받을 수 있는 양이다. SYN 때 정한 배율을 곱한다. `wscale 9`면 512배라 `win 126`은 64,512바이트다. 0으로 가면 받는 앱이 못 따라 읽는 중이다.

**options.** SYN에서 쓸 기능을 맞춘다. `mss`(패킷 하나의 데이터 한도), `sackOK`(빠진 조각만 다시 달라고 할 수 있다, 5-3), `wscale`, `TS`(시각 도장). **length**는 실린 데이터 바이트다.

### 자주 쓰는 옵션

```bash
tcpdump -i eth0 -nn 'port 18410'           # 이 포트만, 이름 풀이 없이
tcpdump -i eth0 -nn -A 'port 18410'        # 데이터를 글자로
tcpdump -i eth0 -nn -w /tmp/x.pcap 'port 18410'   # 파일로 남기기
tcpdump -nn -ttttt -r /tmp/x.pcap          # 파일 읽기, 첫 패킷부터의 시각
tcpdump -nn -ttt -r /tmp/x.pcap            # 바로 앞 줄부터의 시각
```

`-i`는 장치(컨테이너는 `eth0`, 루프백은 `lo`, 모두는 `any`), 따옴표 안이 **필터**(`port` · `host` · `and` · `or` · `not`)다. `-w`로 남긴 pcap 파일은 `-r`로 다시 읽거나 Wireshark 같은 화면 도구로 연다. 시각 차이가 곧 기다린 시간이다.

`-A`로 1절 `ok`의 요청 · 응답을 보면 HTTP가 그냥 글자로 지나간다(runbook ②, 머리 줄은 줄였다).

```text
... Flags [P.], seq 2649394756:2649394812, ... length 56
E..l.P@.@.h..........<G....De..c...~.......
.o.*..c.GET / HTTP/1.1
Host: pkt-lab-srv
Connection: close

... Flags [P.], seq 1:64, ack 56, ... length 63
..c	.o.*HTTP/1.1 200 OK
Content-Length: 6
Connection: close

hello
```

깨진 글자는 IP · TCP 머리고, 그 뒤가 [기초 04 6-1](../basics/04-network.md#6-1-그냥-텍스트다)의 HTTP 그대로다. 평문이면 토큰도 이렇게 보인다(6-2).


---

## 3. 끊기는 장면 — 예외 글자와 패킷 짝짓기

[외부 호출 4-1](../resilience/concept.md#4-1-연결-타임아웃과-읽기-타임아웃)의 예외 글자가 날 때 선 위에 무엇이 있었는지 본다.

| 포트  | 서버가 하는 일                                           | `Call.java` 장면 |
| ----- | -------------------------------------------------------- | ---------------- |
| 18411 | 아무도 듣지 않는다                                       | `refused`        |
| 18415 | 요청을 읽고 `SO_LINGER 0`으로 닫는다(FIN 대신 RST)       | `abort`          |
| 18412 | 요청을 **읽지 않은 채** 0.2초 뒤 `close()`               | `reset`          |
| 18414 | 응답한 뒤 2초 쉬면 닫는다. 클라이언트는 3초 뒤 또 보낸다 | `stale`          |
| 18413 | 요청을 읽고 대답하지 않는다. 클라이언트 읽기 타임아웃 1초 | `silent`        |

```bash
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18411' java Call.java refused
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18415' java Call.java abort
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18412' java Call.java reset
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18414' java Call.java stale
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18413' java Call.java silent
```

### 3-1. RST가 오면 늘 `Connection reset`일까

> **예측.** `refused`는 패킷이 몇 개일까(1 · 2 · 3개)? `abort`와 `reset`은 둘 다 서버가 요청에 답하지 않고 닫는다. 자바 클라이언트는 각각 무엇을 볼까? ① 둘 다 `SocketException: Connection reset` ② `abort`만 reset, `reset`은 `read()`가 -1(정상 끝) ③ 둘 다 -1

<details>
<summary>답 펼치기</summary>

세 장면을 세 번씩 돌렸고, 플래그 순서와 예외는 세 번 모두 같았다(runbook ③).

```text
refused  (1회차)
      38ms  java.net.ConnectException: Connection refused
     0.000  cli:53060 → srv:18411 [S]    1938483637               64240     0
     0.043  srv:18411 → cli:53060 [R.]   0           1938483638       0     0

abort  (1회차, 연결 맺기 세 줄은 뺐다)
      41ms  java.net.SocketException: Connection reset
     5.270  cli:53204 → srv:18415 [P.]   1:38        1              126    37
     5.302  srv:18415 → cli:53204 [.]                38             128     0
     5.482  srv:18415 → cli:53204 [R.]   1           38             128     0

reset  (2회차, 연결 맺기 세 줄은 뺐다)
     240ms  read() = -1 (상대가 닫았다)
     5.614  cli:42088 → srv:18412 [P.]   1:38        1              126    37
     5.642  srv:18412 → cli:42088 [.]                38             128     0
   202.723  srv:18412 → cli:42088 [F.]   1           38             128     0
   202.815  srv:18412 → cli:42088 [R.]   2           38             128     0
```

- `refused`는 **2개**다. SYN에 상대 커널이 곧장 RST로 답했다(0.04 ~ 0.08ms).
- `abort`는 RST 하나로 끝났고, 자바는 `Connection reset`을 봤다.
- `reset`은 **②**다. RST가 왔는데도 자바는 `read() = -1`을 봤다. RST 앞에 **FIN**이 먼저 와서, 클라이언트는 "정상으로 끝났다"를 먼저 읽었다. 0.5초 뒤에 읽어도(`reset-late`, 3회) 같았다.

읽지 않은 데이터를 남긴 채 닫으면 Linux는 RST를 보낸다. 그 앞의 FIN은 JDK가 보냈다. JDK 소켓 구현(`sun.nio.ch.NioSocketImpl.close()`)은 `SO_LINGER`가 0이 아니면 닫기 전에 `shutdown(SHUT_WR)`로 FIN을 먼저 보낸다(JDK 21.0.10 `src.zip`의 주석 "shutdown output when linger interval not set to 0"). `SO_LINGER 0`인 `abort`만 RST만 갔다.

</details>

**상대가 끊어도 늘 `reset`이 찍히지는 않는다.** 같은 "답 없이 닫힘"이 상대 구현에 따라 `Connection reset`도, 조용한 -1(HTTP 클라이언트면 "응답 도중 끝" 류)도 된다. 글자로 못 가를 때 패킷이 가른다.

### 3-2. 쉬던 연결을 서버가 먼저 닫았다면

연결 풀에서 꺼낸 연결이 사실은 서버가 이미 닫은 것일 때다.

> **예측.** `stale`은 첫 요청 뒤 3초를 쉰다. 서버는 2초에 닫는다. 3초 뒤 클라이언트가 같은 연결로 요청을 `write`하면? ① `write`에서 바로 예외 ② `write`는 성공하고, 서버가 RST로 답한다 ③ 서버가 그 요청에도 응답한다

<details>
<summary>답 펼치기</summary>

**②**다. 세 번 모두 같았다(runbook ③, 1회차 뒷부분).

```text
   3,048ms  요청 보냄 (37바이트)
   3,049ms  read() = -1 (상대가 닫았다)
  2016.661  srv:18414 → cli:40676 [F.]   45          38             128     0
  2056.805  cli:40676 → srv:18414 [.]                46             126     0
  3018.134  cli:40676 → srv:18414 [P.]   38:75       46             126    37
  3018.221  srv:18414 → cli:40676 [R]    240613617                    0     0
```

- 2초에 서버 FIN이 왔고 클라이언트 커널은 ACK만 했다. 앱은 다시 쓸 때까지 모른다.
- 3초의 요청은 커널 버퍼에 들어가 `write`는 성공했고, 서버 커널이 RST로 답했다. 받을 연결이 없어 ACK 번호 없는 `[R]`이다. 앱의 `read()`는 먼저 온 FIN 때문에 -1이었다.

</details>

HTTP 클라이언트는 쉬던 연결을 서버의 keep-alive 시간보다 먼저 버려 이를 피한다. 엇갈리면 요청이 산발적으로 실패하고, 단서는 **내 요청보다 먼저 와 있던 상대 FIN**이다.

### 3-3. 대답이 없을 때

`silent`는 연결과 요청까지는 된다. 서버가 대답만 안 한다.

```text
      35ms  요청 보냄 (37바이트)
   1,042ms  java.net.SocketTimeoutException: Read timed out
     5.148  cli:50536 → srv:18413 [P.]   1:38        1              126    37
     5.179  srv:18413 → cli:50536 [.]                38             128     0
  1011.628  cli:50536 → srv:18413 [F.]   38          1              126     0
  1053.734  srv:18413 → cli:50536 [.]                39             128     0
```

서버 **커널은** 요청에 ACK했다(5.179). 서버 **앱이** 답하지 않았을 뿐이다. 1초 뒤 클라이언트가 포기하고 FIN을 보냈다(세 번 1011 ~ 1013ms). 읽기 타임아웃 자체는 선 위에 패킷을 남기지 않는다. 서버는 앱이 닫지 않아 자기 FIN을 보내지 않았다(4-3).

"느리다"를 가르는 모양이다. **ACK는 바로 왔는데 응답이 늦으면** 상대 앱이 느리다. **ACK조차 늦으면** 길이나 상대 커널 쪽이다.

### 3-4. SYN에 대답이 없을 때

서버가 18410에서 내보내는 패킷을 모두 버리게 한다(netem은 5절).

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 100%'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ctimeout
```

`ctimeout`은 connect 타임아웃 3초, `cnotimeout`은 타임아웃 없이 연결한다.

> **예측.** 타임아웃 3초 동안 SYN은 몇 번 나갈까? 타임아웃이 없으면 마지막 SYN은 첫 SYN 몇 초 뒤일까? [TCP 심화 4-3](../tcp/concept.md#4-3-자리가-나면-바로-들어갈까)은 재전송 1 ~ 7번째 시각을 쟀고, 8 ~ 10번째(19 · 35 · 67초)는 간격을 더한 계산값으로 남겼다.

<details>
<summary>답 펼치기</summary>

`ctimeout`은 네 번(다시 돌린 1회 포함) 모두 SYN **3개**(0 · 1.02 ~ 1.06 · 2.04 ~ 2.08초)를 보내고 3.04 ~ 3.05초에 `SocketTimeoutException: Connect timed out`이었다. 넷째 SYN(3초 무렵)은 나가기 전에 자바가 포기했다.

`cnotimeout`은 연결 셋을 0.3초 간격으로 함께 띄워 두 번 떴다(runbook ④ · 끝). 1회차 첫 연결의 SYN 시각이다.

```text
  SYN  첫 SYN부터(초)   간격
   1      0              -
   2      1.04          1
   3      2.06          1
   4      3.09          1
   5      4.11          1
   6      5.14          1
   7      7.18          2
   8     11.22          4
   9     19.28          8
  10     35.67         16
  11     67.92         32
  포기  약 133          65   ConnectException: Connection timed out
```

- 첫 SYN과 재전송 **10번**, 모두 11개다. 처음 다섯 번은 1초, 그 뒤 두 배씩. TCP 심화의 계산값 19 · 35 · 67초가 패킷으로 맞았다.
- `Connection timed out`은 각 JVM 시작부터 133.0 · 136.2 · 136.5초, 2회차는 132.5 · 132.9 · 133.4초. 커널 문서의 131초보다 1 ~ 5초 늦다. 첫 SYN이 288ms 떨어진 두 연결이 9번째 SYN부터 **같은 ms**에 나갔다(20304.558 · 20304.563, 2회차도 1ms 안). 먼 타이머를 묶어 거칠게 울린 것으로 본다(**추정**).
- 끝에 RST · FIN은 없다. 커널은 조용히 포기한다.

</details>

### 3-5. 버리는 범위가 넓으면 — ARP

위 명령은 18410에서 나가는 패킷만 버린다. 처음에는 서버의 `eth0` 전체에 `netem loss 100%`를 걸었다. 그랬더니 다른 일이 생겼다.

```text
      18ms  connect pkt-lab-srv:18410
   3,098ms  java.net.NoRouteToHostException: No route to host
 00:00:00.000000 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
 00:00:01.007323 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
 00:00:02.031139 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
```

(필터 `port 18410 or arp`, 1회. 요청이 매번 두 줄씩 찍혀 한 줄만 옮겼다. 까닭은 확인하지 못했다.)

**SYN이 한 번도 나가지 않았다.** 같은 네트워크에서는 IP 패킷 전에 ARP(이 IP의 하드웨어 주소를 묻는 방송)로 상대를 찾는다. ARP 답까지 버려지니 세 번 묻고 3.1초에 `No route to host`였다. **같은 서브넷의 꺼진 기계**는 이렇게, 라우터 너머에서 버리는 방화벽은 3-4처럼 보인다.

다시 돌린 회차는 ARP 항목이 남아 있어 SYN이 7개 나갔고, 5초부터 ARP를 여섯 번 묻다가 14.3초에 `No route to host`였다(runbook 끝).

### 3-6. 한 표로

| 자바가 본 것                                     | 걸린 시간    | 패킷에서 볼 것                                           |
| ------------------------------------------------ | ------------ | -------------------------------------------------------- |
| `ConnectException: Connection refused`           | 수 ms        | `[S]` 바로 뒤 상대의 `[R.]`. 그 포트에 듣는 프로그램이 없다 |
| `SocketException: Connection reset`              | 즉시         | 상대의 `[R.]`. FIN 없이 RST만 왔다                       |
| `read()` = -1 (HTTP 클라이언트면 "응답 도중 끝") | 즉시         | 상대의 `[F.]`. 뒤에 `[R.]`가 붙어도 FIN이 먼저 읽힌다    |
| 위 둘이 **쉬던 연결**을 다시 쓸 때               | 즉시         | 내 요청보다 앞선 상대 `[F.]`, 요청 뒤 `[R]`              |
| `SocketTimeoutException: Read timed out`         | 읽기 타임아웃 | 요청에 `[.]`는 왔는데 데이터가 없다. 끝은 내 `[F.]`     |
| `SocketTimeoutException: Connect timed out`      | connect 타임아웃 | `[S]`만 1초 간격으로 되풀이                           |
| `ConnectException: Connection timed out`         | 약 132 ~ 137초 | `[S]` 11개(1초 × 5, 그 뒤 두 배씩)                    |
| `NoRouteToHostException: No route to host`       | 약 3 ~ 14초  | ARP 요청만 1초 간격으로 되풀이. SYN은 없거나 몇 개      |

---

## 4. ss로 지금 연결 보기

`ss`(socket statistics)는 커널이 지금 쥔 소켓마다의 상태를 본다. 패킷을 뜰 권한이 없어도 쓸 수 있는 때가 많다.

| 옵션            | 뜻                                              |
| --------------- | ----------------------------------------------- |
| `-t`            | TCP 소켓만                                      |
| `-n`            | 이름 풀이 없이 숫자로                           |
| `-l` · `-a`     | 듣는(LISTEN) 소켓만 · 듣는 것과 연결 모두       |
| `-i`            | 소켓마다 커널 내부 값(rtt · rto · cwnd …)       |
| `state <상태>`  | 그 상태만. `time-wait` · `close-wait` · `established` … |
| `dst :포트` · `sport :포트` | 상대 포트 · 내 포트로 거르기        |

### 4-1. 듣는 소켓

```bash
docker exec pkt-lab-srv ss -lnt
```

```text
State  Recv-Q Send-Q Local Address:Port  Peer Address:Port
LISTEN 0      4096      127.0.0.11:42105      0.0.0.0:*
LISTEN 0      128                *:18410            *:*
LISTEN 0      128                *:18413            *:*
...
```

LISTEN 줄의 `Send-Q`는 accept 대기열 한도(`new ServerSocket(port, 128)`의 128), `Recv-Q`는 지금 쌓인 연결 수다([TCP 심화 4절](../tcp/concept.md#4-서버가-accept를-미루면)). `Recv-Q`가 `Send-Q`에 붙어 있으면 앱이 accept를 못 따라간다. `127.0.0.11`은 Docker의 DNS다.

### 4-2. 연결 하나 들여다보기

`hold`는 연결 하나로 0.2초마다 GET을 50번 보낸다. 그동안 `ss -tni`를 보고, 긴 줄에서 칸 몇 개만 고른다.

```bash
docker exec -d pkt-lab-cli bash -c 'cd /lab && java Call.java hold'
docker exec pkt-lab-cli ss -tni dst :18410
docker exec pkt-lab-cli ss -tni dst :18410 | tr ' ' '\n' \
  | grep -E '^(rto|rtt|minrtt|cwnd|retrans|bytes_acked):'
```

| 칸                   | 뜻                                                              |
| -------------------- | --------------------------------------------------------------- |
| `rtt:평균/흔들림`    | 커널이 잰 왕복 시간(ms)                                         |
| `minrtt`             | 지금까지 본 가장 짧은 왕복                                      |
| `rto`                | 재전송 타이머(ms). ACK가 이만큼 안 오면 다시 보낸다             |
| `cwnd`               | 혼잡 창. ACK 없이 한 번에 내보낼 수 있는 패킷 수                |
| `retrans:지금/누적`  | 다시 보낸 패킷 수. 재전송이 없으면 칸 자체가 없다               |
| `bytes_acked`        | 상대가 받았다고 확인한 바이트                                   |

> **예측.** 지금 왕복은 0.1ms 안쪽이다. 그럼 `rto`는 얼마일까? ① 1ms 안쪽(왕복의 몇 배) ② 200ms 언저리 ③ 1초(RFC 6298이 권하는 최솟값). 서버가 18410에서 내보내는 패킷을 100ms씩 늦추면(`pkt.sh netem 'delay 100ms'`) `rtt`와 `rto`는?

<details>
<summary>답 펼치기</summary>

세 번씩, 다시 돌린 1회를 더해 쟀다(runbook ⑤ · 끝). 왼쪽이 클라이언트, 오른쪽이 서버의 같은 연결이다.

| 조건       | 클라이언트 `rtt` · `rto`        | 서버 `rtt` · `rto`              |
| ---------- | ------------------------------- | ------------------------------- |
| 그대로     | 0.211 ~ 0.38ms · **201ms**      | 0.020 ~ 0.048ms · **201ms**     |
| 100ms 지연 | 100.7 ~ 102.0ms · **301 ~ 303ms** | 100.6 ~ 101.5ms · **301 ~ 302ms** |

- 왕복이 0.02ms여도 `rto`는 201ms다. Linux는 바닥을 200ms로 둔다(`tcp_rto_min_us` 200000). RFC 6298은 1초를 권한다(SHOULD).
- 지연 100ms면 약 300ms다. 대략 "평균 왕복 + max(흔들림 × 4, 200ms)" = 100 + 200이다.
- 서버의 내보냄에만 걸었는데 양쪽 `rtt`가 다 100ms다. 왕복에는 한쪽 길만 늦어도 들어간다.

</details>

5절에서 이 `rto`가 앱의 응답 시간에 그대로 찍힌다.

### 4-3. 끝난 연결이 남기는 것

```bash
docker exec pkt-lab-srv ss -tan state time-wait
docker exec pkt-lab-srv ss -tan state close-wait
```

> **예측.** 1절 `ok`(서버가 먼저 FIN)와 `keep`(클라이언트가 먼저 FIN)을 한 번씩 돌린 뒤, TIME_WAIT는 각각 어느 컨테이너에 남을까? 3-3 `silent`(서버 앱이 닫지 않음) 뒤에는 서버에 무엇이 남을까?

<details>
<summary>답 펼치기</summary>

(세 번씩, runbook ⑥.) `ok` 뒤에는 **서버**에, `keep` 뒤에는 **클라이언트**에 TIME_WAIT가 남았다. "첫 FIN을 보낸 쪽"이다(Linux 60초, [TCP 심화 3-2](../tcp/concept.md#3-2-time_wait는-언제-사라지나)).

`silent` 뒤 서버에는 **CLOSE_WAIT**(상대 FIN은 받았는데 내 앱이 아직 `close()`하지 않음)가, 클라이언트에는 FIN_WAIT2(상대 FIN을 기다림, `tcp_fin_timeout` 60초)가 남았다. CLOSE_WAIT는 앱이 닫을 때까지 남는다.

</details>

CLOSE_WAIT가 계속 느는 서버는 **내 코드가 연결을 닫지 않는** 버그(닫지 않은 응답 객체, 반납하지 않은 커넥션)를 의심한다. TIME_WAIT가 많은 것은 대개 정상, CLOSE_WAIT가 많은 것은 대개 버그다.

---

## 5. tc netem — 느리고 잃는 네트워크 흉내

`tc`는 Linux가 패킷을 내보내는 줄(queueing discipline, qdisc)을 바꾼다. 그중 `netem`(network emulator)은 내보내는 패킷을 늦추거나 버린다. 권한이 필요해 두 컨테이너는 `--cap-add NET_ADMIN`으로 띄웠다(6-1). 가장 단순한 모양은 장치 전체에 거는 것이다.

```bash
tc qdisc add dev eth0 root netem delay 100ms     # 내보내는 것 모두 100ms 늦게
tc qdisc change dev eth0 root netem loss 5%      # 바꾸기
tc qdisc del dev eth0 root                       # 지우기 (꼭 한다)
tc -s qdisc show dev eth0                        # 지금 설정과 버린 개수
```

이 노트는 3-5의 ARP 사고를 피하려고 서버가 **18410에서 내보내는 패킷에만** 건다(`pkt.sh netem '<인자>'`).

```bash
tc qdisc add dev eth0 root handle 1: prio        # 내보내는 줄을 띠 셋으로
tc qdisc add dev eth0 parent 1:3 handle 30: netem delay 100ms   # 셋째 띠에만
tc filter add dev eth0 parent 1: protocol ip \
  u32 match ip sport 18410 0xffff flowid 1:3     # 18410에서 나가면 셋째 띠로
```

알아 둘 것 둘.

- **netem은 내보내는 길에 건다.** 서버에 걸면 서버 → 클라이언트 길만 바뀐다. 왕복에는 그래도 다 들어간다(4-2).
- **netem은 tcpdump보다 앞에서 버린다.** 내보내는 패킷은 qdisc를 지난 뒤 잡힌다. 3-4 때 서버에서도 떴는데 SYN-ACK가 한 줄도 없었다(1회, runbook ④). 실제 네트워크라면 길 중간에서 사라지니 보낸 쪽 캡처에 남는다. 그래서 이 노트의 캡처는 받는 쪽(클라이언트)에서 읽는다. tc-netem 설명서도 실제와 가까운 TCP 시험은 받는 쪽 들어오는 길에 걸라고 적는다.

### 5-1. 지연 100ms — 새 연결은 왕복 둘, keep-alive는 하나

> **예측.** 왕복을 100ms로 만들고 요청 20번을 보낸다. 요청마다 새 연결(`new`)과 연결 하나(`keep`)의 중앙값은? ① 둘 다 약 100ms ② `new` 약 200ms · `keep` 약 100ms ③ `new` 약 300ms · `keep` 약 100ms

```bash
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 20 new && java Bench.java 20 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

**②**다. 네 번 돌렸다(runbook ⑦ · 끝).

| 방식   | p50                   | 최대                  |
| ------ | --------------------- | --------------------- |
| `new`  | 203.1 ~ 204.0ms       | 205.4 ~ 207.1ms       |
| `keep` | 101.7 ~ 102.4ms       | 103.5 ~ 104.3ms       |

새 연결은 요청 전에 SYN → SYN-ACK 왕복을 한 번 더 한다. 패킷으로 보면 이렇다(`ok`, 1회차).

```text
     0.000  cli:53684 → srv:18410 [S]    667100992                64240     0
   102.212  srv:18410 → cli:53684 [S.]   1101891981  667100993    65160     0
   102.264  cli:53684 → srv:18410 [.]                1              126     0
   112.510  cli:53684 → srv:18410 [P.]   1:57        1              126    56
   213.067  srv:18410 → cli:53684 [.]                57             128     0
   213.077  srv:18410 → cli:53684 [P.]   1:64        57             128    63
```

`[S]` → `[S.]` 102ms, 요청 → 응답 101ms. **내가 보낸 것과 상대 답 사이**가 곧 왕복이다(1절에서는 0.05ms).

</details>

HTTPS면 TLS 핸드셰이크가 왕복을 더한다([외부 호출 5절](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait), 자세히는 TLS/HTTPS 노트(준비 중)).

### 5-2. 손실 — 평균은 그대로, 꼬리가 계단이 된다

이번에는 서버가 18410에서 내보내는 패킷(응답 · ACK)을 무작위로 버린다. 연결 하나로 500번 보낸다. 왕복은 다시 0.1ms 안쪽이다.

> **예측.** 손실 5%에서 p50 · p99는 어떻게 될까? ① 둘 다 5%쯤 느려진다 ② p50은 그대로, p99가 수 ms ③ p50은 그대로, p99가 **200ms** 언저리. 20%면 p90은?

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

`keep` 500번, 타임아웃 없이와 읽기 타임아웃 1초를 네 번씩(다시 돌린 1회 포함), 모두 여덟 번이다(runbook ⑧ · 끝). 범위로 적는다.

| 손실 | p50          | p90             | p99                 | 최대                  |
| ---- | ------------ | --------------- | ------------------- | --------------------- |
| 0%   | 0.1 ~ 0.2ms  | 0.2 ~ 0.4ms     | 0.5 ~ 1.5ms         | 1.1 ~ 3.2ms           |
| 1%   | 0.1 ~ 0.2ms  | 0.2 ~ 0.5ms     | 0.8 ~ 204.3ms       | **202.7 ~ 211.6ms**   |
| 5%   | 0.1 ~ 0.3ms  | 0.4 ~ 0.9ms     | **207.6 ~ 209.8ms** | 210.2 ~ 417.5ms       |
| 20%  | 0.2 ~ 0.4ms  | **206.8 ~ 208.3ms** | 414.4 ~ 823.6ms | 616.5 ~ 3,352.5ms     |

**③**이다. 중앙값은 20%에서도 그대로고, 꼬리가 **200 · 400 · 600ms …의 계단**에 섰다. `Bench`가 50ms 넘은 요청을 100ms 단위로 센 줄이다(손실 20%, runbook ⑨ 1회차).

```text
  50ms 넘은 요청(100ms 단위): 200ms×88 400ms×22 600ms×2 800ms×3
                              1600ms×1 3300ms×1
```

</details>

### 5-3. 계단은 어디서 오나 — 재전송 타이머

응답이 버려지면 서버는 ACK를 기다리다 다시 보낸다. 기다림이 4-2의 `rto`(201ms)다. 다시 보낸 것도 버려지면 또 기다린다. 1%의 최대 200ms 남짓, 20%의 p90 207ms가 이 계단이다.

그런데 칸이 **200 · 400 · 600 · 800ms**로 같은 폭이다. RTO는 놓칠 때마다 두 배여야 한다(RFC 6298 5.5). 서버의 커널 카운터를 500번 앞뒤로 읽었다(`nstat`, 손실 20%, 3회, runbook ⑨).

| 카운터                 | 뜻                                      | 늘어난 수     |
| ---------------------- | --------------------------------------- | ------------- |
| `TcpRetransSegs`       | 다시 보낸 패킷                          | 125 ~ 157     |
| `TcpExtTCPLossProbes`  | 꼬리 손실 탐침(TLP)을 보낸 횟수         | 86 ~ 104      |
| `TcpExtTCPTimeouts`    | RTO가 울린 횟수                         | 35 ~ 52       |

다시 보낸 것의 대부분이 **TLP**(tail loss probe, RFC 8985)였다. 마지막 패킷의 ACK가 안 오면 RTO보다 먼저 그 패킷을 "탐침"으로 한 번 더 보내는 장치다. 같은 폭의 칸이 이어지다 1,400 ~ 3,400ms로 튀는 까닭은 끝까지 따라가지 않았다(**확인하지 못함**).

패킷으로는 이렇다. 응답이 버려지자 **클라이언트도** 요청을 다시 보냈다(손실 20%, `Bench 30 keep`을 뜬 2회차, runbook ⑩).

```text
    17.620  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.381  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.430  srv:18410 → cli:44288 [P.]   397:441     371            128    44
   227.442  srv:18410 → cli:44288 [.]                371            128     0
            └ SACK {334:371}
```

- 같은 `seq 334:371`이 210ms 간격으로 두 번이다. 요청의 ACK(응답에 얹힌)가 안 오자 클라이언트가 다시 보냈다. **같은 seq 두 번 = 재전송**이다.
- 서버 마지막 줄의 SACK `{334:371}`은 ack 371 **앞쪽**이다. "두 번 받았다"는 뜻이다(D-SACK, RFC 2883).

64KB 응답(패킷 수십 개)에서는 중간 하나가 빠지자 받는 쪽이 SACK으로 "그 뒤는 받았다"를 알렸고, 보낸 쪽은 기다리지 않고 빠진 것만 곧바로 다시 보냈다(runbook ⑪). 계단은 **끝 쪽**이 버려질 때 생긴다. 작은 응답은 패킷 하나가 곧 끝이다.

### 5-4. 읽기 타임아웃 1초는 언제 터지나

> **예측.** 손실 20%에 읽기 타임아웃 1초로 1,500번 보낸다. 타임아웃은 몇 번 날까? ① 0 ~ 몇 번 ② 수십 번 ③ 수백 번. 왕복 100ms에 같은 손실이면?

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 1500 keep 1000'
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 300 keep 1000'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

세 번씩. 넷째 값은 다시 돌린 것이다(runbook ⑫ · 끝).

| 조건                  | 요청  | 타임아웃      | 계단(100ms 단위, 3회차)                         |
| --------------------- | ----- | ------------- | ----------------------------------------------- |
| 손실 20%              | 1,500 | **0 · 2 · 0 · 3** | 200×237 400×48 600×5 800×8                      |
| 왕복 100ms + 손실 20% | 300   | **2 · 1 · 9 · 1** | 100×230 400×47 700×6 1000×9 …                   |

같은 기계 안에서는 1초까지 다섯 칸이라 드물었다. 왕복 100ms면 칸이 300ms로 넓어져(`rto` 약 300ms) **세 칸이면 1초**다.

</details>

읽기 타임아웃은 **왕복과 rto를 보고** 정한다. "평소 50ms니 1초면 넉넉하다"는 왕복이 짧은 길에서만 맞다. 타임아웃 난 요청을 재시도할 때는 이미 도착했을 수 있다는 것도 잊지 않는다([외부 호출 8-4](../resilience/concept.md#8-4-중복--타임아웃은-실패가-아니라-모름이다)). 꼬리를 백분위로 읽는 법은 [지연 측정 2절](../latency/concept.md#2-지연은-숫자-하나가-아니라-분포다).

### 5-5. 손실이 있는 길의 새 연결 — 1초 계단

> **예측.** 손실 5%에서 요청마다 새 연결을 열면(`new`) 300번 중 1초를 넘는 요청이 있을까? 연결 하나(`keep`)는?

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 300 new && java Bench.java 300 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

세 번. 넷째 값은 다시 돌린 것이다(runbook ⑬ · 끝).

| 방식   | 1초 넘음        | 계단(100ms 단위, 1회차)               |
| ------ | --------------- | ------------------------------------- |
| `new`  | **12 · 17 · 25 · 11** | 200×2 1000×9 1100×2 1200×1           |
| `keep` | 0 · 0 · 0 · 0   | 200×15 800×1                          |

새 연결의 계단은 **1초**다. SYN-ACK가 버려지면 SYN은 1초 뒤에 다시 간다. 맺기 전에는 왕복을 잰 적이 없어 첫 타이머가 1초다(RFC 6298 2.1, 3-4와 같은 1초). runbook ⑪ 1회차에 그 장면(연결 1,064ms)이 찍혀 있다.

</details>

손실이 있는 길에서 keep-alive는 **1초 계단을 피한다.** connect 타임아웃을 딱 1초로 걸면 이런 연결은 재전송 직전에 잘린다([TCP 심화 4-3](../tcp/concept.md#4-3-자리가-나면-바로-들어갈까)).

**끝나면 지운다.** `pkt.sh clear` 뒤 `noqueue`가 보이면 지워진 것이다. `pkt.sh down`이면 컨테이너와 함께 사라진다.

---

## 6. 운영에서 뜰 때

쿠버네티스 쪽은 **실행해 보지 않았다.** 이름과 원리만 적는다.

### 6-1. 권한

| 도구        | 필요한 것                               | 이 노트에서 확인                                          |
| ----------- | --------------------------------------- | --------------------------------------------------------- |
| `tcpdump`   | root이거나 `CAP_NET_RAW`                | Docker 기본 권한으로 됐고, `--cap-drop NET_RAW`면 실패     |
| `tc`        | `CAP_NET_ADMIN`                         | Docker 기본 권한으로는 `Operation not permitted`           |
| `ss`        | 내 소켓은 그냥, `-p`(프로세스)는 권한 따라 | 이 노트는 `-p`를 쓰지 않았다                           |

(runbook ⑭, 1회.) 권한을 막아 둔 운영 컨테이너가 많다. 길은 셋이다. 어느 길이든 그 환경의 승인 규칙을 먼저 따른다.

- **같은 netns에 도구 컨테이너를 붙인다.** Pod 안 컨테이너는 네트워크 공간(netns)을 나눠 쓴다. `kubectl debug -it <파드> --image=<tcpdump 이미지> --target=<앱 컨테이너>`로 임시 컨테이너(ephemeral container)를 붙이면 앱의 트래픽이 보인다. Docker는 `docker run --network container:<이름>`.
- **노드에서 뜬다.** 파드의 가상 장치(veth)를 노드에서 뜬다.
- **`ss`와 카운터부터.** 패킷 없이도 rtt · 재전송(4절) · `nstat`(5-3)이 많은 것을 말한다.

### 6-2. 패킷에는 비밀이 담긴다

평문 HTTP라면 헤더가 그대로 보인다. `Authorization` 헤더를 단 curl을 18414로 보내고 `-A`로 떴다(3회, runbook ⑮).

```text
GET / HTTP/1.1
Host: pkt-lab-srv:18414
User-Agent: curl/8.18.0
Accept: */*
Authorization: Bearer test-token-123
```

- HTTPS면 내용은 안 보인다. 주소 · 포트 · 시각 · 크기 · 플래그는 보이니, 이 노트에서 읽은 것(누가 끊었나, 재전송, 왕복)은 그대로 읽힌다.
- 평문 내부망이면 토큰 · 쿠키 · 개인정보가 pcap에 남는다. **pcap은 비밀번호 파일처럼 다룬다.** 메신저에 올리지 않고, 다 쓰면 지운다.
- 내용이 필요 없으면 `-s 96`(패킷마다 앞 96바이트만)처럼 자른다. 같은 요청이 `Host: pkt-lab-`에서 잘려 네 번 모두 토큰이 남지 않았다. 잘리는 자리는 머리 길이에 따라 다르니 확인한다.

### 6-3. 디스크와 부하

화면에 찍는 대신 파일로 남기고, 크기에 한도를 건다.

```bash
tcpdump -i eth0 -nn -c 10000 -w /tmp/a.pcap 'port 443'       # 1만 개에서 멈춤
tcpdump -i eth0 -nn -C 100 -W 5 -w /tmp/a.pcap 'port 443' # 100MB×5 돌려쓰기
tcpdump -i eth0 -nn -G 600 -w '/tmp/a-%H%M.pcap' 'port 443'  # 10분마다 새 파일
```

`-C`의 단위는 백만 바이트, `-W`와 같이 쓰면 그 수만 남기고 덮어쓴다(tcpdump 설명서). 바쁜 서버를 필터 없이 뜨면 디스크 · CPU를 먹고 끝에 `packets dropped by kernel`이 0이 아니게 나온다. **필터 먼저, 그다음 크기 한도.**

### 6-4. 어디서 뜨나

되면 양쪽에서 뜬다. 한쪽만으로는 "보냈는데 안 왔다"와 "안 보냈다"를 못 가른다. 프록시가 있으면 양쪽 연결을 따로 본다.

---

## 7. 다 했다면

### 할 수 있다

- [ ] **노트를 닫고** 1절 `ok`의 10줄을 보며 줄마다 무엇인지(연결 맺기 · 요청 · 응답 · 끊기)와 누가 먼저 끊었는지 말한다. 확인: `docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok`
- [ ] tcpdump 한 줄에서 플래그 · seq · ack · win(`wscale` 곱하기) · length를 읽고, `[R.]`와 `[R]`의 차이를 말한다. 확인: `CAP_RAW=1`로 `stale`을 떠서 원본 줄을 읽는다
- [ ] 3-6 표를 보지 않고 `Connection refused` · `Connection reset` · `Read timed out` · `Connect timed out` · `Connection timed out` 다섯을 패킷 모양으로 말한다. 확인: 3절의 다섯 명령과 `ctimeout`
- [ ] `ss -tni`에서 `rtt` · `rto` · `retrans`를 찾고, `pkt.sh netem 'delay 100ms'` 전후로 `rto`가 201에서 300 언저리로 바뀌는 것을 직접 본다. 확인: 4-2의 명령
- [ ] 응답 시간이 200ms · 400ms 계단에 몰린 그래프를 보고 재전송을 의심하는 근거를 말하고, `nstat`의 `TcpRetransSegs`로 확인하는 법을 안다. 확인: 5-2를 `loss 5%`로 돌리고 서버에서 `nstat TcpRetransSegs`

### PR · 운영 리뷰에서 물어볼 것

| 보이는 것                                                 | 물어볼 것                                                                                         |
| --------------------------------------------------------- | ------------------------------------------------------------------------------------------------- |
| "외부 API가 느리다"는 장애 보고                           | 요청 뒤 상대의 ACK는 바로 왔나? ACK는 빨랐는데 응답이 늦으면 상대 앱이다(3-3)                     |
| 응답 시간 분포가 200 · 400 · 600ms에 몰린다               | 재전송이 아닌가? `nstat`의 재전송 카운터가 같이 늘었나?(5-2 · 5-3)                                |
| 지연이 1초 · 2초 · 3초 근처에 몰린다                      | SYN이 버려지나? 새 연결에서만 생기나(5-5 · 3-4)                                                   |
| 왕복이 긴 외부 API에 읽기 타임아웃 1초                    | 왕복 · rto로 계산하면 손실 몇 번이 1초인가?(5-4)                                                  |
| "Connection reset이 났으니 상대가 죽었다"                  | 상대가 `SO_LINGER 0`으로 닫았거나, 쉬던 연결을 다시 쓴 것은 아닌가? 상대 FIN이 먼저 와 있었나(3-1 · 3-2) |
| 서버에 CLOSE_WAIT가 계속 는다                             | 내 코드가 응답 · 커넥션을 닫지 않는 곳은?(4-3)                                                     |
| 평문 HTTP 구간을 tcpdump로 떠서 공유하자                  | 토큰 · 쿠키가 담기지 않나? `-s`로 자르거나 파일을 어떻게 지우나(6-2)                               |

### 핵심 정리 (복습용)

1. `Connection: close` 요청 하나는 패킷 **10개**(요청 · 응답은 4개), keep-alive 둘째 요청은 **2개**를 더했다. 첫 FIN을 보낸 쪽에 TIME_WAIT가 남는다.
2. tcpdump 한 줄 = 시각 · 보낸 쪽 > 받는 쪽 · 플래그 · seq · ack · win · length. 늘 `-nn`, 필터 먼저.
3. 상대가 RST를 보내도 JDK 서버는 FIN을 먼저 보내서, 자바 클라이언트는 `read() = -1`을 먼저 봤다. `SO_LINGER 0`일 때만 `Connection reset`이었다.
4. SYN에 답이 없으면 1초 × 5번, 그 뒤 두 배씩 모두 10번 다시 보내고 132 ~ 137초에 포기했다. ARP조차 답이 없으면 3초 만에 `No route to host`였다.
5. `rto`는 왕복 0.02ms에도 201ms, 왕복 100ms면 약 300ms. 손실이 있으면 응답 시간이 그 **계단**에 서고, 새 연결은 **1초** 계단을 탔다. 왕복 100ms + 손실 20%면 읽기 타임아웃 1초가 300번에 1 ~ 9번 터졌다.

### 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것                                | 언제 볼까                                                              |
| -------------------------------------------------------- | ---------------------------------------------------------------------- |
| Wireshark · termshark(화면으로 pcap 읽기)                | 패킷 수천 개를 흐름별로 묶어 보거나 재전송 표시를 자동으로 받고 싶을 때 |
| BPF 필터 문법(`tcp[tcpflags]` 등)                        | 플래그 · 바이트로 거르는 필터를 직접 짤 때                             |
| eBPF 도구(`tcpretrans`, `tcplife` 등 bcc · bpftrace)     | 패킷을 뜨지 않고 재전송 · 연결 수명을 커널에서 바로 셀 때              |
| MTU · 경로 MTU 찾기(PMTUD), MSS                          | 큰 요청만 멈추거나, VPN · 터널 뒤에서 일부 응답만 안 올 때             |
| 혼잡 제어 알고리즘(cubic · BBR), `cwnd`의 변화           | 먼 거리 · 큰 파일 전송의 처리량을 볼 때                                |
| SACK · D-SACK · RACK · TLP의 세부 규칙                   | 5-3의 "같은 폭의 계단"을 끝까지 따질 때                                |
| `iptables`의 DROP과 REJECT                               | 방화벽이 timeout(DROP)을 만드나 refused(REJECT)를 만드나 가를 때       |
| netem을 받는 쪽 들어오는 길에 걸기(ifb)                  | 이 노트의 "netem은 tcpdump보다 앞에서 버린다"를 피해 실제와 같게 뜰 때 |
| TLS 핸드셰이크를 패킷으로                                | TLS/HTTPS 노트(준비 중)에서                                            |

### 이 노트가 확인하지 못한 것

- **계단의 폭**(5-3). 같은 폭인 이유와 두 배로 벌어지는 때. 카운터는 첫 재전송이 대부분 TLP라는 것까지만 보여 준다.
- **긴 타이머가 늦게 울린 이유**(3-4의 132 ~ 137초), **quickack**(1절), **ARP 두 줄**(3-5). 커널 소스로 확인하지 않았다.
- **실제 네트워크.** 모두 한 기계 안이다. 길 중간의 손실이 보낸 쪽 캡처에 원래 패킷을 남기는 모양은 직접 보지 못했다.
- **쿠버네티스에서 뜨기.** `kubectl debug`는 실행하지 않았다.

### 더 보기

- [runbook.md](runbook.md) — 명령 · 회차별 원본 출력 · 다운로드 기록
- 실험 파일: [`lab/`](lab/)
- 출처: [tcpdump 설명서](https://www.tcpdump.org/manpages/tcpdump.1.html) · [tc-netem(8)](https://man7.org/linux/man-pages/man8/tc-netem.8.html) · [ss(8)](https://man7.org/linux/man-pages/man8/ss.8.html) · [Linux ip-sysctl](https://docs.kernel.org/networking/ip-sysctl.html) · [RFC 6298 RTO](https://www.rfc-editor.org/rfc/rfc6298) · [RFC 2018 SACK](https://www.rfc-editor.org/rfc/rfc2018) · [RFC 2883 D-SACK](https://www.rfc-editor.org/rfc/rfc2883) · [RFC 8985 RACK-TLP](https://www.rfc-editor.org/rfc/rfc8985) · [kubectl debug](https://kubernetes.io/docs/tasks/debug/debug-application/debug-running-pod/)
- 관련: [TCP 심화](../tcp/concept.md) · [리버스 프록시 3절](../reverse-proxy/concept.md#3-502와-504--프록시가-무엇을-못-받았나) · 이름 풀이가 느린 경우는 DNS 노트(준비 중)

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [외부 호출과 장애 전파](../resilience/concept.md) — 2 · 4 · 5절
- 다음: [측정을 믿을 수 있나](../latency/concept.md) — 5절의 계단 같은 꼬리 지연을 백분위로 읽는 법

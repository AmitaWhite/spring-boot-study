# 패킷 직접 보기 — tcpdump · ss · tc netem

> **실무 노트** — [외부 호출과 장애 전파](../resilience/concept.md) 2 · 4 · 5절에서 갈라졌다. 그 노트는 "연결 · 읽기 타임아웃이 어디서 멈추나"를 자바 쪽 시간으로만 쟀다. 이 노트는 같은 장면을 **선 위의 패킷**으로 본다. [TCP 심화](../tcp/concept.md)가 건너뛴 "`tcpdump`로 SYN · ACK를 직접 찍기"도 여기서 한다.

"외부 API가 느려요." 느린 게 네트워크일까, 상대 서버일까? 패킷 몇 줄로 가를 수 있을까?
로그에 `Connection reset`이 찍혔다. 누가 먼저 끊었을까? 상대가 끊으면 늘 `reset`이 찍힐까?
connect 타임아웃이 없으면 스레드가 오래 붙잡힌다([TCP 심화 4-2 타임아웃을 안 걸면](../tcp/concept.md#4-2-타임아웃을-안-걸면)). 그동안 선 위에서는 무슨 일이 일어날까?
패킷이 5%쯤 사라지는 길이면 읽기 타임아웃 1초가 터질까?

답은 패킷에 있다. 패킷을 뜨는 `tcpdump`, 지금 연결을 보는 `ss`, 느리고 잃는 네트워크를 만드는 `tc netem`을 손에 익힌다.

실무와의 거리: 운영에서 패킷을 뜨려면 권한이 필요해 1년 차가 혼자 뜰 일은 드물다([6절 운영에서 뜰 때](#6-운영에서-뜰-때)). 가져갈 것은 셋이다. 예외 글자에서 선 위의 일을 떠올리는 표([3절 끊기는 장면](#3-끊기는-장면--예외-글자와-패킷-짝짓기)), 일정한 간격의 계단 같은 꼬리 지연을 보면 재전송을 의심하는 눈([5절 tc netem](#5-tc-netem--느리고-잃는-네트워크-흉내)), 남이 떠 준 출력을 읽는 법([2절 tcpdump 한 줄 읽기](#2-tcpdump-한-줄-읽기)).

절차와 회차별 원본 출력은 [runbook.md](runbook.md), 실험 파일은 [`lab/`](lab/)에 있다. 용어가 막히면 [용어집 패킷 보기](../basics/glossary.md#패킷-보기)를 본다.

> **먼저 읽으면 좋은 것**
>
> - [기초 04 4-2 3-way handshake](../basics/04-network.md#4-2-연결-맺기--3-way-handshake) **(가장 중요)**
> - [외부 호출 2절](../resilience/concept.md#2-외부-호출-한-번의-일생--어디서-멈출-수-있나) — [3절 끊기는 장면](#3-끊기는-장면--예외-글자와-패킷-짝짓기)의 표가 이것을 패킷으로 옮긴다

환경: 맥(Intel i5-8259U) 위의 OrbStack, Linux 커널 7.2.12, 이미지 `pkt-lab:local`(`eclipse-temurin:21-jdk` + tcpdump 4.99.6 · iproute2 6.19.0, runbook 0절 "준비"), JDK 21.0.13. 컨테이너 둘을 Docker 네트워크 하나에 붙였다(왕복 1ms 안쪽). 2026-12-27에 쟀고 횟수는 표마다 적었다(대개 3회).

예제는 끝까지 이 실험 환경 하나다. 서버 컨테이너의 `Srv.java`가 포트마다 다른 장면을 맡고, 클라이언트 컨테이너에서 장면 이름(`ok` · `refused` …)으로 하나씩 부른다(1절 그림).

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

서버 [`Srv.java`](lab/Srv.java)는 포트마다 다르게 군다. 이 절이 쓰는 18410은 GET마다 `hello\n`(6바이트)을 답하고 연결을 이어 둔다. 요청에 `Connection: close`가 있으면 응답 뒤 서버가 닫고, 쉬는 연결은 30초 뒤 닫는다. 나머지 포트(18411 ~ 18415, 대조군 perl 서버 18416)는 끊기는 장면을 하나씩 맡는다([3절 끊기는 장면](#3-끊기는-장면--예외-글자와-패킷-짝짓기)의 표). 클라이언트 [`Call.java`](lab/Call.java)는 HTTP 요청을 소켓에 직접 쓴다. 라이브러리의 연결 풀 · 재시도를 빼고 패킷만 보려는 것이다. 그림의 [`Bench.java`](lab/Bench.java)는 요청을 여러 번 보내 걸린 시간의 분포를 찍는 클라이언트로, [5절 tc netem](#5-tc-netem--느리고-잃는-네트워크-흉내)에서 쓴다.

```text
맥
└─ Docker 네트워크 pkt-lab-net (포트는 맥으로 열지 않는다)
   ├─ pkt-lab-srv   java Srv.java   18410 · 18412 ~ 18415
   │                perl unread.pl  18416 (대조군, 3-1)
   └─ pkt-lab-cli   tcpdump + java Call.java · Bench.java
```

레포 루트에서 띄운다. 처음 한 번은 이미지를 만든다. apt로 패키지 목록 약 29MB와 패키지 8.4MB를 받고, 기본 이미지 `eclipse-temurin:21-jdk`가 없으면 477MB를 더 받는다(runbook 0절 "준비").

```bash
# lab/pkt.sh · build · up
bash docs/notes/packets/lab/pkt.sh build
bash docs/notes/packets/lab/pkt.sh up
```

[`cap.sh`](lab/cap.sh)는 클라이언트 컨테이너에서 `tcpdump`를 띄워 두고 명령 하나를 돌린 뒤, 뜬 것을 80칸 표로 줄여 보인다(줄이기 전 원래 모양은 [2절 tcpdump 한 줄 읽기](#2-tcpdump-한-줄-읽기)).

> **예측.** `Connection: close`를 붙인 GET 하나를 보낸다. 응답 본문은 `hello\n` 6바이트다. 이 요청 하나에 선 위로 오가는 TCP 패킷은 몇 개일까? (1) 2개(요청 · 응답) (2) 6개 (3) 10개 (4) 14개. 연결 하나로 GET을 **두 번** 보내면, 둘째 요청은 몇 개를 더할까?

```bash
# lab/cap.sh → lab/Call.java · main() 장면 ok · keep
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java keep
```

`ok`는 18410에 `Connection: close`를 붙인 GET 한 번, `keep`은 연결 하나로 GET 두 번을 보내고 클라이언트가 `close()`한다. `cap.sh`는 `tcpdump`를 먼저 띄우고 1초 뒤 명령을 돌리고, 명령이 끝나고 1초(`CAP_WAIT`) 더 뜬 뒤 멈춘다.

**출력 읽는 법** — 출력은 빈 줄을 사이에 두고 둘이다. 위는 `Call.java`가 찍은 줄로, 왼쪽 숫자는 **프로그램이 시작한 때부터**의 ms다. 아래는 뜬 패킷 표로, 한 줄이 패킷 하나다. `시각(ms)`은 **첫 패킷부터**의 ms라 위의 ms와 기준이 다르다. `보낸 쪽 → 받는 쪽`은 IP를 컨테이너 이름(`cli` · `srv`)으로 바꾼 것이고, `플래그` · `seq` · `ack` · `win` · `길이`는 tcpdump가 찍은 값 그대로다(칸마다의 뜻은 [2절 tcpdump 한 줄 읽기](#2-tcpdump-한-줄-읽기)). 이후 절의 출력도 모두 이 모양이다.

<details>
<summary>답 펼치기</summary>

`ok`의 2회차다. 세 번 모두 **10개**, 같은 순서였다(runbook ① "요청 하나 — ok · keep").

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

| 줄 | 무엇 |
| --- | --- |
| 1 ~ 3 | 연결 맺기(SYN → SYN-ACK → ACK) |
| 4 · 5 | 요청 56바이트와 그 ACK |
| 6 · 7 | 응답 63바이트(머리 57 + 몸 6)와 그 ACK |
| 8 | **서버가 먼저** FIN (`Connection: close`) |
| 9 | 클라이언트 FIN. 서버 FIN의 ACK도 같이 실림 |
| 10 | 서버가 클라이언트 FIN에 ACK |

요청 · 응답은 4개뿐이고 **6개는 맺고 끊는 데** 썼다. 끊기는 셋이었다(서버 FIN의 ACK를 클라이언트 FIN에 얹었다). 첫 FIN을 보낸 서버가 먼저 끊은 쪽이다.

`keep`은 세 번 모두 12개였다. **둘째 요청은 2개만 더했다.** 요청 `[P.]` 하나, 응답 `[P.]` 하나다.

```text
     9.376  cli:58532 → srv:18410 [P.]   38:75       45             126    37
     9.746  srv:18410 → cli:58532 [P.]   45:89       75             128    44
    11.475  cli:58532 → srv:18410 [F.]   75          89             126     0
```

ACK도 따로 오지 않았다. 서버는 응답에 "요청 받았다(ack 75)"를, 클라이언트는 FIN에 "응답 받았다(ack 89)"를 얹었다. 서버의 ACK만 담은 패킷은 첫 요청 뒤에만 있었다(3회 모두, 연결 초반의 quickack으로 **추정**, runbook ① "요청 하나 — ok · keep").

</details>

---

## 2. tcpdump 한 줄 읽기

`cap.sh`의 표는 줄인 것이다. `tcpdump`가 실제로 찍는 한 줄은 이렇다. 1절 `ok`의 SYN-ACK 줄을 칸마다 끊어 보였다(runbook ① "요청 하나 — ok · keep"의 원본).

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

| 글자 | 이름 | 뜻 |
| --- | --- | --- |
| `S` | SYN | 연결하자. 내 번호는 이것부터 |
| `.` | ACK | 여기까지 받았다. 홀로 오면 "데이터 없는 확인" |
| `P` | PSH | 보낸 쪽이 한 번에 쓴(write) 덩어리의 끝. 데이터는 length로 본다 |
| `F` | FIN | 나는 보낼 것을 다 보냈다(정상 종료) |
| `R` | RST | 이 연결은 없던 것으로(거절 · 강제 종료) |

붙어 나오면 둘 다 켜진 것이다(`[S.]` = SYN + ACK). 연결이 맺어진 뒤에는 거의 모든 패킷이 `.`를 단다. `[.]`에도 데이터가 실린다. 64KB 응답은 `[.]` 1,448바이트 셋 뒤에 `[P.]`가 왔다(runbook ⑪ "큰 응답과 SACK").

RST는 둘로 나뉜다(RFC 9293 3.5.2). 연결이 없거나 닫힌 쪽이 패킷을 받으면, 받은 패킷에 ACK가 있었으면 그 ack 값을 자기 seq로 삼아 **ACK 없이** `[R]`, 없었으면(SYN) seq 0에 ack를 붙여 `[R.]`로 답한다. 살아 있는 연결을 앱이 끊을 때(`SO_LINGER 0` 등)는 `[R.]`다.

**seq · ack.** TCP는 바이트마다 번호를 매긴다. SYN의 시작 번호는 무작위라 큰 수(2481960088)이고, 그 뒤 줄은 tcpdump가 시작 번호를 뺀 **상대 번호**로 보인다(`-S`면 큰 수 그대로). tcpdump는 ACK가 켜진 패킷만 상대 번호로 바꾼다(print-tcp.c). 그래서 `[S]`와 `[R]`은 늘 큰 수다.

- `seq 1:57, length 56` — 1번부터 56바이트(57 앞까지)를 보낸다
- `ack 57` — 56번째 바이트까지 받았다. 다음엔 57번을 달라
- SYN과 FIN은 데이터가 없어도 번호 하나를 쓴다. 그래서 서버 FIN(`seq 64`) 뒤 클라이언트는 `ack 65`를 보냈다

**win.** 받는 쪽이 더 받을 수 있는 양이다. 각자 **자기 SYN에 적은** `wscale`만큼 곱한다. 클라이언트 SYN도 `wscale 9`(512배)라 클라이언트의 `win 126`은 64,512바이트다. 0으로 가면 받는 앱이 못 따라 읽는 중이다.

**options.** SYN에서 쓸 기능을 맞춘다. `mss`(패킷 하나의 데이터 한도), `sackOK`(빠진 조각만 다시 달라고 할 수 있다), `wscale`, `TS`(시각 도장). **length**는 실린 데이터 바이트다.

### 자주 쓰는 옵션

```bash
# 설명용 명령 (레포에 없음) — 실제로 뜨는 곳은 lab/cap.sh
tcpdump -i eth0 -nn 'port 18410'           # 이 포트만, 이름 풀이 없이
tcpdump -i eth0 -nn -A 'port 18410'        # 데이터를 글자로
tcpdump -i eth0 -nn -w /tmp/x.pcap 'port 18410'   # 파일로 남기기
tcpdump -nn -ttttt -r /tmp/x.pcap          # 파일 읽기, 첫 패킷부터의 시각
tcpdump -nn -ttt -r /tmp/x.pcap            # 바로 앞 줄부터의 시각
```

`-i`는 장치(컨테이너는 `eth0`, 모두는 `any`), 따옴표 안이 **필터**(`port` · `host` · `and` · `or` · `not`)다. 시각 차이가 곧 기다린 시간이다.

`-A`로 1절 `ok`의 요청 · 응답을 보면 HTTP가 그냥 글자로 지나간다(runbook ② "내용 보기 — -A", 머리 줄은 줄였다).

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

깨진 글자는 IP · TCP 머리고, 그 뒤가 [기초 04 6-1 그냥 텍스트다](../basics/04-network.md#6-1-그냥-텍스트다)의 HTTP 그대로다. 데이터 패킷만 거르느라 SYN을 뜨지 않아서, 처음 본 요청이 번호의 기준이 됐다. 그래서 1절의 `ack 57`이 여기서는 `ack 56`이다. 평문이면 토큰도 이렇게 보인다([6-2 패킷에는 비밀이 담긴다](#6-2-패킷에는-비밀이-담긴다)).

---

## 3. 끊기는 장면 — 예외 글자와 패킷 짝짓기

[외부 호출 4-1 연결 타임아웃과 읽기 타임아웃](../resilience/concept.md#4-1-연결-타임아웃과-읽기-타임아웃)의 예외 글자가 날 때 선 위에 무엇이 있었는지 본다.

| 포트 | 서버가 하는 일 | `Call.java` 장면 |
| --- | --- | --- |
| 18411 | 아무도 듣지 않는다 | `refused` |
| 18415 | 요청을 읽고 `SO_LINGER 0`으로 닫는다 | `abort` |
| 18412 | (JDK) 요청을 **읽지 않은 채** 0.2초 뒤 `close()` | `unread` |
| 18416 | (perl) 같은 일 — JDK가 아닌 서버의 대조군 | `unread-perl` |
| 18414 | 응답한 뒤 2초 쉬면 닫는다. 클라이언트는 3초 뒤 또 보낸다 | `stale` |
| 18413 | 요청을 읽고 대답하지 않는다. 클라이언트 읽기 타임아웃 1초 | `silent` |

```bash
# lab/cap.sh → lab/Call.java · main() 장면 여섯(위 표)
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18411' java Call.java refused
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18415' java Call.java abort
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18412' java Call.java unread
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18416' \
  java Call.java unread-perl
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18414' java Call.java stale
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18413' java Call.java silent
```

### 3-1. RST가 오면 늘 `Connection reset`일까

> **예측.** `refused`는 패킷이 몇 개일까(1 · 2 · 3개)? `abort` · `unread` · `unread-perl`은 모두 서버가 요청에 답하지 않고 닫는다. 자바 클라이언트는 각각 무엇을 볼까? `SocketException: Connection reset`일까, `read()`가 -1(정상 끝)일까?

<details>
<summary>답 펼치기</summary>

장면마다 세 번 돌렸고, 플래그 순서와 자바가 본 것은 세 번 모두 같았다(runbook ③ "끊기는 장면").

```text
refused  (1회차)
      38ms  java.net.ConnectException: Connection refused
     0.000  cli:53060 → srv:18411 [S]    1938483637               64240     0
     0.043  srv:18411 → cli:53060 [R.]   0           1938483638       0     0

abort  (1회차, 요청과 그 ACK까지 다섯 줄은 뺐다)
      41ms  java.net.SocketException: Connection reset
     5.482  srv:18415 → cli:53204 [R.]   1           38             128     0

unread  (2회차, 앞 다섯 줄은 뺐다)
     232ms  read() = -1 (상대가 닫았다)
   201.073  srv:18412 → cli:40708 [F.]   1           38             128     0
   201.188  srv:18412 → cli:40708 [R.]   2           38             128     0

unread-perl  (1회차, 앞 다섯 줄은 뺐다)
     233ms  java.net.SocketException: Connection reset
   200.670  srv:18416 → cli:39508 [R.]   1           38             128     0
```

- `refused`는 **2개**다. SYN에 상대 커널이 곧장 RST로 답했다(0.04 ~ 0.08ms).
- `abort`와 `unread-perl`은 RST 하나로 끝났고, 자바는 `Connection reset`을 봤다.
- `unread`(JDK 서버)만 달랐다. RST가 왔는데도 자바는 `read() = -1`을 봤다. RST 앞에 **FIN**이 먼저 왔다.

읽지 않은 데이터를 남긴 채 닫으면 Linux는 RST를 보낸다. 그 앞의 FIN은 JDK가 보냈다. JDK의 `NioSocketImpl.close()`는 `SO_LINGER`가 0이 아니면 닫기 전에 `shutdown(SHUT_WR)`(보내는 쪽만 닫기)로 FIN을 먼저 보낸다(runbook ③ "끊기는 장면"에 소스). 0.5초 뒤에 읽어도(`-late`, 3회씩) JDK 서버는 -1, perl 서버는 reset이었다. Linux의 `tcp_recvmsg`는 "상대가 다 보냈다(FIN)"를 소켓 오류(RST)보다 먼저 보기 때문이다(`net/ipv4/tcp.c`).

</details>

**상대가 끊어도 늘 `reset`이 찍히지는 않는다.** 같은 "답 없이 닫힘"이 JDK 서버면 조용한 -1(HTTP 클라이언트면 "응답 도중 끝" 류)이, `shutdown` 없이 닫는 서버(perl · C 서버 대부분)면 `Connection reset`이 된다.

### 3-2. 쉬던 연결을 서버가 먼저 닫았다면

연결 풀에서 꺼낸 연결이 실은 서버가 이미 닫은 것일 때다.

> **예측.** `stale`은 첫 요청 뒤 3초를 쉰다. 서버는 2초에 닫는다. 3초 뒤 클라이언트가 같은 연결로 요청을 `write`하면? (1) `write`에서 바로 예외 (2) `write`는 성공하고, 서버가 RST로 답한다 (3) 서버가 그 요청에도 응답한다

<details>
<summary>답 펼치기</summary>

**(2)**다. 세 번 모두 같았다(runbook ③ "끊기는 장면", 1회차 뒷부분).

```text
   3,048ms  요청 보냄 (37바이트)
   3,049ms  read() = -1 (상대가 닫았다)
  2016.661  srv:18414 → cli:40676 [F.]   45          38             128     0
  2056.805  cli:40676 → srv:18414 [.]                46             126     0
  3018.134  cli:40676 → srv:18414 [P.]   38:75       46             126    37
  3018.221  srv:18414 → cli:40676 [R]    240613617                    0     0
```

- 2초에 서버 FIN이 왔고 클라이언트 커널은 ACK만 했다. 앱은 다시 쓸 때까지 모른다.
- 3초의 요청은 커널 버퍼에 들어가 `write`는 성공했다. 이미 닫힌(FIN-WAIT-2) 서버 쪽이 받은 요청의 ack 값을 seq로 삼아 `[R]`로 답했다(2절에서 본 RST 규칙). 앱의 `read()`는 먼저 온 FIN 때문에 -1이었다.

</details>

HTTP 클라이언트가 저절로 피하지는 않는다. Reactor Netty 연결 풀은 기본으로 쉬는 시간 한도(`maxIdleTime`)가 없고 백그라운드 정리도 꺼져 있다([설명서](https://projectreactor.io/docs/netty/release/reference/http-client.html)). 풀의 한도를 **서버 keep-alive와 중간 장비(LB · NAT)의 idle 한도 중 짧은 쪽보다 짧게** 잡아야 피한다. 엇갈리면 요청이 산발적으로 실패하고, 단서는 **내 요청보다 먼저 와 있던 상대 FIN**이다.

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

서버 **커널은** 요청에 ACK했다(5.179). 서버 **앱이** 답하지 않았을 뿐이다. 1초 뒤 클라이언트가 포기하고 FIN을 보냈다(세 번 1011 ~ 1013ms). 읽기 타임아웃 자체는 선 위에 패킷을 남기지 않는다.

"느리다"를 가를 때 ACK 하나만 보면 틀리기 쉽다. 쓰던 연결의 ACK는 응답에 얹히거나 지연 ACK로 늦게 오고, LB · CDN이 TCP를 끊어 받으면 ACK는 앞단까지의 거리일 뿐이다. 대신 두 간격을 견준다. **왕복**은 `[S]` → `[S.]` 간격이나 `ss -tni`의 `rtt`([4-2 연결 하나 들여다보기](#4-2-연결-하나-들여다보기))로, **상대가 일한 시간**은 "요청의 마지막 패킷 → 응답의 첫 데이터"로 잰다. 뒤가 앞보다 훨씬 길면 상대 쪽(앞단 뒤의 앱까지)이 느리다.

### 3-4. SYN에 대답이 없을 때

서버가 18410에서 내보내는 패킷을 모두 버리게 한다(netem은 내보내는 패킷을 늦추거나 버리는 장치다, [5절 tc netem](#5-tc-netem--느리고-잃는-네트워크-흉내)).

```bash
# lab/pkt.sh · netem, lab/cap.sh → lab/Call.java · main() ctimeout
bash docs/notes/packets/lab/pkt.sh netem 'loss 100%'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ctimeout
```

`ctimeout`은 connect 타임아웃 3초, `cnotimeout`은 타임아웃 없이 연결한다. `cnotimeout`은 약 2분 15초 걸린다. 연결 셋을 0.3초 간격으로 함께 띄운다.

```bash
# lab/cap.sh → lab/Call.java · main() cnotimeout, lab/pkt.sh · clear
docker exec -e CAP_WAIT=2 pkt-lab-cli bash /lab/cap.sh 'port 18410' \
  bash -c 'java Call.java cnotimeout & sleep 0.3; java Call.java cnotimeout &
  sleep 0.3; java Call.java cnotimeout & wait'
bash docs/notes/packets/lab/pkt.sh clear
```

> **예측.** 타임아웃 3초 동안 SYN은 몇 번 나갈까? 타임아웃이 없으면 SYN은 모두 몇 개이고, 마지막 SYN은 첫 SYN 몇 초 뒤일까? [TCP 심화 4-3 자리가 나면 바로 들어갈까](../tcp/concept.md#4-3-자리가-나면-바로-들어갈까)은 재전송 1 ~ 7번째 시각까지 쟀다.

<details>
<summary>답 펼치기</summary>

`ctimeout`은 네 번 모두 SYN **3개**(0 · 1.02 ~ 1.06 · 2.04 ~ 2.08초)를 보내고 3.04 ~ 3.05초에 `SocketTimeoutException: Connect timed out`이었다. 넷째 SYN(3초 무렵)은 나가기 전에 자바가 포기했다.

`cnotimeout`은 두 번 떴다(runbook ④ "SYN에 대답이 없을 때" · "다시 돌려 대조"). 1회차 첫 연결의 SYN은 첫 SYN부터 이 시각(초)에 나갔다.

```text
0 · 1.04 · 2.06 · 3.09 · 4.11 · 5.14   (1초 간격)
7.18 · 11.22 · 19.28 · 35.67 · 67.92  (2 · 4 · 8 · 16 · 32초 간격)
→ 약 133초에 ConnectException: Connection timed out
```

- 첫 SYN과 재전송 **10번**, 모두 11개다. 처음 다섯 번은 1초, 그 뒤 두 배씩. TCP 심화가 계산으로 남긴 19 · 35 · 67초가 패킷으로 맞았다.
- 포기는 JVM 시작부터 132.5 ~ 136.5초(6개 연결), 커널 문서의 131초보다 약 1.5 ~ 5.5초 늦다. 먼 타이머는 거칠게 울린다(`kernel/time/timer.c`의 표: 4 ~ 32초 뒤는 512ms, 32초 ~ 4분은 4,096ms 단위, HZ 1000일 때). 그래서 다른 연결의 늦은 SYN이 1ms 안에 같이 나가기도 했다(runbook ④ "SYN에 대답이 없을 때").
- 끝에 RST · FIN은 없다. 커널은 알리지 않고 포기한다.

</details>

### 3-5. 버리는 범위가 넓으면 — ARP

위 명령은 18410에서 나가는 패킷만 버린다. 처음에는 서버의 `eth0` 전체에 `netem loss 100%`를 걸었다. 그랬더니 다른 일이 생겼다.

```bash
# tc 두 줄은 직접 친다 · 가운데는 lab/cap.sh → lab/Call.java cnotimeout
docker exec pkt-lab-srv tc qdisc add dev eth0 root netem loss 100%
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410 or arp' \
  java Call.java cnotimeout
docker exec pkt-lab-srv tc qdisc del dev eth0 root
```

```text
      18ms  connect pkt-lab-srv:18410
   3,098ms  java.net.NoRouteToHostException: No route to host
 00:00:00.000000 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
 00:00:01.007323 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
 00:00:02.031139 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, …
```

**SYN이 한 번도 나가지 않았다.** 같은 서브넷(라우터 없이 바로 닿는 주소 범위)에서는 IP 패킷 전에 ARP로 "이 IP의 하드웨어 주소는?"을 방송(서브넷 전체에 보내기)으로 묻는다. 답까지 버려지니 세 번(`mcast_solicit` 3) 묻고 3.1초에 `No route to host`였다. 요청은 두 줄씩 찍혔는데 한 줄만 옮겼다. 내가 보낸 방송이 브리지에서 되돌아온 것이다(`-Q out` · `-Q in`으로 나눠 뜨면 같은 시각에 하나씩, 3회, runbook ④ "SYN에 대답이 없을 때").

ARP 항목이 남아 있던 회차는 SYN이 7개 나가는 동안 상대에게 직접 세 번(`ucast_solicit` 3, 한 줄씩), 다시 방송 세 번(두 줄씩) 묻고 14.3초에 끝났다(runbook "다시 돌려 대조"). **같은 서브넷의 꺼진 기계**는 이렇게, 라우터 너머에서 버리는 방화벽은 3-4 SYN에 대답이 없을 때처럼(`[S]`만 되풀이) 보인다.

### 3-6. 한 표로

| 자바가 본 것 | 걸린 시간 | 패킷에서 볼 것 · 물어볼 것 |
| --- | --- | --- |
| `ConnectException: Connection refused` | 수 ms | `[S]` 바로 뒤 `[R.]`. 그 포트에 듣는 프로그램이 없다 |
| `SocketException: Connection reset` | 즉시 | FIN 없이 `[R.]`만. 상대가 `shutdown` 없이 닫았나, LB · NAT · 방화벽의 idle 한도인가 |
| `read()` = -1 ("응답 도중 끝") | 즉시 | 상대의 `[F.]`. 뒤에 `[R.]`가 붙어도 FIN이 먼저 읽힌다 |
| 위 둘이 **쉬던 연결**을 다시 쓸 때 | 즉시 | 내 요청보다 앞선 상대 `[F.]`, 요청 뒤 `[R]` |
| `SocketTimeoutException: Read timed out` | 읽기 타임아웃 | 요청에 `[.]`는 왔는데 데이터가 없다. 끝은 내 `[F.]` |
| `SocketTimeoutException: Connect timed out` | connect 타임아웃 | `[S]`만 되풀이. 보안 그룹 · 상대 허용 목록(내 쪽 NAT IP)은? |
| `ConnectException: Connection timed out` | 약 132 ~ 137초 | `[S]` 11개(1초 × 5, 그 뒤 두 배씩) |
| `NoRouteToHostException: No route to host` | 약 3 ~ 14초 | ARP 요청만 1초 간격으로. SYN은 없거나 몇 개 |

idle 한도 예: AWS NAT 게이트웨이는 350초 쉰 연결을 끊고, 그 뒤 보내면 FIN 없이 RST로 답한다([설명서](https://docs.aws.amazon.com/vpc/latest/userguide/nat-gateway-troubleshooting.html#nat-gateway-troubleshooting-timeout)). 피하는 법은 [TCP 심화 건너뛰기 표](../tcp/concept.md#6-핵심-정리--지금은-건너뛰어도-되는-것)의 TCP keepalive 행.

---

## 4. ss로 지금 연결 보기

`ss`(socket statistics)는 커널이 지금 쥔 소켓마다의 상태를 본다. 패킷을 뜰 권한이 없어도 쓸 수 있는 때가 많다.

옵션은 `-t`(TCP만) · `-n`(숫자로) · `-l`(듣는 소켓) · `-a`(모두) · `-i`(소켓마다 커널 값)이고, 뒤에 `state time-wait`나 `dst :포트` · `sport :포트`로 거른다.

### 4-1. 듣는 소켓

```bash
# 설명용 명령 (레포에 없음) — 터미널에서 직접 친다
docker exec pkt-lab-srv ss -lnt
```

```text
State  Recv-Q Send-Q Local Address:Port  Peer Address:Port
LISTEN 0      4096      127.0.0.11:42105      0.0.0.0:*
LISTEN 0      128                *:18410            *:*
LISTEN 0      128                *:18413            *:*
...
```

LISTEN 줄의 `Send-Q`는 accept 대기열 한도(`new ServerSocket(port, 128)`의 128), `Recv-Q`는 지금 쌓인 연결 수다([TCP 심화 4절 서버가 accept를 미루면](../tcp/concept.md#4-서버가-accept를-미루면)). `Recv-Q`가 `Send-Q`에 붙어 있으면 앱이 accept를 못 따라간다. `127.0.0.11`은 Docker의 DNS다.

### 4-2. 연결 하나 들여다보기

`hold`는 연결 하나로 0.2초마다 GET을 50번(10초) 보낸다. 띄워 두고 4초 뒤 양쪽에서 `ss -tni`의 긴 줄 가운데 칸 몇 개만 고른다.

```bash
# lab/Call.java · main() 장면 hold, 뒤의 ss는 직접 치는 명령
docker exec -d pkt-lab-cli bash -c 'cd /lab && java Call.java hold'
sleep 4
docker exec pkt-lab-cli ss -tni dst :18410 | tr ' ' '\n' \
  | grep -E '^(rto|rtt|minrtt|cwnd|retrans|bytes_acked):'
docker exec pkt-lab-srv ss -tni sport :18410 | tr ' ' '\n' \
  | grep -E '^(rto|rtt|minrtt|cwnd|retrans|bytes_acked):'
```

지연을 넣은 판은 `bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms'` 뒤에 위 네 줄을 그대로 다시 치고, 끝나면 `pkt.sh clear`다.

| 칸 | 뜻 |
| --- | --- |
| `rtt:평균/흔들림` | 커널이 잰 왕복 시간(ms). `minrtt`는 가장 짧았던 왕복 |
| `rto` | 재전송 타이머(ms). ACK가 이만큼 안 오면 다시 보낸다 |
| `cwnd` | 혼잡 창. ACK를 기다리며 내보내 둘 수 있는 양(패킷 수) |
| `retrans:지금/누적` | 다시 보낸 패킷 수. 재전송이 없으면 칸 자체가 없다 |

> **예측.** 지금 왕복은 1ms 안쪽이다. 그럼 `rto`는 얼마일까? (1) 1ms 안쪽(왕복의 몇 배) (2) 200ms 언저리 (3) 1초(RFC 6298이 권하는 최솟값). 서버가 18410에서 내보내는 패킷을 100ms씩 늦추면 `rtt`와 `rto`는?

<details>
<summary>답 펼치기</summary>

그대로는 다섯 번, 지연은 네 번 쟀다(runbook ⑤ "ss — rtt · rto" · "다시 돌려 대조").

| 조건 | 클라이언트 `rtt` · `rto` | 서버 `rtt` · `rto` |
| --- | --- | --- |
| 그대로 | 0.211 ~ 0.38ms · **201ms** | 0.020 ~ 0.055ms · **201ms** |
| 100ms 지연 | 100.7 ~ 102.0ms · **301 ~ 303ms** | 100.6 ~ 101.5ms · **301 ~ 302ms** |

- 왕복이 0.02ms여도 `rto`는 201ms다. Linux는 바닥을 200ms로 두고(`tcp_rto_min_us` 200000) 잰 왕복 몫을 더한다. RFC 6298은 1초를 권한다(SHOULD).
- 지연 100ms면 약 300ms다. 대략 "평균 왕복 + max(흔들림 × 4, 200ms)" = 100 + 200이다.
- 서버의 내보냄에만 걸었는데 양쪽 `rtt`가 다 100ms다. 왕복에는 한쪽 길만 늦어도 들어간다.
- 그대로일 때 클라이언트 `rtt`가 서버의 10배쯤이다. 클라이언트의 왕복은 요청 → (응답에 얹힌) ACK라 서버 앱이 응답을 만드는 시간이 들어간다(**추정**).

</details>

[5절 tc netem](#5-tc-netem--느리고-잃는-네트워크-흉내)에서 이 `rto`가 앱의 응답 시간에 그대로 찍힌다.

### 4-3. 끝난 연결이 남기는 것

장면 하나를 돌리고, `Call.java`가 찍은 "내 포트"로 양쪽을 거른다. 앞 절의 장면이 남긴 연결이 있을 수 있어서다.

```bash
# lab/Call.java · main() 장면 ok, 뒤의 ss는 직접 치는 명령
docker exec pkt-lab-cli bash -c 'cd /lab && java Call.java ok'
docker exec pkt-lab-cli ss -tan '( sport = :<내 포트> )'
docker exec pkt-lab-srv ss -tan '( dport = :<내 포트> )'
```

> **예측.** 1절 `ok`(서버가 먼저 FIN)와 `keep`(클라이언트가 먼저 FIN)을 한 번씩 돌린 뒤, TIME_WAIT는 각각 어느 컨테이너에 남을까? 3-3 `silent`(서버 앱이 답하지 않음) 뒤에는 양쪽에 무엇이 남을까?

<details>
<summary>답 펼치기</summary>

(세 번씩, runbook ⑥ "ss — 끝난 연결의 상태".) `ok` 뒤에는 **서버**에, `keep` 뒤에는 **클라이언트**에 TIME_WAIT가 남았다. "첫 FIN을 보낸 쪽"이다(Linux 60초, [TCP 심화 3-2 TIME_WAIT는 언제 사라지나](../tcp/concept.md#3-2-time_wait는-언제-사라지나)).

`silent` 뒤 서버에는 **CLOSE_WAIT**(상대 FIN은 받았는데 내 앱이 아직 `close()`하지 않음)가, 클라이언트에는 FIN_WAIT2(상대 FIN을 기다림, `tcp_fin_timeout` 60초)가 남았다. 서버 앱이 닫지 않으니 서버 FIN도 나가지 않았다(3-3 대답이 없을 때의 캡처). CLOSE_WAIT는 앱이 닫을 때까지 남는다.

</details>

CLOSE_WAIT가 계속 느는 서버는 **내 코드가 연결을 닫지 않는** 버그(닫지 않은 응답 객체, 반납하지 않은 커넥션)를 의심한다. TIME_WAIT가 많은 것은 대개 정상이다. 다만 **내 쪽에** 같은 목적지로 수만 개면 임시 포트가 바닥난다([TCP 심화 3절 요청마다 새 연결을 열면](../tcp/concept.md#3-요청마다-새-연결을-열면)).

---

## 5. tc netem — 느리고 잃는 네트워크 흉내

`tc`는 Linux가 패킷을 내보내는 줄(queueing discipline, qdisc)을 바꾼다. 그중 `netem`(network emulator)은 내보내는 패킷을 늦추거나 버린다. 권한이 필요해 두 컨테이너는 `--cap-add NET_ADMIN`으로 띄웠다([6-1 권한](#6-1-권한)).

**운영 장비에는 걸지 않는다.** 꼭 걸어야 하면 승인을 받고, `tc qdisc show`로 원래 상태를 적어 두고, 저절로 푸는 장치(예: 몇 분 뒤 `del`을 돌리는 예약)를 먼저 건다. `del … root`는 "원래대로"가 아니라 커널 기본값으로 돌린다.

```bash
# 설명용 명령 (레포에 없음) — 이 노트에서 거는 곳은 lab/pkt.sh · netem
tc qdisc add dev eth0 root netem delay 100ms     # 내보내는 것 모두 100ms 늦게
tc qdisc change dev eth0 root netem loss 5%      # 바꾸기
tc qdisc del dev eth0 root                       # 지우기 (꼭 한다)
tc -s qdisc show dev eth0                        # 지금 설정과 버린 개수
```

이 노트의 `pkt.sh netem '<인자>'`는 3-5의 ARP 사고를 피하려고 서버가 **18410에서 내보내는 패킷에만** 건다(방법은 [`pkt.sh`](lab/pkt.sh) 주석). 알아 둘 것 둘.

- **netem은 내보내는 길에 건다.** 서버에 걸면 서버 → 클라이언트 길만 바뀐다. 왕복에는 그래도 다 들어간다(4-2 연결 하나 들여다보기).
- **netem은 tcpdump보다 앞에서 버린다.** 내보내는 패킷은 qdisc를 지난 뒤 잡힌다. 3-4 SYN에 대답이 없을 때 서버에서도 떴는데 SYN-ACK가 한 줄도 없었다(runbook ④ "SYN에 대답이 없을 때"). 실제로는 길 중간에서 사라지니 보낸 쪽 캡처에 남는다. 그래서 캡처는 받는 쪽(클라이언트)에서 읽는다. tc-netem 설명서도 TSQ(TCP Small Queues, 보내는 쪽 TCP가 자기 줄에 쌓인 양을 보고 덜 보내는 장치) 때문에 실제와 가까운 TCP 시험은 받는 쪽 들어오는 길에 걸라고 적는다.

### 5-1. 지연 100ms — 새 연결과 keep-alive는 얼마나 다를까

> **예측.** 왕복을 100ms로 만들고 요청 20번을 보낸다. 요청마다 새 연결(`new`)과 연결 하나(`keep`)의 중앙값은? (1) 둘 다 약 100ms (2) `new` 약 200ms · `keep` 약 100ms (3) `new` 약 300ms · `keep` 약 100ms

```bash
# lab/pkt.sh · netem · clear, lab/Bench.java · main() new · keep
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 20 new && java Bench.java 20 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

`java Bench.java <n> <new|keep> [읽기 타임아웃 ms]`는 18410에 요청 n번을 보낸다. `new`는 요청마다 연결을 새로 열고 닫고(`Connection: close`), `keep`은 연결 하나로 보낸다. 첫 요청 하나는 데우기라 세지 않는다.

**출력 읽는 법** — 한 줄에 요청 수 · 방식, `p50` · `p90` · `p99` · `최대`(ms), `1초 넘음`(1초를 넘은 요청 수), `타임아웃`(읽기 타임아웃 난 수)을 찍는다. 50ms를 넘은 요청이 있으면 그 아래에 100ms 단위로 센 줄을 하나 더 찍는다.

<details>
<summary>답 펼치기</summary>

**(2)**다. 네 번 돌렸다(runbook ⑦ "지연 100ms" · "다시 돌려 대조").

| 방식 | p50 | 최대 |
| --- | --- | --- |
| `new` | 203.1 ~ 204.0ms | 205.4 ~ 207.1ms |
| `keep` | 101.7 ~ 102.4ms | 103.5 ~ 104.3ms |

1회차 출력이다(runbook ⑦ "지연 100ms", 이때의 `Bench`는 계단 줄을 찍기 전 판이다).

```text
20번 new  p50 203.6ms  p90 204.9ms  p99 206.2ms  최대 206.2ms  1초 넘음 0
      타임아웃 0
20번 keep  p50 101.7ms  p90 103.1ms  p99 104.0ms  최대 104.0ms  1초 넘음 0
      타임아웃 0
```

새 연결은 요청 전에 SYN → SYN-ACK 왕복을 한 번 더 한다. 캡처로는 `[S]` → `[S.]` 102ms, 요청 → 응답 101ms였다(runbook ⑦ "지연 100ms"). **내가 보낸 것과 상대 답 사이**가 곧 왕복이다(1절에서는 0.05ms).

</details>

**해 볼 거리 — `curl -w`로 구간 나누기.** 패킷 없이도 구간을 가를 수 있다. 지연 전후로 세 번씩 친다.

```bash
# 설명용 명령 (레포에 없음) — 터미널에서 직접 친다
docker exec pkt-lab-cli curl -s -o /dev/null \
  -w 'connect %{time_connect}  ttfb %{time_starttransfer}\n' \
  http://pkt-lab-srv:18410/
```

세 번 모두 같은 모양이었다(runbook ⑯ "curl -w로 구간 나누기", 초를 ms로 옮겼다).

| 조건 | connect | ttfb(첫 바이트) |
| --- | --- | --- |
| 그대로 | 0.6 ~ 0.8ms | 1.3 ~ 8.6ms |
| 100ms 지연 | 101.0 ~ 103.6ms | 202.1 ~ 205.5ms |

connect가 왕복 하나(SYN), ttfb가 왕복 하나(요청 → 응답)를 더 쌓았다. 패킷 없이도 "맺기가 느린가, 응답이 느린가"를 가른다.

HTTPS면 TLS 핸드셰이크가 왕복을 더한다([외부 호출 5절 연결은 비싸다](../resilience/concept.md#5-연결은-비싸다--keep-alive--tls--time_wait), 자세히는 [TLS/HTTPS 노트](../tls/concept.md)).

### 5-2. 손실 — 평균과 꼬리 중 어디가 변할까

이번에는 서버가 18410에서 내보내는 패킷(응답 · ACK)을 무작위로 버린다. 연결 하나로 500번 보낸다. 왕복은 다시 1ms 안쪽이다.

> **예측.** 손실 5%에서 p50 · p99는 어떻게 될까? (1) 둘 다 5%쯤 느려진다 (2) p50은 그대로, p99가 수 ms (3) p50은 그대로, p99가 수백 ms. 20%면 p90은?

```bash
# lab/pkt.sh · netem · clear, lab/Bench.java · main() keep
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

`keep` 500번을 손실마다 여덟 번(타임아웃 없이 · 읽기 타임아웃 1초 넷씩) 돌렸다. 5%는 세 번 더 돌렸다(runbook ⑧ "손실 0 · 1 · 5 · 20%" · "다시 돌려 대조"). 범위로 적는다.

| 손실 | p50 | p90 | p99 | 최대 |
| --- | --- | --- | --- | --- |
| 0% | 0.1 ~ 0.2ms | 0.2 ~ 0.4ms | 0.5 ~ 1.5ms | 1.1 ~ 3.2ms |
| 1% | 0.1 ~ 0.2ms | 0.2 ~ 0.5ms | 0.8 ~ 204.3ms | **202.7 ~ 211.6ms** |
| 5% | 0.1 ~ 0.3ms | 0.4 ~ 0.9ms | **207.5 ~ 209.8ms** | 210.0 ~ 819.1ms |
| 20% | 0.2 ~ 0.4ms | **206.8 ~ 208.3ms** | 414.4 ~ 823.6ms | 616.5 ~ 3,352.5ms |

**(3)**이다. 중앙값은 20%에서도 그대로고, 꼬리가 **200 · 400 · 600ms …의 계단**에 섰다. `Bench`가 50ms 넘은 요청을 100ms 단위로 센 줄이다(손실 20%, runbook ⑨ "커널 카운터 — TLP와 RTO" 1회차).

```text
  50ms 넘은 요청(100ms 단위): 200ms×88 400ms×22 600ms×2 800ms×3
                              1600ms×1 3300ms×1
```

</details>

### 5-3. 계단은 어디서 오나 — 재전송 타이머

응답이 버려지면 보낸 쪽은 ACK를 기다리다 다시 보낸다. 첫 칸은 RTO보다 먼저 울리는 **TLP**(tail loss probe, RFC 8985)다. Linux는 마지막 패킷의 ACK를 "2 × 왕복 + 200ms"와 `rto` 중 짧은 쪽만큼 기다린 뒤 그 패킷을 한 번 더 보낸다(보낸 패킷이 하나일 때, `net/ipv4/tcp_output.c`). 이 길은 서버가 잰 왕복이 0.1ms 안쪽이라 약 200ms, `rto` 201ms와 거의 같다.

서버 카운터를 500번 앞뒤로 읽으면 보인다. `nstat -n`이 기준점을 잡고, 다음 `nstat`이 그 뒤로 늘어난 만큼을 찍는다.

```bash
# lab/pkt.sh · netem · clear, lab/Bench.java · main(), nstat은 직접 친다
bash docs/notes/packets/lab/pkt.sh netem 'loss 1%'
docker exec pkt-lab-srv nstat -n
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep'
docker exec pkt-lab-srv nstat TcpRetransSegs TcpExtTCPLossProbes \
  TcpExtTCPTimeouts
bash docs/notes/packets/lab/pkt.sh clear
```

손실 1%로 세 번 돌렸다(runbook ⑨ "커널 카운터 — TLP와 RTO"). 200ms 칸이 7 · 9 · 4개, 400ms 칸이 1 · 0 · 0개였고, `TCPLossProbes`(TLP)는 8 · 9 · 4, `TCPTimeouts`(RTO)는 1 · 0 · 0이었다. 200ms 칸은 TLP, 400ms 칸은 그 뒤의 RTO다. 평소 확인은 `TcpRetransSegs` 하나면 된다(9 · 9 · 4).

패킷으로는 이렇다. 응답이 버려지자 **클라이언트도** 요청을 다시 보냈다(손실 20%, runbook ⑩ "재전송을 패킷으로").

```text
    17.620  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.381  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.430  srv:18410 → cli:44288 [P.]   397:441     371            128    44
```

같은 `seq 334:371`이 210ms 간격으로 두 번이다. **같은 seq 두 번 = 재전송**이다. 둘째 칸부터 400 · 600 · 800ms로 같은 폭인 까닭과 1,400 ~ 3,400ms로 튀는 까닭은 따라가지 않았다(**확인하지 못함**). 큰 응답의 SACK 재전송은 runbook ⑩ "재전송을 패킷으로" · ⑪ "큰 응답과 SACK"에 있다.

### 5-4. 읽기 타임아웃 1초는 언제 터지나

> **예측.** 손실 20%에 읽기 타임아웃 1초로 1,500번 보낸다. 타임아웃은 몇 번 날까? (1) 0 ~ 몇 번 (2) 수십 번 (3) 수백 번. 왕복 100ms에 같은 손실이면?

```bash
# lab/pkt.sh · netem · clear, lab/Bench.java · main() 읽기 타임아웃
bash docs/notes/packets/lab/pkt.sh netem 'loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 1500 keep 1000'
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 300 keep 1000'
bash docs/notes/packets/lab/pkt.sh clear
```

셋째 인자 `1000`이 읽기 타임아웃(ms)이다. `keep`은 타임아웃이 나면 그 연결을 버리고 새로 연다. 출력 줄 끝의 `타임아웃` 칸을 센다.

<details>
<summary>답 펼치기</summary>

손실 20%는 일곱 번, 왕복 100ms + 손실 20%는 네 번 돌렸다(runbook ⑫ "읽기 타임아웃 1초" · "다시 돌려 대조").

| 조건 | 요청 | 타임아웃 난 수 |
| --- | --- | --- |
| 손실 20% | 1,500 | **0 · 2 · 0 · 3 · 5 · 2 · 5** |
| 왕복 100ms + 손실 20% | 300 | **2 · 1 · 9 · 1** |

같은 기계 안에서는 1초까지 다섯 칸이라 드물었다. 왕복 100ms면 기다림이 min(2 × 100 + 200, `rto` 약 300) = 300ms로 넓어져 칸이 100 · 400 · 700 · 1,000ms다. **세 번 잃으면 1초**다.

</details>

읽기 타임아웃은 **왕복과 rto를 보고** 정한다. "평소 50ms니 1초면 넉넉하다"는 왕복이 짧은 길에서만 맞다. 타임아웃 난 요청을 재시도할 때는 이미 도착했을 수 있다는 것도 잊지 않는다([외부 호출 8-4 중복 — 타임아웃은 실패가 아니라 모름이다](../resilience/concept.md#8-4-중복--타임아웃은-실패가-아니라-모름이다)). 꼬리를 백분위로 읽는 법은 [지연 측정 2절 지연은 숫자 하나가 아니라 분포다](../latency/concept.md#2-지연은-숫자-하나가-아니라-분포다).

### 5-5. 손실이 있는 길의 새 연결은 어떤 계단에 설까

> **예측.** 손실 5%에서 요청마다 새 연결을 열면(`new`) 300번 중 1초를 넘는 요청이 있을까? 연결 하나(`keep`)는?

```bash
# lab/pkt.sh · netem · clear, lab/Bench.java · main() new · keep
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 300 new && java Bench.java 300 keep'
bash docs/notes/packets/lab/pkt.sh clear
```

<details>
<summary>답 펼치기</summary>

`new`는 일곱 번, `keep`은 네 번 돌렸다(runbook ⑬ "손실 5%의 새 연결" · "다시 돌려 대조").

| 방식 | 1초 넘은 요청 수 |
| --- | --- |
| `new` | **12 · 17 · 25 · 11 · 18 · 22 · 6** |
| `keep` | 0 · 0 · 0 · 0 |

`new`가 1초를 넘은 요청은 모두 1,000 ~ 1,400ms 칸에 있었다.

새 연결의 계단은 **1초**다. SYN-ACK가 버려지면 SYN은 1초 뒤에 다시 간다. 맺기 전에는 왕복을 잰 적이 없어 첫 타이머가 1초다(RFC 6298 2.1, 3-4 SYN 재전송의 첫 간격과 같은 1초). 연결마다 SYN-ACK가 버려질 확률이 5%라 300번이면 기대값이 약 15개다. runbook ⑪ "큰 응답과 SACK" 1회차에 그 장면(연결 1,064ms)이 찍혀 있다.

</details>

손실이 있는 길에서 keep-alive는 **1초 계단을 피한다.** connect 타임아웃을 딱 1초로 걸면 이런 연결은 재전송 직전에 잘린다([TCP 심화 4-3 자리가 나면 바로 들어갈까](../tcp/concept.md#4-3-자리가-나면-바로-들어갈까)).

**끝나면 지운다.** `pkt.sh clear` 뒤 `noqueue`가 보이면 지워진 것이다. `pkt.sh down`이면 컨테이너와 함께 사라진다.

---

## 6. 운영에서 뜰 때

쿠버네티스 · 클라우드 쪽은 **실행해 보지 않았다.** 설명서로 확인한 이름과 원리만 적는다.

### 6-1. 권한

| 도구 | 필요한 것 | 이 노트에서 확인 |
| --- | --- | --- |
| `tcpdump` | root이거나 `CAP_NET_RAW` | Docker 기본 권한으로 됐고, `--cap-drop NET_RAW`면 실패 |
| `tc` | `CAP_NET_ADMIN` | Docker 기본 권한으로는 `Operation not permitted` |
| `ss` | 내 소켓은 그냥, `-p`(프로세스)는 권한 따라 | 이 노트는 `-p`를 쓰지 않았다 |

(runbook ⑭ "권한".) 권한을 막아 둔 운영 컨테이너가 많다. 길은 넷이다. 어느 길이든 그 환경의 승인 규칙을 먼저 따른다.

- **같은 Pod에 도구 컨테이너를 붙인다.** Pod 안 컨테이너는 네트워크 공간(netns)을 같이 쓰니 붙이기만 하면 트래픽이 보인다. `kubectl debug -it <파드> --image=<이미지> --target=<앱 컨테이너>`의 `--target`은 **프로세스** 공간을 붙인다(패킷과는 상관없다). 임시 컨테이너(ephemeral container)는 붙인 뒤 지울 수 없고, 권한은 `--profile`(예: `netadmin`)로 정한다. Docker는 `docker run --network container:<이름>`.
- **노드에서 뜬다**(`kubectl debug node/<노드>`). 다른 서비스의 트래픽까지 보인다.
- **`ss`와 카운터부터.** 패킷 없이도 rtt · 재전송(4절 ss) · `nstat`(5-3 재전송 타이머)이 많은 것을 말한다.
- **클라우드의 흐름 기록.** AWS VPC Flow Logs 같은 것은 연결마다 ACCEPT · REJECT를 남긴다(보안 그룹에 막힌 흔적). 몇 분 늦게 오고 내용은 없다([설명서](https://docs.aws.amazon.com/vpc/latest/userguide/flow-log-records.html)).

### 6-2. 패킷에는 비밀이 담긴다

평문 HTTP라면 헤더가 그대로 보인다. `Authorization` 헤더를 단 curl을 18414로 보내고 `-A`로 떴다(3회, runbook ⑮ "-s로 앞부분만").

```text
GET / HTTP/1.1
Host: pkt-lab-srv:18414
User-Agent: curl/8.18.0
Accept: */*
Authorization: Bearer test-token-123
```

- HTTPS면 내용은 안 보인다. 주소 · 포트 · 시각 · 크기 · 플래그와 접속할 이름(SNI)은 보이니, 누가 끊었나 · 재전송 · 왕복은 그대로 읽힌다. 다만 서비스 메시의 사이드카가 TLS를 대신하면 Pod 안 `lo`의 앱 ↔ 사이드카 구간은 평문이다.
- 평문이면 토큰 · 쿠키 · 개인정보가 pcap에 남는다. **pcap은 비밀번호 파일처럼 다룬다.** 메신저에 올리지 않고, 다 쓰면 지운다.
- 내용이 필요 없으면 `-s 96`(패킷마다 앞 96바이트만)처럼 자른다. 같은 요청이 `Host: pkt-lab-`에서 잘려 네 번 모두 토큰이 남지 않았다. 다만 URL 쿼리에 실은 토큰은 맨 앞 요청 줄에 있어 96바이트 안에 든다.

### 6-3. 디스크와 부하

화면에 찍는 대신 파일로 남기고, 크기와 멈추는 시각에 한도를 건다.

```bash
# 설명용 명령 (레포에 없음) — 운영에서 뜰 때의 예
tcpdump -i eth0 -nn -c 10000 -w /tmp/a.pcap 'port 443'       # 1만 개에서 멈춤
tcpdump -i eth0 -nn -C 100 -W 5 -w /tmp/a.pcap 'port 443' # 100MB×5 돌려쓰기
timeout 3600 tcpdump -i eth0 -nn -G 600 -W 6 \
  -w '/tmp/a-%H%M.pcap' 'port 443'                # 10분마다 새 파일, 6개, 1시간
```

`-C`의 단위는 백만 바이트, `-W`와 같이 쓰면 그 수만 남기고 덮어쓴다(tcpdump 설명서). `-G`만 쓰면 파일이 끝없이 는다. 컨테이너의 `/tmp`는 Pod의 디스크 한도에 들어가니 넘치면 Pod가 쫓겨날 수 있다. 바쁜 서버를 필터 없이 뜨면 디스크 · CPU를 먹고 끝에 `packets dropped by kernel`이 0이 아니게 나온다. **필터 먼저, 그다음 크기 · 시각 한도.**

### 6-4. 어디서 뜨나

되면 양쪽에서 뜬다. 한쪽만으로는 "보냈는데 안 왔다"와 "안 보냈다"를 못 가른다. NAT를 지나면 IP · 포트가 바뀌니 양쪽 캡처는 시각과 절대 seq(`-S`) · 길이로 짝짓는다. LB · 프록시가 TCP를 끊어 받으면 seq도 달라지니 양쪽 연결을 따로 보고 시각 · 길이로 맞춘다.

---

## 7. 다 했다면

### 할 수 있다

- [ ] **노트를 닫고** 1절 `ok`의 10줄을 보며 줄마다 무엇인지(연결 맺기 · 요청 · 응답 · 끊기)와 누가 먼저 끊었는지 말한다. 확인: `docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok`
- [ ] tcpdump 한 줄에서 플래그 · seq · ack · win(자기 SYN의 `wscale` 곱하기) · length를 읽고, `[R.]`와 `[R]`가 갈리는 규칙을 말한다. 확인: `docker exec -e CAP_RAW=1 pkt-lab-cli bash /lab/cap.sh 'port 18414' java Call.java stale`의 원본 줄
- [ ] 3-6 표를 보지 않고 `Connection refused` · `Connection reset` · `Read timed out` · `Connect timed out` · `Connection timed out` 다섯을 패킷 모양으로 말한다. 확인: 3절의 명령과 3-4의 `ctimeout` · `cnotimeout`(약 135초)
- [ ] `ss -tni`에서 `rtt` · `rto` · `retrans`를 찾고, `pkt.sh netem 'delay 100ms'` 전후로 `rto`가 201에서 300 언저리로 바뀌는 것을 직접 본다. 확인: 4-2 연결 하나 들여다보기의 명령
- [ ] 응답 시간이 일정한 간격의 계단에 몰린 그래프를 보고 재전송을 의심하는 근거를 말하고, `nstat`으로 확인한다. 확인: 5-3 재전송 타이머의 명령

### "느려요"를 받으면 — 조사 순서

1. **내 쪽 메트릭부터.** 클라이언트의 요청 시간 · 연결 풀 대기 시간. 풀에서 기다린 것이면 네트워크가 아니다.
2. **p50이냐 p99냐.** 모두 느리면 왕복 · 상대 처리, 꼬리만이면 재전송 · 새 연결 · GC를 의심한다(5절).
3. **구간을 나눈다.** `curl -w`(5-1), `ss -tni`의 rtt · retrans(4-2), `nstat`(5-3).
4. **상대에게 묻는다.** 요청 ID와 시각을 주고 상대 쪽 처리 시간을 받는다.
5. **그래도 모르면** 머리만(`-s 96`) 짧게 tcpdump. 권한 · 승인 · 지우기는 6절대로.

### PR · 운영 리뷰에서 물어볼 것

| 보이는 것 | 물어볼 것 |
| --- | --- |
| "외부 API가 느리다"는 장애 보고 | 왕복(`[S]`→`[S.]`, rtt)과 "요청 끝 → 응답 첫 데이터" 중 어디가 길었나? 앞단이 TCP를 끊어 받나(3-3) |
| 응답 시간 분포가 200 · 400 · 600ms에 몰린다 | 재전송이 아닌가? `nstat`의 재전송 카운터가 같이 늘었나?(5-2 · 5-3) |
| 지연이 1초 · 2초 · 3초 근처에 몰린다 | SYN이 버려지나? 새 연결에서만 생기나(5-5 · 3-4) |
| 왕복이 긴 외부 API에 읽기 타임아웃 1초 | 왕복 · rto로 계산하면 손실 몇 번이 1초인가?(5-4) |
| "Connection reset이 났으니 상대가 죽었다" | 상대가 `shutdown` 없이 닫았거나, LB · NAT · 방화벽의 idle 한도가 아닌가? 그 RST 앞에 상대 FIN이 있었나(3-1 · 3-2 · 3-6) |
| 서버에 CLOSE_WAIT가 계속 는다 | 내 코드가 응답 · 커넥션을 닫지 않는 곳은?(4-3) |
| 평문 HTTP 구간을 tcpdump로 떠서 공유하자 | 토큰 · 쿠키가 담기지 않나? `-s`로 자르거나 파일을 어떻게 지우나(6-2) |

### 핵심 정리 (복습용)

1. 요청 하나는 패킷 **10개**(요청 · 응답은 4개), keep-alive 둘째 요청은 **2개**를 더했다. 첫 FIN을 보낸 쪽에 TIME_WAIT가 남는다.
2. 읽지 않고 닫는 서버의 RST를, 상대가 **JDK 서버면 `read() = -1`**(FIN이 먼저 와서), `shutdown` 없이 닫는 서버면 `Connection reset`으로 봤다.
3. SYN에 답이 없으면 SYN 11개를 보내고 132 ~ 137초에 포기했다. ARP조차 답이 없으면 3 ~ 14초에 `No route to host`였다.
4. `rto`는 왕복 0.02ms에도 201ms, 왕복 100ms면 약 300ms. 손실이 있으면 응답 시간이 TLP · RTO의 **계단**에 서고, 새 연결은 **1초** 계단을 탔다.

### 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것 | 언제 볼까 |
| --- | --- |
| Wireshark · termshark(화면으로 pcap 읽기) | 패킷 수천 개를 흐름별로 묶어 보고 싶을 때 |
| MTU · 경로 MTU 찾기(PMTUD), MSS | 큰 요청만 멈추거나, VPN · 터널 뒤에서 일부 응답만 안 올 때 |
| 혼잡 제어(cubic · BBR), `cwnd`의 변화 | 먼 거리 · 큰 파일 전송의 처리량을 볼 때 |
| SACK · D-SACK · RACK · TLP의 세부 규칙 | 5-3의 남은 계단을 따질 때. 카운터 · 캡처는 runbook ⑨ "커널 카운터 — TLP와 RTO" ~ ⑪ "큰 응답과 SACK" |
| `iptables`의 DROP과 REJECT | 방화벽이 timeout을 만드나 refused를 만드나 가를 때 |
| netem을 받는 쪽 들어오는 길에 걸기(ifb) | 5절의 "tcpdump보다 앞에서 버린다"를 피해 실제와 같게 뜰 때 |
| Toxiproxy(Testcontainers) · 카오스 도구 | 지연 · 끊김을 커널 권한 없이 테스트 코드에서 만들 때 |
| TLS 핸드셰이크를 패킷으로 | [TLS/HTTPS 노트](../tls/concept.md)를 본 뒤에 |

### 이 노트가 확인하지 못한 것

- **계단의 둘째 칸부터**(5-3). 400 · 600 · 800ms로 같은 폭인 까닭, 1.4 ~ 3.4초로 튀는 까닭.
- 이 커널의 **HZ**(3-4의 타이머 단위)와 **quickack**(1절).
- **실제 네트워크.** 모두 한 기계 안이다. 길 중간의 손실이 보낸 쪽 캡처에 원래 패킷을 남기는 모양은 직접 보지 못했다.
- **쿠버네티스 · 클라우드에서 뜨기.** `kubectl debug` · Flow Logs는 설명서로만 확인했다.

### 더 보기

- [runbook.md](runbook.md) — 명령 · 회차별 원본 출력 · 다운로드 기록
- 실험 파일: [`lab/`](lab/)
- 출처: [tcpdump 설명서](https://www.tcpdump.org/manpages/tcpdump.1.html) · [tc-netem(8)](https://man7.org/linux/man-pages/man8/tc-netem.8.html) · [ss(8)](https://man7.org/linux/man-pages/man8/ss.8.html) · [Linux ip-sysctl](https://docs.kernel.org/networking/ip-sysctl.html) · [RFC 9293 TCP](https://www.rfc-editor.org/rfc/rfc9293#section-3.5.2) · [RFC 6298 RTO](https://www.rfc-editor.org/rfc/rfc6298) · [RFC 8985 RACK-TLP](https://www.rfc-editor.org/rfc/rfc8985) · [kubectl debug](https://kubernetes.io/docs/tasks/debug/debug-application/debug-running-pod/)
- 관련: [TCP 심화](../tcp/concept.md) · [리버스 프록시 3절 502와 504](../reverse-proxy/concept.md#3-502와-504--프록시가-무엇을-못-받았나) · 이름 풀이가 느린 경우는 [DNS 노트](../dns/concept.md)

**이전 / 다음** (줄기 순서)

- 이전(부모로 돌아가기): [외부 호출과 장애 전파](../resilience/concept.md) — 2 · 4 · 5절
- 다음: [측정을 믿을 수 있나](../latency/concept.md) — 5절의 계단 같은 꼬리 지연을 백분위로 읽는 법

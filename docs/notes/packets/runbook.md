# 패킷 직접 보기 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-27에 이 맥에서 얻은 회차별 출력이다. 80칸을 넘는 출력 줄은 띄어 쓴 자리에서 다음 줄로 내리고 여섯 칸 들여 썼다. 패킷 출력은 `cap.sh`가 줄인 표 그대로다(줄이기 전 tcpdump 원본은 너무 길어 80칸에 들어가지 않는다. `CAP_RAW=1`을 주면 표 아래에 함께 찍힌다). 시간 값은 그날의 부하에 따라 달라진다. **모양**을 본다. 줄 수, 플래그 순서, 몇 ms 계단인가.

## 목차

- [0. 준비](#0-준비)
- [파일](#파일)
- [① 요청 하나 — ok · keep](#-요청-하나--ok--keep)
- [② 내용 보기 — -A](#-내용-보기---a)
- [③ 끊기는 장면 다섯](#-끊기는-장면-다섯)
- [④ SYN에 대답이 없을 때](#-syn에-대답이-없을-때)
- [⑤ ss — rtt · rto](#-ss--rtt--rto)
- [⑥ ss — 끝난 연결의 상태](#-ss--끝난-연결의-상태)
- [⑦ 지연 100ms](#-지연-100ms)
- [⑧ 손실 0 · 1 · 5 · 20%](#-손실-0--1--5--20)
- [⑨ 손실 20%의 커널 카운터](#-손실-20의-커널-카운터)
- [⑩ 재전송을 패킷으로](#-재전송을-패킷으로)
- [⑪ 큰 응답과 SACK](#-큰-응답과-sack)
- [⑫ 읽기 타임아웃 1초](#-읽기-타임아웃-1초)
- [⑬ 손실 5%의 새 연결](#-손실-5의-새-연결)
- [⑭ 권한](#-권한)
- [⑮ -s로 앞부분만](#--s로-앞부분만)
- [다시 돌려 대조](#다시-돌려-대조)
- [정리](#정리)

## 0. 준비

- Docker(이 맥은 OrbStack, 커널 7.2.12). 이미지 `eclipse-temurin:21-jdk`(477MB)는 이미 받아 둔 것을 썼다.
- **다운로드 한 번.** `pkt.sh build`가 [`lab/Dockerfile`](lab/Dockerfile)로 `pkt-lab:local`을 만든다. 무엇을: Ubuntu 패키지 `tcpdump` · `iproute2`(`ss` · `tc` · `ip`)와 그 의존성 17개. 왜: 기본 이미지에는 셋 다 없다(`which`로 확인, `curl`은 있다). 크기: 패키지 목록 약 29MB + 패키지 8,402kB(apt가 찍은 "Need to get"), 설치 뒤 26.8MB. 이미지는 477MB → 502MB가 됐다. 화면 도구(Wireshark · termshark)는 받지 않는다.
- 포트는 컨테이너 **안**의 18410 ~ 18415만 쓴다. 맥으로 열지 않는다. 맥의 8080은 건드리지 않는다.
- 두 컨테이너는 `--cap-add NET_ADMIN`으로 띄운다(`tc`에 필요하다, ⑭). 접두사는 `pkt-lab-`다.
- Gradle은 쓰지 않는다. 자바는 컨테이너 안에서 `java X.java`(단일 파일 실행, JDK 21.0.13)로 돈다.
- 명령은 레포 루트에서 친다. fish · zsh 어느 쪽에서도 그대로 된다.

```bash
bash docs/notes/packets/lab/pkt.sh build     # 처음 한 번 (약 25초)
bash docs/notes/packets/lab/pkt.sh up
```

`up`의 출력(이 날):

```text
Srv: 18410 18412 18413 18414 18415 듣는 중
192.168.155.2   pkt-lab-srv
192.168.155.3   pkt-lab-cli
```

IP는 Docker가 고른다. 다른 기계에서는 다를 수 있다. `cap.sh`는 IP를 `cli` · `srv`로 바꿔 찍는다.

## 파일

모두 [`lab/`](lab/)에 있다.

| 파일         | 하는 일                                                                          |
| ------------ | -------------------------------------------------------------------------------- |
| `Dockerfile` | `eclipse-temurin:21-jdk` + tcpdump · iproute2                                    |
| `pkt.sh`     | `build` · `up` · `netem '<인자>'` · `show` · `clear` · `down`                    |
| `Srv.java`   | 서버. 포트마다 다르게 끝낸다(18410 · 18412 ~ 18415, 파일 머리 주석)              |
| `Call.java`  | 장면 하나를 돌리는 클라이언트. 시각은 프로그램 시작부터의 ms                     |
| `Bench.java` | 요청 n번의 p50 · p90 · p99 · 최대, 50ms 넘은 요청을 100ms 단위로 센 줄            |
| `cap.sh`     | tcpdump를 띄우고 명령 하나를 돌린 뒤, 뜬 것을 표로 찍는다                        |
| `short.pl`   | tcpdump 한 줄을 표 한 줄로 줄인다(IP → 이름, options 지움, SACK은 아랫줄)         |

`pkt.sh netem '<인자>'`는 서버가 **18410에서 내보내는 패킷에만** netem을 건다(concept 5절). 설정은 `pkt.sh show`로, 지우기는 `pkt.sh clear`로 한다.

`Bench.java`의 인자: `<n> <new|keep> [읽기타임아웃ms] [경로]`. 첫 요청 하나는 데우기라 세지 않는다.

## ① 요청 하나 — ok · keep

```bash
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java keep
```

`ok` 1 · 2 · 3회차:

```text
      23ms  connect pkt-lab-srv:18410
      55ms  연결됨 (내 포트 51332)
      61ms  요청 보냄 (56바이트)
      66ms  응답 63바이트: HTTP/1.1 200 OK

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:51332 → srv:18410 [S]    1752091640               64240     0
     0.061  srv:18410 → cli:51332 [S.]   4264523384  1752091641   65160     0
     0.076  cli:51332 → srv:18410 [.]                1              126     0
    10.117  cli:51332 → srv:18410 [P.]   1:57        1              126    56
    10.164  srv:18410 → cli:51332 [.]                57             128     0
    10.389  srv:18410 → cli:51332 [P.]   1:64        57             128    63
    10.398  cli:51332 → srv:18410 [.]                64             126     0
    10.456  srv:18410 → cli:51332 [F.]   64          57             128     0
    17.066  cli:51332 → srv:18410 [F.]   57          65             126     0
    18.312  srv:18410 → cli:51332 [.]                58             128     0
```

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

```text
      15ms  connect pkt-lab-srv:18410
      31ms  연결됨 (내 포트 38518)
      35ms  요청 보냄 (56바이트)
      39ms  응답 63바이트: HTTP/1.1 200 OK

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:38518 → srv:18410 [S]    1287555438               64240     0
     0.054  srv:18410 → cli:38518 [S.]   3917078076  1287555439   65160     0
     0.063  cli:38518 → srv:18410 [.]                1              126     0
     4.775  cli:38518 → srv:18410 [P.]   1:57        1              126    56
     4.805  srv:18410 → cli:38518 [.]                57             128     0
     4.947  srv:18410 → cli:38518 [P.]   1:64        57             128    63
     4.950  cli:38518 → srv:18410 [.]                64             126     0
     4.987  srv:18410 → cli:38518 [F.]   64          57             128     0
     9.624  cli:38518 → srv:18410 [F.]   57          65             126     0
     9.658  srv:18410 → cli:38518 [.]                58             128     0
```

`keep` 1 · 2 · 3회차:

```text
      15ms  connect pkt-lab-srv:18410
      32ms  연결됨 (내 포트 58532)
      35ms  요청 보냄 (37바이트)
      39ms  응답 44바이트: HTTP/1.1 200 OK
      40ms  요청 보냄 (37바이트)
      41ms  응답 44바이트: HTTP/1.1 200 OK
      43ms  close()

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:58532 → srv:18410 [S]    3687074161               64240     0
     0.044  srv:18410 → cli:58532 [S.]   3323608622  3687074162   65160     0
     0.052  cli:58532 → srv:18410 [.]                1              126     0
     4.206  cli:58532 → srv:18410 [P.]   1:38        1              126    37
     4.247  srv:18410 → cli:58532 [.]                38             128     0
     5.055  srv:18410 → cli:58532 [P.]   1:45        38             128    44
     5.068  cli:58532 → srv:18410 [.]                45             126     0
     9.376  cli:58532 → srv:18410 [P.]   38:75       45             126    37
     9.746  srv:18410 → cli:58532 [P.]   45:89       75             128    44
    11.475  cli:58532 → srv:18410 [F.]   75          89             126     0
    11.643  srv:18410 → cli:58532 [F.]   89          76             128     0
    11.649  cli:58532 → srv:18410 [.]                90             126     0
```

```text
      14ms  connect pkt-lab-srv:18410
      32ms  연결됨 (내 포트 58562)
      36ms  요청 보냄 (37바이트)
      40ms  응답 44바이트: HTTP/1.1 200 OK
      41ms  요청 보냄 (37바이트)
      41ms  응답 44바이트: HTTP/1.1 200 OK
      42ms  close()

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:58562 → srv:18410 [S]    2808100312               64240     0
     0.067  srv:18410 → cli:58562 [S.]   1483904793  2808100313   65160     0
     0.076  cli:58562 → srv:18410 [.]                1              126     0
     4.944  cli:58562 → srv:18410 [P.]   1:38        1              126    37
     4.984  srv:18410 → cli:58562 [.]                38             128     0
     5.196  srv:18410 → cli:58562 [P.]   1:45        38             128    44
     5.201  cli:58562 → srv:18410 [.]                45             126     0
    10.097  cli:58562 → srv:18410 [P.]   38:75       45             126    37
    10.394  srv:18410 → cli:58562 [P.]   45:89       75             128    44
    11.673  cli:58562 → srv:18410 [F.]   75          89             126     0
    11.822  srv:18410 → cli:58562 [F.]   89          76             128     0
    11.831  cli:58562 → srv:18410 [.]                90             126     0
```

```text
      14ms  connect pkt-lab-srv:18410
      30ms  연결됨 (내 포트 38522)
      36ms  요청 보냄 (37바이트)
      39ms  응답 44바이트: HTTP/1.1 200 OK
      40ms  요청 보냄 (37바이트)
      40ms  응답 44바이트: HTTP/1.1 200 OK
      42ms  close()

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:38522 → srv:18410 [S]    885531001                64240     0
     0.045  srv:18410 → cli:38522 [S.]   1876681413  885531002    65160     0
     0.054  cli:38522 → srv:18410 [.]                1              126     0
     5.408  cli:38522 → srv:18410 [P.]   1:38        1              126    37
     5.455  srv:18410 → cli:38522 [.]                38             128     0
     5.628  srv:18410 → cli:38522 [P.]   1:45        38             128    44
     5.632  cli:38522 → srv:18410 [.]                45             126     0
    10.241  cli:38522 → srv:18410 [P.]   38:75       45             126    37
    10.494  srv:18410 → cli:38522 [P.]   45:89       75             128    44
    11.910  cli:38522 → srv:18410 [F.]   75          89             126     0
    12.027  srv:18410 → cli:38522 [F.]   89          76             128     0
    12.033  cli:38522 → srv:18410 [.]                90             126     0
```

세 번 모두 `ok` 10줄 · `keep` 12줄이었다. 첫 요청 뒤 서버의 ACK만 담은 줄(`[.] ack 57` · `ack 38`)은 여섯 번 모두 있었고, `keep`의 둘째 요청 뒤에는 세 번 모두 없었다.

concept 2절의 원본 한 줄은 `ok` 2회차를 `CAP_RAW=1`로 뜬 SYN-ACK 줄이다.

## ② 내용 보기 — -A

데이터가 있는 패킷만(`tcp[tcpflags] & tcp-push != 0`) 6개까지 뜬다. 이 명령은 `cap.sh`를 쓰지 않는다.

```bash
docker exec pkt-lab-cli bash -c 'tcpdump -i eth0 -nn -A -c 6 \
  "port 18410 and tcp[tcpflags] & tcp-push != 0" & sleep 1;
  cd /lab; java Call.java ok >/dev/null; sleep 1; kill %1; wait'
```

세 번 모두 요청 줄 `GET / HTTP/1.1`과 응답 본문 `hello`가 글자로 보였다. 1회차의 데이터 부분이다(머리 줄은 120칸이 넘어 뺐다).

```text
E..l.P@.@.h..........<G....De..c...~.......
.o.*..c.GET / HTTP/1.1
Host: pkt-lab-srv
Connection: close


E..s..@.@...........G..<e..c...|...........
..c	.o.*HTTP/1.1 200 OK
Content-Length: 6
Connection: close

hello
```

## ③ 끊기는 장면 다섯

```bash
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18411' java Call.java refused
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18415' java Call.java abort
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18412' java Call.java reset
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18412' java Call.java reset-late
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18414' java Call.java stale
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18413' java Call.java silent
```

장면마다 세 번. 플래그 순서와 자바가 본 것은 세 번 모두 같았다. 다만 `reset` 1회차에만 FIN과 RST 사이에 클라이언트의 ACK 한 줄이 더 있다.

**refused**

```text
      16ms  connect pkt-lab-srv:18411
      38ms  java.net.ConnectException: Connection refused

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:53060 → srv:18411 [S]    1938483637               64240     0
     0.043  srv:18411 → cli:53060 [R.]   0           1938483638       0     0
```

```text
      14ms  connect pkt-lab-srv:18411
      34ms  java.net.ConnectException: Connection refused

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:40208 → srv:18411 [S]    4136238364               64240     0
     0.078  srv:18411 → cli:40208 [R.]   0           4136238365       0     0
```

```text
      15ms  connect pkt-lab-srv:18411
      34ms  java.net.ConnectException: Connection refused

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:38812 → srv:18411 [S]    1426481014               64240     0
     0.042  srv:18411 → cli:38812 [R.]   0           1426481015       0     0
```

**abort** (`SO_LINGER 0`)

```text
      16ms  connect pkt-lab-srv:18415
      35ms  연결됨 (내 포트 53204)
      39ms  요청 보냄 (37바이트)
      41ms  java.net.SocketException: Connection reset

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:53204 → srv:18415 [S]    2402408059               64240     0
     0.042  srv:18415 → cli:53204 [S.]   2541114647  2402408060   65160     0
     0.051  cli:53204 → srv:18415 [.]                1              126     0
     5.270  cli:53204 → srv:18415 [P.]   1:38        1              126    37
     5.302  srv:18415 → cli:53204 [.]                38             128     0
     5.482  srv:18415 → cli:53204 [R.]   1           38             128     0
```

```text
      17ms  connect pkt-lab-srv:18415
      33ms  연결됨 (내 포트 41582)
      38ms  요청 보냄 (37바이트)
      40ms  java.net.SocketException: Connection reset

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:41582 → srv:18415 [S]    3043141204               64240     0
     0.045  srv:18415 → cli:41582 [S.]   4107027419  3043141205   65160     0
     0.054  cli:41582 → srv:18415 [.]                1              126     0
     5.446  cli:41582 → srv:18415 [P.]   1:38        1              126    37
     5.495  srv:18415 → cli:41582 [.]                38             128     0
     5.595  srv:18415 → cli:41582 [R.]   1           38             128     0
```

```text
      15ms  connect pkt-lab-srv:18415
      33ms  연결됨 (내 포트 46514)
      37ms  요청 보냄 (37바이트)
      39ms  java.net.SocketException: Connection reset

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:46514 → srv:18415 [S]    4039416472               64240     0
     0.046  srv:18415 → cli:46514 [S.]   3061728451  4039416473   65160     0
     0.055  cli:46514 → srv:18415 [.]                1              126     0
     4.964  cli:46514 → srv:18415 [P.]   1:38        1              126    37
     5.012  srv:18415 → cli:46514 [.]                38             128     0
     5.110  srv:18415 → cli:46514 [R.]   1           38             128     0
```

**reset** (읽지 않은 채 `close()`)

```text
      14ms  connect pkt-lab-srv:18412
      31ms  연결됨 (내 포트 41356)
      35ms  요청 보냄 (37바이트)
     235ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:41356 → srv:18412 [S]    198670866                64240     0
     0.063  srv:18412 → cli:41356 [S.]   3245847686  198670867    65160     0
     0.070  cli:41356 → srv:18412 [.]                1              126     0
     5.374  cli:41356 → srv:18412 [P.]   1:38        1              126    37
     5.403  srv:18412 → cli:41356 [.]                38             128     0
   205.071  srv:18412 → cli:41356 [F.]   1           38             128     0
   205.212  cli:41356 → srv:18412 [.]                2              126     0
   205.279  srv:18412 → cli:41356 [R.]   2           38             128     0
```

```text
      20ms  connect pkt-lab-srv:18412
      38ms  연결됨 (내 포트 42088)
      42ms  요청 보냄 (37바이트)
     240ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:42088 → srv:18412 [S]    1087419558               64240     0
     0.043  srv:18412 → cli:42088 [S.]   1098316509  1087419559   65160     0
     0.051  cli:42088 → srv:18412 [.]                1              126     0
     5.614  cli:42088 → srv:18412 [P.]   1:38        1              126    37
     5.642  srv:18412 → cli:42088 [.]                38             128     0
   202.723  srv:18412 → cli:42088 [F.]   1           38             128     0
   202.815  srv:18412 → cli:42088 [R.]   2           38             128     0
```

```text
      16ms  connect pkt-lab-srv:18412
      33ms  연결됨 (내 포트 47182)
      37ms  요청 보냄 (37바이트)
     235ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:47182 → srv:18412 [S]    1568613691               64240     0
     0.057  srv:18412 → cli:47182 [S.]   1370622733  1568613692   65160     0
     0.070  cli:47182 → srv:18412 [.]                1              126     0
     5.575  cli:47182 → srv:18412 [P.]   1:38        1              126    37
     5.601  srv:18412 → cli:47182 [.]                38             128     0
   203.078  srv:18412 → cli:47182 [F.]   1           38             128     0
   203.183  srv:18412 → cli:47182 [R.]   2           38             128     0
```

**reset-late** (0.5초 뒤에 읽기)

```text
      15ms  connect pkt-lab-srv:18412
      32ms  연결됨 (내 포트 33028)
      38ms  요청 보냄 (37바이트)
     541ms  0.5초 뒤 읽는다
     543ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:33028 → srv:18412 [S]    369757410                64240     0
     0.055  srv:18412 → cli:33028 [S.]   2874891558  369757411    65160     0
     0.068  cli:33028 → srv:18412 [.]                1              126     0
     6.646  cli:33028 → srv:18412 [P.]   1:38        1              126    37
     6.687  srv:18412 → cli:33028 [.]                38             128     0
   201.337  srv:18412 → cli:33028 [F.]   1           38             128     0
   201.401  srv:18412 → cli:33028 [R.]   2           38             128     0
```

```text
      16ms  connect pkt-lab-srv:18412
      34ms  연결됨 (내 포트 42096)
      38ms  요청 보냄 (37바이트)
     539ms  0.5초 뒤 읽는다
     542ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:42096 → srv:18412 [S]    3262977895               64240     0
     0.044  srv:18412 → cli:42096 [S.]   2663261252  3262977896   65160     0
     0.052  cli:42096 → srv:18412 [.]                1              126     0
     5.128  cli:42096 → srv:18412 [P.]   1:38        1              126    37
     5.153  srv:18412 → cli:42096 [.]                38             128     0
   202.897  srv:18412 → cli:42096 [F.]   1           38             128     0
   202.961  srv:18412 → cli:42096 [R.]   2           38             128     0
```

```text
      18ms  connect pkt-lab-srv:18412
      35ms  연결됨 (내 포트 48970)
      39ms  요청 보냄 (37바이트)
     541ms  0.5초 뒤 읽는다
     543ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:48970 → srv:18412 [S]    233923337                64240     0
     0.044  srv:18412 → cli:48970 [S.]   1388318101  233923338    65160     0
     0.053  cli:48970 → srv:18412 [.]                1              126     0
     5.571  cli:48970 → srv:18412 [P.]   1:38        1              126    37
     5.597  srv:18412 → cli:48970 [.]                38             128     0
   201.183  srv:18412 → cli:48970 [F.]   1           38             128     0
   201.245  srv:18412 → cli:48970 [R.]   2           38             128     0
```

**stale** (서버가 2초에 닫은 연결을 3초에 다시 씀)

```text
      14ms  connect pkt-lab-srv:18414
      30ms  연결됨 (내 포트 40676)
      34ms  요청 보냄 (37바이트)
      44ms  응답 44바이트: HTTP/1.1 200 OK
      44ms  3초 쉰다 (서버는 2초 뒤 닫는다)
   3,048ms  요청 보냄 (37바이트)
   3,049ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:40676 → srv:18414 [S]    3413948684               64240     0
     0.044  srv:18414 → cli:40676 [S.]   240613571   3413948685   65160     0
     0.052  cli:40676 → srv:18414 [.]                1              126     0
     4.719  cli:40676 → srv:18414 [P.]   1:38        1              126    37
     4.776  srv:18414 → cli:40676 [.]                38             128     0
    11.990  srv:18414 → cli:40676 [P.]   1:45        38             128    44
    12.006  cli:40676 → srv:18414 [.]                45             126     0
  2016.661  srv:18414 → cli:40676 [F.]   45          38             128     0
  2056.805  cli:40676 → srv:18414 [.]                46             126     0
  3018.134  cli:40676 → srv:18414 [P.]   38:75       46             126    37
  3018.221  srv:18414 → cli:40676 [R]    240613617                    0     0
```

```text
      17ms  connect pkt-lab-srv:18414
      36ms  연결됨 (내 포트 52566)
      40ms  요청 보냄 (37바이트)
      44ms  응답 44바이트: HTTP/1.1 200 OK
      44ms  3초 쉰다 (서버는 2초 뒤 닫는다)
   3,048ms  요청 보냄 (37바이트)
   3,049ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:52566 → srv:18414 [S]    291073396                64240     0
     0.114  srv:18414 → cli:52566 [S.]   4152935969  291073397    65160     0
     0.137  cli:52566 → srv:18414 [.]                1              126     0
     5.154  cli:52566 → srv:18414 [P.]   1:38        1              126    37
     5.185  srv:18414 → cli:52566 [.]                38             128     0
     5.368  srv:18414 → cli:52566 [P.]   1:45        38             128    44
     5.372  cli:52566 → srv:18414 [.]                45             126     0
  2008.002  srv:18414 → cli:52566 [F.]   45          38             128     0
  2050.110  cli:52566 → srv:18414 [.]                46             126     0
  3012.638  cli:52566 → srv:18414 [P.]   38:75       46             126    37
  3012.715  srv:18414 → cli:52566 [R]    4152936015                   0     0
```

```text
      15ms  connect pkt-lab-srv:18414
      31ms  연결됨 (내 포트 43602)
      36ms  요청 보냄 (37바이트)
      41ms  응답 44바이트: HTTP/1.1 200 OK
      41ms  3초 쉰다 (서버는 2초 뒤 닫는다)
   3,043ms  요청 보냄 (37바이트)
   3,045ms  read() = -1 (상대가 닫았다)

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:43602 → srv:18414 [S]    3290249232               64240     0
     0.059  srv:18414 → cli:43602 [S.]   1263035939  3290249233   65160     0
     0.072  cli:43602 → srv:18414 [.]                1              126     0
     4.773  cli:43602 → srv:18414 [P.]   1:38        1              126    37
     4.908  srv:18414 → cli:43602 [.]                38             128     0
     5.133  srv:18414 → cli:43602 [P.]   1:45        38             128    44
     5.315  cli:43602 → srv:18414 [.]                45             126     0
  2009.497  srv:18414 → cli:43602 [F.]   45          38             128     0
  2049.949  cli:43602 → srv:18414 [.]                46             126     0
  3012.925  cli:43602 → srv:18414 [P.]   38:75       46             126    37
  3013.013  srv:18414 → cli:43602 [R]    1263035985                   0     0
```

**silent** (읽기 타임아웃 1초)

```text
      16ms  connect pkt-lab-srv:18413
      31ms  연결됨 (내 포트 50536)
      35ms  요청 보냄 (37바이트)
   1,042ms  java.net.SocketTimeoutException: Read timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:50536 → srv:18413 [S]    187778860                64240     0
     0.044  srv:18413 → cli:50536 [S.]   2745079555  187778861    65160     0
     0.053  cli:50536 → srv:18413 [.]                1              126     0
     5.148  cli:50536 → srv:18413 [P.]   1:38        1              126    37
     5.179  srv:18413 → cli:50536 [.]                38             128     0
  1011.628  cli:50536 → srv:18413 [F.]   38          1              126     0
  1053.734  srv:18413 → cli:50536 [.]                39             128     0
```

```text
      15ms  connect pkt-lab-srv:18413
      30ms  연결됨 (내 포트 50998)
      34ms  요청 보냄 (37바이트)
   1,049ms  java.net.SocketTimeoutException: Read timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:50998 → srv:18413 [S]    2776401166               64240     0
     0.052  srv:18413 → cli:50998 [S.]   2388695232  2776401167   65160     0
     0.061  cli:50998 → srv:18413 [.]                1              126     0
     4.099  cli:50998 → srv:18413 [P.]   1:38        1              126    37
     4.130  srv:18413 → cli:50998 [.]                38             128     0
  1013.370  cli:50998 → srv:18413 [F.]   38          1              126     0
  1055.168  srv:18413 → cli:50998 [.]                39             128     0
```

```text
      14ms  connect pkt-lab-srv:18413
      33ms  연결됨 (내 포트 56080)
      38ms  요청 보냄 (37바이트)
   1,045ms  java.net.SocketTimeoutException: Read timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:56080 → srv:18413 [S]    1980082474               64240     0
     0.046  srv:18413 → cli:56080 [S.]   1437190303  1980082475   65160     0
     0.056  cli:56080 → srv:18413 [.]                1              126     0
     6.142  cli:56080 → srv:18413 [P.]   1:38        1              126    37
     6.187  srv:18413 → cli:56080 [.]                38             128     0
  1012.669  cli:56080 → srv:18413 [F.]   38          1              126     0
  1053.216  srv:18413 → cli:56080 [.]                39             128     0
```

JDK가 닫기 전에 FIN을 보내는 곳은 `sun/nio/ch/NioSocketImpl.java`의 `close()`다. 이 맥의 JDK 21.0.10(Corretto) `lib/src.zip`에서 열었다. 컨테이너의 temurin 이미지에는 `src.zip`이 없다.

```text
889:            // shutdown output when linger interval not set to 0
890-            if (connected) {
891-                try {
892-                    var SO_LINGER = StandardSocketOptions.SO_LINGER;
893-                    if ((int) Net.getSocketOption(fd, SO_LINGER) != 0) {
894-                        Net.shutdown(fd, Net.SHUT_WR);
895-                    }
```

## ④ SYN에 대답이 없을 때

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 100%'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ctimeout
```

`ctimeout`(connect 타임아웃 3초) 1 · 2 · 3회차:

```text
      17ms  connect pkt-lab-srv:18410 (타임아웃 3000ms)
   3,039ms  java.net.SocketTimeoutException: Connect timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:42686 → srv:18410 [S]    3842491849               64240     0
  1045.212  cli:42686 → srv:18410 [S]    3842491849               64240     0
  2069.204  cli:42686 → srv:18410 [S]    3842491849               64240     0
```

```text
      21ms  connect pkt-lab-srv:18410 (타임아웃 3000ms)
   3,050ms  java.net.SocketTimeoutException: Connect timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:52042 → srv:18410 [S]    1552044476               64240     0
  1047.106  cli:52042 → srv:18410 [S]    1552044476               64240     0
  2071.659  cli:52042 → srv:18410 [S]    1552044476               64240     0
```

```text
      18ms  connect pkt-lab-srv:18410 (타임아웃 3000ms)
   3,046ms  java.net.SocketTimeoutException: Connect timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:52058 → srv:18410 [S]    2437593626               64240     0
  1053.061  cli:52058 → srv:18410 [S]    2437593626               64240     0
  2077.746  cli:52058 → srv:18410 [S]    2437593626               64240     0
```

`cnotimeout`(타임아웃 없이)은 약 2분 15초 걸린다. 연결 셋을 0.3초 간격으로 함께 띄워 한 번 떴다. 출력에서 앞 세 줄은 세 JVM이 각자 찍은 것이라 순서가 섞여 있다.

```bash
docker exec -e CAP_WAIT=2 pkt-lab-cli bash /lab/cap.sh 'port 18410' \
  bash -c 'java Call.java cnotimeout & sleep 0.3; java Call.java cnotimeout &
  sleep 0.3; java Call.java cnotimeout & wait'
```

```text
      35ms  connect pkt-lab-srv:18410
      26ms  connect pkt-lab-srv:18410
      20ms  connect pkt-lab-srv:18410
 133,012ms  java.net.ConnectException: Connection timed out
 136,486ms  java.net.ConnectException: Connection timed out
 136,179ms  java.net.ConnectException: Connection timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:58870 → srv:18410 [S]    4143615045               64240     0
   617.198  cli:58876 → srv:18410 [S]    439532160                64240     0
   905.274  cli:58888 → srv:18410 [S]    121757738                64240     0
  1039.216  cli:58870 → srv:18410 [S]    4143615045               64240     0
  1681.226  cli:58876 → srv:18410 [S]    439532160                64240     0
  1935.268  cli:58888 → srv:18410 [S]    121757738                64240     0
  2063.318  cli:58870 → srv:18410 [S]    4143615045               64240     0
  2703.688  cli:58876 → srv:18410 [S]    439532160                64240     0
  2959.202  cli:58888 → srv:18410 [S]    121757738                64240     0
  3087.436  cli:58870 → srv:18410 [S]    4143615045               64240     0
  3728.682  cli:58876 → srv:18410 [S]    439532160                64240     0
  3983.322  cli:58888 → srv:18410 [S]    121757738                64240     0
  4111.382  cli:58870 → srv:18410 [S]    4143615045               64240     0
  4753.223  cli:58876 → srv:18410 [S]    439532160                64240     0
  5007.214  cli:58888 → srv:18410 [S]    121757738                64240     0
  5136.563  cli:58870 → srv:18410 [S]    4143615045               64240     0
  5775.374  cli:58876 → srv:18410 [S]    439532160                64240     0
  6031.506  cli:58888 → srv:18410 [S]    121757738                64240     0
  7183.184  cli:58870 → srv:18410 [S]    4143615045               64240     0
  7823.233  cli:58876 → srv:18410 [S]    439532160                64240     0
  8079.207  cli:58888 → srv:18410 [S]    121757738                64240     0
 11215.427  cli:58870 → srv:18410 [S]    4143615045               64240     0
 11855.184  cli:58876 → srv:18410 [S]    439532160                64240     0
 12112.164  cli:58888 → srv:18410 [S]    121757738                64240     0
 19279.952  cli:58870 → srv:18410 [S]    4143615045               64240     0
 20304.558  cli:58876 → srv:18410 [S]    439532160                64240     0
 20304.563  cli:58888 → srv:18410 [S]    121757738                64240     0
 35665.020  cli:58870 → srv:18410 [S]    4143615045               64240     0
 36687.272  cli:58888 → srv:18410 [S]    121757738                64240     0
 36687.272  cli:58876 → srv:18410 [S]    439532160                64240     0
 67920.656  cli:58870 → srv:18410 [S]    4143615045               64240     0
 68943.222  cli:58876 → srv:18410 [S]    439532160                64240     0
 68943.230  cli:58888 → srv:18410 [S]    121757738                64240     0
```

**서버 쪽에서도 뜨기.** 같은 `loss 100%`에서 서버 컨테이너에서도 tcpdump를 띄우고 `ctimeout`을 한 번 돌렸다. 서버가 보낸 SYN-ACK는 한 줄도 없다. 받은 SYN만 있다(netem이 tcpdump보다 앞에서 버린다).

```bash
docker exec -d pkt-lab-srv bash -c \
  'tcpdump -i eth0 -nn -U -w /tmp/srv.pcap port 18410'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ctimeout
docker exec pkt-lab-srv pkill -INT tcpdump
docker exec pkt-lab-srv tcpdump -nn -ttttt -r /tmp/srv.pcap
```

```text
00:00:00.000000 IP 192.168.155.3.42600 > 192.168.155.2.18410: Flags [S], seq …
00:00:01.032374 IP 192.168.155.3.42600 > 192.168.155.2.18410: Flags [S], seq …
00:00:02.055543 IP 192.168.155.3.42600 > 192.168.155.2.18410: Flags [S], seq …
```

이때는 아직 netem을 서버 `eth0` 전체에 걸어 두었다(`tc qdisc add dev eth0 root netem loss 100%`). 클라이언트에 서버의 ARP 항목이 아직 남아 있어서 SYN이 나갔다.

**eth0 전체에 걸었을 때 — ARP.** 같은 설정에서 몇 번 더 돌리자 SYN이 아예 안 보이는 회차가 나왔다. ARP까지 필터에 넣고 `cnotimeout`을 한 번 돌렸다.

```bash
docker exec pkt-lab-srv tc qdisc add dev eth0 root netem loss 100%
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410 or arp' \
  java Call.java cnotimeout
docker exec pkt-lab-srv tc qdisc del dev eth0 root
```

```text
      18ms  connect pkt-lab-srv:18410
   3,098ms  java.net.NoRouteToHostException: No route to host

00:00:00.000000 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
00:00:00.000018 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
00:00:01.007323 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
00:00:01.007348 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
00:00:02.031139 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
00:00:02.031226 ARP, Request who-has 192.168.155.2 tell 192.168.155.3, length…
```

그래서 그 뒤로는 `pkt.sh netem`(18410에서 나가는 패킷만)으로 바꿨다. 위 `ctimeout` 세 회차는 바꾼 뒤에 다시 뜬 것이다.

```bash
bash docs/notes/packets/lab/pkt.sh clear
```

## ⑤ ss — rtt · rto

듣는 소켓:

```bash
docker exec pkt-lab-srv ss -lnt
```

```text
State  Recv-Q Send-Q Local Address:Port  Peer Address:Port
LISTEN 0      4096      127.0.0.11:42105      0.0.0.0:*
LISTEN 0      128                *:18410            *:*
LISTEN 0      128                *:18413            *:*
LISTEN 0      128                *:18412            *:*
LISTEN 0      128                *:18415            *:*
LISTEN 0      128                *:18414            *:*
```

연결 하나(`hold`)를 띄우고 4초 뒤 양쪽의 칸을 고른다. 아래 명령을 한 번에 친다.

```bash
docker exec -d pkt-lab-cli bash -c 'cd /lab && java Call.java hold'
sleep 4
docker exec pkt-lab-cli ss -tni dst :18410 | tr ' ' '\n' \
  | grep -E '^(rto|rtt|minrtt|cwnd|retrans|bytes_retrans|bytes_acked|lost):'
docker exec pkt-lab-srv ss -tni sport :18410 | tr ' ' '\n' \
  | grep -E '^(rto|rtt|minrtt|cwnd|retrans|bytes_retrans|bytes_acked|lost):'
```

그대로(지연 없음) 1 · 2 · 3회차. 위가 클라이언트, 아래가 서버다.

```text
cli  rto:201 rtt:0.216/0.063 cwnd:10 bytes_acked:630 minrtt:0.053
srv  rto:201 rtt:0.02/0.005 cwnd:10 bytes_acked:792 minrtt:0.013
```

```text
cli  rto:201 rtt:0.213/0.076 cwnd:10 bytes_acked:667 minrtt:0.032
srv  rto:201 rtt:0.027/0.01 cwnd:10 bytes_acked:792 minrtt:0.014
```

```text
cli  rto:201 rtt:0.211/0.063 cwnd:10 bytes_acked:667 minrtt:0.055
srv  rto:201 rtt:0.031/0.016 cwnd:10 bytes_acked:836 minrtt:0.016
```

`bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms'` 뒤 1 · 2 · 3회차:

```text
cli  rto:301 rtt:100.737/2.049 cwnd:10 bytes_acked:445 minrtt:100.147
srv  rto:301 rtt:100.551/2.019 cwnd:10 bytes_acked:528 minrtt:100.116
```

```text
cli  rto:302 rtt:101.273/2.778 cwnd:10 bytes_acked:408 minrtt:100.385
srv  rto:302 rtt:101.035/2.815 cwnd:10 bytes_acked:484 minrtt:100.123
```

```text
cli  rto:303 rtt:101.981/2.837 cwnd:10 bytes_acked:408 minrtt:100.475
srv  rto:302 rtt:101.511/2.559 cwnd:10 bytes_acked:528 minrtt:100.147
```

`retrans`는 재전송이 없어서 여섯 번 모두 칸 자체가 없었다. `ss -tni`의 전체 줄은 280칸쯤이라 옮기지 않았다.

## ⑥ ss — 끝난 연결의 상태

장면 하나를 돌리고 1초 뒤, 그 연결(클라이언트 포트)이 양쪽에 무엇으로 남았나를 본다. `Call.java`가 찍은 "내 포트"를 넣는다.

```bash
docker exec pkt-lab-cli bash -c 'cd /lab && java Call.java ok'
docker exec pkt-lab-cli ss -tan '( sport = :<내 포트> )'
docker exec pkt-lab-srv ss -tan '( dport = :<내 포트> )'
```

1회차(`ok` → `keep` → `silent` 차례로):

```text
== ok (클라이언트 포트 45452)
-- cli: ss -tan '( sport = :45452 )'
State Recv-Q Send-Q Local Address:Port Peer Address:Port
-- srv: ss -tan '( dport = :45452 )'
State     Recv-Q Send-Q          Local Address:Port          
      Peer Address:Port 
TIME-WAIT 0      0    
      [::ffff:192.168.155.2]:18410 [::ffff:192.168.155.3]:45452
== keep (클라이언트 포트 45460)
-- cli: ss -tan '( sport = :45460 )'
State     Recv-Q Send-Q          Local Address:Port          
      Peer Address:Port 
TIME-WAIT 0      0    
      [::ffff:192.168.155.3]:45460 [::ffff:192.168.155.2]:18410
-- srv: ss -tan '( dport = :45460 )'
State Recv-Q Send-Q Local Address:Port Peer Address:Port
== silent (클라이언트 포트 49744)
-- cli: ss -tan '( sport = :49744 )'
State      Recv-Q Send-Q          Local Address:Port          
      Peer Address:Port 
FIN-WAIT-2 0      0    
      [::ffff:192.168.155.3]:49744 [::ffff:192.168.155.2]:18413
-- srv: ss -tan '( dport = :49744 )'
State      Recv-Q Send-Q          Local Address:Port          
      Peer Address:Port 
CLOSE-WAIT 1      0    
      [::ffff:192.168.155.2]:18413 [::ffff:192.168.155.3]:49744
```

세 번의 상태만 모으면(`ok` 서버 · `keep` 클라이언트 · `silent` 클라이언트 · `silent` 서버):

```text
1회차  TIME-WAIT  TIME-WAIT  FIN-WAIT-2  CLOSE-WAIT
2회차  TIME-WAIT  TIME-WAIT  FIN-WAIT-2  CLOSE-WAIT
3회차  TIME-WAIT  TIME-WAIT  FIN-WAIT-2  CLOSE-WAIT
```

`ok` 뒤 클라이언트와 `keep` 뒤 서버에는 세 번 모두 아무것도 없었다.

## ⑦ 지연 100ms

```bash
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 20 new && java Bench.java 20 keep'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java ok
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Call.java keep
```

`Bench` 1 · 2 · 3회차(이때의 `Bench`는 계단 줄을 찍기 전 판이다):

```text
20번 new  p50 203.6ms  p90 204.9ms  p99 206.2ms  최대 206.2ms  1초 넘음 0
      타임아웃 0
20번 keep  p50 101.7ms  p90 103.1ms  p99 104.0ms  최대 104.0ms  1초 넘음 0
      타임아웃 0
```

```text
20번 new  p50 203.1ms  p90 205.1ms  p99 207.1ms  최대 207.1ms  1초 넘음 0
      타임아웃 0
20번 keep  p50 102.4ms  p90 103.4ms  p99 104.3ms  최대 104.3ms  1초 넘음 0
      타임아웃 0
```

```text
20번 new  p50 203.6ms  p90 204.9ms  p99 205.4ms  최대 205.4ms  1초 넘음 0
      타임아웃 0
20번 keep  p50 102.3ms  p90 103.9ms  p99 104.3ms  최대 104.3ms  1초 넘음 0
      타임아웃 0
```

`ok` 1회차:

```text
      13ms  connect pkt-lab-srv:18410
     132ms  연결됨 (내 포트 53684)
     141ms  요청 보냄 (56바이트)
     245ms  응답 63바이트: HTTP/1.1 200 OK

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:53684 → srv:18410 [S]    667100992                64240     0
   102.212  srv:18410 → cli:53684 [S.]   1101891981  667100993    65160     0
   102.264  cli:53684 → srv:18410 [.]                1              126     0
   112.510  cli:53684 → srv:18410 [P.]   1:57        1              126    56
   213.067  srv:18410 → cli:53684 [.]                57             128     0
   213.077  srv:18410 → cli:53684 [P.]   1:64        57             128    63
   213.090  cli:53684 → srv:18410 [.]                64             126     0
   213.091  srv:18410 → cli:53684 [F.]   64          57             128     0
   218.977  cli:53684 → srv:18410 [F.]   57          65             126     0
   320.032  srv:18410 → cli:53684 [.]                58             128     0
```

`keep` 2회차(1회차는 끝의 서버 FIN · ACK 두 줄이 찍히지 않았다. 까닭은 확인하지 못했다):

```text
      13ms  connect pkt-lab-srv:18410
     131ms  연결됨 (내 포트 46988)
     139ms  요청 보냄 (37바이트)
     247ms  응답 44바이트: HTTP/1.1 200 OK
     248ms  요청 보냄 (37바이트)
     348ms  응답 44바이트: HTTP/1.1 200 OK
     351ms  close()

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:46988 → srv:18410 [S]    3832391776               64240     0
   100.270  srv:18410 → cli:46988 [S.]   2996970706  3832391777   65160     0
   100.298  cli:46988 → srv:18410 [.]                1              126     0
   110.355  cli:46988 → srv:18410 [P.]   1:38        1              126    37
   212.018  srv:18410 → cli:46988 [.]                38             128     0
   212.036  srv:18410 → cli:46988 [P.]   1:45        38             128    44
   212.064  cli:46988 → srv:18410 [.]                45             126     0
   219.104  cli:46988 → srv:18410 [P.]   38:75       45             126    37
   319.750  srv:18410 → cli:46988 [P.]   45:89       75             128    44
   322.343  cli:46988 → srv:18410 [F.]   75          89             126     0
   423.823  srv:18410 → cli:46988 [F.]   89          76             128     0
   423.850  cli:46988 → srv:18410 [.]                90             126     0
```

## ⑧ 손실 0 · 1 · 5 · 20%

손실마다 `Bench 500 keep`(타임아웃 없이)과 `Bench 500 keep 1000`(읽기 타임아웃 1초)을 돌렸다. 이것을 세 번. 이때의 `Bench`는 계단 줄을 찍기 전 판이다. 손실 20%의 3회차 둘째 줄만 계단 줄을 넣은 뒤에 돌았다.

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-srv nstat -az TcpRetransSegs TcpExtTCPTimeouts
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep 1000'
docker exec pkt-lab-srv nstat -az TcpRetransSegs TcpExtTCPTimeouts
bash docs/notes/packets/lab/pkt.sh show
```

출력의 첫 줄은 회차 표시, 그다음 두 줄과 끝에서 둘째 · 셋째 줄은 서버의 누적 카운터(`-az`, 컨테이너를 띄운 뒤로 전부), 마지막 줄은 `show`의 netem 통계에서 `dropped`가 든 줄이다. 두 `Bench` 사이에 늘어난 카운터가 이 손실에서의 재전송이다.

**손실 0%**

1회차

```text
== netem loss 0% (srv 18410 내보냄만)
TcpRetransSegs                  112                0.0
TcpExtTCPTimeouts               79                 0.0
500번 keep  p50 0.2ms  p90 0.3ms  p99 1.1ms  최대 1.5ms  1초 넘음 0  타임아웃 0
500번 keep  p50 0.1ms  p90 0.2ms  p99 0.8ms  최대 1.1ms  1초 넘음 0  타임아웃 0
TcpRetransSegs                  112                0.0
TcpExtTCPTimeouts               79                 0.0
 Sent 110632 bytes 1008 pkt (dropped 0, overlimits 0 requeues 0)
```

2회차

```text
== netem loss 0% (srv 18410 내보냄만)
TcpRetransSegs                  394                0.0
TcpExtTCPTimeouts               146                0.0
500번 keep  p50 0.1ms  p90 0.2ms  p99 0.7ms  최대 1.5ms  1초 넘음 0  타임아웃 0
500번 keep  p50 0.1ms  p90 0.3ms  p99 0.5ms  최대 1.3ms  1초 넘음 0  타임아웃 0
TcpRetransSegs                  394                0.0
TcpExtTCPTimeouts               146                0.0
 Sent 110632 bytes 1008 pkt (dropped 0, overlimits 0 requeues 0)
```

3회차

```text
== netem loss 0% (srv 18410 내보냄만)
TcpRetransSegs                  724                0.0
TcpExtTCPTimeouts               246                0.0
500번 keep  p50 0.1ms  p90 0.2ms  p99 0.5ms  최대 3.2ms  1초 넘음 0  타임아웃 0
500번 keep  p50 0.1ms  p90 0.2ms  p99 0.8ms  최대 3.0ms  1초 넘음 0  타임아웃 0
TcpRetransSegs                  724                0.0
TcpExtTCPTimeouts               246                0.0
 Sent 110632 bytes 1008 pkt (dropped 0, overlimits 0 requeues 0)
```

**손실 1%**

1회차

```text
== netem loss 1% (srv 18410 내보냄만)
TcpRetransSegs                  112                0.0
TcpExtTCPTimeouts               79                 0.0
500번 keep  p50 0.2ms  p90 0.4ms  p99 2.0ms  최대 210.7ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.2ms  p90 0.4ms  p99 1.4ms  최대 202.7ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  118                0.0
TcpExtTCPTimeouts               79                 0.0
 Sent 111496 bytes 1020 pkt (dropped 6, overlimits 0 requeues 0)
```

2회차

```text
== netem loss 1% (srv 18410 내보냄만)
TcpRetransSegs                  394                0.0
TcpExtTCPTimeouts               146                0.0
500번 keep  p50 0.2ms  p90 0.5ms  p99 4.1ms  최대 209.4ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.1ms  p90 0.3ms  p99 1.2ms  최대 211.6ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  402                0.0
TcpExtTCPTimeouts               146                0.0
 Sent 111640 bytes 1022 pkt (dropped 8, overlimits 0 requeues 0)
```

3회차

```text
== netem loss 1% (srv 18410 내보냄만)
TcpRetransSegs                  724                0.0
TcpExtTCPTimeouts               246                0.0
500번 keep  p50 0.1ms  p90 0.3ms  p99 203.9ms  최대 209.9ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.1ms  p90 0.2ms  p99 0.8ms  최대 206.1ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  734                0.0
TcpExtTCPTimeouts               246                0.0
 Sent 111640 bytes 1022 pkt (dropped 10, overlimits 0 requeues 0)
```

**손실 5%**

1회차

```text
== netem loss 5% (srv 18410 내보냄만)
TcpRetransSegs                  118                0.0
TcpExtTCPTimeouts               79                 0.0
500번 keep  p50 0.2ms  p90 0.6ms  p99 209.8ms  최대 417.5ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.3ms  p90 0.9ms  p99 208.6ms  최대 416.2ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  173                0.0
TcpExtTCPTimeouts               84                 0.0
 Sent 113956 bytes 1054 pkt (dropped 60, overlimits 0 requeues 0)
```

2회차

```text
== netem loss 5% (srv 18410 내보냄만)
TcpRetransSegs                  402                0.0
TcpExtTCPTimeouts               146                0.0
500번 keep  p50 0.1ms  p90 0.5ms  p99 207.6ms  최대 412.6ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.1ms  p90 0.4ms  p99 208.7ms  최대 210.2ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  452                0.0
TcpExtTCPTimeouts               150                0.0
 Sent 113812 bytes 1052 pkt (dropped 52, overlimits 0 requeues 0)
```

3회차

```text
== netem loss 5% (srv 18410 내보냄만)
TcpRetransSegs                  734                0.0
TcpExtTCPTimeouts               246                0.0
500번 keep  p50 0.2ms  p90 0.4ms  p99 208.2ms  최대 416.2ms  1초 넘음 0
      타임아웃 0
500번 keep  p50 0.2ms  p90 0.4ms  p99 207.9ms  최대 410.2ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  785                0.0
TcpExtTCPTimeouts               250                0.0
 Sent 114010 bytes 1055 pkt (dropped 52, overlimits 0 requeues 0)
```

**손실 20%**

1회차

```text
== netem loss 20% (srv 18410 내보냄만)
TcpRetransSegs                  174                0.0
TcpExtTCPTimeouts               84                 0.0
500번 keep  p50 0.2ms  p90 207.3ms  p99 616.5ms  최대 1647.3ms  1초 넘음 1
      타임아웃 0
500번 keep  p50 0.3ms  p90 207.3ms  p99 416.1ms  최대 616.5ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  394                0.0
TcpExtTCPTimeouts               146                0.0
 Sent 116248 bytes 1086 pkt (dropped 234, overlimits 0 requeues 0)
```

2회차

```text
== netem loss 20% (srv 18410 내보냄만)
TcpRetransSegs                  452                0.0
TcpExtTCPTimeouts               150                0.0
500번 keep  p50 0.3ms  p90 208.3ms  p99 823.6ms  최대 3326.9ms  1초 넘음 2
      타임아웃 0
500번 keep  p50 0.3ms  p90 207.6ms  p99 415.9ms  최대 823.6ms  1초 넘음 0
      타임아웃 0
TcpRetransSegs                  724                0.0
TcpExtTCPTimeouts               246                0.0
 Sent 117412 bytes 1102 pkt (dropped 295, overlimits 0 requeues 0)
```

3회차

```text
== netem loss 20% (srv 18410 내보냄만)
TcpRetransSegs                  785                0.0
TcpExtTCPTimeouts               250                0.0
500번 keep  p50 0.2ms  p90 208.3ms  p99 613.9ms  최대 1669.7ms  1초 넘음 1
      타임아웃 0
500번 keep  p50 0.2ms  p90 206.8ms  p99 414.4ms  최대 1002.2ms  1초 넘음 1
      타임아웃 1
TcpRetransSegs                  1024               0.0
TcpExtTCPTimeouts               323                0.0
 Sent 115224 bytes 1072 pkt (dropped 263, overlimits 0 requeues 0)
```


## ⑨ 손실 20%의 커널 카운터

`nstat -n`은 지금 값을 기억만 하고, 다음 `nstat <이름>`은 그 뒤로 늘어난 만큼을 찍는다.

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 20%'
docker exec pkt-lab-srv nstat -n
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 500 keep'
docker exec pkt-lab-srv nstat TcpRetransSegs TcpExtTCPLossProbes \
  TcpExtTCPTimeouts TcpExtTCPLossProbeRecovery TcpOutSegs
bash docs/notes/packets/lab/pkt.sh show
```

1 · 2 · 3회차. 마지막 줄의 `dropped`는 netem을 건 뒤로 누적이다(회차마다 170 · 131 · 140개 늘었다).

```text
500번 keep  p50 0.2ms  p90 208.2ms  p99 616.0ms  최대 3326.7ms  1초 넘음 2
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×88 400ms×22 600ms×2 800ms×3 1600ms×1
      3300ms×1
#kernel
TcpOutSegs                      561                0.0
TcpRetransSegs                  157                0.0
TcpExtTCPTimeouts               52                 0.0
TcpExtTCPLossProbes             104                0.0
TcpExtTCPLossProbeRecovery      63                 0.0
 Sent 58360 bytes 546 pkt (dropped 170, overlimits 0 requeues 0) 
```

```text
500번 keep  p50 0.3ms  p90 207.6ms  p99 615.8ms  최대 1679.4ms  1초 넘음 2
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×82 400ms×13 600ms×2 800ms×2 1400ms×1
      1700ms×1
#kernel
TcpOutSegs                      549                0.0
TcpRetransSegs                  125                0.0
TcpExtTCPTimeouts               35                 0.0
TcpExtTCPLossProbes             90                 0.0
TcpExtTCPLossProbeRecovery      63                 0.0
 Sent 116514 bytes 1089 pkt (dropped 301, overlimits 0 requeues 0) 
```

```text
500번 keep  p50 0.2ms  p90 207.6ms  p99 418.9ms  최대 1659.9ms  1초 넘음 1
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×77 400ms×17 600ms×2 800ms×2 1700ms×1
#kernel
TcpOutSegs                      564                0.0
TcpRetransSegs                  125                0.0
TcpExtTCPTimeouts               39                 0.0
TcpExtTCPLossProbes             86                 0.0
TcpExtTCPLossProbeRecovery      53                 0.0
 Sent 175088 bytes 1638 pkt (dropped 441, overlimits 0 requeues 0) 
```

## ⑩ 재전송을 패킷으로

손실 20%에서 `Bench 30 keep`을 떴다. 두 번 떴고, 표는 2회차의 앞부분이다. 70줄을 넘어 앞의 데우기 요청 몇 개와 뒷부분을 뺐다.

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 20%'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' java Bench.java 30 keep
```

```text
30번 keep  p50 0.5ms  p90 208.2ms  p99 612.9ms  최대 612.9ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×6 600ms×1

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
…(앞 줄임)
    15.280  cli:44288 → srv:18410 [P.]   260:297     309            126    37
    15.489  srv:18410 → cli:44288 [P.]   309:353     297            128    44
    17.076  cli:44288 → srv:18410 [P.]   297:334     353            126    37
    17.192  srv:18410 → cli:44288 [P.]   353:397     334            128    44
    17.620  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.381  cli:44288 → srv:18410 [P.]   334:371     397            126    37
   227.430  srv:18410 → cli:44288 [P.]   397:441     371            128    44
   227.442  srv:18410 → cli:44288 [.]                371            128     0
            └ SACK {334:371}
   230.805  cli:44288 → srv:18410 [P.]   371:408     441            126    37
   230.839  srv:18410 → cli:44288 [.]                408            128     0
   842.837  srv:18410 → cli:44288 [P.]   441:485     408            128    44
   843.695  cli:44288 → srv:18410 [P.]   408:445     485            126    37
…(뒤 줄임)
```

1회차는 `200ms×4`, 2회차는 `200ms×6 600ms×1`이었다. 2회차의 842.837ms 줄은 응답이 세 번 버려진 뒤(약 612ms) 도착한 것이다.

## ⑪ 큰 응답과 SACK

손실 5%에서 64KB 응답 6번(데우기 포함). 세 번 떴다.

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash /lab/cap.sh 'port 18410' \
  java Bench.java 5 keep 0 '/big?kb=64'
```

```text
1회차  패킷 54개  SACK 줄 0   p50 1.7ms  최대 2.7ms
2회차  패킷 127개 SACK 줄 13  p50 2.3ms  최대 415.7ms
3회차  패킷 41개  SACK 줄 0   p50 0.9ms  최대 1.1ms
```

64KB에 패킷 수가 적은 것은 이 가상 장치가 큰 덩어리를 한 줄로 넘기기 때문이다(한 줄 길이가 1,448바이트를 넘는다). 1회차 앞부분 — 첫 SYN-ACK가 버려져 SYN이 1,064ms에 다시 갔다.

```text
5번 keep  p50 1.7ms  p90 2.7ms  p99 2.7ms  최대 2.7ms  1초 넘음 0  타임아웃 0

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:59006 → srv:18410 [S]    2266348619               64240     0
  1064.050  cli:59006 → srv:18410 [S]    2266348619               64240     0
  1064.081  srv:18410 → cli:59006 [S.]   45078211    2266348620   65160     0
  1064.098  cli:59006 → srv:18410 [.]                1              126     0
  1064.122  srv:18410 → cli:59006 [S.]   45078211    2266348620   65160     0
  1064.124  cli:59006 → srv:18410 [.]                1              126     0
  1064.687  cli:59006 → srv:18410 [P.]   1:47        1              126    46
  1064.714  srv:18410 → cli:59006 [.]                47             128     0
  1067.286  srv:18410 → cli:59006 [.]    1:1449      47             128  1448
  1067.300  cli:59006 → srv:18410 [.]                1449           131     0
  1067.383  srv:18410 → cli:59006 [.]    1449:2897   47             128  1448
…(뒤 줄임)
```

2회차의 빠른 재전송(426ms 무렵) — 353955:355403이 빠지자 SACK 두 번 뒤 0.02ms 만에 다시 왔다.

```text
  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
…
   425.993  srv:18410 → cli:59018 [.]    352507:353955 277            128  1448
   425.996  cli:59018 → srv:18410 [.]                353955         349     0
   426.011  srv:18410 → cli:59018 [.]    355403:356851 277            128  1448
   426.016  cli:59018 → srv:18410 [.]                353955         355     0
            └ SACK {355403:356851}
   426.027  srv:18410 → cli:59018 [.]    356851:358299 277            128  1448
   426.031  cli:59018 → srv:18410 [.]                353955         360     0
            └ SACK {355403:358299}
   426.049  srv:18410 → cli:59018 [.]    353955:355403 277            128  1448
   426.055  cli:59018 → srv:18410 [.]                358299         366     0
…
```

같은 2회차의 끝 쪽 손실 — SACK이 같은 블록을 계속 알리는 동안 13ms → 217ms → 424ms로 200ms씩 기다렸다.

```text
  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
…
     9.304  srv:18410 → cli:59018 [P.]   262313:308649 231            128 46336
     9.334  cli:59018 → srv:18410 [.]                308649         145     0
    13.018  srv:18410 → cli:59018 [P.]   327473:327891 231            128   418
    13.030  cli:59018 → srv:18410 [.]                308649         188     0
            └ SACK {327473:327891}
    13.049  srv:18410 → cli:59018 [.]    308649:310097 231            128  1448
    13.066  cli:59018 → srv:18410 [.]                310097         194     0
            └ SACK {327473:327891}
    13.082  srv:18410 → cli:59018 [P.]   310097:312993 231            128  2896
    13.086  cli:59018 → srv:18410 [.]                312993         205     0
            └ SACK {327473:327891}
    13.096  srv:18410 → cli:59018 [P.]   312993:317337 231            128  4344
    13.098  cli:59018 → srv:18410 [.]                317337         207     0
            └ SACK {327473:327891}
   217.152  srv:18410 → cli:59018 [.]    317337:318785 231            128  1448
   217.187  cli:59018 → srv:18410 [.]                318785         213     0
            └ SACK {327473:327891}
   217.236  srv:18410 → cli:59018 [P.]   318785:321681 231            128  2896
   217.243  cli:59018 → srv:18410 [.]                321681         224     0
            └ SACK {327473:327891}
   217.264  srv:18410 → cli:59018 [.]    321681:323129 231            128  1448
   217.268  cli:59018 → srv:18410 [.]                323129         230     0
            └ SACK {327473:327891}
   424.331  srv:18410 → cli:59018 [.]    323129:324577 231            128  1448
   424.384  cli:59018 → srv:18410 [.]                324577         236     0
            └ SACK {327473:327891}
   424.426  srv:18410 → cli:59018 [P.]   324577:327473 231            128  2896
   424.436  cli:59018 → srv:18410 [.]                327891         247     0
…
```

## ⑫ 읽기 타임아웃 1초

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 1500 keep 1000'
bash docs/notes/packets/lab/pkt.sh netem 'delay 100ms loss 20%'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 300 keep 1000'
docker exec pkt-lab-cli bash -c 'cd /lab && java Bench.java 300 keep'
```

세 번. 1 · 2회차는 계단 줄을 넣기 전 판이고, 2회차 셋째 줄부터 넣은 판이다.

1회차

```text
# 손실 20%, 1500번 keep 1000
1500번 keep  p50 0.2ms  p90 207.8ms  p99 613.8ms  최대 825.7ms  1초 넘음 0
      타임아웃 0
# 지연 100ms + 손실 20%: 300번 keep 1000 → 300번 keep
300번 keep  p50 101.3ms  p90 408.4ms  p99 712.3ms  최대 1002.6ms  1초 넘음 2
      타임아웃 2
300번 keep  p50 101.0ms  p90 410.1ms  p99 1369.4ms  최대 2595.4ms  1초 넘음 7
      타임아웃 0
```

2회차

```text
# 손실 20%, 1500번 keep 1000
1500번 keep  p50 0.2ms  p90 207.8ms  p99 417.6ms  최대 1002.5ms  1초 넘음 2
      타임아웃 2
# 지연 100ms + 손실 20%: 300번 keep 1000 → 300번 keep
300번 keep  p50 102.5ms  p90 409.9ms  p99 719.6ms  최대 1003.3ms  1초 넘음 1
      타임아웃 1
300번 keep  p50 102.6ms  p90 410.5ms  p99 724.1ms  최대 2251.9ms  1초 넘음 2
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 100ms×243 400ms×46 700ms×9 1000ms×1 2300ms×1
```

3회차

```text
# 손실 20%, 1500번 keep 1000
1500번 keep  p50 0.2ms  p90 207.8ms  p99 417.2ms  최대 825.7ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×237 400ms×48 600ms×5 800ms×8
# 지연 100ms + 손실 20%: 300번 keep 1000 → 300번 keep
300번 keep  p50 102.6ms  p90 411.8ms  p99 1004.0ms  최대 1553.8ms  1초 넘음 10
      타임아웃 9
  50ms 넘은 요청(100ms 단위): 100ms×230 200ms×5 400ms×47 500ms×1 700ms×6
      800ms×1 1000ms×9 1600ms×1
300번 keep  p50 101.3ms  p90 408.0ms  p99 725.8ms  최대 1351.7ms  1초 넘음 3
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 100ms×167 400ms×31 600ms×1 700ms×7 1100ms×1
      1300ms×1 1400ms×1
```


## ⑬ 손실 5%의 새 연결

```bash
bash docs/notes/packets/lab/pkt.sh netem 'loss 5%'
docker exec pkt-lab-cli bash -c \
  'cd /lab && java Bench.java 300 new && java Bench.java 300 keep'
```

```text
300번 new  p50 0.9ms  p90 2.0ms  p99 1047.7ms  최대 1216.2ms  1초 넘음 12
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×2 1000ms×9 1100ms×2 1200ms×1
300번 keep  p50 0.1ms  p90 0.8ms  p99 208.2ms  최대 819.2ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×15 800ms×1
```

```text
300번 new  p50 0.8ms  p90 1.7ms  p99 1044.5ms  최대 1213.2ms  1초 넘음 17
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 1000ms×15 1100ms×1 1200ms×1
300번 keep  p50 0.2ms  p90 1.0ms  p99 205.0ms  최대 209.2ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×11
```

```text
300번 new  p50 0.8ms  p90 3.2ms  p99 1064.0ms  최대 1230.5ms  1초 넘음 25
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 1000ms×18 1100ms×5 1200ms×2
300번 keep  p50 0.2ms  p90 0.7ms  p99 208.7ms  최대 210.5ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×18
```

## ⑭ 권한

새 컨테이너를 하나씩 잠깐 띄워(`pkt-lab-captest`, `--rm`) 1회 확인했다. 첫 줄은 IPv6 이웃 찾기 패킷 하나가 잡힌 것이다(길어 줄였다).

```bash
docker run --rm --name pkt-lab-captest pkt-lab:local \
  bash -c 'timeout 2 tcpdump -i eth0 -nn -c 1; echo exit=$?'
docker run --rm --name pkt-lab-captest --cap-drop NET_RAW pkt-lab:local \
  bash -c 'timeout 2 tcpdump -i eth0 -nn -c 1; echo exit=$?'
docker run --rm --name pkt-lab-captest pkt-lab:local \
  bash -c 'tc qdisc add dev eth0 root netem delay 1ms; echo exit=$?'
```

`$?`는 작은따옴표 안이라 컨테이너의 bash가 푼다. fish에서도 그대로 친다.

```text
== 기본 권한(NET_RAW 있음)
tcpdump: verbose output suppressed, use -v[v]... for full protocol decode
listening on eth0, link-type EN10MB (Ethernet), snapshot length 262144 bytes
08:32:29.773237 IP6 :: > ff02::1:ffc8:7a3c: ICMP6, neighbor solicitation, w…
1 packet captured
5 packets received by filter
0 packets dropped by kernel
exit=0
== --cap-drop NET_RAW
tcpdump: eth0: You don't have permission to perform this capture on that de…
(Attempt to create packet socket failed - CAP_NET_RAW may be required)
exit=1
== tc 기본 권한
RTNETLINK answers: Operation not permitted
exit=2
```

## ⑮ -s로 앞부분만

`Authorization` 헤더를 단 curl을 18414로 보내며 요청 패킷 하나를 뜬다. `-s 0`(전부)과 `-s 96`을 세 번씩.

```bash
docker exec pkt-lab-cli bash -c "tcpdump -i eth0 -nn -A -s 96 -c 1 \
  'dst port 18414 and tcp[tcpflags] & tcp-push != 0' & sleep 1;
  curl -s -o /dev/null -H 'Authorization: Bearer test-token-123' \
  http://pkt-lab-srv:18414/; sleep 1; kill %1; wait"
```

`-s 0` 1회차와 `-s 96` 1회차의 데이터 부분:

```text
E....F@.@.i..........NG.t.)........~.......
.K......GET / HTTP/1.1
Host: pkt-lab-srv:18414
User-Agent: curl/8.18.0
Accept: */*
Authorization: Bearer test-token-123
```

```text
E...>.@.@.DS.........vG.PT.........~.......
.V.Y.:.[GET / HTTP/1.1
Host: pkt-lab-
```

`test-token`이 찍힌 회차: `-s 0` 세 번 모두, `-s 96` 세 번 모두 없음.

## 다시 돌려 대조

노트를 다 쓴 뒤 위 ① ~ ⑮를 처음부터 한 번씩 다시 돌렸다(같은 날, `pkt.sh down` → `up`부터). concept의 범위는 이 회차까지 넣은 것이다.

| 실험 | 위 회차들 | 다시 돌림 |
| --- | --- | --- |
| ① 패킷 수 `ok` · `keep` | 10 · 12 | 10 · 12 |
| ③ 플래그 순서 · 자바가 본 것 | 장면마다 같음 | 같음(`reset`은 `[F.]` → `[R.]`, `read() = -1`) |
| ④ `ctimeout` SYN 시각 | 0 · 1.05 ~ 1.06 · 2.07 ~ 2.08초 | 0 · **1.02 · 2.04초**, 3.04초에 포기 |
| ④ `cnotimeout` 포기 | 133.0 · 136.2 · 136.5초 | **132.5 · 132.9 · 133.4초**, SYN 11개 |
| ④ eth0 전체 `loss 100%` | SYN 없음, 3.1초 | **SYN 7개, 14.3초** (아래) |
| ⑤ 클라이언트 · 서버 `rtt`(그대로) | 0.211 ~ 0.216 · 0.020 ~ 0.031ms | **0.38 · 0.048ms**, `rto` 201 · 201 |
| ⑤ `rtt` · `rto`(지연 100ms) | 100.6 ~ 102.0ms · 301 ~ 303 | 101.6 · 101.4ms · 302 · 302 |
| ⑥ 상태 넷 | TIME-WAIT · TIME-WAIT · FIN-WAIT-2 · CLOSE-WAIT | 같음 |
| ⑦ 지연 100ms p50 `new` · `keep` | 203.1 ~ 203.6 · 101.7 ~ 102.4ms | **204.0** · 101.9ms |
| ⑧ p99(0% · 1%), 최대(20%) | 0.5 ~ 1.1 · 0.8 ~ 203.9 · 616.5 ~ 3,326.9ms | **1.5** · **204.3** · **3,352.5ms** |
| ⑨ 카운터(손실 20%) | 재전송 125 ~ 157, TLP 86 ~ 104 | 125 · 87 |
| ⑪ 64KB 손실 5% | SACK 줄 0 · 13 · 0 | 0 (패킷 40개) |
| ⑫ 타임아웃 수 | 0 · 2 · 0 / 2 · 1 · 9 | **3** / 1 |
| ⑬ 1초 넘음 `new` · `keep` | 12 · 17 · 25 / 0 · 0 · 0 | **11** / 0 |
| ⑭ `--cap-drop NET_RAW` · `tc` | 실패 · 실패 | 같음 |
| ⑮ `-s 96`에 토큰이 찍힌 회차 | 3번 중 0 | 1번 중 0 |

`up`의 Docker DNS 포트는 42105에서 38807로 바뀌었다. 띄울 때마다 다르다.

**`cnotimeout` 2회차.** 포기 줄은 세 JVM이 한꺼번에 찍어 글자가 섞였다(`133,393` · `132,906ms`). 세 연결의 SYN이 모두 11개, 9번째부터 둘째 · 셋째 연결이 1ms 안에 나갔다.

```text
      28ms  connect pkt-lab-srv:18410
      36ms  connect pkt-lab-srv:18410
      16ms  connect pkt-lab-srv:18410
 132,545ms  java.net.ConnectException: Connection timed out
  133,393132,906ms  ms  java.net.ConnectException: Connection timed out
java.net.ConnectException: Connection timed out

  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:45046 → srv:18410 [S]    3373536397               64240     0
   492.283  cli:45056 → srv:18410 [S]    4192732958               64240     0
   827.828  cli:45060 → srv:18410 [S]    3790638285               64240     0
  1045.520  cli:45046 → srv:18410 [S]    3373536397               64240     0
  1495.383  cli:45056 → srv:18410 [S]    4192732958               64240     0
  1879.385  cli:45060 → srv:18410 [S]    3790638285               64240     0
  2070.299  cli:45046 → srv:18410 [S]    3373536397               64240     0
  2519.414  cli:45056 → srv:18410 [S]    4192732958               64240     0
  2901.511  cli:45060 → srv:18410 [S]    3790638285               64240     0
  3093.449  cli:45046 → srv:18410 [S]    3373536397               64240     0
  3541.790  cli:45056 → srv:18410 [S]    4192732958               64240     0
  3926.519  cli:45060 → srv:18410 [S]    3790638285               64240     0
  4119.425  cli:45046 → srv:18410 [S]    3373536397               64240     0
  4565.536  cli:45056 → srv:18410 [S]    4192732958               64240     0
  4949.312  cli:45060 → srv:18410 [S]    3790638285               64240     0
  5143.093  cli:45046 → srv:18410 [S]    3373536397               64240     0
  5591.432  cli:45056 → srv:18410 [S]    4192732958               64240     0
  5975.267  cli:45060 → srv:18410 [S]    3790638285               64240     0
  7190.079  cli:45046 → srv:18410 [S]    3373536397               64240     0
  7639.045  cli:45056 → srv:18410 [S]    4192732958               64240     0
  8021.757  cli:45060 → srv:18410 [S]    3790638285               64240     0
 11221.427  cli:45046 → srv:18410 [S]    3373536397               64240     0
 11669.485  cli:45056 → srv:18410 [S]    4192732958               64240     0
 12053.547  cli:45060 → srv:18410 [S]    3790638285               64240     0
 19669.558  cli:45046 → srv:18410 [S]    3373536397               64240     0
 20181.466  cli:45056 → srv:18410 [S]    4192732958               64240     0
 20182.441  cli:45060 → srv:18410 [S]    3790638285               64240     0
 36053.320  cli:45046 → srv:18410 [S]    3373536397               64240     0
 36567.454  cli:45056 → srv:18410 [S]    4192732958               64240     0
 36567.456  cli:45060 → srv:18410 [S]    3790638285               64240     0
 68309.476  cli:45046 → srv:18410 [S]    3373536397               64240     0
 68821.268  cli:45056 → srv:18410 [S]    4192732958               64240     0
 68821.275  cli:45060 → srv:18410 [S]    3790638285               64240     0
```

**eth0 전체 `loss 100%` 2회차.** 이번에는 앞선 실험으로 클라이언트에 서버의 ARP 항목이 남아 있었다. SYN이 1초 간격으로 나가다, 5.3초부터 ARP가 한 줄씩 세 번, 11.2초부터 두 줄씩 세 번 나가고 14.3초에 끝났다. 처음 셋은 남은 항목을 확인하는 물음, 뒤 셋은 방송으로 본다(**추정**, 패킷의 목적지 주소는 `-e`를 주지 않아 보지 못했다).

```text
      16ms  connect pkt-lab-srv:18410
  14,309ms  java.net.NoRouteToHostException: No route to host
  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이
     0.000  cli:40922 → srv:18410 [S]    606814729                64240     0
  1026.950  cli:40922 → srv:18410 [S]    606814729                64240     0
  2049.768  cli:40922 → srv:18410 [S]    606814729                64240     0
  3073.833  cli:40922 → srv:18410 [S]    606814729                64240     0
  4098.025  cli:40922 → srv:18410 [S]    606814729                64240     0
  5122.029  cli:40922 → srv:18410 [S]    606814729                64240     0
  7170.493  cli:40922 → srv:18410 [S]    606814729                64240     0

00:00:05.313919 ARP, Request who-has 192.168.155.2 tell 19…
00:00:06.337902 ARP, Request who-has 192.168.155.2 tell 19…
00:00:07.361970 ARP, Request who-has 192.168.155.2 tell 19…
00:00:11.202000 ARP, Request who-has 192.168.155.2 tell 19…
00:00:11.202024 ARP, Request who-has 192.168.155.2 tell 19…
00:00:12.226245 ARP, Request who-has 192.168.155.2 tell 19…
00:00:12.226285 ARP, Request who-has 192.168.155.2 tell 19…
00:00:13.250416 ARP, Request who-has 192.168.155.2 tell 19…
00:00:13.250451 ARP, Request who-has 192.168.155.2 tell 19…
```

**⑤ 그대로 · 지연 100ms** (위가 클라이언트):

```text
cli  rto:201 rtt:0.38/0.124 cwnd:10 bytes_acked:667 minrtt:0.051
srv  rto:201 rtt:0.048/0.022 cwnd:10 bytes_acked:792 minrtt:0.016
cli  rto:302 rtt:101.615/2.499 cwnd:10 bytes_acked:445 minrtt:100.316
srv  rto:302 rtt:101.383/2.602 cwnd:10 bytes_acked:528 minrtt:100.14
```

**⑦ ⑧ ⑨ ⑫ ⑬의 `Bench` 줄**(차례대로: 지연 100ms `new` · `keep`, 손실 0 · 1 · 5 · 20%마다 타임아웃 없이 · 1초, 손실 20% 카운터, 손실 20% 1,500번, 손실 5% `new` · `keep`, 지연 100ms + 손실 20% 타임아웃 1초 · 없이). 이번에는 모두 계단 줄을 찍는 판이다.

```text
# delay-bench
20번 new  p50 204.0ms  p90 205.1ms  p99 206.4ms  최대 206.4ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×20
20번 keep  p50 101.9ms  p90 103.0ms  p99 103.5ms  최대 103.5ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 100ms×20
# loss0
500번 keep  p50 0.2ms  p90 0.4ms  p99 1.5ms  최대 3.2ms  1초 넘음 0  타임아웃 0
500번 keep  p50 0.2ms  p90 0.3ms  p99 1.1ms  최대 3.0ms  1초 넘음 0  타임아웃 0
# loss1
500번 keep  p50 0.2ms  p90 0.4ms  p99 204.3ms  최대 207.6ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×13
500번 keep  p50 0.2ms  p90 0.5ms  p99 1.3ms  최대 208.1ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×3
# loss5
500번 keep  p50 0.2ms  p90 0.5ms  p99 208.1ms  최대 210.0ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×25
500번 keep  p50 0.2ms  p90 0.6ms  p99 208.6ms  최대 210.3ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×26
# loss20
500번 keep  p50 0.3ms  p90 208.1ms  p99 615.1ms  최대 3352.5ms  1초 넘음 2
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×84 400ms×20 600ms×2 800ms×2 1400ms×1
      3400ms×1
500번 keep  p50 0.4ms  p90 207.9ms  p99 417.3ms  최대 1003.9ms  1초 넘음 2
      타임아웃 1
  50ms 넘은 요청(100ms 단위): 200ms×81 400ms×15 600ms×1 800ms×2 1000ms×2
# counters
500번 keep  p50 0.3ms  p90 207.1ms  p99 417.1ms  최대 1440.1ms  1초 넘음 1
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×73 400ms×21 600ms×1 800ms×1 1400ms×1
#kernel
TcpOutSegs                      554                0.0
TcpRetransSegs                  125                0.0
TcpExtTCPTimeouts               37                 0.0
TcpExtTCPLossProbes             87                 0.0
TcpExtTCPLossProbeRecovery      55                 0.0
# loss20-to
1500번 keep  p50 0.1ms  p90 207.7ms  p99 416.7ms  최대 1004.1ms  1초 넘음 3
      타임아웃 3
  50ms 넘은 요청(100ms 단위): 200ms×237 400ms×38 600ms×7 800ms×4 1000ms×3
# newkeep
300번 new  p50 1.0ms  p90 1.5ms  p99 1061.1ms  최대 1272.4ms  1초 넘음 11
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 1000ms×6 1100ms×4 1300ms×1
300번 keep  p50 0.2ms  p90 0.6ms  p99 209.0ms  최대 211.1ms  1초 넘음 0
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 200ms×21
# d100loss20
300번 keep  p50 101.1ms  p90 406.6ms  p99 711.1ms  최대 1001.4ms  1초 넘음 1
      타임아웃 1
  50ms 넘은 요청(100ms 단위): 100ms×249 200ms×1 400ms×42 700ms×7 1000ms×1
300번 keep  p50 101.9ms  p90 409.4ms  p99 725.9ms  최대 1321.2ms  1초 넘음 3
      타임아웃 0
  50ms 넘은 요청(100ms 단위): 100ms×245 400ms×45 700ms×7 1000ms×1
      1100ms×1 1300ms×1
```


## 정리

```bash
bash docs/notes/packets/lab/pkt.sh down
docker ps -a --filter name=pkt-lab --format '{{.Names}}'
```

`down`은 두 컨테이너와 네트워크 `pkt-lab-net`을 지운다. 이미지 `pkt-lab:local`은 남긴다. 지우려면 `docker rmi pkt-lab:local`(받은 것을 다시 받게 된다).

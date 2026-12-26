# Kafka — 메시지가 사라지거나 두 번 올 때 — acks · 오프셋 커밋 · 오류 처리기 · 키와 순서 · 랙

> **실무 노트** — 부모는 [두 번 쓰기와 중복](../dual-write/concept.md)이다. 그 노트 [8-1절](../dual-write/concept.md#8-1-kafka)이 "다운로드가 필요해 실험하지 않았다"고 남긴 빈칸을 진짜 브로커 셋에 대고 잰다. `KafkaTemplate` · `@KafkaListener`를 처음 쓸 때, 메시지가 빠지거나 두 번 처리됐을 때 본다.

지휘하는 프로그램(이하 **지휘자**)이 브로커 셋과 Spring Boot 앱(자식 프로세스)을 띄우고, 앱이나 브로커를 죽이거나(`kill -9` · `docker kill`) 얼리며(`docker pause`) 센다. 앱의 Kafka 설정은 **Boot 자동 설정 그대로**이고, 바꾼 것만 적는다. 가져갈 것: "보냈다"를 확인하는 법(3절), 언제 커밋하고 무엇이 두 번 오는지(5절), 실패한 메시지가 가는 곳(6절), 순서가 지켜지는 범위(7절).

나눠 읽는 예: **1일차** 1 ~ 3절, **2일차** 4 ~ 6절, **3일차** 7 ~ 9절. 명령 하나가 몇 분씩 걸린다(3회 반복). 절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/kafka`](../../../src/kafka/java/com/example/demo/notes/kafka/README.md).

> **먼저 읽으면 좋은 것**
>
> - [기초 13 4-3절](../basics/13-scale.md#4-3-큐와-로그--kafka가-로그인-이유) — 큐와 로그(코드 모형)
> - [두 번 쓰기 2-4절](../dual-write/concept.md#2-4-전달-보장-세-가지--정확히-한-번은-어디서-오나) · [5절](../dual-write/concept.md#5-받는-쪽--두-번-와도-한-번만) **(가장 중요)** — 전달 보장 세 가지, 두 번 온 메시지를 유니크 키로 거르기. 여기서 다시 풀지 않는다
> - [복제 지연 2절](../replication/concept.md#2-복제란--한-줄이-레플리카로-건너가기까지) — 리더와 복제본(3절의 `acks`)
> - [배포 생명주기 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill) — SIGTERM과 SIGKILL(5 · 7절)

환경: MacBook Pro 2018(i5-8259U, RAM 8GB) · macOS 15.8.3 · OrbStack · JDK 21.0.10 · Spring Boot 3.5.15 · spring-kafka 3.3.16 · kafka-clients 3.9.2 · 브로커 `confluentinc/cp-kafka:7.4.0`(Apache Kafka 3.4, KRaft, 컨트롤러 1 + 브로커 3, 설정은 힙 말고 기본값). 2026-12-26에 쟀다. 변형마다 **3번** 반복했고, 흔들리는 값은 3번의 범위로 적는다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [Kafka는 큐가 아니라 로그다](#2-kafka는-큐가-아니라-로그다)
3. [보내는 쪽에서 잃기 — acks · 리더 죽이기 · send()의 반환값](#3-보내는-쪽에서-잃기--acks--리더-죽이기--send의-반환값)
4. [보내는 쪽에서 두 번 — 재시도와 멱등 프로듀서](#4-보내는-쪽에서-두-번--재시도와-멱등-프로듀서)
5. [받는 쪽 — 오프셋을 언제 커밋하나](#5-받는-쪽--오프셋을-언제-커밋하나)
6. [처리에 실패한 메시지 — 기본 오류 처리기 · DLT · 독 메시지](#6-처리에-실패한-메시지--기본-오류-처리기--dlt--독-메시지)
7. [순서와 리밸런스 — 키 · 컨슈머가 들고 날 때 · 느린 처리](#7-순서와-리밸런스--키--컨슈머가-들고-날-때--느린-처리)
8. [컨슈머 랙 — 밀리고 있는지 보는 법](#8-컨슈머-랙--밀리고-있는지-보는-법)
9. [다 했다면 — 점검 표 · 할 수 있다 · PR에서 물어볼 것](#9-다-했다면--점검-표--할-수-있다--pr에서-물어볼-것)
10. [핵심 정리 · 지금은 건너뛰어도 되는 것](#10-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 답을 적는다. 답은 각 절에 있고, [10절](#10-핵심-정리--지금은-건너뛰어도-되는-것)에서 맞춰 본다.

1. 1,000개를 처리하던 컨슈머를 600번째쯤에서 `kill -9`하고 다시 띄웠다(Boot 기본값). 처리 횟수는? ① 1,000 ② 더 많다 ③ 더 적다. 다시 처리하기까지는? ① 5초 안 ② 40초 넘게
2. Spring Boot가 만든 `KafkaTemplate`의 `acks` 기본값은? ① 0 ② 1 ③ all (3절)
3. `acks=1`로 1,000개를 보내 성공 콜백을 다 받았다. 그사이 팔로워 둘이 잠깐 멈춰 있었고, 이어서 리더가 죽었다. 남은 것은? ① 1,000 ② 일부 ③ 0 (3절)
4. `send()` 10만 번이 예외 없이 돌아오자마자 앱이 `kill -9`로 죽었다. 남은 것은? ① 10만 ② 절반쯤 ③ 그보다 적다 (3절)
5. `enable.auto.commit=true`(5초마다 자동 커밋)에서 처리 도중 죽으면 ① 잃는다 ② 두 번 받는다. 리스너가 일을 다른 스레드에 넘기고 바로 돌아오면? (5절)
6. 리스너가 어떤 메시지에서 매번 예외를 던진다. 기본 설정에서 그 메시지는? ① 끝없이 다시 시도 ② 몇 번 하고 버린다 ③ 컨테이너가 멈춘다. JSON이 아닌 메시지라 읽기(역직렬화)부터 실패하면? (6절)
7. 키 없이 보낸 같은 주문의 "생성 · 결제"가 거꾸로 처리될 수 있나? 키를 주면? (7절)

첫 실험이 1번이다. 메시지 1,000개를 파티션 셋인 토픽에 보내고, 컨슈머 하나가 한 건에 10ms씩 처리한다. 처리가 600번쯤 찍히면 `kill -9`하고, 같은 그룹으로 다시 띄워 끝까지 처리한다. Docker가 있어야 한다([runbook 준비](runbook.md#준비)). 브로커가 없으면 지휘자가 띄운다.

```bash
./gradlew -q kafkaLab -Pscenario=first
```

<details>
<summary>답 펼치기</summary>

```text
## [1] Spring Kafka 기본 (AckMode BATCH · enable.auto.commit=false)
  1회: 죽일 때 처리 607 · 커밋 246 | 다시 띄우고 첫 처리까지 45.2초
       끝까지: 처리 1,361 · 중복 361 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 2번 · 처음 79(처리 101) ·
           마지막 246(처리 248)
  2회: 죽일 때 처리 610 · 커밋 518 | 다시 띄우고 첫 처리까지 44.0초
       끝까지: 처리 1,092 · 중복 92 · 빠짐 0
  3회: 죽일 때 처리 637 · 커밋 500 | 다시 띄우고 첫 처리까지 45.0초
       끝까지: 처리 1,137 · 중복 137 · 빠짐 0
```

(2회 · 3회의 커밋 위치 줄은 줄였다. 전체는 [runbook ①](runbook.md#-먼저-찍어-보기--first).)

- **②, 1,000보다 많다.** 세 번 모두 빠짐 0, 중복 92 ~ 361.
- **② 40초 넘게.** 다시 띄운 컨슈머가 첫 처리를 하기까지 44.0 ~ 45.2초 걸렸다. ★ 앱이 뜨는 데는 몇 초면 되는데, 그동안 아무것도 처리하지 않았다.
- 중복 수는 "죽일 때 처리 − 커밋"과 같다(607 − 246 = 361). 커밋 위치는 죽기 전에 한두 번만 바뀌었고, 바뀐 뒤 처리한 것이 모두 다시 왔다.

</details>

**두 번 온 까닭.** Spring Kafka의 기본은 `poll()`로 받은 한 묶음(최대 500건)을 다 처리한 **뒤에** 그 끝을 커밋한다. 묶음 중간에 죽으면 마지막 커밋 뒤에 처리한 것을 다시 받는다. Kafka의 기본은 **최소 한 번**이다([두 번 쓰기 2-4절](../dual-write/concept.md#2-4-전달-보장-세-가지--정확히-한-번은-어디서-오나)).

**45초를 기다린 까닭.** 죽은 컨슈머는 "나간다"는 말을 못 한다. 그룹을 맡은 브로커는 하트비트가 `session.timeout.ms`(기본 45초) 끊겨야 죽은 것으로 보고, 그때까지 파티션을 다시 나누지 못한다(7-2절).

---

## 2. Kafka는 큐가 아니라 로그다

큐는 읽으면 지우고, 로그는 읽어도 지우지 않는다([기초 13 4-3절](../basics/13-scale.md#4-3-큐와-로그--kafka가-로그인-이유)의 코드 모형). 여기서는 진짜 브로커에서 본다. 그룹마다 "어디까지 읽었나"를 따로 들고, 지우는 것은 보관 기간(기본 7일)이 지났을 때뿐이다.

용어: **토픽**은 이름 붙은 로그, **파티션**은 토픽을 나눈 조각(순서는 그 안에서만), **오프셋**은 파티션 안의 번호, **컨슈머 그룹**은 같은 `group.id`의 묶음(그룹 안에서 파티션 하나는 컨슈머 하나에게만), **커밋**은 "N 앞까지 처리했다"는 기록, **LAG**(랙)은 파티션 끝과 커밋 위치의 차다.

Kafka에 딸려 오는 명령만으로 이것들을 본다. 키:값 여섯 줄을 보내고 그룹 `g1`으로 읽은 뒤, 세 줄을 더 보낸다.

```bash
./gradlew -q kafkaLab -Pscenario=log
```

> **예측.** 세 줄을 더 보낸 뒤 `g1`의 LAG 합은? 새 그룹 `g2`가 `--from-beginning`으로 읽으면 몇 개? `g1`을 처음으로 되감으면? 새 그룹 `g3`가 `--from-beginning` 없이 읽으면?

<details>
<summary>답 펼치기</summary>

```text
$ kafka-consumer-groups --describe --group g1-a0a4cb
PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG  CONSUMER-ID
0         3              6              3    -
1         3              3              0    -
2         0              0              0    -

$ kafka-console-consumer --group g2-a0a4cb --from-beginning --max-messages 9
Partition:1  Offset:0  order-1  created
Partition:1  Offset:1  order-1  paid
Partition:1  Offset:2  order-1  cancelled
Partition:0  Offset:0  order-2  created
…(order-2 · order-3 여섯 줄)
Processed a total of 9 messages

(g1 을 처음으로 되감고 다시 읽기) … Processed a total of 9 messages

$ kafka-console-consumer --group g3-a0a4cb --timeout-ms 8000 (--from-beginning
    없음)
Processed a total of 0 messages
```

(줄였다. 전체는 [runbook ②](runbook.md#-로그--오프셋--lag--log).)

- **LAG 3.** 세 줄이 모두 파티션 0에 들어갔고 `g1`의 커밋은 3에 머물렀다.
- **`g2`는 9개.** 읽어도 지워지지 않는다. 파티션 **안**의 순서는 늘 같다.
- **되감은 `g1`도 9개.** 커밋 위치만 바꾸면 다시 처리한다.
- **`g3`는 0개.** ★ 새 그룹은 커밋이 없으니 처음부터 읽을 것 같지만, 끝에서부터 읽었다.

</details>

**Spring Boot의 기본도 `latest`다.** 컨슈머의 `auto.offset.reset` 기본값이 `latest`라서, 커밋이 없는 그룹은 **끝에서부터** 읽는다(3-1절). 새 서비스를 배포하기 전에 쌓인 메시지는 그 그룹에게 없는 것과 같다. 처음부터 읽으려면 `spring.kafka.consumer.auto-offset-reset=earliest`. 1 · 5절 실험도 `earliest`로 돌렸다.

---

## 3. 보내는 쪽에서 잃기 — acks · 리더 죽이기 · send()의 반환값

파티션마다 복제본이 여럿(여기서는 셋) 있다. 하나가 **리더**로 쓰기를 받고, 나머지 **팔로워**가 리더를 따라 복사한다. 리더를 잘 따라오는 복제본 목록을 **ISR**(in-sync replicas)이라 한다. 프로듀서의 `acks`는 "언제 성공이라고 답할까"다.

| `acks` | 브로커가 답하는 때 |
| --- | --- |
| `0` | 답하지 않는다. 보내면 성공으로 친다 |
| `1` | 리더가 자기 로그에 쓰면 |
| `all` (`-1`) | ISR에 든 복제본이 모두 받으면 |

### 3-1. Boot가 만든 프로듀서 · 컨슈머의 실제 값

기본값은 클라이언트 버전마다 다르다. kafka-clients 2.x의 `acks` 기본은 `1`이었고, 3.0부터 `all` · 멱등 프로듀서 켜짐이 됐다(KIP-679). 그래서 앱이 시작할 때 찍는 `ProducerConfig values` · `ConsumerConfig values`에서 줄을 뽑는다.

```bash
./gradlew -q kafkaLab -Pscenario=send -Pargs='--kafka.only=1'
```

```text
  프로듀서 (ProducerConfig values):
    acks = -1
    enable.idempotence = true
    retries = 2147483647
    max.in.flight.requests.per.connection = 5
    delivery.timeout.ms = 120000
  컨슈머 (ConsumerConfig values):
    enable.auto.commit = false
    auto.offset.reset = latest
    max.poll.records = 500
    max.poll.interval.ms = 300000
    session.timeout.ms = 45000
    partition.assignment.strategy = [RangeAssignor, CooperativeStickyAssignor]
  리스너 컨테이너:
    ackMode=BATCH · syncCommits=true · errorHandler=null(컨테이너 기본)
```

(몇 줄 줄였다. 전체는 [runbook ③](runbook.md#-보내는-쪽의-실제-설정--send-반환값--send).)

`acks = -1`이 `all`이다. 컨슈머의 `enable.auto.commit=false`는 Spring Kafka가 넣은 값이고, 컨테이너가 묶음마다 커밋한다(`ackMode=BATCH`).

### 3-2. 리더를 죽이면 — acks별로

파티션 1 · 복제 3인 토픽에 0.2ms마다 2만 개를 보내다가 5,000번째 직전에 리더를 `docker kill`. 성공 콜백인데 토픽에 없는 것을 센다.

> **예측.** `acks=0` · `1` · `all`에서 "성공인데 없음"은 각각 몇 개쯤일까? 0 · 수십 · 수천 가운데 고른다.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=1'   # 2 · 3도
```

<details>
<summary>답 펼치기</summary>

| `acks` | 보냄 · 성공 콜백 | 성공인데 없음(3번) | 새 리더가 보이기까지 |
| --- | --- | --- | --- |
| `0` | 20,000 · 20,000 | 1,150 · 3,614 · 15,570 | 5.9 ~ 6.2초 |
| `1` | 20,000 · 20,000 | 0 · 0 · 0 | 4.9 ~ 6.0초 |
| `all` | 20,000 · 20,000 | 0 · 0 · 0 | 5.1 ~ 6.9초 |

(출력은 [runbook ④](runbook.md#-acks--리더-죽이기--acks).)

- **`acks=0`은 20,000번 모두 "성공"이라고 했고, 수천 개가 없다.** 답을 기다리지 않으니 죽은 리더에게 보낸 것도 성공이다. 잃는 수는 연결이 끊긴 걸 알아채기까지 얼마나 보냈느냐에 달려 크게 흔들렸다.
- **`acks=1`도 이번엔 0이었다.** 왜 운이 좋았는지가 3-3절이다.
- **출력의 `(멱등 프로듀서 꺼짐)`.** ★ `acks`만 `0` · `1`로 바꾸면 멱등 프로듀서도 같이 꺼진다(4절에서 이것이 중복을 만든다). `enable.idempotence`를 따로 적지 않았을 때 클라이언트가 끈다(런북 단서).

</details>

### 3-3. 팔로워가 뒤처져 있었다면

3-2의 `acks=1`은 팔로워가 몇 ms 안에 따라붙어 운이 좋았다. 팔로워 둘을 `docker pause`로 얼린 채(2초 남짓, 아직 ISR 안) 1,000개를 보내고 리더를 죽인다.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=4'   # 5 는 acks=all
```

<details>
<summary>답 펼치기</summary>

```text
## [4] 팔로워 둘을 멈추고 보낸 뒤 리더 죽이기 · acks=1
  1회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 1,000 · 실패인데 있음 0 · 중복 0
## [5] 팔로워 둘을 멈추고 보낸 뒤 리더 죽이기 · acks=all
  1회: 보냄 1,000 · 성공 콜백 0 · 실패 콜백 1,000 {TimeoutException=1000}
       토픽에 남음 127 · 성공인데 없음 0 · 실패인데 있음 127 · 중복 0
```

(줄였다. 전체는 [runbook ④](runbook.md#-acks--리더-죽이기--acks).)

- **`acks=1`: "성공" 1,000개가 모두 없다(3번 모두).** ★ 리더 혼자 쓰고 답했고, 팔로워는 못 받은 채 리더가 죽었다. 팔로워는 아직 ISR 안이라 정상 절차로 새 리더가 됐고, 1,000개는 사라졌다. 다시 띄운 옛 리더도 새 리더를 따라 잘라 냈다.
- **`acks=all`: 죽이기 전 "성공"은 0.** 2 · 3회는 팔로워가 풀린 뒤 재전송이 성공해 다 남았다. 1회는 다 시간 초과로 "실패"했는데 127개가 토픽에 있다. ★ 실패 콜백은 "없다"가 아니라 "모른다"다.
- `acks=1`이 잃는 것은 "리더가 썼고, 팔로워가 아직 못 받았는데, 리더가 죽은" 메시지다. 팔로워가 GC · 디스크 · 네트워크로 잠깐 멈춘 날 한꺼번에 잃는다. [복제 지연 노트](../replication/concept.md)의 비동기 복제와 같은 모양이다.

</details>

**리더가 바뀌는 데 3 ~ 8초.** 3-2 · 3-3의 열다섯 번 모두 3.2 ~ 8.3초. KRaft 컨트롤러는 하트비트가 `broker.session.timeout.ms`(기본 9초) 끊긴 브로커를 내보내고 리더를 다시 뽑는다. 그보다 빠른 것은 연결이 끊긴 것을 먼저 알아챈 것으로 본다(추론). 그동안 그 파티션에는 쓸 수 없다.

### 3-4. ISR이 줄어든 뒤 — min.insync.replicas · unclean

`acks=all`의 "모두"는 **지금 ISR에 든 것** 모두다. 팔로워가 오래 멈추면 ISR에서 빠지고, 남은 리더 하나만 받아도 `all`이 된다. 팔로워 둘을 얼린 채 ISR이 리더 하나로 줄 때까지 기다린 뒤 100개를 보내고, 리더를 죽인다.

- `min.insync.replicas`: `acks=all`이 성공하려면 ISR에 최소 몇 개가 있어야 하나. 브로커 기본은 `1`이다.
- `unclean.leader.election.enable`: ISR 밖의 뒤처진 복제본도 리더가 될 수 있나. 기본 `false`.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=6'   # 7 · 8 도
```

<details>
<summary>답 펼치기</summary>

```text
## [6] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 ·
    min.insync.replicas=1 (기본) · acks=all
  1회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 100 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (리더를 죽인 뒤 6.9초: 리더 없음 · ISR [2] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
## [7] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 ·
    unclean.leader.election.enable=true · acks=all
       토픽에 남음 0 · 성공인데 없음 100 · 실패인데 있음 0 · 중복 0
       (손으로 unclean 선출 → 성공 · 리더 1 · ISR [1, 2] · 이때 읽힌 성공 값 0)
## [8] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 · min.insync.replicas=2 ·
    acks=all
  1회: 보냄 100 · 성공 콜백 0 · 실패 콜백 100 {TimeoutException=100}
       (리더 로그의 NotEnoughReplicasException 43줄)
```

(몇 줄 줄였다. 세 번 모두 같은 모양이다. 전체는 [runbook ④](runbook.md#-acks--리더-죽이기--acks).)

- **ISR이 리더 하나로 줄기까지 9.3 ~ 21.6초**(6 · 7 · 8 아홉 번). 브로커 설정 `replica.lag.time.max.ms`(30초)보다 빨랐다. KRaft에서는 하트비트가 끊긴 브로커를 컨트롤러가 먼저 내보내는 것으로 본다(3-3절의 9초, 추론).
- **[6] 기본값: 리더 혼자 받고 "성공".** 리더가 죽자 **리더가 없는** 파티션이 됐다(남은 복제본은 ISR 밖). 죽은 브로커를 다시 띄우자 100개가 다 있었다. 잃지 않는 대신 그 브로커가 돌아올 때까지 멈춘다.
- **[7] unclean 선출을 켜면 100개를 잃는다.** 뒤처진 복제본이 리더가 된다. 멈추는 대신 잃기를 고르는 설정이다. 이 버전에서는 저절로 뽑히지 않아 `kafka-leader-election --election-type unclean`으로 시켰다.
- **[8] `min.insync.replicas=2`면 처음부터 실패.** 브로커가 `NotEnoughReplicasException`으로 거절하고, 프로듀서는 다시 보내다 15초 뒤 `TimeoutException`. "성공"이 없으니 잃은 것도 없다. 흔한 권장은 **복제 3 · `min.insync.replicas=2` · `acks=all`** — 하나가 죽어도 쓰고, 둘이 죽으면 멈춘다.

</details>

### 3-5. `send()`가 돌아왔다고 간 게 아니다

`KafkaTemplate.send()`는 보내지 않고 **줄을 세운다**. 메시지는 프로듀서 안의 버퍼에 쌓이고, 따로 도는 전송 스레드가 묶어서 보낸다. 돌려주는 `CompletableFuture`가 끝나야 성공인지 안다. 흔한 코드는 이 반환값을 버린다.

```java
kafkaTemplate.send("orders", orderId, json); // 반환값을 안 본다
log.info("주문 이벤트 보냄");
```

이 코드로 세 장면을 본다. 앱은 Boot가 만든 `KafkaTemplate`을 그대로 쓴다.

> **예측.** (a) 2MB짜리 값 하나(브로커가 받는 크기 1MB를 넘는다)를 섞어 다섯 개를 보내면? (b) 받을 수 없는 토픽(`min.insync.replicas=4`인데 복제는 셋)에 보내면 "보냄"은 찍힐까, 실패는 언제 어디에 보일까? (c) 1절 4번 — `send()` 10만 번 뒤 곧바로 죽으면?

```bash
./gradlew -q kafkaLab -Pscenario=send -Pargs='--kafka.only=2'   # 3 · 4 · 5 도
```

<details>
<summary>답 펼치기</summary>

```text
## [2] 값 0 ~ 4 를 보내는데 2 만 2MB (max.request.size 1MB 넘음) · 반환값을 버림
    send() 돌아옴: 값 0
    send() 돌아옴: 값 1
      org.apache.kafka.common.errors.RecordTooLargeException: The messag
  1회: 종료 코드 1 · ERROR 로그 2줄 · 토픽에 남은 값 [0, 1]
## [3] min.insync.replicas=4 인 토픽(복제 3)에 값 0 ~ 4 · 반환값을 버림
    send() 돌아옴: 값 0
    …(값 4 까지)
    보냄 5건 — 예외 없음
    12:36:01.730 ERROR [kafka-producer-network-thread | producer-1] o.
      org.apache.kafka.common.errors.TimeoutException: Expiring 1 record
  1회: 종료 코드 0 · ERROR 로그 5줄 · "보냄" 뒤 첫 ERROR 까지 15.0초 ·
      토픽에 남은 값 []
## [4] send() 100,000번(값 100바이트) → 곧바로 Runtime.halt(0) (종료 훅 없음 =
    kill -9)
  1회: send() 100000번 돌아옴 · 1507ms ·
      종료 코드 0 → 토픽에 남음 26,478 / 100,000
```

(줄였다. 전체는 [runbook ③](runbook.md#-보내는-쪽의-실제-설정--send-반환값--send).)

- **(a) 크기 초과는 조용하지 않다.** 너무 큰 메시지는 버퍼에 넣기 전에 검사해 `send()`가 그 자리에서 예외를 던졌다. 이 앱은 그 예외로 시작에 실패했다(종료 코드 1).
- **(b) 브로커가 거절하는 것은 조용하다.** `send()` 다섯 번이 다 돌아와 "보냄 5건 — 예외 없음". 실패는 15.0초 뒤(3번 모두) 다른 스레드의 ERROR 로그로만 보였다(기본값이면 2분 뒤). 반환값을 버리면 앱은 영영 모른다.
- **(c) 갑자기 죽으면 버퍼째 잃는다.** ★ 10만 번이 1.3 ~ 2.1초 만에 다 돌아왔지만 남은 것은 23,754 ~ 35,058개(3번). 정상 종료([5])는 프로듀서를 닫으며 버퍼를 다 보내 3번 모두 100,000개.

</details>

**고치는 법.** 잃으면 안 되는 메시지는 결과를 본다(`send(...).get(5, SECONDS)` 또는 `whenComplete`에서 실패 처리). 정상 종료는 버퍼를 비우지만 `kill -9` · OOM은 못 막는다([배포 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill)). DB와 같이 쓰는 일은 **아웃박스**로([두 번 쓰기 4절](../dual-write/concept.md#4-트랜잭셔널-아웃박스--사라지지-않게)).

**브로커의 fsync.** 브로커는 기본으로 메시지마다 fsync하지 않고(`log.flush.interval.messages`가 `Long.MAX_VALUE`) 복제본으로 지킨다. 이 절은 프로세스만 죽였다. 기계가 꺼지는 경우([내구성 2-2절](../durability/concept.md#2-2-장애는-하나가-아니다))는 재지 않았다.

---

## 4. 보내는 쪽에서 두 번 — 재시도와 멱등 프로듀서

답이 늦으면 프로듀서는 다시 보낸다(`delivery.timeout.ms` 2분 안에서). 답이 늦은 것은 "안 받았다"가 아니다([외부 호출 8-4절](../resilience/concept.md#8-4-중복--타임아웃은-실패가-아니라-모름이다)). 받아 놓고 답만 늦었으면 두 번 쌓인다.

장면을 만든다. 0.5ms마다 하나씩 4,000개를 보내다가 리더를 6초 얼린다. 요청 시간 초과(`request.timeout.ms`)를 2초로 줄여, 얼어 있는 사이 프로듀서가 "답이 없다"며 다시 보내게 한다. 얼었던 리더는 풀리자마자 쌓여 있던 요청을 처리한다.

> **예측.** 멱등 프로듀서를 끄면(`enable.idempotence=false`) 토픽에 몇 줄이 생길까? ① 4,000 ② 4,000보다 많다. 켜면? 그리고 멱등 프로듀서로 100개를 보낸 앱이 다시 떠서 같은 100개를 또 보내면?

```bash
./gradlew -q kafkaLab -Pscenario=retry
```

<details>
<summary>답 펼치기</summary>

```text
## [1] enable.idempotence=false · acks=all
  1회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,154줄 · 서로 다른 값 4,000 · 중복 154 · 순서가 뒤바뀐 곳 70
  2회: …토픽 4,258줄 · 서로 다른 값 4,000 · 중복 258 · 순서가 뒤바뀐 곳 209
  3회: …토픽 4,412줄 · 서로 다른 값 4,000 · 중복 412 · 순서가 뒤바뀐 곳 2
## [2] 기본값 (enable.idempotence=true · acks=all)
  1회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,000줄 · 서로 다른 값 4,000 · 중복 0 · 순서가 뒤바뀐 곳 0
## [3] 멱등 프로듀서 A 가 100개 → 닫음 → 새 프로듀서 B 가 같은 100개
  1회: 토픽 200줄 · 서로 다른 값 100 · 중복 100
```

(줄였다. 전체는 [runbook ⑤](runbook.md#-재전송과-멱등-프로듀서--retry).)

- **멱등을 끄면 중복 154 ~ 412줄, 순서도 2 ~ 209곳 뒤집혔다.** 콜백은 4,000번 모두 "성공". 재전송이 앞 요청을 앞질렀다(한 연결에 요청 5개까지, `max.in.flight.requests.per.connection=5`).
- **기본값(멱등 켜짐)은 3번 모두 정확히 4,000줄, 순서 그대로.**
- **[3] 새 프로듀서가 다시 보낸 100개는 그대로 100개 중복.** 3번 모두.

</details>

**멱등 프로듀서가 거르는 범위.** 브로커는 (프로듀서 ID, 파티션, 순번)이 이미 있으면 다시 쓰지 않는다(KIP-98). **한 프로듀서 세션 안의 재전송**만 거른다. 앱이 다시 떠서 보내면 새 ID라 못 거른다 — 아웃박스 릴레이가 "보냈는데 표시 전에 죽은" 중복이 이것이다([두 번 쓰기 8-1절](../dual-write/concept.md#8-1-kafka)). 그 중복은 받는 쪽이 거른다(5-3절).

---

## 5. 받는 쪽 — 오프셋을 언제 커밋하나

커밋이 처리보다 **앞**이면 죽을 때 잃고, **뒤**면 죽을 때 두 번 받는다. 1절의 실험을 커밋 방식 다섯으로 되풀이한다. 처리 600번쯤에서 `kill -9`, 다시 띄워 끝까지.

| 변형 | 설정 | 커밋하는 때 |
| --- | --- | --- |
| [1] | 기본 | 묶음을 다 처리한 뒤 |
| [2] | `listener.ack-mode=record` | 한 건마다 처리 뒤 |
| [3] | `consumer.enable-auto-commit=true` | 다음 `poll()` 안에서, 5초가 지났으면 |
| [4] | [3] + 일을 다른 스레드에 넘기고 돌아옴 | 같다 |
| [5] | `manual_immediate` + `acknowledge()` 먼저 | 받자마자 |

> **예측.** 다섯 줄 각각 "중복" · "빠짐" 가운데 무엇이 생길까? [3]의 자동 커밋은 처리 전일까 뒤일까?

```bash
./gradlew -q kafkaLab -Pscenario=commit
```

<details>
<summary>답 펼치기</summary>

| 변형 | 죽일 때 처리 · 커밋 | 끝까지 중복 | 빠짐 | 다시 처리까지 |
| --- | --- | --- | --- | --- |
| [1] | 602 ~ 613 · 299 ~ 586 | 16 ~ 310 | 0 | 43.3 ~ 44.4초 |
| [2] | 601 ~ 608 · 처리와 같음 | 0 | 0 | 44.9 ~ 45.2초 |
| [3] | 607 ~ 609 · 500 | 107 ~ 109 | 0 | 43.7 ~ 43.8초 |
| [4] | 600 ~ 615 · **1,000** | 0 | **385 ~ 400** | (남은 일 없음) |
| [5] | 603 ~ 607 · 처리 + 1 | 0 | **1** | 45.1 ~ 45.2초 |

(표는 3번의 범위. 출력 전체는 [runbook ⑥](runbook.md#-커밋-시점-다섯-가지--commit).)

- **[1] 기본 · [3] 자동 커밋: 두 번 받는다, 잃지 않는다.** 자동 커밋인 [3]도 잃지 않았다(5-1절).
- **[2] 한 건마다 커밋: 중복 0.** 틈이 한 건뿐이다. 대신 메시지마다 커밋을 보낸다.
- **[4] 넘기고 돌아오면 잃는다.** ★ 처리가 402번일 때 커밋은 이미 1,000(끝)이었다. 죽고 나니 처리 안 된 385 ~ 400개는 커밋만 된 채 다시 오지 않았다. 다시 띄운 컨슈머는 할 일이 없었다.
- **[5] 받자마자 커밋: 처리 중이던 1건을 잃는다.** 3번 모두 정확히 1.

</details>

### 5-1. 자동 커밋은 따로 도는 타이머가 아니다

"자동 커밋은 처리 전에 커밋해서 잃는다"는 말이 흔하지만 [3]은 잃지 않았다. 자동 커밋은 **다음 `poll()` 안에서**, 5초가 지났으면, 그때까지 받아 간 위치를 커밋한다(소스, 런북 단서). 리스너는 묶음을 다 처리해야 다음 `poll()`을 부르니 커밋되는 위치는 늘 처리한 것이다.

잃는 것은 [4]처럼 **처리가 `poll()`과 떨어질 때**다. 일을 다른 스레드(실행기 · `@Async`)에 넘기고 돌아오면, 컨테이너는 곧바로 다음 `poll()`을 부르고 "받아 간 것"을 커밋한다. 넘긴 일이 끝나기 전에 죽으면 커밋만 남는다.

### 5-2. 다시 띄워도 45초

다섯 변형 모두 다시 처리하기까지 약 45초(`session.timeout.ms`). `kill -9` · OOM이면 새 컨슈머가 떠도 그 파티션들은 45초 멈춘다. 정상 종료는 "나간다"를 알려 몇 초면 끝난다(7-2절).

### 5-3. 두 번 와도 한 번만 — 유니크 키 먼저

중복은 Kafka 설정으로 없애지 못한다. [1]에 [두 번 쓰기 5-4절](../dual-write/concept.md#5-4-유니크-키를-먼저-넣고-같은-트랜잭션에서-처리)의 방법을 붙인다. 메시지 ID를 유니크 키 표에 먼저 넣고, 같은 트랜잭션에서 결과(`total + 1`)를 쓴다. DB는 H2 파일 DB다.

```bash
./gradlew -q kafkaLab -Pscenario=dedup
```

<details>
<summary>답 펼치기</summary>

```text
## [1] Spring Kafka 기본 + 유니크 키 먼저 INSERT(H2 파일 DB)
  1회: 죽일 때 처리 615 · 커밋 496 | 다시 띄우고 첫 처리까지 44.2초
       끝까지: 처리 1,041 · 중복 41 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 3번 · 처음 18(처리 35) ·
           마지막 496(처리 499) · 걸러 냄 78 · total 1,000
```

- **결과(`total`)는 3번 모두 정확히 1,000.** Kafka는 여전히 두 번 줬고(커밋 뒤에 처리해 다시 받은 것 119 ~ 224개), 그중 이미 DB에 있던 78 ~ 211개는 INSERT가 중복 키로 실패해 걸러졌다.
- **그런데 `처리`가 6 ~ 41번 두 번 찍혔다.** ★ 죽기 직전에 커밋한 트랜잭션 몇십 개가 H2 파일에서 사라져 "처음 보는 메시지"로 다시 처리됐다. H2가 커밋을 잠깐 모았다 쓰기 때문으로 본다(`WRITE_DELAY`, 추론). 결과 행과 키 행이 같은 트랜잭션이라 함께 사라졌고, 그래서 `total`은 맞았다.

</details>

---

## 6. 처리에 실패한 메시지 — 기본 오류 처리기 · DLT · 독 메시지

리스너가 예외를 던지면 Spring Kafka의 **오류 처리기**(`CommonErrorHandler`)가 받는다. 빈을 따로 두지 않으면 컨테이너가 `DefaultErrorHandler`를 만든다. 값 `"0"` ~ `"9"` 가운데 `"4"`에서만 매번 예외를 던지는 리스너로 본다.

> **예측.** 기본 오류 처리기는 `"4"`를 몇 번 시도할까? 시도 사이 간격은? 그동안 `"5"`는 처리될까? 마지막에 `"4"`는 어떻게 될까?

```bash
./gradlew -q kafkaLab -Pscenario=error
```

<details>
<summary>답 펼치기</summary>

```text
## [1] 기본 (오류 처리기 빈 없음)
  1회: "4" 시도 10번 · 간격 ms [299, 519, 513, 534, 522, 514, 514, 518, 512] ·
      "5" 처리는 첫 실패 4965ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       … DefaultErrorHandler - Backoff FixedBackOff{interval=0,
           currentAttempts=10, maxAttempts=9} exhausted for err-e858b5-0@4
## [2] DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(1000ms,
    2))
  1회: "4" 시도 3번 · 간격 ms [1099, 1082] · "5" 처리는 첫 실패 2880ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       err-9eda65-dlt 에 1건: 값 4 · 파티션 0
       err-9eda65-dlt 의 모양: PartitionCount: 1  ReplicationFactor: 1
```

(줄였다. 전체는 [runbook ⑧](runbook.md#-리스너-예외--error).)

- **10번 시도하고 버린다(②).** 처음 1번 + 다시 9번. 그 뒤 ERROR 로그 한 줄을 남기고 커밋을 10(끝)까지 올렸다. `"4"`는 다시 오지 않는다. 로그를 보는 사람이 없으면 아무도 모르게 사라진 메시지다.
- **간격 0인데 약 0.5초씩, 그동안 뒤 메시지도 멈춘다.** ★ `FixedBackOff{interval=0}`인데 시도 사이가 약 500ms였다. 되돌아가(`seek`) 다시 `poll()`할 때 브로커가 새 데이터를 기다리는 `fetch.max.wait.ms`(기본 500ms)로 보고, 100ms로 줄이자 간격도 약 100ms가 됐다([runbook ⑧](runbook.md#-리스너-예외--error)). 같은 파티션의 `"5"`는 약 5초 뒤에야 처리됐다.
- **[2] DLT: 3번 해 보고 `-dlt`로.** 원래 오프셋 · 예외가 머리글에 붙었다. ★ 그 DLT는 **복제 1**로 저절로 만들어졌다(브로커 `default.replication.factor=1`). 브로커 하나가 죽으면 실패 모음도 사라진다. DLT는 미리 만든다.

</details>

**DLT**(dead letter topic)는 끝내 처리하지 못한 메시지를 옮겨 두는 토픽이다. `DeadLetterPublishingRecoverer`가 `<토픽>-dlt`로 보낸다(3.3.16의 이름. 옛 글의 `.DLT`가 아니다). 코드는 [`LabConfig.dltErrorHandler`](../../../src/kafka/java/com/example/demo/notes/kafka/app/LabConfig.java).

### 6-1. 읽기부터 실패하면 — 독 메시지

JSON으로 받는 리스너에 JSON이 아닌 메시지 하나가 섞였다. 이런 메시지를 **독 메시지**(poison pill)라 한다. 실패가 리스너가 아니라 그 앞의 역직렬화(바이트 → 객체)에서 난다.

> **예측.** `value-deserializer`만 `JsonDeserializer`로 두면 그 메시지는? 6절의 기본 오류 처리기처럼 몇 번 하고 넘어갈까?

```bash
./gradlew -q kafkaLab -Pscenario=poison
```

<details>
<summary>답 펼치기</summary>

```text
## [1] value-deserializer=JsonDeserializer (오류 처리 없음)
  1회: 5초 동안 done 3 · ERROR 줄 12,012 · 로그 258,236줄(28MB) ·
      커밋 위치 3 / 7
       Caused by: …RecordDeserializationException: Error deserializing
## [2] ErrorHandlingDeserializer 로 감싸기 (오류 처리기는 기본)
  1회: 5초 동안 done 6 · ERROR 줄 1 · 로그 74줄(0MB) · 커밋 위치 7 / 7
       … Backoff FixedBackOff{interval=0, currentAttempts=1, maxAttempts=0}
## [3] ErrorHandlingDeserializer + DLT
  1회: 5초 동안 done 6 · ERROR 줄 0 · 로그 26줄(0MB) · 커밋 위치 7 / 7
       poison-13e3d4-dlt 에 1건: 값 not-json · 파티션 0
```

(줄였다. 전체는 [runbook ⑨](runbook.md#-독-메시지--poison).)

- **[1] 끝없이 되풀이한다.** ★ "10번 하고 버림"이 없다. 5초 동안 ERROR 10,958 ~ 12,012줄, 로그 26 ~ 28MB(3번), 커밋은 3에 멈췄다. 실패가 `poll()` 안에서 나서 오류 처리기가 셀 기회가 없다.
- **[2] 감싸면 1번 만에 넘어간다.** `maxAttempts=0` — 역직렬화 실패는 다시 해도 같으니 처음부터 다시 하지 않는다. 나머지 셋도 처리됐다.
- **[3] DLT를 붙이면 그 메시지가 `-dlt`에 남는다.** 머리글에 `DeserializationException`.

</details>

**고치는 법.** `ErrorHandlingDeserializer`로 감싸고 진짜 역직렬화기는 안쪽에 둔다. 실패를 기록에 실어 넘기니 오류 처리기가 곧바로 버리거나 DLT로 보낸다.

```properties
spring.kafka.consumer.value-deserializer=\
  org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
spring.kafka.consumer.properties.spring.deserializer.value.delegate.class=\
  org.springframework.kafka.support.serializer.JsonDeserializer
```

---

## 7. 순서와 리밸런스 — 키 · 컨슈머가 들고 날 때 · 느린 처리

### 7-1. 순서는 파티션 안에서만

주문 300개가 `CREATED` → `PAID` → `CANCELLED`를 보낸다(i번째 차례에 주문 i 생성 · i-5 결제 · i-10 취소). 파티션 셋, 리스너 스레드 셋, 값 약 1KB.

> **예측.** 키 없이 보내면 순서가 틀린 주문이 생길까? 키를 주문 ID로 주면? 값이 20바이트쯤으로 작으면?

```bash
./gradlew -q kafkaLab -Pscenario=order
```

<details>
<summary>답 펼치기</summary>

```text
## [1] 키 없이 send(topic, 값) · 값 약 1KB
  1회: 파티션별 246 / 332 / 322건 · 사건이 둘 이상 파티션에 흩어진 주문 225
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 162 (그중 PAID 가 CREATED
           보다 먼저 86) · 리스너 스레드 3
## [3] 키 없이 · 값 20바이트 안팎(덧붙임 없음)
  1회: 파티션별 900 / 0 / 0건 · 사건이 둘 이상 파티션에 흩어진 주문 0
```

([2] 키 = 주문 ID는 3번 모두 흩어진 주문 0 · 순서가 틀린 주문 0. 전체는 [runbook ⑩](runbook.md#-키와-순서--order).)

- **키 없이: 300개 중 108 ~ 162개 주문의 순서가 틀렸다(3번).** 그중 57 ~ 86개는 결제가 생성보다 먼저 처리됐다.
- **키 없이 작은 값: 순서는 맞았지만 900건이 한 파티션, 스레드 하나.** ★ 리스너 스레드를 셋 띄웠는데 둘은 놀았다.

</details>

**왜.** 키가 있으면 키의 해시로 파티션을 고른다. 같은 키는 늘 같은 파티션이고, 파티션 하나는 스레드 하나가 차례로 읽는다. 키가 없으면 기본 파티셔너가 한 파티션에 `batch.size`(16KB)만큼 넣고 다음으로 옮긴다(kafka-clients 3.3부터, KIP-794). 1KB 값이면 열여섯 건쯤마다 파티션이 바뀌어 한 주문이 흩어진다. 작은 값 900건은 16KB 안팎이라 한 파티션에 몰렸다. "키 없이도 순서가 맞았다"는 값 크기와 속도에 달린 우연이다. [두 번 쓰기 4-6절](../dual-write/concept.md#4-6-순서--skip-locked는-순서를-섞는다)의 릴레이도 같은 키를 같은 일꾼에게 준다.

### 7-2. 컨슈머가 들고 날 때 — 리밸런스

그룹에 컨슈머가 들어오거나 나가면 파티션을 다시 나눈다. 이것을 **리밸런스**(rebalance)라 한다. 파티션 여섯, 컨슈머 A · B(프로세스 둘)가 초당 50개를 나눠 처리하는 중에, 10초 뒤 일을 하나 일으킨다.

> **예측.** C가 새로 들어올 때, B가 SIGTERM으로 내려갈 때, B를 `kill -9`할 때 — 각각 파티션이 몇 초 멈출까? 중복은 어느 경우에 생길까?

```bash
./gradlew -q kafkaLab -Pscenario=rebalance
```

<details>
<summary>답 펼치기</summary>

```text
## [1] C 가 새로 들어온다 (컨슈머를 하나 더 띄움)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.3초 · 1초 넘게 멈춘 파티션 없음
          +7.0초  B revoke [3, 4, 5]
          +7.2초  A revoke [0, 1, 2]
          +7.3초  C assign [2, 3]
## [2] B 가 SIGTERM 으로 내려간다 (배포 · 정상 종료)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.2초 · 1초 넘게 멈춘 파티션 p3 2.6 ·
      p4 2.1 · p5 1.8초
          +0.1초  B revoke [3, 4, 5]
          +1.9초  A assign [0, 1, 2, 3, 4, 5]
## [3] B 를 kill -9 (프로세스가 죽음)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 p0 53.1 ·
      p1 60.8 · p2 47.1 · p3 12.3 · p4 9.2 · p5 8.6초
         +47.0초  A assign [0, 1, 2, 3, 4, 5]
```

(시각은 일을 일으킨 때부터. 줄였다. 전체는 [runbook ⑪](runbook.md#-리밸런스--rebalance).)

- **들어올 때: 모두 내놓고 0.1 ~ 0.3초 만에 다시 받았다.** 1초 넘게 멈춘 파티션 없음(3번).
- **SIGTERM: B의 파티션이 1.8 ~ 2.7초 멈췄다.** B가 나가며 커밋하고 알려 준다.
- **`kill -9`: B의 파티션 셋이 47 ~ 61초 멈췄다.** ★ 45초를 기다린 뒤 A가 받았고, A는 밀린 것을 따라잡느라 자기 파티션도 7 ~ 13초씩 멈췄다.
- 중복 · 빠짐은 9번 모두 0이었다. 묶음이 작아 커밋이 잦았던 덕으로 본다(추론). 1 · 5절처럼 묶음이 크면 두 번 온다.

</details>

**왜 다 내놓나.** 기본 할당 전략 목록의 첫째 `RangeAssignor`(eager)는 리밸런스 때 모두가 파티션을 내놓고 다시 받는다(3-1절).

### 7-3. 처리가 너무 느리면 — max.poll.interval.ms

컨슈머는 `poll()`을 `max.poll.interval.ms`(기본 5분) 안에 다시 불러야 그룹에 남는다. 실험은 이 값을 10초로 줄이고, 한 건 1.5초짜리 일을 `max.poll.records=10`(15초어치)과 `5`(7.5초어치)로 45초 본다.

```bash
./gradlew -q kafkaLab -Pscenario=slow
```

<details>
<summary>답 펼치기</summary>

```text
## [1] max.poll.records=10 (한 번에 15초어치)
  1회: 처리 호출 30 · 서로 다른 값 10 · 중복 20 · 커밋 위치 0 / 30
       로그: "poll timeout has expired" 3줄 · CommitFailedException 2줄
## [2] max.poll.records=5 (한 번에 7.5초어치)
  1회: 처리 호출 30 · 서로 다른 값 30 · 중복 0 · 커밋 위치 25 / 30
       로그: "poll timeout has expired" 0줄 · CommitFailedException 0줄
```

(3번 모두 같다. 전체는 [runbook ⑫](runbook.md#-느린-처리--slow).)

- **[1] 처음 10개만 세 번 처리하고 커밋은 0.** ★ 15초 동안 `poll()`을 못 불러 쫓겨났고, 커밋은 `CommitFailedException`, 다시 들어와 같은 10개를 받는다. 결제 호출이었다면 같은 결제가 반복된다.
- **[2] 묶음 5개면 정상.** 30개를 다 처리했다(커밋 25는 마지막 묶음 처리 중에 관찰이 끝나서).

</details>

기본값이면 500건 × 0.6초 = 5분이다. 외부 API가 느려지는 날 난다. `max.poll.records`를 줄이거나 한 건에 타임아웃을 둔다.

---

## 8. 컨슈머 랙 — 밀리고 있는지 보는 법

들어오는 속도가 처리 속도보다 빠르면 LAG이 는다. 파티션 셋인 토픽에 초당 200개를 20초 보내고, 한 프로세스에 리스너 스레드 넷(`concurrency=4`)이 한 건에 20ms씩(스레드 하나가 많아야 초당 50개) 처리한다.

> **예측.** 스레드 넷이면 초당 200개를 따라갈까? `--describe --members`에서 파티션을 받은 컨슈머는 몇일까?

```bash
./gradlew -q kafkaLab -Pscenario=lag
```

<details>
<summary>답 펼치기</summary>

```text
## [1] LAG 이 느는 모양 · 파티션보다 많은 컨슈머
  1회: LAG 합 5초 815 → 10초 1,608 → 15초 2,409 → 20초 3,551 · 보냄 6,279 ·
      다 따라잡기까지 32.0초
         CONSUMER-ID                  #PARTITIONS   (10초 때 --members)
         consumer-g-44421d-1-cfb8…    1
         consumer-g-44421d-4-3f75…    0
```

(1회만. 전체는 [runbook ⑬](runbook.md#-랙--lag).)

- **못 따라간다.** LAG이 잴 때마다 약 800씩 늘었다(3번 모두 마지막에 3,282 ~ 3,654). 보내기를 멈춘 뒤 다 따라잡기까지 31.3 ~ 32.0초.
- **스레드 넷 중 하나는 놀았다.** ★ 파티션이 셋이라 넷째 컨슈머는 `#PARTITIONS 0`이다. 따라가려면 스레드가 아니라 파티션을 늘려야 한다.
- "5초 · 10초 …"는 잰 차례다. `--describe`가 1 ~ 2초씩 걸려 실제로는 더 오래 보냈다(보냄 6,136 ~ 6,279).

</details>

**보는 곳.** `kafka-consumer-groups --describe`의 LAG 칸이나 컨슈머 메트릭 `records-lag-max`(재지 않음). LAG은 **개수**다. 시간으로 보려면 처리 속도로 나누거나 메시지 시각과 처리 시각의 차를 잰다([지연 측정 2절](../latency/concept.md#2-지연은-숫자-하나가-아니라-분포다)). 파티션은 늘릴 수만 있고, 늘리면 키 → 파티션이 바뀐다(재지 않음).

---

## 9. 다 했다면 — 점검 표 · 할 수 있다 · PR에서 물어볼 것

### 9-1. 증상에서 시작하는 점검 표

| 증상 | 확인 하나 | 절 |
| --- | --- | --- |
| 새 컨슈머가 그전에 쌓인 메시지를 안 읽는다 | `auto.offset.reset`이 `latest`(기본)인가, 그 그룹의 커밋이 있었나(`--describe`) | 2 |
| 보냈다는 로그는 있는데 메시지가 없다 | `send()` 반환값을 보나, `LoggingProducerListener` ERROR가 있나, 앱이 `kill -9`로 죽었나 | 3-5 |
| 브로커 장애 뒤 메시지 몇 개가 없다 | 그 토픽의 `acks` · `min.insync.replicas`, `unclean.leader.election.enable` | 3-2 ~ 3-4 |
| 같은 메시지를 두 번 처리 | 정상이다(최소 한 번). 받는 쪽이 유니크 키로 거르나. 토픽에 두 줄이면 `enable.idempotence` | 4, 5-3 |
| 컨슈머가 죽은 뒤 일부 파티션이 1분 가까이 멈춤 | `session.timeout.ms`(기본 45초). 죽었나 · 내려갔나 | 5-2, 7-2 |
| 메시지가 처리되지 않고 사라졌다(DLT도 없음) | 리스너 예외 뒤 `DefaultErrorHandler`의 `Backoff … exhausted` ERROR가 있나 | 6 |
| 같은 ERROR가 초당 수만 줄, LAG이 한 파티션만 그대로 | 역직렬화 실패인가(`RecordDeserializationException`). `ErrorHandlingDeserializer`가 있나 | 6-1 |
| 같은 묶음을 계속 다시 처리하고 커밋이 안 는다 | `poll timeout has expired` WARN, 한 묶음 처리 시간 vs `max.poll.interval.ms` | 7-3 |
| LAG이 계속 는다, 컨슈머를 늘려도 그대로 | `--describe --members`의 `#PARTITIONS`가 0인 컨슈머가 있나(파티션 수) | 8 |

### 9-2. 할 수 있다

고친 뒤에는 되돌린다(`git checkout -- src/kafka`). 직접 해 본 결과는 runbook 맨 끝.

- [ ] **노트를 닫고**, 기본 설정의 컨슈머가 처리 도중 죽으면 잃는지 두 번 받는지, 언제 다시 처리하는지 이유와 함께 말할 수 있다.
- [ ] [`AckFirstWork.on`](../../../src/kafka/java/com/example/demo/notes/kafka/app/AckFirstWork.java)에서 `ack.acknowledge()`를 처리 **뒤**로 옮긴다. 확인: `-Pscenario=commit -Pargs='--kafka.reps=1 --kafka.only=5'`의 빠짐이 0이 된다. 중복이 몇 개 생기고 왜인지도 말한다.
- [ ] [`Sender`](../../../src/kafka/java/com/example/demo/notes/kafka/app/Sender.java)의 `halt` 경로를 고쳐 갑자기 죽어도 다 보내게 한다(한 줄). 확인: `-Pscenario=send -Pargs='--kafka.reps=1 --kafka.only=4'`가 `100,000 / 100,000`.
- [ ] [`LabConfig.dltErrorHandler`](../../../src/kafka/java/com/example/demo/notes/kafka/app/LabConfig.java)에서 `IllegalStateException`을 다시 시도하지 않는 예외로 등록한다(`DefaultErrorHandler`의 메서드를 자동 완성으로 찾는다). 확인: `-Pscenario=error -Pargs='--kafka.reps=1 --kafka.only=2'`의 `"4" 시도 1번`.
- [ ] 떠 있는 랩에서 `docker exec kafka-lab-1 kafka-consumer-groups --bootstrap-server kafka-lab-1:19092 --list`로 그룹 하나를 골라 `--describe`하고 LAG 합을 말한다.
- [ ] **노트를 닫고** PR 표의 왼쪽 열만 보고 무엇이 잘못될 수 있는지와 보여 줄 시나리오를 말할 수 있다.

### 9-3. PR에서 물어볼 것

| 이런 코드가 보이면 | PR에서 물어볼 것 |
| --- | --- |
| `send(...)` 반환값을 안 본다 · DB 저장 직후 `send()` | 실패하면 누가 아나요? 둘 사이에서 죽으면요(아웃박스)? |
| `acks=1`, 새 토픽에 `min.insync.replicas`가 없다 · 복제 1 | 브로커 하나가 죽으면 "성공"한 메시지는요? |
| `@KafkaListener` 안에서 DB에 쓴다, 유니크 키가 없다 | 같은 메시지가 두 번 오면 결과가 두 번 들어가지 않나요? |
| 리스너가 `@Async` · 실행기에 일을 넘기고 돌아온다 | 넘긴 일이 끝나기 전에 죽으면 커밋만 되고 사라지지 않나요? |
| `ack-mode=manual*`에서 `acknowledge()`가 처리보다 앞이다 | 처리 중에 죽으면 그 메시지는 영영 안 오는데 괜찮나요? |
| 오류 처리기 빈이 없다 | 열 번 실패한 메시지는 로그 한 줄 남기고 사라지는데, 그걸 누가 보나요? |
| `JsonDeserializer`를 바로 쓴다(`ErrorHandlingDeserializer` 없음) | JSON이 아닌 메시지 하나가 오면 그 파티션이 멈추고 로그가 넘치지 않나요? |
| 리스너가 외부 API를 부른다, 타임아웃이 없다 | 한 묶음이 `max.poll.interval.ms`를 넘으면 같은 묶음을 계속 다시 하지 않나요? |

---

## 10. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>1절 답 맞춰 보기</summary>

1. ② 많다(중복 92 ~ 361). ② 44 ~ 45초(`session.timeout.ms`).
2. ③ all(3.0부터). `acks`만 1로 바꾸면 멱등도 꺼진다.
3. ③ 0. ISR 안에서 뒤처진 팔로워가 새 리더가 됐다.
4. ③ 23,754 ~ 35,058개. `send()`는 버퍼에 넣고 돌아온다.
5. ② 두 번 받는다. 다른 스레드에 넘기면 잃는다(385 ~ 400개).
6. ② 10번 하고 버린다. 역직렬화 실패는 끝없이(5초에 ERROR 1만 줄).
7. 키 없이는 그렇다(108 ~ 162개). 키를 주면 0.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것 | 언제 볼까 (계기) |
| --- | --- |
| Kafka 트랜잭션 · exactly-once | 토픽 → 처리 → 토픽을 Kafka 안에서 한 번으로 묶을 때. DB에 쓰면 다시 두 번 쓰기다 |
| Kafka Connect · Debezium(CDC) | 아웃박스 표를 폴링 대신 binlog로 옮길 때 |
| 스키마 레지스트리 · Avro | 보내는 쪽과 받는 쪽의 메시지 모양을 따로 바꿔야 할 때 |
| `@RetryableTopic`(재시도 토픽) | 실패한 메시지를 파티션을 막지 않고 나중에 다시 할 때 |
| 협력 리밸런스 · 정적 멤버십(`group.instance.id`) | 리밸런스 때 모든 파티션을 내놓는 것(7-2)을 줄일 때 |
| KRaft 내부 | 브로커를 직접 운영할 때 |
| 압축 · 배치 튜닝(`linger.ms` · `batch.size`) | 처리량 · 네트워크 비용을 줄일 때 |

**이 노트가 확인하지 못한 것**

- **기계 전체가 꺼질 때** — 죽인 것은 브로커 프로세스뿐이다.
- **네트워크 분할** — "답이 늦음"은 `docker pause`로 만들었다.
- **협력 리밸런스 · 파티션 늘리기** — 7-2는 기본(eager)만 쟀다.
- **Kafka 3.4보다 새 브로커** — 3-4의 unclean 선출이 저절로 일어나지 않은 것이 버전 탓인지 모른다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서
- [Apache Kafka 3.4 문서 — Design](https://kafka.apache.org/34/documentation/#design)
- [Spring for Apache Kafka — Handling Exceptions](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html)

**이전 / 다음**

- 이전: [두 번 쓰기와 중복](../dual-write/concept.md) — 이 노트의 부모. 아웃박스 · 멱등 처리의 원리
- 다음: [복제 지연](../replication/concept.md) — 데이터 정합성 줄기의 다음 노트

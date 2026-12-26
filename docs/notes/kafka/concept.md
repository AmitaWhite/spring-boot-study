# Kafka — 메시지가 사라지거나 두 번 올 때 — acks · 오프셋 커밋 · 오류 처리기 · 키와 순서 · 랙

> **실무 노트** — 부모는 [두 번 쓰기와 중복](../dual-write/concept.md)이다. 그 노트 [8-1절 "Kafka"](../dual-write/concept.md#8-1-kafka)는 "다운로드가 필요해 실험하지 않았다"며 원리만 적고 넘겼다. 이 노트는 그 빈칸을 진짜 브로커 셋에 대고 잰다. Spring Boot에서 `KafkaTemplate` · `@KafkaListener`를 처음 쓸 때, 메시지가 빠지거나 두 번 처리됐을 때, 컨슈머가 밀릴 때 본다.

컨슈머를 처리 도중 `kill -9`로 죽이고 다시 띄웠다. 메시지는 빠질까, 두 번 올까? 다시 처리하기까지 얼마나 걸릴까?
`kafkaTemplate.send()`가 예외 없이 돌아왔다. 그 메시지는 브로커에 있을까?
브로커가 죽으면 "보냈다"는 답을 받은 메시지는 남을까? `acks`는 무엇을 바꾸나?
`@KafkaListener`가 예외를 던지면 그 메시지는 어디로 가나?
같은 주문의 "생성 → 결제"가 거꾸로 처리될 수 있을까?

실험은 지휘하는 프로그램(이하 **지휘자**)이 브로커 셋을 띄우고, Spring Boot 앱을 `java` 자식 프로세스로 띄워 죽이고 다시 띄우며 센다. 브로커도 `docker kill`(죽이기) · `docker pause`(얼리기)로 건드린다. 앱의 Kafka 설정은 **Boot 자동 설정 그대로**이고, 절마다 바꾼 것만 적는다.

가져갈 것은 넷이다. 보내는 쪽이 "보냈다"를 확인하는 법(3절), 받는 쪽이 언제 커밋하고 그래서 무엇이 두 번 오는지(5절), 처리에 실패한 메시지가 어디로 가는지(6절), 순서가 지켜지는 범위(7절).

나눠 읽는 예: **1일차** 1 · 2 · 3절, **2일차** 4 · 5 · 6절, **3일차** 7 · 8 · 9절. 명령 하나가 몇 분씩 걸리는 것이 많다(3회 반복).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/kafka`](../../../src/kafka/java/com/example/demo/notes/kafka/README.md).

> **먼저 읽으면 좋은 것**
>
> - [두 번 쓰기 2-4절](../dual-write/concept.md#2-4-전달-보장-세-가지--정확히-한-번은-어디서-오나) · [5절](../dual-write/concept.md#5-받는-쪽--두-번-와도-한-번만) **(가장 중요)** — 최소 한 번 · 최대 한 번 · 정확히 한 번, 그리고 두 번 온 메시지를 유니크 키로 거르는 법. 이 노트는 그 원리를 다시 풀지 않는다
> - [복제 지연 2절](../replication/concept.md#2-복제란--한-줄이-레플리카로-건너가기까지) — 리더와 복제본, 비동기 복제. 3절의 `acks`가 같은 이야기다
> - [배포 생명주기 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill) — SIGTERM과 SIGKILL. 7절의 리밸런스가 이 차이로 갈린다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · Docker는 OrbStack(VM 메모리 3.9GB) · JDK 21(Corretto 21.0.10) · Spring Boot 3.5.15 · spring-kafka 3.3.16 · kafka-clients 3.9.2 · 브로커 이미지 `confluentinc/cp-kafka:7.4.0`(Apache Kafka 3.4, KRaft, 컨트롤러 1 + 브로커 3, 브로커 설정은 힙 크기 말고 기본값). 2026-12-26에 쟀다. 변형마다 **3번** 반복했고, 흔들리는 값은 3번의 범위로 적는다.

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

읽기 전에 아래 질문에 답을 적는다. 단어 하나, 숫자 하나여도 된다. 답은 각 절의 결과에 있고, [10절](#10-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. 1,000개를 처리하던 컨슈머를 600번째쯤에서 `kill -9`하고 같은 그룹으로 다시 띄웠다(Boot 기본값). 끝까지 처리한 횟수는? ① 정확히 1,000 ② 1,000보다 많다 ③ 1,000보다 적다. 다시 띄운 뒤 첫 처리까지는? ① 5초 안 ② 40초 넘게 (이 절)
2. Spring Boot가 만든 `KafkaTemplate`의 `acks` 기본값은? ① 0 ② 1 ③ all (3절)
3. `acks=1`로 1,000개를 보내 성공 콜백을 1,000번 받았다. 그사이 팔로워 둘이 잠깐 멈춰 있었고, 이어서 리더가 죽었다. 토픽에 남은 것은? ① 1,000 ② 일부 ③ 0 (3절)
4. 앱이 `send()`를 10만 번 부르고, 예외 없이 다 돌아오자마자 죽었다(종료 훅 없이). 토픽에 남은 것은? ① 10만 ② 절반쯤 ③ 0 (3절)
5. `enable.auto.commit=true`(5초마다 자동 커밋)에서 처리 도중 죽으면 ① 잃는다 ② 두 번 받는다. 리스너가 일을 다른 스레드에 넘기고 바로 돌아오면? (5절)
6. 리스너가 어떤 메시지에서 매번 예외를 던진다. 기본 설정에서 그 메시지는? ① 끝없이 다시 시도 ② 몇 번 하고 버린다 ③ 컨테이너가 멈춘다. JSON이 아닌 메시지라 읽기(역직렬화)부터 실패하면? (6절)
7. 키 없이 보낸 같은 주문의 "생성 · 결제"가 거꾸로 처리될 수 있나? 키를 주면? (7절)

첫 실험이 1번이다. 메시지 1,000개를 파티션 셋인 토픽에 보내고, 컨슈머 하나(리스너 스레드 하나)가 한 건에 10ms씩 처리한다. 처리가 600번쯤 찍히면 `kill -9`하고, 같은 그룹으로 다시 띄워 끝까지 처리한다. 값마다 처리가 몇 번 찍혔나 센다.

Docker가 있어야 한다. 이미지와 명령을 치는 곳은 [runbook 준비](runbook.md#준비)에 있다. 브로커가 없으면 지휘자가 띄운다(처음엔 20 ~ 40초).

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

**두 번 온 까닭.** 컨슈머는 "어디까지 처리했다"를 브로커에 적는다. 이것을 **오프셋 커밋**이라 한다(2절). Spring Kafka의 기본은 `poll()`로 받은 한 묶음(최대 `max.poll.records` = 500건)을 다 처리한 **뒤에** 그 묶음의 끝을 커밋한다. 묶음 중간에 죽으면 마지막 커밋 뒤에 처리한 것을 다시 받는다. 그래서 Kafka의 기본은 **최소 한 번**이다([두 번 쓰기 2-4절](../dual-write/concept.md#2-4-전달-보장-세-가지--정확히-한-번은-어디서-오나)).

**45초를 기다린 까닭.** 죽은 컨슈머는 그룹에 "나간다"는 말을 못 하고 사라진다. 그룹을 맡은 브로커(코디네이터)는 하트비트가 `session.timeout.ms`(기본 45초) 동안 끊겨야 죽은 것으로 본다. 새로 띄운 컨슈머가 들어와도, 그 시간이 지나 옛 컨슈머를 내보낼 때까지 파티션을 다시 나누지 못한다(7-2절).

---

## 2. Kafka는 큐가 아니라 로그다

큐(queue)는 꺼내 가면 없어진다. 한 메시지는 한 소비자에게 간다. Kafka의 토픽은 **로그**다. 보낸 순서대로 뒤에 덧붙이기만 하고, 읽어도 지우지 않는다. 읽는 쪽이 저마다 "어디까지 읽었나"를 따로 든다. 그래서 다른 그룹은 같은 메시지를 또 읽고, 같은 그룹도 위치를 되감아 다시 읽는다. 지우는 것은 보관 기간(브로커 기본 `log.retention.hours=168`, 7일)이 지났을 때뿐이다.

- **토픽(topic)**: 메시지를 담는 이름 붙은 로그. 예: `orders`.
- **파티션(partition)**: 토픽을 나눈 조각. 조각마다 따로 덧붙인다. 순서는 **파티션 안에서만** 지켜진다(7절).
- **오프셋(offset)**: 파티션 안에서 메시지의 번호. 0부터 1씩 는다.
- **컨슈머 그룹(consumer group)**: 같은 `group.id`를 쓰는 컨슈머 묶음. 그룹 안에서 파티션 하나는 컨슈머 하나에게만 간다. 그룹이 다르면 서로 모른다.
- **커밋(commit)**: 그룹이 "이 파티션은 오프셋 N 앞까지 처리했다"를 브로커에 적는 것. 다시 시작하면 거기서부터 읽는다.
- **LAG(랙)**: 파티션 끝(`LOG-END-OFFSET`)과 커밋 위치(`CURRENT-OFFSET`)의 차. 아직 처리하지 않은 메시지 수다(8절).

Kafka에 딸려 오는 명령만으로 이것들을 본다. 키:값 여섯 줄을 보내고 그룹 `g1`으로 읽은 뒤, 세 줄을 더 보낸다.

```bash
./gradlew -q kafkaLab -Pscenario=log
```

> **예측.** 세 줄을 더 보낸 뒤 `g1`의 LAG 합은? 새 그룹 `g2`가 `--from-beginning`으로 읽으면 몇 개? `g1`을 처음으로 되감으면? 새 그룹 `g3`가 `--from-beginning` 없이 읽으면?

<details>
<summary>답 펼치기</summary>

@@LOG@@

</details>

**Spring Boot의 기본도 `latest`다.** 마지막 장면은 콘솔 도구의 기본이 아니라 Kafka 컨슈머의 `auto.offset.reset` 기본값 `latest` 때문이다. 커밋이 없는 그룹은 **끝에서부터** 읽는다. Boot도 이 값을 바꾸지 않는다(3-1절 표). 새 서비스를 배포하기 전에 쌓인 메시지는 그 그룹에게 없는 것과 같다. 처음부터 읽어야 하면 `spring.kafka.consumer.auto-offset-reset=earliest`를 적는다. 이 노트의 1 · 5절 실험도 그래서 `earliest`로 돌렸다.

---

## 3. 보내는 쪽에서 잃기 — acks · 리더 죽이기 · send()의 반환값

파티션마다 복제본이 여럿(여기서는 셋) 있다. 하나가 **리더**로 쓰기를 받고, 나머지 **팔로워**가 리더를 따라 복사한다. 리더를 잘 따라오는 복제본 목록을 **ISR**(in-sync replicas)이라 한다. 프로듀서의 `acks`는 "언제 성공이라고 답할까"다.

| `acks`        | 브로커가 답하는 때                    |
| ------------- | ------------------------------------- |
| `0`           | 답하지 않는다. 보내면 성공으로 친다   |
| `1`           | 리더가 자기 로그에 쓰면               |
| `all` (`-1`) | ISR에 든 복제본이 모두 받으면         |

### 3-1. Boot가 만든 프로듀서 · 컨슈머의 실제 값

기본값은 클라이언트 버전마다 다르다. kafka-clients 2.x의 `acks` 기본은 `1`이었고, 3.0부터 `all` · 멱등 프로듀서 켜짐이 됐다(KIP-679). 그래서 글이 아니라 앱 로그로 본다. Boot가 만든 `KafkaTemplate` · 리스너 컨테이너가 시작할 때 찍는 `ProducerConfig values` · `ConsumerConfig values`에서 줄을 뽑는다.

```bash
./gradlew -q kafkaLab -Pscenario=send -Pargs='--kafka.only=1'
```

@@DEFAULTS@@

`acks = -1`이 `all`이다. 이 버전의 기본은 이미 "다 받으면 성공 · 재전송 중복 거르기"다. 컨슈머는 Spring Kafka가 `enable.auto.commit=false`로 바꾸고, 컨테이너가 묶음마다 커밋한다(`ackMode=BATCH`). `auto.offset.reset = latest`는 2절의 그것이다.

### 3-2. 리더를 죽이면 — acks별로

토픽 하나(파티션 1 · 복제 3)에 0.2ms마다 하나씩 2만 개를 보내다가, 5,000번째 직전에 그 파티션의 리더 브로커를 `docker kill`한다. 콜백이 "성공"이라고 한 값 가운데 토픽에 없는 것을 센다. 다 끝나면 죽인 브로커를 다시 띄우고 토픽을 처음부터 읽는다.

> **예측.** `acks=0` · `1` · `all`에서 "성공인데 없음"은 각각 몇 개쯤일까? 0 · 수십 · 수천 가운데 고른다.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=1'   # 2 · 3도
```

<details>
<summary>답 펼치기</summary>

@@ACKS123@@

</details>

### 3-3. 팔로워가 뒤처져 있었다면

3-2의 `acks=1`은 운이 좋았다. 팔로워가 늘 몇 ms 안에 따라붙으니, 리더가 죽는 순간에 팔로워에 없는 메시지가 거의 없었다. 팔로워가 뒤처진 순간을 일부러 만든다. 팔로워 둘을 `docker pause`로 얼린 채 1,000개를 보내고, 리더를 죽이고, 팔로워를 푼다. 얼린 시간은 2초 남짓이라 팔로워는 아직 ISR에 있다.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=4'   # 5 는 acks=all
```

<details>
<summary>답 펼치기</summary>

@@ACKS45@@

</details>

**리더가 바뀌는 데 5 ~ 9초.** 3-2 · 3-3 모두 리더를 죽이고 새 리더가 보이기까지 몇 초가 걸렸다. KRaft 컨트롤러는 브로커의 하트비트가 `broker.session.timeout.ms`(기본 9초) 동안 끊기면 그 브로커를 내보내고 리더를 다시 뽑는다(소스 · 문서, 런북 단서). 그동안 그 파티션에는 쓸 수 없고, 프로듀서는 기다렸다가 다시 보낸다(`retries` · `delivery.timeout.ms`).

### 3-4. ISR이 줄어든 뒤 — min.insync.replicas · unclean

`acks=all`의 "모두"는 **지금 ISR에 든 것** 모두다. 팔로워가 오래 멈추면 ISR에서 빠지고, 남은 리더 하나만 받아도 `all`이 된다. 팔로워 둘을 얼린 채 ISR이 리더 하나로 줄 때까지 기다린 뒤 100개를 보내고, 리더를 죽인다.

- `min.insync.replicas`: `acks=all`이 성공하려면 ISR에 최소 몇 개가 있어야 하나. 브로커 기본은 `1`이다.
- `unclean.leader.election.enable`: ISR 밖의 뒤처진 복제본도 리더가 될 수 있나. 기본 `false`.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=6'   # 7 · 8 도
```

<details>
<summary>답 펼치기</summary>

@@ACKS678@@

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

@@SEND2345@@

</details>

**고치는 법.** 잃으면 안 되는 메시지는 결과를 본다. 기다릴 수 있으면 `send(...).get(5, TimeUnit.SECONDS)`, 기다리기 싫으면 `whenComplete`에서 실패를 다시 시도하거나 기록한다. 앱이 내려갈 때는 정상 종료(SIGTERM)가 프로듀서를 닫으며 버퍼를 비운다([배포 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill)). `kill -9` · OOM에서는 아무것도 못 한다. 그래서 DB와 같이 쓰는 일은 콜백이 아니라 **아웃박스**로 보낸다([두 번 쓰기 4절](../dual-write/concept.md#4-트랜잭셔널-아웃박스--사라지지-않게)). 표에 적힌 것만이 "보낼 것"으로 남는다.

**브로커의 fsync.** 이 절에서 죽인 것은 브로커 **프로세스**다. Kafka 브로커는 기본으로 메시지마다 fsync하지 않는다(`log.flush.interval.messages`가 `Long.MAX_VALUE`, 런북 단서). 디스크에 내리는 일은 OS에 맡기고, 대신 복제본 여럿으로 지킨다. 프로세스만 죽으면 OS 페이지 캐시는 남아 데이터도 남는다. 기계 전체가 꺼지는 경우는 [내구성 노트 2-2절](../durability/concept.md#2-2-장애는-하나가-아니다)의 다른 장애이고, 여기서는 재지 않았다.

---

## 4. 보내는 쪽에서 두 번 — 재시도와 멱등 프로듀서

답이 늦으면 프로듀서는 다시 보낸다(`retries` 기본 2147483647, `delivery.timeout.ms` 2분 안에서). 그런데 답이 늦은 것이 "안 받았다"는 뜻은 아니다([외부 호출 8-4절](../resilience/concept.md#8-4-중복--타임아웃은-실패가-아니라-모름이다)). 브로커가 받아 놓고 답만 늦었으면 같은 메시지가 두 번 쌓인다.

장면을 만든다. 0.5ms마다 하나씩 4,000개를 보내다가 리더를 6초 얼린다. 요청 시간 초과(`request.timeout.ms`)를 2초로 줄여, 얼어 있는 사이 프로듀서가 "답이 없다"며 다시 보내게 한다. 얼었던 리더는 풀리자마자 쌓여 있던 요청을 처리한다.

> **예측.** 멱등 프로듀서를 끄면(`enable.idempotence=false`) 토픽에 몇 줄이 생길까? ① 4,000 ② 4,000보다 많다. 켜면? 그리고 멱등 프로듀서로 100개를 보낸 앱이 다시 떠서 같은 100개를 또 보내면?

```bash
./gradlew -q kafkaLab -Pscenario=retry
```

<details>
<summary>답 펼치기</summary>

@@RETRY@@

</details>

**멱등 프로듀서가 거르는 범위.** 프로듀서는 시작할 때 브로커에게 ID를 받고, 파티션마다 메시지에 순번을 붙인다. 브로커는 (ID, 파티션, 순번)이 이미 있으면 다시 쓰지 않는다(KIP-98). 그래서 **한 프로듀서 세션 안의 재전송**만 거른다. [3]처럼 앱이 다시 떠서 보내면 새 ID라 못 거른다. 4절의 아웃박스 릴레이가 "보냈는데 표시 전에 죽은" 중복이 이것이다([두 번 쓰기 8-1절](../dual-write/concept.md#8-1-kafka)). 그 중복은 받는 쪽이 거른다(5-3절).

---

## 5. 받는 쪽 — 오프셋을 언제 커밋하나

커밋이 처리보다 **앞**이면 죽을 때 잃고, **뒤**면 죽을 때 두 번 받는다. 1절의 실험을 커밋 방식 다섯으로 되풀이한다. 처리 600번쯤에서 `kill -9`, 다시 띄워 끝까지.

| 변형 | 설정                                                       | 커밋하는 때                                        |
| ---- | ---------------------------------------------------------- | -------------------------------------------------- |
| [1]  | 기본(`ack-mode=batch`, `enable.auto.commit=false`)         | 묶음을 다 처리한 뒤                                |
| [2]  | `spring.kafka.listener.ack-mode=record`                    | 한 건 처리한 뒤마다                                |
| [3]  | `spring.kafka.consumer.enable-auto-commit=true`            | 클라이언트가 다음 `poll()` 안에서, 5초가 지났으면  |
| [4]  | [3] + 리스너가 일을 다른 스레드에 넘기고 바로 돌아옴       | 같다                                               |
| [5]  | `ack-mode=manual_immediate` + `acknowledge()`를 처리 **전**에 | 받자마자                                        |

> **예측.** 다섯 줄 각각 "중복" · "빠짐" 가운데 무엇이 생길까? [3]의 자동 커밋은 처리 전일까 뒤일까?

```bash
./gradlew -q kafkaLab -Pscenario=commit
```

<details>
<summary>답 펼치기</summary>

@@COMMIT@@

</details>

### 5-1. 자동 커밋은 따로 도는 타이머가 아니다

"자동 커밋은 처리 전에 커밋해서 잃는다"는 말이 흔하다. 이 실험에서 [3]은 잃지 않았다. 자동 커밋은 **다음 `poll()` 안에서**, 5초가 지났으면, 그때까지 `poll()`로 받아 간 위치를 커밋한다(소스, 런북 단서). Spring Kafka 리스너는 한 묶음을 다 처리해야 다음 `poll()`을 부른다. 그러니 커밋되는 위치는 늘 이미 처리한 것이다. 대신 마지막 커밋 뒤의 처리는 다시 온다.

잃는 것은 [4]처럼 **처리가 `poll()`과 떨어질 때**다. 리스너가 일을 다른 스레드(실행기 · `@Async`)에 넘기고 돌아오면, 컨테이너는 바로 다음 `poll()`을 부르고 그 자리에서 "받아 간 것"을 커밋한다. 넘겨받은 일이 끝나기 전에 죽으면 그것들은 커밋만 되고 처리되지 않는다. [5]의 "받자마자 커밋"은 같은 일을 한 건 단위로 한다.

### 5-2. 다시 띄워도 45초

다섯 변형 모두 다시 띄운 컨슈머가 첫 처리를 하기까지 약 45초 걸렸다. 1절에서 본 `session.timeout.ms`다. 배포 도구가 `kill -9`로 내리거나 OOM으로 죽으면, 같은 자리에 새 컨슈머가 떠도 그 파티션들은 45초 동안 멈춘다. 정상 종료(SIGTERM)는 그룹에 "나간다"를 알려 몇 초면 끝난다(7-2절).

### 5-3. 두 번 와도 한 번만 — 유니크 키 먼저

중복은 Kafka 설정으로 없애지 못한다. [1]의 기본값에 [두 번 쓰기 5-4절](../dual-write/concept.md#5-4-유니크-키를-먼저-넣고-같은-트랜잭션에서-처리)의 방법을 붙인다. 메시지 ID(여기서는 값)를 유니크 키 표에 먼저 넣고, 같은 트랜잭션에서 결과(`total = total + 1`)를 쓴다. 중복이면 INSERT가 실패하고 결과도 롤백된다. DB는 프로세스가 죽어도 남는 H2 파일 DB다.

```bash
./gradlew -q kafkaLab -Pscenario=dedup
```

<details>
<summary>답 펼치기</summary>

@@DEDUP@@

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

@@ERROR@@

</details>

**DLT.** DLT(dead letter topic, 죽은 편지 토픽)는 끝내 처리하지 못한 메시지를 버리지 않고 옮겨 두는 토픽이다. `DeadLetterPublishingRecoverer`를 오류 처리기에 붙이면, 시도를 다 쓴 메시지를 `<토픽>-dlt`로 보낸다. 이 버전(3.3.16)의 이름 끝은 `-dlt`였다(옛 글의 `.DLT`가 아니다). 원래 오프셋과 예외는 머리글(header)에 붙는다. 붙이는 코드는 [`LabConfig.dltErrorHandler`](../../../src/kafka/java/com/example/demo/notes/kafka/app/LabConfig.java)에 있다.

### 6-1. 읽기부터 실패하면 — 독 메시지

JSON으로 받는 리스너에 JSON이 아닌 메시지 하나가 섞였다. 이런 메시지를 **독 메시지**(poison pill)라 한다. 실패가 리스너가 아니라 그 앞의 역직렬화(바이트 → 객체)에서 난다.

> **예측.** `value-deserializer`만 `JsonDeserializer`로 두면 그 메시지는? 6절의 기본 오류 처리기처럼 몇 번 하고 넘어갈까?

```bash
./gradlew -q kafkaLab -Pscenario=poison
```

<details>
<summary>답 펼치기</summary>

@@POISON@@

</details>

**고치는 법.** 역직렬화기를 `ErrorHandlingDeserializer`로 감싸고 진짜 역직렬화기는 안쪽(`spring.deserializer.value.delegate.class`)에 둔다. 실패를 예외로 던지지 않고 기록에 실어 넘기니, 오류 처리기가 그 기록을 받아 "다시 해도 안 되는 실패"로 보고 곧바로 버리거나 DLT로 보낸다.

```properties
spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
spring.kafka.consumer.properties.spring.deserializer.value.delegate.class=org.springframework.kafka.support.serializer.JsonDeserializer
```

---

## 7. 순서와 리밸런스 — 키 · 컨슈머가 들고 날 때 · 느린 처리

### 7-1. 순서는 파티션 안에서만

주문 300개가 저마다 `CREATED` → `PAID` → `CANCELLED`를 보낸다. 여러 주문의 사건이 섞여 흐른다(i번째 차례에 주문 i 생성 · i-5 결제 · i-10 취소). 파티션 셋, 리스너 스레드 셋(`concurrency=3`). 값은 흔한 JSON 이벤트 크기(약 1KB)로 덧붙였다.

> **예측.** 키 없이 보내면 순서가 틀린 주문이 생길까? 키를 주문 ID로 주면? 값이 20바이트쯤으로 작으면?

```bash
./gradlew -q kafkaLab -Pscenario=order
```

<details>
<summary>답 펼치기</summary>

@@ORDER@@

</details>

**왜.** 키가 있으면 프로듀서가 키의 해시로 파티션을 고른다. 같은 키는 늘 같은 파티션이고, 파티션 하나는 그룹 안에서 스레드 하나가 차례로 읽는다. 키가 없으면 kafka-clients 3.3부터의 기본 파티셔너가 한 파티션에 `batch.size`(16KB)만큼 몰아 넣고 다음 파티션으로 옮긴다(KIP-794). 1KB 값이면 열여섯 건쯤마다 파티션이 바뀌어 한 주문의 사건이 흩어진다. 작은 값 900건은 16KB를 못 채워 한 파티션에 다 들어갔다. 그래서 순서는 지켜졌지만 스레드 하나만 일했다. "키 없이 보냈는데 순서가 맞았다"는 결과는 값 크기와 보내는 속도에 따라 바뀐다. 순서가 필요한 사건은 키로 묶는다. [두 번 쓰기 4-6절](../dual-write/concept.md#4-6-순서--skip-locked는-순서를-섞는다)의 릴레이도 같은 키를 같은 일꾼에게 준다.

### 7-2. 컨슈머가 들고 날 때 — 리밸런스

그룹에 컨슈머가 들어오거나 나가면 파티션을 다시 나눈다. 이것을 **리밸런스**(rebalance)라 한다. 파티션 여섯, 컨슈머 A · B(프로세스 둘)가 초당 50개를 나눠 처리하는 중에, 10초 뒤 일을 하나 일으킨다.

> **예측.** C가 새로 들어올 때, B가 SIGTERM으로 내려갈 때, B를 `kill -9`할 때 — 각각 파티션이 몇 초 멈출까? 중복은 어느 경우에 생길까?

```bash
./gradlew -q kafkaLab -Pscenario=rebalance
```

<details>
<summary>답 펼치기</summary>

@@REBALANCE@@

</details>

**왜 다 내놓나.** 이 버전의 기본 `partition.assignment.strategy`는 `[RangeAssignor, CooperativeStickyAssignor]`이고, 앞의 `RangeAssignor`가 쓰인다(3-1절 표). 이 방식(eager)은 리밸런스 때 모든 컨슈머가 파티션을 **다 내놓고** 다시 받는다. 다른 방식(협력 리밸런스)은 10절 표에 둔다.

### 7-3. 처리가 너무 느리면 — max.poll.interval.ms

컨슈머는 `poll()`을 `max.poll.interval.ms`(기본 5분) 안에 다시 불러야 그룹에 남는다. 넘기면 "죽은 것"으로 쫓겨나고, 그 묶음의 커밋은 실패하고, 파티션은 다른 컨슈머(또는 다시 들어온 자기)에게 간다. 실험은 기다리기 쉽게 이 값을 10초로 줄였다. 한 건에 1.5초 걸리는 일을 `max.poll.records=10`(한 번에 15초어치)과 `5`(7.5초어치)로 45초 동안 본다.

```bash
./gradlew -q kafkaLab -Pscenario=slow
```

<details>
<summary>답 펼치기</summary>

@@SLOW@@

</details>

기본값으로 옮기면: 한 묶음 500건 × 한 건 0.6초 = 5분이다. 외부 API를 부르는 리스너가 느려지는 날 이 장면이 난다. `max.poll.records`를 줄이거나, 한 건의 시간에 상한(타임아웃)을 둔다.

---

## 8. 컨슈머 랙 — 밀리고 있는지 보는 법

들어오는 속도가 처리 속도보다 빠르면 LAG이 는다. 파티션 셋인 토픽에 초당 200개를 20초 보내고, 한 프로세스에 리스너 스레드 넷(`concurrency=4`)이 한 건에 20ms씩(스레드 하나가 초당 50개) 처리한다.

> **예측.** 스레드 넷이면 초당 200개를 따라갈까? `--describe --members`에서 파티션을 받은 컨슈머는 몇일까?

```bash
./gradlew -q kafkaLab -Pscenario=lag
```

<details>
<summary>답 펼치기</summary>

@@LAG@@

</details>

**보는 곳.** 운영에서는 `kafka-consumer-groups --describe --group <그룹>`의 LAG 칸, 또는 컨슈머가 내는 메트릭 `records-lag-max`(Micrometer로는 `kafka.consumer.fetch.manager.records.lag.max`)를 본다. LAG은 메시지 **개수**다. "몇 초 밀렸나"로 보려면 개수를 처리 속도로 나누거나, 메시지의 시각과 처리 시각의 차를 잰다. 지연을 평균 하나로 보지 않는 법은 [지연 측정 노트 2절](../latency/concept.md#2-지연은-숫자-하나가-아니라-분포다)에 있다. 컨슈머를 늘려도 **파티션 수보다 많으면** 남는 컨슈머는 논다. 파티션 수는 늘릴 수는 있어도 줄일 수는 없고, 늘리면 키 → 파티션이 바뀌어 7-1의 순서가 잠깐 흐트러진다(재지 않음).

---

## 9. 다 했다면 — 점검 표 · 할 수 있다 · PR에서 물어볼 것

### 9-1. 증상에서 시작하는 점검 표

| 증상                                                       | 확인 하나                                                                                      | 절       |
| ---------------------------------------------------------- | ---------------------------------------------------------------------------------------------- | -------- |
| 새로 배포한 컨슈머가 그전에 쌓인 메시지를 안 읽는다        | `auto.offset.reset`이 `latest`(기본)인가, 그 그룹의 커밋이 있었나(`--describe`)                | 2        |
| 보냈다는 로그는 있는데 메시지가 없다                       | `send()` 반환값을 보나. 같은 시각 근처에 `LoggingProducerListener` ERROR가 있나                | 3-5      |
| 브로커 장애 뒤 메시지 몇 개가 없다                         | 그 토픽의 `acks` · `min.insync.replicas`, `unclean.leader.election.enable`                     | 3-2 ~ 3-4 |
| 앱이 죽은 뒤 마지막 몇 초 치 메시지가 없다                 | `kill -9` · OOM이었나(정상 종료면 버퍼를 비운다)                                               | 3-5      |
| 같은 메시지가 토픽에 두 줄(오프셋이 다르다)                | 프로듀서의 `enable.idempotence`, 앱이 다시 떠서 보냈나                                         | 4        |
| 컨슈머 재시작 뒤 같은 메시지를 두 번 처리                  | 정상이다(최소 한 번). 받는 쪽이 유니크 키로 거르나                                             | 5, 5-3   |
| 컨슈머가 죽은 뒤 일부 파티션이 1분 가까이 멈춤             | `session.timeout.ms`(기본 45초). 죽었나 · 내려갔나                                             | 5-2, 7-2 |
| 메시지가 처리되지 않고 사라졌다(DLT도 없음)                | 리스너 예외 뒤 `DefaultErrorHandler`의 `Backoff … exhausted` ERROR가 있나                      | 6        |
| 같은 ERROR가 초당 수만 줄, LAG이 한 파티션만 그대로        | 역직렬화 실패인가(`RecordDeserializationException`). `ErrorHandlingDeserializer`가 있나        | 6-1      |
| 같은 주문의 사건이 거꾸로 처리됐다                         | 키 없이 보냈나, 파티션이 늘었나                                                                | 7-1      |
| 같은 묶음을 계속 다시 처리하고 커밋이 안 는다              | `poll timeout has expired` WARN, 한 묶음 처리 시간 vs `max.poll.interval.ms`                   | 7-3      |
| LAG이 계속 는다, 컨슈머를 늘려도 그대로                    | `--describe --members`의 `#PARTITIONS`가 0인 컨슈머가 있나(파티션 수)                          | 8        |

### 9-2. 할 수 있다

고친 뒤에는 되돌린다(`git checkout -- src/kafka`). 직접 해 본 결과는 runbook 맨 끝.

- [ ] **노트를 닫고**, Spring Kafka 기본 설정의 컨슈머가 처리 도중 죽으면 잃는지 두 번 받는지, 그리고 다시 띄운 뒤 언제 다시 처리하는지 이유와 함께 한 문장씩 말할 수 있다.
- [ ] [`AckFirstWork.on`](../../../src/kafka/java/com/example/demo/notes/kafka/app/AckFirstWork.java)에서 `ack.acknowledge()`를 처리 **뒤**로 옮긴다. 확인: `-Pscenario=commit -Pargs='--kafka.reps=1 --kafka.only=5'`의 빠짐이 0이 된다. 중복이 몇 개 생기고 왜인지도 말한다.
- [ ] [`Sender`](../../../src/kafka/java/com/example/demo/notes/kafka/app/Sender.java)의 `halt` 경로를 고쳐 갑자기 죽어도 다 보내게 한다(한 줄). 확인: `-Pscenario=send -Pargs='--kafka.reps=1 --kafka.only=4'`가 `100,000 / 100,000`.
- [ ] [`LabConfig.dltErrorHandler`](../../../src/kafka/java/com/example/demo/notes/kafka/app/LabConfig.java)에서 `IllegalStateException`을 "다시 해도 안 되는 예외"로 등록해, 다시 시도하지 않고 곧바로 DLT로 보내게 한다. 확인: `-Pscenario=error -Pargs='--kafka.reps=1 --kafka.only=2'`의 `"4" 시도 1번`. 메서드 이름은 `DefaultErrorHandler`에서 자동 완성으로 찾는다.
- [ ] 떠 있는 랩에서 `docker exec kafka-lab-1 kafka-consumer-groups --bootstrap-server kafka-lab-1:19092 --list`로 그룹 하나를 골라 `--describe`하고, LAG 합과 그 그룹이 커밋한 파티션 수를 말한다.
- [ ] **노트를 닫고** 아래 PR 표의 왼쪽 열만 보고, 줄마다 무엇이 잘못될 수 있는지와 이 노트의 어느 시나리오로 보여 줄지 말할 수 있다.

### 9-3. PR에서 물어볼 것

| 이런 코드가 보이면                                                   | PR에서 물어볼 것                                                                 |
| -------------------------------------------------------------------- | -------------------------------------------------------------------------------- |
| `kafkaTemplate.send(...)` 뒤에 반환값을 안 본다                      | 실패하면 누가 언제 아나요? 잃어도 되는 메시지인가요?                             |
| DB 저장 직후 `send()` (같은 메서드)                                  | 둘 사이에서 죽으면요? 아웃박스로 보낼 일 아닌가요?                               |
| `acks=1` · `acks=0`, `enable.idempotence=false`                      | 리더가 죽거나 답이 늦을 때 잃거나 두 번 쌓여도 되나요?                           |
| 새 토픽 설정에 `min.insync.replicas`가 없다 · 복제 1                 | 브로커 하나가 죽으면 이 토픽의 메시지는요? (자동 생성 토픽의 기본은 복제 1)      |
| `@KafkaListener` 안에서 DB에 쓴다, 유니크 키가 없다                  | 같은 메시지가 두 번 오면 결과가 두 번 들어가지 않나요?                           |
| 리스너가 `@Async` · 실행기에 일을 넘기고 돌아온다                    | 넘긴 일이 끝나기 전에 죽으면 커밋만 되고 사라지지 않나요?                        |
| `ack-mode=manual*`에서 `acknowledge()`가 처리보다 앞이다             | 처리 중에 죽으면 그 메시지는 영영 안 오는데 괜찮나요?                            |
| `auto-offset-reset` 설정이 없다(새 그룹)                             | 배포 전에 쌓인 메시지는 버려도 되나요?                                           |
| 오류 처리기 빈이 없다                                                | 열 번 실패한 메시지는 로그 한 줄 남기고 사라지는데, 그걸 누가 보나요?            |
| `JsonDeserializer`를 바로 쓴다(`ErrorHandlingDeserializer` 없음)     | JSON이 아닌 메시지 하나가 오면 그 파티션이 멈추고 로그가 넘치지 않나요?           |
| 순서가 중요한 사건을 키 없이 보낸다                                  | 같은 주문의 사건이 다른 파티션으로 가면 순서가 뒤바뀌는데 괜찮나요?              |
| 리스너가 외부 API를 부른다, 타임아웃이 없다                          | 한 묶음이 `max.poll.interval.ms`를 넘으면 같은 묶음을 계속 다시 하지 않나요?      |
| `concurrency`를 파티션 수보다 크게                                   | 남는 스레드는 노는데, 파티션 수는 몇인가요?                                      |

---

## 10. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 머리 질문 · 1절 답 맞춰 보기)</summary>

@@SUMMARY@@

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                      | 언제 볼까 (계기)                                                                                              |
| -------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------- |
| Kafka 트랜잭션 · exactly-once(`transactional.id`, `read_committed`) | 토픽에서 읽고 → 처리하고 → 다른 토픽에 쓰는 일을 Kafka 안에서 한 번만으로 묶을 때. DB에 쓰면 다시 두 번 쓰기다([두 번 쓰기 8-1절](../dual-write/concept.md#8-1-kafka)) |
| Kafka Streams                                                  | 토픽을 이어 붙여 집계 · 조인할 때                                                                             |
| Kafka Connect · Debezium(CDC)                                  | 아웃박스 표를 폴링 대신 binlog로 옮길 때([두 번 쓰기 4-2절](../dual-write/concept.md#4-2-릴레이를-만드는-두-가지-방법)) |
| 스키마 레지스트리 · Avro · Protobuf                            | 보내는 쪽과 받는 쪽의 메시지 모양을 따로 바꿔야 할 때. 6-1의 독 메시지를 줄이는 길이기도 하다                 |
| `@RetryableTopic`(재시도 토픽)                                 | 실패한 메시지를 파티션을 막지 않고 몇 분 뒤에 다시 하고 싶을 때(6절의 "그동안 `"5"`도 멈춤"을 피하려고)       |
| 협력 리밸런스(`CooperativeStickyAssignor`만 쓰기) · 정적 멤버십(`group.instance.id`) | 리밸런스 때 모든 파티션이 멈추는 것(7-2), 재배포마다 리밸런스가 도는 것을 줄일 때         |
| KRaft 내부(컨트롤러 쿼럼 · 메타데이터 로그)                     | 브로커 · 컨트롤러를 직접 운영할 때. 3-3의 "리더가 바뀌는 데 5 ~ 9초"가 여기서 온다                            |
| 압축(`compression.type`) · 배치 튜닝(`linger.ms` · `batch.size`) | 처리량 · 네트워크 비용을 줄일 때. `linger.ms` 기본이 Kafka 4.0에서 5ms로 바뀌었다(이 노트의 3.9.2는 0)        |
| 랙 인식 배치(`broker.rack`) · 브로커 쪽 복제 설정               | 복제본을 다른 가용 영역에 나눠 둘 때                                                                           |
| 컨슈머 그룹의 새 프로토콜(KIP-848, `group.protocol=consumer`)   | Kafka 4.x로 올릴 때. 리밸런스 방식이 바뀐다                                                                   |

**이 노트가 확인하지 못한 것**

- **기계 전체가 꺼질 때.** 죽인 것은 브로커 프로세스(`docker kill`)뿐이다. OS 페이지 캐시까지 사라지는 전원 차단에서 `acks=all`이 무엇을 지키는지는 재지 않았다.
- **네트워크가 끊길 때.** 4절은 `docker pause`(프로세스 얼리기)로 "답이 늦음"을 만들었다. 패킷이 사라지는 분할(partition)은 만들지 않았다.
- **협력 리밸런스 · 정적 멤버십.** 7-2는 기본(eager)만 쟀다.
- **파티션 늘리기.** 늘린 뒤 키 → 파티션이 바뀌어 순서가 흐트러지는 장면은 재지 않았다.
- **Kafka 3.4보다 새 브로커.** 3-4에서 `unclean.leader.election.enable=true`인데도 리더가 저절로 뽑히지 않았다. 손으로 시킨 선출(`kafka-leader-election`)만 됐다. 새 버전의 KRaft에서는 다를 수 있다.
- **Spring Kafka의 `@RetryableTopic` · 트랜잭션 · 배치 리스너.** 모두 이름만 적었다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- 실험 코드: [`src/kafka/java/com/example/demo/notes/kafka/`](../../../src/kafka/java/com/example/demo/notes/kafka/README.md)
- [Apache Kafka 3.4 문서 — Design](https://kafka.apache.org/34/documentation/#design) — 복제 · ISR · 전달 보장 · 멱등 프로듀서
- [Spring for Apache Kafka 문서 — Handling Exceptions](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html) — `DefaultErrorHandler` · DLT · `ErrorHandlingDeserializer`
- [Spring Boot 문서 — Apache Kafka Support](https://docs.spring.io/spring-boot/reference/messaging/kafka.html) — `spring.kafka.*` 설정
- [KIP-679 — Producer will enable the strongest delivery guarantee by default](https://cwiki.apache.org/confluence/display/KAFKA/KIP-679%3A+Producer+will+enable+the+strongest+delivery+guarantee+by+default) — 3.0부터의 `acks=all` · 멱등 기본값
- [KIP-794 — Strictly Uniform Sticky Partitioner](https://cwiki.apache.org/confluence/display/KAFKA/KIP-794%3A+Strictly+Uniform+Sticky+Partitioner) — 키 없는 메시지의 파티션 고르기

**이전 / 다음**

- 이전: [두 번 쓰기와 중복](../dual-write/concept.md) — 이 노트의 부모. 아웃박스 · 멱등 처리의 원리
- 다음: [복제 지연](../replication/concept.md) — 데이터 정합성 줄기의 다음 노트

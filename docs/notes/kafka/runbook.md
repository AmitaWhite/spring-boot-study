# Kafka — 메시지가 사라지거나 두 번 올 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-26 낮(12:27 ~ 13:52, `log`는 16:13 · `rebalance`는 16:18 ~ 16:27에 다시 돌린 것)에 이 맥에서 얻은 출력이다. 시나리오마다 변형별로 3번 반복했다(`log`는 한 번). 요약 줄의 `1회:` · `2회:` · `3회:`가 반복 번호다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 먼저 찍어 보기 — first](#-먼저-찍어-보기--first)
- [② 로그 · 오프셋 · LAG — log](#-로그--오프셋--lag--log)
- [③ 보내는 쪽의 실제 설정 · send() 반환값 — send](#-보내는-쪽의-실제-설정--send-반환값--send)
- [④ acks × 리더 죽이기 — acks](#-acks--리더-죽이기--acks)
- [⑤ 재전송과 멱등 프로듀서 — retry](#-재전송과-멱등-프로듀서--retry)
- [⑥ 커밋 시점 다섯 가지 — commit](#-커밋-시점-다섯-가지--commit)
- [⑦ 유니크 키로 거르기 — dedup](#-유니크-키로-거르기--dedup)
- [⑧ 리스너 예외 — error](#-리스너-예외--error)
- [⑨ 독 메시지 — poison](#-독-메시지--poison)
- [⑩ 키와 순서 — order](#-키와-순서--order)
- [⑪ 리밸런스 — rebalance](#-리밸런스--rebalance)
- [⑫ 느린 처리 — slow](#-느린-처리--slow)
- [⑬ 랙 — lag](#-랙--lag)
- [단서 — 확인한 것과 소스 · 추론](#단서--확인한-것과-소스--추론)
- [할 수 있다 — 직접 해 본 결과](#할-수-있다--직접-해-본-결과)
- [정리](#정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 브로커 이미지는 이미 받아 둔 `confluentinc/cp-kafka:7.4.0`(Apache Kafka 3.4, `kafka-topics --version`은 `7.4.0-ccs`) 하나만 쓴다. compose 파일에 `pull_policy: never`를 적어 새로 받지 않는다. 없으면 `docker pull confluentinc/cp-kafka:7.4.0`(이 맥에서 845MB)부터 한다.
- 새로 받은 의존성(새로 받음): `org.springframework.kafka:spring-kafka` 3.3.16(Boot 3.5.15가 버전을 관리한다). 따라온 jar는 `kafka-clients` 3.9.2 · `spring-messaging` 6.2.19 · `spring-retry` 2.0.13 · 압축 라이브러리 `zstd-jni` 1.5.6-4 · `lz4-java` 1.10.1 · `snappy-java` 1.1.10.5다. 모두 합쳐 약 21MB이고, 소스 세트 `kafka`에만 들어간다. `spring-boot-starter-jdbc` · H2 · `jackson-databind`는 레포가 이미 쓰는 것이다. 받은 뒤의 실행은 모두 Gradle `--offline`으로 했다.
- 포트는 `127.0.0.1:18371` ~ `18373`(브로커 셋)만 쓴다. 맥의 8080은 건드리지 않는다. 실험 대상 앱은 웹 서버가 없다.
- 메모리: 컨테이너 넷(컨트롤러 192MB 힙, 브로커마다 256MB 힙 · 상한 640MB)과 앱 자식 프로세스(각 256MB 힙, 많을 때 셋)를 띄운다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q kafkaLab -Pscenario=first
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q kafkaLab ...`으로 적는다.

**`kafkaLab`이 하는 일**

1. 브로커 컨테이너(`kafka-lab-controller` · `kafka-lab-1` ~ `3`)가 없으면 [docker-compose.yml](docker-compose.yml)로 띄우고, 멈춰 있거나(`pause`) 꺼져 있으면 되살린다. 브로커 셋이 다 보일 때까지 기다린다. 처음엔 20 ~ 40초.
2. 머리에 날짜 · JDK · Boot · spring-kafka · kafka-clients · 브로커 버전을 찍는다.
3. 변형마다 이름 끝에 무작위 6글자를 붙인 새 토픽(복제 3)을 만든다. 앞 실행의 토픽 · 그룹과 섞이지 않는다.
4. 실험 대상 앱(`LabApp`)을 `java` 자식 프로세스로 띄운다. 앱의 Kafka 설정은 Boot 자동 설정 그대로이고, 변형마다 `--spring.kafka.*` 몇 개만 얹는다. 앱이 찍은 사건 줄(`EV|…`)을 모아 센다. 신호는 `Process.destroy()`(SIGTERM) · `destroyForcibly()`(SIGKILL)로 보낸다.
5. 브로커는 `docker kill`(SIGKILL) · `docker start` · `docker pause` · `docker unpause`로 건드린다. 변형이 끝나면 되살려 셋을 맞춘다.

앱 출력 전체는 `build/kafka-lab/<시나리오>/<이름>.log`에 남는다. 스택 트레이스는 여기서 본다. `poison` [1]의 로그는 5초에 수십 ~ 수백 MB가 된다(50MB를 넘으면 센 뒤 지운다).

**출력 읽는 법**

- `처리`는 앱이 `done`을 찍은 횟수, `중복`은 같은 값이 두 번 넘게 찍힌 만큼, `빠짐`은 끝까지 한 번도 안 찍힌 값의 수다.
- `커밋`은 그 그룹이 브로커에 적은 위치의 파티션 합이다(`Admin.listConsumerGroupOffsets`).
- `토픽에 남음`은 지휘자가 토픽을 처음부터 끝까지 읽어 센 값이다.
- 화면 폭(80칸)에 맞추려고 긴 줄은 ` · ` 경계에서 접었다. 내용은 그대로다. 앱 로그를 옮긴 줄은 앞 66글자씩 끊어 넉 줄까지만 옮겼다.

## 명령과 옵션

```bash
./gradlew -q kafkaLab -Pscenario=first       # 약 4분 30초
./gradlew -q kafkaLab -Pscenario=log
./gradlew -q kafkaLab -Pscenario=send
./gradlew -q kafkaLab -Pscenario=acks
./gradlew -q kafkaLab -Pscenario=retry
./gradlew -q kafkaLab -Pscenario=commit
./gradlew -q kafkaLab -Pscenario=dedup
./gradlew -q kafkaLab -Pscenario=error
./gradlew -q kafkaLab -Pscenario=poison
./gradlew -q kafkaLab -Pscenario=order
./gradlew -q kafkaLab -Pscenario=rebalance
./gradlew -q kafkaLab -Pscenario=slow
./gradlew -q kafkaLab -Pscenario=lag
./gradlew -q kafkaLab -Pscenario=down        # 컨테이너 지우기
```

옵션은 `--kafka.이름=값`을 `-Pargs='...'` 안에 띄어쓰기로 넣는다.

```bash
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.reps=1 --kafka.only=4'
```

| 옵션              | 기본값  | 쓰는 곳                                                     |
| ----------------- | ------- | ----------------------------------------------------------- |
| `--kafka.reps`    | 3       | 변형마다 반복 횟수(`log`는 반복 없음)                       |
| `--kafka.only`    | (모두)  | 변형 하나만. 번호는 출력의 `## [번호]`                      |
| `--kafka.appArgs` | (안 줌) | 모든 앱에 설정을 더 얹는다. 쉼표로 여럿(아래 ⑧의 확인 실험) |

시나리오와 파일은 [`src/kafka` README](../../../src/kafka/java/com/example/demo/notes/kafka/README.md)에 있다.

## ① 먼저 찍어 보기 — first

concept 1절. 1,000개를 받다가 처리 600번째쯤에서 컨슈머를 `kill -9`, 같은 그룹으로 다시 띄워 끝까지. `죽이기 전 커밋 위치`는 지휘자가 0.2초마다 본 커밋 위치가 바뀐 횟수와 그때의 처리 수다.

```text
# kafkaLab first · 2026-12-26 12:30:53 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

메시지 1000개(키 없음) · 파티션 3 · 복제 3 · 한 건 처리 10ms ·
    컨슈머 하나(스레드 1)
처리(done)가 600번 찍히면 kill -9, 같은 그룹으로 다시 띄워 끝까지 처리한다.
auto-offset-reset=earliest (커밋이 없는 파티션은 처음부터. 기본 latest 는 2절)

## [1] Spring Kafka 기본 (AckMode BATCH · enable.auto.commit=false)
  1회: 죽일 때 처리 607 · 커밋 246 | 다시 띄우고 첫 처리까지 45.2초
       끝까지: 처리 1,361 · 중복 361 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 2번 · 처음 79(처리 101) ·
           마지막 246(처리 248)
  2회: 죽일 때 처리 610 · 커밋 518 | 다시 띄우고 첫 처리까지 44.0초
       끝까지: 처리 1,092 · 중복 92 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 2번 · 처음 290(처리 294) ·
           마지막 518(처리 522)
  3회: 죽일 때 처리 637 · 커밋 500 | 다시 띄우고 첫 처리까지 45.0초
       끝까지: 처리 1,137 · 중복 137 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 500(처리 502)
```

## ② 로그 · 오프셋 · LAG — log

concept 2절. 반복 없이 한 번 돈다. 명령은 브로커 컨테이너 `kafka-lab-1` 안에서 `docker exec`로 돌린 것이고, `--bootstrap-server`는 줄였다. 그룹 이름 뒤의 6글자는 실행마다 다르다. `--describe`의 `CONSUMER-ID` · `HOST` · `CLIENT-ID` 칸과 공백은 줄였다.

```text
# kafkaLab log · 2026-12-26 16:13:19 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 없음

$ kafka-topics --create --topic orders-a0a4cb --partitions 3
    --replication-factor 3
Created topic orders-a0a4cb.

$ kafka-topics --describe --topic orders-a0a4cb
Topic: orders-a0a4cb  PartitionCount: 3  ReplicationFactor: 3  Configs:
Partition: 0  Leader: 2  Replicas: 2,3,1  Isr: 2,3,1
Partition: 1  Leader: 3  Replicas: 3,1,2  Isr: 3,1,2
Partition: 2  Leader: 1  Replicas: 1,2,3  Isr: 1,2,3

(키:값 여섯 줄을 보냈다 — order-1 셋 · order-2 둘 · order-3 하나)

$ kafka-console-consumer --group g1-a0a4cb --from-beginning --max-messages 6
Partition:0  Offset:0  order-2  created
Partition:0  Offset:1  order-3  created
Partition:0  Offset:2  order-2  paid
Partition:1  Offset:0  order-1  created
Partition:1  Offset:1  order-1  paid
Partition:1  Offset:2  order-1  cancelled
Processed a total of 6 messages

$ kafka-consumer-groups --describe --group g1-a0a4cb
Consumer group 'g1-a0a4cb' has no active members.
PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG  CONSUMER-ID
0         3              3              0    -
1         3              3              0    -
2         0              0              0    -

(세 줄을 더 보냈다. g1-a0a4cb 은 아직 안 읽었다)

$ kafka-consumer-groups --describe --group g1-a0a4cb
Consumer group 'g1-a0a4cb' has no active members.
PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG  CONSUMER-ID
0         3              6              3    -
1         3              3              0    -
2         0              0              0    -

$ kafka-console-consumer --group g2-a0a4cb --from-beginning --max-messages 9
Partition:1  Offset:0  order-1  created
Partition:1  Offset:1  order-1  paid
Partition:1  Offset:2  order-1  cancelled
Partition:0  Offset:0  order-2  created
Partition:0  Offset:1  order-3  created
Partition:0  Offset:2  order-2  paid
Partition:0  Offset:3  order-3  paid
Partition:0  Offset:4  order-2  cancelled
Partition:0  Offset:5  order-3  cancelled
Processed a total of 9 messages

$ kafka-consumer-groups --reset-offsets --group g1-a0a4cb --topic orders-a0a4cb
    --to-earliest --execute
PARTITION NEW-OFFSET
0         0
1         0
2         0

$ kafka-console-consumer --group g1-a0a4cb --max-messages 9 (되감은 뒤)
Partition:0  Offset:0  order-2  created
Partition:0  Offset:1  order-3  created
Partition:0  Offset:2  order-2  paid
Partition:0  Offset:3  order-3  paid
Partition:0  Offset:4  order-2  cancelled
Partition:0  Offset:5  order-3  cancelled
Partition:1  Offset:0  order-1  created
Partition:1  Offset:1  order-1  paid
Partition:1  Offset:2  order-1  cancelled
Processed a total of 9 messages

$ kafka-console-consumer --group g3-a0a4cb --timeout-ms 8000 (--from-beginning
    없음)
Processed a total of 0 messages
```

## ③ 보내는 쪽의 실제 설정 · send() 반환값 — send

concept 3-1 · 3-5절. [1]은 Boot가 만든 `KafkaTemplate`과 리스너 컨테이너가 시작할 때 찍는 `ProducerConfig values` · `ConsumerConfig values`(INFO)에서 줄을 뽑았다. 리스너 컨테이너 줄은 `ApplicationReadyEvent`에서 컨테이너 속성을 찍은 것이다. [2] ~ [5]의 앱은 `kafkaTemplate.send(topic, value)`의 반환값을 버리고 `send() 돌아옴`을 찍는다.

```text
# kafkaLab send · 2026-12-26 12:35:15 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

## [1] Boot 가 만든 프로듀서 · 컨슈머의 실제 설정 (앱 로그에서)
  프로듀서 (ProducerConfig values):
    acks = -1
    enable.idempotence = true
    retries = 2147483647
    max.in.flight.requests.per.connection = 5
    linger.ms = 0
    batch.size = 16384
    request.timeout.ms = 30000
    delivery.timeout.ms = 120000
    max.block.ms = 60000
    max.request.size = 1048576
    partitioner.class = null
  컨슈머 (ConsumerConfig values):
    enable.auto.commit = false
    auto.commit.interval.ms = 5000
    auto.offset.reset = latest
    max.poll.records = 500
    max.poll.interval.ms = 300000
    session.timeout.ms = 45000
    heartbeat.interval.ms = 3000
    partition.assignment.strategy = [RangeAssignor, CooperativeStickyAssignor]
    isolation.level = read_uncommitted
  리스너 컨테이너:
    ackMode=BATCH · syncCommits=true · errorHandler=null(컨테이너 기본)

## [2] 값 0 ~ 4 를 보내는데 2 만 2MB (max.request.size 1MB 넘음) · 반환값을 버림
    send() 돌아옴: 값 0
    send() 돌아옴: 값 1
    12:35:34.902 ERROR [main] o.s.k.support.LoggingProducerListener -
           Exception thrown when sending a message with key='null' and payloa
           d='2xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
           xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx...' to topic five-58376a:
      org.apache.kafka.common.errors.RecordTooLargeException: The messag
           e is 2097241 bytes when serialized which is larger than 1048576, w
           hich is the value of the max.request.size configuration.
  1회: 종료 코드 1 · ERROR 로그 2줄 · 토픽에 남은 값 [0, 1]
  2회: 종료 코드 1 · ERROR 로그 2줄 · 토픽에 남은 값 [0, 1]
  3회: 종료 코드 1 · ERROR 로그 2줄 · 토픽에 남은 값 [0, 1]

## [3] min.insync.replicas=4 인 토픽(복제 3)에 값 0 ~ 4 · 반환값을 버림
  (delivery.timeout.ms=15000 으로 줄였다. 기본 120000 이면 2분 뒤에 같은 일이
      난다)
    send() 돌아옴: 값 0
    send() 돌아옴: 값 1
    send() 돌아옴: 값 2
    send() 돌아옴: 값 3
    send() 돌아옴: 값 4
    보냄 5건 — 예외 없음
    12:36:01.730 ERROR [kafka-producer-network-thread | producer-1] o.
           s.k.support.LoggingProducerListener - Exception thrown when sendin
           g a message with key='null' and payload='0' to topic five-de2867:
      org.apache.kafka.common.errors.TimeoutException: Expiring 1 record
           (s) for five-de2867-0:15000 ms has passed since batch creation
    끝
  1회: 종료 코드 0 · ERROR 로그 5줄 · "보냄" 뒤 첫 ERROR 까지 15.0초 ·
      토픽에 남은 값 []
  2회: 종료 코드 0 · ERROR 로그 5줄 · "보냄" 뒤 첫 ERROR 까지 15.0초 ·
      토픽에 남은 값 []
  3회: 종료 코드 0 · ERROR 로그 5줄 · "보냄" 뒤 첫 ERROR 까지 15.0초 ·
      토픽에 남은 값 []

## [4] send() 100,000번(값 100바이트) → 곧바로 Runtime.halt(0) (종료 훅 없음 =
    kill -9)
  1회: send() 100000번 돌아옴 · 1507ms ·
      종료 코드 0 → 토픽에 남음 26,478 / 100,000
  2회: send() 100000번 돌아옴 · 1341ms ·
      종료 코드 0 → 토픽에 남음 23,754 / 100,000
  3회: send() 100000번 돌아옴 · 2125ms ·
      종료 코드 0 → 토픽에 남음 35,058 / 100,000

## [5] send() 100,000번(값 100바이트) → 정상 종료 (컨텍스트가 닫히며 프로듀서를
    닫는다)
  1회: send() 100000번 돌아옴 · 2404ms ·
      종료 코드 0 → 토픽에 남음 100,000 / 100,000
  2회: send() 100000번 돌아옴 · 2729ms ·
      종료 코드 0 → 토픽에 남음 100,000 / 100,000
  3회: send() 100000번 돌아옴 · 2625ms ·
      종료 코드 0 → 토픽에 남음 100,000 / 100,000
```

**[4]를 다시 돌린 값(검토 때, 2회).** concept 3-5절의 "2 ~ 3만 개쯤"은 위 3번과 이 2번을 합친 범위다. 같은 맥이라도 부하에 따라 흔들린다.

```text
## [4] send() 100,000번(값 100바이트) → 곧바로 Runtime.halt(0) (종료 훅 없음 =
    kill -9)
  1회: send() 100000번 돌아옴 · 3215ms ·
      종료 코드 0 → 토픽에 남음 20,099 / 100,000
  2회: send() 100000번 돌아옴 · 2215ms ·
      종료 코드 0 → 토픽에 남음 16,678 / 100,000
```

## ④ acks × 리더 죽이기 — acks

concept 3-2 ~ 3-4절. 보내는 쪽은 지휘자 안의 프로듀서다(앱이 아니다). [1] ~ [3]은 0.2ms마다 하나씩 2만 개, 5,000번째 직전에 리더를 `docker kill`. [4] · [5]는 팔로워 둘을 `docker pause`한 채 1,000개, 그다음 리더를 죽이고 팔로워를 푼다. [6] ~ [8]은 팔로워 둘을 멈추고 리더의 로그에 ISR이 리더 하나로 줄었다는 줄이 나올 때까지 기다린 뒤 100개를 `acks=all`(`delivery.timeout.ms=15000` · `request.timeout.ms=5000`)로 보내고 리더를 죽인다.

```text
# kafkaLab acks · 2026-12-26 12:37:49 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

토픽마다 파티션 1 · 복제 3. 값 "0" ~ 를 보내며 콜백으로 성공 · 실패를 센다.
다 끝나면 죽인 브로커를 다시 띄우고, 토픽을 처음부터 읽어 남은 값을 센다.

## [1] 리더만 죽이기 · acks=0 (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 4,430 · 성공인데 없음 15,570 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 새 리더가 보이기까지 5.9초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 18,850 · 성공인데 없음 1,150 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 1 · 새 리더가 보이기까지 6.1초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 16,386 · 성공인데 없음 3,614 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 1 · 새 리더가 보이기까지 6.2초)

## [2] 리더만 죽이기 · acks=1 (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 1 · 새 리더가 보이기까지 4.9초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 새 리더가 보이기까지 6.0초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 새 리더가 보이기까지 5.1초)

## [3] 리더만 죽이기 · acks=all (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 1 · 새 리더가 보이기까지 5.1초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 2 · 새 리더가 보이기까지 5.7초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 2 · 새 리더가 보이기까지 6.9초)

## [4] 팔로워 둘을 멈추고 보낸 뒤 리더 죽이기 · acks=1
  1회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 1,000 · 실패인데 있음 0 · 중복 0
       (죽이기 직전 성공 콜백 1,000 · 그때 리더 2 · ISR [2, 3, 1] ·
           새 리더까지 6.5초)
  2회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 1,000 · 실패인데 있음 0 · 중복 0
       (죽이기 직전 성공 콜백 1,000 · 그때 리더 1 · ISR [1, 2, 3] ·
           새 리더까지 8.0초)
  3회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 1,000 · 실패인데 있음 0 · 중복 0
       (죽이기 직전 성공 콜백 1,000 · 그때 리더 1 · ISR [1, 2, 3] ·
           새 리더까지 5.0초)

## [5] 팔로워 둘을 멈추고 보낸 뒤 리더 죽이기 · acks=all
  1회: 보냄 1,000 · 성공 콜백 0 · 실패 콜백 1,000 {TimeoutException=1000}
       토픽에 남음 127 · 성공인데 없음 0 · 실패인데 있음 127 · 중복 0
       (죽이기 직전 성공 콜백 0 · 그때 리더 3 · ISR [3, 1, 2] ·
           새 리더까지 3.2초)
  2회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 1,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (죽이기 직전 성공 콜백 0 · 그때 리더 3 · ISR [3, 1, 2] ·
           새 리더까지 8.3초)
  3회: 보냄 1,000 · 성공 콜백 1,000 · 실패 콜백 0
       토픽에 남음 1,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (죽이기 직전 성공 콜백 0 · 그때 리더 1 · ISR [1, 2, 3] ·
           새 리더까지 4.2초)

## [6] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 ·
    min.insync.replicas=1 (기본) · acks=all
  1회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 100 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [2] 까지 21.6초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 6.9초: 리더 없음 · ISR [2] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
  2회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 100 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [1] 까지 9.3초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 7.7초: 리더 없음 · ISR [1] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
  3회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 100 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [3] 까지 11.3초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 7.6초: 리더 없음 · ISR [3] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)

## [7] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 ·
    unclean.leader.election.enable=true · acks=all
  1회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 100 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [3] 까지 10.9초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 8.6초: 리더 없음 · ISR [3] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (손으로 unclean 선출 → 성공 · 리더 1 · ISR [1, 2] · 이때 읽힌 성공 값 0)
  2회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 100 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [1] 까지 9.8초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 7.6초: 리더 없음 · ISR [1] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (손으로 unclean 선출 → 성공 · 리더 2 · ISR [2, 3] · 이때 읽힌 성공 값 0)
  3회: 보냄 100 · 성공 콜백 100 · 실패 콜백 0
       토픽에 남음 0 · 성공인데 없음 100 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [1] 까지 10.5초 · 그때 보낸 100 중 성공 100)
       (리더를 죽인 뒤 7.1초: 리더 없음 · ISR [1] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (손으로 unclean 선출 → 성공 · 리더 2 · ISR [2, 3] · 이때 읽힌 성공 값 0)

## [8] 팔로워가 ISR 에서 빠진 뒤 보내고 리더 죽이기 · min.insync.replicas=2 ·
    acks=all
  1회: 보냄 100 · 성공 콜백 0 · 실패 콜백 100 {TimeoutException=100}
       토픽에 남음 0 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [2] 까지 10.0초 · 그때 보낸 100 중 성공 0)
       (리더를 죽인 뒤 7.8초: 리더 없음 · ISR [2] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (리더 로그의 NotEnoughReplicasException 43줄)
  2회: 보냄 100 · 성공 콜백 0 · 실패 콜백 100 {TimeoutException=100}
       토픽에 남음 0 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [1] 까지 11.2초 · 그때 보낸 100 중 성공 0)
       (리더를 죽인 뒤 8.1초: 리더 없음 · ISR [1] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (리더 로그의 NotEnoughReplicasException 89줄)
  3회: 보냄 100 · 성공 콜백 0 · 실패 콜백 100 {TimeoutException=100}
       토픽에 남음 0 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (팔로워를 멈추고 ISR [3] 까지 9.4초 · 그때 보낸 100 중 성공 0)
       (리더를 죽인 뒤 8.6초: 리더 없음 · ISR [3] ·
           다시 띄우기 전에 읽힌 성공 값 읽을 수 없음)
       (리더 로그의 NotEnoughReplicasException 65줄)
```

**[1] ~ [3]의 `새 리더가 보이기까지`는 리더를 죽인 때가 아니라 보내기 반복(약 4초)이 끝난 뒤부터 잰 값이다.** 이 실행(12-26) 때의 `AcksLab.killLeader()`는 리더를 죽인 시각을 적어 두고도 쓰지 않았고, 새 리더를 기다리는 일은 반복이 끝난 뒤에 시작했다. 코드를 고쳐 죽인 순간부터 잰 값과 반복이 끝난 뒤부터 잰 값을 둘 다 찍게 하고 [1] ~ [3]만 다시 돌렸다(12-30, 아래 블록). 죽인 순간부터는 6.9 ~ 8.8초, 반복이 끝난 뒤로는 4.4 ~ 6.2초로, 그 차이(2.1 ~ 2.8초)만큼 12-26 값이 짧았다. `성공인데 없음` 같은 다른 칸은 실행마다 흔들리는 값이라 두 실행을 따로 둔다.

```bash
# kafka/sc/AcksLab.java · killLeader() — 변형 하나씩
./gradlew -q kafkaLab -Pscenario=acks -Pargs='--kafka.only=1'   # 2 · 3도
```

세 번 따로 돌린 출력이다. 둘째 · 셋째 실행은 머리의 버전 줄과 안내 두 줄이 첫째와 같아 날짜 줄만 남겼다.

```text
# kafkaLab acks · 2026-12-30 02:06:50 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

토픽마다 파티션 1 · 복제 3. 값 "0" ~ 를 보내며 콜백으로 성공 · 실패를 센다.
다 끝나면 죽인 브로커를 다시 띄우고, 토픽을 처음부터 읽어 남은 값을 센다.

## [1] 리더만 죽이기 · acks=0 (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 18,325 · 성공인데 없음 1,675 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 죽이고 새 리더가 보이기까지 7.5초 ·
           보내기가 끝난 뒤로는 5.0초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 17,170 · 성공인데 없음 2,830 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 죽이고 새 리더가 보이기까지 6.9초 ·
           보내기가 끝난 뒤로는 4.8초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 16,333 · 성공인데 없음 3,667 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 1 · 죽이고 새 리더가 보이기까지 8.7초 ·
           보내기가 끝난 뒤로는 6.2초)

# kafkaLab acks · 2026-12-30 02:07:54 +09:00

## [2] 리더만 죽이기 · acks=1 (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 3 · 죽이고 새 리더가 보이기까지 7.4초 ·
           보내기가 끝난 뒤로는 4.6초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 2 · 죽이고 새 리더가 보이기까지 7.4초 ·
           보내기가 끝난 뒤로는 5.1초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 꺼짐 · 죽인 리더 1 · 죽이고 새 리더가 보이기까지 8.6초 ·
           보내기가 끝난 뒤로는 6.1초)

# kafkaLab acks · 2026-12-30 02:08:56 +09:00

## [3] 리더만 죽이기 · acks=all (그 밖은 기본값)
  1회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 1 · 죽이고 새 리더가 보이기까지 7.1초 ·
           보내기가 끝난 뒤로는 4.4초)
  2회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 3 · 죽이고 새 리더가 보이기까지 8.8초 ·
           보내기가 끝난 뒤로는 6.2초)
  3회: 보냄 20,000 · 성공 콜백 20,000 · 실패 콜백 0
       토픽에 남음 20,000 · 성공인데 없음 0 · 실패인데 있음 0 · 중복 0
       (멱등 프로듀서 켜짐 · 죽인 리더 2 · 죽이고 새 리더가 보이기까지 7.4초 ·
           보내기가 끝난 뒤로는 4.8초)
```

**출력에서 읽을 것(concept에서 옮김).**

- **리더를 죽이고 새 리더가 보이기까지 3.2 ~ 8.8초**([1] ~ [3]은 12-30 다시 잰 아홉 번 6.9 ~ 8.8초, [4] · [5]는 12-26 여섯 번 3.2 ~ 8.3초). [4] · [5]는 리더를 죽이고 팔로워 둘을 푼 직후부터 잰다(푸는 데 걸린 시간만큼 짧다, 재지 않음). KRaft 컨트롤러는 하트비트가 `broker.session.timeout.ms`(기본 9초) 끊긴 브로커를 내보내고 리더를 다시 뽑는다. 그보다 빠른 것은 연결이 끊긴 것을 먼저 알아챈 것으로 본다(추론).
- **ISR이 리더 하나로 줄기까지 9.3 ~ 21.6초**([6] ~ [8] 아홉 번). `replica.lag.time.max.ms`(30초)보다 빨랐다. 하트비트가 끊긴 브로커를 컨트롤러가 먼저 내보낸 것으로 본다(위의 9초, 추론).
- **[7] unclean 선출을 켜면 100개를 잃는다.** 뒤처진 복제본이 리더가 된다 — 멈추는 대신 잃기를 고르는 설정이다. 이 버전에서는 저절로 뽑히지 않아 `kafka-leader-election --election-type unclean`으로 시켰다.
- **[8]의 15초**는 이 실험이 `delivery.timeout.ms`를 15초로 줄인 값이다(기본 2분).
- 브로커는 기본으로 메시지마다 fsync하지 않고(`log.flush.interval.messages`가 `Long.MAX_VALUE`) 복제본으로 지킨다. 이 실험은 프로세스만 죽였다. 기계가 꺼지는 경우([내구성 2-2절](../durability/concept.md#2-2-장애는-하나가-아니다))는 재지 않았다.

## ⑤ 재전송과 멱등 프로듀서 — retry

concept 4절. 0.5ms마다 하나씩 4,000개, 1,000번째 직전에 리더를 6초 `docker pause`. `순서가 뒤집힌 곳`은 토픽을 읽은 순서에서 값이 앞 값보다 작아진 곳의 수다. [3]은 멱등 프로듀서 둘(앱이 다시 떴다고 보고)이 같은 100개를 차례로 보낸다.

```text
# kafkaLab retry · 2026-12-26 13:01:51 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 1 ·
    복제 3. 0.5ms 에 하나씩 4,000개(약 2초). 1,000번째 직전에 리더를 6초 멈춘다.
request.timeout.ms=2000 (기본 30000) · delivery.timeout.ms=60000 (기본 120000)

## [1] enable.idempotence=false · acks=all
  1회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,154줄 · 서로 다른 값 4,000 · 중복 154 · 순서가 뒤바뀐 곳 70
  2회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,258줄 · 서로 다른 값 4,000 · 중복 258 · 순서가 뒤바뀐 곳 209
  3회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,412줄 · 서로 다른 값 4,000 · 중복 412 · 순서가 뒤바뀐 곳 2

## [2] 기본값 (enable.idempotence=true · acks=all)
  1회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,000줄 · 서로 다른 값 4,000 · 중복 0 · 순서가 뒤바뀐 곳 0
  2회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,000줄 · 서로 다른 값 4,000 · 중복 0 · 순서가 뒤바뀐 곳 0
  3회: 성공 콜백 4,000 · 실패 콜백 0 · 성공인데 없음 0
       토픽 4,000줄 · 서로 다른 값 4,000 · 중복 0 · 순서가 뒤바뀐 곳 0

## [3] 멱등 프로듀서 A 가 100개 → 닫음 → 새 프로듀서 B 가 같은 100개
  1회: 토픽 200줄 · 서로 다른 값 100 · 중복 100
  2회: 토픽 200줄 · 서로 다른 값 100 · 중복 100
  3회: 토픽 200줄 · 서로 다른 값 100 · 중복 100
```

## ⑥ 커밋 시점 다섯 가지 — commit

concept 5절. ①과 같은 장치에 커밋 방식만 바꿨다. [4]의 `다시 띄우고 첫 처리까지 -0.0초`는 다시 띄운 앱이 처리할 것이 없어(모두 커밋됨) 첫 처리 시각이 없을 때 찍히는 값이다. [4]의 앱은 리스너가 받은 메시지를 스레드 하나짜리 실행기에 넘기고 바로 돌아온다(`handed`). [5]는 `ack-mode=manual_immediate`에서 `acknowledge()`를 처리 전에 부른다.

```text
# kafkaLab commit · 2026-12-26 13:02:49 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

메시지 1000개(키 없음) · 파티션 3 · 복제 3 · 한 건 처리 10ms ·
    컨슈머 하나(스레드 1)
처리(done)가 600번 찍히면 kill -9, 같은 그룹으로 다시 띄워 끝까지 처리한다.
auto-offset-reset=earliest (커밋이 없는 파티션은 처음부터. 기본 latest 는 2절)

## [1] Spring Kafka 기본 (AckMode BATCH · enable.auto.commit=false)
  1회: 죽일 때 처리 602 · 커밋 586 | 다시 띄우고 첫 처리까지 44.4초
       끝까지: 처리 1,016 · 중복 16 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 86(처리 93)
  2회: 죽일 때 처리 609 · 커밋 299 | 다시 띄우고 첫 처리까지 43.3초
       끝까지: 처리 1,310 · 중복 310 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 2번 · 처음 186(처리 190) ·
           마지막 299(처리 313)
  3회: 죽일 때 처리 613 · 커밋 447 | 다시 띄우고 첫 처리까지 43.4초
       끝까지: 처리 1,166 · 중복 166 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 447(처리 455)

## [2] AckMode RECORD (한 건마다 커밋)
  1회: 죽일 때 처리 608 · 커밋 608 | 다시 띄우고 첫 처리까지 45.2초
       끝까지: 처리 1,000 · 중복 0 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 58번 · 처음 5(처리 6) ·
           마지막 601(처리 601)
  2회: 죽일 때 처리 602 · 커밋 602 | 다시 띄우고 첫 처리까지 44.9초
       끝까지: 처리 1,000 · 중복 0 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 107번 · 처음 5(처리 6) ·
           마지막 597(처리 598)
  3회: 죽일 때 처리 601 · 커밋 601 | 다시 띄우고 첫 처리까지 44.9초
       끝까지: 처리 1,000 · 중복 0 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 84번 · 처음 7(처리 7) ·
           마지막 598(처리 599)

## [3] enable.auto.commit=true (클라이언트가 5초마다 커밋)
  1회: 죽일 때 처리 607 · 커밋 500 | 다시 띄우고 첫 처리까지 43.7초
       끝까지: 처리 1,107 · 중복 107 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 500(처리 513)
  2회: 죽일 때 처리 609 · 커밋 500 | 다시 띄우고 첫 처리까지 43.8초
       끝까지: 처리 1,109 · 중복 109 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 500(처리 518)
  3회: 죽일 때 처리 609 · 커밋 500 | 다시 띄우고 첫 처리까지 43.8초
       끝까지: 처리 1,109 · 중복 109 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 500(처리 519)

## [4] auto commit + 일을 다른 스레드에 넘기고 바로 돌아옴
  1회: 죽일 때 처리 600 · 커밋 1,000 | 다시 띄우고 첫 처리까지 -0.0초
       끝까지: 처리 600 · 중복 0 · 빠짐 400
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 1,000(처리 402)
  2회: 죽일 때 처리 615 · 커밋 1,000 | 다시 띄우고 첫 처리까지 -0.0초
       끝까지: 처리 615 · 중복 0 · 빠짐 385
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 1,000(처리 393)
  3회: 죽일 때 처리 608 · 커밋 1,000 | 다시 띄우고 첫 처리까지 -0.0초
       끝까지: 처리 608 · 중복 0 · 빠짐 392
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 1,000(처리 391)

## [5] 받자마자 커밋(MANUAL_IMMEDIATE · acknowledge 먼저) 뒤 처리
  1회: 죽일 때 처리 607 · 커밋 608 | 다시 띄우고 첫 처리까지 45.1초
       끝까지: 처리 999 · 중복 0 · 빠짐 1
       죽이기 전 커밋 위치(0.2초마다 봄): 60번 · 처음 7(처리 7) ·
           마지막 599(처리 599)
  2회: 죽일 때 처리 603 · 커밋 604 | 다시 띄우고 첫 처리까지 45.2초
       끝까지: 처리 999 · 중복 0 · 빠짐 1
       죽이기 전 커밋 위치(0.2초마다 봄): 51번 · 처음 9(처리 9) ·
           마지막 593(처리 592)
  3회: 죽일 때 처리 607 · 커밋 608 | 다시 띄우고 첫 처리까지 45.1초
       끝까지: 처리 999 · 중복 0 · 빠짐 1
       죽이기 전 커밋 위치(0.2초마다 봄): 54번 · 처음 9(처리 9) ·
           마지막 597(처리 597)
```

## ⑦ 유니크 키로 거르기 — dedup

concept 5-3절. ① [1]의 기본값에 리스너가 `INSERT INTO processed(id)` → `UPDATE total SET n = n + 1`을 한 트랜잭션에서 한다. 중복 키면 `DuplicateKeyException`을 잡아 `dup`을 찍고 넘어간다. DB는 `build/kafka-lab/dedup/` 아래 H2 파일 DB다(프로세스가 죽어도 남는다). `처리 · 중복`은 `done` 사건을 센 것이라, 죽기 직전 H2가 잃은 커밋(concept 5-3절)의 다시 처리도 중복으로 잡힌다. 결과는 `total`로 본다.

```text
# kafkaLab dedup · 2026-12-26 13:20:52 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

메시지 1000개(키 없음) · 파티션 3 · 복제 3 · 한 건 처리 10ms ·
    컨슈머 하나(스레드 1)
처리(done)가 600번 찍히면 kill -9, 같은 그룹으로 다시 띄워 끝까지 처리한다.
auto-offset-reset=earliest (커밋이 없는 파티션은 처음부터. 기본 latest 는 2절)

## [1] Spring Kafka 기본 + 유니크 키 먼저 INSERT(H2 파일 DB)
  1회: 죽일 때 처리 615 · 커밋 496 | 다시 띄우고 첫 처리까지 44.2초
       끝까지: 처리 1,041 · 중복 41 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 3번 · 처음 18(처리 35) ·
           마지막 496(처리 499) · 걸러 냄 78 · total 1,000
  2회: 죽일 때 처리 611 · 커밋 394 | 다시 띄우고 첫 처리까지 43.2초
       끝까지: 처리 1,006 · 중복 6 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 2번 · 처음 226(처리 238) ·
           마지막 394(처리 402) · 걸러 냄 211 · total 1,000
  3회: 죽일 때 처리 605 · 커밋 381 | 다시 띄우고 첫 처리까지 42.2초
       끝까지: 처리 1,031 · 중복 31 · 빠짐 0
       죽이기 전 커밋 위치(0.2초마다 봄): 1번 · 381(처리 397) · 걸러 냄 193 ·
           total 1,000
```

## ⑧ 리스너 예외 — error

concept 6절. 파티션 1, 값 `"0"` ~ `"9"`, 값 `"4"`에서만 `IllegalStateException`. `시도 사이`는 `"4"`의 `fail` 사건 사이 간격이다. [2]는 `DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(1000, 2))`.

```text
# kafkaLab error · 2026-12-26 13:24:49 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 1 · 값 "0" ~ "9" · 한 건 처리 0ms · 값 "4" 는 매번 IllegalStateException

## [1] 기본 (오류 처리기 빈 없음)
  1회: "4" 시도 10번 · 간격 ms [299, 519, 513, 534, 522, 514, 514, 518, 512] ·
      "5" 처리는 첫 실패 4965ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       13:25:24.388 ERROR [lab-0-C-1] o.s.kafka.listener.DefaultErrorHand
           ler - Backoff FixedBackOff{interval=0, currentAttempts=10, maxAtte
           mpts=9} exhausted for err-e858b5-0@4
  2회: "4" 시도 10번 · 간격 ms [497, 507, 509, 511, 528, 486, 507, 521, 511] ·
      "5" 처리는 첫 실패 5083ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
  3회: "4" 시도 10번 · 간격 ms [498, 506, 508, 506, 510, 508, 506, 506, 508] ·
      "5" 처리는 첫 실패 5063ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10

## [2] DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(1000ms,
    2))
  1회: "4" 시도 3번 · 간격 ms [1099, 1082] · "5" 처리는 첫 실패 2880ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       13:26:14.053 WARN  [lab-0-C-1] o.s.k.l.DeadLetterPublishingRecover
           er - Destination resolver returned non-existent partition err-9eda
           65-dlt-0, KafkaProducer will determine partition to use for this t
           opic
       err-9eda65-dlt 에 1건: 값 4 · 파티션 0
         kafka_dlt-exception-fqcn =
             org.springframework.kafka.listener.ListenerExecutionFailedExceptio
           n
         kafka_dlt-exception-message = Listener method 'public void
             com.example.demo.notes.kafka.app.Work
           .on(org.apache.kafka.clients.consumer.ConsumerRecord<java.lang.Str
           ing, java.lang.Object>)' threw exception; 처리 실패: 4
         kafka_dlt-original-offset = 4
       err-9eda65-dlt 의 모양: PartitionCount: 1  ReplicationFactor: 1  Configs:

  2회: "4" 시도 3번 · 간격 ms [1103, 1066] · "5" 처리는 첫 실패 2899ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       err-0d7cfb-dlt 에 1건: 값 4 · 파티션 0
  3회: "4" 시도 3번 · 간격 ms [1104, 1065] · "5" 처리는 첫 실패 3151ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       err-5c1ce9-dlt 에 1건: 값 4 · 파티션 0
```

**0.5초 간격 확인.** 기본 오류 처리기의 `FixedBackOff(0, 9)`는 간격 0인데 시도 사이가 약 0.5초였다. 실패한 기록부터 다시 읽으려고 `seek`한 뒤 다음 `poll()`이 브로커에서 새 기록을 기다리는 시간(`fetch.max.wait.ms`, 기본 500)으로 보고, 그 값을 100ms로 줄여 다시 돌렸다.

```bash
./gradlew -q kafkaLab -Pscenario=error -Pargs='--kafka.only=1
  --kafka.appArgs=--spring.kafka.consumer.fetch-max-wait=100ms'
```

작은따옴표 안에서 줄을 바꿔도 된다(옵션은 빈칸 · 줄바꿈으로 나뉜다).

```text
# kafkaLab error · 2026-12-26 16:14:04 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 1 · 값 "0" ~ "9" · 한 건 처리 0ms · 값 "4" 는 매번 IllegalStateException

## [1] 기본 (오류 처리기 빈 없음)
  1회: "4" 시도 10번 · 간격 ms [94, 105, 104, 105, 104, 104, 105, 104, 106] ·
      "5" 처리는 첫 실패 1036ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
       16:14:13.419 ERROR [lab-0-C-1] o.s.kafka.listener.DefaultErrorHand
           ler - Backoff FixedBackOff{interval=0, currentAttempts=10, maxAtte
           mpts=9} exhausted for err-02e6f3-0@4
  2회: "4" 시도 10번 · 간격 ms [98, 108, 106, 110, 107, 110, 110, 106, 108] ·
      "5" 처리는 첫 실패 1088ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
  3회: "4" 시도 10번 · 간격 ms [102, 111, 108, 107, 108, 110, 108, 108, 108] ·
      "5" 처리는 첫 실패 1079ms 뒤
       done 9 ("4" 빼고 다) · 커밋 위치 10
```

## ⑨ 독 메시지 — poison

concept 6-1절. JSON 값 여섯 개 사이에 `"not-json"` 하나. 리스너는 `OrderEvent`로 받는다(세 변형 모두 `spring.json.value.default.type=…OrderEvent`). 보낸 뒤 5초 동안 본다. `ERROR 줄`은 앱 로그에서 `ERROR`가 든 줄의 수, `그중 "cannot process …" 줄`은 `DefaultErrorHandler`가 남기는 처방 문구가 든 줄의 수다(오류 처리기까지 오기는 한다는 증거).

```text
# kafkaLab poison · 2026-12-26 17:00:13 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 1 ·
    JSON 값 {"id":N,"type":"CREATED"} 여섯 개 사이에 JSON 이 아닌 "not-json"
    하나(세 번째 뒤)
리스너는 OrderEvent 로 받는다. 보낸 뒤 5초 동안 본다.

## [1] value-deserializer=JsonDeserializer (오류 처리 없음)
  1회: 5초 동안 done 3 · ERROR 줄 68,792 · 로그 1,479,006줄(164MB) ·
      커밋 위치 3 / 7
       그중 "cannot process 'SerializationException's directly" 줄 34,395
       17:00:24.589 ERROR [lab-0-C-1] o.a.k.c.c.internals.CompletedFetch
           - Value Deserializers with error: Deserializers{keyDeserializer=or
           g.apache.kafka.common.serialization.StringDeserializer@29ceaa4b, v
           alueDeserializer=org.springframework.kafka.support.serializer.Json…(2
               86자)
       Caused by: org.apache.kafka.common.errors.RecordDeserializationExc
           eption: Error deserializing VALUE for partition poison-f80d04-0 at
            offset 3. If needed, please seek past the record to continue cons
           umption.
       Caused by: org.apache.kafka.common.errors.SerializationException:
           Can't deserialize data  from topic [poison-f80d04]
       Caused by: com.fasterxml.jackson.core.JsonParseException: Unrecogn
           ized token 'not': was expecting (JSON String, Number, Array, Objec
           t or token 'null', 'true' or 'false')
  2회: 5초 동안 done 3 · ERROR 줄 74,372 · 로그 1,598,976줄(178MB) ·
      커밋 위치 3 / 7
       그중 "cannot process 'SerializationException's directly" 줄 37,185
  3회: 5초 동안 done 3 · ERROR 줄 78,766 · 로그 1,693,447줄(188MB) ·
      커밋 위치 3 / 7
       그중 "cannot process 'SerializationException's directly" 줄 39,382

## [2] ErrorHandlingDeserializer 로 감싸기 (오류 처리기는 기본)
  1회: 5초 동안 done 6 · ERROR 줄 1 · 로그 74줄(0MB) · 커밋 위치 7 / 7
       17:01:08.057 ERROR [lab-0-C-1] o.s.kafka.listener.DefaultErrorHand
           ler - Backoff FixedBackOff{interval=0, currentAttempts=1, maxAttem
           pts=0} exhausted for poison-fd5c06-0@3
       Caused by: org.springframework.kafka.support.serializer.Deserializ
           ationException: failed to deserialize
       Caused by: org.apache.kafka.common.errors.SerializationException:
           Can't deserialize data  from topic [poison-fd5c06]
       Caused by: com.fasterxml.jackson.core.JsonParseException: Unrecogn
           ized token 'not': was expecting (JSON String, Number, Array, Objec
           t or token 'null', 'true' or 'false')
  2회: 5초 동안 done 6 · ERROR 줄 1 · 로그 74줄(0MB) · 커밋 위치 7 / 7
  3회: 5초 동안 done 6 · ERROR 줄 1 · 로그 74줄(0MB) · 커밋 위치 7 / 7

## [3] ErrorHandlingDeserializer + DLT
  1회: 5초 동안 done 6 · ERROR 줄 0 · 로그 26줄(0MB) · 커밋 위치 7 / 7
       17:01:42.760 WARN  [lab-0-C-1] o.s.k.l.DeadLetterPublishingRecover
           er - Destination resolver returned non-existent partition poison-a
           c541d-dlt-0, KafkaProducer will determine partition to use for thi
           s topic
       poison-ac541d-dlt 에 1건: 값 not-json · 파티션 0
         kafka_dlt-exception-fqcn =
             org.springframework.kafka.support.serializer.DeserializationExcept
           ion
         kafka_dlt-exception-message = failed to deserialize
         kafka_dlt-original-offset = 3
       poison-ac541d-dlt 의 모양: PartitionCount: 1  ReplicationFactor: 1
           Configs:
  2회: 5초 동안 done 6 · ERROR 줄 0 · 로그 26줄(0MB) · 커밋 위치 7 / 7
       poison-7161df-dlt 에 1건: 값 not-json · 파티션 0
  3회: 5초 동안 done 6 · ERROR 줄 0 · 로그 26줄(0MB) · 커밋 위치 7 / 7
       poison-b01457-dlt 에 1건: 값 not-json · 파티션 0
```

**[1]의 숫자는 크게 흔들린다.** 같은 맥에서 5초 동안 ERROR 줄이 처음 쓸 때 10,958 ~ 12,012(로그 26 ~ 28MB, 3번), 검토 때 105,844(253MB) · 74,966(179MB), 위 3번 68,792 ~ 78,766(164 ~ 188MB)이었다. 그래서 concept은 "수만 ~ 10만 줄, 수십 ~ 수백 MB"로 적는다. 어느 쪽이든 디스크가 금방 찬다.

## ⑩ 키와 순서 — order

concept 7-1절. i번째 차례에 주문 i의 `CREATED`, 주문 i-5의 `PAID`, 주문 i-10의 `CANCELLED`를 보낸다. `순서가 틀린 주문`은 처리된 순서가 `CREATED` → `PAID` → `CANCELLED`가 아닌 주문의 수다.

```text
# kafkaLab order · 2026-12-26 17:02:24 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

주문 300개 × 사건 3 · 파티션 3 · concurrency=3 · 한 건 2ms ·
    auto-offset-reset=earliest

## [1] 키 없이 send(topic, 값) · 값 약 1KB
  1회: 파티션별 264 / 362 / 274건 · 사건이 둘 이상 파티션에 흩어진 주문 217
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 130 (그중 PAID 가 CREATED
           보다 먼저 69) · 리스너 스레드 3
  2회: 파티션별 320 / 330 / 250건 · 사건이 둘 이상 파티션에 흩어진 주문 196
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 127 (그중 PAID 가 CREATED
           보다 먼저 70) · 리스너 스레드 3
  3회: 파티션별 254 / 340 / 306건 · 사건이 둘 이상 파티션에 흩어진 주문 199
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 130 (그중 PAID 가 CREATED
           보다 먼저 69) · 리스너 스레드 3

## [2] 키 = 주문 ID  send(topic, 주문 ID, 값) · 값 약 1KB
  1회: 파티션별 306 / 318 / 276건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 3
  2회: 파티션별 306 / 318 / 276건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 3
  3회: 파티션별 306 / 318 / 276건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 3

## [3] 키 없이 · 값 10바이트 안팎(덧붙임 없음)
  1회: 파티션별 900 / 0 / 0건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 1
  2회: 파티션별 0 / 900 / 0건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 1
  3회: 파티션별 0 / 900 / 0건 · 사건이 둘 이상 파티션에 흩어진 주문 0
       처리 순서가 CREATED→PAID→CANCELLED 가 아닌 주문 0 (그중 PAID 가 CREATED
           보다 먼저 0) · 리스너 스레드 1
```

## ⑪ 리밸런스 — rebalance

concept 7-2절. 파티션 6, 초당 50개(키 60가지), 컨슈머 A · B(프로세스 둘, 각 리스너 스레드 하나), 한 건 10ms. 보내기 시작 10초 뒤에 일을 일으킨다. `그룹 전체가 멈춘 가장 긴 틈`은 그룹 어디에서도 `done`이 안 찍힌 가장 긴 시간이다. `1초 넘게 멈춘 파티션`은 일을 일으킨 1초 전부터 관찰 끝까지, 처리 사이 틈이 1초를 넘은 파티션이다. 사건 줄의 시각은 일을 일으킨 순간부터의 초다. [1]은 C가 파티션을 받을 때까지(최대 90초) 기다린 뒤 10초 더 본다. 처음 돌린 출력에서는 맥의 부하로 C가 뜨는 데 20초를 넘겨 관찰 창 안에 들어오지 못했고, 그래서 이렇게 고쳐 다시 돌렸다.

```text
# kafkaLab rebalance · 2026-12-26 16:18:27 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 6 · 초당 50개(키 60가지) · 컨슈머 A · B (프로세스 둘, 각 스레드 1) ·
    한 건 10ms
보내기 시작 10초 뒤에 일을 하나 일으키고, 처리가 멈춘 가장 긴 틈과 중복을 잰다.

## [1] C 가 새로 들어온다 (컨슈머를 하나 더 띄움)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.3초 · 1초 넘게 멈춘 파티션 없음
       보냄 1,370 · 처리 1,370 · 중복 0 · 빠짐 0 (C 가 파티션을 받은 때 +7.3초)
          +7.0초  B revoke [3, 4, 5]
          +7.2초  A revoke [0, 1, 2]
          +7.2초  B assign [4, 5]
          +7.2초  A assign [0, 1]
          +7.3초  C assign [2, 3]
  2회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 없음
       보냄 1,250 · 처리 1,250 · 중복 0 · 빠짐 0 (C 가 파티션을 받은 때 +4.8초)
  3회: 그룹 전체가 멈춘 가장 긴 틈 0.2초 · 1초 넘게 멈춘 파티션 없음
       보냄 1,254 · 처리 1,254 · 중복 0 · 빠짐 0 (C 가 파티션을 받은 때 +4.9초)

## [2] B 가 SIGTERM 으로 내려간다 (배포 · 정상 종료)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.2초 · 1초 넘게 멈춘 파티션 p3 2.6 ·
      p4 2.1 · p5 1.8초
       보냄 1,501 · 처리 1,501 · 중복 0 · 빠짐 0
          +0.1초  B revoke [3, 4, 5]
          +1.8초  A revoke [0, 1, 2]
          +1.9초  A assign [0, 1, 2, 3, 4, 5]
  2회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 p0 2.0 ·
      p1 2.2 · p2 2.3초
       보냄 1,501 · 처리 1,501 · 중복 0 · 빠짐 0
  3회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 p0 2.7 ·
      p1 2.4 · p2 2.0초
       보냄 1,501 · 처리 1,501 · 중복 0 · 빠짐 0

## [3] B 를 kill -9 (프로세스가 죽음)
  1회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 p0 53.1 ·
      p1 60.8 · p2 47.1 · p3 12.3 · p4 9.2 · p5 8.6초
       보냄 3,501 · 처리 3,501 · 중복 0 · 빠짐 0
         +47.0초  A revoke [3, 4, 5]
         +47.0초  A assign [0, 1, 2, 3, 4, 5]
  2회: 그룹 전체가 멈춘 가장 긴 틈 0.2초 · 1초 넘게 멈춘 파티션 p0 51.7 ·
      p1 47.3 · p2 56.6 · p3 10.9 · p4 10.9 · p5 12.6초
       보냄 3,501 · 처리 3,501 · 중복 0 · 빠짐 0
  3회: 그룹 전체가 멈춘 가장 긴 틈 0.1초 · 1초 넘게 멈춘 파티션 p0 12.0 ·
      p1 6.7 · p2 9.0 · p3 58.5 · p4 52.1 · p5 47.0초
       보냄 3,501 · 처리 3,501 · 중복 0 · 빠짐 0
```

## ⑫ 느린 처리 — slow

concept 7-3절. `max.poll.interval.ms=10000`, 한 건 1,500ms, 30개. `poll timeout has expired`는 앱 로그의 WARN 줄 수다.

```text
# kafkaLab slow · 2026-12-26 13:43:21 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 1 · 메시지 30개 · 한 건 1,500ms ·
    max.poll.interval.ms=10000 (기본 300000) · 45초 동안 본다

## [1] max.poll.records=10 (한 번에 15초어치)
  1회: 처리 호출 30 · 서로 다른 값 10 · 중복 20 · 커밋 위치 0 / 30
       로그: "poll timeout has expired" 3줄 · CommitFailedException 2줄
       13:43:40.852 WARN  [kafka-coordinator-heartbeat-thread | g-4c72c6]
            o.a.k.c.c.internals.ConsumerCoordinator - consumer poll timeout h
           as expired. This means the time between subsequent calls to poll()
            was longer than the configured max.poll.interval.ms,
                which typica…(489자)
       13:43:59.278 WARN  [kafka-coordinator-heartbeat-thread | g-4c72c6]
            o.a.k.c.c.internals.ConsumerCoordinator - consumer poll timeout h
           as expired. This means the time between subsequent calls to poll()
            was longer than the configured max.poll.interval.ms,
                which typica…(489자)
  2회: 처리 호출 30 · 서로 다른 값 10 · 중복 20 · 커밋 위치 0 / 30
       로그: "poll timeout has expired" 3줄 · CommitFailedException 2줄
  3회: 처리 호출 30 · 서로 다른 값 10 · 중복 20 · 커밋 위치 0 / 30
       로그: "poll timeout has expired" 3줄 · CommitFailedException 2줄

## [2] max.poll.records=5 (한 번에 7.5초어치)
  1회: 처리 호출 30 · 서로 다른 값 30 · 중복 0 · 커밋 위치 25 / 30
       로그: "poll timeout has expired" 0줄 · CommitFailedException 0줄
  2회: 처리 호출 30 · 서로 다른 값 30 · 중복 0 · 커밋 위치 25 / 30
       로그: "poll timeout has expired" 0줄 · CommitFailedException 0줄
  3회: 처리 호출 30 · 서로 다른 값 30 · 중복 0 · 커밋 위치 25 / 30
       로그: "poll timeout has expired" 0줄 · CommitFailedException 0줄
```

## ⑬ 랙 — lag

concept 8절. 파티션 3, 초당 200개를 20초, 한 프로세스 `concurrency=4`, 한 건 20ms. 5초마다 `kafka-consumer-groups --describe`의 LAG 합을 찍는다.

```text
# kafkaLab lag · 2026-12-26 13:48:56 +09:00
# JDK 21.0.10+7-LTS · Spring Boot 3.5.15 · spring-kafka 3.3.16 ·
    kafka-clients 3.9.2
# 브로커 cp-kafka:7.4.0 (7.4.0-ccs) × 3 · KRaft · 반복 3회

파티션 3 · 초당 200개 20초 · 한 프로세스 concurrency=4 ·
    한 건 20ms (스레드 하나가 초당 50개)

## [1] LAG 이 느는 모양 · 파티션보다 많은 컨슈머
  1회: LAG 합 5초 815 → 10초 1,608 → 15초 2,409 → 20초 3,551 · 보냄 6,279 ·
      다 따라잡기까지 32.0초
       스레드별 처리 {lab-0-C-1=1675, lab-1-C-1=2409, lab-2-C-1=2195}
       10초 때 kafka-consumer-groups --describe:
         PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG  CONSUMER-ID
         0         555            789            234  consumer-g-44421d-1-cfb8…
         2         401            1037           636  consumer-g-44421d-3-26b3…
         1         399            1137           738  consumer-g-44421d-2-eb87…
       10초 때 kafka-consumer-groups --describe --members:
         CONSUMER-ID                  #PARTITIONS
         consumer-g-44421d-1-cfb8…    1
         consumer-g-44421d-3-26b3…    1
         consumer-g-44421d-4-3f75…    0
         consumer-g-44421d-2-eb87…    1
  2회: LAG 합 5초 842 → 10초 1,607 → 15초 2,532 → 20초 3,654 · 보냄 6,225 ·
      다 따라잡기까지 31.8초
       스레드별 처리 {lab-0-C-1=1661, lab-1-C-1=2386, lab-2-C-1=2178}
  3회: LAG 합 5초 717 → 10초 1,421 → 15초 2,440 → 20초 3,282 · 보냄 6,136 ·
      다 따라잡기까지 31.3초
       스레드별 처리 {lab-0-C-1=1637, lab-1-C-1=2352, lab-2-C-1=2147}
```

"5초 · 10초 …"는 잰 차례다. `--describe`가 1 ~ 2초씩 걸려 실제로는 20초보다 오래 보냈다(보냄 6,136 ~ 6,279). 스레드당 속도는 보내기를 멈춘 뒤 따라잡은 수 ÷ 시간(3,551 ÷ 32.0초 ≈ 초당 111개, 스레드 셋)으로 어림해 초당 약 33 ~ 37개다. 20ms 일만 보면 50개지만 `poll()` · 커밋 · 로그에도 시간이 든다(추론).

## 단서 — 확인한 것과 소스 · 추론

| 무엇 | 어떻게 알았나 |
| ---- | ------------- |
| 프로듀서 기본값(`acks=-1` · `enable.idempotence=true` · `retries=2147483647` · `linger.ms=0` 등) | 실측 ③ [1]. kafka-clients 3.9.2가 찍은 `ProducerConfig values`. 3.0부터 `acks=all` · 멱등 켜짐이 기본이 된 것은 KIP-679와 3.0 업그레이드 문서. 3.0.0 · 3.1.0에서 멱등이 실제로 안 켜진 버그는 Apache JIRA [KAFKA-13598](https://issues.apache.org/jira/browse/KAFKA-13598)(3.0.1 · 3.1.1 · 3.2.0에서 고침) |
| `acks=0` · `1`을 주면 멱등 프로듀서가 꺼진다 | 실측 ④의 `(멱등 프로듀서 꺼짐)`. `new ProducerConfig(설정).getBoolean("enable.idempotence")`로 찍었다. `enable.idempotence`를 따로 적지 않고 `acks`만 바꾸면 클라이언트가 끈다(`ProducerConfig.postProcessAndValidateIdempotenceConfigs`, **소스**) |
| 컨슈머 기본값(`enable.auto.commit=false` · `auto.offset.reset=latest` · `session.timeout.ms=45000` · `max.poll.records=500` 등) | 실측 ③ [1]의 `ConsumerConfig values`. `enable.auto.commit=false`는 Spring Kafka가 넣는다(`ConsumerConfig`의 클라이언트 기본은 `true`). 리스너 컨테이너의 `ackMode=BATCH` · `syncCommits=true`는 `ContainerProperties`를 찍은 값 |
| 브로커 기본값(`min.insync.replicas=1` · `unclean.leader.election.enable=false` · `default.replication.factor=1` · `num.partitions=1` · `auto.create.topics.enable=true` · `replica.lag.time.max.ms=30000` · `broker.session.timeout.ms=9000` · `log.flush.interval.messages=9223372036854775807` · `message.max.bytes=1048588`) | 떠 있는 브로커에서 `kafka-configs --entity-type brokers --entity-name 1 --describe --all`. 모두 `DEFAULT_CONFIG`로 나왔다 |
| 보관 기간 7일 | 같은 명령의 `log.retention.hours=168` |
| H2가 죽기 직전 커밋을 잃었다 | 실측 ⑦의 `total 1,000`과 6 ~ 41개의 두 번 처리. H2의 `WRITE_DELAY`(커밋 뒤 디스크에 쓰기까지의 지연) 때문이라는 것은 H2 문서에서 한 **추론**이다. 이 노트는 H2 설정을 바꿔 확인하지 않았다 |
| cp-kafka 7.4가 Apache Kafka 3.4 | Confluent Platform 7.4 릴리스 문서의 버전 표. `kafka-topics --version`은 `7.4.0-ccs` |
| 자동 커밋은 다음 `poll()` 안에서 한다 | 실측 ⑥ [3] · [4]와 **소스**(kafka-clients 3.9의 기본인 클래식 그룹 프로토콜). `ConsumerConfig`의 설명은 "periodically committed in the background"지만, `KafkaConsumer` javadoc은 자동 커밋으로 최소 한 번을 얻으려면 각 `poll`이 돌려준 것을 다음 호출 전에 다 처리해야 한다고 적는다. kafka-clients 3.9.2 `ConsumerCoordinator.maybeAutoCommitOffsetsAsync`를 `poll` 경로에서 부르고, 커밋하는 값은 `subscriptions.allConsumed()`(그때까지 `poll()`로 돌려준 위치) |
| 다시 띄운 뒤 약 45초 | 실측 ① · ⑥과 ③ [1]의 `session.timeout.ms = 45000`. 죽은 멤버를 그 시간 뒤에 내보낸다는 것은 Kafka 문서(`session.timeout.ms`). 코디네이터 로그는 보지 않았다 |
| 리더를 죽이고 새 리더가 보이기까지 3.2 ~ 8.8초, ISR이 리더 하나로 줄기까지 9.3 ~ 21.6초 | 실측 ④. KRaft 컨트롤러가 하트비트가 끊긴 브로커를 `broker.session.timeout.ms`(9000) 뒤에 내보내고(fenced) 리더를 다시 뽑는다는 것은 KIP-631과 위 설정값에서 한 **추론**. `replica.lag.time.max.ms`(30초)보다 먼저 줄었다 |
| ISR이 줄었다는 리더의 로그 | 실측 ④ [6] ~ [8]. 이 버전 KRaft 브로커는 `Shrinking ISR` 대신 `Leader <토픽>-0 … ISR [리더]`가 든 줄을 남겼다. 지휘자는 이 줄을 `docker logs`에서 기다린다 |
| unclean 선출이 저절로 일어나지 않았다 | 실측 ④ [7]. `unclean.leader.election.enable=true`인 토픽에서 리더가 없는 채로 남아, `kafka-leader-election --election-type unclean`으로 시켰다. 왜 저절로 안 되는지는 컨트롤러 소스로 확인하지 않았다. 새 버전 브로커도 재지 않았다 |
| `min.insync.replicas`가 모자라면 `NotEnoughReplicasException`이 재시도되다 시간 초과로 끝난다 | 실측 ④ [8] · ③ [3]. 클라이언트에 오는 것은 `TimeoutException`, 리더 로그에 `NotEnoughReplicasException` 줄 |
| `send()`는 버퍼에 넣고 돌아온다 · `RecordTooLargeException`은 그 자리에서 던진다 | 실측 ③ [2] ~ [5]와 **소스.** kafka-clients `KafkaProducer.doSend`: 크기 검사(`ensureValidRecordSize`)는 버퍼에 넣기 전에 하고, 그 밖의 전송은 `RecordAccumulator`에 넣고 돌아온다. 실패는 `LoggingProducerListener`(Spring Kafka 기본 `ProducerListener`)가 ERROR로 남긴다 |
| 정상 종료면 버퍼를 비운다 | 실측 ③ [5]. 컨텍스트가 닫힐 때 `DefaultKafkaProducerFactory.destroy`가 프로듀서를 닫고, `KafkaProducer.close()`는 남은 것을 보낸 뒤 닫는다(**소스**) |
| 멱등 프로듀서가 거르는 범위 | 실측 ⑤와 KIP-98. 브로커가 (프로듀서 ID, 에포크, 파티션, 순번)으로 거른다. 새 프로듀서는 새 ID를 받는다 |
| 기본 오류 처리기 = 10번 시도 후 로그 · 버림 | 실측 ⑧ [1]의 로그 `Backoff FixedBackOff{interval=0, currentAttempts=10, maxAttempts=9} exhausted`와 **소스.** spring-kafka 3.3.16 `DefaultErrorHandler()` → `SeekUtils.DEFAULT_BACK_OFF`(`FixedBackOff(0, 9)`) |
| 시도 사이 약 0.5초는 `fetch.max.wait.ms` | ⑧의 확인 실험: 100ms로 줄이면 간격도 줄었다. 그 밖의 원인(브로커 쪽 지연)은 따로 재지 않았다 |
| DLT 이름 `<토픽>-dlt` · 머리글 | 실측 ⑧ [2] · ⑨ [3]과 spring-kafka 3.3.16 jar의 `DeadLetterPublishingRecoverer` 클래스 문자열(`-dlt`). 옛 글의 `.DLT`와 다르다. 어느 버전에서 바뀌었는지는 확인하지 않았다 |
| DLT 보내기가 실패하면 시도 횟수를 다시 센다 | **소스.** spring-kafka `FailedRecordTracker`의 `resetStateOnRecoveryFailure = true`(기본). 운영 브로커(자동 생성 꺼짐)에서 DLT가 없을 때 파티션이 멈춘다는 것은 여기서 한 **추론**이고, 재지 않았다 |
| DLT가 복제 1로 자동 생성된다 | 실측 ⑧ [2]의 `--describe`. 브로커 `auto.create.topics.enable=true` · `default.replication.factor=1` 때문이다. 운영에서는 DLT를 미리 만든다 |
| 역직렬화 실패는 오류 처리기까지 오지만 같은 자리를 되풀이한다 | 실측 ⑨ [1]. 예외가 `poll()` 안(`RecordDeserializationException`)에서 나서 리스너는 못 부르고, 오류 처리기는 건너뛸 기록(오프셋)을 받지 못한다. 그 증거가 ERROR의 약 절반인 `cannot process 'SerializationException's directly; please consider configuring an 'ErrorHandlingDeserializer'`(spring-kafka 3.3.16 `DefaultErrorHandler` 클래스 문자열에도 있다). `ErrorHandlingDeserializer`가 실패를 기록에 싣는 것은 Spring Kafka 문서(Handling Exceptions → Using ErrorHandlingDeserializer) |
| `JsonDeserializer`의 타입 · 모르는 필드 · 4.0 | **소스.** 타입 머리글의 기본 신뢰 패키지는 `java.util` · `java.lang`(`DefaultJackson2JavaTypeMapper`). 속성으로 만든 `JsonDeserializer`의 ObjectMapper는 `FAIL_ON_UNKNOWN_PROPERTIES=false`(`JacksonUtils.enhancedObjectMapper`). spring-kafka 4.0 소스에서 `JsonDeserializer`는 `@Deprecated(forRemoval = true, since = "4.0")` |
| 키 없는 메시지의 파티션 | 실측 ⑩과 KIP-794(kafka-clients 3.3부터의 기본 파티셔너). `batch.size`만큼 한 파티션에 넣고 다음으로 옮긴다. [3]의 작은 값 900건(값 10바이트 안팎)이 왜 한 파티션에 다 들어갔는지(레코드 머리 크기 · 보내는 때)는 가리지 못했다 |
| 기본 할당 전략 · eager 리밸런스 | 실측 ③ [1]의 `partition.assignment.strategy = [RangeAssignor, CooperativeStickyAssignor]`와 ⑪의 사건 줄(모두 `revoke` 뒤 `assign`). 목록의 첫 전략을 쓴다는 것은 Kafka 3.x 문서 |
| `max.poll.interval.ms`를 넘기면 그룹에서 빠지고 커밋이 실패한다 | 실측 ⑫의 `poll timeout has expired` WARN과 `CommitFailedException` |
| 리밸런스 9번 모두 중복 0 | 실측 ⑪. 초당 50개라 한 번의 `poll()` 묶음이 작아 커밋이 잦았던 덕으로 보는 **추론**이다. 묶음 크기는 찍지 않았다 |

## 할 수 있다 — 직접 해 본 결과

concept 9-2절의 고치기 셋을 실제로 해 보고 되돌렸다(`git checkout -- src/kafka`).

| 할 일 | 고친 것 | 확인 명령의 결과(1회) |
| --- | --- | --- |
| `AckFirstWork`의 `acknowledge()`를 처리 뒤로 | `ack.acknowledge()`를 `done` 사건 뒤로 옮김 | `처리 1,000 · 중복 0 · 빠짐 0`. 한 건마다 처리 뒤 커밋이라 틈이 한 건뿐이고, 이번엔 그 틈에서 죽지 않았다 |
| `Sender`의 `halt` 경로 | `Runtime.halt(0)` 앞에 `template.flush()` 한 줄 | `토픽에 남음 100,000 / 100,000`. `flush()`는 버퍼가 빌 때까지 기다린다. 진짜 `kill -9`에는 이 줄이 돌 기회가 없다 |
| `IllegalStateException`을 다시 시도하지 않게 | `addNotRetryableExceptions(IllegalStateException.class)` | `"4" 시도 1번 · 간격 ms [] · "5" 처리는 첫 실패 582ms 뒤`, DLT에 1건 |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 다 끝났으면 지운다.

```bash
./gradlew -q kafkaLab -Pscenario=down
```

이 노트가 만든 이름(`kafka-lab-controller` · `kafka-lab-1` ~ `3`)과 그 볼륨만 지운다(`docker compose -p kafka-lab down -v`). 이미지는 지우지 않는다. 자식 앱 프로세스는 시나리오가 끝날 때 지휘자가 모두 끝낸다. 중간에 Ctrl+C로 멈췄다면 `jps -l`에서 `LabApp`이 남았는지, `docker ps`에서 `Paused`인 브로커가 있는지 본다(다음 실행이 풀어 준다). 앱 로그(`build/kafka-lab/`)는 `./gradlew clean`으로 지운다.

컨테이너가 떠 있고 컴파일이 끝난 상태에서 명령 하나씩 걸린 시간이다(Gradle 포함, 3회 반복 기본값, 1번).

| 시나리오 | 걸린 시간 |
| --- | --- |
| `first` | 약 4분 40초 |
| `log` | 약 45초 |
| `send` | 약 2분 30초 |
| `acks` | 약 24분 ([4] ~ [8]이 대부분) |
| `retry` | 약 1분 10초 |
| `commit` | 약 18분 (변형마다 3분 40초쯤, 45초 기다림이 대부분) |
| `dedup` | 약 4분 |
| `error` | 약 2분 20초 |
| `poison` | 약 3분 25초 |
| `order` | 약 3분 |
| `rebalance` | 약 9분 |
| `slow` | 약 5분 35초 |
| `lag` | 약 3분 50초 |

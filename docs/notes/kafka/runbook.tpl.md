# Kafka — 메시지가 사라지거나 두 번 올 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-26 낮(@@TIMES@@)에 이 맥에서 얻은 출력이다. 시나리오마다 변형별로 3번 반복했다(`log`는 한 번). 요약 줄의 `1회:` · `2회:` · `3회:`가 반복 번호다.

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

- Docker. 이 맥은 OrbStack이다. 브로커 이미지는 이미 받아 둔 `confluentinc/cp-kafka:7.4.0`(Apache Kafka 3.4, `kafka-topics --version`은 `7.4.0-ccs`) 하나만 쓴다. compose 파일에 `pull_policy: never`를 적어 새로 받지 않는다. 없으면 `docker pull confluentinc/cp-kafka:7.4.0`(약 800MB)부터 한다.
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

앱 출력 전체는 `build/kafka-lab/<시나리오>/<이름>.log`에 남는다. 스택 트레이스는 여기서 본다. `poison` [1]의 로그는 5초에 수백 MB가 되므로 센 뒤 지운다.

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
@@OUT:first@@
```

## ② 로그 · 오프셋 · LAG — log

concept 2절. 반복 없이 한 번 돈다. 명령은 브로커 컨테이너 `kafka-lab-1` 안에서 `docker exec`로 돌린 것이고, `--bootstrap-server`는 줄였다. 그룹 이름 뒤의 6글자는 실행마다 다르다. `--describe`의 `CONSUMER-ID` · `HOST` · `CLIENT-ID` 칸과 공백은 줄였다.

```text
@@OUT:log@@
```

## ③ 보내는 쪽의 실제 설정 · send() 반환값 — send

concept 3-1 · 3-5절. [1]은 Boot가 만든 `KafkaTemplate`과 리스너 컨테이너가 시작할 때 찍는 `ProducerConfig values` · `ConsumerConfig values`(INFO)에서 줄을 뽑았다. 리스너 컨테이너 줄은 `ApplicationReadyEvent`에서 컨테이너 속성을 찍은 것이다. [2] ~ [5]의 앱은 `kafkaTemplate.send(topic, value)`의 반환값을 버리고 `send() 돌아옴`을 찍는다.

```text
@@OUT:send@@
```

## ④ acks × 리더 죽이기 — acks

concept 3-2 ~ 3-4절. 보내는 쪽은 지휘자 안의 프로듀서다(앱이 아니다). [1] ~ [3]은 0.2ms마다 하나씩 2만 개, 5,000번째 직전에 리더를 `docker kill`. [4] · [5]는 팔로워 둘을 `docker pause`한 채 1,000개, 그다음 리더를 죽이고 팔로워를 푼다. [6] ~ [8]은 팔로워 둘을 멈추고 리더의 로그에 ISR이 리더 하나로 줄었다는 줄이 나올 때까지 기다린 뒤 100개를 `acks=all`(`delivery.timeout.ms=15000` · `request.timeout.ms=5000`)로 보내고 리더를 죽인다.

```text
@@OUT:acks@@
```

## ⑤ 재전송과 멱등 프로듀서 — retry

concept 4절. 0.5ms마다 하나씩 4,000개, 1,000번째 직전에 리더를 6초 `docker pause`. `순서가 뒤집힌 곳`은 토픽을 읽은 순서에서 값이 앞 값보다 작아진 곳의 수다. [3]은 멱등 프로듀서 둘(앱이 다시 떴다고 보고)이 같은 100개를 차례로 보낸다.

```text
@@OUT:retry@@
```

## ⑥ 커밋 시점 다섯 가지 — commit

concept 5절. ①과 같은 장치에 커밋 방식만 바꿨다. [4]의 앱은 리스너가 받은 메시지를 스레드 하나짜리 실행기에 넘기고 바로 돌아온다(`handed`). [5]는 `ack-mode=manual_immediate`에서 `acknowledge()`를 처리 전에 부른다.

```text
@@OUT:commit@@
```

## ⑦ 유니크 키로 거르기 — dedup

concept 5-3절. ① [1]의 기본값에 리스너가 `INSERT INTO processed(id)` → `UPDATE total SET n = n + 1`을 한 트랜잭션에서 한다. 중복 키면 `DuplicateKeyException`을 잡아 `dup`을 찍고 넘어간다. DB는 `build/kafka-lab/dedup/` 아래 H2 파일 DB다(프로세스가 죽어도 남는다).

```text
@@OUT:dedup@@
```

## ⑧ 리스너 예외 — error

concept 6절. 파티션 1, 값 `"0"` ~ `"9"`, 값 `"4"`에서만 `IllegalStateException`. `시도 사이`는 `"4"`의 `fail` 사건 사이 간격이다. [2]는 `DefaultErrorHandler(DeadLetterPublishingRecoverer, FixedBackOff(1000, 2))`.

```text
@@OUT:error@@
```

**0.5초 간격 확인.** 기본 오류 처리기의 `FixedBackOff(0, 9)`는 간격 0인데 시도 사이가 약 0.5초였다. 실패한 기록부터 다시 읽으려고 `seek`한 뒤 다음 `poll()`이 브로커에서 새 기록을 기다리는 시간(`fetch.max.wait.ms`, 기본 500)으로 보고, 그 값을 100ms로 줄여 다시 돌렸다.

```bash
./gradlew -q kafkaLab -Pscenario=error \
  -Pargs='--kafka.only=1 --kafka.appArgs=--spring.kafka.consumer.fetch-max-wait=100ms'
```

```text
@@OUT:error-fetch@@
```

## ⑨ 독 메시지 — poison

concept 6-1절. JSON 값 여섯 개 사이에 `"not-json"` 하나. 리스너는 `OrderEvent`로 받는다. 보낸 뒤 5초 동안 본다. `ERROR 줄`은 앱 로그에서 `ERROR`가 든 줄의 수다.

```text
@@OUT:poison@@
```

## ⑩ 키와 순서 — order

concept 7-1절. i번째 차례에 주문 i의 `CREATED`, 주문 i-5의 `PAID`, 주문 i-10의 `CANCELLED`를 보낸다. `순서가 틀린 주문`은 처리된 순서가 `CREATED` → `PAID` → `CANCELLED`가 아닌 주문의 수다.

```text
@@OUT:order@@
```

## ⑪ 리밸런스 — rebalance

concept 7-2절. 파티션 6, 초당 50개(키 60가지), 컨슈머 A · B(프로세스 둘, 각 리스너 스레드 하나), 한 건 10ms. 보내기 시작 10초 뒤에 일을 일으킨다. `그룹 전체가 멈춘 가장 긴 틈`은 그룹 어디에서도 `done`이 안 찍힌 가장 긴 시간이다. `1초 넘게 멈춘 파티션`은 일을 일으킨 1초 전부터 관찰 끝까지, 처리 사이 틈이 1초를 넘은 파티션이다. 사건 줄의 시각은 일을 일으킨 순간부터의 초다.

```text
@@OUT:rebalance@@
```

## ⑫ 느린 처리 — slow

concept 7-3절. `max.poll.interval.ms=10000`, 한 건 1,500ms, 30개. `poll timeout has expired`는 앱 로그의 WARN 줄 수다.

```text
@@OUT:slow@@
```

## ⑬ 랙 — lag

concept 8절. 파티션 3, 초당 200개를 20초, 한 프로세스 `concurrency=4`, 한 건 20ms. 5초마다 `kafka-consumer-groups --describe`의 LAG 합을 찍는다.

```text
@@OUT:lag@@
```

## 단서 — 확인한 것과 소스 · 추론

| 무엇 | 어떻게 알았나 |
| ---- | ------------- |
| 프로듀서 기본값(`acks=-1` · `enable.idempotence=true` · `retries=2147483647` · `linger.ms=0` 등) | 실측 ③ [1]. kafka-clients 3.9.2가 찍은 `ProducerConfig values`. 3.0부터 `acks=all` · 멱등 켜짐이 기본이 된 것은 KIP-679와 3.0 업그레이드 문서 |
| `acks=0` · `1`을 주면 멱등 프로듀서가 꺼진다 | 실측 ④의 `(멱등 프로듀서 꺼짐)`. `new ProducerConfig(설정).getBoolean("enable.idempotence")`로 찍었다. `enable.idempotence`를 따로 적지 않고 `acks`만 바꾸면 클라이언트가 끈다(`ProducerConfig.postProcessAndValidateIdempotenceConfigs`, **소스**) |
| 컨슈머 기본값(`enable.auto.commit=false` · `auto.offset.reset=latest` · `session.timeout.ms=45000` · `max.poll.records=500` 등) | 실측 ③ [1]의 `ConsumerConfig values`. `enable.auto.commit=false`는 Spring Kafka가 넣는다(`ConsumerConfig`의 클라이언트 기본은 `true`). 리스너 컨테이너의 `ackMode=BATCH` · `syncCommits=true`는 `ContainerProperties`를 찍은 값 |
| 브로커 기본값(`min.insync.replicas=1` · `unclean.leader.election.enable=false` · `default.replication.factor=1` · `num.partitions=1` · `auto.create.topics.enable=true` · `replica.lag.time.max.ms=30000` · `broker.session.timeout.ms=9000` · `log.flush.interval.messages=9223372036854775807` · `message.max.bytes=1048588`) | 떠 있는 브로커에서 `kafka-configs --entity-type brokers --entity-name 1 --describe --all`. 모두 `DEFAULT_CONFIG`로 나왔다 |
| cp-kafka 7.4가 Apache Kafka 3.4 | Confluent Platform 7.4 릴리스 문서의 버전 표. `kafka-topics --version`은 `7.4.0-ccs` |
| 자동 커밋은 다음 `poll()` 안에서 한다 | 실측 ⑥ [3] · [4]와 **소스.** kafka-clients 3.9.2 `ConsumerCoordinator.maybeAutoCommitOffsetsAsync`를 `poll` 경로에서 부르고, 커밋하는 값은 `subscriptions.allConsumed()`(그때까지 `poll()`로 돌려준 위치) |
| 다시 띄운 뒤 약 45초 | 실측 ① · ⑥과 ③ [1]의 `session.timeout.ms = 45000`. 죽은 멤버를 그 시간 뒤에 내보낸다는 것은 Kafka 문서(`session.timeout.ms`). 코디네이터 로그는 보지 않았다 |
| 리더가 바뀌는 데 약 5 ~ 9초, ISR이 줄기까지 약 9 ~ 14초 | 실측 ④. KRaft 컨트롤러가 하트비트가 끊긴 브로커를 `broker.session.timeout.ms`(9000) 뒤에 내보내고(fenced) 리더를 다시 뽑는다는 것은 KIP-631과 위 설정값에서 한 **추론**. `replica.lag.time.max.ms`(30초)보다 먼저 줄었다 |
| ISR이 줄었다는 리더의 로그 | 실측 ④ [6] ~ [8]. 이 버전 KRaft 브로커는 `Shrinking ISR` 대신 `Leader <토픽>-0 … ISR [리더]`가 든 줄을 남겼다. 지휘자는 이 줄을 `docker logs`에서 기다린다 |
| unclean 선출이 저절로 일어나지 않았다 | 실측 ④ [7]. `unclean.leader.election.enable=true`인 토픽에서 리더가 없는 채로 남아, `kafka-leader-election --election-type unclean`으로 시켰다. 왜 저절로 안 되는지는 컨트롤러 소스로 확인하지 않았다. 새 버전 브로커도 재지 않았다 |
| `min.insync.replicas`가 모자라면 `NotEnoughReplicasException`이 재시도되다 시간 초과로 끝난다 | 실측 ④ [8] · ③ [3]. 클라이언트에 오는 것은 `TimeoutException`, 리더 로그에 `NotEnoughReplicasException` 줄 |
| `send()`는 버퍼에 넣고 돌아온다 · `RecordTooLargeException`은 그 자리에서 던진다 | 실측 ③ [2] ~ [5]와 **소스.** kafka-clients `KafkaProducer.doSend`: 크기 검사(`ensureValidRecordSize`)는 버퍼에 넣기 전에 하고, 그 밖의 전송은 `RecordAccumulator`에 넣고 돌아온다. 실패는 `LoggingProducerListener`(Spring Kafka 기본 `ProducerListener`)가 ERROR로 남긴다 |
| 정상 종료면 버퍼를 비운다 | 실측 ③ [5]. 컨텍스트가 닫힐 때 `DefaultKafkaProducerFactory.destroy`가 프로듀서를 닫고, `KafkaProducer.close()`는 남은 것을 보낸 뒤 닫는다(**소스**) |
| 멱등 프로듀서가 거르는 범위 | 실측 ⑤와 KIP-98. 브로커가 (프로듀서 ID, 에포크, 파티션, 순번)으로 거른다. 새 프로듀서는 새 ID를 받는다 |
| 기본 오류 처리기 = 10번 시도 후 로그 · 버림 | 실측 ⑧ [1]의 로그 `Backoff FixedBackOff{interval=0, currentAttempts=10, maxAttempts=9} exhausted`와 **소스.** spring-kafka 3.3.16 `DefaultErrorHandler()` → `SeekUtils.DEFAULT_BACK_OFF`(`FixedBackOff(0, 9)`) |
| 시도 사이 약 0.5초는 `fetch.max.wait.ms` | ⑧의 확인 실험: 100ms로 줄이면 간격도 줄었다. 그 밖의 원인(브로커 쪽 지연)은 따로 재지 않았다 |
| DLT 이름 `<토픽>-dlt` · 머리글 | 실측 ⑧ [2] · ⑨ [3]과 spring-kafka 3.3.16 jar의 `DeadLetterPublishingRecoverer` 클래스 문자열(`-dlt`). 옛 버전(2.x)의 `.DLT`와 다르다 |
| DLT가 복제 1로 자동 생성된다 | 실측 ⑧ [2]의 `--describe`. 브로커 `auto.create.topics.enable=true` · `default.replication.factor=1` 때문이다. 운영에서는 DLT를 미리 만든다 |
| 역직렬화 실패는 오류 처리기를 지나지 않고 같은 자리를 되풀이한다 | 실측 ⑨ [1]. 예외가 `poll()` 안(`RecordDeserializationException`)에서 나서 리스너 · 오류 처리기까지 오지 않는다. `ErrorHandlingDeserializer`가 이것을 기록에 싣는 것은 Spring Kafka 문서(Handling Exceptions → Using ErrorHandlingDeserializer) |
| 키 없는 메시지의 파티션 | 실측 ⑩과 KIP-794(kafka-clients 3.3부터의 기본 파티셔너). `batch.size`만큼 한 파티션에 넣고 다음으로 옮긴다 |
| 기본 할당 전략 · eager 리밸런스 | 실측 ③ [1]의 `partition.assignment.strategy = [RangeAssignor, CooperativeStickyAssignor]`와 ⑪의 사건 줄(모두 `revoke` 뒤 `assign`). 목록의 첫 전략을 쓴다는 것은 Kafka 3.x 문서 |
| `max.poll.interval.ms`를 넘기면 그룹에서 빠지고 커밋이 실패한다 | 실측 ⑫의 `poll timeout has expired` WARN과 `CommitFailedException` |

## 할 수 있다 — 직접 해 본 결과

concept 9-2절의 고치기 셋을 실제로 해 보고 되돌렸다(`git checkout -- src/kafka`).

@@CANDO@@

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 다 끝났으면 지운다.

```bash
./gradlew -q kafkaLab -Pscenario=down
```

이 노트가 만든 이름(`kafka-lab-controller` · `kafka-lab-1` ~ `3`)과 그 볼륨만 지운다(`docker compose -p kafka-lab down -v`). 이미지는 지우지 않는다. 자식 앱 프로세스는 시나리오가 끝날 때 지휘자가 모두 끝낸다. 중간에 Ctrl+C로 멈췄다면 `jps -l`에서 `LabApp`이 남았는지, `docker ps`에서 `Paused`인 브로커가 있는지 본다(다음 실행이 풀어 준다). 앱 로그(`build/kafka-lab/`)는 `./gradlew clean`으로 지운다.

컨테이너가 떠 있고 컴파일이 끝난 상태에서 명령 하나씩 걸린 시간이다(Gradle 포함, 3회 반복 기본값, 1번).

@@DURATIONS@@

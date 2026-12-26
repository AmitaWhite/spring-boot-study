# notes/kafka — Kafka 실험 (acks · 브로커 죽이기 · 오프셋 커밋 시점 · 오류 처리기 · 키와 순서 · 리밸런스 · 랙)

[Kafka 노트](../../../../../../../../docs/notes/kafka/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/kafka/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/kafka`에 있다. 2026-12-26에 이 실험 때문에 `org.springframework.kafka:spring-kafka`(Boot 3.5.15가 관리하는 3.3.16)를 새로 받았다(새로 받음). 따라온 jar는 `kafka-clients` 3.9.2와 압축 라이브러리 셋(`zstd-jni` · `lz4-java` · `snappy-java`), `spring-messaging` · `spring-retry`다. `spring-boot-starter-jdbc` · H2 · `jackson-databind`는 캐시에 있던 것이다. `src/kafka` 폴더와 `build.gradle`의 "docs/notes/kafka" 블록을 지우면 나머지는 그대로 동작한다.

브로커는 받아 둔 이미지 `confluentinc/cp-kafka:7.4.0`(Apache Kafka 3.4) 하나로 띄운다. 컨트롤러 하나 + 브로커 셋, KRaft 모드다([docker-compose.yml](../../../../../../../../docs/notes/kafka/docker-compose.yml)). 컨테이너 이름은 `kafka-lab-controller` · `kafka-lab-1` ~ `3`, 맥 쪽 포트는 `127.0.0.1:18371` ~ `18373`이다. 지휘자가 없으면 띄우고, 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 `-Pscenario=down`.

구조는 둘로 나뉜다.

- **지휘자** `KafkaLab` — Gradle이 띄우는 프로세스. 토픽을 만들고, 메시지를 보내고, 실험 대상 앱을 `java` 자식 프로세스로 띄우고, 앱이나 브로커를 죽이고(`kill -9` · `docker kill`) 멈추고(`docker pause`), 토픽을 처음부터 읽어 센다.
- **실험 대상 앱** `app/LabApp` — 웹 서버 없는 Spring Boot 앱. Kafka 설정은 Boot 자동 설정 그대로이고, 지휘자가 시나리오마다 `--spring.kafka.*` 몇 개만 얹는다. `@KafkaListener` 하나가 메시지를 받거나(`lab.role=consume`), 자동 설정된 `KafkaTemplate`으로 보낸다(`lab.role=send`).

앱은 사건마다 `EV|에포크ms|스레드|무엇|파티션|오프셋|키|값|덧붙임` 한 줄을 표준 출력에 찍는다. `무엇`은 `start` · `done` · `fail` · `dup` · `handed` · `assign` · `revoke` · `lost` · `info`다. 앱 출력 전체는 `build/kafka-lab/<시나리오>/<이름>.log`에 남는다(50MB가 넘는 `poison` [1]의 로그는 센 뒤 지운다).

```bash
./gradlew -q kafkaLab -Pscenario=first
./gradlew -q kafkaLab -Pscenario=commit -Pargs='--kafka.reps=1 --kafka.only=3'
./gradlew -q kafkaLab -Pscenario=down
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오    | 무엇을 보나                                                                                                   | 노트  |
| ----------- | ------------------------------------------------------------------------------------------------------------- | ----- |
| `first`     | 1,000개를 받다가 컨슈머를 `kill -9`, 다시 띄워 끝까지. 중복 · 빠짐 · 다시 처리하기까지 걸린 시간              | 1절   |
| `log`       | `kafka-console-*` · `kafka-consumer-groups`로 파티션 · 오프셋 · LAG · 다른 그룹 · 되감기 · `latest`           | 2절   |
| `send`      | Boot가 만든 프로듀서 · 컨슈머 · 컨테이너의 실제 설정, `send()` 반환값을 버리는 코드, 보내고 곧바로 죽는 앱     | 3절   |
| `acks`      | `acks=0 / 1 / all` × 리더 죽이기, 팔로워를 멈춘 채 리더 죽이기, ISR이 줄어든 뒤(`min.insync` · unclean)       | 3절   |
| `retry`     | 리더를 6초 멈춰 재전송을 일으키기: 멱등 프로듀서 끔 · 켬, 앱이 다시 보내기                                    | 4절   |
| `commit`    | 1의 `kill -9`를 커밋 방식 다섯으로: BATCH · RECORD · auto commit · auto commit + 넘기기 · 받자마자 커밋       | 5절   |
| `dedup`     | 1과 같은 `kill -9`에 "유니크 키 먼저 INSERT"(H2 파일 DB)                                                       | 5절   |
| `error`     | 값 하나가 매번 예외: 기본 `DefaultErrorHandler` · DLT                                                         | 6절   |
| `poison`    | JSON이 아닌 메시지 하나: `JsonDeserializer`만 · `ErrorHandlingDeserializer` · + DLT                            | 6절   |
| `order`     | 주문 300개 × 사건 셋, 키 없이 · 키 = 주문 ID · 작은 값 키 없이                                                | 7절   |
| `rebalance` | 컨슈머 둘에 하나 더 · SIGTERM · `kill -9`: 멈춘 시간 · 중복                                                   | 7절   |
| `slow`      | 한 번의 poll 몫이 `max.poll.interval.ms`를 넘을 때                                                            | 7절   |
| `lag`       | 보내는 속도가 처리보다 빠를 때 LAG, 파티션보다 많은 컨슈머                                                    | 8절   |
| `down`      | `kafka-lab` 컨테이너를 지운다(`docker compose down -v`)                                                       | -     |

| 옵션           | 기본값 | 쓰는 곳                                 |
| -------------- | ------ | --------------------------------------- |
| `--kafka.reps` | 3      | 변형마다 반복 횟수(`log`는 반복 없음)   |
| `--kafka.only` | (모두) | 변형 하나만. 번호는 출력의 `## [번호]`  |
| `--kafka.appArgs` | (안 줌) | 모든 앱에 설정을 더 얹는다. 쉼표로 여럿: `--kafka.appArgs=--spring.kafka.consumer.fetch-max-wait=100ms` |

| 파일 · 폴더        | 하는 일                                                                                                                    |
| ------------------ | -------------------------------------------------------------------------------------------------------------------------- |
| `KafkaLab.java`    | 시나리오 이름으로 실험을 부른다. 머리에 JDK · Boot · spring-kafka · kafka-clients · 브로커 버전을 찍는다                   |
| `sc/`              | 시나리오별 지휘. `CommitLab`(first · commit · dedup) · `LogLab` · `SendLab` · `AcksLab` · `RetryLab` · `ErrorLab` · `OrderLab` · `GroupLab`(rebalance · slow · lag), 지휘자 쪽 프로듀서 `Send`, 공통 `Lab` |
| `common/Box.java`  | compose 띄우기 · 지우기, 브로커 `docker kill` · `start` · `pause` · `unpause`, 브로커 안에서 Kafka 명령 돌리기              |
| `common/Kit.java`  | 토픽 만들기 · 처음부터 다 읽기 · 커밋 위치 · 리더 찾기                                                                    |
| `common/Proc.java` | 앱을 자식 프로세스로 띄우기, 사건 줄 읽기, `destroy()`(SIGTERM) · `destroyForcibly()`(SIGKILL)                              |
| `app/LabApp.java`  | 실험 대상 앱의 시작점, 사건 줄 찍기                                                                                         |
| `app/Work.java`    | 흔한 모양의 `@KafkaListener`. `lab.mode`로 plain · async(넘기고 바로 돌아옴) · dedup(유니크 키 먼저)                       |
| `app/AckFirstWork.java` | `acknowledge()`를 먼저 부르고 처리하는 리스너(`ack-mode=manual_immediate`)                                            |
| `app/LabConfig.java` | 리밸런스 사건 찍기(`ContainerCustomizer`), `lab.errors=dlt`일 때 DLT 오류 처리기, 컨테이너 설정 찍기                    |
| `app/Sender.java`  | 자동 설정된 `KafkaTemplate`으로 보내기. 반환값을 버린다                                                                    |
| `../../../../../../resources/logback.xml` | 지휘자와 앱이 같이 쓰는 로그 설정(기본 WARN)                                                        |

# notes/dualwrite — 두 번 쓰기 · 중복 실험

[두 번 쓰기와 중복 노트](../../../../../../../../docs/notes/dual-write/concept.md)의 실험 코드다.
메시지 브로커와 PG(결제 대행사)는 가짜다. 브로커는 같은 JVM 안의 `127.0.0.1` 빈 포트에 뜨는 HTTP 서버이고, PG는 `sleep` 하는 객체다. 외부 네트워크로는 아무것도 나가지 않는다.
추가 의존성도 없다. H2 · MySQL 드라이버 · JPA는 이미 `build.gradle`에 있는 것을 쓴다.
다른 코드가 이 패키지를 쓰지 않으므로, 패키지를 지워도(`build.gradle`의 `dualWriteLab` 태스크, `application-dualwrite` · `application-dwchild` · `application-dwmysql` 프로필과 함께) 나머지는 동작한다.

```bash
./gradlew -q dualWriteLab -Pscenario=crash
./gradlew -q dualWriteLab -Pscenario=relay
./gradlew -q dualWriteLab -Pscenario=consumer,idem,version
./gradlew -q dualWriteLab -Pscenario=all
```

MySQL로 돌리기 (`docs/notes/dual-write`의 Docker MySQL, 포트 3310):

```bash
./gradlew -q dualWriteLab -Pscenario=relay,skipprobe -Pdb=mysql
./gradlew -q dualWriteLab -Pscenario=deadlock -Pdb=mysql
```

| 시나리오    | 클래스               | 무엇을 보나                                                                          | 노트  |
| ----------- | -------------------- | ------------------------------------------------------------------------------------ | ----- |
| `crash`     | `lab/CrashLab`       | 트랜잭션 안 발송 · AFTER_COMMIT 발송 · 아웃박스를 kill -9 했을 때 유실 · 유령 · 중복 | 3절   |
| `relay`     | `lab/RelayLab`       | 릴레이 워커 1 · 4 · 8개 × 잠금 없음 · FOR UPDATE · SKIP LOCKED — 시간 · 중복 · 순서  | 4절   |
| `consumer`  | `lab/ConsumerLab`    | 같은 메시지가 다시 · 동시에 올 때 그냥 처리 · 먼저 조회 · 유니크 키 먼저 INSERT      | 5절   |
| `idem`      | `lab/IdempotencyLab` | 결제 API의 더블 클릭 · 재시도, 처리 중에 죽은 키, 임대 시간, PG까지 키 전달          | 6절   |
| `version`   | `lab/VersionLab`     | HTTP 요청 두 번 사이의 갱신 분실. 버전 없음 · `@Version` · If-Match · merge · PATCH  | 7절   |
| `skipprobe` | `lab/SkipProbeLab`   | 앞쪽 행이 잠겨 있을 때 `SKIP LOCKED`가 무엇을 돌려주나. 인덱스 있음 · 없음 (H2의 문제) | 4-5절 |
| `deadlock`  | `lab/DeadlockLab`    | FOR UPDATE 릴레이의 데드락 원인. 행 재사용 · 새 행 · READ COMMITTED · 인덱스 없음    | 4-4절 |

crash 실험은 프로세스를 둘로 나눈다.

| 파일                  | 하는 일                                                                                                            |
| --------------------- | ------------------------------------------------------------------------------------------------------------------ |
| `DualWriteLab.java`   | 부모 진입점. H2 파일 DB(`build/dualwrite/h2`)를 지우고 `AUTO_SERVER`로 열어 DB 서버 노릇을 한다                    |
| `lab/DualWriteRunner` | `--dw.scenario=` 를 읽고 실험을 차례로 돌린다. 가짜 브로커를 띄운다                                                |
| `lab/FakeBroker`      | 가짜 브로커. 받은 메시지 ID를 세고, 받은 순서를 기록하고, 정해진 시간(ms) 뒤에 답한다                              |
| `crash/CrashChild`    | 자식 진입점. 부모가 `java -cp …`로 띄우고 `Process.destroyForcibly()`(SIGKILL)로 죽인다                            |
| `crash/OrderService`  | 주문 저장 + 메시지 — 트랜잭션 안 발송 · `@TransactionalEventListener(AFTER_COMMIT)` · 아웃박스                     |
| `crash/ChildRunner`   | 자식의 할 일. 주문을 계속 만들거나(produce), 재시작한 서버처럼 outbox 를 비운다(drain). `READY` · `DONE` 을 찍는다 |
| `common/Relay`        | 아웃박스 릴레이. NEW 행을 집어(잠금 방식 셋 중 하나) 보내고 SENT 로 표시한다. 부모 · 자식이 같이 쓴다              |
| `common/Schema`       | 실험 테이블. H2 · MySQL 둘 다에서 도는 문법만 쓴다                                                                 |
| `common/BrokerClient` | 가짜 브로커로 HTTP POST 한 건                                                                                      |
| `lab/Text`            | 한글이 섞인 표의 줄 맞추기                                                                                         |

자식 JVM은 JPA를 끄고(`application-dwchild.properties`) JDBC만 쓴다. 그래도 Spring 앱 하나가 뜨는 데 2초 안팎이 걸려서, `crash`는 전략마다 20번(+ 아웃박스는 재시작 20번) 띄우느라 4분쯤 걸린다. 횟수는 `-Pargs=--dw.trials=5`로 줄일 수 있다.

각 실험의 명령 · 전체 출력 · 소요 시간은 [런북](../../../../../../../../docs/notes/dual-write/runbook.md)에 있다.

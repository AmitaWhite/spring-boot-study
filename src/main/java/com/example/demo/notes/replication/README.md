# notes/replication — 복제 지연 실험

[복제 지연 노트](../../../../../../../../docs/notes/replication/concept.md)의 실험 코드다.
MySQL 두 대(원본 · 레플리카)는 [`docs/notes/replication/docker-compose.yml`](../../../../../../../../docs/notes/replication/docker-compose.yml)로 띄운다. 이미 받아 둔 `mysql:8.0` 이미지를 쓴다.
추가 의존성은 없다. `build.gradle`에 MySQL 드라이버를 `compileOnly`로 한 줄 더한 것은 이미 있는 같은 jar를 컴파일 때도 보이게 하려는 것이다(커밋 응답의 GTID를 꺼내는 코드 때문).
다른 코드가 이 패키지를 쓰지 않으므로, 패키지를 지워도(`build.gradle`의 `replicationLab` 태스크 · `compileOnly` 줄, `application-replication` 프로필과 함께) 나머지는 동작한다.

```bash
(cd docs/notes/replication && docker compose up -d)
./gradlew -q replicationLab -Pscenario=routing
./gradlew -q replicationLab -Pscenario=snapshot,decide
./gradlew -q replicationLab -Pscenario=stale
./gradlew -q replicationLab -Pscenario=all
```

| 시나리오   | 클래스            | 무엇을 보나                                                                                       | 노트 |
| ---------- | ----------------- | ------------------------------------------------------------------------------------------------- | ---- |
| `routing`  | `lab/RoutingLab`  | readOnly 라우팅 조립 셋에서 메서드가 어느 서버로 갔나. 레플리카에 써 버리면 복제가 멈추는 장면    | 3절  |
| `stale`    | `lab/StaleLab`    | 쓰고 바로 · Δ ms 뒤에 레플리카에서 읽으면 옛 값인 비율. 탐침으로 잰 "보이기까지 걸린 시간"        | 4절  |
| `gauge`    | `lab/GaugeLab`    | Seconds_Behind_Source · 하트비트 · performance_schema 가 진짜 지연을 맞히나. 큰 트랜잭션 · 과부하 | 5절  |
| `snapshot` | `lab/SnapshotLab` | 레플리카 readOnly 트랜잭션에서 기다렸다가 다시 읽기. REPEATABLE READ 와 READ COMMITTED            | 6절  |
| `decide`   | `lab/DecideLab`   | 레플리카 값으로 결정하는 코드 셋: 가입 중복 확인 · 낙관적 잠금 재시도 · 재고 절대값 갱신          | 7절  |
| `mitigate` | `lab/MitigateLab` | 레플리카만 · 원본만 · 원본 고정 N초 · GTID 대기 · 버전 비교 — 옛 값 · 읽기 시간 · 원본 비율       | 8절  |
| `semisync` | `lab/SemiSyncLab` | 세미 동기 복제가 기다리는 것: 커밋 시간 · 옛 값 · 적용 멈춤 · 받는 스레드 멈춤                    | 9절  |

`all`은 위 일곱 개를 차례로 돌린다. 13분쯤 걸린다(대부분 `stale` 7분 · `mitigate` 3분).

| 파일                    | 하는 일                                                                                                  |
| ----------------------- | -------------------------------------------------------------------------------------------------------- |
| `ReplicationLab.java`   | 진입점. `replication` 프로필을 켠다                                                                      |
| `lab/ReplicationRunner` | `--rp.scenario=` 를 읽고 실험을 차례로 돌린다. 실험마다 표를 새로 만든다                                 |
| `common/RpDataSources`  | 원본 · 레플리카 커넥션 풀(Hikari). 원본이 `@Primary`                                                     |
| `common/Rig`            | 장치 손잡이: 적용 스레드 멈춤 · 재개, 따라잡기 기다림, 지연 계기, 커밋 GTID 받기, SOURCE_DELAY, CPU 제한 |
| `common/Heartbeat`      | 원본에 100ms 마다 시각을 쓰는 스레드 (pt-heartbeat 를 직접 만든 것)                                      |
| `common/Schema`         | 실험 표. 언제나 원본에만 만들고 복제로 넘긴다                                                            |
| `common/Stats` · `Text` | 백분위수 · Wilson 구간 · 한글 표 줄 맞추기                                                               |
| `lab/entity/RpProduct`  | RoutingLab 의 JPA 엔티티 (표 이름 `rp_product`, 다른 노트의 `Product`와 겹치지 않게)                     |

레플리카는 `super_read_only = ON`이다. `routing`과 `semisync`는 잠깐 끄고, 끝나면 다시 켠다. 실험 도중에 멈춰서 꺼진 채 남았다면 [런북 9절](../../../../../../../../docs/notes/replication/runbook.md)의 복구 명령을 쓴다.

각 실험의 명령 · 전체 출력 · 소요 시간은 [런북](../../../../../../../../docs/notes/replication/runbook.md)에 있다.

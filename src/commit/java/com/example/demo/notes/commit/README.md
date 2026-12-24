# notes/commit — 커밋 비용 실험 (커밋 횟수 · 큰 트랜잭션 · 그룹 커밋 · 커밋 뒤 메일)

[커밋 노트](../../../../../../../../docs/notes/commit/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/commit/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/commit`에 있다. 레포 앱(`src/main`)의 H2 · JPA 설정과 섞이지 않게 JdbcTemplate만 가진 작은 앱으로 따로 띄운다. `src/commit` 폴더와 `build.gradle`의 "docs/notes/commit" 블록을 지우면 나머지는 그대로 동작한다.

웹 서버 없이 Spring Boot를 띄운다(`web-application-type=none`). DB는 노트 폴더의 `docker-compose.yml`로 띄우는 `commit-lab-mysql`(127.0.0.1:3311, MySQL 8.0 기본 설정)이다.

**받은 것.** 없다. `spring-boot-starter-jdbc`와 `mysql-connector-j`는 다른 노트에서 이미 받아 둔 것이다. Docker 이미지 `mysql:8.0`도 다른 노트와 같다.

```bash
./gradlew -q commitLab -Pscenario=loop
./gradlew -q commitLab -Pscenario=big
./gradlew -q commitLab -Pscenario=threads
./gradlew -q commitLab -Pscenario=order
```

Spring 설정은 `-Pargs`로 넘긴다(예: `-Pargs='--spring.datasource.hikari.auto-commit=false'`, 6-1절).

| 시나리오  | 무엇을 보나                                                                    | 노트 |
| --------- | ------------------------------------------------------------------------------ | ---- |
| `loop`    | 같은 1,000행을 커밋 1,000번 · 1번 · 10번 · 1번 + 배치로                        | 3절  |
| `big`     | 한 트랜잭션 1천 ~ 100만 행의 `COMMIT` 시간, 그동안 옆 스레드의 한 행 커밋      | 4절  |
| `threads` | 스레드 1 · 4 · 16개가 동시에 커밋 — 초당 커밋, 커밋 1번, 커밋당 binlog sync    | 5절  |
| `order`   | `@Transactional` 안에서 보낸 메일 vs `@TransactionalEventListener`로 보낸 메일 | 6절  |

| 파일                                                                                                               | 하는 일                                                                                  |
| ------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------- |
| `CommitLab` · `CommitApp`                                                                                          | 진입점. 접속 설정과 시나리오 고르기                                                      |
| `Lab`                                                                                                              | JdbcTemplate · 트랜잭션 관리자 · 서버 카운터(`SHOW GLOBAL STATUS`, `performance_schema`) |
| `LoopLab` · `BigTxLab` · `ThreadsLab`                                                                              | 3 · 4 · 5절                                                                              |
| `OrderService` · `MailAfterCommit` · `MailLogAfterCommit` · `FakeMail` · `OrderPlaced` · `MailLogged` · `OrderLab` | 6절. 메일은 세기만 하는 가짜다                                                           |

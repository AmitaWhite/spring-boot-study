# tx 패키지 — Spring 트랜잭션 실험

[트랜잭션 · 동시성 노트](../../../../../../../../docs/notes/transactions/concept.md)의 Spring 쪽 실험 코드다.
`TxLabApplication`은 이 패키지만 스캔하는 별도의 `main`이고, 웹 서버 없이 H2 인메모리 DB로 시나리오를 돌리고 끝난다.
`-Pdb=mysql`을 붙이면 같은 시나리오를 Docker MySQL(`docs/notes/transactions`의 tx-mysql)에서 돌린다.
실험 빈은 전부 `@Profile("tx")`라 평소 앱(`bootRun`)에는 등록되지 않는다. 패키지째 지워도 나머지는 동작한다.

```bash
./gradlew -q txLab -Pscenario=propagation
```

| `-Pscenario`  | 무엇을 보나                                                                        | 클래스                              |
| ------------- | ---------------------------------------------------------------------------------- | ----------------------------------- |
| `proxy`       | 주입된 객체가 진짜 클래스가 아니라 CGLIB 프록시라는 것                             | `TxLabRunner`                       |
| `rollback`    | 런타임 예외는 롤백, 체크 예외는 커밋, `rollbackFor`, 예외를 삼키면 커밋, 자기 호출 | `RollbackLab` · `SelfInvocationLab` |
| `propagation` | REQUIRED 안쪽 실패 → `UnexpectedRollbackException`, REQUIRES_NEW, NESTED           | `PropagationLab` · `AuditService`   |
| `readonly`    | `readOnly=true`일 때 Hibernate flush 모드가 MANUAL로 바뀌는 것                     | `ReadOnlyLab`                       |
| `event`       | `@EventListener` vs `@TransactionalEventListener(AFTER_COMMIT · AFTER_ROLLBACK)`   | `EventLab`                          |
| `stock`       | 재고 100 · 50개에 주문 100건, 여섯 가지 전략                                       | `StockService` · `StockFacades`     |
| `acquire`     | 트랜잭션을 시작하자마자 커넥션을 잡는가 (`txlazy` 프로필과 비교)                   | `PoolLab` · `PoolStats`             |
| `pool`        | REQUIRES_NEW를 동시에 N개 — 풀 데드락                                              | `PoolLab` · `PoolStats`             |
| `longtx`      | 외부 호출 0.5초를 트랜잭션 안 · 밖에서 — 커넥션 대기                               | `PoolLab` · `PoolStats`             |
| `all` (기본)  | 위 전부 차례로                                                                     | —                                   |

옵션:

| 속성        | 뜻                                                   | 예                                        |
| ----------- | ---------------------------------------------------- | ----------------------------------------- |
| `-Pthreads` | `stock` · `longtx`의 동시 스레드 수 (32 · 60)        | `-Pthreads=80`                            |
| `-Ppool`    | 커넥션 풀 크기 (기본 10)                             | `-Ppool=6`                                |
| `-Pdb`      | `mysql`이면 `txmysql` 프로필로 Docker MySQL에 붙는다 | `-Pdb=mysql`                              |
| `-Pargs`    | 그 밖의 스프링 설정 (공백으로 구분)                  | `-Pargs=--spring.profiles.include=txlazy` |

## 파일

```text
tx
├── TxLabApplication.java   tx 패키지만 스캔, tx 프로필을 켜고 시작
├── domain                  Stock · VersionedStock(@Version) · AuditLog
│                           와 리포지토리 (findByIdForUpdate = 비관적 잠금,
│                           decreaseIfAvailable = 원자적 UPDATE)
└── lab
    ├── TxLabRunner.java    시나리오 실행과 출력 (CommandLineRunner)
    ├── TxNames.java        지금 트랜잭션 이름 · 활성 여부를 찍는 도우미
    ├── PoolStats.java      HikariCP의 active · waiting을 10ms마다 표본 추출
    └── ...Lab / ...Service 시나리오별 @Transactional 메서드
```

설정 파일은 `src/main/resources/application-tx.properties`(H2, 풀 10개, 대기 3초),
`application-txlazy.properties`(커넥션을 첫 SQL 때 잡게 하는 설정),
`application-txmysql.properties`(MySQL 접속)다.

실측 출력은 [runbook.md ④~⑥ · ⑧](../../../../../../../../docs/notes/transactions/runbook.md),
그림은 [visual.html](../../../../../../../../docs/notes/transactions/visual.html).

## 주의

- 기본은 H2다. 락 · 격리 수준 같은 DB 동작 자체는 `docs/notes/transactions/lab.sh`(Docker)로 따로 확인했다.
- MySQL로 돌리면 `AuditLog`의 id(`@GeneratedValue` AUTO)가 테이블 시퀀스가 되어, 첫 저장 때 커넥션을 하나 더 쓴다. `pool`의 첫 경우가 1건 실패하는 이유다(runbook ⑧). 일부러 그대로 뒀다.
- `stock`의 ① · ② 결과는 실행할 때마다 달라진다. 경쟁 조건이라 그게 정상이다.
- `synchronized` · 낙관적 재시도 코드는 실험을 위한 최소한이다. 실무에서는 재시도 횟수 제한 · 백오프를 둔다.

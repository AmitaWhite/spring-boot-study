# notes/fail — 실패 신호 실험 (통합 저장 · MyBatis · 트랜잭션 경계)

[실패 신호 노트](../../../../../../../../docs/notes/failure-signals/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/failure-signals/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/fail`에 있다. MyBatis(`mybatis-spring-boot-starter` 3.0.5)를 레포 앱(`src/main`)의 클래스패스에 섞지 않기 위해서다. `src/fail` 폴더와 `build.gradle`의 "docs/notes/failure-signals" 블록을 지우면 나머지는 그대로 동작한다.

웹 서버 없이 Spring Boot를 띄운다(`web-application-type=none`). 그래서 포트를 쓰지 않는다. 기본 DB는 H2(메모리)라 Docker가 없어도 된다. MySQL로 돌리려면 노트 폴더의 `docker-compose.yml`로 `fail-lab-mysql`(127.0.0.1:3309)을 띄우고 `--fl.db=mysql`을 준다. PostgreSQL(`fail-lab-postgres`, 127.0.0.1:5434)은 `--fl.db=postgres`로 쓴다(`zero` 제외). 드라이버 설정은 `--fl.pg=autosave=always`처럼 주면 접속 문자열 뒤에 붙는다.

**받은 것.** PostgreSQL JDBC 드라이버 `org.postgresql:postgresql`(Spring Boot가 고른 42.7.11, 약 1.1MB)를 2026-12-23에 이 실험(노트 6-3절) 때문에 새로 받았다. `build.gradle`의 `failRuntimeOnly`라 이 소스 세트에만 들어간다.

```bash
./gradlew -q failLab -Pscenario=signals
./gradlew -q failLab -Pscenario=loop -Pargs='--fl.db=mysql'
./gradlew -q failLab -Pscenario=where -Pargs='--fl.db=postgres'
```

(Gradle은 JDK 17로 띄운다. 런북 0절의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오  | 무엇을 보나                                                                                       | 노트  |
| --------- | ------------------------------------------------------------------------------------------------- | ----- |
| `signals` | 서비스 하나만 실패시킨 일곱 경우 — 테이블별로 남은 행 · rollback-only · 호출자가 받은 것          | 3절   |
| `join`    | `@Transactional` 없는 서비스도 통합 메서드의 트랜잭션에 참여하나                                  | 4절   |
| `catch`   | 바깥이 catch할 때 안쪽 `@Transactional` 유무 · 체크 예외 · `setRollbackOnly()`로 갈리는 다섯 결과 | 5절   |
| `loop`    | List 저장 중간 실패 — 안 잡음 · 반복문 안 · 반복문 밖                                             | 6절   |
| `zero`    | mapper 반환값 — 0이 나오는 경우, `useAffectedRows`, BATCH 실행기와 flush 시점                     | 7절   |
| `trace`   | 같은 실패를 네 가지로 다룰 때 남는 로그, 트랜잭션 로거 이름                                       | 8절   |
| `fix`     | 통합 메서드에서 신호를 하나로 번역한 뒤의 일곱 경우 + `require` 두 버전 비교(⑧)                   | 9절   |
| `where`   | 실패를 삼킨 ④ ⑥에서 호출자의 예외가 가리키는 mapper와 원인 사슬 (PostgreSQL용)                    | 6-3절 |

| 파일 · 폴더                       | 하는 일                                                                                                   |
| --------------------------------- | --------------------------------------------------------------------------------------------------------- |
| `FailLab.java`                    | `--fl.*` 인자를 읽고 DB 설정을 골라 Spring을 띄운 뒤 시나리오를 부른다                                    |
| `FailApp.java`                    | `@SpringBootApplication` + `@MapperScan`                                                                  |
| `Order.java`                      | 주문서 하나(상품 목록 · 배송지 · 포인트 · 쿠폰)와 상품 서비스의 실패 처리 방식                            |
| `OrderFacade.java`                | 고치기 전 통합 메서드 — 다섯 서비스를 부르고 반환값을 보지 않는다                                         |
| `FixedOrderFacade.java`           | 고친 통합 메서드 — 예외는 단계 이름을 붙여 감싸고, `false`는 예외로 바꾼다                                |
| `CatchingFacade.java`             | 상품 저장을 바깥에서 catch하는 다섯 가지                                                                  |
| `OrderSaveException.java`         | 단계 이름 + cause를 담는 언체크 예외                                                                      |
| `Db.java` · `Out.java`            | 테이블 비우기 · 행 세기, 결과 · 예외 한 줄 출력                                                           |
| `Probe.java` · `ProbeSwitch.java` | 서비스 안에서 "트랜잭션 안인가"를 찍는 스위치                                                             |
| `mapper/`                         | 어노테이션 mapper 여섯 (`ZeroMapper`는 반환값 실험용)                                                     |
| `svc/`                            | 실패 처리가 제각각인 서비스 다섯 + `@Transactional`을 단 상품 서비스                                      |
| `sc/`                             | 시나리오별 실험 (`SignalsLab` · `JoinLab` · `CatchLab` · `LoopLab` · `ZeroLab` · `TraceLab` · `WhereLab`) |

# notes/sched — 스케줄 작업 실험 (스케줄러 스레드 · fixedRate와 fixedDelay · 서버 둘 · 배포 중)

[스케줄 작업 노트](../../../../../../../../docs/notes/scheduling/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/scheduling/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/sched`에 있다. `@Scheduled`는 Spring Boot가 이미 끌어온 jar로 돈다. JDBC(`spring-boot-starter-jdbc`, Hikari)와 MySQL 드라이버도 이미 받아 둔 것이다. 새로 받은 jar는 ShedLock 넷뿐이다(`shedlock-spring` · `shedlock-provider-jdbc-template` 7.13.0과, 둘이 끌어온 `shedlock-core` · `shedlock-sql-support`). "서버 여러 대에서 한 번만"을 MySQL `GET_LOCK` · `SKIP LOCKED`와 같은 작업으로 비교하려고 받았다. `src/sched` 폴더와 `build.gradle`의 "docs/notes/scheduling" 블록을 지우면 나머지는 그대로 동작한다.

구조는 둘로 나뉜다.

- **지휘자** `SchedLab` — Gradle이 띄우는 프로세스. 실험 대상 앱을 `java` 자식 프로세스로 띄우고, 신호(SIGTERM · SIGKILL)를 보내고, 앱이 찍은 사건 줄을 모아 표로 찍는다.
- **실험 대상 앱** `app/SchedApp` — 웹 서버 없는 Spring Boot 앱. 어떤 `@Scheduled` 작업을 걸지는 `--sched.job`으로 고른다. "서버 두 대"는 이 앱을 **java 프로세스 둘**로 띄워 흉내 낸다(같은 JVM 안 컨텍스트 둘이 아니다).

앱은 사건마다 `EV|에포크ms|기준부터ms|스레드|서버|작업|회차|무엇` 한 줄을 표준 출력에 찍는다. 앱 출력 전체는 `build/sched-lab/<시나리오>/v<변형 번호>-<반복>-<서버>.log`에 남는다.

`twice` · `poollock` · `atleast` · `kill` · `shutdown`은 Docker와 이미지 `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `sched-lab-mysql`(127.0.0.1:18320)이고, 데이터는 컨테이너 메모리(tmpfs)에 둔다. 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 `-Pscenario=down`(런북 "정리"). `pool` · `period` · `zone` · `error`는 Docker 없이 돈다.

```bash
./gradlew -q schedLab -Pscenario=pool
./gradlew -q schedLab -Pscenario=twice -Pargs='--sched.reps=1 --sched.only=2'
./gradlew -q schedLab -Pscenario=down
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오   | 무엇을 보나                                                                                                  | 노트            |
| ---------- | ------------------------------------------------------------------------------------------------------------ | --------------- |
| `pool`     | 5초 걸리는 A와 금방 끝나는 B를 한 앱에. 기본 · 풀 2 · 가상 스레드 · `execution.pool`에서 B가 제때 도나       | 2절             |
| `period`   | 3초 걸리는 작업을 1초 주기로: fixedRate · fixedDelay · cron · @Async · 가상 스레드 · 밀린 회차               | 3절             |
| `zone`     | 같은 cron을 `zone` 없이 · 서울로, JVM 시간대만 바꿔 다음 실행 시각 비교                                      | 3-2절           |
| `error`    | 홀수 회차에 예외. 다음 회차 · 로그 줄 수 · `ErrorHandler`                                                    | 4절             |
| `twice`    | 서버 둘 · 같은 cron 의 정산: 막지 않음 · `GET_LOCK` · `SKIP LOCKED` · ShedLock · ShedLock과 시계 · 상태 조건 | 5 · 5-1 · 5-3절 |
| `poollock` | `GET_LOCK` · `RELEASE_LOCK`을 JdbcTemplate로 따로 부를 때, 풀이 바쁘면 락이 새나                             | 5-4절           |
| `atleast`  | 금방 끝나는 보고 작업, B가 0.5초 늦게 깨면: `GET_LOCK` · `lockAtLeastFor` · 유니크 키                        | 5-2절           |
| `kill`     | 일하던 서버를 `kill -9`: 락이 언제 풀리나 · 남은 서버가 언제 이어 받나 · 지급 행                             | 6절             |
| `shutdown` | 2단계를 적은 작업에 SIGTERM: 기본 · 40단계 · `await-termination` · 가상 스레드 · cron                        | 7절             |
| `down`     | `sched-lab-mysql` 컨테이너를 지운다                                                                          | -               |

| 옵션            | 기본값  | 쓰는 곳                                                                |
| --------------- | ------- | ---------------------------------------------------------------------- |
| `--sched.reps`  | 3       | 변형마다 반복 횟수                                                     |
| `--sched.only`  | (모두)  | 변형 하나만. 번호는 출력의 `## [번호]`                                 |
| `--sched.beans` | (안 줌) | `shutdown`: 앱 로그에 빈 생성 순서(`DefaultListableBeanFactory` DEBUG) |

앱(`SchedApp`)이 받는 설정 가운데 지휘자가 변형마다 넣는 것: `--sched.guard=true`(정산에 상태 조건, `twice` [7] · [8]), `--sched.longMode=cron`(7절 작업을 cron으로, `shutdown` [7] ~ [9]), `--sched.getlockMode=jdbc|conn` · `--sched.web=N`(`poollock`). 손으로 줄 일은 없다.

| 파일 · 폴더             | 하는 일                                                                                                                                                             |
| ----------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `SchedLab.java`         | 시나리오 이름으로 실험을 부른다. 머리에 JDK · Boot · MySQL 버전을 찍는다                                                                                            |
| `sc/`                   | 시나리오별 지휘 (`PoolLab` · `PeriodLab` · `ZoneLab` · `ErrorLab` · `TwiceLab` · `PoolLockLab` · `KillLab` · `ShutdownLab`, `Lab`). `atleast`는 `TwiceLab`이 맡는다 |
| `common/Proc.java`      | 앱을 자식 프로세스로 띄우기(JVM 옵션 포함), 사건 줄 읽기, `destroy()`(SIGTERM) · `destroyForcibly()`(SIGKILL)                                                       |
| `common/Box.java`       | 컨테이너 띄우기 · 지우기, JDBC 도우미                                                                                                                               |
| `common/Text.java`      | 출력 칸 맞추기(한글 폭 2칸)                                                                                                                                         |
| `app/SchedApp.java`     | 실험 대상 앱. 기준 시각과 스케줄러 종류를 찍는다                                                                                                                    |
| `app/PoolJobs.java`     | 2절의 작업 A · B                                                                                                                                                    |
| `app/PeriodJobs.java`   | 3절: 거는 법마다 하나씩(`--sched.mode`)                                                                                                                             |
| `app/ZoneJobs.java`     | 3-2절: 같은 cron 두 개(`zone` 없음 · 서울)와 다음 실행 시각 찍기                                                                                                    |
| `app/ErrorJobs.java`    | 4절: 예외를 던지는 작업, `ErrorHandler`                                                                                                                             |
| `app/LockJobs.java`     | 5 · 6절: 정산 · 보고 작업과 락 넷(`--sched.lock`), ShedLock 설정, 상태 조건(`--sched.guard`)                                                                        |
| `app/PoolLockJobs.java` | 5-4절: `GET_LOCK`을 JdbcTemplate로 따로 · 같은 연결로 잡고 놓기, 웹 스레드 흉내, 풀 밖 연결로 확인                                                                  |
| `app/LongJob.java`      | 7절: 1초마다 단계 하나를 DB 에 적는 작업. `--sched.longMode`로 fixedDelay · cron                                                                                    |

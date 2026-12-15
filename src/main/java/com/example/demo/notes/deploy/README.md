# notes/deploy — 배포 생명주기 실험 (graceful · 드레인 지연 · @Async · 시작 시간)

[배포 생명주기 노트](../../../../../../../../docs/notes/deploy/concept.md)의 실험 코드다.
셧다운 실험(3 ~ 6절)은 작은 대상 앱(`target/`, `deploy` 프로필)을 `java` 자식 프로세스로 띄우고 SIGTERM · SIGKILL을 보낸다. 시작 실험(7 ~ 8절)은 레포 앱 `DemoApplication`의 `bootJar`를 그대로 띄운다. DB는 H2 파일이고 Docker · 추가 의존성은 없다.
다른 코드가 이 패키지를 쓰지 않으므로, 패키지와 `deploy-lab.properties`를 지워도(`build.gradle`의 `deployLab` 태스크와 함께) 나머지는 동작한다. `target/`의 빈은 모두 `@Profile("deploy")`라 레포 앱에는 뜨지 않는다.

```bash
./gradlew -q deployLab -Pscenario=inflight
./gradlew -q deployLab -Pscenario=lb -Pargs='--dl.drains=0,3 --dl.reps=3'
./gradlew -q deployLab -Pscenario=startup -Pargs='--dl.only=extracted,cds'
```

| 시나리오    | 클래스            | 무엇을 보나                                                                       | 노트 |
| ----------- | ----------------- | --------------------------------------------------------------------------------- | ---- |
| `inflight`  | `lab/InflightLab` | SIGTERM 순간 처리 중인 요청 · 트랜잭션 — graceful · immediate · 단계 제한 2초     | 3절  |
| `lb`        | `lab/LbLab`       | LB 흉내 + 클라이언트 다섯 종류, 드레인 지연 D 별 실패                             | 4절  |
| `budget`    | `lab/BudgetLab`   | 종료 예산 T 를 넘으면 SIGKILL — 요청 · 작업이 얼마나 남나                         | 5절  |
| `async`     | `lab/AsyncLab`    | `@Async` 작업 N 개 — 기본 · await-termination · 가상 스레드 · 단계 60초 · DB 의존 | 6절  |
| `breakdown` | `lab/StartupLab`  | 레포 앱 시작 내역 (단계 · 빈별 시간), JVM 만의 비용                               | 7절  |
| `startup`   | `lab/StartupLab`  | fat · 추출 · AppCDS · lazy · C1 — 시작 시각 · 첫 요청 · 처리량 · RSS              | 8-1  |
| `jit`       | `lab/StartupLab`  | 기본 JIT vs C1 만 — ready 뒤 60초 처리량                                          | 8-4  |

`-Pargs` 안에서는 줄을 바꿔도 된다(공백 · 줄바꿈으로 나눔).

자주 쓰는 인자 (`-Pargs='--dl.이름=값 ...'`):

| 인자           | 기본          | 뜻                                                                   |
| -------------- | ------------- | -------------------------------------------------------------------- |
| `--dl.reps`    | 실험마다 다름 | 조건마다 회차 (inflight · budget · async 3, lb 5, startup 10, jit 3) |
| `--dl.drains`  | `0,2,4`       | lb 의 드레인 지연 D(초)                                              |
| `--dl.rate`    | `20`          | lb 의 종류마다 초당 요청 수                                          |
| `--dl.budgets` | `10,30`       | budget 의 예산 T(초)                                                 |
| `--dl.conds`   | 모두          | async 조건 번호(1부터)                                               |
| `--dl.only`    | 모두          | startup 조건 이름 `fat,extracted,tcp,cds,lazy,cds-lazy,c1`           |
| `--dl.server`  | 없음          | 셧다운 대상 앱에 덧붙일 스프링 설정. 쉼표로 여럿, 또는 여러 번         |
| `--dl.rest`    | `2000`        | startup 의 실행 사이 쉬는 시간(ms)                                   |
| `--dl.fatreps` | `--dl.reps`   | startup 의 fat jar 회차(줄이면 앞 라운드에서만 돎)                   |

| 파일                          | 하는 일                                                                      |
| ----------------------------- | ---------------------------------------------------------------------------- |
| `DeployLab.java`              | 진입점. 시나리오 고르기                                                      |
| `common/Raw.java`             | 소켓으로 직접 보내는 HTTP 클라이언트. 재시도 없이 실패 종류를 그대로 분류    |
| `common/Hc.java`              | JDK HttpClient (기본 재시도 그대로)                                          |
| `common/Proc.java`            | java 자식 프로세스 띄우기 · 신호 · 로그 읽기 · RSS                           |
| `lab/Target.java`             | 셧다운 대상 앱을 새 DB 폴더로 띄우고, 내려간 뒤 H2 행을 센다                 |
| `target/Lifecycle.java`       | 드레인 지연 빈(phase MAX)과 종료 단계 기록(`EV` 줄)                          |
| `target/ExecutorAfterDb.java` | 실행기 빈이 `dataSource` 에 의존하게 해 DB 보다 먼저 파괴되게                |
| `startup/StartupBreakdown`    | 레포 앱을 `BufferingApplicationStartup` 과 함께 띄워 단계 · 빈 시간을 찍는다 |

**정리** — 실험은 `build/deploy-lab/`(로그 · H2 · 푼 jar · CDS 아카이브)만 남긴다. 대상 앱은 실험이 끝날 때 내려간다.

```bash
rm -rf build/deploy-lab
```

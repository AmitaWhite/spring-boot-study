# notes/obs — 관측 비용 실험 (로그 · 메트릭 · 트레이싱)

[관측 비용 노트](../../../../../../../../docs/notes/observability/concept.md)의 실험 코드다.

이 코드만 별도 소스 세트 `src/obs`에 있다. 트레이싱(brave · micrometer-tracing · zipkin reporter)과 Prometheus 레지스트리를 쓰기 때문이다. 이 의존성들은 `build.gradle`의 `obsImplementation`에만 넣었다. 그래서 레포 앱(`DemoApplication`)의 클래스패스에는 들어가지 않는다. `src/obs` 폴더와 `build.gradle`의 "docs/notes/observability" 블록을 지우면 나머지는 그대로 동작한다.

```bash
./gradlew -q obsLab -Pscenario=log
./gradlew -q obsLab -Pscenario=metric \
  -Pargs='--ob.reps=3 --ob.conds=timer,timer-pct'
./gradlew -q obsLab -Pscenario=http -Pargs='--ob.conds=log2 --ob.reps=1'
```

| 시나리오 | 무엇을 보나                      | 조건                                                                                                                           | 노트 |
| -------- | -------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ | ---- |
| `log`    | 로그 한 줄 (1 · 4스레드)         | `off-param` `off-concat` `file-sync` `file-buf` `file-async` `file-async-dflt` `caller` `caller-async` `stdout-pipe`           | 3절  |
| `queue`  | 비동기 큐가 찰 때 · 종료 때      | `q256-dflt` `q256-thr0` `q256-never` `q8192-dflt` `stop-8192` `exit-8192`                                                      | 4절  |
| `err`    | 예외 로그                        | `ex-new` `ex-msg` `ex-stack`                                                                                                   | 5절  |
| `metric` | 메트릭 기록 · 찾기 (1 · 4스레드) | `counter` `timer` `timer-clock` `timer-lookup` `timer-hist` `timer-pct` `lookup-allowed` `lookup-denied`                       | 6절  |
| `card`   | 카디널리티 · 긁기                | `card-N` `card-N-h` `cap-N`                                                                                                    | 7절  |
| `trace`  | Observation · 스팬 · 샘플링      | `obs-noop` `obs-meter` `tr-never` `tr-never-nomdc` `tr-always` `tr-always-nomdc` `tr-always-x5` `tr-always-down`               | 8절  |
| `http`   | 실제 Spring Boot 앱에 부하       | `noobs` `noltt` `log2` `log2-null` `log2-async` `log2-async-dflt` `trace10-log2` `trace100-log2` `base-scrape` (+ 항상 `base`) | 9절  |
| `stall`  | 확인: 파일 `write`가 가끔 막히나 | `file` `null`                                                                                                                  | 9절  |

`-Pargs` 안에서는 줄을 바꿔도 된다(공백 · 줄바꿈으로 나눔). 목록 인자(`conds` · `conds4` · `pairs`)는 여러 번 주면 쉼표로 이어 붙는다.

자주 쓰는 인자 (`-Pargs='--ob.이름=값 ...'`):

| 인자                                   | 기본                               | 뜻                                                                                        |
| -------------------------------------- | ---------------------------------- | ----------------------------------------------------------------------------------------- |
| `--ob.reps`                            | 시나리오마다 다름                  | 라운드 수 (log · err · metric · trace 5, card · queue · stall 3, http 3)                  |
| `--ob.conds`                           | 모두                               | 1스레드 조건(쉼표). 주면 4스레드 조건은 빠진다                                            |
| `--ob.conds4`                          | 시나리오마다 다름                  | 4스레드 조건(쉼표, `none` 포함)                                                           |
| `--ob.pairs`                           | 시나리오마다 다름                  | 짝 비교 `a:b,c:d` (같은 라운드의 b − a)                                                   |
| `--ob.batches`                         | `10`                               | 마이크로 측정 묶음 수. 주면 ③에 묶음 평균(`nsMean`) · 느린 묶음 비율(`slowFrac`)도 찍는다 |
| `--ob.out`                             | `build/obs-runs/<시나리오>-<시각>` | 결과 폴더 (`runs.tsv` · `env.txt`)                                                        |
| `--ob.rate`                            | `5000`                             | http 열린 루프 속도(건/초). `0`이면 base 포화의 50%                                       |
| `--ob.warm` · `--ob.open` · `--ob.sat` | `20` · `20` · `6`                  | http 워밍업 · 열린 루프 · 포화 측정 초 (확인 실험은 워밍업 60)                            |

| 파일                                           | 하는 일                                                                                                         |
| ---------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| `ObsLab.java`                                  | 지휘자. 조건마다 자식 JVM을 띄우고, 라운드 순서를 섞고(고정 시드), 표 · 짝 비교를 출력                          |
| `common/Bench.java`                            | JMH 없이 작은 비용 재기: 미리 데우기 → 묶음 크기 → 워밍업 → 묶음 10개(`-Dob.batches`), 스레드 · 전체 할당과 CPU |
| `micro/Child.java`                             | 자식 JVM 입구. 결과를 stderr에 `KV` 한 줄로                                                                     |
| `micro/Logs.java`                              | logback을 코드로 설정 (Boot 3.5 기본 파일 패턴)                                                                 |
| `micro/LogConds.java`                          | 로그 · 예외 로그 조건                                                                                           |
| `micro/Queue.java`                             | 일부러 느린 어펜더 + 몰아치기 · 종료                                                                            |
| `micro/MetricConds.java` · `micro/Card.java`   | 메트릭 기록 · 카디널리티와 긁기 (Prometheus 레지스트리)                                                         |
| `micro/TraceConds.java`                        | Observation + Brave. 인코딩한 뒤 바이트만 세는 가짜 전송기                                                      |
| `micro/Stall.java`                             | 확인 실험: 초당 1만 줄을 30초, 줄마다 시간                                                                      |
| `http/ObsApp.java`                             | 대상 Spring Boot 앱 (`/orders/{id}` · `/stats`)                                                                 |
| `http/HttpLab.java`                            | 앱 띄우기 · 닫힌 루프 · 열린 루프 · 가짜 Zipkin · 요약                                                          |
| `src/obs/resources/obs-async-logback.xml`      | `log2-async` 조건의 logback 설정 (콘솔을 비동기로 감쌈, 버리지 않게)                                            |
| `src/obs/resources/obs-async-dflt-logback.xml` | `log2-async-dflt` 조건 (비동기, logback 기본값 그대로)                                                          |

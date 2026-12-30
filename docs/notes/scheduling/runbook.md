# 스케줄 작업이 겹칠 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-25 새벽(02:38 ~ 03:52)에 이 맥에서 얻은 출력이다. 시나리오마다 변형별로 실험을 3번 반복하고, 첫 번째 반복의 사건 줄과 반복마다 요약 줄을 찍는다. 요약 줄의 `1회:` · `2회:`는 반복 번호이고, 사건 줄의 `1회`는 작업의 회차다. `period`는 요약 줄의 스레드 이름 묶는 법을 고친 뒤 다시 돌린 출력이다. 검토 뒤에 더한 변형(`pool` [4], `twice` [7] · [8], `shutdown` [7] ~ [9])은 `--sched.only`로 따로 돌렸고, `zone` · `poollock`은 검토 뒤에 더한 시나리오다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 스케줄러 스레드 — pool](#-스케줄러-스레드--pool)
- [② 오래 걸린 회차 — period](#-오래-걸린-회차--period)
- [③ 예외 — error](#-예외--error)
- [④ 서버 둘 — twice](#-서버-둘--twice)
- [⑤ 금방 끝나는 작업 — atleast](#-금방-끝나는-작업--atleast)
- [⑥ 일하던 서버를 죽이면 — kill](#-일하던-서버를-죽이면--kill)
- [⑦ 배포 중 — shutdown](#-배포-중--shutdown)
- [⑧ cron의 시간대 — zone](#-cron의-시간대--zone)
- [⑨ GET_LOCK과 커넥션 풀 — poollock](#-get_lock과-커넥션-풀--poollock)
- [단서 — 확인한 것과 소스 · 추론](#단서--확인한-것과-소스--추론)
- [정리](#정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 이미지 `mysql:8.0`(이 노트는 8.0.46)을 쓴다. 이미 받아 둔 이미지만 쓴다(`--pull=never`). `pool` · `period` · `zone` · `error`는 Docker 없이 돈다.
- 새로 받은 의존성은 ShedLock(`net.javacrumbs.shedlock:shedlock-spring` · `shedlock-provider-jdbc-template` 7.13.0)뿐이고, 소스 세트 `sched`에만 들어간다. 둘이 `shedlock-core` · `shedlock-sql-support`를 끌어온다. JDBC(Hikari)와 MySQL 드라이버는 레포가 이미 쓰는 것이다. 받은 뒤의 실행은 모두 Gradle `--offline`으로 했다.
- 포트는 `127.0.0.1:18320`만 쓴다. 맥의 8080은 건드리지 않는다. 실험 대상 앱은 웹 서버가 없다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q schedLab -Pscenario=pool
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q schedLab ...`으로 적는다.

**`schedLab`이 하는 일**

1. DB가 필요한 시나리오(`twice` · `poollock` · `atleast` · `kill` · `shutdown`)면 컨테이너 `sched-lab-mysql`이 없을 때 띄운다. 데이터는 컨테이너 메모리(tmpfs)에 둔다. 이미 떠 있으면 다시 쓴다.
2. 머리에 날짜 · JDK · Boot · MySQL 버전을 찍는다.
3. 변형마다 실험 대상 앱(`SchedApp`)을 `java` 자식 프로세스로 띄운다. 서버 둘은 프로세스 둘이다. DB 시나리오는 반복마다 표를 지우고 다시 만든다.
4. 앱이 찍은 사건 줄(`EV|…`)을 모아 기준 시각부터의 ms로 찍는다. 신호는 `Process.destroy()`(SIGTERM) · `destroyForcibly()`(SIGKILL)로 보낸다. 끝나면 남은 자식 프로세스를 모두 강제로 끝낸다.

앱 출력 전체는 `build/sched-lab/<시나리오>/v<변형 번호>-<반복>-<서버>.log`에 남는다. 스택 트레이스 · 빈 생성 로그는 여기서 본다.

**출력 읽는 법**

사건 줄은 왼쪽부터 기준 시각부터의 ms · 스레드 이름 · 서버(서버가 둘일 때만, `A` · `B`) · 작업 이름 · 회차 · 무슨 일이다.

```text
      1031ms  scheduling-2        B        2회  실행
       221ms  scheduling-1        A  tick     1회  락 잡음 (GET_LOCK, conn=729)
```

첫 줄은 `pool`의 작업 `B`, 둘째 줄은 `twice`의 서버 `A`가 돌린 작업 `tick`이다.

- 기준 시각은 시나리오마다 다르다. `pool` · `period` · `error`는 컨텍스트가 뜬 순간, `twice` · `atleast`는 cron이 가리킨 초, `kill`은 SIGKILL, `shutdown`은 SIGTERM이다.
- `(가상)`은 가상 스레드다. `셧다운 훅`은 JVM의 `SpringApplicationShutdownHook` 스레드다.
- 화면 폭(80칸)에 맞추려고 긴 줄은 ` · ` 경계에서 접었다. 내용은 그대로다.

## 명령과 옵션

```bash
./gradlew -q schedLab -Pscenario=pool
./gradlew -q schedLab -Pscenario=period
./gradlew -q schedLab -Pscenario=zone
./gradlew -q schedLab -Pscenario=error
./gradlew -q schedLab -Pscenario=twice
./gradlew -q schedLab -Pscenario=poollock
./gradlew -q schedLab -Pscenario=atleast
./gradlew -q schedLab -Pscenario=kill
./gradlew -q schedLab -Pscenario=shutdown
```

옵션은 `--sched.이름=값`을 `-Pargs='...'` 안에 띄어쓰기로 넣는다.

```bash
./gradlew -q schedLab -Pscenario=twice -Pargs='--sched.reps=1 --sched.only=5'
./gradlew -q schedLab -Pscenario=shutdown \
  -Pargs='--sched.only=3 --sched.beans=true'
```

| 옵션            | 기본값  | 쓰는 곳                                                                         |
| --------------- | ------- | ------------------------------------------------------------------------------- |
| `--sched.reps`  | 3       | 변형마다 반복 횟수                                                              |
| `--sched.only`  | (모두)  | 변형 하나만. 번호는 출력의 `## [번호]`                                          |
| `--sched.beans` | (안 줌) | `shutdown`: 앱 로그에 빈 생성 순서를 남긴다(`DefaultListableBeanFactory` DEBUG) |

`--sched.only`가 없으면 변형을 모두 돈다. `pool`은 [1] ~ [4], `twice`는 [1] ~ [8], `shutdown`은 [1] ~ [9]다. 이 런북의 출력은 처음 만든 변형과 검토 뒤 더한 변형을 따로 돌린 것이다.

시나리오와 파일은 [`src/sched` README](../../../src/sched/java/com/example/demo/notes/sched/README.md)에 있다.

## ① 스케줄러 스레드 — pool

concept 2절. 작업 A(5초)와 B(바로 끝)를 한 앱에 걸고 처음 5.9초를 본다. 요약 줄의 `[…]`는 B가 돈 시각(ms)이다.

```text
# schedLab pool · 2026-12-25 02:38:42 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회

작업 A: @Scheduled(fixedDelay = 1000), 한 번에 5초 ·
    작업 B: @Scheduled(fixedDelay = 1000), 바로 끝남
처음 5900ms 동안의 사건. 시각은 컨텍스트가 뜬 순간(스케줄 등록 직전)부터

## [1] 기본 (설정 없음)
   scheduler=ThreadPoolTaskScheduler corePoolSize=1 prefix=scheduling-
        21ms  scheduling-1        A        1회  시작
      5032ms  scheduling-1        A        1회  끝
      5034ms  scheduling-1        B        1회  실행
   1회: B 실행 1번 [5034] · 스레드 [scheduling-1]
   2회: B 실행 1번 [5029] · 스레드 [scheduling-1]
   3회: B 실행 1번 [5033] · 스레드 [scheduling-1]

## [2] pool.size=2 (--spring.task.scheduling.pool.size=2)
   scheduler=ThreadPoolTaskScheduler corePoolSize=2 prefix=scheduling-
        15ms  scheduling-2        B        1회  실행
        15ms  scheduling-1        A        1회  시작
      1031ms  scheduling-2        B        2회  실행
      2038ms  scheduling-2        B        3회  실행
      3047ms  scheduling-2        B        4회  실행
      4056ms  scheduling-2        B        5회  실행
      5023ms  scheduling-1        A        1회  끝
      5060ms  scheduling-2        B        6회  실행
   1회: B 실행 6번 [15, 1031, 2038, 3047, 4056, 5060] ·
       스레드 [scheduling-1, scheduling-2]
   2회: B 실행 6번 [15, 1032, 2037, 3045, 4055, 5064] ·
       스레드 [scheduling-1, scheduling-2]
   3회: B 실행 6번 [17, 1025, 2028, 3038, 4041, 5049] ·
       스레드 [scheduling-1, scheduling-2]

## [3] 가상 스레드 (--spring.threads.virtual.enabled=true)
   scheduler=SimpleAsyncTaskScheduler
        18ms  scheduling-1(가상)  A        1회  시작
      5035ms  scheduling-1(가상)  A        1회  끝
      5036ms  scheduling-1(가상)  B        1회  실행
   1회: B 실행 1번 [5036] · 스레드 [scheduling-1(가상)]
   2회: B 실행 1번 [5029] · 스레드 [scheduling-1(가상)]
   3회: B 실행 1번 [5033] · 스레드 [scheduling-1(가상)]
```

[4]는 이름이 비슷한 `@Async` 실행기 설정이다(03:51, `--sched.only=4`).

```bash
./gradlew -q schedLab -Pscenario=pool -Pargs='--sched.only=4'
```

```text
## [4] execution.pool.core-size=2 (--spring.task.execution.pool.core-size=2)
   scheduler=ThreadPoolTaskScheduler corePoolSize=1 prefix=scheduling-
        14ms  scheduling-1        A        1회  시작
      5024ms  scheduling-1        A        1회  끝
      5026ms  scheduling-1        B        1회  실행
   1회: B 실행 1번 [5026] · 스레드 [scheduling-1]
   2회: B 실행 1번 [5025] · 스레드 [scheduling-1]
   3회: B 실행 1번 [5029] · 스레드 [scheduling-1]
```

## ② 오래 걸린 회차 — period

concept 3절. 3초 걸리는 작업을 "1초마다" 걸고 10초(밀림 변형은 12초)를 본다. 사건 줄은 1회만, 요약 줄의 `스레드 [scheduling-N] 2개`는 번호를 N으로 묶은 이름과 서로 다른 스레드 수다. `같이 도는 수`는 회차가 시작할 때 같은 메서드가 몇 개 돌고 있었나(자기 포함)다.

```text
# schedLab period · 2026-12-25 03:01:08 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회

작업: 한 번에 3초(Thread.sleep). 1초마다 = fixedRate = 1000 ·
    fixedDelay = 1000 · cron "* * * * * *"
스케줄러 스레드 4개(spring.task.scheduling.pool.size=4). @Async ·
    가상 스레드 줄은 그 설정만 준다
시각은 컨텍스트가 뜬 순간부터. '같이' = 그 회차가 시작할 때 같은 메서드가 몇 개
    돌고 있었나(자기 포함)

## [1] fixedRate
   scheduler=ThreadPoolTaskScheduler corePoolSize=4 prefix=scheduling-
        17ms  scheduling-1        rate     1회  시작 (같이 도는 수 1)
      3027ms  scheduling-1        rate     2회  시작 (같이 도는 수 1)
      6037ms  scheduling-2        rate     3회  시작 (같이 도는 수 1)
      9042ms  scheduling-1        rate     4회  시작 (같이 도는 수 1)
   1회: 10초 안에 시작 4번 · 시작 간격(ms) [3010, 3010, 3005] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   2회: 10초 안에 시작 4번 · 시작 간격(ms) [3012, 3010, 3005] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   3회: 10초 안에 시작 4번 · 시작 간격(ms) [3018, 3005, 3009] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개

## [2] fixedDelay
   scheduler=ThreadPoolTaskScheduler corePoolSize=4 prefix=scheduling-
        16ms  scheduling-1        delay    1회  시작 (같이 도는 수 1)
      4039ms  scheduling-1        delay    2회  시작 (같이 도는 수 1)
      8053ms  scheduling-2        delay    3회  시작 (같이 도는 수 1)
   1회: 10초 안에 시작 3번 · 시작 간격(ms) [4023, 4014] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   2회: 10초 안에 시작 3번 · 시작 간격(ms) [4022, 4015] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   3회: 10초 안에 시작 3번 · 시작 간격(ms) [4015, 4011] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개

## [3] cron
   scheduler=ThreadPoolTaskScheduler corePoolSize=4 prefix=scheduling-
       601ms  scheduling-1        cron     1회  시작 (같이 도는 수 1)
      4585ms  scheduling-2        cron     2회  시작 (같이 도는 수 1)
      8587ms  scheduling-1        cron     3회  시작 (같이 도는 수 1)
   1회: 10초 안에 시작 3번 · 시작 간격(ms) [3984, 4002] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   2회: 10초 안에 시작 3번 · 시작 간격(ms) [3983, 4003] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개
   3회: 10초 안에 시작 3번 · 시작 간격(ms) [3985, 3999] · 같이 최대 1 ·
       스레드 [scheduling-N] 2개

## [4] fixedRate+@Async
   scheduler=ThreadPoolTaskScheduler corePoolSize=1 prefix=scheduling-
        18ms  task-1              async    1회  시작 (같이 도는 수 1)
      1021ms  task-2              async    2회  시작 (같이 도는 수 2)
      2021ms  task-3              async    3회  시작 (같이 도는 수 3)
      3019ms  task-4              async    4회  시작 (같이 도는 수 4)
      4021ms  task-5              async    5회  시작 (같이 도는 수 4)
      5021ms  task-6              async    6회  시작 (같이 도는 수 4)
      6012ms  task-7              async    7회  시작 (같이 도는 수 4)
      7012ms  task-8              async    8회  시작 (같이 도는 수 4)
      8012ms  task-1              async    9회  시작 (같이 도는 수 4)
      9020ms  task-7              async   10회  시작 (같이 도는 수 3)
   1회: 10초 안에 시작 10번 · 시작 간격(ms) [1003, 1000, 998, 1002, 1000, 991,
       1000, 1000, 1008] · 같이 최대 4 · 스레드 [task-N] 8개
   2회: 10초 안에 시작 10번 · 시작 간격(ms) [996, 1001, 995, 1007, 998, 998,
       1004, 995, 997] · 같이 최대 4 · 스레드 [task-N] 8개
   3회: 10초 안에 시작 10번 · 시작 간격(ms) [995, 1000, 997, 1002, 1001, 1003,
       996, 1008, 992] · 같이 최대 4 · 스레드 [task-N] 8개

## [5] fixedRate+가상 스레드
   scheduler=SimpleAsyncTaskScheduler
        18ms  scheduling-2(가상)  rate     1회  시작 (같이 도는 수 1)
      1011ms  scheduling-3(가상)  rate     2회  시작 (같이 도는 수 2)
      2014ms  scheduling-4(가상)  rate     3회  시작 (같이 도는 수 3)
      3015ms  scheduling-5(가상)  rate     4회  시작 (같이 도는 수 4)
      4017ms  scheduling-6(가상)  rate     5회  시작 (같이 도는 수 3)
      5018ms  scheduling-7(가상)  rate     6회  시작 (같이 도는 수 3)
      6013ms  scheduling-8(가상)  rate     7회  시작 (같이 도는 수 4)
      7011ms  scheduling-9(가상)  rate     8회  시작 (같이 도는 수 4)
      8016ms  scheduling-10(가상) rate     9회  시작 (같이 도는 수 4)
      9010ms  scheduling-11(가상) rate    10회  시작 (같이 도는 수 4)
   1회: 10초 안에 시작 10번 · 시작 간격(ms) [993, 1003, 1001, 1002, 1001, 995,
       998, 1005, 994] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개
   2회: 10초 안에 시작 10번 · 시작 간격(ms) [1000, 998, 998, 995, 1004, 1003,
       998, 997, 1002] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개
   3회: 10초 안에 시작 10번 · 시작 간격(ms) [994, 999, 998, 1004, 1004, 995,
       1004, 995, 1005] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개

## [6] cron+가상 스레드
   scheduler=SimpleAsyncTaskScheduler
       706ms  scheduling-2(가상)  cron     1회  시작 (같이 도는 수 1)
      1691ms  scheduling-3(가상)  cron     2회  시작 (같이 도는 수 2)
      2691ms  scheduling-4(가상)  cron     3회  시작 (같이 도는 수 3)
      3691ms  scheduling-5(가상)  cron     4회  시작 (같이 도는 수 4)
      4689ms  scheduling-6(가상)  cron     5회  시작 (같이 도는 수 4)
      5690ms  scheduling-7(가상)  cron     6회  시작 (같이 도는 수 4)
      6691ms  scheduling-8(가상)  cron     7회  시작 (같이 도는 수 4)
      7691ms  scheduling-9(가상)  cron     8회  시작 (같이 도는 수 3)
      8691ms  scheduling-10(가상) cron     9회  시작 (같이 도는 수 3)
      9691ms  scheduling-11(가상) cron    10회  시작 (같이 도는 수 4)
   1회: 10초 안에 시작 10번 · 시작 간격(ms) [985, 1000, 1000, 998, 1001, 1001,
       1000, 1000, 1000] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개
   2회: 10초 안에 시작 10번 · 시작 간격(ms) [987, 999, 1001, 999, 1001, 999,
       1001, 1002, 997] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개
   3회: 10초 안에 시작 10번 · 시작 간격(ms) [987, 999, 1001, 1000, 996, 1004,
       992, 1008, 1000] · 같이 최대 4 · 스레드 [scheduling-N(가상)] 10개

## [7] fixedDelay+가상 스레드
   scheduler=SimpleAsyncTaskScheduler
        18ms  scheduling-1(가상)  delay    1회  시작 (같이 도는 수 1)
      4043ms  scheduling-1(가상)  delay    2회  시작 (같이 도는 수 1)
      8064ms  scheduling-1(가상)  delay    3회  시작 (같이 도는 수 1)
   1회: 10초 안에 시작 3번 · 시작 간격(ms) [4025, 4021] · 같이 최대 1 ·
       스레드 [scheduling-N(가상)] 1개
   2회: 10초 안에 시작 3번 · 시작 간격(ms) [4020, 4014] · 같이 최대 1 ·
       스레드 [scheduling-N(가상)] 1개
   3회: 10초 안에 시작 3번 · 시작 간격(ms) [4022, 4019] · 같이 최대 1 ·
       스레드 [scheduling-N(가상)] 1개

## [8] fixedRate 밀림(처음 3회만 3초)
   scheduler=ThreadPoolTaskScheduler corePoolSize=4 prefix=scheduling-
        15ms  scheduling-1        burst    1회  시작 (같이 도는 수 1)
      3030ms  scheduling-1        burst    2회  시작 (같이 도는 수 1)
      6041ms  scheduling-2        burst    3회  시작 (같이 도는 수 1)
      9049ms  scheduling-1        burst    4회  시작 (같이 도는 수 1)
      9160ms  scheduling-1        burst    5회  시작 (같이 도는 수 1)
      9266ms  scheduling-1        burst    6회  시작 (같이 도는 수 1)
      9376ms  scheduling-1        burst    7회  시작 (같이 도는 수 1)
      9482ms  scheduling-1        burst    8회  시작 (같이 도는 수 1)
      9592ms  scheduling-1        burst    9회  시작 (같이 도는 수 1)
      9699ms  scheduling-1        burst   10회  시작 (같이 도는 수 1)
     10019ms  scheduling-1        burst   11회  시작 (같이 도는 수 1)
     11015ms  scheduling-1        burst   12회  시작 (같이 도는 수 1)
   1회: 12초 안에 시작 12번 · 시작 간격(ms) [3015, 3011, 3008, 111, 106, 110,
       106, 110, 107, 320, 996] · 같이 최대 1 · 스레드 [scheduling-N] 2개
   2회: 12초 안에 시작 12번 · 시작 간격(ms) [3012, 3004, 3008, 109, 108, 108,
       104, 105, 108, 334, 1005] · 같이 최대 1 · 스레드 [scheduling-N] 2개
   3회: 12초 안에 시작 12번 · 시작 간격(ms) [3017, 3007, 3005, 108, 103, 108,
       105, 108, 109, 327, 998] · 같이 최대 1 · 스레드 [scheduling-N] 2개
```

## ③ 예외 — error

concept 4절. 1초마다 도는 작업이 홀수 회차에 예외를 던진다. 4회가 끝날 때까지 보고, 앱 로그(사건 줄 제외)의 줄 수를 센다. `스택 트레이스 줄`은 탭 + `at `, 탭 + `... `, `java.`(예외 이름 줄), `Caused by`로 시작하는 줄이다.

```text
# schedLab error · 2026-12-25 02:44:36 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회

작업: @Scheduled(fixedRate = 1000), 홀수 회차에 IllegalStateException

## [1] 기본 (설정 없음)
        15ms  scheduling-1        정산     1회  시작
      1016ms  scheduling-1        정산     2회  시작
      1017ms  scheduling-1        정산     2회  끝
      2011ms  scheduling-1        정산     3회  시작
      3020ms  scheduling-1        정산     4회  시작
      3020ms  scheduling-1        정산     4회  끝
   첫 ERROR 줄(로그 그대로, 시각 · pid 뒤를 줄임):
     ERROR 81668 --- [ scheduling-1] o.s.s.s.TaskUtils$LoggingErrorHandler :
         Unexpected error occurred in scheduled task
     
     java.lang.IllegalStateException: 정산 1회 실패: 거래처 응답 없음
         at com.example.demo.notes.sched.app.ErrorJobs.settle(ErrorJobs.jav…
   1회: 앱 로그 41줄 · ERROR 2줄 · WARN 0줄 · 스택 트레이스 줄 32줄 ·
       4회까지 시작 4번
   2회: 앱 로그 41줄 · ERROR 2줄 · WARN 0줄 · 스택 트레이스 줄 32줄 ·
       4회까지 시작 4번
   3회: 앱 로그 41줄 · ERROR 2줄 · WARN 0줄 · 스택 트레이스 줄 32줄 ·
       4회까지 시작 4번

## [2] ErrorHandler (스케줄러에 ErrorHandler)
        14ms  scheduling-1        정산     1회  시작
        21ms  scheduling-1        핸들러   1회  실패 IllegalStateException: 정산
                                                1회 실패: 거래처 응답 없음
      1017ms  scheduling-1        정산     2회  시작
      1017ms  scheduling-1        정산     2회  끝
      2019ms  scheduling-1        정산     3회  시작
      2020ms  scheduling-1        핸들러   2회  실패 IllegalStateException: 정산
                                                3회 실패: 거래처 응답 없음
      3014ms  scheduling-1        정산     4회  시작
      3014ms  scheduling-1        정산     4회  끝
   1회: 앱 로그 3줄 · ERROR 0줄 · WARN 0줄 · 스택 트레이스 줄 0줄 ·
       4회까지 시작 4번
   2회: 앱 로그 3줄 · ERROR 0줄 · WARN 0줄 · 스택 트레이스 줄 0줄 ·
       4회까지 시작 4번
   3회: 앱 로그 3줄 · ERROR 0줄 · WARN 0줄 · 스택 트레이스 줄 0줄 ·
       4회까지 시작 4번
```

## ④ 서버 둘 — twice

concept 5 · 5-1절. 서버 A · B(프로세스 둘)가 같은 cron(8초 뒤의 한 초)으로 정산을 한 번 돈다. 회마다 `orders` 100행(`settled = 0`)과 빈 `payout` · `shedlock`을 다시 만든다. 요약 줄의 "두 번 지급된 주문"은 `payout`에 두 행 이상 있는 `order_id` 수다.

```text
# schedLab twice · 2026-12-25 02:45:04 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

일: 정산 — 안 끝난 주문 100건, 한 건 = 트랜잭션 하나(지급 INSERT + 주문 UPDATE)
    + 20ms
서버 A · B = 같은 jar 의 java 프로세스 둘. 둘 다 같은 cron(같은 초 하나).
    시각은 그 초부터

## [1] 막지 않음
         8ms  scheduling-1        A  tick     1회  깨어남 lock=none
         8ms  scheduling-1        B  tick     1회  깨어남 lock=none
       262ms  scheduling-1        A  정산     1회  읽음 100건
       264ms  scheduling-1        B  정산     1회  읽음 100건
      1904ms  scheduling-1        B  정산     1회  50건째
      1938ms  scheduling-1        A  정산     1회  50건째
      3534ms  scheduling-1        B  정산     1회  끝 100건
      3563ms  scheduling-1        A  정산     1회  끝 100건
   1회: 지급 행 200 (A 100 · B 100) · 주문 100건 · 두 번 지급된 주문 100건 ·
       안 끝난 주문 0
   2회: 지급 행 200 (A 100 · B 100) · 주문 100건 · 두 번 지급된 주문 100건 ·
       안 끝난 주문 0
   3회: 지급 행 200 (A 100 · B 100) · 주문 100건 · 두 번 지급된 주문 100건 ·
       안 끝난 주문 0

## [2] GET_LOCK
        12ms  scheduling-1        A  tick     1회  깨어남 lock=getlock
        12ms  scheduling-1        B  tick     1회  깨어남 lock=getlock
       221ms  scheduling-1        A  tick     1회  락 잡음 (GET_LOCK, conn=729)
       222ms  scheduling-1        B  tick     1회  건너뜀 (GET_LOCK=0, conn=730)
       245ms  scheduling-1        A  정산     1회  읽음 100건
      1893ms  scheduling-1        A  정산     1회  50건째
      3596ms  scheduling-1        A  정산     1회  끝 100건
      3600ms  scheduling-1        A  tick     1회  락 놓음
   1회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 0 · B 100) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

## [3] SKIP LOCKED
        14ms  scheduling-1        A  tick     1회  깨어남 lock=skiplocked
        14ms  scheduling-1        B  tick     1회  깨어남 lock=skiplocked
       244ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 1~10)
                                                   conn=771
       244ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 11~20)
                                                   conn=772
       580ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 21~30)
                                                   conn=772
       583ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 31~40)
                                                   conn=771
       868ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 41~50)
                                                   conn=772
       871ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 51~60)
                                                   conn=771
      1171ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 61~70)
                                                   conn=771
      1171ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 71~80)
                                                   conn=772
      1484ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 81~90)
                                                   conn=772
      1490ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 91~100)
                                                   conn=771
      1767ms  scheduling-1        B  정산     1회  50건째
      1771ms  scheduling-1        B  정산     1회  끝 50건
      1798ms  scheduling-1        A  정산     1회  50건째
      1802ms  scheduling-1        A  정산     1회  끝 50건
   1회: 지급 행 100 (A 50 · B 50) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 50 · B 50) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 50 · B 50) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

## [4] ShedLock
   A: ShedLock dbTime=true
   B: ShedLock dbTime=true
        19ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
        19ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       270ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       281ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
       300ms  scheduling-1        A  정산     1회  읽음 100건
      1935ms  scheduling-1        A  정산     1회  50건째
      3591ms  scheduling-1        A  정산     1회  끝 100건
   1회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 0 · B 100) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

## [5] ShedLock 앱 시계 · B 시계 +60초 · B 0.3초 늦게
   A: ShedLock dbTime=false
   B: ShedLock 시계를 60000ms 옮김
   B: ShedLock dbTime=false
        16ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
       283ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       295ms  scheduling-1        A  정산     1회  읽음 100건
       321ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       695ms  scheduling-1        B  tick     1회  락 잡음 (ShedLock)
       710ms  scheduling-1        B  정산     1회  읽음 87건
      1896ms  scheduling-1        A  정산     1회  50건째
      2343ms  scheduling-1        B  정산     1회  50건째
      3479ms  scheduling-1        A  정산     1회  끝 100건
      3504ms  scheduling-1        B  정산     1회  끝 87건
   1회: 지급 행 187 (A 100 · B 87) · 주문 100건 · 두 번 지급된 주문 87건 ·
       안 끝난 주문 0
   2회: 지급 행 190 (A 100 · B 90) · 주문 100건 · 두 번 지급된 주문 90건 ·
       안 끝난 주문 0
   3회: 지급 행 187 (A 100 · B 87) · 주문 100건 · 두 번 지급된 주문 87건 ·
       안 끝난 주문 0

## [6] ShedLock DB 시계 · B 시계 +60초 · B 0.3초 늦게
   A: ShedLock dbTime=true
   B: ShedLock 시계를 60000ms 옮김
   B: ShedLock dbTime=true
        18ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
       291ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       318ms  scheduling-1        A  정산     1회  읽음 100건
       321ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       546ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
      1945ms  scheduling-1        A  정산     1회  50건째
      3644ms  scheduling-1        A  정산     1회  끝 100건
   1회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 100 · B 0) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

# cron 은 JVM 기본 시간대(Asia/Seoul)의 벽시계로 읽힌다
```

[7] · [8]은 concept 5-3절의 상태 조건(`UPDATE … WHERE id = ? AND settled = 0`, 1행이 바뀌었을 때만 지급)을 켠 것이다(`--sched.guard=true`). 03:51 ~ 03:52, `--sched.only=7` · `8`로 따로. 요약 줄의 "이미 끝난 주문 N건은 지급 안 함"은 0행이 바뀌어 건너뛴 수다.

```text
## [7] 막지 않음 + 상태 조건
        17ms  scheduling-1        A  tick     1회  깨어남 lock=none
        17ms  scheduling-1        B  tick     1회  깨어남 lock=none
       258ms  scheduling-1        B  정산     1회  읽음 100건
       264ms  scheduling-1        A  정산     1회  읽음 100건
      1838ms  scheduling-1        B  정산     1회  50건째
      1844ms  scheduling-1        A  정산     1회  50건째
      3540ms  scheduling-1        A  정산     1회  끝 100건 (이미 끝난 주문
                                                   61건은 지급 안 함)
      3540ms  scheduling-1        B  정산     1회  끝 100건 (이미 끝난 주문
                                                   39건은 지급 안 함)
   1회: 지급 행 100 (A 39 · B 61) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 50 · B 50) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 49 · B 51) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

# cron 은 JVM 기본 시간대(Asia/Seoul)의 벽시계로 읽힌다
```

```text
## [8] ShedLock 앱 시계 · B 시계 +60초 · B 0.3초 늦게 + 상태 조건
   A: ShedLock dbTime=false
   B: ShedLock 시계를 60000ms 옮김
   B: ShedLock dbTime=false
        13ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
       293ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       314ms  scheduling-1        A  정산     1회  읽음 100건
       320ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       669ms  scheduling-1        B  tick     1회  락 잡음 (ShedLock)
       682ms  scheduling-1        B  정산     1회  읽음 88건
      1894ms  scheduling-1        A  정산     1회  50건째
      2290ms  scheduling-1        B  정산     1회  50건째
      3495ms  scheduling-1        A  정산     1회  끝 100건 (이미 끝난 주문
                                                   41건은 지급 안 함)
      3496ms  scheduling-1        B  정산     1회  끝 88건 (이미 끝난 주문
                                                   47건은 지급 안 함)
   1회: 지급 행 100 (A 59 · B 41) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   2회: 지급 행 100 (A 64 · B 36) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0
   3회: 지급 행 100 (A 63 · B 37) · 주문 100건 · 두 번 지급된 주문 0건 ·
       안 끝난 주문 0

# cron 은 JVM 기본 시간대(Asia/Seoul)의 벽시계로 읽힌다
```

## ⑤ 금방 끝나는 작업 — atleast

concept 5-2절. 같은 cron으로 "오늘 보고서 한 행 넣기"(`INSERT` + 50ms)를 돌리고, B만 0.5초 늦게 깨운다. 마지막 변형은 락 없이 `report(day)`에 `UNIQUE`를 걸고 `INSERT IGNORE`로 넣는다.

```text
# schedLab atleast · 2026-12-25 02:48:31 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

일: 보고 — INSERT INTO report(day, ...) VALUES (CURDATE(), ...) 한 행,
    그 뒤 50ms
B 는 cron 시각보다 500ms 늦게 깨어난다(--sched.skewMs=500). 시각은 cron 이
    가리킨 초부터

## [1] 막지 않음
        19ms  scheduling-1        A  tick     1회  깨어남 lock=none
       255ms  scheduling-1        A  보고     1회  넣음 1행
       525ms  scheduling-1        B  tick     1회  깨어남 lock=none
       775ms  scheduling-1        B  보고     1회  넣음 1행
   1회: 보고 행 2 (A 1 · B 1)
   2회: 보고 행 2 (A 1 · B 1)
   3회: 보고 행 2 (A 1 · B 1)

## [2] GET_LOCK
        19ms  scheduling-1        A  tick     1회  깨어남 lock=getlock
       211ms  scheduling-1        A  tick     1회  락 잡음 (GET_LOCK, conn=974)
       298ms  scheduling-1        A  보고     1회  넣음 1행
       299ms  scheduling-1        A  tick     1회  락 놓음
       524ms  scheduling-1        B  tick     1회  깨어남 lock=getlock
       712ms  scheduling-1        B  tick     1회  락 잡음 (GET_LOCK, conn=977)
       798ms  scheduling-1        B  보고     1회  넣음 1행
       799ms  scheduling-1        B  tick     1회  락 놓음
   1회: 보고 행 2 (A 1 · B 1)
   2회: 보고 행 2 (A 1 · B 1)
   3회: 보고 행 2 (A 1 · B 1)

## [3] ShedLock lockAtLeastFor=0s
   A: ShedLock dbTime=true
   B: ShedLock dbTime=true
        20ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
       244ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       303ms  scheduling-1        A  보고     1회  넣음 1행
       525ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       752ms  scheduling-1        B  tick     1회  락 잡음 (ShedLock)
       807ms  scheduling-1        B  보고     1회  넣음 1행
   1회: 보고 행 2 (A 1 · B 1)
   2회: 보고 행 2 (A 1 · B 1)
   3회: 보고 행 2 (A 1 · B 1)

## [4] ShedLock lockAtLeastFor=5s
   A: ShedLock dbTime=true
   B: ShedLock dbTime=true
        16ms  scheduling-1        A  tick     1회  깨어남 lock=shedlock
       227ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       289ms  scheduling-1        A  보고     1회  넣음 1행
       523ms  scheduling-1        B  tick     1회  깨어남 lock=shedlock
       744ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
   1회: 보고 행 1 (A 1 · B 0)
   2회: 보고 행 1 (A 1 · B 0)
   3회: 보고 행 1 (A 1 · B 0)

## [5] 막지 않음 + UNIQUE(day)
        17ms  scheduling-1        A  tick     1회  깨어남 lock=none
       247ms  scheduling-1        A  보고     1회  넣음 1행
       524ms  scheduling-1        B  tick     1회  깨어남 lock=none
       766ms  scheduling-1        B  보고     1회  넣음 0행
   1회: 보고 행 1 (A 1 · B 0)
   2회: 보고 행 1 (A 1 · B 0)
   3회: 보고 행 1 (A 1 · B 0)

# cron 은 JVM 기본 시간대(Asia/Seoul)의 벽시계로 읽힌다
```

## ⑥ 일하던 서버를 죽이면 — kill

concept 6절. 두 서버가 매초 정산을 시도한다(한 건 50ms). 일하던 서버가 N건째를 찍으면 SIGKILL을 보내고, 10ms마다 다음을 확인한다.

- 연결 정리: `information_schema.processlist`에서 죽은 서버의 연결 id(사건 줄의 `conn=`)가 사라진 시각
- 락 풀림: `GET_LOCK`은 `IS_FREE_LOCK('job') = 1`, ShedLock은 `shedlock.lock_until <= UTC_TIMESTAMP(3)`
- 이어 받음: 남은 서버가 SIGKILL 뒤 처음 락을 잡거나 묶음을 잠근 사건

남은 서버의 연속된 "건너뜀"은 처음과 끝만 찍고 나머지는 `… 건너뜀 N번 더`로 줄였다.

```text
# schedLab kill · 2026-12-25 02:50:48 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

일: 정산 — 주문 100건, 한 건 = 트랜잭션 하나 + 50ms. 두 서버 모두 cron
    "* * * * * *"
일하던 서버가 N건째를 찍으면 SIGKILL. 시각은 SIGKILL 을 보낸 순간부터(음수는 그
    전)

## [1] GET_LOCK — 30건째에서 죽임
   죽인 서버 B · 그 서버의 MySQL 연결 [1109]
     -1156ms  scheduling-1        A  tick     2회  건너뜀 (GET_LOCK=0,
                                                   conn=1108)
      -159ms  scheduling-1        A  tick     3회  건너뜀 (GET_LOCK=0,
                                                   conn=1108)
         0ms  ── SIGKILL ──
       843ms  scheduling-1        A  tick     4회  락 잡음 (GET_LOCK, conn=1108)
       855ms  scheduling-1        A  정산     4회  읽음 70건
      5386ms  scheduling-1        A  정산     4회  끝 70건
   1회: 죽인 서버 B · 연결 정리 +17ms · 락 풀림 +17ms ·
       남은 서버가 이어 받음 +843ms · 지급 행 100 (B 30 · A 70) ·
       두 번 지급 0 · 안 끝난 주문 0
   2회: 죽인 서버 B · 연결 정리 +23ms · 락 풀림 +23ms ·
       남은 서버가 이어 받음 +837ms · 지급 행 100 (B 30 · A 70) ·
       두 번 지급 0 · 안 끝난 주문 0
   3회: 죽인 서버 B · 연결 정리 +22ms · 락 풀림 +22ms ·
       남은 서버가 이어 받음 +859ms · 지급 행 100 (B 30 · A 70) ·
       두 번 지급 0 · 안 끝난 주문 0

## [2] SKIP LOCKED — 20건째에서 죽임
   죽인 서버 A · 그 서버의 MySQL 연결 [1397]
     -1285ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 1~10)
                                                   conn=1397
     -1285ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 11~20)
                                                   conn=1396
      -634ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 31~40)
                                                   conn=1397
      -634ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 21~30)
                                                   conn=1396
        -4ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 51~60)
                                                   conn=1397
        -4ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 41~50)
                                                   conn=1396
         0ms  ── SIGKILL ──
       620ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 51~60)
                                                   conn=1396
      1253ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 61~70)
                                                   conn=1396
      1875ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 71~80)
                                                   conn=1396
      2500ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 81~90)
                                                   conn=1396
      3103ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 91~100)
                                                   conn=1396
      3708ms  scheduling-1        B  정산     1회  끝 80건
   1회: 죽인 서버 A · 연결 정리 +20ms · 락 풀림 (행 락, 연결과 함께) ·
       남은 서버가 이어 받음 +620ms · 지급 행 100 (A 20 · B 80) ·
       두 번 지급 0 · 안 끝난 주문 0
   2회: 죽인 서버 A · 연결 정리 +19ms · 락 풀림 (행 락, 연결과 함께) ·
       남은 서버가 이어 받음 +609ms · 지급 행 100 (A 20 · B 80) ·
       두 번 지급 0 · 안 끝난 주문 0
   3회: 죽인 서버 A · 연결 정리 +20ms · 락 풀림 (행 락, 연결과 함께) ·
       남은 서버가 이어 받음 +619ms · 지급 행 100 (A 20 · B 80) ·
       두 번 지급 0 · 안 끝난 주문 0

## [3] ShedLock lockAtMostFor=30s — 30건째에서 죽임
   죽인 서버 A · 그 서버의 MySQL 연결 [] · 죽이기 직전 lock_until 까지 28043ms
     -1216ms  scheduling-1        B  tick     2회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
      -217ms  scheduling-1        B  tick     3회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
         0ms  ── SIGKILL ──
       784ms  scheduling-1        B  tick     4회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
              … 건너뜀 26번 더
     27784ms  scheduling-1        B  tick    31회  건너뜀 (ShedLock 이 잠겨
                                                   있음)
     28789ms  scheduling-1        B  tick    32회  락 잡음 (ShedLock)
     28820ms  scheduling-1        B  정산    32회  읽음 70건
     33329ms  scheduling-1        B  정산    32회  끝 70건
   1회: 죽인 서버 A · 락 풀림 +28032ms · 남은 서버가 이어 받음 +28789ms ·
       지급 행 100 (A 30 · B 70) · 두 번 지급 0 · 안 끝난 주문 0
   2회: 죽인 서버 A · 락 풀림 +28063ms · 남은 서버가 이어 받음 +28840ms ·
       지급 행 100 (A 30 · B 70) · 두 번 지급 0 · 안 끝난 주문 0
   3회: 죽인 서버 B · 락 풀림 +28057ms · 남은 서버가 이어 받음 +28839ms ·
       지급 행 100 (B 30 · A 70) · 두 번 지급 0 · 안 끝난 주문 0
```

## ⑦ 배포 중 — shutdown

concept 7절. 작업은 시작 0.3초 뒤 한 번 돌며 1초마다 `step` 행을 하나 적고, 다 하면 `step = 0`인 끝 행을 적는다. 2단계를 적은 순간 SIGTERM을 보낸다. "로그"는 앱 로그의 WARN 이상과 Hikari · `DefaultLifecycleProcessor` INFO다. 요약 줄의 `+-9ms`는 SIGTERM 9ms 전이라는 뜻이다.

```text
# schedLab shutdown · 2026-12-25 02:53:48 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

작업: @Scheduled(initialDelay = 300, fixedDelay = 1시간). 1초마다 step 행 하나,
    다 하면 끝 행(step=0)
2단계를 적은 순간 SIGTERM. 시각은 SIGTERM 부터. 로그는 WARN 이상 + Hikari ·
    생명주기 INFO

## [1] 기본 · 10단계
     -1207ms  scheduling-1        긴작업   1회  시작 (10단계)
     -1022ms  scheduling-1        긴작업   1회  1단계 적음
       -12ms  scheduling-1        긴작업   1회  2단계 적음
        10ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
       996ms  scheduling-1        긴작업   1회  3단계 적음
      2011ms  scheduling-1        긴작업   1회  4단계 적음
      3024ms  scheduling-1        긴작업   1회  5단계 적음
      4037ms  scheduling-1        긴작업   1회  6단계 적음
      5043ms  scheduling-1        긴작업   1회  7단계 적음
      6051ms  scheduling-1        긴작업   1회  8단계 적음
      7061ms  scheduling-1        긴작업   1회  9단계 적음
      8069ms  scheduling-1        긴작업   1회  10단계 적음
      9078ms  scheduling-1        긴작업   1회  끝 행 적음
   로그  +-1195ms INFO HikariPool-1 - Starting...
   로그  +-1047ms INFO HikariPool-1 - Start completed.
   로그   +9079ms INFO HikariPool-1 - Shutdown initiated...
   로그   +9085ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 9099ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9078ms)
   2회: 종료 코드 143 · SIGTERM 뒤 9121ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9081ms)
   3회: 종료 코드 143 · SIGTERM 뒤 9130ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9102ms)

## [2] 기본 · 40단계
     -1204ms  scheduling-1        긴작업   1회  시작 (40단계)
     -1019ms  scheduling-1        긴작업   1회  1단계 적음
        -9ms  scheduling-1        긴작업   1회  2단계 적음
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
       999ms  scheduling-1        긴작업   1회  3단계 적음
      2010ms  scheduling-1        긴작업   1회  4단계 적음
      3020ms  scheduling-1        긴작업   1회  5단계 적음
      4028ms  scheduling-1        긴작업   1회  6단계 적음
      5041ms  scheduling-1        긴작업   1회  7단계 적음
      6050ms  scheduling-1        긴작업   1회  8단계 적음
      7057ms  scheduling-1        긴작업   1회  9단계 적음
      8070ms  scheduling-1        긴작업   1회  10단계 적음
      9082ms  scheduling-1        긴작업   1회  11단계 적음
     10094ms  scheduling-1        긴작업   1회  12단계 적음
     11106ms  scheduling-1        긴작업   1회  13단계 적음
     12119ms  scheduling-1        긴작업   1회  14단계 적음
     13121ms  scheduling-1        긴작업   1회  15단계 적음
     14132ms  scheduling-1        긴작업   1회  16단계 적음
     15143ms  scheduling-1        긴작업   1회  17단계 적음
     16158ms  scheduling-1        긴작업   1회  18단계 적음
     17168ms  scheduling-1        긴작업   1회  19단계 적음
     18179ms  scheduling-1        긴작업   1회  20단계 적음
     19194ms  scheduling-1        긴작업   1회  21단계 적음
     20207ms  scheduling-1        긴작업   1회  22단계 적음
     21219ms  scheduling-1        긴작업   1회  23단계 적음
     22231ms  scheduling-1        긴작업   1회  24단계 적음
     23242ms  scheduling-1        긴작업   1회  25단계 적음
     24255ms  scheduling-1        긴작업   1회  26단계 적음
     25264ms  scheduling-1        긴작업   1회  27단계 적음
     26275ms  scheduling-1        긴작업   1회  28단계 적음
     27284ms  scheduling-1        긴작업   1회  29단계 적음
     28294ms  scheduling-1        긴작업   1회  30단계 적음
     29308ms  scheduling-1        긴작업   1회  31단계 적음
     30022ms  scheduling-1        긴작업   1회  31단계 뒤 인터럽트
   로그  +-1192ms INFO HikariPool-1 - Starting...
   로그  +-1043ms INFO HikariPool-1 - Start completed.
   로그  +30021ms INFO Shutdown phase 1073741823 ends with 1 bean still running
       after timeout of 30000ms: [taskSc…
   로그  +30022ms INFO HikariPool-1 - Shutdown initiated...
   로그  +30029ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 30055ms 에 끝남 · 적힌 단계 31/40 ·
       끝 행 0 · 작업의 마지막 사건: 31단계 뒤 인터럽트 (+30022ms)
   2회: 종료 코드 143 · SIGTERM 뒤 30068ms 에 끝남 · 적힌 단계 31/40 ·
       끝 행 0 · 작업의 마지막 사건: 31단계 뒤 인터럽트 (+30027ms)
   3회: 종료 코드 143 · SIGTERM 뒤 30069ms 에 끝남 · 적힌 단계 31/40 ·
       끝 행 0 · 작업의 마지막 사건: 31단계 뒤 인터럽트 (+30025ms)

## [3] await-termination · 10단계
    (--spring.task.scheduling.shutdown.await-termination=true
    --spring.task.scheduling.shutdown.await-termination-period=60s)
     -1209ms  scheduling-1        긴작업   1회  시작 (10단계)
     -1022ms  scheduling-1        긴작업   1회  1단계 적음
       -11ms  scheduling-1        긴작업   1회  2단계 적음
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
      1002ms  scheduling-1        긴작업   1회  3단계 적음
      2014ms  scheduling-1        긴작업   1회  4단계 적음
      3022ms  scheduling-1        긴작업   1회  5단계 적음
      4034ms  scheduling-1        긴작업   1회  6단계 적음
      5049ms  scheduling-1        긴작업   1회  7단계 적음
      6059ms  scheduling-1        긴작업   1회  8단계 적음
      7071ms  scheduling-1        긴작업   1회  9단계 적음
      8080ms  scheduling-1        긴작업   1회  10단계 적음
      9093ms  scheduling-1        긴작업   1회  끝 행 적음
   로그  +-1199ms INFO HikariPool-1 - Starting...
   로그  +-1045ms INFO HikariPool-1 - Start completed.
   로그   +9101ms INFO HikariPool-1 - Shutdown initiated...
   로그   +9117ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 9147ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9093ms)
   2회: 종료 코드 143 · SIGTERM 뒤 9109ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9070ms)
   3회: 종료 코드 143 · SIGTERM 뒤 9146ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9100ms)

## [4] await-termination · 40단계
    (--spring.task.scheduling.shutdown.await-termination=true
    --spring.task.scheduling.shutdown.await-termination-period=60s)
     -1213ms  scheduling-1        긴작업   1회  시작 (40단계)
     -1021ms  scheduling-1        긴작업   1회  1단계 적음
        -9ms  scheduling-1        긴작업   1회  2단계 적음
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
      1006ms  scheduling-1        긴작업   1회  3단계 적음
      2019ms  scheduling-1        긴작업   1회  4단계 적음
      3027ms  scheduling-1        긴작업   1회  5단계 적음
      4037ms  scheduling-1        긴작업   1회  6단계 적음
      5051ms  scheduling-1        긴작업   1회  7단계 적음
      6059ms  scheduling-1        긴작업   1회  8단계 적음
      7064ms  scheduling-1        긴작업   1회  9단계 적음
      8079ms  scheduling-1        긴작업   1회  10단계 적음
      9086ms  scheduling-1        긴작업   1회  11단계 적음
     10094ms  scheduling-1        긴작업   1회  12단계 적음
     11104ms  scheduling-1        긴작업   1회  13단계 적음
     12117ms  scheduling-1        긴작업   1회  14단계 적음
     13127ms  scheduling-1        긴작업   1회  15단계 적음
     14137ms  scheduling-1        긴작업   1회  16단계 적음
     15148ms  scheduling-1        긴작업   1회  17단계 적음
     16158ms  scheduling-1        긴작업   1회  18단계 적음
     17169ms  scheduling-1        긴작업   1회  19단계 적음
     18182ms  scheduling-1        긴작업   1회  20단계 적음
     19196ms  scheduling-1        긴작업   1회  21단계 적음
     20211ms  scheduling-1        긴작업   1회  22단계 적음
     21223ms  scheduling-1        긴작업   1회  23단계 적음
     22234ms  scheduling-1        긴작업   1회  24단계 적음
     23245ms  scheduling-1        긴작업   1회  25단계 적음
     24257ms  scheduling-1        긴작업   1회  26단계 적음
     25267ms  scheduling-1        긴작업   1회  27단계 적음
     26280ms  scheduling-1        긴작업   1회  28단계 적음
     27295ms  scheduling-1        긴작업   1회  29단계 적음
     28306ms  scheduling-1        긴작업   1회  30단계 적음
     29312ms  scheduling-1        긴작업   1회  31단계 적음
     30323ms  scheduling-1        긴작업   1회  32단계 적음
     31336ms  scheduling-1        긴작업   1회  33단계 적음
     32348ms  scheduling-1        긴작업   1회  34단계 적음
     33360ms  scheduling-1        긴작업   1회  35단계 적음
     34365ms  scheduling-1        긴작업   1회  36단계 적음
     35378ms  scheduling-1        긴작업   1회  37단계 적음
     36387ms  scheduling-1        긴작업   1회  38단계 적음
     37400ms  scheduling-1        긴작업   1회  39단계 적음
     38414ms  scheduling-1        긴작업   1회  40단계 적음
     39425ms  scheduling-1        긴작업   1회  끝 행 적음
   로그  +-1200ms INFO HikariPool-1 - Starting...
   로그  +-1046ms INFO HikariPool-1 - Start completed.
   로그  +39427ms INFO HikariPool-1 - Shutdown initiated...
   로그  +39436ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 39468ms 에 끝남 · 적힌 단계 40/40 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+39425ms)
   2회: 종료 코드 143 · SIGTERM 뒤 39488ms 에 끝남 · 적힌 단계 40/40 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+39440ms)
   3회: 종료 코드 143 · SIGTERM 뒤 39457ms 에 끝남 · 적힌 단계 40/40 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+39411ms)

## [5] await-termination 만(기간 없음) · 10단계
    (--spring.task.scheduling.shutdown.await-termination=true)
     -1201ms  scheduling-1        긴작업   1회  시작 (10단계)
     -1015ms  scheduling-1        긴작업   1회  1단계 적음
        -9ms  scheduling-1        긴작업   1회  2단계 적음
         6ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
   로그  +-1188ms INFO HikariPool-1 - Starting...
   로그  +-1038ms INFO HikariPool-1 - Start completed.
   로그      +9ms INFO HikariPool-1 - Shutdown initiated...
   로그     +16ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 47ms 에 끝남 · 적힌 단계 2/10 · 끝 행 0 ·
       작업의 마지막 사건: 2단계 적음 (+-9ms)
   2회: 종료 코드 143 · SIGTERM 뒤 43ms 에 끝남 · 적힌 단계 2/10 · 끝 행 0 ·
       작업의 마지막 사건: 2단계 적음 (+-11ms)
   3회: 종료 코드 143 · SIGTERM 뒤 42ms 에 끝남 · 적힌 단계 2/10 · 끝 행 0 ·
       작업의 마지막 사건: 2단계 적음 (+-9ms)

## [6] 가상 스레드 · 10단계 (--spring.threads.virtual.enabled=true)
     -1205ms  scheduling-1(가상)  긴작업   1회  시작 (10단계)
     -1018ms  scheduling-1(가상)  긴작업   1회  1단계 적음
       -11ms  scheduling-1(가상)  긴작업   1회  2단계 적음
         4ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
      1005ms  scheduling-1(가상)  긴작업   1회  3단계 적음
      2013ms  scheduling-1(가상)  긴작업   1회  4단계 적음
      3024ms  scheduling-1(가상)  긴작업   1회  5단계 적음
      4037ms  scheduling-1(가상)  긴작업   1회  6단계 적음
      5052ms  scheduling-1(가상)  긴작업   1회  7단계 적음
      6062ms  scheduling-1(가상)  긴작업   1회  8단계 적음
      7076ms  scheduling-1(가상)  긴작업   1회  9단계 적음
      8088ms  scheduling-1(가상)  긴작업   1회  10단계 적음
      9100ms  scheduling-1(가상)  긴작업   1회  끝 행 적음
   로그  +-1191ms INFO HikariPool-1 - Starting...
   로그  +-1042ms INFO HikariPool-1 - Start completed.
   로그   +9103ms INFO HikariPool-1 - Shutdown initiated...
   로그   +9111ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 9528ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9100ms)
   2회: 종료 코드 143 · SIGTERM 뒤 9507ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9096ms)
   3회: 종료 코드 143 · SIGTERM 뒤 9498ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9089ms)
```

cron 세 변형(03:06 ~ 03:09, 변형마다 `--sched.only=7` · `8` · `9`로 따로). 머리는 7번 실행의 것만 옮겼다.

```text
# schedLab shutdown · 2026-12-25 03:06:41 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

작업: @Scheduled(initialDelay = 300, fixedDelay = 1시간) — cron 줄은 cron =
    "* * * * * *" 에서 한 번만. 1초마다 step 행 하나, 다 하면 끝 행(step=0)
2단계를 적은 순간 SIGTERM. 시각은 SIGTERM 부터. 로그는 WARN 이상 + Hikari ·
    생명주기 INFO

## [7] cron · 10단계 (--sched.longMode=cron)
     -1215ms  scheduling-1        긴작업   1회  시작 (10단계)
     -1022ms  scheduling-1        긴작업   1회  1단계 적음
        -9ms  scheduling-1        긴작업   1회  2단계 적음
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
       999ms  scheduling-1        긴작업   1회  3단계 적음
      2009ms  scheduling-1        긴작업   1회  4단계 적음
      3020ms  scheduling-1        긴작업   1회  5단계 적음
      4035ms  scheduling-1        긴작업   1회  6단계 적음
      5042ms  scheduling-1        긴작업   1회  7단계 적음
      6054ms  scheduling-1        긴작업   1회  8단계 적음
      7068ms  scheduling-1        긴작업   1회  9단계 적음
      8078ms  scheduling-1        긴작업   1회  10단계 적음
      9088ms  scheduling-1        긴작업   1회  끝 행 적음
   로그  +-1197ms INFO HikariPool-1 - Starting...
   로그  +-1048ms INFO HikariPool-1 - Start completed.
   로그   +9090ms INFO HikariPool-1 - Shutdown initiated...
   로그   +9099ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 9128ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9088ms)
   2회: 종료 코드 143 · SIGTERM 뒤 9108ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9069ms)
   3회: 종료 코드 143 · SIGTERM 뒤 9135ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9091ms)
```

```text
## [8] 가상 스레드 · cron · 10단계 (--spring.threads.virtual.enabled=true
    --sched.longMode=cron)
     -1205ms  scheduling-3(가상)  긴작업   1회  시작 (10단계)
     -1016ms  scheduling-3(가상)  긴작업   1회  1단계 적음
        -6ms  scheduling-3(가상)  긴작업   1회  2단계 적음
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
   로그  +-1191ms INFO HikariPool-1 - Starting...
   로그  +-1040ms INFO HikariPool-1 - Start completed.
   로그      +8ms INFO HikariPool-1 - Shutdown initiated...
   로그     +15ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 410ms 에 끝남 · 적힌 단계 2/10 ·
       끝 행 0 · 작업의 마지막 사건: 2단계 적음 (+-6ms)
   2회: 종료 코드 143 · SIGTERM 뒤 412ms 에 끝남 · 적힌 단계 2/10 ·
       끝 행 0 · 작업의 마지막 사건: 2단계 적음 (+-13ms)
   3회: 종료 코드 143 · SIGTERM 뒤 405ms 에 끝남 · 적힌 단계 2/10 ·
       끝 행 0 · 작업의 마지막 사건: 2단계 적음 (+-6ms)
```

```text
## [9] 가상 스레드 · cron · await-termination(+기간 60s) ·
    10단계 (--spring.threads.virtual.enabled=true --sched.longMode=cron
    --spring.task.scheduling.shutdown.await-termination=true
    --spring.task.scheduling.shutdown.await-termination-period=60s)
     -1202ms  scheduling-3(가상)  긴작업   1회  시작 (10단계)
     -1010ms  scheduling-3(가상)  긴작업   1회  1단계 적음
        -3ms  scheduling-3(가상)  긴작업   1회  2단계 적음
         4ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
      1007ms  scheduling-3(가상)  긴작업   1회  3단계 적음
      2019ms  scheduling-3(가상)  긴작업   1회  4단계 적음
      3029ms  scheduling-3(가상)  긴작업   1회  5단계 적음
      4043ms  scheduling-3(가상)  긴작업   1회  6단계 적음
      5056ms  scheduling-3(가상)  긴작업   1회  7단계 적음
      6068ms  scheduling-3(가상)  긴작업   1회  8단계 적음
      7080ms  scheduling-3(가상)  긴작업   1회  9단계 적음
      8088ms  scheduling-3(가상)  긴작업   1회  10단계 적음
      9101ms  scheduling-3(가상)  긴작업   1회  끝 행 적음
   로그  +-1187ms INFO HikariPool-1 - Starting...
   로그  +-1036ms INFO HikariPool-1 - Start completed.
   로그   +9102ms INFO HikariPool-1 - Shutdown initiated...
   로그   +9108ms INFO HikariPool-1 - Shutdown completed.
   1회: 종료 코드 143 · SIGTERM 뒤 9467ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9101ms)
   2회: 종료 코드 143 · SIGTERM 뒤 9529ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9107ms)
   3회: 종료 코드 143 · SIGTERM 뒤 9480ms 에 끝남 · 적힌 단계 10/10 ·
       끝 행 1 · 작업의 마지막 사건: 끝 행 적음 (+9087ms)
```

**빈 생성 순서.** await 변형에서 DB가 먼저 닫히지 않은 이유를 보려고 `--sched.only=3 --sched.reps=1 --sched.beans=true`로 한 번 더 돌렸다. 앱 로그의 "Creating shared instance of singleton bean" 줄 99개 중 몇 번째인지다. 빈은 만든 순서의 반대로 없어지니, 스케줄러(`taskScheduler`)가 DataSource보다 먼저 없어진다.

```text
30: 'longJob'
33: 'dataSource'
39: 'jdbcTemplate'
89: 'taskScheduler'
```

## ⑧ cron의 시간대 — zone

concept 3-2절. 같은 `0 0 3 * * *`를 `zone` 없이(`noZone`) · `zone = "Asia/Seoul"`(`seoulZone`)로 건 앱을 JVM 시간대만 바꿔(`-Duser.timezone=`) 띄우고, 스케줄러가 잡은 다음 실행 시각(`ScheduledTaskHolder`의 `nextExecution`, 초 단위 반올림)을 찍는다. 작업을 실제로 기다리지는 않는다. 03:49.

```text
# schedLab zone · 2026-12-25 03:49:11 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회

작업 둘: @Scheduled(cron = "0 0 3 * * *") noZone ·
    같은 식에 zone = "Asia/Seoul" seoulZone
JVM 기본 시간대는 -Duser.timezone 으로 준다(컨테이너 이미지에 시간대가 없으면
    UTC)

## [1] JVM 기본 시간대 Asia/Seoul
   JVM 기본 시간대 Asia/Seoul
   noZone      "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
   seoulZone   "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
   2회: 1회와 같음
   3회: 1회와 같음

## [2] JVM 기본 시간대 UTC
   JVM 기본 시간대 UTC
   noZone      "0 0 3 * * *"  다음 실행 12-25 03:00 UTC = 12-25 12:00 서울
   seoulZone   "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
   2회: 1회와 같음
   3회: 1회와 같음
```

## ⑨ GET_LOCK과 커넥션 풀 — poollock

concept 5-4절. 서버 하나, Hikari 풀 10개(최소 유휴 10). 100ms마다 `GET_LOCK('pjob', 0)` → 200ms → `RELEASE_LOCK`을 20회 하고, 매번 풀 밖의 연결에서 `IS_USED_LOCK('pjob')`으로 락을 쥔 연결을 본다. "웹 스레드 N"은 데몬 스레드 N개가 같은 풀로 `SELECT SLEEP(0.005)`를 쉬지 않고 부르는 것이다. 반복마다 `RELEASE_ALL_LOCKS()`로 시작하고, 앱을 끝낸 뒤 락이 남았는지 다시 본다. 사건 줄은 첫 반복의 1 · 2회차와 이상한 회차 넷까지다. 03:49.

```text
# schedLab poollock · 2026-12-25 03:49:43 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · Spring Boot 3.5.15 · 반복 3회
# MySQL 8.0.46 (sched-lab-mysql, 127.0.0.1:18320)

한 회 = GET_LOCK('pjob', 0) → 200ms 일 → RELEASE_LOCK → 풀 밖 연결에서
    IS_USED_LOCK. 20회
conn = 그 문장이 돈 연결 번호(CONNECTION_ID). 놓은 뒤 쥔 연결 0 = 아무도 안 쥠

## [1] JdbcTemplate 으로 따로 · 다른 일 없음
    1회  GET_LOCK=1 conn=3987 | RELEASE_LOCK=1 conn=3987 | 놓은 뒤 쥔 연결=0
    2회  GET_LOCK=1 conn=3987 | RELEASE_LOCK=1 conn=3987 | 놓은 뒤 쥔 연결=0
   1회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   2회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   3회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)

## [2] JdbcTemplate 으로 따로 · 웹 스레드 12 (풀 10)
    1회  GET_LOCK=1 conn=4086 | RELEASE_LOCK=0 conn=4089 | 놓은 뒤 쥔 연결=4086
    2회  GET_LOCK=0 conn=4091 | RELEASE_LOCK=0 conn=4090 | 놓은 뒤 쥔 연결=4086
    3회  GET_LOCK=0 conn=4088 | RELEASE_LOCK=0 conn=4092 | 놓은 뒤 쥔 연결=4086
    4회  GET_LOCK=0 conn=4092 | RELEASE_LOCK=0 conn=4092 | 놓은 뒤 쥔 연결=4086
    5회  GET_LOCK=1 conn=4086 | RELEASE_LOCK=0 conn=4088 | 놓은 뒤 쥔 연결=4086
    6회  GET_LOCK=0 conn=4092 | RELEASE_LOCK=0 conn=4092 | 놓은 뒤 쥔 연결=4086
   1회: 20회 중 같은 연결로 놓음 5 · RELEASE_LOCK=1 1 ·
       놓은 뒤에도 락이 남음 20 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   2회: 20회 중 같은 연결로 놓음 2 · RELEASE_LOCK=1 5 ·
       놓은 뒤에도 락이 남음 19 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   3회: 20회 중 같은 연결로 놓음 2 · RELEASE_LOCK=1 5 ·
       놓은 뒤에도 락이 남음 15 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)

## [3] 같은 연결(ConnectionCallback) · 웹 스레드 12 (풀 10)
    1회  GET_LOCK=1 conn=4182 | RELEASE_LOCK=1 conn=4182 | 놓은 뒤 쥔 연결=0
    2회  GET_LOCK=1 conn=4187 | RELEASE_LOCK=1 conn=4187 | 놓은 뒤 쥔 연결=0
   1회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   2회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
   3회: 20회 중 같은 연결로 놓음 20 · RELEASE_LOCK=1 20 ·
       놓은 뒤에도 락이 남음 0 · 앱을 끝낸 뒤 IS_USED_LOCK NULL(풀림)
```

## 단서 — 확인한 것과 소스 · 추론

"별도 실측"은 노트를 만들며 따로 잰 값이다. 이 레포의 시나리오 명령으로 다시 돌릴 수 있는 것은 아니다.

| 무엇                                                                                  | 어떻게 알았나                                                                                                                                                                                                                                                                                                                                                |
| ------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Boot 스케줄러의 기본 스레드 수 1 · 이름 `scheduling-`                                 | 실측 ①과 **소스.** spring-boot-autoconfigure 3.5.15 `TaskSchedulingProperties`: `Pool.size = 1`, `threadNamePrefix = "scheduling-"`                                                                                                                                                                                                                          |
| 가상 스레드면 `SimpleAsyncTaskScheduler`                                              | 실측 ①과 **소스.** `TaskSchedulingConfigurations`: `@ConditionalOnThreading(VIRTUAL)`이면 `SimpleAsyncTaskScheduler`, 아니면 `ThreadPoolTaskScheduler`                                                                                                                                                                                                       |
| 스케줄러 빈이 없으면 스레드 하나                                                      | **소스.** spring-context 6.2.19 `ScheduledTaskRegistrar.scheduleTasks`: `Executors.newSingleThreadScheduledExecutor()`. 재지 않았다(Boot는 늘 빈을 만든다)                                                                                                                                                                                                   |
| `SimpleAsyncTaskScheduler`의 fixedDelay는 한 스레드, fixedRate · cron은 넘기기만 한다 | 실측 ① · ②와 **소스.** 클래스 문서의 NOTE 둘: fixed delay는 "single scheduler thread", 이 스케줄러는 "hand-off"만 따라가고 넘긴 작업은 멈추지 않는다                                                                                                                                                                                                         |
| fixedRate는 겹치지 않고, 밀린 회차를 몰아서 돈다                                      | 실측 ②와 JDK `ScheduledExecutorService.scheduleAtFixedRate` 문서("may start late, but will not concurrently execute"). 다음 시각이 앞 회차의 예정 시각 기준인 것은 `ScheduledThreadPoolExecutor.ScheduledFutureTask.setNextRunTime`                                                                                                                          |
| cron은 끝난 시각 뒤의 다음 시각                                                       | 실측 ②와 **소스.** `CronTrigger.nextExecution` → `determineLatestTimestamp`가 `lastCompletion`을 쓴다                                                                                                                                                                                                                                                        |
| 반복 작업의 예외는 로그 뒤 삼킨다                                                     | 실측 ③과 **소스.** `TaskUtils.decorateTaskWithErrorHandler`: 반복이면 `LOG_AND_SUPPRESS_ERROR_HANDLER`. 로그 문구는 `TaskUtils.LoggingErrorHandler`                                                                                                                                                                                                          |
| `setErrorHandler`가 기본 처리기를 바꾼다                                              | 실측 ③ [2]와 **소스.** `ThreadPoolTaskScheduler.schedule…`이 `errorHandler`가 있으면 그것을 넘긴다                                                                                                                                                                                                                                                           |
| 스케줄 작업의 관측 이름 `tasks.scheduled.execution`                                   | **소스.** `DefaultScheduledTaskObservationConvention`. ③의 스택에 `Observation.observe`가 보인다. 메트릭 값은 재지 않았다                                                                                                                                                                                                                                    |
| ShedLock이 잡는 문장 · 놓는 문장                                                      | **소스.** shedlock-provider-jdbc-template 7.13.0 · shedlock-sql-support 7.13.0 `SqlStatementsSource` · `MySqlServerTimeStatementsSource`: 잡기는 `INSERT IGNORE`, 이미 있으면 `UPDATE … WHERE name = ? AND lock_until <= 지금`. 놓기는 `lock_until`을 `locked_at + lockAtLeastFor`와 지금 중 늦은 쪽으로                                                     |
| `usingDbTime()`이면 DB 시계, 아니면 앱 시계                                           | 실측 ④ [5] · [6]과 **소스.** `usingDbTime()`이면 `UTC_TIMESTAMP(3)`, 아니면 `ClockProvider.now()`(정적 `setClock`으로 실험에서 옮겼다)                                                                                                                                                                                                                       |
| ShedLock이 건너뛸 때 DEBUG만 남긴다                                                   | **소스.** shedlock-core 7.13.0 `DefaultLockingTaskExecutor`: `logger.debug("Not executing '{}'. It's locked.", …)`                                                                                                                                                                                                                                           |
| ShedLock 7.x가 Boot 3.5와 맞는가                                                      | ShedLock README의 호환 표: 7.x는 Spring 6.2 · Boot 3.5를 지원한다. 이 노트의 실행은 Spring 6.2.19에서 했다                                                                                                                                                                                                                                                   |
| `GET_LOCK`은 세션에 붙고, 연결이 끊기면 풀린다                                        | 실측 ⑥과 MySQL 8.0 문서(Locking Functions). 운영체제가 소켓을 닫지 못하는 경우는 재지 않았다                                                                                                                                                                                                                                                                 |
| SIGTERM 뒤 스케줄러가 기다리는 곳                                                     | 실측 ⑦과 **소스.** `ExecutorConfigurationSupport`: `ContextClosedEvent`에서 `initiateEarlyShutdown`, `SmartLifecycle.stop`(phase `Integer.MAX_VALUE / 2`)에서 돌던 작업을 기다림, `destroy`에서 `waitForTasksToCompleteOnShutdown`이 거짓이면 `shutdownNow`(인터럽트)                                                                                        |
| `await-termination`만 주면 기다리지 않는다                                            | 실측 ⑦ [5]와 **소스.** spring-boot 3.5.15 `ThreadPoolTaskSchedulerBuilder.configure`: 기간이 `null`이면 `setAwaitTerminationMillis`를 부르지 않는다. 기본값 0이면 `awaitTerminationIfNecessary`가 기다리지 않는다                                                                                                                                            |
| 가상 스레드 스케줄러에 기다리는 시간을 넘기는 곳                                      | 실측 ⑦ [8] · [9]와 **소스.** `TaskSchedulingConfigurations`: `await-termination`이 참일 때만 `taskTerminationTimeout(기간)`                                                                                                                                                                                                                                  |
| await 변형에서 DB가 먼저 닫히지 않은 이유                                             | 실측 ⑦ 빈 생성 순서. 빈 파괴가 만든 순서의 반대라는 것은 `DefaultSingletonBeanRegistry.destroySingletons`(소스). 웹 앱의 순서는 재지 않았다                                                                                                                                                                                                                  |
| 연결이 닫히지 않으면 `GET_LOCK`은 `wait_timeout`까지 남는다                           | **별도 실측.** 세션 `wait_timeout=5`로 잡고 잠든 연결의 락이 약 5 ~ 6초 뒤 풀렸다. 이 컨테이너의 전역 값은 28800. TCP keepalive · 네트워크 끊김은 재지 않았다                                                                                                                                                                                                |
| 100건을 한 트랜잭션으로 묶으면 죽은 뒤 처음부터 다시 한다                             | **별도 실측.** 같은 정산을 트랜잭션 하나로 묶고 30건째에서 SIGKILL: 지급 0 · 안 끝난 주문 100                                                                                                                                                                                                                                                                |
| ⑥에서 (a) · (c)는 롤백할 것이 없었다                                                  | 실측 ⑥. 30건째를 커밋한 뒤 50ms 쉬는 사이에 죽였다. (b)만 막 잠근 묶음(51 ~ 60)이 커밋 전이라 롤백됐다                                                                                                                                                                                                                                                       |
| 가상 스레드 줄의 SIGTERM 뒤 0.4초                                                     | **별도 실측.** Spring이 다 닫힌 뒤 JVM이 내려가는 시간이다. 가상 스레드 + DB일 때만 소켓 I/O를 맡는 JDK 스레드 `Read-Poller`가 생겨 네이티브 대기에 머문다(스레드 덤프). Spring 없이 플랫폼 스레드 하나를 `accept()`에 세워 두고 `System.exit`을 불러도 0.4초쯤 걸렸고, 그 스레드가 없으면 50ms 안이었다. HotSpot의 어느 코드가 기다리는지는 확인하지 않았다 |
| 가상 스레드의 `fixedRate`도 SIGTERM을 기다리지 않는다                                 | **별도 실측.** 3초 작업을 걸고 4초 뒤 SIGTERM: 46 · 62 · 61ms에 끝났고 돌던 회차는 "끝"을 찍지 못했다(⑦ [8]과 같은 모양). 플랫폼 스레드는 돌던 회차가 끝난 뒤 끝났다                                                                                                                                                                                         |
| cron은 JVM 기본 시간대로 읽힌다                                                       | 실측 ⑧과 **소스.** spring-context 6.2.19 `ScheduledAnnotationBeanPostProcessor`: `zone`이 비면 `new CronTrigger(cron)`. `CronTrigger.nextExecution`은 그때 스케줄러 시계의 시간대를 쓰고, 스케줄러의 시계 기본값은 `Clock.systemDefaultZone()`이다                                                                                                           |
| 서머타임 경계                                                                         | **별도 실측**(다음 실행 시각 계산). `zone = "America/New_York"`의 `0 30 2 * * *`는 02:30이 없는 3월 8일을 건너뛰고, `0 30 1 * * *`는 01:30이 두 번 있는 11월 1일에 두 번 잡혔다                                                                                                                                                                              |
| JdbcTemplate는 문장마다 풀에서 연결을 꺼낸다                                          | 실측 ⑨와 **소스.** `JdbcTemplate.execute` → `DataSourceUtils.getConnection` · `releaseConnection`. 트랜잭션에 묶인 연결이 없으면 매번 꺼내고 돌려준다                                                                                                                                                                                                        |
| 커밋은 `GET_LOCK`을 풀지 않는다 · 두 번 잡으면 두 번 놓아야 한다                      | **별도 실측**과 MySQL 8.0 문서(Locking Functions)                                                                                                                                                                                                                                                                                                            |
| 풀 연결에 남은 락은 그 연결이 은퇴할 때까지                                           | **별도 실측.** Hikari `maxLifetime=30s`로 두니 26.9초 뒤 풀렸다. 기본 30분에서의 시간은 **추론**                                                                                                                                                                                                                                                             |
| ShedLock이 건너뛴 회차의 메트릭                                                       | **별도 실측.** 몸통이 불리지 않은 회차도 `tasks.scheduled.execution`에 `outcome=SUCCESS`로 남았다                                                                                                                                                                                                                                                            |
| SKIP LOCKED와 인덱스                                                                  | **별도 실측.** 1,000행 중 900행이 끝난 표에서 10건을 집을 때 `performance_schema.data_locks`의 행 락: 인덱스 없음 911, `(settled, id)` 인덱스 20                                                                                                                                                                                                             |
| ShedLock 7.13.0의 빌드 기준                                                           | **별도 실측.** 배포된 pom의 `spring.version`이 7.1.0이다. 이 노트는 Spring 6.2.19에서 돌렸다                                                                                                                                                                                                                                                                 |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 다 끝났으면 지운다.

```bash
./gradlew -q schedLab -Pscenario=down
```

이 노트가 만든 이름(`sched-lab-mysql`)만 지운다. 데이터는 메모리에 있었으니 남는 것이 없다. 자식 앱 프로세스는 시나리오가 끝날 때 지휘자가 모두 끝낸다. 중간에 Ctrl+C로 멈췄다면 `jps -l`에서 `SchedApp`이 남았는지 본다.

컨테이너가 떠 있고 컴파일이 끝난 상태에서 명령 하나씩 걸린 시간이다(Gradle 포함, 3회 반복 기본값, 1번). 대부분은 변형마다 기다리는 실험 시간이다.

| 시나리오   | 걸린 시간                                |
| ---------- | ---------------------------------------- |
| `pool`     | 약 1분                                   |
| `period`   | 약 5분                                   |
| `zone`     | 약 10초                                  |
| `error`    | 약 25초                                  |
| `twice`    | 약 3분 30초 ([7] · [8]은 하나에 약 35초) |
| `poollock` | 약 1분 30초                              |
| `atleast`  | 약 2분 15초                              |
| `kill`     | 약 3분                                   |
| `shutdown` | 약 7분                                   |

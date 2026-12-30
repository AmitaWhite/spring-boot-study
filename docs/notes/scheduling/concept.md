# 스케줄 작업이 겹칠 때 — 스케줄러 스레드 · fixedRate와 fixedDelay · 서버 둘 · 배포 중

> **실무 노트** — "매일 새벽 정산 · 만료 처리 · 알림 발송"처럼 `@Scheduled` 한 줄로 시작하는 일이 실제로 어떻게 도는지 잰다. 부모는 [배포 생명주기 노트](../deploy/concept.md)이고, 그 노트 [6절 "뒤에서 도는 일 — @Async"](../deploy/concept.md#6-뒤에서-도는-일--async-작업은-끝까지-가나)와 이어진다. 바탕은 [기초 06 동시성](../basics/06-concurrency.md)이다. 1년 차 추천 경로에는 없다. `@Scheduled`를 처음 걸 때, 작업이 제시각에 안 돌 때, 서버를 둘 이상으로 늘릴 때, 배포 중에 작업이 끊겼을 때 본다.

작업 둘을 `@Scheduled`로 걸었다. 하나는 1초마다 돌아야 하는데 몇 초씩 멈춘다. 왜일까?
"1분마다 정산"이 어느 날 데이터가 늘어 2분 걸린다. 다음 회차는 언제 시작할까? 둘이 겹쳐 돌까?
작업이 예외를 던졌다. 아무도 몰랐다. 다음 회차는 돌았을까?
서버를 두 대로 늘린 날부터 정산이 **두 번** 됐다. 막으려면 무엇을 쓰나? 막다가 서버 하나가 죽으면?
배포(SIGTERM) 중에 돌던 정산은 끝까지 갔을까, 반쯤에서 끊겼을까?

이 노트는 실험을 지휘하는 프로그램(이하 **지휘자**)이 실험 대상 앱을 `java` 자식 프로세스로 띄우고, 작업마다 "시각 · 스레드 이름 · 작업 · 회차"를 한 줄씩 찍어 본다. 서버 두 대는 같은 앱을 **java 프로세스 둘**로 띄워 흉내 냈다(같은 JVM 안의 컨텍스트 둘이 아니다).

예제는 절마다 작은 작업이다. 2 ~ 4절은 DB 없이 이름만 붙인 작업(5초 걸리는 A와 바로 끝나는 B, 3초 걸리는 작업, 홀수 회차에 예외를 던지는 "정산")이고, 5 · 6절은 MySQL의 주문 표(`orders`) 100건을 한 건씩 지급 표(`payout`)에 옮기는 정산이다(5-2만 보고서 한 행 넣기). 7절은 1초마다 단계를 `step` 표에 적는 긴 작업이다. 표 모양과 초기값은 절마다 "실험 준비"에 적는다.

가져갈 것은 넷이다. 스케줄러 스레드 수를 확인하는 법(2절), 오래 걸리는 작업에 맞는 거는 법(3절), 서버가 여럿일 때 "한 번만"을 만드는 법과 그 한계(5 · 6절), 배포 때 돌던 작업이 어디까지 가는지(7절).

나눠 읽는 예: **1일차** 1 ~ 4절(Docker 없음), **2일차** 5절, **3일차** 6 · 7절(명령 하나에 몇 분씩 걸린다).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/sched`](../../../src/sched/java/com/example/demo/notes/sched/README.md).

> **먼저 읽으면 좋은 것**
>
> - [배포 생명주기 2-3절](../deploy/concept.md#2-3-spring-boot가-내려가는-순서) · [6절](../deploy/concept.md#6-뒤에서-도는-일--async-작업은-끝까지-가나) **(가장 중요)** — SIGTERM 뒤 Spring이 내려가는 순서와, `@Async` 작업이 그 순서에서 어떻게 되는지. 이 노트는 같은 순서를 [7절 배포 중에 돌던 작업](#7-배포-중에-돌던-작업)에서 스케줄러로 본다
> - [기초 06 10절](../basics/06-concurrency.md#10-같은-문제-세-개의-무대--jvm--db--서버-여러-대) — 같은 경쟁 조건이 JVM · DB · 서버 여러 대에서 어떻게 보이나. 이 노트의 [5절 서버를 둘로 늘리면](#5-서버를-둘로-늘리면)이 그 "서버 여러 대" 열이다
> - [트랜잭션 7-6절](../transactions/concept.md#7-6-nowait과-skip-locked--기다리지-않기) — `FOR UPDATE`와 `SKIP LOCKED`. [5절 서버를 둘로 늘리면](#5-서버를-둘로-늘리면)이 비교하는 세 방법 가운데 (b) `SKIP LOCKED`가 이것으로 일을 나눈다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · JDK 21(Corretto 21.0.10) · Spring Boot 3.5.15 · Spring Framework 6.2.19 · HikariCP 6.3.3 · MySQL 8.0.46(이미지 `mysql:8.0`, Docker는 OrbStack) · Connector/J 9.7.0 · ShedLock 7.13.0(배포본은 Spring 7.1로 빌드, 여기서는 6.2.19로 돌렸다). 2026-12-25에 쟀다. 변형마다 실험을 **3번** 반복했다(출력의 "N회"는 작업의 회차다). 시각은 ms 단위로 흔들릴 수 있어 3번의 범위로 적는다. 결론은 ms가 아니라 초 단위의 모양에 기댄다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [스케줄러 스레드는 몇 개인가](#2-스케줄러-스레드는-몇-개인가)
3. [오래 걸린 회차 — fixedRate · fixedDelay · cron](#3-오래-걸린-회차--fixedrate--fixeddelay--cron)
4. [작업이 예외를 던지면](#4-작업이-예외를-던지면)
5. [서버를 둘로 늘리면](#5-서버를-둘로-늘리면)
6. [일하던 서버가 죽으면](#6-일하던-서버가-죽으면)
7. [배포 중에 돌던 작업](#7-배포-중에-돌던-작업)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나, 숫자 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절 핵심 정리](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다. 이 노트에서 ① ② ③은 이런 보기 번호로만 쓴다. "runbook ①"처럼 runbook을 가리킬 때와 7절에서 배포 노트 그림의 단계를 가리킬 때는 그 파일의 번호를 그대로 옮긴 것이다.

1. 아무 설정 없는 Spring Boot 앱에서 `@Scheduled` 작업들을 돌리는 스레드는 몇 개일까? ① 1개 ② CPU 코어 수만큼 ③ 작업 수만큼 (2절)
2. 3초 걸리는 작업을 `fixedRate = 1000`(1초마다)으로 걸었다. 스케줄러 스레드는 4개다. 10초 동안 몇 번 시작할까? ① 10번(1초마다, 겹쳐서) ② 4번쯤(끝나자마자) ③ 3번쯤(끝나고 1초 쉬고) (3절)
3. `@Scheduled` 작업이 예외를 던지면 다음 회차는? ① 돈다 ② 그 작업만 멈춘다 ③ 앱이 죽는다 (4절)
4. 서버 두 대가 같은 cron으로 같은 작업을 돌고, DB의 `GET_LOCK`으로 막았다. 한 서버가 0.5초 늦게 깨어난다. 작업이 3초 걸릴 때와 0.05초 걸릴 때, 어느 쪽이 두 번 돌까? ① 3초 ② 0.05초 ③ 둘 다 한 번 (5절)
5. 락을 쥔 서버가 작업 중에 `kill -9`로 죽었다. 다른 서버는 언제 이어 받을까? `GET_LOCK`이면? ShedLock(`lockAtMostFor = 30s`)이면? ① 1초 안 ② 다음 cron 회차 ③ `lockAtMostFor`가 지나야 (6절)
6. `@Scheduled` 작업이 도는 중에 SIGTERM이 왔다. 기본 설정에서 그 작업은? ① 바로 끊긴다 ② 끝까지 간다 ③ 일정 시간까지만 기다린다 (7절)

---

## 2. 스케줄러 스레드는 몇 개인가

먼저 낱말 둘을 정한다.

- **스케줄러(scheduler)**: "언제 무엇을 돌릴지" 목록을 들고 있다가 시각이 되면 작업을 꺼내 스레드에 맡기는 장치다. `@EnableScheduling`을 붙이면 Spring이 `@Scheduled` 메서드를 찾아 스케줄러에 올린다.
- **스레드 풀(thread pool)**: 스레드를 미리 몇 개 만들어 두고 일을 돌려 쓰는 묶음이다. 일보다 스레드가 적으면 남은 일은 줄을 서서 기다린다([기초 06 1-1절](../basics/06-concurrency.md#1-1-스레드를-늘려도-안-빨라지는-이유)).

**실험 준비** — 작업 둘을 한 앱에 건다(DB 없음). 둘 다 `@Scheduled(fixedDelay = 1000)`, 곧 "앞 회차가 끝나고 1초 뒤"다. A는 한 번에 5초 걸리고, B는 바로 끝난다. 처음 5.9초 동안 B가 몇 번 도는지 센다. 변형은 넷이다. 설정 없음, `spring.task.scheduling.pool.size=2`, `spring.threads.virtual.enabled=true`(가상 스레드 켜기), 이름이 비슷한 `spring.task.execution.pool.core-size=2`. 변형마다 앱을 새로 띄워 3번 반복한다.

> **예측.** 설정 없음에서 B는 5.9초 동안 몇 번 돌까? ① 6번쯤(1초마다) ② 1번 ③ 0번. 나머지 세 변형에서는 각각 몇 번일까?

Docker는 아직 필요 없다. 명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다.

```bash
# SchedLab.java → sc/PoolLab.java · run()
./gradlew -q schedLab -Pscenario=pool
```

**출력 읽는 법** — 지휘자는 앱이 찍은 사건 줄을 모아 한 줄씩 다시 찍는다. 왼쪽부터 기준 시각부터의 ms · 스레드 이름 · 서버(서버가 둘인 5 · 6절에만, `A` · `B`) · 작업 이름 · 회차 · 무슨 일이다. 기준 시각은 실험마다 다르다. 2 ~ 4절은 컨텍스트가 뜬 순간(스케줄 등록 직전), 5절은 cron이 가리킨 초, 6절은 SIGKILL, 7절은 SIGTERM이다. `## [번호] 이름`은 변형의 번호와 이름이고(`-Pargs='--sched.only=번호'`로 하나만 돌린다), 그 아래 `scheduler=` 줄은 앱이 찍은 스케줄러 종류와 풀 크기다. `(가상)`은 가상 스레드다. 무슨 일 앞의 `1회` 같은 열은 작업의 회차이고, 들여 쓴 요약 줄 맨 앞의 `1회:`는 3번 반복 가운데 몇 번째인지다([runbook 준비](runbook.md#준비)의 "출력 읽는 법"과 같다).

<details>
<summary>답 펼치기</summary>

3번 반복한 가운데 첫 번째 출력이다([runbook ① 스케줄러 스레드 — pool](runbook.md#-스케줄러-스레드--pool)). 시각은 컨텍스트가 뜬 순간부터다. 줄 끝 "1회"는 작업의 회차다.

```text
## [1] 기본 (설정 없음)
   scheduler=ThreadPoolTaskScheduler corePoolSize=1 prefix=scheduling-
        21ms  scheduling-1        A        1회  시작
      5032ms  scheduling-1        A        1회  끝
      5034ms  scheduling-1        B        1회  실행

## [2] pool.size=2
        15ms  scheduling-2        B        1회  실행
        15ms  scheduling-1        A        1회  시작
      1031ms  scheduling-2        B        2회  실행
      ...
      5060ms  scheduling-2        B        6회  실행

## [3] 가상 스레드
   scheduler=SimpleAsyncTaskScheduler
        18ms  scheduling-1(가상)  A        1회  시작
      5035ms  scheduling-1(가상)  A        1회  끝
      5036ms  scheduling-1(가상)  B        1회  실행
```

| 변형 (3번)                   | 스케줄러                   | B가 돈 횟수 · 시각       | 스레드                    |
| ---------------------------- | -------------------------- | ------------------------ | ------------------------- |
| 설정 없음                    | `ThreadPoolTaskScheduler`  | **1번**, 5,029 ~ 5,034ms | `scheduling-1` 하나       |
| `pool.size=2`                | `ThreadPoolTaskScheduler`  | 6번, 15ms부터 약 1초마다 | `scheduling-1` · `-2`     |
| 가상 스레드                  | `SimpleAsyncTaskScheduler` | **1번**, 5,029 ~ 5,036ms | `scheduling-1(가상)` 하나 |
| `execution.pool.core-size=2` | `ThreadPoolTaskScheduler`  | **1번**, 5,025 ~ 5,029ms | `scheduling-1` 하나       |

- **설정 없음은 스레드가 하나**였다. 이름은 `scheduling-1`. A가 그 스레드를 5초 붙잡는 동안 B는 줄을 서서 기다렸다. "1초마다"라고 적은 B가 5초 동안 한 번도 돌지 않았다. 예외도 경고도 없다.
- 풀을 2로 늘리니 A와 B가 다른 스레드에서 돌았고, B는 1초마다 돌았다.
- **가상 스레드를 켜도 B는 막혔다.** 스케줄러가 `SimpleAsyncTaskScheduler`로 바뀌었는데, `fixedDelay` 작업은 스케줄러 스레드 하나에서 차례로 돈다.
- **`spring.task.execution.pool.*`은 스케줄러 설정이 아니다.** `@Async` 실행기의 설정이라 스케줄러는 그대로 `corePoolSize=1`이었다.

</details>

**왜 하나인가(소스).** Spring Boot의 스케줄링 자동 설정은 `ThreadPoolTaskScheduler`를 만들고 크기를 `spring.task.scheduling.pool.size`로 정한다. 그 기본값이 `1`이고, 스레드 이름 앞머리 기본값이 `scheduling-`이다(`TaskSchedulingProperties`). 스케줄러 빈이 아예 없는 평범한 Spring 앱이면 `ScheduledTaskRegistrar`가 `Executors.newSingleThreadScheduledExecutor()`, 곧 스레드 하나짜리를 만든다. 어느 쪽이든 **앱의 모든 `@Scheduled` 작업이 스레드 하나를 나눠 쓴다.**

**가상 스레드는(소스).** `spring.threads.virtual.enabled=true`면 Boot가 `SimpleAsyncTaskScheduler`를 만든다(`TaskSchedulingConfigurations`). 이 스케줄러는 `fixedDelay` 작업을 "전통적인 fixedDelay 의미를 지키려고" 스케줄러 스레드 하나에서 돌린다고 클래스 문서에 적혀 있다. `fixedRate` · `cron`은 회차마다 새 가상 스레드에 넘겨, 같은 작업이 겹쳐 돈다([3절 오래 걸린 회차](#3-오래-걸린-회차--fixedrate--fixeddelay--cron)에서 잰다).

**고치는 법.** 작업이 둘 이상이면 `spring.task.scheduling.pool.size`를 작업 수 이상으로 준다. 이름이 비슷한 `spring.task.execution.pool.*`은 위에서 봤듯 효과가 없다. 긴 작업에 `@Async`를 붙여도 짧은 작업은 제때 돌지만, 대신 긴 작업이 겹쳐 돈다([3절 오래 걸린 회차](#3-오래-걸린-회차--fixedrate--fixeddelay--cron)의 `@Async` 변형). 앱 시작 로그에는 풀 크기가 찍히지 않으니 설정 이름이 아니라 동작으로 확인한다. 짧은 작업이 제 주기에 도는지, **모든** 작업에서 `Thread.currentThread().getName()`을 찍어 `scheduling-` 이름이 둘 이상 보이는지 본다. 액추에이터가 있으면 `/actuator/scheduledtasks`가 등록된 작업과 주기를 보여 준다.

---

## 3. 오래 걸린 회차 — fixedRate · fixedDelay · cron

`@Scheduled`로 "1초마다"를 적는 법은 셋이다.

| 거는 법                | 다음 회차의 기준                  |
| ---------------------- | --------------------------------- |
| `fixedRate = 1000`     | 앞 회차가 **시작한** 시각부터 1초 |
| `fixedDelay = 1000`    | 앞 회차가 **끝난** 시각부터 1초   |
| `cron = "* * * * * *"` | 달력 시각. 이 식은 "매초 0ms"     |

**cron 식**은 "초 분 시 일 월 요일" 여섯 칸으로 시각을 적는 규칙이다(Spring은 맨 앞에 초가 있다). `0 0 3 * * *`는 매일 3시 0분 0초, `*`는 "모든 값"이다.

**실험 준비** — 한 번에 **3초** 걸리는 작업(DB 없음)을 세 방법으로 "1초마다" 걸고 처음 10초를 본다. 스케줄러 스레드는 4개로 늘려 둔다. 스레드가 모자라서 못 겹치는 것과 구분하려는 것이다. `@Async` · 가상 스레드 변형은 그 설정 하나만 준다. 회차가 시작할 때 "같은 메서드가 지금 몇 개 돌고 있나"(자기 포함)도 찍는다.

> **예측.** 세 방법 각각에서 10초 동안 몇 번 시작할까? 같은 메서드가 겹쳐 돌까(같이 도는 수가 2 이상)? 시작 간격을 1초 · 3초 · 4초 중에서 고른다.
> 그리고 `fixedRate`에 `@Async`를 같이 붙이거나, 가상 스레드를 켜면 겹칠까?

```bash
# SchedLab.java → sc/PeriodLab.java · run()
./gradlew -q schedLab -Pscenario=period
```

<details>
<summary>답 펼치기</summary>

3번 모두 같은 모양이었다. 첫 번째 반복에서 앞의 셋만 옮겼다(전문은 [runbook ② 오래 걸린 회차 — period](runbook.md#-오래-걸린-회차--period)).

```text
## [1] fixedRate
        17ms  scheduling-1        rate     1회  시작 (같이 도는 수 1)
      3027ms  scheduling-1        rate     2회  시작 (같이 도는 수 1)
      6037ms  scheduling-2        rate     3회  시작 (같이 도는 수 1)
      9042ms  scheduling-1        rate     4회  시작 (같이 도는 수 1)
## [2] fixedDelay
        16ms  scheduling-1        delay    1회  시작 (같이 도는 수 1)
      4039ms  scheduling-1        delay    2회  시작 (같이 도는 수 1)
      8053ms  scheduling-2        delay    3회  시작 (같이 도는 수 1)
## [3] cron
       601ms  scheduling-1        cron     1회  시작 (같이 도는 수 1)
      4585ms  scheduling-2        cron     2회  시작 (같이 도는 수 1)
      8587ms  scheduling-1        cron     3회  시작 (같이 도는 수 1)
```

| 거는 법 (3번)              | 10초 안에 시작 | 시작 간격       | 같이 도는 수 최대 |
| -------------------------- | -------------: | --------------- | ----------------: |
| `fixedRate`                |            4번 | 3,005 ~ 3,018ms |                 1 |
| `fixedDelay`               |            3번 | 4,011 ~ 4,023ms |                 1 |
| `cron`                     |            3번 | 3,983 ~ 4,003ms |                 1 |
| `fixedRate` + `@Async`     |           10번 | 991 ~ 1,008ms   |                 4 |
| `fixedRate` + 가상 스레드  |           10번 | 993 ~ 1,005ms   |                 4 |
| `cron` + 가상 스레드       |           10번 | 985 ~ 1,008ms   |                 4 |
| `fixedDelay` + 가상 스레드 |            3번 | 4,014 ~ 4,025ms |                 1 |

- **셋 다 겹치지 않았다.** 스레드가 4개 있어도 같은 작업은 한 번에 하나만 돌았다.
- `fixedRate`는 앞 회차가 끝나자마자 다음 회차를 시작했다(간격 3초). 1초 주기를 못 지키지만, 쉬는 틈도 없다.
- `fixedDelay`는 끝나고 1초를 쉬었다(3초 + 1초 = 4초).
- `cron`은 끝난 **다음의 정각 초**에 시작했다. 첫 회차도 컨텍스트가 뜬 뒤 첫 정각 초(601ms)였다. 3초 일을 마치면 이미 지나간 초 셋은 건너뛰고 다음 초에 돈다. 그래서 간격이 4초에 가깝다.
- **`@Async`를 붙이면 겹쳤다.** 스케줄러 스레드는 일을 `@Async` 실행기(`task-1` ~ `task-8`)에 넘기기만 하고 바로 돌아온다. 그래서 1초마다 새 회차가 시작했고, 3초 일이 셋 · 넷씩 같이 돌았다.
- **가상 스레드에서 `fixedRate` · `cron`도 겹쳤다.** 회차마다 새 가상 스레드(`scheduling-2` ~ `-11`)에 넘겼다. `fixedDelay`만 2절 스케줄러 스레드 실험처럼 한 스레드에서 차례로 돌았다.

</details>

**왜(소스).** `ThreadPoolTaskScheduler`의 `fixedRate`는 JDK `ScheduledThreadPoolExecutor.scheduleAtFixedRate`다. JDK 문서는 "한 회차가 주기보다 오래 걸리면 다음 회차는 늦게 시작할 수 있지만 **동시에 돌지는 않는다**"고 적는다. `cron`은 다음 시각을 **앞 회차가 끝난 시각**부터 계산한다(`CronTrigger.determineLatestTimestamp`가 `lastCompletion`을 쓴다). 그래서 지나간 시각은 건너뛴다.

`@Async`가 겹치게 만든 이유는 "끝"의 뜻이 바뀌어서다. 스케줄러가 보는 회차의 끝은 **실행기에 넘긴 순간**이다. 가상 스레드의 `SimpleAsyncTaskScheduler`도 같다. 클래스 문서가 "작업이 실제로 끝났는지가 아니라 실행 스레드에 넘긴 것만 따라간다"고 적는다. 겹치면 안 되는 작업(같은 행을 고치는 정산)에 `@Async`를 붙이거나 가상 스레드를 켜는 PR은 "이제 겹쳐 돌아도 되나?"를 먼저 묻는다.

### 3-1. 늦어진 회차는 어떻게 되나

`fixedRate`는 늦어진 회차를 버리지 않는다.

**실험 준비** — 같은 출력의 마지막 변형 [8]이다. 3절과 같은 `fixedRate = 1000`(스레드 4개)에 처음 3회만 3초 걸리고, 그다음부터는 0.1초 걸리게 했다. 12초를 본다.

```text
## [8] fixedRate 밀림(처음 3회만 3초)
        15ms  scheduling-1        burst    1회  시작 (같이 도는 수 1)
      3030ms  scheduling-1        burst    2회  시작 (같이 도는 수 1)
      6041ms  scheduling-2        burst    3회  시작 (같이 도는 수 1)
      9049ms  scheduling-1        burst    4회  시작 (같이 도는 수 1)
      9160ms  scheduling-1        burst    5회  시작 (같이 도는 수 1)
      ...
      9699ms  scheduling-1        burst   10회  시작 (같이 도는 수 1)
     10019ms  scheduling-1        burst   11회  시작 (같이 도는 수 1)
     11015ms  scheduling-1        burst   12회  시작 (같이 도는 수 1)
```

3번 모두 같았다. 일이 빨라지자 4회 ~ 10회 **일곱 번이 0.1초 간격으로 쉬지 않고** 돌았다(간격 103 ~ 111ms). 그다음에야 1초 주기(10초 · 11초)로 돌아왔다. 원래 시각표는 0 · 1 · 2 · … 9초인데, 9초까지 밀린 회차를 다 채운 것이다. `fixedRate`의 다음 시각은 "앞 회차가 시작해야 했던 시각 + 1초"라서 그렇다(JDK 문서). 외부 API를 1초에 한 번 부르던 작업이라면, DB가 잠깐 느려졌다가 풀리는 순간 7번을 몰아서 부른다. `fixedDelay` · `cron`은 시각표를 끝난 시각에서 다시 잡으니 이렇게 몰리지 않는다.

**고르는 법.** 겹치거나 몰리면 안 되는 일(정산 · 만료 처리)은 `fixedDelay`나 `cron`이 기본이다. "몇 시에" 돌아야 하면 `cron`, "쉬는 간격"이 중요하면 `fixedDelay`다. `fixedRate`는 짧고 일정한 일(지표 수집)에 쓴다.

### 3-2. cron의 "3시"는 어느 나라 3시인가

cron은 **JVM 기본 시간대**로 읽힌다. 이 노트는 서울 시각의 맥에서 쟀지만, 시간대를 주지 않은 컨테이너의 JVM은 UTC다(Temurin 이미지는 `Etc/UTC`, [날짜 · 시간 노트 4-2절](../datetime/concept.md#4-2-접속-문자열의-시간대-설정)).

**실험 준비** — 같은 `0 0 3 * * *`를 `zone` 없이 · `zone = "Asia/Seoul"`로 걸고, JVM 시간대만 바꿔(`-Duser.timezone`) 스케줄러가 잡은 다음 실행 시각을 찍었다(Docker 없음, 3번 모두 같음, 전문은 [runbook ⑧ cron의 시간대 — zone](runbook.md#-cron의-시간대--zone)). 이 출력은 사건 줄이 아니다. 줄마다 작업(메서드 이름 `noZone` · `seoulZone`) · cron 식 · 다음 실행 시각(UTC = 서울 시각)이다.

```bash
# SchedLab.java → sc/ZoneLab.java · run()
./gradlew -q schedLab -Pscenario=zone
```

```text
## [1] JVM 기본 시간대 Asia/Seoul
   noZone      "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
   seoulZone   "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
## [2] JVM 기본 시간대 UTC
   noZone      "0 0 3 * * *"  다음 실행 12-25 03:00 UTC = 12-25 12:00 서울
   seoulZone   "0 0 3 * * *"  다음 실행 12-25 18:00 UTC = 12-26 03:00 서울
```

`zone`이 없는 "새벽 3시" 작업이 UTC 서버에서는 서울 시각 **정오**, 사용자가 가장 많을 때 돈다. 시각이 중요한 작업은 `@Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")`처럼 `zone`을 적는다.

---

## 4. 작업이 예외를 던지면

**실험 준비** — 1초마다(`fixedRate = 1000`) 도는 "정산" 작업이 홀수 회차(1회 · 3회)에 `IllegalStateException`을 던지게 했다. DB는 없고 이름만 정산이다. 로그 설정은 Boot 기본값(콘솔, INFO) 그대로다. 4회차가 끝날 때까지 보고, 앱 출력에서 레벨별 줄 수와 예외가 남긴 줄을 센다. 출력은 사건 줄 아래에 앱 로그에서 고른 첫 ERROR 줄과, 반복마다 그 줄 수를 센 요약 줄이 붙는다.

> **예측.** 1회가 예외를 던진 뒤 2회는 돌까? 로그에는 무엇이 몇 줄 남을까? ① 아무것도 ② WARN 한 줄 ③ ERROR 한 줄과 스택 트레이스. 그리고 "정산이 실패했다"는 사실을 운영 중에 알려면, 아무 설정이 없을 때 무엇을 봐야 할까?

```bash
# SchedLab.java → sc/ErrorLab.java · run()
./gradlew -q schedLab -Pscenario=error
```

<details>
<summary>답 펼치기</summary>

3번 모두 같았다([runbook ③ 예외 — error](runbook.md#-예외--error)).

```text
## [1] 기본 (설정 없음)
        15ms  scheduling-1        정산     1회  시작
      1016ms  scheduling-1        정산     2회  시작
      1017ms  scheduling-1        정산     2회  끝
      2011ms  scheduling-1        정산     3회  시작
      3020ms  scheduling-1        정산     4회  시작
      3020ms  scheduling-1        정산     4회  끝
   첫 ERROR 줄(로그 그대로, 시각 · pid 뒤를 줄임):
     ERROR 81668 --- [ scheduling-1] o.s.s.s.TaskUtils$LoggingErrorHandler
       : Unexpected error occurred in scheduled task

     java.lang.IllegalStateException: 정산 1회 실패: 거래처 응답 없음
         at com.example.demo.notes.sched.app.ErrorJobs.settle(ErrorJobs.jav…
   1회: 앱 로그 41줄 · ERROR 2줄 · WARN 0줄 · 스택 트레이스 줄 32줄
```

- **다음 회차는 돌았다.** 1회 · 3회가 실패해도 2회 · 4회는 제시각에 시작해 끝났다.
- 요약 줄의 `1회:`는 3번 반복 가운데 첫 번째라는 뜻이다. 4회차까지 실패가 두 번(1 · 3회차)이라 ERROR 2줄이다. 실패 한 번에 **ERROR 한 줄 + 스택 트레이스(예외가 지나온 메서드 목록) 16줄**이 남았다. 로거 이름은 `TaskUtils$LoggingErrorHandler`, 내용은 "Unexpected error occurred in scheduled task"다. 어느 작업이 실패했는지는 스택의 첫 `at` 줄(`ErrorJobs.settle`)을 봐야 안다.
- 그 밖에는 아무것도 없다. 예외는 호출한 쪽으로 돌아가지 않고, 다음 회차가 돌기 때문에 "작업이 멈췄다"는 신호도 없다.

</details>

**왜(소스).** Spring은 반복 작업을 `DelegatingErrorHandlingRunnable`로 감싸 모든 예외(`Throwable`)를 잡는다. 반복 작업의 기본 처리기는 `LOG_AND_SUPPRESS_ERROR_HANDLER`로, ERROR로 로그를 남기고 예외를 **삼킨다**. 그래서 다음 회차가 돈다.

**아무 설정이 없을 때 알 수 있는 방법은 ERROR 로그 한 줄뿐이다.** 로그를 모아 보는 곳에서 "Unexpected error occurred in scheduled task"로 알림을 걸 수 있다. 메트릭은 액추에이터와 Micrometer가 있으면 스케줄 작업마다 `tasks.scheduled.execution` 관측이 생긴다(Spring의 `ScheduledMethodRunnable`이 Micrometer `Observation`으로 감싼다, 소스. 이 실험 앱은 액추에이터가 없어 재지 않았다). 메트릭이 무엇이고 무엇을 남기는지는 [관측 비용 노트 2-4절](../observability/concept.md#2-4-메트릭--미터--태그--시계열--긁기)에 있다.

**처리기를 직접 달면.** 같은 명령의 두 번째 변형은 Boot가 만드는 스케줄러에 `ErrorHandler`를 달았다.

```java
// app/ErrorJobs.java · Handler.errorHandler() · 줄여 옮김
@Bean
ThreadPoolTaskSchedulerCustomizer errorHandler() {
    return scheduler -> scheduler.setErrorHandler(t -> { /* 알림 · 세기 */ });
}
```

```text
## [2] ErrorHandler (스케줄러에 ErrorHandler)
        14ms  scheduling-1        정산     1회  시작
        21ms  scheduling-1        핸들러   1회  실패 IllegalStateException: …
      1017ms  scheduling-1        정산     2회  시작
   1회: 앱 로그 3줄 · ERROR 0줄 · WARN 0줄 · 스택 트레이스 줄 0줄
```

처리기가 예외마다 한 번 불렸고 다음 회차도 돌았다. 대신 **기본 ERROR 로그가 사라졌다**(3번 모두 ERROR 0줄). 처리기는 기본 처리기를 **바꾸는** 것이라, 로그를 남기는 일도 처리기가 해야 한다. 실제로는 로그(예외 포함)와 실패 횟수 메트릭을 같이 남긴다. 작업 하나에만 쓰려면 메서드 안에서 `try`/`catch`로 잡는 것이 더 단순하다. 경계 핸들러가 없는 곳에서 예외가 어떻게 사라지는지는 [실패 신호 노트](../failure-signals/concept.md)가 다룬다.

**안 돈 것을 아는 법.** 예외 로그는 "돌다가 실패"만 잡는다. 스레드가 막힘(2절), 시간대 오류(3-2절), 락이 샘([5절 서버를 둘로 늘리면](#5-서버를-둘로-늘리면)), 모든 서버가 건너뜀(5절)은 아무것도 남기지 않는다. 작업이 **끝까지 성공한 시각**을 DB 행이나 게이지로 남기고, 그 값이 주기보다 오래 바뀌지 않으면 알림을 건다. 작업 안의 외부 호출에는 타임아웃을 준다. 멈추면 그 작업이, 풀이 1이면 모든 작업이 에러 없이 멈춘다.

---

## 5. 서버를 둘로 늘리면

트래픽이 늘어 같은 앱을 두 대로 늘렸다. 앱 안의 `@Scheduled`도 그대로 두 벌이 된다. 스케줄러는 자기 JVM 안만 안다. 다른 서버에서 같은 작업이 도는지는 모른다.

**실험 준비** — 여기서부터 예제가 DB로 옮겨 간다. 4절의 "정산"은 이름뿐이었지만, 두 서버가 같은 일을 하면 무엇이 두 번 생기는지 세려면 결과가 남는 표가 있어야 해서다. MySQL에 표를 반복마다 새로 만든다.

- `orders(id, amount, settled)` — 주문 100건(id 1 ~ 100, `amount` = 1000 × id), 모두 `settled = 0`(안 끝남)
- `payout(id, order_id, server, round, at_ms)` — 지급 행. 빈 표에서 시작하고, `server`에 지급한 서버(`A` · `B`)를 적는다
- `shedlock(name, lock_until, locked_at, locked_by)` — 아래 (c) ShedLock이 쓰는 락 표(ShedLock README의 MySQL 표). 빈 표에서 시작한다

실험의 "정산"은 흔한 모양으로 짰다. 안 끝난 주문을 한 번에 읽고, 한 건씩 지급(payout) 행을 넣고 주문을 끝냄으로 바꾼다. 한 건이 트랜잭션 하나이고, 한 건마다 20ms 쉰다(쉬는 시간만 100건에 약 2초).

```java
// app/LockJobs.java · Work.settleAll() · pay() · 줄여 옮김
List<Integer> ids = jdbc.queryForList(
        "SELECT id FROM orders WHERE settled = 0 ORDER BY id", Integer.class);
for (int id : ids) {
    tx.executeWithoutResult(s -> {
        jdbc.update("INSERT INTO payout(order_id) VALUES (?)", id);
        jdbc.update("UPDATE orders SET settled = 1 WHERE id = ?", id);
    });
}
```

서버 A · B는 같은 jar를 java 프로세스 둘로 띄운 것이다. 둘 다 같은 cron(8초 뒤의 한 초)으로 한 번 돈다. 같은 맥이라 두 서버의 시계는 같다. 정산이 정확히 한 번 됐다면 지급 행은 100, 두 번 지급된 주문은 0이다.

여러 서버가 같은 일을 한 번만 하게 하려면 서버 바깥의 공용 저장소(DB · Redis 등)에 "지금 누가 하는 중"을 적어야 한다. 이것을 **분산 락**이라 한다([트랜잭션 15-1절](../transactions/concept.md#15-1-언제-필요한가)). 이 노트는 이미 쓰는 MySQL 하나로 셋을 비교한다.

| 막는 법           | 어떻게                                                                                                                |
| ----------------- | --------------------------------------------------------------------------------------------------------------------- |
| (a) `GET_LOCK`    | MySQL의 이름 붙은 락. `GET_LOCK('job', 0)`이 1이면 잡음, 0이면 남이 쥠(0초 기다림). 끝나면 `RELEASE_LOCK`             |
| (b) `SKIP LOCKED` | 트랜잭션마다 `… LIMIT 10 FOR UPDATE SKIP LOCKED`로 남이 잠근 행을 건너뛰고 10건씩 집는다                              |
| (c) ShedLock      | `@SchedulerLock(name = "job", lockAtMostFor = "30s")`. 락 표의 행 하나를 "언제까지 내 것"으로 고친 서버만 몸통을 돈다 |

(b)의 `FOR UPDATE`는 읽는 행을 잠그는 SQL이고, `SKIP LOCKED`는 이미 잠긴 행을 기다리지 않고 건너뛰는 옵션이다([트랜잭션 7-6절](../transactions/concept.md#7-6-nowait과-skip-locked--기다리지-않기)).

> **예측.** 세 가지를 적는다. 다 적은 뒤 돌린다.
> - 막지 않으면 지급 행은 몇 개일까? 100 · 150 · 200 중에서 고르고 이유를 한 줄 적는다. 한쪽이 먼저 커밋한 주문은 다른 쪽이 건너뛸 수도 있지 않을까?
> - (a) · (b) · (c)는 각각 몇 개일까? 일한 서버는 하나일까, 둘일까?
> - [5-2 금방 끝나는 작업](#5-2-금방-끝나는-작업--한-서버가-늦게-깨어나면): 금방(약 0.05초) 끝나는 "오늘 보고서 한 행 넣기"를 B만 0.5초 늦게 깨운다. 막지 않음 · (a) · (c) 중 보고서가 한 행만 남는 것은?

```bash
# SchedLab.java → sc/TwiceLab.java · run()
./gradlew -q schedLab -Pscenario=twice
```

<details>
<summary>답 펼치기</summary>

첫 번째 반복에서 앞의 넷을 옮겼다(전문은 [runbook ④ 서버 둘 — twice](runbook.md#-서버-둘--twice)). 시각은 cron이 가리킨 초부터다. 서버가 둘이라 스레드 이름 뒤에 서버 열(`A` · `B`)이 붙는다. 작업 `tick`은 cron으로 깨어나 락을 거치는 부분이고, `정산`은 그 안의 일이다. 이 노트의 출력은 폭에 맞춰 줄 끝의 연결 번호(`conn=`)를 빼고, "ShedLock 이 잠겨 있음"을 "ShedLock 잠김"으로 줄였다.

```text
## [1] 막지 않음
         8ms  scheduling-1        A  tick     1회  깨어남 lock=none
         8ms  scheduling-1        B  tick     1회  깨어남 lock=none
       262ms  scheduling-1        A  정산     1회  읽음 100건
       264ms  scheduling-1        B  정산     1회  읽음 100건
      3534ms  scheduling-1        B  정산     1회  끝 100건
      3563ms  scheduling-1        A  정산     1회  끝 100건
## [2] GET_LOCK
       221ms  scheduling-1        A  tick     1회  락 잡음 (GET_LOCK)
       222ms  scheduling-1        B  tick     1회  건너뜀 (GET_LOCK=0)
      3596ms  scheduling-1        A  정산     1회  끝 100건
## [3] SKIP LOCKED
       244ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 1~10)
       244ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 11~20)
       580ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 21~30)
       ...
      1771ms  scheduling-1        B  정산     1회  끝 50건
      1802ms  scheduling-1        A  정산     1회  끝 50건
## [4] ShedLock
       270ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       281ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 잠김)
      3591ms  scheduling-1        A  정산     1회  끝 100건
```

| 막는 법 (3번)     | 지급 행 | 두 번 지급된 주문 | 일한 서버                | 걸린 시간 |
| ----------------- | ------: | ----------------: | ------------------------ | --------- |
| 막지 않음         | **200** |           **100** | 둘 다 100건씩            | 약 3.5초  |
| (a) `GET_LOCK`    |     100 |                 0 | 하나(반복마다 A · B · A) | 약 3.6초  |
| (b) `SKIP LOCKED` |     100 |                 0 | **둘이 50건씩 나눔**     | 약 1.8초  |
| (c) ShedLock      |     100 |                 0 | 하나(반복마다 A · A · B) | 약 3.6초  |

- **막지 않으면 3번 모두 정확히 두 배**였다. 두 서버가 같은 ms에 깨어나 같은 100건을 읽었고, 각자 100건을 지급했다. 주문의 `settled`는 둘 다 1로 바꿨으니 주문 표만 보면 아무 이상이 없다.
- (a) · (c)는 먼저 잡은 쪽만 일했다. 진 쪽은 **알리지 않고 건너뛰었다.** 어느 서버가 이길지는 반복마다 달랐다.
- (b)는 "한 번만"이 아니라 "**둘이 나눠 한 번씩**"이다. 두 서버가 10건씩 번갈아 집어 50건씩 처리했고, 그래서 시간도 절반이었다. 겹친 주문은 없었다.

</details>

세 방법은 "무엇을 잠그나"가 다르다.

- (a)는 **DB 연결(세션)** 에 락이 붙는다. 잡은 연결로 놓아야 한다. 실험 코드는 `ds.getConnection()`으로 연결 하나를 따로 쥐고 그 연결로 잡고 놓았다(따로 꺼낸 연결로 놓으면 풀이 바쁠 때 락이 남는다, [5-4 GET_LOCK을 JdbcTemplate으로 잡고 놓으면](#5-4-get_lock을-jdbctemplate으로-잡고-놓으면)). 놓지 못하고 서버가 죽어도 연결이 닫히면 MySQL이 곧 풀어 준다(SIGKILL 뒤 약 20ms, [6절 일하던 서버가 죽으면](#6-일하던-서버가-죽으면)).
- (b)는 **처리할 행**을 잠근다. 서버를 늘리면 일이 나뉘어 빨라진다. 대신 일을 "행 하나 = 일 하나"로 쪼갤 수 있어야 하고, 한 번에 읽고 하나씩 처리하던 코드를 묶음 단위 트랜잭션으로 바꿔야 한다. 여러 워커가 표 하나를 나눠 처리하는 실험은 [두 번 쓰기 노트 4-3절](../dual-write/concept.md#4-3-실험--릴레이-워커-여러-개)에 있다.
- (c)는 **표의 행 하나**에 "언제까지(`lock_until`) 누구(`locked_by`)"를 적는다. 처음엔 행을 `INSERT IGNORE`로 넣고, 이미 있으면 `UPDATE shedlock SET lock_until = 지금 + lockAtMostFor, … WHERE name = 'job' AND lock_until <= 지금`으로 잡는다. 바뀐 행이 1이면 잡은 것이다(ShedLock `SqlStatementsSource`, 소스). 몸통이 끝나면 `lock_until`을 "지금"으로 되돌려 놓는다.

**건너뛴 서버의 로그.** (c)에서 진 쪽은 ShedLock이 DEBUG로만 남긴다("Not executing 'job'. It's locked.", `DefaultLockingTaskExecutor`, 소스). 기본 로그 수준에서는 아무 줄도 없다. 실험 코드는 몸통이 불렸는지를 따로 봐서 "건너뜀"을 찍었다.

### 5-1. 시계가 어긋나면 — ShedLock의 "지금"은 누구의 시계인가

(c)의 "지금"은 두 가지로 정할 수 있다. 앱 서버의 시계(기본)거나, `usingDbTime()`을 켜면 DB의 `UTC_TIMESTAMP(3)`이다(소스).

**실험 준비** — 같은 명령의 [5] · [6]은 5절의 표와 주문 100건 그대로, B의 ShedLock 시계만 60초 빠르게(+60초) 옮기고(`ClockProvider.setClock`), B를 0.3초 늦게 깨웠다. 실제 서버의 시계가 NTP(시계를 맞추는 프로토콜) 문제로 어긋난 경우를 흉내 낸 것이다. 아래는 1회의 줄을 고른 것이고, 요약 줄은 일부 항목만 옮겼다(전문은 [runbook ④ 서버 둘 — twice](runbook.md#-서버-둘--twice)).

```text
## [5] ShedLock 앱 시계 · B 시계 +60초 · B 0.3초 늦게
       283ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       295ms  scheduling-1        A  정산     1회  읽음 100건
       695ms  scheduling-1        B  tick     1회  락 잡음 (ShedLock)
       710ms  scheduling-1        B  정산     1회  읽음 87건
   1회: 지급 행 187 (A 100 · B 87) · 두 번 지급된 주문 87건
## [6] ShedLock DB 시계 · B 시계 +60초 · B 0.3초 늦게
       291ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       546ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 잠김)
   1회: 지급 행 100 (A 100 · B 0) · 두 번 지급된 주문 0건
```

앱 시계를 쓰면 3번 모두 B가 **A가 쥔 락을 다시 잡았다**(두 번 지급 87 · 90 · 87건). A는 `lock_until`을 "A의 지금 + 30초"로 적었다. B의 시계로는 그 시각이 이미 지났다(60초 앞서 있으니). 그래서 `lock_until <= 지금`이 B에게는 참이었다. DB 시계를 쓰면 두 서버가 같은 "지금"을 보니 3회 모두 B가 건너뛰었다. 서버 시계가 `lockAtMostFor`보다 크게 어긋나면 락이 없는 것과 같다. ShedLock을 쓴다면 `usingDbTime()`을 켠다.

### 5-2. 금방 끝나는 작업 — 한 서버가 늦게 깨어나면

5절의 정산은 3초 넘게 걸려서 두 서버의 락 시도가 겹쳤다. 작업이 아주 짧으면 어떨까. "오늘 보고서 한 행 넣기"(약 0.05초)를 같은 cron으로 걸고, B만 0.5초 늦게 깨운다. 스케줄러 스레드가 다른 작업으로 바빠서(2절), GC(쓰레기 수거) 멈춤, 시계 차이로 실제로 생기는 늦음이다.

**실험 준비** — 예제가 정산에서 보고서로 바뀐다. 일이 짧아야 해서, 표 `report(id, day, server, at_ms)`에 오늘 날짜(`CURDATE()`) 행 하나를 넣고 50ms 쉬는 것이 일의 전부다. `report`는 반복마다 빈 표로 새로 만든다. 변형은 막지 않음 · (a) `GET_LOCK` · (c) ShedLock `lockAtLeastFor=0s` · `5s` · 막지 않음 + `UNIQUE(day)` 다섯이다. 보고서가 하루 한 번만 됐다면 `report`는 한 행이다. 출력의 작업 `보고`가 보고서를 넣는 일이고, `넣음 1행`의 숫자는 INSERT가 넣은 행 수다.

```bash
# SchedLab.java → sc/TwiceLab.java · run() (atLeast = true)
./gradlew -q schedLab -Pscenario=atleast
```

<details>
<summary>답 펼치기</summary>

3번 모두 같았다([runbook ⑤ 금방 끝나는 작업 — atleast](runbook.md#-금방-끝나는-작업--atleast)).

```text
## [2] GET_LOCK
       211ms  scheduling-1        A  tick     1회  락 잡음 (GET_LOCK)
       298ms  scheduling-1        A  보고     1회  넣음 1행
       299ms  scheduling-1        A  tick     1회  락 놓음
       712ms  scheduling-1        B  tick     1회  락 잡음 (GET_LOCK)
       798ms  scheduling-1        B  보고     1회  넣음 1행
## [4] ShedLock lockAtLeastFor=5s
       227ms  scheduling-1        A  tick     1회  락 잡음 (ShedLock)
       289ms  scheduling-1        A  보고     1회  넣음 1행
       744ms  scheduling-1        B  tick     1회  건너뜀 (ShedLock 잠김)
```

| 막는 법 (3번)                    | 보고 행 |
| -------------------------------- | ------: |
| 막지 않음                        |   **2** |
| (a) `GET_LOCK`                   |   **2** |
| (c) ShedLock `lockAtLeastFor=0s` |   **2** |
| (c) ShedLock `lockAtLeastFor=5s` |       1 |
| 막지 않음 + `UNIQUE(day)`        |       1 |

- (a)와 `lockAtLeastFor=0s`(기본값)는 **막지 않은 것과 같았다.** A가 0.3초 만에 일을 끝내고 락을 놓았고, 0.5초에 깨어난 B는 0.7초에 빈 락을 잡았다. 락은 일이 **도는 동안**만 있었다.
- `lockAtLeastFor=5s`는 A가 일을 끝낸 뒤에도 락을 5초 더 쥐었다. B는 건너뛰었다.
- 락 없이 `report` 표에 `UNIQUE(day)`를 걸고 `INSERT IGNORE`(유니크 키에 걸리면 오류 대신 0행으로 넘어가는 INSERT)로 넣어도 한 행이었다. B의 `INSERT`는 0행을 넣었다.

</details>

`lockAtLeastFor`는 "일이 일찍 끝나도 이만큼은 락을 쥐고 있어라"다. 몸통이 끝나면 `lock_until`을 "지금"이 아니라 `locked_at + lockAtLeastFor`와 지금 중 늦은 쪽으로 적는다(소스). ShedLock 문서는 이 값을 서버 사이의 시계 차이보다 길게 두라고 하고, 15분마다 도는 작업에 `lockAtMostFor`와 `lockAtLeastFor`를 둘 다 14분으로 준 예를 든다. 주기보다 짧아야 한다. 주기 이상이면 같은 서버의 다음 정상 회차도 건너뛴다. 문서는 `usingDbTime()`도 "강하게 권한다". 5절의 정산이 겹치지 않은 것은 작업이 길어서였을 뿐, 같은 코드라도 데이터가 적은 날에는 이 모양이 된다.

### 5-3. 락보다 먼저 볼 것 — 두 번 돌아도 한 번처럼

정산은 "안 끝난 것만 고른다"는 조건이 있으니 늦게 돈 서버는 고를 것이 없을 것 같다. 하지만 5절 [1] 막지 않음과 5-1 ShedLock 앱 시계에서 두 번 지급이 나왔다. 두 서버가 같은 목록을 **이미 읽어 들고** 있었고, `UPDATE orders SET settled = 1 WHERE id = ?`에 상태 조건이 없었기 때문이다.

**실험 준비** — 같은 명령의 [7] · [8]은 [1] 막지 않음과 [5] ShedLock 앱 시계에 상태 조건을 더한 변형이다. 표와 주문 100건은 5절 그대로이고, 정산의 한 건만 이렇게 바꿨다([runbook ④ 서버 둘 — twice](runbook.md#-서버-둘--twice) 뒤쪽).

```java
// app/LockJobs.java · Work.pay() · 일부 (guard = true), 줄여 옮김
int n = jdbc.update(
        "UPDATE orders SET settled = 1 WHERE id = ? AND settled = 0", id);
if (n == 1) {
    jdbc.update("INSERT INTO payout(order_id) VALUES (?)", id);
}
```

| 변형 (3번)                        | 지급 행 | 두 번 지급 | 상태 조건이 없을 때               |
| --------------------------------- | ------: | ---------: | --------------------------------- |
| 막지 않음 + 상태 조건             |     100 |          0 | 200 · 100 (5절 막지 않음)         |
| ShedLock 앱 시계 누수 + 상태 조건 |     100 |          0 | 187 ~ 190 · 87 ~ 90 (5-1 앱 시계) |

락은 그대로 새도 두 번 지급은 0이었다. InnoDB의 `UPDATE`는 최신 커밋 값을 보니, 다른 서버가 이미 끝낸 주문은 0행이 바뀐다. 5-2 금방 끝나는 작업의 `UNIQUE(day)`도 같은 생각이다. 같은 일을 여러 번 해도 결과가 한 번과 같은 성질을 **멱등**이라 한다([두 번 쓰기 노트 5-4절](../dual-write/concept.md#5-4-유니크-키를-먼저-넣고-같은-트랜잭션에서-처리)). 분산 락은 "대개 한 번"을 만들고, 멱등이 "두 번 돌아도 괜찮음"을 만든다. 락은 낭비(같은 일을 두 서버가 하는 비용)를 줄이는 쪽이다.

| 고르는 순서        | 일의 모양          | 쓰는 것                       | 이 노트에서 샌 곳                     |
| ------------------ | ------------------ | ----------------------------- | ------------------------------------- |
| 1. 먼저            | 모든 작업          | 상태 조건 · 유니크 키         | —                                     |
| 2. 행마다          | 정산 · 만료 · 발송 | `SKIP LOCKED`로 나누기        | 새지 않음(둘 다 돈다)                 |
| 3. 회차마다 한 번  | 보고서 · 집계      | ShedLock, 회차 시각 유니크 키 | 앱 시계(5-1), `lockAtLeastFor=0`(5-2) |
| 4. 표를 못 더할 때 | 위와 같음          | `GET_LOCK`(같은 연결로)       | 짧은 작업(5-2), 다른 연결(5-4)        |

### 5-4. GET_LOCK을 JdbcTemplate으로 잡고 놓으면

가장 흔한 `GET_LOCK` 코드는 `jdbcTemplate.queryForObject("SELECT GET_LOCK(...)")`로 잡고 같은 식으로 놓는 것이다. 트랜잭션 밖의 JdbcTemplate는 **문장마다** 풀에서 연결을 꺼냈다가 돌려준다.

**실험 준비** — 서버 하나, Hikari 풀 10개로 20회 잡고 놓았다. 표는 없다. 한 회는 `GET_LOCK('pjob', 0)` → 200ms 일 → `RELEASE_LOCK` → 풀 밖의 연결에서 `IS_USED_LOCK`으로 누가 락을 쥐고 있나 보기다. "웹 요청"은 스레드 12개가 같은 풀로 짧은 쿼리(`SELECT SLEEP(0.005)`)를 계속 부르는 것으로 흉내 냈다(전문은 [runbook ⑨ GET_LOCK과 커넥션 풀 — poollock](runbook.md#-get_lock과-커넥션-풀--poollock)). 잡은 연결로 놓았다면 매회 `RELEASE_LOCK=1`이고 놓은 뒤 쥔 연결은 0이어야 한다. 출력은 회마다 한 줄이다. `GET_LOCK=` · `RELEASE_LOCK=`은 함수가 돌려준 값, 바로 뒤 `conn=`은 그 문장이 실제로 돈 연결 번호(`CONNECTION_ID()`), `놓은 뒤 쥔 연결`은 놓은 뒤에도 락을 쥔 연결 번호다(0이면 아무도 안 쥠).

```bash
# SchedLab.java → sc/PoolLockLab.java · run()
./gradlew -q schedLab -Pscenario=poollock
```

```text
## [2] JdbcTemplate 으로 따로 · 웹 스레드 12 (풀 10)
    1회  GET_LOCK=1 conn=4086 | RELEASE_LOCK=0 conn=4089 | 놓은 뒤 쥔 연결=4086
    2회  GET_LOCK=0 conn=4091 | RELEASE_LOCK=0 conn=4090 | 놓은 뒤 쥔 연결=4086
```

| 변형 (3번, 20회씩)                             | RELEASE_LOCK=1 | 놓은 뒤에도 락이 남음 |
| ---------------------------------------------- | -------------: | --------------------: |
| JdbcTemplate로 따로 · 다른 일 없음             |   20 · 20 · 20 |             0 · 0 · 0 |
| JdbcTemplate로 따로 · 웹 스레드 12             |  **1 · 5 · 5** |      **20 · 19 · 15** |
| 같은 연결(`ConnectionCallback`) · 웹 스레드 12 |   20 · 20 · 20 |             0 · 0 · 0 |

- 풀에 여유가 있으면 방금 돌려준 연결이 다시 와서 **우연히 맞는다.** 로컬 · 테스트가 여기에 해당한다.
- 풀이 바쁘면 놓기가 다른 연결로 가서 `RELEASE_LOCK = 0`(남의 락)을 돌려받고, 락은 웹 요청을 처리하는 풀 연결에 남는다. 그 뒤로는 같은 서버도 `GET_LOCK = 0`을 받아 **작업이 에러 없이 멈춘다.** 앱을 끝내 연결이 닫히자 풀렸다. 앱이 살아 있으면 그 연결이 은퇴할 때(Hikari `maxLifetime` 기본 30분)까지 남을 것이다(추론).
- 고치는 법은 연결 하나를 직접 쥐거나(`ConnectionCallback`, 위 표의 셋째 줄) 트랜잭션 하나 안에서 잡고 놓는 것이다. 커밋은 `GET_LOCK`을 풀지 않으니 놓기를 빠뜨리면 똑같이 샌다(검토 실측). `RELEASE_LOCK`의 반환값도 본다.

---

## 6. 일하던 서버가 죽으면

락을 쥔 서버가 일을 하다 사라지면 어떻게 될까. 배포의 SIGKILL, 메모리 초과로 커널이 죽이는 경우(종료 코드 137, [배포 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill))가 이 모양이다.

**실험 준비** — 5절의 표 · 주문 100건(반복마다 새로)과 정산을 조금 바꿔 쓴다. 한 건마다 50ms 쉬고(100건이면 5초), 두 서버 모두 cron `* * * * * *`(매초)로 계속 시도한다. 일하던 서버가 30건째(SKIP LOCKED는 20건째)를 찍는 순간 지휘자가 그 프로세스에 SIGKILL(`kill -9`)을 보낸다. ShedLock은 `lockAtMostFor = 30s`다. 그리고 세 가지를 잰다.

- 락 풀림: (a)는 `IS_FREE_LOCK('job')`이 1이 될 때, (c)는 `shedlock` 표의 `lock_until`이 지날 때(10ms마다 확인)
- 남은 서버가 이어 받음: 남은 서버가 처음 락을 잡거나 묶음을 집은 시각
- 끝난 뒤의 지급 행 · 두 번 지급 · 안 끝난 주문

> **예측.** 1절 먼저 찍어 보기의 5번부터 답한다. (a) · (b) · (c) 각각, 남은 서버는 SIGKILL 몇 초 뒤에 이어 받을까? ① 1초 안 ② 수 초 ③ 30초쯤. 끝난 뒤 두 번 지급된 주문이 생길까? 죽은 서버가 처리하던 그 한 건은?

```bash
# SchedLab.java → sc/KillLab.java · run()
./gradlew -q schedLab -Pscenario=kill
```

<details>
<summary>답 펼치기</summary>

첫 번째 반복의 출력이다(전문은 [runbook ⑥ 일하던 서버를 죽이면 — kill](runbook.md#-일하던-서버를-죽이면--kill)). 시각은 SIGKILL을 보낸 순간부터, 음수는 그 전이다. 남은 서버의 "건너뜀"은 처음과 마지막만 옮겼다.

```text
## [1] GET_LOCK — 30건째에서 죽임
      -159ms  scheduling-1        A  tick     3회  건너뜀 (GET_LOCK=0)
         0ms  ── SIGKILL ──
       843ms  scheduling-1        A  tick     4회  락 잡음 (GET_LOCK)
       855ms  scheduling-1        A  정산     4회  읽음 70건
      5386ms  scheduling-1        A  정산     4회  끝 70건
## [2] SKIP LOCKED — 20건째에서 죽임
        -4ms  scheduling-1        A  정산     1회  묶음 10건 잠금 (id 51~60)
        -4ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 41~50)
         0ms  ── SIGKILL ──
       620ms  scheduling-1        B  정산     1회  묶음 10건 잠금 (id 51~60)
      3708ms  scheduling-1        B  정산     1회  끝 80건
## [3] ShedLock lockAtMostFor=30s — 30건째에서 죽임
   죽이기 직전 lock_until 까지 28043ms
       784ms  scheduling-1        B  tick     4회  건너뜀 (ShedLock 잠김)
              … 건너뜀 26번 더
     27784ms  scheduling-1        B  tick    31회  건너뜀 (ShedLock 잠김)
     28789ms  scheduling-1        B  tick    32회  락 잡음 (ShedLock)
     33329ms  scheduling-1        B  정산    32회  끝 70건
```

| 막는 법 (3번)     | 락 풀림                | 남은 서버가 이어 받음 | 지급 행 | 두 번 지급 | 안 끝난 주문 |
| ----------------- | ---------------------- | --------------------- | ------: | ---------: | -----------: |
| (a) `GET_LOCK`    | +17 ~ 23ms             | +837 ~ 859ms          |     100 |          0 |            0 |
| (b) `SKIP LOCKED` | (연결 정리 +19 ~ 20ms) | +609 ~ 620ms          |     100 |          0 |            0 |
| (c) ShedLock      | **+28.0 ~ 28.1초**     | **+28.8초**           |     100 |          0 |            0 |

- **(a)는 SIGKILL 뒤 약 20ms(17 ~ 23ms)에 락이 풀렸다.** 프로세스가 죽으면 운영체제가 그 프로세스의 소켓을 닫고, MySQL은 연결이 끊긴 것을 보고 그 세션의 락을 풀었다(processlist에서 연결이 사라진 시각과 같았다). 남은 서버는 다음 매초 시도(0.8초쯤 뒤)에 잡았다.
- **(b)는 죽은 서버가 잠갔던 10건이 롤백되어 풀렸다.** 죽기 직전 A가 잠근 51 ~ 60번을, B가 자기 묶음을 끝낸 다음 묶음(0.6초 뒤)에서 집었다.
- **(c)는 `lock_until`까지 기다렸다.** 죽기 직전 남은 시간이 28초였고, 그 28초 동안 남은 서버는 매초 깨어나 건너뛰었다. 락 표의 행은 죽은 서버가 지울 수 없으니 `lockAtMostFor`가 지나야 풀린다.
- **셋 다 두 번 지급은 0이었다.** 죽은 서버가 이미 커밋한 30건(SKIP LOCKED는 20건)은 남았다. (a) · (c)는 30건째를 커밋하고 다음 건 전에 쉬는 사이에 죽어 열린 트랜잭션이 없었고, (b)는 막 잠근 묶음(51 ~ 60)이 커밋 전이라 롤백됐다. 남은 서버는 `settled = 0`인 나머지 70건(80건)만 읽었다.

</details>

**두 번 지급이 없었던 이유는 락이 아니라 일의 모양이다.** 한 건 = 트랜잭션 하나이고, "안 끝난 것만 고른다"는 조건이 있었고, 죽은 서버와 남은 서버의 회차가 겹치지 않았다. 그래서 커밋된 건은 끝난 것으로, 안 된 건은 안 끝난 것으로 남았다. 100건을 트랜잭션 하나로 묶으면 30건째에서 죽였을 때 지급 0 · 안 끝난 주문 100으로 처음부터 다시 한다(검토 실측). DB 밖으로 나간 일(문자 발송 · 외부 결제 API)은 롤백되지 않는다. 그 경우는 [두 번 쓰기 노트 3절](../dual-write/concept.md#3-실험--저장과-발송-사이에서-죽이기)의 장면이 된다.

**`lockAtMostFor`를 고르는 법.** (c)는 작업이 정상적으로 가장 오래 걸리는 시간보다 **길어야** 한다. 짧으면 일이 아직 도는 중에 락이 풀려 다른 서버가 같은 일을 시작한다. 길면 서버가 죽었을 때 그만큼 아무도 일을 하지 않는다. 이 실험의 30초는 그 비용이 28초로 보인 것이다. 실제 소요 시간의 최댓값을 재서(4절의 성공 시각 기록) 2 ~ 3배를 둔다. 날마다 크게 다르면 shedlock-core의 `KeepAliveLockProvider`가 도는 동안 락을 늘려 간다.

**프로세스가 아니라 기계가 사라지면.** (a)가 약 20ms 만에 풀린 것은 운영체제가 소켓을 정상으로 닫아 줬기 때문이다. 전원이 나가거나 네트워크가 끊겨 연결이 닫히지 않으면, MySQL은 그 연결이 죽은 줄 모른다. 연결이 열려 있으면 락은 남고, `wait_timeout`(이 컨테이너 28800초 = 8시간)이 지나 서버가 연결을 끊어야 풀린다. 세션 값을 5초로 두니 약 5초 뒤 풀렸고, 그동안 잠든 앱은 아무것도 몰랐다(검토 실측). 곧 앱은 살아 있는데 락만 풀릴 수도 있다. (c)는 이런 경우에도 `lockAtMostFor` 뒤에는 반드시 풀린다. 어느 쪽이든 멱등([5-3 락보다 먼저 볼 것](#5-3-락보다-먼저-볼-것--두-번-돌아도-한-번처럼))이 마지막 안전망이다.

---

## 7. 배포 중에 돌던 작업

배포는 옛 앱에 SIGTERM을 보내 "정리하고 끝내라"고 한다([배포 2-2 · 2-3절](../deploy/concept.md#2-3-spring-boot가-내려가는-순서)). 그 순간 돌던 `@Scheduled` 작업은 어떻게 될까.

**실험 준비** — 실험 작업은 `@Scheduled(initialDelay = 300, fixedDelay = 1시간)`으로 시작 0.3초 뒤 한 번 돈다. 1초마다 `step` 표에 단계 하나를 적고(i단계 = `step` 값이 i인 행), 다 하면 "끝" 행(`step` = 0)을 적는다. `step(id, step, at_ms)` 표는 반복마다 빈 표로 새로 만든다. 2단계를 적은 순간 지휘자가 SIGTERM을 보낸다. 변형은 이렇다.

- 기본 · 10단계(남은 일 약 8초), 기본 · 40단계(약 38초): 설정 없음
- await · 10단계 / 40단계: `spring.task.scheduling.shutdown.await-termination=true` + `await-termination-period=60s`
- await만 · 10단계: `await-termination=true`(기간은 주지 않음)
- 가상 스레드 · 10단계: `spring.threads.virtual.enabled=true`
- cron · 10단계: 작업을 `cron = "* * * * * *"`로 걸고 첫 회차만 일한다. 가상 스레드 · cron, 가상 · cron · await(+기간 60초)도 돌렸다

`await-termination`은 이름 그대로 "끝날 때 남은 작업을 기다려라"는 설정이다.

> **예측.** 1절 먼저 찍어 보기의 6번부터 답한다. 기본 · 10단계는 끝 행까지 적을까? 기본 · 40단계는 몇 단계까지 적을까? "기다려라"를 켠 await만 · 10단계는 기본보다 더 기다릴까, 덜 기다릴까? 가상 스레드에서 `fixedDelay` 작업과 `cron` 작업은 같은 결과일까(3절 오래 걸린 회차의 가상 스레드 변형을 떠올린다)?

```bash
# SchedLab.java → sc/ShutdownLab.java · run()
./gradlew -q schedLab -Pscenario=shutdown
```

<details>
<summary>답 펼치기</summary>

3번 반복의 범위다([runbook ⑦ 배포 중 — shutdown](runbook.md#-배포-중--shutdown)). 종료 코드는 모두 143(= 128 + 15, SIGTERM을 받고 끝남, [배포 2-2절](../deploy/concept.md#2-2-신호--sigterm과-sigkill))이다. cron 세 줄은 뒤에 더한 변형이라 따로 돌렸다.

| 변형 (3번)             | 적힌 단계 | 끝 행 | SIGTERM 뒤 끝나기 | 작업의 마지막 모습     |
| ---------------------- | --------: | ----: | ----------------- | ---------------------- |
| 기본 · 10단계          |     10/10 |     1 | 9.10 ~ 9.13초     | 끝 행 적음             |
| 기본 · 40단계          |     31/40 |     0 | 30.06 ~ 30.07초   | 31단계 뒤 **인터럽트** |
| await · 10단계         |     10/10 |     1 | 9.11 ~ 9.15초     | 끝 행 적음             |
| await · 40단계         |     40/40 |     1 | 39.46 ~ 39.49초   | 끝 행 적음             |
| **await만 · 10단계**   |  **2/10** | **0** | **0.04초**        | **2단계에서 사라짐**   |
| 가상 스레드 · 10단계   |     10/10 |     1 | 9.50 ~ 9.53초     | 끝 행 적음             |
| cron · 10단계          |     10/10 |     1 | 9.11 ~ 9.14초     | 끝 행 적음             |
| **가상 스레드 · cron** |  **2/10** | **0** | **0.41초**        | **2단계에서 사라짐**   |
| 가상 · cron · await    |     10/10 |     1 | 9.47 ~ 9.53초     | 끝 행 적음             |

기본 · 40단계의 첫 번째 반복 로그(시각은 SIGTERM부터, 줄 끝은 앱 로그에서 채움):

```text
         5ms  셧다운 훅           앱       0회  컨텍스트 닫기 시작
     30022ms  scheduling-1        긴작업   1회  31단계 뒤 인터럽트
   로그  +30021ms INFO Shutdown phase 1073741823 ends with 1 bean still
                  running after timeout of 30000ms: [taskScheduler]
   로그  +30022ms INFO HikariPool-1 - Shutdown initiated...
```

- **기본 설정은 돌던 작업을 기다렸다.** 10단계는 끝 행까지 적고 9.1초에 끝났다. 새 회차는 시작하지 않았다.
- 기다리는 데는 **30초 한도**가 있었다. 40단계는 30초에 "phase … still running after timeout of 30000ms" 한 줄과 함께 인터럽트되어 31단계에서 멈췄다. 끝 행은 없다.
- `await-termination`과 기간 60초를 같이 주면 40단계도 끝까지 갔다(39.5초). 30초 한도 대신 60초 한도가 쓰였다.
- **`await-termination=true`만 주면 0.04초 만에 끝났다.** 작업은 2단계에서 사라졌다. 인터럽트도 예외도 로그도 없다. "기다려라"를 켰더니 아예 기다리지 않았다.
- 가상 스레드는 `fixedDelay` 작업이면 끝까지 기다렸다. **`cron` 작업이면 기다리지 않았다.** 0.41초 만에 JVM이 끝났고 작업은 2단계에서 사라졌다. 같은 cron도 가상 스레드가 아니면 끝까지 갔고, 가상 스레드여도 await-termination과 기간을 주면 끝까지 갔다. 가상 스레드 줄이 0.4초쯤 더 걸린 것은 작업과 무관한 JVM 종료 시간이다([runbook 단서 — 확인한 것과 소스 · 추론](runbook.md#단서--확인한-것과-소스--추론)).

</details>

**순서(소스).** Boot가 만드는 `ThreadPoolTaskScheduler`(Spring 6.2)는 SIGTERM 뒤 이렇게 내려간다. [배포 노트 6-2절](../deploy/concept.md#6-2-왜-기다려라를-켰더니-더-잃나)의 `@Async` 실행기와 같은 부모 클래스(`ExecutorConfigurationSupport`)다. 번호는 [배포 노트 2-3절 Spring Boot가 내려가는 순서](../deploy/concept.md#2-3-spring-boot가-내려가는-순서) 그림의 단계 번호다.

```text
기본                                   await-termination=true
-----------------------------------    -----------------------------------
② 컨텍스트 닫힘 이벤트: 새 회차 막음     ② 이벤트: "나중에 멈춤"으로 표시
③ 생명주기 단계:                         ③ 생명주기 단계: 건너뜀
   돌던 작업을 최대 30초 기다림
④ 빈 파괴: 남은 작업에 인터럽트          ④ 빈 파괴: 남은 작업을 기다림
                                            — 기간이 없으면 0초
```

- ③의 30초는 배포 노트의 그 단계 제한(`spring.lifecycle.timeout-per-shutdown-phase`, 기본 30초)이다. 스케줄러 설정이 아니다.
- `await-termination`을 켜면 기다림이 ④로 밀리고, 길이는 `await-termination-period`가 정한다. Boot는 기간을 주지 않으면 스케줄러의 기다리는 시간을 바꾸지 않는다(`ThreadPoolTaskSchedulerBuilder`). 그 기본값이 0이라 ④는 기다리지 않고 돌아왔고, 셧다운 훅이 끝나자 JVM이 남은 스레드를 함께 멈췄다([배포 노트 6-3절](../deploy/concept.md#6-3-가상-스레드--소리-없이-0개)과 같은 끝).
- 가상 스레드의 `SimpleAsyncTaskScheduler`는 넘긴 `fixedRate` · `cron` 작업을 멈추지도 기다리지도 않는다(3절 가상 스레드 변형, 클래스 문서). 넘긴 작업을 기다리게 하는 것은 `setTaskTerminationTimeout`이고, Boot는 `await-termination=true`일 때만 기간을 이 값으로 넘긴다(`TaskSchedulingConfigurations`, 소스). 그래서 설정이 없으면 스케줄러가 바로 닫혔고, 셧다운 훅이 끝나자 JVM이 도는 작업의 스레드까지 함께 멈췄다(데몬 여부와 상관없다, 배포 노트 6-3절). `fixedDelay`는 스케줄러 스레드 안에서 돌기 때문에 기다렸다. 가상 스레드의 `fixedRate` 작업도 `cron`처럼 기다리지 않았다(검토 실측).
- 배포 노트 6-2절에서는 await를 켜자 실행기가 기다리는 동안 DB 풀이 먼저 닫혀 일을 전부 잃었다. 이 앱에서는 await · 10단계 · 40단계 모두 DB에 끝까지 적었다. ④는 빈을 대체로 **만든 순서의 반대**로 없애는데(기대는 빈이 있으면 그것을 먼저), 이 앱에서는 스케줄러가 DataSource보다 늦게 만들어져(빈 생성 로그로 확인, runbook ⑦ 배포 중 — shutdown) 먼저 없어졌기 때문이다. 빈 구성이 다른 앱에서는 결과가 다를 수 있다.

**종료 예산.** 위의 9초 · 30초 · 39초는 플랫폼이 기다려 줄 때의 이야기다. 쿠버네티스 기본 30초, `docker stop` 기본 10초가 지나면 SIGKILL이 와서 6절(일하던 서버가 죽으면)과 같아진다([배포 5절](../deploy/concept.md#5-종료-예산--기다려-주는-시간을-넘으면)). 기본 · 40단계는 단계 제한(30초)과 쿠버네티스 예산(30초)이 거의 같아 어느 쪽에 끊길지 모른다. preStop의 `sleep`도 이 예산에서 빠진다. SIGKILL로 끝나면 ShedLock의 락은 `lockAtMostFor`까지 남아, 새로 뜬 서버들도 그동안 그 작업을 건너뛴다(6절).

**서버가 한 대여도.** 롤링 배포 중에는 새 앱과 아직 내려가는 옛 앱이 함께 떠 있다(위의 최대 30초). 그사이 cron 시각이 오면 두 대가 돈다. 쿠버네티스 `replicas: 1`이어도 기본 롤링 업데이트는 새 파드를 먼저 띄우고 옛 파드를 내린다([배포 노트 2-1절](../deploy/concept.md#2-1-배포-한-번에-일어나는-일)). 그래서 5절(서버를 둘로 늘리면)의 두 번 실행은 "서버를 늘린 날"만의 이야기가 아니다.

**끊겨도 다시 돌릴 수 있게.** 어떤 설정도 "작업이 반드시 끝까지 간다"를 보장하지 않는다. 그래서 작업을 끊겨도 되게 짠다. 6절의 정산처럼 작은 단위로 커밋하고, 다음 회차가 "안 끝난 것"부터 이어 가게 하고, 같은 일을 두 번 해도 결과가 같게 한다(멱등, [두 번 쓰기 노트 5-4절](../dual-write/concept.md#5-4-유니크-키를-먼저-넣고-같은-트랜잭션에서-처리)).

---

## 8. 할 수 있다 · PR에서 물어볼 것

- [ ] 노트를 닫고, 아무 설정 없는 Boot 앱의 스케줄러 스레드 수와 그 때문에 생기는 일을 한 문장으로 말할 수 있다
- [ ] 3초 걸리는 작업을 `fixedRate` · `fixedDelay` · `cron`으로 "1초마다" 걸었을 때 시작 간격을 각각 말하고, `@Async`를 붙이면 무엇이 달라지는지 말할 수 있다
- [ ] `@Scheduled` 작업의 예외가 어디에 남고, 처리기를 달면 무엇이 사라지는지 말할 수 있다
- [ ] 서버 두 대에서 "오늘 보고서 넣기"가 두 번 되지 않게 하는 방법 둘을 고르고, 하나는 어떤 경우에 새는지, 다른 하나는 왜 새지 않는지 5절 표 없이 말할 수 있다
- [ ] SIGTERM이 왔을 때 돌던 작업이 끝까지 가는 조건과 끊기는 조건을 하나씩 말할 수 있다
- [ ] **노트를 닫고** 아래 PR 표의 왼쪽 열만 보고, 줄마다 무엇이 잘못될 수 있는지와 그것을 이 노트의 어느 시나리오로 보여 줄지 말할 수 있다

| 이런 코드가 보이면                                       | PR에서 물어볼 것                                                |
| -------------------------------------------------------- | --------------------------------------------------------------- |
| `@Scheduled`가 둘 이상인데 `pool.size` 설정이 없다       | 오래 걸리는 작업이 다른 작업을 막아도 되나요?                   |
| 오래 걸릴 수 있는 작업에 `fixedRate`                     | 늦어진 뒤 밀린 회차가 몰려 돌아도 되나요?                       |
| `@Scheduled`와 `@Async`가 같이 있다                      | 같은 작업이 겹쳐 돌아도 되나요?                                 |
| `spring.threads.virtual.enabled=true`를 켠다             | `cron` 작업이 겹쳐 돌고, 배포 때 기다려 주지도 않는데 괜찮나요? |
| `cron`에 `zone`이 없다                                   | 운영 서버 시간대가 UTC여도 이 시각이 맞나요?                    |
| 새 `@Scheduled`에 마지막 성공 시각 · 알림이 없다         | 이 작업이 하루 안 돌았다는 것을 누가 언제 아나요?               |
| 새 `@Scheduled`(서버가 한 대여도 롤링 배포 중엔 둘)      | 두 서버가 같이 돌면 결과가 어떻게 되나요?                       |
| 목록을 먼저 읽고 `UPDATE … WHERE id = ?`로 하나씩 처리   | 두 회차가 겹치면 같은 건을 두 번 처리하지 않나요?               |
| `GET_LOCK` · `RELEASE_LOCK`을 JdbcTemplate로 따로 부른다 | 잡은 연결과 놓는 연결이 같다는 보장이 어디 있나요?              |
| ShedLock 설정에 `usingDbTime()`이 없다                   | 서버 시계가 어긋나면 락이 새는데 괜찮나요?                      |
| 금방 끝나는 작업에 `lockAtLeastFor`가 없다               | 늦게 깨어난 서버가 한 번 더 돌면 무엇이 두 번 생기나요?         |
| `lockAtMostFor = "30s"` 같은 값                          | 실제 소요 시간을 재고 정한 값인가요?                            |
| `FOR UPDATE SKIP LOCKED`의 조건 컬럼에 인덱스가 없다     | 끝난 행까지 잠그는데 괜찮나요?                                  |
| `await-termination=true`만 있고 기간이 없다              | 이 설정은 기다리지 않는데, 의도한 건가요?                       |
| 한 트랜잭션으로 전체를 처리하는 배치                     | 중간에 끊기면 처음부터 다시 해도 결과가 같나요?                 |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 머리 질문 · 1절 답 맞춰 보기)</summary>

1절 여섯의 답:

1. ① 1개. 이름은 `scheduling-1`이고, 가상 스레드를 켜도 `fixedDelay`는 한 스레드다(2절).
2. ② 4번, 3초 간격. 스레드가 넉넉해도 겹치지 않았다. `@Async`를 붙이면 1초마다 시작해 넷까지 겹쳤다(3절).
3. ① 돈다. ERROR 한 줄과 스택 16줄이 남는다(4절).
4. ② 0.05초. A가 0.3초 만에 락을 놓은 뒤 0.5초 늦게 깬 B가 잡았다(5-2절). 약 3.5초 걸리는 정산이면 B가 깼을 때 A가 아직 쥐고 있어 건너뛴다(5절은 둘이 같이 깼다).
5. `GET_LOCK`은 ① 약 0.8초 뒤(다음 매초 시도), ShedLock은 ③ 약 28.8초 뒤(`lock_until`까지)였다(6절).
6. ③ 기본은 30초까지 기다리고, 넘으면 인터럽트했다(7절).

머리 질문의 답: 스레드가 하나라서(2절), 겹치지 않고 이어 돌거나 다음 시각에(3절), ERROR 로그만 남고 다음 회차는 돈다(4절), 멱등을 먼저, 그다음 락(5-3절), 30초 안이면 끝까지(7절, 가상 스레드의 `cron`은 예외).

정리:

- Boot의 스케줄러는 기본 **스레드 하나**(`scheduling-1`)다. 앱의 모든 `@Scheduled`가 그 하나를 나눠 쓴다. 작업이 둘 이상이면 `spring.task.scheduling.pool.size`를 준다. 가상 스레드를 켜도 `fixedDelay`는 한 스레드에서 차례로 돈다.
- 같은 작업은 기본으로 **겹치지 않는다.** `fixedRate`는 늦으면 쉬지 않고 이어 돌고 밀린 회차를 몰아 채운다. `@Async`나 가상 스레드의 `fixedRate` · `cron`은 겹친다.
- `cron`은 JVM 기본 시간대로 읽힌다. UTC 컨테이너의 "3시"는 서울 정오다. `zone`을 적는다.
- 예외는 ERROR 한 줄 + 스택으로 남고 다음 회차는 돈다. `ErrorHandler`를 달면 기본 로그는 사라진다. "안 돈 것"은 아무것도 남기지 않으니 마지막 성공 시각으로 알림을 건다.
- 스케줄러는 자기 JVM만 안다. 서버가 둘이면 일도 둘이다. `GET_LOCK` · ShedLock은 먼저 잡은 한 서버만 돌게 하고, `SKIP LOCKED`는 일을 나눈다.
- 락은 **도는 동안**만 잡혀 있다. 금방 끝나는 작업은 늦게 깨어난 서버가 또 돈다(`lockAtLeastFor`). ShedLock의 앱 시계가 어긋나면 락이 샌다(`usingDbTime()`). `GET_LOCK`을 JdbcTemplate로 따로 잡고 놓으면 풀이 바쁠 때 락이 남아 작업이 멈춘다.
- 상태 조건(`AND settled = 0`)이나 유니크 키가 있으면 락이 새도 두 번 처리는 0이다. 멱등이 먼저, 락은 그다음이다.
- 프로세스가 죽으면 `GET_LOCK` · 행 락은 연결과 함께 곧바로 풀리고, ShedLock은 `lockAtMostFor`까지 아무도 일하지 않는다.
- SIGTERM이 오면 기본은 돌던 작업을 30초까지 기다리고, 넘으면 인터럽트한다. `await-termination`은 기간과 같이 줘야 한다. 가상 스레드의 `cron` 작업은 그 설정이 없으면 기다리지 않는다.
- 어떤 락 · 설정도 "정확히 한 번"을 만들지 않는다. 작게 커밋하고 안 끝난 것부터 이어 가게, 두 번 돌아도 같게(멱등) 짠다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것          | 언제 볼까 (계기)                                                                                      |
| ---------------------------------- | ----------------------------------------------------------------------------------------------------- |
| Quartz                             | 작업 목록을 실행 중에 바꿀 때, 클러스터 모드로 "여러 대에서 한 번만"을 맡길 때                        |
| Spring Batch                       | 중간부터 다시 시작하거나 같은 날짜로 두 번 돌지 않게 할 때(스케줄러와 함께 쓴다)                      |
| db-scheduler · JobRunr             | 여러 대가 작업을 나눠 받는 것을 직접 짜기 버거울 때                                                   |
| Kubernetes CronJob                 | 배치를 앱 서버와 떼어 놓을 때. 이때도 멱등은 필요하고 `concurrencyPolicy` · `timeZone`을 본다         |
| SKIP LOCKED와 인덱스               | 끝난 행이 쌓인 표에서 집을 때. 인덱스가 없으면 훑은 행을 다 잠근다(검토 실측: 10건에 행 락 911 대 20) |
| 건너뛴 회차의 메트릭               | `tasks.scheduled.execution`을 실행 증거로 쓸 때. ShedLock이 건너뛴 회차도 `SUCCESS`였다(검토 실측)    |
| 서머타임이 있는 `zone`             | 미국 · 유럽 시각으로 돌릴 때. 없는 시각은 건너뛰고 겹친 시각은 두 번 돈다(검토 실측)                  |
| Redis 기반 락                      | DB에 락 부하를 주기 싫을 때                                                                           |
| 펜싱 토큰                          | 락이 풀린 뒤에도 옛 서버가 계속 쓰는 것을 막을 때                                                     |
| `SchedulingConfigurer` · 동적 cron | cron 식을 설정 화면에서 바꿔야 할 때                                                                  |

**이 노트가 확인하지 못한 것**

- **네트워크가 끊기는 경우.** 6절 실험은 프로세스 SIGKILL만, `wait_timeout`은 검토 때 따로 쟀다. 연결이 닫히지 않은 채 끊길 때와 TCP keepalive는 재지 않았다.
- **연결 프록시 · 장애 조치.** ProxySQL · RDS Proxy처럼 연결을 다중화하는 곳이나 프라이머리가 바뀐 뒤의 `GET_LOCK`은 재지 않았다.
- **웹 앱의 빈 순서.** 7절의 await 결과는 이 실험 앱의 빈 생성 순서에 기댄다. 컨트롤러 · JPA · 웹 서버가 함께 있는 앱에서는 재지 않았다.
- **인터럽트된 작업 뒤 ShedLock의 락 놓기.** 7절 40단계처럼 끊긴 뒤 락이 제대로 풀리는지는 재지 않았다.
- **서로 다른 기계의 실제 시계 차이.** 5-1 시계 실험은 ShedLock의 시계만 60초 옮겼다. 실제 NTP 오차의 크기는 보지 않았다.
- **MySQL 밖의 락.** Redis · ZooKeeper 기반 락은 다루지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- 실험 코드: [`src/sched/java/com/example/demo/notes/sched/`](../../../src/sched/java/com/example/demo/notes/sched/README.md)
- 관련: [실패 신호 노트](../failure-signals/concept.md) — 아무도 받지 않는 예외
- [Spring Framework 문서 — Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html)
- [Spring Boot 문서 — Task Execution and Scheduling](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html)
- [ShedLock README](https://github.com/lukas-krecan/ShedLock) — `lockAtMostFor` · `lockAtLeastFor` · `usingDbTime()`의 설명과 주의 사항
- [MySQL 8.0 문서 — Locking Functions](https://dev.mysql.com/doc/refman/8.0/en/locking-functions.html) — `GET_LOCK`이 세션에 붙는다는 것

**이전 / 다음**

- 이전: [배포 생명주기](../deploy/concept.md) — 이 노트의 부모. SIGTERM 뒤 내려가는 순서와 `@Async`
- 다음: [컨테이너 안의 JVM](../container-jvm/concept.md) — 메모리 · GC · CPU 제한

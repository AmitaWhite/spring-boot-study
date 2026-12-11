# 두 번 쓰기와 중복 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 숫자를 만든 실험을 처음부터 다시 돌리는 절차다. 명령, 전체 출력, 걸리는 시간, 그리고 결과가 흔들리는 이유를 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) — 이 런북의 결과를 해석한 본문
> - [05. 데이터베이스](../basics/05-database.md) — 키 · 인덱스 · 트랜잭션
> - 용어가 막히면 [용어집](../basics/glossary.md)

## 목차

- [0. 준비](#0-준비)
- [1. 출력 읽는 법](#1-출력-읽는-법)
- [2. MySQL 띄우기 (선택)](#2-mysql-띄우기-선택)
- [3. crash — 저장과 발송 사이에서 죽이기](#3-crash--저장과-발송-사이에서-죽이기)
- [4. relay — 릴레이 워커 여러 개](#4-relay--릴레이-워커-여러-개)
  - [4-1. H2](#4-1-h2)
  - [4-2. MySQL과 데드락 기록](#4-2-mysql과-데드락-기록)
  - [4-3. H2의 SKIP LOCKED 함정 확인](#4-3-h2의-skip-locked-함정-확인)
- [5. consumer — 받는 쪽에서 중복 거르기](#5-consumer--받는-쪽에서-중복-거르기)
- [6. idem — 결제 API 멱등 키](#6-idem--결제-api-멱등-키)
- [7. version — 요청을 건너는 갱신 유실](#7-version--요청을-건너는-갱신-유실)
- [8. 한 번에 전부 돌리기 · 3회 반복](#8-한-번에-전부-돌리기--3회-반복)
- [9. 결과가 흔들릴 때](#9-결과가-흔들릴-때)
- [10. 정리](#10-정리)
- [11. 더 해 볼 것](#11-더-해-볼-것)

---

## 0. 준비

**필요한 것**

- JDK는 Gradle 툴체인이 알아서 쓴다 (JDK 21). Gradle 자체는 JDK 17로 띄운다 — 이 프로젝트의 공통 규칙이다.
- 기본 실험(H2)에는 **Docker도, 추가 다운로드도 필요 없다.** 가짜 브로커와 가짜 PG는 JDK에 들어 있는 `com.sun.net.httpserver`와 자바 코드로 만들었다.
- MySQL로 한 번 더 재는 실험(2절)만 Docker와 **이미 받아 둔** `mysql:8.0` 이미지를 쓴다. 이미지가 없으면 그 부분은 건너뛴다.
- 외부 네트워크로는 아무것도 나가지 않는다. 가짜 브로커는 `127.0.0.1`의 **빈 포트**(운영체제가 골라 주는 번호)에 뜬다. 8080을 쓰고 있어도 겹치지 않는다.
- H2 DB 파일은 `build/dualwrite/h2/`에 생긴다. 실행할 때마다 지우고 새로 만든다.

이 문서의 명령은 프로젝트 루트(`demo/`)에서 실행한다. 매번 `JAVA_HOME`을 붙이기 번거로우면 fish · zsh 모두에서 도는 `env` 형태를 쓴다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q dualWriteLab -Pscenario=version
```

아래에서는 짧게 `./gradlew -q dualWriteLab ...`으로 적는다. `JAVA_HOME`이 이미 17을 가리키면 그대로 된다.

**파일 구성**

```text
src/main/java/com/example/demo/notes/dualwrite/
├── DualWriteLab.java       진입점 (부모 JVM). -Pscenario=... 로 실험 고르기
├── common/
│   ├── Schema.java         표 만들기 · 비우기 (H2 · MySQL 공통 DDL)
│   ├── BrokerClient.java   가짜 브로커로 HTTP POST
│   └── Relay.java          outbox 릴레이 — 잠금 없음 · FOR UPDATE · SKIP LOCKED
├── crash/                  kill -9 당하는 자식 JVM
│   ├── CrashChild.java     자식 진입점
│   ├── ChildRunner.java    주문을 끝없이 만들기 · 남은 outbox 보내기
│   └── OrderService.java   세 전략 (안에서 · AFTER_COMMIT · 아웃박스)
└── lab/
    ├── DualWriteRunner.java 시나리오 고르기 · 결과 찍기
    ├── FakeBroker.java     가짜 브로커 (받은 메시지 기록)
    ├── CrashLab.java       3절
    ├── RelayLab.java       4절
    ├── SkipProbeLab.java   4-3절
    ├── ConsumerLab.java    5절
    ├── IdempotencyLab.java 6절
    ├── VersionLab.java     7절 (Product · PlainProduct 엔티티)
    └── Text.java           한글 폭에 맞춰 표 정렬
```

`build.gradle`의 `dualWriteLab` 태스크가 이 패키지의 `main`을 돌린다. 설정은 `src/main/resources/application-dualwrite.properties` · `application-dwchild.properties` · `application-dwmysql.properties` 세 파일이다. 패키지와 태스크, 세 파일을 지우면 흔적 없이 사라진다.

**선택지**

| 옵션                      | 뜻                                                                           |
| ------------------------- | ---------------------------------------------------------------------------- |
| `-Pscenario=crash`        | 실험 하나. `crash` · `relay` · `consumer` · `idem` · `version` · `skipprobe` |
| `-Pscenario=idem,version` | 쉼표로 여러 개                                                               |
| `-Pscenario=all`          | 전부                                                                         |
| `-Pdb=mysql`              | H2 대신 2절의 MySQL (`dwmysql` 프로필)                                       |
| `-Pargs='--dw.trials=40'` | 그 밖의 설정. 예: crash의 죽이는 횟수 (기본 20)                              |

---

## 1. 출력 읽는 법

모든 실험은 첫 줄에 어느 DB로 돌았는지 찍는다.

```text
DB: H2 2.3.232 · CPU 8개
```

- 각 표 아래 `(crash 232.6초)`는 그 실험에 걸린 시간이다.
- **유실 · 유령 · 중복**(crash), **PG 승인**(idem), **잔액 합계**(consumer)처럼 "정답"이 있는 숫자는 정답과 비교해서 읽는다. 정답은 표 위 머리말에 적혀 있다.
- `└`로 시작하는 줄은 바로 위 줄의 보충 설명이다.

---

## 2. MySQL 띄우기 (선택)

DB마다 다른 부분(4절의 데드락 · SKIP LOCKED)을 보려면 MySQL이 필요하다. 이 노트 폴더의 Compose 파일로 띄운다. 포트는 다른 노트와 겹치지 않게 **3310**이다.

```bash
docker image ls mysql
```

`mysql   8.0` 줄이 보여야 한다. 없으면 이 절과 `-Pdb=mysql` 명령은 건너뛴다(받으려면 다운로드가 필요하다).

```bash
docker compose -f docs/notes/dual-write/docker-compose.yml up -d
```

```bash
docker exec dw-mysql mysqladmin -uroot -pdw ping
```

`mysqld is alive`가 나오면 준비됐다. 처음 띄우면 10 ~ 20초쯤 걸린다. 설정(`my.cnf`)은 노트북에서 가볍게 돌도록 버퍼 풀 128MB, 컨테이너 메모리 1GB로 줄였고, 잠금 대기 제한(`innodb_lock_wait_timeout`)은 10초다.

---

## 3. crash — 저장과 발송 사이에서 죽이기

```bash
./gradlew -q dualWriteLab -Pscenario=crash
```

약 4분 걸린다(전략 셋 × 20번 죽이기, 한 번에 자식 JVM을 띄우고 0.4 ~ 1.2초 뒤 죽인다).

```text
DB: H2 2.3.232 · CPU 8개

== crash — 주문 저장과 메시지 발송 사이에서 실패하면
   한 주문 = DB 에 주문 INSERT + 나머지 일 5ms + 브로커 발송(왕복 2ms)

(A) 결제 실패 10% 를 섞어 주문 200건 (죽이지 않음)
  전략                     커밋된 주문   유실   유령   중복
  ① 트랜잭션 안에서 발송           185      0     15      0
  ② AFTER_COMMIT 발송              185      0      0      0
  ③ 아웃박스 + 릴레이              185      0      0      0

(B) 주문을 계속 만들다가 0.4~1.2초 사이 아무 때나 kill -9 — 전략마다 20번
  전략                     커밋된 주문   유실   유령   중복
  ① 트랜잭션 안에서 발송           904      0     13      0
     └ 문제가 난 회차 (20번 중): 유실 0 · 유령 13 · 중복 0
  ② AFTER_COMMIT 발송              969      5      0      0
     └ 문제가 난 회차 (20번 중): 유실 5 · 유령 0 · 중복 0
  ③ 아웃박스 + 릴레이             2020      0      0     12
     └ 문제가 난 회차 (20번 중): 유실 0 · 유령 0 · 중복 7
   (crash 234.3초)
```

- **(A)** 는 죽이지 않고 결제 실패(예외 → 롤백)만 10% 섞었다. ①만 유령이 15건 생긴다. 롤백돼도 메시지는 이미 나갔기 때문이다.
- **(B)** 는 20번 죽인 합계다. ①은 유령, ②는 유실, ③은 중복만 생긴다. 유실 · 유령은 ③에서 0이다.
- **문제가 난 회차** — 20번 중 그 문제가 한 건이라도 생긴 횟수.
- 커밋된 주문 수가 전략마다 다른 것은 한 주문에 걸리는 시간이 달라서다. ③은 브로커 왕복이 요청 안에 없어서 같은 시간에 두 배쯤 만든다.

concept의 표는 이 실험을 세 번(60번 죽이기) 돌린 합계다. 세 번의 (B)는 이랬다.

| 회차 | ① 유령(회차) | ② 유실(회차) | ③ 중복(회차) |
| ---: | -----------: | -----------: | -----------: |
|    1 |   15 (15/20) |     3 (3/20) |   25 (14/20) |
|    2 |   12 (12/20) |     4 (4/20) |   16 (10/20) |
|    3 |   14 (14/20) |     5 (5/20) |    12 (9/20) |

괄호 안은 문제가 난 회차다. 위의 출력은 출력 모양을 다듬은 뒤 네 번째로 돌린 것이라 이 세 번과 숫자가 조금 다르다.

**MySQL로** — `-Pdb=mysql`을 붙이면 같은 실험을 MySQL로 돌린다(한 번만 쟀다).

```bash
./gradlew -q dualWriteLab -Pscenario=crash -Pdb=mysql
```

약 4분 10초 걸렸다. (A)는 H2와 같았고, (B)는 ① 유령 11건(11/20), ② 유실 5건(5/20), ③ 중복 5건(4/20) · 유실 0이었다. 커밋된 주문은 ① 597 · ② 718 · ③ 873으로 H2보다 적다.

---

## 4. relay — 릴레이 워커 여러 개

### 4-1. H2

```bash
./gradlew -q dualWriteLab -Pscenario=relay
```

약 35초 걸린다. 칸 하나마다 outbox에 2,000건을 새로 채우고, 워커들이 10건씩 집어 다 보낼 때까지 잰다.

```text
DB: H2 2.3.232 · CPU 8개

== relay — 릴레이 워커 여러 개가 outbox 하나를 나눠 보내기
   outbox 2000건 · 한 번에 10건씩 집기 · 브로커 왕복 1ms
  집는 방식          워커  걸린 시간  보낸 횟수   중복  순서 뒤바뀜  빈손  오류
  잠금 없음             1     4077ms       2000      0            0     0     0
  잠금 없음             4     4225ms       8000   6000          567     0     0
  잠금 없음             8     3864ms      15990  13990        11022     0     0
  FOR UPDATE            1     4254ms       2000      0            0     0     0
  FOR UPDATE            4     4357ms       2000      0            0     0     0
  FOR UPDATE            8     4500ms       2000      0            0     0     0
  SKIP LOCKED           1     4473ms       2000      0            0     0     0
  SKIP LOCKED           4     1248ms       2000      0         1916   268     0
  SKIP LOCKED           8      680ms       2000      0         1935   639     0
   (relay 33.5초)
```

- **순서 뒤바뀜** — 자기보다 id가 큰 메시지가 먼저 도착해 있던 메시지 수.
- **빈손** — 워커가 한 건도 못 집은 횟수. 4-3절의 H2 함정 때문에 H2에서 많다.
- concept의 표는 출력 모양을 다듬기 전에 세 번 돌린 값의 중앙값이고, 위 출력은 그 뒤에 한 번 더 돌린 것이다.

### 4-2. MySQL과 데드락 기록

```bash
./gradlew -q dualWriteLab -Pscenario=relay -Pdb=mysql
```

약 40초 걸린다.

```text
DB: MySQL 8.0.46 · CPU 8개

== relay — 릴레이 워커 여러 개가 outbox 하나를 나눠 보내기
   outbox 2000건 · 한 번에 10건씩 집기 · 브로커 왕복 1ms
  집는 방식          워커  걸린 시간  보낸 횟수   중복  순서 뒤바뀜  빈손  오류
  잠금 없음             1     5323ms       2000      0            0     0     0
  잠금 없음             4     5023ms       7890   5890         3854     0     0
  잠금 없음             8     5305ms      14610  12610        10820     0     0
  FOR UPDATE            1     4657ms       2000      0            0     0     0
  FOR UPDATE            4     3528ms       2020     20           18     0     3
  FOR UPDATE            8     3549ms       2020     20           18     0     7
  SKIP LOCKED           1     4582ms       2000      0            0     0     0
  SKIP LOCKED           4     1163ms       2000      0         1286     0     0
  SKIP LOCKED           8      637ms       2000      0         1543    14     0
   오류 종류: CannotAcquireLockException
   (relay 40.1초)
```

concept의 표는 출력 모양을 다듬기 전에 세 번 돌린 값의 중앙값이고, 위 출력은 그 뒤에 한 번 더 돌린 것이다.

FOR UPDATE 워커 4 · 8개에 **오류**와 **중복**이 함께 있다. 데드락으로 롤백된 묶음이 다시 보내진 것이다. 마지막 데드락 기록은 MySQL에 남아 있다.

```bash
docker exec dw-mysql mysql -uroot -pdw -e 'SHOW ENGINE INNODB STATUS\G'
```

출력이 길다. `LATEST DETECTED DEADLOCK` 부분에서 `*** (1) TRANSACTION:` · `*** (2) TRANSACTION:` 아래의 SQL 한 줄과 `RECORD LOCKS … index …` 줄만 보면 된다. 해석은 [concept 4-4절](concept.md#4-4-mysql에서-for-update가-중복을-만든-이유--데드락)에 있다. 데드락이 한 번도 안 났다면 이 부분이 없다.

### 4-3. H2의 SKIP LOCKED 함정 확인

```bash
./gradlew -q dualWriteLab -Pscenario=skipprobe
```

몇 초면 끝난다. 행 100개짜리 표를 따로 만들고, 세션 A가 앞쪽 10행을 `FOR UPDATE SKIP LOCKED`로 집어 쥔 채로 세션 B가 같은 SELECT를 한다. 인덱스가 없을 때와 있을 때를 비교한다.

```text
DB: H2 2.3.232 · CPU 8개

== skipprobe — 앞쪽 행이 잠겨 있을 때 SKIP LOCKED 가 돌려주는 것
   행 100개(모두 NEW). A 가 앞쪽 10행을 집어 쥔 채로 B 가 같은 SELECT 를 한다
   기대: B 는 11~20
  (status, id) 인덱스   A 가 집은 행    B 가 집은 행
  없음                  1~10 (10행)     11~20 (10행)
  있음                  1~10 (10행)     (빈 결과)
   (skipprobe 0.0초)
```

`-Pdb=mysql`을 붙여 같은 것을 MySQL로 돌리면 이렇다.

```text
== skipprobe — 앞쪽 행이 잠겨 있을 때 SKIP LOCKED 가 돌려주는 것
   행 100개(모두 NEW). A 가 앞쪽 10행을 집어 쥔 채로 B 가 같은 SELECT 를 한다
   기대: B 는 11~20
  (status, id) 인덱스   A 가 집은 행    B 가 집은 행
  없음                  1~10 (10행)     11~20 (10행)
  있음                  1~10 (10행)     11~20 (10행)
   (skipprobe 0.6초)
```

MySQL은 인덱스가 있어도 B에게 11 ~ 20을 준다.

H2는 `(status, id)` 인덱스가 있으면 B가 **빈손**이다. 그래서 RelayLab의 워커는 빈손이면 남은 NEW 수를 세어 보고, 남았으면 1ms 쉬고 다시 집는다.

---

## 5. consumer — 받는 쪽에서 중복 거르기

```bash
./gradlew -q dualWriteLab -Pscenario=consumer
```

약 3초 걸린다.

```text
DB: H2 2.3.232 · CPU 8개

== consumer — 같은 메시지가 두 번 와도 한 번만 처리하기
   메시지 2000건(+10점) · 배달 2359번 · 나중에 다시 옴 10% · 동시에 두 번 10%
   정답 잔액 합계 = 20000
  처리 방식                   잔액 합계   더 준 포인트   걸러 낸 중복
  ① 그냥 처리                    23590           3590              0
  ② 처리 기록 먼저 조회          21740           1740            185
  ③ 유니크 키 먼저 INSERT        20000              0            359
   (consumer 2.5초)
```

배달 계획(어느 메시지가 나중에 다시 오고, 어느 것이 동시에 두 번 오는지)은 고정된 난수 씨앗(29)으로 만든다. 그래서 세 번 돌려도 숫자가 같다. 동시에 오는 두 배달은 `CountDownLatch` 하나를 함께 기다렸다가 출발한다.

---

## 6. idem — 결제 API 멱등 키

```bash
./gradlew -q dualWriteLab -Pscenario=idem
```

약 10초 걸린다.

```text
DB: H2 2.3.232 · CPU 8개

== idem — 결제 API 에 같은 요청이 두 번 오면
(A) 결제 200건 × (거의 동시에 2번 + 조금 뒤 1번) = 요청 600개 · PG 승인 20ms
  방식                   PG 승인   응답 코드
  ① 키 없음                  600   201×600
  ② 처리 후 키 기록          400   200×200 · 201×400
  ③ 키 먼저 찜(유니크)       200   200×200 · 201×200 · 409×200
     └ 같은 키 · 다른 금액 20건 → 422×20

(B) 키를 찜하고 PG 승인까지 한 뒤 서버가 죽음 20건 → 0.3초 뒤 재시도
  재시도를 받는 쪽                       재시도 응답   PG 승인   결제 기록
  임대 시간 없음                         409×20            20          0
  임대 시간 0.2초                        201×20            40         20
  임대 시간 0.2초 + PG 에도 같은 키      201×20            20         20
   (idem 9.8초)
```

- **(A)** 의 정답은 PG 승인 200번이다.
- **(B)** 는 "PG 승인까지 하고 COMPLETED로 바꾸기 전에 죽음"을 예외로 흉내 낸다. 키 표에는 PROCESSING이 남는다. 0.3초 뒤의 재시도가 그 키를 어떻게 다루는지 본다.

---

## 7. version — 요청을 건너는 갱신 유실

```bash
./gradlew -q dualWriteLab -Pscenario=version
```

1초 안에 끝난다.

```text
DB: H2 2.3.232 · CPU 8개

== version — 두 관리자가 같은 상품 화면을 열고 고치면
   처음: "원두 1kg" · 10,000원. A 는 가격을 12,000 으로, B 는 이름을 바꾼다
   순서: A 열기 → B 열기 → A 저장 → B 저장 (B 의 폼에는 옛 가격이 들어 있다)
  저장 방식                              B 응답   최종 가격   버전   A 의 변경
  ① 버전 없음 · 폼 전체 덮어쓰기            200      10,000      -   사라짐
  ② @Version + 다시 읽고 복사               200      10,000      2   사라짐
  ③ @Version + 폼 버전 비교                 412      12,000      1   남음
  ④ @Version + 폼 버전으로 merge            409      12,000      1   남음
     └ B 가 받은 예외: OptimisticLockException
  ⑤ 바꾼 필드만 보내기 (PATCH)              200      12,000      2   남음
  ⑥ ② 와 같은 코드, 트랜잭션이 겹칠 때      409      12,000      1   남음
     └ B 가 받은 예외: ObjectOptimisticLockingFailureException
   (version 0.3초)
```

①은 `@Version`이 없는 `PlainProduct`, 나머지는 `@Version`이 있는 `Product` 엔티티다. ⑥만 두 저장이 시간상 겹친다(B가 A 커밋 전에 읽고, A 커밋 뒤에 쓴다).

---

## 8. 한 번에 전부 돌리기 · 3회 반복

```bash
./gradlew -q dualWriteLab -Pscenario=all
```

전부 도는 데 약 5분 걸린다(crash 230 ~ 240초 · relay 34초 · idem 10초 · consumer 3초 · version 1초 + 빌드). concept의 표는 crash를 세 번(합계), 나머지를 세 번(중앙값) 돌린 값이다. 출력을 파일로 남기려면 이렇게 한다(fish · zsh 공통).

```bash
./gradlew -q dualWriteLab -Pscenario=all > run1.txt 2>&1
```

세 번 돌린 파일은 기록용이라 커밋하지 않는다. 다 보면 지운다.

**한 번 돌리는 동안 다른 랩을 돌리지 않는다.** crash의 자식 JVM은 `build/classes`에서 클래스를 읽고, 시작할 때 `build/dualwrite/h2`를 지운다. 그사이 다시 컴파일하거나 다른 실험을 시작하면 결과가 깨진다.

---

## 9. 결과가 흔들릴 때

| 증상                                              | 흔한 원인                                             | 해 볼 것                                                   |
| ------------------------------------------------- | ----------------------------------------------------- | ---------------------------------------------------------- |
| crash의 유령 · 유실 · 중복 수가 concept와 다르다  | 죽이는 순간이 무작위라 원래 흔들린다                  | 정상. `-Pargs='--dw.trials=40'`으로 늘리면 비율이 안정된다 |
| crash가 `READY`를 기다리다 멈춘다                 | 자식 JVM이 시작하다 실패했다(포트 · DB 연결)          | 출력 끝의 `\|`로 시작하는 줄(자식 로그)을 읽는다           |
| relay의 SKIP LOCKED 시간이 2배쯤 튄다             | H2의 빈손이 많았다(4-3절)                             | 정상 범위. 세 번 돌려 중앙값                               |
| MySQL relay의 중복이 10 · 20 · 50으로 다르다      | 데드락이 몇 번, 어느 쪽에서 났느냐에 달렸다           | 정상. 중복은 늘 10의 배수(한 묶음 = 10건)다                |
| `-Pdb=mysql`이 연결 오류로 끝난다                 | 컨테이너가 아직 준비 중이거나 꺼져 있다               | 2절의 `mysqladmin ping`으로 확인                           |
| consumer · idem · version 숫자가 concept와 다르다 | 코드를 바꿨다. 이 셋은 실행마다 같은 값이 나와야 한다 | `git diff`로 바뀐 곳 확인                                  |

---

## 10. 정리

- H2 파일은 `build/dualwrite/`에 남는다. 지우려면 `rm -r build/dualwrite` (다음 실행 때 어차피 새로 만든다).
- MySQL을 띄웠다면 끈다. `-v`는 데이터 볼륨까지 지운다.

```bash
docker compose -f docs/notes/dual-write/docker-compose.yml down -v
```

- 8절에서 만든 `run*.txt`는 지운다.

---

## 11. 더 해 볼 것

- **릴레이 묶음 크기 바꾸기** — `RelayLab.BATCH`를 1 · 50으로. FOR UPDATE의 줄서기와 SKIP LOCKED의 순서 뒤바뀜이 어떻게 바뀌나.
- **잠금 순서를 맞춰 데드락 없애기** — 릴레이의 `UPDATE … WHERE id IN (…)`을 `… WHERE status = 'NEW' AND id IN (…)`으로 바꾸면 MySQL이 보조 인덱스로 먼저 찾을까? `EXPLAIN`과 데드락 수로 확인.
- **임대 시간을 너무 짧게** — `IdempotencyLab`의 임대 시간을 PG 승인 시간(20ms)보다 짧은 10ms로 하고 (A)를 돌리면, 살아 있는 요청을 넘겨받아 두 번 결제하는 일이 생기나.
- **PostgreSQL로** — `postgres:16-alpine` 이미지로 4절을 다시. 4-4절의 데드락이 나는지(이 노트에서는 하지 않았다).

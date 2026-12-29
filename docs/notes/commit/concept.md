# 커밋은 무엇을 기다리나 — 커밋 횟수 · 큰 트랜잭션 · 동시 커밋 · 커밋 뒤에 할 일

> **실무 노트** — [트랜잭션 노트 8절 "프록시"](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시)(`@Transactional`이 언제 커밋하나)와 [쓰기 경로 노트 2-4절](../write-path/concept.md#2-4-insert-하나가-디스크에-닿기까지)(`COMMIT`은 로그의 fsync까지 기다린다)를 앱 코드의 커밋 횟수 · 크기 · 순서에 적용한다. 그 두 곳을 먼저 읽는다.

배치 하나가 행 1,000개를 넣는 데 5초쯤 걸린다. 같은 코드에 `@Transactional` 한 줄을 붙이면 몇 초가 될까? 무엇이 시간을 먹고 있을까?
"그럼 다 한 트랜잭션에 넣으면 되겠네"라고 100만 행을 한 번에 커밋하면, **옆에서 도는 다른 요청**은 어떻게 될까?
그리고 `@Transactional` 메서드 안에서 보낸 메일은, 그 주문이 롤백되면 어떻게 될까?

셋 다 같은 질문에서 나온다. **`COMMIT`은 언제 돌아오고, 그동안 무엇을 기다리나?** 이 노트는 앱 개발자 쪽에서 그 질문을 MySQL로 직접 잰다.

- 같은 1,000행을 커밋 1,000번 · 1번 · 10번 · 1번 + 배치로 넣으면 각각 얼마나 걸리고, 시간은 어디로 가나
- 한 트랜잭션에 넣는 행을 1천 → 100만으로 늘리면 `COMMIT` 한 번이 얼마나 걸리고, 그동안 옆의 작은 커밋은 어떻게 되나
- 여럿이 동시에 커밋하면 커밋 한 번과 전체 처리량은 각각 어떻게 되나
- 커밋보다 먼저 나가면 안 되는 일(메일 · 메시지 발행)을 어디에 두나

예제는 주문 표 `orders` 하나다. 3 ~ 5절은 이 표에 같은 모양의 행을 잔뜩 넣으며 커밋 시간을 재고, 6절은 같은 표에 주문 한 건을 저장하고 메일을 보내는 서비스로 바꾼다(6-1절에서 리스너가 기록을 남기는 `mail_log` 표가 더해진다). 7절의 청크 코드는 설명용 예시다.

절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).

> **먼저 읽으면 좋은 것** — 이 노트는 아래를 안다고 치고 진행한다.
>
> - [기초 05. 데이터베이스](../basics/05-database.md) — 트랜잭션 맛보기 · 커넥션 풀
> - [기초 02. 운영체제 7-2절](../basics/02-os.md#7-2-쓰기도-일단-캐시에--그래서-db는-fsync를-한다) — 쓰기는 일단 캐시에, 그래서 DB는 `fsync`를 한다
> - [트랜잭션 학습판](../transactions/study.md) 장면 3 ~ 5 또는 [트랜잭션 8절](../transactions/concept.md#8-spring-transactional은-어떻게-동작하나--프록시) **(가장 중요)** — `@Transactional` 프록시가 언제 커밋하나
> - 용어가 막히면 [용어집](../basics/glossary.md)

<!-- 인용 블록 구분 -->

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46(기본 설정: binlog 켬, `sync_binlog=1`, `innodb_flush_log_at_trx_commit=1`) · Spring Boot 3.5.15 · Connector/J 9.7.0 · JDK 21. 앱은 맥에서, MySQL은 컨테이너에서 돈다(데이터는 named volume).
> 3 ~ 5절(커밋 횟수 · 큰 트랜잭션 · 동시 커밋)은 각 시나리오를 처음부터 끝까지 **세 번** 돌렸다(회차마다 Spring을 새로 띄우고 표를 비운다). 6절(커밋 뒤 메일)은 세 번 모두 같은 출력이었다. 원본은 runbook에 있다.
> 이 노트의 숫자는 **컨테이너 안 MySQL의 fsync** 값이다. 운영 서버의 SSD · 클라우드 디스크에서는 절대값이 다르다. 비율과 모양을 본다. 그 차이는 [내구성 노트 11절 "컨테이너 · VM 위의 fsync"](../durability/concept.md#11-컨테이너--vm-위의-fsync--flush는-어디서-멈추나)에서 다뤘다.
> 초안을 검토자 둘(초보 독자 · 사실과 실험)이 따로 읽었다. [4절 큰 트랜잭션](#4-큰-트랜잭션--커밋-한-번이-길어지면)의 "binlog 때문"은 검토 뒤 binlog를 끈 대조 실험으로 확인했고, [6-1절 함정 둘](#6-1-함정-둘--트랜잭션이-없을-때-리스너-안에서-db에-쓸-때)은 검토에서 나온 질문을 실험으로 바꾼 것이다. 받은 지적과 받지 않은 지적은 [review.md](review.md)에 있다.

## 보는 순서 (추천)

| 순서 | 무엇을                                   | 어디서                              | 시간 |
| ---- | ---------------------------------------- | ----------------------------------- | ---- |
| 1    | 1절 먼저 찍어 보기 (답은 적기만)         | 이 문서                             | 5분  |
| 2    | 2절: 커밋 한 번에 일어나는 일, 실험 장치 | 이 문서 + runbook 0 준비            | 15분 |
| 3    | 3절: 같은 1,000행, 커밋 횟수만 다르게    | 이 문서 + runbook ① loop            | 15분 |
| 4    | 4 ~ 5절: 큰 트랜잭션, 동시 커밋          | 이 문서 + runbook ② big · ③ threads | 20분 |
| 5    | 6절: 커밋 뒤에 할 일                     | 이 문서 + runbook ④ order           | 15분 |
| 6    | 7절 얼마나 묶나 · 8절 할 수 있다         | 이 문서                             | 10분 |
| 7    | 9절 핵심 정리 — 1절 답 맞춰 보기         | 이 문서                             | 5분  |

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [기초 — 커밋 한 번에 일어나는 일](#2-기초--커밋-한-번에-일어나는-일)
3. [같은 1,000행, 커밋 횟수만 다르게](#3-같은-1000행-커밋-횟수만-다르게)
4. [큰 트랜잭션 — 커밋 한 번이 길어지면](#4-큰-트랜잭션--커밋-한-번이-길어지면)
5. [여럿이 동시에 커밋하면 — 그룹 커밋](#5-여럿이-동시에-커밋하면--그룹-커밋)
6. [커밋 뒤에 할 일 — 메일은 언제 나가나](#6-커밋-뒤에-할-일--메일은-언제-나가나)
7. [그래서 얼마나 묶나](#7-그래서-얼마나-묶나)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 (복습용)](#9-핵심-정리-복습용)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 일곱 질문에 답을 적는다. 숫자는 "몇 배쯤"으로 어림해도 된다. 맞혀야 하는 게 아니라, 틀린 곳이 이 노트에서 가장 오래 남는 곳이다. 답은 각 절의 결과에서 하나씩 나오고, [9절 핵심 정리](#9-핵심-정리-복습용)에서 한 번에 맞춰 본다.

1. 1,000행을 트랜잭션 없이 넣으면 5초쯤 걸린다. 한 트랜잭션으로 묶으면 몇 초쯤일까? 줄어든 시간은 무엇이었을까? (3절)
2. 100행마다 커밋하면(10번) 한 트랜잭션보다 얼마나 느릴까? (3절)
3. 한 트랜잭션에 JDBC 배치까지 쓰면 얼마나 더 빨라질까? (3절)
4. 100만 행을 한 번에 커밋하면 `COMMIT` 한 번은 얼마나 걸릴까? 그동안 옆의 한 행짜리 커밋은 영향을 받을까? (4절)
5. 스레드를 1개 → 16개로 늘리면 초당 커밋은 16배가 될까? 커밋 한 번은 빨라질까, 느려질까? (5절)
6. `@Transactional` 메서드 안에서 메일을 보낸 뒤 예외로 롤백되면, 주문은 몇 건 · 메일은 몇 통일까? (6절)
7. AFTER_COMMIT 리스너 안에서 `@Transactional` 없이 INSERT하면 그 행은 남을까? (6-1절)

---

## 2. 기초 — 커밋 한 번에 일어나는 일

### 2-1. `COMMIT`이 돌아오기 전에 디스크가 한 번(이상) 확인된다

트랜잭션 안의 `INSERT` · `UPDATE`는 메모리(버퍼 풀)의 페이지를 바꾸고, 그 변경을 **로그**에 적는다. 데이터 페이지 자체는 나중에 천천히 디스크에 쓴다. 대신 `COMMIT`이 "끝났다"고 답하기 전에 **로그가 디스크에 닿았는지 확인**한다. 그래야 그 직후 서버가 꺼져도 다시 켤 때 로그로 되살릴 수 있다([MySQL 8.0 "Redo Log"](https://dev.mysql.com/doc/refman/8.0/en/innodb-redo-log.html)). 이 확인이 `fsync`(운영체제에게 "캐시에 있는 이 파일을 디스크에 확실히 써 달라"고 하고 끝날 때까지 기다리는 호출)다([기초 02 7-2절](../basics/02-os.md#7-2-쓰기도-일단-캐시에--그래서-db는-fsync를-한다)).

MySQL 8.0의 기본 설정에서는 로그가 둘이다([8.0부터 binlog가 기본으로 켜진다](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#option_mysqld_log-bin)).

| 로그                       | 무엇을 위해                           | 커밋 때                                      |
| -------------------------- | ------------------------------------- | -------------------------------------------- |
| InnoDB **redo 로그**       | 서버가 죽은 뒤 커밋된 변경을 되살리기 | `innodb_flush_log_at_trx_commit=1`이면 fsync |
| **binlog** (바이너리 로그) | 레플리카로 복제, 시점 복구(PITR)      | `sync_binlog=1`이면 fsync                    |

그래서 기본 설정의 `COMMIT` 한 번은 **fsync 두 종류**를 기다린다([`innodb_flush_log_at_trx_commit`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_flush_log_at_trx_commit) · [`sync_binlog`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_sync_binlog) 모두 기본값 1). 순서는 이렇다([MySQL 8.0 "The Binary Log"](https://dev.mysql.com/doc/refman/8.0/en/binary-log.html)).

```text
redo에 "준비됨" 적고 fsync → binlog에 쓰고 fsync → redo에 "커밋됨" 표시 → OK
```

binlog 쪽 차례는 커밋들이 줄을 서서 한 묶음씩 지나간다([5절 그룹 커밋](#5-여럿이-동시에-커밋하면--그룹-커밋)). 이 맥의 컨테이너에서 커밋 한 번은 4ms쯤이다(뒤의 [3절 커밋 횟수 실험](#3-같은-1000행-커밋-횟수만-다르게)에서 잰 값이다. [내구성 노트 9-3절 MySQL 실측](../durability/concept.md#9-3-실측--mysql)에서 설정별로 쟀다). 이 노트는 그 숫자가 **앱 코드에서** 어떻게 보이는지를 본다.

### 2-2. Spring에서 커밋은 어디서 나가나

| 코드                                                               | 커밋이 나가는 때                                                                                                                                                                                                                                                                                                                   |
| ------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `@Transactional`이 없는 메서드에서 `jdbc.update` · `mapper.insert` | **문장마다**. 커넥션이 [autocommit 모드](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/Connection.html#setAutoCommit(boolean))라 문장 하나가 트랜잭션 하나다                                                                                                                                                |
| `@Transactional` 메서드 안                                         | 메서드가 **정상으로 끝난 뒤**, 프록시가 한 번. 이미 바깥 `@Transactional` 안에서 불렸다면 가장 바깥이 끝날 때([Spring 6.2.19 레퍼런스 원본 "Transaction Propagation"](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc)) |
| `TransactionTemplate.execute(…)`                                   | 콜백이 끝난 뒤 한 번                                                                                                                                                                                                                                                                                                               |

언체크 예외(`RuntimeException`)로 끝나면 커밋 대신 롤백한다. 체크 예외로 끝나면 기본은 **커밋**이다([기초 08](../basics/08-exceptions.md)). 뒤의 [6절 메일 실험](#6-커밋-뒤에-할-일--메일은-언제-나가나)에서 주문을 실패시키는 "포인트 적립 실패"도 언체크 예외(`IllegalStateException`)라서 롤백됐다.

JPA든 MyBatis든 JdbcTemplate든 같다. 셋 다 Spring의 트랜잭션 관리자를 거친다(MyBatis는 [MyBatis-Spring "Transactions"](https://mybatis.org/spring/transactions.html)). 이 노트는 SQL이 눈에 보이게 JdbcTemplate을 쓴다. MyBatis의 `for` 문 안 `mapper.insert`는 아래 [3절](#3-같은-1000행-커밋-횟수만-다르게)의 ① 트랜잭션 없이(문장마다 커밋) · ② 한 트랜잭션(끝에 한 번 커밋)과 같은 모양이다.

### 2-3. 실험 장치

- MySQL 8.0 컨테이너 하나(`commit-lab-mysql`, 127.0.0.1:3311). 설정은 손대지 않은 8.0 기본값이다. 실험 시작 때 한 줄로 찍는다.
- 표 `orders(id, item, qty, note VARCHAR(100), created_at)`. 행 하나가 약 130바이트다.
- 앱은 Spring Boot + JdbcTemplate(`src/commit`). `./gradlew -q commitLab -Pscenario=loop`처럼 시나리오를 고른다.
- 서버가 센 숫자를 함께 본다. [`Com_insert`](https://dev.mysql.com/doc/refman/8.0/en/server-status-variables.html#statvar_Com_xxx)(서버가 받은 INSERT 문 수 = 왕복 수), binlog sync 횟수(`performance_schema`. `sync_binlog=1`이면 커밋 묶음마다 한 번이라, 혼자 커밋할 때는 커밋 수와 같다), binlog에 쓴 바이트.
- 시간을 재는 시나리오는 먼저 한두 번 돌려 버린다(JIT · 커넥션 풀 예열).

---

## 3. 같은 1,000행, 커밋 횟수만 다르게

```java
// 설명용 요약 (레포에 없음) — 실제 코드는 LoopLab.java · once()
// ① 트랜잭션 없이 — 문장마다 커밋
for (int i = 0; i < 1000; i++) insert(i);

// ② 한 트랜잭션 — 끝에 커밋 1번
tx.executeWithoutResult(s -> { for (...) insert(i); });

// ③ 100행마다 커밋 — 10번
for (10번) tx.executeWithoutResult(s -> { 100행 insert });

// ④ 한 트랜잭션 + JDBC 배치 — 커밋 1번, INSERT 문도 1번
tx.executeWithoutResult(s -> jdbc.batchUpdate(sql, 1000행));
```

④의 "INSERT 문도 1번"은 접속 문자열의 `rewriteBatchedStatements=true` 덕분이다. Connector/J가 배치 1,000개를 `INSERT … VALUES (…),(…),…` 한 문장으로 바꿔 보낸다([Connector/J 9.7.0 속성 설명](https://github.com/mysql/mysql-connector-j/blob/9.7.0/src/main/resources/com/mysql/cj/LocalizedErrorMessages.properties#L1202)).

**실험 준비** (`./gradlew -q commitLab -Pscenario=loop`. 재현 명령과 전체 출력은 [runbook ① loop](runbook.md#-loop--같은-1000행-커밋-횟수만-다르게))

- 표: 2-3 실험 장치의 `orders`. 코드의 `insert(i)`는 한 행짜리 `jdbc.update`이고, `item`에 `item-i`, `qty`에 (i를 10으로 나눈 나머지 + 1), `note`에 `x` 100개를 넣는다. `tx`는 `TransactionTemplate`이다(2-2 표의 `TransactionTemplate.execute` 줄). 방법마다 표를 비우고(`TRUNCATE`) 시작한다.
- 순서: 네 방법을 200행씩 두 바퀴 돌려 예열하고 버린 뒤, ① → ② → ③ → ④ 순서로 1,000행씩 한 번 잰다.
- 맞는 결과: 네 방법 모두 행 수 1,000. 커밋 수는 ① 1,000 · ② 1 · ③ 10 · ④ 1이고, INSERT 문은 ④만 1이다.

**예측**: ①이 5초쯤 걸린다면 ② · ③ · ④는 각각 얼마쯤일까? ①과 ②의 차이는 무엇에서 올까?

**출력 읽는 법** — 실험 출력의 첫 줄은 MySQL 설정이다(`# commitLab loop · MySQL 8.0.46 · log_bin=1 · …`, 2-3 실험 장치). 그다음 `##` 제목 줄과 열 이름이 나오고, 방법마다 한 줄이 그 방법이 끝난 뒤에 찍힌다. "걸린 ms"는 앱이 잰 그 방법 전체의 시간이다. "INSERT 문(왕복)"과 "커밋(binlog sync)"은 그 방법 앞뒤로 서버 카운터(2-3 실험 장치의 `Com_insert` · binlog sync)를 읽어 뺀 값이고, "행 수"는 끝난 뒤 센 `orders`의 행 수다. [runbook ① loop](runbook.md#-loop--같은-1000행-커밋-횟수만-다르게)의 1회 출력은 이렇다(설정 줄은 뺐다).

```text
## 3절 · 같은 1,000행 넣기 (예열 뒤, 각 1번)
  방법                  걸린 ms  INSERT 문(왕복)  커밋(binlog sync)  행 수
  ① 트랜잭션 없이         4,830            1,000              1,000  1,000
  ② 한 트랜잭션             764            1,000                  1  1,000
  ③ 100행마다 커밋          690            1,000                 10  1,000
  ④ 한 트랜잭션 + 배치       46                1                  1  1,000
```

세 번 돌렸다(각 회차는 예열 2번 뒤 한 번씩). 커밋 · 문장 수는 세 번 모두 같았다. 아래 표는 세 번의 출력을 한 표로 모은 것이다(행 수는 늘 1,000이라 뺐다).

| 방법                 | 1회 ms | 2회 ms | 3회 ms | INSERT 문(왕복) | 커밋(binlog sync) |
| -------------------- | -----: | -----: | -----: | --------------: | ----------------: |
| ① 트랜잭션 없이      |  4,830 |  6,923 |  4,288 |           1,000 |             1,000 |
| ② 한 트랜잭션        |    764 |    790 |    741 |           1,000 |                 1 |
| ③ 100행마다 커밋     |    690 |    701 |    680 |           1,000 |                10 |
| ④ 한 트랜잭션 + 배치 |     46 |     48 |     51 |               1 |                 1 |

시간은 두 군데로 간다. 표의 두 숫자 열이 그 둘이다.

- **① → ②: 커밋 대기.** 둘은 INSERT 문 수가 같고 커밋 수만 999번 다르다. 그러니 `(① − ②) ÷ 999`가 커밋 한 번에 더 드는 값이다(문장마다 커넥션을 빌리는 등 자잘한 차이도 섞이지만 작다). 회차별로 4.1 · 6.1 · 3.6ms, 가운데 값 약 **4ms**다. 2절에서 말한 "fsync 두 종류를 기다린다"가 행마다 일어났다. ①은 시간의 80% 넘게를 커밋 처리에 썼고, 그 대부분이 fsync다([내구성 노트 9-3절](../durability/concept.md#9-3-실측--mysql): fsync를 기다리지 않게 설정하면 커밋 1번이 3.55 → 0.20ms).
- **② → ④: 왕복.** 둘은 커밋 수가 같고 INSERT 문 수가 1,000 대 1이다. `(② − ④) ÷ 999` = 0.72 · 0.74 · 0.69ms가 문장 하나의 값이다. 맥 ↔ 컨테이너 왕복(문장을 보내고 답을 받기까지)에, 서버가 문장을 처리하는 시간과 드라이버가 문장을 만드는 시간이 더해진 것이다. 앱과 DB가 멀수록 이 값이 커진다.
- **③은 ②와 같다.** 커밋이 10번이라도 10 × 4ms ≈ 40ms라 전체 700ms에 묻힌다. 표에서 ③이 ②보다 조금 빠른 것은 세 번 모두 그랬지만 차이(약 60ms)가 작아서 이유를 따로 확인하지 않았다. ① → ④ 순서는 늘 같았으니, ②가 ①의 뒷정리와 겹쳤을 수도 있다(추측). "커밋 10번이 해가 되지 않는다"까지만 읽는다.

①의 2회(6.9초)가 튀었다. 커밋 대기가 디스크 상태에 따라 흔들리는 값이라서다. 그래도 세 번 모두 ①이 ②의 5배 이상이었다.

> **"커밋 대기"의 값은 환경마다 다르다.** 이 맥의 컨테이너에서 4ms였다. NVMe SSD를 단 리눅스 서버라면 1ms 아래, 원격 디스크(클라우드 블록 스토리지)라면 수 ms다([AWS EBS gp3 "single-digit millisecond latency"](https://docs.aws.amazon.com/ebs/latest/userguide/general-purpose.html#gp3-ebs-volume-type), [내구성 노트 11절](../durability/concept.md#11-컨테이너--vm-위의-fsync--flush는-어디서-멈추나)). 하지만 **① 대 ②의 모양**, 곧 "행마다 디스크를 기다린다"는 어디서나 같다.

---

## 4. 큰 트랜잭션 — 커밋 한 번이 길어지면

3절의 커밋 횟수 실험만 보면 "커밋은 적을수록 좋다"로 끝난다. 그럼 100만 행을 한 트랜잭션에 넣으면 어떨까. 이번에는 **옆에서** 다른 스레드가 한 행짜리 커밋을 쉬지 않고 한다. 웹 요청이 주문 하나씩 저장하는 동안 배치가 돈다고 보면 된다.

```java
// 설명용 요약 (레포에 없음) — 실제 코드는 BigTxLab.java · withNeighbor()
// 큰 트랜잭션: 배치 1,000행씩 넣고 끝에 커밋 1번
//   → INSERT 시간과 COMMIT 시간을 따로 잰다
// 옆 스레드: 한 행짜리 autocommit INSERT 를 계속
//   → 한 번마다 걸린 시간을 구간별로 센다
```

**실험 준비** (`-Pscenario=big`, 2 ~ 3분. 재현 명령과 전체 출력은 [runbook ② big](runbook.md#-big--큰-트랜잭션))

- 표: 3절과 같은 `orders`, 같은 모양의 행. 크기는 1천 · 1만 · 10만 · 100만 행이고, 큰 트랜잭션은 JDBC 배치로 1,000행씩 넣은 뒤 끝에 한 번 커밋한다. 크기마다 표를 비우고 시작한다.
- 순서: (가) 네 크기를 혼자 차례로 돌린 뒤, (나) 네 크기를 옆 스레드와 함께 돌린다. (나)에서는 옆 스레드가 먼저 2초 동안 한 행짜리 autocommit INSERT를 쉬지 않고 하고, 그다음 큰 트랜잭션이 시작한다. 큰 `COMMIT`이 끝나고 0.3초 뒤에 옆을 멈춘다.
- 맞는 결과(옆이 큰 트랜잭션과 상관없다면): 옆 커밋 한 번은 어느 구간에서나 조용할 때와 비슷하다.
- 출력: (가) · (나) 두 표가 찍힌다. 아래 첫 표는 세 번의 (가)를 모은 것이고, (가)의 "캐시 넘침" 열(binlog 캐시를 넘어 임시 파일을 쓴 트랜잭션 수)은 네 크기 모두 1이라 뺐다. (나)의 "겹친 것 최대(n)"는 괄호 안이 겹친 표본 수다.

**예측**: 100만 행(binlog 약 136MB)의 `COMMIT` 한 번은 1천 행의 몇 배쯤 걸릴까? 그동안 옆의 한 행짜리 커밋은 영향을 받을까?

세 번 돌렸다. 크기마다 앞 크기의 뒷정리(더티 페이지 쓰기)가 끝나기를 기다린 뒤 시작했다. 먼저 (가) 큰 트랜잭션 혼자다.

| 행 수     | binlog에 쓴 양 | INSERT ms (세 번)        | `COMMIT` ms (세 번) |
| --------- | -------------: | ------------------------ | ------------------- |
| 1,000     |         0.13MB | 49 · 44 · 60             | 10 · 5 · 9          |
| 10,000    |          1.3MB | 271 · 261 · 482          | 12 · 88 · 12        |
| 100,000   |           13MB | 1,730 · 1,602 · 1,639    | 76 · 82 · 55        |
| 1,000,000 |          136MB | 13,813 · 15,170 · 13,347 | 519 · 1,281 · 6,074 |

`COMMIT` 한 번이 행 수를 따라 길어졌다. 1만 행까지는 커밋 한 번(약 4ms)과 크게 다르지 않다(2회의 88ms 같은 튐은 있다). 100만 행에서는 0.5 ~ 1.3초였고, 한 번은 6초까지 튀었다. 같은 크기를 먼저 돌린 3회(runbook ② big의 "먼저 돌린 3회")에서는 0.3 ~ 0.7초였다. **크게, 그리고 크게 흔들린다**가 이 표의 요점이다.

왜 커밋 순간에 시간이 몰릴까. InnoDB redo 로그는 트랜잭션이 도는 동안 계속 써 둔다(큰 트랜잭션은 로그 버퍼가 차면 커밋 전에도 쓴다. [`innodb_log_buffer_size`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_log_buffer_size)). 반면 binlog는 트랜잭션의 변경을 따로 모아 뒀다가([binlog 캐시](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_cache_size), 기본 32KB를 넘으면 임시 파일. 위 네 크기 모두 넘쳤다) **커밋하는 순간 한꺼번에** binlog 파일에 쓰고 fsync한다([MySQL 8.0 "The Binary Log"](https://dev.mysql.com/doc/refman/8.0/en/binary-log.html)). 100만 행이면 136MB를 그때 쓴다.

이제 (나) 옆에서 다른 스레드가 한 행짜리 커밋을 계속하는 동안 같은 일을 했다. 옆 커밋 한 번이 걸린 시간을 세 구간으로 나눠 셌다.

- **조용할 때**: 큰 트랜잭션을 시작하기 전 2초
- **INSERT 중**: 큰 트랜잭션이 행을 넣는 동안
- **COMMIT과 겹친 것**: 시간이 큰 `COMMIT`과 조금이라도 겹친 옆 커밋. 큰 커밋 동안 옆이 막혀 있으면 이런 표본은 몇 개뿐이라, 개수(n)를 같이 적는다

p99는 "100번 중 가장 느린 1번쯤"의 값이다([용어집](../basics/glossary.md)). 100만 행의 결과다(1천 ~ 10만 행은 runbook ② big).

| 회차 | 그 회차의 `COMMIT` | 조용할 때 가운데 값 · p99 | INSERT 중 p99 | **COMMIT과 겹친 것 최대 (n)** |
| ---: | -----------------: | ------------------------: | ------------: | ----------------------------: |
|    1 |           1,816 ms |              3.4 · 8.8 ms |       42.0 ms |            **1,813.9 ms** (2) |
|    2 |             519 ms |             3.5 · 14.0 ms |       44.5 ms |              **509.8 ms** (4) |
|    3 |             434 ms |              3.7 · 8.6 ms |       32.0 ms |              **431.6 ms** (3) |

**옆 커밋이 큰 커밋이 끝날 때까지 기다렸다.** 평소 4ms쯤이던 한 행짜리 커밋 하나가, 큰 `COMMIT`과 겹치자 그 `COMMIT` 시간과 거의 같은 시간을 기다렸다. 세 번 모두 그랬고, 먼저 돌린 3회(runbook ② big)도 그랬다(692 · 536 · 524ms, 그 회차의 `COMMIT` 706 · 538 · 525ms). 10만 행도 같은 모양이었다(옆 최대 69 · 165 · 62ms, `COMMIT` 74 · 126 · 66ms). 서로 다른 행을 쓰는데도 그렇다. AUTO_INCREMENT 락 때문도 아니다. 8.0 기본(`innodb_autoinc_lock_mode=2`)은 INSERT끼리 그 락으로 줄을 세우지 않는다([MySQL 8.0 "AUTO_INCREMENT Handling in InnoDB"](https://dev.mysql.com/doc/refman/8.0/en/innodb-auto-increment-handling.html#innodb-auto-increment-lock-modes)).

**binlog 때문인가 — 끄고 다시 쟀다.** 원인 후보는 둘이었다. binlog에 커밋이 순서대로 들어가서 줄을 서는 것, 아니면 큰 쓰기가 디스크를 붙잡아 옆의 redo fsync도 밀리는 것. 그래서 binlog만 끈 MySQL([`--disable-log-bin`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#option_mysqld_log-bin), 나머지 같음)로 같은 실험을 세 번 했다.

| binlog | 100만 행 `COMMIT` (혼자, 세 번) | 옆과 함께: `COMMIT` → 겹친 옆 커밋 최대 (n)       | 조용할 때 옆 커밋 가운데 값 |
| ------ | ------------------------------- | ------------------------------------------------- | --------------------------- |
| 켬     | 519 · 1,281 · 6,074 ms          | 1,816 → 1,814 (2) · 519 → 510 (4) · 434 → 432 (3) | 3.4 ~ 3.7 ms                |
| 끔     | 9 · 6 · 15 ms                   | 6 → 4.2 (2) · 41 → 62.5 (3) · 5 → 6.5 (2)         | 2.0 ~ 2.3 ms                |

binlog를 끄자 100만 행 `COMMIT`이 **한 행짜리 커밋과 같은 크기**(몇 ms)가 됐고, 옆도 기다리지 않았다. redo는 INSERT하는 동안 이미 써 뒀으니 커밋 때 할 일이 적다. 그러니 큰 커밋이 길고 옆이 줄을 선 것은 **binlog 쪽 일**이다. MySQL은 binlog 파일 하나에 커밋을 차례로 쓰고 fsync한다(2-1절에서 본 redo → binlog → redo 순서, [`binlog_order_commits`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_order_commits)). 136MB를 쓰는 커밋 뒤에 선 작은 커밋은, 그 쓰기와 fsync가 끝나야 자기 차례가 온다. 이 차례의 안쪽(어느 락에서 기다렸는지)까지는 찍지 않았다.

> 1천 · 1만 행에서는 큰 커밋이 짧아서(10ms 안팎) 옆 커밋의 평소 흔들림(p99 10 ~ 30ms)에 묻혔다. 이 영향은 십여 MB(10만 행)부터 보였다.

**INSERT 중에도 옆이 느려졌다.** 100만 행을 넣는 13 ~ 15초 동안 옆 커밋의 p99는 32 ~ 45ms로, 조용할 때(9 ~ 14ms)의 3 ~ 4배였다. 이것은 binlog를 꺼도 비슷했다(p99 21 ~ 28ms, 조용할 때 6 ~ 23ms). binlog가 아닌 다른 것, 곧 같은 redo 로그와 디스크를 나눠 쓰는 것(옆의 redo fsync가 큰 트랜잭션이 쌓아 둔 redo까지 함께 내려야 한다)과 데이터 페이지 쓰기로 보인다. 원인을 더 가르지는 않았다(쓰기가 디스크에 닿는 길은 [쓰기 경로 노트](../write-path/concept.md)).

실무에서 이 모양은 이렇게 보인다. 밤 배치가 `DELETE FROM 로그 WHERE 날짜 < …` 하나로 수백만 행을 지우거나, 관리 화면이 대량 `UPDATE`를 한 트랜잭션으로 한다. 그 커밋 순간 주문 저장 API의 응답 시간이 수백 ms로 튄다. 그 API의 코드에는 아무 문제가 없다. 이 실험은 INSERT였다. UPDATE는 binlog에 행 전체를 바뀌기 전 · 후 두 벌 적어서 행당 binlog가 더 크고(DELETE는 지운 행 한 벌로 INSERT와 비슷하다. [`binlog_row_image`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_row_image)), 큰 트랜잭션은 도중에 롤백하면 되돌리는 데도 오래 걸린다([MySQL 8.0 "Optimizing InnoDB Transaction Management"](https://dev.mysql.com/doc/refman/8.0/en/optimizing-innodb-transaction-management.html), 둘 다 재지 않음).

---

## 5. 여럿이 동시에 커밋하면 — 그룹 커밋

반대쪽 극단이다. 스레드 N개가 각자 한 행짜리 커밋을 5초 동안 반복한다. 웹 요청이 동시에 들어오는 모양이다.

**실험 준비** (`-Pscenario=threads`. 재현 명령과 전체 출력은 [runbook ③ threads](runbook.md#-threads--동시-커밋))

- 표: 3절과 같은 `orders`. 스레드 1 · 4 · 16개마다 표를 비우고, 스레드마다 한 행짜리 autocommit INSERT를 5초 동안 쉬지 않고 반복한다. 시작 전에 스레드 4개로 2초 예열한다.
- 맞는 결과(커밋끼리 묶이지 않는다면): 커밋당 binlog sync가 스레드 수와 상관없이 1.00이다.
- 출력: 스레드 수마다 한 줄에 커밋 수 · 초당 커밋(커밋 수 ÷ 5) · 커밋 1번(ms) · "커밋당 redo fsync · binlog sync"가 찍힌다. 아래 표는 세 번의 초당 커밋 · 커밋 1번 · 커밋당 binlog sync를 모은 것이다. redo 쪽을 뺀 이유는 표 아래 상자에 있다.

**예측**: 스레드를 1개 → 16개로 늘리면 커밋 한 번에 걸리는 시간은? 초당 커밋 수는 16배가 될까?

세 번 돌렸다. "커밋 1번"은 autocommit INSERT 한 번(왕복 + 커밋)이 걸린 시간의 평균이다.

| 스레드 | 초당 커밋 (세 번)     | 커밋 1번 ms (세 번)   | 커밋당 binlog sync |
| -----: | --------------------- | --------------------- | -----------------: |
|      1 | 231 · 186 · 203       | 4.33 · 5.36 · 4.92    |               1.00 |
|      4 | 541 · 437 · 521       | 7.40 · 9.16 · 7.72    |               0.50 |
|     16 | 1,505 · 1,483 · 1,463 | 10.66 · 10.81 · 11.17 |               0.14 |

스레드를 16배로 늘리자 **초당 커밋은 약 7배**(가운데 값 203 → 1,483)가 됐고, **커밋 한 번은 약 2배**(4.9 → 10.8ms) 느려졌다.

왜 16배가 아니고, 왜 1배도 아닌가. 마지막 열에 답이 있다. 스레드 16개일 때 binlog sync가 커밋 100번에 14번만 일어났다. **sync 한 번에 커밋 약 7개가 묻어갔다**(1 ÷ 0.14). 한 커밋이 fsync를 기다리는 동안 도착한 다른 커밋들이 다음 fsync에 함께 실린다. 이것이 **그룹 커밋**이다(원리는 [내구성 노트 9절 "DB가 fsync를 쓰는 법"](../durability/concept.md#9-db가-fsync를-쓰는-법---그룹-커밋)에서 다뤘다).

- 한 요청 입장에서는 앞 그룹의 fsync가 끝나기를 기다렸다가 자기 그룹의 fsync를 기다린다. 그래서 커밋 한 번이 느려졌다.
- 전체로는 fsync 한 번이 커밋 여러 개를 처리하니 초당 커밋이 늘었다.
- 16배가 안 된 것은 그룹이 둘로 나뉘어 번갈아 fsync하기 때문으로 보인다. 한 그룹이 fsync하는 동안 다음 그룹이 모인다. 그러면 그룹 크기 ≈ 스레드 수 ÷ 2인데, 스레드 4개에서 정확히 2(0.50), 16개에서 약 7이었다. [내구성 노트 9-2 · 9-3절의 PostgreSQL · MySQL 실측](../durability/concept.md#9-2-실측--postgresql)에서 본 모양과 같다.
- 두 숫자는 따로 놀지 않는다. 스레드가 쉬지 않고 커밋하니 **커밋 1번 ≈ 스레드 수 ÷ 초당 커밋**이다(16 ÷ 1,483 ≈ 10.8ms). "처리량 7배, 지연 2배"는 한 사실의 두 얼굴이다.

> 여기서 "binlog sync"는 binlog 파일에 대한 fsync 한 번이다. redo 로그 쪽 fsync 수는 커밋과 상관없는 것이 섞여서 표에서 뺐다(runbook 0절 준비).

3 ~ 5절을 합치면 이렇다. 커밋을 **혼자 자주** 하면 디스크를 매번 기다린다(3절 ①). **여럿이 동시에** 하면 서로 묻어가서 덜 아프다(5절). **하나를 크게** 하면 그 커밋 뒤에 남들이 선다(4절).

---

## 6. 커밋 뒤에 할 일 — 메일은 언제 나가나

주문을 저장하고 메일을 보내는 서비스다. 메일 다음에 포인트 적립이 있고, 그게 실패할 수 있다.

예제가 바뀐다. 3 ~ 5절은 시간을 재려고 같은 행을 잔뜩 넣었지만, 여기서는 커밋 순간과 메일의 앞뒤를 보려고 주문 한 건만 저장한다. 표는 같은 `orders`이고, 주문은 `item`이 `A-100`인 한 행이다. 메일은 진짜로 보내지 않는다. 아래 코드의 `mail`(`FakeMail`)은 "✉ 메일 발송" 한 줄을 찍고 세기만 한다. 포인트 적립도 실제 표가 없다. `pointFails`가 `true`면 예외를 던져 실패를 흉내 낸다.

> [트랜잭션 노트 12절 "커밋된 다음에 할 일"](../transactions/concept.md#12-커밋된-다음에-할-일--트랜잭션-이벤트)에서 H2로 이미 본 내용이다. 여기서는 실제 MySQL에서, 메일이 나가는 줄을 **커밋이 실제로 일어나는 순간**과 나란히 찍어 본다. 3 ~ 5절에서 본 "커밋"이 코드의 어느 줄 뒤에 오는지 눈으로 확인하려는 것이다.

```java
// OrderService.java · placeAndMail() — 찍는 코드를 빼고 줄였다
@Transactional
public void placeAndMail(String item, boolean pointFails) {   // (가)
    save(item);                         // INSERT 주문
    mail.send(item + " 주문 완료");     // 메일
    if (pointFails) throw new IllegalStateException("포인트 적립 실패");
}
```

고친 쪽은 메일을 직접 보내지 않고 **사건(이벤트)** 만 남긴다. 메일은 리스너가 커밋이 끝난 뒤에 보낸다.

```java
// OrderService.java · placeWithEvent() — 찍는 코드를 빼고 줄였다
@Transactional
public void placeWithEvent(String item, boolean pointFails) { // (나)
    save(item);
    events.publishEvent(new OrderPlaced(item));
    if (pointFails) throw new IllegalStateException("포인트 적립 실패");
}

// MailAfterCommit.java · on() — 6-1 (바)용 분기를 뺐다
@TransactionalEventListener   // 기본 phase = AFTER_COMMIT
public void on(OrderPlaced e) { mail.send(e.item() + " 주문 완료"); }
```

실험은 커밋 · 롤백이 실제로 일어나는 순간에 한 줄씩 찍는다(`TransactionSynchronization`).

**실험 준비** (`-Pscenario=order`. 재현 명령과 전체 출력은 [runbook ④ order](runbook.md#-order--메일은-언제-나가나))

- 순서: (가) 성공 → (가) 실패 → (나) 성공 → (나) 실패. 경우마다 `orders`를 비우고 `A-100`을 저장한 뒤, 끝에 DB의 주문 수와 나간 메일 수를 센다.
- 바라는 결과: 실패하면 주문도 메일도 없고(0건 · 0통), 성공하면 둘 다 하나씩이다.

**출력 읽는 법** — 한 줄이 일이 일어난 순간 하나이고, 위에서 아래로 일어난 순서다. `INSERT 주문` · `✉ 메일 발송` · `이벤트 발행` · `메서드 끝 (return)`은 코드가 그 자리에서 찍는다. `—`로 시작하는 줄은 트랜잭션 쪽에서 찍는다. `— 커밋 시작`은 실제 커밋 직전, `— 커밋 끝`은 커밋이 끝난 직후, `— 롤백 끝`은 롤백이 끝난 직후다. `→` 줄은 그 경우가 끝난 뒤 센 결과다.

**예측**: (가)에서 포인트 적립이 실패하면 DB의 주문은 몇 건, 나간 메일은 몇 통일까? (나)에서는?

세 번 돌려 세 번 모두 같은 순서였다(runbook ④ order에 원본). 먼저 성공한 두 경우다.

```text
  (가) 메서드 안에서 메일 · 성공
    INSERT 주문 A-100
    ✉ 메일 발송: A-100 주문 완료
    메서드 끝 (return)
    — 커밋 시작
    — 커밋 끝 (이제 DB에 남는다)
    → DB의 주문 1건 · 나간 메일 1통

  (나) 커밋 뒤에 메일 · 성공
    INSERT 주문 A-100
    이벤트 발행 (메일은 아직 안 나감)
    메서드 끝 (return)
    — 커밋 시작
    — 커밋 끝 (이제 DB에 남는다)
    ✉ 메일 발송: A-100 주문 완료
    → DB의 주문 1건 · 나간 메일 1통
```

포인트 적립이 실패한 두 경우다(호출한 쪽이 받은 예외를 찍는 줄은 뺐다).

```text
  (가) 메서드 안에서 메일 · 메일 뒤에 포인트 적립 실패
    INSERT 주문 A-100
    ✉ 메일 발송: A-100 주문 완료
    포인트 적립 실패 → 예외
    — 롤백 끝 (주문은 DB에 없다)
    → DB의 주문 0건 · 나간 메일 1통

  (나) 커밋 뒤에 메일 · 메일 뒤에 포인트 적립 실패
    INSERT 주문 A-100
    이벤트 발행 (메일은 아직 안 나감)
    포인트 적립 실패 → 예외
    — 롤백 끝 (주문은 DB에 없다)
    → DB의 주문 0건 · 나간 메일 0통
```

| 경우             | (가) 메서드 안에서 메일 | (나) 커밋 뒤에 메일                        |
| ---------------- | ----------------------- | ------------------------------------------ |
| 성공             | 주문 1 · 메일 1         | 주문 1 · 메일 1 (메일은 "커밋 끝" 다음 줄) |
| 포인트 적립 실패 | 주문 **0** · 메일 **1** | 주문 0 · 메일 0                            |

**롤백은 DB만 되돌린다.** (가)의 메일은 `return`보다도, 커밋 시작보다도 먼저 나갔다. 롤백이 거둘 수 있는 것은 DB 안의 변경뿐이다. 메일 · 메시지 발행 · 외부 API 호출 · 캐시 삭제 · 파일 업로드는 이미 일어났다. 고객은 없는 주문의 "주문 완료" 메일을 받는다.

**성공한 경우에도 (가)는 위험하다.** (가) 성공의 순서를 보면 메일 → 메서드 끝 → 커밋 시작 → 커밋 끝이다. 메일과 커밋 사이에서 커밋 자체가 실패할 수 있다(커넥션 끊김 · 소켓 타임아웃. JPA라면 커밋 직전 flush에서 제약 위반). 그래도 메일은 나가 있다.

(나)의 `@TransactionalEventListener`는 커밋이 **끝난 뒤에만** 리스너를 부른다. 롤백되면 부르지 않는다([Spring 6.2 Javadoc `TransactionPhase.AFTER_COMMIT`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/event/TransactionPhase.html#AFTER_COMMIT)). 다만 이것으로 끝은 아니다.

- 커밋이 끝나고 메일을 보내기 전에 프로세스가 죽으면, 그 메일은 영영 안 나간다. 보낼 일이 메모리에만 있었다. [두 번 쓰기 노트 3절 "저장과 발송 사이에서 죽이기"](../dual-write/concept.md#3-실험--저장과-발송-사이에서-죽이기)에서는 이 틈을 `kill -9`로 60번 찔러 12번 잃었다. 잃으면 안 되는 일은 같은 트랜잭션에 "보낼 일"을 적어 두는 **아웃박스**를 쓴다([같은 노트 4절 트랜잭셔널 아웃박스](../dual-write/concept.md#4-트랜잭셔널-아웃박스--사라지지-않게)).
- 리스너는 같은 스레드에서 돈다. 메일 서버가 3초 걸리면 요청도 3초 늦게 끝난다(커밋은 이미 됐다). 그 시간이 문제면 리스너에 `@Async`를 붙이거나 아웃박스로 간다.

### 6-1. 함정 둘 — 트랜잭션이 없을 때, 리스너 안에서 DB에 쓸 때

같은 실험에 경우 넷을 더했다(세 번 모두 같은 결과, runbook ④ order).

```java
// OrderService.java · placeNoTx() — 찍는 코드를 빼고 줄였다
public void placeNoTx(String item) {            // (다) @Transactional 없음
    save(item);
    events.publishEvent(new OrderPlaced(item));
}

// MailLogAfterCommit.java · on() — condition · 찍는 코드를 뺐다
@TransactionalEventListener                      // (라) 리스너에서 그냥 INSERT
public void on(MailLogged e) { jdbc.update("INSERT INTO mail_log ..."); }

// MailLogAfterCommit.java · Fresh.on() — condition · 찍는 코드를 뺐다
@TransactionalEventListener                      // (마) 새 트랜잭션에서 INSERT
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void on(MailLogged e) { jdbc.update("INSERT INTO mail_log ..."); }
```

**실험 준비** (6절과 같은 `-Pscenario=order` 한 번에 함께 돈다)

- 표: `orders`에 더해, 리스너가 "메일 보냄" 기록을 남기는 `mail_log(id, item)` 표가 있다. 경우마다 `orders`를 비우고, (라) · (마)는 `mail_log`도 비운다. (라) · (마)의 서비스는 주문 `A-100`을 저장하고 `MailLogged` 이벤트를 발행한다. 이 이벤트에 든 값(`newTx`)이 (라)와 (마) 중 어느 리스너가 받을지 고른다.
- (바)는 주문 이름을 `DOWN-1`로 한다. 메일 리스너는 이름이 `DOWN`으로 시작하면 메일 서버가 죽은 것처럼 예외를 던진다.
- 순서: (다) → (바) → (라) → (마). 전체를 기본 설정으로 한 번, 커넥션 풀의 autocommit을 끄고(`-Pargs='--spring.datasource.hikari.auto-commit=false'`) 한 번 더 돌린다. 아래 표의 오른쪽 열이 둘째 결과다.
- 출력: 6절과 같은 모양이다. (라)에는 리스너 안에서 찍은 `리스너:` 줄이 셋 더 나온다.

| 경우                                    | 결과 (기본 설정)                                             | 풀이 `auto-commit=false`일 때 |
| --------------------------------------- | ------------------------------------------------------------ | ----------------------------- |
| (다) 트랜잭션 없이 이벤트 발행          | 주문 1건 · 메일 **0통**. 리스너가 아예 불리지 않았다         | (주문도 0건 — 아래 설명)      |
| (라) 리스너에서 그냥 INSERT             | mail_log **1건** — 하지만 리스너 안에서는 아직 커밋 전이었다 | mail_log **0건**, 오류 없음   |
| (마) 리스너에서 `REQUIRES_NEW`로 INSERT | mail_log 1건                                                 | mail_log 1건                  |
| (바) 리스너(메일)가 예외를 던짐         | 주문 1건 · 메일 0통. **호출한 쪽은 정상 반환**, 로그만 남음  | 같음                          |

**(다)** `@TransactionalEventListener`는 진행 중인 트랜잭션에 붙어서 "커밋되면 불러 줘"를 예약한다. 트랜잭션이 없으면 예약할 곳이 없어서 **조용히 건너뛴다**(오류도 경고도 없었다). [`fallbackExecution = true`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/event/TransactionalEventListener.html#fallbackExecution())를 주면 트랜잭션이 없을 때 바로 부른다. "메일이 안 나간다"는 문의가 오면 먼저 볼 곳이다. 같은 클래스 안에서 `this.place()`로 불러 `@Transactional`이 빠진 경우도 여기에 해당한다.

**(라)는 남았지만 믿으면 안 된다.** 리스너 안에서 찍어 보면 이렇다.

```text
    — 커밋 끝 (이제 DB에 남는다)
    리스너: mail_log INSERT (새 트랜잭션 없이) — 오류 없음
    리스너: 커넥션 autocommit = false
    리스너: 다른 커넥션에서 본 mail_log = 0건
```

원래 트랜잭션은 이미 커밋됐는데, 커넥션은 아직 스레드에 묶여 있고 autocommit도 꺼진 채다. 리스너의 INSERT는 그 커넥션에 **합류하지만, 커밋은 다시 오지 않는다**(AFTER_COMMIT 리스너가 도는 [Spring 6.2 Javadoc `TransactionSynchronization.afterCompletion`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/support/TransactionSynchronization.html#afterCompletion(int))이 이렇게 경고한다). 다른 커넥션에서는 0건이었다. 그 뒤 Spring이 커넥션을 정리하며 autocommit을 원래대로(켬) 되돌리는데([`DataSourceTransactionManager` v6.2.19 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceTransactionManager.java#L388-L390)), JDBC 규칙상 autocommit을 켜는 순간 진행 중이던 것이 커밋된다([JDK 21 `Connection.setAutoCommit`](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/Connection.html#setAutoCommit(boolean))). 기본 설정에서 1건이 남은 것은 이 **부수 효과** 덕분이다.

그래서 커넥션 풀을 `spring.datasource.hikari.auto-commit=false`로 두면(성능 때문에 이렇게 두는 설정이 있다. [같은 소스 290 ~ 292줄 주석](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceTransactionManager.java#L290-L292)) 되돌릴 autocommit이 없다. 커넥션은 커밋되지 않은 INSERT를 안고 풀로 돌아가고, mail_log는 **오류 하나 없이 0건**이었다. (풀이 커넥션을 돌려받으면서 롤백한 것으로 보인다. [HikariCP 6.3.3 `ProxyConnection.close`](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/src/main/java/com/zaxxer/hikari/pool/ProxyConnection.java#L249-L251)가 autocommit이 꺼진 커넥션을 돌려받을 때 롤백한다. 그 순간을 따로 찍지는 않았다.) (다)의 주문까지 0건이 된 것도 같은 이유다. 트랜잭션 없이 autocommit도 꺼져 있으니 아무도 커밋하지 않았다.

**(바)** 메일 서버가 죽어서 리스너가 예외를 던져도, 호출한 쪽(컨트롤러)은 **정상 반환**을 받았다. 커밋은 이미 끝났고, Spring은 커밋 뒤 단계의 예외를 로그로만 남긴다(위 `afterCompletion` Javadoc: "logged but not propagated").

```text
      [log] TransactionSynchronizationUtils:
        TransactionSynchronization.afterCompletion threw exception
java.lang.IllegalStateException: 메일 서버 연결 실패
```

사용자는 "주문 완료" 화면을 보는데 메일은 안 왔다. 이 로그 한 줄이 유일한 흔적이다. "메일이 안 왔다"는 문의가 오면 (다)와 함께 먼저 찾아볼 곳이다.

**(마)** 리스너에 `@Transactional(propagation = REQUIRES_NEW)`를 붙이면 새 트랜잭션을 열고 커밋한다. 두 설정 모두에서 남았다. 그냥 `@Transactional`(기본 `REQUIRED`)을 붙이면 어떨까. 이미 끝난 트랜잭션에 참여하려 들 것이다. 그래서 Spring은 앱이 뜰 때 막는다. 이 노트의 Spring Boot 3.5(Spring 6.2)에서 붙여 보니 이렇게 시작이 실패했다(줄임).

```text
IllegalStateException: @TransactionalEventListener method must not be
annotated with @Transactional unless when declared as REQUIRES_NEW or
NOT_SUPPORTED
```

---

## 7. 그래서 얼마나 묶나

3 ~ 5절을 합치면 커밋에는 두 방향의 비용이 있다.

| 커밋을 자주 하면 (작게)                                       | 커밋을 드물게 하면 (크게)                                                                                                                                                                      |
| ------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 커밋마다 fsync를 기다린다(3절 ①: 행마다 약 4ms)               | `COMMIT` 한 번이 길어지고, 그동안 옆 커밋이 줄을 선다(4절)                                                                                                                                     |
| 다른 요청과 묶이면 덜 아프다(5절 그룹 커밋)                   | 트랜잭션이 잡은 행 락을 오래 쥔다(같은 행을 쓰려는 요청이 기다림)                                                                                                                              |
| 중간에 실패해도 앞부분은 남는다 — 어디까지 했는지 적어야 한다 | 실패하면 전부 롤백되고 처음부터 다시 한다                                                                                                                                                      |
|                                                               | 레플리카는 원본이 커밋한 뒤에야 그 트랜잭션을 받아 한 덩어리로 적용한다(복제 지연. [MySQL 8.0 "The Binary Log"](https://dev.mysql.com/doc/refman/8.0/en/binary-log.html))                      |
|                                                               | DBA가 [`max_binlog_cache_size`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_max_binlog_cache_size)를 낮춰 뒀다면 한도를 넘는 트랜잭션은 오류로 실패한다 |

오른쪽 아래 네 줄(락 · 다시 하기 · 복제 · 캐시 한도)은 이 노트에서 재지 않았다. 락은 [트랜잭션 노트](../transactions/concept.md), 복제는 [복제 지연 노트](../replication/concept.md)가 다룬다.

3절의 ③ 100행마다 커밋이 답의 모양을 보여 준다. **100행마다 커밋(10번)은 한 번에 커밋한 ②와 시간이 같았다.** 커밋 10번의 대기(10 × 4ms ≈ 40ms)는 전체에 묻힌다. 그러니 대량 처리는 **수백 ~ 수천 행씩 끊어서 커밋**(청크 커밋)하면 커밋 대기는 거의 다 없애면서, 한 번의 `COMMIT`이 옆을 세우는 시간도 작게(4절 큰 트랜잭션 표의 1만 행 기준 10ms 안팎) 둘 수 있다.

청크 커밋을 짤 때 가장 흔한 실수는 **청크 메서드를 같은 클래스에 두는 것**이다.

```java
// 설명용 예시 (레포에 없음)
@Service
class Importer {
    public void importAll(List<Row> rows) {
        for (List<Row> chunk : partition(rows, 1000))
            saveChunk(chunk);  // ✗ this.saveChunk() — 프록시를 안 거친다
    }

    @Transactional
    void saveChunk(List<Row> chunk) { ... }   // 트랜잭션이 안 열린다
}
```

같은 클래스 안의 호출은 프록시를 거치지 않아서 `@Transactional`이 없는 것과 같다([트랜잭션 8-2절](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것)). 그러면 `saveChunk` 안의 INSERT마다 커밋하는 3절 ①(트랜잭션 없이)이 된다. 반대로 `importAll`에 `@Transactional`을 붙이면 청크가 전부 한 트랜잭션에 들어가 4절의 큰 트랜잭션이 된다. 경계를 코드로 직접 쥐는 쪽이 헷갈리지 않는다.

```java
// 설명용 예시 (레포에 없음) — 비슷한 실제 코드는 LoopLab.java · once()
public void importAll(List<Row> rows) {          // @Transactional 없음
    for (List<Row> chunk : partition(rows, 1000)) {
        tx.executeWithoutResult(s -> {           // 청크마다 BEGIN … COMMIT
            mapper.insertAll(chunk);
            // 어디까지 했는지, 같은 트랜잭션에 적는다
            progress.markDone(chunk.last().id());
        });
    }
}
```

`tx`는 `TransactionTemplate`이다(3절 ③ 100행마다 커밋이 이 모양이다). 별도 빈에 `@Transactional` 메서드를 두고 불러도 된다. `progress.markDone`은 "마지막으로 끝낸 id"를 표 한 줄에 적는 것이다. 청크와 같은 트랜잭션이니, 중간에 죽으면 둘 다 남거나 둘 다 없다. 다시 시작할 때 그 id 다음부터 읽으면 된다.

- 청크 크기는 **행 수보다 트랜잭션 크기(binlog 바이트)** 로 생각한다. 4절에서 `COMMIT` 시간은 binlog 쪽 일이었다(끄면 사라졌다). 행이 크면 같은 1,000행이라도 binlog가 커진다. 다만 이 실험은 행 크기가 고정이라 "행 수"와 "바이트"를 따로 가르지는 못했다.
- 청크마다 "어디까지 했는지"를 같은 트랜잭션에 함께 적어 두면, 중간에 죽어도 거기서부터 다시 할 수 있다. Spring Batch의 청크 처리(`chunk(1000)`)가 정확히 이 모양이다(커밋 지점마다 진행 상태를 저장한다. [Spring Batch 5.2 "ExecutionContext"](https://docs.spring.io/spring-batch/reference/5.2/domain.html#executioncontext)).
- 왕복도 줄이려면 JDBC 배치(3절 ④)를 같이 쓴다. MySQL은 접속 문자열에 `rewriteBatchedStatements=true`가 있어야 배치가 한 문장으로 묶인다. MyBatis는 `ExecutorType.BATCH`로 배치를 쓰는데, 오류가 `flush` 때로 미뤄지는 점을 조심한다([실패 신호 노트 7-1절](../failure-signals/concept.md#7-1-batch-실행기--숫자도-실패-위치도-달라진다)).

**설정으로 줄이는 길도 있다.** `innodb_flush_log_at_trx_commit=2` · `sync_binlog=0`이면 커밋이 fsync를 기다리지 않아 몇 배에서 수십 배 빨라진다. 대신 OS가 죽거나 전원이 나가면 redo 쪽은 최근 약 1초의 커밋을 잃고([`innodb_flush_log_at_trx_commit`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_flush_log_at_trx_commit)), binlog에서는 커밋된 트랜잭션이 빠질 수 있다(레플리카 · 시점 복구와 어긋남. [`sync_binlog`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_sync_binlog)). 앱 개발자가 혼자 정할 일이 아니고, 무엇을 잃는지는 [내구성 노트 10절](../durability/concept.md#10-손실을-허용하는-설정--정확히-무엇을-잃나)에 정리돼 있다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것. 명령은 runbook에 있다.

- [ ] `./gradlew -q commitLab -Pscenario=loop`를 돌리고, **노트를 닫고** 걸린 ms로 `(① − ②) ÷ 999`를 계산해 커밋 한 번의 값을 낸다. ②와 ④는 "INSERT 문(왕복)" 열로 차이를 설명한다(3절 · runbook ① loop).
- [ ] `-Pscenario=big`의 (나) 표 100만 행 줄에서 `COMMIT`과 "겹친 것 최대"가 거의 같은 걸 짚는다. binlog를 끈 컨테이너(`--cm.port=3312`)로 다시 돌려 두 숫자가 몇 ms로 줄어드는 걸 본다(4절 · runbook ② big).
- [ ] `-Pscenario=threads` 출력의 16개 줄에서 "커밋당 binlog sync"로 sync 한 번에 묻어간 커밋 수를, 초당 커밋으로 커밋 1번의 ms를 계산한다(5절 · runbook ③ threads).
- [ ] `-Pscenario=order`의 (가) 실패 출력에서 "✉ 메일 발송" 줄이 "— 롤백 끝"보다 위에 있는 걸 짚는다. 풀 `auto-commit=false`로 다시 돌려 (라)의 mail_log가 0건이 되는 걸 본다(6 · 6-1절 · runbook ④ order).

**PR에서 물어볼 것** — 쓰기 코드를 쓰거나 리뷰할 때.

- [ ] `for` 문 안에서 `save` · `insert` · `update`를 부르는 곳이 **트랜잭션 안**인가? 밖이면 행마다 커밋이다(3절 ①). 같은 클래스 안에서 `this.method()`로 부르면 `@Transactional`이 없는 것과 같다([트랜잭션 8-2절](../transactions/concept.md#8-2-자기-호출--프록시를-안-거치면-transactional은-없는-것)).
- [ ] 대량 처리(수만 행 이상)를 **한 트랜잭션**에 넣지 않았나? 청크로 끊었나(7절)?
- [ ] 메일 · 메시지 발행 · 외부 API 호출 · 캐시 삭제처럼 **되돌릴 수 없는 일**이 `@Transactional` 메서드 안에서 커밋보다 먼저 일어나지 않나(6절)?
- [ ] `@TransactionalEventListener`(AFTER_COMMIT)로 옮겼다면, 그 일이 사라져도 되는가? 프로세스가 커밋 직후에 죽으면 그 일은 일어나지 않는다. 잃으면 안 되면 아웃박스다([두 번 쓰기 노트 4절](../dual-write/concept.md#4-트랜잭셔널-아웃박스--사라지지-않게)).
- [ ] AFTER_COMMIT 리스너 안에서 다시 DB에 쓰나? 그러면 `@Transactional(propagation = REQUIRES_NEW)`가 붙어 있나? 없으면 그 INSERT는 어느 커밋에도 속하지 않고, 풀 설정에 따라 오류 없이 사라진다(6-1절 (라)).
- [ ] 커밋 뒤 리스너가 실패하면 누가 아나? 호출한 쪽은 정상 반환을 받는다. 로그를 보거나, 실패를 다시 시도할 곳(아웃박스 · 재시도 표)이 있어야 한다(6-1절 (바)).
- [ ] `publishEvent`를 부르는 메서드가 정말 트랜잭션 안인가? 아니면 `@TransactionalEventListener`는 조용히 안 불린다(6-1절 (다)).

**느린 쓰기를 조사할 때**

- [ ] 서버가 센 커밋 수와 문장 수를 본다. 쿼리는 [runbook 0절](runbook.md#0-준비)에 있다(`SHOW GLOBAL STATUS`의 `Com_insert`, `performance_schema`의 binlog sync). 작업 전후 차이를 본다. 같은 일을 하는데 커밋 수가 행 수만큼이면 3절 ①(트랜잭션 없이)이다.
- [ ] 쓰기 응답 시간이 가끔 수백 ms로 튀면, 그 시각에 큰 트랜잭션(배치 · 대량 UPDATE · `DELETE … WHERE 날짜 <`)이 커밋하지 않았는지 본다(4절). 지금 도는 트랜잭션이 행을 얼마나 바꿨는지는 `SELECT trx_started, trx_rows_modified FROM information_schema.innodb_trx`로 보인다([MySQL 8.0 `INNODB_TRX`](https://dev.mysql.com/doc/refman/8.0/en/information-schema-innodb-trx-table.html)). 배치 시각과 응답 시간이 튄 시각을 나란히 놓아 보는 것부터 시작한다.
- [ ] 동시 요청이 늘면 커밋 한 번은 느려지는데 처리량은 늘어난다(5절). 한 요청의 응답 시간만 보고 "DB가 느려졌다"고 단정하지 않는다.

---

## 9. 핵심 정리 (복습용)

<details>
<summary>1절 답 맞춰 보기 — 질문마다 확인한 것</summary>

| 질문 (절)                                      | 확인한 것 (이 맥의 컨테이너 MySQL 8.0 기본 설정, 세 번)                                  |
| ---------------------------------------------- | ---------------------------------------------------------------------------------------- |
| 1,000행, 트랜잭션 없이 vs 한 트랜잭션? (3)     | 4.3 ~ 6.9초 vs 0.74 ~ 0.79초. 차이는 커밋 999번 × 약 4ms                                 |
| 100행마다 커밋(10번)은? (3)                    | 0.68 ~ 0.70초. 한 트랜잭션과 같다                                                        |
| 배치까지 쓰면? (3)                             | 46 ~ 51ms. 왕복 999번 × 약 0.7ms가 사라진다                                              |
| 100만 행을 한 번에 커밋하면? (4)               | `COMMIT` 한 번 0.3 ~ 1.8초(한 번은 6초)                                                  |
|                                                | 그동안 옆의 한 행 커밋(평소 약 4ms)이 **그 시간만큼** 기다렸다                           |
|                                                | binlog를 끄면 둘 다 몇 ms                                                                |
| 스레드 1 → 16개면? (5)                         | 초당 커밋 약 7배, 커밋 한 번은 약 2배 느려짐. binlog sync 한 번에 커밋 약 7개가 묻어갔다 |
| 메일 뒤에 롤백되면? (6)                        | 주문 0건, 메일 1통. 커밋 뒤에 보내면(AFTER_COMMIT) 0통                                   |
| AFTER_COMMIT 리스너에서 그냥 INSERT하면? (6-1) | 기본 설정에서는 남았지만, 커밋 전 상태였다가 우연히 커밋된 것                            |
|                                                | 풀 `auto-commit=false`면 오류 없이 0건                                                   |

</details>

```text
커밋 한 번 = 로그가 디스크에 닿을 때까지 기다리기 (기본 MySQL은 redo + binlog)

자주, 혼자    ■ ■ ■ ■ ■ …     행마다 기다린다 → 묶는다 (3절)
크게, 한 번   ■■■■■■■■■■      그동안 남이 선다 → 청크로 (4 · 7절)
동시에, 여럿  ■ (7개 함께)    한 번은 느려도 전체는 빠르다 (5절)
커밋 뒤의 일  메일은 커밋 끝난 뒤에 → 잃으면 안 되면 아웃박스 (6절)
```

| 무엇            | 한 줄                                                                                             |
| --------------- | ------------------------------------------------------------------------------------------------- |
| 커밋의 값       | `COMMIT`은 로그가 디스크에 닿을 때까지 기다린다(기본 MySQL은 두 종류). 이 맥에서 한 번 약 4ms     |
| 커밋 횟수       | 트랜잭션 없는 `for` 문은 행마다 커밋한다. 한 트랜잭션으로 묶으면 그 대기가 사라진다               |
| 커밋 크기       | 큰 트랜잭션의 `COMMIT`은 binlog를 한꺼번에 쓰느라 길고, 그동안 옆 커밋이 줄을 선다. 청크로 끊는다 |
| 동시 커밋       | 여럿이 동시에 커밋하면 fsync 한 번에 묻어간다(그룹 커밋). 한 번은 느려져도 전체는 빨라진다        |
| 커밋 뒤에 할 일 | 되돌릴 수 없는 일은 커밋이 끝난 뒤에. 잃으면 안 되면 아웃박스                                     |

## 지금은 건너뛰어도 되는 것

| 지금은 건너뛰어도 되는 것                              | 언제 볼까                                                                                                                                                                                                                                                                                     |
| ------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| fsync 자체 — 왜 그만큼 걸리나, 컨테이너 · 맥의 차이    | 커밋 1번의 절대값이 환경마다 다를 때 → [내구성 노트 5 · 9 · 11절](../durability/concept.md)                                                                                                                                                                                                   |
| 그룹 커밋 튜닝(`binlog_group_commit_sync_delay`)       | 동시 커밋이 많은데 fsync를 더 묶고 싶을 때 → [내구성 노트 9절](../durability/concept.md#9-db가-fsync를-쓰는-법---그룹-커밋), MySQL 문서 [`binlog_group_commit_sync_delay`](https://dev.mysql.com/doc/refman/8.0/en/replication-options-binary-log.html#sysvar_binlog_group_commit_sync_delay) |
| 반동기 복제 — 커밋이 레플리카의 응답까지 기다리는 설정 | 커밋 시간이 레플리카와의 거리만큼 늘 때 → [복제 지연 노트](../replication/concept.md), MySQL 문서 ["Semisynchronous Replication"](https://dev.mysql.com/doc/refman/8.0/en/replication-semisync.html)                                                                                          |
| PostgreSQL `synchronous_commit`                        | PostgreSQL에서 같은 질문을 할 때 → [내구성 노트 9-2 · 10절](../durability/concept.md)                                                                                                                                                                                                         |
| 아웃박스 · 멱등성                                      | 커밋 뒤에 할 일을 잃으면 안 되거나, 두 번 일어나면 안 될 때 → [두 번 쓰기 노트](../dual-write/concept.md)                                                                                                                                                                                     |
| Spring Batch 청크 · 재시작                             | 대량 처리를 청크로 끊고 실패한 곳부터 다시 하고 싶을 때 → Spring Batch 문서 ["Chunk-oriented Processing"](https://docs.spring.io/spring-batch/reference/5.2/step/chunk-oriented-processing.html)                                                                                              |

## 더 보기

- 같은 줄기(트랜잭션)의 심화: [내구성과 fsync](../durability/concept.md) — 이 노트의 "커밋 1번 약 4ms"가 디스크에서 무슨 일인지, 설정을 바꾸면 무엇을 잃는지.
- [JPA 성능 8-5절](../jpa/concept.md#8-5-mysql에서-sequence가-identity보다-느렸던-이유) — 시퀀스 테이블이 번호를 받을 때마다 커밋해서 느렸던 일. 3절 ① 트랜잭션 없이(행마다 커밋)와 같은 원인이다.
- [두 번 쓰기와 중복](../dual-write/concept.md) — 6절의 다음 이야기. 커밋과 메시지 사이의 틈에서 죽으면.
- [쓰기 경로](../write-path/concept.md) — INSERT 하나가 디스크에 닿기까지, PK 방식에 따라.
- 절차와 원본 출력: [runbook.md](runbook.md) · 그림: [visual.html](visual.html) · 검토 기록: [review.md](review.md)

**이전 / 다음** (줄기 순서)

- 이전: └ 실무 [실패 신호](../failure-signals/concept.md) — 같은 부모(트랜잭션) 아래 첫 실무 노트. 부모는 [트랜잭션 · 동시성](../transactions/concept.md)
- 다음: └ 심화 [내구성과 fsync](../durability/concept.md) — 커밋 1번이 디스크에서 무엇을 기다리나. 1년 차 범위 밖이니 궁금할 때만 연다. 줄기의 다음 기본 노트는 [JPA 성능](../jpa/concept.md)
- 추천 경로로 이어 가면: [JPA 성능](../jpa/concept.md) — 8-5절에 이 노트 3절 ① 트랜잭션 없이(행마다 커밋)와 같은 원인이 나온다

# 트랜잭션 · 동시성 — `@Transactional` 한 줄 아래에서 일어나는 일

`@Transactional`을 붙이면 "알아서 안전해진다"고 생각하기 쉽다. 정말 그럴까?
이 노트는 **재고 100개에 주문 100건이 동시에 들어오면** 어떤 일이 생기는지에 답하려고

- DB가 동시에 도는 트랜잭션을 어떻게 떼어 놓는지 (격리 수준, MVCC, 락),
- 같은 설정인데 MySQL과 PostgreSQL이 왜 다르게 동작하는지,
- Spring의 `@Transactional`이 실제로 무엇을 하고 어디서 에러 없이 실패하는지,
- 커넥션 풀이 트랜잭션 때문에 어떻게 바닥나는지,
- 서버가 여러 대일 때 Redis 락은 무엇을 조심해야 하는지

를 전부 **직접 돌려서** 확인한다. 절차는 [runbook.md](runbook.md), 그림은 [visual.html](visual.html).
예제는 둘이 중심이다. DB 실험(2 ~ 7절)은 계좌 잔액, Spring 실험(8 ~ 15절)은 재고이고, 재고 100개에 주문 100건은 13절에서 돌린다. 그 사이에 다른 테이블(주문 · 당직 · 좌석 · 회원 · 작업 큐)이 필요한 곳은 그 자리에서 모양을 밝힌다.

> **처음 공부한다면** 이 문서보다 [study.md](study.md)(1년 차 학습판, 연습 포함 약 3.5 ~ 4시간, 3 ~ 4일에 나눠서)부터. 맞혀 보고 → 돌려 보고 → 답을 펼치는 순서로 주요 여섯 장면만 다룬다.

> **먼저 읽으면 좋은 것** — 이 노트는 아래 기초를 안다고 치고 진행한다. 낯선 단어가 나오면 건너가 보자.
>
> - [06. 동시성](../basics/06-concurrency.md) — 경쟁 조건, 원자성, 락, 낙관 · 비관, 데드락 (**가장 중요**)
> - [05. 데이터베이스](../basics/05-database.md) — 커넥션, 인덱스, JPA 변경 감지, ACID 맛보기
> - [03. JVM 2절](../basics/03-jvm.md#2-바이트코드-직접-보기) — `count++`가 세 단계인 이유
> - 용어가 막히면 [용어집](../basics/glossary.md)

<!-- 인용 블록 구분 -->

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15 · Docker(OrbStack) · MySQL 8.0.46 · PostgreSQL 16.14 · Redis 7.4.9 · Spring Boot 3.5.15 (Hibernate 6.6, HikariCP 6.3) · H2 2.3.232 · JDK 21.

## 보는 순서 (추천)

| 순서 | 무엇을                                                             | 어디서                                              | 시간 |
| ---- | ------------------------------------------------------------------ | --------------------------------------------------- | ---- |
| 0    | 기초가 불안하면 06 동시성부터                                      | [basics/06](../basics/06-concurrency.md)            | 35분 |
| 1    | 2~4절: 트랜잭션, 이상 현상 다섯 가지, 격리 수준                    | 이 문서 + visual 「이상 현상」 탭                   | 30분 |
| 2    | runbook ① 갱신 분실 · ② 이상 현상: Docker로 DB 띄우고 두 세션 실험 | [runbook.md](runbook.md)                            | 30분 |
| 3    | 5~7절: MVCC, MySQL vs PostgreSQL, 락 · 갭 락 · 데드락              | 이 문서 + runbook ③ 락                              | 40분 |
| 4    | 8~12절: Spring `@Transactional` — 프록시, 롤백, 전파, 이벤트       | 이 문서 + runbook ④ Spring @Transactional           | 40분 |
| 5    | 13절: 재고 100개, 여섯 가지 전략                                   | 이 문서 + runbook ⑤ 재고 100개 + visual 「재고」 탭 | 25분 |
| 6    | 14~15절: 커넥션 풀 데드락, 긴 트랜잭션, Redis 락                   | 이 문서 + runbook ⑥ 커넥션 풀 · ⑦ Redis 분산 락     | 30분 |
| 7    | 16~17절: 할 수 있다 · 실무 체크리스트, 핵심 정리                   | 이 문서                                             | 10분 |
| 8    | 1절 한 장 요약으로 복습                                            | 이 문서                                             | 5분  |

시간이 없으면 **3절 이상 현상 → 13절 재고 전략 → 16절 체크리스트**만 보고 1절 한 장 요약으로 복습해도 뼈대는 잡힌다.

## 목차

1. [한 장 요약 — 복습용 질문과 답](#1-한-장-요약--복습용-질문과-답)
2. [트랜잭션이란 — 계좌 이체 하나로](#2-트랜잭션이란--계좌-이체-하나로)
3. [동시에 돌면 생기는 이상 현상 다섯 가지](#3-동시에-돌면-생기는-이상-현상-다섯-가지)
4. [격리 수준 — 얼마나 떼어 놓을 것인가](#4-격리-수준--얼마나-떼어-놓을-것인가)
5. [DB는 어떻게 떼어 놓나 — MVCC와 락](#5-db는-어떻게-떼어-놓나--mvcc와-락)
6. [MySQL과 PostgreSQL — 같은 이름, 다른 동작](#6-mysql과-postgresql--같은-이름-다른-동작)
7. [락 깊게 보기 — FOR UPDATE, 갭 락, 타임아웃, 데드락](#7-락-깊게-보기--for-update-갭-락-타임아웃-데드락)
8. [Spring `@Transactional`은 어떻게 동작하나 — 프록시](#8-spring-transactional은-어떻게-동작하나--프록시)
9. [롤백 규칙 — 체크 예외가 나도 롤백될까](#9-롤백-규칙--체크-예외가-나도-롤백될까)
10. [전파 — 트랜잭션 안에서 트랜잭션을 부르면](#10-전파--트랜잭션-안에서-트랜잭션을-부르면)
11. [readOnly — 무엇을 해 주고 무엇을 안 해 주나](#11-readonly--무엇을-해-주고-무엇을-안-해-주나)
12. [커밋된 다음에 할 일 — 트랜잭션 이벤트](#12-커밋된-다음에-할-일--트랜잭션-이벤트)
13. [재고 100개, 주문 100건 — 여섯 가지 전략](#13-재고-100개-주문-100건--여섯-가지-전략)
14. [커넥션 풀과 트랜잭션](#14-커넥션-풀과-트랜잭션)
15. [서버가 여러 대일 때 — Redis 분산 락](#15-서버가-여러-대일-때--redis-분산-락)
16. [실무 체크리스트](#16-실무-체크리스트)
17. [핵심 정리](#17-핵심-정리)

---

## 1. 한 장 요약 — 복습용 질문과 답

> 이 표는 2 ~ 15절의 **답**이다. 처음 읽는다면 이 절을 건너뛰고 [2절 트랜잭션이란](#2-트랜잭션이란--계좌-이체-하나로)으로 간다. 다 읽은 뒤 답 칸을 가리고 질문에 먼저 답해 본다.

**DB 실험** (두 세션을 시간표대로 동시에 돌림, runbook ① 갱신 분실 ~ ③ 락)

| 질문                                                         | MySQL 8 (InnoDB)                         | PostgreSQL 16                                   |
| ------------------------------------------------------------ | ---------------------------------------- | ----------------------------------------------- |
| RR에서 둘이 같은 잔액을 읽고 각자 빼서 쓰면? (갱신 분실)     | **최종 80 — A의 -10이 사라짐**           | B가 에러 `could not serialize` → 최종 90        |
| READ UNCOMMITTED에서 커밋 안 된 값이 보이나? (더티 리드)     | 커밋 안 된 0이 **보임**                  | 안 보임 (PG에는 READ UNCOMMITTED가 실은 없다)   |
| RC에서 두 번 읽는 사이 남이 커밋하면? (반복 불가능한 읽기)   | 100 → 50 (두 번 읽은 값이 다름)          | 100 → 50                                        |
| RR에서 SELECT로 2건을 센 뒤 남이 1건 넣으면 UPDATE는? (팬텀) | SELECT는 2건인데 **UPDATE는 3건**        | SELECT 2건, UPDATE 2건                          |
| RR에서 당직 2명이 동시에 빠지면? (쓰기 왜곡)                 | 당직 0명 (규칙 깨짐)                     | 당직 0명 (규칙 깨짐)                            |
| 같은 일을 SERIALIZABLE에서 하면?                             | B 데드락 1213 → 당직 1명                 | B 커밋 시 직렬화 실패 → 당직 1명                |
| 서로 상대가 잠근 행을 기다리면? (데드락)                     | **즉시** 감지, B 롤백                    | **1초 뒤** 감지, A 롤백                         |
| 10 ~ 20을 `FOR UPDATE`로 잠근 뒤 15 · 25 · 35를 넣으면?      | RR: 15 · 25 · 35 전부 막힘 / RC: 전부 됨 | —                                               |
| 인덱스 없는 열로 UPDATE하면 다른 행도 잠기나?                | 상관없는 행까지 잠겨 1205                | —                                               |
| 락 대기 타임아웃 1205 뒤 그냥 COMMIT하면?                    | **앞 문장은 커밋됨** (문장만 롤백)       | —                                               |

**Spring 실험** (H2, `./gradlew -q txLab`, runbook ④ Spring @Transactional ~ ⑥ 커넥션 풀. MySQL로 다시 돌린 결과는 runbook ⑧ 같은 Spring 실험을 MySQL로)

| 질문                                                 | 답                                                                                                      |
| ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| 같은 클래스 안에서 `this.inner()`로 부르면?          | `@Transactional` 무시 → 예외가 나도 저장한 행이 **남음**                                                |
| 체크 예외(`IOException`)가 나면?                     | **커밋됨**. `rollbackFor`를 줘야 롤백                                                                   |
| REQUIRED 안쪽 실패를 바깥이 catch하면?               | 바깥이 정상 종료해도 `UnexpectedRollbackException`, 전부 롤백                                           |
| REQUIRES_NEW는 무엇을 더 쓰나?                       | 커넥션 **2개** 사용. 바깥이 실패해도 안쪽 기록은 남음                                                   |
| 재고 100개에 주문 100건(스레드 32개)을 락 없이 팔면? | 출력의 "① 잠금 없음"(= 락 없음): **100건 팔고 87개 남음**. FOR UPDATE · @Version · 원자적 UPDATE는 정확 |
| `synchronized` + `@Transactional`이면?               | 재고 50개에 **98건 판매** (락이 커밋보다 먼저 풀림)                                                     |
| 풀 10개에 REQUIRES_NEW 동시 요청 10개면?             | **전원 3초 대기 후 실패** (9개면 0.3초에 전원 성공)                                                     |
| 0.5초 외부 호출을 트랜잭션 안에서 하면? (동시 60개)  | 3.0초, 최대 50명 대기. 밖으로 빼면 **0.5초**                                                            |
| (MySQL) 같은 풀 실험을 동시 요청 5개로 하면?         | **1건 실패**(실행 3번 모두) — ID 번호를 받는 데 커넥션을 하나 더 썼다 (14-2 커넥션 풀 데드락)           |

**Redis 실험** (runbook ⑦ Redis 분산 락): 락이 만료된 뒤 `DEL`하면? **남의 락을 지운다**. 토큰 비교 Lua 스크립트로 막는다.

---

## 2. 트랜잭션이란 — 계좌 이체 하나로

### 2-1. 왜 필요한가

A가 B에게 1만 원을 보낸다. DB에서는 두 문장이다.

```sql
-- 설명용 예시 (레포에 없음)
UPDATE account SET balance = balance - 10000 WHERE id = 'A';  -- 출금
UPDATE account SET balance = balance + 10000 WHERE id = 'B';  -- 입금
```

출금과 입금 사이에 서버가 죽으면? 1만 원이 **증발**한다.
출금과 입금 사이에 누가 A와 B의 잔액 합계를 조회하면? 1만 원이 **없는 것처럼** 보인다.

**트랜잭션**은 여러 문장을 묶어서 이런 일이 없게 하는 단위다.

```sql
-- 설명용 예시 (레포에 없음)
BEGIN;                 -- 여기서부터 한 묶음
UPDATE ... 출금;
UPDATE ... 입금;
COMMIT;                -- 묶음 전체를 확정 (문제가 있으면 ROLLBACK 으로 취소)
```

### 2-2. ACID — 트랜잭션이 약속하는 네 가지

| 글자 | 약속                                                       | 이체 예에서                                  | DB가 지키는 방법                                                                                                                                                                                                                                               |
| ---- | ---------------------------------------------------------- | -------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| A    | **원자성** — 전부 되거나 전부 안 되거나                    | 출금만 되고 입금이 안 되는 일은 없다         | 바꾸기 전 값을 **undo 로그**에 적어 두고, 롤백하면 되돌린다([MySQL 8.0 InnoDB Multi-Versioning](https://dev.mysql.com/doc/refman/8.0/en/innodb-multi-versioning.html))                                                                                         |
| C    | **일관성** — 규칙을 깨는 상태로 끝나지 않는다              | 잔액이 음수가 되면 안 된다는 규칙(제약 조건) | 제약 조건(`CHECK`, `FOREIGN KEY`, `UNIQUE`) + 나머지 셋                                                                                                                                                                                                        |
| I    | **격리성** — 동시에 도는 트랜잭션끼리 간섭 안 함           | 이체 도중의 "A만 줄어든" 상태를 남이 못 본다 | **MVCC**와 **락** (5절)                                                                                                                                                                                                                                        |
| D    | **지속성**(내구성, durability) — 커밋한 건 사라지지 않는다 | 커밋 직후 정전이 나도 이체는 남는다          | **redo 로그**를 먼저 디스크에 `fsync` ([`innodb_flush_log_at_trx_commit`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_flush_log_at_trx_commit) · [basics/02 7절](../basics/02-os.md#7-페이지-캐시--두-번째-실행이-빠른-이유)) |

A · C · D는 DB가 거의 알아서 해 준다. **개발자가 신경 써야 하는 건 대부분 I(격리성)** 다. 완벽하게 떼어 놓으면 느려지고, 덜 떼어 놓으면 커밋 안 된 값을 보거나 남의 쓰기를 덮어쓰는 이상한 일들이 생긴다([3절 이상 현상 다섯 가지](#3-동시에-돌면-생기는-이상-현상-다섯-가지)).

> D가 실제로 어디까지 지켜지는지(커밋의 `OK`가 디스크 어디에 닿은 뒤 오는지)는 심화 노트 [내구성 · fsync](../durability/concept.md)에서 판다. 커밋이 이유 없이 느리거나 "정전 때 무엇을 잃나"가 궁금해지면 펼친다.

### 2-3. autocommit — `BEGIN`이 없으면

MySQL · PostgreSQL의 기본은 **autocommit**이다([MySQL 8.0 autocommit, Commit, and Rollback](https://dev.mysql.com/doc/refman/8.0/en/innodb-autocommit-commit-rollback.html) · [PostgreSQL 16 3.4절](https://www.postgresql.org/docs/16/tutorial-transactions.html)). `BEGIN` 없이 보낸 문장은 **한 문장이 곧 하나의 트랜잭션**이라 바로 커밋된다.
Spring의 `@Transactional`이 하는 일은 결국 이것이다.

```text
메서드 시작 → connection.setAutoCommit(false)   (= BEGIN)
메서드 본문 → SQL 들
정상 종료   → connection.commit()               (= COMMIT)
예외        → connection.rollback()             (= ROLLBACK)
```

---

## 3. 동시에 돌면 생기는 이상 현상 다섯 가지

트랜잭션 하나만 돌 때는 문제가 없다. 문제는 **여러 트랜잭션이 동시에** 같은 데이터를 만질 때다.
아래 다섯 가지를 **이상 현상(anomaly)** 이라고 부른다. 그림의 시간은 위에서 아래로 흐른다.

### 3-1. 더티 리드 (dirty read) — 커밋 안 된 값을 본다

```text
트랜잭션 B (환불 처리)               트랜잭션 A (잔액 조회)
BEGIN
UPDATE 잔액 = 0
                                     SELECT 잔액  → 0  ← 아직 확정 안 된 값!
ROLLBACK (환불 취소)
                                     A는 "잔액 0" 을 근거로 결제를 거절했다
```

B가 결국 취소했으니 잔액 0은 **한 번도 존재한 적 없는 값**이다. 그걸 보고 판단하면 틀린다.

### 3-2. 반복 불가능한 읽기 (non-repeatable read) — 같은 걸 두 번 읽었는데 다르다

```text
트랜잭션 A (정산)                    트랜잭션 B
BEGIN
SELECT 잔액 → 100
                                     UPDATE 잔액 = 50; COMMIT
SELECT 잔액 → 50   ← 같은 트랜잭션 안에서 값이 바뀌었다
```

B는 정상적으로 커밋했으니 더티 리드는 아니다. 하지만 A 입장에서는 한 트랜잭션 안에서 세상이 바뀌었다. 첫 번째 값으로 계산하고 두 번째 값으로 검증하면 안 맞는다.

### 3-3. 팬텀 (phantom) — 없던 행이 나타난다

여기서는 행 하나의 값이 아니라 **조건에 맞는 행이 몇 개인지**를 봐야 해서, 잔액 대신 주문 목록을 예로 든다. 주문마다 상태(`status`)가 있고, 지금 `'NEW'`인 주문이 2건 있다.

```text
트랜잭션 A                            트랜잭션 B
SELECT count(*) WHERE status='NEW' → 2
                                      INSERT (3, 'NEW'); COMMIT
SELECT count(*) WHERE status='NEW' → 3  ← 유령처럼 한 건이 생겼다
```

반복 불가능한 읽기(3-2)가 "있던 행의 값이 바뀜"이라면 팬텀은 "조건에 맞는 **행의 집합**이 바뀜"이다.

### 3-4. 갱신 분실 (lost update) — 내가 쓴 게 덮어써진다

```text
트랜잭션 A (10원 출금)               트랜잭션 B (20원 출금)
SELECT 잔액 → 100
                                     SELECT 잔액 → 100
UPDATE 잔액 = 90   (100-10)
                                     UPDATE 잔액 = 80   (100-20)
COMMIT
                                     COMMIT
최종 잔액 80  ← 30원 나갔는데 20원만 빠졌다. A의 출금이 사라졌다
```

[basics/06의 `count++`](../basics/06-concurrency.md#2-경쟁-조건--400만-번-더하면-몇이-나올까)와 똑같은 구조다: **읽고 → 애플리케이션에서 계산하고 → 쓴다.**
JPA의 변경 감지(`stock.decrease()` 후 커밋. `stock`은 13절 재고 실험의 재고 엔티티, `decrease()`는 자바 객체의 수량을 1 줄이는 메서드다)가 이 모양이라, **실무에서 가장 흔한 동시성 버그**다.

### 3-5. 쓰기 왜곡 (write skew) — 각자는 맞는데 합치면 틀린다

이 현상은 한 행이 아니라 여러 행을 합친 규칙에서 생겨서, 잔액 대신 당직표를 예로 든다. 의사마다 당직인지 아닌지가 적혀 있다.
규칙: "당직 의사는 최소 1명 있어야 한다." 지금 alice · bob 2명이 당직이다.

```text
트랜잭션 A (alice)                트랜잭션 B (bob)
SELECT count(당직) → 2
"나 빠져도 1명 남네"
                                  SELECT count(당직) → 2
                                  "나 빠져도 1명 남네"
UPDATE alice 당직 해제
                                  UPDATE bob 당직 해제
COMMIT                            COMMIT
당직 0명  ← 규칙 위반
```

갱신 분실과 다른 점: 둘은 **서로 다른 행**을 고쳤다. 같은 행을 다투지 않으니 행 락으로는 안 걸린다. 규칙은 "여러 행을 합친 결과"에 걸려 있다.
좌석 중복 예약, 한도 초과 발급, 회의실 이중 예약이 다 이 모양이다.

### 3-6. 정리

| 이상 현상          | 한 줄                                          | 실무에서                                     |
| ------------------ | ---------------------------------------------- | -------------------------------------------- |
| 더티 리드          | 커밋 안 된(취소될 수도 있는) 값을 본다         | READ UNCOMMITTED만 아니면 안 생긴다          |
| 반복 불가능한 읽기 | 같은 행을 두 번 읽으면 값이 다르다             | 보고서 · 정산처럼 여러 번 읽는 트랜잭션      |
| 팬텀               | 같은 조건으로 두 번 읽으면 행 수가 다르다      | 범위 조회 후 그 결과로 무언가 할 때          |
| 갱신 분실          | 읽고-계산하고-쓰기 사이에 남의 쓰기가 덮어써짐 | **재고 · 포인트 · 잔액 · 조회수. 가장 흔함** |
| 쓰기 왜곡          | 서로 다른 행을 고쳤는데 합친 규칙이 깨짐       | 예약 · 한도 · "최소 N명" 규칙                |

---

## 4. 격리 수준 — 얼마나 떼어 놓을 것인가

### 4-1. 표준 네 단계

SQL 표준은 "어떤 이상 현상을 막느냐"로 네 단계를 정했다([PostgreSQL 16 13.2절](https://www.postgresql.org/docs/16/transaction-iso.html)에 표준의 정의와 표가 있다). 아래로 갈수록 엄격하고, 대개 느려진다.

| 격리 수준            | 더티 리드 | 반복 불가능한 읽기 | 팬텀         | 기본값인 DB                                                                                                                                                                                                                                                                                                                           |
| -------------------- | --------- | ------------------ | ------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| READ UNCOMMITTED     | 생김      | 생김               | 생김         | (거의 안 씀)                                                                                                                                                                                                                                                                                                                          |
| READ COMMITTED (RC)  | 막음      | 생김               | 생김         | **[PostgreSQL](https://www.postgresql.org/docs/16/transaction-iso.html#XACT-READ-COMMITTED), [Oracle](https://docs.oracle.com/en/database/oracle/oracle-database/23/cncpt/data-concurrency-and-consistency.html), [SQL Server](https://learn.microsoft.com/en-us/sql/t-sql/statements/set-transaction-isolation-level-transact-sql)** |
| REPEATABLE READ (RR) | 막음      | 막음               | 생김(표준상) | **[MySQL InnoDB](https://dev.mysql.com/doc/refman/8.0/en/innodb-transaction-isolation-levels.html)**                                                                                                                                                                                                                                  |
| SERIALIZABLE         | 막음      | 막음               | 막음         | —                                                                                                                                                                                                                                                                                                                                     |

**SERIALIZABLE**의 뜻: "동시에 돌렸지만, 결과는 **어떤 순서로 하나씩 차례로** 돌린 것과 같다." 이상 현상이 하나도 없다.

### 4-2. 이 표만 믿으면 안 되는 이유

1. **갱신 분실과 쓰기 왜곡이 표에 없다.** 표준이 만들어질 때 고려하지 못한 현상들이다([Berenson 외, "A Critique of ANSI SQL Isolation Levels"(1995)](https://arxiv.org/abs/cs/0701157)). "REPEATABLE READ면 안전하겠지"는 틀린다. MySQL은 REPEATABLE READ에서도 갱신 분실이 생긴다([6-1 갱신 분실 실험](#6-1-갱신-분실--repeatable-read인데-사라진다-mysql)).
2. **같은 이름이어도 DB마다 동작이 다르다.** MySQL의 RR과 PostgreSQL의 RR은 다르게 구현돼 있다. 같은 갱신 분실 상황에서 MySQL은 덮어쓰고 PostgreSQL은 에러를 낸다([6절 MySQL과 PostgreSQL](#6-mysql과-postgresql--같은-이름-다른-동작)에서 실측).
3. 그래서 **"격리 수준을 올려서 해결"보다 "필요한 곳에 명시적으로 잠그거나, 한 문장으로 끝내는" 쪽**이 실무에서 더 흔하고 예측 가능하다([13절 재고 전략](#13-재고-100개-주문-100건--여섯-가지-전략): 락 없이 팔면 틀리고, FOR UPDATE · 원자적 UPDATE는 정확했다).

### 4-3. 격리 수준 바꾸는 법

```sql
-- 설명용 예시 (레포에 없음) — 실제 코드는 transactions/lab.sh · begin()
-- MySQL: 다음 트랜잭션 하나에만
SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
BEGIN; ... COMMIT;

-- PostgreSQL: BEGIN 에 바로
BEGIN ISOLATION LEVEL REPEATABLE READ; ... COMMIT;
```

```java
// 설명용 예시 (레포에 없음)
@Transactional(isolation = Isolation.READ_COMMITTED)   // Spring
```

---

## 5. DB는 어떻게 떼어 놓나 — MVCC와 락

### 5-1. 가장 단순한 방법: 전부 잠그기

모든 읽기 · 쓰기에 락을 걸면 완벽하게 격리된다. 하지만 누가 한 행을 고치는 동안 그 행을 **읽기만 하려는** 사람도 기다려야 한다. 조회가 대부분인 웹 서비스에서는 너무 느리다.

### 5-2. MVCC — 행의 옛 버전을 남겨 둔다

**MVCC(Multi-Version Concurrency Control, 다중 버전 동시성 제어)**: 행을 고칠 때 옛 값을 지우지 않고 **버전을 남겨 둔다.** 읽는 쪽은 자기에게 맞는 버전을 본다([MySQL 8.0 InnoDB Multi-Versioning](https://dev.mysql.com/doc/refman/8.0/en/innodb-multi-versioning.html) · [PostgreSQL 16 25.1.2절](https://www.postgresql.org/docs/16/routine-vacuuming.html#VACUUM-FOR-SPACE-RECOVERY)).

```text
account id=1 의 버전들
+---------------------------------------------+
| v1: balance=100  (트랜잭션 #10 이 커밋)      | ◀── A 의 스냅숏
| v2: balance=50   (트랜잭션 #12 가 커밋)      | ◀── 지금 시작하면 여기
+---------------------------------------------+
 MySQL: 최신 값은 테이블에, 옛 버전은 undo 로그에 (거꾸로 따라감)
 PostgreSQL: 옛 버전도 테이블 안에 그대로 (나중에 VACUUM 이 청소)
```

- **스냅숏(snapshot)**: "이 시점까지 커밋된 것만 보인다"는 기준점.
  - **RC**: 문장(SELECT)마다 새 스냅숏 → 남이 커밋한 게 다음 문장부터 보인다 → 반복 불가능한 읽기가 생긴다.
  - **RR**: 트랜잭션의 첫 읽기 때 스냅숏 하나를 만들어 끝까지 쓴다 → 같은 값을 계속 본다([MySQL 8.0 격리 수준](https://dev.mysql.com/doc/refman/8.0/en/innodb-transaction-isolation-levels.html) · [PostgreSQL 16 13.2.2절](https://www.postgresql.org/docs/16/transaction-iso.html#XACT-REPEATABLE-READ)).
- **읽기는 쓰기를 기다리지 않고, 쓰기는 읽기를 기다리지 않는다.** 이게 MVCC의 가장 큰 장점이다([PostgreSQL 16 13.1절](https://www.postgresql.org/docs/16/mvcc-intro.html)).

### 5-3. 그래도 쓰기끼리는 락이 필요하다

두 트랜잭션이 **같은 행을 동시에 고치는** 건 버전으로 해결이 안 된다. 그래서 `UPDATE` · `DELETE` · `SELECT ... FOR UPDATE`는 그 행에 **배타 락(X 락)** 을 걸고, 커밋 · 롤백할 때까지 쥔다([MySQL 8.0 Locks Set by Different SQL Statements](https://dev.mysql.com/doc/refman/8.0/en/innodb-locks-set.html)). 같은 행을 고치려는 다른 트랜잭션은 기다린다.

```text
일반 SELECT          → 스냅숏을 읽는다. 락 없음. 아무도 안 기다림
UPDATE / DELETE      → 최신 행에 X 락. 다른 쓰기는 기다림
SELECT ... FOR UPDATE → 읽으면서 X 락 (나중에 고칠 테니 미리 잠근다)
SELECT ... FOR SHARE  → 읽으면서 S 락 (남이 못 고치게, 읽기끼리는 함께)
```

### 5-4. 스냅숏 읽기 vs 현재 읽기 — MySQL을 이해하는 열쇠

MySQL InnoDB에는 읽기가 두 종류 있다.

- **일관된 읽기(consistent read, 스냅숏 읽기)**: 일반 `SELECT`. 스냅숏의 버전을 본다([MySQL 8.0 Consistent Nonlocking Reads](https://dev.mysql.com/doc/refman/8.0/en/innodb-consistent-read.html)).
- **현재 읽기(current read)**: `UPDATE`, `DELETE`, `SELECT ... FOR UPDATE/SHARE`. 스냅숏과 상관없이 **지금 커밋된 최신 행**을 읽고 잠근다([MySQL 8.0 Locking Reads](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking-reads.html)).

RR에서 `SELECT`는 옛 스냅숏을 보는데 `UPDATE`는 최신 행을 본다. **한 트랜잭션 안에서 두 개의 세상을 보는 셈이다.** MySQL RR에서 SELECT는 2건을 세는데 UPDATE는 3건을 바꾸는 팬텀([6-4](#6-4-팬텀--select는-2건인데-update는-3건-mysql))과, 옛 값으로 계산한 결과를 덮어쓰는 갱신 분실([6-1](#6-1-갱신-분실--repeatable-read인데-사라진다-mysql))이 둘 다 여기서 나온다.

PostgreSQL은 다르게 한다. RR에서 `UPDATE`하려는 행을 내 스냅숏 이후에 **남이 고쳐서 커밋했으면, 덮어쓰지 않고 에러를 낸다**(먼저 고친 쪽이 이김, first-updater-wins). 이 방식을 **스냅숏 격리(Snapshot Isolation)** 라고 한다([PostgreSQL 16 13.2.2절](https://www.postgresql.org/docs/16/transaction-iso.html#XACT-REPEATABLE-READ)).

---

## 6. MySQL과 PostgreSQL — 같은 이름, 다른 동작

`docs/notes/transactions/lab.sh`는 두 세션 A · B를 시간표대로 동시에 돌리고 출력을 시간순으로 합쳐 보여 준다. 각 줄 앞의 숫자는 시작부터 지난 초다. (자세한 사용법과 전체 출력은 [runbook ① 갱신 분실 · ② 이상 현상](runbook.md))

### 6-1. 갱신 분실 — REPEATABLE READ인데 사라진다 (MySQL)

A · B 모두 RR에서 잔액 100을 읽고, A는 90(=100-10)을, B는 80(=100-20)을 쓴다.

**실험 준비** (runbook을 열지 않아도 된다)

- 테이블: `account(id, balance)`에 `(1, 100)` 한 행. 3-4의 갱신 분실(읽고 → 계산하고 → 쓰는 사이에 남의 쓰기가 덮어써짐)을 그대로 재현한다.
- 시간표(시나리오 `sql/x01_lost_update.sh`, 숫자는 시작부터 지난 초):

```text
시각  세션 A                           세션 B
시작  BEGIN (RR), SELECT balance
0.5                                    BEGIN (RR), SELECT balance
1     UPDATE balance = 90  (100-10)
1.5                                    UPDATE balance = 80  (100-20)
2     COMMIT                           (UPDATE가 끝나면 바로) COMMIT
3.5   SELECT 최종 잔액
```

- 맞는 결과: 출금 두 번이 다 반영되면 100 − 10 − 20 = **70**.
- 출력 읽는 법: `lab.sh`는 두 세션의 출력을 시간순으로 합친다. 한 줄은 `시작부터 지난 초  세션 │ 내용`이고, 세션 B는 들여 써서 구분한다.
  - **MySQL 클라이언트는 문장이 끝난 뒤에** 문장과 결과를 함께 찍는다. 줄 앞의 시각은 끝난 시각, `(0.51 sec)`는 걸린 시간이다. 그래서 `2.01s B │ … (0.51 sec)`는 "1.5초에 보낸 문장이 0.51초 기다렸다가 2.01초에 끝났다"는 뜻이다.
  - **psql은 문장을 보낼 때** 찍고, 결과는 끝난 뒤에 찍는다. 문장 줄과 결과 줄 사이의 시간 차이가 기다린 시간이다.
  - 80칸이 넘는 줄은 접어서 다음 줄의 `│` 뒤에 이어 쓴다. 표 테두리 같은 잡음 줄은 뺐다.
- 재현 명령과 전체 출력은 [runbook ① 갱신 분실](runbook.md).

```text
== 갱신 손실 — 둘 다 100을 읽고 각자 -10, -20  [mysql]
 0.22s  A │ SELECT balance FROM account WHERE id = 1
 0.22s  A │ |     100 |
 0.51s      B │ SELECT balance FROM account WHERE id = 1
 0.51s      B │ |     100 |
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1
 1.01s  A │ Query OK, 1 row affected (0.00 sec)
 2.01s      B │ UPDATE account SET balance = 80 WHERE id = 1
 2.01s      B │ Query OK, 1 row affected (0.51 sec)
 2.02s  A │ COMMIT
 2.02s      B │ COMMIT
 3.51s  A │ | final |
 3.51s  A │ |    80 |
```

(일부 줄은 줄였다.) 둘 다 100을 읽었다. B의 UPDATE는 1.5초에 보냈는데 **0.51초 기다렸다**가 2.01초에 끝났다. A가 쥔 X 락이 A의 커밋(2.0초)에 풀리자 B가 진행했다. 그리고 **B는 100을 근거로 계산한 80을 그대로 덮어썼다.** 최종 80, A의 -10은 사라졌다.
MySQL의 RR은 갱신 분실을 **막지 않는다.** 락은 "동시에 쓰기"만 막을 뿐, "옛 값을 보고 계산한 걸 쓰는 것"은 막지 않는다.

PostgreSQL에서 같은 시나리오:

```text
== 갱신 손실 — 둘 다 100을 읽고 각자 -10, -20  [pg]
 1.51s      B │ UPDATE account SET balance = 80 WHERE id = 1;
 2.01s  A │ COMMIT
 2.01s      B │ ERROR:  could not serialize access due to concurrent update
 2.01s      B │ ROLLBACK
 3.51s  A │     90
```

psql은 문장을 보낼 때 찍으니, B의 UPDATE 줄(1.51초)과 ERROR 줄(2.01초) 사이 0.5초가 기다린 시간이다.
B는 기다리다가 A가 커밋하자 "내 스냅숏 이후에 남이 고쳤다"며 **에러**를 냈다. 최종 90. 데이터는 지켜졌고, 대신 **B를 재시도하는 건 애플리케이션 몫**이다.

### 6-2. 더티 리드 — PostgreSQL에는 READ UNCOMMITTED가 없다

A를 READ UNCOMMITTED로 두고, B가 커밋 안 한 채 잔액을 0으로 바꾼 사이에 읽는다.

**실험 준비** (`sql/x02_dirty_read.sh`)

- 테이블: 6-1과 같은 `account(id, balance)` = `(1, 100)`.
- 시간표: B는 0.5초에 `BEGIN` → 잔액을 0으로 `UPDATE`(커밋 안 함) → 1.5초에 `ROLLBACK`. A는 1초(B 롤백 전)와 2초(롤백 뒤)에 읽는다.
- 더티 리드가 없다면: 두 번 다 100.

| 엔진       | B 커밋 전 A가 본 값 | 롤백 후 |
| ---------- | ------------------- | ------- |
| MySQL      | **0** (더티 리드)   | 100     |
| PostgreSQL | 100                 | 100     |

PostgreSQL은 READ UNCOMMITTED를 받아 주긴 하지만 내부적으로 READ COMMITTED로 동작한다([PostgreSQL 16 표 13.1](https://www.postgresql.org/docs/16/transaction-iso.html#MVCC-ISOLEVEL-TABLE). MVCC라 굳이 커밋 안 된 버전을 보여 줄 이유가 없다).

### 6-3. 반복 불가능한 읽기 — RC와 RR의 차이

A가 잔액을 두 번 읽는 사이에 B가 50으로 바꾸고 커밋한다(MySQL).

**실험 준비** (`sql/x03_non_repeatable.sh`, 격리 수준은 `LEVEL`로 바꾼다)

- 테이블: 6-1과 같은 `account(id, balance)` = `(1, 100)`.
- 시간표: A는 시작하자마자 첫 번째, 1.5초에 두 번째로 읽는다. B는 0.5초에 `UPDATE ... balance = 50`(autocommit이라 바로 커밋).
- 반복 불가능한 읽기가 없다면: 두 번 다 100.

| A의 격리 수준   | 첫 번째 읽기 | 두 번째 읽기 |
| --------------- | ------------ | ------------ |
| READ COMMITTED  | 100          | **50**       |
| REPEATABLE READ | 100          | 100          |

[5-2 MVCC](#5-2-mvcc--행의-옛-버전을-남겨-둔다)에서 본 스냅숏 규칙 그대로다. RC는 문장마다 새 스냅숏, RR은 트랜잭션 내내 같은 스냅숏.

### 6-4. 팬텀 — SELECT는 2건인데 UPDATE는 3건 (MySQL)

RR에서 A가 `status='NEW'` 주문을 센다(2건). B가 NEW 주문을 하나 넣고 커밋한다. A가 다시 센 뒤 NEW를 전부 SENT로 바꾼다.

**실험 준비** (`sql/x04_phantom_update.sh`) — 예제가 계좌에서 주문으로 바뀐다. 팬텀은 "조건에 맞는 행의 개수"가 바뀌는 현상이라 행 하나짜리 계좌로는 보이지 않아서, 3-3의 주문 목록을 테이블로 만들었다.

- 테이블: `orders(id, status)` = `(1, 'NEW')`, `(2, 'NEW')`.
- 시간표: A(RR)는 시작하자마자 NEW를 센다. B는 0.5초에 `(3, 'NEW')`를 넣는다(autocommit). A는 1.5초에 다시 세고, 이어서 NEW를 전부 SENT로 바꾸고 전체를 조회한다.
- 팬텀이 없다면: 다시 센 값도, UPDATE한 행도 2건.

```text
== 팬텀 — 스냅숏에 없는 행을 UPDATE 가 건드리나 (REPEATABLE READ)  [mysql]
 1.52s  A │ | new_orders_again |
 1.52s  A │ |                2 |
 1.52s  A │ UPDATE orders SET status = 'SENT' WHERE status = 'NEW'
 1.52s  A │ Query OK, 3 rows affected (0.00 sec)
 1.52s  A │ | id | status |
 1.52s  A │ |  1 | SENT   |
 1.52s  A │ |  2 | SENT   |
 1.52s  A │ |  3 | SENT   |
```

A의 `SELECT`(스냅숏 읽기)는 끝까지 2건을 보지만, `UPDATE`(현재 읽기)는 B가 넣은 3번까지 **3건을 바꿨다.** 그리고 자기가 바꾼 행은 자기 눈에 보이니 마지막 `SELECT`에 3번이 **나타났다.**
"2건 확인했으니 2건 처리하겠지"라는 가정이 깨진다.

PostgreSQL은 `UPDATE 2`, 마지막 SELECT도 1 · 2번만 나온다. 스냅숏에 없는 행은 UPDATE도 건드리지 않는다.

### 6-5. 쓰기 왜곡 — RR로는 둘 다 못 막는다

3-5 쓰기 왜곡에서 본, 당직 2명이 동시에 빠지는 시나리오다.

**실험 준비** (`sql/x05_write_skew.sh`, 격리 수준은 `LEVEL`로 바꾼다) — 예제가 주문에서 당직표로 바뀐다. 규칙이 여러 행을 합친 결과("당직 최소 1명")에 걸려 있어야 쓰기 왜곡이 보인다.

- 테이블: `doctors(name, on_call boolean)` = `('alice', true)`, `('bob', true)`.
- 시간표: A(alice)는 시작하자마자 `BEGIN` 후 당직 수를 센다 → 1초에 자기 행 `on_call = false` → 2초에 `COMMIT`. B(bob)는 0.5초에 `BEGIN` 후 당직 수를 센다 → 1.5초에 자기 행 `on_call = false` → 2.5초에 `COMMIT`. 3.5초에 A가 전체를 조회한다.
- 규칙이 지켜진다면: 한 명은 당직(`true`)으로 남는다.

| 격리 수준       | MySQL                                             | PostgreSQL                                                        |
| --------------- | ------------------------------------------------- | ----------------------------------------------------------------- |
| REPEATABLE READ | alice 0, bob 0 — **규칙 깨짐**                    | alice f, bob f — **규칙 깨짐**                                    |
| SERIALIZABLE    | B의 UPDATE가 `1213 Deadlock` → alice 0, bob **1** | B의 COMMIT이 `could not serialize ... pivot` → alice f, bob **t** |

같은 "당직 아님"이 MySQL에서는 `0`, PostgreSQL에서는 `f`로 찍힌다. MySQL은 `boolean`을 `TINYINT(1)`로 만들어 0 · 1로 저장하고([MySQL 8.0 Numeric Data Type Syntax](https://dev.mysql.com/doc/refman/8.0/en/numeric-type-syntax.html)), PostgreSQL은 `boolean`을 `t` · `f`로 출력하기 때문이다([PostgreSQL 16 8.6절](https://www.postgresql.org/docs/16/datatype-boolean.html)).

두 엔진 모두 SERIALIZABLE에서야 막았는데, **막는 방법이 완전히 다르다.**

- **MySQL SERIALIZABLE**: autocommit이 꺼져 있으면 모든 일반 `SELECT`를 `SELECT ... FOR SHARE`로 바꿔 S 락을 건다([MySQL 8.0 격리 수준](https://dev.mysql.com/doc/refman/8.0/en/innodb-transaction-isolation-levels.html)). A · B 둘 다 두 행에 S 락을 쥔 상태에서 서로 X 락을 원하니 **데드락**이 되고, MySQL이 B를 죽였다. 비관적인 방법(락)이다.
- **PostgreSQL SERIALIZABLE (SSI, Serializable Snapshot Isolation)**: 락을 늘리지 않는다([PostgreSQL 16 13.2.3절](https://www.postgresql.org/docs/16/transaction-iso.html#XACT-SERIALIZABLE)). 대신 "누가 무엇을 읽고 무엇을 썼나"를 추적하다가, 순서대로 돌렸다면 나올 수 없는 결과가 될 것 같으면 한쪽을 실패시킨다(이 실험에서는 **커밋할 때**, 경우에 따라 읽기 · 쓰기 도중에도). 낙관적인 방법이다. 에러 메시지의 `pivot`은 이 의존 관계의 고리 가운데 있던 트랜잭션이라는 뜻이고([PostgreSQL 16.14 `predicate.c`](https://github.com/postgres/postgres/blob/REL_16_14/src/backend/storage/lmgr/predicate.c#L4457-L4466)), `HINT: The transaction might succeed if retried`가 붙는다.

### 6-6. 정리 — 왜 이렇게 다른가

| 상황                    | MySQL InnoDB                                 | PostgreSQL                               |
| ----------------------- | -------------------------------------------- | ---------------------------------------- |
| 기본 격리 수준          | REPEATABLE READ                              | READ COMMITTED                           |
| RR의 `UPDATE`가 읽는 것 | **최신 커밋 값** (현재 읽기)                 | 내 스냅숏. 그새 바뀌었으면 **에러**      |
| RR에서 갱신 분실        | **생김**                                     | 막음 (에러 → 재시도 필요)                |
| RR에서 팬텀             | 일반 SELECT는 막음, UPDATE · FOR UPDATE는 봄 | 막음                                     |
| SERIALIZABLE 구현       | SELECT에 S 락 (비관적)                       | SSI (낙관적, 읽기 · 쓰기 · 커밋 때 검사) |
| 데드락 감지             | 즉시                                         | `deadlock_timeout`(1초) 뒤               |

**결론**: 격리 수준 이름만 보고 동작을 짐작하지 말 것. 그리고 어느 DB든 **갱신 분실과 쓰기 왜곡은 기본 설정으로는 안 막힌다**고 생각하고, 명시적인 방법(7절의 `FOR UPDATE` 같은 락, 13절의 원자적 UPDATE · `@Version`)을 쓴다.

---

## 7. 락 깊게 보기 — FOR UPDATE, 갭 락, 타임아웃, 데드락

### 7-1. SELECT ... FOR UPDATE — 읽을 때부터 잠그기

갱신 분실의 원인은 "읽을 때는 안 잠그고, 쓸 때서야 잠근다"는 것이다. 그럼 **읽을 때부터** 잠그면 된다.

**실험 준비** (`sql/x06_for_update.sh`)

- 테이블: 6-1과 같은 `account(id, balance)` = `(1, 100)`.
- 시간표: A는 시작하자마자 `BEGIN` 후 `FOR UPDATE`로 읽는다 → 1초에 90으로 `UPDATE` → 2초에 `COMMIT` → 3초에 최종 잔액 조회. B는 0.5초에 `BEGIN` 후 `FOR UPDATE`로 읽고, 이어서 `balance = balance - 20` → `COMMIT`.
- 맞는 결과: 70. 출력 읽기는 6-1과 같다(MySQL 줄의 시각은 문장이 끝난 시각, `(1.49 sec)`는 걸린 시간).

```text
== SELECT FOR UPDATE — 읽는 순간 잠가서 갱신 손실 막기  [mysql]
 0.22s  A │ SELECT balance FROM account WHERE id = 1 FOR UPDATE
 0.22s  A │ |     100 |
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1
 2.01s      B │ SELECT balance FROM account WHERE id = 1 FOR UPDATE
 2.01s      B │ |      90 |
 2.01s      B │ 1 row in set (1.49 sec)
 2.01s      B │ UPDATE account SET balance = balance - 20 WHERE id = 1
 3.01s  A │ |    70 |
```

B의 `FOR UPDATE`는 0.5초에 보냈지만 A가 커밋할 때까지 **1.49초 기다렸고**, 기다린 끝에 **최신 값 90**을 읽었다. 최종 70 — 정확하다. PostgreSQL도 같다(최종 70).
이게 **비관적 락**이다. JPA에서는 `@Lock(LockModeType.PESSIMISTIC_WRITE)`가 이 SQL을 만든다([13절 재고 전략](#13-재고-100개-주문-100건--여섯-가지-전략)의 ④ 비관적 락).

### 7-2. 락 대기 타임아웃 — 1205는 문장만 롤백한다 (주의할 점)

락을 무한정 기다리지는 않는다. MySQL은 [`innodb_lock_wait_timeout`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_lock_wait_timeout)(기본 50초. 이 실습의 `my.cnf`는 10초, 두 세션 실험은 세션마다 1~2초로 더 줄였다)이 지나면 `ERROR 1205`를 낸다.
여기에 주의할 점이 하나 있다. B가 1단계로 id=2에 +10, 2단계로 id=1에 -10(A가 잠가 둠 → 1205)을 하고 **그냥 COMMIT**하면 어떻게 될까.

**실험 준비** (`sql/m03_lock_timeout.sh`)

- 테이블: `account(id, balance)` = `(1, 100)`, `(2, 100)`. 이체라 계좌가 두 개다.
- 시간표: A는 시작하자마자 `BEGIN` 후 id=1에 -10(1번 행을 잠근다) → 3초에 `ROLLBACK` → 3.5초에 전체 조회. B는 0.5초에 락 대기 타임아웃을 1초로 줄이고 `BEGIN` → 1단계 → 2단계 → `COMMIT`.
- 이체가 "전부 아니면 전무"라면: 2단계가 실패했으니 둘 다 100.
- 출력 읽기: MySQL은 끝난 뒤 찍으니, 1205 줄의 1.51초는 2단계가 끝난(타임아웃 난) 시각이다. 0.52초쯤 보내 1초 기다렸다.

```text
== 잠금 대기 타임아웃 — 1205 뒤 COMMIT 하면 앞 문장은 남는다  [mysql]
 0.52s      B │ UPDATE account SET balance = balance + 10 WHERE id = 2
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
 1.51s      B │ UPDATE account SET balance = balance - 10 WHERE id = 1
 1.51s      B │ ERROR 1205 (HY000) at line 4: Lock wait timeout exceeded; try
              │   restarting transaction
 1.54s      B │ COMMIT
 3.04s  A │ ROLLBACK
 3.51s  A │ |  1 |     100 |
 3.51s  A │ |  2 |     110 |
```

id=2만 110이 됐다. **입금만 되고 출금은 안 된 이체**다.
MySQL은 기본 설정([`innodb_rollback_on_timeout=OFF`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_rollback_on_timeout))에서 타임아웃 난 **그 문장만** 취소하고 트랜잭션은 살려 둔다. 그래서 에러를 무시하고 커밋하면 반쪽짜리가 남는다.
Spring은 예외가 나면 트랜잭션 전체를 롤백하니 보통은 괜찮다. 하지만 **예외를 catch해서 삼키는 코드**라면 이 일이 그대로 일어난다. 삼킨 예외는 프록시가 못 봐서 커밋되기 때문이다([9절 롤백 규칙](#9-롤백-규칙--체크-예외가-나도-롤백될까)).

데드락(`1213`)은 다르다. 데드락 피해자는 **트랜잭션 전체**가 롤백된다([MySQL 8.0 InnoDB Error Handling](https://dev.mysql.com/doc/refman/8.0/en/innodb-error-handling.html)).

### 7-3. 데드락 — MySQL은 즉시, PostgreSQL은 1초 뒤

A는 1번 → 2번, B는 2번 → 1번 순서로 행을 고친다([basics/06 7절](../basics/06-concurrency.md#7-데드락--서로를-영원히-기다리기)과 같은 구조).

**실험 준비** (`sql/x07_deadlock.sh`)

- 테이블: `account(id, balance)` = `(1, 100)`, `(2, 100)`.
- 시간표: A는 시작하자마자 `BEGIN` 후 id=1에 -10 → 1초에 id=2에 +10 → `COMMIT`. B는 0.5초에 `BEGIN` 후 id=2에 -30 → 1.5초에 id=1에 +30 → `COMMIT`.
- 1.5초에 서로 상대가 잠근 행을 기다리는 고리가 생긴다. 보는 것: 누가, 언제 데드락 에러를 받나. A 줄의 `(0.51 sec)`는 1초에 보낸 UPDATE가 기다린 시간이다.

```text
== 데드락 — 서로 상대가 잠근 행을 기다림  [mysql]
 1.52s  A │ UPDATE account SET balance = balance + 10 WHERE id = 2
 1.52s  A │ Query OK, 1 row affected (0.51 sec)
 1.52s      B │ UPDATE account SET balance = balance + 30 WHERE id = 1
 1.52s      B │ ERROR 1213 (40001) at line 3: Deadlock found when trying to get
              │   lock; try restarting transaction
```

B가 1번을 요청한 순간(1.5초) 고리가 생겼고, MySQL은 **즉시** B를 롤백했다. 그러자 기다리던 A가 진행(0.51초 대기).
PostgreSQL은 [`deadlock_timeout`](https://www.postgresql.org/docs/16/runtime-config-locks.html#GUC-DEADLOCK-TIMEOUT)(기본 1초)만큼 기다렸다가 검사해서 2.01초에 **A를** 롤백했다(누가 피해자가 되는지는 엔진 마음이다, [PostgreSQL 16 13.3.4절](https://www.postgresql.org/docs/16/explicit-locking.html#LOCKING-DEADLOCKS)).

JVM의 데드락과 달리 DB는 데드락을 **풀어 준다.** 대신 피해자 쪽 애플리케이션은 에러를 받는다. 데드락은 버그라기보다 **동시성이 있는 시스템의 정상적인 사건**이라, 다음을 준비한다([MySQL 8.0 How to Minimize and Handle Deadlocks](https://dev.mysql.com/doc/refman/8.0/en/innodb-deadlocks-handling.html)).

- 행을 잠그는 **순서를 일정하게** (예: id 오름차순으로 잠그기)
- 트랜잭션을 **짧게** (락을 쥐는 시간이 짧을수록 겹칠 확률이 준다)
- 1213 · 40001(serialization failure)은 **재시도** 가능한 에러로 처리([PostgreSQL 16 13.5절](https://www.postgresql.org/docs/16/mvcc-serialization-failure-handling.html))

### 7-4. MySQL의 갭 락 — "행이 없는 틈"도 잠근다

RR의 MySQL은 팬텀을 막으려고 범위를 잠글 때 **행과 행 사이의 틈(gap)** 까지 잠근다([MySQL 8.0 InnoDB Locking — Gap Locks](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking.html#innodb-gap-locks)).

좌석 10 · 20 · 30이 있고, A가 `WHERE id BETWEEN 10 AND 20 FOR UPDATE`로 10~20을 잠갔다. B가 `performance_schema.data_locks`로 A의 락을 본 뒤 15 · 25 · 35를 넣어 본다.

**실험 준비** (`sql/m01_gap_lock.sh`, 격리 수준은 `LEVEL`로 바꾼다) — 예제가 계좌에서 좌석으로 바뀐다. 갭 락은 "행과 행 사이의 틈"을 잠그는 것이라, id 사이가 비어 있는 테이블이 필요하다.

- 테이블: `seats(id, holder)` = `(10, NULL)`, `(20, NULL)`, `(30, NULL)`.
- 시간표: A(RR)는 시작하자마자 `BEGIN` 후 10~20을 `FOR UPDATE`로 읽는다 → 4초에 `COMMIT`. B는 0.5초에 `data_locks`를 조회하고, 락 대기 타임아웃을 1초로 줄인 뒤 15 · 25 · 35를 차례로 `INSERT`.
- 보는 것: 어느 `INSERT`가 1205로 막히나. 막힌 줄의 시각(1.52초 등)은 1초 기다리다 끝난 시각이다.

```text
== 갭 락 — 10~20 을 잠그면 15·25·35 가 들어가나 (REPEATABLE READ)  [mysql]
 0.51s      B │ | index_name | lock_type | lock_mode | lock_data              |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 10                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 20                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 30                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | supremum pseudo-record |
 0.51s      B │ | NULL       | TABLE     | IX        | NULL                   |
 1.52s      B │ INSERT INTO seats VALUES (15, 'b')
 1.52s      B │ ERROR 1205 (HY000) at line 3: Lock wait timeout exceeded; try
 2.52s      B │ INSERT INTO seats VALUES (25, 'b')
 2.52s      B │ ERROR 1205 (HY000) at line 4: Lock wait timeout exceeded; try
 3.52s      B │ INSERT INTO seats VALUES (35, 'b')
 3.52s      B │ ERROR 1205 (HY000) at line 5: Lock wait timeout exceeded; try
```

(접힌 줄 일부는 뺐다.) `lock_mode`가 `X`인 것은 **넥스트키 락**(그 행 + 그 행 바로 앞의 틈, [Next-Key Locks](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking.html#innodb-next-key-locks))이다.

```text
인덱스:   (-∞) ··· [10] ··· [20] ··· [30] ··· (supremum = +∞)
락:              X ━━━━━━━ X ━━━━━━━ X ━━━━━━━ X
                 └ 10 과 그 앞 틈
                           └ 20 과 (10,20) 틈 → 15 막힘
                                     └ 30 과 (20,30) 틈 → 25 막힘
                                               └ (30, +∞) 틈 → 35 막힘
```

10~20만 잠갔는데 **25와 35도 막혔다.** 범위 끝을 확인하려고 다음 행(30)까지 읽으며 잠갔고, 이 실험에서는 맨 끝을 뜻하는 가상 레코드 `supremum`까지 잠겼다. 결과적으로 테이블 끝까지 INSERT가 막혔다.
**어디까지 잠기는지는 버전 · 인덱스 · 조건에 따라 다르다.** 짐작하지 말고 이렇게 `data_locks`로 직접 보는 게 정확하다.

READ COMMITTED로 바꾸면:

```text
== 갭 락 — 10~20 을 잠그면 15·25·35 가 들어가나 (READ COMMITTED)  [mysql]
 0.51s      B │ | index_name | lock_type | lock_mode     | lock_data |
 0.51s      B │ | PRIMARY    | RECORD    | X,REC_NOT_GAP | 10        |
 0.51s      B │ | PRIMARY    | RECORD    | X,REC_NOT_GAP | 20        |
 0.51s      B │ | NULL       | TABLE     | IX            | NULL      |
 0.51s      B │ INSERT INTO seats VALUES (15, 'b')
 0.51s      B │ Query OK, 1 row affected (0.01 sec)
 0.52s      B │ INSERT INTO seats VALUES (25, 'b')
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
 0.52s      B │ INSERT INTO seats VALUES (35, 'b')
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
```

`REC_NOT_GAP` — 행 자체만 잠그고 틈은 안 잠근다. INSERT 15 · 25 · 35가 전부 바로 들어갔다.
그래서 MySQL에서 INSERT가 많은 시스템은 데드락 · 대기를 줄이려고 **격리 수준을 RC로 낮추기도 한다**(대신 팬텀이 생길 수 있음을 받아들인다. [MySQL 8.0 데드락 줄이기 권고](https://dev.mysql.com/doc/refman/8.0/en/innodb-deadlocks-handling.html)도 락을 거는 읽기에는 RC를 권한다).

### 7-5. 인덱스가 없으면 훑은 행을 전부 잠근다

InnoDB의 행 락은 실은 **인덱스 항목에 거는 락**이다([Record Locks](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking.html#innodb-record-locks)). 조건에 쓸 인덱스가 없으면 테이블 전체를 훑으며 **훑은 모든 행**을 잠근다([MySQL 8.0 Locks Set by Different SQL Statements](https://dev.mysql.com/doc/refman/8.0/en/innodb-locks-set.html)).

A가 `UPDATE members SET point = point + 100 WHERE status = 'VIP'`(VIP는 2번 한 명, `status`에 인덱스 없음)를 하고 커밋 전에, B가 **상관없는 3번 회원**을 고친다.

**실험 준비** (`sql/m02_no_index.sh`) — 예제가 좌석에서 회원으로 바뀐다. 인덱스가 없는 열로 조건을 걸어야 해서, 상태 열이 있는 회원 테이블을 쓴다.

- 테이블: `members(id, status, point)` = `(1, 'NORMAL', 0)`, `(2, 'VIP', 0)`, `(3, 'NORMAL', 0)`. `INDEX=1`로 돌리면 `status`에 인덱스를 만든 뒤 같은 실험을 한다.
- 시간표: A는 시작하자마자 `BEGIN` 후 위 UPDATE → 0.6초에 `data_locks`에서 자기가 쥔 행 락 수를 센다 → 3초에 `COMMIT`. B는 0.5초에 락 대기 타임아웃을 2초로 줄이고 `UPDATE members SET point = point + 1 WHERE id = 3`.
- 3번은 VIP가 아니니, 필요한 행만 잠근다면 B는 기다리지 않는다.

| `status` 인덱스 | A가 쥔 행 락 수 | B의 `UPDATE ... WHERE id = 3` |
| --------------- | --------------- | ----------------------------- |
| 없음            | **5**           | 2초 기다리다 `ERROR 1205`     |
| 있음            | 3               | 0.03초에 성공                 |

한 행만 바꿨는데 다른 회원 전원이 막혔다. **UPDATE · DELETE의 WHERE 조건에 인덱스가 있는지**는 성능뿐 아니라 동시성 문제이기도 하다.

### 7-6. NOWAIT과 SKIP LOCKED — 기다리지 않기

기다리는 대신 다른 선택을 할 수도 있다([MySQL 8.0 Locking Reads — NOWAIT · SKIP LOCKED](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking-reads.html#innodb-locking-reads-nowait-skip-locked)).

- `FOR UPDATE NOWAIT` — 잠겨 있으면 **즉시 에러**. "지금 처리 중입니다"를 바로 알려 줄 때.
- `FOR UPDATE SKIP LOCKED` — 잠긴 행은 **건너뛰고** 나머지를 준다. **작업 큐**에 딱이다.

**실험 준비** (`sql/x08_skip_locked.sh`) — 예제가 회원에서 작업 큐로 바뀐다. 여러 워커가 "아직 안 집힌 작업"을 하나씩 가져가는 모양을 보려고 작업 테이블을 쓴다.

- 테이블: `jobs(id, state)` = `(1, 'READY')`, `(2, 'READY')`, `(3, 'READY')`.
- 시간표: 워커 A는 시작하자마자 `BEGIN` 후 READY 하나를 `SKIP LOCKED`로 집는다 → 1.5초에 `COMMIT`. 워커 B는 0.5초에 `BEGIN` 후 같은 조건을 `SKIP LOCKED`로 집고 `COMMIT`, 다시 `BEGIN` 후 같은 조건을 `NOWAIT`으로 집고 `COMMIT`.
- 보는 것: A가 1번을 쥐고 있는 동안 B가 무엇을 받나.

```text
== SKIP LOCKED — 워커 둘이 서로 다른 작업 집기  [mysql]
 0.21s  A │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR
          │   UPDATE SKIP LOCKED
 0.21s  A │ |  1 |
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE SKIP LOCKED
 0.51s      B │ |  2 |
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE NOWAIT
 0.51s      B │ ERROR 3572 (HY000) at line 5: Statement aborted because lock(s)
              │   could not be acquired immediately and NOWAIT is set.
```

워커 A가 1번을 잡고 있는 동안 워커 B는 기다리지 않고 2번을 가져갔다. 같은 조건에 `NOWAIT`을 쓰면 1번이 잠겨 있어서 즉시 실패한다. PostgreSQL도 같다(`could not obtain lock on row`).
DB 테이블 하나로 "여러 서버가 나눠 처리하는 작업 큐"를 만들 때 쓰는 표준 패턴이다([PostgreSQL 16 `SELECT`의 Locking Clause](https://www.postgresql.org/docs/16/sql-select.html#SQL-FOR-UPDATE-SHARE)). 다만 워커가 여럿이면 처리 순서가 섞이고, H2에서는 앞쪽 행이 잠겨 있으면 빈 결과가 돌아오기도 했다([두 번 쓰기 노트 4-3절](../dual-write/concept.md#4-3-실험--릴레이-워커-여러-개) · [4-5절](../dual-write/concept.md#4-5-h2의-문제--skip-locked가-빈손으로-돌아온다) · [4-6절](../dual-write/concept.md#4-6-순서--skip-locked는-순서를-섞는다)).

---

## 8. Spring `@Transactional`은 어떻게 동작하나 — 프록시

여기서부터는 Spring 쪽이다. 실험은 `./gradlew -q txLab -Pscenario=...`로 돌린다(H2 인메모리 DB, [runbook ④ Spring @Transactional](runbook.md)).

예제도 계좌에서 재고로 바뀐다. 2 ~ 7절은 SQL을 두 세션에서 직접 보내는 실험이라 계좌 테이블로 충분했지만, 여기부터는 Spring 코드(엔티티 · 서비스 · 리포지토리)가 DB를 쓰는 모양을 봐야 해서 실험 앱(`TxLabApplication`)의 재고 예제를 쓴다. 13절에서 재고 100개에 주문 100건을 돌리는 바로 그 코드다.

- **재고**: 엔티티 `Stock`(테이블 `tx_stock(id, quantity)`)과 재고를 파는 서비스 `StockService`. `stock.decrease()`는 수량이 남아 있으면 1 줄이고 `true`, 없으면 `false`를 돌려준다(자바 객체만 바뀌고, DB 반영은 커밋 때 JPA가 한다). 처음 재고는 실험마다 정한다(11절 10개, 13절 100개 · 50개).
- **감사 로그**: 엔티티 `AuditLog`(테이블 `tx_audit_log(id, message)`). 문자열 한 줄을 저장한다. 자기 호출 · 롤백 규칙 · 전파 실험(8-2 ~ 10절)은 여기에 한 줄을 저장한 뒤, 끝나고 무엇이 남았는지로 커밋 · 롤백을 확인한다.

### 8-1. 진짜 객체 대신 "대리인"이 주입된다

`@Transactional`이 붙은 빈을 주입받으면, 실제로 받는 건 그 클래스를 **상속한 대리 객체(프록시)** 다. 재고 서비스 `StockService`를 주입받아 클래스 이름을 찍어 보면:

```text
== proxy — @Transactional 은 프록시가 처리한다
  주입받은 객체의 클래스:
    com.example.demo.notes.tx.lab.StockService$$SpringCGLIB$$0
  프록시 뒤의 진짜 클래스:
    com.example.demo.notes.tx.lab.StockService
  AopUtils.isAopProxy  = true
```

`$$SpringCGLIB$$0` — Spring이 실행 중에 만든 `StockService`의 자식 클래스다. 이 프록시가 메서드 호출을 가로채서 앞뒤로 트랜잭션 일을 한다.

```text
컨트롤러            프록시 (…$$SpringCGLIB$$0)    진짜 StockService
  │ sell(1) ──────▶ 1. 트랜잭션 매니저에게 "시작"
  │                    - 풀에서 커넥션 하나 빌림
  │                    - setAutoCommit(false)
  │                    - 커넥션을 이 스레드의 ThreadLocal 에 묶음
  │                 2. 진짜 메서드 호출 ────────▶ sell(1) 실행
  │                                              (리포지토리들은
  │                                               ThreadLocal 의
  │                                               같은 커넥션 사용)
  │                 3. 정상 → commit / 예외 → rollback ◀──
  │                 4. 커넥션을 풀에 반납, ThreadLocal 정리
  │ ◀──────────────
```

- 프록시라는 개념 자체는 [Spring 기초 3절](../spring-fundamentals/concept.md#이-왜-중요한가--프록시)에서 다뤘다.
- **커넥션을 `ThreadLocal`에 묶는다**([basics/06 9절](../basics/06-concurrency.md#9-스레드-안전하게-짜는-습관))는 게 중요하다. 같은 스레드 안의 리포지토리 호출들이 같은 커넥션 = 같은 트랜잭션을 쓰는 원리이고, 동시에 **다른 스레드(`@Async`, `CompletableFuture`, 새 `Thread`)로 넘어가면 트랜잭션이 따라가지 않는** 이유다([Spring 6.2 선언적 트랜잭션 구현 설명](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-decl-explained.adoc)).

### 8-2. 자기 호출 — 프록시를 안 거치면 `@Transactional`은 없는 것

프록시는 **바깥에서 들어오는 호출**만 가로챌 수 있다([Spring 6.2 `@Transactional` 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/annotations.adoc)). 같은 클래스 안에서 `this.inner()`로 부르면 프록시를 거치지 않는다. 아래 `inner()`는 감사 로그(`AuditLog`) 한 줄을 저장하고 예외를 던진다. 끝난 뒤 로그가 남아 있으면 롤백되지 않은 것이다.

```java
// SelfInvocationLab.java · outer() · inner() · 일부
public void outer(String message) {
    inner(message);              // = this.inner(...) — 프록시를 거치지 않는다
}

@Transactional
public void inner(String message) {
    logs.save(new AuditLog(message));
    throw new IllegalStateException("inner 실패");
}
```

```text
① 바깥에서 프록시를 거쳐 inner() 호출
  inner 안: 트랜잭션 활성=true
  호출자가 받은 예외: IllegalStateException
      inner 실패
  남은 로그 = []
② outer() 안에서 this.inner() 호출 (자기 호출)
  inner 안: 트랜잭션 활성=false
  호출자가 받은 예외: IllegalStateException
      inner 실패
  남은 로그 = [자기 호출]
```

바깥에서 프록시를 거친 호출은 트랜잭션 안에서 예외 → 롤백 → 로그 없음. `this.inner()` 자기 호출은 **트랜잭션이 아예 없었다**(`활성=false`). 저장은 autocommit으로 즉시 커밋됐고, 예외가 나도 되돌릴 게 없다.
같은 문제가 둘 더 있다.

- **`private` 메서드**: 바깥에서 부를 수 없으니 늘 자기 호출이고, 트랜잭션이 없다.
- **`final` 메서드**: "트랜잭션만 빠진다"로 끝나지 않는다. 프록시(CGLIB가 만든 자식 클래스)가 `final` 메서드를 덮어쓸 수 없어서, 호출이 **프록시 객체 자신**의 메서드로 간다. 프록시 객체는 생성자를 거치지 않고 만들어져 필드가 비어 있다([Spring 6.2 AOP 프록시 설명](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/core/aop/proxying.adoc)). 그래서 메서드가 주입받은 필드를 쓰면 **NPE(NullPointerException)**, 안 쓰면 트랜잭션 없이 티 나지 않게 끝난다.

```text
(Spring 6.2.19 · 가짜 트랜잭션 매니저로 따로 확인, 2026-12-25)
빈 클래스: …Svc$$SpringCGLIB$$0
  normal()      @Transactional public            → [tm] begin · [tm] commit · tx=true
  fin()         @Transactional public final, 필드 씀   → NullPointerException: … because "this.repo" is null
  finNoField()  @Transactional public final, 필드 안 씀 → tx=false
```

Boot 기본 로그 레벨(INFO)로는 시작할 때 경고가 없다(아래 실무 노트 "내 어노테이션이 안 먹을 때" 3-1에서 확인). 같은 일을 `@Cacheable`로 잰 것은 [캐시 노트 3절](../cache/concept.md#3-cacheable이-안-걸리는-호출), 내가 만든 어노테이션으로 열 가지 부르기를 잰 것은 [실무: 내 어노테이션이 안 먹을 때 3-1](../annotation-aop/concept.md#3-1-열-가지-부르기)에 있다.

**해결**: 트랜잭션이 필요한 메서드를 **다른 빈으로 분리**해서 주입받아 부른다. 이 레포의 실험 코드가 `PropagationLab`(바깥)과 `AuditService`(안쪽)를 나눠 둔 이유다.

---

## 9. 롤백 규칙 — 체크 예외가 나도 롤백될까

각 메서드는 감사 로그(`AuditLog`) 한 줄을 저장하고 예외를 던진다. 끝난 뒤 로그가 남았는지 본다.

```text
== rollback — 어떤 예외에서 롤백되나
  메서드                 던진 예외              저장한 행
  uncheckedException     IllegalStateException  없음 (롤백)
  checkedException       IOException            남음 (커밋)
  checked + rollbackFor  IOException            없음 (롤백)
  exceptionSwallowed     (없음)                 남음 (커밋)
```

- **언체크 예외**(`RuntimeException`, `Error`의 자식) → 롤백([Spring 6.2 롤백 규칙 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/rolling-back.adoc)).
- **체크 예외**(`IOException`, `Exception`을 직접 상속한 것들) → **커밋**. 예외가 났는데 저장은 남는다.
  Spring이 EJB의 관례를 이어받은 설계 결정이다([Spring 6.2 선언적 트랜잭션 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative.adoc)는 이 기본 동작이 "EJB 관례를 따른다(롤백은 언체크 예외에서만 자동)"고 적고, 바꿔 쓰는 일이 흔하다고 덧붙인다). 체크 예외는 예상 가능한 비즈니스 결과일 수 있으니 롤백할지는 개발자가 정하라는 뜻으로 읽힌다.
- `@Transactional(rollbackFor = Exception.class)` → 체크 예외도 롤백.
- **예외를 catch해서 삼키면** 프록시는 예외를 못 봤으니 → 커밋. 7-2 락 대기 타임아웃 실험의 "1205 후 반쪽 커밋"이 이렇게 일어난다.

실무 습관: 비즈니스 예외는 `RuntimeException`을 상속해 만들거나, 체크 예외를 쓴다면 `rollbackFor`를 명시한다. 그리고 트랜잭션 안에서 예외를 삼킬 때는 "이 시점까지 한 변경이 커밋돼도 되는가"를 따져 본다.

> 서비스 여러 개를 한 `@Transactional`에 묶었는데 서비스마다 실패를 `false` · 행 수 0 · `throws Exception`으로 알린다면, 어느 것이 롤백되고 어느 것이 반쪽 커밋되는지 MyBatis로 돌려 본 [실패 신호 노트](../failure-signals/concept.md)가 있다. 체크 · 언체크 예외 자체가 처음이면 [기초 08](../basics/08-exceptions.md)부터.

---

## 10. 전파 — 트랜잭션 안에서 트랜잭션을 부르면

`@Transactional` 메서드가 다른 `@Transactional` 메서드(다른 빈)를 부르면? **전파(propagation)** 설정이 정한다([Spring 6.2 `Propagation`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/annotation/Propagation.html)).

| 전파                | 이미 트랜잭션이 있으면                  | 없으면        | 언제                                        |
| ------------------- | --------------------------------------- | ------------- | ------------------------------------------- |
| **REQUIRED** (기본) | 거기에 **참여** (같은 트랜잭션)         | 새로 시작     | 거의 항상                                   |
| **REQUIRES_NEW**    | 바깥을 잠시 멈추고 **완전히 새로** 시작 | 새로 시작     | 바깥과 상관없이 남겨야 하는 기록(감사 로그) |
| NESTED              | 저장점(savepoint)을 찍고 그 안에서      | 새로 시작     | 안쪽만 부분 롤백. **JPA에서는 안 됨**       |
| SUPPORTS            | 참여                                    | 트랜잭션 없이 | 조회 메서드                                 |
| MANDATORY           | 참여                                    | **예외**      | "반드시 트랜잭션 안에서 불려야 함"          |
| NOT_SUPPORTED       | 바깥을 멈추고 트랜잭션 없이             | 트랜잭션 없이 | 오래 걸리는 비트랜잭션 작업                 |
| NEVER               | **예외**                                | 트랜잭션 없이 | —                                           |

### 10-1. REQUIRED 안쪽이 실패했는데 바깥이 catch하면 — UnexpectedRollbackException

아래 코드의 "바깥: 주문 저장", "안쪽: 포인트 적립"은 어느 쪽에서 저장한 로그인지 알아보려는 **라벨**이다. 주문 · 포인트 테이블은 없고, 둘 다 감사 로그(`AuditLog`) 테이블에 문자열로 들어간다.

```java
// PropagationLab.java · requiredInnerFailsOuterCatches() · 일부
@Transactional
public void requiredInnerFailsOuterCatches() {
    logs.save(new AuditLog("바깥: 주문 저장"));
    try {
        inner.requiredThenFail("안쪽: 포인트 적립");   // REQUIRED, 예외 던짐
    } catch (IllegalStateException e) {
        // "포인트 적립은 실패해도 주문은 살리자"
    }
}
```

```text
① REQUIRED 안쪽 실패, 바깥이 catch
  바깥이 catch: 안쪽에서 실패
  현재 트랜잭션 rollback-only = true
  바깥 메서드 정상 종료 → 프록시가 커밋 시도
  호출자가 받은 예외: UnexpectedRollbackException
      Transaction silently rolled back because it has been marked as
      rollback-only
  남은 로그 = []
```

의도는 "주문은 살리자"였지만 **주문까지 롤백됐고, 호출자는 예상 못 한 예외를 받았다.**

```text
바깥 (REQUIRED) ─── 트랜잭션 T 시작
  │
  ├─ 안쪽 (REQUIRED) ─── T 에 참여 (같은 트랜잭션!)
  │     예외 발생 → 안쪽 프록시: "T 는 롤백해야 함" 표시 (rollback-only)
  │                 안쪽은 T 를 시작한 주인이 아니라 직접 롤백은 못 함
  │
  ├─ 바깥이 예외를 catch → 정상 진행
  │
  └─ 바깥 프록시: 커밋하려는데 T 에 rollback-only 표시가 있다
                  → 롤백하고 UnexpectedRollbackException
```

**같은 트랜잭션은 같이 산다.** 안쪽이 망친 트랜잭션을 바깥이 살릴 수는 없다([Spring 6.2 전파 문서 `PROPAGATION_REQUIRED`](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc)). 안쪽 실패를 정말로 독립시키고 싶다면 REQUIRES_NEW다.

### 10-2. REQUIRES_NEW — 새 트랜잭션, 그리고 새 커넥션

```text
② REQUIRES_NEW 안쪽 실패, 바깥이 catch
  바깥이 catch: 안쪽(새 트랜잭션)에서 실패
  현재 트랜잭션 rollback-only = false
  호출자: 정상 반환
  남은 로그 = [바깥: 주문 저장]
③ REQUIRES_NEW 로 감사 로그 커밋 → 바깥 실패
  [바깥] 트랜잭션=PropagationLab.auditThenOuterFails, 사용 중 커넥션=1
  [안쪽] 트랜잭션=AuditService.requiresNew, 사용 중 커넥션=2
  호출자가 받은 예외: IllegalStateException
      바깥에서 실패
  남은 로그 = [안쪽: 감사 로그(시도 기록)]
```

- **REQUIRES_NEW 안쪽 실패**: 안쪽은 별도 트랜잭션이라 혼자 롤백되고, 바깥은 멀쩡히 커밋됐다.
- **REQUIRES_NEW 감사 로그 후 바깥 실패**: 반대로 바깥이 실패해도 안쪽(이미 커밋된 감사 로그)은 남았다. "실패한 시도도 기록해야 한다"는 요구에 맞다.
- **사용 중 커넥션 = 2.** 트랜잭션은 커넥션 단위이니, 새 트랜잭션은 **커넥션을 하나 더** 빌린다. 바깥 커넥션은 반납하지 않고 쥔 채로 기다린다. 동시 요청이 풀 크기에 닿으면 이게 커넥션 풀 데드락으로 이어진다([14-2](#14-2-커넥션-풀-데드락--requires_new를-동시에-10개): 풀 10개에 동시 요청 10개면 전원 실패)([Spring 6.2 전파 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/tx-propagation.adoc)의 `PROPAGATION_REQUIRES_NEW` NOTE도 이 위험을 경고한다).

### 10-3. NESTED — JPA에서는 안 된다

```text
④ NESTED (JPA)
  호출자가 받은 예외: NestedTransactionNotSupportedException
      JpaDialect does not support savepoints - check your JPA
      provider's capabilities
```

NESTED는 JDBC 저장점(savepoint)으로 구현되는데, Hibernate와 쓰는 `JpaTransactionManager`에서는 저장점을 만들 수 없다. Spring의 `HibernateJpaDialect`가 저장점을 제공하지 않고([v6.2.19 `JpaTransactionManager` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-orm/src/main/java/org/springframework/orm/jpa/JpaTransactionManager.java#L760-L770)), JPA 자체에도 중첩 트랜잭션이 없어 영속성 컨텍스트를 저장점 시점으로 되돌릴 방법이 없다([`JpaTransactionManager` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/orm/jpa/JpaTransactionManager.html)). 기본으로 쓸 수 있는 건 `DataSourceTransactionManager`(JDBC · MyBatis)다([`Propagation.NESTED`](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/transaction/annotation/Propagation.html#NESTED)).

---

## 11. readOnly — 무엇을 해 주고 무엇을 안 해 주나

재고 10개를 읽어서 `decrease()`하는 같은 코드를 `readOnly=false`와 `readOnly=true`로 돌린다.

```text
== readonly — readOnly=true 에서 엔티티를 고치면
    [readOnly=false] 트랜잭션 readOnly=false, flush 모드=AUTO
    → DB 재고 = 9
    [readOnly=true ] 트랜잭션 readOnly=true, flush 모드=MANUAL
    → DB 재고 = 9
```

두 번째도 `decrease()`를 했지만 DB는 9 그대로다. readOnly일 때 Spring은 Hibernate의 **flush 모드를 MANUAL**로 바꾼다([v6.2.19 `HibernateJpaDialect` 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-orm/src/main/java/org/springframework/orm/jpa/vendor/HibernateJpaDialect.java#L179-L209)). 커밋 때 변경 감지를 아예 하지 않으니 UPDATE가 나가지 않는다.

| readOnly가 해 주는 것                                                                                                                                                                                                                                                                                                                                                                                                      | 안 해 주는 것                                                                           |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| 변경 감지 생략 → 큰 조회에서 메모리 · CPU 절약 (스냅숏 사본을 안 만듦, [Hibernate 6.6 `Session.setDefaultReadOnly`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/Session.java#L398-L424))                                                                                                                                                                             | 쓰기 **차단** 보장 — 직접 `save()`/JPQL UPDATE를 하면 DB · 드라이버에 따라 될 수도 있다 |
| JDBC `Connection.setReadOnly(true)`([Spring 소스](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceUtils.java#L234-L236)) → DB · 드라이버가 최적화 (MySQL은 읽기 전용 트랜잭션으로 처리, [Connector/J `readOnlyPropagatesToServer`](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-performance-extensions.html)) | 락 · 격리 수준 변경                                                                     |
| 라우팅 코드가 볼 수 있는 힌트. 다만 `AbstractRoutingDataSource`만 쓰면 커넥션을 먼저 잡아서 전부 원본으로 간다 ([복제 노트 3-3절](../replication/concept.md#3-3-a가-원본으로만-가는-이유--커넥션을-먼저-잡는다))                                                                                                                                                                                                           |                                                                                         |

조회 서비스 메서드에 `@Transactional(readOnly = true)`를 붙이는 건 좋은 습관이다. 다만 "실수로 고쳐도 안전하게 막아 준다"는 장치로 믿지는 말 것. 복제까지 넓힌 정리는 [복제 노트 3-6절](../replication/concept.md#3-6-readonly가-약속하는-것과-안-하는-것)에 있다.

---

## 12. 커밋된 다음에 할 일 — 트랜잭션 이벤트

"주문이 완료되면 메일을 보낸다." 메일을 트랜잭션 **안에서** 보내면, 그 뒤에 결제가 실패해 롤백돼도 메일은 이미 나갔다.
실험의 주문은 이벤트에 실은 주문 번호(주문-1, 주문-2)뿐이고 주문 테이블은 없다. 리스너는 메일을 보내는 대신 실행 시점을 찍는다. 첫 번째 주문은 정상 커밋되고, 두 번째 주문은 결제 실패 예외로 롤백된다.

```text
== event — 커밋 후에 실행되는 리스너
  ① 정상 커밋
    [@EventListener]       주문-1 발행 즉시 실행 (메일 발송!)
    주문 메서드: 발행 후 계속 진행 (아직 커밋 전)
    [AFTER_COMMIT 리스너]   주문-1 커밋 후 실행
    호출자: 정상 반환
  ② 예외로 롤백
    [@EventListener]       주문-2 발행 즉시 실행 (메일 발송!)
    주문 메서드: 발행 후 예외 → 롤백 예정
    [AFTER_ROLLBACK 리스너] 주문-2 롤백 후 실행
    호출자가 받은 예외: IllegalStateException
        결제 실패
```

- `@EventListener`는 `publishEvent()` 하는 **그 순간** 실행된다. 롤백된 두 번째 주문(주문-2)에도 메일이 나갔다.
- `@TransactionalEventListener(phase = AFTER_COMMIT)`은 **커밋이 확정된 뒤에만** 실행된다([Spring 6.2 트랜잭션 이벤트 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/event.adoc)). 롤백된 주문-2에서는 실행되지 않았다.

주의할 점:

- AFTER_COMMIT 리스너 안에서 DB에 쓰려면 **새 트랜잭션**(`REQUIRES_NEW`)이 필요하다. 원래 트랜잭션은 이미 커밋돼서 끝났다([`TransactionSynchronization.afterCommit` 문서](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-tx/src/main/java/org/springframework/transaction/support/TransactionSynchronization.java#L150-L166)). 없으면 어떻게 되는지(오류 없이 사라질 수 있다)는 [커밋 노트 6-1절](../commit/concept.md#6-1-주의할-점-둘--트랜잭션이-없을-때-리스너-안에서-db에-쓸-때)이 MySQL로 쟀다.
- 리스너가 실패해도 원래 트랜잭션은 이미 커밋됐다. "주문은 됐는데 메일은 안 나갔다"를 어떻게 다룰지(재시도, 나중에 보내기)는 따로 설계해야 한다. 정말 둘 다 보장해야 하면 **트랜잭셔널 아웃박스** 패턴(같은 트랜잭션에서 "보낼 메시지" 테이블에 기록 → 별도 작업이 읽어 발송)을 쓴다. AFTER_COMMIT 발송은 커밋 직후에 죽으면 메시지를 잃는다(`kill -9` 60번에 12번). 실험과 구조는 [두 번 쓰기 노트 4절](../dual-write/concept.md#4-트랜잭셔널-아웃박스--사라지지-않게)에 있다.

---

## 13. 재고 100개, 주문 100건 — 여섯 가지 전략

### 13-1. 실험

재고 행 하나에 주문 100건을 스레드 32개로 동시에 보낸다. 같은 일("재고 하나 팔기")을 락 전략만 바꿔 여섯 가지로 구현했다(`StockService`, `StockFacades`).
재고가 넉넉할 때(100개)와 모자랄 때(50개) 둘 다 본다. 정답은 "판매 + 남음 = 처음 재고"이고, 50개일 때는 50건만 팔려야 한다.

```bash
# 실행 명령 — 태스크 정의는 build.gradle · txLab
./gradlew -q txLab -Pscenario=stock
```

```text
== stock — 재고 100개에 주문 100건, 스레드 32개
  전략                        판매  남음  실패     ms
  ① 잠금 없음                  100    87     0     43  ← 안 맞음
  ② synchronized (tx 안)       100    49     0     68  ← 안 맞음
  ③ synchronized (tx 밖)       100     0     0    121
  ④ 비관적 FOR UPDATE          100     0     0    104
  ⑤ 낙관적 @Version+재시도     100     0     0    121
                            (재시도 285번)
  ⑥ 원자적 UPDATE              100     0     0     46

== stock — 재고 50개에 주문 100건, 스레드 32개
  전략                        판매  남음  실패     ms
  ① 잠금 없음                  100    33     0     20  ← 안 맞음
  ② synchronized (tx 안)        98     0     0     44  ← 안 맞음
  ③ synchronized (tx 밖)        50     0     0     62
  ④ 비관적 FOR UPDATE           50     0     0     40
  ⑤ 낙관적 @Version+재시도      50     0     0     48
                            (재시도 149번)
  ⑥ 원자적 UPDATE               50     0     0     16
```

(돌릴 때마다 ①②의 숫자는 달라진다. "안 맞음"이 나온다는 모양을 본다. 시간은 H2 인메모리라 아주 작다.)

같은 실험을 Docker의 MySQL 8.0에서 돌리면(`-Pdb=mysql`, runbook ⑧ 같은 Spring 실험을 MySQL로) 이렇게 나왔다.

| 재고 50개       | H2         | MySQL (RR, 실행 1번) |
| --------------- | ---------- | -------------------- |
| ① 잠금 없음     | 100건 판매 | 100건 판매           |
| ② sync (tx 안)  | **98건**   | **100건**            |
| ③ ~ ⑥           | 50건, 정확 | 50건, 정확           |
| ⑤ 재시도 횟수   | 149번      | 244번                |
| ⑥ 원자적 UPDATE | 16ms       | 90ms                 |

틀리는 전략은 DB를 바꿔도 틀리고, 맞는 전략은 DB를 바꿔도 맞다. 바뀐 건 시간뿐이다. MySQL은 네트워크를 거치고 디스크에 로그를 쓰는 실제 DB라 H2보다 약 3~6배(2.7~6.4배) 느렸다.

### 13-2. ① 잠금 없음 — 100건 팔고 87개 남음

제목의 "잠금 없음"은 실험 코드가 찍는 라벨 그대로다(= 락 없음). 아무 락도 걸지 않고 읽고 고친다.

```java
// notes/tx/lab/StockService.java · naive()
@Transactional
public boolean naive(long id) {
    Stock stock = stocks.findById(id).orElseThrow();   // SELECT quantity → 100
    return stock.decrease();                            // 자바에서 99로
}   // 커밋 때: UPDATE tx_stock SET quantity = 99 WHERE id = 1
```

여러 스레드가 동시에 100을 읽고 각자 99를 쓴다. 3-4의 **갱신 분실**이 대량으로 일어났다. 100건이 "판매 성공"을 받았는데 재고는 13개만 줄었다. 재고 50개일 때는 **100건이 다 팔렸다**(초과 판매).
JPA 변경 감지가 만드는 `UPDATE ... SET quantity = 99`는 **계산 결과(절댓값)** 를 쓰기 때문에, 기다렸다가 쓰든 말든 남의 갱신을 덮어쓴다.

### 13-3. ② `synchronized`를 `@Transactional` 메서드에 — 문제

```java
// notes/tx/lab/StockService.java · synchronizedInsideTx() · 일부
@Transactional
public synchronized boolean synchronizedInsideTx(long id) { ... }
```

"한 번에 한 스레드만 들어오니 안전하겠지?" — 재고 50개에 **98건 판매**.

```text
스레드 1: [BEGIN][synchronized: 50 읽고 49 로][COMMIT]
스레드 2:                                  ↑[synchronized: 50 읽고 49 로]...
                                락이 풀린 순간 스레드 1 은 아직 커밋 전
                                → 스레드 2 는 옛 값 50 을 읽는다
```

`synchronized`는 진짜 메서드에 걸려 있고, 커밋은 그 **바깥의 프록시**가 메서드가 끝난 **다음에** 한다. 락이 풀린 뒤 커밋까지의 틈에 다음 스레드가 들어온다. [basics/06 4-3](../basics/06-concurrency.md#4-3-락의-범위--자주-틀리는-세-가지)의 "트랜잭션보다 안쪽에 둔 락"이다.

### 13-4. ③ `synchronized`를 트랜잭션 바깥에 — 맞지만 서버 한 대에서만

```java
// StockFacades.java · synchronizedOutsideTx()
// 트랜잭션 없는 빈(StockFacades)의 메서드
public synchronized boolean synchronizedOutsideTx(long id) {
    return service.naive(id);     // 이 안에서 BEGIN ~ COMMIT 이 끝난다
}
```

락 → (BEGIN → 읽기 → 쓰기 → COMMIT) → 락 해제. 이제 정확하다.
하지만 **JVM 하나 안에서만** 맞다. 서버를 두 대로 늘리면 각 서버가 자기 락을 가지니 다시 깨진다. 그리고 재고 상품이 1만 개여도 전부 이 락 하나로 줄 선다(상품별로 나누려면 더 복잡해진다). 실무에서는 거의 쓰지 않는다.

### 13-5. ④ 비관적 락 — `SELECT ... FOR UPDATE`

```java
// notes/tx/domain/StockRepository.java · findByIdForUpdate()
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select s from Stock s where s.id = :id")
Optional<Stock> findByIdForUpdate(@Param("id") Long id);
```

[7-1 SELECT ... FOR UPDATE 실험](#7-1-select--for-update--읽을-때부터-잠그기)에서 본 그대로. 읽는 순간 행을 잠그니, 다음 트랜잭션은 앞 트랜잭션이 **커밋한 뒤의 값**을 읽는다. DB가 줄을 세워 주므로 서버가 몇 대든 정확하다.

- 장점: 확실하다. 경합이 심해도(인기 상품) 차례로 처리된다.
- 단점: 기다리는 동안 커넥션과 스레드를 쥐고 있다. 트랜잭션 안에서 오래 걸리는 일을 하면 줄이 길어진다. 여러 행을 잠그면 데드락 가능성(순서를 지킬 것).

### 13-6. ⑤ 낙관적 락 — `@Version` + 재시도

```java
// VersionedStock.java · 클래스 · 일부 (필드만, private · @Table 생략)
@Entity
public class VersionedStock {
    @Id Long id;
    int quantity;
    @Version long version;     // 고칠 때마다 Hibernate 가 1씩 올린다
}
```

```sql
-- 설명용 예시 (레포에 없음) — 원형은 VersionedStock.java 클래스 주석
-- Hibernate 가 만드는 UPDATE
UPDATE tx_versioned_stock SET quantity = 99, version = 8
 WHERE id = 1 AND version = 7;     -- 내가 읽은 버전 그대로일 때만
-- 영향받은 행이 0 이면 그새 누가 고친 것
--   → ObjectOptimisticLockingFailureException
```

잠그지 않고 일단 진행한 뒤, 쓸 때 "내가 읽은 버전 그대로냐"를 확인한다([basics/06 5절](../basics/06-concurrency.md#5-cas와-atomic--잠그지-않고-맞추기)의 CAS와 같은 원리). 실패하면 **새 트랜잭션으로 처음부터** 다시 한다(재시도는 반드시 트랜잭션 바깥에서 — `StockFacades.optimisticWithRetry`).

- 100건 처리에 **재시도 285번**. 스레드 32개가 한 행을 두고 다투니 대부분 처음엔 진다.
- 충돌이 드문 곳(각자 자기 데이터를 고치는 곳, 관리자 화면의 동시 편집 감지)에 맞다. **한 행에 요청이 몰리는 곳에는 안 맞다.**
- 단, 화면을 연 요청과 저장하는 요청이 다르면 `@Version`만으로는 못 잡는다. 화면이 본 버전을 저장 요청에 실어 보내 비교해야 한다([두 번 쓰기 노트 7절](../dual-write/concept.md#7-요청을-건너는-갱신-분실--version은-언제-잡나)).

### 13-7. ⑥ 원자적 UPDATE — 읽지 말고 DB에게 맡기기

```java
// notes/tx/domain/StockRepository.java · decreaseIfAvailable()
@Modifying(clearAutomatically = true)
@Query("update Stock s set s.quantity = s.quantity - 1 " +
       "where s.id = :id and s.quantity > 0")
int decreaseIfAvailable(@Param("id") Long id);    // 1 이면 성공, 0 이면 품절
```

애플리케이션이 값을 **읽지 않는다.** "지금 값에서 1 빼라, 단 0보다 클 때만"을 문장 하나로 보낸다. DB는 이 문장을 행 락을 잡은 상태에서 **최신 값**으로 실행하니 갱신 분실도, 초과 판매도 없다. 가장 빠르고(16ms), 서버가 몇 대든 맞다.

- 단점: 로직이 SQL로 표현될 만큼 단순해야 한다. "재고를 빼고, 포인트를 쓰고, 쿠폰을 확인하고..."처럼 복잡해지면 ④가 낫다.
- `clearAutomatically = true`: 벌크 UPDATE는 영속성 컨텍스트를 거치지 않아서, 이미 읽어 둔 엔티티가 옛 값을 들고 있게 된다. 실행 후 컨텍스트를 비워 다음 조회가 DB에서 다시 읽게 한다.

### 13-8. 무엇을 고르나

```text
"읽고 → 계산하고 → 쓰는" 코드가 있다
   │
   ├─ 계산이 단순한가? (재고 -1, 조회수 +1, 잔액 -금액)
   │     └─ YES → ⑥ 원자적 UPDATE ... SET x = x - ? WHERE 조건
   │
   ├─ 한 행에 동시 요청이 몰리는가? (인기 상품, 선착순)
   │     └─ YES → ④ 비관적 FOR UPDATE (트랜잭션은 짧게)
   │
   ├─ 충돌이 드문가? (각자 자기 데이터, 동시 편집 감지)
   │     └─ YES → ⑤ 낙관적 @Version (+ 재시도 또는 "다시 시도하세요")
   │
   └─ 여러 행을 합친 규칙인가? (최소 1명, 중복 예약 금지)
         └─ 유니크 제약 · 범위를 FOR UPDATE · SERIALIZABLE
            (6-5 쓰기 왜곡, 7-4 갭 락)
```

**②는 쓰지 않는다. ③은 서버 한 대 + 학습용.** 그리고 어느 전략이든 "락 없이도 우연히 맞는" 테스트(요청 1건)로는 검증이 안 된다. 동시 요청 테스트(`ExecutorService` + `CountDownLatch`, `TxLabRunner.stockCase` 참고)를 만들어 확인한다.

> 이 실험은 H2에서 돌렸다(드라이버 다운로드 없이 돌리려고). H2도 MVCC와 행 락을 쓰므로 모양은 같고, MySQL · PostgreSQL에서의 동작은 6~7절의 SQL 실험(갱신 분실, FOR UPDATE)이 직접 보여 준다.

---

## 14. 커넥션 풀과 트랜잭션

[basics/05 7절](../basics/05-database.md#7-커넥션과-커넥션-풀)에서 본 것처럼 트랜잭션은 커넥션 단위다. 그래서 **트랜잭션이 길면 커넥션도 오래 묶인다.** 실험의 풀 크기는 10, 커넥션을 못 얻으면 3초 뒤 실패(`connection-timeout=3000`)로 작게 잡았다.

### 14-1. 트랜잭션을 시작하면 바로 커넥션을 잡는다

```text
== acquire — DB 를 안 써도 커넥션을 잡나
  트랜잭션 밖: 사용 중 커넥션 = 0
  @Transactional 안, DB 안 쓰고 대기: 사용 중 커넥션 = 1
```

DB를 한 번도 안 쓰는 `@Transactional` 메서드도 **시작하자마자** 커넥션을 하나 잡는다. `JpaTransactionManager`가 BEGIN(= `setAutoCommit(false)`)을 하려면 커넥션이 있어야 하기 때문이다.

설정으로 이걸 늦출 수 있다. 커넥션 풀이 처음부터 autocommit을 꺼 둔 커넥션을 주게 하고, Hibernate에게 "직접 끌 필요 없다"고 알려 주면([Hibernate 6.6 `provider_disables_autocommit`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/cfg/JdbcSettings.java#L266-L284)), Hibernate는 **첫 SQL을 보낼 때** 커넥션을 잡는다.

```properties
# application-txlazy.properties · 일부 (설정 두 줄)
spring.datasource.hikari.auto-commit=false
spring.jpa.properties.hibernate.connection.provider_disables_autocommit=true
```

```text
== acquire — DB 를 안 써도 커넥션을 잡나
  트랜잭션 밖: 사용 중 커넥션 = 0
  @Transactional 안, DB 안 쓰고 대기: 사용 중 커넥션 = 0
```

트랜잭션 앞부분에 검증 · 외부 호출처럼 DB와 상관없는 일이 있다면 도움이 된다. 다만 DB를 한 번이라도 쓰면 그때부터 커밋까지는 똑같이 쥔다.

### 14-2. 커넥션 풀 데드락 — REQUIRES_NEW를 동시에 10개

바깥 트랜잭션이 커넥션 1개를 쥔 채(0.3초 작업) REQUIRES_NEW로 커넥션 1개를 더 요구하는 메서드를, 동시에 N개 부른다.

```text
== pool — 커넥션을 쥔 채 REQUIRES_NEW (풀 10개)
  동시 요청   성공  실패      ms
  5              5     0     307
  9              9     0     309
  10             0    10    3319
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3005ms (total=10,
        active=10, idle=0, waiting=7)
  12             3     9    3312
```

9개까지는 0.3초에 전부 성공. **10개가 되는 순간 전원이 3초 기다렸다가 전원 실패**했다.

```text
풀: [바깥1][바깥2][바깥3] ... [바깥10]   ← 10개 전부 바깥 트랜잭션이 쥠
     │      │      │            │
     └──────┴──────┴─── ... ────┘
       각자 REQUIRES_NEW 용 1개 더 요구
       → 아무도 반납 안 함 → 아무도 못 얻음
       → 3초 뒤 전원 타임아웃
```

[basics/06의 데드락](../basics/06-concurrency.md#7-데드락--서로를-영원히-기다리기) 네 조건이 그대로 성립한다(점유 대기: 하나 쥔 채 하나 더). DB는 이걸 감지 못 한다. 커넥션 풀 안에서 일어나는 일이라서다.
9개일 때는 남는 1개를 누군가 얻어 끝내고 2개를 반납하고, 그게 연쇄적으로 풀려서 산다. 12개일 때 3건이 성공한 건, 먼저 온 10개가 타임아웃으로 반납한 커넥션을 늦게 온 요청들이 얻었기 때문이다(돌릴 때마다 다르다).

**최소 풀 크기 공식** ([HikariCP 위키 "About Pool Sizing" — Pool-locking](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing#pool-locking)): 스레드 하나가 동시에 쥐는 커넥션 수를 Cm, 동시 요청 스레드 수를 Tn이라 하면

```text
풀 크기 ≥ Tn × (Cm − 1) + 1
예) Tomcat 스레드 200 이 모두 REQUIRES_NEW 를 쓸 수 있다면 Cm=2
    → 200 × 1 + 1 = 201
```

현실적인 해법은 풀을 키우는 게 아니라 **한 스레드가 커넥션을 두 개 쥐는 구조를 없애는 것**이다. 감사 로그는 바깥 트랜잭션이 끝난 뒤(AFTER_COMMIT · AFTER_ROLLBACK 이벤트) 기록하거나, 바깥 트랜잭션 밖으로 빼낸다.

**MySQL에서 다시 돌렸더니 — 보이지 않는 세 번째 커넥션**

같은 실험을 MySQL로 돌리자(runbook ⑧ 같은 Spring 실험을 MySQL로) H2에서는 멀쩡했던 **동시 요청 5개에서 1건이 실패**했다. 세 번 돌려 세 번 다 그랬다.
5개 × 2 = 10개라 풀 10개에 딱 맞는데, 왜 모자랐을까?

원인은 `AuditLog`의 `@GeneratedValue`(전략 생략 = AUTO)였다.

- Hibernate 6의 AUTO는 **시퀀스**를 쓴다([Hibernate 6.6 사용자 가이드 "Interpreting AUTO"](https://github.com/hibernate/hibernate-orm/blob/6.6.53/documentation/src/main/asciidoc/userguide/chapters/domain/identifiers.adoc)). H2 · PostgreSQL에는 진짜 시퀀스가 있다.
- MySQL에는 시퀀스가 없다. 그래서 Hibernate는 `tx_audit_log_seq`라는 **테이블로 시퀀스를 흉내 낸다**. 번호를 받을 때마다 `SELECT ... FOR UPDATE`와 `UPDATE`를 한다([Hibernate 6.6 `TableStructure`](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/id/enhanced/TableStructure.java#L306-L312)).
- 이 테이블 작업은 지금 트랜잭션과 섞이면 안 되므로(롤백되면 번호가 되돌아가 중복이 난다) Hibernate가 **별도 커넥션**을 하나 더 빌려서 한다(같은 소스 [134 ~ 135줄](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/id/enhanced/TableStructure.java#L134-L135)의 `createIsolationDelegate()`).
- 번호는 50개씩 미리 받아 두기 때문에([`allocationSize` 기본 50](https://github.com/hibernate/hibernate-orm/blob/6.6.53/hibernate-core/src/main/java/org/hibernate/id/OptimizableGenerator.java#L41)) 매번은 아니고, **첫 저장 때**만 이 일이 생긴다.

그래서 첫 경우(동시 5개)만 이렇게 됐다.

```text
바깥 5개 + 안쪽 5개 = 풀 10개 전부 사용 중
안쪽 하나가 ID 번호를 받으려고 11번째 커넥션 요청 → 3초 기다리다 실패
→ 그 요청이 실패하며 커넥션 2개 반납 → 나머지 4개는 성공 (3.5초)
```

`propagation` 시나리오를 먼저 돌려 번호를 미리 받아 둔 뒤 같은 실험을 하면 5개가 **0.36초에 전부 성공**했다(runbook ⑧의 "커넥션 풀 — H2에서는 없던 실패").
교훈은 두 가지다.

- 위 공식의 Cm(스레드 하나가 동시에 쥐는 커넥션 수)에는 **내 코드에 안 보이는 커넥션**도 들어간다. ID 생성기, 다른 데이터소스, 라이브러리가 여는 커넥션까지.
- MySQL에서 JPA 엔티티의 id는 `@GeneratedValue(strategy = GenerationType.IDENTITY)`(AUTO_INCREMENT)로 두는 게 일반적이다. 테이블 시퀀스는 커넥션을 더 쓰고 그 행에 락도 건다.

### 14-3. 긴 트랜잭션 — 외부 호출을 트랜잭션 안에서 하면

결제 API처럼 0.5초 걸리는 외부 호출이 있는 요청을 동시에 60개 처리한다. 외부 호출을 트랜잭션 **안**에서 하는 버전과 **밖**에서 하는 버전.

```text
== longtx — 0.5초 외부 호출, 동시 요청 60개 (풀 10개)
  외부 호출 위치   성공  실패     ms  최대 사용  최대 대기
  트랜잭션 안       60     0   3045         10         50
  트랜잭션 밖       60     0    513          0          0
```

- **안**: 각 요청이 커넥션을 0.5초씩 쥔다. 10개씩 6번에 나눠 처리돼서 3초. 최대 50개 스레드가 커넥션을 기다렸다. 타임아웃(3초)에 거의 닿았다.
- **밖**: 60개가 동시에 외부 호출을 기다리고, DB 작업은 아주 짧게 끝난다. 0.5초. (최대 사용이 0인 건 DB 작업이 10ms 샘플 간격보다 짧아서 안 잡힌 것이다.)

동시 요청을 80개로 늘리면:

```text
== longtx — 0.5초 외부 호출, 동시 요청 80개 (풀 10개)
  외부 호출 위치   성공  실패     ms  최대 사용  최대 대기
  트랜잭션 안       60    20   3173         10         70
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3005ms (total=10,
        active=10, idle=0, waiting=6)
  트랜잭션 밖       80     0    527         10         48
```

안쪽 버전은 **20건이 실패**했다. DB는 한가한데(쿼리는 몇 ms) 커넥션이 없어서 죽는다. 운영에서 "DB CPU는 10%인데 커넥션 풀 타임아웃이 난다"의 전형적인 원인이 이것이다.

**원칙**: 트랜잭션 안에는 **DB 작업만** 둔다. 외부 API 호출, 파일 업로드, 메일 발송, 오래 걸리는 계산은 트랜잭션 앞이나 뒤로 뺀다. 필요하면 `TransactionTemplate`으로 트랜잭션 범위를 메서드보다 좁게 잡는다(`PoolLab.slowCallOutsideTx`).

---

## 15. 서버가 여러 대일 때 — Redis 분산 락

### 15-1. 언제 필요한가

13절의 DB 행 락(④ 비관적 락)과 원자적 UPDATE(⑥)는 서버가 몇 대든 동작한다. DB가 한 곳이니까. 분산 락이 필요한 건 **DB 행으로 표현되지 않는 것**을 막을 때다.

- 외부 API를 "동시에 한 번만" 부르기 (같은 결제를 두 번 요청하지 않기)
- 여러 서버 중 하나만 배치 작업 돌리기
- DB 락을 오래 쥐기 싫은 긴 작업의 중복 실행 막기

### 15-2. 기본형: `SET key token NX PX ms`

```text
SET lock:stock:1 token-A NX PX 1000
     키           값(내 표식) │  └ 1000ms 뒤 자동 삭제 (내가 죽어도 풀리게)
                              └ 키가 없을 때만 (= 아무도 안 잡았을 때만)
```

- `OK` → 락 획득. `(nil)` → 남이 쥐고 있음([Redis `SET` 문서의 Patterns](https://redis.io/docs/latest/commands/set/)).
- **만료 시간이 필수다.** 락을 쥔 서버가 죽으면 영원히 안 풀린다.

### 15-3. 사고: 만료된 뒤 남의 락을 지운다

A가 락을 잡고(만료 1초) 일을 하는데, GC 멈춤이나 느린 외부 호출로 1.6초가 걸렸다. 그 사이 락은 만료됐고 B가 새로 잡았다. A가 일을 마치고 `DEL`한다.

```text
== Redis 락 — 만료 뒤 남의 락을 지우는 사고 (SAFE=0)  [redis]
 0.02s  A │ > SET lock:stock:1 token-A NX PX 1000
 0.19s  A │ OK
 0.51s      B │ > SET lock:stock:1 token-B NX PX 1000
 0.70s      B │ (nil)
 1.21s      B │ > SET lock:stock:1 token-B NX PX 1000
 1.39s      B │ OK
 1.61s  A │ > DEL lock:stock:1
 1.80s  A │ (integer) 1
 2.01s      B │ > GET lock:stock:1
 2.20s      B │ (nil)
```

(각 명령마다 `docker compose exec`로 새로 접속하는 실습 방식이라 응답에 0.2초쯤 걸린다.)
A의 `DEL`이 **B의 락을 지웠다**(`(integer) 1`). 이제 B가 일하는 중인데 락은 비어 있고, C가 들어오면 B와 C가 동시에 일한다.

### 15-4. 해결: 내 토큰일 때만 지운다 (Lua로 한 번에)

"GET해서 내 토큰이면 DEL"을 두 명령으로 하면 그 사이에 또 바뀔 수 있다(check-then-act). Redis의 Lua 스크립트는 **원자적으로** 실행된다([Redis 스크립트 소개](https://redis.io/docs/latest/develop/programmability/eval-intro/)).

```lua
-- sql/r01_redis_lock.sh · A() · 일부 (EVAL 스크립트를 줄바꿈)
if redis.call('get', KEYS[1]) == ARGV[1] then
  return redis.call('del', KEYS[1])
else
  return 0
end
```

```text
== Redis 락 — 만료 뒤 남의 락을 지우는 사고 (SAFE=1)  [redis]
 1.61s  A │ > EVAL "if redis.call('get', KEYS[1]) == ARGV[1] then return
          │   redis.call('del', KEYS[1]) else return 0 end" 1 lock:stock:1
          │   token-A
 1.79s  A │ (integer) 0
 2.01s      B │ > GET lock:stock:1
 2.20s      B │ "token-B"
```

A의 해제는 `0`(내 락이 아니라 안 지움), B의 락은 그대로다. Redisson 같은 라이브러리의 `unlock()`이 내부에서 하는 일이 이것이다.

### 15-5. 그래도 남는 문제

토큰 비교로 "남의 락을 지우는" 사고는 막았지만, **A가 만료 후에도 일을 계속한 것** 자체는 못 막았다. B가 락을 얻은 1.4초부터 A가 해제를 시도한 1.6초까지 A와 B가 **동시에** 일했다.

- **만료 시간을 넉넉히** + 작업이 길어지면 연장([Redisson의 watchdog](https://redisson.pro/docs/data-and-services/locks-and-synchronizers/#lock)).
- 정말 정확해야 하면 **펜싱 토큰**: 락을 얻을 때마다 증가하는 번호를 받고, 실제 저장소(DB)에 쓸 때 "내 번호보다 큰 번호가 이미 썼으면 거절"한다. 결국 최종 방어선은 DB의 조건부 쓰기다([Redis 분산 락 문서](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/#disclaimer-about-consistency)도 펜싱 토큰을 권한다).
- Redis가 한 대면 그 서버가 죽을 때 락이 사라질 수 있다(복제는 [비동기](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/)).

그래서 실무 감각은 이렇다: **DB 데이터를 지키는 건 DB의 도구로**(원자적 UPDATE, FOR UPDATE, 유니크 제약, `@Version`). Redis 락은 "중복 실행을 **대부분** 막아 부하를 줄이는" 용도로 쓰고, 정확성은 DB 쪽에서 한 번 더 보장한다.

---

## 16. 실무 체크리스트

**할 수 있다** — 이 노트를 끝내면 손으로 할 수 있는 것.

- [ ] `docker compose up -d`로 DB를 띄우고 `./lab.sh sql/x01_lost_update.sh`와 `ENGINE=pg ./lab.sh sql/x01_lost_update.sh`를 돌려, 두 엔진의 최종 잔액이 왜 다른지 출력의 대기 시간 · 에러 줄로 짚는다(6-1 갱신 분실 · runbook ① 갱신 분실).
- [ ] `./lab.sh sql/m01_gap_lock.sh`와 `LEVEL="READ COMMITTED" ./lab.sh sql/m01_gap_lock.sh`의 `data_locks` 출력에서 `X`와 `X,REC_NOT_GAP`을 읽고, 어느 INSERT가 막히는지 미리 맞힌다(7-4 갭 락 · runbook ③-4 갭 락).
- [ ] `./gradlew -q txLab -Pscenario=stock`을 돌려 "안 맞음"이 나는 두 전략을 찾고, 왜 틀리는지 출력의 "판매 · 남음"으로 설명한다. `-Pthreads=8`로 바꿔 다시 본다(13절 재고 전략 · runbook ⑤ 재고 100개).
- [ ] `./gradlew -q txLab -Pscenario=pool`과 `-Ppool=6`을 돌려, 전원 실패가 시작되는 동시 요청 수를 공식 `Tn × (Cm − 1) + 1`로 먼저 계산하고 출력과 맞춰 본다(14-2 커넥션 풀 데드락 · runbook ⑥-2 풀 데드락).
- [ ] `./gradlew -q txLab -Pscenario=longtx`와 `-Pthreads=80`을 돌려, 외부 호출을 트랜잭션 안에 둔 쪽만 실패하는 이유를 "최대 사용 · 최대 대기" 열로 설명한다(14-3 긴 트랜잭션 · runbook ⑥-3 트랜잭션 안의 외부 호출).

아래는 코드를 짜거나 PR을 리뷰할 때 보는 질문이다.

**설계**

- [ ] "읽고 → 계산하고 → 쓰는" 코드를 찾았나? 동시에 두 번 실행되면 어떻게 되나?
- [ ] 단순 증감은 `UPDATE ... SET x = x - ? WHERE 조건`으로 한 문장에 끝냈나?
- [ ] "중복되면 안 되는 것"(가입 이메일, 좌석, 주문 번호)에 **유니크 제약**을 걸었나? 애플리케이션 체크만으로는 경쟁 조건에 진다.
- [ ] 여러 행을 잠근다면 **항상 같은 순서**로 잠그나?

**`@Transactional`**

- [ ] 같은 클래스 안에서 `this.메서드()`로 부르고 있지 않나? `private` 메서드에 붙이지 않았나? `final` 메서드에 붙였다면 필드를 쓰는 순간 NPE다
- [ ] 체크 예외를 던지는 메서드에 `rollbackFor`를 줬나?
- [ ] 트랜잭션 안에서 예외를 catch해서 삼키고 있지 않나?
- [ ] `synchronized`를 `@Transactional` 메서드에 붙이지 않았나?
- [ ] 안쪽 실패를 바깥에서 catch해서 살리려는 코드라면 전파가 REQUIRES_NEW인가? (REQUIRED면 UnexpectedRollbackException)

**커넥션 · 길이**

- [ ] 트랜잭션 안에 외부 API 호출 · 파일 I/O · 메일 발송이 없나?
- [ ] REQUIRES_NEW로 한 스레드가 커넥션 2개를 쥐는 경로가 있나? 동시 요청 수 × 2 > 풀 크기가 될 수 있나?
- [ ] MySQL에서 `@GeneratedValue`를 전략 없이(AUTO) 쓰고 있지 않나? 테이블 시퀀스가 커넥션을 하나 더 쓴다. 보통 `IDENTITY`
- [ ] 메일 · 메시지 발송은 `@TransactionalEventListener(AFTER_COMMIT)` 또는 아웃박스로 했나? AFTER_COMMIT은 죽으면 잃어도 되는 것에만 쓰고, 잃으면 안 되는 메시지는 아웃박스로 ([두 번 쓰기 노트 3-4절](../dual-write/concept.md#3-4-결과-읽기): `kill -9` 60번에 AFTER_COMMIT 유실 12번, 아웃박스 0번)
- [ ] HikariCP `connection-timeout`, DB 락 대기 타임아웃, 외부 호출 타임아웃을 각각 알고 있나?

**DB별**

- [ ] MySQL: UPDATE · DELETE의 WHERE 조건에 인덱스가 있나? (없으면 훑은 행 전부 잠김)
- [ ] MySQL: RR의 갭 락 때문에 INSERT 대기 · 데드락이 잦다면 RC를 검토했나?
- [ ] PostgreSQL: RR · SERIALIZABLE을 쓴다면 직렬화 실패(40001)를 **재시도**하나?
- [ ] 데드락(1213 / 40P01)을 재시도 가능한 에러로 다루나?

**검증**

- [ ] 동시 요청 테스트(스레드 수십 개 + `CountDownLatch`)로 확인했나? 요청 1건짜리 테스트는 아무것도 증명하지 않는다.

---

## 17. 핵심 정리

| 질문                                   | 답                                                                              |
| -------------------------------------- | ------------------------------------------------------------------------------- |
| 트랜잭션이 보장하는 것은?              | ACID. 개발자가 신경 쓸 건 주로 I(격리성)                                        |
| 가장 흔한 동시성 버그는?               | 갱신 분실 — 읽고 · 계산하고 · 쓰기. JPA 변경 감지가 이 모양이다                 |
| MySQL 기본(RR)이면 갱신 분실이 막히나? | **아니다.** UPDATE는 최신 값을 읽고 덮어쓴다 (실측 최종 80)                     |
| PostgreSQL RR은?                       | 막는다. 대신 `could not serialize` 에러 → 재시도는 앱 몫                        |
| 쓰기 왜곡은?                           | 두 DB 모두 RR로는 못 막는다. SERIALIZABLE · 명시적 락 · 제약으로                |
| MySQL에서 10~20을 FOR UPDATE 하면?     | RR이면 갭 · 넥스트키 락으로 15 · 25 · 35까지 막혔다. RC면 행만 잠근다           |
| 1205(락 대기 타임아웃) 후 커밋하면?    | 그 문장만 취소됐을 뿐 앞 문장은 커밋된다                                        |
| `@Transactional`의 정체는?             | 프록시. 커넥션을 ThreadLocal에 묶고 BEGIN/COMMIT/ROLLBACK                       |
| 자기 호출하면?                         | 프록시를 안 거쳐서 트랜잭션이 없다                                              |
| 체크 예외가 나면?                      | 커밋된다. `rollbackFor` 필요                                                    |
| 안쪽 REQUIRED 실패를 바깥이 catch하면? | rollback-only → UnexpectedRollbackException, 전부 롤백                          |
| REQUIRES_NEW의 비용은?                 | 커넥션 하나 더. 동시 요청이 풀 크기에 닿으면 풀 데드락 (실측 9개 OK, 10개 전멸) |
| 재고 차감은 무엇으로?                  | 단순하면 원자적 UPDATE, 몰리면 FOR UPDATE, 드물면 @Version                      |
| `synchronized` + `@Transactional`은?   | 틀린다. 락이 커밋보다 먼저 풀린다 (실측 50개에 98건)                            |
| 트랜잭션 안의 외부 호출은?             | 커넥션을 쥔 채 기다린다. 밖으로 빼면 3.0초 → 0.5초, 실패 20건 → 0건             |
| 커밋 후에만 할 일은?                   | `@TransactionalEventListener(AFTER_COMMIT)`                                     |
| Redis 락을 해제할 때는?                | 토큰 비교 + 삭제를 Lua로 원자적으로. 그래도 정확성의 마지막 방어선은 DB         |

---

## 더 보기

**이전 / 다음** (줄기 순서)

- 이전 노트 → [관측 비용](../observability/concept.md) — 요청 처리 줄기의 끝. 데이터 정합성 줄기는 이 노트에서 시작한다. 1년 차 추천 경로에서는 [Spring 기초](../spring-fundamentals/concept.md) 다음이다
- 다음 노트 → └ 실무 [실패 신호](../failure-signals/concept.md) · [커밋은 무엇을 기다리나](../commit/concept.md) — 8 ~ 10절(프록시 · 롤백 규칙 · 전파)과 커밋 한 번의 비용이 실제 코드에서 터지는 장면. 1년 차 범위 안이니 이 노트를 끝낸 뒤 이어서 본다. 줄기의 다음 기본 노트는 [JPA 성능](../jpa/concept.md)
- 추천 경로로 이어 가면: [JPA 성능](../jpa/concept.md) — 트랜잭션에 묶인 영속성 컨텍스트가 SQL을 언제 · 몇 번 보내는지, OSIV가 커넥션을 쥐는 이유

용어가 헷갈리면 [용어집](../basics/glossary.md)을 본다. 아래는 **지금은 건너뛰어도 되는 것**이다. 이런 일이 생기면 그때 펼친다.

| 지금은 건너뛰어도 되는 것                                                                                                                                                                                                        | 언제 볼까                                                               |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------- |
| [실패 신호](../failure-signals/concept.md) — 반쪽 커밋 · 바깥 catch · 반복문 중간 실패 · mapper 반환값 (MyBatis)                                                                                                                 | 실패를 예외 대신 `false` · 0으로 알리는 서비스들을 묶을 때              |
| [두 번 쓰기와 중복](../dual-write/concept.md) — 아웃박스 · 멱등 키 · 요청을 건너는 `@Version`                                                                                                                                    | 트랜잭션 밖(브로커 · 외부 API)에도 같이 써야 할 때                      |
| [복제 지연](../replication/concept.md) — `readOnly` 라우팅이 실제로 어디로 가는지, 방금 쓴 걸 못 읽는 문제                                                                                                                       | 읽기를 레플리카로 보내기 시작할 때                                      |
| MySQL 8.0 Reference Manual — ["InnoDB Locking"](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking.html), ["Locks Set by Different SQL Statements in InnoDB"](https://dev.mysql.com/doc/refman/8.0/en/innodb-locks-set.html) | 7절보다 락을 더 깊게 봐야 할 때. 운영 로그에 `Deadlock found`가 잦을 때 |
| PostgreSQL Documentation — ["Transaction Isolation"](https://www.postgresql.org/docs/16/transaction-iso.html) (13.2절)                                                                                                           | PostgreSQL에서 RR · SERIALIZABLE을 쓰게 될 때                           |
| Berenson 외, ["A Critique of ANSI SQL Isolation Levels"](https://arxiv.org/abs/cs/0701157) (1995) — 갱신 분실 · 쓰기 왜곡 · 스냅숏 격리를 정의한 논문                                                                            | 4-2절의 "표준 표의 빈틈"을 원문으로 확인하고 싶을 때                    |
| HikariCP Wiki — ["About Pool Sizing"](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing) (풀 데드락 공식의 출처)                                                                                                | 운영 서버의 풀 크기를 정해야 할 때                                      |

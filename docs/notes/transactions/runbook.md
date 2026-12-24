# 트랜잭션 · 동시성 — 직접 돌려 보기

[concept.md](concept.md)에 나온 숫자를 내 터미널에서 다시 만들어 보는 절차다. 아래 출력은 전부 이 환경에서 실제로 돌려 받은 것을 그대로 붙였다.
타이밍이 들어간 실험이라 초 단위 숫자는 조금씩 다르게 나온다. **어떤 문장이 기다렸나, 최종 값이 얼마인가**가 같으면 된다.

> 측정 환경: MacBook Pro 2018 (Intel i5-8259U) · macOS 15 · OrbStack · MySQL 8.0.46 · PostgreSQL 16.14 · Redis 7.4.9 · Spring Boot 3.5.15 · H2 2.3.232 · JDK 21.

## 목차

<!-- GitHub 앵커는 ①② 같은 원문자를 뺀다. markdownlint 의 앵커 규칙과 달라서 이 목차만 검사를 끈다. -->
<!-- markdownlint-disable MD051 -->

- [준비 — DB 세 개 띄우기](#준비--db-세-개-띄우기)
- [lab.sh 출력 읽는 법](#labsh-출력-읽는-법)
- [① 갱신 분실 — MySQL vs PostgreSQL](#-갱신-분실--mysql-vs-postgresql)
- [② 이상 현상 — 더티 리드, 반복 불가능한 읽기, 팬텀, 쓰기 왜곡](#-이상-현상--더티-리드-반복-불가능한-읽기-팬텀-쓰기-왜곡)
- [③ 락 — FOR UPDATE, 타임아웃, 데드락, 갭 락, 인덱스, SKIP LOCKED](#-락--for-update-타임아웃-데드락-갭-락-인덱스-skip-locked)
- [④ Spring @Transactional — 프록시, 롤백, 전파, readOnly, 이벤트](#-spring-transactional--프록시-롤백-전파-readonly-이벤트)
- [⑤ 재고 100개, 여섯 가지 전략](#-재고-100개-여섯-가지-전략)
- [⑥ 커넥션 풀 — 언제 잡나, 풀 데드락, 긴 트랜잭션](#-커넥션-풀--언제-잡나-풀-데드락-긴-트랜잭션)
- [⑦ Redis 분산 락](#-redis-분산-락)
- [⑧ 같은 Spring 실험을 MySQL로](#-같은-spring-실험을-mysql로)
- [더 해 볼 것](#더-해-볼-것)
- [정리 — 끄고 지우기](#정리--끄고-지우기)

<!-- markdownlint-enable MD051 -->

---

## 준비 — DB 세 개 띄우기

①~③과 ⑦은 Docker로 띄운 MySQL · PostgreSQL · Redis를 쓴다. ④~⑥(Spring)은 H2 인메모리라 Docker가 필요 없다.
아래 명령은 전부 **이 폴더**(`docs/notes/transactions/`)에서 실행한다. fish와 zsh 모두에서 그대로 동작한다.

```bash
cd docs/notes/transactions
```

```bash
docker compose up -d
```

처음에는 이미지 세 개(`mysql:8.0` 약 800MB, `postgres:16-alpine`, `redis:7-alpine`)를 받는다. 포트는 다른 프로젝트와 겹치지 않게 바꿔 두었다.

| 서비스     | 컨테이너      | 내 맥 포트 → 컨테이너 | 계정 · 비밀번호 · DB     |
| ---------- | ------------- | --------------------- | ------------------------ |
| MySQL 8.0  | `tx-mysql`    | 3308 → 3306           | `root` / `tx` / `tx`     |
| PostgreSQL | `tx-postgres` | 5433 → 5432           | `postgres` / `tx` / `tx` |
| Redis 7    | `tx-redis`    | 6380 → 6379           | —                        |

(로컬 실습 전용 비밀번호다.) MySQL은 처음 초기화에 20~30초 걸린다. 준비됐는지:

```bash
docker compose exec mysql mysqladmin ping -uroot -ptx
```

`mysqld is alive`가 나오면 된다. 직접 SQL을 쳐 보고 싶으면 대화형 클라이언트를 연다.

```bash
./db.sh mysql
```

```bash
./db.sh pg
```

```bash
./db.sh redis
```

MySQL 설정(`my.cnf`)에서 실습을 위해 바꾼 것: `performance_schema=ON`(잠금을 들여다보려고), `innodb_lock_wait_timeout=10`(기본 50초는 너무 길어서), `innodb_print_all_deadlocks=ON`, `max_connections=30`.

---

## lab.sh 출력 읽는 법

동시성 실험은 **두 세션이 정해진 시각에** SQL을 보내야 재현된다. 터미널 두 개를 열고 손으로 번갈아 치면 타이밍이 매번 달라서, 시나리오 파일에 시간표를 적어 두고 `lab.sh`가 두 세션을 동시에 돌리게 했다.

```bash
./lab.sh sql/x01_lost_update.sh
```

시나리오 파일(`sql/*.sh`)은 이렇게 생겼다.

```bash
A() {
  begin REPEATABLE READ        # 격리 수준 정하고 BEGIN (엔진별 문법 감춤)
  q "SELECT balance FROM account WHERE id = 1;"
  at 1                         # 시작 후 1초가 될 때까지 기다렸다가
  q "UPDATE account SET balance = 90 WHERE id = 1;"
  at 2
  q "COMMIT;"
}
B() {
  at 0.5
  ...
}
```

출력 한 줄은 `시작부터 지난 초  세션 │ 내용`이다. 세션 B는 들여 써서 구분했다.

```text
2.01s      B │ UPDATE account SET balance = 80 WHERE id = 1
2.01s      B │ Query OK, 1 row affected (0.51 sec)
```

- **MySQL**은 문장이 **끝난 뒤에** 문장과 결과를 함께 찍는다. 그래서 줄 앞의 시각 = 끝난 시각, `(0.51 sec)` = 걸린 시간이다. 위 줄은 "1.5초에 보낸 UPDATE가 0.51초 기다렸다가 2.01초에 끝났다"는 뜻이다.
- **psql**은 문장을 **보낼 때** 찍고 결과는 끝난 뒤에 찍는다. 문장 줄과 결과 줄 사이의 시간 차이가 기다린 시간이다.
- 80칸이 넘는 줄은 접어서 다음 줄의 `│` 뒤에 이어 쓴다. 표 테두리 · `Rows matched` 같은 잡음 줄은 뺐다.

시나리오 파일 이름: `x*` = MySQL · PostgreSQL 둘 다(`ENGINE=pg`로 바꿈), `m*` = MySQL 전용, `r*` = Redis.

---

## ① 갱신 분실 — MySQL vs PostgreSQL

**시나리오**: 잔액 100. A와 B가 REPEATABLE READ에서 둘 다 100을 읽는다. A는 1초에 90(=100-10)을, B는 1.5초에 80(=100-20)을 쓴다. A는 2초에 커밋.

**먼저 예측해 보기**: 최종 잔액은? (정답: 70이어야 한다.)

```bash
./lab.sh sql/x01_lost_update.sh
```

```text
== 갱신 손실 — 둘 다 100을 읽고 각자 -10, -20  [mysql]
 0.22s  A │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.22s  A │ BEGIN
 0.22s  A │ SELECT balance FROM account WHERE id = 1
 0.22s  A │ | balance |
 0.22s  A │ |     100 |
 0.22s  A │ 1 row in set (0.00 sec)
 0.51s      B │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.51s      B │ BEGIN
 0.51s      B │ SELECT balance FROM account WHERE id = 1
 0.51s      B │ | balance |
 0.51s      B │ |     100 |
 0.51s      B │ 1 row in set (0.00 sec)
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1
 1.01s  A │ Query OK, 1 row affected (0.00 sec)
 2.01s      B │ UPDATE account SET balance = 80 WHERE id = 1
 2.01s      B │ Query OK, 1 row affected (0.51 sec)
 2.02s  A │ COMMIT
 2.02s      B │ COMMIT
 3.51s  A │ SELECT balance AS final FROM account WHERE id = 1
 3.51s  A │ | final |
 3.51s  A │ |    80 |
 3.52s  A │ 1 row in set (0.00 sec)
```

- B의 UPDATE는 A가 쥔 행 락 때문에 0.51초 기다렸다(1.5초에 보내서 2.01초에 끝남).
- 기다린 뒤에도 B는 자기가 계산한 **80을 그대로 덮어썼다.** 최종 80. A의 -10이 사라졌다.

```bash
ENGINE=pg ./lab.sh sql/x01_lost_update.sh
```

```text
== 갱신 손실 — 둘 다 100을 읽고 각자 -10, -20  [pg]
 0.21s  A │ BEGIN ISOLATION LEVEL REPEATABLE READ;
 0.21s  A │ BEGIN
 0.21s  A │ SELECT balance FROM account WHERE id = 1;
 0.21s  A │  balance 
 0.21s  A │      100
 0.21s  A │ (1 row)
 0.51s      B │ BEGIN ISOLATION LEVEL REPEATABLE READ;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT balance FROM account WHERE id = 1;
 0.52s      B │  balance 
 0.52s      B │      100
 0.52s      B │ (1 row)
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1;
 1.01s  A │ UPDATE 1
 1.51s      B │ UPDATE account SET balance = 80 WHERE id = 1;
 2.01s  A │ COMMIT;
 2.01s  A │ COMMIT
 2.01s      B │ ERROR:  could not serialize access due to concurrent update
 2.01s      B │ COMMIT;
 2.01s      B │ ROLLBACK
 3.51s  A │ SELECT balance AS final FROM account WHERE id = 1;
 3.51s  A │  final 
 3.51s  A │     90
 3.51s  A │ (1 row)
```

- B의 UPDATE(1.51초)는 결과 없이 기다리다가, A가 커밋한 2.01초에 **에러**를 받았다.
- 최종 90. 데이터는 맞지만, B의 출금을 **다시 시도**하는 건 애플리케이션이 해야 한다.

→ [concept 6-1](concept.md#6-1-갱신-분실--repeatable-read인데-사라진다-mysql)

---

## ② 이상 현상 — 더티 리드, 반복 불가능한 읽기, 팬텀, 쓰기 왜곡

### ②-1. 더티 리드 (A가 READ UNCOMMITTED)

B가 잔액을 0으로 바꾸고 커밋하지 않은 채로 있다가 1.5초에 롤백한다. A는 그 사이(1초)와 롤백 뒤(2초)에 읽는다.

```bash
./lab.sh sql/x02_dirty_read.sh
```

```text
== 더티 리드 — 커밋 전 값이 보이나 (READ UNCOMMITTED)  [mysql]
 0.20s  A │ SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED
 0.20s  A │ BEGIN
 0.51s      B │ BEGIN
 0.51s      B │ UPDATE account SET balance = 0 WHERE id = 1
 0.51s      B │ Query OK, 1 row affected (0.00 sec)
 1.01s  A │ SELECT balance AS during_b FROM account WHERE id = 1
 1.02s  A │ | during_b |
 1.02s  A │ |        0 |
 1.02s  A │ 1 row in set (0.00 sec)
 1.54s      B │ ROLLBACK
 2.03s  A │ SELECT balance AS after_rollback FROM account WHERE id = 1
 2.03s  A │ | after_rollback |
 2.03s  A │ |            100 |
 2.03s  A │ 1 row in set (0.02 sec)
 2.03s  A │ COMMIT
```

A가 1초에 본 `0`은 결국 롤백된, 존재한 적 없는 값이다.

```bash
ENGINE=pg ./lab.sh sql/x02_dirty_read.sh
```

```text
== 더티 리드 — 커밋 전 값이 보이나 (READ UNCOMMITTED)  [pg]
 0.22s  A │ BEGIN ISOLATION LEVEL READ UNCOMMITTED;
 0.22s  A │ BEGIN
 0.51s      B │ BEGIN;
 0.51s      B │ BEGIN
 0.51s      B │ UPDATE account SET balance = 0 WHERE id = 1;
 0.51s      B │ UPDATE 1
 1.01s  A │ SELECT balance AS during_b FROM account WHERE id = 1;
 1.01s  A │  during_b 
 1.01s  A │       100
 1.01s  A │ (1 row)
 1.51s      B │ ROLLBACK;
 1.51s      B │ ROLLBACK
 2.01s  A │ SELECT balance AS after_rollback FROM account WHERE id = 1;
 2.01s  A │  after_rollback 
 2.01s  A │             100
 2.01s  A │ (1 row)
 2.01s  A │ COMMIT;
 2.01s  A │ COMMIT
```

PostgreSQL은 READ UNCOMMITTED를 받아 주지만 READ COMMITTED처럼 동작한다. 100만 보인다.

### ②-2. 반복 불가능한 읽기 — RC vs RR

A가 0.2초와 1.5초에 같은 행을 읽는다. 그 사이 0.5초에 B가 50으로 바꾸고 커밋(autocommit)한다.

```bash
./lab.sh sql/x03_non_repeatable.sh
```

```text
== 반복 불가능한 읽기 — 두 번 읽는 사이 커밋 (READ COMMITTED)  [mysql]
 0.22s  A │ SET TRANSACTION ISOLATION LEVEL READ COMMITTED
 0.22s  A │ BEGIN
 0.22s  A │ SELECT balance AS first_read FROM account WHERE id = 1
 0.22s  A │ | first_read |
 0.22s  A │ |        100 |
 0.22s  A │ 1 row in set (0.00 sec)
 0.51s      B │ UPDATE account SET balance = 50 WHERE id = 1
 0.51s      B │ Query OK, 1 row affected (0.00 sec)
 1.52s  A │ SELECT balance AS second_read FROM account WHERE id = 1
 1.52s  A │ | second_read |
 1.52s  A │ |          50 |
 1.52s  A │ 1 row in set (0.00 sec)
 1.52s  A │ COMMIT
```

격리 수준을 REPEATABLE READ로 바꿔서:

```bash
LEVEL="REPEATABLE READ" ./lab.sh sql/x03_non_repeatable.sh
```

```text
== 반복 불가능한 읽기 — 두 번 읽는 사이 커밋 (REPEATABLE READ)  [mysql]
 0.25s  A │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.25s  A │ BEGIN
 0.25s  A │ SELECT balance AS first_read FROM account WHERE id = 1
 0.25s  A │ | first_read |
 0.25s  A │ |        100 |
 0.25s  A │ 1 row in set (0.00 sec)
 0.51s      B │ UPDATE account SET balance = 50 WHERE id = 1
 0.51s      B │ Query OK, 1 row affected (0.01 sec)
 1.52s  A │ SELECT balance AS second_read FROM account WHERE id = 1
 1.52s  A │ | second_read |
 1.52s  A │ |         100 |
 1.52s  A │ 1 row in set (0.00 sec)
 1.52s  A │ COMMIT
```

RC는 문장마다 새 스냅숏(100 → 50), RR은 트랜잭션 내내 같은 스냅숏(100 → 100). PostgreSQL도 RC에서 100 → 50으로 같다(`ENGINE=pg`).

### ②-3. 팬텀 + UPDATE — MySQL만의 모양

주문 1 · 2가 `NEW`다. A(RR)가 NEW를 세고, B가 3번 NEW를 넣고 커밋한 뒤, A가 다시 세고 NEW를 전부 SENT로 바꾼다.

```bash
./lab.sh sql/x04_phantom_update.sh
```

```text
== 팬텀 — 스냅숏에 없는 행을 UPDATE 가 건드리나 (REPEATABLE READ)  [mysql]
 0.22s  A │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.22s  A │ BEGIN
 0.22s  A │ SELECT count(*) AS new_orders FROM orders WHERE status = 'NEW'
 0.22s  A │ | new_orders |
 0.22s  A │ |          2 |
 0.22s  A │ 1 row in set (0.00 sec)
 0.53s      B │ INSERT INTO orders VALUES (3, 'NEW')
 0.53s      B │ Query OK, 1 row affected (0.02 sec)
 1.52s  A │ SELECT count(*) AS new_orders_again FROM orders
          │   WHERE status = 'NEW'
 1.52s  A │ | new_orders_again |
 1.52s  A │ |                2 |
 1.52s  A │ 1 row in set (0.00 sec)
 1.52s  A │ UPDATE orders SET status = 'SENT' WHERE status = 'NEW'
 1.52s  A │ Query OK, 3 rows affected (0.00 sec)
 1.52s  A │ SELECT id, status FROM orders ORDER BY id
 1.52s  A │ | id | status |
 1.52s  A │ |  1 | SENT   |
 1.52s  A │ |  2 | SENT   |
 1.52s  A │ |  3 | SENT   |
 1.52s  A │ 3 rows in set (0.00 sec)
 1.52s  A │ COMMIT
```

다시 센 값은 2(스냅숏 읽기)인데 **UPDATE는 3건**(현재 읽기)이고, 마지막 SELECT에 3번이 나타났다.

```bash
ENGINE=pg ./lab.sh sql/x04_phantom_update.sh
```

```text
== 팬텀 — 스냅숏에 없는 행을 UPDATE 가 건드리나 (REPEATABLE READ)  [pg]
 0.22s  A │ BEGIN ISOLATION LEVEL REPEATABLE READ;
 0.22s  A │ BEGIN
 0.22s  A │ SELECT count(*) AS new_orders FROM orders WHERE status = 'NEW';
 0.22s  A │  new_orders 
 0.22s  A │           2
 0.22s  A │ (1 row)
 0.51s      B │ INSERT INTO orders VALUES (3, 'NEW');
 0.52s      B │ INSERT 0 1
 1.52s  A │ SELECT count(*) AS new_orders_again FROM orders WHERE status =
          │   'NEW';
 1.52s  A │  new_orders_again 
 1.52s  A │                 2
 1.52s  A │ (1 row)
 1.52s  A │ UPDATE orders SET status = 'SENT' WHERE status = 'NEW';
 1.52s  A │ UPDATE 2
 1.52s  A │ SELECT id, status FROM orders ORDER BY id;
 1.52s  A │  id | status 
 1.52s  A │   1 | SENT
 1.52s  A │   2 | SENT
 1.52s  A │ (2 rows)
 1.52s  A │ COMMIT;
 1.55s  A │ COMMIT
```

PostgreSQL은 `UPDATE 2` — 스냅숏에 없는 행은 건드리지 않는다.

### ②-4. 쓰기 왜곡 — 당직 의사 두 명

alice · bob이 당직. A(alice)와 B(bob)가 각자 "2명이니 나 빠져도 된다"고 확인하고 자기 행만 바꾼다.

```bash
./lab.sh sql/x05_write_skew.sh
```

```text
== 쓰기 왜곡 — 당직 2명이 동시에 빠지기 (REPEATABLE READ)  [mysql]
 0.22s  A │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.22s  A │ BEGIN
 0.22s  A │ SELECT count(*) AS on_call FROM doctors WHERE on_call
 0.22s  A │ | on_call |
 0.22s  A │ |       2 |
 0.22s  A │ 1 row in set (0.00 sec)
 0.51s      B │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.51s      B │ BEGIN
 0.51s      B │ SELECT count(*) AS on_call FROM doctors WHERE on_call
 0.51s      B │ | on_call |
 0.51s      B │ |       2 |
 0.51s      B │ 1 row in set (0.00 sec)
 1.01s  A │ UPDATE doctors SET on_call = false WHERE name = 'alice'
 1.01s  A │ Query OK, 1 row affected (0.00 sec)
 1.51s      B │ UPDATE doctors SET on_call = false WHERE name = 'bob'
 1.51s      B │ Query OK, 1 row affected (0.00 sec)
 2.04s  A │ COMMIT
 2.52s      B │ COMMIT
 3.52s  A │ SELECT * FROM doctors ORDER BY name
 3.52s  A │ | name  | on_call |
 3.52s  A │ | alice |       0 |
 3.52s  A │ | bob   |       0 |
 3.52s  A │ 2 rows in set (0.00 sec)
```

```bash
ENGINE=pg ./lab.sh sql/x05_write_skew.sh
```

```text
== 쓰기 왜곡 — 당직 2명이 동시에 빠지기 (REPEATABLE READ)  [pg]
 0.21s  A │ BEGIN ISOLATION LEVEL REPEATABLE READ;
 0.21s  A │ BEGIN
 0.21s  A │ SELECT count(*) AS on_call FROM doctors WHERE on_call;
 0.21s  A │  on_call 
 0.21s  A │        2
 0.21s  A │ (1 row)
 0.51s      B │ BEGIN ISOLATION LEVEL REPEATABLE READ;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT count(*) AS on_call FROM doctors WHERE on_call;
 0.51s      B │  on_call 
 0.51s      B │        2
 0.51s      B │ (1 row)
 1.01s  A │ UPDATE doctors SET on_call = false WHERE name = 'alice';
 1.02s  A │ UPDATE 1
 1.51s      B │ UPDATE doctors SET on_call = false WHERE name = 'bob';
 1.51s      B │ UPDATE 1
 2.00s  A │ COMMIT;
 2.01s  A │ COMMIT
 2.51s      B │ COMMIT;
 2.54s      B │ COMMIT
 3.52s  A │ SELECT * FROM doctors ORDER BY name;
 3.52s  A │  name  | on_call 
 3.52s  A │  alice | f
 3.52s  A │  bob   | f
 3.52s  A │ (2 rows)
```

두 엔진 모두 **당직 0명**. 서로 다른 행을 고쳤으니 행 락이 부딪히지 않았다. 이번엔 SERIALIZABLE로.

```bash
LEVEL=SERIALIZABLE ./lab.sh sql/x05_write_skew.sh
```

```text
== 쓰기 왜곡 — 당직 2명이 동시에 빠지기 (SERIALIZABLE)  [mysql]
 0.21s  A │ SET TRANSACTION ISOLATION LEVEL SERIALIZABLE
 0.21s  A │ BEGIN
 0.21s  A │ SELECT count(*) AS on_call FROM doctors WHERE on_call
 0.21s  A │ | on_call |
 0.21s  A │ |       2 |
 0.21s  A │ 1 row in set (0.00 sec)
 0.51s      B │ SET TRANSACTION ISOLATION LEVEL SERIALIZABLE
 0.51s      B │ BEGIN
 0.51s      B │ SELECT count(*) AS on_call FROM doctors WHERE on_call
 0.51s      B │ | on_call |
 0.51s      B │ |       2 |
 0.51s      B │ 1 row in set (0.00 sec)
 1.52s  A │ UPDATE doctors SET on_call = false WHERE name = 'alice'
 1.52s      B │ UPDATE doctors SET on_call = false WHERE name = 'bob'
 1.52s  A │ Query OK, 1 row affected (0.51 sec)
 1.52s      B │ ERROR 1213 (40001) at line 4: Deadlock found when trying to get
              │   lock; try restarting transaction
 2.01s  A │ COMMIT
 2.51s      B │ COMMIT
 3.51s  A │ SELECT * FROM doctors ORDER BY name
 3.51s  A │ | name  | on_call |
 3.51s  A │ | alice |       0 |
 3.51s  A │ | bob   |       1 |
 3.51s  A │ 2 rows in set (0.00 sec)
```

MySQL SERIALIZABLE은 일반 SELECT에도 공유(S) 락을 건다. A · B 모두 두 행에 S 락을 쥔 채 서로 X 락을 원하니 데드락 → B 롤백. A의 UPDATE는 B가 죽을 때까지 0.51초 기다렸다. 결과 당직 1명(bob).

```bash
LEVEL=SERIALIZABLE ENGINE=pg ./lab.sh sql/x05_write_skew.sh
```

```text
== 쓰기 왜곡 — 당직 2명이 동시에 빠지기 (SERIALIZABLE)  [pg]
 0.20s  A │ BEGIN ISOLATION LEVEL SERIALIZABLE;
 0.20s  A │ BEGIN
 0.20s  A │ SELECT count(*) AS on_call FROM doctors WHERE on_call;
 0.21s  A │  on_call 
 0.21s  A │        2
 0.21s  A │ (1 row)
 0.51s      B │ BEGIN ISOLATION LEVEL SERIALIZABLE;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT count(*) AS on_call FROM doctors WHERE on_call;
 0.51s      B │  on_call 
 0.51s      B │        2
 0.51s      B │ (1 row)
 1.01s  A │ UPDATE doctors SET on_call = false WHERE name = 'alice';
 1.01s  A │ UPDATE 1
 1.51s      B │ UPDATE doctors SET on_call = false WHERE name = 'bob';
 1.52s      B │ UPDATE 1
 2.01s  A │ COMMIT;
 2.01s  A │ COMMIT
 2.51s      B │ COMMIT;
 2.51s      B │ ERROR:  could not serialize access due to read/write
              │   dependencies among transactions
 2.51s      B │ DETAIL:  Reason code: Canceled on identification as a pivot,
              │   during commit attempt.
 2.51s      B │ HINT:  The transaction might succeed if retried.
 3.52s  A │ SELECT * FROM doctors ORDER BY name;
 3.52s  A │  name  | on_call 
 3.52s  A │  alice | f
 3.52s  A │  bob   | t
 3.52s  A │ (2 rows)
```

PostgreSQL은 UPDATE까지 둘 다 **기다림 없이** 성공했다. 그리고 B의 **COMMIT**에서 직렬화 실패(SSI). 락이 아니라 읽기 · 쓰기 의존 관계를 추적해서 잡았다.

→ [concept 6-5](concept.md#6-5-쓰기-왜곡--rr로는-둘-다-못-막는다)

---

## ③ 락 — FOR UPDATE, 타임아웃, 데드락, 갭 락, 인덱스, SKIP LOCKED

### ③-1. SELECT ... FOR UPDATE로 갱신 분실 막기

①과 같은 이체를 읽을 때부터 잠가서 한다. B는 `balance = balance - 20`으로 쓴다.

```bash
./lab.sh sql/x06_for_update.sh
```

```text
== SELECT FOR UPDATE — 읽는 순간 잠가서 갱신 손실 막기  [mysql]
 0.22s  A │ BEGIN
 0.22s  A │ SELECT balance FROM account WHERE id = 1 FOR UPDATE
 0.22s  A │ | balance |
 0.22s  A │ |     100 |
 0.22s  A │ 1 row in set (0.00 sec)
 0.51s      B │ BEGIN
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1
 1.01s  A │ Query OK, 1 row affected (0.00 sec)
 2.01s      B │ SELECT balance FROM account WHERE id = 1 FOR UPDATE
 2.01s      B │ | balance |
 2.01s      B │ |      90 |
 2.01s      B │ 1 row in set (1.49 sec)
 2.01s      B │ UPDATE account SET balance = balance - 20 WHERE id = 1
 2.01s      B │ Query OK, 1 row affected (0.01 sec)
 2.01s  A │ COMMIT
 2.02s      B │ COMMIT
 3.01s  A │ SELECT balance AS final FROM account WHERE id = 1
 3.01s  A │ | final |
 3.01s  A │ |    70 |
 3.01s  A │ 1 row in set (0.00 sec)
```

B의 `FOR UPDATE`는 0.5초에 보냈지만 A가 커밋할 때까지 1.49초 기다렸고, **커밋된 최신 값 90**을 읽었다. 최종 70. 정확하다.

```bash
ENGINE=pg ./lab.sh sql/x06_for_update.sh
```

```text
== SELECT FOR UPDATE — 읽는 순간 잠가서 갱신 손실 막기  [pg]
 0.21s  A │ BEGIN;
 0.21s  A │ BEGIN
 0.21s  A │ SELECT balance FROM account WHERE id = 1 FOR UPDATE;
 0.21s  A │  balance 
 0.21s  A │      100
 0.21s  A │ (1 row)
 0.51s      B │ BEGIN;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT balance FROM account WHERE id = 1 FOR UPDATE;
 1.01s  A │ UPDATE account SET balance = 90 WHERE id = 1;
 1.01s  A │ UPDATE 1
 2.01s  A │ COMMIT;
 2.03s  A │ COMMIT
 2.04s      B │  balance 
 2.04s      B │       90
 2.04s      B │ (1 row)
 2.04s      B │ UPDATE account SET balance = balance - 20 WHERE id = 1;
 2.04s      B │ UPDATE 1
 2.04s      B │ COMMIT;
 2.04s      B │ COMMIT
 3.01s  A │ SELECT balance AS final FROM account WHERE id = 1;
 3.01s  A │  final 
 3.01s  A │     70
 3.01s  A │ (1 row)
```

psql은 문장을 보낼 때 찍으니, B의 `FOR UPDATE`(0.51초)와 그 결과(2.01초) 사이가 기다린 시간이다.

### ③-2. 잠금 대기 타임아웃 1205 — 문장만 롤백된다 (MySQL)

A가 1번 행을 잠그고 3초 뒤 롤백한다. B는 타임아웃을 1초로 줄이고, ① 2번에 +10 ② 1번에 -10(막힘) ③ COMMIT.

```bash
./lab.sh sql/m03_lock_timeout.sh
```

```text
== 잠금 대기 타임아웃 — 1205 뒤 COMMIT 하면 앞 문장은 남는다  [mysql]
 0.22s  A │ BEGIN
 0.22s  A │ UPDATE account SET balance = balance - 10 WHERE id = 1
 0.22s  A │ Query OK, 1 row affected (0.00 sec)
 0.51s      B │ SET SESSION innodb_lock_wait_timeout = 1
 0.51s      B │ BEGIN
 0.52s      B │ UPDATE account SET balance = balance + 10 WHERE id = 2
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
 1.51s      B │ UPDATE account SET balance = balance - 10 WHERE id = 1
 1.51s      B │ ERROR 1205 (HY000) at line 4: Lock wait timeout exceeded; try
              │   restarting transaction
 1.54s      B │ COMMIT
 3.04s  A │ ROLLBACK
 3.51s  A │ SELECT * FROM account ORDER BY id
 3.51s  A │ | id | balance |
 3.51s  A │ |  1 |     100 |
 3.51s  A │ |  2 |     110 |
 3.51s  A │ 2 rows in set (0.00 sec)
```

B의 ②는 1초 기다리다 1205. 그런데 B가 그대로 COMMIT하니 **①(2번 +10)은 커밋됐다.** 최종 2번 = 110. 입금만 되고 출금은 안 된 이체다.

```bash
docker compose exec -T -e MYSQL_PWD=tx mysql mysql -uroot -e \
  'SELECT @@innodb_rollback_on_timeout, @@innodb_deadlock_detect'
```

```text
@@innodb_rollback_on_timeout  @@innodb_deadlock_detect
0                             1
```

`innodb_rollback_on_timeout = 0`(OFF, 기본값)이면 타임아웃 난 **문장만** 취소한다. `innodb_deadlock_detect = 1`은 데드락을 즉시 감지한다는 뜻이다(③-3).

### ③-3. 데드락 — MySQL은 즉시, PostgreSQL은 1초 뒤

A는 1번 → 2번, B는 2번 → 1번 순서로 고친다.

```bash
./lab.sh sql/x07_deadlock.sh
```

```text
== 데드락 — 서로 상대가 잠근 행을 기다림  [mysql]
 0.22s  A │ BEGIN
 0.22s  A │ UPDATE account SET balance = balance - 10 WHERE id = 1
 0.22s  A │ Query OK, 1 row affected (0.00 sec)
 0.51s      B │ BEGIN
 0.51s      B │ UPDATE account SET balance = balance - 30 WHERE id = 2
 0.51s      B │ Query OK, 1 row affected (0.00 sec)
 1.52s  A │ UPDATE account SET balance = balance + 10 WHERE id = 2
 1.52s  A │ Query OK, 1 row affected (0.51 sec)
 1.52s      B │ UPDATE account SET balance = balance + 30 WHERE id = 1
 1.52s      B │ ERROR 1213 (40001) at line 3: Deadlock found when trying to get
              │   lock; try restarting transaction
 1.52s      B │ COMMIT
 1.52s  A │ COMMIT
```

B가 1번을 요청한 1.5초에 바로 1213. 그 순간 A의 대기(0.51초)가 풀렸다.

```bash
ENGINE=pg ./lab.sh sql/x07_deadlock.sh
```

```text
== 데드락 — 서로 상대가 잠근 행을 기다림  [pg]
 0.22s  A │ BEGIN;
 0.22s  A │ BEGIN
 0.22s  A │ UPDATE account SET balance = balance - 10 WHERE id = 1;
 0.22s  A │ UPDATE 1
 0.51s      B │ BEGIN;
 0.51s      B │ BEGIN
 0.51s      B │ UPDATE account SET balance = balance - 30 WHERE id = 2;
 0.51s      B │ UPDATE 1
 1.01s  A │ UPDATE account SET balance = balance + 10 WHERE id = 2;
 1.51s      B │ UPDATE account SET balance = balance + 30 WHERE id = 1;
 2.01s  A │ ERROR:  deadlock detected
 2.01s      B │ UPDATE 1
 2.01s      B │ COMMIT;
 2.01s  A │ DETAIL:  Process 652 waits for ShareLock on transaction 867;
          │   blocked by process 651.
 2.01s  A │ Process 651 waits for ShareLock on transaction 866; blocked by
          │   process 652.
 2.01s  A │ HINT:  See server log for query details.
 2.01s  A │ CONTEXT:  while updating tuple (0,2) in relation "account"
 2.01s  A │ COMMIT;
 2.01s  A │ ROLLBACK
 2.02s      B │ COMMIT
```

B가 1.5초에 고리를 완성했지만 감지는 2.01초 — `deadlock_timeout`(기본 1초)을 기다린 뒤였다. 이번에는 **A가** 피해자가 됐고 B의 UPDATE가 진행됐다. `DETAIL`에 누가 누구를 기다렸는지가 나온다.

MySQL에서 마지막 데드락의 상세 정보를 보려면:

```bash
docker compose exec -T -e MYSQL_PWD=tx mysql \
  mysql -uroot -e 'SHOW ENGINE INNODB STATUS\G' | grep -E '^\*\*\*|^UPDATE'
```

```text
*************************** 1. row ***************************
*** (1) TRANSACTION:
UPDATE account SET balance = balance + 10 WHERE id = 2
*** (1) HOLDS THE LOCK(S):
*** (1) WAITING FOR THIS LOCK TO BE GRANTED:
*** (2) TRANSACTION:
UPDATE account SET balance = balance + 30 WHERE id = 1
*** (2) HOLDS THE LOCK(S):
*** (2) WAITING FOR THIS LOCK TO BE GRANTED:
*** WE ROLL BACK TRANSACTION (2)
```

(전체 출력에서 `***` 줄과 SQL만 골랐다. 전체를 보면 각 트랜잭션이 쥔 락과 기다린 락의 인덱스 · 행 값이 나온다.) MySQL은 두 번째 트랜잭션(B)을 롤백했다.

### ③-4. 갭 락 — 행 사이의 틈도 잠근다 (MySQL)

좌석 10 · 20 · 30. A가 10~20을 `FOR UPDATE`로 잠그고, B가 `performance_schema.data_locks`로 A의 잠금을 본 뒤 15 · 25 · 35를 넣는다(타임아웃 1초).

```bash
./lab.sh sql/m01_gap_lock.sh
```

```text
== 갭 락 — 10~20 을 잠그면 15·25·35 가 들어가나 (REPEATABLE READ)  [mysql]
 0.26s  A │ SET TRANSACTION ISOLATION LEVEL REPEATABLE READ
 0.26s  A │ BEGIN
 0.26s  A │ SELECT id FROM seats WHERE id BETWEEN 10 AND 20 FOR UPDATE
 0.26s  A │ | id |
 0.26s  A │ | 10 |
 0.26s  A │ | 20 |
 0.26s  A │ 2 rows in set (0.00 sec)
 0.51s      B │ SELECT index_name, lock_type, lock_mode, lock_data FROM
              │   performance_schema.data_locks WHERE object_name = 'seats'
              │   ORDER BY lock_type, lock_data
 0.51s      B │ | index_name | lock_type | lock_mode | lock_data              |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 10                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 20                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | 30                     |
 0.51s      B │ | PRIMARY    | RECORD    | X         | supremum pseudo-record |
 0.51s      B │ | NULL       | TABLE     | IX        | NULL                   |
 0.51s      B │ 5 rows in set (0.00 sec)
 0.51s      B │ SET SESSION innodb_lock_wait_timeout = 1
 1.52s      B │ INSERT INTO seats VALUES (15, 'b')
 1.52s      B │ ERROR 1205 (HY000) at line 3: Lock wait timeout exceeded; try
              │   restarting transaction
 2.52s      B │ INSERT INTO seats VALUES (25, 'b')
 2.52s      B │ ERROR 1205 (HY000) at line 4: Lock wait timeout exceeded; try
              │   restarting transaction
 3.52s      B │ INSERT INTO seats VALUES (35, 'b')
 3.52s      B │ ERROR 1205 (HY000) at line 5: Lock wait timeout exceeded; try
              │   restarting transaction
 4.02s  A │ COMMIT
```

- `lock_mode = X`는 넥스트키 락(행 + 그 앞의 틈). 10 · 20 · 30 · supremum(맨 끝)까지 잠겼다.
- 15(10~20 사이)뿐 아니라 25 · 35까지 **전부 1205.**

```bash
LEVEL="READ COMMITTED" ./lab.sh sql/m01_gap_lock.sh
```

```text
== 갭 락 — 10~20 을 잠그면 15·25·35 가 들어가나 (READ COMMITTED)  [mysql]
 0.21s  A │ SET TRANSACTION ISOLATION LEVEL READ COMMITTED
 0.21s  A │ BEGIN
 0.21s  A │ SELECT id FROM seats WHERE id BETWEEN 10 AND 20 FOR UPDATE
 0.21s  A │ | id |
 0.21s  A │ | 10 |
 0.21s  A │ | 20 |
 0.21s  A │ 2 rows in set (0.00 sec)
 0.51s      B │ SELECT index_name, lock_type, lock_mode, lock_data FROM
              │   performance_schema.data_locks WHERE object_name = 'seats'
              │   ORDER BY lock_type, lock_data
 0.51s      B │ | index_name | lock_type | lock_mode     | lock_data |
 0.51s      B │ | PRIMARY    | RECORD    | X,REC_NOT_GAP | 10        |
 0.51s      B │ | PRIMARY    | RECORD    | X,REC_NOT_GAP | 20        |
 0.51s      B │ | NULL       | TABLE     | IX            | NULL      |
 0.51s      B │ 3 rows in set (0.00 sec)
 0.51s      B │ SET SESSION innodb_lock_wait_timeout = 1
 0.51s      B │ INSERT INTO seats VALUES (15, 'b')
 0.51s      B │ Query OK, 1 row affected (0.01 sec)
 0.52s      B │ INSERT INTO seats VALUES (25, 'b')
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
 0.52s      B │ INSERT INTO seats VALUES (35, 'b')
 0.52s      B │ Query OK, 1 row affected (0.00 sec)
 4.02s  A │ COMMIT
```

RC에서는 `X,REC_NOT_GAP` — 행만 잠근다. 세 INSERT가 전부 바로 들어갔다.

### ③-5. 인덱스 없는 UPDATE — 다른 행까지 잠긴다 (MySQL)

회원 1(NORMAL) · 2(VIP) · 3(NORMAL). A가 `WHERE status = 'VIP'`로 한 명만 고친다. B는 상관없는 3번을 고친다(타임아웃 2초).

```bash
./lab.sh sql/m02_no_index.sh
```

```text
== 인덱스 없는 UPDATE — 다른 행까지 잠긴다 (INDEX=0)  [mysql]
 0.21s  A │ BEGIN
 0.21s  A │ UPDATE members SET point = point + 100 WHERE status = 'VIP'
 0.21s  A │ Query OK, 1 row affected (0.00 sec)
 0.51s      B │ SET SESSION innodb_lock_wait_timeout = 2
 0.61s  A │ SELECT count(*) AS locks_held FROM performance_schema.data_locks
          │   WHERE object_name = 'members' AND lock_type = 'RECORD'
 0.61s  A │ | locks_held |
 0.61s  A │ |          5 |
 0.61s  A │ 1 row in set (0.00 sec)
 2.51s      B │ UPDATE members SET point = point + 1 WHERE id = 3
 2.51s      B │ ERROR 1205 (HY000) at line 2: Lock wait timeout exceeded; try
              │   restarting transaction
 3.02s  A │ COMMIT
```

```bash
INDEX=1 ./lab.sh sql/m02_no_index.sh
```

```text
== 인덱스 없는 UPDATE — 다른 행까지 잠긴다 (INDEX=1)  [mysql]
 0.20s  A │ BEGIN
 0.20s  A │ UPDATE members SET point = point + 100 WHERE status = 'VIP'
 0.20s  A │ Query OK, 1 row affected (0.00 sec)
 0.51s      B │ SET SESSION innodb_lock_wait_timeout = 2
 0.54s      B │ UPDATE members SET point = point + 1 WHERE id = 3
 0.54s      B │ Query OK, 1 row affected (0.03 sec)
 0.61s  A │ SELECT count(*) AS locks_held FROM performance_schema.data_locks
          │   WHERE object_name = 'members' AND lock_type = 'RECORD'
 0.61s  A │ | locks_held |
 0.61s  A │ |          3 |
 0.61s  A │ 1 row in set (0.00 sec)
 3.04s  A │ COMMIT
```

`status`에 인덱스가 없으면 A가 전체를 훑으며 행 락 5개를 쥐었고, B는 2초 뒤 1205. 인덱스를 만들면 락 3개, B는 0.03초에 성공.

### ③-6. SKIP LOCKED와 NOWAIT — 작업 큐

작업 1 · 2 · 3이 READY. 워커 A가 하나 집어 1초간 쥐고 있는 동안 워커 B가 집는다.

```bash
./lab.sh sql/x08_skip_locked.sh
```

```text
== SKIP LOCKED — 워커 둘이 서로 다른 작업 집기  [mysql]
 0.21s  A │ BEGIN
 0.21s  A │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR
          │   UPDATE SKIP LOCKED
 0.21s  A │ | id |
 0.21s  A │ |  1 |
 0.21s  A │ 1 row in set (0.00 sec)
 0.51s      B │ BEGIN
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE SKIP LOCKED
 0.51s      B │ | id |
 0.51s      B │ |  2 |
 0.51s      B │ 1 row in set (0.00 sec)
 0.51s      B │ COMMIT
 0.51s      B │ BEGIN
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE NOWAIT
 0.51s      B │ ERROR 3572 (HY000) at line 5: Statement aborted because lock(s)
              │   could not be acquired immediately and NOWAIT is set.
 0.51s      B │ COMMIT
 1.51s  A │ COMMIT
```

```bash
ENGINE=pg ./lab.sh sql/x08_skip_locked.sh
```

```text
== SKIP LOCKED — 워커 둘이 서로 다른 작업 집기  [pg]
 0.21s  A │ BEGIN;
 0.21s  A │ BEGIN
 0.21s  A │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1 FOR
          │   UPDATE SKIP LOCKED;
 0.21s  A │  id 
 0.21s  A │   1
 0.21s  A │ (1 row)
 0.51s      B │ BEGIN;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE SKIP LOCKED;
 0.51s      B │  id 
 0.51s      B │   2
 0.51s      B │ (1 row)
 0.51s      B │ COMMIT;
 0.51s      B │ COMMIT
 0.51s      B │ BEGIN;
 0.51s      B │ BEGIN
 0.51s      B │ SELECT id FROM jobs WHERE state = 'READY' ORDER BY id LIMIT 1
              │   FOR UPDATE NOWAIT;
 0.51s      B │ ERROR:  could not obtain lock on row in relation "jobs"
 0.51s      B │ COMMIT;
 0.51s      B │ ROLLBACK
 1.52s  A │ COMMIT;
 1.54s  A │ COMMIT
```

`SKIP LOCKED`는 A가 쥔 1번을 건너뛰고 2번을 줬다. `NOWAIT`은 1번이 잠겨 있어서 즉시 실패했다.

---

## ④ Spring @Transactional — 프록시, 롤백, 전파, readOnly, 이벤트

여기부터는 Docker가 필요 없다. 실험 앱(`TxLabApplication`)은 H2 인메모리 DB로 시나리오를 돌리고 끝난다. 프로젝트 루트에서 실행한다.

```bash
cd ../../..
```

```bash
./gradlew -q txLab -Pscenario=proxy
```

`Unable to locate a Java Runtime`이 나오면 Gradle을 띄울 JDK를 지정한다(README의 실행 절 참고).
`-Pscenario`에는 `proxy`, `rollback`, `propagation`, `readonly`, `event`, `stock`, `pool`, `longtx`, `acquire`, `all`을 줄 수 있고, 쉼표로 여러 개를 줄 수도 있다(`-Pscenario=proxy,rollback`).

| 파일 (`src/main/java/com/example/demo/notes/tx/`) | 역할                                                           |
| ------------------------------------------------- | -------------------------------------------------------------- |
| `TxLabApplication`                                | 이 패키지만 스캔하는 별도 진입점 (`application-tx.properties`) |
| `lab/TxLabRunner`                                 | 시나리오를 골라 실행하고 결과를 찍는다                         |
| `lab/SelfInvocationLab`                           | 자기 호출                                                      |
| `lab/RollbackLab`                                 | 예외 종류별 롤백                                               |
| `lab/PropagationLab` · `lab/AuditService`         | 전파의 바깥 · 안쪽 (다른 빈이어야 프록시를 거친다)             |
| `lab/ReadOnlyLab` · `lab/EventLab`                | readOnly, 트랜잭션 이벤트                                      |
| `lab/StockService` · `lab/StockFacades`           | 재고 전략 여섯 가지                                            |
| `lab/PoolLab` · `lab/PoolStats`                   | 커넥션 풀 실험, HikariCP 상태 읽기                             |
| `domain/*`                                        | 엔티티(`Stock`, `VersionedStock`, `AuditLog`)와 리포지토리     |

### ④-1. 프록시와 자기 호출

```text
== proxy — @Transactional 은 프록시가 처리한다
  주입받은 객체의 클래스:
    com.example.demo.notes.tx.lab.StockService$$SpringCGLIB$$0
  프록시 뒤의 진짜 클래스:
    com.example.demo.notes.tx.lab.StockService
  AopUtils.isAopProxy  = true
  러너 안 트랜잭션 활성  = false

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

- 주입받은 `StockService`는 실은 `$$SpringCGLIB$$0` 자식 클래스(프록시)다.
- ①은 프록시를 거쳐 트랜잭션 안에서 실패 → 롤백 → 로그 없음.
- ②는 `this.inner()`라 트랜잭션이 없었다(`활성=false`) → 저장이 즉시 커밋 → 예외가 나도 남음.

### ④-2. 롤백 규칙

```bash
./gradlew -q txLab -Pscenario=rollback
```

```text
== rollback — 어떤 예외에서 롤백되나
  메서드                 던진 예외              저장한 행
  uncheckedException     IllegalStateException  없음 (롤백)
  checkedException       IOException            남음 (커밋)
  checked + rollbackFor  IOException            없음 (롤백)
  exceptionSwallowed     (없음)                 남음 (커밋)
```

체크 예외(`IOException`)는 **커밋**된다. 예외를 삼켜도 커밋된다.

### ④-3. 전파

```bash
./gradlew -q txLab -Pscenario=propagation
```

```text
== propagation — 안쪽 트랜잭션이 실패하면
  ① REQUIRED 안쪽 실패, 바깥이 catch
    바깥이 catch: 안쪽에서 실패
    현재 트랜잭션 rollback-only = true
    바깥 메서드 정상 종료 → 프록시가 커밋 시도
    호출자가 받은 예외: UnexpectedRollbackException
        Transaction silently rolled back because it has been marked as
        rollback-only
    남은 로그 = []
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
  ④ NESTED (JPA)
    호출자가 받은 예외: NestedTransactionNotSupportedException
        JpaDialect does not support savepoints - check your JPA
        provider's capabilities
    남은 로그 = []
```

| 경우                         | 결과                                                                                     |
| ---------------------------- | ---------------------------------------------------------------------------------------- |
| ① REQUIRED 안쪽 실패 + catch | 같은 트랜잭션에 rollback-only 표시 → 바깥 커밋 시 UnexpectedRollbackException, 전부 롤백 |
| ② REQUIRES_NEW 안쪽 실패     | 안쪽만 롤백. 바깥은 커밋                                                                 |
| ③ REQUIRES_NEW 후 바깥 실패  | 바깥만 롤백. 안쪽 감사 로그는 남음. **커넥션 1 → 2**                                     |
| ④ NESTED                     | JPA는 저장점을 지원하지 않아 예외                                                        |

### ④-4. readOnly

```bash
./gradlew -q txLab -Pscenario=readonly
```

```text
== readonly — readOnly=true 에서 엔티티를 고치면
    [readOnly=false] 트랜잭션 readOnly=false, flush 모드=AUTO
    → DB 재고 = 9
    [readOnly=true ] 트랜잭션 readOnly=true, flush 모드=MANUAL
    → DB 재고 = 9
```

readOnly=true에서는 flush 모드가 MANUAL이라 `decrease()`를 해도 UPDATE가 나가지 않았다(재고 9 그대로).

### ④-5. 트랜잭션 이벤트

```bash
./gradlew -q txLab -Pscenario=event
```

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

`@EventListener`는 롤백될 주문(②)에도 즉시 실행됐다. AFTER_COMMIT 리스너는 커밋된 ①에서만 실행됐다.

---

## ⑤ 재고 100개, 여섯 가지 전략

재고 행 하나에 주문 100건을 스레드 32개로 동시에 보낸다. 재고 100개와 50개 두 번.

```bash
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

| 전략                         | 맞나 | 왜                                                              |
| ---------------------------- | ---- | --------------------------------------------------------------- |
| ① 잠금 없음                  | X    | 갱신 분실 — 100을 읽고 각자 99를 씀                             |
| ② `synchronized` (tx 안)     | X    | 락이 풀린 뒤 커밋 → 다음 스레드가 커밋 전 옛 값을 읽음          |
| ③ `synchronized` (tx 밖)     | O    | 락 안에서 BEGIN~COMMIT. 단, JVM 하나에서만                      |
| ④ 비관적 `FOR UPDATE`        | O    | 읽을 때부터 행 락                                               |
| ⑤ 낙관적 `@Version` + 재시도 | O    | 쓸 때 버전 확인, 실패하면 새 트랜잭션으로 다시 (재시도 수백 번) |
| ⑥ 원자적 UPDATE              | O    | 읽지 않고 `quantity = quantity - 1 WHERE quantity > 0` 한 문장  |

①②의 숫자는 돌릴 때마다 달라진다. 스레드 수를 바꿔 보려면 `-Pthreads=8`.

```bash
./gradlew -q txLab -Pscenario=stock -Pthreads=8
```

---

## ⑥ 커넥션 풀 — 언제 잡나, 풀 데드락, 긴 트랜잭션

실험 프로필의 풀: 최대 10개, 못 얻으면 3초 뒤 실패(`spring.datasource.hikari.connection-timeout=3000`).

### ⑥-1. 트랜잭션은 언제 커넥션을 잡나

```bash
./gradlew -q txLab -Pscenario=acquire
```

```text
== acquire — DB 를 안 써도 커넥션을 잡나
  트랜잭션 밖: 사용 중 커넥션 = 0
  @Transactional 안, DB 안 쓰고 대기: 사용 중 커넥션 = 1
```

DB를 안 써도 `@Transactional`이 시작되면 커넥션 1개를 잡는다. 커넥션을 늦게 잡도록 설정을 바꿔서 다시:

```bash
./gradlew -q txLab -Pscenario=acquire -Pargs=--spring.profiles.include=txlazy
```

`txlazy` 프로필(`src/main/resources/application-txlazy.properties`)은 두 줄을 켠다.

```properties
spring.datasource.hikari.auto-commit=false
spring.jpa.properties.hibernate.connection.provider_disables_autocommit=true
```

```text
== acquire — DB 를 안 써도 커넥션을 잡나
  트랜잭션 밖: 사용 중 커넥션 = 0
  @Transactional 안, DB 안 쓰고 대기: 사용 중 커넥션 = 0
```

이제 첫 SQL을 보낼 때까지 커넥션을 잡지 않는다.

### ⑥-2. 풀 데드락 — REQUIRES_NEW

바깥 트랜잭션이 커넥션을 쥔 채 0.3초 작업한 뒤 REQUIRES_NEW로 하나 더 요구한다. 동시 요청 5 · 9 · 10 · 12.

```bash
./gradlew -q txLab -Pscenario=pool
```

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
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3004ms (total=10,
        active=10, idle=0, waiting=7)
```

9개까지는 0.3초에 전원 성공, **10개부터 전원 3초 대기 후 실패**. 12개일 때는 타임아웃으로 반납된 커넥션을 늦게 온 요청이 얻어 몇 건 성공하기도 한다(돌릴 때마다 다름).
풀 크기를 6으로 줄이면 경계가 따라 움직인다.

```bash
./gradlew -q txLab -Pscenario=pool -Ppool=6
```

```text
== pool — 커넥션을 쥔 채 REQUIRES_NEW (풀 6개)
  동시 요청   성공  실패      ms
  5              5     0     494
  9              0     9    3314
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3004ms (total=6,
        active=6, idle=0, waiting=0)
  10             0    10    3317
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3003ms (total=6,
        active=6, idle=0, waiting=6)
  12             0    12    3311
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3004ms (total=6,
        active=6, idle=0, waiting=0)
```

풀 6개면 동시 요청 5개(5 × 1 + 1 = 6)까지만 산다. 공식 `풀 ≥ Tn × (Cm − 1) + 1`과 맞다.

### ⑥-3. 트랜잭션 안의 외부 호출

0.5초 걸리는 외부 호출(sleep)을 트랜잭션 안에서 하는 버전과 밖에서 하는 버전. 동시 요청 60개.

```bash
./gradlew -q txLab -Pscenario=longtx
```

```text
== longtx — 0.5초 외부 호출, 동시 요청 60개 (풀 10개)
  외부 호출 위치   성공  실패     ms  최대 사용  최대 대기
  트랜잭션 안       60     0   3045         10         50
  트랜잭션 밖       60     0    513          0          0
```

동시 요청 80개:

```bash
./gradlew -q txLab -Pscenario=longtx -Pthreads=80
```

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

안쪽 버전은 커넥션을 0.5초씩 쥐어서 10개씩 줄을 서고, 3초가 넘는 요청 20건이 실패했다. 바깥 버전은 0.5초에 전부 끝났다.

---

## ⑦ Redis 분산 락

다시 `docs/notes/transactions/`에서 실행한다.

```bash
cd docs/notes/transactions
```

A가 만료 1초짜리 락을 잡고 1.6초 동안 일한다. B는 0.5초에 실패하고 1.2초(만료 후)에 잡는다. A가 일을 마치고 락을 해제한다.

```bash
./lab.sh sql/r01_redis_lock.sh
```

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

A의 `DEL`이 **B의 락을 지웠다**(`(integer) 1`). B는 아직 일하는 중인데 락이 비었다.
(명령마다 `docker compose exec`로 새로 접속하는 방식이라 응답에 0.2초쯤 걸린다. 실제 앱에서는 1ms 미만이다.)

토큰을 비교해서 내 것일 때만 지우는 Lua 스크립트로:

```bash
SAFE=1 ./lab.sh sql/r01_redis_lock.sh
```

```text
== Redis 락 — 만료 뒤 남의 락을 지우는 사고 (SAFE=1)  [redis]
 0.02s  A │ > SET lock:stock:1 token-A NX PX 1000
 0.19s  A │ OK
 0.51s      B │ > SET lock:stock:1 token-B NX PX 1000
 0.70s      B │ (nil)
 1.21s      B │ > SET lock:stock:1 token-B NX PX 1000
 1.40s      B │ OK
 1.61s  A │ > EVAL "if redis.call('get', KEYS[1]) == ARGV[1] then return
          │   redis.call('del', KEYS[1]) else return 0 end" 1 lock:stock:1
          │   token-A
 1.79s  A │ (integer) 0
 2.01s      B │ > GET lock:stock:1
 2.20s      B │ "token-B"
```

A의 해제는 `0`(남의 락이라 안 지움), B의 락 `token-B`는 그대로다.

---

## ⑧ 같은 Spring 실험을 MySQL로

④~⑥은 H2 인메모리 DB에서 돌렸다. 같은 코드를 ①~③에서 쓴 Docker MySQL에 붙여 다시 돌린다.
MySQL 드라이버(`com.mysql:mysql-connector-j`)는 `build.gradle`에 들어 있어서 첫 실행 때 Gradle이 내려받는다.

```bash
docker compose up -d mysql
```

`-Pdb=mysql`을 붙이면 `txmysql` 프로필(`application-txmysql.properties`, 포트 3308)이 켜진다. 프로젝트 루트에서:

```bash
./gradlew -q txLab -Pscenario=stock -Pdb=mysql
```

H2가 아닐 때는 맨 위에 어느 DB에서 돌렸는지 찍힌다. 테이블은 실험이 끝나면 지워진다(`create-drop`).

### 8-1. 결과가 H2와 같은 것

`rollback` · `propagation` · `readonly` · `event` · `acquire`(`txlazy` 포함)는 **숫자와 문장까지 H2와 같았다.**
`@Transactional`의 동작은 프록시와 Spring이 정하는 것이라 DB를 바꿔도 같다. NESTED도 MySQL에서 똑같이 `NestedTransactionNotSupportedException`이다(막는 건 DB가 아니라 JPA다).

```text
DB: MySQL 8.0.46, 기본 격리 수준 REPEATABLE READ

== rollback — 어떤 예외에서 롤백되나
  메서드                 던진 예외              저장한 행
  uncheckedException     IllegalStateException  없음 (롤백)
  checkedException       IOException            남음 (커밋)
  checked + rollbackFor  IOException            없음 (롤백)
  exceptionSwallowed     (없음)                 남음 (커밋)
```

`txlazy`와 같이 쓰려면 프로필을 한 번에 넘긴다(`-Pdb`와 `-Pargs`의 include는 서로 덮어쓴다).

```bash
./gradlew -q txLab -Pscenario=acquire \
  -Pargs=--spring.profiles.include=txmysql,txlazy
```

### 8-2. 재고 — 틀리는 건 여전히 틀린다

```text
DB: MySQL 8.0.46, 기본 격리 수준 REPEATABLE READ

== stock — 재고 100개에 주문 100건, 스레드 32개
  전략                        판매  남음  실패     ms
  ① 잠금 없음                  100    79     0    161  ← 안 맞음
  ② synchronized (tx 안)       100    51     0    211  ← 안 맞음
  ③ synchronized (tx 밖)       100     0     0    763
  ④ 비관적 FOR UPDATE          100     0     0    311
  ⑤ 낙관적 @Version+재시도     100     0     0    571
                            (재시도 408번)
  ⑥ 원자적 UPDATE              100     0     0    126

== stock — 재고 50개에 주문 100건, 스레드 32개
  전략                        판매  남음  실패     ms
  ① 잠금 없음                  100    26     0    112  ← 안 맞음
  ② synchronized (tx 안)       100     0     0    123  ← 안 맞음
  ③ synchronized (tx 밖)        50     0     0    321
  ④ 비관적 FOR UPDATE           50     0     0    162
  ⑤ 낙관적 @Version+재시도      50     0     0    305
                            (재시도 244번)
  ⑥ 원자적 UPDATE               50     0     0     90
```

| 재고 50개       | H2 (⑤) | MySQL     |
| --------------- | ------ | --------- |
| ② sync (tx 안)  | 98건   | **100건** |
| ⑤ 재시도        | 149번  | 244번     |
| ⑥ 원자적 UPDATE | 16ms   | 90ms      |

- ① · ②는 MySQL에서도 안 맞는다. ②는 재고 50개에 100건을 다 팔았다(한 번 돌린 값이라 돌릴 때마다 다르다).
- ③~⑥은 MySQL에서도 정확하다. 시간만 약 3~6배(2.7~6.4배) 늘었다. 네트워크 왕복과 디스크 로그 쓰기가 생겨서다.
- ⑤의 재시도가 늘었다. 한 번의 시도가 길어진 만큼 그사이 남이 먼저 고칠 확률이 커진다.

### 8-3. 커넥션 풀 — H2에서는 없던 실패

```text
DB: MySQL 8.0.46, 기본 격리 수준 REPEATABLE READ

== pool — 커넥션을 쥔 채 REQUIRES_NEW (풀 10개)
  동시 요청   성공  실패      ms
  5              4     1    3542
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3011ms (total=10,
        active=10, idle=0, waiting=0)
  9              9     0     344
  10             0    10    3324
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3008ms (total=10,
        active=10, idle=0, waiting=1)
  12             0    12    3329
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3006ms (total=10,
        active=10, idle=0, waiting=5)
```

**동시 요청 5개에서 1건이 실패했다.** H2에서는 5건 모두 0.3초에 끝났고, MySQL에서는 세 번 돌려 세 번 다 `4 / 1 / 약 3.5초`였다.
5개 × 커넥션 2개 = 10개라 풀에 딱 맞아야 한다. Hibernate SQL 로그를 켜서 원인을 찾았다.

```bash
./gradlew -q txLab -Pscenario=pool "-Pargs=\
--spring.profiles.include=txmysql \
--logging.level.org.hibernate.SQL=DEBUG"
```

`tx_audit_log_seq`가 들어간 줄만 골라, 시각 · 스레드 · SQL만 남겼다.

```text
07:27:44.033 main      create table tx_audit_log_seq (next_val bigint)
                         engine=InnoDB
07:27:44.056 main      insert into tx_audit_log_seq values ( 1 )
07:27:48.873 thread-3  select next_val as id_val from tx_audit_log_seq
                         for update
07:27:48.875 thread-3  update tx_audit_log_seq set next_val= ? where
                         next_val=?
```

- `AuditLog`의 id는 `@GeneratedValue`(AUTO)다. MySQL에는 시퀀스가 없어서 Hibernate가 **테이블(`tx_audit_log_seq`)로 시퀀스를 흉내 낸다.**
- 이 번호 받기는 지금 트랜잭션과 분리해야 해서 **커넥션을 하나 더 빌려** 한다. 풀 10개가 다 차 있으니 그 요청이 3초 기다리다 실패했다.
- 그 요청이 실패해서 커넥션 2개를 반납한 뒤에야(위 로그의 48.873초) 다른 스레드가 번호를 받았다.
- 번호는 50개씩 미리 받으므로 둘째 경우(9개)부터는 번호를 받으러 가지 않았다.

확인: `propagation`을 먼저 돌려 번호를 미리 받아 둔 뒤 `pool`을 돌린다(시나리오는 쉼표로 이어 쓸 수 있다).

```bash
./gradlew -q txLab -Pscenario=propagation,pool -Pdb=mysql
```

```text
== pool — 커넥션을 쥔 채 REQUIRES_NEW (풀 10개)
  동시 요청   성공  실패      ms
  5              5     0     358
  9              9     0     347
  10             0    10    3333
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3006ms (total=10,
        active=10, idle=0, waiting=0)
  12             0    12    3324
      첫 실패:
        SQLTransientConnectionException: HikariPool-1 - Connection is
        not available, request timed out after 3005ms (total=10,
        active=10, idle=0, waiting=6)
```

5개가 **0.36초에 전부 성공**했다. 풀 크기 공식(concept 14-2)의 "스레드 하나가 쥐는 커넥션 수"에는 이렇게 **코드에 안 보이는 커넥션**도 들어간다.
MySQL에서는 id를 `@GeneratedValue(strategy = GenerationType.IDENTITY)`로 두는 게 일반적인 이유 중 하나다.

### 8-4. 긴 트랜잭션

```text
DB: MySQL 8.0.46, 기본 격리 수준 REPEATABLE READ

== longtx — 0.5초 외부 호출, 동시 요청 60개 (풀 10개)
  외부 호출 위치   성공  실패     ms  최대 사용  최대 대기
  트랜잭션 안       60     0   3263         10         50
  트랜잭션 밖       60     0    557         10         40
```

H2와 같은 모양이다. 트랜잭션 안에서 외부 호출을 하면 3.3초, 밖으로 빼면 0.56초.

---

## 더 해 볼 것

| 실험                     | 어떻게                                                                        | 확인할 것                                             |
| ------------------------ | ----------------------------------------------------------------------------- | ----------------------------------------------------- |
| ①을 READ COMMITTED로     | `sql/x01_lost_update.sh`의 `begin REPEATABLE READ`를 `begin READ COMMITTED`로 | PG도 갱신 분실이 생기나? (생긴다 — RC는 에러를 안 냄) |
| ①을 원자적 UPDATE로      | A · B의 UPDATE를 `balance = balance - 10` / `- 20`으로                        | 두 엔진 모두 70이 되나                                |
| 데드락 순서 고정         | `sql/x07_deadlock.sh`에서 B도 1번 → 2번 순서로                                | 데드락 대신 대기만 생기나                             |
| 갭 락에서 범위 밖 INSERT | `m01`의 B에 `INSERT ... (5, 'b')` 추가                                        | 10보다 작은 5도 막히나                                |

---

## 정리 — 끄고 지우기

```bash
docker compose down -v
```

컨테이너와 데이터(볼륨)를 지운다. 이미지까지 지우려면:

```bash
docker image rm mysql:8.0 postgres:16-alpine redis:7-alpine
```

Spring 실험은 H2 인메모리, MySQL로 돌렸을 때도 `create-drop`이라 끝나면 테이블이 남지 않는다.

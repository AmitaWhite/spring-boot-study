# 05. 데이터베이스 — 테이블에서 커넥션 풀까지

Spring 코드에서는 `repository.save(order)` 한 줄이지만, 그 아래에는 JPA → JDBC → 커넥션 풀 → TCP → DB 서버 → 버퍼 풀 → 디스크라는 긴 길이 있다.
이 문서는 그 길을 위에서 아래로 한 번 훑는다. 튜닝과 트랜잭션 노트는 이 길의 한 구간씩을 깊게 판다.

> 이 문서가 받쳐 주는 노트: [MySQL 튜닝](../mysql-query-tuning/concept.md) (페이지 · 인덱스 · 실행 계획), [트랜잭션](../transactions/concept.md) (ACID · 커넥션 풀 · JPA 변경 감지), [쓰기 경로](../write-path/concept.md) (페이지 · B+Tree · 버퍼 풀), [복제 지연](../replication/concept.md) (트랜잭션).

## 목차

1. [DB가 왜 필요한가 — 파일로 저장하면 생기는 일](#1-db가-왜-필요한가--파일로-저장하면-생기는-일)
2. [관계형 DB 기본 — 테이블 · 키 · SQL](#2-관계형-db-기본--테이블--키--sql)
3. [DB는 별도의 서버다](#3-db는-별도의-서버다)
4. [페이지와 버퍼 풀 — 데이터가 실제로 놓이는 곳](#4-페이지와-버퍼-풀--데이터가-실제로-놓이는-곳)
5. [인덱스 — 책 뒤의 찾아보기](#5-인덱스--책-뒤의-찾아보기)
6. [쿼리가 실행되는 과정과 실행 계획](#6-쿼리가-실행되는-과정과-실행-계획)
7. [커넥션과 커넥션 풀](#7-커넥션과-커넥션-풀)
8. [자바에서 DB까지의 층 — JDBC · JPA · Spring Data](#8-자바에서-db까지의-층--jdbc--jpa--spring-data)
9. [트랜잭션 맛보기](#9-트랜잭션-맛보기)
10. [정리](#10-정리)

---

## 1. DB가 왜 필요한가 — 파일로 저장하면 생기는 일

주문 데이터를 그냥 `orders.csv` 파일에 저장한다고 해 보자.

| 문제                                                     | DB가 해 주는 것                                                       |
| -------------------------------------------------------- | --------------------------------------------------------------------- |
| 두 요청이 동시에 파일을 고치면 한쪽 내용이 사라진다      | **동시성 제어** — 락, 트랜잭션 격리                                   |
| 쓰는 도중 서버가 죽으면 파일이 반쯤 쓰인 채 깨진다       | **원자성 · 지속성** — 다 되거나 하나도 안 되거나, 커밋한 건 안 사라짐 |
| 주문 100만 건에서 한 건 찾으려면 처음부터 다 읽어야 한다 | **인덱스**                                                            |
| "지난달 회원별 주문 합계" 같은 질문마다 코드를 짜야 한다 | **SQL** — 무엇을 원하는지만 쓰면 방법은 DB가 찾음                     |
| 누구나 파일을 열어 고칠 수 있다                          | 계정 · 권한                                                           |

DB(정확히는 DBMS, DataBase Management System)는 이 문제들을 한 번에 풀어 둔 **아주 잘 만든 프로그램**이다. MySQL, PostgreSQL, Oracle이 대표적이고, 이 레포의 평소 앱은 자바 안에서 도는 작은 DB인 H2를 쓴다.

---

## 2. 관계형 DB 기본 — 테이블 · 키 · SQL

### 2-1. 테이블

```text
members                                     orders
┌────┬──────────────────────┬───────┐       ┌────┬───────────┬────────┐
│ id │ email                │ name  │       │ id │ member_id │ amount │
├────┼──────────────────────┼───────┤       ├────┼───────────┼────────┤
│  1 │ user1@example.com    │ 회원1 │ ◀──┐  │ 10 │         1 │  15000 │
│  2 │ user2@example.com    │ 회원2 │    └──│ 11 │         1 │   8000 │
└────┴──────────────────────┴───────┘       └────┴───────────┴────────┘
  ↑ 기본 키(PK)                                ↑ 외래 키(FK) → members.id
```

- **행(row)** = 데이터 한 건(회원 한 명). **열(column)** = 속성(email, name).
- **기본 키(Primary Key)** = 행을 하나로 딱 집어내는 값. 중복 불가, NULL 불가. 보통 `id`.
- **외래 키(Foreign Key)** = 다른 테이블의 기본 키를 가리키는 열. 테이블 사이의 "관계" — 그래서 관계형 DB다.

### 2-2. SQL의 종류

| 분류 | 무엇               | 예                                            |
| ---- | ------------------ | --------------------------------------------- |
| DDL  | 구조 정의          | `CREATE TABLE`, `ALTER TABLE`, `CREATE INDEX` |
| DML  | 데이터 조회 · 변경 | `SELECT`, `INSERT`, `UPDATE`, `DELETE`        |
| TCL  | 트랜잭션 제어      | `BEGIN`, `COMMIT`, `ROLLBACK`                 |
| DCL  | 권한               | `GRANT`, `REVOKE`                             |

SQL은 **무엇을** 원하는지만 쓰는 언어다("이메일이 X인 회원"). **어떻게** 찾을지(처음부터 다 읽을지, 인덱스를 쓸지)는 DB의 옵티마이저가 정한다(6절).

---

## 3. DB는 별도의 서버다

H2 인메모리 모드를 빼면, DB는 **애플리케이션과 다른 프로세스**(대개 다른 컴퓨터)로 돈다.

```text
Spring Boot 앱 (JVM)              MySQL 서버 (mysqld 프로세스)
  스레드 ─┐                         ┌─ 연결마다 서버 스레드 + 세션
  스레드 ─┼── TCP 커넥션 여러 개 ───┤
  스레드 ─┘   (포트 3306)           └─ 버퍼 풀, 로그, 데이터 파일
```

- 앱은 TCP로 접속해서 SQL 문자열을 보내고 결과를 받는다([04. 네트워크](04-network.md)).
- 이 연결 하나를 **커넥션**이라 하고, 연결 하나당 DB 서버 쪽에도 **세션**(접속 정보, 트랜잭션 상태, 임시 메모리)이 생긴다.
- **트랜잭션은 커넥션 단위다.** `BEGIN` ~ `COMMIT`은 같은 커넥션 위에서 일어나야 한다. Spring이 `@Transactional` 메서드 동안 커넥션 하나를 스레드에 묶어 두는 이유다.

이 레포의 MySQL · PostgreSQL 실습은 Docker 컨테이너로 DB 서버를 띄운다(트랜잭션 실습: `docs/notes/transactions/docker-compose.yml`).

---

## 4. 페이지와 버퍼 풀 — 데이터가 실제로 놓이는 곳

### 4-1. 페이지 — DB가 읽고 쓰는 단위

DB는 행 하나씩 디스크를 읽지 않는다. **페이지**라는 고정 크기 덩어리 단위로 읽고 쓴다.

```text
mysql> SELECT @@innodb_page_size;
+--------------------+
| @@innodb_page_size |
+--------------------+
|              16384 |
+--------------------+
```

MySQL InnoDB는 16KB(PostgreSQL은 8KB). 행이 100바이트라면 한 페이지에 150개쯤 들어간다.
행 하나가 필요해도 **그 행이 든 페이지 전체**를 읽는다 — [01. 컴퓨터 구조](01-computer.md)의 캐시 라인, [02. 운영체제](02-os.md)의 OS 페이지와 같은 원리다.

### 4-2. 버퍼 풀 — DB의 캐시

디스크는 느리니까 DB는 읽은 페이지를 메모리에 남겨 둔다. MySQL에서는 이 공간을 **버퍼 풀**(`innodb_buffer_pool_size`)이라 한다.

- 필요한 페이지가 버퍼 풀에 있으면 디스크에 안 간다. 운영 DB는 버퍼 풀 적중률이 99%를 넘는 게 보통이다.
- `UPDATE`도 버퍼 풀의 페이지만 고치고 바로 끝낸다. 디스크의 데이터 파일에는 나중에 몰아서 쓴다.
- "그럼 그 사이 죽으면?" → 변경 내용을 **로그(redo log)** 에 먼저 순서대로 적고 `fsync`한다. 데이터 파일은 나중에 써도, 로그만 있으면 재시작할 때 복구할 수 있다. 커밋이 빠르면서도 안 사라지는 비결이다(**WAL**, Write-Ahead Logging).

---

## 5. 인덱스 — 책 뒤의 찾아보기

### 5-1. 왜 필요한가

두꺼운 책에서 "트랜잭션"이라는 단어가 나오는 쪽을 찾으려면 두 가지 방법이 있다.

- 1쪽부터 끝까지 넘긴다 → **풀 테이블 스캔**
- 책 뒤의 찾아보기에서 "ㅌ"을 찾아 쪽 번호를 본다 → **인덱스**

인덱스는 "열 값 → 그 행이 있는 위치"를 **정렬해 둔 별도의 자료구조**다.

### 5-2. B+Tree

DB 인덱스는 거의 다 **B+Tree**라는 나무 모양이다.

```text
                   [ 루트: ... | m | ... ]                 ← 1번 읽기
                  /            |           \
       [ a | d | h ]     [ m | p | s ]     [ ... ]          ← 2번 읽기
       /    |    \
[a..c] [d..g] [h..l]  ↔  [m..o] ↔ ...          ← 3번 읽기 (잎: 행 위치)
  잎끼리는 옆으로 이어져 있다 → 범위 검색(BETWEEN, >)이 빠르다
```

- 노드 하나가 페이지 하나(16KB)라 한 노드에 수백 개의 키가 들어간다. 그래서 **나무가 아주 낮다**: 키 수백만 개도 3~4단계.
- 행이 200만 개든 2억 개든 **페이지 3~4번 읽기**로 찾는다.

### 5-3. 직접 해 보기 — 20만 건에서 이메일로 찾기

트랜잭션 실습용 MySQL(`docs/notes/transactions`에서 `docker compose up -d`)에 접속해서(`./db.sh mysql`) 해 본다.

```sql
SET SESSION cte_max_recursion_depth = 1000000;
CREATE TABLE members (id BIGINT PRIMARY KEY AUTO_INCREMENT,
                      email VARCHAR(100), name VARCHAR(50), joined DATE);
INSERT INTO members (email, name, joined)
WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq
                          WHERE n < 200000)
SELECT CONCAT('user', n, '@example.com'), CONCAT('회원', n),
       DATE '2020-01-01' + INTERVAL (n % 1500) DAY FROM seq;
ANALYZE TABLE members;

EXPLAIN ANALYZE
SELECT * FROM members WHERE email = 'user123456@example.com';
```

인덱스가 없을 때 (긴 줄은 줄바꿈했다):

```text
-> Filter: (members.email = 'user123456@example.com')
       (cost=20159 rows=19942) (actual time=51.4..80.7 rows=1 loops=1)
    -> Table scan on members
       (cost=20159 rows=199423) (actual time=0.0742..58.3 rows=200000 loops=1)
```

`Table scan` — 20만 행을 **전부** 읽고(`rows=200000`) 그중 1개를 걸러 냈다. 80.7ms.

인덱스를 만들고 다시:

```sql
CREATE INDEX idx_members_email ON members(email);
EXPLAIN ANALYZE
SELECT * FROM members WHERE email = 'user123456@example.com';
DROP TABLE members;
```

```text
-> Index lookup on members using idx_members_email
       (email='user123456@example.com')
       (cost=0.35 rows=1) (actual time=0.0352..0.0366 rows=1 loops=1)
```

`Index lookup` — 1행만 읽었다. **0.037ms, 약 2,000배.** 행이 2천만 개였다면 풀 스캔은 100배 느려지지만 인덱스 쪽은 거의 그대로다.

### 5-4. 인덱스는 공짜가 아니다

- **쓰기가 느려진다**: `INSERT` · `UPDATE` · `DELETE` 때마다 인덱스도 고쳐야 한다. 인덱스 5개면 5군데를.
- **공간을 먹는다.**
- **항상 쓰이지도 않는다**: 결과가 테이블의 큰 비율이면 인덱스로 띄엄띄엄 찾는 것(랜덤 I/O)보다 처음부터 쭉 읽는 게(순차 I/O) 빠를 수 있다. 옵티마이저가 판단한다.
- **복합 인덱스 `(a, b)`는 사전처럼 a 먼저, 같으면 b 순으로 정렬**된다. 그래서 `WHERE b = ?`만으로는 못 쓴다(사전에서 둘째 글자로 찾을 수 없듯이).

### 5-5. 클러스터드 인덱스 (InnoDB)

InnoDB는 **테이블 자체가 기본 키 순서의 B+Tree**다. 잎 노드에 행 전체가 들어 있다(클러스터드 인덱스).
다른 인덱스(보조 인덱스)의 잎에는 행 대신 **기본 키 값**이 들어 있어서, 보조 인덱스로 찾은 뒤 기본 키로 한 번 더 찾아간다.
→ 자세히는 [MySQL 튜닝 5절](../mysql-query-tuning/concept.md#5-btree와-클러스터드-인덱스).

트랜잭션 노트에서 중요한 연결고리: **InnoDB의 행 잠금은 실은 인덱스 항목에 거는 잠금이다.** 인덱스가 없는 열로 `UPDATE ... WHERE`를 하면 훑고 지나간 모든 행이 잠긴다(트랜잭션 runbook에서 실측).

---

## 6. 쿼리가 실행되는 과정과 실행 계획

```text
SQL 문자열
  ↓ 파서        문법 확인, 나무 구조로 바꿈
  ↓ 옵티마이저  "어떻게 찾을까" 후보를 만들고 비용을 계산해 가장 싼 걸 고름
  ↓             (인덱스? 풀 스캔? 조인 순서?) ← 통계(행 수, 값 분포)가 근거
  ↓ 실행기      고른 계획대로 스토리지 엔진(InnoDB)에서 페이지를 읽음
결과
```

**실행 계획**(`EXPLAIN`)은 옵티마이저가 고른 방법을 보여 준다. 느린 쿼리를 보면 제일 먼저 본다.

| `EXPLAIN`의 열 | 뜻                                                                                                                             |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| `type`         | 접근 방법. 좋은 순: `const`(PK로 1건) > `ref`(인덱스 같다 비교) > `range`(인덱스 범위) > `index`(인덱스 전체) > `ALL`(풀 스캔) |
| `key`          | 실제로 쓴 인덱스. `NULL`이면 안 씀                                                                                             |
| `rows`         | 읽을 것으로 **추정**한 행 수                                                                                                   |
| `Extra`        | `Using where`(읽고 나서 거름), `Using index`(인덱스만으로 끝냄), `Using filesort`(따로 정렬)                                   |

위 실험의 인덱스 없는 쪽은 `type=ALL, key=NULL, rows=199423`, 인덱스 있는 쪽은 `type=ref, key=idx_members_email, rows=1`이었다.
`EXPLAIN ANALYZE`는 실제로 실행해서 **추정(rows)과 실제(actual rows)** 를 나란히 보여 준다. 둘이 크게 다르면 통계가 낡았다는 신호다.
→ [MySQL 튜닝 노트](../mysql-query-tuning/README.md)가 이걸 실습 10개로 판다.

---

## 7. 커넥션과 커넥션 풀

### 7-1. 커넥션은 비싸다

DB 커넥션 하나를 새로 맺으려면

1. TCP 연결(왕복 1번) + TLS면 더
2. 로그인(사용자 · 비밀번호 확인, 왕복 여러 번)
3. DB 서버가 세션을 만든다(MySQL은 연결마다 서버 스레드 하나, PostgreSQL은 **프로세스 하나**)

수 ms~수십 ms가 걸린다. 쿼리 자체(0.1ms)보다 훨씬 비싸다.

### 7-2. 커넥션 풀 — 미리 열어 두고 빌려 쓴다

```text
요청 스레드           HikariCP (풀 크기 10)                DB
 T1 ─ getConnection ▶ [■ 사용][■][■][□ 빈][□]... ◀═ TCP 10개 ═▶
 T2 ─ ...               빈 게 없으면 connection-timeout 까지 대기
 T1 ─ close() ──────▶   실제로 끊지 않고 풀에 반납
```

- Spring Boot는 기본으로 **HikariCP**를 쓴다. 기본 최대 크기 `maximum-pool-size` = 10, 빈 커넥션을 기다리는 시간 `connection-timeout` = 30초.
- 코드에서 `connection.close()`를 불러도 실제로 끊지 않고 **풀에 돌려준다.**
- 풀이 비면 다음 요청은 기다리고, 시간 안에 못 얻으면 `SQLTransientConnectionException: Connection is not available, request timed out`.

### 7-3. 풀은 크다고 좋은 게 아니다

"요청이 많으니 풀을 200으로" 하면 대개 더 나빠진다.

- DB 서버의 CPU 코어는 몇 개뿐이다. 동시에 쿼리 200개를 받아도 몇 개씩밖에 못 돌리고, 나머지는 DB 안에서 줄 서며 서로 락 · 캐시를 다툰다.
- DB에는 연결 수 상한(MySQL `max_connections`)이 있다. 앱 서버 10대 × 200 = 2,000.

풀이 부족해 보일 때 먼저 볼 것은 크기가 아니라 **커넥션을 오래 쥐고 있는 코드**다. 트랜잭션 안에서 외부 API를 부르는 코드, 커넥션을 쥔 채 또 하나를 요구하는 코드(REQUIRES_NEW) 같은 것들 — [트랜잭션 노트](../transactions/concept.md)에서 실측한다.

---

## 8. 자바에서 DB까지의 층 — JDBC · JPA · Spring Data

```text
OrderRepository.save(order)       Spring Data JPA — 인터페이스만 쓰면 구현 생성
       ↓
EntityManager.persist(order)      JPA(표준) · Hibernate(구현)
       ↓                            객체 ↔ 테이블, 변경 감지, 1차 캐시
PreparedStatement.executeUpdate() JDBC — 자바 표준 DB API
       ↓
HikariDataSource.getConnection()  커넥션 풀
       ↓
mysql-connector-j                 JDBC 드라이버 — DB마다 다른 통신 구현
       ↓ TCP
MySQL 서버
```

### 8-1. JDBC — 맨 아래 표준

```java
try (Connection con = dataSource.getConnection();
     PreparedStatement ps = con.prepareStatement(
         "UPDATE stock SET quantity = quantity - 1 WHERE id = ?")) {
    ps.setLong(1, id);          // ? 자리에 값을 넣는다
    int updated = ps.executeUpdate();
}
```

`?` 자리표시자(`PreparedStatement`)를 쓰는 이유: 사용자 입력을 SQL 문자열에 이어 붙이면 입력값에 SQL을 섞어 넣는 공격(**SQL 인젝션**)이 가능해진다. 자리표시자는 값을 "값으로만" 보낸다.

### 8-2. JPA · Hibernate — 객체로 다루기

JPA는 테이블 행을 자바 객체(**엔티티**)로 다루게 해 준다. 알아 둘 핵심 두 가지:

**① 영속성 컨텍스트(1차 캐시)** — 트랜잭션 동안 읽은 엔티티를 기억해 둔다. 같은 id를 다시 찾으면 DB에 안 가고 기억한 객체를 준다.

**② 변경 감지(dirty checking)** — 엔티티의 필드를 바꾸기만 하면 `save()`를 안 불러도 **트랜잭션이 끝날 때(커밋 직전, flush)** Hibernate가 바뀐 걸 찾아 `UPDATE`를 보낸다.

```java
@Transactional
public void sell(long id) {
    Stock stock = repository.findById(id).orElseThrow();  // SELECT
    stock.decrease();                                      // 자바 객체만 바뀜
}   // ← 메서드가 끝나 커밋할 때: UPDATE stock SET quantity = ? WHERE id = ?
```

편하지만 함정이 있다. 이 코드는 "읽고 → 자바에서 빼고 → 나중에 쓰기"라서 [03. JVM](03-jvm.md)의 `count++`와 같은 구조다. 두 요청이 동시에 오면 하나가 사라진다(갱신 분실). 트랜잭션 노트의 재고 실험이 정확히 이 코드로 100건 중 87건을 잃어버린다.

### 8-3. Spring Data JPA

`interface StockRepository extends JpaRepository<Stock, Long>`만 선언하면 `findById`, `save`, `findAll` 같은 구현을 Spring이 만들어 준다. 메서드 이름(`findByEmail`)이나 `@Query`로 쿼리를 추가한다.

---

## 9. 트랜잭션 맛보기

**트랜잭션** = "여러 작업을 하나로 묶어서, **전부 되거나 전부 안 되게**" 하는 단위.

```sql
BEGIN;
UPDATE accounts SET balance = balance - 10000 WHERE id = 'A';   -- A 출금
UPDATE accounts SET balance = balance + 10000 WHERE id = 'B';   -- B 입금
COMMIT;      -- 둘 다 확정. 중간에 문제가 생기면 ROLLBACK 으로 둘 다 취소
```

출금만 되고 입금 전에 서버가 죽으면 돈이 사라진다. 트랜잭션은 이런 일이 없게 한다. 성질을 **ACID**로 부른다.

| 글자 | 이름                 | 한 줄                                                      |
| ---- | -------------------- | ---------------------------------------------------------- |
| A    | Atomicity (원자성)   | 전부 되거나 전부 안 되거나                                 |
| C    | Consistency (일관성) | 규칙(제약 조건 · 잔액 ≥ 0 등)을 깨는 상태로 끝나지 않는다  |
| I    | Isolation (격리성)   | 동시에 도는 트랜잭션이 서로의 중간 상태를 (얼마나) 안 보나 |
| D    | Durability (지속성)  | 커밋한 건 서버가 죽어도 남는다 (redo log + fsync)          |

```text
mysql> SELECT @@innodb_page_size, @@transaction_isolation,
    ->        @@autocommit, @@version;
+--------------------+-------------------------+--------------+-----------+
| @@innodb_page_size | @@transaction_isolation | @@autocommit | @@version |
+--------------------+-------------------------+--------------+-----------+
|              16384 | REPEATABLE-READ         |            1 | 8.0.46    |
+--------------------+-------------------------+--------------+-----------+
```

`autocommit = 1`이 기본이라 `BEGIN` 없이 보낸 SQL은 **문장 하나가 곧 트랜잭션 하나**다. Spring의 `@Transactional`은 메서드 시작에 autocommit을 끄고(`BEGIN`), 끝나면 `COMMIT`(예외면 `ROLLBACK`)한다.

여기서 가장 어려운 건 **I(격리성)** 다. 완벽하게 격리하면 느려지고, 덜 격리하면 이상한 일이 생긴다. 그 줄다리기가 [트랜잭션 노트](../transactions/concept.md)의 본론이다.

---

## 10. 정리

| 개념              | 한 줄                                                           |
| ----------------- | --------------------------------------------------------------- |
| 기본 키 · 외래 키 | 행을 집는 값 · 다른 테이블을 가리키는 값                        |
| SQL               | 무엇을 원하는지만 쓴다. 방법은 옵티마이저가 고른다              |
| 커넥션            | 앱 ↔ DB의 TCP 연결 + 서버 쪽 세션. 트랜잭션은 커넥션 단위       |
| 페이지            | DB가 읽고 쓰는 단위. InnoDB 16KB                                |
| 버퍼 풀           | DB의 페이지 캐시. 대부분의 읽기는 디스크까지 안 간다            |
| redo log · WAL    | 로그를 먼저 fsync → 커밋은 빠르고 안 사라진다                   |
| 인덱스 · B+Tree   | 정렬된 찾아보기. 3~4번 읽기로 찾는다. 실측 80.7ms → 0.037ms     |
| 실행 계획         | `EXPLAIN`. `type=ALL`이면 풀 스캔                               |
| 커넥션 풀         | 미리 열어 두고 빌려 쓴다. 크게 잡기보다 오래 쥐는 코드를 고친다 |
| JPA 변경 감지     | 필드만 바꿔도 커밋 때 UPDATE. 편하지만 동시 요청에 약하다       |
| ACID              | 원자성 · 일관성 · 격리성 · 지속성                               |

다음: [06. 동시성](06-concurrency.md) — 여럿이 동시에 같은 걸 만질 때.

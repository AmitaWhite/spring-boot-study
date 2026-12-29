# 05. 데이터베이스 — 테이블에서 커넥션 풀까지

Spring 코드에서는 `repository.save(order)` 한 줄이지만, 그 아래에는 JPA → JDBC → 커넥션 풀 → TCP → DB 서버 → 버퍼 풀 → 디스크라는 긴 길이 있다.
이 문서는 그 길을 위에서 아래로 한 번 훑는다. 튜닝과 트랜잭션 노트는 이 길의 한 구간씩을 깊게 판다.

> 이 문서가 받쳐 주는 노트: [MySQL 튜닝](../mysql-query-tuning/concept.md) (페이지 · 인덱스 · 실행 계획), [트랜잭션](../transactions/concept.md) (ACID · 커넥션 풀 · JPA 변경 감지), [쓰기 경로](../write-path/concept.md) (페이지 · B+Tree · 버퍼 풀), [내구성](../durability/concept.md) (WAL · 체크포인트), [복제 지연](../replication/concept.md) (트랜잭션).

예제는 절마다 작다. 2절은 회원(`members`) · 주문(`orders`) 표 그림이고, 5-3절은 그 회원 표를 MySQL에 직접 20만 행 만들어 인덱스 전후를 잰다. 8절의 코드는 트랜잭션 노트의 재고(`stock`) 예제, 9절은 계좌 두 개의 이체 그림이다. 4 · 5 · 9절 곳곳의 실측 숫자는 쓰기 경로 · 내구성 노트에서 잰 값을 옮겼고, 그 자리마다 출처를 달았다.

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
- **기본 키(Primary Key)** = 행을 하나로 딱 집어내는 값. 중복 불가, NULL 불가([PostgreSQL 16 용어집 Primary key](https://www.postgresql.org/docs/16/glossary.html#GLOSSARY-PRIMARY-KEY)). 보통 `id`.
- **외래 키(Foreign Key)** = 다른 테이블의 기본 키를 가리키는 열([PostgreSQL 16 용어집 Foreign key](https://www.postgresql.org/docs/16/glossary.html#GLOSSARY-FOREIGN-KEY)). 테이블 사이의 "관계" — 그래서 관계형 DB다.

### 2-2. SQL의 종류

| 분류 | 무엇               | 예                                            |
| ---- | ------------------ | --------------------------------------------- |
| DDL  | 구조 정의          | `CREATE TABLE`, `ALTER TABLE`, `CREATE INDEX` |
| DML  | 데이터 조회 · 변경 | `SELECT`, `INSERT`, `UPDATE`, `DELETE`        |
| TCL  | 트랜잭션 제어      | `BEGIN`, `COMMIT`, `ROLLBACK`                 |
| DCL  | 권한               | `GRANT`, `REVOKE`                             |

SQL은 **무엇을** 원하는지만 쓰는 언어다("이메일이 X인 회원"). **어떻게** 찾을지(처음부터 다 읽을지, 인덱스를 쓸지)는 DB의 옵티마이저가 정한다([6절 쿼리가 실행되는 과정과 실행 계획](#6-쿼리가-실행되는-과정과-실행-계획)).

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
- **트랜잭션은 커넥션 단위다.** `BEGIN` ~ `COMMIT`은 같은 커넥션 위에서 일어나야 한다. Spring이 `@Transactional` 메서드 동안 커넥션 하나를 스레드에 묶어 두는 이유다([Spring Framework 6.2 `DataSourceTransactionManager` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/jdbc/datasource/DataSourceTransactionManager.html)).

이 레포의 MySQL · PostgreSQL 실습은 Docker 컨테이너로 DB 서버를 띄운다(트랜잭션 실습: `docs/notes/transactions/docker-compose.yml`).

---

## 4. 페이지와 버퍼 풀 — 데이터가 실제로 놓이는 곳

### 4-1. 페이지 — DB가 읽고 쓰는 단위

DB는 행 하나씩 디스크를 읽지 않는다. **페이지**라는 고정 크기 덩어리 단위로 읽고 쓴다. 아래는 MySQL 클라이언트에서 페이지 크기를 물어본 것이다(접속 방법은 [5-3절 직접 해 보기](#5-3-직접-해-보기--20만-건에서-이메일로-찾기)에 있다).

```text
mysql> SELECT @@innodb_page_size;
+--------------------+
| @@innodb_page_size |
+--------------------+
|              16384 |
+--------------------+
```

MySQL InnoDB는 16KB(PostgreSQL은 8KB, [PostgreSQL 16 문서 73.6절](https://www.postgresql.org/docs/16/storage-page-layout.html)). 행이 100바이트라면 한 페이지에 150개쯤 들어간다.
행 하나가 필요해도 **그 행이 든 페이지 전체**를 읽는다 — [01. 컴퓨터 구조](01-computer.md)의 캐시 라인, [02. 운영체제](02-os.md)의 OS 페이지와 같은 원리다.

### 4-2. 버퍼 풀 — DB의 캐시

디스크는 느리니까 DB는 읽은 페이지를 메모리에 남겨 둔다. MySQL에서는 이 공간을 **버퍼 풀**(`innodb_buffer_pool_size`)이라 한다([MySQL 8.0 Buffer Pool](https://dev.mysql.com/doc/refman/8.0/en/innodb-buffer-pool.html)).

- 필요한 페이지가 버퍼 풀에 있으면 디스크에 안 간다. 운영 DB는 적중률이 아주 높게 유지되도록 버퍼 풀을 잡는다. AWS Aurora 문서는 95% 아래로 떨어지면 버퍼 풀을 늘리라고 권한다([AWS Aurora MySQL `hash_table_locks` 대기 이벤트](https://docs.aws.amazon.com/AmazonRDS/latest/AuroraUserGuide/ams-waits.sx-lock-hash-table-locks.html#ams-waits.sx-lock-hash-table-locks.actions.increase-buffer-pool-size)).
- `UPDATE`도 버퍼 풀의 페이지만 고치고 바로 끝낸다. 디스크의 데이터 파일에는 나중에 몰아서 쓴다.
- "그럼 그 사이 죽으면?" → 변경 내용을 **로그(redo log)** 에 먼저 순서대로 적고 `fsync`한다([MySQL 8.0 Redo Log](https://dev.mysql.com/doc/refman/8.0/en/innodb-redo-log.html)). 데이터 파일은 나중에 써도, 로그만 있으면 재시작할 때 복구할 수 있다. 커밋이 빠르면서도 안 사라지는 비결이다(**WAL**, Write-Ahead Logging — [PostgreSQL 16 문서 30.3절](https://www.postgresql.org/docs/16/wal-intro.html)).

### 4-3. 버퍼 풀이 꽉 차면 — 읽으려면 먼저 내보내야 한다

버퍼 풀은 칸 수가 정해져 있다. 64MB면 16KB 페이지 4,096칸이다. 칸이 다 찼는데 디스크에서 새 페이지를 하나 읽어 와야 한다.

> **예측해 보기** — 칸을 비우려고 고른 페이지가 고쳐 놓고 아직 데이터 파일에 쓰지 않은 페이지(**더티 페이지**)라면, 이 읽기 한 번을 위해 디스크에 무슨 일이 생길까?

<details>
<summary>답</summary>

**읽기보다 쓰기가 먼저 온다.** 더티 페이지는 디스크의 사본보다 새것이라 그냥 버리면 변경이 사라진다.

```text
① 내보낼 페이지를 고른다 (가장 오래 안 쓴 것)
② 더티면: 그 페이지를 고친 redo가 디스크에 있는지 확인(없으면 fsync)
          → doublewrite에 사본을 먼저 쓰고 fsync
          → 데이터 파일 제자리에 쓰고 fsync
③ 비운 칸에 새 페이지를 읽어 온다
```

디스크와 같은 깨끗한 페이지였다면 ②가 없다. 버리기만 하면 된다. ②에서 redo가 먼저인 이유는 WAL 규칙이다. 더티 페이지를 데이터 파일에 쓰기 전에, 그 페이지를 고친 로그가 먼저 디스크에 있어야 한다([4-4절 WAL을 조금 더](#4-4-wal을-조금-더--체크포인트와-재시작-복구)).

쓰기 경로 노트에서 이 값을 쟀다. 무작위 PK로 표가 버퍼 풀을 넘자 행 하나당 디스크 읽기가 0.67번 생겼는데, 행당 기다린 시간은 데이터 파일 읽기 7.8µs, 데이터 파일 fsync 320.5µs였다(배경 스레드까지 포함한 대기의 합이라 행 하나의 실제 시간보다 클 수 있다)([쓰기 경로 4-6 무엇이 시간을 먹나](../write-path/concept.md#4-6-무엇이-시간을-먹나--파일마다-기다린-시간)). **느린 건 읽기가 아니라 읽을 자리를 만드는 쓰기였다.** fsync 한 번이 약 1.1ms인 장치의 값이라, 장치마다 크기는 다르다.

</details>

- **LRU 교체**: InnoDB는 가장 오래 안 쓴 페이지(Least Recently Used)부터 내보낸다. 다만 풀 스캔 한 번에 자주 쓰는 페이지가 다 밀려나지 않게, 새로 읽은 페이지는 목록 맨 앞이 아니라 끝에서 3/8쯤 되는 곳에 넣는다(`innodb_old_blocks_pct`, [MySQL 8.0 Making the Buffer Pool Scan Resistant](https://dev.mysql.com/doc/refman/8.0/en/innodb-performance-midpoint_insertion.html)).
- **빈 페이지(free list)**: 배경 스레드(page cleaner)가 더티 페이지를 미리 써 두고 빈 칸을 남겨 둔다([MySQL 8.0 Buffer Pool Flushing](https://dev.mysql.com/doc/refman/8.0/en/innodb-buffer-pool-flushing.html)). 빈 칸이 있으면 읽기는 위 답의 ③(비운 칸에 새 페이지 읽기)만으로 끝난다. 빈 칸이 바닥나면 쿼리를 돌리던 스레드가 ①②(내보낼 페이지 고르기 · 더티면 먼저 쓰기)를 직접 하고 기다린다([MySQL 8.0.46 소스 `buf_LRU_get_free_block`](https://github.com/mysql/mysql-server/blob/mysql-8.0.46/storage/innobase/buf/buf0lru.cc#L1303-L1326)).

직접 보기 — 아래 명령의 출력에서 `pages_total`(전체 칸) · `pages_free`(빈 칸) · `pages_dirty`(더티 페이지)를 찾는다. `pages_dirty`가 어떻게 될지 먼저 적은 뒤 비교한다.

- **실험 준비**: [5-3절 직접 해 보기](#5-3-직접-해-보기--20만-건에서-이메일로-찾기)에서 띄우는 트랜잭션 실습용 MySQL(버퍼 풀 128MB, `docs/notes/transactions/my.cnf`)에서 친다. 5-3절 첫 SQL 블록으로 20만 행을 INSERT한 직후에 한 번, 1분 뒤에 한 번 친다. 결과는 이 문서에 싣지 않았다. 직접 본 두 값을 비교한다.

```sql
-- 설명용 명령 (레포에 없음)
SHOW GLOBAL STATUS LIKE 'Innodb_buffer_pool_pages_%';
```

> 이 개념은 [쓰기 경로 2-3 버퍼 풀보다 표가 커지면](../write-path/concept.md#2-3-버퍼-풀보다-표가-커지면) · [2-4 INSERT 하나가 디스크에 닿기까지](../write-path/concept.md#2-4-insert-하나가-디스크에-닿기까지) · [4-6절 무엇이 시간을 먹나](../write-path/concept.md#4-6-무엇이-시간을-먹나--파일마다-기다린-시간)에서 쓴다.

### 4-4. WAL을 조금 더 — 체크포인트와 재시작 복구

> **예측해 보기** — 커밋 직후 전원이 나갔다. 그 행을 고친 페이지는 버퍼 풀에만 있었다(4-2절 버퍼 풀). 재시작한 MySQL은 무엇을 읽어 그 커밋을 되살릴까? 그리고 커밋마다 redo가 쌓이는데 redo 파일은 왜 끝없이 커지지 않을까?

<details>
<summary>답</summary>

- **재시작 복구**: 마지막 **체크포인트**부터 redo 로그를 끝까지 읽으며 변경을 데이터 페이지에 다시 적용한다([MySQL 8.0 Redo Log](https://dev.mysql.com/doc/refman/8.0/en/innodb-redo-log.html)). 커밋되지 않은 채 남은 변경은 undo 로그로 되돌린다. 그래서 커밋한 행은 살아나고 커밋 안 한 행은 사라진다.
- **안 커지는 이유**: 체크포인트 앞의 redo는 복구에 다시 쓸 일이 없어 잘라 낸다. 그 공간을 다시 쓰므로 redo 전체는 정해 둔 용량(아래 표의 redo 용량) 안에서 돈다. 8.0.30 전에는 파일 두 개를 고리처럼 돌려 썼다.

</details>

| 용어        | 한 줄                                                                                                                                                                                             |
| ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 로그 레코드 | redo의 한 줄. "페이지 X의 이 자리를 이렇게 바꿨다" 같은 **변경분**이다. 로그 끝에 순서대로 붙고 위치마다 번호(LSN)가 붙는다                                                                       |
| WAL 규칙    | 더티 페이지를 데이터 파일에 쓰기 전에, 그 페이지를 고친 로그 레코드가 먼저 디스크에 있어야 한다(4-3절 답의 ②, 더티 페이지 내보내기)                                                               |
| 체크포인트  | "이 LSN까지의 변경은 데이터 파일에 다 내려갔다"는 표시. 복구는 여기서 출발한다                                                                                                                    |
| redo 용량   | [`innodb_redo_log_capacity`](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_redo_log_capacity)(8.0.30부터, 기본 100MB). 체크포인트 뒤에 쌓아 둘 수 있는 redo의 한도 |

redo 용량이 차 가면 InnoDB는 체크포인트를 앞으로 밀려고 더티 페이지를 서둘러 내보낸다. 쓰기가 몰릴 때 갑자기 느려지는 원인 중 하나다. 쓰기 경로 노트는 이 효과가 섞이지 않게 1GB로 올려서 쟀다([쓰기 경로 2-6 실험 장치와 고정한 설정](../write-path/concept.md#2-6-실험-장치와-고정한-설정)). 용량이 크면 복구 때 읽을 redo도 길어질 수 있다([MySQL 8.0 `innodb_log_file_size` 설명](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_log_file_size)). 복구 시간은 이 레포에서 재지 않았다.

**"잃는다"와 "깨진다"는 다르다.**

- **잃는다**: 커밋 때 redo를 fsync하지 않는 설정(`innodb_flush_log_at_trx_commit` = 2 · 0)은 마지막 약 1초의 커밋을 잃는다([MySQL 8.0 설정 정의](https://dev.mysql.com/doc/refman/8.0/en/innodb-parameters.html#sysvar_innodb_flush_log_at_trx_commit)). 2는 OS나 전원이 죽을 때, 0은 mysqld만 죽어도 잃는다. 그래도 남은 데이터는 일관된 상태로 복구된다. 대신 빠르다. binlog를 끈 MySQL에서 커밋 1회가 2.04ms → 0.13ms였다([내구성 9-3 실측 — MySQL](../durability/concept.md#9-3-실측--mysql)).
- **깨진다**: 로그로도 못 고친다. 로그 레코드는 변경분이라 원본 페이지가 멀쩡해야 적용할 수 있는데, 16KB 페이지를 쓰다가 전원이 나가면 반만 쓰인 페이지(찢어진 페이지)가 남을 수 있다. InnoDB의 doublewrite가 사본을 먼저 써 두는 이유다([MySQL 8.0 Doublewrite Buffer](https://dev.mysql.com/doc/refman/8.0/en/innodb-doublewrite-buffer.html), [내구성 8-2 찢어진 페이지를 막는 두 방법](../durability/concept.md#8-2-찢어진-페이지를-막는-두-방법)). doublewrite나 fsync 자체를 끄는 설정이 이쪽이다.
- 앞의 것은 업무 판단으로 고를 수 있고, 뒤의 것은 거의 언제나 잘못이다([내구성 10절 손실을 허용하는 설정](../durability/concept.md#10-손실을-허용하는-설정--정확히-무엇을-잃나)).

> 이 개념은 [내구성 7 fsync가 실패하면](../durability/concept.md#7-fsync가-실패하면--fsyncgate-2018) · [8 WAL — 커밋 = 로그 flush 한 번](../durability/concept.md#8-1-wal--커밋--로그-flush-한-번) · [10절 손실을 허용하는 설정](../durability/concept.md#10-손실을-허용하는-설정--정확히-무엇을-잃나)과 [쓰기 경로 2-6 실험 장치](../write-path/concept.md#2-6-실험-장치와-고정한-설정) · [4-6 무엇이 시간을 먹나](../write-path/concept.md#4-6-무엇이-시간을-먹나--파일마다-기다린-시간) · [9절 PostgreSQL에서는](../write-path/concept.md#9-postgresql에서는)에서 쓴다.

---

## 5. 인덱스 — 책 뒤의 찾아보기

### 5-1. 왜 필요한가

두꺼운 책에서 "트랜잭션"이라는 단어가 나오는 쪽을 찾으려면 두 가지 방법이 있다.

- 1쪽부터 끝까지 넘긴다 → **풀 테이블 스캔**
- 책 뒤의 찾아보기에서 "ㅌ"을 찾아 쪽 번호를 본다 → **인덱스**

인덱스는 "열 값 → 그 행이 있는 위치"를 **정렬해 둔 별도의 자료구조**다.

### 5-2. B+Tree

DB 인덱스는 거의 다 **B+Tree**라는 나무 모양이다(MySQL 문서는 B-tree라고 부른다, [MySQL 8.0 How MySQL Uses Indexes](https://dev.mysql.com/doc/refman/8.0/en/mysql-indexes.html)).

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

[2-1절 테이블](#2-1-테이블) 그림의 `members` 표를 이번에는 실제로 만든다. 열은 그림의 `id` · `email` · `name`에 가입일 `joined`를 더했고, 행은 20만 개(`user1@example.com` ~ `user200000@example.com`)다.

트랜잭션 실습용 MySQL(`docs/notes/transactions`에서 `docker compose up -d`)에 접속해서(`./db.sh mysql`) 해 본다.

- **실험 준비**: 위 명령이 띄우는 MySQL은 `mysql:8.0` 이미지, 버퍼 풀 128MB(`my.cnf`)이고, `./db.sh mysql`은 그 안의 `tx` DB로 들어간다. 순서는 아래 첫 블록(표 만들기 → 20만 행 넣기 → 통계 갱신 → 인덱스 없이 `EXPLAIN ANALYZE`) → 둘째 블록(인덱스 만들기 → 다시 `EXPLAIN ANALYZE` → 표 지우기)이다.
- **출력 읽는 법**: `EXPLAIN ANALYZE`는 실행 단계 하나를 `->` 한 줄로 찍고, 들여 쓴 아래 단계가 위 단계에 행을 넘겨준다. 앞 괄호의 `cost` · `rows`는 옵티마이저가 실행 전에 한 **추정**이고, 뒤 괄호가 **실제**다. `actual time=A..B`는 첫 행이 나올 때까지(A) · 모든 행이 나올 때까지(B) 걸린 ms, `rows`는 그 단계가 실제로 넘긴 행 수, `loops`는 그 단계를 돈 횟수다.

```sql
-- 설명용 예시 (레포에 없음) — ./db.sh mysql에서 친다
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
-- 설명용 예시 (레포에 없음) — 위 블록에 이어서 친다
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
- **복합 인덱스 `(a, b)`는 사전처럼 a 먼저, 같으면 b 순으로 정렬**된다. 그래서 `WHERE b = ?`만으로는 보통 못 쓴다(사전에서 둘째 글자로 찾을 수 없듯이, [MySQL 8.0 Multiple-Column Indexes](https://dev.mysql.com/doc/refman/8.0/en/multiple-column-indexes.html)). 예외로 MySQL 8.0.13부터는 a의 값 종류가 적으면 a를 하나씩 건너뛰며 b를 찾는 **skip scan**이 있다([MySQL 8.0 Skip Scan Range Access Method](https://dev.mysql.com/doc/refman/8.0/en/range-optimization.html#range-access-skip-scan)) → [MySQL 튜닝 노트](../mysql-query-tuning/concept.md).

### 5-5. 클러스터드 인덱스 (InnoDB)

InnoDB는 **테이블 자체가 기본 키 순서의 B+Tree**다. 잎 노드에 행 전체가 들어 있다(클러스터드 인덱스, [MySQL 8.0 Clustered and Secondary Indexes](https://dev.mysql.com/doc/refman/8.0/en/innodb-index-types.html)).
다른 인덱스(보조 인덱스)의 잎에는 행 대신 **기본 키 값**이 들어 있어서, 보조 인덱스로 찾은 뒤 기본 키로 한 번 더 찾아간다.
→ 자세히는 [MySQL 튜닝 6절 B+Tree와 클러스터드 인덱스](../mysql-query-tuning/concept.md#6-btree와-클러스터드-인덱스).

트랜잭션 노트에서 중요한 연결고리: **InnoDB의 행 락은 실은 인덱스 항목에 거는 락이다**([MySQL 8.0 Record Locks](https://dev.mysql.com/doc/refman/8.0/en/innodb-locking.html#innodb-record-locks)). 인덱스가 없는 열로 `UPDATE ... WHERE`를 하면 훑고 지나간 모든 행이 잠긴다([MySQL 8.0 Locks Set by Different SQL Statements](https://dev.mysql.com/doc/refman/8.0/en/innodb-locks-set.html), 트랜잭션 runbook의 "인덱스 없는 UPDATE — 다른 행까지 잠긴다" 절에서 실측).

### 5-6. B+트리에 넣을 때 — 페이지 분할과 채움

INSERT도 찾기처럼 루트에서 내려가 **값이 들어갈 리프**를 찾는다. 리프는 키 순서로 정렬돼 있으니 새 행은 그 자리에 끼워야 한다. 리프에 빈자리가 없으면 **페이지 분할**이 일어난다. 새 페이지를 하나 열고 행을 나눠 담는다.

아래 숫자는 쓰기 경로 노트의 실험에서 옮겼다. 표는 5-3절의 회원 표가 아니라 `id` · `user_id` · `created_at` · `payload` 네 열(행 약 150바이트)짜리이고, 쓰기 경로 노트가 비교한 다섯 PK 가운데 auto_increment와 UUIDv4 둘만 가져왔다.

> **예측해 보기** — 100만 행을 PK만 바꿔 두 번 넣었다. 한 번은 `BIGINT AUTO_INCREMENT`(1, 2, 3, …), 한 번은 무작위 UUID(UUIDv4, `BINARY(16)`)다. 리프 페이지는 평균 몇 % 찼을까? UUIDv4의 PK 인덱스는 auto_increment의 몇 배일까? (UUIDv4가 8바이트 긴 것만으로는 약 6% 차이다.)

<details>
<summary>답</summary>

| PK             | 리프 채움 | PK 인덱스         |
| -------------- | --------- | ----------------- |
| auto_increment | 92%       | 148MB             |
| UUIDv4         | **65%**   | **254MB** (1.7배) |

버퍼 풀 1GB에서 잰 값이다([쓰기 경로 3절 다 메모리에 들어갈 때](../write-path/concept.md#3-다-메모리에-들어갈-때--구조의-차이)).

```text
순서대로 (1, 2, 3, ...)                   무작위
[1..80 꽉 참] + 81                        [10 .. 90 꽉 참] + 47
→ 오른쪽에 새 페이지를 열어 81만 넣는다       → 페이지를 반으로 나눈다
[1..80 꽉 참][81 ]                        [10..47 반][52..90 반]
```

- **순서대로 늘어나는 PK**는 언제나 오른쪽 끝에 붙는다. 앞 페이지는 꽉 찬 채로 남는다.
- **무작위 PK**는 가운데에 끼우니 나뉜 두 페이지가 반씩 찬 채로 시작한다. 평균이 약 69%(ln 2)로 모인다는 분석이 있고, 실측 65%가 그 근처다.

</details>

- **채움(fill factor)**: 페이지를 얼마나 채워 두나. InnoDB는 나중의 수정을 위해 페이지의 1/16을 비워 둔다(순서대로 넣어도 약 94%까지, [MySQL 8.0 Physical Structure of an InnoDB Index](https://dev.mysql.com/doc/refman/8.0/en/innodb-physical-structure.html)). PostgreSQL B-트리는 처음 만들 때와 오른쪽 끝에 붙일 때 리프를 기본 90%까지만 채운다(fillfactor 90, [PostgreSQL 16 CREATE INDEX](https://www.postgresql.org/docs/16/sql-createindex.html#INDEX-RELOPTION-FILLFACTOR)).
- **덜 차면 다 비싸진다**: 같은 행에 페이지가 더 필요하다 → 인덱스가 커지고, 버퍼 풀에 들어가는 행이 줄고, 표가 버퍼 풀을 넘으면 4-3절의 "읽으려면 먼저 내보내기"가 생긴다. 64MB 버퍼 풀에 150만 행을 넣었더니 auto_increment는 약 33초에 끝났고, UUIDv4는 360초 상한까지 약 100만 행밖에 못 넣었다([쓰기 경로 4-2 결과 — 속도와 디스크 읽기](../write-path/concept.md#4-2-결과--속도와-디스크-읽기)).
- **시간순 UUID(v7)는 대체로 auto_increment 쪽이다**([RFC 9562 5.7절](https://www.rfc-editor.org/rfc/rfc9562#section-5.7)). 다만 여러 스레드가 동시에 넣으면 같은 밀리초 안의 값이 섞여 채움이 64%까지 떨어졌다([쓰기 경로 5절 여럿이 동시에 넣으면](../write-path/concept.md#5-여럿이-동시에-넣으면--uuidv7도-흩어진다)).

> 이 개념은 [쓰기 경로 2-2 페이지 분할](../write-path/concept.md#2-2-페이지-분할--꽉-찬-페이지에-끼워-넣으면) · [3 다 메모리에 들어갈 때](../write-path/concept.md#3-다-메모리에-들어갈-때--구조의-차이) · [5절 여럿이 동시에 넣으면](../write-path/concept.md#5-여럿이-동시에-넣으면--uuidv7도-흩어진다)에서 쓴다.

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

**실행 계획**(`EXPLAIN`)은 옵티마이저가 고른 방법을 보여 준다([MySQL 8.0 EXPLAIN Output Format](https://dev.mysql.com/doc/refman/8.0/en/explain-output.html)). 느린 쿼리를 보면 제일 먼저 본다.

| `EXPLAIN`의 열 | 뜻                                                                                                                             |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| `type`         | 접근 방법. 좋은 순: `const`(PK로 1건) > `ref`(인덱스 같다 비교) > `range`(인덱스 범위) > `index`(인덱스 전체) > `ALL`(풀 스캔) |
| `key`          | 실제로 쓴 인덱스. `NULL`이면 안 씀                                                                                             |
| `rows`         | 읽을 것으로 **추정**한 행 수                                                                                                   |
| `Extra`        | `Using where`(읽고 나서 거름), `Using index`(인덱스만으로 끝냄), `Using filesort`(따로 정렬)                                   |

5-3절 이메일 찾기 실험을 `EXPLAIN`(ANALYZE 없이)으로 보면 인덱스 없는 쪽은 `type=ALL, key=NULL, rows=199423`, 인덱스 있는 쪽은 `type=ref, key=idx_members_email, rows=1`이었다.
`EXPLAIN ANALYZE`는 실제로 실행해서 **추정(rows)과 실제(actual rows)** 를 나란히 보여 준다([MySQL 8.0 EXPLAIN ANALYZE](https://dev.mysql.com/doc/refman/8.0/en/explain.html#explain-analyze)). 둘이 크게 다르면 통계가 낡았다는 신호다.
→ [MySQL 튜닝 노트](../mysql-query-tuning/README.md)가 이걸 실습 10개로 판다.

---

## 7. 커넥션과 커넥션 풀

### 7-1. 커넥션은 비싸다

DB 커넥션 하나를 새로 맺으려면

1. TCP 연결(왕복 1번, [RFC 9293 3.5절](https://www.rfc-editor.org/rfc/rfc9293#section-3.5)) + TLS면 더
2. 로그인(사용자 · 비밀번호 확인, 왕복 여러 번)
3. DB 서버가 세션을 만든다(MySQL은 연결마다 서버 스레드 하나([MySQL 8.0 Connection Interfaces](https://dev.mysql.com/doc/refman/8.0/en/connection-interfaces.html)), PostgreSQL은 **프로세스 하나**([PostgreSQL 16 문서 52.2절](https://www.postgresql.org/docs/16/connect-estab.html)))

수 ms~수십 ms가 걸린다. 쿼리 자체(0.1ms)보다 훨씬 비싸다.

### 7-2. 커넥션 풀 — 미리 열어 두고 빌려 쓴다

```text
요청 스레드           HikariCP (풀 크기 10)                DB
 T1 ─ getConnection ▶ [■ 사용][■][■][□ 빈][□]... ◀═ TCP 10개 ═▶
 T2 ─ ...               빈 게 없으면 connection-timeout 까지 대기
 T1 ─ close() ──────▶   실제로 끊지 않고 풀에 반납
```

- Spring Boot는 기본으로 **HikariCP**를 쓴다([Spring Boot 3.5 Supported Connection Pools](https://docs.spring.io/spring-boot/3.5/reference/data/sql.html#data.sql.datasource.connection-pool)). 기본 최대 크기 `maximum-pool-size` = 10, 빈 커넥션을 기다리는 시간 `connection-timeout` = 30초([HikariCP 6.3.3 README](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/README.md)).
- 코드에서 `connection.close()`를 불러도 실제로 끊지 않고 **풀에 돌려준다**([HikariCP 6.3.3 `ProxyConnection.close()`](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/src/main/java/com/zaxxer/hikari/pool/ProxyConnection.java#L238-L270)).
- 풀이 비면 다음 요청은 기다리고, 시간 안에 못 얻으면 `SQLTransientConnectionException: Connection is not available, request timed out`([HikariCP 6.3.3 `HikariPool`](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/src/main/java/com/zaxxer/hikari/pool/HikariPool.java#L712-L713)).

### 7-3. 풀은 크다고 좋은 게 아니다

"요청이 많으니 풀을 200으로" 하면 대개 더 나빠진다.

- DB 서버의 CPU 코어는 몇 개뿐이다. 동시에 쿼리 200개를 받아도 몇 개씩밖에 못 돌리고, 나머지는 DB 안에서 줄 서며 서로 락 · 캐시를 다툰다([HikariCP 위키 About Pool Sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)).
- DB에는 연결 수 상한(MySQL `max_connections`, [MySQL 8.0 Too many connections](https://dev.mysql.com/doc/refman/8.0/en/too-many-connections.html))이 있다. 앱 서버 10대 × 200 = 2,000.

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

위 그림의 `OrderRepository`는 서문의 `repository.save(order)`를 층별로 펼쳐 보인 설명용 이름이다. 8-1 ~ 8-3의 코드는 예제를 트랜잭션 노트의 **재고**로 바꾼다. 8-2의 함정이 그 노트의 재고 실험으로 바로 이어지기 때문이다. 재고 표는 한 행에 `id`와 남은 수량 `quantity`가 있고, 그 실험은 재고 100개에서 시작한다. 레포의 실제 표 이름은 `tx_stock`(엔티티 `Stock`)인데 여기서는 줄여 `stock`이라 쓴다.

### 8-1. JDBC — 맨 아래 표준

```java
// 설명용 예시 (레포에 없음)
try (Connection con = dataSource.getConnection();
     PreparedStatement ps = con.prepareStatement(
         "UPDATE stock SET quantity = quantity - 1 WHERE id = ?")) {
    ps.setLong(1, id);          // ? 자리에 값을 넣는다
    int updated = ps.executeUpdate();
}
```

`?` 자리표시자(`PreparedStatement`)를 쓰는 이유: 사용자 입력을 SQL 문자열에 이어 붙이면 입력값에 SQL을 섞어 넣는 공격(**SQL 인젝션**)이 가능해진다. 자리표시자는 값을 "값으로만" 보낸다([OWASP SQL Injection Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/SQL_Injection_Prevention_Cheat_Sheet.html#parameterized-queries)).

"값으로만"이 서버가 `?`를 받는다는 뜻인지, 드라이버가 서버에 실제로 무엇을 보내는지는 실무 노트 [MyBatis 2절 `#{}`와 `${}` — 서버는 무엇을 받나](../mybatis/concept.md#2-와---서버는-무엇을-받나)에서 잰다.

### 8-2. JPA · Hibernate — 객체로 다루기

JPA는 테이블 행을 자바 객체(**엔티티**)로 다루게 해 준다. 알아 둘 핵심 두 가지:

**영속성 컨텍스트(1차 캐시)** — 트랜잭션 동안 읽은 엔티티를 기억해 둔다. 같은 id를 다시 찾으면 DB에 안 가고 기억한 객체를 준다([Jakarta Persistence 3.1 명세 3.1절](https://jakarta.ee/specifications/persistence/3.1/jakarta-persistence-spec-3.1#a1062)).

**변경 감지(dirty checking)** — 엔티티의 필드를 바꾸기만 하면 `save()`를 안 불러도 **트랜잭션이 끝날 때(커밋 직전, flush)** Hibernate가 바뀐 걸 찾아 `UPDATE`를 보낸다([Jakarta Persistence 3.1 명세 3.2.4절](https://jakarta.ee/specifications/persistence/3.1/jakarta-persistence-spec-3.1#a1955)).

```java
// 설명용 예시 (레포에 없음) — 실제 코드는 tx/lab/StockService.java · naive()
@Transactional
public void sell(long id) {
    Stock stock = repository.findById(id).orElseThrow();  // SELECT
    stock.decrease();                                      // 자바 객체만 바뀜
}   // ← 메서드가 끝나 커밋할 때: UPDATE stock SET quantity = ? WHERE id = ?
```

편하지만 함정이 있다. 이 코드는 "읽고 → 자바에서 빼고 → 나중에 쓰기"라서 [03. JVM](03-jvm.md)의 `count++`와 같은 구조다. 두 요청이 동시에 오면 하나가 사라진다(갱신 분실). 트랜잭션 노트의 재고 실험이 정확히 이 코드로 100건 중 87건을 잃어버린다.

### 8-3. Spring Data JPA

`interface StockRepository extends JpaRepository<Stock, Long>`만 선언하면 `findById`, `save`, `findAll` 같은 구현을 Spring이 만들어 준다([Spring Data JPA 3.5 Getting Started](https://docs.spring.io/spring-data/jpa/reference/3.5/jpa/getting-started.html)). 메서드 이름(`findByEmail`)이나 `@Query`로 쿼리를 추가한다([Spring Data JPA 3.5 Query Methods](https://docs.spring.io/spring-data/jpa/reference/3.5/jpa/query-methods.html#jpa.query-methods.query-creation)).

---

## 9. 트랜잭션 맛보기

**트랜잭션** = "여러 작업을 하나로 묶어서, **전부 되거나 전부 안 되게**" 하는 단위.

아래 `accounts`는 설명용 표다. 계좌 `'A'` · `'B'` 두 행에 잔액 `balance`가 있다.

```sql
-- 설명용 예시 (레포에 없음)
BEGIN;
UPDATE accounts SET balance = balance - 10000 WHERE id = 'A';   -- A 출금
UPDATE accounts SET balance = balance + 10000 WHERE id = 'B';   -- B 입금
COMMIT;      -- 둘 다 확정. 중간에 문제가 생기면 ROLLBACK 으로 둘 다 취소
```

출금만 되고 입금 전에 서버가 죽으면 돈이 사라진다. 트랜잭션은 이런 일이 없게 한다. 성질을 **ACID**로 부른다([PostgreSQL 16 용어집 ACID](https://www.postgresql.org/docs/16/glossary.html#GLOSSARY-ACID)).

| 글자 | 이름                 | 한 줄                                                      |
| ---- | -------------------- | ---------------------------------------------------------- |
| A    | Atomicity (원자성)   | 전부 되거나 전부 안 되거나                                 |
| C    | Consistency (일관성) | 규칙(제약 조건 · 잔액 ≥ 0 등)을 깨는 상태로 끝나지 않는다  |
| I    | Isolation (격리성)   | 동시에 도는 트랜잭션이 서로의 중간 상태를 (얼마나) 안 보나 |
| D    | Durability (지속성)  | 커밋한 건 서버가 죽어도 남는다 (redo log + fsync)          |

> **커밋 하나에 로그가 둘이다.** MySQL 8.0은 redo 말고도 복제 · 시점 복구용 **binlog**(바이너리 로그)를 기본으로 켜 두고, 기본 설정이면 커밋마다 둘 다 fsync한다([MySQL 8.0 The Binary Log](https://dev.mysql.com/doc/refman/8.0/en/binary-log.html): `log_bin` ON · `sync_binlog=1`). 그래서 커밋 1회가 binlog를 끈 쪽보다 길다(3.55ms 대 2.04ms, [내구성 9-3 실측 — MySQL](../durability/concept.md#9-3-실측--mysql)). binlog가 레플리카로 건너가는 길은 [복제 2-2 한 줄이 건너가는 길](../replication/concept.md#2-2-한-줄이-건너가는-길)에서 본다.

기본값은 MySQL 클라이언트에서 직접 물어볼 수 있다(5-3절의 트랜잭션 실습용 MySQL에서 친다).

```text
mysql> SELECT @@innodb_page_size, @@transaction_isolation,
    ->        @@autocommit, @@version;
+--------------------+-------------------------+--------------+-----------+
| @@innodb_page_size | @@transaction_isolation | @@autocommit | @@version |
+--------------------+-------------------------+--------------+-----------+
|              16384 | REPEATABLE-READ         |            1 | 8.0.46    |
+--------------------+-------------------------+--------------+-----------+
```

`autocommit = 1`이 기본이라 `BEGIN` 없이 보낸 SQL은 **문장 하나가 곧 트랜잭션 하나**다([MySQL 8.0 autocommit, Commit, and Rollback](https://dev.mysql.com/doc/refman/8.0/en/innodb-autocommit-commit-rollback.html)). Spring의 `@Transactional`은 메서드 시작에 autocommit을 끄고(`setAutoCommit(false)` — `BEGIN`과 같은 효과, [Spring `DataSourceTransactionManager` (v6.2.19 원본)](https://github.com/spring-projects/spring-framework/blob/v6.2.19/spring-jdbc/src/main/java/org/springframework/jdbc/datasource/DataSourceTransactionManager.java#L290-L299)), 끝나면 `COMMIT`(런타임 예외 · `Error`면 `ROLLBACK`, 체크 예외는 기본이 `COMMIT` — [Spring Framework 6.2 Rolling Back (v6.2.19 원본)](https://github.com/spring-projects/spring-framework/blob/v6.2.19/framework-docs/modules/ROOT/pages/data-access/transaction/declarative/rolling-back.adoc))한다.

여기서 가장 어려운 건 **I(격리성)** 다. 완벽하게 격리하면 느려지고, 덜 격리하면 이상한 일이 생긴다. 그 줄다리기가 [트랜잭션 노트](../transactions/concept.md)의 본론이다. 처음이면 1시간짜리 [학습판(study.md)](../transactions/study.md)부터 한다. 예외가 나면 왜 롤백되고 왜 안 되는지는 [기초 08](08-exceptions.md)이 먼저다.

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

### 할 수 있다

- [ ] 5-3절대로 MySQL에 20만 행을 넣고, 인덱스 전후의 `EXPLAIN ANALYZE`에서 `Table scan`과 `Index lookup`, 읽은 행 수와 `actual time`을 비교할 수 있다
- [ ] `EXPLAIN`의 `type` · `key` · `rows`를 보고 풀 스캔인지 인덱스를 썼는지 말할 수 있다
- [ ] `SHOW GLOBAL STATUS LIKE 'Innodb_buffer_pool_pages_%'`에서 전체 · 빈 · 더티 페이지 수를 찾고, INSERT 직후와 1분 뒤의 `pages_dirty`를 비교해 설명할 수 있다
- [ ] `SELECT @@innodb_page_size, @@transaction_isolation, @@autocommit`으로 페이지 크기 · 격리 수준 · autocommit을 확인하고, `@Transactional`이 autocommit을 어떻게 다루는지 말할 수 있다
- [ ] 8-2절의 `sell()`처럼 "읽고 → 자바에서 빼고 → 커밋 때 쓰는" 코드를 보고, 동시 요청에서 갱신이 왜 사라지는지 `count++`와 이어서 짚을 수 있다

### 지금은 건너뛰어도 되는 것

| 주제                                                              | 이런 일이 생기면 펼친다                                                          | 어디서                                                                                                                                                 |
| ----------------------------------------------------------------- | -------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 버퍼 풀 교체의 속사정 — LRU의 3/8 지점 · page cleaner (4-3)       | `Innodb_buffer_pool_pages_free`가 바닥에 붙은 채 쿼리가 느려질 때                | [쓰기 경로 2-3](../write-path/concept.md#2-3-버퍼-풀보다-표가-커지면) · [4-6절](../write-path/concept.md#4-6-무엇이-시간을-먹나--파일마다-기다린-시간) |
| 체크포인트 · 재시작 복구와 `innodb_flush_log_at_trx_commit` (4-4) | 커밋을 빠르게 하려고 로그 fsync 설정을 바꾸자는 말이 나올 때                     | [내구성 10절](../durability/concept.md#10-손실을-허용하는-설정--정확히-무엇을-잃나)                                                                    |
| 페이지 분할과 채움 (5-6)                                          | PK를 무작위 UUID로 하자는 말이 나오거나, 행이 늘수록 INSERT가 느려질 때          | [쓰기 경로 3절](../write-path/concept.md#3-다-메모리에-들어갈-때--구조의-차이)                                                                         |
| skip scan (5-4)                                                   | 복합 인덱스 `(a, b)`인데 `WHERE b = ?`만으로도 인덱스를 쓴다고 나올 때           | [MySQL 튜닝 노트](../mysql-query-tuning/concept.md)                                                                                                    |
| binlog — 커밋 하나에 로그가 둘 (9절)                              | 레플리카 · 시점 복구 설정을 보거나, binlog를 끄면 커밋이 빨라지냐는 말이 나올 때 | [복제 2-2절](../replication/concept.md#2-2-한-줄이-건너가는-길), [내구성 9-3절](../durability/concept.md#9-3-실측--mysql)                              |

다음: [06. 동시성](06-concurrency.md) — 여럿이 동시에 같은 걸 만질 때.

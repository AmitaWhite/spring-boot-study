# 실패 신호 런북 — 실험을 직접 돌려 보기

[concept.md](concept.md)의 결과를 만든 실험을 다시 돌리는 절차다. 명령, 걸리는 시간, 출력 읽는 법, 결과가 흔들리는 곳을 적었다.

> **먼저 읽으면 좋은 것**
>
> - [concept.md](concept.md) 2절 — 서비스 다섯과 실패 처리 일곱 가지
> - [기초 08. 자바 예외](../basics/08-exceptions.md)

> **이 런북의 출력은 어느 실행인가**
>
> - 2026-12-23에 돌렸다. 시나리오마다 새 JVM이다.
> - 모든 시나리오를 **H2와 MySQL에서 한 번씩** 돌려 비교했다. 이 노트의 실패(중복 키 · 빈 값 · 없는 쿠폰)에서 행 수 · 예외 이름 · 플래그는 두 DB에서 같았다. 다른 곳은 `zero`의 (2)(MySQL만 있음)와 `trace`의 DB 오류 메시지 문구뿐이다.
> - `signals` · `catch` · `loop` · `fix` · `where`는 PostgreSQL에서도 돌렸다(⑨). 결과가 크게 다르다.
> - `signals`는 MySQL에서 네 번 돌려 출력이 글자 하나까지 같았다. 시간을 재는 실험이 없어서 흔들릴 곳이 없다.

## 목차

- [0. 준비](#0-준비)
- [① signals — 실패 신호 지도](#-signals--실패-신호-지도)
- [② join — 참여](#-join--참여)
- [③ catch — 바깥에서 잡기](#-catch--바깥에서-잡기)
- [④ MySQL vs PostgreSQL — 실패한 문장 뒤에 계속하면](#-mysql-vs-postgresql--실패한-문장-뒤에-계속하면)
- [⑤ loop — List 저장 중간 실패](#-loop--list-저장-중간-실패)
- [⑥ zero — mapper 반환값 · BATCH](#-zero--mapper-반환값--batch)
- [⑦ 로그로 실패 위치 찾기](#-로그로-실패-위치-찾기)
- [⑧ fix — 고친 통합 메서드](#-fix--고친-통합-메서드)
- [⑨ PostgreSQL에서 Java로](#-postgresql에서-java로)
- [9. 정리](#9-정리)

---

## 0. 준비

**H2만 쓸 때는 준비가 없다.** 레포 루트(클론한 폴더, `build.gradle`이 있는 곳)에서 바로 돌린다. 첫 실행은 컴파일 때문에 30초쯤, 그 뒤는 시나리오마다 5 ~ 10초다.

```bash
./gradlew -q failLab -Pscenario=signals
```

시나리오는 `signals` · `fix` · `join` · `catch` · `loop` · `trace` · `zero` · `where`. MySQL로 돌리려면 `-Pargs='--fl.db=mysql'`, PostgreSQL은 `-Pargs='--fl.db=postgres'`를 붙인다(`zero`는 MySQL · H2 전용).

**MySQL · PostgreSQL**은 노트 폴더의 compose 파일로 띄운다. 이미지는 `mysql:8.0` · `postgres:16-alpine`(트랜잭션 노트와 같은 것), 포트는 `127.0.0.1:3309` · `5434`다. 레포 루트에서 노트 폴더로 옮겨 가 띄우고, `./gradlew`를 돌릴 수 있게 루트로 돌아온다.

```bash
cd docs/notes/failure-signals
docker compose up -d --wait
cd -
```

다 쓰면 내린다([9. 정리](#9-정리)). `-v`로 데이터까지 지운다.

코드 위치는 `src/fail/java/com/example/demo/notes/fail/`다. 이 실험 전용 소스 세트라 MyBatis는 레포 앱(`DemoApplication`)의 클래스패스에 들어가지 않는다.

**받은 것.** MyBatis 스타터(`mybatis-spring-boot-starter:3.0.5`)는 캐시 노트에서 이미 받은 것이다. **PostgreSQL JDBC 드라이버**(`org.postgresql:postgresql`, Spring Boot가 고른 42.7.11, 약 1.1MB)는 2026-12-23에 이 노트의 ⑨ 실험 때문에 새로 받았다. `failRuntimeOnly`라 이 소스 세트에만 들어간다.

| 파일                                 | 하는 일                                               |
| ------------------------------------ | ----------------------------------------------------- |
| `FailLab`                            | 시나리오 이름으로 실험을 고른다. DB 설정도 여기서     |
| `OrderFacade`                        | 고치기 전 통합 메서드 (반환값을 안 본다)              |
| `FixedOrderFacade`                   | 고친 통합 메서드 (9절)                                |
| `CatchingFacade`                     | 바깥에서 catch하는 통합 메서드 (5절)                  |
| `svc/*Service`                       | 서비스 다섯 + `@Transactional`이 붙은 `TxItemService` |
| `mapper/*Mapper`                     | 어노테이션 mapper (`@Insert` · `@Update`)             |
| `Db`                                 | 테이블 비우기 · 실패 씨앗 넣기 · 행 수 세기           |
| `sc/*Lab`                            | 시나리오마다 하나                                     |
| `src/fail/resources/fail-schema.sql` | 테이블 다섯. H2 · MySQL · PostgreSQL에서 돈다         |

---

## ① signals — 실패 신호 지도

```bash
./gradlew -q failLab -Pscenario=signals
```

경우마다 테이블을 비우고, 실패 씨앗을 넣고(예: `INSERT INTO delivery VALUES (1, 'seed')`), 행 수를 센 다음, 통합 메서드를 부르고, 다시 센다. **"새 행"은 그 차이**다. 다섯 숫자는 `orders · order_item · delivery · point_log · 쓴 쿠폰` 순서다. 쿠폰은 행이 새로 생기지 않고 `used`가 1로 바뀌어서, "쓴 것으로 바뀐 쿠폰 수"를 센다.

출력은 [concept 3절](concept.md#3-실패-신호-지도--무엇이-남나)에 전부 있다.

읽는 법:

- `새 행 0 0 0 0 0` = 전부 롤백.
- 숫자가 하나라도 있으면 커밋. 대조군 `1 3 1 1 1`과 비교해 빠진 곳이 실패한 서비스다.
- `rollback-only=-`는 통합 메서드가 예외로 끝나 플래그를 못 찍은 경우다. 이 시나리오에는 안쪽 `@Transactional`이 없어서 값이 찍히면 늘 `false`다. 의미 있는 비교는 ③ catch에 있다.
- `[PointService] …` 같은 줄은 서비스가 직접 찍은 로그다. 실제 코드라면 `log.warn` 한 줄에 해당한다.

---

## ② join — 참여

```bash
./gradlew -q failLab -Pscenario=join
```

서비스 안에서 `TransactionSynchronizationManager.isActualTransactionActive()`와 `getCurrentTransactionName()`을 찍는다. 출력은 [concept 4절](concept.md#4-참여--transactional이-없는-서비스도-같은-트랜잭션인가).

처음에는 커넥션(세션) 번호도 찍었는데 뺐다. 트랜잭션 없이 불러도 커넥션 풀이 같은 커넥션을 다시 내주는 경우가 많아서, "번호가 같다"가 참여의 증거가 되지 못했다. 검토자가 다시 재 봐도 MySQL에서 트랜잭션 안 · 밖이 같은 번호였다. 대신 (b) · (c)의 **남은 행 수**(2 대 0)로 참여를 보인다. (a)의 `트랜잭션=true` 줄은 "트랜잭션이 걸린 스레드에서 돌았다"까지만 보여 준다.

---

## ③ catch — 바깥에서 잡기

```bash
./gradlew -q failLab -Pscenario=catch
```

출력은 [concept 5절](concept.md#5-바깥에서-catch하면--안쪽의-transactional이-가른다). 경우는 (a) ~ (e) 다섯이다. (d)(체크 예외)와 (e)(`setRollbackOnly()` 후 정상 반환)는 검토 뒤에 더했다. `끝나기 직전 rollback-only`는 바깥 메서드의 마지막 줄에서 `TransactionAspectSupport.currentTransactionStatus().isRollbackOnly()`를 찍은 값이다.

---

## ④ MySQL vs PostgreSQL — 실패한 문장 뒤에 계속하면

Docker로 두 DB를 띄운 뒤(0. 준비), 스크립트가 있는 노트 폴더로 옮겨 가서 돌린다. 레포 루트에서:

```bash
cd docs/notes/failure-signals
./sql/after-error.sh
cd -
```

같은 SQL 순서(1 넣고 → 1 다시 → 2 넣고 → `COMMIT` → 행 수)를 MySQL과 PostgreSQL에 보내고, PostgreSQL에는 저장점 버전을 하나 더 보낸다. 결과는 몇 번을 돌려도 같다.

```text
=== MySQL 8.0 — 1 넣고, 1 다시(중복), 2 넣고, COMMIT
BEGIN
Query OK, 0 rows affected (0.00 sec)
INSERT INTO t VALUES (1)
Query OK, 1 row affected (0.00 sec)
INSERT INTO t VALUES (1)
ERROR 1062 (23000) at line 4: Duplicate entry '1' for key 't.PRIMARY'
INSERT INTO t VALUES (2)
Query OK, 1 row affected (0.00 sec)
COMMIT
Query OK, 0 rows affected (0.01 sec)
SELECT COUNT(*) AS rows_left FROM t
+-----------+
| rows_left |
+-----------+
|         2 |
+-----------+
1 row in set (0.00 sec)

=== PostgreSQL 16 — 같은 순서
BEGIN;
BEGIN
INSERT INTO t VALUES (1);
INSERT 0 1
INSERT INTO t VALUES (1);
ERROR:  duplicate key value violates unique constraint "t_pkey"
DETAIL:  Key (id)=(1) already exists.
INSERT INTO t VALUES (2);
ERROR:  current transaction is aborted, commands ignored until end of
        transaction block
COMMIT;
ROLLBACK
SELECT COUNT(*) AS rows_left FROM t;
 rows_left
-----------
         0
(1 row)

=== PostgreSQL 16 — 중복 앞에 SAVEPOINT, 실패하면 거기로 되돌리고 계속
BEGIN;
BEGIN
INSERT INTO t VALUES (1);
INSERT 0 1
SAVEPOINT before_dup;
SAVEPOINT
INSERT INTO t VALUES (1);
ERROR:  duplicate key value violates unique constraint "t_pkey"
DETAIL:  Key (id)=(1) already exists.
ROLLBACK TO SAVEPOINT before_dup;
ROLLBACK
INSERT INTO t VALUES (2);
INSERT 0 1
COMMIT;
COMMIT
SELECT COUNT(*) AS rows_left FROM t;
 rows_left
-----------
         2
(1 row)
```

(PostgreSQL의 `current transaction is aborted …` 메시지는 한 줄인데 접었다. 출력의 `rows_left` 머리줄 끝 공백은 지웠다.)

읽는 법: psql은 명령마다 서버가 돌려준 **명령 태그**를 찍는다. `COMMIT;` 아래 줄이 `COMMIT`이면 커밋, **`ROLLBACK`이면 서버가 커밋 요청을 롤백으로 처리했다**는 뜻이다. `ROLLBACK TO SAVEPOINT` 아래의 `ROLLBACK`은 저장점까지만 되돌렸다는 태그다.

함정 하나: 처음에는 `docker exec … psql … 2>&1`로 바깥에서 출력을 합쳤는데, 표준 출력과 오류 출력의 순서가 섞여 `ERROR`가 엉뚱한 문장 아래 찍혔다. 스크립트는 컨테이너 **안에서** `sh -c '… 2>&1'`로 합친다.

---

## ⑤ loop — List 저장 중간 실패

```bash
./gradlew -q failLab -Pscenario=loop
./gradlew -q failLab -Pscenario=loop -Pargs='--fl.db=mysql'
```

`TransactionTemplate` 하나 안에서 `ItemService.saveAll`을 부르고, 끝나면 `order_item`에 남은 상품 코드를 순서대로 찍는다. 출력은 [concept 6-1](concept.md#6-1-어디서-잡느냐로-남는-행이-정해진다). H2 · MySQL 결과가 같다. `커밋 예외 없음`은 `commit`이 예외 없이 돌아왔다는 뜻이고, 실제로 남은 행은 따로 센다. PostgreSQL에서는 이 둘이 갈린다(⑨).

---

## ⑥ zero — mapper 반환값 · BATCH

```bash
./gradlew -q failLab -Pscenario=zero -Pargs='--fl.db=mysql'
```

(2) `useAffectedRows` 비교는 MySQL일 때만 돈다. 같은 UPDATE를 접속 문자열만 바꿔 JDBC로 직접 보낸다. MyBatis의 update 반환값은 JDBC가 돌려준 행 수(`ps.execute()` 뒤 `getUpdateCount()`)를 그대로 쓰므로, 숫자는 MyBatis로 보낸 것과 같다.

(3) BATCH는 `new SqlSessionTemplate(factory, ExecutorType.BATCH)`로 만든 mapper를 `TransactionTemplate` 안에서 쓴다. 스택은 MyBatis · 트랜잭션 · 이 실험 패키지의 프레임만 위에서 여섯 개 골라 찍는다.

(4)는 같은 BATCH에서 메서드 끝에 `flushStatements()`를 부른다. 실패가 커밋이 아니라 그 줄에서 난다. 검토에서 "BATCH 실패는 커밋 때"라는 첫 결론이 실험 조건(flush 없음)에 묶여 있다고 지적받아 더했다.

H2로 돌리면 (1) · (3) · (4)는 같고 (2)가 없다. (3) · (4)의 예외 메시지는 80자에서 잘려서 두 DB가 같게 찍힌다.

---

## ⑦ 로그로 실패 위치 찾기

```bash
./gradlew -q failLab -Pscenario=trace -Pargs='--fl.db=mysql'
```

(1) 네 가지 처리: 실험 코드가 실제 로거 대신 `System.out`으로 "서비스 로그"와 "경계 로그"를 흉내 낸다. 경계 로그는 `printStackTrace` 결과에서 **예외 줄 · `Caused by` 줄 · 이 실험 패키지의 `at` 줄만** 남긴다. 줄 끝에 `(전체 43줄 중 13줄만 보였다)`처럼 원래 길이를 적는다. Spring · MyBatis 내부 프레임이 대부분이다.

MySQL에서의 ⓑ · ⓒ 전체:

```text
   --- ⓑ catch → log.error(e.getMessage())
      [서비스 로그] ### Error updating database.  Cause: java.sql.
          SQLIntegrityConstraintViolationException: Duplicate entry '1-A' for
          key 'order_item.PRIMARY'
                    ### The error may exist in com/example/demo/notes/fail/
                        mapper/ItemMapper.java (best guess)
                    ### The error may involve com.example.demo.notes.fail.
                        mapper.ItemMapper.insert-Inline
                    ### The error occurred while setting parameters
                    ### SQL: INSERT INTO order_item (order_id, sku) VALUES (?,
                        ?)
                    ### Cause: java.sql.
                        SQLIntegrityConstraintViolationException: Duplicate
                        entry '1-A' for key 'order_item.PRIMARY'
                    ; Duplicate entry '1-A' for key 'order_item.PRIMARY'
      (경계까지 예외가 안 왔다. 경계 로그 없음)
   --- ⓒ 그대로 던짐 → 경계에서 log.error("…", e)
      [경계 로그]
      org.springframework.dao.DuplicateKeyException:
      ### Error updating database.  Cause: java.sql.
          SQLIntegrityConstraintViolationException: Duplicate entry '1-A' for
          key 'order_item.PRIMARY'
      ### The error may exist in com/example/demo/notes/fail/mapper/ItemMapper.
          java (best guess)
      ### The error may involve com.example.demo.notes.fail.mapper.ItemMapper.
          insert-Inline
      ### The error occurred while setting parameters
      ### SQL: INSERT INTO order_item (order_id, sku) VALUES (?, ?)
      ### Cause: java.sql.SQLIntegrityConstraintViolationException: Duplicate
          entry '1-A' for key 'order_item.PRIMARY'
      ; Duplicate entry '1-A' for key 'order_item.PRIMARY'
        at com.example.demo.notes.fail.sc.TraceLab.saveWith(TraceLab.java:74)
        at com.example.demo.notes.fail.sc.TraceLab.lambda$run$0(TraceLab.
            java:39)
        at com.example.demo.notes.fail.sc.TraceLab.run(TraceLab.java:40)
        at com.example.demo.notes.fail.FailLab.main(FailLab.java:74)
      Caused by: java.sql.SQLIntegrityConstraintViolationException: Duplicate
          entry '1-A' for key 'order_item.PRIMARY'
      (전체 43줄 중 13줄만 보였다)
```

(긴 줄은 80칸 안에서 공백 · `/` · `.` 뒤를 골라 접고, 이어지는 줄은 네 칸 더 들여 썼다.)

H2에서는 `Cause:` 부분이 `JdbcSQLIntegrityConstraintViolationException: Unique index or primary key violation: "PUBLIC.PRIMARY_KEY_4 ON PUBLIC.ORDER_ITEM(ORDER_ID, SKU) VALUES (… 'A')"`처럼 나온다. 키 값이 들어 있는 건 같다.

`### The error may exist in … (best guess)`는 MyBatis가 mapper 위치를 **추측**한 것이다. 어노테이션 mapper라 XML 파일 대신 인터페이스 이름을 적었다(XML mapper면 XML 파일 경로가 나온다). `insert-Inline`의 `-Inline`은 어노테이션과 상관없다. 따로 지정한 파라미터 맵이 없을 때 MyBatis가 만든 맵의 이름이고(`MapperBuilderAssistant`), XML mapper에도 붙는다. (첫 초안에 "어노테이션 SQL이라는 표시"라고 잘못 적었다가 검토에서 고쳤다.)

`The error occurred while setting parameters`는 이 실패가 실행 중에 났는데도 찍혔다. MyBatis가 파라미터를 넣을 때 이 문구를 적고 실행 단계에서 바꾸지 않아서다(`DefaultParameterHandler`).

(2) 트랜잭션 로그: `LoggingSystem`으로 실행 중에 로그 수준을 바꾼다. 로그 형식은 `FailLab`에서 `      [log] %logger{0}: %msg%n`으로 줄였다. 출력은 [concept 8-2](concept.md#8-2-트랜잭션-로그--로거-이름-함정). 이 실험의 매니저는 Spring Boot가 만든 `JdbcTransactionManager`다. 매니저를 직접 `@Bean`으로 만드는 프로젝트라면 로거 이름이 그 클래스다.

---

## ⑧ fix — 고친 통합 메서드

```bash
./gradlew -q failLab -Pscenario=fix
```

①과 같은 경우들을 `FixedOrderFacade`로 돌린다. 출력은 [concept 9절](concept.md#9-고치기--통합-메서드에서-실패-신호를-하나로). 끝에 "⑧ 상품 안 잡음"을 `require`의 두 버전(값을 받는 V1, 람다를 받는 V2)으로 한 번씩 더 돌린다. V1은 첫 초안의 코드이고, 검토자가 단계 이름이 빠지는 빈틈을 실험으로 찾아서 V2로 고쳤다.

---

## ⑨ PostgreSQL에서 Java로

```bash
cd docs/notes/failure-signals && docker compose up -d --wait && cd -
./gradlew -q failLab -Pscenario=where -Pargs='--fl.db=postgres'
./gradlew -q failLab -Pscenario=catch -Pargs='--fl.db=postgres'
./gradlew -q failLab -Pscenario=loop -Pargs='--fl.db=postgres'
```

④의 `psql` 실험을 Java 코드 그대로 PostgreSQL(127.0.0.1:5434, pgjdbc 42.7.11)에 돌린다. 출력과 해석은 [concept 6-3](concept.md#6-3-postgresql에서-java로--삼킨-실패가-다음-단계에서-터진다).

`where` 시나리오는 실패를 삼키는 ④ ⑥을 고치기 전 · 고친 뒤 통합 메서드로 부르고 세 가지를 찍는다.

- 호출자가 받은 예외
- 예외 메시지의 `### The error may involve …` 줄에서 뽑은 **mapper 이름**
- **원인 사슬**: cause를 끝까지 따라가며 예외 이름 · SQLState · 메시지 첫 줄

MySQL · H2로 돌리면 3 · 9절과 같아서 찍을 예외가 거의 없다.

**드라이버 설정을 바꿔 보기.** `--fl.pg=…`로 준 값은 접속 문자열 뒤에 `?`로 붙는다. 첫 줄에 `# 접속 설정: autosave=always`가 찍힌다.

```bash
./gradlew -q failLab -Pscenario=loop \
  -Pargs='--fl.db=postgres --fl.pg=autosave=always'
```

`autosave=always`로 `signals` · `catch` · `loop` · `where`를 돌린 출력은 MySQL 출력과 첫 줄(DB 이름 · 접속 설정)만 달랐다. 저장점 비용(왕복 수 · 시간)은 재지 않았다.

함정 하나: `loop`의 `커밋 예외 없음`은 "커밋이 성공했다"가 아니다. PostgreSQL 기본 설정에서는 `커밋 예외 없음, 남은 행 0`이 찍힌다. 서버가 `COMMIT`을 `ROLLBACK`으로 처리했는데 이 버전의 드라이버는 예외를 내지 않았다. 행은 꼭 따로 센다.

---

## 9. 정리

레포 루트에서:

```bash
cd docs/notes/failure-signals
docker compose down -v
cd -
```

H2는 인메모리라 JVM이 끝나면 사라진다. 남는 파일은 Gradle 빌드 결과(`build/`)뿐이다.

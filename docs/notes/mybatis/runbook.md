# MyBatis는 DB에 무엇을 보내나 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-24 오후(15:33 ~ 15:50)에 이 맥에서 얻은 출력이다. 검토를 반영하며 `sql` · `cache`에 경우를 더했고, 그 둘은 16:08 ~ 16:16에 다시 돌린 출력이다. 실험 하나를 고치기 전후로 여러 번 돌렸고, 문서에 실은 출력과 다른 회차의 범위는 각 절 아래에 적었다. 시간 값은 기계와 그날의 부하에 따라 달라진다. **모양**을 본다. 서버가 받은 문장이 몇 개인가, select가 1번인가 101번인가, 두 번째 select가 옛 값인가.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① 검색 두 방식 — sql](#-검색-두-방식--sql)
- [② 1만 행 넣기 — insert](#-1만-행-넣기--insert)
- [③ foreach 한 문장의 한도 — limit](#-foreach-한-문장의-한도--limit)
- [④ 서버가 받은 문장 — trace](#-서버가-받은-문장--trace)
- [⑤ N+1 — nplus1](#-n1--nplus1)
- [⑥ 1차 캐시 — cache](#-1차-캐시--cache)
- [단서 — 확인한 것과 추론](#단서--확인한-것과-추론)
- [정리](#정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 이미지 `mysql:8.0`(이 노트는 8.0.46)을 쓴다. 이 노트는 이미 받아 둔 이미지를 썼다. 다른 이미지는 쓰지 않는다.
- 새 의존성은 없다. 소스 세트 `mb`(`src/mb`)는 다른 실험(`src/cache` · `src/fail`)이 받아 둔 `mybatis-spring-boot-starter` 3.0.5와 MySQL 드라이버만 쓴다.
- 포트는 `127.0.0.1:18308`만 쓴다. 맥의 8080은 건드리지 않는다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q mbLab -Pscenario=sql
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q mbLab ...`으로 적는다.

**`mbLab`이 하는 일**

1. 컨테이너 `mb-lab-mysql`이 없으면 띄운다. 데이터는 컨테이너 메모리(tmpfs)에 둔다. binlog는 끈다. 이미 떠 있으면 다시 쓴다.
2. 시나리오가 쓰는 테이블을 지우고 다시 만든다.
3. 실험마다 작은 Spring Boot 앱을 띄운다. 웹 서버는 없다. Hikari가 커넥션 10개를 다 채울 때까지 기다린 뒤 잰다. 새 커넥션은 접속할 때 select를 보내서, 채우는 중에 재면 문장 수에 섞이기 때문이다.

**서버 쪽에서 세는 법**

| 무엇               | 어떻게                                                                                                |
| ------------------ | ----------------------------------------------------------------------------------------------------- |
| 서버가 받은 SQL    | general log를 테이블(`mysql.general_log`)로 켜고 읽는다. 시간을 재는 실험(insert · nplus1)에서는 끈다 |
| INSERT · SELECT 수 | `SHOW GLOBAL STATUS`의 `Com_insert` · `Com_select` 전후 차이. `SHOW` 자신은 여기에 안 잡힌다          |
| 받은 문장 전부     | `Questions` 전후 차이. 세는 쪽의 `SHOW`도 잡혀서, 아무 일 없이 두 번 잰 차이를 빼서 보여 준다         |

이 카운터와 로그는 서버 전체의 것이다. 실험하는 동안 이 서버에 다른 클라이언트가 없어야 전역 카운터의 차이가 그 실험의 문장 수다. 검토 때 여럿이 같은 컨테이너를 쓰자 한 회만 INSERT가 10,019개로 찍힌 일이 있었다. 숫자가 혼자 튀면 `SHOW PROCESSLIST`로 다른 연결이 있는지 본다. MySQL 클라이언트에서 직접 세는 SQL은 [concept 4-4절](concept.md#4-4-내-db에서-select-세기)에 있다.

## 명령과 옵션

```bash
./gradlew -q mbLab -Pscenario=sql
./gradlew -q mbLab -Pscenario=insert
./gradlew -q mbLab -Pscenario=limit
./gradlew -q mbLab -Pscenario=nplus1
./gradlew -q mbLab -Pscenario=cache
```

옵션은 `--mb.이름=값`을 `-Pargs='...'` 안에 띄어쓰기로 넣는다.

```bash
./gradlew -q mbLab -Pscenario=insert -Pargs='--mb.only=c,d --mb.reps=5'
```

| 옵션         | 기본값 | 쓰는 곳                                                                                                                                      |
| ------------ | ------ | -------------------------------------------------------------------------------------------------------------------------------------------- |
| `--mb.reps`  | 3      | 반복 횟수. insert · nplus1은 예열 1회를 더 돈다                                                                                              |
| `--mb.rows`  | 10000  | insert의 행 수                                                                                                                               |
| `--mb.only`  | (전부) | insert에서 몇 방식만: `a` · `b` · `b'` · `c` · `d` · `ar`(반복문 + rewrite) · `e`. `b'`가 들면 `-Pargs="--mb.only=b'"`처럼 큰따옴표로 감싼다 |
| `--mb.trace` | false  | 실험 내내 general log를 켜 두고 끝에 서버가 받은 문장을 찍는다. 적은 행으로만 쓴다(④)                                                        |

시나리오와 파일은 [`src/mb` README](../../../src/mb/java/com/example/demo/notes/mb/README.md)에 있다.

## ① 검색 두 방식 — sql

concept 2절. 결과는 시간 줄((4))을 빼고 실행마다 같았다. 아래는 검토를 반영해 (6) IN 목록과 (8) MyBatis 로그를 더한 뒤의 16:08 실행이다. 같은 모양으로 16:16까지 네 번 돌렸다.

```text
# mbLab sql · 2026-12-24 16:08:49
# MySQL 8.0.46 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · Connector/J 9.7.0
# Spring Boot 3.5.15 · JDK 21 · 반복 3회
# member 5행: kim(31) lee(25) park(42) choi(28) jung(35)

## (1) 이름 검색 — 입력 둘, 매퍼 둘
입력: kim
   #{} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE name = 'kim'
   ${} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE name = 'kim'
입력: ' OR '1'='1
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name = ''' OR
            ''1''=''1'
   ${} → 5행 [kim(31), lee(25), park(42), choi(28), jung(35)]
      서버: Query | SELECT id, name, age FROM member WHERE name = '' OR
            '1'='1'

## (2) LIKE 도 #{} 로 — CONCAT('%', #{q}, '%')
입력: i
   #{} → 2행 [kim(31), choi(28)]
      서버: Query | SELECT id, name, age FROM member WHERE name LIKE
            CONCAT('%', 'i', '%') ORDER BY id
입력: ' OR '1'='1
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name LIKE
            CONCAT('%', ''' OR ''1''=''1', '%') ORDER BY id

## (3) ORDER BY 자리 — 입력 "age"
   #{} → 5행 [kim(31), lee(25), park(42), choi(28), jung(35)]
      서버: Query | SELECT id, name, age FROM member ORDER BY 'age'
   ${} → 5행 [lee(25), choi(28), kim(31), jung(35), park(42)]
      서버: Query | SELECT id, name, age FROM member ORDER BY age

## (4) 정렬 칸에 SQL 을 넣으면 — 입력 "SLEEP(0.2)", 3회
   1회: 5행, 1009 ms
   2회: 5행, 1009 ms
   3회: 5행, 1009 ms

## (5) 허용 목록(MemberSort) 을 거쳐 ${} 로
   입력 age          → ORDER BY age
      [lee(25), choi(28), kim(31), jung(35), park(42)]
   입력 newest       → ORDER BY id DESC
      [jung(35), choi(28), park(42), lee(25), kim(31)]
   입력 SLEEP(0.2)   → 거절: 정렬 기준이 아니다: SLEEP(0.2)

## (6) IN 목록 — 쉼표 문자열 하나를 #{} 로, <foreach> 로
IN (#{csv}), csv = "1,2,3"
   #{} → 1행 [kim(31)]
      서버: Query | SELECT id, name, age FROM member WHERE id IN ('1,2,3')
            ORDER BY id
<foreach>, ids = [1, 2, 3]
   #{} → 3행 [kim(31), lee(25), park(42)]
      서버: Query | SELECT id, name, age FROM member WHERE id IN ( 1 , 2 , 3
            ) ORDER BY id
<foreach>, ids = [] (빈 목록)
   #{} → 예외 SQLSyntaxErrorException: You have an error in your SQL
      syntax; check the manual that corresponds to your MySQL server
      version for the right syntax to use near 'ORDER BY id' at line 3

## (7) 드라이버 설정 useServerPrepStmts=true 로 같은 #{} 검색
입력: ' OR '1'='1
   #{} → 0행 []
      서버: Prepare | SELECT id, name, age FROM member WHERE name = ?
      서버: Execute | SELECT id, name, age FROM member WHERE name = '\' OR
            \'1\'=\'1'

## (8) MyBatis 로그(DEBUG)와 서버가 받은 SQL — 같은 #{} 검색
입력: ' OR '1'='1
[log] ==>  Preparing: SELECT id, name, age FROM member WHERE name = ?
[log] ==> Parameters: ' OR '1'='1(String)
[log] <==      Total: 0
   #{} → 0행 []
      서버: Query | SELECT id, name, age FROM member WHERE name = ''' OR
            ''1''=''1'
```

- "서버:" 줄은 그 매퍼를 부르는 동안만 general log를 켜서 읽은 것이다. `FROM member`가 든 문장만 골랐다.
- (4)는 `ORDER BY ${column}`에 `SLEEP(0.2)`를 넣었다. 예열 없이 3회다. 더하기 전의 세 실행(15:33 · 15:40 · 15:48)은 1,007 ~ 1,021ms, 더한 뒤의 네 실행은 1,008 ~ 1,012ms였다. concept 2-2의 출력은 15:40 것이다.
- (6)의 1행은 MySQL이 문자열 `'1,2,3'`을 숫자로 바꾸며 앞의 1만 읽은 것이다. 같은 SQL을 MySQL 클라이언트로 쳐서 경고를 봤다.

```bash
docker exec mb-lab-mysql mysql -uroot -plab mblab -t \
  -e "SELECT id, name FROM member WHERE id IN ('1,2,3'); SHOW WARNINGS;"
```

```text
+----+------+
| id | name |
+----+------+
|  1 | kim  |
+----+------+
+---------+------+-------------------------------------------+
| Level   | Code | Message                                   |
+---------+------+-------------------------------------------+
| Warning | 1292 | Truncated incorrect DOUBLE value: '1,2,3' |
+---------+------+-------------------------------------------+
```

- (7)의 `Execute` 줄은 general log가 값을 채워 보여 주는 것이다. 네트워크로는 `?`가 든 문장(`Prepare`)과 값이 따로 갔다.
- (8)은 매퍼 로거만 DEBUG로 켰다. `[log]` 줄이 MyBatis 로그다. `?`가 든 SQL과 값을 따로 찍지만, 서버가 받은 것은 그 아래 `Query` 한 줄이다.
- 서버 준비문 카운터로 본 확인은 다시 돌린 실험(E1)이다. 기본 설정에서 이 검색 한 번의 `Com_stmt_prepare` · `Com_stmt_execute`는 0이었고, `useServerPrepStmts=true`에서는 1 · 1이었다([review.md](review.md)).

## ② 1만 행 넣기 — insert

concept 3절. 방식마다 예열 1회 뒤 3회. general log는 끈다.

```text
# mbLab insert · 2026-12-24 15:40:34
# MySQL 8.0.46 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · Connector/J 9.7.0
# Spring Boot 3.5.15 · JDK 21 · 반복 3회
# bulk_item 에 10000행. 열 4개(+ AUTO_INCREMENT id). 트랜잭션 하나
# 방식마다 예열 1회 뒤 3회. general log 는 끔

방식                   회      ms  INSERT   문장  키(첫/끝, 빈 것)
(a) 반복문 insert       1    7497   10000  20003  1/10000, 0, 연속
(a) 반복문 insert       2    7030   10000  20003  1/10000, 0, 연속
(a) 반복문 insert       3    6949   10000  20003  1/10000, 0, 연속
(b) foreach 한 문장     1     335       1      5  1/10000, 0, 연속
(b) foreach 한 문장     2     213       1      5  1/10000, 0, 연속
(b) foreach 한 문장     3     220       1      5  1/10000, 0, 연속
(b') foreach 1000씩     1     178      10     23  1/10000, 0, 연속
(b') foreach 1000씩     2     230      10     23  1/10000, 0, 연속
(b') foreach 1000씩     3     216      10     23  1/10000, 0, 연속
(c) BATCH               1    3467   10000  10004  1/10000, 0, 연속
(c) BATCH               2    3458   10000  10004  1/10000, 0, 연속
(c) BATCH               3    3398   10000  10004  1/10000, 0, 연속
(d) BATCH+rewrite       1     121       1      5  1/10000, 0, 연속
(d) BATCH+rewrite       2     108       1      5  1/10000, 0, 연속
(d) BATCH+rewrite       3      88       1      5  1/10000, 0, 연속
(a) 반복문+rewrite      1    8468   10000  20003  1/10000, 0, 연속
(a) 반복문+rewrite      2    7317   10000  20003  1/10000, 0, 연속
(a) 반복문+rewrite      3    6789   10000  20003  1/10000, 0, 연속
(e) 반복문+localState   1    3669   10000  10003  1/10000, 0, 연속
(e) 반복문+localState   2    3761   10000  10003  1/10000, 0, 연속
(e) 반복문+localState   3    5152   10000  10003  1/10000, 0, 연속

INSERT = 서버가 실행한 INSERT 문 수 (Com_insert 증가분)
문장 = 서버가 받은 문장 전부 (Questions 증가분. SET · COMMIT 포함)
키 = 넣은 뒤 객체의 id: 첫 행/끝 행, 빈 것(null) 개수,
     연속 = 모든 행이 첫 id + 순번
```

- 마지막 범례 줄은 80칸에 맞게 줄만 바꿨다(코드도 그렇게 고쳤다).
- (a) 반복문 + rewrite는 rewrite가 반복문에 효과가 없음을 보려고 넣었다. (e)는 `useLocalSessionState=true`다(concept 3-1).
- 키 열의 "연속"은 드라이버가 첫 id에서 행 수만큼 더해 계산한 결과다. 여러 행 한 문장인 (b) · (d)에서는 구조상 늘 연속이다. DB의 id와 같은지는 이 열로 알 수 없다(concept 3-4).
- 같은 실험의 다른 회차 범위(ms). 15:36: (a) 6,750 ~ 7,650 · (b) 202 ~ 257 · (b') 162 ~ 172 · (c) 3,334 ~ 3,442 · (d) 86 ~ 92 · (e) 3,559 ~ 3,749. 15:48: (a) 6,910 ~ 7,564 · (b) 209 ~ 266 · (b') 166 ~ 179 · (c) 3,448 ~ 3,527 · (d) 94 ~ 104 · (e) 3,639 ~ 3,782. 문장 수 · 키는 모두 같았다. 위 출력의 (e) 3회 5,152ms는 세 실행 아홉 회 중 혼자 튄 값이다.
- 처음 돌렸을 때(15:33)는 (d)의 문장 수가 17 · 13 · 13으로 흔들렸다. Hikari가 뒤에서 커넥션을 채우는 중이었고, 새 커넥션이 접속 때 보낸 select가 섞였다. 그 뒤로 앱을 띄우면 풀이 다 찰 때까지 기다리게 고쳤다(`MbApp.start`). 고친 뒤에는 5로 일정했다.

## ③ foreach 한 문장의 한도 — limit

concept 3-3절. 경우마다 1회, 성공 · 실패만 본다. 끝에 `max_allowed_packet`을 64MB로 되돌린다.

```text
# mbLab limit · 2026-12-24 15:39:16
# MySQL 8.0.46 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · Connector/J 9.7.0
# Spring Boot 3.5.15 · JDK 21 · 반복 3회

## (1) 드라이버 기본 설정 (클라이언트 쪽 준비문)
   10,000행 → SQL 270,056자, 자리표시자 40,000개
   20,000행 → SQL 540,056자, 자리표시자 80,000개
   foreach 10,000행 한 문장     562 ms  INSERT 1  테이블 10000행
      성공
   foreach 20,000행 한 문장    1006 ms  INSERT 1  테이블 20000행
      성공

## (2) useServerPrepStmts=true (서버 쪽 준비문)
   foreach 10,000행 한 문장     622 ms  INSERT 1  테이블 10000행
      성공
   foreach 20,000행 한 문장     649 ms  INSERT 1  테이블 20000행
      성공
   foreach 20,000행 1000씩      591 ms  INSERT 20  테이블 20000행
      성공

## (2') useServerPrepStmts=true + emulateUnsupportedPstmts=false
   (서버가 준비를 거절할 때 드라이버가 클라이언트 쪽으로 몰래 바꾸지 않게)
   foreach 10,000행 한 문장     353 ms  INSERT 1  테이블 10000행
      성공
   foreach 20,000행 한 문장     709 ms  INSERT 0  테이블 0행
      실패 — SQLException: Prepared statement contains too many placeholders

## (3) max_allowed_packet 을 256KB 로 줄이면 (기본 64MB)
   foreach 10,000행 한 문장     114 ms  INSERT 0  테이블 0행
      실패 — PacketTooBigException: Packet for query is too large (428,949 >
      262,144). You can change this value on the server by setting the
      'max_allowed_packet' variable.
   foreach 10,000행 1000씩      186 ms  INSERT 10  테이블 10000행
      성공
   BATCH+rewrite 10,000행       262 ms  INSERT 2  테이블 10000행
      성공
   (max_allowed_packet 을 64MB 로 되돌렸다)
```

- (1)의 "SQL 270,056자"는 `?`가 든 매퍼 SQL의 길이다. (3)의 428,949바이트는 드라이버가 `?`에 값을 끼운 뒤의 패킷 크기다. 값이 `?` 한 글자보다 길어서 더 크다.

`useServerPrepStmts=true`에서 2만 행이 성공한 이유는 general log로 봤다(`-Pargs='--mb.trace=true'`, (2') 를 더하기 전의 실행). 서버 쪽 준비문 커넥션(429번)의 줄을 원본 그대로 옮겼다. 접속 직후의 두 줄(드라이버 주석, `SET character_set_results`)만 뺐다. 줄 끝은 출력할 때 78자로 자른 것이다.

```text
429 Query | SET autocommit=1
429 Query | SELECT @@session.transaction_read_only
429 Query | SELECT @@session.transaction_isolation
429 Query | SET autocommit=0
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
429 Query | SELECT @@session.transaction_read_only
429 Execute | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (10...
429 Query | COMMIT
429 Query | SET autocommit=1
429 Query | SET autocommit=0
429 Query | SELECT @@session.transaction_read_only
429 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (1000...
429 Query | COMMIT
429 Query | SET autocommit=1
429 Query | SET autocommit=0
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
429 Query | SELECT @@session.transaction_read_only
429 Execute | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (10...
429 Prepare | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (?,...
```

1만 행(첫 묶음)은 `Prepare`(`?`가 보인다) · `Execute`(값이 보인다)로 갔다. 2만 행(둘째 묶음)은 `Prepare` 없이 `Query` 하나로 갔다. 서버가 준비를 거절하자 드라이버가 클라이언트 쪽 준비문으로 바꿔 보낸 것이다. 셋째 묶음은 1,000행씩 20문장이라 다시 `Prepare` · `Execute`가 이어진다.

거절된 `Prepare`는 general log에 남지 않았다. 그래도 서버는 받고 거절했다. 다시 돌린 실험(E3)에서 2만 행 × 4열을 서버 쪽 준비문으로 보냈을 때 `Com_stmt_prepare`가 1 올랐고 `Com_stmt_execute`는 그대로였다. `emulateUnsupportedPstmts=false`면 드라이버가 바꾸지 않고 `Prepared statement contains too many placeholders`를 그대로 올린다((2')). 그 오류 번호는 서버 오류 1390이었다(E3).

## ④ 서버가 받은 문장 — trace

concept 3-1 · 3-2절. 3행만 넣으며 general log를 켜 둔다.

```bash
./gradlew -q mbLab -Pscenario=insert \
  -Pargs='--mb.rows=3 --mb.reps=1 --mb.only=a,c,d,e --mb.trace=true'
```

출력의 끝에 서버가 받은 문장이 시간순으로 찍힌다. 앞의 숫자는 커넥션(스레드) 번호다. 다른 번호의 줄은 테이블을 비우는 등 실험 밖의 커넥션과, 풀이 처음 채운 커넥션들의 것이다. 실험 커넥션의 줄만 방식별로 추렸다(각 방식의 측정 회차, 예열 회차는 뺐다). 직접 찾을 때는 `INSERT INTO bulk_item`이 찍힌 커넥션 번호의 줄만 본다. 같은 모양이 두 번 나오면 앞은 예열이다.

```text
== (a) 반복문
1026 Query | SET autocommit=0
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | COMMIT
1026 Query | SET autocommit=1
== (c) BATCH
1026 Query | SET autocommit=0
1026 Query | SELECT @@session.transaction_read_only
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1026 Query | COMMIT
1026 Query | SET autocommit=1
== (d) BATCH + rewrite
1042 Query | SET autocommit=0
1042 Query | SELECT @@session.transaction_read_only
1042 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1042 Query | COMMIT
1042 Query | SET autocommit=1
== (e) 반복문 + useLocalSessionState=true
1055 Query | SET autocommit=0
1055 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1055 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1055 Query | INSERT INTO bulk_item (order_no, name, price, qty) VALUES (100...
1055 Query | COMMIT
1055 Query | SET autocommit=1
```

- (a) 반복문: INSERT마다 `SELECT @@session.transaction_read_only`가 붙는다. 3행이면 select 3 + insert 3 + `SET` · `COMMIT` · `SET` = 9. 1만 행이면 20,003이다. MyBatis가 부르는 `execute()`는 쓰는 문장마다 서버에 읽기 전용을 묻는다(Connector/J 소스, 단서 표).
- (c) BATCH: select가 `executeBatch()` 앞에 한 번. INSERT는 그대로 셋.
- (d) BATCH + rewrite: INSERT 한 줄(`VALUES (...),(...),(...)`).
- (e) 반복문 + `useLocalSessionState=true`: 읽기 전용 확인이 없다.

## ⑤ N+1 — nplus1

concept 4절. 경우마다 예열 1회 뒤 3회. select 수는 `Com_select` 증가분이고, 세 번이 같으면 하나만 찍는다(다르면 세 개를 다 찍게 짰다).

```text
# mbLab nplus1 · 2026-12-24 15:39:35
# MySQL 8.0.46 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · Connector/J 9.7.0
# Spring Boot 3.5.15 · JDK 21 · 반복 3회
# orders 100행, order_item 300행(주문마다 3개)
# 경우마다 예열 1회 뒤 3회. select = Com_select 증가분

경우                    결과                   select  ms (3회)
(0) 빈 트랜잭션(기준)   -                           0  21.8 · 3.6 · 3.7
(1) 중첩 select         주문 100 / 상품 300       101  328.7 · 127.0 · 164.7
(2) 조인+resultMap      주문 100 / 상품 300         1  21.7 · 14.3 · 13.9
(3) lazy, 목록만        주문 100                    1  18.8 · 13.0 · 11.9
(4) lazy, 상품까지      주문 100 / 상품 300       101  100.6 · 100.1 · 101.1
(5) lazy, 3개만 손댐    주문 100 / 상품 9           4  12.3 · 10.5 · 11.9
(6) lazy, toString      주문 100 (toString)       101  85.1 · 79.9 · 77.4
(7) lazy, 트랜잭션 밖   주문 100 / 상품 300       101  93.6 · 115.1 · 103.6
(8) 조인+LIMIT 10       주문 4 / 상품 10            1  4.9 · 4.6 · 5.1

결과 = 주문 수 / 상품 수 (상품에 손대지 않은 경우는 '주문 n')
```

- (0) 빈 트랜잭션은 예열 1회 뒤인데도 첫 회만 21.8ms였다. 나머지 두 회는 3.6 · 3.7ms, 15:48에는 1.5 ~ 1.8ms였다. 볼 것은 select 0이고, 시간은 흔들린다.
- (7)은 서비스가 트랜잭션 안에서 lazy 목록을 읽어 돌려주고, 바깥(트랜잭션 없음)에서 상품을 센다. 예외 없이 101번이었다.
- (8)의 "주문 4 / 상품 10"에서 넷째 주문(id 4)의 상품은 1개다.
- 15:48에 다시 돌렸을 때(걸린 시간을 재려고) select 수는 모두 같았고, 시간은 (1) 106.5 ~ 124.9ms · (2) 8.3 ~ 9.6ms · (4) 88.7 ~ 102.0ms · (6) 82.3 ~ 92.8ms · (7) 83.4 ~ 87.5ms였다.

(7)이 쓴 커넥션은 general log로 봤다(16:09, 1회씩).

```bash
./gradlew -q mbLab -Pscenario=nplus1 -Pargs='--mb.reps=1 --mb.trace=true'
```

출력 끝의 문장 목록에서 (7)의 측정 회차 부분이다. 가운데 같은 줄은 줄였다.

```text
1353 Query | SET autocommit=0
1353 Query | SELECT id, customer FROM orders ORDER BY id
1353 Query | COMMIT
1353 Query | SET autocommit=1
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
… (같은 order_item select가 모두 100줄)
1353 Query | SELECT id, order_id, product, qty FROM order_item WHERE order_...
1353 Query | SET autocommit=0
```

목록을 읽은 트랜잭션은 `COMMIT` · `SET autocommit=1`로 끝났다. 상품 select 100개는 그 뒤에 트랜잭션 없이(자동 커밋) 하나씩 나갔다. 커넥션 번호는 같다. lazy가 select마다 풀에서 빌린 커넥션이 방금 돌려준 그 커넥션이었다. 다시 돌린 실험(E2)의 trace도 같은 모양이었다. 이 trace 실행의 select 수도 위 표와 같았다(시간은 general log를 켠 탓에 다르다).

## ⑥ 1차 캐시 — cache

concept 5절. 경우마다 3회. 회마다 id=1을 `kim`, id=2를 `lee`로 되돌리고 시작한다. 아래는 검토를 반영해 "RR + 사이에 같은 세션 update"를 더한 뒤의 16:09 실행이다. 두 select 사이의 변경은 미리 열어 둔 별도 커넥션(자동 커밋)이 한다. 접속할 때의 select가 섞이지 않게 하려고 미리 연다.

```text
# mbLab cache · 2026-12-24 16:09:23
# MySQL 8.0.46 · MyBatis 3.5.19 · mybatis-spring 3.0.5 · Connector/J 9.7.0
# Spring Boot 3.5.15 · JDK 21 · 반복 3회
# member id=1 'kim'. 두 select 사이에 다른 커넥션이 'kim-2' 로 바꾸고 커밋
# 경우마다 3회

## localCacheScope=SESSION (기본값)
경우                          첫째   둘째   같음   조회 전체
트랜잭션 안 (REPEATABLE READ) kim    kim    true      1    1
트랜잭션 안 (READ COMMITTED)  kim    kim    true      1    2
   + 드라이버: SELECT @@session.transaction_isolation
트랜잭션 없음                 kim    kim-2  false     2    2
RC + 사이에 같은 세션 update  kim    kim-2  false     2    4
   + 드라이버: SELECT @@session.transaction_isolation
   + 드라이버: SELECT @@session.transaction_read_only
RR + 사이에 같은 세션 update  kim    kim    false     2    3
   + 드라이버: SELECT @@session.transaction_read_only
첫 결과의 이름을 바꾸고 다시  kim    바꿈   true      1    1

## localCacheScope=STATEMENT
경우                          첫째   둘째   같음   조회 전체
트랜잭션 안 (REPEATABLE READ) kim    kim    false     2    2
트랜잭션 안 (READ COMMITTED)  kim    kim-2  false     2    3
   + 드라이버: SELECT @@session.transaction_isolation
첫 결과의 이름을 바꾸고 다시  kim    kim    false     2    2

같음 = 두 select 가 돌려준 Member 가 같은 인스턴스(==)인가
조회 = 서버가 받은 'SELECT ... FROM member WHERE id' 수 (general log)
전체 = 서버가 실행한 SELECT 전부 (Com_select 증가분. 드라이버가 보낸 것 포함)
```

- 세 회가 다르면 줄 끝에 "← 회마다 다름"이 붙게 짰다. 붙은 줄이 없다.
- "+ 드라이버" 줄은 첫 회에 general log에서 `SELECT @@`로 시작하는 문장을 모은 것이다. 매퍼가 아니라 드라이버가 보냈다.
  - `SELECT @@session.transaction_isolation`: 격리 수준을 정한 트랜잭션(`@Transactional(isolation = READ_COMMITTED)`)이 시작할 때. Spring이 원래 격리 수준을 읽어 두었다가 끝나면 되돌리려고 묻는다(spring-jdbc `DataSourceUtils.prepareConnectionForTransaction` 소스로 확인).
  - `SELECT @@session.transaction_read_only`: 매퍼 update 앞. ④의 반복문과 같은 확인이다.
- "RR + 사이에 같은 세션 update"는 RC 줄과 같은 코드를 기본 격리 수준으로 돌린다. 그래서 `transaction_isolation` 줄이 없다.
- 더하기 전에는 15:39(전체만 찍던 때) · 15:40 · 15:46 · 15:48에 돌렸다. 숫자는 위의 해당 줄과 같았다. 더한 뒤에는 16:09 · 16:12 · 16:12 · 16:16에 네 번 돌렸고, 첫 줄(시각)을 빼면 글자 하나까지 같았다.

## 단서 — 확인한 것과 추론

| 무엇                                                           | 어떻게 알았나                                                                                                                                                                                                                     |
| -------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 기본 설정의 `#{}`는 값이 들어간 SQL로 간다                     | general log의 `Query` 줄(①)                                                                                                                                                                                                       |
| MyBatis SIMPLE 실행기는 `PreparedStatement.execute()`를 부른다 | `javap -c`로 `PreparedStatementHandler.update` 확인                                                                                                                                                                               |
| `execute()` 앞마다 드라이버가 읽기 전용을 묻는다               | general log(④)와 Connector/J 9.7.0 `ClientPreparedStatement` 소스. `execute()`는 쓰는 문장이면 `isReadOnly()`로 서버에 묻고, `executeUpdate()`는 `isReadOnly(false)`로 기억한 값만 본다. `executeBatch()`는 배치마다 한 번 묻는다 |
| 생성 키는 드라이버가 계산한다                                  | Connector/J `StatementImpl.getGeneratedKeysInternal` 소스(`LAST_INSERT_ID()` + 행 수). `INSERT IGNORE` · upsert에서 밀리는 것은 다시 돌려 확인(1회)                                                                               |
| 서버 쪽 준비문이 한도를 넘으면 드라이버가 몰래 바꾼다          | general log(③)와 `emulateUnsupportedPstmts=false`의 실패((2'))                                                                                                                                                                    |
| `lazyLoadTriggerMethods` 기본값                                | `javap -c`로 `Configuration`의 문자열 넷 확인. `aggressiveLazyLoading`은 초기값이 없어 `false`                                                                                                                                    |
| 트랜잭션 밖 lazy가 예외 없이 읽는 이유                         | MyBatis `ResultLoader` 소스(닫혔거나 다른 스레드면 `newExecutor()`), mybatis-spring `SpringManagedTransaction` → `DataSourceUtils.getConnection`. general log(⑤ 아래)에서 자동 커밋으로 select마다 나감                           |
| BATCH의 id가 flush 때 채워지는가                               | MyBatis `BatchExecutor.doFlushStatements` 소스(`executeBatch()` 뒤 키 채우기), 다시 돌려 확인(flush 전 `null` 셋, 뒤 1 · 2 · 3)                                                                                                   |
| `IN (#{csv})`가 1행인 이유                                     | MySQL 경고 1292(① 아래). 문자열을 숫자로 바꾸며 앞의 1만 읽었다                                                                                                                                                                   |
| 실제 네트워크에서 (a) · (c)가 더 벌어진다                      | **추론.** 왕복 수에 비례한다고 보았다. 재지 않았다                                                                                                                                                                                |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 다 끝났으면 지운다.

```bash
./gradlew -q mbLab -Pscenario=down
```

이 노트가 만든 이름(`mb-lab-mysql`)만 지운다. 데이터는 메모리에 있었으니 남는 것이 없다.

컨테이너가 떠 있고 컴파일이 끝난 상태에서, 15:48에 명령 하나씩 걸린 시간이다(Gradle 포함, 1회). 컨테이너를 처음 띄울 때는 MySQL이 뜨는 시간이 더해진다.

| 시나리오 | 걸린 시간 |
| -------- | --------- |
| `sql`    | 9초       |
| `insert` | 96초      |
| `limit`  | 12초      |
| `nplus1` | 6초       |
| `cache`  | 6초       |

`sql` · `cache`는 경우를 더한 뒤 16:16에 다시 쟀다. 그대로 9초 · 6초였다.

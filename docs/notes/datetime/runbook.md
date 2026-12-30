# 시각이 9시간 어긋날 때 — 런북

[concept.md](concept.md)의 실험을 돌리는 절차와, 2026-12-24 오후(16:57 ~ 17:05)에 이 맥에서 얻은 출력이다. 시나리오마다 안에서 실험을 3회 돌리고, 1회의 출력만 찍은 뒤 2회 · 3회가 1회와 글자까지 같은지 끝 줄에 적는다. `now`는 3회를 표의 행으로 찍는다. `frac`은 실험 일부가 1회짜리라 명령 자체를 3번 돌렸다. 검토를 반영하며 더한 `change` · `jpa` 시나리오와 컨테이너 JVM 측정은 같은 날 밤(23:13 ~ 23:30)에 돌렸다.

## 목차

- [준비](#준비)
- [명령과 옵션](#명령과-옵션)
- [① JVM 시간대와 now() — now](#-jvm-시간대와-now--now)
- [② DATETIME과 TIMESTAMP — column](#-datetime과-timestamp--column)
- [③ 드라이버 기본 설정 — driver](#-드라이버-기본-설정--driver)
- [④ 드라이버 설정 여섯 — combo](#-드라이버-설정-여섯--combo)
- [⑤ "오늘 주문" — today](#-오늘-주문--today)
- [⑥ 소수 초 — frac](#-소수-초--frac)
- [⑦ JSON — json](#-json--json)
- [⑧ MySQL 클라이언트로 직접 보기](#-mysql-클라이언트로-직접-보기)
- [⑨ 설정을 바꾸면 — change](#-설정을-바꾸면--change)
- [⑩ JPA로 넣으면 — jpa](#-jpa로-넣으면--jpa)
- [컨테이너 JVM — CtrProbe](#컨테이너-jvm--ctrprobe)
- [단서 — 확인한 것과 소스 · 추론](#단서--확인한-것과-소스--추론)
- [정리](#정리)

## 준비

- Docker. 이 맥은 OrbStack이다. 이미지 `mysql:8.0`(이 노트는 8.0.46)을 쓴다. 컨테이너 JVM 측정만 `eclipse-temurin:21-jdk`를 쓴다. 이미 받아 둔 이미지만 썼다(`--pull=never`). `now` · `json`은 Docker 없이 돈다.
- 새 의존성은 없다. 소스 세트 `dt`(`src/dt`)는 Spring Boot가 이미 끌어온 `spring-boot-starter-json`(Jackson)과 MySQL 드라이버를 쓰고, `jpa` 시나리오만 메인 소스 세트와 같은 버전의 `hibernate-core`(6.6.53)를 더 쓴다. 이 노트의 실행은 모두 Gradle `--offline`으로 했다.
- 포트는 `127.0.0.1:18309`만 쓴다. 맥의 8080은 건드리지 않는다.
- 맥의 시스템 시간대 · 설정은 바꾸지 않는다. JVM 시간대는 `-Ptz=`(= `-Duser.timezone=`)나 시나리오 안의 `TimeZone.setDefault`로만 바꾼다. MySQL 서버의 전역 시간대는 `combo`의 `--dt.server`를 줄 때만 실험 동안 바꾸고 되돌린다.
- 명령은 레포 루트(`build.gradle`이 있는 곳)에서 친다. Gradle은 JDK 17로 띄우고, 실험 코드는 툴체인 JDK 21로 빌드된다(레포 규칙). fish · zsh 모두에서 도는 `env` 형태다.

```bash
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q dtLab -Pscenario=now
```

`JAVA_HOME`은 이 맥의 sdkman 경로다. 자기 JDK 17 경로로 바꿔 쓴다. 아래에서는 짧게 `./gradlew -q dtLab ...`으로 적는다.

**`dtLab`이 하는 일**

1. DB가 필요한 시나리오면 컨테이너 `dt-lab-mysql`이 없을 때 띄운다. 데이터는 컨테이너 메모리(tmpfs)에 둔다. 컨테이너 시간대는 주지 않는다(이미지 기본값). 이미 떠 있으면 다시 쓴다.
2. 머리에 시작할 때의 JVM 기본 시간대 · MySQL · 드라이버 버전을 찍는다.
3. 시나리오가 쓰는 테이블을 지우고 다시 만든 뒤 잰다. 앱 프레임워크 없이 JDBC `DriverManager`로 연결한다. `json`만 Jackson 자동 설정 하나를 들인 Spring Boot 앱을 띄운다(웹 서버 · DB 없음). `jpa`는 Hibernate `SessionFactory`를 설정마다 새로 만든다(Spring 없음).

**서버 쪽에서 보는 법**

| 무엇                 | 어떻게                                                                                                          |
| -------------------- | --------------------------------------------------------------------------------------------------------------- |
| 서버가 받은 SQL      | general log를 테이블(`mysql.general_log`)로 켜고 읽는다(`driver` · `combo` · `frac`). 넣는 동안만 켠다          |
| 서버가 가진 순간     | 관찰용 연결(드라이버 설정 없음)에서 `UNIX_TIMESTAMP(ts)`. 드라이버 변환을 피하려고 시각은 `CAST(... AS CHAR)`로 |
| 세션 시간대          | `SELECT @@session.time_zone`                                                                                    |
| "지금"을 한 순간으로 | SQL은 `SET timestamp = 에포크 초`, 자바는 `Clock.fixed`                                                         |

general log는 서버 전체의 것이다. 실험하는 동안 이 서버에 다른 클라이언트가 없어야 로그에 실험의 문장만 남는다. 이 노트를 잴 때는 다른 연결이 없었다. 검토 등으로 여럿이 같은 컨테이너를 쓸 때는 `SHOW PROCESSLIST`로 다른 연결이 있는지 먼저 본다. `driver` · `frac`은 로그에서 실험 테이블 이름(`drv` · `fr2` · `rt9`)으로 고르니 다른 연결의 문장이 섞여도 걸러진다. 하지만 `combo`는 `time_zone`이 든 `SET` 줄을 고르므로 다른 실행(`column` · `today` 등)의 `SET time_zone`도 잡힌다. 또 DB 시나리오는 시작할 때 general log를 끄고, 로그를 켤 때 비운다. 둘 다 서버 전체에 걸리니, 같은 컨테이너를 여럿이 쓸 때는 한 번에 한 실행만 한다. 위 걸러 내기는 같은 컨테이너를 혼자 쓸 때의 이야기다.

## 명령과 옵션

```bash
./gradlew -q dtLab -Pscenario=now
./gradlew -q dtLab -Pscenario=column
./gradlew -q dtLab -Pscenario=driver
./gradlew -q dtLab -Pscenario=combo
./gradlew -q dtLab -Pscenario=change
./gradlew -q dtLab -Pscenario=jpa
./gradlew -q dtLab -Pscenario=today
./gradlew -q dtLab -Pscenario=frac
./gradlew -q dtLab -Pscenario=json
```

옵션은 `--dt.이름=값`을 `-Pargs='...'` 안에 띄어쓰기로 넣는다. JVM 시간대는 `-Ptz=`로 준다.

```bash
./gradlew -q dtLab -Pscenario=combo -Pargs='--dt.server=+09:00'
./gradlew -q dtLab -Pscenario=now -Ptz=UTC
```

| 옵션          | 기본값    | 쓰는 곳                                                                                      |
| ------------- | --------- | -------------------------------------------------------------------------------------------- |
| `--dt.reps`   | 3         | 시나리오 안의 반복 횟수                                                                      |
| `--dt.server` | (안 바꿈) | `combo`에서 실험 동안 `SET GLOBAL time_zone`을 이 값으로. 끝나면 처음 값으로 되돌린다        |
| `-Ptz`        | (안 줌)   | JVM을 `-Duser.timezone=값`으로 띄운다. `driver` · `combo` · `json`은 안에서 서울로 못 박는다 |

시나리오와 파일은 [`src/dt` README](../../../src/dt/java/com/example/demo/notes/dt/README.md)에 있다.

## ① JVM 시간대와 now() — now

concept 2절. 한 JVM 안에서 `TimeZone.setDefault`로 서울 → UTC를 바꿔 가며 바로 이어서 찍는다. 시간대 클래스를 처음 읽는 시간이 섞이지 않게 예열 1회를 먼저 돈다.

```text
# dtLab now · 2026-12-24 16:57:39 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회

## (1) 같은 순간, 기본 시간대만 바꿔 다섯 가지 "지금"
기본 시간대 Asia/Seoul
   Instant.now()         2026-12-24T07:57:39.462Z
   LocalDateTime.now()   2026-12-24T16:57:39.462
   ZonedDateTime.now()   2026-12-24T16:57:39.462+09:00[Asia/Seoul]
   new Date().toString() Thu Dec 24 16:57:39 KST 2026
   currentTimeMillis()   1798099059462
기본 시간대 UTC
   Instant.now()         2026-12-24T07:57:39.462Z
   LocalDateTime.now()   2026-12-24T07:57:39.462
   ZonedDateTime.now()   2026-12-24T07:57:39.462Z[UTC]
   new Date().toString() Thu Dec 24 07:57:39 UTC 2026
   currentTimeMillis()   1798099059462

UTC 쪽 값 - 서울 쪽 값 (예열 1회 뒤 3회. 두 번 찍는 사이의 경과가 섞인다)
회  Instant      LocalDateTime    Zoned 순간   Date 순간    millis
1   +0.111ms     -9h +0.094ms     +0.080ms     +0.000ms     +0ms
2   +0.199ms     -9h +0.173ms     +0.157ms     +0.000ms     +0ms
3   +0.197ms     -9h +0.172ms     +0.155ms     +0.000ms     +0ms

## (2) 서울 JVM 이 만든 LocalDateTime 을 UTC JVM 이 순간으로 되돌리면
   실제 순간                       2026-12-24T07:57:40Z
   서울 JVM 의 LocalDateTime       2026-12-24T16:57:40   (오프셋 없음)
   UTC JVM 이 atZone(기본 시간대)  2026-12-24T16:57:40Z
   차이                            PT9H
```

- 아래 표의 각 칸은 "UTC 쪽 값 - 서울 쪽 값"이다. 두 번 찍는 사이 1ms보다 훨씬 짧은 시간(0.04 ~ 0.2ms, 아래 `-Ptz=UTC` 실행 포함)이 흘러서 0이 아니다. `LocalDateTime`만 거기에 -9h가 더해졌다.
- `Date 순간`과 `millis`는 밀리초 단위라 대부분 0이다.
- 예열을 넣기 전의 첫 실행은 1회만 수십 ms로 튀었다(시간대 클래스를 처음 읽는 시간. 이때의 원본 출력은 남기지 않았다). 검토에서 같은 다섯 호출을 예열 없이 따로 재니 첫 회 33ms, 둘째 회 0.07ms였다. 그래서 예열을 넣었다.

`-Ptz=UTC`로 JVM을 UTC로 띄운 실행이다. 머리의 시작 시간대만 다르고, 시나리오가 같은 두 시간대를 찍으므로 모양이 같다.

```text
# dtLab now · 2026-12-24 07:57:54 +00:00
# JDK 21 · JVM 기본 시간대 UTC (user.timezone=UTC) · 반복 3회

## (1) 같은 순간, 기본 시간대만 바꿔 다섯 가지 "지금"
기본 시간대 Asia/Seoul
   Instant.now()         2026-12-24T07:57:54.221Z
   LocalDateTime.now()   2026-12-24T16:57:54.221
   ZonedDateTime.now()   2026-12-24T16:57:54.221+09:00[Asia/Seoul]
   new Date().toString() Thu Dec 24 16:57:54 KST 2026
   currentTimeMillis()   1798099074221
기본 시간대 UTC
   Instant.now()         2026-12-24T07:57:54.221Z
   LocalDateTime.now()   2026-12-24T07:57:54.221
   ZonedDateTime.now()   2026-12-24T07:57:54.221Z[UTC]
   new Date().toString() Thu Dec 24 07:57:54 UTC 2026
   currentTimeMillis()   1798099074221

UTC 쪽 값 - 서울 쪽 값 (예열 1회 뒤 3회. 두 번 찍는 사이의 경과가 섞인다)
회  Instant      LocalDateTime    Zoned 순간   Date 순간    millis
1   +0.042ms     -9h +0.038ms     +0.036ms     +0.000ms     +0ms
2   +0.227ms     -9h +0.190ms     +0.164ms     +0.000ms     +0ms
3   +0.191ms     -9h +0.188ms     +0.177ms     +0.000ms     +0ms

## (2) 서울 JVM 이 만든 LocalDateTime 을 UTC JVM 이 순간으로 되돌리면
   실제 순간                       2026-12-24T07:57:55Z
   서울 JVM 의 LocalDateTime       2026-12-24T16:57:55   (오프셋 없음)
   UTC JVM 이 atZone(기본 시간대)  2026-12-24T16:57:55Z
   차이                            PT9H
```

## ② DATETIME과 TIMESTAMP — column

concept 3절. 값은 SQL 리터럴로 넣고 `CAST(... AS CHAR)`로 읽어 드라이버가 끼어들지 않는다. `NOW()`는 `SET timestamp = 1798074000`(2026-12-24 01:00:00 UTC)으로 묶었다.

```text
# dtLab column · 2026-12-24 16:57:42 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0

## (1) 서버의 시간대 기본값
   @@system_time_zone   UTC
   @@global.time_zone   SYSTEM
   @@session.time_zone  SYSTEM
   이름 있는 시간대 표   1795개 (Asia/Seoul 같은 이름을 쓸 수 있나)

## (2) time_zone='+09:00' 에서 넣은 두 행을, 세션 시간대를 바꿔 가며 읽는다
   넣은 것: 리터럴 '2026-12-24 10:00:00' 을 두 열에 · NOW() 를 두 열에
           (NOW() 는 SET timestamp 로 서울 10:00 = UTC 01:00 에 묶었다)
time_zone = '+09:00'
   행       DATETIME              TIMESTAMP
   리터럴   2026-12-24 10:00:00   2026-12-24 10:00:00
   NOW()    2026-12-24 10:00:00   2026-12-24 10:00:00
time_zone = '+00:00'
   행       DATETIME              TIMESTAMP
   리터럴   2026-12-24 10:00:00   2026-12-24 01:00:00
   NOW()    2026-12-24 10:00:00   2026-12-24 01:00:00
time_zone = '-05:00'
   행       DATETIME              TIMESTAMP
   리터럴   2026-12-24 10:00:00   2026-12-23 20:00:00
   NOW()    2026-12-24 10:00:00   2026-12-23 20:00:00

## (3) NOW() · CURDATE() 도 세션 시간대를 따르나 (같은 순간에 묶음)
   time_zone  NOW()                UTC_TIMESTAMP()      CURDATE()   UNIX
   +09:00     2026-12-24 10:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   +00:00     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   SYSTEM     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000

## (4) TIMESTAMP 의 끝 — 2038-01-19 03:14:07 UTC
   sql_mode = ONLY_FULL_GROUP_BY, STRICT_TRANS_TABLES, NO_ZERO_IN_DATE,
              NO_ZERO_DATE, ERROR_FOR_DIVISION_BY_ZERO, NO_ENGINE_SUBSTITUTION
   +00:00 TIMESTAMP '2038-01-19 03:14:07' → 들어감: 2038-01-19 03:14:07
   +00:00 TIMESTAMP '2038-01-19 03:14:08' → 오류 1292
         Data truncation: Incorrect datetime value: '2038-01-19 03:14:08'
         for column 'ts' at row 1
   +09:00 TIMESTAMP '2038-01-19 12:14:08' → 오류 1292
         Data truncation: Incorrect datetime value: '2038-01-19 12:14:08'
         for column 'ts' at row 1
   +09:00 DATETIME  '2038-01-19 12:14:08' → 들어감: 2038-01-19 12:14:08
   +09:00 DATETIME  '9999-12-31 23:59:59' → 들어감: 9999-12-31 23:59:59
   +00:00 TIMESTAMP '1970-01-01 00:00:00' → 오류 1292
         Data truncation: Incorrect datetime value: '1970-01-01 00:00:00'
         for column 'ts' at row 1
   sql_mode = '' (엄격 모드를 끄면)
   +00:00 TIMESTAMP '2038-01-19 03:14:08' → 들어감: 0000-00-00 00:00:00
         경고 1264: Out of range value for column 'ts' at row 1

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)
```

- (1)의 "이름 있는 시간대 표 1795개"는 `mysql.time_zone_name`의 행 수다. 이 이미지는 시작할 때 시간대 표를 채워 두어 `SET time_zone = 'Asia/Seoul'`이 된다. `combo`의 (E)가 그 이름을 쓴다.
- (4)의 `Data truncation:`은 드라이버가 서버 오류 1292를 `MysqlDataTruncation`(JDBC `DataTruncation`의 하위 클래스)으로 감싸며 앞에 붙은 말이다(소스). 서버 메시지는 그 뒤의 `Incorrect datetime value`다.
- 엄격 모드를 끈 줄은 그 행에만 `SET sql_mode = ''`을 하고 바로 되돌렸다.

## ③ 드라이버 기본 설정 — driver

concept 4-1절. JVM 기본 시간대는 시나리오 안에서 `Asia/Seoul`로 못 박는다(`TimeZone.setDefault`, 연결 전에). 접속 문자열에는 드라이버 설정이 없다.

```text
# dtLab driver · 2026-12-24 16:57:43 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0
# 이 시나리오의 JVM 기본 시간대: Asia/Seoul (TimeZone.setDefault)
# 접속 문자열: 드라이버 설정 없음
# 넣는 순간 X = 2026-12-24T01:00:00Z (서울 2026-12-24 10:00)

## (0) 이 연결의 세션 time_zone: SYSTEM

## (1) setObject(값) → 서버가 받은 문장의 VALUES (general log)
   ('LocalDateTime', '2026-12-24 10:00:00', '2026-12-24 10:00:00')
   ('Instant', '2026-12-24 10:00:00', '2026-12-24 10:00:00')
   ('OffsetDateTime', '2026-12-24 10:00:00', '2026-12-24 10:00:00')
   ('ZonedDateTime', '2026-12-24 10:00:00', '2026-12-24 10:00:00')
   ('Timestamp', '2026-12-24 10:00:00', '2026-12-24 10:00:00')

## (2) 서버에 남은 값 — 다른 연결에서 time_zone='+00:00' 으로, 문자열로 읽음
   넣은 타입       DATETIME             TIMESTAMP (UTC)      순간 - X
   LocalDateTime   2026-12-24 10:00:00  2026-12-24 10:00:00  +9h
   Instant         2026-12-24 10:00:00  2026-12-24 10:00:00  +9h
   OffsetDateTime  2026-12-24 10:00:00  2026-12-24 10:00:00  +9h
   ZonedDateTime   2026-12-24 10:00:00  2026-12-24 10:00:00  +9h
   Timestamp       2026-12-24 10:00:00  2026-12-24 10:00:00  +9h

## (3) 같은 연결로 다시 읽으면
   넣은 타입       dt → LDT         ts → Timestamp 순간  ts → OffsetDateTime
   LocalDateTime   2026-12-24T10:00 2026-12-24T01:00:00Z 2026-12-24T10:00+09:00
   Instant         2026-12-24T10:00 2026-12-24T01:00:00Z 2026-12-24T10:00+09:00
   OffsetDateTime  2026-12-24T10:00 2026-12-24T01:00:00Z 2026-12-24T10:00+09:00
   ZonedDateTime   2026-12-24T10:00 2026-12-24T01:00:00Z 2026-12-24T10:00+09:00
   Timestamp       2026-12-24T10:00 2026-12-24T01:00:00Z 2026-12-24T10:00+09:00

## (4) 읽을 때 Instant · ZonedDateTime 으로 바로 받을 수 있나
   (ts 열, Timestamp 로 넣은 행)
   getObject(ts, Instant) → 예외
      SQLException: Conversion not supported for type java.time.Instant
   getObject(ts, ZonedDateTime) → 2026-12-24T10:00+09:00[Asia/Seoul]
   getObject(ts, LocalDateTime) → 2026-12-24T10:00

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)
```

- (1)은 넣는 동안만 general log를 켜서 `INSERT INTO drv`가 든 줄의 `VALUES` 뒤만 옮겼다.
- (2)의 "순간 - X"는 `UNIX_TIMESTAMP(ts) - 1798074000`이다.
- (3)은 쓴 연결 그대로 `getObject(…, LocalDateTime.class)` · `getTimestamp(…).toInstant()` · `getObject(…, OffsetDateTime.class)`로 읽었다.

## ④ 드라이버 설정 여섯 — combo

concept 4-2절. 설정마다 테이블을 새로 만들고, 서울 JVM으로 `Timestamp` X와 `LocalDateTime` 10:00을 넣는다. 그다음 관찰용 연결로 서버 값을 읽고, `TimeZone.setDefault(UTC)` 뒤에 같은 설정으로 새로 연결해 다시 읽는다. 드라이버는 연결할 때 JVM 기본 시간대를 읽으므로(`NativeProtocol.configureTimeZone`, 소스) 새 연결을 만들어야 UTC JVM이 된다.

```text
# dtLab combo · 2026-12-24 16:58:14 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0
# 쓰는 앱: JVM Asia/Seoul
# 넣는 값: Timestamp X = 2026-12-24T01:00:00Z (서울 10:00) · LDT 10:00
# 서버: @@global.time_zone = SYSTEM, @@system_time_zone = UTC

설정 (접속 문자열에 더한 것)
   (A) 없음 (기본값)
   (B) serverTimezone=Asia/Seoul
   (C) serverTimezone=UTC
   (D) connectionTimeZone=SERVER
   (E) forceConnectionTimeZoneToSession=true
   (F) serverTimezone=UTC&preserveInstants=false

설정 세션 tz     TS:서버  TS:서울앱 TS:UTC앱 DT값   DT:서울앱 DT:UTC앱 LDT→TS
(A)  SYSTEM      +9h      0         +9h      10:00  0         +9h      +9h
(B)  SYSTEM      +9h      0         0        10:00  0         0        +9h
(C)  SYSTEM      0        0         0        01:00  0         0        +9h
(D)  SYSTEM      0        0         0        01:00  0         0        +9h
(E)  Asia/Seoul  0        0         0        10:00  0         +9h      0
(F)  SYSTEM      +9h      0         +9h      10:00  0         +9h      +9h
LDT→DT  (A) 10:00 (B) 10:00 (C) 10:00 (D) 10:00 (E) 10:00 (F) 10:00

쓰는 앱이 연결하는 동안 드라이버가 보낸 SET ... time_zone (general log)
   (E) SET SESSION time_zone='Asia/Seoul'

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)

TS · DT = Timestamp X 를 넣은 TIMESTAMP 열 · DATETIME 열
서버 = 서버가 가진 순간 - X (UNIX_TIMESTAMP, 관찰용 연결)
세션 tz = 쓰는 앱 연결의 @@session.time_zone
서울앱 · UTC앱 = 같은 설정에 JVM 시간대만 다른 앱이 getTimestamp 로 읽은
                순간 - X
DT값 = DATETIME 열에 적힌 시각
LDT→TS = LocalDateTime 10:00 을 넣은 TIMESTAMP 열의 서버 순간 - X
LDT→DT = LocalDateTime 10:00 을 넣은 DATETIME 열에 적힌 시각
```

- "쓰는 앱이 연결하는 동안 드라이버가 보낸 SET ... time_zone"은 쓰는 앱의 연결 동안 general log에서 `time_zone`이 든 줄 중 `SET`으로 시작하는 것만 골랐다. 연결할 때 드라이버가 보내는 변수 묶음 `SELECT`(`@@time_zone` · `@@system_time_zone` 포함)는 여섯 설정 모두 같아서 뺐다.
- (D) `SERVER`가 세션 시간대를 알아내는 데 쓰는 값은 그 변수 묶음의 `@@time_zone` · `@@system_time_zone`이다(드라이버 설정 설명, 소스).
- concept 4-2 · 4-3 본문의 표는 이 출력에서 (A) · (C) · (D) · (E) 넷 줄과 다섯 열만 옮긴 것이다. (B) · (F)와 DT:서울앱 · DT:UTC앱 열은 이 전체 표에서 본다.

서버 전역 시간대를 서울로 바꾼 실행이다(`-Pargs='--dt.server=+09:00'`, concept 4-3). 실험 동안만 `SET GLOBAL time_zone = '+09:00'`이고, 끝에 처음 값(`SYSTEM`)으로 되돌렸다.

```text
# dtLab combo · 2026-12-24 16:58:17 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0
# 쓰는 앱: JVM Asia/Seoul
# 넣는 값: Timestamp X = 2026-12-24T01:00:00Z (서울 10:00) · LDT 10:00
# 서버: @@global.time_zone = +09:00, @@system_time_zone = UTC

설정 (접속 문자열에 더한 것)
   (A) 없음 (기본값)
   (B) serverTimezone=Asia/Seoul
   (C) serverTimezone=UTC
   (D) connectionTimeZone=SERVER
   (E) forceConnectionTimeZoneToSession=true
   (F) serverTimezone=UTC&preserveInstants=false

설정 세션 tz     TS:서버  TS:서울앱 TS:UTC앱 DT값   DT:서울앱 DT:UTC앱 LDT→TS
(A)  +09:00      0        0         +9h      10:00  0         +9h      0
(B)  +09:00      0        0         0        10:00  0         0        0
(C)  +09:00      -9h      0         0        01:00  0         0        0
(D)  +09:00      0        0         0        10:00  0         0        0
(E)  Asia/Seoul  0        0         0        10:00  0         +9h      0
(F)  +09:00      0        0         +9h      10:00  0         +9h      0
LDT→DT  (A) 10:00 (B) 10:00 (C) 10:00 (D) 10:00 (E) 10:00 (F) 10:00

쓰는 앱이 연결하는 동안 드라이버가 보낸 SET ... time_zone (general log)
   (E) SET SESSION time_zone='Asia/Seoul'

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)

TS · DT = Timestamp X 를 넣은 TIMESTAMP 열 · DATETIME 열
서버 = 서버가 가진 순간 - X (UNIX_TIMESTAMP, 관찰용 연결)
세션 tz = 쓰는 앱 연결의 @@session.time_zone
서울앱 · UTC앱 = 같은 설정에 JVM 시간대만 다른 앱이 getTimestamp 로 읽은
                순간 - X
DT값 = DATETIME 열에 적힌 시각
LDT→TS = LocalDateTime 10:00 을 넣은 TIMESTAMP 열의 서버 순간 - X
LDT→DT = LocalDateTime 10:00 을 넣은 DATETIME 열에 적힌 시각
(@@global.time_zone 을 SYSTEM 으로 되돌렸다)
```

## ⑤ "오늘 주문" — today

concept 5절. 두 표에 같은 주문 다섯 건을 저장 규칙만 달리해 넣는다. SQL 쪽은 세는 동안만 `SET time_zone` · `SET timestamp`로 묶고 바로 `DEFAULT`로 되돌린다. 자바 쪽 시작은 `LocalDate.now(Clock.fixed(지금, 시간대)).atStartOfDay()`로 만들어 `?`로 넘긴다(`LocalDateTime`이라 드라이버가 바꾸지 않는다, ④).

```text
# dtLab today · 2026-12-24 16:57:47 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0

주문 (서울 시각 → orders_kst 에 적힌 값 · orders_utc 에 적힌 값)
   #1  서울 12-23 08:00  →  kst 12-23 08:00 · utc 12-22 23:00
   #2  서울 12-23 20:00  →  kst 12-23 20:00 · utc 12-23 11:00
   #3  서울 12-24 00:10  →  kst 12-24 00:10 · utc 12-23 15:10
   #4  서울 12-24 03:00  →  kst 12-24 03:00 · utc 12-23 18:00
   #5  서울 12-24 08:00  →  kst 12-24 08:00 · utc 12-23 23:00
서울 12-24 의 "오늘 주문"은 #3 · #4 · #5 의 3건이다

## 지금 = 서울 12-24 08:30 (UTC 12-23 23:30)
   시작을 정하는 법                  시작         orders_kst      orders_utc
   SQL CURDATE() · 세션 +00:00       12-23 00:00  5건 #1,2,3,4,5  4건 #2,3,4,5
   SQL CURDATE() · 세션 +09:00       12-24 00:00  3건 #3,4,5      0건
   자바 LocalDate.now() · JVM 서울   12-24 00:00  3건 #3,4,5      0건
   자바 LocalDate.now() · JVM UTC    12-23 00:00  5건 #1,2,3,4,5  4건 #2,3,4,5
   자바 서울 자정 → UTC 벽시계       12-23 15:00  4건 #2,3,4,5    3건 #3,4,5

## 지금 = 서울 12-24 13:00 (UTC 12-24 04:00)
   시작을 정하는 법                  시작         orders_kst      orders_utc
   SQL CURDATE() · 세션 +00:00       12-24 00:00  3건 #3,4,5      0건
   SQL CURDATE() · 세션 +09:00       12-24 00:00  3건 #3,4,5      0건
   자바 LocalDate.now() · JVM 서울   12-24 00:00  3건 #3,4,5      0건
   자바 LocalDate.now() · JVM UTC    12-24 00:00  3건 #3,4,5      0건
   자바 서울 자정 → UTC 벽시계       12-23 15:00  4건 #2,3,4,5    3건 #3,4,5

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)
```

## ⑥ 소수 초 — frac

concept 6절. (1) · (2) · (5)는 명령 한 번에 1회, (3) · (4)는 명령 한 번에 3회다. 명령을 3번 돌렸다(16:57 · 16:57 · 16:58). 아래는 첫 번째다.

```text
# dtLab frac · 2026-12-24 16:57:49 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0

## (1) 정밀도 0 열에 소수 초가 붙은 리터럴을 넣으면
sql_mode 기본값
   넣은 리터럴               DATETIME             TIMESTAMP
   '2026-12-31 23:59:59.4'   2026-12-31 23:59:59  2026-12-31 23:59:59
   '2026-12-31 23:59:59.5'   2027-01-01 00:00:00  2027-01-01 00:00:00
   '2026-12-31 23:59:59.6'   2027-01-01 00:00:00  2027-01-01 00:00:00
sql_mode 에 TIME_TRUNCATE_FRACTIONAL 을 더하면
   넣은 리터럴               DATETIME             TIMESTAMP
   '2026-12-31 23:59:59.4'   2026-12-31 23:59:59  2026-12-31 23:59:59
   '2026-12-31 23:59:59.5'   2026-12-31 23:59:59  2026-12-31 23:59:59
   '2026-12-31 23:59:59.6'   2026-12-31 23:59:59  2026-12-31 23:59:59

## (2) 자바 LocalDateTime 23:59:59.600 을 setObject 로 DATETIME 에
   서버가 받은 문장: INSERT INTO fr2 VALUES (1, '2026-12-31 23:59:59.6')
   남은 값: 2027-01-01 00:00:00
   WHERE created_at < '2027-01-01' 로 12-31 주문을 세면: 0건

## (3) Instant.now() 의 소수 자릿수 — 10만 번 부르기
   회  마이크로 아래(ns)가 0 아님    예
   1   0 / 100000                    .437893000 .443378000 .446657000 .449396000
   2   0 / 100000                    .456119000 .458422000 .460669000 .462893000
   3   0 / 100000                    .463344000 .469850000 .472062000 .474107000

## (4) LocalDateTime.now() 를 넣고 다시 읽어 equals — 1000개씩
   회  DATETIME      DATETIME(3)   DATETIME(6)
   1   0 / 1000      0 / 1000      1000 / 1000
   2   0 / 1000      2 / 1000      1000 / 1000
   3   0 / 1000      1 / 1000      1000 / 1000

## (5) 나노초까지 있는 값을 DATETIME(6) 에 (리눅스 JDK 의 now() 를 흉내)
   서버가 받은 문장: INSERT INTO rt9 VALUES (1, '2026-12-24 10:00:00.123457')
   서버가 받은 문장: INSERT INTO rt9 VALUES (2, '2026-12-24 10:00:00.123456')
   그대로 넣음
      넣은 값 2026-12-24T10:00:00.123456789
      읽은 값 2026-12-24T10:00:00.123457
      equals false
   truncatedTo(MICROS) 뒤에 넣음
      넣은 값 2026-12-24T10:00:00.123456
      읽은 값 2026-12-24T10:00:00.123456
      equals true
```

나머지 두 번의 (3) · (4)다. (1) · (2) · (5)는 세 번 모두 글자까지 같았다.

```text
# dtLab frac · 2026-12-24 16:57:58 +09:00
## (3) Instant.now() 의 소수 자릿수 — 10만 번 부르기
   회  마이크로 아래(ns)가 0 아님    예
   1   0 / 100000                    .000670000 .005894000 .009121000 .012035000
   2   0 / 100000                    .019462000 .021675000 .023922000 .026267000
   3   0 / 100000                    .026633000 .033738000 .036029000 .038031000

## (4) LocalDateTime.now() 를 넣고 다시 읽어 equals — 1000개씩
   회  DATETIME      DATETIME(3)   DATETIME(6)
   1   0 / 1000      1 / 1000      1000 / 1000
   2   0 / 1000      2 / 1000      1000 / 1000
   3   0 / 1000      1 / 1000      1000 / 1000

# dtLab frac · 2026-12-24 16:58:01 +09:00
## (3) Instant.now() 의 소수 자릿수 — 10만 번 부르기
   회  마이크로 아래(ns)가 0 아님    예
   1   0 / 100000                    .006568000 .012353000 .015789000 .018560000
   2   0 / 100000                    .026303000 .028725000 .031040000 .033208000
   3   0 / 100000                    .033568000 .040868000 .042991000 .044985000

## (4) LocalDateTime.now() 를 넣고 다시 읽어 equals — 1000개씩
   회  DATETIME      DATETIME(3)   DATETIME(6)
   1   0 / 1000      1 / 1000      1000 / 1000
   2   0 / 1000      0 / 1000      1000 / 1000
   3   0 / 1000      2 / 1000      1000 / 1000
```

- (3)의 "예"는 10만 번 중 0 · 33,333 · 66,666 · 99,999번째(0부터 셈) 값의 소수 부분이다.
- (4)는 회마다 테이블을 새로 만들고 `LocalDateTime.now()` 1,000개를 세 열에 같이 넣는다(배치 한 번, 트랜잭션 하나). 다시 읽어 `getObject(…, LocalDateTime.class)`가 넣은 값과 `equals`인 개수다.
- (5)의 첫 줄은 드라이버가 나노초를 마이크로초로 반올림한 글자다(`.123456789` → `.123457`).

## ⑦ JSON — json

concept 7절. Docker가 필요 없다. 매퍼 (a) · (b) · (c)와 `adjust-dates-to-context-time-zone=false` 매퍼는 `spring.jackson.*` 속성만 바꿔 Boot 앱을 띄우고 `ObjectMapper` 빈을 꺼냈다. (d)는 `new ObjectMapper()`다.

```text
# dtLab json · 2026-12-24 17:05:06 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# Jackson 2.21.4 · Spring Boot 3.5.15 · JVM 기본 시간대 Asia/Seoul
# 같은 순간 X = 2026-12-24T01:00:00Z (서울 10:00)
# LocalDateTime 은 서울 벽시계 10:00

## (0) 매퍼마다 설정 값
   WRITE_DATES_AS_TIMESTAMPS · ADJUST_DATES_TO_CONTEXT_TIME_ZONE · 시간대
   (a) false · true · UTC
   (b) false · true · Asia/Seoul
   (c) true · true · UTC
   (d) true · true · UTC

## (1) 직렬화 — writeValueAsString(값)
(a) Boot 기본값
   LocalDateTime   "2026-12-24T10:00:00"
   Instant         "2026-12-24T01:00:00Z"
   OffsetDateTime  "2026-12-24T10:00:00+09:00"
   ZonedDateTime   "2026-12-24T10:00:00+09:00"
   java.util.Date  "2026-12-24T01:00:00.000+00:00"
(b) spring.jackson.time-zone=Asia/Seoul
   LocalDateTime   "2026-12-24T10:00:00"
   Instant         "2026-12-24T01:00:00Z"
   OffsetDateTime  "2026-12-24T10:00:00+09:00"
   ZonedDateTime   "2026-12-24T10:00:00+09:00"
   java.util.Date  "2026-12-24T10:00:00.000+09:00"
(c) spring.jackson.serialization.write-dates-as-timestamps=true
   LocalDateTime   [2026,12,24,10,0]
   Instant         1798074000.000000000
   OffsetDateTime  1798074000.000000000
   ZonedDateTime   1798074000.000000000
   java.util.Date  1798074000000
(d) new ObjectMapper() — Boot 밖에서 직접 만든 것
   LocalDateTime   예외 InvalidDefinitionException: not supported by default
   Instant         예외 InvalidDefinitionException: not supported by default
   OffsetDateTime  예외 InvalidDefinitionException: not supported by default
   ZonedDateTime   예외 InvalidDefinitionException: not supported by default
   java.util.Date  1798074000000
   (d) 예외 메시지 전문:
      Java 8 date/time type `java.time.LocalDateTime` not supported by
      default: add Module
      "com.fasterxml.jackson.datatype:jackson-datatype-jsr310" to enable
      handling (or disable `MapperFeature.REQUIRE_HANDLERS_FOR_JAVA8_TIMES`)

## (2) 역직렬화 — 오프셋 없는 "2026-12-24T10:00:00" 을 받으면
   읽는 타입      (a) Boot 기본값             (b) time-zone=Asia/Seoul
   LocalDateTime  2026-12-24T10:00            2026-12-24T10:00
   Instant        예외 InvalidFormatException 예외 InvalidFormatException
   OffsetDateTime 예외 InvalidFormatException 예외 InvalidFormatException
   ZonedDateTime  예외 InvalidFormatException 예외 InvalidFormatException
   Date           2026-12-24T10:00:00Z        2026-12-24T01:00:00Z

## (3) 역직렬화 — 오프셋 있는 "2026-12-24T10:00:00+09:00" 을 받으면
   읽는 타입      (a) Boot 기본값             (b) time-zone=Asia/Seoul
   LocalDateTime  예외 InvalidFormatException 예외 InvalidFormatException
   Instant        2026-12-24T01:00:00Z        2026-12-24T01:00:00Z
   OffsetDateTime 2026-12-24T01:00Z           2026-12-24T10:00+09:00
   ZonedDateTime  2026-12-24T01:00Z           2026-12-24T10:00+09:00[Asia/Seoul]
   Date           2026-12-24T01:00:00Z        2026-12-24T01:00:00Z
   (a) 에서 spring.jackson.deserialization.adjust-dates-to-context-time-zone
       =false 만 바꾸면: OffsetDateTime 2026-12-24T10:00+09:00

## (4) 서울 서버가 보낸 문자열을 다른 시간대의 클라이언트가 자기 시간대로 읽으면
   (클라이언트 = JVM 기본 시간대만 바꾼 자바.
    오프셋 없는 문자열: LocalDateTime.parse 뒤 atZone(기본 시간대)
    오프셋 있는 문자열: OffsetDateTime.parse)
   클라이언트 시간대     오프셋 없음: 순간 - X   오프셋 +09:00: 순간 - X
   Asia/Seoul            0                       0
   UTC                   +9h                     0
   America/Los_Angeles   +17h                    0

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)
```

- (1)의 (d) 예외는 다섯 줄 모두 같은 메시지라 줄였다. 전문은 그 아래 "(d) 예외 메시지 전문"이다.
- (4)는 JVM 기본 시간대만 바꾼 자바로 "자기 시간대로 읽는 클라이언트"를 흉내 냈다. 브라우저에서는 재지 않았다.

## ⑧ MySQL 클라이언트로 직접 보기

concept 8절의 "할 수 있다" 둘째 줄. 실험 컨테이너에서 서버의 시간대 변수를 보고, `driver`가 남긴 `drv` 테이블을 세션 시간대를 바꿔 읽는다. `-Pscenario=driver`를 돌린 뒤에 친다(비밀번호 `lab`).

```bash
docker exec dt-lab-mysql mysql -uroot -plab dtlab -t -e "
SELECT @@global.time_zone, @@system_time_zone, @@session.time_zone;
SELECT kind, dt, ts, UNIX_TIMESTAMP(ts) AS unix FROM drv ORDER BY id;
SET time_zone = '+09:00';
SELECT kind, dt, ts FROM drv WHERE kind = 'Timestamp';"
```

따옴표 안에서 줄을 바꿔도 fish · zsh 모두 한 문자열로 넘긴다(둘 다 돌려 같은 출력을 받았다).

17:05의 출력이다(첫 줄의 비밀번호 경고는 뺐다).

```text
+--------------------+--------------------+---------------------+
| @@global.time_zone | @@system_time_zone | @@session.time_zone |
+--------------------+--------------------+---------------------+
| SYSTEM             | UTC                | SYSTEM              |
+--------------------+--------------------+---------------------+
+----------------+---------------------+---------------------+------------+
| kind           | dt                  | ts                  | unix       |
+----------------+---------------------+---------------------+------------+
| LocalDateTime  | 2026-12-24 10:00:00 | 2026-12-24 10:00:00 | 1798106400 |
| Instant        | 2026-12-24 10:00:00 | 2026-12-24 10:00:00 | 1798106400 |
| OffsetDateTime | 2026-12-24 10:00:00 | 2026-12-24 10:00:00 | 1798106400 |
| ZonedDateTime  | 2026-12-24 10:00:00 | 2026-12-24 10:00:00 | 1798106400 |
| Timestamp      | 2026-12-24 10:00:00 | 2026-12-24 10:00:00 | 1798106400 |
+----------------+---------------------+---------------------+------------+
+-----------+---------------------+---------------------+
| kind      | dt                  | ts                  |
+-----------+---------------------+---------------------+
| Timestamp | 2026-12-24 10:00:00 | 2026-12-24 19:00:00 |
+-----------+---------------------+---------------------+
```

- `unix` 1798106400은 2026-12-24 10:00:00 UTC다. X(1798074000)보다 32,400초, 곧 9시간 뒤다.
- 서울 세션으로 읽으면 `TIMESTAMP`가 `19:00:00`으로 보였다. 서울 10시에 넣은 주문이 MySQL 콘솔에서는 **서울 19시**로 보인다. `DATETIME`은 그대로 `10:00:00`이다.

내 DB에서는 `-t -e "..."` 대신 평소 쓰는 MySQL 클라이언트에서 같은 SQL을 친다. 운영 DB에서는 `SET time_zone`이 그 세션에만 걸린다. 다른 연결에는 영향이 없다.

- 여기서 보이는 `@@session.time_zone`은 **이 클라이언트의** 세션이다. 앱 연결의 세션은 (E)처럼 드라이버가 바꾸거나 초기화 SQL · `sessionVariables`가 바꾸지 않으면 `@@global.time_zone`과 같다.
- DBeaver · DataGrip 같은 GUI 클라이언트는 그 자체가 JDBC 앱이라, `TIMESTAMP`를 그 PC의 JVM 시간대와 드라이버 설정으로 바꿔 보여 줄 수 있다(추론, 재지 않았다). 원본을 보려면 위처럼 `UNIX_TIMESTAMP(ts)`나 `CAST(ts AS CHAR)`로 읽는다.

가능하면 앱 연결의 실제 세션 값도 본다. `performance_schema`의 스레드별 변수다. 운영 계정에는 권한이 없을 수 있다.

```bash
docker exec dt-lab-mysql mysql -uroot -plab -t -e "
SELECT t.PROCESSLIST_ID, t.PROCESSLIST_USER,
       v.VARIABLE_VALUE AS session_time_zone
FROM performance_schema.variables_by_thread v
JOIN performance_schema.threads t USING (THREAD_ID)
WHERE v.VARIABLE_NAME = 'time_zone';"
```

실험 컨테이너에서는 이 클라이언트 자신의 연결 한 줄(`root` · `SYSTEM`)만 나왔다. 앱이 붙어 있으면 앱 연결마다 한 줄씩 나온다. 검토에서는 `SET time_zone='Asia/Seoul'`을 건 다른 연결이 `Asia/Seoul`로 보이는 것을 확인했다.

## ⑨ 설정을 바꾸면 — change

concept 4-4 끝 · 4-2 (E) · 4-3 (D). 서버 전역 설정은 바꾸지 않는다. "서버 전역을 서울로 바꾼 뒤의 새 연결"은 (A) 연결에서 `SET time_zone='+09:00'`으로 흉내 낸다. (3)의 `NOW()`는 `SET timestamp`로 X에 묶었다.

```bash
./gradlew -q dtLab -Pscenario=change
```

```text
# dtLab change · 2026-12-24 23:14:44 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0
# 앱: JVM Asia/Seoul ((3)만 Asia/Seoul · UTC 둘)
# 넣는 값: Timestamp X = 2026-12-24T01:00:00Z (서울 10:00) · LDT 10:00
# 서버: @@global.time_zone = SYSTEM, @@system_time_zone = UTC

설정 (4-2 와 같은 이름)
   (A) 없음 · (B) serverTimezone=Asia/Seoul · (C) serverTimezone=UTC
   (D) connectionTimeZone=SERVER · (E) forceConnectionTimeZoneToSession=true
   (A)+s = (A)로 연결한 뒤 SET time_zone='+09:00' (서버 전역을 서울로 바꾼 뒤의
           새 연결 흉내)

## (1) 쓴 설정과 읽는 설정이 다르면
   읽는 설정  A행 TS   A행 DT   C행 TS   C행 DT   LDT행 DT
   (A)        0        0        -9h      -9h      2026-12-24T10:00
   (A)+s      +9h      0        0        -9h      2026-12-24T10:00
   (B)        0        0        -9h      -9h      2026-12-24T10:00
   (C)        +9h      +9h      0        0        2026-12-24T10:00
   (D)        +9h      +9h      0        0        2026-12-24T10:00
   (E)        +9h      0        0        -9h      2026-12-24T10:00

## (2) (D)로 연결한 뒤 SET time_zone='+09:00' 을 보내고 X 를 TIMESTAMP 열에
  SET 보냄 세션 +09:00  서버 순간 - X -9h  세션에서 본 글자 2026-12-24 01:00:00
  SET 없음 세션 SYSTEM  서버 순간 - X 0    세션에서 본 글자 2026-12-24 01:00:00

## (3) (E)로 JVM 시간대가 다른 두 앱이 붙으면 (NOW()는 X 에 묶음)
   JVM Asia/Seoul 세션 Asia/Seoul NOW() 2026-12-24 10:00:00
   JVM UTC        세션 +00:00     NOW() 2026-12-24 01:00:00

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)

A행 · C행 = (A) · (C)로 Timestamp X 를 넣은 행
TS · DT = TIMESTAMP 열 · DATETIME 열
표의 값 = 그 설정의 서울 JVM 앱이 getTimestamp 로 읽은 순간 - X
LDT행 DT = (A)로 LDT 10:00 을 넣은 DATETIME 열을
           getObject(LocalDateTime)로 읽은 값
```

- 명령을 두 번 돌렸고, 머리의 시각 줄 말고는 글자까지 같았다.
- (1)의 A행 · C행은 실행마다 테이블을 새로 만들고 (A) · (C) 연결로 한 행씩 넣은 것이다. 읽는 쪽은 모두 서울 JVM이다.
- (2)의 "세션에서 본 글자"는 그 연결의 세션(`+09:00` 또는 UTC)으로 본 `TIMESTAMP`다. `SET`을 보낸 줄은 드라이버가 UTC를 믿고 `01:00`을 보냈고, 서울 세션이 서울 01:00으로 읽어 서버 순간이 -9h가 됐다.

## ⑩ JPA로 넣으면 — jpa

concept 4-5. Hibernate는 Spring 없이 `Configuration`으로 `SessionFactory`를 설정마다 새로 만든다(DDL은 만들지 않고, 테이블은 실험이 만든다). 엔티티는 `JpaLab.Ev` 하나다. Hibernate의 시작 로그는 표를 가리지 않게 `ERROR` 수준으로 낮췄다.

```bash
./gradlew -q dtLab -Pscenario=jpa
```

```text
# dtLab jpa · 2026-12-24 23:14:35 +09:00
# JDK 21 · JVM 기본 시간대 Asia/Seoul (user.timezone=Asia/Seoul) · 반복 3회
# MySQL 8.0.46 · Connector/J 9.7.0
# 쓰는 앱: JVM Asia/Seoul · Hibernate 6.6.53.Final
# 넣는 값: LDT 10:00 · Instant X = 2026-12-24T01:00:00Z
#         ODT 2026-12-24T10:00+09:00
# 서버: @@global.time_zone = SYSTEM, @@system_time_zone = UTC

설정
   (A) 없음 (기본값) · (C) serverTimezone=UTC · (D) connectionTimeZone=SERVER
   +j = hibernate.jdbc.time_zone=UTC
   +s = 접속 문자열 sessionVariables=time_zone='+09:00' (서울 서버 흉내)

설정     세션 tz  LDT→DT  LDT→TS       Inst→TS      ODT→DT  equals
(A)      SYSTEM   10:00   10:00 (+9h)  01:00 (0)    01:00   true·true·true
(C)      SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(D)      SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(A)+j    SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(A)+s    +09:00   10:00   01:00 (0)    16:00 (-9h)  01:00   true·true·true
(A)+j+s  +09:00   01:00   16:00 (-9h)  16:00 (-9h)  01:00   true·true·true

JPA 로 다시 읽은 값 (LDT · Instant · ODT), 여섯 설정 모두 같다
   2026-12-24T10:00 · 2026-12-24T01:00:00Z · 2026-12-24T01:00Z

(3회 돌림. 1회 출력만 찍었다. 1회와 비교: 2회 같음 · 3회 같음)

세션 tz = 그 설정으로 연 연결의 @@session.time_zone
LDT→DT · ODT→DT = DATETIME 열에 적힌 시각
LDT→TS · Inst→TS = TIMESTAMP 열의 글자(세션 +00:00) (서버 순간 - X)
equals = 같은 설정의 JPA 로 다시 읽어 넣은 값과 같나
         (LDT · Instant · ODT 의 순간)
```

- 명령을 두 번 돌렸고, 머리의 시각 줄 말고는 글자까지 같았다. 검토에서 따로 만든 같은 실험(서울 JVM · Hibernate 6.6.53)의 표와도 칸까지 같았다.
- `+s`는 서버 전역 `time_zone`을 바꾸지 않고 새 연결의 세션을 `+09:00`으로 만든다. 서버 전역이 서울인 서버에 새로 붙은 연결과 같은 세션이다.
- `OffsetDateTime`을 다시 읽은 값이 `+09:00`이 아니라 `Z`인 것은 Hibernate 6의 기본 저장 방식(`hibernate.timezone.default_storage`의 `DEFAULT`)이 MySQL처럼 시간대를 담는 열 타입이 없는 DB에서는 `NORMALIZE_UTC`, 곧 UTC로 바꿔 순간만 남기기 때문이다(소스 `TimeZoneStorageType`. 다른 저장 방식은 재지 않았다).

## 컨테이너 JVM — CtrProbe

concept 4-2 · 4-4 · 6-1. 이미 받아 둔 `eclipse-temurin:21-jdk`로, 시간대를 주지 않은 컨테이너 JVM의 기본 시간대와 `Instant.now()`의 자릿수를 본다. `ctr/CtrProbe.java`는 의존성이 없는 파일 하나라 컨테이너 안에서 소스 그대로 돌린다(Gradle 없음). MySQL은 쓰지 않는다.

```bash
docker run --rm --pull=never \
  -v "$PWD/src/dt/java/com/example/demo/notes/dt/ctr:/w:ro" \
  eclipse-temurin:21-jdk java /w/CtrProbe.java
docker run --rm --pull=never -e TZ=Asia/Seoul \
  -v "$PWD/src/dt/java/com/example/demo/notes/dt/ctr:/w:ro" \
  eclipse-temurin:21-jdk java /w/CtrProbe.java
docker run --rm --pull=never -e TZ=KST \
  -v "$PWD/src/dt/java/com/example/demo/notes/dt/ctr:/w:ro" \
  eclipse-temurin:21-jdk java /w/CtrProbe.java
docker run --rm --pull=never -e TZ=Asia/Seoul \
  -e JAVA_TOOL_OPTIONS=-Duser.timezone=UTC \
  -v "$PWD/src/dt/java/com/example/demo/notes/dt/ctr:/w:ro" \
  eclipse-temurin:21-jdk java /w/CtrProbe.java
```

`$PWD`는 fish · zsh 모두에서 지금 폴더다. 레포 루트에서 친다. 네 명령의 출력을 이어 붙였다(`$` 줄은 구분용으로 더했다).

```text
$ (TZ 없음)
Linux · Eclipse Adoptium 21.0.13.1
TZ=null · user.timezone=null · 기본 시간대 Etc/UTC
Instant.now() 10만 번 중 마이크로초 아래(ns)가 0 이 아닌 것
   1회 99902 / 100000
   2회 99892 / 100000
   3회 99892 / 100000
$ -e TZ=Asia/Seoul
Linux · Eclipse Adoptium 21.0.13.1
TZ=Asia/Seoul · user.timezone=null · 기본 시간대 Asia/Seoul
Instant.now() 10만 번 중 마이크로초 아래(ns)가 0 이 아닌 것
   1회 99908 / 100000
   2회 99896 / 100000
   3회 99898 / 100000
$ -e TZ=KST
Linux · Eclipse Adoptium 21.0.13.1
TZ=KST · user.timezone=null · 기본 시간대 GMT
Instant.now() 10만 번 중 마이크로초 아래(ns)가 0 이 아닌 것
   1회 99890 / 100000
   2회 99907 / 100000
   3회 99894 / 100000
$ -e TZ=Asia/Seoul -e JAVA_TOOL_OPTIONS=-Duser.timezone=UTC
Picked up JAVA_TOOL_OPTIONS: -Duser.timezone=UTC
Linux · Eclipse Adoptium 21.0.13.1
TZ=Asia/Seoul · user.timezone=UTC · 기본 시간대 UTC
Instant.now() 10만 번 중 마이크로초 아래(ns)가 0 이 아닌 것
   1회 99886 / 100000
   2회 99895 / 100000
   3회 99894 / 100000
```

- 시간대를 주지 않으면 `Etc/UTC`다. 이 이미지의 `/etc/localtime`이 `Etc/UTC`를 가리킨다(검토에서 확인). 이름은 `UTC`가 아니지만 오프셋은 같다.
- `TZ=KST`는 경고 없이 `GMT`가 됐다. `TZ`에는 `Asia/Seoul`처럼 지역 이름을 쓴다.
- `JAVA_TOOL_OPTIONS`의 `-Duser.timezone`이 `TZ`보다 앞선다(concept 2절의 우선순위와 같다).
- `Instant.now()`는 12회 모두 10만 번 중 99,886 ~ 99,908번이 마이크로초 아래까지 있었다. 나노초까지 채운다. 맥(Corretto 21.0.10)은 0이었다(⑥ (3)).
- 같은 컨테이너에서 `LocalDateTime.now()` 1,000개를 `DATETIME(6)`에 넣고 다시 읽은 왕복 `equals`(concept 6-1)는 별도 실험으로 쟀다. 따로 재 3회 0 ~ 1 / 1,000이었다. 이 레포에는 그 코드가 없다(드라이버 jar를 컨테이너에 넣어야 해서다).

## 단서 — 확인한 것과 소스 · 추론

"별도 실측"은 노트를 만들며 따로 잰 값이다. 이 레포의 시나리오 명령으로 다시 돌릴 수 있는 것은 아니다.

| 무엇                                                                 | 어떻게 알았나                                                                                                                                                                                                                                                                                                                                                                                                                  |
| -------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 드라이버가 자바 타입마다 기본 MySQL 타입을 정한다                    | **소스.** Connector/J 9.7.0 `NativeQueryBindings.DEFAULT_MYSQL_TYPES`: `LocalDateTime` → `DATETIME`, `Instant` · `OffsetDateTime` · `ZonedDateTime` · `Timestamp` · `java.util.Date` · `Calendar` → `TIMESTAMP`                                                                                                                                                                                                                |
| `TIMESTAMP` 기본 타입 값만 연결 시간대 글자로 바꾼다                 | **소스.** `SqlTimestampValueEncoder` · `InstantValueEncoder` · `OffsetDateTimeValueEncoder` 등: 대상 타입이 `TIMESTAMP`이고 `preserveInstants`면 **연결 시간대**(소스 이름은 `serverSession.getSessionTimeZone()`이지만, 서버에 묻지 않고 `connectionTimeZone`으로 정한 값), 아니면 JVM 기본 시간대로 글자를 만든다                                                                                                            |
| `LOCAL`은 JVM 시간대를 세션 시간대로 가정한다                        | **소스.** `NativeProtocol.configureTimeZone`: `LOCAL`이면 `TimeZone.getDefault()`, `SERVER`면 나중에 서버 변수에서 알아내고, 그 밖은 `ZoneId.of(값)`. `forceConnectionTimeZoneToSession`이면 `SET SESSION time_zone='…'`                                                                                                                                                                                                       |
| 읽을 때 순간 타입은 연결 시간대로 해석한다                           | **소스.** `SqlTimestampValueFactory` · `OffsetDateTimeValueFactory`: `preserveInstants`면 연결 시간대, 아니면 JVM 기본 시간대. 실측은 ③ (3) · ④                                                                                                                                                                                                                                                                                |
| `getObject(…, Instant.class)`를 지원하지 않는다                      | 실측 ③ (4)와 **소스** `ResultSetImpl.getObject`의 타입 목록에 `Instant`가 없다                                                                                                                                                                                                                                                                                                                                                 |
| 나노초를 마이크로초로 반올림해 보낸다                                | 실측 ⑥ (5)와 **소스** `AbstractValueEncoder.adjustLocalDateTime` → `TimeUtil.adjustNanosPrecision`. **연결할 때 읽은** `sql_mode`에 `TIME_TRUNCATE_FRACTIONAL`이 있으면 자른다(`NativeServerSession.isServerTruncatesFracSecs`). 별도 실측: 연결 뒤 `SET SESSION sql_mode`로 켜면 계속 반올림(`.123457`), 접속 문자열 `sessionVariables`로 주면 자름(`.123456`)                                                                |
| 설정 셋의 뜻                                                         | **소스.** `LocalizedErrorMessages.properties`의 `connectionTimeZone` · `forceConnectionTimeZoneToSession` · `preserveInstants` 설명                                                                                                                                                                                                                                                                                            |
| `ADJUST_DATES_TO_CONTEXT_TIME_ZONE`이 오프셋을 UTC로 옮긴다          | 실측 ⑦ (3): 이 설정만 끈 매퍼는 `+09:00`을 남겼다. **소스.** jsr310 `InstantDeserializer`: 이 설정이면 `OffsetDateTime`은 `withOffsetSameInstant`, `ZonedDateTime`은 `withZoneSameInstant`로 매퍼의 시간대로 옮긴다                                                                                                                                                                                                            |
| Boot 기본 매퍼의 `java.time` 처리 · 시간대                           | **소스.** `WRITE_DATES_AS_TIMESTAMPS=false` · `WRITE_DURATIONS_AS_TIMESTAMPS=false`는 `JacksonAutoConfiguration.FEATURE_DEFAULTS`. `spring.jackson.time-zone`은 기본값이 없어(`JacksonProperties.timeZone`) Jackson 기본값 UTC가 남는다. `JavaTimeModule`은 Spring의 `Jackson2ObjectMapperBuilder.registerWellKnownModulesIfAvailable`이 클래스패스에서 찾아 등록한다(spring-web 6.2.19). 그래서 `new ObjectMapper()`에는 없다 |
| `TIMESTAMP` 범위 하한 1970-01-01 00:00:01 UTC                        | MySQL 8.0 문서. 실측 ② (4)는 `00:00:00`이 오류라는 것까지. 검토에서 `00:00:01`이 들어가는 것(UNIX 1)까지 확인했다                                                                                                                                                                                                                                                                                                              |
| 리눅스 JDK의 `Instant.now()`는 나노초까지 채운다                     | **실측**(처음엔 추론이었다). 「컨테이너 JVM」: Temurin 21.0.13 리눅스에서 10만 번 중 99,886 ~ 99,908번. 왕복 `equals` 0 ~ 1 / 1,000은 별도 실측                                                                                                                                                                                                                                                                                |
| 시간대 없이 뜬 컨테이너의 JVM은 UTC다                                | **실측**(처음엔 추론이었다). 「컨테이너 JVM」: `eclipse-temurin:21-jdk`에서 `Etc/UTC`. 다른 이미지는 재지 않았다                                                                                                                                                                                                                                                                                                               |
| 자바스크립트는 오프셋 없는 날짜 · 시각을 기기 시간대로 읽는다        | **별도 실측**(처음엔 추론이었다). 맥의 Node(V8)에서 `TZ`만 바꿔 서울 0 · UTC +9h · LA +17h. ECMAScript 명세의 날짜 문자열 규칙과 같다. 브라우저에서는 재지 않았다                                                                                                                                                                                                                                                              |
| JPA(Hibernate 6.6)가 시각을 넘기는 법                                | **소스**(hibernate-core 6.6.53, 검토). `LocalDateTimeJavaType.unwrap`이 `Timestamp.valueOf`로 바꾸고 `setTimestamp`로 보낸다. `hibernate.jdbc.time_zone`이 있으면 그 달력을 붙인다. `Instant`는 기본 `TIMESTAMP_UTC`라 UTC 달력을 붙인다. 실측은 ⑩                                                                                                                                                                             |
| MyBatis 3.5가 시각을 넘기는 법                                       | **소스**(mybatis 3.5.19, 검토). `LocalDateTime` · `OffsetDateTime` · `ZonedDateTime` 처리기는 `setObject` · `getObject(…, 타입)`, `Instant` · `Date` 처리기는 `setTimestamp` · `getTimestamp`. 재지 않았다                                                                                                                                                                                                                     |
| `preserveInstants` · `forceConnectionTimeZoneToSession`은 8.0.23부터 | **소스.** `PropertyDefinitions`의 since 버전                                                                                                                                                                                                                                                                                                                                                                                   |
| `system_time_zone`이 `KST`면 `SERVER`가 연결에 실패한다              | **소스.** 9.7.0 `TimeZoneMapping.properties`에 `KST`가 없고, `TimeUtil.getCanonicalTimeZone`이 매핑에 없으면 `UnrecognizedTimeZoneId`를 던진다. 재지 않았다                                                                                                                                                                                                                                                                    |
| (E)가 시간대 이름을 그대로 보낸다 · 표가 없으면 연결 실패            | **소스.** `NativeProtocol.configureTimeZone`이 `SET SESSION time_zone='Asia/Seoul'`을 보내고, 실패하면 예외를 그대로 던진다. 보낸 문장은 실측 ④                                                                                                                                                                                                                                                                                |

## 정리

컨테이너는 다음 실행을 위해 남겨 둔다. 다 끝났으면 지운다.

```bash
./gradlew -q dtLab -Pscenario=down
```

이 노트가 만든 이름(`dt-lab-mysql`)만 지운다. 데이터는 메모리에 있었으니 남는 것이 없다.

컨테이너가 떠 있고 컴파일이 끝난 상태에서 명령 하나씩 걸린 시간이다(Gradle 포함, 1회). 컨테이너를 처음 띄우는 첫 실행은 MySQL이 뜨기를 기다리느라 더 걸린다.

| 시나리오 | 걸린 시간 |
| -------- | --------- |
| `now`    | 2 ~ 4초   |
| `column` | 2초       |
| `driver` | 2초       |
| `combo`  | 2 ~ 3초   |
| `change` | 2 ~ 3초   |
| `jpa`    | 4 ~ 5초   |
| `today`  | 2초       |
| `frac`   | 2 ~ 4초   |
| `json`   | 2 ~ 3초   |

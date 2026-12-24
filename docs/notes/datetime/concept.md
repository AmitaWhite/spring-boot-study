# 시각이 9시간 어긋날 때 — JVM 시간대 · DATETIME과 TIMESTAMP · 드라이버 변환 · JSON

> **실무 노트** — 같은 순간 하나가 자바 · JDBC 드라이버 · MySQL · JSON 네 층을 지나며 **어떤 글자로 바뀌어 적히는지** 잰다. 바탕은 [기초 05 8-1절](../basics/05-database.md#8-1-jdbc--맨-아래-표준)(JDBC와 `?` 자리표시자)이다. 1년 차 추천 경로에는 없다. 저장한 시각이 어긋나 보이거나, "오늘" 조회가 틀리거나, 시각을 다루는 코드를 리뷰할 때 본다.

DB 콘솔에서 방금 넣은 주문 시각을 보니 9시간 전으로 찍혀 있다. 앱 화면에서는 맞게 나온다. 어느 쪽이 틀렸을까?
같은 서비스를 컨테이너로 옮겼더니 화면의 시각이 9시간 밀렸다. 코드는 한 줄도 안 바꿨다. 무엇이 바뀌었을까?
"오늘 주문" 건수가 오전에는 틀리고 오후에는 맞는다. 쿼리는 하나다. 왜 시간에 따라 답이 달라질까?
저장한 `LocalDateTime.now()`를 다시 읽어 `equals`로 비교하는 테스트가 이 맥에서는 늘 통과한다. CI에서도 그럴까?

모두 **시간대(time zone)** 를 누가 · 언제 · 어디에 붙이고 떼는가의 문제다. 코드 한 줄만 봐서는 답이 안 나온다. 이 노트는 각 층에서 값을 직접 찍는다. 서버가 받은 SQL은 MySQL의 general log(서버가 받은 문장을 전부 남기는 로그)로, 서버가 가진 순간은 `UNIX_TIMESTAMP()`로 본다.

실무와의 거리: 다섯 장면 모두 1년 차가 실제 데이터 버그로 만난다. 가져갈 것은 넷이다. 어떤 타입이 시간대를 들고 다니는지(2절). 접속 문자열의 시간대 설정이 서버와 맞는지 보는 법(4절). "오늘"의 경계를 어느 시간대로 잡는지(5절). API 응답의 시각에 오프셋이 붙는지(7절).

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/dt`](../../../src/dt/java/com/example/demo/notes/dt/README.md).

> **먼저 읽으면 좋은 것**
>
> - [기초 05 8-1절 JDBC](../basics/05-database.md#8-1-jdbc--맨-아래-표준) **(가장 중요)** — `PreparedStatement`와 `?`. 4절이 `?`에 시각을 넣으면 서버가 무슨 글자를 받는지 본다
> - [MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나) — MySQL 드라이버는 기본 설정에서 `?`에 값을 끼운 SQL 문장을 보낸다. 4절이 같은 general log로 그 문장을 읽는다
> - [테스트 없는 코드 노트 3-2절](../legacy-seams/concept.md#3-2-가장-작은-변경) — `Clock.systemDefaultZone()`이 만들 때의 시간대를 붙잡는 함정. 이 노트는 `Clock`을 다시 다루지 않는다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · 시스템 시간대 Asia/Seoul · Docker(OrbStack) · MySQL 8.0.46(이미지 `mysql:8.0`, 컨테이너 시간대는 이미지 기본값) · MySQL Connector/J 9.7.0 · Spring Boot 3.5.15 · Jackson 2.21.4 · JDK 21(Corretto 21.0.10). 2026-12-24에 쟀다. 시나리오마다 실험을 **3회** 돌렸다. 값을 보는 실험이라 3회의 출력이 글자까지 같았고, 다른 곳은 그 절에 적는다. 드라이버 설정은 모두 기본값에서 시작한다. 내 앱의 접속 문자열(JDBC URL)에 `serverTimezone` · `connectionTimeZone` 같은 설정이 이미 있으면 4절 결과가 달라지니, 그것부터 본다.

## 목차

1. [먼저 찍어 보기](#1-먼저-찍어-보기)
2. [JVM 시간대와 `now()` — 무엇이 따라 바뀌나](#2-jvm-시간대와-now--무엇이-따라-바뀌나)
3. [`DATETIME`과 `TIMESTAMP` — 서버는 무엇을 적어 두나](#3-datetime과-timestamp--서버는-무엇을-적어-두나)
4. [드라이버가 바꾸는 것 — 9시간은 어디서 생기나](#4-드라이버가-바꾸는-것--9시간은-어디서-생기나)
5. ["오늘 주문" — 자정은 어느 시간대의 자정인가](#5-오늘-주문--자정은-어느-시간대의-자정인가)
6. [소수 초 — 버릴까, 올릴까](#6-소수-초--버릴까-올릴까)
7. [JSON — 오프셋이 같이 가나](#7-json--오프셋이-같이-가나)
8. [할 수 있다 · PR에서 물어볼 것](#8-할-수-있다--pr에서-물어볼-것)
9. [핵심 정리 · 지금은 건너뛰어도 되는 것](#9-핵심-정리--지금은-건너뛰어도-되는-것)

---

## 1. 먼저 찍어 보기

읽기 전에 아래 질문에 답을 적는다. 단어 하나, 숫자 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. JVM 기본 시간대를 서울에서 UTC로 바꾸면 `Instant.now()`와 `LocalDateTime.now()` 중 무엇이 달라질까? `System.currentTimeMillis()`는? (2절)
2. 서울 JVM이 만든 `LocalDateTime`을 UTC JVM이 `atZone(ZoneId.systemDefault())`로 순간으로 되돌리면 실제 순간과 몇 시간 차이 날까? ① 0 ② 9 ③ 18 (2절)
3. `DATETIME` 열과 `TIMESTAMP` 열에 같은 글자 `'2026-12-24 10:00:00'`을 넣고 세션 시간대를 바꿔 읽는다. 바뀌어 보이는 쪽은? (3절)
4. `TIMESTAMP` 열에 `'2038-01-19 03:14:08'`(UTC)을 넣으면? ① 들어간다 ② 오류 ③ 다른 값으로 들어간다 (3절)
5. 서울 JVM · 서버 UTC · 드라이버 설정 없음. `java.sql.Timestamp`로 서울 10:00인 순간을 `TIMESTAMP` 열에 넣으면, 서버가 가진 순간은 실제와 몇 시간 차이 날까? 같은 앱이 다시 읽으면? (4절)
6. 접속 문자열에 `serverTimezone=UTC`를 붙이는 것은 흔한 습관이다. 서버의 시간대가 서울(`+09:00`)이면 어떻게 될까? (4절)
7. 주문 시각을 UTC 벽시계로 `DATETIME`에 저장했다. 서울 오후 1시에 `WHERE created_at >= CURDATE()`로 "오늘 주문"을 세면, 서울 새벽 0시 ~ 8시 주문 3건 중 몇 건이 잡힐까? (5절)
8. `DATETIME`(소수 자리 없음)에 `23:59:59.6`을 넣으면? ① `23:59:59` ② 다음 날 `00:00:00` ③ 오류 (6절)
9. Spring Boot 기본 설정에서 `LocalDateTime` 필드는 JSON에서 어떤 모양일까? 시간대 정보가 붙을까? (7절)
10. Boot 기본 `ObjectMapper`가 `"2026-12-24T10:00:00+09:00"`을 `OffsetDateTime`으로 읽으면 `getHour()`는 몇일까? ① 10 ② 1 (7절)

---

## 2. JVM 시간대와 `now()` — 무엇이 따라 바뀌나

먼저 낱말 넷을 정한다.

- **순간(instant)**: 타임라인 위의 한 점이다. 지구 어디서 보든 같다. 자바의 `Instant`가 이것이다. 내부는 **에포크(epoch)**, 곧 1970-01-01 00:00:00 UTC부터 흐른 초와 나노초다.
- **시간대(time zone)**: `Asia/Seoul` · `UTC`처럼 "그 지역의 시계를 어떻게 읽나"의 규칙이다. 서머타임처럼 날짜마다 바뀌는 규칙도 들어 있다.
- **오프셋(offset)**: 어느 한 순간에 그 지역 시계가 UTC보다 얼마나 앞서는가다. 서울은 `+09:00`이다. 시간대는 규칙, 오프셋은 그 규칙을 한 순간에 적용한 값이다.
- **벽시계 시각(local date-time)**: 벽에 걸린 시계가 보여 주는 날짜와 시각이다. "2026-12-24 10:00"처럼 **어느 지역의 벽인지가 빠져 있다.** 자바의 `LocalDateTime`이 이것이다.

KST는 한국 표준시(+09:00)의 약자다. 이 노트에서 "서울"은 `Asia/Seoul`이다.

JVM에는 **기본 시간대**가 하나 있다. `-Duser.timezone=` 옵션이나 `TZ` 환경 변수, 없으면 운영체제 설정에서 정해진다. `TimeZone.setDefault`로 실행 중에 바꿀 수도 있다. 실험은 한 JVM 안에서 기본 시간대를 서울 → UTC로 바꿔 가며 다섯 가지 "지금"을 바로 이어서 찍는다. 두 번 찍는 사이는 1ms도 안 걸린다.

> **예측.** 다섯 중 기본 시간대를 따라 **값이** 달라지는 것과, **보여 주는 글자만** 달라지는 것과, 그대로인 것을 나눈다. `Instant.now()` · `LocalDateTime.now()` · `ZonedDateTime.now()` · `new Date().toString()` · `System.currentTimeMillis()`.
> 하나 더. 서울 JVM에서 `LocalDateTime.now()`로 만든 값을 UTC JVM이 `atZone(ZoneId.systemDefault()).toInstant()`로 되돌리면 실제 순간과 몇 시간 차이 날까?

Docker는 아직 필요 없다. 명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다.

```bash
./gradlew -q dtLab -Pscenario=now
```

<details>
<summary>답 펼치기</summary>

출력의 (1)이다(runbook ①).

```text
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
```

| 값                         | 기본 시간대를 바꾸면                                          |
| -------------------------- | ------------------------------------------------------------- |
| `Instant.now()`            | 그대로. 늘 UTC(`Z`)로 찍힌다                                  |
| `System.currentTimeMillis` | 그대로. 에포크부터의 밀리초다                                 |
| `ZonedDateTime.now()`      | 글자는 바뀌지만 **순간은 같다**. 시간대를 들고 다닌다         |
| `new Date().toString()`    | 글자만 바뀐다(`KST` → `UTC`). `Date`가 가진 것은 밀리초뿐이다 |
| `LocalDateTime.now()`      | **값이 9시간 달라진다.** 시간대를 들고 다니지 않는다          |

세 번 모두 `LocalDateTime` 차이는 9시간에서 두 번 찍는 사이의 경과(0.1 ~ 0.2ms)만 더한 값이었다. 나머지는 그 경과만큼만 달랐다.

`LocalDateTime.now()`는 "**지금 이 JVM의 기본 시간대로 본** 벽시계"다. 만들 때 시간대를 한 번 쓰고 버린다. 그래서 값 안에는 어느 지역의 벽이었는지가 없다. 출력의 (2)가 그 결과다.

```text
   실제 순간                       2026-12-24T07:57:40Z
   서울 JVM 의 LocalDateTime       2026-12-24T16:57:40   (오프셋 없음)
   UTC JVM 이 atZone(기본 시간대)  2026-12-24T16:57:40Z
   차이                            PT9H
```

서울의 16:57을 UTC JVM이 "UTC의 16:57"로 읽었다. **9시간 뒤의 순간**이 됐다. 예외도 경고도 없다. `LocalDateTime`을 순간으로 바꾸려면 시간대를 누군가 다시 붙여야 하고, 그때 붙이는 시간대가 만들 때와 다르면 이렇게 어긋난다. 이 노트의 9시간은 거의 다 이 모양이다.

JVM을 `-Duser.timezone=UTC`로 띄워도(`-Ptz=UTC`) 시작 시간대만 다르고 출력의 모양은 같았다(runbook ①).

</details>

---

## 3. `DATETIME`과 `TIMESTAMP` — 서버는 무엇을 적어 두나

MySQL에는 날짜 · 시각 열 타입이 둘 있다.

- **`DATETIME`**: 받은 벽시계 시각을 **글자 그대로** 적어 둔다. 어느 시간대인지는 적지 않는다. 자바의 `LocalDateTime`과 같은 성격이다.
- **`TIMESTAMP`**: 받은 벽시계 시각을 **세션 시간대로 읽어 UTC 순간으로 바꿔** 적어 둔다. 꺼낼 때는 그 순간을 다시 세션 시간대의 벽시계로 바꿔 보여 준다.

**세션 시간대**는 연결마다 있는 서버 변수 `time_zone`이다. `SET time_zone = '+09:00'`으로 바꾼다. 기본값은 서버 전역 값 `@@global.time_zone`이고, 그 기본값 `SYSTEM`은 서버 운영체제의 시간대(`@@system_time_zone`)를 따른다.

실험은 세션 시간대 `+09:00`에서 같은 글자 `'2026-12-24 10:00:00'`을 두 열에 넣는다. 한 행은 `NOW()`를 두 열에 넣는다. 그다음 세션 시간대를 `+09:00` · `+00:00` · `-05:00`으로 바꿔 가며 읽는다. `NOW()`는 `SET timestamp`로 서울 10:00(= UTC 01:00)에 묶어 실행마다 같게 했다. 드라이버가 끼어들지 않게 값은 SQL 리터럴로 넣고, 읽을 때도 `CAST(... AS CHAR)`로 문자열을 받는다.

> **예측.** 세 가지를 적는다.
> - 이 컨테이너의 `@@system_time_zone`은 무엇일까? 서울 맥에서 띄운 컨테이너다.
> - 세션 시간대를 바꿔 읽으면 `DATETIME` · `TIMESTAMP` 중 어느 열의 글자가 바뀔까? `NOW()`를 넣은 행은?
> - `TIMESTAMP`에 UTC `'2038-01-19 03:14:08'`을 넣으면 들어갈까? 서울 세션에서 `'2038-01-19 12:14:08'`은? 엄격 모드(`STRICT_TRANS_TABLES`)를 끄면?
>
> 다 적은 뒤 돌린다.

여기부터 Docker를 켜 둔다. 첫 실행은 MySQL 컨테이너 `dt-lab-mysql`을 띄우느라 30초쯤 더 걸린다.

```bash
./gradlew -q dtLab -Pscenario=column
```

<details>
<summary>답 펼치기</summary>

3회 모두 글자까지 같았다(runbook ②).

```text
## (1) 서버의 시간대 기본값
   @@system_time_zone   UTC
   @@global.time_zone   SYSTEM
   @@session.time_zone  SYSTEM

## (2) time_zone='+09:00' 에서 넣은 두 행을, 세션 시간대를 바꿔 가며 읽는다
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
```

- 서울 맥에서 띄웠어도 **컨테이너는 UTC**다. 이미지에 시간대를 주지 않았기 때문이다. 운영 DB도 따로 설정하지 않으면 그 서버의 운영체제 시간대를 따른다.
- `DATETIME`은 어느 세션에서 읽어도 `10:00:00`이다. 적은 글자를 그대로 돌려준다.
- `TIMESTAMP`는 세션마다 다른 글자다. 저장한 것은 UTC 01:00이라는 **순간** 하나이고, 보여 줄 때 세션 시간대로 바꿨다.
- `NOW()`도 세션 시간대의 벽시계다. 서울 세션의 `NOW()`는 `10:00`이었다. 그래서 `NOW()`를 넣은 `DATETIME`에는 **넣은 세션의 시간대가** 박힌다.

</details>

### 3-1. `NOW()` · `CURDATE()`도 세션을 따른다

출력의 (3)이다. 같은 순간에 묶고 세션만 바꿨다.

```text
   time_zone  NOW()                UTC_TIMESTAMP()      CURDATE()   UNIX
   +09:00     2026-12-24 10:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   +00:00     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   SYSTEM     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
```

`NOW()`는 세션의 벽시계, `UTC_TIMESTAMP()`는 늘 UTC, `UNIX_TIMESTAMP()`는 에포크 초라 셋 다 같은 순간이다. `CURDATE()`는 `NOW()`의 날짜 부분이다. 이 순간(서울 10:00)에는 두 시간대의 날짜가 같았다. 서울 0시 ~ 9시에는 다르다. 5절이 그 시간을 잰다.

### 3-2. `TIMESTAMP`의 끝 — 2038년

`TIMESTAMP`는 순간을 에포크 초로 적는다. 범위는 1970-01-01 00:00:01 UTC부터 2038-01-19 03:14:07 UTC까지다(MySQL 8.0 문서). 출력의 (4)다.

```text
   +00:00 TIMESTAMP '2038-01-19 03:14:07' → 들어감: 2038-01-19 03:14:07
   +00:00 TIMESTAMP '2038-01-19 03:14:08' → 오류 1292
         Data truncation: Incorrect datetime value: '2038-01-19 03:14:08'
         for column 'ts' at row 1
   +09:00 TIMESTAMP '2038-01-19 12:14:08' → 오류 1292
   +09:00 DATETIME  '2038-01-19 12:14:08' → 들어감: 2038-01-19 12:14:08
   +09:00 DATETIME  '9999-12-31 23:59:59' → 들어감: 9999-12-31 23:59:59
   +00:00 TIMESTAMP '1970-01-01 00:00:00' → 오류 1292
   sql_mode = '' (엄격 모드를 끄면)
   +00:00 TIMESTAMP '2038-01-19 03:14:08' → 들어감: 0000-00-00 00:00:00
         경고 1264: Out of range value for column 'ts' at row 1
```

(오류 메시지가 같은 줄은 줄였다. 원본은 runbook ②.)

- 한도는 1초 단위로 정확했다. 03:14:07은 들어가고 03:14:08은 오류다. 서울 세션의 12:14:08도 UTC로 03:14:08이라 같은 오류다. `DATETIME`은 9999년까지 들어갔다.
- **엄격 모드를 끄면 오류가 아니라 `0000-00-00 00:00:00`이 들어간다.** 경고 하나만 남는다. MySQL 8.0의 기본 `sql_mode`에는 `STRICT_TRANS_TABLES`가 있어 오류가 났다. 운영 DB의 `sql_mode`가 다르면 같은 코드가 조용히 0을 쓴다.
- 만료일 · 구독 종료일처럼 미래 날짜를 받는 열이 `TIMESTAMP`면, 10여 년 뒤 날짜가 들어오는 날 실패한다.

---

## 4. 드라이버가 바꾸는 것 — 9시간은 어디서 생기나

자바 앱은 시각을 JDBC `setObject(?, 값)`로 넘긴다. MySQL 드라이버(Connector/J)는 기본 설정에서 그 값을 **SQL 리터럴 글자**로 바꿔 문장에 끼워 보낸다([MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나)). 3절에서 봤듯 서버는 받은 글자를 `DATETIME`에는 그대로, `TIMESTAMP`에는 세션 시간대로 읽어 적는다. 그러니 볼 것은 하나다. **드라이버가 순간을 어느 시간대의 글자로 바꾸는가.**

### 4-1. 기본 설정에서 타입 다섯

JVM 기본 시간대는 서울, 서버는 3절의 컨테이너(UTC)다. 접속 문자열에 드라이버 설정은 없다. 같은 순간 X = 2026-12-24 01:00:00 UTC(서울 10:00)를 다섯 타입으로 만들어 `DATETIME` · `TIMESTAMP` 두 열에 `setObject`로 넣는다. `LocalDateTime`은 순간이 아니라서 "서울 벽시계 10:00"으로 만든다.

| 타입                 | 만든 값                                    |
| -------------------- | ------------------------------------------ |
| `LocalDateTime`      | `2026-12-24T10:00` (서울 벽시계)           |
| `Instant`            | `2026-12-24T01:00:00Z`                     |
| `OffsetDateTime`     | `2026-12-24T10:00+09:00`                   |
| `ZonedDateTime`      | `2026-12-24T10:00+09:00[Asia/Seoul]`       |
| `java.sql.Timestamp` | `Timestamp.from(X)` (내부는 에포크 밀리초) |

> **예측.** 세 가지를 적는다.
> - 드라이버가 `Instant`(UTC로 찍히는 값)를 보낼 때의 글자는 `'2026-12-24 01:00:00'`일까, `'2026-12-24 10:00:00'`일까? `Instant`를 받기는 할까?
> - `TIMESTAMP` 열에 남은 순간은 X와 몇 시간 차이 날까? ① 0 ② +9 ③ -9
> - 같은 연결로 `getTimestamp`로 다시 읽으면 X일까?

```bash
./gradlew -q dtLab -Pscenario=driver
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ③). 이 연결의 세션 시간대는 `SYSTEM`(UTC)이다.

```text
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
```

- 다섯 타입이 **모두 같은 글자** `'2026-12-24 10:00:00'`으로 갔다. `Instant`도 받았고, 서울 벽시계로 바꿔 보냈다. 오프셋은 글자에 없다.
- 서버 세션은 UTC다. 그래서 `TIMESTAMP`는 그 글자를 **UTC 10:00**으로 읽었다. 서버가 가진 순간은 실제보다 **9시간 뒤**다. `UNIX_TIMESTAMP()`, UTC 세션의 MySQL 콘솔, 다른 언어로 된 서비스는 모두 이 틀린 순간을 본다.
- 그런데 같은 앱이 다시 읽으면 **X가 맞게 나왔다.** 드라이버가 받은 글자 `10:00:00`을 다시 서울로 읽었기 때문이다. 쓸 때 틀리고 읽을 때 같은 만큼 틀려서 앱 안에서는 상쇄된다. "앱에서는 맞는데 DB에서는 9시간 밀려 보인다"가 이 모양이다.

출력의 (4)는 읽기 쪽이다. `getObject(ts, Instant.class)`는 `SQLException: Conversion not supported for type java.time.Instant`였다. 쓸 때는 받는 `Instant`를 읽을 때는 받지 않는다. `ZonedDateTime` · `OffsetDateTime` · `LocalDateTime`은 읽혔다.

</details>

왜 이렇게 보낼까. 드라이버 소스(Connector/J 9.7.0)로 보면 이렇다.

1. 드라이버는 자바 **타입**마다 기본 MySQL 타입을 정해 둔다. `LocalDateTime`은 `DATETIME`, `Instant` · `OffsetDateTime` · `ZonedDateTime` · `Timestamp` · `java.util.Date`는 `TIMESTAMP`다(`NativeQueryBindings.DEFAULT_MYSQL_TYPES`, 소스). **열의 타입이 아니라 자바 타입**으로 정한다. 그래서 `Timestamp`를 `DATETIME` 열에 넣어도 아래 변환을 똑같이 거친다.
2. 기본 타입이 `TIMESTAMP`인 값은, 설정 `preserveInstants`(기본 `true`)가 켜져 있으면 "**연결 시간대**"의 벽시계 글자로 바꿔 보낸다(`SqlTimestampValueEncoder` 등, 소스). `LocalDateTime`은 순간이 아니라 바꾸지 않고 그대로 보낸다.
3. 연결 시간대는 설정 `connectionTimeZone`(옛 이름 `serverTimezone`)이 정한다. 기본값 `LOCAL`은 "서버 세션도 JVM과 같은 시간대일 것"이라고 **가정**하고 JVM 기본 시간대를 쓴다(`NativeProtocol.configureTimeZone`, 소스). 서버에 묻지 않는다.

이 실험에서는 그 가정이 틀렸다. 드라이버는 서울이라 믿고 서울 글자를 보냈고, 서버 세션은 UTC로 읽었다.

### 4-2. 접속 문자열의 시간대 설정 여섯

실무에서 흔히 보는 설정 다섯과 기본값을 비교한다. 쓰는 앱은 서울 JVM이다. `Timestamp` X와 `LocalDateTime` 10:00을 두 열에 넣는다. 읽는 앱은 둘이다. 같은 설정의 서울 JVM, 그리고 같은 설정에 **JVM 시간대만 UTC**인 앱이다. 뒤의 것은 시간대를 주지 않고 컨테이너에서 띄운 앱을 흉내 낸 것이다(3절의 MySQL 컨테이너처럼, 시간대를 주지 않은 컨테이너는 UTC인 경우가 많다. JVM 이미지로는 재지 않았다).

| 표시 | 접속 문자열에 더한 것                       | 어떤 설정인가                                               |
| ---- | ------------------------------------------- | ----------------------------------------------------------- |
| (A)  | 없음                                        | 기본값 `connectionTimeZone=LOCAL`                           |
| (B)  | `serverTimezone=Asia/Seoul`                 | 옛 이름. 연결 시간대를 서울로 **선언**만 한다               |
| (C)  | `serverTimezone=UTC`                        | 예전 드라이버의 시간대 오류를 피하려고 흔히 붙이던 설정     |
| (D)  | `connectionTimeZone=SERVER`                 | 서버 세션의 시간대를 드라이버가 알아낸다                    |
| (E)  | `forceConnectionTimeZoneToSession=true`     | 연결 시간대(여기서는 JVM의 서울)를 서버 세션에 **설정**한다 |
| (F)  | `serverTimezone=UTC&preserveInstants=false` | (C)에서 순간 보존 변환을 끈다                               |

> **예측.** 여섯 중 서버가 가진 순간이 **맞는**(X와 0시간 차이) 설정은 무엇일까? 그중 UTC JVM 앱이 읽어도 맞는 설정은? 그리고 `LocalDateTime` 10:00을 `TIMESTAMP` 열에 넣었을 때 서버 순간이 맞는 설정은?

```bash
./gradlew -q dtLab -Pscenario=combo
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ④). 숫자는 모두 "그 순간 - X"다. 0이면 맞고, +9h면 9시간 뒤다.

```text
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
```

- TS · DT = `Timestamp` X를 넣은 `TIMESTAMP` 열 · `DATETIME` 열. 서버 = 서버가 가진 순간(`UNIX_TIMESTAMP`). 서울앱 · UTC앱 = 같은 설정의 앱이 `getTimestamp`로 읽은 순간. DT값 = `DATETIME`에 적힌 시각(= 드라이버가 보낸 글자).
- LDT→TS = `LocalDateTime` 10:00을 넣은 `TIMESTAMP`의 서버 순간. LDT→DT = 그 `DATETIME`에 적힌 시각.

| 설정                            | 9시간이 생긴 곳                                                     |
| ------------------------------- | ------------------------------------------------------------------- |
| (A) 기본값                      | 서버가 가진 순간. JVM이 UTC로 바뀐 앱(컨테이너)                     |
| (B) `serverTimezone=Asia/Seoul` | 서버가 가진 순간. 앱은 JVM 시간대와 상관없이 맞게 읽는다            |
| (C) `serverTimezone=UTC`        | `Timestamp`는 어디서나 맞다. `LocalDateTime` → `TIMESTAMP`만 틀린다 |
| (D) `SERVER`                    | (C)와 같다. 이 서버가 UTC라서다                                     |
| (E) `force...=true`             | UTC JVM 앱이 `DATETIME`을 순간으로 읽을 때                          |
| (F) `preserveInstants=false`    | (A)와 같다. 변환을 끄면 JVM 시간대 글자를 보낸다                    |

</details>

읽는 법:

- **서버 순간이 맞는 조건은 "드라이버가 믿는 시간대 = 서버 세션의 실제 시간대"다.** (C) · (D)는 드라이버가 UTC를 믿었고 세션도 UTC였다. (E)는 반대로 세션을 서울로 **바꿔서** 맞췄다. (A) · (B)는 드라이버가 서울을 믿었고, (F)는 변환을 꺼서 JVM의 서울 글자를 그대로 보냈다. 세션은 셋 다 UTC였다. 드라이버 소스의 설명(`LocalizedErrorMessages.properties`의 각 설정 설명)도 `connectionTimeZone`은 세션 시간대를 바꾸지 않고, 바꾸려면 `forceConnectionTimeZoneToSession`을 켜라고 적는다(소스).
- **(B)는 앱 안에서는 가장 튼튼해 보인다.** 서울앱 · UTC앱 모두 0이다. 읽을 때도 "연결 시간대 = 서울"로 읽으니 JVM 시간대가 바뀌어도 상쇄된다. 하지만 서버가 가진 순간은 9시간 틀렸다. 같은 DB를 다른 언어의 서비스 · 배치 · 데이터 파이프라인이 읽으면 그쪽이 틀린다.
- **`DATETIME`의 글자는 설정마다 다르다.** (C) · (D)는 `01:00`(UTC 벽시계), 나머지는 `10:00`(서울 벽시계)다. 같은 `Timestamp`를 넣었는데 설정에 따라 다른 글자가 적힌다. 운영 중에 설정을 바꾸면 그날부터 `DATETIME` 열에 다른 규칙의 글자가 섞인다(추론, 섞이는 것 자체는 재지 않았다).
- **`LocalDateTime`은 어떤 설정에서도 바뀌지 않았다.** LDT→DT는 여섯 모두 `10:00`이다. 드라이버는 시간대 없는 값에 시간대를 붙이지 않는다. 그래서 `LocalDateTime`을 쓰는 코드의 시간대 규칙은 **드라이버가 아니라 그 값을 만든 앱**이 정한다. `LocalDateTime`을 `TIMESTAMP`에 넣으면 세션 시간대로 읽혀, 세션을 서울로 맞춘 (E)만 맞았다.
- (E)는 세션을 서울로 바꾸므로 그 연결의 `NOW()` · `CURDATE()`도 서울을 따른다(3-1).

### 4-3. 서버가 서울 시간대라면

운영 DB는 서버 전역 `time_zone`을 서울로 맞춰 두는 경우가 많다(관리형 DB의 파라미터 설정 등). 같은 실험을 서버 전역 `time_zone = '+09:00'`으로 돌린다. 실험 동안만 `SET GLOBAL`로 바꾸고 끝나면 되돌린다.

> **예측.** 이번에는 (A) 기본값의 서버 순간이 맞을까? 그리고 1절 6번 — (C) `serverTimezone=UTC`는?

```bash
./gradlew -q dtLab -Pscenario=combo -Pargs='--dt.server=+09:00'
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ④ 아래).

```text
설정 세션 tz     TS:서버  TS:서울앱 TS:UTC앱 DT값   DT:서울앱 DT:UTC앱 LDT→TS
(A)  +09:00      0        0         +9h      10:00  0         +9h      0
(B)  +09:00      0        0         0        10:00  0         0        0
(C)  +09:00      -9h      0         0        01:00  0         0        0
(D)  +09:00      0        0         0        10:00  0         0        0
(E)  Asia/Seoul  0        0         0        10:00  0         +9h      0
(F)  +09:00      0        0         +9h      10:00  0         +9h      0
```

- 서버와 JVM이 둘 다 서울이니 (A) 기본값이 맞았다. 4-1의 9시간은 사라졌다. 하지만 **UTC JVM 앱이 읽으면 여전히 +9h**다. 서버를 서울로 맞춰도, 앱을 시간대 없이 컨테이너로 옮기는 날 다시 틀린다.
- **(C) `serverTimezone=UTC`가 이번에는 -9h로 틀렸다.** 드라이버는 UTC를 믿고 `01:00`을 보냈고, 서울 세션은 그것을 서울 01:00으로 읽었다. 4-2에서 "맞는 설정"이었던 것이 서버 설정 하나로 "틀린 설정"이 됐다. 이 줄 하나를 복사해 오는 일이 흔하니, 접속 문자열에서 `serverTimezone`을 보면 서버의 `@@global.time_zone`부터 확인한다.
- (D) `SERVER`는 두 서버 설정에서 모두 서버 순간 · 서울앱 · UTC앱이 0이었다. 드라이버가 서버 세션의 시간대를 알아내기 때문이다. 대신 `DATETIME`의 글자는 서버 시간대를 따라 바뀌었다(UTC 서버 `01:00`, 서울 서버 `10:00`).

</details>

### 4-4. 그래서 무엇을 보나

이 노트가 잰 것으로 말할 수 있는 것은 이렇다.

1. 접속 문자열의 시간대 설정과 서버의 `@@global.time_zone`을 **같이** 본다. 하나만 봐서는 맞는지 알 수 없다(4-2 (C)와 4-3 (C)).
2. JVM 시간대를 명시한다(`-Duser.timezone` 또는 `TZ`). 운영 서버 · 컨테이너 · CI · 개발자 맥이 다 같은지 본다. UTC앱 열이 틀린 설정이 여섯 중 셋 이상이었다.
3. 순간을 저장하려면 순간 타입(`Instant` · `OffsetDateTime`)과, 드라이버의 믿음과 세션이 맞는 설정을 같이 쓴다. `LocalDateTime`을 쓰기로 했다면 "이 열의 벽시계는 어느 시간대인가"를 팀 규칙으로 정해 둔다. 드라이버는 그것을 대신 정해 주지 않는다.

어느 조합을 표준으로 삼을지는 이 노트가 정하지 않는다. 기존 데이터가 어느 규칙으로 쌓였는지에 따라 답이 다르기 때문이다. 설정을 바꾸기 전에 `DATETIME` 열에 이미 적힌 글자가 어느 시간대의 것인지부터 확인한다.

---

## 5. "오늘 주문" — 자정은 어느 시간대의 자정인가

서울 기준 주문 다섯 건을 `DATETIME` 열에 심는다. 저장 규칙이 다른 표 둘이다. `orders_kst`는 서울 벽시계로, `orders_utc`는 UTC 벽시계로 저장했다(앱이 UTC로 바꿔 넣은 경우).

```text
   #1  서울 12-23 08:00  →  kst 12-23 08:00 · utc 12-22 23:00
   #2  서울 12-23 20:00  →  kst 12-23 20:00 · utc 12-23 11:00
   #3  서울 12-24 00:10  →  kst 12-24 00:10 · utc 12-23 15:10
   #4  서울 12-24 03:00  →  kst 12-24 03:00 · utc 12-23 18:00
   #5  서울 12-24 08:00  →  kst 12-24 08:00 · utc 12-23 23:00
```

서울 12-24의 "오늘 주문"은 #3 · #4 · #5, 3건이다. "지금"은 서울 08:30과 13:00 두 번이다. SQL 쪽은 `SET timestamp`, 자바 쪽은 `Clock.fixed`로 그 순간에 묶는다. 세는 SQL은 모두 `WHERE created_at >= (시작)`이고, 시작을 정하는 법만 다섯 가지다.

| 시작을 정하는 법                                | 시작은                                                            |
| ----------------------------------------------- | ----------------------------------------------------------------- |
| SQL `CURDATE()`, 세션 `+00:00`                  | 서버 세션 시간대의 오늘 0시                                       |
| SQL `CURDATE()`, 세션 `+09:00`                  | 위와 같고 세션만 서울                                             |
| 자바 `LocalDate.now().atStartOfDay()`, JVM 서울 | JVM 시간대의 오늘 0시(`LocalDateTime`)                            |
| 같은 코드, JVM UTC                              | 컨테이너에서 시간대 없이 뜬 앱                                    |
| 자바 서울 자정 → UTC 벽시계                     | `atStartOfDay(서울)`을 순간으로 잡고 UTC `LocalDateTime`으로 바꿈 |

> **예측.** 1절 7번부터 답한다. 서울 13:00에 `orders_utc`를 `CURDATE()`(UTC 세션)로 세면 몇 건일까? 그리고 `orders_kst`를 `CURDATE()`(UTC 세션)로 세면 08:30과 13:00에 각각 몇 건일까? 마지막으로, `orders_utc`에 맞는 시작은 다섯 중 무엇일까?

```bash
./gradlew -q dtLab -Pscenario=today
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ⑤).

```text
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
```

- **UTC로 저장한 표(`orders_utc`)를 서울 13:00에 세면 네 방법이 모두 0건이었다.** 서울 새벽 0시 ~ 8시 주문은 UTC로 전날(12-23 15:10 ~ 23:00)이라 "12-24 0시 이후"에 하나도 없다. 맞은 것은 서울 자정을 UTC로 바꾼 `12-23 15:00`을 시작으로 쓴 줄뿐이다(3건).
- **서울로 저장한 표(`orders_kst`)는 시간에 따라 답이 바뀌었다.** UTC 세션의 `CURDATE()`는 08:30에 5건(어제 주문 #1 · #2까지), 13:00에 3건(맞음)이다. UTC의 날짜가 서울보다 늦게 바뀌니, **서울 0시 ~ 9시에만** "오늘"이 하루 전이다. JVM이 UTC인 자바 코드도 같은 모양이다. 테스트를 낮에 돌리면 통과한다.
- 서울 자정 → UTC 줄은 `orders_kst`에서 4건으로 틀렸다. 경계를 바꾸는 식은 **저장 규칙과 짝**이다. 같은 식이 한 표에서는 맞고 다른 표에서는 틀린다.

</details>

경계는 저장한 값과 **같은 시간대의 벽시계**로 만들어야 한다. `DATETIME`에는 시간대가 적혀 있지 않으니, 그 규칙은 표마다 사람이 알고 있어야 한다. 서울 자정을 UTC 벽시계로 바꾸는 코드는 `TodayLab.java`에 있다.

```java
LocalDateTime start = LocalDate.now(clock)       // clock 의 시간대 = 서울
        .atStartOfDay(ZoneId.of("Asia/Seoul"))   // 서울 0시라는 순간
        .withZoneSameInstant(ZoneOffset.UTC)     // 같은 순간을 UTC 로
        .toLocalDateTime();                      // 12-23 15:00
```

`CURDATE()`처럼 SQL에서 "지금"을 쓰면 세션 시간대가, `LocalDate.now()`처럼 자바에서 쓰면 JVM 시간대가 경계를 정한다. 둘 다 코드에 보이지 않는다. 경계를 자바에서 만들어 `?`로 넘기면 시간대를 코드에 드러낼 수 있다.

---

## 6. 소수 초 — 버릴까, 올릴까

`DATETIME`과 `TIMESTAMP`는 소수 초 자릿수를 열마다 정한다. `DATETIME`은 0자리, `DATETIME(3)`은 밀리초, `DATETIME(6)`은 마이크로초까지다. 자바 시각은 더 길다.

> **예측.** 네 가지를 적는다.
> - 0자리 `DATETIME`에 `'2026-12-31 23:59:59.6'`을 넣으면? `.5`는? `.4`는?
> - `sql_mode`에 `TIME_TRUNCATE_FRACTIONAL`을 더하면?
> - 이 맥의 `Instant.now()`는 나노초(소수 9자리)까지 채울까?
> - `LocalDateTime.now()`를 `DATETIME(6)`에 넣고 다시 읽어 `equals`로 비교하면 1,000개 중 몇 개가 같을까? `DATETIME`(0자리)이면?

```bash
./gradlew -q dtLab -Pscenario=frac
```

<details>
<summary>답 펼치기</summary>

명령을 3번 돌렸다. (1) · (2) · (5)는 3번 모두 같았고, (3) · (4)는 실행마다 3회씩 9회다(runbook ⑥).

```text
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
```

- MySQL은 남는 자리를 **버리지 않고 반올림했다.** `.5`부터 올렸다. 12-31 23:59:59.6의 주문은 **다음 해 1월 1일 0시**로 적혔다. 12월 매출 집계에서 빠진다.
- `TIME_TRUNCATE_FRACTIONAL`을 켜면 버렸다.
- 드라이버는 소수 초를 잘라 내지 않고 `'.6'`을 그대로 보냈다. 반올림은 서버가 했다.

```text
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
```

- 이 맥 · 이 JDK의 `Instant.now()`는 **마이크로초까지만** 채웠다. 9회 90만 번 모두 마지막 세 자리가 `000`이었다.
- 그래서 `DATETIME(6)`은 9회 모두 **1,000 / 1,000** 같았다. 0자리 `DATETIME`은 9회 모두 0이다. `DATETIME(3)`은 0 ~ 2개였다. 밀리초 아래 세 자리가 우연히 `000`인 값만 같다.

</details>

### 6-1. 나노초까지 있는 시계라면

이 맥에서는 `DATETIME(6)` 왕복 테스트가 늘 통과했다. 그런데 리눅스의 JDK는 `Instant.now()`를 나노초까지 채우는 것으로 알려져 있다(JDK 15부터라고 알려져 있다. 이 노트는 리눅스에서 재지 않았다, 추론). 출력의 (5)는 나노초까지 있는 값을 직접 만들어 넣었다.

```text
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

드라이버가 나노초 `123456789`를 마이크로초 `123457`로 **반올림해서** 보냈다(`AbstractValueEncoder.adjustLocalDateTime` → `TimeUtil.adjustNanosPrecision`, 소스. 서버의 `sql_mode`에 `TIME_TRUNCATE_FRACTIONAL`이 있으면 자른다). 읽은 값은 넣은 값과 달라 `equals`가 `false`다. "맥에서는 통과하는 저장 · 조회 테스트가 CI(리눅스)에서 깨진다"의 모양이다(추론, CI에서 재지 않았다). 넣기 전에 `truncatedTo(ChronoUnit.MICROS)`로 열의 자릿수에 맞춰 자르면 `true`였다. 0자리 열이면 `truncatedTo(ChronoUnit.SECONDS)`다.

---

## 7. JSON — 오프셋이 같이 가나

API 응답으로 나가는 시각은 Jackson이 글자로 바꾼다. Spring Boot는 자동 설정으로 `ObjectMapper` 빈을 만들고 `spring.jackson.*` 속성으로 설정을 바꾼다. 실험은 Boot 앱을 띄우되 Jackson 자동 설정(`JacksonAutoConfiguration`) 하나만 들여, Boot가 만드는 매퍼를 그대로 꺼낸다. JVM은 서울이다.

| 매퍼 | 무엇                                                            |
| ---- | --------------------------------------------------------------- |
| (a)  | Boot 기본값                                                     |
| (b)  | `spring.jackson.time-zone=Asia/Seoul`                           |
| (c)  | `spring.jackson.serialization.write-dates-as-timestamps=true`   |
| (d)  | `new ObjectMapper()` — Boot 밖에서 직접 만든 것(테스트 코드 등) |

> **예측.** 네 가지를 적는다.
> - (a)에서 `LocalDateTime` 서울 10:00은 어떤 글자일까? `java.util.Date` X는?
> - (b) `time-zone`을 서울로 바꾸면 다섯 타입 중 어느 것의 글자가 바뀔까?
> - (d)로 `LocalDateTime`을 직렬화하면?
> - 1절 10번 — (a)가 `"2026-12-24T10:00:00+09:00"`을 `OffsetDateTime`으로 읽으면 `getHour()`는?

```bash
./gradlew -q dtLab -Pscenario=json
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ⑦).

```text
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
```

- (a) Boot 기본값은 `WRITE_DATES_AS_TIMESTAMPS`를 끄고 ISO 8601 글자로 쓴다. **`LocalDateTime`만 오프셋 없이** `"2026-12-24T10:00:00"`이다. 받는 쪽은 이것이 서울 10시인지 알 수 없다.
- `java.util.Date`는 매퍼의 시간대로 쓴다. Boot 기본 매퍼의 시간대는 JVM이 서울이어도 **UTC**였다. (b)로 바꾸면 `Date`만 `+09:00`으로 바뀌었다. `java.time` 타입 넷의 글자는 그대로다. 순간은 모두 같다.
- (c)는 숫자다. `LocalDateTime`은 배열 `[2026,12,24,10,0]`이 됐다. 이것도 시간대가 없다.
- (d) Boot 밖의 `new ObjectMapper()`는 `java.time` 타입을 아예 못 썼다. 메시지는 `jackson-datatype-jsr310` 모듈을 더하라고 한다. 쓰는 `Date`는 숫자(에포크 밀리초)다. 테스트에서 직접 만든 매퍼로 응답을 비교하면 Boot 앱과 다른 글자가 나온다.

</details>

### 7-1. 읽을 때 — 오프셋이 없으면, 있으면

출력의 (2) · (3)이다. 같은 글자를 (a) · (b) 매퍼로 다섯 타입에 읽었다.

```text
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
```

- **오프셋 없는 글자는 순간 타입으로 못 읽었다.** `Instant` · `OffsetDateTime` · `ZonedDateTime`이 모두 예외다. 서버가 `LocalDateTime`으로 보낸 응답을 받는 쪽이 순간 타입으로 받으려 하면 여기서 실패한다.
- **`Date`는 예외 없이 매퍼의 시간대로 읽었다.** (a)는 UTC 10:00, 곧 서울 19:00이다. 9시간 어긋났는데 아무 신호가 없다.
- **오프셋 있는 글자를 `OffsetDateTime`으로 읽으면 (a)는 `+09:00`이 아니라 `Z`가 됐다.** 순간은 같다. 하지만 `getHour()`는 1이고, `toLocalDateTime()`은 01:00이다. `ADJUST_DATES_TO_CONTEXT_TIME_ZONE`(기본 켜짐)이 읽은 값을 매퍼의 시간대(UTC)로 옮겼기 때문이다. 이 설정만 끈 매퍼는 `+09:00`을 그대로 남겼다(마지막 줄). (b)는 매퍼가 서울이라 `+09:00`으로 남았다.
- 오프셋 있는 글자를 `LocalDateTime`으로는 못 읽었다.

### 7-2. 다른 시간대의 클라이언트

서울 서버가 보낸 `"2026-12-24T10:00:00"`을 다른 시간대의 클라이언트가 **자기 시간대로** 읽으면 어떻게 되나. 출력의 (4)는 자바로 흉내 냈다. JVM 기본 시간대만 바꾸고 `LocalDateTime.parse` 뒤 `atZone(기본 시간대)`로 순간을 만들었다.

```text
   클라이언트 시간대     오프셋 없음: 순간 - X   오프셋 +09:00: 순간 - X
   Asia/Seoul            0                       0
   UTC                   +9h                     0
   America/Los_Angeles   +17h                    0
```

오프셋 없는 글자는 클라이언트마다 다른 순간이 됐다. 오프셋을 붙인 글자는 어디서나 같은 순간이었다. 브라우저의 자바스크립트 `new Date("2026-12-24T10:00:00")`도 날짜와 시각이 있고 오프셋이 없는 글자를 **그 기기의 시간대**로 읽는다고 ECMAScript 명세가 정한다(추론, 이 노트는 브라우저에서 재지 않았다). 해외 사용자 · 해외 리전의 서버 · UTC로 뜬 배치가 이 응답을 받으면 2절 (2)와 같은 일이 생긴다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** `Instant` · `LocalDateTime` · `OffsetDateTime` 중 시간대(또는 오프셋)를 들고 다니는 것과 아닌 것을 가르고, `LocalDateTime`이 9시간 어긋나는 과정을 2절 (2)의 세 줄로 설명한다.
- [ ] MySQL 클라이언트에서 `SELECT @@global.time_zone, @@system_time_zone, @@session.time_zone;`을 치고, 내 앱 접속 문자열의 시간대 설정과 맞는지 4-2 표로 판정한다(실험 컨테이너 접속은 [runbook ⑧](runbook.md#-mysql-클라이언트로-직접-보기)).
- [ ] `src/dt/.../sc/TodayLab.java`에서 `seoulMidnightInUtc`의 식을 지우고, **노트를 닫고** 다시 쓴다. `-Pscenario=today`의 마지막 줄이 08:30 · 13:00 모두 `orders_utc` `3건 #3,4,5`인지 본다. 끝나면 `git restore`로 되돌린다. 흔한 틀린 답은 `atStartOfDay()`로 서울 0시 `LocalDateTime`을 만든 채 넘기는 것이다. 시작이 `12-24 00:00`이 되어 0건이다(5절 표의 셋째 줄).
- [ ] 6절 (1)을 보고 `DATETIME`에 `23:59:59.6`이 다음 날이 되는 이유와 막는 법 둘(`truncatedTo`, `TIME_TRUNCATE_FRACTIONAL`)을 말한다.
- [ ] API 응답 JSON의 시각 필드를 보고 오프셋이 있는지 확인하고, 없으면 받는 쪽에서 무슨 일이 생기는지 7-2 표로 설명한다.

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                               | 물어볼 것                                                                                                        |
| ------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------- |
| 접속 문자열의 `serverTimezone=…` · `connectionTimeZone=…`          | 서버의 `@@global.time_zone`과 맞나? 서버가 서울이면 `serverTimezone=UTC`는 -9h다(4-3)                            |
| 접속 문자열에 시간대 설정이 없음                                   | 서버 시간대와 JVM 시간대가 같나? 다르면 `TIMESTAMP`의 순간이 9시간 틀린다(4-1)                                   |
| `-Duser.timezone` · `TZ` 없이 뜨는 컨테이너 · CI                   | JVM 시간대가 개발 맥과 같나? UTC앱 열이 틀린 설정이 여럿이었다(4-2)                                              |
| 순간을 저장하는 열에 `LocalDateTime.now()`                         | 이 열의 벽시계는 어느 시간대인가? 드라이버는 바꿔 주지 않는다(4-2)                                               |
| `LocalDateTime`을 `TIMESTAMP` 열에                                 | 세션 시간대로 읽힌다. 세션이 그 벽시계와 같은 시간대인가?(4-2 LDT→TS)                                            |
| 만료일 · 종료일 같은 미래 날짜가 `TIMESTAMP` 열                    | 2038-01-19 03:14:07 UTC 뒤의 값이 들어오나? 엄격 모드가 꺼져 있으면 0이 된다(3-2)                                |
| `WHERE created_at >= CURDATE()` · `LocalDate.now().atStartOfDay()` | 그 열은 어느 시간대로 저장했나? 경계를 같은 시간대로 만들었나? 서울 0 ~ 9시에 테스트했나?(5)                     |
| 시각 값을 그대로 `DATETIME`(0자리)에                               | 소수 초가 반올림돼 다음 날 · 다음 해로 넘어가도 되나?(6)                                                         |
| 저장한 시각을 다시 읽어 `equals`로 비교하는 테스트                 | 열의 자릿수에 맞춰 `truncatedTo`했나? 나노초 시계에서는 깨진다(6-1)                                              |
| API 응답 DTO의 `LocalDateTime` 필드                                | 받는 쪽은 어느 시간대로 읽나? 오프셋을 붙이려면 `OffsetDateTime` · `Instant`는?(7)                               |
| 요청 DTO의 `Date` · `OffsetDateTime` 필드                          | 오프셋 없는 글자가 오면? `Date`는 UTC로 조용히 읽고, `OffsetDateTime`은 예외다. 읽은 뒤 `getHour()`를 쓰나?(7-1) |
| 테스트의 `new ObjectMapper()`                                      | Boot의 매퍼와 설정이 다르다. `java.time` 직렬화가 예외다. Boot의 빈을 주입받나?(7)                               |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 1절 답 맞춰 보기)</summary>

1. JVM 기본 시간대를 바꾸면 `LocalDateTime.now()`의 **값**이 9시간 달라졌다. `Instant.now()` · `currentTimeMillis()`는 그대로, `ZonedDateTime` · `Date.toString()`은 글자만 달라졌다(3회).
2. 서울 JVM의 `LocalDateTime`을 UTC JVM이 `atZone(기본 시간대)`로 되돌리면 **9시간 뒤**의 순간이 됐다.
3. 세션 시간대를 바꿔 읽으면 `TIMESTAMP`의 글자만 바뀌었다. `DATETIME`은 적은 글자 그대로다. `NOW()` · `CURDATE()`도 세션 시간대를 따른다. 컨테이너 MySQL은 UTC였다.
4. `TIMESTAMP`는 UTC `2038-01-19 03:14:07`까지 들어가고 1초 뒤는 오류 1292였다. 엄격 모드를 끄면 `0000-00-00 00:00:00`과 경고 하나.
5. 서울 JVM · UTC 서버 · 설정 없음에서 `Timestamp` · `Instant` · `OffsetDateTime` · `ZonedDateTime`은 모두 서울 글자 `10:00`으로 갔고, `TIMESTAMP`의 서버 순간은 **+9h**였다. 같은 앱이 다시 읽으면 맞았다(상쇄). `getObject(Instant.class)`는 지원하지 않았다.
6. 서버 순간이 맞는 조건은 드라이버가 믿는 시간대와 세션 시간대가 같을 때다. UTC 서버에서는 `serverTimezone=UTC` · `SERVER` · `force…=true`가 맞았고, 서울 서버에서는 `serverTimezone=UTC`가 **-9h**로 틀렸다. `connectionTimeZone=SERVER`는 두 서버 설정에서 모두 맞았다. JVM만 UTC로 바꾼 앱은 기본값에서 +9h로 읽었다.
7. `LocalDateTime`은 여섯 설정 모두에서 바뀌지 않고 그대로 갔다. 시간대 규칙은 그 값을 만든 앱이 정한다.
8. UTC로 저장한 주문을 서울 13:00에 `CURDATE()` · `LocalDate.now()`로 세면 새벽 3건이 모두 빠져 0건이었다. 서울로 저장한 주문을 UTC 세션으로 세면 서울 08:30에는 5건(어제 것까지), 13:00에는 3건이었다.
9. 0자리 `DATETIME`은 소수 초를 **반올림**했다(`.5`부터). 23:59:59.6은 다음 날 0시다. `TIME_TRUNCATE_FRACTIONAL`이면 버린다. 이 맥의 `Instant.now()`는 마이크로초까지라 `DATETIME(6)` 왕복이 1,000 / 1,000 같았다. 나노초 값은 드라이버가 반올림해 `equals`가 깨졌다.
10. Boot 기본 Jackson은 `LocalDateTime`을 오프셋 없이, `Date`를 UTC로 썼다. `"…+09:00"`을 `OffsetDateTime`으로 읽으면 `Z`(UTC)로 옮겨져 `getHour()`가 1이었다. 오프셋 없는 글자는 순간 타입으로 못 읽고, `Date`로는 UTC로 조용히 읽었다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                  | 언제 볼까                                                                                                                    |
| ---------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------- |
| Hibernate의 `hibernate.jdbc.time_zone` · JPA의 시각 매핑   | JPA 엔티티의 시각 필드가 어긋날 때. 이 노트는 평범한 JDBC만 쟀다. Hibernate는 드라이버 위에서 또 변환할 수 있다(재지 않았다) |
| 서머타임(DST)이 있는 시간대                                | 미국 · 유럽 사용자의 시각을 다룰 때. 하루가 23시간 · 25시간인 날이 있다. 서울은 서머타임이 없다                              |
| MySQL 시간대 표(`mysql.time_zone_name`)와 이름 있는 시간대 | `SET time_zone = 'Asia/Seoul'`이 `Unknown or incorrect time zone`일 때. 이 컨테이너는 표가 채워져 있었다(1,795개)            |
| 서버의 `system_time_zone`이 `KST` 같은 약자일 때 `SERVER`  | 예전 드라이버의 "server time zone value 'KST' is unrecognized" 같은 오류를 볼 때(재지 않았다)                                |
| `useServerPrepStmts=true`(바이너리 프로토콜)에서의 변환    | 서버 쪽 준비문을 켠 앱. 리터럴이 아니라 바이너리 값으로 간다. 이 노트는 기본 설정만 쟀다                                     |
| `@JsonFormat(pattern = …, timezone = …)`                   | 필드 하나만 다른 모양으로 내보낼 때                                                                                          |
| `Clock` 빈 · 테스트에서 시각 고정                          | "지금"에 따라 결과가 바뀌는 코드를 테스트할 때 → [테스트 없는 코드 노트 3-2](../legacy-seams/concept.md#3-2-가장-작은-변경)  |
| `DATE` · `TIME` · `YEAR` 타입                              | 생일처럼 날짜만, 영업시간처럼 시각만 저장할 때                                                                               |
| 복제(binlog)와 시간대                                      | 원본과 레플리카의 시간대 설정이 다를 때(재지 않았다)                                                                         |

**이 노트가 확인하지 못한 것**

- **리눅스 · CI의 `Instant.now()` 자릿수.** 6-1의 나노초는 직접 만든 값이다. 리눅스 JDK가 나노초까지 채운다는 것은 알려진 사실로 적었고 재지 않았다.
- **컨테이너 안 JVM의 기본 시간대.** UTC앱은 같은 맥에서 `TimeZone.setDefault`로 흉내 냈다. 시간대를 주지 않은 JVM 이미지가 UTC인지는 재지 않았다(이 노트가 쓴 `mysql:8.0` 컨테이너는 UTC였다).
- **JPA · MyBatis를 거친 경우.** 평범한 JDBC만 쟀다. MyBatis는 `setObject`에 가까운 타입 처리기를 쓰지만 확인하지 않았다.
- **브라우저의 자바스크립트.** 7-2의 자바스크립트 동작은 명세로 적은 추론이다.
- **운영 중 설정을 바꿀 때 기존 행.** 4-2에서 설정마다 `DATETIME`의 글자가 달랐다. 설정을 바꾼 날 앞뒤로 규칙이 섞이는 것은 추론이고 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- 실험 코드: [`src/dt/java/com/example/demo/notes/dt/`](../../../src/dt/java/com/example/demo/notes/dt/README.md)
- 관련: [테스트 없는 코드 노트 3-2절](../legacy-seams/concept.md#3-2-가장-작은-변경) — `Clock` 이음매와 시간대 · [MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나) — 서버가 받는 SQL과 general log

**이전 / 다음**

- 이전: [MyBatis는 DB에 무엇을 보내나](../mybatis/concept.md) — 드라이버가 서버에 보내는 문장
- 다음: [두 번 쓰기와 중복](../dual-write/concept.md) — DB와 브로커, 서로 다른 두 곳에 쓰는 틈

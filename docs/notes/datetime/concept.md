# 시각이 9시간 어긋날 때 — JVM 시간대 · DATETIME과 TIMESTAMP · 드라이버 변환 · JSON

> **실무 노트** — 같은 순간 하나가 자바 · JDBC 드라이버 · MySQL · JSON 네 층을 지나며 **어떤 글자로 바뀌어 적히는지** 잰다. 바탕은 [기초 05 8-1절](../basics/05-database.md#8-1-jdbc--맨-아래-표준)(JDBC와 `?` 자리표시자)이다. 1년 차 추천 경로에는 없다. 저장한 시각이 어긋나 보이거나, "오늘" 조회가 틀리거나, 시각을 다루는 코드를 리뷰할 때 본다. **JPA를 쓰면 [4-5절 JPA로 넣으면](#4-5-jpa로-넣으면)도 본다.** 4절 드라이버 실험의 표는 평범한 JDBC 기준이고, JPA에서는 결과가 다르다.

DB 콘솔에서 방금 넣은 주문 시각을 보니 9시간 전으로 찍혀 있다. 앱 화면에서는 맞게 나온다. 어느 쪽이 틀렸을까?
같은 서비스를 컨테이너로 옮겼더니 화면의 시각이 9시간 밀렸다. 코드는 한 줄도 안 바꿨다. 무엇이 바뀌었을까?
"오늘 주문" 건수가 오전에는 틀리고 오후에는 맞는다. 쿼리는 하나다. 왜 시간에 따라 답이 달라질까?
저장한 `LocalDateTime.now()`를 다시 읽어 `equals`로 비교하는 테스트가 이 맥에서는 늘 통과한다. CI에서도 그럴까?

모두 **시간대(time zone)** 를 누가 · 언제 · 어디에 붙이고 떼는가의 문제다. 코드 한 줄만 봐서는 답이 안 나온다. 이 노트는 각 층에서 값을 직접 찍는다. 서버가 받은 SQL은 MySQL의 general log(서버가 받은 문장을 전부 남기는 로그)로, 서버가 가진 순간은 `UNIX_TIMESTAMP()`로 본다.

실무와의 거리: 다섯 장면 모두 1년 차가 실제 데이터 버그로 만난다. 가져갈 것은 넷이다. 어떤 타입이 시간대를 들고 다니는지(2절). 접속 문자열의 시간대 설정이 서버와 맞는지 보는 법, 그리고 바꾸면 이미 쌓인 행이 어떻게 되는지(4절). "오늘"의 경계를 어느 시간대로 잡는지(5절). API 응답의 시각에 오프셋이 붙는지(7절).

나눠 읽는 예: **1일차** 1 · 2 · 3 · 4-1 ~ 4-4절, **2일차** 4-5(JPA) · 5 · 6 · 7 · 8절. 한 번에 읽으면 예측을 적고 명령을 돌리는 데 반나절이 든다.

절차와 원본 출력은 [runbook.md](runbook.md), 실험 코드는 [`src/dt`](../../../src/dt/java/com/example/demo/notes/dt/README.md).

예제는 순간 하나다. 2026-12-24 01:00:00 UTC, 곧 서울 10:00을 이 노트는 **X**라 부른다. 열 타입 · 드라이버 · JSON 실험(3 · 4 · 7절)은 주로 이 X(시간대 없는 타입이면 서울 벽시계 10:00)를 타입 · 열 · 설정만 바꿔 넣고 읽는다. 다른 값을 쓰는 곳은 셋이고 그 절 첫머리에서 밝힌다. `now()` 실험(2절)은 실행한 그 순간, "오늘 주문"(5절)은 주문 다섯 건, 소수 초(6절)는 소수 초가 붙은 값(12-31 23:59:59.6 등)을 쓴다. 테이블은 실험마다 새로 만들고, 그 모양은 각 절의 "실험 준비"에 적는다. 머리 장면의 "주문"은 이야기이고, 주문 테이블이 실제로 나오는 곳은 5절뿐이다.

> **먼저 읽으면 좋은 것**
>
> - [기초 05 8-1절 JDBC](../basics/05-database.md#8-1-jdbc--맨-아래-표준) **(가장 중요)** — `PreparedStatement`와 `?`. [4절 드라이버가 바꾸는 것](#4-드라이버가-바꾸는-것--9시간은-어디서-생기나)에서 `?`에 시각을 넣으면 서버가 무슨 글자를 받는지 본다
> - [MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나) — MySQL 드라이버는 기본 설정에서 `?`에 값을 끼운 SQL 문장을 보낸다. 4절 드라이버 실험도 같은 general log로 그 문장을 읽는다
> - [테스트 없는 코드 노트 3-2절](../legacy-seams/concept.md#3-2-가장-작은-변경) — `Clock.systemDefaultZone()`이 만들 때의 시간대를 붙잡는 함정. 이 노트는 `Clock`을 다시 다루지 않는다

환경: MacBook Pro 2018(Intel i5-8259U, 4코어 8스레드, RAM 8GB) · macOS 15.8.3 · 시스템 시간대 Asia/Seoul · Docker(OrbStack) · MySQL 8.0.46(이미지 `mysql:8.0`, 컨테이너 시간대는 이미지 기본값) · MySQL Connector/J 9.7.0 · Hibernate 6.6.53 · Spring Boot 3.5.15 · Jackson 2.21.4 · JDK 21(Corretto 21.0.10). 컨테이너 안 JVM은 이미 받아 둔 `eclipse-temurin:21-jdk`(Temurin 21.0.13)로 쟀다. 2026-12-24에 쟀다. 시나리오마다 실험을 **3회** 돌렸다. 값을 보는 실험이라 3회의 출력이 글자까지 같았고, 다른 곳은 그 절에 적는다. 드라이버 설정은 모두 기본값에서 시작한다. 내 앱의 접속 문자열(JDBC URL)에 `serverTimezone` · `connectionTimeZone` 같은 설정이 이미 있으면 4절 드라이버 실험의 결과가 달라지니, 그것부터 본다.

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

읽기 전에 아래 질문에 답을 적는다. 단어 하나, 숫자 하나여도 된다. 틀린 곳이 이 노트에서 가장 오래 남는다. 답은 각 절의 결과에 있고, [9절 핵심 정리](#9-핵심-정리--지금은-건너뛰어도-되는-것)에서 한 번에 맞춰 본다.

1. JVM 기본 시간대를 서울에서 UTC로 바꾸면 `Instant.now()`와 `LocalDateTime.now()` 중 무엇이 달라질까? `System.currentTimeMillis()`는? (2절)
2. `DATETIME` 열과 `TIMESTAMP` 열에 같은 글자 `'2026-12-24 10:00:00'`을 넣고 세션 시간대를 바꿔 읽는다. 바뀌어 보이는 쪽은? (3절)
3. 서울 JVM · 서버 UTC · 드라이버 설정 없음. `java.sql.Timestamp`로 서울 10:00인 순간을 `TIMESTAMP` 열에 넣으면, 서버가 가진 순간은 실제와 몇 시간 차이 날까? 같은 앱이 다시 읽으면? (4절)
4. 접속 문자열에 `serverTimezone=UTC`를 붙이는 것은 흔한 습관이다. 서버의 시간대가 서울(`+09:00`)이면 어떻게 될까? (4절)
5. 주문 시각을 UTC 벽시계로 `DATETIME`에 저장했다. 서울 오후 1시에 `WHERE created_at >= CURDATE()`로 "오늘 주문"을 세면, 서울 새벽 0시 ~ 8시 주문 3건 중 몇 건이 잡힐까? (5절)
6. Spring Boot 기본 설정에서 `LocalDateTime` 필드는 JSON에서 어떤 모양일까? 시간대 정보가 붙을까? (7절)

---

## 2. JVM 시간대와 `now()` — 무엇이 따라 바뀌나

먼저 낱말 다섯을 정한다.

- **순간(instant)**: 타임라인 위의 한 점이다. 지구 어디서 보든 같다. 내부는 **에포크(epoch)**, 곧 1970-01-01 00:00:00 UTC부터 흐른 초와 나노초로 적는다([JDK 21 `Instant` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/Instant.html)).
- **UTC**: 오프셋 `+00:00`인 기준 시계다. 다른 시간대는 UTC보다 몇 시간 앞서거나 뒤서는지로 적는다.
- **시간대(time zone)**: `Asia/Seoul` · `UTC`처럼 "그 지역의 시계를 어떻게 읽나"의 규칙이다. 서머타임처럼 날짜마다 바뀌는 규칙도 들어 있다([JDK 21 `ZoneId` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/ZoneId.html)).
- **오프셋(offset)**: 어느 한 순간에 그 지역 시계가 UTC보다 얼마나 앞서는가다. 서울은 `+09:00`이다. 시간대는 규칙, 오프셋은 그 규칙을 한 순간에 적용한 값이다.
- **벽시계 시각(local date-time)**: 벽에 걸린 시계가 보여 주는 날짜와 시각이다. "2026-12-24 10:00"처럼 **어느 지역의 벽인지가 빠져 있다.**

KST는 한국 표준시(+09:00)의 약자다. 이 노트에서 "서울"은 `Asia/Seoul`이다.

JVM에는 **기본 시간대**가 하나 있다. `-Duser.timezone=` 옵션이나 `TZ` 환경 변수, 없으면 운영체제 설정에서 정해진다([JDK 21 `TimeZone.getDefault` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/TimeZone.html#getDefault())). `TimeZone.setDefault`로 실행 중에 바꿀 수도 있다. 실험은 한 JVM 안에서 기본 시간대를 서울 → UTC로 바꿔 가며 다섯 가지 "지금"을 바로 이어서 찍는다. 두 번 찍는 사이는 1ms도 안 걸린다.

> **예측.** 다섯 타입 `Instant` · `LocalDateTime` · `ZonedDateTime` · `java.util.Date` · `System.currentTimeMillis()`의 값이 위 낱말 중 무엇에 가까운지 먼저 적는다. 그다음 기본 시간대를 바꾸면 **값이** 달라지는 것, **보여 주는 글자만** 달라지는 것, 그대로인 것으로 나눈다.
> 하나 더. 서울 JVM에서 `LocalDateTime.now()`로 만든 값을 UTC JVM이 `atZone(ZoneId.systemDefault()).toInstant()`로 되돌리면, 실제 순간보다 가. 9시간 앞(이르다) 나. 9시간 뒤(늦다) 다. 같다 — 어느 쪽일까?

**실험 준비.** 테이블도 DB도 없다(`sc/NowLab.java`). 순서는 이렇다. 서울 · UTC로 한 번씩 찍는 예열 → 서울로 다섯 값, 곧바로 UTC로 다섯 값, 이것을 0.3초 간격으로 3회. 이어서 출력 (2)에서는 서울 JVM으로 만든 `LocalDateTime`을, 기본 시간대를 UTC로 바꾼 뒤 `atZone(ZoneId.systemDefault())`로 순간으로 되돌린다. 맞는 결과의 기준은 "실제 순간과의 차이가 0"이다.

Docker는 아직 필요 없다. 명령을 치는 곳과 `JAVA_HOME`은 [runbook 준비](runbook.md#준비)에 있다.

```bash
# DtLab.java → sc/NowLab.java · run()
./gradlew -q dtLab -Pscenario=now
```

**출력 읽는 법.** 이 노트의 시나리오는 모두 같은 모양으로 찍는다. 맨 위의 `#` 줄(시나리오 이름 · 시각 · JDK · MySQL 버전)은 본문에서 뺐다. 그 아래 `## (1)` · `## (2)`처럼 번호가 붙은 머리 줄이 실험 하나씩이고, 본문의 "출력의 (1)"은 이 머리 줄을 가리킨다. 시나리오는 안에서 실험을 3회 돌려 1회의 출력만 찍고, 2회 · 3회가 1회와 글자까지 같은지 끝 줄 `(3회 돌림. … 2회 같음 · 3회 같음)`에 적는다. 본문의 "3회 모두 같았다"는 이 끝 줄이다. `now`만 3회를 표의 행(`회` 열)으로 찍고, `frac`은 6절에서 따로 적는다. 칸이 "A - B" 같은 차이일 때는 무엇에서 무엇을 뺐는지 각 절에서 밝힌다. 이 절의 표는 표 위의 줄대로 "UTC 쪽 값 - 서울 쪽 값"이다.

<details>
<summary>답 펼치기</summary>

자바의 `Instant`가 **순간**이고, `LocalDateTime`이 **벽시계 시각**이다. `ZonedDateTime`은 벽시계에 시간대를 붙인 것이다. 출력의 (1)이다(runbook ① JVM 시간대와 now()).

```text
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
```

| 값                         | 기본 시간대를 바꾸면                                          |
| -------------------------- | ------------------------------------------------------------- |
| `Instant.now()`            | 그대로. 늘 UTC(`Z`)로 찍힌다                                  |
| `System.currentTimeMillis` | 그대로. 에포크부터의 밀리초다                                 |
| `ZonedDateTime.now()`      | 글자는 바뀌지만 **순간은 같다**. 시간대를 들고 다닌다         |
| `new Date().toString()`    | 글자만 바뀐다(`KST` → `UTC`). `Date`가 가진 것은 밀리초뿐이다 |
| `LocalDateTime.now()`      | **값이 9시간 달라진다.** 시간대를 들고 다니지 않는다          |

세 번 모두 `LocalDateTime` 차이는 9시간에서 두 번 찍는 사이의 경과만 더한 값이었다. 경과는 1ms보다 훨씬 짧았다(0.04 ~ 0.2ms, `-Ptz=UTC` 실행 포함). 나머지는 그 경과만큼만 달랐다.

`LocalDateTime.now()`는 "**지금 이 JVM의 기본 시간대로 본** 벽시계"다. 만들 때 시간대를 한 번 쓰고 버린다. 그래서 값 안에는 어느 지역의 벽이었는지가 없다. 출력의 (2)가 그 결과다. `PT9H`는 "9시간"을 뜻하는 ISO 8601 기간 표기다([JDK 21 `Duration.toString` 문서](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/time/Duration.html#toString())).

```text
## (2) 서울 JVM 이 만든 LocalDateTime 을 UTC JVM 이 순간으로 되돌리면
   실제 순간                       2026-12-24T07:57:40Z
   서울 JVM 의 LocalDateTime       2026-12-24T16:57:40   (오프셋 없음)
   UTC JVM 이 atZone(기본 시간대)  2026-12-24T16:57:40Z
   차이                            PT9H
```

서울의 16:57을 UTC JVM이 "UTC의 16:57"로 읽었다. 실제보다 **9시간 뒤(늦은)** 순간이 됐다. 예외도 경고도 없다. `LocalDateTime`을 순간으로 바꾸려면 시간대를 누군가 다시 붙여야 하고, 그때 붙이는 시간대가 만들 때와 다르면 이렇게 어긋난다. 이 노트의 9시간은 거의 다 이 모양이다.

JVM을 `-Duser.timezone=UTC`로 띄워도(`-Ptz=UTC`) 시작 시간대만 다르고 출력의 모양은 같았다(runbook ① JVM 시간대와 now()).

</details>

---

## 3. `DATETIME`과 `TIMESTAMP` — 서버는 무엇을 적어 두나

MySQL에는 날짜 · 시각 열 타입이 둘 있다. `DATETIME`과 `TIMESTAMP`다. 둘 다 `'2026-12-24 10:00:00'` 같은 글자로 넣고 글자로 꺼낸다.

**세션 시간대**는 연결마다 있는 서버 변수 `time_zone`이다(`@@`는 서버 변수를 읽는 표기다. `@@session.time_zone`은 이 연결의 값, `@@global.time_zone`은 서버 전역 값). `SET time_zone = '+09:00'`으로 바꾼다. 새 연결의 기본값은 서버 전역 값이고, 그 기본값 `SYSTEM`은 서버 운영체제의 시간대(`@@system_time_zone`)를 따른다([MySQL 8.0 문서 "Time Zone Variables"](https://dev.mysql.com/doc/refman/8.0/en/time-zone-support.html#time-zone-variables)).

실험은 세션 시간대 `+09:00`에서 같은 글자 `'2026-12-24 10:00:00'`을 두 열에 넣는다. 한 행은 `NOW()`를 두 열에 넣는다. 그다음 세션 시간대를 `+09:00` · `+00:00` · `-05:00`으로 바꿔 가며 읽는다. `NOW()`는 `SET timestamp`로 서울 10:00(= UTC 01:00)에 묶어 실행마다 같게 했다. 드라이버가 끼어들지 않게 값은 SQL 리터럴(SQL 문장 안에 따옴표로 직접 적은 값)로 넣고, 읽을 때도 `CAST(... AS CHAR)`로 문자열을 받는다.

> **예측.** 세 가지를 적는다.
>
> - 이 컨테이너의 `@@system_time_zone`은 무엇일까? 서울 맥에서 띄운 컨테이너다.
> - 세션 시간대를 바꿔 읽으면 `DATETIME` · `TIMESTAMP` 중 어느 열의 글자가 바뀔까? `NOW()`를 넣은 행은?
> - `TIMESTAMP`에 UTC `'2038-01-19 03:14:08'`을 넣으면 들어갈까? 서울 세션에서 `'2038-01-19 12:14:08'`은?
>
> 다 적은 뒤 돌린다.

**실험 준비.** 테이블 `col`(`id` · `label` · `dt DATETIME` · `ts TIMESTAMP`)을 새로 만든다(`sc/ColumnLab.java`). 세션 `+09:00`에서 `label`이 `리터럴`인 행과 `NOW()`인 행을 넣고, 세션을 `+09:00` · `+00:00` · `-05:00`으로 바꿔 가며 읽는다. 출력 (2)의 `행` 열이 이 `label`이고, `time_zone = '…'` 줄 아래 두 줄이 그 세션으로 읽은 값이다. (3)은 테이블 없이 세션만 바꿔 함수를 부르고, (4)의 2038년 한도는 같은 테이블에 `label`이 `한도`인 행을 넣었다 지우며 잰다.

여기부터 Docker를 켜 둔다. 첫 실행은 MySQL 컨테이너 `dt-lab-mysql`을 띄우느라 더 걸린다.

```bash
# DtLab.java → sc/ColumnLab.java · run()
./gradlew -q dtLab -Pscenario=column
```

<details>
<summary>답 펼치기</summary>

- **`DATETIME`**: 받은 벽시계 시각을 **글자 그대로** 적어 둔다. 어느 시간대인지는 적지 않는다. 자바의 `LocalDateTime`과 같은 성격이다.
- **`TIMESTAMP`**: 받은 벽시계 시각을 **세션 시간대로 읽어 UTC 순간으로 바꿔** 적어 둔다. 꺼낼 때는 그 순간을 다시 세션 시간대의 벽시계로 바꿔 보여 준다([MySQL 8.0 문서 "The DATE, DATETIME, and TIMESTAMP Types"](https://dev.mysql.com/doc/refman/8.0/en/datetime.html)).

3회 모두 글자까지 같았다. 줄 일부를 뺐다(전문은 runbook ② DATETIME과 TIMESTAMP).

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
- `NOW()`도 세션 시간대의 벽시계다. 서울 세션의 `NOW()`는 `10:00`이었다. 그래서 `NOW()`를 넣은 `DATETIME`에는 **넣은 세션의 시간대가** 박힌다. 열의 기본값 `DEFAULT CURRENT_TIMESTAMP` · `ON UPDATE CURRENT_TIMESTAMP`도 같은 "지금"이다(검토에서 세션만 바꿔 확인했다. 세션 `+00:00`은 `01:00:00`, `+09:00`은 `10:00:00`이 적혔다).

</details>

### 3-1. `NOW()` · `CURDATE()`도 세션을 따른다

출력의 (3)이다. 같은 순간에 묶고 세션만 바꿨다.

```text
## (3) NOW() · CURDATE() 도 세션 시간대를 따르나 (같은 순간에 묶음)
   time_zone  NOW()                UTC_TIMESTAMP()      CURDATE()   UNIX
   +09:00     2026-12-24 10:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   +00:00     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
   SYSTEM     2026-12-24 01:00:00  2026-12-24 01:00:00  2026-12-24  1798074000
```

`NOW()`는 세션의 벽시계, `UTC_TIMESTAMP()`는 늘 UTC([MySQL 8.0 문서 "Time Zone Variables"](https://dev.mysql.com/doc/refman/8.0/en/time-zone-support.html#time-zone-variables)), `UNIX_TIMESTAMP()`는 에포크 초라 셋 다 같은 순간이다. `CURDATE()`는 `NOW()`의 날짜 부분이다. 이 순간(서울 10:00)에는 두 시간대의 날짜가 같았다. 다른 시각에는 다를 수 있다. 서울 0시 ~ 9시에는 UTC의 날짜가 하루 전이다. 그것이 "오늘 주문"에 미치는 일은 [5절 "오늘 주문"](#5-오늘-주문--자정은-어느-시간대의-자정인가)에서 잰다.

### 3-2. `TIMESTAMP`의 끝 — 2038년

`TIMESTAMP`는 순간을 에포크 초로 적는다. 범위는 1970-01-01 00:00:01 UTC부터 2038-01-19 03:14:07 UTC까지다([MySQL 8.0 문서 "The DATE, DATETIME, and TIMESTAMP Types"](https://dev.mysql.com/doc/refman/8.0/en/datetime.html)). 출력의 (4)에서 줄 일부만 옮겼다(전문은 runbook ② DATETIME과 TIMESTAMP).

```text
## (4) TIMESTAMP 의 끝 — 2038-01-19 03:14:07 UTC
   +00:00 TIMESTAMP '2038-01-19 03:14:07' → 들어감: 2038-01-19 03:14:07
   +00:00 TIMESTAMP '2038-01-19 03:14:08' → 오류 1292
         Data truncation: Incorrect datetime value: '2038-01-19 03:14:08'
         for column 'ts' at row 1
   +09:00 TIMESTAMP '2038-01-19 12:14:08' → 오류 1292
   +09:00 DATETIME  '2038-01-19 12:14:08' → 들어감: 2038-01-19 12:14:08
   +09:00 DATETIME  '9999-12-31 23:59:59' → 들어감: 9999-12-31 23:59:59
```

- 한도는 1초 단위로 정확했다. 03:14:07은 들어가고 03:14:08은 오류다. 서울 세션의 12:14:08도 UTC로 03:14:08이라 같은 오류다. `DATETIME`은 9999년까지 들어갔다.
- 오류가 난 것은 MySQL 8.0의 기본 `sql_mode`에 엄격 모드(`STRICT_TRANS_TABLES`, 잘못된 값을 오류로 막는 모드)가 있어서다([MySQL 8.0 문서 "Setting the SQL Mode"](https://dev.mysql.com/doc/refman/8.0/en/sql-mode.html#sql-mode-setting)). 엄격 모드를 끈 DB에서는 오류 대신 `0000-00-00 00:00:00`과 경고 1264로 들어갔다([9절 "지금은 건너뛰어도 되는 것" 표](#9-핵심-정리--지금은-건너뛰어도-되는-것)의 엄격 모드 줄).
- 만료일 · 구독 종료일처럼 미래 날짜를 받는 열이 `TIMESTAMP`면, 10여 년 뒤 날짜가 들어오는 날 실패한다.

---

## 4. 드라이버가 바꾸는 것 — 9시간은 어디서 생기나

자바 앱은 시각을 JDBC `setObject(?, 값)`로 넘긴다. MySQL 드라이버(Connector/J)는 기본 설정에서 그 값을 **SQL 리터럴 글자**(문장 안에 따옴표로 적은 값)로 바꿔 문장에 끼워 보낸다([MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나)). 3절 `DATETIME`과 `TIMESTAMP`에서 봤듯 서버는 받은 글자를 `DATETIME`에는 그대로, `TIMESTAMP`에는 세션 시간대로 읽어 적는다. 그러니 볼 것은 하나다. **드라이버가 순간을 어느 시간대의 글자로 바꾸는가.** 4-1 ~ 4-4는 평범한 JDBC `setObject` 기준이다. JPA는 [4-5절 JPA로 넣으면](#4-5-jpa로-넣으면)에서 따로 잰다.

### 4-1. 기본 설정에서 타입 다섯

JVM 기본 시간대는 서울, 서버는 3절에서 본 컨테이너(UTC)다. 접속 문자열에 드라이버 설정은 없다. 같은 순간 X = 2026-12-24 01:00:00 UTC(서울 10:00)를 다섯 타입으로 만들어 `DATETIME` · `TIMESTAMP` 두 열에 `setObject`로 넣는다. `LocalDateTime`은 순간이 아니라서 "서울 벽시계 10:00"으로 만든다.

| 타입                 | 만든 값                                    |
| -------------------- | ------------------------------------------ |
| `LocalDateTime`      | `2026-12-24T10:00` (서울 벽시계)           |
| `Instant`            | `2026-12-24T01:00:00Z`                     |
| `OffsetDateTime`     | `2026-12-24T10:00+09:00`                   |
| `ZonedDateTime`      | `2026-12-24T10:00+09:00[Asia/Seoul]`       |
| `java.sql.Timestamp` | `Timestamp.from(X)` (내부는 에포크 밀리초) |

> **예측.** 세 가지를 적는다.
>
> - 드라이버가 `Instant`(UTC로 찍히는 값)를 보낼 때의 글자는 `'2026-12-24 01:00:00'`일까, `'2026-12-24 10:00:00'`일까? `Instant`를 받기는 할까?
> - `TIMESTAMP` 열에 남은 순간은 X와 몇 시간 차이 날까? 가. 0 나. +9 다. -9
> - 같은 연결로 `getTimestamp`로 다시 읽으면 X일까?

**실험 준비.** 테이블 `drv`(`id` · `kind` · `dt DATETIME` · `ts TIMESTAMP`)를 새로 만들고(`sc/DriverLab.java`), 타입마다 한 행씩 `kind`에 타입 이름을, `dt` · `ts` 두 열에 같은 값을 `setObject`로 넣는다. 출력 (1)의 괄호 안은 서버가 받은 `(kind, dt, ts)`다. (2)는 다른 연결(세션 `+00:00`)에서 문자열로 읽은 값, (3)은 넣은 연결로 다시 읽은 값이다. 맞는 결과는 `TIMESTAMP`에 남은 순간이 X, 곧 `순간 - X`가 0인 것이다.

```bash
# DtLab.java → sc/DriverLab.java · run()
./gradlew -q dtLab -Pscenario=driver
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ③ 드라이버 기본 설정). 이 연결의 세션 시간대는 `SYSTEM`(UTC)이다.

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
- 서버 세션은 UTC다. 그래서 `TIMESTAMP`는 그 글자를 **UTC 10:00**으로 읽었다. 서버가 가진 순간은 실제보다 **9시간 뒤**다. `UNIX_TIMESTAMP()`, 서울 세션의 MySQL 콘솔(`19:00:00`으로 보인다, runbook ⑧ MySQL 클라이언트로 직접 보기), 다른 언어로 된 서비스는 모두 이 틀린 순간을 본다.
- 그런데 같은 앱이 다시 읽으면 **X가 맞게 나왔다.** 드라이버가 받은 글자 `10:00:00`을 다시 서울로 읽었기 때문이다. 쓸 때 틀리고 읽을 때 같은 만큼 틀려서 앱 안에서는 상쇄된다. "앱에서는 맞는데 DB에서는 9시간 밀려 보인다"가 이 모양이다. 단, UTC 세션의 콘솔은 `TIMESTAMP`를 `10:00:00`으로 보여 줘 오히려 맞아 보인다. 서울 세션으로 읽어야 `19:00:00`이 드러난다(runbook ⑧ MySQL 클라이언트로 직접 보기).

</details>

규칙은 한 줄이다. 드라이버는 순간 타입(`Instant` · `OffsetDateTime` · `ZonedDateTime` · `Timestamp` · `java.util.Date`)을 **연결 시간대**의 벽시계 글자로 바꿔 보낸다. 이 노트는 연결 시간대를 **드라이버가 믿는 시간대**라고도 부른다. 정하는 설정은 `connectionTimeZone`(옛 이름 `serverTimezone`)이고, 기본값 `LOCAL`은 서버에 묻지 않고 JVM 기본 시간대를 쓴다([Connector/J 설정 문서 "Datetime types processing"](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-datetime-types-processing.html)). `LocalDateTime`은 바꾸지 않고 그대로 보낸다. 이 실험에서는 드라이버가 서울을 믿고 서울 글자를 보냈고, 서버 세션은 UTC로 읽었다. 소스 근거는 [runbook 단서](runbook.md#단서--확인한-것과-소스--추론)에 있다.

### 4-2. 접속 문자열의 시간대 설정

실무에서 흔히 보는 설정과 기본값을 비교한다. 쓰는 앱은 서울 JVM이다. `Timestamp` X와 `LocalDateTime` 10:00을 두 열에 넣는다. 읽는 앱은 둘이다. 같은 설정의 서울 JVM, 그리고 같은 설정에 **JVM 시간대만 UTC**인 앱이다. 뒤의 것은 시간대를 주지 않고 컨테이너에서 띄운 앱을 흉내 낸 것이다. 시간대를 주지 않은 `eclipse-temurin:21-jdk` 컨테이너의 JVM은 `Etc/UTC`였다(실측, [runbook 컨테이너 JVM](runbook.md#컨테이너-jvm--ctrprobe). 다른 이미지는 재지 않았다).

이 표는 Connector/J 8.0.23 이후(여기서는 9.7.0)의 동작이다. `preserveInstants` · `forceConnectionTimeZoneToSession`이 8.0.23에 생겼다(소스, [Connector/J 문서 "Preserving Time Instants"](https://dev.mysql.com/doc/connector-j/en/connector-j-time-instants.html)). 5.1이나 8.0.22 이하에 고정된 프로젝트는 같은 접속 문자열이 다르게 동작할 수 있으니(재지 않았다) 드라이버 버전부터 본다(`./gradlew dependencies | grep mysql`).

| 표시 | 접속 문자열에 더한 것                   | 어떤 설정인가                                               |
| ---- | --------------------------------------- | ----------------------------------------------------------- |
| (A)  | 없음                                    | 기본값 `connectionTimeZone=LOCAL`                           |
| (C)  | `serverTimezone=UTC`                    | 예전 드라이버의 시간대 오류를 피하려고 흔히 붙이던 설정     |
| (D)  | `connectionTimeZone=SERVER`             | 서버 세션의 시간대를 드라이버가 알아낸다                    |
| (E)  | `forceConnectionTimeZoneToSession=true` | 연결 시간대(여기서는 JVM의 서울)를 서버 세션에 **설정**한다 |

실험은 (B) `serverTimezone=Asia/Seoul`과 (F) `serverTimezone=UTC&preserveInstants=false`까지 여섯을 잰다. (B)는 서버 순간이 +9h, (F)는 (A)와 같아서 둘은 [9절 "지금은 건너뛰어도 되는 것" 표](#9-핵심-정리--지금은-건너뛰어도-되는-것)로 내렸다.

> **예측.** 넷 중 서버가 가진 순간이 **맞는**(X와 0시간 차이) 설정은 무엇일까? 그중 UTC JVM 앱이 읽어도 맞는 설정은? 그리고 `LocalDateTime` 10:00을 `TIMESTAMP` 열에 넣었을 때 서버 순간이 맞는 설정은?

**실험 준비.** 설정마다 테이블 `cmb`(`kind` · `dt DATETIME` · `ts TIMESTAMP`)를 새로 만든다(`sc/ComboLab.java`). 서울 JVM 앱이 그 설정으로 연결해 `ts` 행(두 열에 `Timestamp` X)과 `ldt` 행(두 열에 `LocalDateTime` 10:00)을 넣고 같은 연결로 다시 읽는다. 그다음 관찰용 연결로 서버 값을 읽고, JVM 시간대만 UTC로 바꿔 같은 설정으로 새로 연결해 다시 읽는다. 서버는 3절에서 본 컨테이너(UTC)다.

```bash
# DtLab.java → sc/ComboLab.java · run()
./gradlew -q dtLab -Pscenario=combo
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다. 읽는 법: 숫자는 모두 "그 순간 - X"다. 0이면 맞고, +9h면 9시간 뒤다. 먼저 `TS:서버`와 `TS:UTC앱` 두 열만 본다. 아래는 runbook ④ 드라이버 설정 여섯의 표에서 넷 줄과 다섯 열만 옮긴 것이다.

| 설정 | 세션 tz      | TS:서버 | TS:서울앱 | TS:UTC앱 | DT값    | LDT→TS |
| ---- | ------------ | ------- | --------- | -------- | ------- | ------ |
| (A)  | `SYSTEM`     | +9h     | 0         | +9h      | `10:00` | +9h    |
| (C)  | `SYSTEM`     | 0       | 0         | 0        | `01:00` | +9h    |
| (D)  | `SYSTEM`     | 0       | 0         | 0        | `01:00` | +9h    |
| (E)  | `Asia/Seoul` | 0       | 0         | 0        | `10:00` | 0      |

- TS = `Timestamp` X를 넣은 `TIMESTAMP` 열. 서버 = 서버가 가진 순간(`UNIX_TIMESTAMP`). 서울앱 · UTC앱 = 같은 설정의 앱이 `getTimestamp`로 읽은 순간. DT값 = `Timestamp` X를 넣은 `DATETIME` 열에 적힌 시각(= 드라이버가 보낸 글자). LDT→TS = `LocalDateTime` 10:00을 넣은 `TIMESTAMP`의 서버 순간.
- (E)일 때만 드라이버가 연결하며 `SET SESSION time_zone='Asia/Seoul'`을 보냈다(general log).

| 설정                     | 9시간이 생긴 곳                                                                        |
| ------------------------ | -------------------------------------------------------------------------------------- |
| (A) 기본값               | 서버가 가진 순간. JVM이 UTC로 바뀐 앱(컨테이너)                                        |
| (C) `serverTimezone=UTC` | `Timestamp`는 어디서나 맞다. `LocalDateTime` → `TIMESTAMP`만 틀린다                    |
| (D) `SERVER`             | (C)와 같다. 이 서버가 UTC라서다                                                        |
| (E) `force...=true`      | UTC JVM 앱이 `DATETIME`을 순간으로 읽을 때(runbook ④ 드라이버 설정 여섯의 DT:UTC앱 열) |

(C)가 맞은 것은 서버가 UTC라서다. [4-3 서버가 서울 시간대라면](#4-3-서버가-서울-시간대라면)에서 서버만 바꿔 같은 설정을 다시 잰다.

</details>

읽는 법:

- **서버 순간이 맞는 조건은 "드라이버가 믿는 시간대(연결 시간대) = 서버 세션의 실제 시간대"다.** (C) · (D)는 드라이버가 UTC를 믿었고 세션도 UTC였다. (E)는 반대로 세션을 연결 시간대로 **바꿔서** 맞췄다. (A)는 드라이버가 서울을 믿었고 세션은 UTC였다. 드라이버 소스의 설정 설명도 `connectionTimeZone`은 세션 시간대를 바꾸지 않고, 바꾸려면 `forceConnectionTimeZoneToSession`을 켜라고 적는다(소스. [Connector/J 설정 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-datetime-types-processing.html)도 같다).
- **`DATETIME`의 글자는 설정마다 다르다.** (C) · (D)는 `01:00`(UTC 벽시계), (A) · (E)는 `10:00`(서울 벽시계)이다. 같은 `Timestamp`를 넣었는데 설정에 따라 다른 글자가 적힌다. 머리의 첫 장면 "DB 콘솔에서 보니 9시간 전"이 이 `01:00`이다. 앱은 같은 설정으로 다시 읽어 상쇄하니 화면에서는 맞다. 운영 중에 (A)에서 (C) · (D) · (E)로 설정을 바꾸면 이미 쌓인 `TIMESTAMP` 행이 앱에서 9시간 밀려 보였다([4-4 끝 "설정을 바꾸면 — 이미 쌓인 행"](#4-4-그래서-무엇을-보나)).
- **평범한 JDBC `setObject`에서는 `LocalDateTime`이 여섯 설정 모두 `10:00`으로 갔다**(runbook ④ 드라이버 설정 여섯의 LDT→DT 줄). 드라이버는 시간대 없는 값에 시간대를 붙이지 않는다. 그래서 JDBC로 `LocalDateTime`을 쓰는 코드의 시간대 규칙은 그 값을 만든 앱이 정한다. JPA(Hibernate)는 `LocalDateTime`을 `Timestamp`로 바꿔 넘기므로 결과가 다르다([4-5절 JPA로 넣으면](#4-5-jpa로-넣으면)). `LocalDateTime`을 `TIMESTAMP`에 넣으면 세션 시간대로 읽혀, 세션을 서울로 맞춘 (E)만 맞았다.
- **(E)는 연결 시간대를 세션에 설정한다.** 기본값 `LOCAL`과 쓰면 그 값은 **각 앱의 JVM 시간대**다. 서울 JVM 앱의 세션은 `Asia/Seoul`, UTC JVM 앱의 세션은 `+00:00`이었다([4-4 끝의 `change` 출력 (3)](#4-4-그래서-무엇을-보나)). 그래서 그 연결의 `NOW()` · `CURDATE()` · `DEFAULT CURRENT_TIMESTAMP`도 앱마다 다르다(3-1 `NOW()` · `CURDATE()`도 세션을 따른다). 이름 있는 시간대를 그대로 보내므로, 서버에 MySQL 시간대 표가 없으면 연결이 실패한다(소스, 9절 표의 MySQL 시간대 표 줄. 이름 있는 시간대는 표가 채워져 있어야 쓸 수 있다: [MySQL 8.0 문서 "Time Zone Support"](https://dev.mysql.com/doc/refman/8.0/en/time-zone-support.html)).

### 4-3. 서버가 서울 시간대라면

운영 DB는 서버 전역 `time_zone`을 서울로 맞춰 두는 경우가 많다(관리형 DB의 파라미터 설정 등. 예: [Amazon RDS for MySQL의 `time_zone` 파라미터](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/MySQL.Concepts.LocalTimeZone.html), 기본값은 UTC). 같은 실험을 서버 전역 `time_zone = '+09:00'`으로 돌린다. 실험 동안만 `SET GLOBAL`로 바꾸고 끝나면 처음 값으로 되돌린다.

> **예측.** 이번에는 (A) 기본값의 서버 순간이 맞을까? 그리고 1절 4번 — (C) `serverTimezone=UTC`는?

**실험 준비.** 4-2와 같다(테이블 `cmb`, 넣는 값 `Timestamp` X · `LocalDateTime` 10:00, 읽는 앱 둘). 바뀌는 것은 서버 전역 `time_zone` 하나라, 새 연결의 세션이 `+09:00`이 된다. 표를 읽는 법도 4-2와 같다.

```bash
# DtLab.java → sc/ComboLab.java · run()
./gradlew -q dtLab -Pscenario=combo -Pargs='--dt.server=+09:00'
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다. runbook ④ 드라이버 설정 여섯의 아래 표에서 4-2와 같은 줄과 열만 옮겼다.

| 설정 | 세션 tz      | TS:서버 | TS:서울앱 | TS:UTC앱 | DT값    | LDT→TS |
| ---- | ------------ | ------- | --------- | -------- | ------- | ------ |
| (A)  | `+09:00`     | 0       | 0         | +9h      | `10:00` | 0      |
| (C)  | `+09:00`     | -9h     | 0         | 0        | `01:00` | 0      |
| (D)  | `+09:00`     | 0       | 0         | 0        | `10:00` | 0      |
| (E)  | `Asia/Seoul` | 0       | 0         | 0        | `10:00` | 0      |

- 서버와 JVM이 둘 다 서울이니 (A) 기본값이 맞았다. 4-1 기본 설정에서 본 +9h는 사라졌다. 하지만 **UTC JVM 앱이 읽으면 여전히 +9h**다. 서버를 서울로 맞춰도, 앱을 시간대 없이 컨테이너로 옮기는 날 다시 틀린다.
- **(C) `serverTimezone=UTC`가 이번에는 -9h로 틀렸다.** 드라이버는 UTC를 믿고 `01:00`을 보냈고, 서울 세션은 그것을 서울 01:00으로 읽었다. 4-2에서 "맞는 설정"이었던 것이 서버 설정 하나로 "틀린 설정"이 됐다. 이 줄 하나를 복사해 오는 일이 흔하니, 접속 문자열에서 `serverTimezone`을 보면 서버의 `@@global.time_zone`부터 확인한다.
- (D) `SERVER`는 두 서버 설정에서 모두 서버 순간 · 서울앱 · UTC앱이 0이었다. 드라이버가 서버 세션의 시간대를 알아내기 때문이다. 대신 `DATETIME`의 글자는 서버 시간대를 따라 바뀌었다(UTC 서버 `01:00`, 서울 서버 `10:00`). 단, `SERVER`는 **접속할 때** 읽은 서버 변수를 믿는다. 연결 뒤에 `SET time_zone`(예: 커넥션 풀의 초기화 SQL)을 보내면 드라이버는 그것을 모르고 -9h가 됐다([4-4 끝의 `change` 출력 (2)](#4-4-그래서-무엇을-보나)). `@@system_time_zone`이 `KST` 같은 약자면 9.7.0에서도 연결이 실패한다(소스, 9절 표의 `system_time_zone` 약자 줄).

</details>

### 4-4. 그래서 무엇을 보나

이 노트가 잰 것으로 말할 수 있는 것은 이렇다.

1. 접속 문자열의 시간대 설정과 서버의 `@@global.time_zone`을 **같이** 본다. 하나만 봐서는 맞는지 알 수 없다(UTC 서버의 4-2 (C)와 서울 서버의 4-3 (C)). `SYSTEM`이면 `@@system_time_zone`을 본다. `+09:00` · `Asia/Seoul` · `KST`는 서울과 같은 오프셋이라 4-3 표(서울 서버)를, `UTC` · `+00:00`이면 4-2 표(UTC 서버)를 본다.
2. JVM 시간대를 명시한다(`-Duser.timezone` 또는 `TZ`). 운영 서버 · 컨테이너 · CI · 개발자 맥이 다 같은지 본다. UTC앱 열이 틀린 설정이 여섯 중 셋((A) · (E) · (F), runbook ④ 드라이버 설정 여섯)이었다. `TZ`에는 `Asia/Seoul`처럼 지역 이름을 쓴다. `TZ=KST`는 경고 없이 `GMT`가 됐다(실측, runbook 컨테이너 JVM).
3. 순간을 저장하려면 순간 타입(`Instant` · `OffsetDateTime`)과, 드라이버의 믿음과 세션이 맞는 설정을 같이 쓴다. `LocalDateTime`을 쓰기로 했다면 "이 열의 벽시계는 어느 시간대인가"를 팀 규칙으로 정해 둔다. JDBC 드라이버는 그것을 대신 정해 주지 않는다. JPA는 설정에 따라 바꾼다([4-5절 JPA로 넣으면](#4-5-jpa로-넣으면)).

**설정이 숨어 있는 곳.** Spring Boot 앱에서는 접속 문자열 말고도 이런 곳에 시간대 설정이 있다.

| 어디                                                                    | 무엇                                                                  |
| ----------------------------------------------------------------------- | --------------------------------------------------------------------- |
| `spring.datasource.hikari.data-source-properties.connectionTimeZone` 등 | URL 파라미터와 같은 드라이버 설정. URL에는 안 보인다(문서, 재지 않음) |
| `spring.datasource.hikari.connection-init-sql: SET time_zone=…`         | 세션을 바꾼다. (D)와 같이 쓰면 -9h였다(아래 `change` (2))             |
| 접속 문자열의 `sessionVariables=time_zone=…`                            | 위와 같은 일을 드라이버가 한다(4-5에서 서울 서버 흉내로 썼다)         |
| `spring.jpa.properties.hibernate.jdbc.time_zone`                        | JPA 경로의 `LocalDateTime` 글자까지 바꾼다(4-5)                       |
| 컨테이너 `TZ` · `JAVA_TOOL_OPTIONS=-Duser.timezone`                     | JVM 시간대, 곧 (A) `LOCAL`의 값                                       |

**설정을 바꾸면 — 이미 쌓인 행.** 어느 조합을 표준으로 삼을지는 이 노트가 정하지 않는다. 다만 이미 데이터가 쌓인 서비스에서 접속 문자열 · JVM 시간대 · 서버 `time_zone` 중 하나라도 바꾸면, 그 전에 쓴 행이 바뀐 규칙으로 읽힌다. 서울 JVM 앱이 (A)와 (C)로 `Timestamp` X를 한 행씩 넣고, 설정이 다른 서울 JVM 앱이 `getTimestamp`로 읽었다.

**실험 준비.** 테이블 `chg`(`kind` · `dt DATETIME` · `ts TIMESTAMP`)를 새로 만들고(`sc/ChangeLab.java`) 세 행을 넣는다. `A` 행은 (A)로, `C` 행은 (C)로 `Timestamp` X를 두 열에, `LDT` 행은 (A)로 `LocalDateTime` 10:00을 넣는다. 그다음 읽는 설정 여섯으로 하나씩 새로 연결해 세 행을 읽는다. 서버는 3절에서 본 컨테이너(UTC)다. 출력 (2)는 테이블 `chg2`(`id` · `ts TIMESTAMP`)에 한 행을 넣고, (3)은 테이블 없이 세션과 `NOW()`만 본다.

```bash
# DtLab.java → sc/ChangeLab.java · run()
./gradlew -q dtLab -Pscenario=change
```

3회 모두 같았다(runbook ⑨ 설정을 바꾸면). 출력의 (1)이다. 값은 "읽은 순간 - X"다.

```text
## (1) 쓴 설정과 읽는 설정이 다르면
   읽는 설정  A행 TS   A행 DT   C행 TS   C행 DT   LDT행 DT
   (A)        0        0        -9h      -9h      2026-12-24T10:00
   (A)+s      +9h      0        0        -9h      2026-12-24T10:00
   (B)        0        0        -9h      -9h      2026-12-24T10:00
   (C)        +9h      +9h      0        0        2026-12-24T10:00
   (D)        +9h      +9h      0        0        2026-12-24T10:00
   (E)        +9h      0        0        -9h      2026-12-24T10:00
```

- A행 · C행 = (A) · (C)로 넣은 행. TS · DT = `TIMESTAMP` 열 · `DATETIME` 열. (A)+s = (A)로 연결한 뒤 `SET time_zone='+09:00'`. 서버 전역 `time_zone`을 서울로 바꾼 뒤의 새 연결을 흉내 냈다. LDT행 DT = (A)로 `LocalDateTime` 10:00을 넣은 `DATETIME`을 `LocalDateTime`으로 읽은 값.
- (A)로 쓴 행은 (A)로 읽으면 상쇄돼 맞았다(4-1). 4-2에서 서버 순간이 맞는 설정이었던 **(C) · (D) · (E)로 바꾸는 순간, 기존 `TIMESTAMP` 행이 앱에서 9시간 밀려 보였다.** 서버 전역을 서울로 바꾸는 쪽으로 "고쳐도"((A)+s) 같다. 새 행은 맞고 옛 행은 틀린, 가장 찾기 힘든 상태다.
- 같은 열에 (A) · (C)로 한 행씩 있으면 **어느 설정으로 읽어도 한 행은 9시간 틀렸다**(A행 · C행 열을 나란히 보면 0과 ±9h가 늘 짝이다).
- `LocalDateTime`으로 넣고 `LocalDateTime`으로 읽은 `DATETIME`만 어떤 설정에서도 `10:00`이었다. 대신 그 글자가 어느 시간대인지는 앱의 규칙이다.

설정 변경은 기존 행의 변환(`UPDATE … SET ts = ts - INTERVAL 9 HOUR` 같은 일회성 이관)과 **한 번에** 하는 일이고, 같은 DB를 읽는 다른 앱 · 배치도 같이 봐야 한다. 서버 전역 값을 바꾸면 커넥션 풀에 이미 있는 연결은 옛 세션 값을 들고 있다가 교체될 때(Hikari `maxLifetime` 기본 30분, [HikariCP 6.3.3 README](https://github.com/brettwooldridge/HikariCP/blob/HikariCP-6.3.3/README.md#frequently-used)) 바뀐다. 그 사이에는 같은 앱 안에서도 연결마다 규칙이 다르다([MySQL 8.0 문서 "Using System Variables"](https://dev.mysql.com/doc/refman/8.0/en/using-system-variables.html)의 "세션 변수는 연결할 때 그때의 전역 값으로 초기화된다"에 따른 추론, 재지 않았다). 이 노트를 읽고 운영 설정을 혼자 바꾸지 않는다.

출력의 (2)는 4-3 서버가 서울 시간대라면의 (D) 글머리가, (3)은 4-2 접속 문자열의 시간대 설정 "읽는 법"의 (E) 글머리가 가리키는 결과다.

```text
## (2) (D)로 연결한 뒤 SET time_zone='+09:00' 을 보내고 X 를 TIMESTAMP 열에
  SET 보냄 세션 +09:00  서버 순간 - X -9h  세션에서 본 글자 2026-12-24 01:00:00
  SET 없음 세션 SYSTEM  서버 순간 - X 0    세션에서 본 글자 2026-12-24 01:00:00

## (3) (E)로 JVM 시간대가 다른 두 앱이 붙으면 (NOW()는 X 에 묶음)
   JVM Asia/Seoul 세션 Asia/Seoul NOW() 2026-12-24 10:00:00
   JVM UTC        세션 +00:00     NOW() 2026-12-24 01:00:00
```

### 4-5. JPA로 넣으면

4-1 ~ 4-4는 평범한 JDBC `setObject`였다. JPA(Hibernate 6.6)는 엔티티의 시각 필드를 드라이버에 넘기기 전에 한 번 더 바꾼다. 서울 JVM · UTC 서버에서 같은 값을 엔티티로 `persist`하고, 관찰용 연결에서 열의 글자를 읽는다. 서울 서버는 전역 설정을 바꾸지 않고 접속 문자열의 `sessionVariables=time_zone='+09:00'`으로 흉내 낸다(서버 전역이 서울이면 새 연결이 받는 세션과 같다). `+j`는 `hibernate.jdbc.time_zone=UTC`, `+s`는 그 서울 세션이다.

> **예측.** (C) `serverTimezone=UTC`에서 JPA로 `LocalDateTime` 10:00을 넣으면 `DATETIME` 열에는 어떤 글자가 적힐까? 4-2 JDBC의 답(`10:00`)과 같을까?

**실험 준비.** 설정마다 테이블 `jev`를 새로 만들고(`sc/JpaLab.java`), 엔티티 `JpaLab.Ev` 하나를 `persist`한다. 열은 넷이다. `ldt_dt DATETIME` · `ldt_ts TIMESTAMP`에 `LocalDateTime` 10:00, `ins_ts TIMESTAMP`에 `Instant` X, `odt_dt DATETIME`에 `OffsetDateTime` 10:00+09:00을 넣는다. 열의 글자와 서버 순간은 관찰용 연결(세션 `+00:00`)에서 읽는다. 출력 맨 아래의 범례가 열 이름을 풀어 준다.

```bash
# DtLab.java → sc/JpaLab.java · run()
./gradlew -q dtLab -Pscenario=jpa
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ⑩ JPA로 넣으면). 넣은 값은 4-1과 같다. LDT 10:00 · Instant X(01:00Z) · ODT 10:00+09:00.

```text
설정     세션 tz  LDT→DT  LDT→TS       Inst→TS      ODT→DT  equals
(A)      SYSTEM   10:00   10:00 (+9h)  01:00 (0)    01:00   true·true·true
(C)      SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(D)      SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(A)+j    SYSTEM   01:00   01:00 (0)    01:00 (0)    01:00   true·true·true
(A)+s    +09:00   10:00   01:00 (0)    16:00 (-9h)  01:00   true·true·true
(A)+j+s  +09:00   01:00   16:00 (-9h)  16:00 (-9h)  01:00   true·true·true

세션 tz = 그 설정으로 연 연결의 @@session.time_zone
LDT→DT · ODT→DT = DATETIME 열에 적힌 시각
LDT→TS · Inst→TS = TIMESTAMP 열의 글자(세션 +00:00) (서버 순간 - X)
equals = 같은 설정의 JPA 로 다시 읽어 넣은 값과 같나
         (LDT · Instant · ODT 의 순간)
```

- **(C) · (D) · `+j`에서 `LocalDateTime` 10:00이 `DATETIME`에 `01:00`으로 적혔다.** 코드는 `LocalDateTime.now()`(서울)인데 DB에는 UTC 벽시계가 쌓인다. JDBC에서는 여섯 설정 모두 `10:00`이었다(4-2).
- `Instant`는 (A)에서 **0**(맞음)이었다. JDBC의 (A)는 +9h였다(4-1). 대신 서울 세션 서버(`+s`)에서 -9h다.
- `OffsetDateTime`은 어느 설정에서도 UTC로 바뀌어 `01:00`이 적혔고, 다시 읽으면 `+09:00`이 아니라 `Z`였다(runbook ⑩ JPA로 넣으면의 "다시 읽은 값").
- 앱 안에서는 셋 다 `equals`가 `true`라 테스트로는 안 잡힌다.

</details>

Hibernate 6은 `LocalDateTime`을 JVM 시간대의 순간(`Timestamp`)으로 바꿔 드라이버에 넘기고, `Instant`는 늘 UTC 달력을 붙여 보낸다(`LocalDateTimeJavaType` · `TimestampUtcAsJdbcTimestampJdbcType`, 소스). 드라이버는 그 `Timestamp`를 4-1에서 본 규칙(순간 타입은 연결 시간대의 벽시계 글자로)대로 바꾼다. 그래서 JPA에서는 접속 문자열 설정과 `hibernate.jdbc.time_zone`([Hibernate 6.6 `JDBC_TIME_ZONE` 문서](https://docs.hibernate.org/orm/6.6/javadocs/org/hibernate/cfg/JdbcSettings.html#JDBC_TIME_ZONE), 기본은 JVM 시간대)이 `LocalDateTime` 열의 글자까지 바꾼다. 4-2 JDBC 표를 JPA 앱에 그대로 대 보면 틀린다.

MyBatis 3.5는 소스로 보면 JDBC 쪽(4-2)에 가깝다. `LocalDateTime` · `OffsetDateTime` · `ZonedDateTime`은 `setObject`로, `Instant` · `Date`는 `setTimestamp`로 넘긴다(소스, 재지 않았다).

---

## 5. "오늘 주문" — 자정은 어느 시간대의 자정인가

여기서 예제가 X 하나에서 주문 다섯 건으로 바뀐다. "오늘"의 경계는 여러 시각이 있어야 보이기 때문이다. 서울 기준 주문 다섯 건을 `DATETIME` 열에 심는다. 저장 규칙이 다른 표 둘이다(둘 다 `id` · `created_at DATETIME`, `sc/TodayLab.java`). `orders_kst`는 서울 벽시계로, `orders_utc`는 UTC 벽시계로 저장했다. 이런 `orders_utc`는 대개 일부러 만들지 않는다. JVM이 UTC인 앱의 `LocalDateTime.now()`(2절)나, UTC 서버에 `serverTimezone=UTC`로 넣은 `DATETIME`(4-2 (C)), JPA의 `hibernate.jdbc.time_zone=UTC`(4-5)가 이 모양을 만든다. 옮긴 날부터 한 표에 두 규칙이 섞이기도 한다.

```text
   #1  서울 12-23 08:00  →  kst 12-23 08:00 · utc 12-22 23:00
   #2  서울 12-23 20:00  →  kst 12-23 20:00 · utc 12-23 11:00
   #3  서울 12-24 00:10  →  kst 12-24 00:10 · utc 12-23 15:10
   #4  서울 12-24 03:00  →  kst 12-24 03:00 · utc 12-23 18:00
   #5  서울 12-24 08:00  →  kst 12-24 08:00 · utc 12-23 23:00
```

서울 12-24의 "오늘 주문"은 #3 · #4 · #5, 3건이다. "지금"은 서울 08:30과 13:00 두 번이다. SQL 쪽은 `SET timestamp`, 자바 쪽은 `Clock.fixed`로 그 순간에 묶는다. 세는 SQL은 모두 `WHERE created_at >= (시작)`이고, 시작을 정하는 법만 다섯 가지다. 자바 줄의 "JVM 서울 / JVM UTC"는 `TimeZone`을 바꾸지 않고 `Clock.fixed(지금, 시간대)`의 시간대로 흉내 냈다. `LocalDate.now()`와 같은 계산이다.

| 시작을 정하는 법                                | 시작은                                                                           |
| ----------------------------------------------- | -------------------------------------------------------------------------------- |
| SQL `CURDATE()`, 세션 `+00:00`                  | 서버 세션 시간대의 오늘 0시                                                      |
| SQL `CURDATE()`, 세션 `+09:00`                  | 위와 같고 세션만 서울(서버 전역 `time_zone`이 서울이거나, 4-2 (E)의 서울 JVM 앱) |
| 자바 `LocalDate.now().atStartOfDay()`, JVM 서울 | JVM 시간대의 오늘 0시(`LocalDateTime`)                                           |
| 같은 코드, JVM UTC                              | 컨테이너에서 시간대 없이 뜬 앱                                                   |
| 자바 서울 자정 → UTC 벽시계                     | `atStartOfDay(서울)`을 순간으로 잡고 UTC `LocalDateTime`으로 바꿈                |

출력의 `시작` 열은 그 방법이 만든 경계(`created_at >=`의 오른쪽 값), 두 표 칸은 센 건수와 잡힌 주문 번호(`#`)다. 맞는 결과는 두 표 모두 `3건 #3,4,5`다.

> **예측.** 1절 5번부터 답한다. 서울 13:00에 `orders_utc`를 `CURDATE()`(UTC 세션)로 세면 몇 건일까? 그리고 `orders_kst`를 `CURDATE()`(UTC 세션)로 세면 08:30과 13:00에 각각 몇 건일까? 마지막으로, 다섯째 줄(서울 자정 → UTC 벽시계)은 `orders_kst`에서도 맞을까?

```bash
# DtLab.java → sc/TodayLab.java · run()
./gradlew -q dtLab -Pscenario=today
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다(runbook ⑤ "오늘 주문").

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
// sc/TodayLab.java · body() · 일부 (변수 이름 · 끝 주석은 설명용)
LocalDateTime start = LocalDate.now(Clock.fixed(now, SEOUL)) // 서울의 오늘
        .atStartOfDay(SEOUL)                     // 서울 0시라는 순간
        .withZoneSameInstant(ZoneOffset.UTC)     // 같은 순간을 UTC 로
        .toLocalDateTime();                      // 12-23 15:00
```

(`SEOUL`은 `ZoneId.of("Asia/Seoul")`이다. 실제 코드에서는 `Clock.fixed(now, SEOUL)` 대신 `LocalDate.now(SEOUL)`처럼 시간대만 주면 된다.)

`orders_kst`(서울 벽시계로 저장)라면 시간대만 드러내면 된다. `LocalDate.now(ZoneId.of("Asia/Seoul")).atStartOfDay()`는 JVM이 UTC여도 `12-24 00:00`이다(표의 셋째 줄과 같은 값). 끝이 있는 집계("어제 매출", "12월 매출")도 끝을 같은 시간대로 만든다(`start.plusDays(1)`). 쿼리는 `created_at >= ? AND created_at < ?`의 반열린 구간으로 쓴다. 지난 날짜 조회에도 맞고, `DATE(created_at) = …`처럼 열을 함수로 감싸지 않아야 인덱스를 탈 수 있다.

`CURDATE()`처럼 SQL에서 "지금"을 쓰면 세션 시간대가, `LocalDate.now()`처럼 자바에서 쓰면 JVM 시간대가 경계를 정한다. 둘 다 코드에 보이지 않는다. 경계를 자바에서 만들어 `?`로 넘기면 시간대를 코드에 드러낼 수 있다.

---

## 6. 소수 초 — 버릴까, 올릴까

`DATETIME`과 `TIMESTAMP`는 소수 초 자릿수를 열마다 정한다. `DATETIME`은 0자리, `DATETIME(3)`은 밀리초, `DATETIME(6)`은 마이크로초까지다([MySQL 8.0 문서 "Fractional Seconds in Time Values"](https://dev.mysql.com/doc/refman/8.0/en/fractional-seconds.html)). 자바 시각은 더 길다.

> **예측.** 세 가지를 적는다.
>
> - 0자리 `DATETIME`에 `'2026-12-31 23:59:59.6'`을 넣으면? `.5`는? `.4`는?
> - `sql_mode`에 `TIME_TRUNCATE_FRACTIONAL`을 더하면?
> - `LocalDateTime.now()`를 `DATETIME(6)`에 넣고 다시 읽어 `equals`로 비교하면 1,000개 중 몇 개가 같을까? `DATETIME`(0자리)이면?

**실험 준비.** 여기서는 X 대신 소수 초가 붙은 값을 쓴다. 실험은 다섯이고 테이블은 실험마다 새로 만든다(`sc/FracLab.java`). (1)은 `fr`(`v` · `dt DATETIME` · `ts TIMESTAMP`)에 리터럴 세 개를 세션 `+00:00`에서, 기본 `sql_mode`와 `TIME_TRUNCATE_FRACTIONAL`을 더한 `sql_mode`로 한 번씩 넣는다. (2)는 `fr2`(`id` · `created_at DATETIME`)에 `LocalDateTime` 12-31 23:59:59.600을 `setObject`로 넣는다. (3)은 테이블 없이 `Instant.now()`를 10만 번 부르고, (4)는 `rt`(`id` · `d0 DATETIME` · `d3 DATETIME(3)` · `d6 DATETIME(6)`)의 세 열에 같은 `LocalDateTime.now()`를 1,000개 넣고 다시 읽는다. (5)는 6-1에서 본다. 이 시나리오만 실험 일부가 1회짜리라 명령 자체를 3번 돌렸다.

```bash
# DtLab.java → sc/FracLab.java · run()
./gradlew -q dtLab -Pscenario=frac
```

<details>
<summary>답 펼치기</summary>

명령을 3번 돌렸다. (1) · (2) · (5)는 3번 모두 같았고, (3) · (4)는 실행마다 3회씩 9회다(runbook ⑥ 소수 초).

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
- `TIME_TRUNCATE_FRACTIONAL`을 켜면 버렸다([MySQL 8.0 문서 `TIME_TRUNCATE_FRACTIONAL`](https://dev.mysql.com/doc/refman/8.0/en/sql-mode.html#sqlmode_time_truncate_fractional)). 다만 이것은 서버 · 세션의 `sql_mode` 설정이라 DB 전체에 걸린다. `SET GLOBAL sql_mode = 'TIME_TRUNCATE_FRACTIONAL'`처럼 **덮어쓰면** 엄격 모드가 빠져, 3-2 `TIMESTAMP`의 끝에서 본 2038 오류가 조용한 `0000-00-00`으로 바뀌었다(검토에서 세션 설정으로 확인). 바꾼다면 기존 값에 덧붙인다. 먼저 쓸 것은 앱의 `truncatedTo`다([6-1 나노초까지 있는 시계라면](#6-1-나노초까지-있는-시계라면)).
- 드라이버는 소수 초를 잘라 내지 않고 `'.6'`을 그대로 보냈다. 반올림은 서버가 했다.

```text
## (4) LocalDateTime.now() 를 넣고 다시 읽어 equals — 1000개씩
   회  DATETIME      DATETIME(3)   DATETIME(6)
   1   0 / 1000      0 / 1000      1000 / 1000
   2   0 / 1000      2 / 1000      1000 / 1000
   3   0 / 1000      1 / 1000      1000 / 1000
```

- 이 맥 · 이 JDK의 `Instant.now()`는 **마이크로초까지만** 채웠다. 출력의 (3)에서 9회 90만 번 모두 마지막 세 자리가 `000`이었다(runbook ⑥ 소수 초).
- 그래서 `DATETIME(6)`은 9회 모두 **1,000 / 1,000** 같았다. 0자리 `DATETIME`은 9회 모두 0이다. `DATETIME(3)`은 0 ~ 2개였다. 밀리초 아래 세 자리가 우연히 `000`인 값만 같다.

</details>

### 6-1. 나노초까지 있는 시계라면

이 맥에서는 `DATETIME(6)` 왕복 테스트가 늘 통과했다. 리눅스 컨테이너(`eclipse-temurin:21-jdk`, OrbStack 리눅스 VM, Temurin 21.0.13)의 JDK 21은 `Instant.now()`를 **나노초까지** 채웠다. 10만 번 중 마이크로초 아래가 0이 아닌 것이 99,886 ~ 99,908번이었다(12회, runbook 컨테이너 JVM). 맥은 Corretto 21.0.10이라 JDK 빌드도 다르다. 출력의 (5)는 나노초까지 있는 값을 직접 만들어 넣었다. 테이블 `rt9`(`id` · `d6 DATETIME(6)`)에 `10:00:00.123456789`를 그대로 1번 행으로, `truncatedTo(MICROS)` 뒤 2번 행으로 넣었다.

```text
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

드라이버가 나노초 `123456789`를 마이크로초 `123457`로 **반올림해서** 보냈다(`AbstractValueEncoder.adjustLocalDateTime` → `TimeUtil.adjustNanosPrecision`, 소스). 자르는 것은 연결할 때 드라이버가 읽은 `sql_mode`에 `TIME_TRUNCATE_FRACTIONAL`이 있을 때뿐이다. 연결 뒤의 `SET SESSION sql_mode`는 모른다(검토 실측). 읽은 값은 넣은 값과 달라 `equals`가 `false`다.

같은 리눅스 컨테이너에서 `LocalDateTime.now()` 1,000개를 `DATETIME(6)`에 넣고 다시 읽은 왕복 테스트는 3회 **0 ~ 1 / 1,000**만 같았다(검토 실측, 맥은 1,000 / 1,000). "맥에서는 통과하는 저장 · 조회 테스트가 리눅스에서 깨진다"가 실측이다(실제 CI는 재지 않았다). **넣기 전에** `truncatedTo(ChronoUnit.MICROS)`로 열의 자릿수에 맞춰 자르면 `true`였다. 기댓값만 자르고 넣은 값은 그대로 두면 드라이버의 반올림 때문에 516 / 1,000만 같았다(검토 실측). 0자리 열이면 `truncatedTo(ChronoUnit.SECONDS)`다.

---

## 7. JSON — 오프셋이 같이 가나

API 응답으로 나가는 시각은 Jackson이 글자로 바꾼다. Spring Boot는 자동 설정으로 `ObjectMapper` 빈을 만들고 `spring.jackson.*` 속성으로 설정을 바꾼다([Spring Boot 3.5 문서 "Customize the Jackson ObjectMapper"](https://docs.spring.io/spring-boot/3.5/how-to/spring-mvc.html#howto.spring-mvc.customize-jackson-objectmapper)). 실험은 Boot 앱을 띄우되 Jackson 자동 설정(`JacksonAutoConfiguration`) 하나만 들여, Boot가 만드는 매퍼를 그대로 꺼낸다. JVM은 서울이다. 여기서는 Boot 기본값 매퍼 (a)를 본다. 설정을 바꾼 매퍼 셋과 `java.util.Date`는 [9절 "지금은 건너뛰어도 되는 것" 표](#9-핵심-정리--지금은-건너뛰어도-되는-것)로 내렸다.

> **예측.** 1절 6번부터 답한다. (a)가 `LocalDateTime` 서울 10:00 · `Instant` X · `OffsetDateTime` 10:00+09:00을 쓰면 각각 어떤 글자일까? 그리고 오프셋 없는 `"2026-12-24T10:00:00"`을 받은 쪽이 `Instant`로 읽으면?

**실험 준비.** DB는 없다(`sc/JsonLab.java`). 쓰는 값은 X를 타입마다 만든 것이다. `LocalDateTime` 서울 10:00, `Instant` X, `OffsetDateTime` · `ZonedDateTime` 서울 10:00(`+09:00`), `java.util.Date` X. 출력 (1)은 매퍼가 이 값들을 쓴 글자, (2) · (3)은 오프셋 없는 글자와 있는 글자를 타입마다 읽은 결과다. (4)는 7-2에서 본다.

```bash
# DtLab.java → sc/JsonLab.java · run()
./gradlew -q dtLab -Pscenario=json
```

<details>
<summary>답 펼치기</summary>

3회 모두 같았다. 출력의 (1)에서 (a)의 `java.time` 네 줄만 옮겼다(전문은 runbook ⑦ JSON).

```text
## (1) 직렬화 — writeValueAsString(값)
(a) Boot 기본값
   LocalDateTime   "2026-12-24T10:00:00"
   Instant         "2026-12-24T01:00:00Z"
   OffsetDateTime  "2026-12-24T10:00:00+09:00"
   ZonedDateTime   "2026-12-24T10:00:00+09:00"
```

- (a) Boot 기본값은 `WRITE_DATES_AS_TIMESTAMPS`를 끄고 ISO 8601 글자(`2026-12-24T10:00:00+09:00` 같은 표준 날짜 글자)로 쓴다. **`LocalDateTime`만 오프셋 없이** `"2026-12-24T10:00:00"`이다. 받는 쪽은 이것이 서울 10시인지 알 수 없다.
- `Instant`는 `Z`(UTC)로 쓴다. 순간은 맞지만, 문자열을 그대로 보여 주는 화면은 `01:00`을 띄운다.

</details>

### 7-1. 읽을 때 — 오프셋이 없으면, 있으면

출력의 (2) · (3)을 (a) 매퍼 기준으로 줄였다(전문은 runbook ⑦ JSON).

| 받은 글자                                   | `LocalDateTime`               | `Instant` · `OffsetDateTime` · `ZonedDateTime` |
| ------------------------------------------- | ----------------------------- | ---------------------------------------------- |
| `"2026-12-24T10:00:00"` (오프셋 없음)       | `2026-12-24T10:00`            | 예외 `InvalidFormatException`                  |
| `"2026-12-24T10:00:00+09:00"` (오프셋 있음) | 예외 `InvalidFormatException` | 읽힘(같은 순간)                                |

- **오프셋 없는 글자는 순간 타입으로 못 읽었다.** 서버가 `LocalDateTime`으로 보낸 응답을 받는 쪽이 순간 타입으로 받으려 하면 여기서 실패한다.
- 오프셋 있는 글자를 `LocalDateTime`으로는 못 읽었다. 응답 필드를 `LocalDateTime`에서 `OffsetDateTime`으로 바꾸면 `LocalDateTime`으로 받던 쪽이 깨진다. 타입 변경은 API 계약 변경이다.

### 7-2. 다른 시간대의 클라이언트

서울 서버가 보낸 `"2026-12-24T10:00:00"`을 다른 시간대의 클라이언트가 **자기 시간대로** 읽으면 어떻게 되나. 출력의 (4)는 자바로 흉내 냈다. JVM 기본 시간대만 바꾸고 `LocalDateTime.parse` 뒤 `atZone(기본 시간대)`로 순간을 만들었다. 오프셋 있는 글자는 `OffsetDateTime.parse`로 읽었다. 칸은 "그 순간 - X"다.

```text
## (4) 서울 서버가 보낸 문자열을 다른 시간대의 클라이언트가 자기 시간대로 읽으면
   클라이언트 시간대     오프셋 없음: 순간 - X   오프셋 +09:00: 순간 - X
   Asia/Seoul            0                       0
   UTC                   +9h                     0
   America/Los_Angeles   +17h                    0
```

오프셋 없는 글자는 클라이언트마다 다른 순간이 됐다. 오프셋을 붙인 글자는 어디서나 같은 순간이었다. 자바스크립트 `new Date("2026-12-24T10:00:00")`도 같았다. 맥의 Node(V8)에서 `TZ`만 바꿔 쟀더니 서울 0 · UTC +9h · LA +17h, `+09:00`을 붙이면 셋 다 0이었다(검토 실측. 브라우저에서는 재지 않았다). 날짜만 있는 `"2026-12-24"`는 세 시간대 모두 UTC 0시로 읽었다. 명세가 그렇게 정한다. 오프셋이 없으면 날짜만 있는 글자는 UTC, 날짜 · 시각 글자는 로컬 시각이다([ECMAScript `Date.parse`](https://tc39.es/ecma262/multipage/numbers-and-dates.html#sec-date.parse)). 해외 사용자 · 해외 리전의 서버 · UTC로 뜬 배치가 이 응답을 받으면 2절 출력 (2)에서 본 일, 곧 서울 벽시계를 자기 시간대로 읽어 순간이 어긋나는 일이 생긴다.

---

## 8. 할 수 있다 · PR에서 물어볼 것

이 노트를 끝내면 손으로 할 수 있는 것. 명령과 출력은 [runbook.md](runbook.md)에 있다.

- [ ] **노트를 닫고** `Instant` · `LocalDateTime` · `OffsetDateTime` 중 시간대(또는 오프셋)를 들고 다니는 것과 아닌 것을 가르고, `LocalDateTime`이 9시간 어긋나는 과정을 2절 (2)의 세 줄로 설명한다.
- [ ] MySQL 클라이언트에서 `SELECT @@global.time_zone, @@system_time_zone, @@session.time_zone;`을 치고, 내 앱의 설정과 맞는지 4-2 · 4-3 표로 판정한다(실험 컨테이너 접속은 [runbook ⑧ MySQL 클라이언트로 직접 보기](runbook.md#-mysql-클라이언트로-직접-보기)). 접속 문자열만이 아니라 4-4의 "설정이 숨어 있는 곳"과 드라이버 버전을 같이 본다. 판정에는 앱 JVM의 시간대도 필요하다. 앱 시작 로그에 `ZoneId.systemDefault()`를 한 번 찍거나, `-Duser.timezone` · `TZ`가 주어졌는지 배포 설정에서 본다. 가능하면 앱 연결의 실제 세션 값도 본다(runbook ⑧의 `performance_schema` 쿼리).
- [ ] `src/dt/java/com/example/demo/notes/dt/sc/TodayLab.java`에서 `seoulMidnightInUtc`의 식(위의 주석 줄 포함)을 지우고, **노트를 닫고** 다시 쓴다. 같은 파일의 `utc()` 도우미는 부르지 않고 `atStartOfDay`부터 쓴다. `-Pscenario=today`의 마지막 줄이 08:30 · 13:00 모두 `orders_utc` `3건 #3,4,5`인지 본다. 끝나면 `git restore`로 되돌린다. 흔한 틀린 답은 `atStartOfDay()`로 서울 0시 `LocalDateTime`을 만든 채 넘기는 것이다. 시작이 `12-24 00:00`이 되어 0건이다(5절 표의 셋째 줄). `minusHours(9)`로 9를 직접 빼면 통과는 하지만 서머타임이 있는 시간대에서는 틀린다(9절 표).
- [ ] 6절 (1)을 보고 `DATETIME`에 `23:59:59.6`이 다음 날이 되는 이유와 막는 법 둘을 말한다. 앱에서 넣기 전에 `truncatedTo`(먼저), 서버 `sql_mode`의 `TIME_TRUNCATE_FRACTIONAL`(DB 전체에 걸리는 설정이라 DBA와 정한다. 바꾼다면 덮어쓰지 말고 덧붙인다).
- [ ] API 응답 JSON의 시각 필드를 보고 오프셋이 있는지 확인하고, 없으면 받는 쪽에서 무슨 일이 생기는지 7-2 표로 설명한다.

PR에서 이런 코드를 보면 물어볼 것.

| 코드                                                                                                                | 물어볼 것                                                                                                                                                |
| ------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 접속 문자열의 `serverTimezone=…` · `connectionTimeZone=…`                                                           | 서버의 `@@global.time_zone`(`SYSTEM`이면 `@@system_time_zone`)과, 앱 연결의 실제 세션 값과 맞나? 서버가 서울이면 `serverTimezone=UTC`는 -9h다(4-3)       |
| 접속 문자열 · `data-source-properties` · `connection-init-sql` · `hibernate.jdbc.time_zone`에 시간대 설정이 없음    | 서버 시간대와 JVM 시간대가 같나? 다르면 `TIMESTAMP`의 순간이 9시간 틀린다(JDBC 기준 4-1, JPA는 4-5)                                                      |
| `-Duser.timezone` · `TZ` 없이 뜨는 컨테이너 · CI                                                                    | JVM 시간대가 개발 맥과 같나? Temurin 이미지는 `Etc/UTC`였다. `TZ=KST`는 `GMT`가 된다(4-2 · 4-4)                                                          |
| 순간을 저장하는 열에 `LocalDateTime.now()`                                                                          | 이 열의 벽시계는 어느 시간대인가? JDBC 드라이버는 바꾸지 않지만 JPA는 설정에 따라 바꾼다(4-2 · 4-5)                                                      |
| `LocalDateTime`을 `TIMESTAMP` 열에                                                                                  | 세션 시간대로 읽힌다. 세션이 그 벽시계와 같은 시간대인가?(4-2 LDT→TS)                                                                                    |
| `DATETIME … DEFAULT CURRENT_TIMESTAMP` · `ON UPDATE CURRENT_TIMESTAMP`                                              | 이 값은 세션 시간대의 벽시계다. 같은 표의 다른 시각 열(앱이 넣는 것)과 같은 시간대인가?(3절)                                                             |
| 접속 문자열 · JVM `TZ` · 서버 `time_zone` · `sql_mode`를 **바꾸는** PR · 인프라 변경                                | 이미 쌓인 행은 새 규칙으로 어떻게 읽히나? 이관은 같이 하나? 같은 DB를 읽는 다른 앱 · 배치는?(4-4)                                                        |
| `spring.jpa.properties.hibernate.jdbc.time_zone`                                                                    | `LocalDateTime` 열의 글자까지 바뀐다. 서버 세션은 그 시간대인가?(4-5)                                                                                    |
| `forceConnectionTimeZoneToSession=true`                                                                             | 앱마다 JVM 시간대가 같나? 세션 · `NOW()`가 앱을 따라간다. 서버에 시간대 표가 있나?(4-2)                                                                  |
| `connection-init-sql`의 `SET time_zone`                                                                             | 드라이버의 시간대 설정과 같은 값인가? `SERVER`와 같이 쓰면 -9h다(4-3 · 4-4)                                                                              |
| `SET GLOBAL sql_mode = '…'`(또는 파라미터 그룹의 `sql_mode`)                                                        | 덮어쓰나, 덧붙이나? 엄격 모드가 빠지면 2038 뒤 값이 조용히 0이 된다(6절)                                                                                 |
| 만료일 · 종료일 같은 미래 날짜가 `TIMESTAMP` 열                                                                     | 2038-01-19 03:14:07 UTC 뒤의 값이 들어오나? 엄격 모드가 꺼져 있으면 0이 된다(3-2, 9절 표)                                                                |
| `created_at >= CURDATE()` · `DATE(created_at) = CURDATE()` · `findByCreatedAtAfter(LocalDate.now().atStartOfDay())` | 그 열은 어느 시간대로 저장했나? 경계를 같은 시간대로 만들었나? 서울 0 ~ 9시에 테스트했나?(5. 뒤의 두 모양은 같은 경계를 쓰니 같은 일이 생긴다고 본 추론) |
| 시각 값을 그대로 `DATETIME`(0자리)에                                                                                | 소수 초가 반올림돼 다음 날 · 다음 해로 넘어가도 되나?(6)                                                                                                 |
| 저장한 시각을 다시 읽어 `equals`로 비교하는 테스트                                                                  | **넣기 전에** 열의 자릿수에 맞춰 `truncatedTo`했나? 기댓값만 자르면 드라이버가 반올림해서 절반쯤 깨진다(6-1)                                             |
| API 응답 DTO의 `LocalDateTime` 필드                                                                                 | 받는 쪽은 어느 시간대로 읽나? `OffsetDateTime` · `Instant`로 바꾸는 것은 API 계약 변경이다. 받는 쪽이 오프셋을 읽는지, 버전을 나눌지(7)                  |
| 요청 DTO의 `Date` · `OffsetDateTime` 필드                                                                           | 오프셋 없는 글자가 오면? `Date`는 매퍼의 시간대(Boot 기본은 UTC)로 조용히 읽고, `OffsetDateTime`은 예외다. 읽은 뒤 `getHour()`를 쓰나?(7-1, 9절 표)      |
| 테스트의 `new ObjectMapper()`                                                                                       | Boot의 매퍼와 설정이 다르다. `java.time` 직렬화가 예외다. Boot의 빈을 주입받나?(9절 표)                                                                  |

---

## 9. 핵심 정리 · 지금은 건너뛰어도 되는 것

<details>
<summary>핵심 정리 (복습용, 머리 질문 · 1절 답 맞춰 보기)</summary>

머리 질문 넷의 답:

- 콘솔에서 9시간 전 → 4-2 (C) · (D)의 `DATETIME` `01:00`(UTC 벽시계로 적힘, 앱은 같은 설정으로 읽어 상쇄)이거나, JPA의 4-5 (C) · (D) · `+j`다.
- 컨테이너로 옮겼더니 9시간 → 4-2의 UTC앱 열. 시간대 없이 뜬 Temurin 컨테이너의 JVM은 `Etc/UTC`였다.
- 오전만 틀리는 "오늘 주문" → 5절 `orders_kst`를 UTC 세션 · UTC JVM으로 센 경우. 서울 0 ~ 9시에만 하루 전이다.
- CI에서도 통과할까 → 6-1. 리눅스 JDK는 나노초까지 채워, 같은 왕복 테스트가 0 ~ 1 / 1,000만 같았다.

1절 여섯과 나머지:

1. JVM 기본 시간대를 바꾸면 `LocalDateTime.now()`의 **값**이 9시간 달라졌다. `Instant.now()` · `currentTimeMillis()`는 그대로, `ZonedDateTime` · `Date.toString()`은 글자만 달라졌다(3회). 서울 JVM의 `LocalDateTime`을 UTC JVM이 되돌리면 **9시간 뒤**의 순간이 됐다.
2. 세션 시간대를 바꿔 읽으면 `TIMESTAMP`의 글자만 바뀌었다. `DATETIME`은 적은 글자 그대로다. `NOW()` · `CURDATE()`도 세션 시간대를 따른다. 컨테이너 MySQL은 UTC였다. `TIMESTAMP`는 UTC `2038-01-19 03:14:07`까지 들어가고 1초 뒤는 오류 1292였다.
3. 서울 JVM · UTC 서버 · 설정 없음에서 `Timestamp` · `Instant` · `OffsetDateTime` · `ZonedDateTime`은 모두 서울 글자 `10:00`으로 갔고, `TIMESTAMP`의 서버 순간은 **+9h**였다. 같은 앱이 다시 읽으면 맞았다(상쇄).
4. 서버 순간이 맞는 조건은 드라이버가 믿는 시간대와 세션 시간대가 같을 때다. UTC 서버에서는 `serverTimezone=UTC` · `SERVER` · `force…=true`가 맞았고, 서울 서버에서는 `serverTimezone=UTC`가 **-9h**로 틀렸다. `SERVER`는 두 서버 설정에서 모두 맞았지만, 연결 뒤의 `SET time_zone`은 모른다.
5. UTC로 저장한 주문을 서울 13:00에 `CURDATE()` · `LocalDate.now()`로 세면 새벽 3건이 모두 빠져 0건이었다. 서울로 저장한 주문을 UTC 세션으로 세면 서울 08:30에는 5건(어제 것까지), 13:00에는 3건이었다.
6. Boot 기본 Jackson은 `LocalDateTime`을 오프셋 없이 썼다. 오프셋 없는 글자는 순간 타입으로 못 읽었다.
7. JDBC `setObject`에서 `LocalDateTime`은 여섯 설정 모두 그대로 갔다. JPA에서는 (C) · (D) · `hibernate.jdbc.time_zone=UTC`가 `LocalDateTime` 10:00을 `DATETIME` `01:00`으로 적었다.
8. 쌓인 뒤 설정을 바꾸면 기존 `TIMESTAMP` 행이 앱에서 9시간 밀려 보였다. 같은 열에 두 설정으로 쓴 행이 있으면 어느 설정으로 읽어도 한 행은 틀렸다.
9. 0자리 `DATETIME`은 소수 초를 **반올림**했다(`.5`부터). 23:59:59.6은 다음 날 0시다. `TIME_TRUNCATE_FRACTIONAL`이면 버린다. 나노초 값은 드라이버가 반올림해 `equals`가 깨졌다.

</details>

**지금은 건너뛰어도 되는 것**

| 지금은 건너뛰어도 되는 것                                                                                            | 언제 볼까 (계기)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| -------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 드라이버가 글자를 만드는 규칙의 소스(타입별 기본 MySQL 타입, 인코더, `configureTimeZone`)                            | 드라이버 설정을 직접 고르거나 바꿀 때. 클래스 이름은 [runbook 단서](runbook.md#단서--확인한-것과-소스--추론)에 있다                                                                                                                                                                                                                                                                                                                                                                                                                              |
| `getObject(…, Instant.class)`                                                                                        | `Instant`로 읽다가 `Conversion not supported for type java.time.Instant`를 볼 때. 9.7.0은 지원하지 않는다(runbook ③ 드라이버 기본 설정의 (4)). MyBatis의 `Instant` 처리기는 `getTimestamp`를 거쳐 읽는다(소스)                                                                                                                                                                                                                                                                                                                                   |
| 4-2의 (B) `serverTimezone=Asia/Seoul` · (F) `preserveInstants=false`와 DT:서울앱 · DT:UTC앱 열                       | 접속 문자열에 둘 중 하나가 이미 있을 때. (B)는 앱 안에서는 JVM 시간대와 상관없이 맞게 읽지만 서버 순간은 +9h다. (F)는 (A)와 같았다. 전체 표는 runbook ④ 드라이버 설정 여섯                                                                                                                                                                                                                                                                                                                                                                       |
| 엄격 모드를 끈 `sql_mode` · `TIMESTAMP` 하한 · `0000-00-00`                                                          | 운영 DB의 `sql_mode`가 기본값이 아닐 때. 엄격 모드를 끄면 2038 뒤 값이 `0000-00-00 00:00:00`과 경고 1264로 들어갔고, 하한 `1970-01-01 00:00:00`은 오류 1292였다(runbook ② DATETIME과 TIMESTAMP). 그 행을 기본 드라이버로 읽으면 `SQLException: Zero date value prohibited`다(검토 실측)                                                                                                                                                                                                                                                          |
| 6절 (3) `Instant.now()` 10만 번 표                                                                                   | 저장 · 조회 `equals` 테스트가 CI에서만 깨질 때. 표는 runbook ⑥ 소수 초, 리눅스 값은 6-1                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| 7절의 다른 매퍼 셋: (b) `spring.jackson.time-zone` · (c) `write-dates-as-timestamps=true` · (d) `new ObjectMapper()` | 응답이 숫자 · 배열로 나올 때, 테스트에서 직접 만든 매퍼가 `InvalidDefinitionException`을 낼 때(runbook ⑦ JSON). (d)는 `JavaTimeModule`이 없다. Boot가 아니라 Spring의 `Jackson2ObjectMapperBuilder`가 클래스패스에서 찾아 등록하기 때문이다(소스, [Spring 6.2 `Jackson2ObjectMapperBuilder` 문서](https://docs.spring.io/spring-framework/docs/6.2.x/javadoc-api/org/springframework/http/converter/json/Jackson2ObjectMapperBuilder.html)). 직접 만들려면 `JsonMapper.builder().findAndAddModules()`, 더 좋은 건 Boot의 빈 주입(`@JsonTest` 등) |
| `java.util.Date`와 `ADJUST_DATES_TO_CONTEXT_TIME_ZONE`                                                               | 요청 DTO의 `OffsetDateTime`에서 시각을 꺼내 쓸 때, 레거시 `Date`를 만날 때. (a)는 `Date`를 UTC로 쓰고, 오프셋 없는 글자를 `Date`로 조용히 UTC로 읽었다. Boot는 `spring.jackson.time-zone`에 기본값을 두지 않아 Jackson 기본값 UTC가 쓰인다(소스). `"…+09:00"`을 `OffsetDateTime`으로 읽으면 `Z`로 옮겨져 `getHour()`가 1이었다(runbook ⑦ JSON의 (3))                                                                                                                                                                                             |
| Hibernate `@TimeZoneStorage` · `hibernate.timezone.default_storage`                                                  | `OffsetDateTime` · `ZonedDateTime`의 오프셋을 열에 따로 남기고 싶을 때. 4-5는 기본값만 쟀다                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| 드라이버 설정 `sendFractionalSeconds=false`                                                                          | 소수 초를 앱 단위로 버리고 싶을 때. 끄면 나노초를 0으로 자른다(소스, [Connector/J 설정 문서](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-datetime-types-processing.html)). `sql_mode`보다 덜 위험하지만 `DATETIME(3)` · `(6)` 열의 소수 초까지 버린다                                                                                                                                                                                                                                                                       |
| 서머타임(DST)이 있는 시간대                                                                                          | 미국 · 유럽 사용자의 시각을 다룰 때. 하루가 23시간 · 25시간인 날이 있다. 서울은 서머타임이 없다([IANA tz 데이터베이스 `asia`](https://github.com/eggert/tz/blob/2025b/asia#L2645-L2658)의 ROK 규칙은 1988년이 마지막)                                                                                                                                                                                                                                                                                                                            |
| MySQL 시간대 표(`mysql.time_zone_name`)와 이름 있는 시간대                                                           | `SET time_zone = 'Asia/Seoul'`이 `Unknown or incorrect time zone`일 때. (E)는 이 이름을 보내므로 표가 없으면 연결이 실패한다(소스). 이 컨테이너는 표가 채워져 있었다(1,795개)                                                                                                                                                                                                                                                                                                                                                                    |
| 서버의 `system_time_zone`이 `KST` 같은 약자일 때                                                                     | `SERVER`를 쓸 때나 예전 드라이버에서 "server time zone value 'KST' is unrecognized" 같은 오류를 볼 때. 9.7.0의 시간대 매핑에도 `KST`가 없다(소스, 재지 않았다)                                                                                                                                                                                                                                                                                                                                                                                   |
| `useServerPrepStmts=true`(바이너리 프로토콜)에서의 변환                                                              | 서버 쪽 준비문을 켠 앱. 리터럴이 아니라 바이너리 값으로 간다. 이 노트는 기본 설정만 쟀다                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| `@JsonFormat(pattern = …, timezone = …)`                                                                             | 필드 하나만 다른 모양으로 내보낼 때                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| Boot 4(Jackson 3)로 올릴 때                                                                                          | `java.time` 지원과 기본값이 달라져 7절의 결과가 달라질 수 있다(확인하지 않았다)                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| `Clock` 빈 · 테스트에서 시각 고정                                                                                    | "지금"에 따라 결과가 바뀌는 코드를 테스트할 때 → [테스트 없는 코드 노트 3-2](../legacy-seams/concept.md#3-2-가장-작은-변경)                                                                                                                                                                                                                                                                                                                                                                                                                      |
| `DATE` · `TIME` · `YEAR` 타입                                                                                        | 생일처럼 날짜만, 영업시간처럼 시각만 저장할 때                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| 복제(binlog)와 시간대                                                                                                | 원본과 레플리카의 시간대 설정이 다를 때(재지 않았다)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |

**이 노트가 확인하지 못한 것**

- **실제 CI.** 리눅스 JDK의 나노초와 왕복 테스트는 맥 위의 리눅스 컨테이너(OrbStack VM)에서 쟀다. CI 러너에서는 재지 않았다.
- **다른 JVM 이미지.** 시간대 없이 뜬 JVM이 `Etc/UTC`인 것은 `eclipse-temurin:21-jdk`에서만 쟀다.
- **MyBatis.** 4-5의 MyBatis 문장은 소스로만 적었다. JPA는 Hibernate 6.6의 기본 저장 방식만 쟀다.
- **브라우저의 자바스크립트.** 7-2는 Node(V8)로 쟀다.
- **서버 전역 설정을 바꿀 때 풀의 기존 연결.** 4-4의 "교체될 때까지 옛 세션 값"은 문서에 따른 추론이다. 같은 컨테이너를 여럿이 쓰고 있어 전역 변경 실험은 하지 않았다.
- **`system_time_zone`이 `KST`일 때 `SERVER`의 연결 실패.** 소스로만 봤다. 컨테이너 OS의 시간대를 바꿔야 해서 재지 않았다.

**더 보기**

- [runbook.md](runbook.md) — 명령 · 원본 출력 · 단서(확인한 것과 소스 · 추론)
- 실험 코드: [`src/dt/java/com/example/demo/notes/dt/`](../../../src/dt/java/com/example/demo/notes/dt/README.md)
- 관련: [테스트 없는 코드 노트 3-2절](../legacy-seams/concept.md#3-2-가장-작은-변경) — `Clock` 이음매와 시간대 · [MyBatis 노트 2절](../mybatis/concept.md#2-와---서버는-무엇을-받나) — 서버가 받는 SQL과 general log

**이전 / 다음**

- 이전: [MyBatis는 DB에 무엇을 보내나](../mybatis/concept.md) — 드라이버가 서버에 보내는 문장
- 다음: [같은 객체란](../same-object/concept.md) — 색인에서 바로 다음 JPA 실무 노트. 엔티티의 `equals` · `hashCode`가 프록시 · 저장 앞에서 깨지는 곳

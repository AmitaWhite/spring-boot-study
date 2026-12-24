# notes/dt — 날짜 · 시간(시간대) 실험 (JVM 시간대 · DATETIME과 TIMESTAMP · 드라이버 · JSON)

[날짜 · 시간 노트](../../../../../../../../docs/notes/datetime/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/datetime/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/dt`에 있다. 평범한 JDBC(`DriverManager`)와 MySQL 드라이버, Spring Boot가 이미 끌어온 Jackson(`spring-boot-starter-json`)을 쓴다. `jpa` 시나리오만 Hibernate(`hibernate-core`, 메인 소스 세트와 같은 버전)를 더 쓴다. 새로 받은 jar는 없다. 층마다 무엇이 바뀌는지 보려고 나머지 시나리오는 JPA · MyBatis를 쓰지 않았다. `src/dt` 폴더와 `build.gradle`의 "docs/notes/datetime" 블록을 지우면 나머지는 그대로 동작한다.

`column` · `driver` · `combo` · `jpa` · `change` · `today` · `frac`은 Docker와 이미지 `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `dt-lab-mysql`(127.0.0.1:18309)이고, 데이터는 컨테이너 메모리(tmpfs)에 둔다. 컨테이너의 시간대는 주지 않는다(이미지 기본값). 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 `-Pscenario=down`(런북 "정리"). `now` · `json`은 Docker 없이 돈다.

```bash
./gradlew -q dtLab -Pscenario=now
./gradlew -q dtLab -Pscenario=now -Ptz=UTC
./gradlew -q dtLab -Pscenario=combo -Pargs='--dt.server=+09:00'
./gradlew -q dtLab -Pscenario=down
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오 | 무엇을 보나                                                                               | 노트 |
| -------- | ----------------------------------------------------------------------------------------- | ---- |
| `now`    | JVM 기본 시간대를 바꾸면 다섯 가지 "지금" 중 무엇이 바뀌나, `LocalDateTime`을 되돌리면    | 2절  |
| `column` | `DATETIME` · `TIMESTAMP`를 세션 시간대를 바꿔 읽기, `NOW()` · `CURDATE()`, 2038 한도      | 3절  |
| `driver` | 드라이버 기본 설정에서 타입 다섯이 어떤 리터럴로 가나(general log), 서버 순간, 다시 읽기  | 4-1  |
| `combo`  | 접속 문자열의 시간대 설정 여섯. 서버 순간 · 서울 JVM · UTC JVM으로 읽기                   | 4-2  |
| `jpa`    | 같은 값을 JPA(Hibernate) 엔티티로 넣으면. 접속 문자열 · `hibernate.jdbc.time_zone` · 세션 | 4-5  |
| `change` | 설정을 바꾸면 이미 적힌 행은. `SERVER` 뒤 `SET time_zone`, (E)와 JVM 시간대가 다른 두 앱  | 4-4  |
| `today`  | "오늘 주문": UTC · 서울로 저장한 표를 `CURDATE()` · `LocalDate.now()` 등으로 세기         | 5절  |
| `frac`   | 소수 초 반올림 · `TIME_TRUNCATE_FRACTIONAL` · `now()` 자릿수 · 왕복 `equals`              | 6절  |
| `json`   | Boot 기본 Jackson의 직렬화 · 역직렬화, `spring.jackson.*`, 다른 시간대의 클라이언트       | 7절  |
| `down`   | `dt-lab-mysql` 컨테이너를 지운다                                                          | -    |

`ctr/CtrProbe.java`는 Gradle이 아니라 컨테이너 안에서 소스 그대로 돌린다(의존성 없음). 시간대 없이 뜬 컨테이너 JVM의 기본 시간대와 `Instant.now()`의 자릿수를 찍는다. 명령은 런북 "컨테이너 JVM"에 있다(노트 4-2 · 6-1).

| 옵션          | 기본값    | 쓰는 곳                                                                   |
| ------------- | --------- | ------------------------------------------------------------------------- |
| `--dt.reps`   | 3         | 시나리오 안의 반복 횟수                                                   |
| `--dt.server` | (안 바꿈) | `combo`: 실험 동안 `SET GLOBAL time_zone`을 이 값으로, 끝나면 처음 값으로 |
| `-Ptz`        | (안 줌)   | JVM을 `-Duser.timezone=값`으로 띄운다                                     |

| 파일 · 폴더         | 하는 일                                                                                                                           |
| ------------------- | --------------------------------------------------------------------------------------------------------------------------------- |
| `DtLab.java`        | 시나리오 이름으로 실험의 `run`을 부른다. 머리에 JVM 시간대 · 버전을 찍는다                                                        |
| `common/Box.java`   | 컨테이너 띄우기 · 지우기, general log 켜기 · 읽기, JDBC 도우미                                                                    |
| `common/Reps.java`  | 실험을 여러 번 돌려 1회 출력만 찍고, 2회부터는 1회와 같은지만 적는다                                                              |
| `common/Text.java`  | 표 출력용 칸 맞추기(한글 폭 2칸)                                                                                                  |
| `sc/`               | 시나리오별 실험 (`NowLab` · `ColumnLab` · `DriverLab` · `ComboLab` · `JpaLab` · `ChangeLab` · `TodayLab` · `FracLab` · `JsonLab`) |
| `ctr/CtrProbe.java` | 컨테이너 안 JVM의 기본 시간대 · `Instant.now()` 자릿수(Docker에서 소스로 실행)                                                    |

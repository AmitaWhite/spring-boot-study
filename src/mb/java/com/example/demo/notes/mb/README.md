# notes/mb — MyBatis 실험 (#{} · ${} · 대량 insert · N+1 · 1차 캐시)

[MyBatis 노트](../../../../../../../../docs/notes/mybatis/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/mybatis/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/mb`에 있다. MyBatis(`mybatis-spring-boot-starter` 3.0.5)를 레포 앱(`src/main`)에 섞지 않기 위해서다. 이미 다른 실험(`src/cache` · `src/fail`)이 받아 둔 jar만 쓴다. `src/mb` 폴더와 `build.gradle`의 "docs/notes/mybatis" 블록을 지우면 나머지는 그대로 동작한다.

실험마다 작은 Spring Boot 앱(`MbApp`, 웹 서버 없음)을 띄운다. DataSource · Hikari · MyBatis · 트랜잭션은 자동 설정 기본값 그대로다. 실험마다 다른 것(드라이버 설정, `localCacheScope`)은 속성으로만 바꾼다.

Docker와 이미지 `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `mb-lab-mysql`(127.0.0.1:18308)이고, 데이터는 컨테이너 메모리(tmpfs)에 둔다. 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 `-Pscenario=down`(런북 "정리").

```bash
./gradlew -q mbLab -Pscenario=sql
./gradlew -q mbLab -Pscenario=insert -Pargs='--mb.only=c,d'
./gradlew -q mbLab -Pscenario=insert \
  -Pargs='--mb.rows=3 --mb.reps=1 --mb.trace=true'
./gradlew -q mbLab -Pscenario=down
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오 | 무엇을 보나                                                                      | 노트 |
| -------- | -------------------------------------------------------------------------------- | ---- |
| `sql`    | `#{}` · `${}` 검색, LIKE, ORDER BY, 허용 목록, IN, MyBatis 로그. 서버가 받은 SQL | 2절  |
| `insert` | 1만 행: 반복문 · foreach · BATCH · BATCH + rewrite. 시간 · 서버 문장 수 · 키     | 3절  |
| `limit`  | foreach 한 문장의 한도: 자리표시자 65,535개 · `max_allowed_packet`               | 3-3  |
| `nplus1` | 주문 100 + 상품 300: 중첩 select · 조인 · lazy · 조인 + LIMIT                    | 4절  |
| `cache`  | 1차 캐시: 다른 커넥션이 바꾼 행, 격리 수준, 같은 세션 update, `STATEMENT`        | 5절  |
| `down`   | `mb-lab-mysql` 컨테이너를 지운다                                                 | -    |

| 옵션         | 기본값 | 쓰는 곳                                                                        |
| ------------ | ------ | ------------------------------------------------------------------------------ |
| `--mb.reps`  | 3      | 반복 횟수. insert · nplus1 은 예열 1회를 더 돈다                               |
| `--mb.rows`  | 10000  | insert 의 행 수                                                                |
| `--mb.only`  | (전부) | insert 에서 몇 방식만: `a` · `b` · `b'` · `c` · `d` · `ar` · `e`               |
| `--mb.trace` | false  | 실험 내내 general log 를 켜 두고 끝에 서버가 받은 문장을 찍는다(적은 행으로만) |

| 파일 · 폴더           | 하는 일                                                                                                  |
| --------------------- | -------------------------------------------------------------------------------------------------------- |
| `MbLab.java`          | 시나리오 이름으로 실험의 `run`을 부른다. 머리에 버전을 찍는다                                            |
| `app/MbApp.java`      | 실험용 Spring Boot 앱. 속성을 받아 띄우고, Hikari 커넥션 10개가 다 찰 때까지 기다린다                    |
| `app/*Mapper.java`    | 매퍼 인터페이스. SQL 은 `src/mb/resources/mb/*.xml`                                                      |
| `app/MemberSort.java` | ORDER BY 허용 목록(enum)                                                                                 |
| `app/*Service.java`   | `@Transactional` 서비스. 넣기 넷(`InsertService`), 목록 읽기(`OrderService`), 두 번 읽기(`CacheService`) |
| `common/Box.java`     | 컨테이너 띄우기 · 지우기, general log 켜기 · 읽기, JDBC 도우미                                           |
| `common/Counter.java` | 서버 상태 변수(Com_select · Com_insert · Questions)의 전후 차이                                          |
| `common/Text.java`    | 표 출력용 칸 맞추기(한글 폭 2칸)                                                                         |
| `sc/`                 | 시나리오별 실험 (`SqlLab` · `InsertLab` · `LimitLab` · `NPlusOneLab` · `CacheLab`)                       |

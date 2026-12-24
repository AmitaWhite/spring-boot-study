# notes/page — 페이징 실험 (OFFSET · 지연 조인 · keyset · 동률 · COUNT · Page/Slice)

[페이징 노트](../../../../../../../../docs/notes/paging/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/paging/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/page`에 있다. 레포 앱(`src/main`)과 섞지 않기 위해서다. 새로 받는 것은 없다. 레포 앱이 이미 쓰는 `spring-boot-starter-data-jpa`와 MySQL 드라이버를 같은 버전으로 쓴다. `src/page` 폴더와 `build.gradle`의 "docs/notes/paging" 블록을 지우면 나머지는 그대로 동작한다.

Docker와 이미지 `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `page-lab-mysql`(127.0.0.1:18310)이고, 데이터는 컨테이너 메모리(tmpfs)에 둔다. 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 `-Pscenario=down`(런북 "정리").

```bash
./gradlew -q pageLab -Pscenario=offset
./gradlew -q pageLab -Pscenario=keyset -Pargs='--page.reps=5'
./gradlew -q pageLab -Pscenario=down
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오   | 무엇을 보나                                                                                                                       | 노트 |
| ---------- | --------------------------------------------------------------------------------------------------------------------------------- | ---- |
| `data`     | `posts` 100만 행을 다시 만든다. 다른 시나리오는 없을 때만 만든다                                                                  | 2절  |
| `offset`   | `LIMIT 20 OFFSET n`, PK 순서와 보조 인덱스 순서. 시간 · 읽은 행 · 계획                                                            | 3절  |
| `deferred` | 지연 조인으로 바꾼 같은 쿼리. 결과가 같은지, 안쪽 SELECT 목록만 바꾸면 얼마나 다른지                                              | 4절  |
| `keyset`   | 커서 조건 세 꼴(행 생성자 · OR · 범위 + OR)의 계획 · 시간 · 읽은 행, 앞 열을 넣은 행 생성자와 `created_at < ?`만 쓴 커서          | 5절  |
| `ties`     | `board_id IN (1)` · `IN (1, 2)` · 전체를 동률 열로만 정렬해 앞 1000행의 중복 · 누락 세기, LIMIT 비교 · 정렬 트레이스(약 3분 30초) | 6절  |
| `shift`    | 1페이지와 2페이지 사이에 다른 연결이 쓰고 지울 때, OFFSET과 keyset                                                                | 7절  |
| `count`    | 게시판 크기별 목록 1페이지와 `COUNT(*)`, 상한(1001 · 10001)까지만 세기                                                            | 8절  |
| `spring`   | Spring Data JPA `Page` · `Slice`가 보낸 SQL(general log)과 시간                                                                   | 8절  |
| `down`     | `page-lab-mysql` 컨테이너를 지운다                                                                                                | -    |

| 옵션          | 기본값 | 쓰는 곳                                   |
| ------------- | ------ | ----------------------------------------- |
| `--page.reps` | 3      | 시간을 재는 반복 횟수. 예열 1회를 더 돈다 |

| 파일 · 폴더        | 하는 일                                                                                                                    |
| ------------------ | -------------------------------------------------------------------------------------------------------------------------- |
| `PageLab.java`     | 시나리오 이름으로 실험의 `run`을 부른다. 머리에 버전을 찍는다                                                              |
| `common/Box.java`  | 컨테이너 띄우기 · 지우기, general log 켜기 · 읽기, JDBC 도우미                                                             |
| `common/Q.java`    | 쿼리 하나 재기: 시간(예열 뒤 n회), 읽은 행(`Handler_read_*` 세션 값), `EXPLAIN` · `EXPLAIN ANALYZE`                        |
| `common/Text.java` | 표 출력용 칸 맞추기(한글 폭 2칸)                                                                                           |
| `sc/`              | 시나리오별 실험 (`DataLab` · `OffsetLab` · `DeferredLab` · `KeysetLab` · `TieLab` · `ShiftLab` · `CountLab` · `SpringLab`) |
| `app/`             | `spring` 시나리오가 띄우는 앱: `PageApp`(웹 서버 없음) · `Post` 엔티티 · `PostRepository`                                  |

# notes/ddl — DDL 실험 (메타데이터 락 · 온라인 DDL · MyBatis 매퍼)

[DDL 노트](../../../../../../../../docs/notes/ddl/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/ddl/runbook.md)에 있다.

이 코드는 별도 소스 세트 `src/ddl`에 있다. 이 노트를 위해 받은 라이브러리 `org.mybatis:mybatis`(3.5.19)를 레포 앱(`src/main`)에 섞지 않기 위해서다. `src/ddl` 폴더와 `build.gradle`의 "docs/notes/ddl" 블록을 지우면 나머지는 그대로 동작한다.

Spring은 띄우지 않는다. 앱 흉내(서버 스레드 200 · 커넥션 풀 10 · 쿼리 타임아웃 없음)를 자바로 직접 만들었다. MyBatis는 Spring 없이 `Configuration`으로 매퍼만 등록해 쓴다.

Docker와 이미지 `mysql:8.0`이 있어야 한다. 실험 컨테이너는 `ddl-lab-mysql`(127.0.0.1:18307)이고, 끝나도 다음 실행을 위해 남겨 둔다. 지우는 법은 런북 9절.

```bash
./gradlew -q ddlLab -Pscenario=mdl
./gradlew -q ddlLab -Pscenario=mdl -Pargs='--dd.only=3,5'
./gradlew -q ddlLab -Pscenario=algo -Pargs='--dd.only=varchar70'
```

(Gradle은 JDK 17로 띄운다. 런북 0절의 `env JAVA_HOME=…` 형태를 쓴다.)

| 시나리오    | 무엇을 보나                                                         | 노트 |
| ----------- | ------------------------------------------------------------------- | ---- |
| `mdl`       | 긴 트랜잭션 + `ALTER`의 MDL 대기열, `lock_wait_timeout`, 진단 쿼리  | 3절  |
| `algo`      | `ALTER` 12가지가 고르는 방법(INSTANT · INPLACE · COPY)과 그동안의 지연 | 4절  |
| `compat`    | `ALTER`가 떠 있는 옛 MyBatis 매퍼를 깨뜨리나, expand/contract 일곱 단계 | 5절  |
| `backfill`  | 새 열 채우기: `UPDATE` 한 문장 vs 나눠서                             | 6절  |
| `instant`   | INSTANT 64번 한도와 그 뒤의 `ALTER`                                  | 7절  |
| `onlinelog` | 온라인 DDL 변경 로그 한도를 넘기면                                   | 8절  |

| 파일 · 폴더       | 하는 일                                                                                        |
| ----------------- | ---------------------------------------------------------------------------------------------- |
| `DdlLab.java`     | 시나리오 이름으로 실험의 `run`을 부른다                                                       |
| `common/Box.java` | 컨테이너 띄우기 · 다시 쓰기, `orders` 행 넣기, JDBC 도우미                                    |
| `common/Load.java` | 앱 흉내 부하(열린 루프 읽기 · 쓰기), 정해진 시각의 일, 100ms마다 MDL 대기 · 풀 대기, 2초 창 기록 |
| `common/Lat.java` | 지연 표본 · 백분위수(가장 가까운 순위)                                                         |
| `common/Opt.java` | `--dd.이름=값` 인자                                                                            |
| `common/Text.java` | 표 출력용 칸 맞추기(한글 폭 2칸)                                                              |
| `sc/`             | 시나리오별 실험 (`MdlLab` · `AlgoLab` · `CompatLab` · `BackfillLab` · `InstantLab` · `OnlineLogLab`) |

# notes/writepath — 쓰기 경로 실험 (PK · 페이지 분할 · 쓰기 증폭 · flush_method)

[쓰기 경로 노트](../../../../../../../../docs/notes/write-path/concept.md)의 실험 코드다.
실험마다 MySQL 컨테이너(`pk-lab`, `127.0.0.1:3314`)를 **새로 띄우고 끝나면 지운다**. 버퍼 풀 · flush 방식 · 저장소가 실험마다 달라서다. 이미 받아 둔 `mysql:8.0` · `postgres:18-alpine` 이미지를 쓴다. 추가 의존성은 없다.
다른 코드가 이 패키지를 쓰지 않으므로, 패키지를 지워도(`build.gradle`의 `writePathLab` 태스크와 함께) 나머지는 동작한다.

```bash
./gradlew -q writePathLab -Pscenario=structure
./gradlew -q writePathLab -Pscenario=knee
./gradlew -q writePathLab -Pscenario=knee \
  -Pargs='--wp.kinds=ai,v4 --wp.rows=600000'
./gradlew -q writePathLab -Pscenario=all
```

| 시나리오      | 클래스               | 무엇을 보나                                                                                   | 노트 |
| ------------- | -------------------- | --------------------------------------------------------------------------------------------- | ---- |
| `structure`   | `lab/StructureLab`   | 다 메모리에 들어갈 때 PK 종류별 페이지 채움 · 리프 수 · 보조 인덱스 크기 · 행당 쓴 바이트     | 3절  |
| `knee`        | `lab/KneeLab`        | 버퍼 풀 64MB 에 150만 행 — 표가 버퍼 풀보다 커질 때 속도 · 디스크 읽기 · 쓴 바이트            | 4절  |
| `concurrency` | `lab/ConcurrencyLab` | 스레드 1 · 4 · 8 로 넣을 때 속도와 페이지 채움 (UUIDv7 이 여전히 "거의 순차"인가)             | 5절  |
| `jpa`         | `lab/JpaLab`         | Spring Data `save()` 로 PK 방식 다섯 가지 — 배치가 되나, SELECT 가 끼나                       | 6절  |
| `flush`       | `lab/FlushLab`       | fsync 방식 vs O_DIRECT, doublewrite ON · DETECT_ONLY · OFF, 커밋 하나의 비용                  | 7절  |
| `storage`     | `lab/StorageLab`     | named volume · bind mount · tmpfs 에서 무엇이 달라지고 무엇이 그대로인가                      | 8절  |
| `pg`          | `lab/PgLab`          | PostgreSQL 18 의 bigserial · `gen_random_uuid()` · `uuidv7()` — 인덱스 밀도와 full page write | 9절  |

`all`은 위 일곱 개를 차례로 돌린다(1회분 약 50분).

자주 쓰는 인자 (`-Pargs='--wp.이름=값 ...'`):

| 인자             | 기본          | 뜻                                                                                       |
| ---------------- | ------------- | ---------------------------------------------------------------------------------------- |
| `--wp.kinds`     | 실험마다 다름 | PK 종류 `ai,tsid,v7,v4,v4char` 중 고른 것, 이 순서로                                     |
| `--wp.rows`      | 실험마다 다름 | 넣을 행 수                                                                               |
| `--wp.cap`       | `360`         | knee 한 종류의 시간 상한(초)                                                             |
| `--wp.bp`        | `64M`         | knee 의 버퍼 풀 크기                                                                     |
| `--wp.secondary` | `false`       | knee 에 보조 인덱스 `(user_id)`를 붙인다                                                 |
| `--wp.cb`        | `none`        | knee 의 `innodb_change_buffering`                                                        |
| `--wp.flush`     | `O_DIRECT`    | knee 의 `innodb_flush_method`                                                            |
| `--wp.storage`   | `volume`      | knee 의 저장소 `volume` · `bind` · `tmpfs`                                               |
| `--wp.seed`      | `29`          | 행 값(`user_id` · `payload`) 난수 시드                                                   |
| `--wp.dblwr`     | `ON`          | knee 의 `innodb_doublewrite` (`ON` · `DETECT_ONLY` · `OFF`)                              |
| `--wp.iowait`    | `false`       | knee 적재가 끝난 순간 InnoDB 파일 종류별 I/O 대기를 찍는다                               |
| `--wp.mysqld`    | 없음          | 모든 MySQL 컨테이너에 덧붙일 설정, 쉼표로 여러 개 (예: `--innodb-doublewrite-pages=128`) |

| 파일                     | 하는 일                                                                                  |
| ------------------------ | ---------------------------------------------------------------------------------------- |
| `WritePathLab.java`      | 진입점. 시나리오를 고르고 끝나면 컨테이너를 지운다                                       |
| `common/Box.java`        | MySQL 컨테이너를 띄우고 지운다. 이 노트가 고정한 설정(`BASE`), VM 디스크 · cgroup 카운터 |
| `common/Ids.java`        | PK 다섯 가지와 생성기. UUIDv7 · 시간순 BIGINT 를 직접 만든다                             |
| `common/Loader.java`     | 표를 만들고 1,000행씩 넣고 커밋한다                                                      |
| `common/Snap.java`       | InnoDB 카운터 · 페이지 분할 · VM 디스크 카운터 한 묶음                                   |
| `common/Db.java`         | 더티 페이지 내보내기, 버퍼 풀 안 페이지 세기, 인덱스 통계, 파일 읽기 지연                |
| `common/CommitLoop.java` | 한 행 자동 커밋을 계속 보내 커밋 하나의 비용을 잰다                                      |
| `lab/jpa/*`              | JPA 실험의 엔티티 다섯 · 작은 Spring 앱(`writepath` 프로필) · 저장 루프                  |

**정리** — 실험이 끝나면 `pk-lab` · `pk-pg` 컨테이너와 `pk-data` · `pk-pgdata` 볼륨, `build/pk-bind` 폴더를 지운다. 중간에 멈췄다면 손으로 지운다.

```bash
docker rm -f pk-lab pk-pg
```

```bash
docker volume rm pk-data pk-pgdata
```

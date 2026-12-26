# notes/shard — 샤딩 실험 (MySQL 두 대 · Redis Cluster 세 대)

[샤딩 노트](../../../../../../../../docs/notes/sharding/concept.md)의 실험 코드다. 실행 절차와 실제 출력은 [런북](../../../../../../../../docs/notes/sharding/runbook.md)에 있다.

별도 소스 세트 `src/shard`에 있다. 새로 받은 라이브러리는 없다. 메인이 이미 쓰는 MySQL 드라이버만 이 소스 세트의 실행 클래스패스에 넣었다. Spring은 띄우지 않고 JDBC로 직접 묻는다. `src/shard` 폴더와 `build.gradle`의 "docs/notes/sharding" 블록을 지우면 나머지는 그대로 동작한다.

컨테이너는 [docker-compose.yml](../../../../../../../../docs/notes/sharding/docker-compose.yml)로 먼저 띄운다. MySQL 샤드 둘은 `shard-lab-mysql0` · `shard-lab-mysql1`(127.0.0.1:18380 · 18381)이다. Redis 세 대 `shard-lab-redis1` ~ `3`은 컨테이너 네트워크 안에서만 돌고, 명령은 `docker exec`로 보낸다. 데이터는 컨테이너 메모리(tmpfs)에 있어서 내리면 남지 않는다.

```bash
cd docs/notes/sharding && docker compose up -d && cd ../../..
./gradlew -q shardLab -Pscenario=first
./gradlew -q shardLab -Pscenario=cross -Pargs='--shard.only=page'
```

(Gradle은 JDK 17로 띄운다. 런북 "준비"의 `env JAVA_HOME=…` 꼴을 쓴다.)

| 시나리오    | 무엇을 보나                                                                 | 노트 |
| ----------- | --------------------------------------------------------------------------- | ---- |
| `first`     | 두 샤드에서 "최근 주문 20개" — 샤드마다 몇 개를 가져와야 맞나               | 1절  |
| `partition` | 한 서버 안의 파티셔닝: PK 규칙 · 파티션 프루닝 · DELETE와 DROP PARTITION     | 2절  |
| `key`       | 범위 키의 뜨거운 샤드 · 뜨거운 키 · 키에 없는 칸으로 찾기(scatter-gather)   | 3절  |
| `reshard`   | `% 2 → % 3`과 슬롯 16개 방식에서 옮길 행                                    | 4절  |
| `cross`     | 샤드를 넘는 페이징 · 유니크 · TOP 5 · 이체 중 kill (`--shard.only=page,unique,topk,tx`) | 5절  |
| `id`        | 샤드마다 AUTO_INCREMENT · 띄워 세기 · Snowflake 모양 ID와 시계 되감기 (`--shard.only=ai,snow`) | 6절  |
| `redis`     | Redis Cluster 슬롯 · `MOVED` · `CROSSSLOT` · 해시 태그 (`--profile redis`)  | 7절  |

반복 횟수는 `-Pargs='--shard.reps=1'`로 바꾼다(기본 3).

| 파일 · 폴더          | 하는 일                                                                         |
| -------------------- | ------------------------------------------------------------------------------- |
| `ShardLab.java`      | 시나리오 이름으로 실험의 `run`을 부른다. `transfer-child`는 5-4의 자식 프로세스 |
| `common/Db.java`     | 샤드 연결, `FLUSH STATUS` · `Handler_read_*` 세기, 도우미                       |
| `common/Gen.java`    | 주문 20만 행 만들기. 모든 칸을 주문 번호로 계산해 언제 만들어도 같다            |
| `common/Text.java`   | 표 칸 맞추기(한글 2칸) · 중앙값                                                  |
| `sc/`                | 시나리오별 실험 (`FirstLab` · `PartitionLab` · `KeyLab` · `ReshardLab` · `CrossLab` · `IdLab` · `RedisLab`) |

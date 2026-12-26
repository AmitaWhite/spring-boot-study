# 샤딩 — 런북

[concept.md](concept.md)의 실험을 따라 하는 순서와 원본 출력이다. 출력은 2026-12-26에 아래 명령을 그대로 돌려 받은 것이다. 행 수 · 결과는 3회 모두 같았고, 시간은 같은 맥에서 다른 실험이 함께 돌던 때라 크게 흔들렸다(그때의 부하 평균을 적었다).

## 준비

- Docker(OrbStack)와 받아 둔 이미지 `mysql:8.0` · `redis:7-alpine`. 새로 받는 것은 없다(compose의 `pull_policy: never`).
- 포트 127.0.0.1:18380 · 18381(MySQL 샤드 둘). Redis는 포트를 열지 않는다.
- 메모리: MySQL 한 대 768MB 상한 · 버퍼 풀 256MB, Redis 한 대 128MB 상한. 데이터는 컨테이너 메모리(tmpfs)에 있다.
- Gradle은 JDK 17로 띄우고 실험은 toolchain 21로 돈다. 레포 루트에서 친다. fish · zsh 둘 다 그대로 된다.

```bash
cd docs/notes/sharding && docker compose up -d && cd ../../..
env JAVA_HOME=$HOME/.sdkman/candidates/java/17.0.18-amzn \
  ./gradlew -q --offline shardLab -Pscenario=first
```

아래에서는 `env JAVA_HOME=… ./gradlew -q --offline`을 줄여 `./gradlew -q shardLab`로 적는다. 첫 실행은 MySQL이 뜰 때까지 기다린다(30초 ~ 1분). 주문 20만 행은 처음 한 번 넣고(약 20초), 다음부터는 그대로 쓴다.

샤드에 직접 붙기(2절 · "할 수 있다"에서 쓴다):

```bash
docker exec -it shard-lab-mysql0 mysql -uroot -plab shard
docker exec -it shard-lab-mysql1 mysql -uroot -plab shard
```

| 시나리오    | 걸린 시간(이 맥) | 절 |
| ----------- | ---------------- | -- |
| `first`     | 20 ~ 40초(처음은 데이터 넣기까지) | 1 |
| `partition` | 20 ~ 40초        | 2 |
| `key`       | 1 ~ 3분          | 3 |
| `reshard`   | 수 초            | 4 |
| `cross`     | 30초 ~ 1분       | 5 |
| `id`        | 10 ~ 20초        | 6 |
| `redis`     | 10 ~ 20초        | 7 |

## 1. 먼저 찍어 보기

```bash
./gradlew -q shardLab -Pscenario=first
```

```text
# shardLab first · 2026-12-26 12:23:39 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 1 샤드 둘에 주문 나눠 넣기 — user_id % 2
  샤드 0: orders 99,715행
  샤드 1: orders 100,285행
  정답(두 샤드 전체를 앱에서 정렬한 최근 20개): 샤드 0에서 14개, 샤드 1에서 6개

## 1 최근 주문 20개
  방법                          받은 행  거친 행(샤드 0 · 1)  정답과 같은 것
  샤드 0에만 LIMIT 20                20               21 · 0             14/20
  샤드마다 LIMIT 10 → 합쳐 20        20              11 · 11             16/20
  샤드마다 LIMIT 20 → 합쳐 20        40              21 · 21             20/20
  (3회 돌려 처음과 다른 회차만 따로 찍는다)
```

- "거친 행"은 샤드마다 `FLUSH STATUS` 뒤 `SHOW SESSION STATUS LIKE 'Handler_read%'`의 합이다. `LIMIT 20` 한 번은 `read_key 1 + read_last 1 + read_prev 19 = 21`로 찍힌다(`mysql`로 직접 쳐서 확인).
- 정답은 두 샤드의 `(created_at, id)` 20만 행을 앱에서 전부 정렬해 얻는다.

## 2. 샤딩 전에 — 정말 필요한가

```bash
./gradlew -q shardLab -Pscenario=partition
```

```text
# shardLab partition · 2026-12-26 12:23:44 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 2-1 PK 에 파티션 키(created_at)가 없으면
  1503 A PRIMARY KEY must include all columns
      in the table's partitioning function
      (prefixed columns are not considered).
  PRIMARY KEY (id, created_at) 로 바꾸면 → 만들어졌다

## 2-2 orders_p — 2026년 1 ~ 12월, 달마다 50,000행 = 600,000행 (넣는 데 11.8초)
  WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01'
    → partitions: p202603 · type index
  WHERE created_at >= '2026-03-15' AND created_at < '2026-05-10'
    → partitions: p202603,p202604,p202605 · type index
  WHERE YEAR(created_at) = 2026 AND MONTH(created_at) = 3
    → partitions: 13개 전부 (p202601 … pmax) · type index
  WHERE user_id = 42
    → partitions: 13개 전부 (p202601 … pmax) · type ref

## 2-3 한 달 치(50,000행) 지우기 — DELETE vs DROP PARTITION
  회차  DELETE 한 달           ms    DROP PARTITION 다른 달    ms
     1   1월 50,000행          531     2월 50,000행          138.5
     2   3월 50,000행          453     4월 50,000행           35.3
     3   5월 50,000행          382     6월 50,000행           20.6
  남은 행: 300,000
```

- 2-3은 회차마다 다른 달을 지운다(`DELETE`는 홀수 달, `DROP PARTITION`은 짝수 달). 끝에 `orders_p`를 지운다.
- 다른 두 번의 2-3(같은 날, `--shard.reps=3`과 `5`): `DELETE` 375 · 669 · 376ms / `DROP` 135 · 38 · 504ms, `DELETE` 282 · 285 · 274 · 499 · 263ms / `DROP` 109 · 42 · 244 · 24 · 27ms. 위 출력까지 14쌍 중 13쌍에서 `DROP`이 빨랐다.

직접 쳐 보기 — 샤드 0에 붙어 작은 파티션 표를 만들고 `EXPLAIN`만 본다(행이 없어도 프루닝은 보인다).

```sql
CREATE TABLE pt (
  id BIGINT NOT NULL, user_id INT NOT NULL, created_at DATETIME NOT NULL,
  PRIMARY KEY (id, created_at)
) PARTITION BY RANGE COLUMNS (created_at) (
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION p202603 VALUES LESS THAN ('2026-04-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);
EXPLAIN SELECT * FROM pt
 WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01';
EXPLAIN SELECT * FROM pt WHERE MONTH(created_at) = 3;
DROP TABLE pt;
```

첫 `EXPLAIN`의 `partitions`가 `p202603`, 둘째가 `p202602,p202603,pmax`면 된다.

## 3. 샤드 키 고르기

```bash
./gradlew -q shardLab -Pscenario=key
```

```text
# shardLab key · 2026-12-26 12:24:01 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 3-1 새 주문 10,000건이 어느 샤드로 가나 (샤드별 Innodb_rows_inserted 차이)
  샤드 키 · 나누는 법                      샤드 0    샤드 1
  (참고) 기존 20만 행을 created_at 범위로   130,319    69,681  ← 계산
  created_at 범위 (7월 1일 경계)                 0    10,000
  user_id % 2                                4,966     5,034
  user_id % 2, 사용자 42가 20%               5,961     4,039
  (계산) 같은 데이터를 user_id % 16 으로
         가장 큰 샤드 2,495 (25%) · 가장 작은 샤드 463

## 3-2 주문 40,000건을 user_id % N 으로 논리 샤드 N개에 (서버 둘에 번갈아)
   찾기 300번의 한 번당 ms — 중앙값 / p99
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.86 / 29.3        1.76 / 52.2        1.18 / 40.1     2
  4   1.27 / 5.5        5.45 / 29.9        2.27 / 12.7     4
  8   1.34 / 5.9       11.75 / 43.8        3.57 / 19.8     8
  16  1.66 / 25.6      31.24 / 358.3        7.37 / 87.9    16
  (예열 1회 뒤 3회 × 300번을 모은 값. user_id로는 쿼리 1개)
```

이 회차는 부하 평균 31 ~ 42에서 돌았다. 3-2만 따로 두 번 더 돌렸다(`-Pargs='--shard.only=scatter'`).

```text
## 3-2 (부하 평균 15 안팎, 12:10)
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   0.51 / 1.1         1.02 / 2.3         0.73 / 1.5     2
  4   0.50 / 1.0         1.99 / 3.4         0.89 / 1.7     4
  8   0.66 / 1.5        5.38 / 12.3         1.54 / 3.3     8
  16  0.51 / 1.5        7.87 / 22.3         1.72 / 4.7    16
## 3-2 (부하 평균 32 ~ 42, 12:28)
  N   user_id로   order_no로(차례로)    order_no로(동시에)  보낸 쿼리
  2   2.39 / 8.9        5.06 / 15.6        3.31 / 12.9     2
  4   2.23 / 21.2        9.20 / 84.2        4.21 / 65.7     4
  8   1.56 / 8.1       13.76 / 55.3        4.29 / 22.9     8
  16  1.97 / 9.9      34.83 / 121.0        7.93 / 43.4    16
```

세 번 모두 같은 모양이다. `user_id`로는 N과 상관없이 비슷하고, 차례로 물으면 N에 비례하고, 동시에 물어도 N과 함께 는다. 절댓값은 부하에 따라 4배까지 달랐다.

- 3-1의 샤드별 건수는 두 샤드의 `SHOW GLOBAL STATUS LIKE 'Innodb_rows_inserted'`를 넣기 전후로 뺀 값이다. 표 `new_orders`는 줄마다 비운다.
- 3-2는 스키마 `sg<N>_<번호>`를 만들어 쓰고 끝에 지운다.

## 4. 다시 나누기

```bash
./gradlew -q shardLab -Pscenario=reshard
```

```text
# shardLab reshard · 2026-12-26 12:27:01 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 4 지금: user_id % 2 로 샤드 둘에 주문 200,000행 · 사용자 10,000명
  바꾸는 법                   옮길 행    비율   최소  옮긴 뒤 서버별 몫(%)
  user_id % 2 → % 3          133,707   66.9%  33.3%  33 · 33 · 33
  user_id % 2 → % 4           99,794   49.9%  50.0%  25 · 25 · 25 · 25
  슬롯 16개, 서버 2 → 3       74,944   37.5%  33.3%  31 · 31 · 37
  슬롯 16개, 서버 2 → 4       99,769   49.9%  50.0%  25 · 25 · 25 · 25
  (최소 = 새 서버가 제 몫을 받으려면 어차피 옮겨야 하는 비율)
  (슬롯 = 처음부터 user_id % 16 으로 나눠 슬롯 0-7 은 서버 0, 8-15 는 서버 1)
  슬롯으로 서버 셋: 서버 0 = 슬롯 0-4, 서버 1 = 8-12, 새 서버 = 5-7 · 13-15
```

행을 실제로 옮기지는 않는다. 두 샤드의 `SELECT user_id, COUNT(*) … GROUP BY user_id`로 사용자별 주문 수를 받아, 사는 곳이 바뀌는 사용자의 주문을 더한다.

## 5. 샤드를 넘으면 깨지는 것

```bash
./gradlew -q shardLab -Pscenario=cross
# page · unique · topk · tx 중 골라서
./gradlew -q shardLab -Pscenario=cross -Pargs='--shard.only=page'
```

```text
# shardLab cross · 2026-12-26 12:27:10 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 5-1 최근 주문 목록 size 20 — 샤드 둘에서 한 쪽(page) 만들기
  쪽    방법             받은 행  거친 행(샤드 0 · 1)  정답    ms
  1     전체 OFFSET          40              21 · 21  같다   14 · 7.8 · 15
  1     샤드마다 절반        20              11 · 11  다르다 16 · 5.1 · 10
  1     keyset               40              21 · 21  같다   6.9 · 5.7 · 5.0
  10    전체 OFFSET         400            201 · 201  같다   20 · 11 · 11
  10    샤드마다 절반        20            101 · 101  다르다 4.1 · 4.1 · 4.7
  10    keyset               40              21 · 21  같다   8.5 · 9.3 · 10
  100   전체 OFFSET       4,000        2,001 · 2,001  같다   63 · 99 · 48
  100   샤드마다 절반        20        1,001 · 1,001  다르다 11 · 5.3 · 4.9
  100   keyset               40              21 · 21  같다   9.2 · 7.3 · 58
  1000  전체 OFFSET      40,000      20,001 · 20,001  같다   506 · 453 · 399
  1000  샤드마다 절반        20      10,001 · 10,001  다르다 16 · 22 · 15
  1000  keyset               40              21 · 21  같다   7.7 · 10 · 6.6
  2500  전체 OFFSET     100,000      50,001 · 50,001  같다   1060 · 1096 · 1307
  2500  샤드마다 절반        20      25,001 · 25,001  다르다 69 · 64 · 69
  2500  keyset               40              21 · 21  같다   22 · 16 · 16
  (ms: 예열 1회 뒤 3회. 두 샤드의 SELECT 를 차례로 받는 데까지, 합치기 빼고)
  (샤드마다 절반 = 각 샤드에서 OFFSET/2 를 건너뛰고 10행씩)

## 5-2 이메일 유니크 — 샤드 키 user_id, 샤드마다 UNIQUE KEY (email)
  가입 user_id=1 (샤드 1) kim@example.com → OK
  가입 user_id=2 (샤드 0) kim@example.com → OK
  두 샤드에서 email = 'kim@example.com' 인 행: 1 + 1

## 5-2 고친 꼴 — 조회 표 email_index(email PK)에 먼저 넣는다
   이 표는 이메일로 나눈다: crc32(email) % 2 = 샤드 0
  가입 user_id=1: email_index OK → users(샤드 1) OK
  가입 user_id=2: email_index 1062 Duplicate entry 'kim@example.com'
      for key 'email_index.PRIMARY'

## 5-3 가장 많이 팔린 상품 5개 — 샤드 둘
  샤드 0의 TOP 5: 3(622) 2(602) 4(596) 1(586) 5(571)
  샤드 1의 TOP 5: 10(629) 6(614) 9(604) 7(598) 8(578)
  (가) 샤드마다 TOP 5 → 합쳐 TOP 5 (받은 행 10)
      10(629) 3(622) 6(614) 9(604) 2(602)
  (나) 샤드마다 상품별 개수 전부 → 합쳐 TOP 5 (받은 행 2,012)
      11(800) 10(629) 3(622) 6(614) 9(604)
  상품 11: 샤드 0에서 386, 샤드 1에서 414

## 5-4 계좌 1(샤드 1) → 계좌 2(샤드 0)로 10,000원 이체
   샤드 1 커밋 → (샤드 0 커밋 전에) 이체 프로세스를 kill -9
  회차  샤드 0 열린 트랜잭션    계좌 1      계좌 2          합
        (죽이기 전 → 뒤)
     1  1 → 0              990,000   1,000,000   1,990,000
     2  1 → 0              990,000   1,000,000   1,990,000
     3  1 → 0              990,000   1,000,000   1,990,000
  (처음 합 2,000,000)
```

- 5-1의 시간은 이 회차(부하 평균 30 안팎)가 가장 느렸다. 같은 날 다른 회차의 1000쪽 전체 OFFSET은 184 ~ 748ms, keyset은 4.4 ~ 19ms였다. 받은 행 · 거친 행 · 정답 여부는 회차마다 같았다.
- 5-4는 자식 JVM(`ShardLab --shard.scenario=transfer-child`)이 두 샤드에 트랜잭션을 열고 샤드 1만 커밋한 뒤 `COMMITTED shard1`을 찍는다. 부모가 그 줄을 보자마자 `Process.destroyForcibly()`(macOS에서 SIGKILL)로 죽인다. "열린 트랜잭션"은 샤드 0의 `information_schema.innodb_trx` 행 수다.

## 6. 전역 ID

```bash
./gradlew -q shardLab -Pscenario=id
```

```text
# shardLab id · 2026-12-26 12:27:47 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS · MySQL 8.0.46 × 2 (127.0.0.1:18380 · 18381)

## 6-1 샤드마다 AUTO_INCREMENT — 주문 3건씩
  샤드 0: id [1, 2, 3]
  샤드 1: id [1, 2, 3]

## 6-1 띄워 세기 — auto_increment_increment = 2, offset = 샤드 번호 + 1
  샤드 0: id [1, 3, 5]
  샤드 1: id [2, 4, 6]
## 6-1 샤드를 셋으로 — increment = 3 으로 바꾸고, 새 샤드는 offset = 3
  샤드 0: 이어서 id [7, 10, 13]
  샤드 1: 이어서 id [8, 11, 14]
  새 샤드: id [3, 6, 9]

## 6-2 Snowflake 모양 ID — 서버 번호 1, 한 스레드에서 1,000,000개
  예: 130149540123643904
    = 시각 31030068427 ms (2026-12-26T12:27:48.427) | 서버 1 | 순번 0
  시계               지킴    ms     중복  거꾸로  순번 대기  시계 대기(ms)
  그대로             예        256        0       0       239          0
  그대로             예        259        0       0       244          0
  그대로             예        294        0       0       238          0
  50만 번째에 -10ms  아니오    442    19683       1       161          0
  50만 번째에 -10ms  예        262        0       0       237         10
  50만 번째에 -10ms  아니오    448    21255       1       213          0
  50만 번째에 -10ms  예        260        0       0       235         10
  50만 번째에 -10ms  아니오    247    41248       1       242          0
  50만 번째에 -10ms  예        263        0       0       237         10
  (중복 = 이미 나온 값, 거꾸로 = 바로 앞 ID 보다 작은 것)
```

- 6-1의 "새 샤드"는 샤드 0 안의 새 표 `t_ai_new`로 흉내 냈다. 띄워 세기는 세션 변수(`SET SESSION auto_increment_increment …`)로 건다.
- 6-2의 중복 수는 시계를 되감은 10ms 동안 생성기가 이미 낸 id 수다. 이 회차는 부하가 커서 1·2회차에 19,683 · 21,255개였고(그 10ms에 덜 만들었다), 앞선 회차에서는 41,248 ~ 42,792개였다. "지킴"은 3회 모두 0.

## 7. Redis Cluster

```bash
cd docs/notes/sharding && docker compose --profile redis up -d && cd ../../..
./gradlew -q shardLab -Pscenario=redis
```

```text
# shardLab redis · 2026-12-26 12:28:12 +09:00
# JDK Amazon.com Inc. 21.0.10+7-LTS

# redis-cli 7.4.9 · 마스터 3대, 복제본 없음

## 7-1 슬롯 16384개를 세 대가 나눠 맡는다 (CLUSTER NODES)
  redis1: 슬롯 0 - 5460
  redis2: 슬롯 5461 - 10922
  redis3: 슬롯 10923 - 16383

## 7-2 키 → 슬롯 (CLUSTER KEYSLOT) · 자바로 계산한 CRC16 % 16384
  user:1           슬롯 10778 (자바 10778) → redis2
  user:2           슬롯  6777 (자바  6777) → redis2
  user:3           슬롯  2648 (자바  2648) → redis1
  {user:1}:cart    슬롯 10778 (자바 10778) → redis2
  {user:1}:orders  슬롯 10778 (자바 10778) → redis2

## 7-3 redis1 에 붙은 클러스터 모드 아닌 클라이언트 (redis-cli, -c 없이)
  > SET user:4 hello
  MOVED 15039 192.168.156.5:6379
## 7-3 같은 명령을 -c(클러스터 모드)로
  > SET user:4 hello
  OK

## 7-4 여러 키를 한 명령에 (-c)
  > MGET user:1 user:4     (redis2 · redis3)
  CROSSSLOT Keys in request don't hash to the same slot
  > MGET item:2 item:3     (둘 다 redis1, 슬롯 920 · 5049)
  CROSSSLOT Keys in request don't hash to the same slot
  > MSET {user:1}:cart c1 {user:1}:orders o1
  OK
  > MGET {user:1}:cart {user:1}:orders
  c1 · o1

## 7-5 키 100,000개가 어디로 가나 (자바 CRC16 으로 계산)
  user:%d            쓰인 슬롯 16,120
      {redis1=33359, redis2=33289, redis3=33352}
  {shop:1}:item:%d   쓰인 슬롯      1
      {redis1=100000, redis2=0, redis3=0}
```

- 처음 실행에서 `redis-cli --cluster create <세 IP>:6379 --cluster-replicas 0 --cluster-yes`로 클러스터를 만든다. 이미 `cluster_state:ok`면 건너뛴다.
- `MOVED` 뒤의 IP는 컨테이너 네트워크 주소라 띄울 때마다 바뀐다.
- `redis-cli -c`를 터미널에서 직접 치면 `-> Redirected to slot …` 줄이 더 보인다. 실험은 출력을 파이프로 받아서 그 줄이 없다.

직접 쳐 보기:

```bash
docker exec shard-lab-redis1 redis-cli CLUSTER KEYSLOT 'user:1'
docker exec shard-lab-redis1 redis-cli -c MGET '{cart:7}:a' '{cart:7}:b'
```

## 정리

```bash
cd docs/notes/sharding && docker compose --profile redis down -v && cd ../../..
# 아무것도 안 나오면 된다
docker ps -a --filter name=shard-lab --format '{{.Names}}'
```

`--profile redis`를 빼면 Redis 컨테이너가 남는다. 데이터는 tmpfs라 내리면 사라진다. 이미지는 지우지 않는다.
